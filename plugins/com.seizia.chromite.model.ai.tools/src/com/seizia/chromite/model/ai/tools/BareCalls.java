/*
 * Chromite - Database Workbench
 * Copyright (C) 2026 Chromite contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.seizia.chromite.model.ai.tools;

import com.seizia.chromite.model.ai.tools.SqlReadings.Kind;
import com.seizia.chromite.model.ai.tools.SqlReadings.Server;
import com.seizia.chromite.model.ai.tools.SqlReadings.Token;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Finds the functions that a query calls without parentheses: {@code f} and {@code pkg.f} in Oracle, {@code t.f} and
 * {@code (value).f} in PostgreSQL.
 *
 * 설계(docs/chromite/ai-agent.md "괄호 없는 호출"): 글만 보면 열과 같은 모양이다. 글에 나온 이름을 모두 모아 읽기 전에 같은 자리(DB, 스키마)의
 * 세션에서 카탈로그에 한 번 묻는다. 이름이 서는 자리를 가려내지 않는다: 자리를 틀리게 읽으면 호출이 빠지지만, 테이블이나 별칭의 이름까지
 * 물으면 드물게 한 번 더 확인할 뿐이다. 묻지 못하거나 답이 없으면 읽기가 아니다.
 * PostgreSQL에서는 실패한 문장이 열린 트랜잭션을 오류 상태로 만들므로 savepoint 안에서 묻는다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1121)
 */
final class BareCalls {

    /**
     * Runs a query of the catalog in the session, or one like it, in which the judged text will run.
     */
    @FunctionalInterface
    interface Catalog {
        @Nullable
        String find(@NotNull AgentSql.Work<String> query) throws DBException;

        /**
         * For a text that is built while a call already runs in its session.
         */
        @NotNull
        static Catalog of(@NotNull Connection connection, @NotNull AgentSql.Runner runner) {
            return query -> {
                try {
                    return query.run(connection, runner);
                } catch (DBException e) {
                    throw e;
                } catch (Exception e) {
                    throw new DBException("Can't look up the functions that the query calls", e);
                }
            };
        }
    }

    private static final int TIMEOUT_SECONDS = 5;
    // Oracle takes 1000 values in a list
    private static final int MAX_NAMES = 900;
    private static final int NAMES_STEP = 50;
    private static final String SAVEPOINT = "chromite_calls";

    // A function with an argument is called for a value before the dot. An extension's IMMUTABLE functions are left out: PostGIS has
    // geometry(geometry), and t.geometry is a column nearly always
    private static final String POSTGRESQL_FUNCTIONS =
        "SELECT p.proname, n.nspname FROM pg_catalog.pg_proc p JOIN pg_catalog.pg_namespace n ON n.oid = p.pronamespace " +
            "WHERE p.pronargs >= 1 AND p.pronargs - p.pronargdefaults <= 1 " +
            "AND NOT (p.provolatile = 'i' AND EXISTS (SELECT 1 FROM pg_catalog.pg_depend d WHERE " +
            "d.classid = 'pg_catalog.pg_proc'::pg_catalog.regclass AND d.objid = p.oid AND d.deptype = 'e')) " +
            "AND p.proname IN (";

    /**
     * A name of Oracle with the parts before it.
     *
     * @param call a parenthesis follows: {@link FunctionCalls} judges the name, and here only whose it is
     */
    private record Chain(@NotNull List<String> parts, boolean call) {
    }

    /**
     * What a name of an Oracle schema stands for.
     *
     * @param current the schema is the session's
     */
    private record OracleObject(
        @NotNull String owner,
        @NotNull String name,
        @Nullable String targetOwner,
        @Nullable String targetName,
        @Nullable String type,
        @Nullable String link,
        boolean current
    ) {
    }

    private BareCalls() {
    }

    /**
     * The reason why one of the queries may call such a function that is not known to only read, as the end of a sentence about
     * it, or null. The server is asked once for all of them.
     *
     * @param catalog null when no session can be asked: then every text with a name that may be a call is no read
     */
    @Nullable
    static String find(@NotNull Server server, @NotNull List<SqlReadings> queries, @Nullable Catalog catalog) throws DBException {
        if (server == Server.POSTGRESQL) {
            Set<String> names = new LinkedHashSet<>();
            queries.forEach(readings -> readings.tokens().forEach(tokens -> collectAttributes(tokens, names)));
            return ask(names, catalog, (connection, runner) -> findPostgreSql(connection, runner, names));
        }
        if (server == Server.ORACLE) {
            Set<Chain> chains = new LinkedHashSet<>();
            queries.forEach(readings -> readings.tokens().forEach(tokens -> collectChains(tokens, chains)));
            Set<String> names = new LinkedHashSet<>();
            chains.forEach(chain -> names.addAll(chain.parts()));
            return ask(names, catalog, (connection, runner) -> findOracle(connection, chains, names));
        }
        // The other servers call a function only with parentheses
        return null;
    }

