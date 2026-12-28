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

import com.seizia.chromite.model.sql.messages.ModelSQLMessages;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.math.BigInteger;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Undo scripts of Oracle Database 12.1 and later.
 *
 * 설계:
 * <ul>
 *     <li>날짜와 숫자는 NLS 매개변수를 식 안에 적어 읽고 쓴다. 세션의 NLS 설정과 달력을 타지 않는다.</li>
 *     <li>VARCHAR2 값은 VARCHAR2 식으로만 만든다({@code TO_CHAR(UNISTR(…))}). NVARCHAR2가 섞이면 이어 붙인 결과의 한도가 2,000자로 준다.</li>
 *     <li>CLOB은 {@value #CLOB_PART}자 조각을 {@code TO_CLOB}으로 이어 쓴다(리터럴의 한도 4,000바이트). 큰 BLOB은 SQL 문장 하나로 쓸 길이 없어
 *     거절한다.</li>
 *     <li>Data Redaction은 SELECT가 내보내는 값만 말없이 바꾸고 카탈로그에서는 권한 없이 알 수 없다. WHERE 안의 값은 바꾸지 않으므로, 받은 글마다의
 *     해시를 더한 것이 원래 값으로 더한 것과 같은지 WHERE에서 묻는다({@link #findOtherValues}). 인라인 뷰에서 더하면 안 된다: 거기서는 PL/SQL 함수가
 *     가린 값을 받는다.</li>
 *     <li>{@value #MAX_HASHED_CLOB}자보다 긴 CLOB은 나누어 바인딩한 글로 견준다. 해시 함수는 CLOB을 받지 않고, 서버에서 조각으로 자르면 자리가 대리
 *     쌍의 가운데일 때 ORA-22831이다. 리터럴로 견주면 해석이 다섯 배 걸린다.</li>
 *     <li>NULL인지는 값의 글로 안다. 따로 물은 답도 가려지고(RANDOM이면 아무 수나 온다), 같은 숫자나 날짜를 다른 식으로 두 번 읽으면 ORA-12702가
 *     난다.</li>
 *     <li>카탈로그 질의에는 이름을 매개변수로 넘긴다. 이 뷰들의 질의는 해석에만 몇 초가 들고, 이름이 글에 있으면 테이블마다 다시 해석한다.</li>
 *     <li>GENERATED ALWAYS 식별 열이 있는 테이블의 DELETE는 만들지 않는다. 원래 키로 다시 넣을 방법이 없다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (docs/chromite/undo-script.md)
 * - 2026-12-26 {@code ROW ARCHIVAL} 테이블은 만들지 않음: 숨긴 상태 열이 스크립트에 없어 보관한 행이 보통 행으로 돌아왔고, 스크립트를 실행하는
 *   세션에는 보관한 행이 보이지 않아 UPDATE가 찾지 못한다
 * - 2026-12-27 테이블을 가리키는 외래 키를 읽음. 카탈로그 질의에 이름을 매개변수로 넘김 (작업 768)
 * - 2026-12-27 첫 행만 확인하던 가린 값을 모든 행에서 확인함. NULL을 따로 묻지 않음. 인덱스로 구성한 테이블의 ROWID를 읽음 (작업 850)
 * - 2026-12-27 거절의 이유를 {@link SQLUndoRefusedException.Reason}으로도 알림. 글은 그대로다 (작업 833)
 * - 2026-12-28 {@code XMLTYPE}과 중첩 테이블 열을 가상 열로 보지 않음. 지운 행의 스크립트가 이 열을 말없이 빼서 값이 NULL로 돌아왔다. 값을 읽을 길이 없는
 *   형식이므로 이제 거절한다 (작업 1055, docs/chromite/undo-script.md)
 */
final class SQLUndoTableOracle extends SQLUndoTable {

    private static final int MIN_VERSION = 12;
    // A character takes at most 4 bytes, a pair of surrogates too
    private static final int CLOB_PART = 1000;
    // Characters. Longer chains of TO_CLOB are not proven to run
    private static final int MAX_CLOB = 500_000;
    // Bytes: the longest HEXTORAW literal
    private static final int MAX_BLOB = 2000;

    // Characters: what TO_NCHAR takes in any case
    private static final int MAX_HASHED_CLOB = 1000;
    // Characters of a parameter: four bytes, or the five of an escaped one, fit in what a text parameter takes
    private static final int PIECE = 800;
    // Of one statement that compares long texts
    private static final int MAX_LONGS = 100;
    private static final int MAX_PARAMETERS = 1000;
    // Digits of a hash: the sum for all rows of a statement stays exact in a NUMBER
    private static final int HASH_DIGITS = 15;
    private static final String HASH = "TO_NUMBER(SUBSTR(RAWTOHEX(STANDARD_HASH(%s, 'MD5')), 1, " + HASH_DIGITS + "), '"
        + "X".repeat(HASH_DIGITS) + "')";

    private static final String NUMBER_FORMAT = "'NLS_NUMERIC_CHARACTERS=''.,'''";
    private static final String DATE_FORMAT = "'SYYYY-MM-DD HH24:MI:SS'";
    private static final String CALENDAR = "'NLS_CALENDAR=GREGORIAN'";
    private static final Pattern NUMBER = Pattern.compile("-?(\\d+(\\.\\d+)?|\\.\\d+)(E[+-]\\d+)?");
    private static final Pattern DAY_INTERVAL = Pattern.compile("[+-]?\\d+ \\d\\d:\\d\\d:\\d\\d(\\.\\d+)?");
    private static final Pattern MONTH_INTERVAL = Pattern.compile("[+-]?\\d+-\\d\\d");

    // The database character set is Unicode: any character can stand in a literal
    private boolean unicode;
    // How the server keeps national text
    private Charset nationalCharset = StandardCharsets.UTF_16BE;
    private final Map<String, String> types = new HashMap<>();

    @Override
    void load(@NotNull Reader reader, @NotNull SQLAffectedRowsQuery.Target target) throws DBException {
        checkNames(target.parts(), 2);
        String[] server = readRow(reader, "SELECT (SELECT MAX(VERSION) FROM PRODUCT_COMPONENT_VERSION),"
            + " (SELECT VALUE FROM NLS_DATABASE_PARAMETERS WHERE PARAMETER = 'NLS_CHARACTERSET'),"
            + " (SELECT VALUE FROM NLS_SESSION_PARAMETERS WHERE PARAMETER = 'NLS_COMP'),"
            + " (SELECT VALUE FROM NLS_SESSION_PARAMETERS WHERE PARAMETER = 'NLS_SORT'),"
            + " SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA'), SYS_CONTEXT('USERENV', 'DB_NAME'),"
            + " (SELECT VALUE FROM NLS_DATABASE_PARAMETERS WHERE PARAMETER = 'NLS_NCHAR_CHARACTERSET') FROM DUAL");
        if (server[0] == null || toInt(server[0].replaceFirst("\\..*", "")) < MIN_VERSION) {
            throw refuseDatabase();
        }
        if (!"BINARY".equals(server[2]) && !"BINARY".equals(server[3])) {
            throw refuseSession("NLS_COMP");
        }
        unicode = "AL32UTF8".equals(server[1]);
        if ("UTF8".equals(server[6])) {
            nationalCharset = Charset.forName("CESU-8");
        }
        database = server[5] == null ? "" : server[5];
        String schema = target.parts().size() == 2 ? getServerName(target.parts().getFirst()) : server[4];
        name = getServerName(target.parts().getLast());
        checkWrittenName(schema);
        checkWrittenName(name);
        parts = List.of(schema, name);
        fullName = getFullName(parts);

        String[] table = readRow(reader, "SELECT TEMPORARY, NESTED,"
            + " (SELECT COUNT(*) FROM ALL_EXTERNAL_TABLES x WHERE x.OWNER = t.OWNER AND x.TABLE_NAME = t.TABLE_NAME),"
            + " (SELECT COUNT(*) FROM ALL_MVIEWS m WHERE m.OWNER = t.OWNER AND m.CONTAINER_NAME = t.TABLE_NAME),"
            + " (SELECT COUNT(*) FROM ALL_POLICIES p WHERE p.OBJECT_OWNER = t.OWNER AND p.OBJECT_NAME = t.TABLE_NAME AND p.ENABLE = 'YES'),"
            + " (SELECT COUNT(*) FROM ALL_TRIGGERS g WHERE g.TABLE_OWNER = t.OWNER AND g.TABLE_NAME = t.TABLE_NAME AND g.STATUS = 'ENABLED'),"
            + " (SELECT COUNT(*) FROM ALL_TAB_IDENTITY_COLS i WHERE i.OWNER = t.OWNER AND i.TABLE_NAME = t.TABLE_NAME"
            + " AND i.GENERATION_TYPE = 'ALWAYS'),"
            // The hidden column of ROW ARCHIVAL
            + " (SELECT COUNT(*) FROM ALL_TAB_COLS a WHERE a.OWNER = t.OWNER AND a.TABLE_NAME = t.TABLE_NAME"
            + " AND a.COLUMN_NAME = 'ORA_ARCHIVE_STATE' AND a.USER_GENERATED = 'NO')"
            + " FROM ALL_TABLES t WHERE t.OWNER = ? AND t.TABLE_NAME = ?", parts);
        if (!"N".equals(table[0]) || !"NO".equals(table[1]) || !"0".equals(table[2]) || !"0".equals(table[3])
            || !"0".equals(table[7])) {
            throw refuseTable();
        }
        if (!"0".equals(table[4])) {
            throw refuseRowSecurity();
        }
        if (!target.update() && !"0".equals(table[6])) {
            throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_identity);
        }
        triggers = !"0".equals(table[5]);

        Set<String> notNull = new HashSet<>();
        for (String[] row : reader.read("SELECT COLUMN_NAME, DATA_TYPE, DATA_TYPE_OWNER, VIRTUAL_COLUMN, NULLABLE FROM ALL_TAB_COLS"
            + " WHERE OWNER = ? AND TABLE_NAME = ? AND USER_GENERATED = 'YES' ORDER BY INTERNAL_COLUMN_ID", parts)) {
            checkWrittenName(row[0]);
            if ("N".equals(row[4])) {
                notNull.add(row[0]);
            }
            String quoted = quoteName(row[0]);
            Codec codec = row[1] == null || row[2] != null ? null : getCodec(quoted, row[1]);
            types.put(row[0], CommonUtils.notEmpty(row[1]));
            // XMLTYPE and nested table columns are marked as virtual too, but no virtual column has a type with an owner
            boolean written = "NO".equals(row[3]) || row[2] != null;
            columns.add(new Column(row[0], quoted, written, false, codec == null ? null : codec.masked()));
        }
        // Joins of these views for the keys, the nullable columns and the parents took seconds
        KeyNames names = new KeyNames();
        KeyNames references = new KeyNames();
        Map<String, List<String>> keyColumns = new HashMap<>();
        for (String[] row : reader.read("SELECT c.CONSTRAINT_TYPE, c.CONSTRAINT_NAME, k.COLUMN_NAME, CASE WHEN c.STATUS = 'ENABLED'"
            + " AND c.VALIDATED = 'VALIDATED' AND c.DEFERRABLE = 'NOT DEFERRABLE' THEN 1 ELSE 0 END,"
            + " c.STATUS, c.R_OWNER, c.R_CONSTRAINT_NAME, c.DELETE_RULE, k.POSITION"
            + " FROM ALL_CONSTRAINTS c JOIN ALL_CONS_COLUMNS k ON k.OWNER = c.OWNER AND k.CONSTRAINT_NAME = c.CONSTRAINT_NAME"
            + " AND k.TABLE_NAME = c.TABLE_NAME"
            + " WHERE c.OWNER = ? AND c.TABLE_NAME = ? AND c.CONSTRAINT_TYPE IN ('P', 'U', 'R')"
            + " ORDER BY DECODE(c.CONSTRAINT_TYPE, 'P', 1, 'U', 2, 3), c.CONSTRAINT_NAME, k.POSITION", parts)) {
            if (!"R".equals(row[0])) {
                addKeyColumn(row[1], row[2], isTrue(row[3]) && notNull.contains(row[2]), names);
                keyColumns.computeIfAbsent(row[1], key -> new ArrayList<>()).add(row[2]);
            } else if ("ENABLED".equals(row[4]) && schema.equals(row[5]) && keyColumns.containsKey(row[6])) {
                // Oracle has no ON UPDATE action
                addSelfReferenceColumn(row[1], row[2], keyColumns.get(row[6]).get(toInt(row[8]) - 1), row[7], null, references);
            }
        }
    }

    @Nullable
    private Codec getCodec(@NotNull String column, @NotNull String type) {
        if (type.startsWith("TIMESTAMP(")) {
            return getTimestampCodec(column, type);
        }
        if (type.startsWith("INTERVAL YEAR")) {
            return Codec.of("TO_CHAR(" + column + ")", (values, key) -> MONTH_INTERVAL.matcher(values[0]).matches()
                ? "INTERVAL '" + values[0] + "' YEAR(9) TO MONTH" : null);
        }
        if (type.startsWith("INTERVAL DAY")) {
            return Codec.of("TO_CHAR(" + column + ")", (values, key) -> DAY_INTERVAL.matcher(values[0]).matches()
                ? "INTERVAL '" + values[0] + "' DAY(9) TO SECOND(9)" : null);
        }
        return switch (type) {
            case "NUMBER", "FLOAT" -> Codec.of("TO_CHAR(" + column + ", 'TM9', " + NUMBER_FORMAT + ")",
                (values, key) -> NUMBER.matcher(values[0]).matches() ? values[0] : null);
            case "BINARY_FLOAT" -> Codec.of("RAWTOHEX(UTL_RAW.CAST_FROM_BINARY_FLOAT(" + column + "))",
                (values, key) -> "UTL_RAW.CAST_TO_BINARY_FLOAT(HEXTORAW('" + values[0] + "'))").notComparable();
            case "BINARY_DOUBLE" -> Codec.of("RAWTOHEX(UTL_RAW.CAST_FROM_BINARY_DOUBLE(" + column + "))",
                (values, key) -> "UTL_RAW.CAST_TO_BINARY_DOUBLE(HEXTORAW('" + values[0] + "'))").notComparable();
            case "DATE" -> Codec.of("TO_CHAR(" + column + ", " + DATE_FORMAT + ", " + CALENDAR + ")",
                (values, key) -> "TO_DATE('" + values[0] + "', " + DATE_FORMAT + ", " + CALENDAR + ")");
            case "CHAR", "VARCHAR2" -> unicode
                ? Codec.of(column, (values, key) -> writeText(values[0], false))
                // As national text: the driver needs a library of its own to decode some character sets
                : Codec.checked("TO_NCHAR(" + column + ")", "TO_CHAR(TO_NCHAR(" + column + ")) = " + column,
                    (values, key) -> writeText(values[0], false));
            case "NCHAR", "NVARCHAR2" -> Codec.of(column, (values, key) -> writeText(values[0], true));
            case "RAW" -> Codec.of("RAWTOHEX(" + column + ")", (values, key) -> "HEXTORAW('" + values[0] + "')");
            // Without Unicode the driver may not decode it
            case "CLOB" -> !unicode ? null : new Codec(List.of(column), "DBMS_LOB.GETLENGTH(" + column + ")", false,
                (values, key) -> writeLongText(values[0], false));
            case "NCLOB" -> new Codec(List.of(column), "DBMS_LOB.GETLENGTH(" + column + ")", false,
                (values, key) -> writeLongText(values[0], true));
            case "BLOB" -> new Codec(List.of("DBMS_LOB.GETLENGTH(" + column + ")", "RAWTOHEX(DBMS_LOB.SUBSTR(" + column + ", " + MAX_BLOB + ", 1))"),
                null, false, (values, key) -> writeBlob(toInt(values[0]), values[1]));
            default -> null;
        };
    }

    @NotNull
    private static Codec getTimestampCodec(@NotNull String column, @NotNull String type) {
        String format = "'SYYYY-MM-DD HH24:MI:SS.FF9'";
        if (type.endsWith("WITH LOCAL TIME ZONE")) {
            return Codec.of("TO_CHAR(SYS_EXTRACT_UTC(" + column + "), " + format + ", " + CALENDAR + ")",
                (values, key) -> "TIMESTAMP '" + values[0].trim() + " +00:00'");
        }
        if (type.endsWith("WITH TIME ZONE")) {
            // The region, and which of the two times it is in the hour that daylight saving repeats
            format = "'SYYYY-MM-DD HH24:MI:SS.FF9 TZR TZD'";
            String text = "TO_CHAR(" + column + ", " + format + ", " + CALENDAR + ")";
            String back = "TO_TIMESTAMP_TZ(" + text + ", " + format + ", " + CALENDAR + ")";
            return Codec.checked(text, "TO_CHAR(" + back + ", " + format + ", " + CALENDAR + ") = " + text,
                (values, key) -> "TIMESTAMP '" + values[0].trim() + "'");
        }
        return Codec.of("TO_CHAR(" + column + ", " + format + ", " + CALENDAR + ")", (values, key) -> "TIMESTAMP '" + values[0].trim() + "'");
    }

    @NotNull
    private String writeText(@NotNull String text, boolean national) {
        return SQLUndoText.concatenate(text, national ? "N" : "", " || ", !unicode, c -> writeCharacter(c, national));
    }

    @NotNull
    private static String writeCharacter(int codePoint, boolean national) {
        if (codePoint < 0x80) {
            return (national ? "NCHR(" : "CHR(") + codePoint + ")";
        }
        StringBuilder text = new StringBuilder("UNISTR('");
        for (char c : Character.toChars(codePoint)) {
            text.append("\\%04X".formatted((int) c));
        }
        text.append("')");
        return national ? text.toString() : "TO_CHAR(" + text + ")";
    }

    @Nullable
    private String writeLongText(@NotNull String text, boolean national) {
        String function = national ? "TO_NCLOB(" : "TO_CLOB(";
        if (text.isEmpty()) {
            return national ? "TO_NCLOB(EMPTY_CLOB())" : "EMPTY_CLOB()";
        }
        if (text.length() > MAX_CLOB) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < text.length(); ) {
            int end = Math.min(i + CLOB_PART, text.length());
            if (end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) {
                end--;
            }
            parts.add(function + writeText(text.substring(i, end), national) + ")");
            i = end;
        }
        return String.join(" || ", parts);
    }

    @Nullable
    private static String writeBlob(int length, @Nullable String hex) {
        if (length == 0) {
            return "EMPTY_BLOB()";
        }
        return hex == null || hex.length() != length * 2 ? null : "HEXTORAW('" + hex + "')";
    }

    // As the server reads a name without quotes
    @NotNull
    private static String getServerName(@NotNull SQLAffectedRowsQuery.Name name) {
        return name.quoted() ? name.text() : name.text().toUpperCase(Locale.ENGLISH);
    }

    @NotNull
    @Override
    String quote(@NotNull String name) {
        return quoteName(name);
    }

    // One query of these views with both sides of the keys takes the server seconds to parse
    @NotNull
    @Override
    List<String[]> readReferrerRows(@NotNull Reader reader, @NotNull List<String> parts) throws DBException {
        List<String> names = new ArrayList<>(List.of(parts.getFirst()));
        reader.read("SELECT CONSTRAINT_NAME FROM ALL_CONSTRAINTS WHERE OWNER = ? AND TABLE_NAME = ? AND CONSTRAINT_TYPE IN ('P', 'U')", parts)
            .forEach(row -> names.add(row[0]));
        List<String[]> keys = names.size() == 1 ? List.of()
            : reader.read("SELECT OWNER, CONSTRAINT_NAME, TABLE_NAME, R_OWNER, R_CONSTRAINT_NAME, DELETE_RULE FROM ALL_CONSTRAINTS"
                + " WHERE CONSTRAINT_TYPE = 'R' AND STATUS = 'ENABLED' AND R_OWNER = ?"
                + " AND R_CONSTRAINT_NAME IN (" + String.join(", ", Collections.nCopies(names.size() - 1, "?"))
                + ") ORDER BY OWNER, CONSTRAINT_NAME", names);
        if (keys.isEmpty()) {
            return List.of();
        }
        Set<List<String>> constraints = new LinkedHashSet<>();
        for (String[] key : keys) {
            constraints.add(List.of(key[0], key[1]));
            constraints.add(List.of(key[3], key[4]));
        }
        Map<List<String>, List<String>> columns = new HashMap<>();
        for (String[] row : reader.read("SELECT OWNER, CONSTRAINT_NAME, COLUMN_NAME FROM ALL_CONS_COLUMNS WHERE (OWNER, CONSTRAINT_NAME) IN ("
            + String.join(", ", Collections.nCopies(constraints.size(), "(?, ?)")) + ") ORDER BY OWNER, CONSTRAINT_NAME, POSITION",
            constraints.stream().flatMap(List::stream).toList())) {
            columns.computeIfAbsent(List.of(row[0], row[1]), key -> new ArrayList<>()).add(row[2]);
        }
        List<String[]> rows = new ArrayList<>();
        for (String[] key : keys) {
            List<String> child = columns.getOrDefault(List.of(key[0], key[1]), List.of());
            List<String> parent = columns.getOrDefault(List.of(key[3], key[4]), List.of());
            for (int i = 0; i < Math.max(1, Math.max(child.size(), parent.size())); i++) {
                rows.add(new String[]{key[0] + "." + key[1], key[0], key[2], i < child.size() ? child.get(i) : null,
                    i < parent.size() ? parent.get(i) : null, key[5], null, "1"});
            }
        }
        return rows;
    }

    /**
     * ALL_CONSTRAINTS has the tables that the login can use. Those of its own schema are among them, and a table of another
     * schema can refer to one of its own only by the privilege REFERENCES.
     */
    @Override
    boolean isReferrerHidden(@NotNull Reader reader, @NotNull List<String> parts) throws DBException {
        String owner = SQLUndoText.quote(parts.getFirst());
        return !isTrue(readRow(reader, "SELECT CASE WHEN EXISTS (SELECT 1 FROM SESSION_PRIVS WHERE PRIVILEGE = 'SELECT ANY TABLE')"
            + " OR SYS_CONTEXT('USERENV', 'SESSION_USER') = " + owner + " AND NOT EXISTS (SELECT 1 FROM ALL_TAB_PRIVS WHERE TABLE_SCHEMA = "
            + owner + " AND TABLE_NAME = " + SQLUndoText.quote(parts.getLast()) + " AND PRIVILEGE = 'REFERENCES') THEN 1 ELSE 0 END FROM DUAL")[0]);
    }

    @NotNull
    private static String quoteName(@NotNull String name) {
        return "\"" + name + "\"";
    }

    @Nullable
    @Override
    Column findColumn(@NotNull SQLAffectedRowsQuery.Name name) {
        return findColumn(getServerName(name));
    }

    @NotNull
    @Override
    String getRowExpression() {
        // ROWIDTOCHAR does not take the row of an index-organized table
        return "CAST(ROWID AS VARCHAR2(4000))";
    }

    @NotNull
    @Override
    BigInteger getChecksum(@NotNull Column column, @NotNull String[] texts) {
        if (texts[0] == null) {
            return BigInteger.ZERO;
        }
        if (isClob(column)) {
            BigInteger length = BigInteger.valueOf(texts[0].length() + 1L);
            return texts[0].isEmpty() || isComparedWhole(column, texts) ? length : length.add(getHash(texts[0], nationalCharset));
        }
        if (isBlob(column)) {
            BigInteger length = BigInteger.valueOf(toInt(texts[0]) + 1L);
            return texts[1] == null ? length : length.add(getHash(texts[1], StandardCharsets.UTF_8));
        }
        String type = types.get(column.name());
        boolean text = type.endsWith("CHAR") || type.endsWith("CHAR2");
        boolean national = text && (type.startsWith("N") || !unicode);
        return BigInteger.ONE.add(getHash(texts[0], national ? nationalCharset : StandardCharsets.UTF_8));
    }

    /**
     * {@link #getChecksum} for the value of the table.
     */
    @NotNull
    private String getChecksumExpression(@NotNull Column column) {
        String name = column.quotedName();
        List<String> expressions = column.codec().expressions();
        String checksum;
        if (isClob(column)) {
            checksum = "LENGTH(" + name + ") + CASE WHEN LENGTH(" + name + ") BETWEEN 1 AND " + MAX_HASHED_CLOB + " THEN "
                + HASH.formatted("TO_NCHAR(" + name + ")") + " ELSE 0 END";
        } else if (isBlob(column)) {
            checksum = expressions.getFirst() + " + CASE WHEN " + expressions.getFirst() + " > 0 THEN "
                + HASH.formatted(expressions.getLast()) + " ELSE 0 END";
        } else {
            checksum = HASH.formatted(expressions.getFirst());
            if (expressions.size() > 1) {
                // The text brings the value back (Codec.checked)
                checksum += " + CASE WHEN " + expressions.getLast() + " = 1 THEN 0 ELSE 1 END";
            }
        }
        // NVL: a value that gives no text is not NULL
        return "SUM(CASE WHEN " + name + " IS NULL THEN 0 ELSE 1 + NVL(" + checksum + ", 0) END)";
    }

    @NotNull
    private static BigInteger getHash(@NotNull String text, @NotNull Charset charset) {
        try {
            byte[] hash = MessageDigest.getInstance("MD5").digest(text.getBytes(charset));
            return new BigInteger(HexFormat.of().formatHex(hash).substring(0, HASH_DIGITS), 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 is not available", e);
        }
    }

    private boolean isClob(@NotNull Column column) {
        return types.get(column.name()).endsWith("CLOB");
    }

    private boolean isBlob(@NotNull Column column) {
        return types.get(column.name()).equals("BLOB");
    }

    @Override
    boolean isComparedWhole(@NotNull Column column, @NotNull String[] texts) {
        return isClob(column) && texts[0] != null && texts[0].length() > MAX_HASHED_CLOB;
    }

    @NotNull
    @Override
    List<Column> findOtherValues(@NotNull Reader reader, @NotNull SQLUndoValueCheck.Batch batch) throws DBException {
        List<Column> all = List.copyOf(batch.sums().keySet());
        if (!isSame(reader, batch, all)) {
            List<Column> other = new ArrayList<>();
            for (Column column : all) {
                if (!isSame(reader, batch, List.of(column))) {
                    other.add(column);
                }
            }
            return other.isEmpty() ? all : other;
        }
        List<SQLUndoValueCheck.Value> values = batch.longs();
        for (int i = 0; i < values.size(); ) {
            StringBuilder text = new StringBuilder("SELECT COUNT(*) FROM DUAL WHERE ");
            List<String> parameters = new ArrayList<>();
            int start = i;
            for (; i < values.size() && i - start < MAX_LONGS && parameters.size() < MAX_PARAMETERS; i++) {
                SQLUndoValueCheck.Value value = values.get(i);
                text.append(i == start ? "" : " AND ").append("EXISTS (SELECT 1 FROM ").append(fullName)
                    .append(" WHERE ROWID = ? AND DBMS_LOB.COMPARE(").append(value.column().quotedName()).append(", ");
                parameters.add(value.row());
                addLongText(text, parameters, value.text(), types.get(value.column().name()).equals("NCLOB"));
                text.append(") = 0)");
            }
            if (!"1".equals(readRow(reader, text.toString(), parameters)[0])) {
                return values.subList(start, i).stream().map(SQLUndoValueCheck.Value::column).distinct().toList();
            }
        }
        return List.of();
    }

    private static void addLongText(@NotNull StringBuilder text, @NotNull List<String> parameters, @NotNull String value, boolean national) {
        for (int from = 0; from < value.length(); ) {
            int end = GeneralUtils.characterEnd(value, Math.min(from + PIECE, value.length()));
            text.append(from == 0 ? "" : " || ").append(national ? "TO_NCLOB(UNISTR(?))" : "TO_CLOB(?)");
            // The database's character set may not have the characters of a national text
            parameters.add(national ? escape(value, from, end) : value.substring(from, end));
            from = end;
        }
    }

    @NotNull
    private static String escape(@NotNull String value, int from, int end) {
        StringBuilder escaped = new StringBuilder();
        for (int i = from; i < end; i++) {
            escaped.append("\\%04X".formatted((int) value.charAt(i)));
        }
        return escaped.toString();
    }

    // The condition stands in WHERE: a select list, also that of an inline view, may work with other values
    private boolean isSame(@NotNull Reader reader, @NotNull SQLUndoValueCheck.Batch batch, @NotNull List<Column> columns)
        throws DBException {
        List<String> parameters = new ArrayList<>(batch.rows());
        StringBuilder text = new StringBuilder("SELECT COUNT(*) FROM DUAL WHERE EXISTS (SELECT 1 FROM ").append(fullName)
            .append(" WHERE ROWID IN (").append(String.join(", ", Collections.nCopies(batch.rows().size(), "?")))
            .append(") HAVING COUNT(*) = TO_NUMBER(?)");
        parameters.add(String.valueOf(batch.rows().size()));
        for (Column column : columns) {
            text.append(" AND ").append(getChecksumExpression(column)).append(" = TO_NUMBER(?)");
            parameters.add(batch.sums().get(column).toString());
        }
        return "1".equals(readRow(reader, text.append(")").toString(), parameters)[0]);
    }
}
