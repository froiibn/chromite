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
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.data.JDBCCollection;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCArrayValueHandler;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCResultSetImpl;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.Array;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Arrays of H2.
 *
 * 설계: {@code Array.getArray()}는 날짜와 시각을 java.sql의 값으로 준다. 그 값은 옛 날짜를 옮긴다({@link H2DateTimeValueHandler}). 배열의 결과 집합은
 * 열처럼 java.time으로 읽을 수 있어서, 날짜와 시각의 배열과 배열의 배열만 요소를 그것으로 다시 읽는다. 보낼 때도 요소를 java.time으로 바꾼다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1214, docs/chromite/bc-dates.md "H2")
 */
public class H2ArrayValueHandler extends JDBCArrayValueHandler {

    private static final Log log = Log.getLog(H2ArrayValueHandler.class);

    public static final H2ArrayValueHandler INSTANCE = new H2ArrayValueHandler();

    @Override
    public Object getValueFromObject(
        @NotNull DBCSession session,
        @NotNull DBSTypedObject type,
        @Nullable Object object,
        boolean copy,
        boolean validateValue
    ) throws DBCException {
        Object value = super.getValueFromObject(session, type, object, copy, validateValue);
        if (object instanceof Array array && value instanceof JDBCCollection collection && !collection.isNull()) {
            DBPDataKind elementKind = collection.getComponentType().getDataKind();
            if (elementKind == DBPDataKind.DATETIME || elementKind == DBPDataKind.ARRAY) {
                try {
                    return readElements((JDBCSession) session, array, collection);
                } catch (SQLException | RuntimeException e) {
                    log.debug("Can't read the elements of an array: " + e.getMessage());
                }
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

    @Override
    protected void bindParameter(
        @NotNull JDBCSession session,
        @NotNull JDBCPreparedStatement statement,
        @NotNull DBSTypedObject paramType,
        int paramIndex,
        @Nullable Object value
    ) throws DBCException, SQLException {
        super.bindParameter(session, statement, paramType, paramIndex,
            value instanceof JDBCCollection collection && !collection.isNull() ? toJavaTime(session, collection) : value);
    }

    @NotNull
    private static JDBCCollection toJavaTime(@NotNull JDBCSession session, @NotNull JDBCCollection collection) {
        Object[] elements = new Object[collection.getItemCount()];
        for (int i = 0; i < elements.length; i++) {
            Object element = collection.getItem(i);
            elements[i] = element instanceof JDBCCollection inner && !inner.isNull() ? toJavaTime(session, inner)
                : H2DateTimeValueHandler.toJavaTime(session, element);
        }
        return new JDBCCollection(session.getProgressMonitor(), collection.getComponentType(), collection.getComponentValueHandler(), elements);
    }
}