    @Nullable
    private static String ask(@NotNull Set<String> names, @Nullable Catalog catalog, @NotNull AgentSql.Work<String> query)
        throws DBException {
        if (names.isEmpty()) {
            return null;
        }
        if (catalog == null || names.size() > MAX_NAMES) {
            return unknown(catalog == null ? "no session to ask" : "too many names");
        }
        return catalog.find((connection, runner) -> {
            try {
                return query.run(connection, runner);
            } catch (SQLException e) {
                if (connection.isClosed()) {
                    // The call must tell that the session, and maybe an open transaction, is lost
                    throw e;
                }
                String message = String.valueOf(e.getMessage()).strip().replaceAll("\\s+", " ");
                return unknown(message.length() > 200 ? message.substring(0, 200) : message);
            }
        });
    }

    // ------------------------------------------------------------------ PostgreSQL

    // The names after a dot, as the server folds them
    private static void collectAttributes(@NotNull List<Token> tokens, @NotNull Set<String> names) {
        for (int k = 1; k < tokens.size(); k++) {
            Token token = tokens.get(k);
            if (token.isName() && isSign(tokens, k - 1, ".") && !isSign(tokens, k + 1, "(")) {
                names.add(token.kind() == Kind.DOUBLE_QUOTED ? token.text() : token.text().toLowerCase(Locale.ROOT));
            }
        }
    }

    @Nullable
    private static String findPostgreSql(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull Collection<String> names
    ) throws SQLException {
        boolean open = runner.isErrorKept();
        if (open) {
            execute(connection, "SAVEPOINT " + SAVEPOINT);
        }
        try (PreparedStatement statement = connection.prepareStatement(POSTGRESQL_FUNCTIONS + marks(names.size(), "?::name") + ")")) {
            statement.setQueryTimeout(TIMEOUT_SECONDS);
            int i = 1;
            for (String name : names) {
                statement.setString(i++, name);
            }
            try (ResultSet functions = statement.executeQuery()) {
                while (functions.next()) {
                    String name = functions.getString(1);
                    if (!"pg_catalog".equals(functions.getString(2)) || !ServerReadFunctions.isListedPostgreSql(name)) {
                        return call(name);
                    }
                }
            }
            return null;
        } finally {
            if (open) {
                execute(connection, "ROLLBACK TO SAVEPOINT " + SAVEPOINT);
                execute(connection, "RELEASE SAVEPOINT " + SAVEPOINT);
            }
        }
    }

