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
import com.seizia.chromite.ext.mysql.model.MySQLNarrowedColumn;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.ai.agent.AIToolArgumentException;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The statement that changes the type of a column and leaves the rest of the column as it is.
 *
 * 설계: 서버는 형식을 바꾸는 문장에 없는 것을 말없이 지운다. SQL Server는 NOT NULL·정렬 규칙·SPARSE·가림(MASKED)·XML 스키마를, MySQL과 MariaDB는 열 정의
 * 전체를, PostgreSQL은 정렬 규칙·STORAGE·COMPRESSION을, Oracle은 길이의 단위(CHAR)를 지운다. 그래서 열을 서버에서 읽어 호출이 말하지 않은 것을 문장에 다시 쓴다.
 * <ul>
 *     <li>모델 객체가 아니라 카탈로그를 읽는다. 에이전트가 방금 바꾼 열은 모델이 모른다.</li>
 *     <li>MySQL과 MariaDB는 {@code SHOW CREATE TABLE}의 열 줄에서 형식만 바꾼다. 아는 속성만 모아 다시 쓰면 모르는 속성(새 버전의 것)이 사라진다.</li>
 *     <li>읽을 수 없거나 새 형식과 함께 쓸 수 없는 것이 있으면 문장을 만들지 않고 무엇을 잃는지 알린다.</li>
 *     <li>형식의 일부는 지키지 않는다: 글자가 아닌 형식에서 정렬 규칙과 문자 집합, UNSIGNED, xml이 아닌 형식에서 XML 스키마.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-28 새로 만듦 (작업 1077, docs/chromite/ai-agent.md "열 형식 바꾸기")
 * - 2026-12-28 MySQL과 MariaDB가 값을 바꿔 저장할 행이 있으면 거절함({@link #checkRows}): 서버는 경고만 하고 도구는 성공이라고 답했다 (작업 1104,
 *   docs/chromite/mysql-narrowed-columns.md)
 * - 2027-01-02 열 이름을 {@link AgentNames#getName}으로 읽어 따옴표로 싼 이름도 받음 (작업 1447, docs/chromite/ai-agent.md "문장에 들어가는 이름과 글")
 * - 2027-01-02 Oracle에서 열이 이미 그런 NULL·NOT NULL은 적지 않음({@link #isOracleNullability}): 서버가 문장 전체를 거절했다 (작업 1440,
 *   docs/chromite/ai-agent.md "열 형식 바꾸기")
 */
final class ColumnTypeChange {

    // The check of the type lets it through
    private static final Pattern NULLABILITY = Pattern.compile("(?i) (not +)?null$");
    private static final Pattern COLLATE = Pattern.compile("(?i)\\b(collate|character set) (\\w+)");
    private static final Pattern SQLSERVER_TEXT = Pattern.compile("n?(var)?char|n?text|(national )?char(acter)?( varying)?|national text");
    private static final Pattern MYSQL_TEXT = Pattern.compile("(var)?char|character( varying)?|(tiny|medium|long)?text");
    // Their character set is UTF-8, whatever the table has
    private static final Pattern MYSQL_NATIONAL_TEXT = Pattern.compile("national .*|n(var)?char.*");
    private static final Pattern MYSQL_SPATIAL = Pattern.compile(
        "geometry|point|linestring|polygon|multipoint|multilinestring|multipolygon|geometrycollection|geomcollection");
    // MySQL takes only an expression as the DEFAULT of these
    private static final Pattern MYSQL_WITHOUT_DEFAULT = Pattern.compile("(tiny|medium|long)?(text|blob)|json|" + MYSQL_SPATIAL.pattern());
    private static final Pattern MYSQL_NOW = Pattern.compile("(?i)(current_timestamp|now|localtimestamp|localtime)(\\(\\d*\\))?");
    private static final Pattern MYSQL_HIDING_MODE = Pattern.compile("NO_FIELD_OPTIONS|MYSQL323|MYSQL40");
    private static final Pattern ORACLE_TEXT_LENGTH = Pattern.compile("(?i)((?:varchar2?|char|character)(?: varying)?\\s*\\(\\s*\\d+)\\s*\\)");
    private static final Pattern WORD = Pattern.compile("[\\w$.]+");

    private final Connection connection;
    private final DBPDataSource dataSource;
    private final AgentNames.QName table;
    private final String column;
    private final String type;
    // The type without its length, lower case
    private final String typeName;
    @Nullable
    private final Boolean nullable;

    private ColumnTypeChange(
        @NotNull Connection connection,
        @NotNull DBPDataSource dataSource,
        @NotNull AgentNames.QName table,
        @NotNull String column,
        @NotNull String type,
        @Nullable Boolean nullable
    ) throws AIToolArgumentException {
        this.connection = connection;
        this.dataSource = dataSource;
        this.table = table;
        this.column = AgentNames.getName(dataSource, column);
        Matcher nullability = NULLABILITY.matcher(type);
        boolean named = nullability.find();
        this.type = named ? type.substring(0, nullability.start()).strip() : type;
        this.typeName = COLLATE.matcher(this.type).replaceAll("").replaceFirst("\\(.*", "").strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        this.nullable = nullable == null && named ? Boolean.valueOf(nullability.group(1) == null) : nullable;
    }

    /**
     * @param type     the new type as the call names it; it can name a character set or a collation too
     * @param nullable null keeps it
     * @throws AIToolArgumentException if something of the column can't be read or can't go with the new type
     */
    @NotNull
    static String generate(
        @NotNull Connection connection,
        @NotNull DBPDataSource dataSource,
        @NotNull DbFamily family,
        @NotNull AgentNames.QName table,
        @NotNull String column,
        @NotNull String type,
        @Nullable Boolean nullable
    ) throws SQLException, AIToolArgumentException {
        ColumnTypeChange change = new ColumnTypeChange(connection, dataSource, table, column, type, nullable);
        String quotedColumn = AgentNames.identifier(dataSource, column);
        return "ALTER TABLE " + table.quoted(dataSource) + switch (family) {
            case SQLSERVER -> " ALTER COLUMN " + quotedColumn + " " + change.getSQLServerDefinition();
            case MYSQL, MARIADB -> " MODIFY COLUMN " + quotedColumn + " " + change.getMySQLDefinition(family == DbFamily.MARIADB);
            case ORACLE -> " MODIFY (" + quotedColumn + " " + change.getOracleDefinition() + ")";
            case POSTGRESQL -> " ALTER COLUMN " + quotedColumn + " TYPE " + change.getPostgreDefinition("ALTER COLUMN " + quotedColumn);
            default -> " ALTER COLUMN " + quotedColumn + " TYPE " + change.type + change.getNullChange("ALTER COLUMN " + quotedColumn);
        };
    }

    /**
     * Refuses to run a text with backslashes in a session that reads them as ordinary characters: the statement is made in
     * another session, and a comment or DEFAULT would change.
     */
    static void checkSession(@NotNull Connection connection, @NotNull DbFamily family, @NotNull List<String> statements)
        throws SQLException, AIToolArgumentException {
        if ((family == DbFamily.MYSQL || family == DbFamily.MARIADB) && statements.stream().anyMatch(s -> s.indexOf('\\') >= 0)
            && getSqlMode(connection).contains("NO_BACKSLASH_ESCAPES")) {
            throw new AIToolArgumentException("The session's sql_mode has NO_BACKSLASH_ESCAPES, which changes the backslashes in the column's "
                + "DEFAULT or COMMENT. Nothing was run.");
        }
    }

    /**
     * Refuses a change with which MySQL or MariaDB would store something else for a row and only warn. Asked in the session
     * that runs the statement: its sql_mode decides. The refusal names the column and the type, and no value of a row: the
     * user was asked about a change, not about showing data to the model.
     */
    static void checkRows(
        @NotNull AgentSql.Runner runner,
        @NotNull Connection connection,
        @NotNull DBPDataSource dataSource,
        @NotNull DbFamily family,
        @NotNull AgentNames.QName table,
        @NotNull String column,
        @NotNull String type,
        @Nullable Boolean nullable
    ) throws SQLException, AIToolArgumentException {
        if (family != DbFamily.MYSQL && family != DbFamily.MARIADB) {
            return;
        }
        ColumnTypeChange change = new ColumnTypeChange(connection, dataSource, table, column, type, nullable);
        String schema = table.catalog();
        if (schema == null) {
            return;
        }
        boolean begins = !connection.getAutoCommit() && !AgentSql.isTransactionOpen(dataSource, connection);
        boolean required = Boolean.FALSE.equals(change.nullable);
        MySQLNarrowedColumn narrowed = MySQLNarrowedColumn.read(
            runner.getSession(), family == DbFamily.MARIADB, schema, table.name(), column, change.type, change.getMySQLCharset(schema), required);
        if (narrowed != null && narrowed.hasLosingRow(runner.getSession())) {
            if (begins) {
                // The transaction of our reading alone, which would keep the table locked
                connection.rollback();
            }
            throw new AIToolArgumentException("Column '" + column + "' of " + table.display() + " has at least one value that "
                + change.type + (required ? " NOT NULL" : "") + " can't hold. With the sql_mode of this session the server would store "
                + "something else and report success. Nothing was run: tell the user.");
        }
    }

    /**
     * The character set of the column after the change, null for the one of the table.
     */
    @Nullable
    private String getMySQLCharset(@NotNull String schema) throws SQLException {
        String collation = null;
        Matcher named = COLLATE.matcher(type);
        while (named.find()) {
            if (!named.group(1).equalsIgnoreCase("collate")) {
                return named.group(2).toLowerCase(Locale.ROOT);
            }
            collation = named.group(2);
        }
        if (collation != null) {
            return queryString("SELECT CHARACTER_SET_NAME FROM information_schema.COLLATIONS WHERE COLLATION_NAME = ?", collation);
        }
        if (MYSQL_NATIONAL_TEXT.matcher(typeName).matches()) {
            return "utf8mb3";
        }
        return !MYSQL_TEXT.matcher(typeName).matches() ? null : queryString(
            "SELECT CHARACTER_SET_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? AND COLUMN_NAME = ?",
            schema, table.name(), column);
    }

    @NotNull
    private AIToolArgumentException refuse(@NotNull String kept, @NotNull String reason) {
        return new AIToolArgumentException("Column '" + column + "' of " + table.display() + " would lose " + kept + ": " + reason
            + ". Nothing was run; use runSql if the loss is wanted.");
    }

    @NotNull
    private AIToolArgumentException unknownColumn() {
        return new AIToolArgumentException("Can't read column '" + column + "' of " + table.display() + ", so what the change would lose is "
            + "unknown. Nothing was run.");
    }

    private boolean namesCollation() {
        return COLLATE.matcher(type).find();
    }

    // ------------------------------------------------------------------ SQL Server

    @NotNull
    private String getSQLServerDefinition() throws SQLException, AIToolArgumentException {
        String sys = (table.catalog() == null ? "" : AgentNames.quote(dataSource, table.catalog()) + ".") + "sys.";
        long tableId;
        long columnId;
        long xmlCollectionId;
        boolean notNull;
        boolean sparse;
        boolean masked;
        boolean document;
        String collation;
        // All columns: those of later server versions are not there in an earlier one
        try (PreparedStatement statement = connection.prepareStatement(
            "SELECT * FROM " + sys + "columns WHERE object_id = OBJECT_ID(?) AND name = ?")) {
            statement.setString(1, table.quoted(dataSource));
            statement.setString(2, column);
            try (ResultSet row = statement.executeQuery()) {
                if (!row.next()) {
                    throw unknownColumn();
                }
                tableId = row.getLong("object_id");
                columnId = row.getLong("column_id");
                notNull = !row.getBoolean("is_nullable");
                collation = row.getString("collation_name");
                xmlCollectionId = JDBCUtils.safeGetLong(row, "xml_collection_id");
                document = JDBCUtils.safeGetBoolean(row, "is_xml_document");
                sparse = JDBCUtils.safeGetBoolean(row, "is_sparse");
                masked = JDBCUtils.safeGetBoolean(row, "is_masked");
                if (JDBCUtils.safeGetInt(row, "encryption_type") != 0) {
                    throw refuse("its encryption (Always Encrypted)", "this tool can't write it");
                }
            }
        }
        StringBuilder sql = new StringBuilder(type);
        if (xmlCollectionId != 0 && typeName.equals("xml")) {
            String schema = queryString("SELECT QUOTENAME(s.name) + '.' + QUOTENAME(x.name) FROM " + sys + "xml_schema_collections x JOIN "
                + sys + "schemas s ON s.schema_id = x.schema_id WHERE x.xml_collection_id = ?", xmlCollectionId);
            if (CommonUtils.isEmpty(schema)) {
                throw refuse("its XML schema collection", "it can't be read");
            }
            sql.append('(').append(document ? "DOCUMENT " : "").append(schema).append(')');
        }
        if (collation != null && !namesCollation() && !collation.equals(queryString(
            "SELECT CAST(DATABASEPROPERTYEX(COALESCE(?, DB_NAME()), 'Collation') AS nvarchar(128))", table.catalog()))) {
            if (SQLSERVER_TEXT.matcher(typeName).matches()) {
                sql.append(" COLLATE ").append(collation);
            } else if (queryString("SELECT name FROM " + sys + "types WHERE name = ? AND user_type_id <> system_type_id"
                + " AND system_type_id IN (167, 175, 231, 239)", typeName) != null) {
                // char, varchar, nchar and nvarchar under another name, such as sysname
                throw refuse("its collation " + collation, "SQL Server takes no COLLATE with the type " + type + "; name the type it stands for");
            }
        }
        if (sparse) {
            if (Boolean.FALSE.equals(nullable)) {
                throw refuse("SPARSE", "a sparse column can't be NOT NULL");
            }
            sql.append(" SPARSE");
        }
        if (masked) {
            String function = queryString("SELECT masking_function FROM " + sys + "masked_columns WHERE object_id = ? AND column_id = ?",
                tableId, columnId);
            if (CommonUtils.isEmpty(function)) {
                throw refuse("its data mask", "the masking function can't be read");
            }
            // The server keeps the function as the body of a string literal, with its quotes doubled
            sql.append(" MASKED WITH (FUNCTION = '").append(function).append("')");
        }
        return sql.append((nullable == null ? notNull : !nullable) ? " NOT NULL" : " NULL").toString();
    }

    // ------------------------------------------------------------------ PostgreSQL

    @NotNull
    private String getPostgreDefinition(@NotNull String alterColumn) throws SQLException, AIToolArgumentException {
        int version = connection.getMetaData().getDatabaseMajorVersion() * 100 + connection.getMetaData().getDatabaseMinorVersion();
        if (version < 901) {
            // No collations and no compression yet (Redshift too)
            return type + getNullChange(alterColumn);
        }
        String storage;
        String compression;
        String collation;
        try (PreparedStatement statement = connection.prepareStatement(
            "SELECT CASE WHEN a.attstorage <> t.typstorage THEN CAST(a.attstorage AS text) END, "
                + (version >= 1400 ? "CAST(a.attcompression AS text)" : "''")
                + ", CASE WHEN a.attcollation <> t.typcollation THEN (SELECT quote_ident(n.nspname) || '.' || quote_ident(c.collname)"
                + " FROM pg_catalog.pg_collation c JOIN pg_catalog.pg_namespace n ON n.oid = c.collnamespace WHERE c.oid = a.attcollation) END"
                + " FROM pg_catalog.pg_attribute a JOIN pg_catalog.pg_type t ON t.oid = a.atttypid"
                + " WHERE a.attrelid = CAST(? AS regclass) AND a.attname = ? AND a.attnum > 0 AND NOT a.attisdropped")) {
            statement.setString(1, table.quoted(dataSource));
            statement.setString(2, column);
            try (ResultSet row = statement.executeQuery()) {
                if (!row.next()) {
                    throw unknownColumn();
                }
                storage = row.getString(1);
                compression = CommonUtils.notEmpty(row.getString(2));
                collation = row.getString(3);
            }
        }
        StringBuilder sql = new StringBuilder(type);
        StringBuilder changes = new StringBuilder(getNullChange(alterColumn));
        if (storage != null || !compression.isEmpty() || collation != null && !namesCollation()) {
            try (PreparedStatement statement = connection.prepareStatement(
                "SELECT CAST(typstorage AS text), typcollation <> 0 FROM pg_catalog.pg_type WHERE oid = CAST(? AS regtype)")) {
                statement.setString(1, COLLATE.matcher(type).replaceAll("").strip());
                try (ResultSet row = statement.executeQuery()) {
                    // PLAIN by default: a type of fixed length, which has no other storage
                    boolean stored = row.next() && !"p".equals(row.getString(1));
                    if (collation != null && !namesCollation() && row.getBoolean(2)) {
                        sql.append(" COLLATE ").append(collation);
                    }
                    if (stored && storage != null && !storage.equals(row.getString(1))) {
                        changes.append(", ").append(alterColumn).append(" SET STORAGE ").append(switch (storage) {
                            case "p" -> "PLAIN";
                            case "e" -> "EXTERNAL";
                            case "m" -> "MAIN";
                            case "x" -> "EXTENDED";
                            default -> throw refuse("its storage '" + storage + "'", "it isn't known");
                        });
                    }
                    if (stored && !compression.isEmpty()) {
                        changes.append(", ").append(alterColumn).append(" SET COMPRESSION ").append(switch (compression) {
                            case "p" -> "pglz";
                            case "l" -> "lz4";
                            default -> throw refuse("its compression '" + compression + "'", "it isn't known");
                        });
                    }
                }
            }
        }
        return sql.append(changes).toString();
    }

    @NotNull
    private String getNullChange(@NotNull String alterColumn) {
        return nullable == null ? "" : ", " + alterColumn + (nullable ? " DROP NOT NULL" : " SET NOT NULL");
    }

    // ------------------------------------------------------------------ Oracle

    /**
     * MODIFY keeps the rest of the column. A length without a unit counts in the session's unit, not in the column's.
     */
    @NotNull
    private String getOracleDefinition() throws SQLException, AIToolArgumentException {
        String definition = type;
        Matcher length = ORACLE_TEXT_LENGTH.matcher(type);
        if (length.matches()) {
            try (PreparedStatement statement = connection.prepareStatement(
                "SELECT CASE WHEN DATA_TYPE IN ('VARCHAR2', 'CHAR') THEN CHAR_USED END FROM ALL_TAB_COLS"
                    + " WHERE OWNER = NVL(?, SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA')) AND TABLE_NAME = ? AND COLUMN_NAME = ?")) {
                statement.setString(1, table.schema());
                statement.setString(2, table.name());
                statement.setString(3, column);
                try (ResultSet row = statement.executeQuery()) {
                    if (!row.next()) {
                        throw unknownColumn();
                    }
                    String unit = row.getString(1);
                    if (unit != null) {
                        definition = length.group(1) + ("C".equals(unit) ? " CHAR)" : " BYTE)");
                    }
                }
            }
        }
        return definition + (nullable == null || isOracleNullability(nullable) ? "" : nullable ? " NULL" : " NOT NULL");
    }

    /**
     * Whether the column is as asked already, which makes NULL or NOT NULL in its MODIFY an error (ORA-01451, ORA-01442). A column of
     * the primary key is listed as NOT NULL without the CHECK of one that is NOT NULL by itself, and it takes a NOT NULL of its own; one
     * whose CHECK is disabled is listed as nullable, and takes NULL.
     */
    private boolean isOracleNullability(boolean nullable) throws SQLException, AIToolArgumentException {
        boolean listedNullable;
        try (PreparedStatement statement = connection.prepareStatement(
            "SELECT NULLABLE FROM ALL_TAB_COLS"
                + " WHERE OWNER = NVL(?, SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA')) AND TABLE_NAME = ? AND COLUMN_NAME = ?")) {
            statement.setString(1, table.schema());
            statement.setString(2, table.name());
            statement.setString(3, column);
            try (ResultSet row = statement.executeQuery()) {
                if (!row.next()) {
                    throw unknownColumn();
                }
                listedNullable = "Y".equals(row.getString(1));
            }
        }
        if (listedNullable != nullable) {
            return false;
        }
        boolean ownNotNull = false;
        try (PreparedStatement statement = connection.prepareStatement(
            "SELECT C.SEARCH_CONDITION FROM ALL_CONS_COLUMNS K JOIN ALL_CONSTRAINTS C"
                + " ON C.OWNER = K.OWNER AND C.CONSTRAINT_NAME = K.CONSTRAINT_NAME"
                + " WHERE K.OWNER = NVL(?, SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA')) AND K.TABLE_NAME = ? AND K.COLUMN_NAME = ?"
                + " AND C.CONSTRAINT_TYPE = 'C'")) {
            statement.setString(1, table.schema());
            statement.setString(2, table.name());
            statement.setString(3, column);
            try (ResultSet row = statement.executeQuery()) {
                while (row.next()) {
                    ownNotNull |= ("\"" + column + "\" IS NOT NULL").equals(row.getString(1));
                }
            }
        }
        return ownNotNull != nullable;
    }

    // ------------------------------------------------------------------ MySQL, MariaDB

    /**
     * A piece of the column's line: a word, a quoted text, a comment or a group in parentheses.
     *
     * @param joined without a space before it, such as the length of a type or the text of {@code b'101'}
     */
    private record Token(@NotNull String text, boolean joined) {
        boolean is(@NotNull String word) {
            return text.equalsIgnoreCase(word);
        }
    }

    @NotNull
    private String getMySQLDefinition(boolean mariaDB) throws SQLException, AIToolArgumentException {
        List<Token> tokens = readMySQLColumn();
        String oldType = tokens.getFirst().text().toLowerCase(Locale.ROOT);
        int i = 1;
        while (i < tokens.size() && (tokens.get(i).joined() || tokens.get(i).is("unsigned") || tokens.get(i).is("zerofill"))) {
            i++;
        }
        StringBuilder head = new StringBuilder(type);
        if (mariaDB && MYSQL_SPATIAL.matcher(oldType).matches()) {
            // SHOW CREATE TABLE doesn't tell it
            String reference = queryString("SELECT SRID FROM information_schema.GEOMETRY_COLUMNS"
                + " WHERE G_TABLE_SCHEMA = ? AND G_TABLE_NAME = ? AND G_GEOMETRY_COLUMN = ?", table.catalog(), table.name(), column);
            if (reference != null && !reference.equals("0")) {
                if (!MYSQL_SPATIAL.matcher(typeName).matches()) {
                    throw refuse("REF_SYSTEM_ID=" + reference, "the type " + type + " doesn't take it");
                }
                head.append(" REF_SYSTEM_ID=").append(reference);
            }
        }
        boolean keepCharset = MYSQL_TEXT.matcher(typeName).matches() && !namesCollation();
        boolean generated = false;
        boolean hasNull = false;
        boolean headOpen = true;
        StringBuilder tail = new StringBuilder();
        while (i < tokens.size()) {
            Token token = tokens.get(i);
            Token next = i + 1 < tokens.size() ? tokens.get(i + 1) : new Token("", false);
            int end = i + 1;
            boolean kept = true;
            String text = null;
            if (token.is("CHARACTER") && next.is("SET")) {
                end = i + 3;
                kept = keepCharset;
            } else if (token.is("COLLATE")) {
                end = i + 2;
                kept = keepCharset;
            } else if (token.is("NOT") && next.is("NULL")) {
                end = i + 2;
                kept = !Boolean.TRUE.equals(nullable);
                hasNull |= kept;
                headOpen = false;
            } else if (token.is("NULL")) {
                kept = !Boolean.FALSE.equals(nullable);
                hasNull |= kept;
                headOpen = false;
            } else if (token.is("DEFAULT") || token.is("ON") && next.is("UPDATE")) {
                int value = token.is("DEFAULT") ? i + 1 : i + 2;
                end = value + 1;
                while (end < tokens.size() && tokens.get(end).joined()) {
                    end++;
                }
                String valueText = join(tokens, value, end).strip();
                kept = !(Boolean.FALSE.equals(nullable) && valueText.equalsIgnoreCase("NULL"));
                if (!mariaDB && !valueText.equalsIgnoreCase("NULL") && !valueText.startsWith("(")
                    && MYSQL_WITHOUT_DEFAULT.matcher(typeName).matches()) {
                    throw refuse(join(tokens, i, end).strip(), "MySQL takes no such value with the type " + type);
                }
                if (MYSQL_NOW.matcher(valueText).matches() && (typeName.equals("timestamp") || typeName.equals("datetime"))) {
                    // The server refuses another precision than the type's
                    int length = type.indexOf('(');
                    text = join(tokens, i, value) + " CURRENT_TIMESTAMP" + (length < 0 ? "" : type.substring(length));
                }
                headOpen = false;
            } else if (token.is("GENERATED") || token.is("AS")) {
                generated = true;
                headOpen = false;
            } else if (!token.text().startsWith("/*")) {
                headOpen = false;
            }
            if (end > tokens.size()) {
                throw unknownColumn();
            }
            if (kept) {
                (headOpen ? head : tail).append(text != null ? text : join(tokens, i, end));
            }
            i = end;
        }
        if (!hasNull) {
            if (Boolean.FALSE.equals(nullable)) {
                (generated ? tail : head).append(" NOT NULL");
            } else if (!generated) {
                // Written too: without it an old server makes a timestamp NOT NULL
                head.append(" NULL");
            }
        }
        return head.append(tail).toString();
    }

    @NotNull
    private static String join(@NotNull List<Token> tokens, int from, int to) {
        StringBuilder text = new StringBuilder();
        for (Token token : tokens.subList(Math.min(from, tokens.size()), Math.min(to, tokens.size()))) {
            text.append(token.joined() ? "" : " ").append(token.text());
        }
        return text.toString();
    }

    @NotNull
    private static String getSqlMode(@NotNull Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement(); ResultSet row = statement.executeQuery("SELECT @@sql_mode")) {
            return row.next() ? CommonUtils.notEmpty(row.getString(1)) : "";
        }
    }

    /**
     * What the server's CREATE statement has after the name of the column.
     */
    @NotNull
    private List<Token> readMySQLColumn() throws SQLException, AIToolArgumentException {
        String mode = getSqlMode(connection);
        if (MYSQL_HIDING_MODE.matcher(mode).find()) {
            throw refuse("attributes that the server doesn't tell", "the session's sql_mode is " + mode);
        }
        String ddl;
        try (Statement statement = connection.createStatement();
             ResultSet row = statement.executeQuery("SHOW CREATE TABLE " + table.quoted(dataSource))) {
            ddl = row.next() ? CommonUtils.notEmpty(row.getString(2)) : "";
        }
        if (mode.contains("NO_BACKSLASH_ESCAPES") && ddl.indexOf('\\') >= 0) {
            throw refuse("a text with backslashes, which means something else in another session", "the session's sql_mode is " + mode);
        }
        int position = 0;
        while (position < ddl.length() && ddl.charAt(position) != '(') {
            position = skip(ddl, position);
        }
        position++;
        while (position < ddl.length()) {
            List<Token> tokens = new ArrayList<>();
            boolean joined = false;
            while (position < ddl.length() && ddl.charAt(position) != ',' && ddl.charAt(position) != ')') {
                if (Character.isWhitespace(ddl.charAt(position))) {
                    joined = false;
                    position++;
                } else {
                    int end = skip(ddl, position);
                    tokens.add(new Token(ddl.substring(position, end), joined));
                    joined = true;
                    position = end;
                }
            }
            if (tokens.size() > 1 && (tokens.getFirst().text().equalsIgnoreCase("`" + column.replace("`", "``") + "`")
                || tokens.getFirst().text().equalsIgnoreCase('"' + column.replace("\"", "\"\"") + '"'))) {
                tokens.removeFirst();
                if (mode.contains("ANSI_QUOTES") && tokens.stream().anyMatch(token -> token.text().indexOf('"') >= 0)) {
                    // A name here, a text in a session without this mode
                    throw refuse("an expression that means something else in another session", "the session's sql_mode is " + mode);
                }
                return tokens;
            }
            if (position >= ddl.length() || ddl.charAt(position) == ')') {
                break;
            }
            position++;
        }
        throw unknownColumn();
    }

    /**
     * The end of the piece that starts at a position: a quoted text, a comment, a group in parentheses, a word or a character.
     */
    private static int skip(@NotNull String text, int start) {
        char first = text.charAt(start);
        int i = start + 1;
        if (first == '\'' || first == '"' || first == '`') {
            while (i < text.length()) {
                char c = text.charAt(i);
                if (c == '\\' && first != '`') {
                    i++;
                } else if (c == first) {
                    if (i + 1 >= text.length() || text.charAt(i + 1) != first) {
                        return i + 1;
                    }
                    i++;
                }
                i++;
            }
            return text.length();
        }
        if (first == '(' || text.startsWith("/*", start)) {
            String close = first == '(' ? ")" : "*/";
            i = first == '(' ? i : start + 2;
            while (i < text.length() && !text.startsWith(close, i)) {
                i = skip(text, i);
            }
            return Math.min(i + close.length(), text.length());
        }
        Matcher word = WORD.matcher(text).region(start, text.length());
        return word.lookingAt() ? word.end() : i;
    }

    @Nullable
    private String queryString(@NotNull String sql, @Nullable Object... parameters) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                if (parameters[i] instanceof Long number) {
                    statement.setLong(i + 1, number);
                } else {
                    statement.setString(i + 1, (String) parameters[i]);
                }
            }
            try (ResultSet row = statement.executeQuery()) {
                return row.next() ? row.getString(1) : null;
            }
        }
    }
}
