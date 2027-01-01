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
import com.seizia.chromite.Log;
import com.seizia.chromite.data.gis.handlers.GISGeometryLimits;
import com.seizia.chromite.ext.mssql.model.data.SQLServerSpatialValueHandler;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.sqlite.model.SQLiteDataSource;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataTypeProvider;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.ai.agent.AIToolArgumentException;
import com.seizia.chromite.model.ai.agent.AIToolExecutor;
import com.seizia.chromite.model.data.DBDCollection;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDCopiedValueHandler;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDInstantValueHandler;
import com.seizia.chromite.model.data.DBDSessionZone;
import com.seizia.chromite.model.data.DBDValueBinder;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.gis.DBGeometry;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCColumnMetaData;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCResultSetImpl;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.tools.transfer.database.DatabaseTransferConsumer;
import com.seizia.chromite.utils.ContentUtils;
import org.jkiss.utils.CommonUtils;
import org.locationtech.jts.geom.Geometry;

import java.sql.Array;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The values that {@code copyTable} copies by the handlers of their columns or by the column's type, not as the row tools do.
 *
 * 설계: 도구의 바인딩({@link AgentValues})은 모델이 준 JSON과 CSV의 글을 위한 것이라 수, 글, 시각, 바이트만 안다. 드라이버의 객체는 글이 되어야 했고,
 * 그 글은 {@code oracle.sql.STRUCT@…}이거나 SRID가 빠진 것, H2의 JSON이면 16진수였다. 그래서 이런 값만 데이터 전송처럼 원본 열과 대상 열의 값 처리기에 맡긴다.
 * {@code sql_variant} 열에 넣는 값도 그렇다: 서버는 보낸 형식을 값과 함께 저장하므로 글이 된 날짜는 {@code nvarchar}다. 시간대가 있는 시각은 글로도 맞지만, 시간대가 없는 열에서는 행마다 다른 시간대의 시각이 섞이므로 앱의 시간대로 맞춘다.
 * 도구는 여전히 드라이버의 문장을 직접 실행한다: 처리기는 값을 묶기만 한다. 나머지 값의 규칙은 행 도구와 같아야 하므로 바꾸지 않는다.
 *
 * 변경 이력:
 * - 2026-12-30 최초 작성 (작업 1329, docs/chromite/ai-agent.md "copyTable의 기하와 객체")
 * - 2026-12-30 {@code sql_variant} 열에 넣는 값과 시간대가 있는 시각 (작업 1353, 같은 문서 "copyTable이 말없이 바꾸던 값")
 * - 2026-12-30 글자 열에 넣는 순간에 오프셋을 씀({@link #addInstant}). 데이터 전송과 같은 글이다 (작업 1327, docs/chromite/exact-times.md
 *   "글자 열로 복사하는 순간")
 * - 2026-12-30 기하 열에 넣는 글({@code SRID=4326;POINT (1 2)})을 대상 열의 처리기로 읽음. MySQL과 MariaDB는 글을 받지 않고 SQL Server는 SRID가 앞에
 *   있는 글을 받지 않는다 (작업 1355, docs/chromite/swing-data-transfer.md "글자 열에 넣는 기하")
 * - 2027-01-02 MySQL·MariaDB {@code TIMESTAMP}를 순간을 담는 열에 넣을 때 세션의 시간대로 읽음({@link #readSourceZone}). 앱의 시간대로 읽어 세션이 UTC이면
 *   9시간 이른 순간이 되었다. PostgreSQL {@code timestamptz}를 {@code TIMESTAMP}에 넣을 때는 대상 세션의 시각으로 씀 (작업 1375, docs/chromite/ai-agent.md "MySQL과 MariaDB의 TIMESTAMP를 복사할 때")
 * - 2027-01-02 {@code sql_variant} 열에 넣는 PostgreSQL {@code timestamptz}를 데이터 전송처럼 {@code datetimeoffset}으로 저장함
 *   (작업 1380, docs/chromite/swing-data-transfer.md "원본 열의 형식을 아는 값")
 * - 2027-01-02 다른 DB의 기하를 옮길 새 열을 데이터 전송과 같은 형식으로 만들고, 그 형식이 담지 못하는 기하를 만들기 전에 거절함({@link #checkGeometries}) (작업 1355,
 *   docs/chromite/ai-agent.md "copyTable이 만드는 기하 열")
 * - 2027-01-02 H2와 PostgreSQL의 배열을 원본의 값 처리기로도 읽음({@link SourceArray}). H2의 JSON과 행은 도구의 글이 16진수나 드라이버 객체의 이름이라
 *   그대로 저장되었고, 시간대가 있는 시각의 배열은 {@code timestamp[]}에 오프셋 없이 들어갔다 (작업 1410, docs/chromite/ai-agent.md "copyTable이 옮기는 배열")
 * - 2027-01-02 SQLite의 기하 열에 있는 기하가 아닌 바이트를 이진이 아닌 열에 넣기 전에 거절함({@link #isLostBytes}). 글로 읽혀 알 수 없는 바이트가 말없이 U+FFFD가
 *   되었다 (작업 1409, docs/chromite/ai-agent.md "기하 열에 있는 기하가 아닌 바이트")
 * - 2027-01-02 오프셋이 있는 시각을 {@code TIME} 열에 적힌 그대로 넣음({@link #removeOffsets}). 데이터 전송과 배열은 그렇게 하는데 거절했다 (작업 1420,
 *   docs/chromite/exact-times.md "오프셋이 있는 시각")
 */
final class CopiedObjects {

    private static final Log log = Log.getLog(CopiedObjects.class);

    /**
     * What a point can take in a statement: two coordinates in bytes, twice for escapes, and its part of the headers.
     */
    private static final long POINT_SIZE = 64;
    private static final int MAX_ERROR_VALUE_LENGTH = 100;
    static final String H2_PRODUCT = "H2";
    // The driver of H2 writes UTC as Z
    private static final Pattern TIME_OFFSET = Pattern.compile("(?:Z|[+-]\\d{2}(?::?\\d{2}){0,2})$");

    private final Map<Integer, SourceColumn> sourceColumns = new HashMap<>();
    // The values of each sql_variant column with the types that they have there, in the order of the rows
    private final Map<Integer, List<Object>> variantValues = new HashMap<>();
    // By column and row. The rows keep their own texts, which the columns that are no texts take
    private final Map<Integer, Map<Integer, Object>> instants = new HashMap<>();
    // By column and row: the wall times that the source's session gives for the instants of a column
    private final Map<Integer, Map<Integer, LocalDateTime>> sessionTimes = new HashMap<>();
    private final DBPDataSource targetDataSource;
    @Nullable
    private DBPDataSource sourceDataSource;
    @Nullable
    private DBDSessionZone sourceZone;
    // Only a copy into a column of instants needs the zone, and the target isn't known when it is read
    @Nullable
    private DBCException sourceZoneError;

    /**
     * @param typeId  the type of the driver: the model has numbers of its own for the types of SQL Server
     * @param objects whether every value of the column is an object, otherwise only one whose own text is not that of the handler
     */
    private record SourceColumn(@NotNull JDBCColumnMetaData attribute, @NotNull DBDValueHandler handler, int typeId, boolean objects) {
    }

    /**
     * @param read  the value as the tools read it
     * @param value the value as the handler of its column reads it
     */
    private record SourceValue(@NotNull Object read, @NotNull Object value) {
    }

    /**
     * An array of H2 or PostgreSQL.
     *
     * @param text  what a column without arrays takes, null if that is the text of the data transfer
     * @param json  the array as the row tools take it, null if they have no text for its elements
     * @param value the array as the handler of its column reads it
     */
    private record SourceArray(@Nullable String text, @Nullable String json, @NotNull DBDCollection value, @NotNull Elements elements) {
    }

    private enum Elements {
        // Also an array without any values
        NUMBERS,
        // Texts, truth values, bytes and UUIDs
        PLAIN,
        TIMES,
        // The text that the tools have for these is another value: JSON, rows, geometries, the NaN of a DECFLOAT
        OBJECTS
    }

    /**
     * A value that the handler of the target column binds.
     *
     * @param place its row and column for an error: some handlers refuse a value only when they bind it
     */
    record TargetValue(@NotNull DBSAttributeBase attribute, @NotNull DBDValueHandler handler, @Nullable Object value, @NotNull String place) {

        void bind(@NotNull JDBCSession session, @NotNull JDBCPreparedStatement statement, int index) throws DBCException {
            try {
                handler.bindValueObject(session, statement, attribute, index, value);
            } catch (DBCException e) {
                throw new DBCException(place + ": " + AIToolExecutor.getMessage(e), e);
            }
        }

        /**
         * What stands for the value in the statement: a question mark, which the handler may put into an expression.
         */
        @NotNull
        String getParameterText() throws DBCException {
            if (!(handler instanceof DBDValueBinder binder)) {
                return "?";
            }
            return DBUtils.isNullValue(value) ? binder.makeNullBind(attribute) : binder.makeQueryBind(attribute, value);
        }

        long getSize() {
            return value instanceof DBGeometry geometry && geometry.getGeometry() != null
                ? POINT_SIZE * geometry.getGeometry().getNumPoints() : 4L * String.valueOf(value).length();
        }
    }

    CopiedObjects(@NotNull DBPDataSource targetDataSource) {
        this.targetDataSource = targetDataSource;
    }

    void addSourceColumn(@NotNull DBPDataSource dataSource, @NotNull ResultSetMetaData meta, int column) throws SQLException {
        JDBCColumnMetaData attribute = new JDBCColumnMetaData(dataSource, meta, column);
        DBDValueHandler handler = DBUtils.findValueHandler(dataSource, attribute);
        sourceColumns.put(column, new SourceColumn(
            attribute, handler, meta.getColumnType(column + 1), attribute.getDataKind() == DBPDataKind.STRUCT || isGeometry(attribute, handler)));
    }

    /**
     * Refuses a geometry that the new column would not store, before the table is created.
     *
     * @param type the type that the copy gives the column
     */
    void checkGeometries(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSource target,
        int column,
        @NotNull String name,
        @NotNull String type,
        @NotNull List<List<Object>> rows
    ) throws DBException {
        DBPDataTypeProvider types = DBUtils.getAdapter(DBPDataTypeProvider.class, target);
        DBSDataType dataType = types == null ? null : types.resolveDataType(monitor, type);
        if (dataType == null) {
            return;
        }
        DBDValueHandler handler = DBUtils.findValueHandler(target, dataType);
        for (int r = 0; r < rows.size(); r++) {
            if (rows.get(r).get(column) instanceof SourceValue source) {
                Object value = source.value();
                String refusedPart = isLostBytes(sourceColumns.get(column), value, target) && isTextType(dataType)
                    ? "bytes that are no geometry" : GISGeometryLimits.findRefusedPart(handler, value, false);
                if (refusedPart != null) {
                    boolean bytes = value instanceof byte[];
                    String text = bytes ? "[" + sourceColumns.get(column).attribute().getTypeName() + "]"
                        : CommonUtils.truncateString(value.toString(), MAX_ERROR_VALUE_LENGTH);
                    throw new AIToolArgumentException(getPlace(r, name) + ": the type " + type + ", which this copy gives the column, can't hold the geometry " +
                        text + " (" + refusedPart + "). No table was created." +
                        " Create the target table with a " + (bytes ? "binary" : "text") + " type for the column, then copy with createTarget false.");
                }
            }
        }
    }

    /**
     * Asks for the zone of the source's session, if a column holds instants that are read as its wall times.
     */
    void readSourceZone(@NotNull JDBCSession session) {
        sourceDataSource = session.getDataSource();
        DBDSessionZone.Reader reader = DBUtils.getAdapter(DBDSessionZone.Reader.class, sourceDataSource);
        if (reader == null) {
            return;
        }
        sourceColumns.forEach((column, sourceColumn) -> {
            if (reader.isSessionTime(sourceColumn.attribute())) {
                sessionTimes.put(column, new HashMap<>());
            }
        });
        if (!sessionTimes.isEmpty()) {
            try {
                sourceZone = reader.readZone(session);
            } catch (DBCException e) {
                sourceZoneError = e;
            }
        }
    }

    /**
     * @param value the value as the tools read it
     * @return null for a value that the tool copies by its own rules, unless the target column needs another form ({@link #convert})
     */
    @Nullable
    Object getSourceValue(@NotNull JDBCSession session, @NotNull ResultSet rs, int column, @Nullable Object value)
        throws SQLException, DBCException {
        SourceColumn source = sourceColumns.get(column);
        if (source.typeId() == AgentValues.SQLSERVER_SQL_VARIANT) {
            variantValues.computeIfAbsent(column, c -> new ArrayList<>()).add(readVariant(rs, column + 1));
        }
        if (value == null) {
            return null;
        }
        if (value instanceof Array array) {
            boolean h2 = AgentJson.isH2Array(value);
            // The text of a PostgreSQL array is right for every column but an array of H2
            if (h2 || AgentJson.isPostgreSQLArray(value) && H2_PRODUCT.equals(targetDataSource.getInfo().getDatabaseProductName())) {
                return getSourceArray(session, source, array, h2);
            }
        }
        // H2 gives its geometries as such objects, its rows as result sets, and its JSON as bytes
        boolean object = source.objects() || value instanceof Geometry || value instanceof ResultSet
            || value instanceof byte[] && source.attribute().getDataKind() == DBPDataKind.OBJECT;
        if (!object && (value.getClass().isArray() || value.getClass().getName().startsWith("java.")
            || value.toString().equals(source.handler().getValueDisplayString(source.attribute(), value, DBDDisplayFormat.EDIT)))
        ) {
            return null;
        }
        Object handled = value instanceof ResultSet
            ? source.handler().fetchValueObject(session, JDBCResultSetImpl.makeResultSet(session, null, rs, false), source.attribute(), column)
            : source.handler().getValueFromObject(session, source.attribute(), value, false, false);
        return DBUtils.isNullValue(handled) ? null : new SourceValue(value, handled);
    }

    @Nullable
    private static SourceArray getSourceArray(@NotNull JDBCSession session, @NotNull SourceColumn source, @NotNull Array array, boolean h2)
        throws SQLException, DBCException {
        Object value;
        try {
            value = source.handler().getValueFromObject(session, source.attribute(), array, false, false);
        } catch (DBCException e) {
            if (h2) {
                throw e;
            }
            // An enum of another schema is not found by the name that the driver gives. A text column takes the text of the server
            log.debug("Can't read an array by its type", e);
            return null;
        }
        if (!(value instanceof DBDCollection collection) || collection.isNull()) {
            return null;
        }
        Elements elements = getElements(collection);
        String json = elements == Elements.OBJECTS ? null : AgentJson.toJson(array, AgentJson.WHOLE_VALUE).json().toString();
        return new SourceArray(h2 ? json : array.toString(), json, collection, elements);
    }

    @NotNull
    private static Elements getElements(@NotNull DBDCollection collection) {
        DBPDataKind kind = collection.getComponentType().getDataKind();
        for (int i = 0; i < collection.getItemCount(); i++) {
            Object item = collection.getItem(i);
            if (DBUtils.isNullValue(item)) {
                continue;
            }
            Elements elements = switch (item) {
                case DBDCollection inner -> getElements(inner);
                case Number number when kind == DBPDataKind.NUMERIC -> Elements.NUMBERS;
                case Date date -> Elements.TIMES;
                case Temporal time -> Elements.TIMES;
                case UUID uuid -> Elements.PLAIN;
                default -> kind == DBPDataKind.STRING || kind == DBPDataKind.BOOLEAN || kind == DBPDataKind.BINARY || kind == DBPDataKind.CONTENT
                    ? Elements.PLAIN : Elements.OBJECTS;
            };
            // Only an inner array can be without values
            if (elements != Elements.NUMBERS) {
                return elements;
            }
        }
        return Elements.NUMBERS;
    }

    @Nullable
    private static Object readVariant(@NotNull ResultSet rs, int index) throws SQLException {
        Object value = rs.getObject(index);
        // A java.sql.Time of the driver has no fraction
        return value instanceof Time ? rs.getObject(index, LocalTime.class) : value;
    }

    /**
     * Whether the value can be an instant whose text has a zone. The driver of PostgreSQL gives those of a timestamptz in the zone of the
     * app, without one.
     */
    private boolean mayHaveZone(int column, int row) {
        return switch (sourceColumns.get(column).typeId()) {
            // A datetimeoffset in it. The other dates have no zone and stay as they are, a text is no date
            case AgentValues.SQLSERVER_SQL_VARIANT -> !(variantValues.get(column).get(row) instanceof String);
            case Types.TIMESTAMP_WITH_TIMEZONE, AgentJson.SQL_SERVER_DATETIMEOFFSET, AgentJson.ORACLE_TIMESTAMPTZ,
                AgentJson.ORACLE_TIMESTAMPLTZ -> true;
            default -> false;
        };
    }

    /**
     * Keeps an instant for a text column of the target. Its text as the tools read it has no offset, or the region of an Oracle
     * session. Of a column that is read as wall times of the session, the time is kept for a column of instants instead.
     *
     * @param value the value as the tools read it
     */
    void addInstant(@NotNull JDBCSession session, @NotNull ResultSet rs, int column, int row, @Nullable Object value) throws SQLException, DBCException {
        Map<Integer, LocalDateTime> times = sessionTimes.get(column);
        if (times != null) {
            // The driver may have converted the value itself, but converts none to this class
            LocalDateTime time = value instanceof Timestamp ? rs.getObject(column + 1, LocalDateTime.class) : null;
            if (time != null) {
                times.put(row, time);
            }
            return;
        }
        SourceColumn source = sourceColumns.get(column);
        boolean localZone = value != null && rs.getMetaData().getColumnType(column + 1) == AgentJson.ORACLE_TIMESTAMPLTZ;
        if (!(source.handler() instanceof DBDInstantValueHandler instantHandler) || !(value instanceof Timestamp) && !localZone) {
            return;
        }
        Object instant = source.handler().getValueFromObject(
            session, source.attribute(), localZone ? rs.getObject(column + 1) : value, false, false);
        if (instant != null && instantHandler.getInstantText(source.attribute(), instant) != null) {
            instants.computeIfAbsent(column, c -> new HashMap<>()).put(row, instant);
        }
    }

    /**
     * Replaces the read values by what the target columns take.
     *
     * @param modelTable whether the columns are looked up in the model, which knows more of a geometry column than the driver.
     *                   It doesn't have a table that the call just made
     */
    void convert(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull DBPDataSource dataSource,
        @NotNull AgentNames.QName table,
        boolean modelTable,
        @NotNull AgentValues.TableColumns columns,
        @NotNull List<String> targetColumns,
        @NotNull List<List<Object>> rows
    ) throws SQLException, DBException {
        Map<String, DBSAttributeBase> attributes = null;
        for (int i = 0; i < targetColumns.size(); i++) {
            int column = i;
            AgentValues.ColumnType type = columns.type(targetColumns.get(i));
            // The driver of Oracle takes even a NULL only with the name of the type
            boolean named = type.oracle() && (type.jdbcType() == Types.STRUCT || type.jdbcType() == Types.ARRAY);
            boolean variant = type.jdbcType() == AgentValues.SQLSERVER_SQL_VARIANT;
            if (AgentValues.holdsInstants(type) && dataSource != sourceDataSource) {
                setInstants(runner.getSession(), column, rows);
            }
            if (AgentValues.isWallTime(type)) {
                for (int r = 0; r < rows.size(); r++) {
                    if (rows.get(r).get(i) instanceof String time && mayHaveZone(i, r)) {
                        try {
                            rows.get(r).set(i, AgentValues.toAppTime(time));
                        } catch (DateTimeException e) {
                            throw new DBException(getPlace(r, targetColumns.get(i)) + ": " + e.getMessage(), e);
                        }
                    }
                }
            }
            if (type.jdbcType() == Types.TIME && type.sqliteType() == null) {
                removeOffsets(column, rows);
            }
            // The server reads no such text, or only one without an SRID
            boolean ownForm = type.sqliteType() == null && AgentValues.holdsBytes(type) && type.ownText();
            Map<Integer, Object> columnInstants = variant ? Map.of() : instants.getOrDefault(i, Map.of());
            if (!named && !variant && columnInstants.isEmpty() && rows.stream().noneMatch(
                row -> row.get(column) instanceof SourceValue || row.get(column) instanceof SourceArray || ownForm && isText(row.get(column)))
            ) {
                continue;
            }
            if (attributes == null) {
                attributes = readAttributes(connection, runner, dataSource, table, modelTable, targetColumns);
            }
            DBSAttributeBase attribute = attributes.get(targetColumns.get(i));
            DBDValueHandler handler = DBUtils.findValueHandler(dataSource, attribute);
            boolean shape = ownForm && (isGeometry(attribute, handler) || handler instanceof SQLServerSpatialValueHandler);
            SourceColumn source = sourceColumns.get(i);
            columnInstants.forEach((row, instant) -> {
                Object given = DatabaseTransferConsumer.getDriverObjectText(source.attribute(), source.handler(), attribute, handler, instant);
                if (given instanceof String) {
                    rows.get(row).set(column, given);
                }
            });
            for (int r = 0; r < rows.size(); r++) {
                Object value = rows.get(r).get(i);
                if (variant) {
                    List<Object> values = variantValues.get(i);
                    Object instant = instants.getOrDefault(i, Map.of()).get(r);
                    if (values != null) {
                        value = values.get(r);
                    } else if (instant != null && handler instanceof DBDCopiedValueHandler copiedValueHandler) {
                        value = copiedValueHandler.getCopiedValue(attribute, source.attribute(), source.handler(), instant);
                    } else {
                        value = AgentValues.getTypedTime(value, source.typeId());
                    }
                }
                if (named || variant || value instanceof SourceValue || value instanceof SourceArray || shape && isText(value)) {
                    String place = getPlace(r, targetColumns.get(i));
                    try {
                        rows.get(r).set(i, getTargetValue(runner.getSession(), source, attribute, handler, type, value, place));
                    } catch (DBException e) {
                        throw new DBException(place + ": " + AIToolExecutor.getMessage(e), e);
                    }
                }
            }
        }
    }

    /**
     * A time of day with an offset has no date, so it is no instant, and a column without a zone takes it as it is written.
     */
    private void removeOffsets(int column, @NotNull List<List<Object>> rows) {
        SourceColumn source = sourceColumns.get(column);
        if (source.typeId() != Types.TIME_WITH_TIMEZONE && !PostgreConstants.TYPE_TIMETZ.equals(source.attribute().getTypeName())) {
            return;
        }
        for (List<Object> row : rows) {
            if (row.get(column) instanceof String time) {
                row.set(column, TIME_OFFSET.matcher(time).replaceFirst(""));
            }
        }
    }

    /**
     * Gives the instants that the tools read as wall times their offsets. A TIMESTAMP of MySQL takes the wall time of its own
     * session, as a text without an offset: to find it for each text with one, the server is asked.
     */
    private void setInstants(@NotNull JDBCSession session, int column, @NotNull List<List<Object>> rows) throws DBCException {
        Map<Integer, LocalDateTime> times = sessionTimes.getOrDefault(column, Map.of());
        Map<Integer, Object> values = instants.getOrDefault(column, Map.of());
        DBDSessionZone.Reader reader = DBUtils.getAdapter(DBDSessionZone.Reader.class, session.getDataSource());
        // The other servers take the read text of these values
        if (times.isEmpty() && (values.isEmpty() || reader == null)) {
            return;
        }
        if (!times.isEmpty() && sourceZone == null) {
            throw sourceZoneError;
        }
        Map<Integer, OffsetDateTime> offsetTimes = new HashMap<>();
        times.forEach((row, time) -> offsetTimes.put(row, sourceZone.toInstant(time)));
        SourceColumn source = sourceColumns.get(column);
        if (source.handler() instanceof DBDInstantValueHandler instantHandler) {
            values.forEach((row, value) -> offsetTimes.put(row, instantHandler.getInstant(source.attribute(), value)));
        }
        DBDSessionZone targetZone = reader == null ? null : reader.readZone(session);
        offsetTimes.forEach((row, instant) -> {
            if (instant == null) {
                return;
            }
            LocalDateTime targetTime = targetZone == null ? null : targetZone.toSessionTime(instant.toInstant());
            rows.get(row).set(column, targetTime != null && targetZone.toInstant(targetTime).isEqual(instant)
                ? DateTimeDataFormatter.toText(targetTime) : DateTimeDataFormatter.toInstantText(instant));
        });
    }

    private static boolean isText(@Nullable Object value) {
        // An empty one is NULL for these columns
        return value instanceof String text && !text.isEmpty();
    }

    @NotNull
    private static String getPlace(int row, @NotNull String column) {
        return "Row " + (row + 1) + ", column " + column;
    }

    @Nullable
    private static Object getTargetValue(
        @NotNull JDBCSession session,
        @NotNull SourceColumn source,
        @NotNull DBSAttributeBase attribute,
        @NotNull DBDValueHandler handler,
        @NotNull AgentValues.ColumnType type,
        @Nullable Object value,
        @NotNull String place
    ) throws DBException {
        Object given = value;
        if (value instanceof SourceArray array) {
            AgentValues.ArrayForm form = type.array();
            // The handler of H2 would round a 1.5 for an INTEGER ARRAY. The server refuses the text
            boolean json = form != null && (array.elements() == Elements.NUMBERS
                || form.literal() && (array.elements() == Elements.PLAIN || array.elements() == Elements.TIMES && form.texts()));
            String text = json ? array.json() : form == null ? array.text() : null;
            if (text != null && !(type.oracle() && type.jdbcType() == Types.ARRAY)) {
                return text;
            }
            given = text != null ? text : array.value();
            if (form != null) {
                try {
                    return new TargetValue(attribute, handler, handler.getValueFromObject(session, attribute, given, false, false), place);
                } catch (DBException e) {
                    throw new DBException(AIToolExecutor.getMessage(e) + ". The source column is " + source.attribute().getTypeName() +
                        ": the target column needs elements of the same type, or a text type for the whole array", e);
                }
            }
        } else if (value instanceof SourceValue(Object read, Object handled)) {
            boolean geometry = isGeometry(attribute, handler);
            boolean sameForm = geometry && handler.getClass() == source.handler().getClass() && (read instanceof byte[] || read instanceof String);
            boolean bytes = read instanceof byte[] && !geometry && !(handler instanceof DBDValueBinder) && AgentValues.holdsBytes(type);
            if (sameForm || bytes) {
                // The bytes themselves, as those of any other column
                return read;
            }
            if (!AgentValues.takesBytes(type) && !GISGeometryLimits.isGeometryColumn(attribute) && isLostBytes(source, handled, session.getDataSource())) {
                throw new AIToolArgumentException("the bytes of a " + source.attribute().getTypeName() + " value are no geometry, and the type " +
                    attribute.getFullTypeName() + " can't hold bytes. Create a table with a binary type for the column and copy into that.");
            }
            given = DatabaseTransferConsumer.getDriverObjectText(source.attribute(), source.handler(), attribute, handler, handled);
        }
        Object result = handler.getValueFromObject(session, attribute, given, false, false);
        if (attribute.getDataKind() != DBPDataKind.OBJECT && attribute.getDataKind() != DBPDataKind.STRUCT && !(handler instanceof DBDValueBinder)) {
            // A text column: the text is checked and bound as every other text
            if (result instanceof DBDContent content && !content.isNull() && ContentUtils.isTextContent(content)) {
                return ContentUtils.getContentStringValue(session.getProgressMonitor(), content);
            }
            if (result instanceof String) {
                return result;
            }
        }
        return new TargetValue(attribute, handler, result, place);
    }

    /**
     * Whether a value of a geometry column has to be refused for a column that is neither binary nor of geometries. The handler of a
     * text column reads any bytes as UTF-8. Only SQLite holds such values, and every column of it takes them as they are.
     */
    private static boolean isLostBytes(@NotNull SourceColumn source, @NotNull Object handled, @NotNull DBPDataSource target) {
        return handled instanceof byte[] && isGeometry(source.attribute(), source.handler()) && !(target instanceof SQLiteDataSource);
    }

    private static boolean isTextType(@NotNull DBSDataType type) {
        return (type.getDataKind() == DBPDataKind.STRING || type.getDataKind() == DBPDataKind.CONTENT) && !AgentValues.isBinary(type.getTypeID());
    }

    @NotNull
    private static Map<String, DBSAttributeBase> readAttributes(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull DBPDataSource dataSource,
        @NotNull AgentNames.QName table,
        boolean modelTable,
        @NotNull List<String> targetColumns
    ) throws SQLException, DBException {
        Map<String, DBSAttributeBase> attributes = new HashMap<>();
        DBSObjectContainer root = modelTable ? DBUtils.getAdapter(DBSObjectContainer.class, dataSource) : null;
        DBCExecutionContext context = runner.getSession().getExecutionContext();
        DBSEntity entity = root == null ? null : AgentModelLookup.find(runner.getMonitor(), dataSource, table.catalog(), table.schema(), () -> {
            if (!(DBUtils.getObjectByPath(runner.getMonitor(), context, root, table.catalog(), table.schema(), table.name())
                instanceof DBSEntity found)
            ) {
                return null;
            }
            for (String column : targetColumns) {
                if (found.getAttribute(runner.getMonitor(), column) == null) {
                    return null;
                }
            }
            return found;
        });
        if (entity != null) {
            for (String column : targetColumns) {
                attributes.put(column, entity.getAttribute(runner.getMonitor(), column));
            }
            return attributes;
        }
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT * FROM " + table.quoted(dataSource) + " WHERE 1 = 0")) { //$NON-NLS-1$ //$NON-NLS-2$
            ResultSetMetaData meta = rs.getMetaData();
            for (int i = 0; i < meta.getColumnCount(); i++) {
                attributes.put(meta.getColumnName(i + 1), new JDBCColumnMetaData(dataSource, meta, i));
            }
        }
        return attributes;
    }

    private static boolean isGeometry(@NotNull DBSAttributeBase attribute, @NotNull DBDValueHandler handler) {
        return DBGeometry.class.isAssignableFrom(handler.getValueObjectType(attribute));
    }
}
