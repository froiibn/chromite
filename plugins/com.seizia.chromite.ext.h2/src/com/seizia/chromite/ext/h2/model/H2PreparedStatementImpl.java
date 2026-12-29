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
package com.seizia.chromite.ext.h2.model;

import com.seizia.chromite.ext.h2.data.H2DateTimeValueHandler;
import com.seizia.chromite.model.exec.jdbc.JDBCObjectSupplier;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCPreparedStatementImpl;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;

/**
 * Gives H2 dates and times as java.time values.
 *
 * 설계: H2의 드라이버는 java.sql의 값을 그 순간으로 읽어 그레고리력의 날을 만든다. java.sql은 1582년 전을 율리우스력으로, 옛 시각을 다른 오프셋으로 세므로
 * 1500-01-01이 1500-01-09 23:27:52로 저장됐다. 값 처리기({@link H2DateTimeValueHandler})가 아니라 문장에서 바꾸는
 * 까닭은 처리기를 거치지 않는 값(쿼리 매개 변수)도 있기 때문이다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1214, docs/chromite/bc-dates.md "H2")
 */
final class H2PreparedStatementImpl extends JDBCPreparedStatementImpl<PreparedStatement> {

    H2PreparedStatementImpl(
        @NotNull JDBCSession connection,
        @NotNull JDBCObjectSupplier<PreparedStatement> original,
        @Nullable String query,
        boolean disableLogging
    ) throws SQLException {
        super(connection, original, query, disableLogging);
    }

    @Override
    public void setDate(int parameterIndex, Date x) throws SQLException {
        setObject(parameterIndex, x);
    }

    @Override
    public void setTime(int parameterIndex, Time x) throws SQLException {
        setObject(parameterIndex, x);
    }

    @Override
    public void setTimestamp(int parameterIndex, Timestamp x) throws SQLException {
        setObject(parameterIndex, x);
    }

    @Override
    public void setObject(int parameterIndex, Object x) throws SQLException {
        getOriginal().setObject(parameterIndex, H2DateTimeValueHandler.toJavaTime(getConnection(), x));

        handleStatementBind(parameterIndex, x);
    }

    @Override
    public void setObject(int parameterIndex, Object x, int targetSqlType) throws SQLException {
        getOriginal().setObject(parameterIndex, H2DateTimeValueHandler.toJavaTime(getConnection(), x), targetSqlType);

        handleStatementBind(parameterIndex, x);
    }
}
