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
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDValueDefaultGenerator;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.utils.ContentUtils;
import com.seizia.chromite.utils.GeneralUtils;

import java.sql.SQLException;

/**
 * JDBC string value handler
 *
 * 설계: a value of another type (copied between databases) becomes its text.
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: a time that java.util.Date does not have gets the text of the others, without a T (task 983,
 *   docs/chromite/missing-times.md).
 * - 2026-12-28 Chromite: 감싼 NULL(기하, 배열)을 NULL로 둠. {@code DBGeometry@…}나 {@code [NULL]}이 저장되었다. 글자로 나타낼 수 없는 값은
 *   거절함 (작업 980, docs/chromite/swing-data-transfer.md "기하 값")
 */
public class JDBCStringValueHandler extends JDBCAbstractValueHandler implements DBDValueDefaultGenerator {

    public static final JDBCStringValueHandler INSTANCE = new JDBCStringValueHandler();

    @Override
    protected Object fetchColumnValue(
        @NotNull DBCSession session,
        @NotNull JDBCResultSet resultSet,
        @NotNull DBSTypedObject type,
        int index)
        throws SQLException
    {
        // Use getObject instead of getString because sometimes CHAR/VARCHAR holds something specific. E.g. FOR BIT DATA
        return resultSet.getObject(index);
    }

    @Override
    public void bindParameter(
        @NotNull JDBCSession session, @NotNull JDBCPreparedStatement statement, @NotNull DBSTypedObject paramType,
        int paramIndex, Object value)
        throws SQLException
    {
        if (value == null) {
            statement.setNull(paramIndex, paramType.getTypeID());
        } else {
            statement.setString(paramIndex, value.toString());
        }
    }

    @NotNull
    @Override
    public Class<String> getValueObjectType(@NotNull DBSTypedObject attribute)
    {
        return String.class;
    }

    @Override
    public Object getValueFromObject(@NotNull DBCSession session, @NotNull DBSTypedObject type, @Nullable Object object, boolean copy, boolean validateValue) throws DBCException
    {
        if (DBUtils.isNullValue(object)) {
            return null;
        } else if (object instanceof String) {
            return object;
        } else if (object instanceof char[] chars) {
            return new String(chars);
        } else if (object instanceof byte[] bytes) {
            return new String(bytes);
        } else if (object instanceof DBDContent content) {
            return ContentUtils.getContentStringValue(session.getProgressMonitor(), content);
        } else if (object.getClass().isArray()) {
            // Special workaround for #798 - convert array to string (weird stuff)
            return GeneralUtils.makeDisplayString(object);
        } else {
            return getTextForm(object, type);
        }
    }

    @NotNull
    @Override
    public String getDefaultValueLabel() {
        return "Empty string";
    }

    @NotNull
    @Override
    public Object generateDefaultValue(@NotNull DBCSession session, @NotNull DBSTypedObject type) {
        return "";
    }
}