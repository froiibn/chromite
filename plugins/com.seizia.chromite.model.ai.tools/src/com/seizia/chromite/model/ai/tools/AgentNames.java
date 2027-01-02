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

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.ai.agent.AIToolArgumentException;
import com.seizia.chromite.model.ai.agent.AIToolCallContext;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import org.jkiss.utils.ArrayUtils;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Object names given by the model: splitting {@code db.schema.table}, case of unquoted names, quoting for SQL.
 *
 * 설계: 이름 부분의 뜻은 DB마다 다르다. 두 부분이면 MySQL/MariaDB는 {@code db.table}(카탈로그), 나머지는 {@code schema.table}.
 * 한 부분이면 세션의 현재 스키마(MySQL은 현재 DB)를 쓴다. MySQL·MariaDB의 현재 DB는 드라이버가 아니라 서버에 묻는다({@link #currentDatabase}). 따옴표 없는 이름은 드라이버가 알려 준 저장 규칙(대문자: Oracle, 소문자: PostgreSQL)으로
 * 바꾼다. SQL에 넣을 때는 드라이버 방언으로 따옴표를 붙여({@link DBUtils#getQuotedIdentifier}) 주입을 막는다.
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성
 * - 2026-12-29 MySQL·MariaDB의 현재 DB를 서버에 물음. MySQL 드라이버가 기억하던 DB의 테이블을 쓰고 지웠다. DB를 정할 수 없는 이름은 거절함
 *   (작업 1216, docs/chromite/ai-agent.md "호출의 DB와 드라이버")
 * - 2026-12-29 {@link #describeTable}, {@link #describeTarget}: 확인 요청이 문장이 쓸 이름을 DB와 함께 보임 (작업 1216, 같은 문서 같은 절)
 * - 2026-12-29 {@link #describeDatabase}: SQL Server와 PostgreSQL의 확인 요청이 문장이 실행될 DB를 보임 (작업 1231,
 *   docs/chromite/ai-agent.md "질문의 데이터베이스")
 * - 2027-01-02 {@link #pattern}이 이스케이프 문자를 {@link JDBCUtils#escapeWildCards}와 같은 규칙으로 가림 (작업 1382, docs/chromite/model-fixes.md
 *   "패턴으로 읽히는 이름")
 * - 2027-01-02 따옴표로 싼 이름을 서버가 읽는 대로 읽음({@link #split}, {@link #normalize}): 안에 두 번 쓴 닫는 따옴표는 한 글자다. 이름에 든 따옴표는
 *   SQL에서도 이름의 글자다({@link #quote}) (작업 1439, docs/chromite/ai-agent.md "따옴표가 든 이름")
 * - 2027-01-02 열, 인덱스, 새 이름도 여기서 읽음({@link #getName}, {@link #identifier}): 이름 인자는 식별자 하나가 되거나 거절된다
 *   (작업 1447, docs/chromite/ai-agent.md "문장에 들어가는 이름과 글")
 */
public final class AgentNames {

    // What a name without quotes can hold for every database: letters, digits and these
    private static final String PLAIN_SIGNS = "_$#@";

    /**
     * A resolved name; catalog/schema may be null.
     */
    public record QName(@Nullable String catalog, @Nullable String schema, @NotNull String name) {
        /**
         * Quoted name for SQL.
         */
        @NotNull
        public String quoted(@NotNull DBPDataSource dataSource) throws AIToolArgumentException {
            StringBuilder text = new StringBuilder();
            if (catalog != null) {
                text.append(quote(dataSource, catalog)).append('.');
            }
            if (schema != null) {
                text.append(quote(dataSource, schema)).append('.');
            }
            return text.append(quote(dataSource, name)).toString();
        }

        @NotNull
        public String display() {
            return (catalog == null ? "" : catalog + ".") + (schema == null ? "" : schema + ".") + name;
        }
    }

    private AgentNames() {
    }

    /**
     * A name as the server has it, for SQL: quotes at both ends belong to it. {@link DBUtils#getQuotedIdentifier} is for a name that
     * somebody typed.
     *
     * @throws AIToolArgumentException the database has no quotes, and the name needs them
     */
    @NotNull
    static String quote(@NotNull DBPDataSource dataSource, @NotNull String name) throws AIToolArgumentException {
        SQLDialect dialect = dataSource.getSQLDialect();
        String text = dialect.isQuotedIdentifier(name) ? name : DBUtils.getQuotedIdentifier(dataSource, name);
        if (!text.equals(name)) {
            return text;
        }
        if (name.chars().allMatch(c -> Character.isLetterOrDigit(c) || PLAIN_SIGNS.indexOf(c) >= 0)) {
            return name;
        }
        return quoteAlways(dataSource, name);
    }

    @NotNull
    private static String quoteAlways(@NotNull DBPDataSource dataSource, @NotNull String name) throws AIToolArgumentException {
        String[][] quotes = dataSource.getSQLDialect().getIdentifierQuoteStrings();
        if (ArrayUtils.isEmpty(quotes)) {
            throw new AIToolArgumentException("The name '" + name + "' needs quotes, and this database has none");
        }
        String close = quotes[0][1];
        return quotes[0][0] + name.replace(close, close + close) + close;
    }

    /**
     * The name of a column that the server has, for SQL. A driver whose names were not checked may give them in quotes
     * ({@link SQLDialect#isObjectNamePlain}).
     */
    @NotNull
    static String quoteColumn(@NotNull DBPDataSource dataSource, @NotNull String column) throws AIToolArgumentException {
        String[] quotes = dataSource.getSQLDialect().isObjectNamePlain() ? null : findQuotes(dataSource, column);
        return quotes != null && !isMalformed(column, quotes) ? column : quote(dataSource, column);
    }

    /**
     * The name that an argument of a call means: a name in quotes of the database is read as the server reads it, any other text is
     * the name itself.
     *
     * @throws AIToolArgumentException the text is empty, or its quotes end before it does
     */
    @NotNull
    static String getName(@NotNull DBPDataSource dataSource, @NotNull String text) throws AIToolArgumentException {
        String[] quotes = findQuotes(dataSource, text);
        if (text.isEmpty() || quotes != null && isMalformed(text, quotes)) {
            throw malformed(text);
        }
        return quotes == null ? text
            : text.substring(quotes[0].length(), text.length() - quotes[1].length()).replace(quotes[1] + quotes[1], quotes[1]);
    }

    /**
     * {@link #getName} for SQL: always one identifier. A name in quotes stays as the call gave it if the server reads it so.
     */
    @NotNull
    static String identifier(@NotNull DBPDataSource dataSource, @NotNull String text) throws AIToolArgumentException {
        String name = getName(dataSource, text);
        String[] quotes = findQuotes(dataSource, text);
        if (quotes == null) {
            return quote(dataSource, name);
        }
        boolean first = quotes[0].equals(dataSource.getSQLDialect().getIdentifierQuoteStrings()[0][0]);
        // MySQL: "…" is a text there unless the session has ANSI_QUOTES. SQLite has no way to write a ] between brackets
        boolean kept = first || !isMySQL(DbFamily.of(dataSource.getContainer())) && (quotes[0].equals(quotes[1]) || !name.contains(quotes[1]));
        return kept ? text : quoteAlways(dataSource, name);
    }

    @Nullable
    private static String[] findQuotes(@NotNull DBPDataSource dataSource, @NotNull String text) {
        String[][] quotes = dataSource.getSQLDialect().getIdentifierQuoteStrings();
        if (!ArrayUtils.isEmpty(quotes)) {
            for (String[] pair : quotes) {
                if (text.length() >= pair[0].length() + pair[1].length() && text.startsWith(pair[0]) && text.endsWith(pair[1])) {
                    return pair;
                }
            }
        }
        return null;
    }

    private static boolean isMalformed(@NotNull String text, @NotNull String[] quotes) {
        String inside = text.substring(quotes[0].length(), text.length() - quotes[1].length());
        return inside.isEmpty() || inside.replace(quotes[1] + quotes[1], "").contains(quotes[1]);
    }

    @NotNull
    private static AIToolArgumentException malformed(@NotNull String text) {
        return new AIToolArgumentException(
            "'" + text + "' is not one name. Inside a name in quotes, write the closing quote twice, or give the name without quotes");
    }

    /**
     * Splits a name and fills the current schema (or MySQL database) of the session.
     *
     * @throws AIToolArgumentException also when the name needs a database and the session is in none
     */
    @NotNull
    public static QName resolve(@NotNull Connection connection, @NotNull DbFamily family, @NotNull String text)
        throws AIToolArgumentException, SQLException {
        List<String> parts = split(text);
        if (parts.isEmpty() || parts.size() > 3) {
            throw new AIToolArgumentException("Bad object name '" + text + "'");
        }
        DatabaseMetaData meta = connection.getMetaData();
        List<String> normalized = new ArrayList<>();
        for (String part : parts) {
            normalized.add(normalize(meta, part));
        }
        boolean catalogNames = isMySQL(family);
        String name = normalized.getLast();
        String catalog = null;
        String schema = null;
        if (normalized.size() == 3) {
            catalog = normalized.get(0);
            schema = normalized.get(1);
        } else if (normalized.size() == 2) {
            if (catalogNames) {
                catalog = normalized.get(0);
            } else {
                schema = normalized.get(0);
            }
        } else if (catalogNames) {
            catalog = requireDatabase(connection, family);
        } else {
            schema = currentSchema(connection);
        }
        return new QName(catalog, schema, name);
    }

    /**
     * Whether a name's qualifier is a database there: the server has no schemas.
     */
    static boolean isMySQL(@NotNull DbFamily family) {
        return family == DbFamily.MYSQL || family == DbFamily.MARIADB;
    }

    /**
     * The database the session is in, or null for none. MySQL and MariaDB are asked: Connector/J answers with the database it
     * was told, and it does not notice a {@code USE} sent as a statement, which is how the model and the user's scripts
     * change it.
     */
    @Nullable
    static String currentDatabase(@NotNull Connection connection, @NotNull DbFamily family) throws SQLException {
        if (!isMySQL(family)) {
            return connection.getCatalog();
        }
        try (Statement statement = connection.createStatement(); ResultSet rs = statement.executeQuery("SELECT DATABASE()")) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    /**
     * {@link #currentDatabase} for a call that can't work without one: on MySQL and MariaDB a session can be in none.
     */
    @Nullable
    static String requireDatabase(@NotNull Connection connection, @NotNull DbFamily family) throws SQLException, AIToolArgumentException {
        String database = currentDatabase(connection, family);
        if (database == null && isMySQL(family)) {
            throw new AIToolArgumentException("Refused, nothing ran: the call names no database and the connection has no default one. " +
                "Pass the database argument, or call setCurrentDatabase.");
        }
        return database;
    }

    /**
     * The table of a call as the question to the user shows it: the name that the call's statement will use, resolved in the
     * session the call runs in, with its database also where the statement leaves that to the session. Asking must not open a
     * connection: while it is not connected, the table and the database as the call names them.
     *
     * @param database the call's database argument for this table
     */
    @NotNull
    static String describeTable(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @Nullable String database,
        @NotNull String table
    ) throws DBException {
        DBPDataSource dataSource = container.getDataSource();
        if (dataSource == null) {
            return database == null ? table : table + " (database " + AgentArgs.toLine(database) + ")";
        }
        DbFamily family = DbFamily.of(container);
        return AgentSql.run(monitor, container, database, AgentSql.Mode.METADATA, (connection, runner) -> {
            QName name = resolve(connection, family, table);
            if (name.catalog() == null && name.schema() != null) {
                name = new QName(currentDatabase(connection, family), name.schema(), name.name());
            }
            return AgentArgs.toLine(name.quoted(dataSource));
        });
    }

    /**
     * {@link #describeTable} for the table that the call writes on its own connection. The executor asks for it again after the
     * user's answer: a name that is another one then is refused with both names, for the user moved the shared session.
     */
    @NotNull
    static String describeTarget(@NotNull AIToolCallContext context, @Nullable String database, @NotNull String table)
        throws DBException {
        // Asked of the context: a call shown without the data source is connected by the executor once the user allowed it
        boolean connected = context.getDataSource() != null;
        String target = describeTable(context.getMonitor(), AgentTool.requireConnection(context), database, table);
        if (connected) {
            if (context.getJudgedSource() instanceof String shown && !shown.equals(target)) {
                throw new AIToolArgumentException("Refused, nothing ran: the user allowed a change of " + shown + ", but the session was " +
                    "moved to another database or schema while the user was asked, and the call would now change " + target +
                    ". Name the database in the call, or call the tool again to show the user the current table");
            }
            context.setJudgedSource(target);
        }
        return target;
    }

    /**
     * The line of the question that names the database a statement runs in, or an empty text. For the servers where a name
     * without one hides it: the statement says at most the schema. MySQL, MariaDB and Oracle have no level above it.
     */
    @NotNull
    static String describeDatabase(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments) throws DBException {
        DBPDataSourceContainer container = context.getConnection();
        if (container == null || DbFamily.of(container) != DbFamily.SQLSERVER && DbFamily.of(container) != DbFamily.POSTGRESQL) {
            return "";
        }
        String database = AgentArgs.getString(arguments, "database");
        // No connection is opened for the question
        String name = container.getDataSource() == null ? database
            : AgentSql.getCallDatabase(context.getMonitor(), container, database);
        return name == null ? "" : "-- database: " + AgentArgs.toLine(name) + "\n";
    }

    @Nullable
    static String currentSchema(@NotNull Connection connection) {
        try {
            return connection.getSchema();
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * Unquotes a quoted part, in which a closing quote is written twice; changes the case of an unquoted one as the database
     * stores it.
     */
    @NotNull
    static String normalize(@NotNull DatabaseMetaData meta, @NotNull String part) throws SQLException, AIToolArgumentException {
        String p = part.strip();
        if (p.length() >= 2 && (p.startsWith("\"") && p.endsWith("\"") || p.startsWith("[") && p.endsWith("]") ||
            p.startsWith("`") && p.endsWith("`"))) {
            String close = p.substring(p.length() - 1);
            if (isMalformed(p, new String[] {p.substring(0, 1), close})) {
                throw malformed(part);
            }
            return p.substring(1, p.length() - 1).replace(close + close, close);
        }
        if (meta.storesUpperCaseIdentifiers()) {
            return p.toUpperCase(Locale.ROOT);
        }
        if (meta.storesLowerCaseIdentifiers()) {
            return p.toLowerCase(Locale.ROOT);
        }
        return p;
    }

    @NotNull
    static List<String> split(@NotNull String text) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        String name = text.strip();
        char quote = 0;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (quote != 0) {
                current.append(c);
                if (c == quote) {
                    if (i + 1 < name.length() && name.charAt(i + 1) == quote) {
                        // Written twice: a character of the name
                        current.append(quote);
                        i++;
                    } else {
                        quote = 0;
                    }
                }
            } else if (c == '"' || c == '`') {
                quote = c;
                current.append(c);
            } else if (c == '[') {
                quote = ']';
                current.append(c);
            } else if (c == '.') {
                parts.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        if (!current.isEmpty()) {
            parts.add(current.toString());
        }
        return parts;
    }

    /**
     * Escapes {@code _} and {@code %} for a DatabaseMetaData name pattern.
     */
    @Nullable
    static String pattern(@NotNull DatabaseMetaData meta, @Nullable String name) throws SQLException {
        if (name == null) {
            return null;
        }
        String escape = meta.getSearchStringEscape();
        if (escape == null || escape.isEmpty()) {
            return name;
        }
        return JDBCUtils.escapeWildCards(meta, name, escape);
    }
}
