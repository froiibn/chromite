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
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.utils.GeneralUtils;

import java.sql.SQLException;
import java.util.UUID;

/**
 * UUID type support
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 감싼 NULL도 NULL로 둠: 거절했다 (작업 980, docs/chromite/swing-data-transfer.md "기하 값")
 */
public class JDBCUUIDValueHandler extends JDBCObjectValueHandler {

    public static final JDBCUUIDValueHandler INSTANCE = new JDBCUUIDValueHandler();

    @NotNull
    @Override
    public Class<UUID> getValueObjectType(@NotNull DBSTypedObject attribute) {
        return UUID.class;
    }

    @Override
    public Object getValueFromObject(@NotNull DBCSession session, @NotNull DBSTypedObject type, @Nullable Object object, boolean copy, boolean validateValue) throws DBCException
    {
        if (DBUtils.isNullValue(object)) {
            return null;
        } else if (object instanceof UUID) {
            return object;
        } else if (object instanceof byte[]) {
            return GeneralUtils.getUUIDFromBytes((byte[]) object);
        } else {
            final String str = object.toString();
            if (str.isEmpty()) {
                return null;
            } else {
                return UUID.fromString(str);
            }
        }
    }

    @Override
    protected void bindParameter(@NotNull JDBCSession session, @NotNull JDBCPreparedStatement statement, @NotNull DBSTypedObject paramType, int paramIndex, Object value) throws DBCException, SQLException {
        if (value instanceof String && paramType.getDataKind() != DBPDataKind.STRING) {
            value = UUID.fromString((String) value);
        }
        if (value instanceof UUID) {
            switch (paramType.getDataKind()) {
                case BINARY:
                    value = GeneralUtils.getBytesFromUUID((UUID) value);
                    break;
                case STRING:
                    value = value.toString();
                    break;
            }
        }

        super.bindParameter(session, statement, paramType, paramIndex, value);
    }
}
