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

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * The names that contain a text, as the {@code contains} argument of the metadata tools means it: every character literal,
 * upper and lower case the same.
 *
 * 설계: 판정은 앱이 한다({@link #matches}). 드라이버의 이름 패턴은 서버의 LIKE라 대소문자를 가르는지가 DB마다(SQL Server는 DB의 정렬
 * 규칙마다) 다르고, 이스케이프와 SQL Server의 {@code [}를 다루는 방식도 드라이버마다 다르다. 그래서 드라이버에 주는 패턴({@link #patterns})은
 * 읽는 양을 줄이기만 하고, 기호는 {@code _}로 둔다. 전부({@code %}) 읽지 않는 것은 열이 수십만 개인 DB 때문이다. PostgreSQL 드라이버는 결과를
 * 모두 메모리에 올려 열 20만 개에 170MB를 쓴다. 패턴은 서버가 이름을 견주는 방식에 따라 셋이다.
 * - 대소문자를 가리지 않는 서버: 글자를 그대로 넣는다.
 * - 가리는 서버(PostgreSQL, Oracle, 가리는 정렬 규칙의 SQL Server): 카탈로그에서 이름에 실제로 있는 표기(ID, Id)를 먼저 찾아 표기마다
 *   묻는다. 맞는 이름을 빠뜨리지 않는다.
 * - 모르는 서버: 표와 루틴은 전부 읽고, 많을 수 있는 열은 준 대로·대문자·소문자로만 묻는다. 다른 표기는 빠질 수 있어 {@link #isComplete}가
 *   거짓이고 도구가 결과에 적는다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 777, docs/chromite/ai-agent.md "이름 거르기")
 */
final class NameFilter {

    private static final Log log = Log.getLog(NameFilter.class);

    private static final String ALL = "%"; //$NON-NLS-1$
    // The PostgreSQL driver under any server: its metadata comes from pg_class, pg_attribute and pg_proc
    private static final String PG_DRIVER_NAME = "PostgreSQL JDBC Driver"; //$NON-NLS-1$
    // UPPER by the rules of the database's own collation would tell i from I in a Turkish one
    private static final String SQLSERVER_COLLATE = " COLLATE Latin1_General_100_BIN2"; //$NON-NLS-1$
    private static final String MYSQL_PROVIDER_ID = "mysql"; //$NON-NLS-1$

    /**
     * What the names are of.
     */
    enum Kind {
        TABLE,
        ROUTINE,
        COLUMN
    }

    @Nullable
    private final String text;
    private final Set<String> patterns;
    private final boolean complete;

    private NameFilter(@Nullable String text, @NotNull Set<String> patterns, boolean complete) {
        this.text = text == null ? null : text.toLowerCase(Locale.ROOT);
        this.patterns = patterns;
        this.complete = complete;
    }

    /**
     * A filter for names that are all read, without a pattern of the driver.
     */
    @NotNull
    static NameFilter ofAll(@Nullable String text) {
        return new NameFilter(text, Set.of(ALL), true);
    }

    /**
     * @param text the text the names contain, null for all names
     */
    @NotNull
    static NameFilter of(
        @NotNull DBPDataSource dataSource,
        @NotNull Connection connection,
        @NotNull DbFamily family,
        @NotNull Kind kind,
        @Nullable String text
    ) throws SQLException {
        if (text == null) {
            return ofAll(null);
        }
        String product = connection.getMetaData().getDatabaseProductName();
        return switch (family) {
            case ORACLE -> ofSpellings(connection, text, oracleNames(kind), "");
            case POSTGRESQL -> PG_DRIVER_NAME.equals(connection.getMetaData().getDriverName())
                ? ofSpellings(connection, text, postgreNames(kind), "")
                : ofUnknown(kind, text);
            case SQLSERVER -> {
                Boolean ignoresCase = ignoresCase(connection);
                yield ignoresCase == null ? ofUnknown(kind, text) :
                    ignoresCase ? ofAnyCase(text) : ofSpellings(connection, text, sqlServerNames(kind), SQLSERVER_COLLATE);
            }
            case MARIADB, MYSQL -> {
                if ("MariaDB".equalsIgnoreCase(product)) { //$NON-NLS-1$
                    yield ofAnyCase(text);
                }
                // Not the servers of other vendors that speak MySQL's protocol (TiDB)
                if (!MYSQL_PROVIDER_ID.equals(dataSource.getContainer().getDriver().getProviderId())) {
                    yield ofUnknown(kind, text);
                }
                // MySQL compares the names of tables as its file system does, all others without case
                yield kind == Kind.TABLE ? ofAll(text) : ofAnyCase(text);
            }
            case OTHER -> "SQLite".equalsIgnoreCase(product) ? ofAnyCase(text) : ofUnknown(kind, text); //$NON-NLS-1$
        };
    }

    /**
     * For a server that compares the names without case.
     */
    @NotNull
    private static NameFilter ofAnyCase(@NotNull String text) {
        return new NameFilter(text, Set.of(pattern(text, false)), true);
    }

    /**
     * For a server that tells upper from lower case: a pattern for every spelling of the text in the names of its catalog, none
     * if no name has it.
     *
     * @param names   a query of the names, as {@code name}; more than the driver lists do no harm
     * @param collate what the name needs behind it to be compared in upper case
     */
    @NotNull
    private static NameFilter ofSpellings(
        @NotNull Connection connection,
        @NotNull String text,
        @NotNull String names,
        @NotNull String collate
    ) throws SQLException {
        String lower = text.toLowerCase(Locale.ROOT);
        // Sorted: with a limit, the same call gives the same names every time
        Set<String> patterns = new TreeSet<>();
        try (PreparedStatement statement = connection.prepareStatement(
            "SELECT DISTINCT name FROM (" + names + ") n WHERE UPPER(name" + collate + ") LIKE ?")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            statement.setString(1, pattern(text, false).toUpperCase(Locale.ROOT));
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    String name = rs.getString(1);
                    String lowerName = name.toLowerCase(Locale.ROOT);
                    int start = lowerName.indexOf(lower);
                    if (start >= 0) {
                        // A few letters change their number of characters in lower case: then the whole name is the spelling
                        patterns.add(pattern(lowerName.length() == name.length() ? name.substring(start, start + lower.length()) : name, true));
                    }
                }
            }
        }
        return new NameFilter(text, patterns, true);
    }

    /**
     * For a server Chromite does not know the catalog of. Reading every column may take minutes or the whole memory there.
     */
    @NotNull
    private static NameFilter ofUnknown(@NotNull Kind kind, @NotNull String text) {
        if (kind != Kind.COLUMN) {
            return ofAll(text);
        }
        String upper = text.toUpperCase(Locale.ROOT);
        String lower = text.toLowerCase(Locale.ROOT);
        Set<String> patterns = new LinkedHashSet<>(List.of(pattern(text, true)));
        patterns.add(pattern(upper, true));
        patterns.add(pattern(lower, true));
        return new NameFilter(text, patterns, upper.equals(lower));
    }

    /**
     * The name patterns to call the driver's metadata with, one call each. Some give a name twice or one that does not match.
     */
    @NotNull
    Set<String> patterns() {
        return patterns;
    }

    /**
     * Whether the patterns give every matching name. If not, one that spells the text neither as given nor in upper or lower
     * case only may be missing.
     */
    boolean isComplete() {
        return complete;
    }

    boolean matches(@Nullable String name) {
        return text == null || name != null && name.toLowerCase(Locale.ROOT).contains(text);
    }

    @NotNull
    private static String oracleNames(@NotNull Kind kind) {
        return switch (kind) {
            case TABLE -> "SELECT object_name AS name FROM all_objects WHERE object_type IN ('TABLE', 'VIEW', 'SYNONYM')"; //$NON-NLS-1$
            case ROUTINE -> "SELECT object_name AS name FROM all_objects WHERE object_type IN ('PROCEDURE', 'FUNCTION') " + //$NON-NLS-1$
                "UNION ALL SELECT procedure_name FROM all_procedures WHERE procedure_name IS NOT NULL"; //$NON-NLS-1$
            case COLUMN -> "SELECT column_name AS name FROM all_tab_columns"; //$NON-NLS-1$
        };
    }

    /**
     * Only what the driver itself reads, and with its operators: a query that fails would end the transaction it runs in, on a
     * "single connection" connection the user's.
     */
    @NotNull
    private static String postgreNames(@NotNull Kind kind) {
        return switch (kind) {
            case TABLE -> "SELECT relname AS name FROM pg_catalog.pg_class"; //$NON-NLS-1$
            case ROUTINE -> "SELECT proname AS name FROM pg_catalog.pg_proc"; //$NON-NLS-1$
            case COLUMN -> "SELECT attname AS name FROM pg_catalog.pg_attribute WHERE attnum > 0"; //$NON-NLS-1$
        };
    }

    @NotNull
    private static String sqlServerNames(@NotNull Kind kind) {
        return "SELECT name FROM " + //$NON-NLS-1$
            (kind == Kind.COLUMN ? "sys.all_columns" : "sys.all_objects"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Whether SQL Server compares the names of the current database without case, null if it does not tell. Not for the
     * Turkish and Azeri collations: their I and i are different letters.
     */
    @Nullable
    private static Boolean ignoresCase(@NotNull Connection connection) {
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT CAST(DATABASEPROPERTYEX(DB_NAME(), 'Collation') AS nvarchar(128))")) { //$NON-NLS-1$
            String collation = rs.next() ? rs.getString(1) : null;
            return collation == null ? null : collation.contains("_CI_") //$NON-NLS-1$
                && !collation.startsWith("Turkish") && !collation.startsWith("Azeri"); //$NON-NLS-1$ //$NON-NLS-2$
        } catch (SQLException e) {
            log.debug("Can't read the collation of the database", e); //$NON-NLS-1$
            return null;
        }
    }

    /**
     * A LIKE pattern that every name with the text fits, whatever the driver escapes: ASCII symbols are {@code _}.
     *
     * @param exact the names have the text in this very spelling; otherwise the server compares ASCII letters without case, and
     *              other letters that have a case are left open
     */
    @NotNull
    private static String pattern(@NotNull String text, boolean exact) {
        StringBuilder pattern = new StringBuilder(ALL);
        text.codePoints().forEach(c -> {
            if (c < 0x80 ? Character.isLetterOrDigit(c) : exact || Character.toUpperCase(c) == Character.toLowerCase(c)) {
                pattern.appendCodePoint(c);
            } else {
                pattern.append(c < 0x80 ? '_' : '%');
            }
        });
        return pattern.append(ALL).toString();
    }
}
