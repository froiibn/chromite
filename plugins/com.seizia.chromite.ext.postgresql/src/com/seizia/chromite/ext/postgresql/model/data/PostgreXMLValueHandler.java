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
package com.seizia.chromite.ext.postgresql.model.data;

import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCContentValueHandler;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.utils.ContentUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.SQLException;
import java.sql.SQLXML;

/**
 * Values of the type xml, as {@link PostgreContentXML}.
 * <p>
 * 변경 이력:
 * - 2026-12-30 처음 만듦 (작업 1193, docs/chromite/swing-data-transfer.md "읽지 않은 값")
 */
public class PostgreXMLValueHandler extends JDBCContentValueHandler {

    public static final PostgreXMLValueHandler INSTANCE = new PostgreXMLValueHandler();

    @NotNull
    @Override
    protected DBDContent fetchColumnValue(
        @NotNull DBCSession session,
        @NotNull JDBCResultSet resultSet,
        @NotNull DBSTypedObject type,
        int index
    ) throws SQLException {
        return new PostgreContentXML(session.getExecutionContext(), resultSet.getString(index));
    }

    @Override
    public DBDContent getValueFromObject(
        @NotNull DBCSession session,
        @NotNull DBSTypedObject type,
        @Nullable Object object,
        boolean copy,
        boolean validateValue
    ) throws DBCException {
        DBCExecutionContext context = session.getExecutionContext();
        return switch (object) {
            case null -> new PostgreContentXML(context, null);
            case PostgreContentXML content -> copy ? content.cloneValue(session.getProgressMonitor()) : content;
            case String text -> new PostgreContentXML(context, text);
            case SQLXML xml -> {
                try {
                    yield new PostgreContentXML(context, xml.getString());
                } catch (SQLException e) {
                    throw new DBCException(e, context);
                }
            }
            case DBDContent content -> new PostgreContentXML(
                context,
                content.isNull() ? null : ContentUtils.getContentStringValue(session.getProgressMonitor(), content));
            default -> super.getValueFromObject(session, type, object, copy, validateValue);
        };
    }
}
