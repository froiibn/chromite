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
package com.seizia.chromite.model.sql.exec;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Undo scripts of MySQL 8.0.19 and later and MariaDB 10.5 and later.
 *
 * 설계:
 * <ul>
 *     <li>ASCII가 아닌 글과 역슬래시가 있는 글은 {@code _utf8mb4 X'…'}로 쓴다. 따옴표 안의 글은 {@code character_set_client}(SET NAMES)와
 *     {@code sql_mode}(NO_BACKSLASH_ESCAPES)에 따라 달라진다.</li>
 *     <li>TIMESTAMP는 UTC로 쓴다. 세션의 시간대로 쓰면 서머타임이 끝나는 한 시간이 두 가지로 읽힌다. MySQL은 시간대가 붙은 리터럴
 *     ({@code '… +00:00'})을 읽고, MariaDB는 읽지 못하므로 문장 하나에만 듣는 {@code SET STATEMENT time_zone = '+00:00' FOR}를 앞에 붙인다.</li>
 *     <li>{@code ON UPDATE CURRENT_TIMESTAMP} 열은 사용자의 SET에 없어도 문장이 바꾸고, 되돌리는 UPDATE도 다시 바꾼다. 그래서 원래 값을 함께 넣는다.</li>
 *     <li>세션 설정 가운데 읽는 값이나 스크립트의 뜻을 바꾸는 것({@link #checkSession})이 있으면 만들지 않는다. 서버가 말없이 글자를 {@code ?}로
 *     바꾸거나, 행을 덜 보내거나, 키를 숨긴다.</li>
 *     <li>임시 테이블은 같은 이름의 테이블을 가리지만 {@code information_schema}에 없다. {@code SHOW CREATE TABLE}이 문장과 같은 테이블을 보여 준다.</li>
 *     <li>{@code version()}으로 다른 제품(TiDB, OceanBase, Doris 등)을 거른다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (docs/chromite/undo-script.md)
 * - 2026-12-26 결과 문자 집합, {@code sql_select_limit}, {@code sql_mode}, 숨긴 기본 키를 확인: 글자를 잃은 스크립트가 만들어지거나 틀린 이유가
 *   보였다. 자기 참조의 ON UPDATE 동작을 읽음
 * - 2026-12-27 조인은 MySQL의 TIMESTAMP 키로 행을 잇지 않음({@link #isEqualOnlyToItself}) (작업 765)
 * - 2026-12-27 결과 표의 저장이 쓸 자동 증가 열, 롤백되지 않는 엔진, 시간대를 정한 DELETE (작업 766)
 * - 2026-12-27 테이블을 가리키는 외래 키를 읽음 (작업 768)
 * - 2026-12-27 {@link #writeText}를 데이터 비교({@link SQLDataCompareMySQL})도 씀 (작업 833)
 * - 2026-12-27 {@code foreign_key_checks}가 꺼진 세션인지를 외래 키를 읽는 것과 나눔 (작업 833)
 */
final class SQLUndoTableMySQL extends SQLUndoTable {

    private static final Pattern VERSION = Pattern.compile("(\\d+)\\.(\\d+)\\.(\\d+).*", Pattern.DOTALL);
    private static final Pattern OTHER_PRODUCT = Pattern.compile(
        "tidb|oceanbase|doris|starrocks|vitess|singlestore|memsql|polardb|columnstore|xpand|clickhouse|manticore|dolt|databend",
        Pattern.CASE_INSENSITIVE);
    /**
     * The character set of what the server sends. NULL sends every value in the character set of its column.
     */
    static final String RESULT_CHARSET_VARIABLE = "character_set_results";
    /**
     * The one that holds every character.
     */
    static final String RESULT_CHARSET = "utf8mb4";
    private static final String HIDDEN_KEY_VARIABLE = "show_gipk_in_create_table_and_information_schema";
    private static final BigDecimal NO_SELECT_LIMIT = new BigDecimal("18446744073709551615");

    private static final Set<String> ENGINES = Set.of("INNODB", "MYISAM", "ARIA", "MEMORY");
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ENGLISH);

    private boolean mariaDb;
    // Quoted names
    private final Set<String> timestamps = new HashSet<>();

    @Override
    void load(@NotNull Reader reader, @NotNull SQLAffectedRowsQuery.Target target) throws DBException {
        checkNames(target.parts(), 2);
        String[] server = readRow(reader, "SELECT version(), @@version_comment, database()");
        Matcher version = VERSION.matcher(server[0] == null ? "" : server[0]);
        String comment = server[1] == null ? "" : server[1];
        if (!version.matches() || OTHER_PRODUCT.matcher(server[0] + " " + comment).find()) {
            throw refuseDatabase();
        }
        mariaDb = server[0].contains("MariaDB");
        long number = toInt(version.group(1)) * 1_000_000L + toInt(version.group(2)) * 1000L + toInt(version.group(3));
        if (mariaDb ? number < 10_005_000 : number < 8_000_019 || !comment.matches("(?s).*(MySQL|Percona|Source distribution).*")) {
            throw refuseDatabase();
        }
        boolean keysHidden = checkSession(reader);
        String[] definition = readRow(reader, "SHOW CREATE TABLE " + target.name());
        if (definition.length != 2 || definition[1] == null || !definition[1].startsWith("CREATE TABLE ")) {
            throw refuseTable();
        }
        String schema = target.parts().size() == 2 ? target.parts().getFirst().text() : server[2];
        if (schema == null) {
            throw refuseTable();
        }
        String[] table = selectTable(reader.read("SELECT TABLE_SCHEMA, TABLE_NAME, TABLE_TYPE, ENGINE FROM information_schema.TABLES"
            + " WHERE TABLE_SCHEMA = " + writeText(schema) + " AND TABLE_NAME = " + writeText(target.parts().getLast().text())),
            schema, target.parts().getLast().text());
        if (!"BASE TABLE".equals(table[2]) || table[3] == null || !ENGINES.contains(table[3].toUpperCase(Locale.ENGLISH))) {
            throw refuseTable();
        }
        // The others keep the rows changed before the error
        failureMayChange = !"INNODB".equalsIgnoreCase(table[3]);
        transactional = !failureMayChange;
        database = table[0];
        name = table[1];
        checkWrittenName(database);
        checkWrittenName(name);
        parts = List.of(database, name);
        cascadedRowsCounted = false;
        fullName = getFullName(parts);
        String filter = "TABLE_SCHEMA = " + writeText(database) + " AND TABLE_NAME = " + writeText(name);
        String exact = " AND BINARY TABLE_SCHEMA = BINARY " + writeText(database) + " AND BINARY TABLE_NAME = BINARY " + writeText(name);

        for (String[] row : reader.read("SELECT COLUMN_NAME, LOWER(DATA_TYPE), LOWER(COLUMN_TYPE), LOWER(EXTRA), CHARACTER_SET_NAME"
            + " FROM information_schema.COLUMNS WHERE " + filter + exact + " ORDER BY ORDINAL_POSITION")) {
            checkWrittenName(row[0]);
            String quoted = quoteName(row[0]);
            String extra = row[3] == null ? "" : row[3];
            boolean generated = extra.contains("virtual generated") || extra.contains("stored generated") || extra.contains("persistent");
            if (extra.contains("auto_increment")) {
                generatedColumn = row[0];
            }
            columns.add(new Column(row[0], quoted, !generated, extra.contains("on update"),
                getCodec(quoted, row[1], row[2], row[4], extra.contains("auto_increment"))));
        }
        KeyNames names = new KeyNames();
        boolean primaryKey = false;
        for (String[] row : reader.read("SELECT INDEX_NAME, COLUMN_NAME, CASE WHEN SUB_PART IS NULL AND COLUMN_NAME IS NOT NULL"
            + " AND COALESCE(NULLABLE, '') <> 'YES' THEN 1 ELSE 0 END FROM information_schema.STATISTICS WHERE " + filter + exact
            + " AND NON_UNIQUE = 0 ORDER BY CASE WHEN INDEX_NAME = 'PRIMARY' THEN 0 ELSE 1 END, INDEX_NAME, SEQ_IN_INDEX")) {
            addKeyColumn(row[0], row[1] == null ? "" : row[1], isTrue(row[2]), names);
            primaryKey |= "PRIMARY".equals(row[0]);
        }
        if (keysHidden && !primaryKey) {
            // The table may have a generated key that neither the catalog nor SHOW CREATE TABLE tells about: an UPDATE could
            // not use it, and the rows of a DELETE would come back with other values in it
            throw refuseSession(HIDDEN_KEY_VARIABLE + " = OFF");
        }
        triggers = !reader.read("SELECT TRIGGER_NAME FROM information_schema.TRIGGERS WHERE EVENT_OBJECT_SCHEMA = " + writeText(database)
            + " AND EVENT_OBJECT_TABLE = " + writeText(name)).isEmpty();
        KeyNames references = new KeyNames();
        for (String[] row : reader.read("SELECT k.CONSTRAINT_NAME, k.COLUMN_NAME, k.REFERENCED_COLUMN_NAME, r.DELETE_RULE, r.UPDATE_RULE"
            + " FROM information_schema.KEY_COLUMN_USAGE k JOIN information_schema.REFERENTIAL_CONSTRAINTS r"
            + " ON r.CONSTRAINT_SCHEMA = k.CONSTRAINT_SCHEMA AND r.CONSTRAINT_NAME = k.CONSTRAINT_NAME AND r.TABLE_NAME = k.TABLE_NAME"
            + " WHERE k.TABLE_SCHEMA = " + writeText(database) + " AND k.TABLE_NAME = " + writeText(name)
            + " AND k.REFERENCED_TABLE_SCHEMA = " + writeText(database) + " AND k.REFERENCED_TABLE_NAME = " + writeText(name)
            + " ORDER BY k.CONSTRAINT_NAME, k.ORDINAL_POSITION")) {
            addSelfReferenceColumn(row[0], row[1], row[2], row[3], row[4], references);
        }
    }

    /**
     * Refuses the session settings that change what is read here or what the script would mean.
     *
     * @return whether the server hides generated primary keys
     */
    private static boolean checkSession(@NotNull Reader reader) throws DBException {
        // First and in one row: a limit cuts what SHOW and the catalog give
        String limit = readRow(reader, "SELECT CAST(@@sql_select_limit AS CHAR)")[0];
        if (limit == null || new BigDecimal(limit).compareTo(NO_SELECT_LIMIT) < 0) {
            throw refuseSession("sql_select_limit");
        }
        boolean keysHidden = false;
        for (String[] variable : reader.read("SHOW SESSION VARIABLES WHERE Variable_name IN ('transaction_isolation', 'tx_isolation',"
            + " 'sql_mode', '" + RESULT_CHARSET_VARIABLE + "', '" + HIDDEN_KEY_VARIABLE + "')")) {
            String value = variable[1] == null ? "" : variable[1];
            switch (variable[0].toLowerCase(Locale.ENGLISH)) {
                case RESULT_CHARSET_VARIABLE -> {
                    if (!value.isEmpty() && !value.equalsIgnoreCase("NULL") && !value.equalsIgnoreCase(RESULT_CHARSET)) {
                        throw refuseSession(RESULT_CHARSET_VARIABLE + " = " + value);
                    }
                }
                case HIDDEN_KEY_VARIABLE -> keysHidden = value.equalsIgnoreCase("OFF");
                case "sql_mode" -> {
                    for (String mode : value.toUpperCase(Locale.ENGLISH).split(",")) {
                        // CHAR keys with their padding; '' in the script as NULL
                        if (mode.equals("PAD_CHAR_TO_FULL_LENGTH") || mode.equals("EMPTY_STRING_IS_NULL")) {
                            throw refuseSession(mode);
                        }
                    }
                }
                default -> {
                    if (value.isEmpty() || value.equalsIgnoreCase("READ-UNCOMMITTED")) {
                        throw refuseSession("READ UNCOMMITTED");
                    }
                }
            }
        }
        return keysHidden;
    }

    // The names are compared as the server does, which may ignore case
    @NotNull
    private static String[] selectTable(@NotNull List<String[]> rows, @NotNull String schema, @NotNull String name) throws DBException {
        if (rows.size() == 1) {
            return rows.getFirst();
        }
        for (String[] row : rows) {
            if (schema.equals(row[0]) && name.equals(row[1])) {
                return row;
            }
        }
        throw refuseTable();
    }

    @Nullable
    private Codec getCodec(
        @NotNull String column,
        @NotNull String type,
        @NotNull String fullType,
        @Nullable String charset,
        boolean autoIncrement
    ) {
        String text = "CAST(" + column + " AS CHAR)";
        switch (type) {
            case "tinyint", "smallint", "mediumint", "int", "bigint":
                // An AUTO_INCREMENT column takes 0 as "the next number" in most settings
                return Codec.of(text, (values, key) -> autoIncrement && !key && values[0].equals("0") ? null : values[0]);
            case "decimal":
                return Codec.of(text, (values, key) -> values[0]);
            case "float", "double": {
                if (fullType.contains(",")) {
                    // FLOAT(M,D) rounds what it is given
                    return null;
                }
                String value = type.equals("float") ? "CAST(" + column + " AS DOUBLE)" : column;
                return Codec.checked("CAST(" + value + " AS CHAR)", "CONCAT(CAST(" + value + " AS CHAR)) + 0e0 = " + value,
                    (values, key) -> values[0].contains("e") ? values[0] : values[0] + "e0").notComparable();
            }
            case "bit":
                return Codec.of("BIN(" + column + " + 0)", (values, key) -> "b'" + values[0] + "'");
            case "date":
                return Codec.of(text, (values, key) -> writeDate(values[0]));
            case "datetime":
                return Codec.of(text, (values, key) -> writeDate(values[0]));
            case "timestamp":
                timestamps.add(column);
                return Codec.of("CAST(UNIX_TIMESTAMP(" + column + ") AS CHAR)", (values, key) -> writeTimestamp(values[0]));
            case "time", "year":
                return Codec.of(text, (values, key) -> SQLUndoText.quote(values[0]));
            case "char", "varchar", "tinytext", "text", "mediumtext", "longtext", "enum", "set": {
                if (charset == null || !charset.matches("\\w+")) {
                    return null;
                }
                String unicode = "CONVERT(" + column + " USING utf8mb4)";
                String same = "CAST(CONVERT(" + unicode + " USING " + charset + ") AS BINARY) = CAST(" + column + " AS BINARY)";
                // The value of an ENUM that is no member
                String check = type.equals("enum") ? same + " AND " + column + " + 0 > 0" : same;
                Codec codec = Codec.checked(unicode, check, (values, key) -> writeText(values[0]));
                return type.endsWith("text") ? codec.sized("LENGTH(" + column + ")").notComparable() : codec;
            }
            case "binary", "varbinary", "tinyblob", "blob", "mediumblob", "longblob": {
                Codec codec = Codec.of("HEX(" + column + ")", (values, key) -> "X'" + values[0] + "'").sized("2 * LENGTH(" + column + ")");
                return type.endsWith("blob") ? codec.notComparable() : codec;
            }
            case "json": {
                if (mariaDb) {
                    return null;
                }
                String json = "CAST(" + column + " AS CHAR CHARACTER SET utf8mb4)";
                String back = "CAST(" + json + " AS JSON)";
                return Codec.checked(json,
                    back + " = " + column + " AND CAST(CAST(" + back + " AS CHAR CHARACTER SET utf8mb4) AS BINARY) = CAST(" + json + " AS BINARY)",
                    (values, key) -> writeText(values[0])).sized("LENGTH(" + json + ")").notComparable();
            }
            case "geometry", "point", "linestring", "polygon", "multipoint", "multilinestring", "multipolygon", "geometrycollection",
                "geomcollection":
                // The server's own form: the number of the coordinate system, then WKB
                return Codec.of("HEX(" + column + ")", (values, key) -> "X'" + values[0] + "'").sized("LENGTH(HEX(" + column + "))").notComparable();
            case "uuid", "inet4", "inet6":
                return Codec.of(text, (values, key) -> SQLUndoText.quote(values[0]));
            default:
                return null;
        }
    }

    // '0000-00-00' and '2026-00-00' depend on sql_mode
    @Nullable
    private static String writeDate(@NotNull String text) {
        return text.startsWith("0000") || text.startsWith("-00", 4) || text.startsWith("-00", 7) ? null : SQLUndoText.quote(text);
    }

    @Nullable
    private String writeTimestamp(@NotNull String seconds) {
        BigDecimal value = new BigDecimal(seconds);
        if (value.signum() <= 0) {
            // '0000-00-00 00:00:00'
            return null;
        }
        LocalDateTime time = LocalDateTime.ofInstant(Instant.ofEpochSecond(value.longValue()), ZoneOffset.UTC);
        int point = seconds.indexOf('.');
        return "'" + TIMESTAMP.format(time) + (point < 0 ? "" : seconds.substring(point)) + (mariaDb ? "'" : "+00:00'");
    }

    @NotNull
    static String writeText(@NotNull String text) {
        return SQLUndoText.isAscii(text) && SQLUndoText.isPlain(text)
            ? SQLUndoText.quote(text)
            : "_utf8mb4 X'" + HexFormat.of().withUpperCase().formatHex(text.getBytes(StandardCharsets.UTF_8)) + "'";
    }

    @NotNull
    @Override
    String quote(@NotNull String name) {
        return quoteName(name);
    }

    @Override
    boolean isForeignKeyChecked(@NotNull Reader reader) throws DBException {
        return isTrue(readRow(reader, "SELECT @@foreign_key_checks")[0]);
    }

    @NotNull
    @Override
    List<String[]> readReferrerRows(@NotNull Reader reader, @NotNull List<String> parts) throws DBException {
        String schema = writeText(parts.getFirst());
        String table = writeText(parts.getLast());
        return reader.read("SELECT CONCAT(k.TABLE_SCHEMA, '.', k.TABLE_NAME, '.', k.CONSTRAINT_NAME), k.TABLE_SCHEMA, k.TABLE_NAME, k.COLUMN_NAME,"
            + " k.REFERENCED_COLUMN_NAME, r.DELETE_RULE, r.UPDATE_RULE, 1"
            + " FROM information_schema.KEY_COLUMN_USAGE k JOIN information_schema.REFERENTIAL_CONSTRAINTS r"
            + " ON r.CONSTRAINT_SCHEMA = k.CONSTRAINT_SCHEMA AND r.CONSTRAINT_NAME = k.CONSTRAINT_NAME AND r.TABLE_NAME = k.TABLE_NAME"
            + " WHERE k.REFERENCED_TABLE_SCHEMA = " + schema + " AND k.REFERENCED_TABLE_NAME = " + table
            + " AND (@@lower_case_table_names <> 0 OR BINARY k.REFERENCED_TABLE_SCHEMA = BINARY " + schema
            + " AND BINARY k.REFERENCED_TABLE_NAME = BINARY " + table + ")"
            + " ORDER BY k.TABLE_SCHEMA, k.TABLE_NAME, k.CONSTRAINT_NAME, k.ORDINAL_POSITION");
    }

    // The literal is in UTC, and only the statements of the script set the time zone
    @Override
    boolean isFoundInSession(@NotNull Column column) {
        return !timestamps.contains(column.quotedName());
    }

    @NotNull
    private static String quoteName(@NotNull String name) {
        return "`" + name.replace("`", "``") + "`";
    }

    @Nullable
    @Override
    Column findColumn(@NotNull SQLAffectedRowsQuery.Name name) {
        return findColumnIgnoreCase(name.text());
    }

    @NotNull
    @Override
    String getInsert(@NotNull List<Column> columns, @NotNull List<String> values) {
        return withTimeZone(super.getInsert(columns, values));
    }

    @NotNull
    @Override
    String getUpdate(
        @NotNull List<Column> columns,
        @NotNull List<String> values,
        @NotNull List<Column> keys,
        @NotNull List<String> keyValues
    ) {
        return withTimeZone(super.getUpdate(columns, values, keys, keyValues));
    }

    @NotNull
    @Override
    String getDelete(@NotNull List<Column> keys, @NotNull List<String> keyValues) {
        return withTimeZone(super.getDelete(keys, keyValues));
    }

    // MySQL may compare them in the time zone of the session, where an hour comes twice when daylight saving time ends
    @Override
    boolean isEqualOnlyToItself(@NotNull Column column) {
        return mariaDb || !timestamps.contains(column.quotedName());
    }

    @NotNull
    private String withTimeZone(@NotNull String statement) {
        return mariaDb && !timestamps.isEmpty() ? "SET STATEMENT time_zone = '+00:00' FOR " + statement : statement;
    }
}
