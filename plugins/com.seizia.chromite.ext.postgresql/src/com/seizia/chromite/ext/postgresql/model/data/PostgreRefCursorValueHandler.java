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
package com.seizia.chromite.ext.postgresql.model.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCStructValueHandler;
import com.seizia.chromite.model.struct.DBSTypedObject;

import java.sql.SQLException;

/**
 * Reads a refcursor as the cursor's name.
 *
 * 설계: 글자로 읽는다. 드라이버의 {@code getObject}는 커서의 행을 모두 읽고 닫아, 사용자가 그 커서를 다시 쓸 수 없다.
 *
 * 변경 이력:
 * - 2026-12-26 값이 세션을 갖지 않음: 커서의 이름만 든다 (작업 763, docs/chromite/swing-value-editors.md "PostgreSQL 커서")
 */
public class PostgreRefCursorValueHandler extends JDBCStructValueHandler {

    public static final PostgreRefCursorValueHandler INSTANCE = new PostgreRefCursorValueHandler();

    @NotNull
    @Override
    protected Object fetchColumnValue(
        @NotNull DBCSession session,
        @NotNull JDBCResultSet resultSet,
        @NotNull DBSTypedObject type,
        int index
    ) throws DBCException, SQLException {
        String cursorName = resultSet.getString(index);
        return new PostgreRefCursor(cursorName);
    }

    @Override
    protected void bindParameter(
        @NotNull JDBCSession session,
        @NotNull JDBCPreparedStatement statement,
        @NotNull DBSTypedObject paramType,
        int paramIndex,
        @Nullable Object value
    ) throws DBCException, SQLException {
        throw new DBCException("Cursor value binding not supported");
    }

}
