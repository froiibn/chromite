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

import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.Codec;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.Column;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.Reader;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Comparison of Oracle tables.
 *
 * 설계:
 * <ul>
 *     <li>정렬과 비교는 제 세션에서 {@code BINARY}로 정한다. 글로 된 키는 데이터베이스의 문자 집합이 AL32UTF8일 때만 받는다.</li>
 *     <li>가린 값(Data Redaction): 정책은 SELECT가 내보내는 값만 바꾸고 오류도 표시도 없다. 정책을 볼 수 있거나 면제된 로그인이면 카탈로그로 안다.
 *     아니면 받은 글마다의 해시를 더해 두었다가, 모든 행을 읽은 뒤 같은 읽기 전용 트랜잭션에서 서버가 원래 값으로 더한 것과 같은지 묻는다. 정책은
 *     인라인 뷰와 조건 안의 값을 바꾸지 않으므로, 가린 열은 합이 다르다. LOB은 해시할 수 없고, PL/SQL 함수({@code UTL_RAW})는
 *     인라인 뷰에서도 가린 값을 받아 합이 같아지므로 BINARY_DOUBLE과 BINARY_FLOAT도 증명할 수 없다. 둘 다 비교하지 않는다.</li>
 *     <li>VPD 정책이 있는 테이블은 {@link SQLUndoTable}이 거절한다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (docs/chromite/data-compare.md)
 * - 2026-12-27 스크립트({@link SQLDataCompareScript}): 형식마다 받는 값, 쓸 수 있는 열
 * - 2026-12-28 {@code XMLTYPE}과 중첩 테이블 열을 쓸 수 있는 열로 봄: NOT NULL이면 INSERT를 만들지 않는다 (작업 1055)
 */
final class SQLDataCompareOracle extends SQLDataCompareDialect {

    private static final int MAX_BLOB = 2000;
    // Not a number: the answer is redacted like the column it comes from, and a random number could say the same
    private static final String SAME = "same";
    // Rows with LOBs: the driver reads each of them by itself
    private static final int LOB_FETCH_ROWS = 50;

    private String charset = "";
    private boolean unicode;
    private boolean nationalUtf16;
    // The login can't see whether the values are redacted
    private boolean unproven;
    private long[] sums = {};
    @Nullable
    private MessageDigest digest;

    @NotNull
    @Override
    List<String> getSessionSettings() {
        return List.of("ALTER SESSION SET NLS_COMP = BINARY", "ALTER SESSION SET NLS_SORT = BINARY");
    }

    @Override
    void read(@NotNull Reader reader, @NotNull String label, @NotNull Collection<String> notes) throws DBException {
        String[] server = SQLUndoTable.readRow(reader, "SELECT"
            + " (SELECT VALUE FROM NLS_DATABASE_PARAMETERS WHERE PARAMETER = 'NLS_CHARACTERSET'),"
            + " (SELECT VALUE FROM NLS_DATABASE_PARAMETERS WHERE PARAMETER = 'NLS_NCHAR_CHARACTERSET'),"
            + " (SELECT COUNT(*) FROM SESSION_PRIVS WHERE PRIVILEGE = 'EXEMPT REDACTION POLICY') FROM DUAL");
        charset = server[0];
        unicode = "AL32UTF8".equals(charset);
        nationalUtf16 = "AL16UTF16".equals(server[1]);
        Set<String> redacted = new HashSet<>();
        if (!SQLUndoTable.isTrue(server[2])) {
            List<String[]> rows = readRedacted(reader);
            if (rows == null) {
                unproven = true;
            } else {
                rows.forEach(row -> redacted.add(row[0]));
            }
        }
        types = new HashMap<>();
        for (String[] row : reader.read("SELECT COLUMN_NAME, DATA_TYPE, DATA_LENGTH, CHAR_LENGTH, DATA_PRECISION, DATA_SCALE, CHAR_USED"
            + " FROM ALL_TAB_COLS WHERE OWNER = ? AND TABLE_NAME = ? AND USER_GENERATED = 'YES'", table.parts)) {
            types.put(row[0], getType(row, redacted.contains(row[0])));
        }
    }

    @Nullable
    private List<String[]> readRedacted(@NotNull Reader reader) throws DBException {
        // Asked first without the view: a query that names a view the login does not have is an error of its own
        if (SQLUndoTable.toInt(SQLUndoTable.readRow(reader,
            "SELECT COUNT(*) FROM ALL_VIEWS WHERE OWNER = 'SYS' AND VIEW_NAME = 'REDACTION_COLUMNS'")[0]) == 0) {
            return null;
        }
        return reader.read("SELECT COLUMN_NAME FROM SYS.REDACTION_COLUMNS WHERE OBJECT_OWNER = ? AND OBJECT_NAME = ?", table.parts);
    }

