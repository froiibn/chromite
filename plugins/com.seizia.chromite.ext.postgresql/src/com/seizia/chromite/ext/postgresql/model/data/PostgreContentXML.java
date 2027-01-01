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

import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.data.JDBCContentChars;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.utils.MimeTypes;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.SQLException;
import java.sql.Types;

/**
 * An xml value of PostgreSQL.
 * <p>
 * 설계: PostgreSQL의 드라이버는 xml의 글을 행과 함께 받아 메모리에 둔다. 서버의 LOB처럼 나중에 읽는 값({@code JDBCContentXML})으로 두면 이미 가진 글을 "읽지 않은 값"으로 보아 내보내기와 복사가
 * 글을 쓰지 못한다. 그래서 json({@link PostgreContentJSON})처럼 글을 가진 값으로 둔다.
 * <p>
 * 변경 이력:
 * - 2026-12-30 처음 만듦 (작업 1193, docs/chromite/swing-data-transfer.md "읽지 않은 값")
 */
public class PostgreContentXML extends JDBCContentChars {

    public PostgreContentXML(@NotNull DBCExecutionContext executionContext, @Nullable String xml) {
        super(executionContext, xml);
    }

    private PostgreContentXML(@NotNull PostgreContentXML copyFrom) {
        super(copyFrom);
    }

    @NotNull
    @Override
    public String getContentType() {
        return MimeTypes.TEXT_XML;
    }

    @Override
    public void bindParameter(
        @NotNull JDBCSession session,
        @NotNull JDBCPreparedStatement preparedStatement,
        @NotNull DBSTypedObject columnType,
        int paramIndex
    ) throws DBCException {
        if (data == null || !(session.getDataSource() instanceof PostgreDataSource)) {
            // A transfer into another database gives it this value: the text is what they all take
            super.bindParameter(session, preparedStatement, columnType, paramIndex);
            return;
        }
        try {
            preparedStatement.setObject(paramIndex, data, Types.SQLXML);
        } catch (SQLException e) {
            throw new DBCException(e, session.getExecutionContext());
        }
    }

    @NotNull
    @Override
    public PostgreContentXML cloneValue(@NotNull DBRProgressMonitor monitor) {
        return new PostgreContentXML(this);
    }
}
