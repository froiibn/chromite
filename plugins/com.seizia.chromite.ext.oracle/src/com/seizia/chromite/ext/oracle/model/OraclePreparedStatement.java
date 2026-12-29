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
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCPreparedStatementImpl;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;

/**
 * A prepared statement that takes the NULL of a type without a standard number.
 *
 * 설계: JSON과 BFILE의 형식 번호는 {@link Types#OTHER}인데 드라이버는 이 번호의 NULL을 받지 않는다. JSON의 처리기는 모든 DB가 함께 쓰는 것이라 NULL이
 * 지나가는 이곳에서 바꾼다. 시간대가 있는 두 TIMESTAMP의 번호는 여기서 바꿀 수 없다: 앱의 번호 101은 드라이버의 {@code BINARY_DOUBLE}이기도 해서, 번호만으로는 앱이
 * 준 것인지 드라이버가 알려 준 것인지 모른다. 그 둘은 처리기가 바꾼다({@code OracleTimestampConverter.bindNull}).
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1202, docs/chromite/model-fixes.md "Oracle이 받지 않던 NULL")
 */
class OraclePreparedStatement extends JDBCPreparedStatementImpl<PreparedStatement> {

    // OracleTypes.BFILE of the driver, which is no dependency of this bundle
    private static final int DRIVER_TYPE_BFILE = -13;

    OraclePreparedStatement(
        @NotNull JDBCSession session,
        @NotNull JDBCObjectSupplier<PreparedStatement> original,
        @Nullable String query,
        boolean disableLogging
    ) throws SQLException {
        super(session, original, query, disableLogging);
    }

    @Override
    public void setNull(int parameterIndex, int sqlType) throws SQLException {
        super.setNull(parameterIndex, getDriverType(sqlType, null));
    }

    @Override
    public void setNull(int parameterIndex, int sqlType, @Nullable String typeName) throws SQLException {
        int driverType = getDriverType(sqlType, typeName);
        if (driverType == sqlType) {
            super.setNull(parameterIndex, sqlType, typeName);
        } else {
            super.setNull(parameterIndex, driverType);
        }
    }

    private static int getDriverType(int sqlType, @Nullable String typeName) {
        if (sqlType != Types.OTHER) {
            return sqlType;
        }
        // The server takes the NULL of a text for a JSON column, but not for a BFILE one
        return OracleConstants.TYPE_NAME_BFILE.equals(typeName) ? DRIVER_TYPE_BFILE : Types.VARCHAR;
    }
}
