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
package com.seizia.chromite.ext.sqlite.model;

import com.seizia.chromite.ext.sqlite.SQLiteUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCObjectSupplier;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCFactoryDefault;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCPreparedStatementImpl;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCStatementImpl;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Statements of the bundled SQLite driver, which count their own rows only ({@link SQLiteUtils#getChangedRows}).
 *
 * 설계: 행 수를 읽는 곳이 메시지, 스크립트 작업, 도구, 쿼리 기록으로 여럿이라 문장에서 고친다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1090, docs/chromite/model-fixes.md "SQLite의 행 수")
 */
class SQLiteJdbcFactory extends JDBCFactoryDefault {

    @Override
    public JDBCStatement createStatement(
        @NotNull JDBCSession session,
        @NotNull JDBCObjectSupplier<Statement> stmtSupplier,
        boolean disableLogging
    ) throws SQLException {
        return new JDBCStatementImpl<>(session, stmtSupplier, null, disableLogging) {
            @Override
            public long getUpdateRowCount() throws DBCException {
                return SQLiteUtils.getChangedRows(getQueryString(), super.getUpdateRowCount());
            }
        };
    }

    @Override
    public JDBCPreparedStatement createPreparedStatement(
        @NotNull JDBCSession session,
        @NotNull JDBCObjectSupplier<PreparedStatement> stmtSupplier,
        @Nullable String sql,
        boolean disableLogging
    ) throws SQLException {
        return new JDBCPreparedStatementImpl<>(session, stmtSupplier, sql, disableLogging) {
            @Override
            public long getUpdateRowCount() throws DBCException {
                return SQLiteUtils.getChangedRows(getQueryString(), super.getUpdateRowCount());
            }
        };
    }
}