    private static void execute(@NotNull Connection connection, @NotNull String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    // ------------------------------------------------------------------ Oracle

    private static void collectChains(@NotNull List<Token> tokens, @NotNull Set<Chain> chains) {
        for (int k = 0; k < tokens.size(); k++) {
            if (!tokens.get(k).isName() || isSign(tokens, k - 1, ".")) {
                continue;
            }
            List<String> parts = new ArrayList<>();
            parts.add(oracleName(tokens.get(k)));
            while (isSign(tokens, k + 1, ".") && k + 2 < tokens.size() && tokens.get(k + 2).isName()) {
                k += 2;
                parts.add(oracleName(tokens.get(k)));
            }
            chains.add(new Chain(parts, isSign(tokens, k + 1, "(") && !FunctionCalls.isOuterJoin(tokens, k + 1)));
        }
    }

    @NotNull
    private static String oracleName(@NotNull Token token) {
        return token.kind() == Kind.DOUBLE_QUOTED ? token.text() : token.text().toUpperCase(Locale.ROOT);
    }

    @Nullable
    private static String findOracle(
        @NotNull Connection connection,
        @NotNull Collection<Chain> chains,
        @NotNull Collection<String> names
    ) throws SQLException {
        List<OracleObject> objects = readOracleObjects(connection, names);
        for (Chain chain : chains) {
            String reason = judge(connection, chain, objects);
            if (reason != null) {
                return reason;
            }
        }
        return null;
    }

    // The objects of the names in the session's schema, the public synonyms and the schemas that the text may name
    @NotNull
    private static List<OracleObject> readOracleObjects(
        @NotNull Connection connection,
        @NotNull Collection<String> names
    ) throws SQLException {
        List<String> values = new ArrayList<>(names);
        // Few different texts: Oracle takes far longer to parse this query than to run it
        while (values.size() % NAMES_STEP != 0) {
            values.add(values.getLast());
        }
        String marks = marks(values.size(), "?");
        String schema = "SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA')";
        String sql = "SELECT OWNER, OBJECT_NAME, OWNER, OBJECT_NAME, OBJECT_TYPE, NULL, " + schema + " FROM SYS.ALL_OBJECTS " +
            "WHERE OBJECT_TYPE IN ('FUNCTION', 'PACKAGE') AND OBJECT_NAME IN (" + marks + ") AND OWNER IN (" + schema + "," + marks + ") " +
            "UNION ALL SELECT S.OWNER, S.SYNONYM_NAME, S.TABLE_OWNER, S.TABLE_NAME, O.OBJECT_TYPE, S.DB_LINK, " + schema + " " +
            "FROM SYS.ALL_SYNONYMS S LEFT JOIN SYS.ALL_OBJECTS O ON O.OWNER = S.TABLE_OWNER AND O.OBJECT_NAME = S.TABLE_NAME " +
            "AND O.OBJECT_TYPE IN ('FUNCTION', 'PACKAGE', 'SYNONYM') " +
            "WHERE S.SYNONYM_NAME IN (" + marks + ") AND S.OWNER IN ('PUBLIC'," + schema + "," + marks + ") " +
            "AND (O.OBJECT_TYPE IS NOT NULL OR S.DB_LINK IS NOT NULL)";
        List<OracleObject> objects = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setQueryTimeout(TIMEOUT_SECONDS);
            int i = 1;
            for (int list = 0; list < 4; list++) {
                for (String name : values) {
                    statement.setString(i++, name);
                }
            }
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    objects.add(new OracleObject(rows.getString(1), rows.getString(2), rows.getString(3), rows.getString(4),
                        rows.getString(5), rows.getString(6), rows.getString(1).equals(rows.getString(7))));
                }
            }
        }
        return objects;
    }

    @Nullable
    private static String judge(
        @NotNull Connection connection,
        @NotNull Chain chain,
        @NotNull List<OracleObject> objects
    ) throws SQLException {
        List<String> parts = chain.parts();
        for (OracleObject object : objects) {
            // A listed name with a parenthesis is Oracle's own unless the schema has another: many have a public synonym besides
            boolean own = object.current()
                || object.owner().equals("PUBLIC") && !(chain.call() && "FUNCTION".equals(object.type()));
            // Where the member of a package stands, when the object is what the chain begins with
            int next;
            if (own && object.name().equals(parts.getFirst())) {
                next = 1;
            } else if (parts.size() > 1 && object.owner().equals(parts.getFirst()) && object.name().equals(parts.get(1))) {
                next = 2;
            } else {
                continue;
            }
            if (object.link() != null) {
                return FunctionCalls.OTHER_SERVER_REASON;
            }
            boolean calls = switch (String.valueOf(object.type())) {
                case "FUNCTION" -> parts.size() == next && (chain.call() || takesNoArgument(connection, object, null));
                case "PACKAGE" -> parts.size() > next && !("SYS".equals(object.targetOwner())
                    && parts.size() == next + 1 && ServerReadFunctions.isListedOracle(object.targetName(), parts.get(next)))
                    && (chain.call() || takesNoArgument(connection, object, parts.get(next)));
                // A synonym of a synonym
                default -> true;
            };
            if (calls) {
                String name = String.join(".", parts);
                return chain.call() ? FunctionCalls.unlisted(name) : call(name);
            }
        }
        return null;
    }

    /**
     * Whether the function, or the member of the package, can be called without an argument. Oracle's own public functions with
     * arguments have names that are mostly columns: X, Y, AREA, DISTANCE.
     */
    private static boolean takesNoArgument(@NotNull Connection connection, @NotNull OracleObject object, @Nullable String member)
        throws SQLException {
        String sql = "SELECT 1 FROM SYS.ALL_ARGUMENTS A WHERE A.OWNER = ? AND A.OBJECT_NAME = ? AND A.PACKAGE_NAME " +
            (member == null ? "IS NULL" : "= ?") + " AND A.POSITION = 0 AND A.DATA_LEVEL = 0 AND NOT EXISTS (" +
            "SELECT 1 FROM SYS.ALL_ARGUMENTS R WHERE R.OWNER = A.OWNER AND R.OBJECT_ID = A.OBJECT_ID " +
            "AND R.SUBPROGRAM_ID = A.SUBPROGRAM_ID AND R.POSITION > 0 AND R.DATA_LEVEL = 0 AND R.DEFAULTED = 'N')";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setQueryTimeout(TIMEOUT_SECONDS);
            statement.setString(1, object.targetOwner());
            statement.setString(2, member == null ? object.targetName() : member);
            if (member != null) {
                statement.setString(3, object.targetName());
            }
            try (ResultSet row = statement.executeQuery()) {
                return row.next();
            }
        }
    }

    // ------------------------------------------------------------------ texts

    @NotNull
    private static String marks(int count, @NotNull String mark) {
        return String.join(",", Collections.nCopies(count, mark));
    }

    @NotNull
    private static String call(@NotNull String name) {
        return "it may call the function " + FunctionCalls.display(name) + " without parentheses, which is not on the list of functions " +
            "that only read the database";
    }

    @NotNull
    private static String unknown(@NotNull String why) {
        return "it can't be told whether one of its names calls a function without parentheses (" + why + ")";
    }

    private static boolean isSign(@NotNull List<Token> tokens, int k, @NotNull String sign) {
        return k >= 0 && k < tokens.size() && tokens.get(k).kind() == Kind.SIGN && tokens.get(k).text().equals(sign);
    }
}
