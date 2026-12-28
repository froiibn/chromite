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
package com.seizia.chromite.ext.oracle.model;

import com.seizia.chromite.model.exec.jdbc.JDBCObjectSupplier;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSetMetaData;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCColumnMetaData;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCFactoryDefault;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCResultSetMetaDataImpl;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.PreparedStatement;
import java.sql.SQLException;

/**
 * Results of the Oracle driver, whose columns are {@link OracleColumnMetaData}, and statements that take the NULL of a JSON or BFILE column.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1150, docs/chromite/swing-data-transfer.md "Oracle 쿼리 결과의 형식")
 * - 2026-12-29 {@link OraclePreparedStatement}를 만듦 (작업 1202, docs/chromite/model-fixes.md "Oracle이 받지 않던 NULL")
 */
class OracleJdbcFactory extends JDBCFactoryDefault {

    @Override
    public JDBCPreparedStatement createPreparedStatement(
        @NotNull JDBCSession session,
        @NotNull JDBCObjectSupplier<PreparedStatement> stmtSupplier,
        @Nullable String sql,
        boolean disableLogging
    ) throws SQLException {
        return new OraclePreparedStatement(session, stmtSupplier, sql, disableLogging);
    }

    @Override
    public JDBCResultSetMetaData createResultSetMetaData(@NotNull JDBCResultSet resultSet) throws SQLException {
        return new JDBCResultSetMetaDataImpl(resultSet) {
            @Override
            protected JDBCColumnMetaData createColumnMetaDataImpl(int index) throws SQLException {
                return new OracleColumnMetaData(this, index);
            }
        };
    }
}
