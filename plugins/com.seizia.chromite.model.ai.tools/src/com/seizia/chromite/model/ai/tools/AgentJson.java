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
import com.seizia.chromite.ext.h2.data.H2GeometryValueHandler;
import com.seizia.chromite.ext.h2.data.H2RowValueHandler;
import com.seizia.chromite.ext.mssql.model.data.SQLServerDateTimeOffsetHandler;
import com.seizia.chromite.ext.mysql.MySQLConstants;
import com.seizia.chromite.ext.mysql.MySQLUtils;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.model.ai.AITextUtils;
import com.seizia.chromite.model.ai.agent.AISecretMask;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCDateTimeValueHandler;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.locationtech.jts.geom.Geometry;

import java.io.Reader;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Array;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLXML;
import java.sql.Struct;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * JSON results of agent tools: result sets, values and size limits.
 *
 * 설계:
 * <ul>
 *     <li>표는 기본으로 행마다 객체({@code {"열": 값}})다. 모델이 열 이름과 값을 바로 짝지어 읽어 실수가 적다. 많은 행을 보낼 때는
 *     {@code format="arrays"}(열 목록 + 배열 행)로 크기를 줄인다.</li>
 *     <li>값: 수·참거짓은 JSON 수·참거짓, 날짜·시각은 ISO 문자열, 이진 값은 앞부분 16진수, LOB·긴 문자열은 칸 한도에서 자른다(두 반쪽
 *     문자 사이면 한 자 앞에서: {@link AITextUtils#characterEnd}).
 *     정밀도를 잃지 않게 {@link BigDecimal}은 그대로 JSON 수로 쓴다.</li>
 *     <li>결과 크기는 쓰일 JSON 글 그대로 센다: 행, 행 사이의 쉼표, 표의 다른 멤버, 한 쪽이면 쪽의 멤버(offset, nextOffset, 서버 메시지,
 *     도구의 멤버)까지. 한도를 넘으면 그 행에서 멈추고 {@code truncated.bytes}를 켠다. 한 쪽은 넘으면 끝 행을 빼고 {@code rowCount}·
 *     {@code nextOffset}을 남긴 행에 맞춘다({@link Rows#page}). 그래서 한 쪽은 실행기의 자르기에 닿지 않는다.</li>
 *     <li>첫 행은 혼자 한도를 넘어도 빼지 않는다. 글 값을 칸 한도처럼 앞부분 + {@code "..."}로 줄여 들어가는 가장 긴 길이를 찾고,
 *     {@code truncated.cells}에 세고 {@code note}로 알린다({@link Rows#write}). 빼면 행 없는 쪽의 {@code nextOffset}이 제 {@code offset}이라
 *     모델이 같은 쪽을 끝없이 다시 불렀다. 행을 통째로 건너뛰는 것보다 값의 앞부분을 주는 편이 모델이 다음에 할 일(열을 줄이기)을 알기 쉽다.
 *     글이 아닌 값만으로 넘는 행(긴 수 배열)은 그대로 쓰고, 실행기가 자르고 {@code cut}에 적는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성
 * - 2026-11-08 시간대가 있는 시각(Oracle TIMESTAMP WITH [LOCAL] TIME ZONE)을 드라이버 글자로 읽음. 전에는 Oracle 드라이버 객체 이름
 *   ({@code oracle.sql.TIMESTAMPTZ@…})이 값 대신 나갔다(getErrorLog, getDeadlocks의 Oracle 경고 로그 시각)
 * - 2026-12-21 크기 한도를 쓰일 글 그대로 잼(쉼표, 표와 쪽의 멤버), 한 쪽은 넘으면 끝 행을 빼고 {@code rowCount}·{@code nextOffset}을 맞춤,
 *   {@code truncated.cells}는 남긴 행만 셈. 전에는 행 길이만 더해 쪽이 1 MB를 넘었고, 실행기가 끝 행을 빼거나 마지막 값을 잘라도
 *   {@code nextOffset}이 그 행을 지나가서 다음 쪽이 그 행을 건너뛰었다 (결함 651, docs/chromite/ai-agent.md "결과 자르기")
 * - 2026-12-21 혼자 크기 한도를 넘는 첫 행을 빼지 않고 글을 줄여 씀({@link Rows#write}). 전에는 그 행에서 쪽이 0행, {@code hasMore} true,
 *   {@code nextOffset} = {@code offset}이 되어 쪽 넘기기가 멈췄고, 쪽 없는 표는 그 행을 돌려줄 길이 없었다
 *   (결함 652, docs/chromite/ai-agent.md "한도보다 큰 행 하나")
 * - 2026-12-21 칸 한도에서 글을 자르는 세 길(글, 문자 스트림, {@link Clob})이 두 반쪽 문자를 가르지 않음({@link AITextUtils#characterEnd}).
 *   전에는 한도가 쌍 사이면 반쪽이 남았다. 스트림과 {@link Clob}은 한도 뒤 한 자까지 읽어 글과 같은 규칙으로 자른다
 *   (결함 653, docs/chromite/ai-agent.md "두 반쪽 문자를 가르지 않는 자르기")
 * - 2026-12-24 {@link #error}가 연결 URL의 비밀번호를 가림({@link AISecretMask}) (작업 703, docs/chromite/ai-agent.md "저장된 비밀번호 가리기")
 * - 2026-12-26 PostgreSQL {@code refcursor}를 커서의 이름으로 읽음({@link #readObject}). 전에는 드라이버가 커서를 읽고 닫아 이어지는 {@code FETCH}가
 *   실패했고, 값은 드라이버 객체 이름이었다 (작업 763, docs/chromite/swing-value-editors.md "PostgreSQL 커서")
 * - 2026-12-27 메모리에서 만든 행도 같은 한도로 씀({@link #toTable}) (작업 897, docs/chromite/index-advice.md)
 * - 2026-12-28 기원전 날짜를 앱의 표처럼 {@code 0044-03-15 BC}로 씀({@link #dateText}): 서기 44년과 같은 글이라 모델이 그 값을 키로 돌려주면
 *   서기 행이 바뀌었다. Oracle의 연도는 네 자리로 쓰고, 시간대가 있는 시각을 {@link #readObject}가 글로 읽음: 내보낸 파일에 드라이버 객체
 *   이름이 나갔다 (작업 936, docs/chromite/bc-dates.md "Agent 도구")
 * - 2026-12-28 PostgreSQL의 무한대를 {@code infinity}로 쓰고, 9999년 뒤의 {@code date}의 연도를 자르지 않음: {@code 8994-08-17} 같은 다른
 *   날짜가 나갔다. Oracle의 지역 시간대에 두 번 있는 시각은 오프셋으로 씀 (작업 957, docs/chromite/ai-agent.md "시간대가 있는 시각")
 * - 2026-12-28 시각의 소수부와 오프셋, XML, PostgreSQL {@code money}, MySQL의 JSON과 {@code YEAR}, Oracle BLOB을 값 그대로 읽음
 *   ({@link #readObject}): 드라이버 객체의 이름이나 다른 값이 나갔다. JSON 파일의 이진 값을 자르지 않고, 긴 글이 있는 테이블도 씀 (작업 972,
 *   docs/chromite/ai-agent.md "복사하고 내보내는 값")
 * - 2026-12-28 SQLite의 값을 칸마다 그 형식으로 읽음({@link #readRows}): 열의 첫 값이 이진이면 다른 행의 글과 수도 바이트로 나가, 그 값으로 행을
 *   찾지 못했다 (작업 997, docs/chromite/ai-agent.md "SQLite의 섞인 열")
 * - 2026-12-28 앱의 시간대에 없는 시각(서머타임이 건너뛴 02:30, 1582년 10월 10일)을 그리드와 같은 방법으로 읽음({@link #readObject}): 03:30으로
 *   읽어, 모델이 그 값을 키로 돌려주면 03:30 행이 바뀌었다. MySQL의 {@code date}가 그런 날이면 질의 전체가 실패했다
 *   (작업 983, docs/chromite/missing-times.md)
 * - 2026-12-28 SQL Server {@code datetimeoffset}의 1582년 전 값을 그리드처럼 서버의 날짜로 읽음: 드라이버의 글은 다른 날이거나 없는 윤일이라
 *   {@code copyTable}이 실패했다 (작업 1028, docs/chromite/offset-seconds.md)
 * - 2026-12-28 MySQL·MariaDB의 0이 든 날짜와 그 달에 없는 날을 서버의 글로 읽음({@link #readObject}): {@code 2026-00-10}이 2025-12-10으로,
 *   {@code 0000-00-00}이 NULL로 나갔다 (작업 1113, docs/chromite/mysql-zero-dates.md)
 * - 2026-12-29 H2의 옛 날짜와 시각을 java.time으로 다시 읽음({@link #readH2Time}): 1500-01-01이 1499-12-23으로 나가, 그 값을 키로 돌려주면
 *   행을 찾지 못했다. 배열의 요소도 같다 (작업 1214, docs/chromite/bc-dates.md "H2")
 * - 2026-12-29 PostgreSQL 배열의 요소를 열의 값처럼 읽고, 배열의 배열과 Oracle 객체를 JSON 배열로 씀({@link #toJson}): 시각의 소수부와
 *   오프셋이 빠지고, 드라이버 객체의 이름이 나가고, {@code money[]}가 있는 질의는 실패했다 (작업 1257, docs/chromite/ai-agent.md "배열과 객체")
 * - 2026-12-29 {@link #isH2Array}를 복사와 내보내기가 씀 (작업 1306)
 * - 2027-01-02 {@code copyTable}이 PostgreSQL 드라이버의 배열을 알아보게 함({@link #isPostgreSQLArray}) (작업 1410)
 * - 2027-01-02 H2의 {@code JSON}, {@code ROW}, {@code UUID}를 글로 읽음({@link #readShownObject}): 16진수와 드라이버 객체의 이름이 나갔다. {@code DECFLOAT}의 {@code NaN}이
 *   질의 전체를 실패시키던 것도 고침 (작업 1414, docs/chromite/ai-agent.md "H2의 JSON과 ROW")
 * - 2027-01-02 H2의 기하를 결과 표의 글로 읽음({@link #toH2Text}). SRID가 빠졌다 (작업 1420, 같은 절)
 */
public final class AgentJson {

    public static final Gson GSON = new GsonBuilder().disableHtmlEscaping().serializeNulls().create();
    // oracle.jdbc.OracleTypes (the driver is not a dependency of this bundle)
    static final int ORACLE_BINARY_FLOAT = 100;
    static final int ORACLE_BINARY_DOUBLE = 101;
    static final int ORACLE_TIMESTAMPTZ = -101;
    static final int ORACLE_TIMESTAMPLTZ = -102;
    // microsoft.sql.Types.DATETIMEOFFSET
    static final int SQL_SERVER_DATETIMEOFFSET = -155;
    // org.postgresql.PGStatement.DATE_POSITIVE_INFINITY / DATE_NEGATIVE_INFINITY, the milliseconds of an infinite date or timestamp
    private static final long POSTGRESQL_INFINITY = 9223372036825200000L;
    private static final long POSTGRESQL_NEGATIVE_INFINITY = -9223372036832400000L;
    // The start of the year 10000 in the first time zone to reach it, or some hours before
    private static final long YEAR_10000 = 253_402_214_400_000L;
    // The driver's object of a TIMESTAMP, whose text has no leading zeros of the year and an ISO year for the years BC (-43)
    private static final String ORACLE_TIMESTAMP_CLASS = "oracle.sql.TIMESTAMP";
    // The driver's array, also of an element that is an array
    private static final String H2_ARRAY_CLASS = "org.h2.jdbc.JdbcArray";
    private static final String H2_TYPE_JSON = "JSON";
    private static final String H2_TYPE_UUID = "UUID";
    private static final String H2_TYPE_DECFLOAT = "DECFLOAT";
    private static final String POSTGRESQL_ARRAY_CLASS = "org.postgresql.jdbc.PgArray";
    private static final Pattern YEAR = Pattern.compile("^-?\\d+(?=-)");
    private static final int BINARY_PREVIEW_BYTES = 64;
    private static final int READ_BUFFER_CHARACTERS = 8192;
    // The end of a value that was cut
    static final String CUT = "...";
    // A cell limit for values that are written whole, binary ones too
    static final int WHOLE_VALUE = Integer.MAX_VALUE / 4;

    private AgentJson() {
    }

    @NotNull
    public static String toText(@NotNull JsonElement json) {
        return GSON.toJson(json);
    }

    /**
     * Reads a result set into {@code {columns, rows, rowCount, hasMore, truncated}}: rows up to the row limit and while the
     * table as it will be written stays within the size limit, and the first row always (its texts shortened when it alone is
     * over the limit, {@code note} then says so).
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
     * Writes rows made in memory as {@link #readResultSet} writes those of a result set, within the same limits.
     */
    @NotNull
    static JsonObject toTable(@NotNull List<String> columns, @NotNull List<JsonObject> objects, @NotNull AgentLimits limits) {
        JsonArray names = new JsonArray();
        columns.forEach(names::add);
        Rows rows = new Rows(names, limits.maxBytes(), limits.maxCellChars());
        for (JsonObject row : objects) {
            int length = GSON.toJson(row).length();
            if (rows.size() >= limits.maxRows()) {
                rows.hasMore = true;
                break;
            }
            if (rows.size() > 0 && rows.boundWith(length, 0) > limits.maxBytes()) {
                rows.bytesCut = true;
                rows.hasMore = true;
                break;
            }
            rows.add(row, length, 0, new boolean[columns.size()]);
        }
        return rows.table();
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
        JsonArray columns = new JsonArray();
        for (int i = 0; i < count; i++) {
            String label = meta.getColumnLabel(i + 1);
            names[i] = label == null || label.isEmpty() ? "col" + (i + 1) : label;
            if (objects) {
                columns.add(names[i]);
            } else {
                JsonObject column = new JsonObject();
                column.addProperty("name", names[i]);
                column.addProperty("type", meta.getColumnTypeName(i + 1));
                columns.add(column);
            }
        }
        Rows rows = new Rows(columns, limits.maxBytes(), limits.maxCellChars());
        while (rs.next()) {
            if (rows.size() >= limits.maxRows()) {
                rows.hasMore = true;
                break;
            }
            // The type is asked for every row: a column of SQLite holds values of several types, and its driver tells that of the
            // current row
            JsonElement row;
            int cutCells = 0;
            boolean[] cellCuts = new boolean[count];
            if (objects) {
                JsonObject object = new JsonObject();
                for (int i = 0; i < count; i++) {
                    Value value = readValue(rs, i + 1, meta.getColumnType(i + 1), limits.maxCellChars());
                    cutCells += value.cut ? 1 : 0;
                    cellCuts[i] = value.cut;
                    // Duplicate labels (two "name" columns) would overwrite each other
                    String key = object.has(names[i]) ? names[i] + "_" + (i + 1) : names[i];
                    object.add(key, value.json);
                }
                row = object;
            } else {
                JsonArray array = new JsonArray();
                for (int i = 0; i < count; i++) {
                    Value value = readValue(rs, i + 1, meta.getColumnType(i + 1), limits.maxCellChars());
                    cutCells += value.cut ? 1 : 0;
                    cellCuts[i] = value.cut;
                    array.add(value.json);
                }
                row = array;
            }
            int length = GSON.toJson(row).length();
            // The first row stays even alone over the limit: it is written with its texts shortened (Rows#write), so that a
            // page always returns a row and the next page starts after it
            if (rows.size() > 0 && rows.boundWith(length, cutCells) > limits.maxBytes()) {
                rows.bytesCut = true;
                rows.hasMore = true;
                break;
            }
            rows.add(row, length, cutCells, cellCuts);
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
     * <p>
     * A table or page keeps its first row even when that row alone is over the size limit, with its texts shortened
     * ({@link #write}). Left out, it made a page of no rows whose {@code nextOffset} was its own offset: a model following
     * {@code nextOffset} asked for the same page again and again, and a table without paging never returned the row.
     */
    static final class Rows {
        private final JsonArray columns;
        private final int columnsLength;
        private final int maxBytes;
        private final int maxCellChars;
        private final List<JsonElement> items = new ArrayList<>();
        // At index n: the characters of the first n rows' JSON, and the number of their values cut at the cell limit
        private final List<Long> lengths = new ArrayList<>(List.of(0L));
        private final List<Integer> cuts = new ArrayList<>(List.of(0));
        // Which values of the first row were cut at the cell limit when read: shortened, each of them still counts once
        private boolean[] firstCellCuts;
        private boolean hasMore;
        private boolean bytesCut;

        private Rows(@NotNull JsonArray columns, int maxBytes, int maxCellChars) {
            this.columns = columns;
            this.columnsLength = GSON.toJson(columns).length();
            this.maxBytes = maxBytes;
            this.maxCellChars = maxCellChars;
        }

        private int size() {
            return items.size();
        }

        private void add(@NotNull JsonElement row, int length, int cutCells, @NotNull boolean[] cellCuts) {
            if (items.isEmpty()) {
                firstCellCuts = cellCuts;
            }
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
            return write(size(), hasMore, bytesCut, null, null);
        }

        /**
         * The rows as one page: the table with {@code offset}, {@code nextOffset} when more rows follow, and the members of
         * {@code more} after them (a statement's messages, the tool's own members). Over the size limit as written, the page
         * leaves out its last rows until it fits, but never its first ({@link #write}); {@code rowCount}, {@code hasMore},
         * {@code truncated} and {@code nextOffset} then describe the rows it keeps, so {@code nextOffset} is the first row not
         * returned and comes after {@code offset} whenever a row was read. Only members that alone are over the limit, or
         * values other than texts in a row alone over it, can keep the page over it.
         */
        @NotNull
        JsonObject page(int offset, @NotNull JsonObject more) {
            int kept = size();
            boolean pageHasMore = hasMore;
            boolean pageBytesCut = bytesCut;
            while (kept > 1) {
                // The page without the rows' text, which is counted from the lengths kept
                long excess = GSON.toJson(build(kept, false, pageHasMore, pageBytesCut, offset, more, null)).length() +
                    rowsLength(kept) - maxBytes;
                if (excess <= 0) {
                    break;
                }
                // Leave out the last rows that make up the excess, then measure again: hasMore, truncated and nextOffset can grow
                while (kept > 1 && excess > 0) {
                    excess -= lengths.get(kept) - lengths.get(kept - 1) + 1;
                    kept--;
                }
                pageHasMore = true;
                pageBytesCut = true;
            }
            return write(kept, pageHasMore, pageBytesCut, offset, more);
        }

        /**
         * The table or page of the first {@code n} rows. One row over the size limit as written, alone or with the page's
         * members, is written with its texts shortened ({@link #shortenFirst}); a row that does not fit even so is written as
         * it is, and the executor then cuts the result and names what it cut ({@code AIToolExecutor.fit}).
         */
        @NotNull
        private JsonObject write(
            int n,
            boolean tableHasMore,
            boolean tableBytesCut,
            @Nullable Integer offset,
            @Nullable JsonObject more
        ) {
            Shortened first = null;
            if (n == 1 &&
                GSON.toJson(build(1, false, tableHasMore, tableBytesCut, offset, more, null)).length() + rowsLength(1) > maxBytes
            ) {
                first = shortenFirst(tableHasMore, tableBytesCut, offset, more);
            }
            return build(n, true, tableHasMore, tableBytesCut, offset, more, first);
        }

        /**
         * The first row with every text longer than some number of characters cut to that many characters and
         * {@code "..."}, as the cell limit cuts a value, for the most characters (below the cell limit, at least
         * {@link AgentLimits#MIN_CELL_CHARS}) at which the table or page fits the size limit as written. Null when it does
         * not fit even at the fewest: what is left is not text (numbers, a long array of them), or the members alone are over.
         */
        @Nullable
        private Shortened shortenFirst(
            boolean tableHasMore,
            boolean tableBytesCut,
            @Nullable Integer offset,
            @Nullable JsonObject more
        ) {
            int low = AgentLimits.MIN_CELL_CHARS;
            int high = maxCellChars - 1;
            if (high < low) {
                return null;
            }
            Shortened best = shorten(items.getFirst(), firstCellCuts, low);
            if (written(best, tableHasMore, tableBytesCut, offset, more) > maxBytes) {
                return null;
            }
            // The size mostly grows with the characters kept (not exactly: a text one or two characters longer than the cut is
            // longer cut, with "..."), so the search returns a count that fits, not always the largest
            while (low < high) {
                int middle = (low + high + 1) >>> 1;
                Shortened candidate = shorten(items.getFirst(), firstCellCuts, middle);
                if (written(candidate, tableHasMore, tableBytesCut, offset, more) <= maxBytes) {
                    low = middle;
                    best = candidate;
                } else {
                    high = middle - 1;
                }
            }
            return best;
        }

        private long written(
            @NotNull Shortened first,
            boolean tableHasMore,
            boolean tableBytesCut,
            @Nullable Integer offset,
            @Nullable JsonObject more
        ) {
            return GSON.toJson(build(1, false, tableHasMore, tableBytesCut, offset, more, first)).length() + first.length();
        }

        /**
         * @param first the first row shortened in place of the row as read, or null
         */
        @NotNull
        private JsonObject build(
            int n,
            boolean withRows,
            boolean tableHasMore,
            boolean tableBytesCut,
            @Nullable Integer offset,
            @Nullable JsonObject more,
            @Nullable Shortened first
        ) {
            JsonArray rows = new JsonArray();
            if (withRows) {
                items.subList(0, n).forEach(rows::add);
                if (first != null) {
                    rows.set(0, first.row());
                }
            }
            JsonObject result = new JsonObject();
            result.add("columns", columns);
            result.add("rows", rows);
            result.addProperty("rowCount", n);
            result.addProperty("hasMore", tableHasMore);
            int cutCells = first != null ? first.cutCells() : cuts.get(n);
            if (tableHasMore || cutCells > 0) {
                result.add("truncated", truncated(tableHasMore && !tableBytesCut, cutCells, tableBytesCut));
            }
            if (first != null) {
                result.addProperty("note", "The row alone was over the size limit, so its texts longer than " + first.chars() +
                    " characters were cut to at most their first " + first.chars() + " characters followed by \"...\" (counted in " +
                    "truncated.cells). Select fewer columns to read more of them.");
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

        /**
         * A row with each text longer than {@code chars} characters cut to them, as {@link #shortenValue} cuts it.
         *
         * @param cellCuts which values were cut at the cell limit when read; with those cut here, {@code cutCells}
         */
        @NotNull
        private static Shortened shorten(@NotNull JsonElement row, @NotNull boolean[] cellCuts, int chars) {
            JsonElement shortened;
            int cutCells = 0;
            int i = 0;
            if (row.isJsonObject()) {
                JsonObject object = new JsonObject();
                for (Map.Entry<String, JsonElement> e : row.getAsJsonObject().entrySet()) {
                    Value value = shortenValue(e.getValue(), chars);
                    cutCells += value.cut() || cellCuts[i] ? 1 : 0;
                    object.add(e.getKey(), value.json());
                    i++;
                }
                shortened = object;
            } else {
                JsonArray array = new JsonArray();
                for (JsonElement item : row.getAsJsonArray()) {
                    Value value = shortenValue(item, chars);
                    cutCells += value.cut() || cellCuts[i] ? 1 : 0;
                    array.add(value.json());
                    i++;
                }
                shortened = array;
            }
            return new Shortened(shortened, GSON.toJson(shortened).length(), cutCells, chars);
        }

        /**
         * A text longer than {@code chars} characters cut to its first {@code chars} and {@code "..."}, as the cell limit
         * cuts a value (a text already cut there is the value's start too), but without splitting a character of two halves;
         * the texts of an array value likewise. Other values stay as they are.
         */
        @NotNull
        private static Value shortenValue(@NotNull JsonElement value, int chars) {
            if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
                String text = value.getAsString();
                if (text.length() <= chars) {
                    return new Value(value, false);
                }
                return new Value(new JsonPrimitive(text.substring(0, AITextUtils.characterEnd(text, chars)) + "..."), true);
            }
            if (value.isJsonArray()) {
                JsonArray array = new JsonArray();
                boolean cut = false;
                for (JsonElement item : value.getAsJsonArray()) {
                    Value shortened = shortenValue(item, chars);
                    cut |= shortened.cut();
                    array.add(shortened.json());
                }
                return new Value(array, cut);
            }
            return new Value(value, false);
        }
    }

    /**
     * The first row of a table or page written with its texts shortened ({@link Rows#shortenFirst}).
     *
     * @param length   characters of the row as written
     * @param cutCells its values cut, at the cell limit or when shortened
     * @param chars    characters each text was cut to
     */
    private record Shortened(@NotNull JsonElement row, int length, int cutCells, int chars) {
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
                if (sqlType == Types.LONGVARCHAR && MySQLConstants.TYPE_JSON.equalsIgnoreCase(rs.getMetaData().getColumnTypeName(index))) {
                    // The MariaDB driver has no reader for MySQL's JSON
                    return text(rs.getString(index), maxChars);
                }
                Reader reader = rs.getCharacterStream(index);
                if (reader == null) {
                    return new Value(JsonNull.INSTANCE, false);
                }
                try (reader) {
                    char[] buffer = new char[Math.min(maxChars + 1, READ_BUFFER_CHARACTERS)];
                    StringBuilder text = new StringBuilder();
                    int n;
                    // The character after the limit is read too, so the cut can tell a character of two halves
                    while (text.length() <= maxChars && (n = reader.read(buffer, 0, Math.min(buffer.length, maxChars + 1 - text.length()))) > 0) {
                        text.append(buffer, 0, n);
                    }
                    return text(text.toString(), maxChars);
                } catch (java.io.IOException e) {
                    throw new SQLException("Can't read a text value", e);
                }
            }
            case Types.BLOB, Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY -> {
                if (sqlType == Types.BINARY && H2_TYPE_UUID.equals(rs.getMetaData().getColumnTypeName(index))) {
                    // The driver of H2 calls a UUID a BINARY
                    return text(rs.getString(index), maxChars);
                }
                byte[] bytes = rs.getBytes(index);
                if (bytes == null) {
                    return new Value(JsonNull.INSTANCE, false);
                }
                return binary(bytes, maxChars);
            }
            case Types.TIMESTAMP_WITH_TIMEZONE -> value = rs.getString(index);
            default -> value = readShownObject(rs, index, sqlType);
        }
        return toJson(value, maxChars);
    }

    /**
     * {@link #readObject} for a result or a file: a JSON of H2, which its driver gives as bytes, a ROW, which it gives as a
     * ResultSet, and a geometry, whose own text has no SRID, as text. copyTable needs the driver's objects of them.
     */
    @Nullable
    static Object readShownObject(@NotNull ResultSet rs, int index, int sqlType) throws SQLException {
        Object value = readObject(rs, index, sqlType);
        return (value instanceof byte[] || value instanceof ResultSet || value instanceof Geometry) && isH2(rs.getStatement().getConnection())
            ? toH2Text(rs, index, value) : value;
    }

    @Nullable
    private static Object toH2Text(@NotNull ResultSet rs, int index, @Nullable Object value) throws SQLException {
        if (value instanceof byte[] && H2_TYPE_JSON.equals(rs.getMetaData().getColumnTypeName(index))) {
            return rs.getString(index);
        }
        return value instanceof ResultSet row ? H2RowValueHandler.getRowText(row)
            : value instanceof Geometry geometry ? H2GeometryValueHandler.getText(geometry) : value;
    }

    /**
     * @param e the error of the driver, which reads a DECFLOAT as BigDecimal. That has no NaN and no infinity
     */
    @NotNull
    private static Double readH2NoNumber(@NotNull ResultSet rs, int index, @NotNull SQLException e) throws SQLException {
        if (!H2_TYPE_DECFLOAT.equals(rs.getMetaData().getColumnTypeName(index))) {
            throw e;
        }
        return Double.valueOf(rs.getString(index));
    }

    /**
     * The driver's object of a value, but as text:
     * <ul>
     *     <li>a PostgreSQL refcursor as the cursor's name: the driver would read all rows of the cursor and close it, and a
     *     later FETCH of the same call would fail;</li>
     *     <li>the Oracle timestamps, whose objects are of the driver: the one with a time zone has no text of the value, and
     *     the driver's text of it does not tell the years BC;</li>
     *     <li>a time: java.sql.Time has no fraction, no offset and no more than a day (MySQL's 100:20:30 became 04:20:30);</li>
     *     <li>XML, whose object has no text of the value, and PostgreSQL's money, which its driver can't read as a number;</li>
     *     <li>MySQL's JSON, which the driver gives as bytes;</li>
     *     <li>MySQL's dates that no calendar has: the drivers give another day, NULL or an error;</li>
     *     <li>SQL Server's datetimeoffset, whose object writes some dates of 1582 and before as other days;</li>
     *     <li>H2's dates and timestamps that java.sql does not have ({@link #readH2Time});</li>
     *     <li>a wall time that the JVM's zone skips, in the form of the other times of its column. The driver's object is another
     *     time, and the MySQL driver fails on such a date.</li>
     * </ul>
     * A BLOB is read into its bytes, MySQL's YEAR as the number it is, not as a January 1, and one bit of PostgreSQL as the bit
     * string it is, like several bits. SQL Server's type of the same name is a truth value.
     */
    @Nullable
    static Object readObject(@NotNull ResultSet rs, int index, int sqlType) throws SQLException {
        switch (sqlType) {
            case Types.REF_CURSOR -> {
                return rs.getString(index);
            }
            case ORACLE_TIMESTAMPTZ, ORACLE_TIMESTAMPLTZ -> {
                String text = rs.getString(index);
                if (text == null) {
                    return null;
                }
                Timestamp instant = rs.getTimestamp(index);
                return AgentValues.withOffsetIfTwice(withEra(text, DateTimeDataFormatter.isBC(instant)), instant);
            }
            default -> {
                if (sqlType == Types.DOUBLE && PostgreConstants.TYPE_MONEY.equals(rs.getMetaData().getColumnTypeName(index))) {
                    return rs.getString(index);
                }
                if ((sqlType == Types.DATE || sqlType == Types.TIMESTAMP) && AgentValues.isMySQL(rs.getStatement().getConnection())) {
                    String text = rs.getString(index);
                    if (MySQLUtils.isNoCalendarDate(text)) {
                        return text;
                    }
                }
                Object value;
                try {
                    value = rs.getObject(index);
                } catch (SQLException e) {
                    if (isH2(rs.getStatement().getConnection())) {
                        return readH2NoNumber(rs, index, e);
                    }
                    // The MySQL driver fails on a date that java.sql.Date does not have, and with it the whole query
                    LocalDate day = sqlType == Types.DATE ? rs.getObject(index, LocalDate.class) : null;
                    if (day == null) {
                        throw e;
                    }
                    return day.toString();
                }
                if (value instanceof Time) {
                    return timeText(rs.getString(index));
                }
                if (value instanceof Date date && isH2(rs.getStatement().getConnection())) {
                    return readH2Time(rs, index, date);
                }
                if (value instanceof SQLXML || value instanceof byte[] && sqlType == Types.LONGVARCHAR) {
                    return rs.getString(index);
                }
                if (value instanceof Blob blob) {
                    return blob.getBytes(1, (int) blob.length());
                }
                if (value instanceof java.sql.Date && MySQLConstants.TYPE_YEAR.equalsIgnoreCase(rs.getMetaData().getColumnTypeName(index))) {
                    return rs.getInt(index);
                }
                if (value instanceof Boolean && PostgreConstants.TYPE_BIT.equals(rs.getMetaData().getColumnTypeName(index)) &&
                    AgentValues.isPostgreSQL(rs.getStatement().getConnection())) {
                    return rs.getString(index);
                }
                // The PostgreSQL driver calls a timestamptz a TIMESTAMP
                if (value instanceof Date date && (sqlType == Types.TIMESTAMP || sqlType == Types.DATE)
                    && DateTimeDataFormatter.isMovedTime(date)
                    && !PostgreConstants.TYPE_TIMESTAMPTZ.equals(rs.getMetaData().getColumnTypeName(index))
                ) {
                    Object exact = JDBCDateTimeValueHandler.readMovedTime(rs, index, date);
                    return exact instanceof Date ? exact : DateTimeDataFormatter.toText(exact);
                }
                if (value != null && sqlType == SQL_SERVER_DATETIMEOFFSET) {
                    return SQLServerDateTimeOffsetHandler.toServerText(value.toString(), value);
                }
                return value != null && value.getClass().getName().equals(ORACLE_TIMESTAMP_CLASS) ? withEra(value.toString(), false) : value;
            }
        }
    }

    static boolean isH2(@NotNull Connection connection) throws SQLException {
        return "H2".equals(connection.getMetaData().getDatabaseProductName());
    }

    /**
     * The driver makes java.sql values by their instant. Before 1582, and while the zone had another offset, java.sql tells
     * another wall time of it: 1499-12-23 00:32:08 for 1500-01-01. So the value is read again as one of java.time.
     *
     * @return a value of java.sql with the same wall time, or its text where java.sql has none
     */
    @NotNull
    private static Object readH2Time(@NotNull ResultSet rs, int index, @NotNull Date value) {
        try {
            if (value instanceof Timestamp) {
                LocalDateTime time = rs.getObject(index, LocalDateTime.class);
                return DateTimeDataFormatter.isInJavaCalendar(time) ? Timestamp.valueOf(time) : DateTimeDataFormatter.toText(time);
            }
            LocalDate day = rs.getObject(index, LocalDate.class);
            return DateTimeDataFormatter.isInJavaCalendar(day) ? java.sql.Date.valueOf(day) : day.toString();
        } catch (SQLException e) {
            // A driver before 1.4.193 does not know java.time
            return value;
        }
    }

    static boolean isH2Array(@NotNull Object value) {
        return value.getClass().getName().equals(H2_ARRAY_CLASS);
    }

    static boolean isPostgreSQLArray(@NotNull Object value) {
        return value.getClass().getName().equals(POSTGRESQL_ARRAY_CLASS);
    }

    /**
     * The elements of an array, those of an array of arrays as arrays or Object[].
     */
    @NotNull
    private static Object[] readElements(@NotNull Array array) throws SQLException {
        return switch (array.getClass().getName()) {
            case H2_ARRAY_CLASS -> readH2Elements(array);
            case POSTGRESQL_ARRAY_CLASS -> readPostgreSQLElements(array);
            default -> (Object[]) array.getArray();
        };
    }

    /**
     * The elements of a PostgreSQL array as the values of a column. As objects ({@code getArray}) a time has no fraction and no
     * offset, and numeric NaN, money and bit(3) are an error that fails the whole query.
     */
    @NotNull
    private static Object[] readPostgreSQLElements(@NotNull Array array) throws SQLException {
        List<Object> elements = new ArrayList<>();
        try (ResultSet rs = array.getResultSet()) {
            // The first column is the number of the element
            int sqlType = rs.getMetaData().getColumnType(2);
            while (rs.next()) {
                elements.add(readObject(rs, 2, sqlType));
            }
        }
        return elements.toArray();
    }

    /**
     * The elements of an H2 array, as the values of a column. Their result set has no statement, which {@link #readObject} asks for
     * its connection.
     */
    @NotNull
    private static Object[] readH2Elements(@NotNull Array array) throws SQLException {
        List<Object> elements = new ArrayList<>();
        try (ResultSet rs = array.getResultSet()) {
            while (rs.next()) {
                // The first column is the number of the element
                Object value;
                try {
                    value = rs.getObject(2);
                } catch (SQLException e) {
                    value = readH2NoNumber(rs, 2, e);
                }
                elements.add(value instanceof Time ? timeText(rs.getString(2))
                    : value instanceof Date date ? readH2Time(rs, 2, date) : toH2Text(rs, 2, value));
            }
        }
        return elements.toArray();
    }

    /**
     * The driver's text of a time without the zeros at the end of its fraction, which some drivers fill up to the column's scale.
     */
    @NotNull
    private static String timeText(@NotNull String text) {
        int point = text.indexOf('.');
        if (point < 0) {
            return text;
        }
        int end = point + 1;
        while (end < text.length() && Character.isDigit(text.charAt(end))) {
            end++;
        }
        int last = end;
        while (text.charAt(last - 1) == '0') {
            last--;
        }
        return text.substring(0, last - 1 == point ? point : last) + text.substring(end);
    }

    /**
     * The text of a date or time of java.sql or java.time. A year BC is written as the app shows it (0044-03-15 BC), which
     * {@link AgentValues#bind} reads: java.sql writes the year without its era, java.time the ISO year (-0043).
     */
    @NotNull
    static String dateText(@NotNull Object value) {
        if (value instanceof Date date) {
            if (date.getTime() == POSTGRESQL_INFINITY) {
                return AgentValues.INFINITY;
            }
            if (date.getTime() == POSTGRESQL_NEGATIVE_INFINITY) {
                return AgentValues.NEGATIVE_INFINITY;
            }
            if (value instanceof java.sql.Date && date.getTime() >= YEAR_10000) {
                // Its text has only the last four digits of the year; java.time writes a sign before a longer one
                String text = DateTimeDataFormatter.toLocalDateTime(date).toLocalDate().toString();
                return text.startsWith("+") ? text.substring(1) : text;
            }
        }
        return DateTimeDataFormatter.isBC(value) ? withEra(value.toString(), value instanceof Date) : value.toString();
    }

    /**
     * @param bc whether the text has a year BC without its era; an ISO year tells it by itself
     */
    @NotNull
    private static String withEra(@NotNull String text, boolean bc) {
        Matcher matcher = YEAR.matcher(text);
        if (!matcher.find()) {
            return text;
        }
        int year = Integer.parseInt(matcher.group());
        boolean iso = year < 1;
        return String.format("%04d", iso ? 1 - year : year) + text.substring(matcher.end()) + (iso || bc ? DateTimeDataFormatter.BC_SUFFIX : "");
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
            return binary(bytes, maxChars);
        }
        if (value instanceof Clob clob) {
            // One character past the limit, as for a stream
            return text(clob.getSubString(1, (int) Math.min(clob.length(), maxChars + 1L)), maxChars);
        }
        if (value instanceof Blob blob) {
            long length = maxChars == WHOLE_VALUE ? blob.length() : Math.min(blob.length(), BINARY_PREVIEW_BYTES + 1);
            return binary(blob.getBytes(1, (int) length), maxChars);
        }
        if (value instanceof SQLXML xml) {
            return text(xml.getString(), maxChars);
        }
        if (value instanceof Array || value instanceof Struct || value instanceof Object[]) {
            Object[] items = switch (value) {
                case Array array -> readElements(array);
                case Struct struct -> struct.getAttributes();
                default -> (Object[]) value;
            };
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
            return new Value(new JsonPrimitive(dateText(value)), false);
        }
        return text(value.toString(), maxChars);
    }

    @NotNull
    private static Value text(@Nullable String text, int maxChars) {
        if (text == null) {
            return new Value(JsonNull.INSTANCE, false);
        }
        if (text.length() > maxChars) {
            return new Value(new JsonPrimitive(text.substring(0, AITextUtils.characterEnd(text, maxChars)) + "..."), true);
        }
        return new Value(new JsonPrimitive(text), false);
    }

    @NotNull
    private static Value binary(@NotNull byte[] bytes, int maxChars) {
        boolean cut = bytes.length > BINARY_PREVIEW_BYTES && maxChars != WHOLE_VALUE;
        byte[] shown = cut ? java.util.Arrays.copyOf(bytes, BINARY_PREVIEW_BYTES) : bytes;
        return new Value(new JsonPrimitive("0x" + HexFormat.of().formatHex(shown).toUpperCase() + (cut ? CUT : "")), cut);
    }

    /**
     * All bytes of a value as text.
     */
    @NotNull
    static String hexText(@NotNull byte[] bytes) {
        return "0x" + HexFormat.of().formatHex(bytes);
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
     * {@code {"error": message}} plus optional hint; a password of a connection URL in the message is masked.
     */
    @NotNull
    public static JsonObject error(@NotNull String message, @Nullable String hint) {
        JsonObject json = new JsonObject();
        json.addProperty("error", AISecretMask.maskConnectionText(message));
        if (hint != null) {
            json.addProperty("hint", hint);
        }
        return json;
    }
}
