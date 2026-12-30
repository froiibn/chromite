/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.model.impl.jdbc.data.handlers;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.data.DBDCollection;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.data.JDBCCollection;
import com.seizia.chromite.model.impl.jdbc.data.JDBCCollectionString;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.utils.CommonUtils;

import java.sql.Array;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Collection;

/**
 * JDBC Array value handler.
 * Handle ARRAY types.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: the error of a new value keeps its cause (the driver's error was lost) (defect 441,
 *   docs/chromite/swing-value-editors.md).
 * - 2026-12-19 Chromite: the text of a collection is made in the format asked for; the SQL text was shown in the grid
 *   (defect 457, docs/chromite/swing-value-editors.md).
 * - 2026-12-29 Chromite: a collection made from text knows the array column, so that a text whose elements are not certain is
 *   refused when it is stored (작업 1260, docs/chromite/array-text.md).
 * - 2026-12-29 Chromite: the array of a new row is NULL ({@link #createNewValueObject}). An empty array was stored instead of the
 *   column's default, and where the driver doesn't tell the type of the elements (H2, generic databases) no row could be
 *   added (작업 1260, docs/chromite/array-text.md).
 * - 2026-12-29 Chromite: a text whose elements are not certain is refused in every array column. PostgreSQL, Oracle and H2
 *   bind the elements themselves and took the uncertain ones of another database (작업 1260, docs/chromite/array-text.md).
 * - 2026-12-30 Chromite: an empty text is NULL, as the exports write a NULL array. It was an array of one empty text (task 1378,
 *   docs/chromite/array-text.md "빈 글").
 *
 * @author Serge Rider
 */
public class JDBCArrayValueHandler extends JDBCComplexValueHandler {

    public static final JDBCArrayValueHandler INSTANCE = new JDBCArrayValueHandler();

    @NotNull
    @Override
    public Class<DBDCollection> getValueObjectType(@NotNull DBSTypedObject attribute)
    {
        return DBDCollection.class;
    }

    @Override
    protected Object fetchColumnValue(
        @NotNull DBCSession session,
        @NotNull JDBCResultSet resultSet,
        @NotNull DBSTypedObject type,
        int index
    ) throws DBCException, SQLException {
        if (useGetArray(session, type)) {
            return getValueFromObject(session, type, resultSet.getArray(index), false, false);
        } else {
            return super.fetchColumnValue(session, resultSet, type, index);
        }
    }

    @Override
    public Object getValueFromObject(
        @NotNull DBCSession session,
        @NotNull DBSTypedObject type,
        @Nullable Object object,
        boolean copy,
        boolean validateValue
    ) throws DBCException {
        if (object == null || object instanceof String text && text.isEmpty()) {
            return JDBCCollection.makeCollectionFromArray((JDBCSession) session, type, null);
        } else if (object instanceof JDBCCollection col) {
            return copy ? col.cloneValue(session.getProgressMonitor()) : col;
        } else if (object instanceof Array array) {
            return JDBCCollection.makeCollectionFromArray((JDBCSession) session, type, array);
        } else if (object.getClass().isArray()) {
            return JDBCCollection.makeCollectionFromJavaArray((JDBCSession) session, object);
        } else if (object instanceof Collection<?> col) {
            return JDBCCollection.makeCollectionFromJavaCollection((JDBCSession) session, type, col);
        } else if (convertSingleValueToArray()) {
            if (object instanceof String string) {
                return JDBCCollection.makeCollectionFromString((JDBCSession) session, type, string);
            } else {
                return JDBCCollection.makeCollectionFromString((JDBCSession) session, type, CommonUtils.toString(object));
            }
        } else {
            return object;
        }
    }

    protected boolean convertSingleValueToArray() {
        return true;
    }

    /**
     * A NULL array: an untouched cell of a new row is left to the default of the column. An empty array would be stored.
     */
    @Override
    public Object createNewValueObject(@NotNull DBCSession session, @NotNull DBSTypedObject type) throws DBCException {
        return getValueFromObject(session, type, null, false, false);
    }

    @NotNull
    @Override
    public String getValueDisplayString(@NotNull DBSTypedObject column, Object value, @NotNull DBDDisplayFormat format) {
        if (value instanceof JDBCCollection col) {
            return col.makeArrayString(format, '{', '}');
        }
        return super.getValueDisplayString(column, value, format);
    }

    @Override
    protected void checkValueToBind(@Nullable Object value) throws DBCException {
        if (value instanceof JDBCCollectionString text) {
            text.checkCertain();
        }
    }

    @Override
    protected void bindParameter(
        @NotNull JDBCSession session,
        @NotNull JDBCPreparedStatement statement,
        @NotNull DBSTypedObject paramType,
        int paramIndex,
        @Nullable Object value
    ) throws DBCException, SQLException {
        if (value == null) {
            statement.setNull(paramIndex, Types.ARRAY);
        } else if (value instanceof DBDCollection collection) {
            if (collection.isNull()) {
                statement.setNull(paramIndex, Types.ARRAY);
            } else if (collection instanceof JDBCCollection) {
                final Array arrayValue = ((JDBCCollection) collection).getArrayValue();
                if (useSetArray(session, paramType)) {
                    statement.setArray(paramIndex, arrayValue);
                } else {
                    statement.setObject(paramIndex, arrayValue, Types.ARRAY);
                }
            } else {
                final Object arrayValue = collection.getRawValue();
                if (useSetArray(session, paramType) && arrayValue instanceof Array) {
                    statement.setArray(paramIndex, (Array) arrayValue);
                } else {
                    statement.setObject(paramIndex, arrayValue);
                }
            }
        } else {
            throw new DBCException("Array parameter type '" + value.getClass().getName() + "' not supported");
        }
    }

    protected boolean useGetArray(@NotNull DBCSession session, @NotNull DBSTypedObject type) {
        return false;
    }

    protected boolean useSetArray(@NotNull DBCSession session, @NotNull DBSTypedObject type) {
        return false;
    }
}
