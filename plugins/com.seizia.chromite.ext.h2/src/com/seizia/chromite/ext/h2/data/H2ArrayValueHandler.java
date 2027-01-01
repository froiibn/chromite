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
package com.seizia.chromite.ext.h2.data;

import com.seizia.chromite.Log;
import com.seizia.chromite.ext.h2.model.H2DataSource;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDCollection;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDInstantValueHandler;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.impl.jdbc.data.JDBCCollection;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCArrayValueHandler;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCResultSetImpl;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCDataType;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.utils.ContentUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.Array;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Arrays of H2.
 *
 * 설계: {@code Array.getArray()}는 날짜와 시각을 java.sql의 값으로 준다. 그 값은 옛 날짜를 옮긴다({@link H2DateTimeValueHandler}). 배열의 결과 집합은
 * 열처럼 java.time으로 읽을 수 있어서, 날짜와 시각의 배열과 배열의 배열만 요소를 그것으로 다시 읽는다. 보낼 때도 요소를 java.time으로 바꾼다.
 * 배열의 글은 {@link H2ArrayTextReader}가 나누고, 요소는 열의 형식 이름({@code INTEGER ARRAY})이 말하는 요소 형식으로 바꾼다. 바꿀 수 없으면 거절한다. 모델의 공통 코드는
 * 읽지 못한 글을 요소 하나로 넣어, 글자와 JSON의 배열에 말없이 저장되었다. JSON과 ROW의 요소도 열처럼 그 형식의 처리기가 읽는다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1214, docs/chromite/bc-dates.md "H2")
 * - 2026-12-29 칸이 보이는 글({@code {a,b}})을 요소로 나누고 읽지 못하는 글은 거절함: 글 전부가 요소 하나로 저장되었다. JSON 요소는 글로 읽고 JSON으로 보냄
 *   (작업 1244, docs/chromite/swing-value-editors.md "H2 배열의 글")
 * - 2026-12-29 {@code TIME}의 배열은 글로 보냄: 드라이버가 밀리초 뒤를 잘랐다 (작업 1244)
 * - 2026-12-29 JSON 요소를 열과 같은 처리기로 읽음({@link H2JSONValueHandler}). ROW 요소를 드라이버 객체의 이름 대신 그 값으로 읽음 (작업 909,
 *   docs/chromite/swing-data-transfer.md "H2의 JSON과 ROW")
 * - 2026-12-29 기하 요소를 열과 같은 처리기로 씀({@link H2GeometryValueHandler}) (작업 1315)
 * - 2026-12-30 빈 글은 거절하지 않고 NULL로 읽음: 내보내기가 NULL인 배열을 빈 칸으로 쓴다 (작업 1378, docs/chromite/array-text.md "빈 글")
 * - 2027-01-02 다른 데이터베이스의 배열은 요소를 이 배열의 요소 형식으로 바꿈({@link #convertCollection}). 공통 코드는 원본의 연결로 배열을 만들어, PostgreSQL의 옛 날짜와
 *   시각의 마이크로초, JSON이 말없이 달라지고 나머지는 멈췄다 (작업 1215, docs/chromite/swing-data-transfer.md "H2와 PostgreSQL 사이의 배열")
 * - 2027-01-02 오프셋이 있는 시각을 {@code TIME ARRAY}에 적힌 그대로 넣음. 드라이버는 세션의 시간대로 옮겼다 (작업 1411, docs/chromite/exact-times.md
 *   "오프셋이 있는 시각")
 */
public class H2ArrayValueHandler extends JDBCArrayValueHandler {

    private static final Log log = Log.getLog(H2ArrayValueHandler.class);

    public static final H2ArrayValueHandler INSTANCE = new H2ArrayValueHandler();

    private static final String TYPE_GEOMETRY = "GEOMETRY";
    private static final String TYPE_UUID = "UUID";
    // The text of a Java object is not its value, and H2 can't make a row of a text
    private static final Set<String> TYPES_WITHOUT_TEXT = Set.of("ROW", "JAVA_OBJECT");

    // INTEGER ARRAY, CHARACTER VARYING(20) ARRAY[5] ARRAY: the type of the elements is before the last ARRAY
    private static final Pattern ARRAY_TYPE = Pattern.compile("(.+)\\sARRAY(?:\\s*\\[\\s*\\d+\\s*])?", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern TYPE_MODIFIERS = Pattern.compile("\\s*\\(.*?\\)", Pattern.DOTALL);
    private static final Pattern TIME_WITH_ZONE = Pattern.compile("TIME\\s*(?:\\(.*?\\)\\s*)?WITH TIME ZONE", Pattern.CASE_INSENSITIVE);
    private static final Pattern BINARY_TEXT = Pattern.compile("(?:0x((?:[0-9a-f]{2})*)|x'((?:[0-9a-f]{2})*)')", Pattern.CASE_INSENSITIVE);
    private static final Set<String> NOT_FINITE_NUMBERS = Set.of("NaN", "Infinity", "-Infinity");
    // A date, a time or both, as H2 itself makes a text of them
    private static final DateTimeFormatter TEXT_FORMAT = new DateTimeFormatterBuilder()
        .optionalStart().append(DateTimeFormatter.ISO_LOCAL_DATE).optionalEnd()
        .optionalStart().appendLiteral(' ').append(DateTimeFormatter.ISO_LOCAL_TIME).optionalEnd()
        .optionalStart().appendOffset("+HH:mm", "+00:00").optionalEnd()
        .toFormatter();
    // The text of a LOB element that was not read
    private static final Set<String> LOB_LABELS = Set.of("[CLOB]", "[BLOB]");

    @Override
    public Object getValueFromObject(
        @NotNull DBCSession session,
        @NotNull DBSTypedObject type,
        @Nullable Object object,
        boolean copy,
        boolean validateValue
    ) throws DBCException {
        if (object instanceof String text && !text.isEmpty()) {
            return makeCollection((JDBCSession) session, type.getFullTypeName(), H2ArrayTextReader.read(text));
        }
        if (object instanceof JDBCCollection source && !source.isNull()
            // The driver would move the times of H2 itself to the zone of the session in a TIME ARRAY
            && (isOfAnotherDatabase(source) || TIME_WITH_ZONE.matcher(source.getComponentType().getFullTypeName()).lookingAt())
        ) {
            JDBCCollection converted = convertCollection((JDBCSession) session, type.getFullTypeName(), source);
            if (converted != null) {
                return converted;
            }
        }
        Object value = super.getValueFromObject(session, type, object, copy, validateValue);
        if (object instanceof Array array && value instanceof JDBCCollection collection && !collection.isNull()) {
            DBPDataKind elementKind = collection.getComponentType().getDataKind();
            DBDValueHandler elementHandler = collection.getComponentValueHandler();
            if (elementKind == DBPDataKind.DATETIME || elementKind == DBPDataKind.ARRAY
                || elementHandler instanceof H2JSONValueHandler || elementHandler instanceof H2RowValueHandler
            ) {
                try {
                    return readElements((JDBCSession) session, array, collection);
                } catch (SQLException | RuntimeException e) {
                    log.debug("Can't read the elements of an array: " + e.getMessage());
                }
            }
            if (TYPE_GEOMETRY.equals(collection.getComponentType().getTypeName())) {
                Object[] elements = new Object[collection.getItemCount()];
                for (int i = 0; i < elements.length; i++) {
                    elements[i] = collection.getItem(i);
                }
                return new JDBCCollection(
                    session.getProgressMonitor(), collection.getComponentType(), H2GeometryValueHandler.INSTANCE, elements);
            }
        }
        return value;
    }

    @NotNull
    private static JDBCCollection readElements(@NotNull JDBCSession session, @NotNull Array array, @NotNull JDBCCollection collection)
        throws SQLException, DBCException {
        DBSDataType elementType = collection.getComponentType();
        DBDValueHandler elementHandler = collection.getComponentValueHandler();
        List<Object> elements = new ArrayList<>(collection.getItemCount());
        try (JDBCResultSet resultSet = JDBCResultSetImpl.makeResultSet(session, null, array.getResultSet(), true)) {
            while (resultSet.next()) {
                // The first column is the number of the element
                elements.add(elementHandler.fetchValueObject(session, resultSet, elementType, 1));
            }
        }
        return new JDBCCollection(session.getProgressMonitor(), elementType, elementHandler, elements.toArray());
    }

    /**
     * The elements of some databases are objects of their own. They don't use the common class of types (Oracle), or their values have
     * classes that {@link #getStandardValue} doesn't know. The class of an element alone doesn't tell the database: a VARRAY of Oracle
     * has strings and numbers too.
     */
    private static boolean isOfAnotherDatabase(@NotNull JDBCCollection collection) {
        return collection.getComponentType() instanceof JDBCDataType<?> type && !(type.getDataSource() instanceof H2DataSource);
    }

    /**
     * The same array with the elements that this database would give. Only an array of this type is made on a connection of this
     * database, and only then the driver converts the elements right.
     *
     * @return null if there is a value or a type of elements that is not known here
     * @throws DBCException a value that no column of H2 has, like the infinity of PostgreSQL
     */
    @Nullable
    private static JDBCCollection convertCollection(
        @NotNull JDBCSession session,
        @NotNull String arrayTypeName,
        @NotNull JDBCCollection source
    ) throws DBCException {
        Matcher matcher = ARRAY_TYPE.matcher(arrayTypeName);
        if (!matcher.matches()) {
            return null;
        }
        String elementTypeName = matcher.group(1);
        boolean nested = ARRAY_TYPE.matcher(elementTypeName).matches();
        DBSDataType elementType = getElementType(session.getDataSource(), elementTypeName, nested);
        if (elementType == null) {
            return null;
        }
        DBDValueHandler elementHandler = DBUtils.findValueHandler(session, elementType);
        Object[] elements = new Object[source.getItemCount()];
        for (int i = 0; i < elements.length; i++) {
            Object item = source.getItem(i);
            if (DBUtils.isNullValue(item)) {
                continue;
            }
            if (nested != item instanceof DBDCollection) {
                return null;
            }
            if (nested) {
                elements[i] = item instanceof JDBCCollection inner ? convertCollection(session, elementTypeName, inner) : null;
            } else {
                Object value = getStandardValue(session, source, item, elementType);
                elements[i] = value == null ? null : convertElement(session, elementType, elementHandler, value);
            }
            if (elements[i] == null) {
                return null;
            }
        }
        return new JDBCCollection(session.getProgressMonitor(), elementType, elementHandler, elements);
    }

    /**
     * An element as a value of Java that says all that it is: a wall time has no zone, an instant has an offset.
     *
     * @return null for an object of the other database
     */
    @Nullable
    private static Object getStandardValue(
        @NotNull JDBCSession session,
        @NotNull JDBCCollection source,
        @NotNull Object item,
        @NotNull DBSDataType targetType
    ) throws DBCException {
        DBSDataType type = source.getComponentType();
        if (item instanceof DBDContent content) {
            Object value = ContentUtils.isTextContent(content)
                ? ContentUtils.getContentStringValue(session.getProgressMonitor(), content)
                : ContentUtils.getContentBinaryValue(session.getProgressMonitor(), content);
            if (value == null) {
                throw getElementError(targetType, content.toString(), null);
            }
            return value;
        }
        if (type.getDataKind() == DBPDataKind.DATETIME) {
            Object value = item instanceof Timestamp timestamp
                && source.getComponentValueHandler() instanceof DBDInstantValueHandler handler && handler.getInstantText(type, item) != null
                ? DateTimeDataFormatter.toOffsetDateTime(timestamp) : H2DateTimeValueHandler.toJavaTime(session, item);
            return switch (value) {
                case java.util.Date date -> date;
                case LocalDate date -> date;
                case LocalTime time -> time;
                case OffsetTime time -> time;
                case LocalDateTime dateTime -> dateTime;
                case OffsetDateTime dateTime -> dateTime;
                // infinity, 24:00:00, an interval. The driver made another date or time of the first two
                case null, default -> throw getElementError(targetType, item.toString(), null);
            };
        }
        return item instanceof String || item instanceof Number && item.getClass().getName().startsWith("java.")
            || item instanceof Boolean || item instanceof UUID || item instanceof byte[] ? item : null;
    }

    /**
     * @return the value itself if the driver converts it, null if it can't
     */
    @Nullable
    private static Object convertElement(
        @NotNull JDBCSession session,
        @NotNull DBSDataType type,
        @NotNull DBDValueHandler handler,
        @NotNull Object value
    ) throws DBCException {
        if ((value instanceof LocalDateTime || value instanceof OffsetDateTime)
            && (type.getTypeID() == Types.DATE || type.getTypeID() == Types.TIME || type.getTypeID() == Types.TIME_WITH_TIMEZONE)
        ) {
            // The driver would drop the time or the date
            throw getElementError(type, value.toString(), null);
        }
        if (value instanceof OffsetTime time && type.getTypeID() == Types.TIME) {
            // As a single value
            return time.toLocalTime();
        }
        if (value instanceof Temporal temporal && type.getDataKind() == DBPDataKind.STRING) {
            return TEXT_FORMAT.format(temporal).trim();
        }
        if (type.getTypeID() == Types.TIMESTAMP_WITH_TIMEZONE && handler instanceof DBDInstantValueHandler instantHandler
            && (value instanceof LocalDateTime || value instanceof LocalDate)
        ) {
            // As a single value
            LocalDateTime dateTime = value instanceof LocalDate date ? date.atStartOfDay() : (LocalDateTime) value;
            OffsetDateTime instant = instantHandler.toInstant(dateTime, ZoneId.systemDefault());
            if (instant == null) {
                throw getElementError(type, value.toString(), null);
            }
            return instant;
        }
        boolean handled = switch (value) {
            case byte[] bytes -> true;
            case LocalDate date -> type.getTypeID() == Types.DATE;
            case LocalTime time -> type.getTypeID() == Types.TIME || type.getTypeID() == Types.TIME_WITH_TIMEZONE;
            case OffsetTime time -> type.getTypeID() == Types.TIME_WITH_TIMEZONE;
            case LocalDateTime dateTime -> type.getTypeID() == Types.TIMESTAMP;
            case OffsetDateTime dateTime -> type.getTypeID() == Types.TIMESTAMP_WITH_TIMEZONE;
            case String text -> type.getDataKind() == DBPDataKind.CONTENT && !isBinary(type) || TYPE_UUID.equals(type.getTypeName());
            default -> false;
        };
        if (!handled) {
            boolean notFinite = value instanceof Number && NOT_FINITE_NUMBERS.contains(value.toString());
            // The NaN of a DECFLOAT is a text
            return notFinite && type.getTypeID() != Types.DOUBLE && type.getTypeID() != Types.REAL ? value.toString() : value;
        }
        if (value instanceof byte[] && !isBinary(type)) {
            return null;
        }
        Object element;
        try {
            element = handler.getValueFromObject(session, type, value, false, false);
        } catch (RuntimeException e) {
            throw getElementError(type, value.toString(), e);
        }
        if (DBUtils.isNullValue(element)) {
            throw getElementError(type, value.toString(), null);
        }
        return element;
    }

    /**
     * @param texts the elements as {@link H2ArrayTextReader#read} gives them
     */
    @NotNull
    private static JDBCCollection makeCollection(@NotNull JDBCSession session, @NotNull String arrayTypeName, @NotNull List<Object> texts)
        throws DBCException {
        Matcher matcher = ARRAY_TYPE.matcher(arrayTypeName);
        // An array of H2 1.x doesn't tell the type of its elements. The server converts texts to it
        String elementTypeName = matcher.matches() ? matcher.group(1) : null;
        boolean nested = elementTypeName != null && ARRAY_TYPE.matcher(elementTypeName).matches();
        JDBCDataSource dataSource = session.getDataSource();
        DBSDataType elementType = elementTypeName == null ? null : getElementType(dataSource, elementTypeName, nested);
        if (elementType == null) {
            elementType = dataSource.getLocalDataType(dataSource.getDefaultDataTypeName(DBPDataKind.STRING));
        }
        DBDValueHandler elementHandler = TYPE_GEOMETRY.equals(elementType.getTypeName())
            ? H2GeometryValueHandler.INSTANCE : DBUtils.findValueHandler(session, elementType);
        Object[] elements = new Object[texts.size()];
        for (int i = 0; i < elements.length; i++) {
            switch (texts.get(i)) {
                case null -> elements[i] = null;
                case List<?> inner when nested -> elements[i] = makeCollection(session, elementTypeName, new ArrayList<>(inner));
                case String text when !nested -> elements[i] = makeElement(session, elementType, elementHandler, text);
                default -> throw new DBCException(nested
                    ? "Can't read element " + (i + 1) + " of the array: its elements are arrays. Example: {{1,2},{3}}"
                    : "Can't read element " + (i + 1) + " of the array: a text with brackets must be in single quotes");
            }
        }
        return new JDBCCollection(session.getProgressMonitor(), elementType, elementHandler, elements);
    }

    @Nullable
    private static DBSDataType getElementType(@NotNull JDBCDataSource dataSource, @NotNull String typeName, boolean nested) {
        if (nested) {
            return new JDBCDataType<>(dataSource, Types.ARRAY, typeName, null, false, false, 0, 0, 0);
        }
        String name = TYPE_MODIFIERS.matcher(typeName).replaceAll("");
        // Two names of one type. The list of types has only the first
        return dataSource.getLocalDataType(name.equals("DECIMAL") ? "NUMERIC" : name.startsWith("ENUM") ? "ENUM" : name.startsWith("ROW") ? "ROW" : name);
    }

    @NotNull
    private static Object makeElement(
        @NotNull JDBCSession session,
        @NotNull DBSDataType type,
        @NotNull DBDValueHandler handler,
        @NotNull String text
    ) throws DBCException {
        String typeName = type.getTypeName();
        DBPDataKind kind = type.getDataKind();
        if (TYPES_WITHOUT_TEXT.contains(typeName) || kind == DBPDataKind.CONTENT && LOB_LABELS.contains(text)) {
            throw new DBCException("An array of " + typeName + " can't be edited as a text");
        }
        if (kind == DBPDataKind.NUMERIC && NOT_FINITE_NUMBERS.contains(text)) {
            return switch (type.getTypeID()) {
                case Types.DOUBLE -> Double.valueOf(text);
                case Types.REAL -> Float.valueOf(text);
                // As the driver gives those of a DECFLOAT
                default -> text;
            };
        }
        Object source = text;
        if (kind == DBPDataKind.DATETIME) {
            Object exact = H2DateTimeValueHandler.parseLiteralText(type, text);
            source = exact != null ? exact : text;
        } else if (isBinary(type)) {
            Matcher matcher = BINARY_TEXT.matcher(text);
            if (!matcher.matches()) {
                throw getElementError(type, text, null);
            }
            source = HexFormat.of().parseHex(matcher.group(1) != null ? matcher.group(1) : matcher.group(2));
        }
        Object value;
        try {
            value = handler.getValueFromObject(session, type, source, false, true);
        } catch (DBCException | RuntimeException e) {
            throw getElementError(type, text, e);
        }
        if (DBUtils.isNullValue(value) || kind == DBPDataKind.DATETIME && value instanceof String) {
            throw getElementError(type, text, null);
        }
        return value;
    }

    private static boolean isBinary(@NotNull DBSDataType type) {
        return type.getTypeID() == Types.BINARY && !TYPE_UUID.equals(type.getTypeName())
            || type.getTypeID() == Types.VARBINARY || type.getTypeID() == Types.BLOB;
    }

    @NotNull
    private static DBCException getElementError(@NotNull DBSDataType type, @NotNull String text, @Nullable Exception cause) {
        return new DBCException("Can't read [" + text + "] as an element of type " + type.getTypeName(), cause);
    }

    @Override
    protected void bindParameter(
        @NotNull JDBCSession session,
        @NotNull JDBCPreparedStatement statement,
        @NotNull DBSTypedObject paramType,
        int paramIndex,
        @Nullable Object value
    ) throws DBCException, SQLException {
        Object sent = value;
        List<H2RowValue> rows = new ArrayList<>();
        if (value instanceof JDBCCollection collection && !collection.isNull()) {
            String elementTypeName = paramType.getFullTypeName();
            for (Matcher matcher = ARRAY_TYPE.matcher(elementTypeName); matcher.matches(); matcher = ARRAY_TYPE.matcher(elementTypeName)) {
                elementTypeName = matcher.group(1);
            }
            sent = toDriverValues(session, collection, H2ValueHandlerProvider.TYPE_JSON.equals(elementTypeName), rows);
        }
        rows.forEach(row -> row.lock().lock());
        try {
            for (H2RowValue row : rows) {
                // The driver reads from where the cursor is, and leaves it at the end
                row.driverValue().beforeFirst();
            }
            super.bindParameter(session, statement, paramType, paramIndex, sent);
        } finally {
            rows.forEach(row -> row.lock().unlock());
        }
    }

    /**
     * @param rows gets the rows among the elements
     */
    @NotNull
    private static JDBCCollection toDriverValues(
        @NotNull JDBCSession session,
        @NotNull JDBCCollection collection,
        boolean json,
        @NotNull List<H2RowValue> rows
    ) {
        Object[] elements = new Object[collection.getItemCount()];
        // The NaN of a DECFLOAT is a text. Among numbers the driver makes a number of it, which it can't be
        boolean numbersAsTexts = collection.getComponentType().getDataKind() == DBPDataKind.NUMERIC
            && Arrays.stream((Object[]) collection.getRawValue()).anyMatch(String.class::isInstance);
        for (int i = 0; i < elements.length; i++) {
            Object element = collection.getItem(i);
            if (element instanceof H2RowValue row) {
                rows.add(row);
            }
            elements[i] = element instanceof JDBCCollection inner && !inner.isNull() ? toDriverValues(session, inner, json, rows)
                // The driver makes a JSON string of a text and reads bytes as JSON
                : json && element instanceof String text ? H2JSONValueHandler.toBytes(text)
                : element instanceof H2RowValue row ? row.driverValue()
                : numbersAsTexts && element instanceof Number ? element.toString()
                // The common code does it for the outer array only
                : element instanceof DBDContent content ? content.getRawValue()
                : H2DateTimeValueHandler.toJavaTime(session, element);
            if (elements[i] instanceof LocalTime time) {
                // In an array the driver cuts it to milliseconds, not a text
                elements[i] = DateTimeFormatter.ISO_LOCAL_TIME.format(time);
            }
        }
        return new JDBCCollection(session.getProgressMonitor(), collection.getComponentType(), collection.getComponentValueHandler(), elements);
    }
}