    @NotNull
    private Type getType(@NotNull String[] row, boolean masked) {
        String type = row[1] == null ? "?" : row[1];
        int length = SQLUndoTable.toInt(row[2]);
        String name = switch (type) {
            case "VARCHAR2", "CHAR" -> getLength(type, "C".equals(row[6]) ? row[3] + " CHAR" : row[2]);
            case "NVARCHAR2", "NCHAR" -> getLength(type, row[3]);
            case "RAW" -> getLength(type, row[2]);
            case "NUMBER" -> getLength(type, row[4] == null ? null : row[5] == null || row[5].equals("0") ? row[4] : row[4] + "," + row[5]);
            default -> type;
        };
        Kind kind = switch (type) {
            case "NUMBER", "FLOAT" -> Kind.NUMBER;
            case "BINARY_DOUBLE" -> Kind.DOUBLE;
            case "BINARY_FLOAT" -> Kind.FLOAT;
            case "VARCHAR2", "NVARCHAR2", "CLOB", "NCLOB" -> Kind.TEXT;
            case "RAW", "BLOB" -> Kind.BINARY;
            default -> Kind.SAME_TYPE;
        };
        // Times come with all nine digits whatever the column keeps
        String group = type.startsWith("TIMESTAMP") || type.startsWith("INTERVAL") ? type.replaceAll("\\(\\d+\\)", "") : name;
        return new Type(name, kind, group, name, type.endsWith("LOB") ? 0 : Math.max(length * 2, 64), masked,
            // NUMBER(*,0) has a scale without a precision
            type.equals("NUMBER") || type.equals("FLOAT") ? type + " " + row[4] + " " + row[5] : name + " " + charset, getKeeps(type, row));
    }

    @NotNull
    private Predicate<String> getKeeps(@NotNull String type, @NotNull String[] row) {
        if (type.startsWith("TIMESTAMP")) {
            return keepsFractions(getArgument(type, 6));
        }
        if (type.startsWith("INTERVAL DAY")) {
            return keepsFractions(getArgument(type.substring(type.indexOf("TO")), 6));
        }
        // An empty text or RAW is NULL, an empty LOB is not
        return switch (type) {
            case "NUMBER" -> row[4] == null && row[5] == null ? KEEPS_ALL
                : keepsDecimals(row[4] == null ? 38 : SQLUndoTable.toInt(row[4]), SQLUndoTable.toInt(row[5]));
            case "BINARY_DOUBLE", "BINARY_FLOAT", "BLOB" -> KEEPS_ALL;
            case "VARCHAR2" -> keepsTexts(SQLUndoTable.toInt("C".equals(row[6]) ? row[3] : row[2]), !"C".equals(row[6]), unicode)
                .and(text -> !text.isEmpty());
            case "NVARCHAR2" -> text -> !text.isEmpty() && text.length() <= SQLUndoTable.toInt(row[3]);
            case "CLOB" -> keepsTexts(0, false, unicode);
            case "NCLOB" -> KEEPS_ALL;
            case "RAW" -> text -> !text.isEmpty() && text.length() / 2 <= SQLUndoTable.toInt(row[2]);
            default -> KEEPS_UNKNOWN;
        };
    }

    @NotNull
    @Override
    Map<String, Writing> readWritings(@NotNull Reader reader) throws DBException {
        Set<String> always = new HashSet<>();
        reader.read("SELECT COLUMN_NAME FROM ALL_TAB_IDENTITY_COLS WHERE OWNER = ? AND TABLE_NAME = ? AND GENERATION_TYPE = 'ALWAYS'", table.parts)
            .forEach(row -> always.add(row[0]));
        Map<String, Writing> writings = new HashMap<>();
        for (String[] row : reader.read("SELECT COLUMN_NAME, CASE WHEN NULLABLE = 'N' AND DEFAULT_LENGTH IS NULL THEN 1 ELSE 0 END"
            + " FROM ALL_TAB_COLS WHERE OWNER = ? AND TABLE_NAME = ? AND USER_GENERATED = 'YES' AND (VIRTUAL_COLUMN = 'NO' OR DATA_TYPE_OWNER IS NOT NULL)",
            table.parts)) {
            // XMLTYPE and nested table columns are marked as virtual, see SQLUndoTableOracle
            boolean written = !always.contains(row[0]);
            writings.put(row[0], new Writing(SQLUndoTable.isTrue(row[1]), written, written));
        }
        return writings;
    }

    @Override
    boolean isMaskUnknown() {
        return unproven;
    }

    @Override
    boolean isProvable(@NotNull Column column) {
        Type type = getType(column);
        return !unproven || type.width() > 0 && type.kind() != Kind.DOUBLE && type.kind() != Kind.FLOAT
            && (!isNational(column) || nationalUtf16);
    }

    private boolean isNational(@NotNull Column column) {
        String name = getType(column).name();
        return name.startsWith("N") && !name.startsWith("NUMBER") || !unicode && (name.startsWith("VARCHAR2") || name.startsWith("CHAR"));
    }

    @Override
    void begin(@NotNull DBCSession session, @NotNull Reader reader) throws DBException {
        if (unproven) {
            // The proof has to see the same rows
            setAutoCommit(session, false);
            reader.read("SET TRANSACTION READ ONLY");
            try {
                digest = MessageDigest.getInstance("MD5");
            } catch (NoSuchAlgorithmException e) {
                throw new DBException("MD5 is not available", e);
            }
        }
    }

