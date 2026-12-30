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
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.impl.jdbc.data.JDBCCollection;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCArrayValueHandler;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCResultSetImpl;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCDataType;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.Array;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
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
 */
public class H2ArrayValueHandler extends JDBCArrayValueHandler {

    private static final Log log = Log.getLog(H2ArrayValueHandler.class);

    public static final H2ArrayValueHandler INSTANCE = new H2ArrayValueHandler();

    private static final String TYPE_GEOMETRY = "GEOMETRY";
    // The text of a Java object is not its value, and H2 can't make a row of a text
    private static final Set<String> TYPES_WITHOUT_TEXT = Set.of("ROW", "JAVA_OBJECT");

    // INTEGER ARRAY, CHARACTER VARYING(20) ARRAY[5] ARRAY: the type of the elements is before the last ARRAY
    private static final Pattern ARRAY_TYPE = Pattern.compile("(.+)\\sARRAY(?:\\s*\\[\\s*\\d+\\s*])?", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern TYPE_MODIFIERS = Pattern.compile("\\s*\\(.*?\\)", Pattern.DOTALL);
    private static final Pattern BINARY_TEXT = Pattern.compile("(?:0x((?:[0-9a-f]{2})*)|x'((?:[0-9a-f]{2})*)')", Pattern.CASE_INSENSITIVE);
    private static final Set<String> NOT_FINITE_NUMBERS = Set.of("NaN", "Infinity", "-Infinity");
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
        DBSDataType elementType = nested
            ? new JDBCDataType<>(dataSource, Types.ARRAY, elementTypeName, null, false, false, 0, 0, 0)
            : elementTypeName == null ? null : getElementType(dataSource, elementTypeName);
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
    private static DBSDataType getElementType(@NotNull JDBCDataSource dataSource, @NotNull String typeName) {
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
        } else if (type.getTypeID() == Types.BINARY && !"UUID".equals(typeName) || type.getTypeID() == Types.VARBINARY || type.getTypeID() == Types.BLOB) {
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
