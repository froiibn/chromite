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
package com.seizia.chromite.ext.postgresql.model.jdbc;

import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCResultSetImpl;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;

/**
 * A PostgreSQL result set that gives a refcursor as the cursor's name.
 *
 * 설계: 드라이버의 {@code getObject}는 {@code refcursor} 칸에서 {@code FETCH ALL}과 {@code CLOSE}를 보낸다. 커서는 사용자의 것이므로 앱은 읽지도 닫지도
 * 않는다. 값 처리기({@code PostgreRefCursorValueHandler})는 글자로 읽지만, 열 형식을 모르는 채 값을 읽는 기능(스크립트 작업의 로그, 예약 실행의
 * 결과 기록, 기본 값 처리기)은 {@code getObject}를 부른다. 기능마다 고치지 않게 그 모두가 지나는 여기서 이름을 준다.
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (작업 763, docs/chromite/swing-value-editors.md "PostgreSQL 커서")
 */
class PostgreResultSetImpl extends JDBCResultSetImpl {

    PostgreResultSetImpl(
        @NotNull JDBCSession session,
        @NotNull JDBCStatement statement,
        @NotNull ResultSet original,
        boolean disableLogging
    ) {
        super(session, statement, original, disableLogging);
    }

    @Nullable
    @Override
    public Object getAttributeValue(int index) throws DBCException {
        try {
            // JDBC uses 1-based indexes
            return getObject(index + 1);
        } catch (SQLException e) {
            throw new DBCException(e, getSession().getExecutionContext());
        }
    }

    @Nullable
    @Override
    public Object getAttributeValue(String name) throws DBCException {
        try {
            return getObject(name);
        } catch (SQLException e) {
            throw new DBCException(e, getSession().getExecutionContext());
        }
    }

    @Nullable
    @Override
    public Object getObject(int columnIndex) throws SQLException {
        return getOriginal().getMetaData().getColumnType(columnIndex) == Types.REF_CURSOR
            ? getString(columnIndex)
            : super.getObject(columnIndex);
    }

    @Nullable
    @Override
    public Object getObject(String columnLabel) throws SQLException {
        return getObject(findColumn(columnLabel));
    }
}
