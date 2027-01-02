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
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.impl.data.DefaultValueHandler;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.util.HexFormat;
import java.util.StringJoiner;
import java.util.regex.Pattern;

/**
 * ROW values of H2.
 *
 * 설계: 드라이버는 행을 한 줄짜리 결과 집합으로 준다. 그 글은 Java 객체의 이름이다. getString이 주는 H2의 글({@code ROW (null, x,y)})에는 따옴표가 없어
 * 요소를 나눌 수 없으므로 글을 요소에서 만든다.
 * 행을 매개변수로 보내는 것은 거절한다. H2는 글을 행으로 바꾸지 못하고, 드라이버가 준 행을 그대로 보내면 SMALLINT가 INTEGER가 되어 뒤의 요소가
 * 다른 형식으로 바뀔 수 있다({@link #getRowText}). SQL 문장에는 요소마다 형식을 적어 쓴다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 909, docs/chromite/swing-data-transfer.md "H2의 JSON과 ROW")
 * - 2026-12-29 표가 읽은 행에서도 값을 받음: "가져온 행 내보내기"가 ClassCastException으로 멈췄다 (작업 1082, 같은 문서)
 * - 2027-01-02 Agent의 읽는 도구도 행의 글을 씀({@link #getRowText(ResultSet)}) (작업 1414, docs/chromite/ai-agent.md "H2의 JSON과 ROW")
 */
public class H2RowValueHandler extends DefaultValueHandler {

    public static final H2RowValueHandler INSTANCE = new H2RowValueHandler();

    private static final Log log = Log.getLog(H2RowValueHandler.class);

    // As the metadata of the driver names the types
    private static final String TYPE_VARCHAR = "CHARACTER VARYING"; //$NON-NLS-1$
    private static final String TYPE_DECFLOAT = "DECFLOAT"; //$NON-NLS-1$
    private static final String TYPE_UUID = "UUID"; //$NON-NLS-1$
    private static final String TYPE_GEOMETRY = "GEOMETRY"; //$NON-NLS-1$
    private static final String TYPE_INTERVAL = "INTERVAL "; //$NON-NLS-1$
    private static final Pattern NUMBER_PATTERN = Pattern.compile("[-+]?[0-9.]+(?:E[-+]?[0-9]+)?");

    @Nullable
    @Override
    public Object fetchValueObject(
        @NotNull DBCSession session,
        @NotNull DBCResultSet resultSet,
        @NotNull DBSTypedObject type,
        int index
    ) throws DBCException {
        try {
            // Of the driver, or an H2RowValue of the rows that a grid has read
            Object value = resultSet.getAttributeValue(index);
            return value instanceof ResultSet row ? new H2RowValue(row, getRowText(row, false)) : value;
        } catch (SQLException e) {
            throw new DBCException(e, session.getExecutionContext());
        }
    }

    @Nullable
    @Override
    public String getValueLiteral(@NotNull DBPDataSource dataSource, @NotNull DBSTypedObject type, @NotNull Object value) {
        if (!(value instanceof H2RowValue row)) {
            return null;
        }
        row.lock().lock();
        try {
            return getRowText(row.driverValue(), true);
        } catch (SQLException e) {
            log.debug("Can't read the elements of a row", e); //$NON-NLS-1$
            return row.text();
        } finally {
            row.lock().unlock();
        }
    }

    /**
     * The value as it is shown: {@code ROW (1, 'a')}.
     *
     * @param row the row as the driver gives it
     */
    @NotNull
    public static String getRowText(@NotNull ResultSet row) throws SQLException {
        return getRowText(row, false);
    }

    /**
     * @param typed whether every element has its exact type. H2 2.2 converts all elements after one that it had to convert to the
     *              type of that one: ROW ('NaN', 1) in a ROW(a DOUBLE PRECISION, b INT) is ROW (NaN, 1.0)
     */
    @NotNull
    private static String getRowText(@NotNull ResultSet row, boolean typed) throws SQLException {
        StringJoiner text = new StringJoiner(", ", "ROW (", ")");
        row.beforeFirst();
        if (row.next()) {
            for (int i = 1; i <= row.getMetaData().getColumnCount(); i++) {
                text.add(getElementText(row, i, typed));
            }
        }
        return text.toString();
    }

    @NotNull
    private static String getElementText(@NotNull ResultSet resultSet, int index, boolean typed) throws SQLException {
        String value = resultSet.getString(index);
        if (value == null) {
            return SQLConstants.NULL_VALUE;
        }
        ResultSetMetaData metaData = resultSet.getMetaData();
        String typeName = metaData.getColumnTypeName(index);
        if (H2ValueHandlerProvider.isRow(typeName) && resultSet.getObject(index) instanceof ResultSet row) {
            return getRowText(row, typed);
        }
        if (H2ValueHandlerProvider.TYPE_JSON.equals(typeName) || TYPE_UUID.equals(typeName) || typeName.startsWith(TYPE_GEOMETRY)) {
            return (typeName.startsWith(TYPE_GEOMETRY) ? TYPE_GEOMETRY : typeName) + " " + getQuotedText(value);
        }
        int type = metaData.getColumnType(index);
        return switch (type) {
            case Types.INTEGER, Types.BOOLEAN -> value;
            case Types.VARCHAR -> getTypedText(getQuotedText(value), typeName, typed && !TYPE_VARCHAR.equals(typeName));
            case Types.DATE, Types.TIME, Types.TIMESTAMP, Types.TIME_WITH_TIMEZONE, Types.TIMESTAMP_WITH_TIMEZONE ->
                typeName + " " + getQuotedText(value);
            case Types.NUMERIC, Types.DECIMAL -> getTypedText(
                value, TYPE_DECFLOAT.equals(typeName) ? typeName : typeName + "(" + metaData.getPrecision(index) + ", " + metaData.getScale(index) + ")", typed);
            case Types.CHAR -> getTypedText(getQuotedText(value), typeName + "(" + metaData.getPrecision(index) + ")", typed);
            case Types.BINARY, Types.VARBINARY, Types.BLOB -> getTypedText(
                "X'" + HexFormat.of().formatHex(resultSet.getBytes(index)) + "'",
                type == Types.BINARY ? typeName + "(" + metaData.getPrecision(index) + ")" : typeName,
                typed && type != Types.VARBINARY);
            case Types.ARRAY -> {
                StringJoiner elements = new StringJoiner(", ", "ARRAY[", "]");
                try (ResultSet elementSet = resultSet.getArray(index).getResultSet()) {
                    while (elementSet.next()) {
                        // The first column is the number of the element
                        elements.add(getElementText(elementSet, 2, typed));
                    }
                }
                yield elements.toString();
            }
            // INTERVAL '1' DAY
            default -> value.startsWith(TYPE_INTERVAL) ? value
                : getTypedText(NUMBER_PATTERN.matcher(value).matches() ? value : getQuotedText(value), typeName, typed);
        };
    }

    @NotNull
    private static String getTypedText(@NotNull String text, @NotNull String typeName, boolean typed) {
        return typed ? "CAST(" + text + " AS " + typeName + ")" : text;
    }

    @NotNull
    private static String getQuotedText(@NotNull String text) {
        return "'" + text.replace("'", "''") + "'";
    }
}
