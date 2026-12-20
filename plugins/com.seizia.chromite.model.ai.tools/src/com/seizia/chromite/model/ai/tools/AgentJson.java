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

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.io.Reader;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Array;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLXML;
import java.sql.Types;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * JSON results of agent tools: result sets, values and size limits.
 *
 * 설계:
 * <ul>
 *     <li>표는 기본으로 행마다 객체({@code {"열": 값}})다. 모델이 열 이름과 값을 바로 짝지어 읽어 실수가 적다. 많은 행을 보낼 때는
 *     {@code format="arrays"}(열 목록 + 배열 행)로 크기를 줄인다.</li>
 *     <li>값: 수·참거짓은 JSON 수·참거짓, 날짜·시각은 ISO 문자열, 이진 값은 앞부분 16진수, LOB·긴 문자열은 칸 한도에서 자른다.
 *     정밀도를 잃지 않게 {@link BigDecimal}은 그대로 JSON 수로 쓴다.</li>
 *     <li>결과 크기는 쓰일 JSON 글 그대로 센다: 행, 행 사이의 쉼표, 표의 다른 멤버, 한 쪽이면 쪽의 멤버(offset, nextOffset, 서버 메시지,
 *     도구의 멤버)까지. 한도를 넘으면 그 행에서 멈추고 {@code truncated.bytes}를 켠다. 한 쪽은 넘으면 끝 행을 빼고 {@code rowCount}·
 *     {@code nextOffset}을 남긴 행에 맞춘다({@link Rows#page}). 그래서 한 쪽은 실행기의 자르기에 닿지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성
 * - 2026-11-08 시간대가 있는 시각(Oracle TIMESTAMP WITH [LOCAL] TIME ZONE)을 드라이버 글자로 읽음. 전에는 Oracle 드라이버 객체 이름
 *   ({@code oracle.sql.TIMESTAMPTZ@…})이 값 대신 나갔다(getErrorLog, getDeadlocks의 Oracle 경고 로그 시각)
 * - 2026-12-21 크기 한도를 쓰일 글 그대로 잼(쉼표, 표와 쪽의 멤버), 한 쪽은 넘으면 끝 행을 빼고 {@code rowCount}·{@code nextOffset}을 맞춤,
 *   {@code truncated.cells}는 남긴 행만 셈. 전에는 행 길이만 더해 쪽이 1 MB를 넘었고, 실행기가 끝 행을 빼거나 마지막 값을 잘라도
 *   {@code nextOffset}이 그 행을 지나가서 다음 쪽이 그 행을 건너뛰었다 (결함 651, docs/chromite/ai-agent.md "결과 자르기")
 */
public final class AgentJson {

    public static final Gson GSON = new GsonBuilder().disableHtmlEscaping().serializeNulls().create();
    // oracle.jdbc.OracleTypes.TIMESTAMPTZ / TIMESTAMPLTZ (the driver is not a dependency of this bundle)
    private static final int ORACLE_TIMESTAMPTZ = -101;
    private static final int ORACLE_TIMESTAMPLTZ = -102;
    private static final int BINARY_PREVIEW_BYTES = 64;

    private AgentJson() {
    }

    @NotNull
    public static String toText(@NotNull JsonElement json) {
        return GSON.toJson(json);
    }

    /**
     * Reads a result set into {@code {columns, rows, rowCount, hasMore, truncated}}: rows up to the row limit and while the
     * table as it will be written stays within the size limit.
     *
     * @param objects rows as objects (true) or arrays (false)
     */
    @NotNull
    public static JsonObject readResultSet(
        @NotNull ResultSet rs,
        @NotNull AgentLimits limits,
        boolean objects
    ) throws SQLException {
        return readRows(rs, limits, objects).table();
    }

    /**
     * Reads the rows of a result set as {@link #readResultSet} does, to be written as a table ({@link Rows#table}) or as one
     * page of rows ({@link Rows#page}).
     */
    @NotNull
    static Rows readRows(
        @NotNull ResultSet rs,
        @NotNull AgentLimits limits,
        boolean objects
    ) throws SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        int count = meta.getColumnCount();
        String[] names = new String[count];
        int[] types = new int[count];
        JsonArray columns = new JsonArray();
        for (int i = 0; i < count; i++) {
            String label = meta.getColumnLabel(i + 1);
            names[i] = label == null || label.isEmpty() ? "col" + (i + 1) : label;
            types[i] = meta.getColumnType(i + 1);
            if (objects) {
                columns.add(names[i]);
            } else {
                JsonObject column = new JsonObject();
                column.addProperty("name", names[i]);
                column.addProperty("type", meta.getColumnTypeName(i + 1));
                columns.add(column);
            }
        }
        Rows rows = new Rows(columns, limits.maxBytes());
        while (rs.next()) {
            if (rows.size() >= limits.maxRows()) {
                rows.hasMore = true;
                break;
            }
            JsonElement row;
            int cutCells = 0;
            if (objects) {
                JsonObject object = new JsonObject();
                for (int i = 0; i < count; i++) {
                    Value value = readValue(rs, i + 1, types[i], limits.maxCellChars());
                    cutCells += value.cut ? 1 : 0;
                    // Duplicate labels (two "name" columns) would overwrite each other
                    String key = object.has(names[i]) ? names[i] + "_" + (i + 1) : names[i];
                    object.add(key, value.json);
                }
                row = object;
            } else {
                JsonArray array = new JsonArray();
                for (int i = 0; i < count; i++) {
                    Value value = readValue(rs, i + 1, types[i], limits.maxCellChars());
                    cutCells += value.cut ? 1 : 0;
                    array.add(value.json);
                }
                row = array;
            }
            int length = GSON.toJson(row).length();
            if (rows.boundWith(length, cutCells) > limits.maxBytes()) {
                rows.bytesCut = true;
                rows.hasMore = true;
                break;
            }
            rows.add(row, length, cutCells);
        }
        return rows;
    }

    /**
     * Rows read from a result set, with the characters each takes as written and the number of its values cut at the cell
     * limit: a table or a page is measured as it will be written, and a page left without its last rows, without writing the
     * rows again (a page holds up to 10,000 of them).
     * <p>
     * The size is that of the whole text, not of the rows alone: the commas between rows and the members around them count
     * too. Counting the rows alone let a page over the size limit through, and the executor then cut it
     * ({@code AIToolExecutor.fit}): it left out the last rows (or cut the last value) while {@code rowCount} and
     * {@code nextOffset} still counted them, so the next page skipped them.
     */
    static final class Rows {
        private final JsonArray columns;
        private final int columnsLength;
        private final int maxBytes;
        private final List<JsonElement> items = new ArrayList<>();
        // At index n: the characters of the first n rows' JSON, and the number of their values cut at the cell limit
        private final List<Long> lengths = new ArrayList<>(List.of(0L));
        private final List<Integer> cuts = new ArrayList<>(List.of(0));
        private boolean hasMore;
        private boolean bytesCut;

        private Rows(@NotNull JsonArray columns, int maxBytes) {
            this.columns = columns;
            this.columnsLength = GSON.toJson(columns).length();
            this.maxBytes = maxBytes;
        }

        private int size() {
            return items.size();
        }

        private void add(@NotNull JsonElement row, int length, int cutCells) {
            items.add(row);
            lengths.add(lengths.getLast() + length);
            cuts.add(cuts.getLast() + cutCells);
        }

        // Characters of the first n rows inside the rows array: each row, and a comma between two
        private long rowsLength(int n) {
            return lengths.get(n) + Math.max(0, n - 1);
        }

        /**
         * The most characters the table can take as written with one more row of this length: the members around the rows are
         * counted for their longest values (every flag false, the truncated member present), because whether more rows follow
         * is known only later.
         */
        private long boundWith(int length, int cutCells) {
            int n = size() + 1;
            JsonObject frame = new JsonObject();
            frame.add("columns", new JsonArray());
            frame.add("rows", new JsonArray());
            frame.addProperty("rowCount", n);
            frame.addProperty("hasMore", false);
            frame.add("truncated", truncated(false, cuts.getLast() + cutCells, false));
            // The empty column list of the frame stands for the real one
            return GSON.toJson(frame).length() - 2 + columnsLength + rowsLength(size()) + (size() > 0 ? 1 : 0) + length;
        }

        /**
         * The rows as a table, {@code {columns, rows, rowCount, hasMore, truncated}}.
         */
        @NotNull
        JsonObject table() {
            return build(size(), true, hasMore, bytesCut, null, null);
        }

        /**
         * The rows as one page: the table with {@code offset}, {@code nextOffset} when more rows follow, and the members of
         * {@code more} after them (a statement's messages, the tool's own members). Over the size limit as written, the page
         * leaves out its last rows until it fits; {@code rowCount}, {@code hasMore}, {@code truncated} and {@code nextOffset}
         * then describe the rows it keeps, so {@code nextOffset} is the first row not returned. Only members that alone are
         * over the limit can keep the page over it.
         */
        @NotNull
        JsonObject page(int offset, @NotNull JsonObject more) {
            int kept = size();
            boolean pageHasMore = hasMore;
            boolean pageBytesCut = bytesCut;
            while (kept > 0) {
                // The page without the rows' text, which is counted from the lengths kept
                long excess = GSON.toJson(build(kept, false, pageHasMore, pageBytesCut, offset, more)).length() + rowsLength(kept) -
                    maxBytes;
                if (excess <= 0) {
                    break;
                }
                // Leave out the last rows that make up the excess, then measure again: hasMore, truncated and nextOffset can grow
                while (kept > 0 && excess > 0) {
                    excess -= lengths.get(kept) - lengths.get(kept - 1) + (kept > 1 ? 1 : 0);
                    kept--;
                }
                pageHasMore = true;
                pageBytesCut = true;
            }
            return build(kept, true, pageHasMore, pageBytesCut, offset, more);
        }

        @NotNull
        private JsonObject build(
            int n,
            boolean withRows,
            boolean tableHasMore,
            boolean tableBytesCut,
            @Nullable Integer offset,
            @Nullable JsonObject more
        ) {
            JsonArray rows = new JsonArray();
            if (withRows) {
                items.subList(0, n).forEach(rows::add);
            }
            JsonObject result = new JsonObject();
            result.add("columns", columns);
            result.add("rows", rows);
            result.addProperty("rowCount", n);
            result.addProperty("hasMore", tableHasMore);
            int cutCells = cuts.get(n);
            if (tableHasMore || cutCells > 0) {
                result.add("truncated", truncated(tableHasMore && !tableBytesCut, cutCells, tableBytesCut));
            }
            if (offset != null) {
                result.addProperty("offset", offset);
                if (tableHasMore) {
                    result.addProperty("nextOffset", offset + n);
                }
            }
            if (more != null) {
                more.entrySet().forEach(e -> result.add(e.getKey(), e.getValue()));
            }
            return result;
        }

        @NotNull
        private static JsonObject truncated(boolean rows, int cells, boolean bytes) {
            JsonObject truncated = new JsonObject();
            truncated.addProperty("rows", rows);
            truncated.addProperty("cells", cells);
            truncated.addProperty("bytes", bytes);
            return truncated;
        }
    }

    /**
     * One value as JSON, cut at the cell limit.
     */
    record Value(@NotNull JsonElement json, boolean cut) {
    }

    @NotNull
    static Value readValue(@NotNull ResultSet rs, int index, int sqlType, int maxChars) throws SQLException {
        Object value;
        switch (sqlType) {
            case Types.CLOB, Types.NCLOB, Types.LONGVARCHAR, Types.LONGNVARCHAR -> {
                Reader reader = rs.getCharacterStream(index);
                if (reader == null) {
                    return new Value(JsonNull.INSTANCE, false);
                }
                try (reader) {
                    char[] buffer = new char[maxChars + 1];
                    int read = 0;
                    int n;
                    while (read < buffer.length && (n = reader.read(buffer, read, buffer.length - read)) > 0) {
                        read += n;
                    }
                    boolean cut = read > maxChars;
                    return new Value(new JsonPrimitive(new String(buffer, 0, Math.min(read, maxChars)) + (cut ? "..." : "")), cut);
                } catch (java.io.IOException e) {
                    throw new SQLException("Can't read a text value", e);
                }
            }
            case Types.BLOB, Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY -> {
                byte[] bytes = rs.getBytes(index);
                if (bytes == null) {
                    return new Value(JsonNull.INSTANCE, false);
                }
                return binary(bytes);
            }
            case Types.TIMESTAMP_WITH_TIMEZONE, ORACLE_TIMESTAMPTZ, ORACLE_TIMESTAMPLTZ -> {
                // The Oracle driver's getObject gives oracle.sql.TIMESTAMPTZ, whose toString is not the value; its text is
                value = rs.getString(index);
            }
            default -> value = rs.getObject(index);
        }
        return toJson(value, maxChars);
    }

    @NotNull
    static Value toJson(@Nullable Object value, int maxChars) throws SQLException {
        if (value == null) {
            return new Value(JsonNull.INSTANCE, false);
        }
        if (value instanceof Boolean b) {
            return new Value(new JsonPrimitive(b), false);
        }
        if (value instanceof BigDecimal || value instanceof BigInteger || value instanceof Long || value instanceof Integer ||
            value instanceof Short || value instanceof Byte) {
            return new Value(new JsonPrimitive((Number) value), false);
        }
        if (value instanceof Double d) {
            return d.isNaN() || d.isInfinite() ? new Value(new JsonPrimitive(d.toString()), false) : new Value(new JsonPrimitive(d), false);
        }
        if (value instanceof Float f) {
            return f.isNaN() || f.isInfinite() ? new Value(new JsonPrimitive(f.toString()), false) : new Value(new JsonPrimitive(f), false);
        }
        if (value instanceof byte[] bytes) {
            return binary(bytes);
        }
        if (value instanceof Clob clob) {
            long length = clob.length();
            String text = clob.getSubString(1, (int) Math.min(length, maxChars));
            return new Value(new JsonPrimitive(length > maxChars ? text + "..." : text), length > maxChars);
        }
        if (value instanceof Blob blob) {
            return binary(blob.getBytes(1, (int) Math.min(blob.length(), BINARY_PREVIEW_BYTES + 1)));
        }
        if (value instanceof SQLXML xml) {
            return text(xml.getString(), maxChars);
        }
        if (value instanceof Array array) {
            Object[] items = (Object[]) array.getArray();
            JsonArray json = new JsonArray();
            boolean cut = false;
            for (Object item : items) {
                Value v = toJson(item, maxChars);
                cut |= v.cut;
                json.add(v.json);
            }
            return new Value(json, cut);
        }
        if (value instanceof Date || value instanceof TemporalAccessor) {
            return new Value(new JsonPrimitive(value.toString()), false);
        }
        return text(value.toString(), maxChars);
    }

    @NotNull
    private static Value text(@Nullable String text, int maxChars) {
        if (text == null) {
            return new Value(JsonNull.INSTANCE, false);
        }
        if (text.length() > maxChars) {
            return new Value(new JsonPrimitive(text.substring(0, maxChars) + "..."), true);
        }
        return new Value(new JsonPrimitive(text), false);
    }

    @NotNull
    private static Value binary(@NotNull byte[] bytes) {
        boolean cut = bytes.length > BINARY_PREVIEW_BYTES;
        byte[] shown = cut ? java.util.Arrays.copyOf(bytes, BINARY_PREVIEW_BYTES) : bytes;
        return new Value(new JsonPrimitive("0x" + HexFormat.of().formatHex(shown).toUpperCase() + (cut ? "..." : "")), cut);
    }

    /**
     * Lower-cases the column names of a table read with objects=true (columns and row keys).
     */
    public static void lowerCaseColumns(@NotNull JsonObject table) {
        JsonArray columns = table.getAsJsonArray("columns");
        if (columns != null) {
            JsonArray lower = new JsonArray();
            for (JsonElement c : columns) {
                lower.add(c.isJsonPrimitive() ? new JsonPrimitive(c.getAsString().toLowerCase(java.util.Locale.ROOT)) : c);
            }
            table.add("columns", lower);
        }
        JsonArray rows = table.getAsJsonArray("rows");
        if (rows != null) {
            JsonArray lowerRows = new JsonArray();
            for (JsonElement r : rows) {
                if (!r.isJsonObject()) {
                    lowerRows.add(r);
                    continue;
                }
                JsonObject row = new JsonObject();
                for (Map.Entry<String, JsonElement> e : r.getAsJsonObject().entrySet()) {
                    row.add(e.getKey().toLowerCase(java.util.Locale.ROOT), e.getValue());
                }
                lowerRows.add(row);
            }
            table.add("rows", lowerRows);
        }
    }

    /**
     * {@code {"error": message}} plus optional hint.
     */
    @NotNull
    public static JsonObject error(@NotNull String message, @Nullable String hint) {
        JsonObject json = new JsonObject();
        json.addProperty("error", message);
        if (hint != null) {
            json.addProperty("hint", hint);
        }
        return json;
    }
}