    @Override
    int getFetchRows(@NotNull DBCSession session, @NotNull Reader reader, @NotNull List<Column> columns) {
        long width = columns.stream().mapToLong(column -> getType(column).width()).sum();
        int rows = getFetchRows(width);
        return columns.stream().anyMatch(column -> getType(column).width() == 0) ? Math.min(rows, LOB_FETCH_ROWS) : rows;
    }

    @NotNull
    @Override
    List<String> getExpressions(@NotNull Column column) {
        Codec codec = column.codec();
        if (getType(column).width() > 0) {
            // NULL has no text. The value is not asked for a second time: a redacted number that can't be NULL fails with
            // ORA-12702 when it stands twice in a row
            return List.of(codec.expressions().size() == 1 ? "0" : "CASE WHEN (" + codec.expressions().get(1) + ") = 1 THEN 0 ELSE -1 END",
                codec.expressions().getFirst());
        }
        if (!getType(column).name().equals("BLOB")) {
            return super.getExpressions(column);
        }
        String size = codec.expressions().getFirst();
        return List.of("CASE WHEN " + size + " > " + MAX_BLOB + " AND " + size + " <= " + MAX_VALUE + " THEN -1 - " + size
            + " ELSE " + size + " END", codec.expressions().getLast());
    }

    @Override
    @NotNull
    Value getValue(@NotNull Column column, @NotNull String[] texts) {
        Value value = texts[1] == null && getType(column).width() > 0 ? Value.NULL : getValue(texts[0], texts[1], "");
        if (value.text() == null) {
            return value;
        }
        String type = getType(column).name();
        if (type.equals("DATE") || type.startsWith("TIMESTAMP")) {
            // A blank stands for the sign of the year
            return new Value(value.state(), value.text().strip(), "", 0);
        }
        // The server gives the bytes of the number
        Kind kind = getType(column).kind();
        if (kind != Kind.DOUBLE && kind != Kind.FLOAT) {
            return value;
        }
        ByteBuffer bytes = ByteBuffer.wrap(HexFormat.of().parseHex(value.text()));
        return new Value(value.state(), kind == Kind.DOUBLE ? Double.toString(bytes.getDouble()) : Float.toString(bytes.getFloat()), "", 0);
    }

    @NotNull
    @Override
    String[] getCodecTexts(@NotNull Column column, @NotNull String text, @NotNull String type) {
        return getType(column).name().equals("BLOB") ? new String[]{String.valueOf(text.length() / 2), text}
            : super.getCodecTexts(column, text, type);
    }

    @Override
    void beginRows(int columns) {
        sums = new long[columns];
    }

    @Override
    void textRead(int index, @NotNull Column column, @Nullable String text) {
        if (digest != null && text != null) {
            sums[index] += ByteBuffer.wrap(digest.digest(text.getBytes(isNational(column) ? StandardCharsets.UTF_16BE : StandardCharsets.UTF_8)))
                .getInt() & 0xFFFFFFFFL;
        }
    }

    @NotNull
    @Override
    List<Column> findMasked(@NotNull Reader reader, @NotNull List<Column> columns, @NotNull String condition) throws DBException {
        if (!unproven) {
            return List.of();
        }
        StringBuilder inner = new StringBuilder();
        StringBuilder outer = new StringBuilder();
        for (int i = 0; i < columns.size(); i++) {
            String text = columns.get(i).codec().expressions().getFirst();
            inner.append(i == 0 ? "" : ", ").append("COALESCE(SUM(CASE WHEN ").append(text)
                .append(" IS NOT NULL THEN TO_NUMBER(SUBSTR(RAWTOHEX(STANDARD_HASH(").append(text)
                .append(", 'MD5')), 1, 8), 'XXXXXXXX') END), 0) AS H").append(i);
            outer.append(i == 0 ? "" : ", ").append("CASE WHEN H").append(i).append(" = ").append(sums[i])
                .append(" THEN '" + SAME + "' ELSE 'other' END");
        }
        String[] same = SQLUndoTable.readRow(reader,
            "SELECT " + outer + " FROM (SELECT " + inner + " FROM " + table.fullName + " t" + condition + ")");
        List<Column> masked = new ArrayList<>();
        for (int i = 0; i < same.length; i++) {
            if (!SAME.equals(same[i])) {
                masked.add(columns.get(i));
            }
        }
        return masked;
    }

    @Nullable
    @Override
    KeyOrder getKeyOrder(@NotNull Column column) {
        Type type = getType(column);
        if (type.kind() == Kind.NUMBER) {
            return orderNumber(column);
        }
        return switch (type.name().replaceFirst("\\(.*", "")) {
            case "VARCHAR2", "CHAR" -> unicode ? orderText("code points", "%s", column, CODE_POINTS) : null;
            case "NVARCHAR2", "NCHAR" -> nationalUtf16 ? orderText("utf-16 units", "%s", column, Comparator.naturalOrder()) : null;
            case "DATE", "TIMESTAMP" -> type.name().contains("ZONE") ? null : orderText("date", "%s", column, Comparator.naturalOrder());
            default -> null;
        };
    }
}
