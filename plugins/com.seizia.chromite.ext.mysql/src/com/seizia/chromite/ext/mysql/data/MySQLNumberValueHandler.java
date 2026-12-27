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
package com.seizia.chromite.ext.mysql.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCNumberValueHandler;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;

/**
 * MySQL number value handler
 *
 * 변경 이력:
 * - 2026-12-27 비트 글자를 보내는 부분을 지움: 공통 처리기가 BIT(n)의 글자를 비트로 읽는다 (작업 932)
 * - 2026-12-28 {@code Float}을 {@code double}로 보냄: 키가 0.1인 행을 찾지 못했다 (작업 931, docs/chromite/swing-grid-editing.md
 *   "FLOAT 키로 찾는 행")
 */
public class MySQLNumberValueHandler extends JDBCNumberValueHandler {


    public MySQLNumberValueHandler(DBSTypedObject type, DBDFormatSettings formatSettings) {
        super(type, formatSettings);
    }

    /**
     * NumberFormat is not thread safe thus this method is synchronized.
     */
    @NotNull
    @Override
    public synchronized String getValueDisplayString(@NotNull DBSTypedObject column, @Nullable Object value, @NotNull DBDDisplayFormat format)
    {
        if (value instanceof String) {
            if (format == DBDDisplayFormat.UI || format == DBDDisplayFormat.NATIVE) {
                // Binary string
                return "b'" + value + "'";
            } else {
                return (String) value;
            }
        }
        return super.getValueDisplayString(column, value, format);
    }

    /**
     * The server compares a FLOAT as a double. As a float the driver would write 0.1, which is another double than the stored one.
     * Not for FLOAT(M,D): the server rounds the number it gets to D decimals.
     */
    @Override
    protected void bindParameter(
        @NotNull JDBCSession session,
        @NotNull JDBCPreparedStatement statement,
        @NotNull DBSTypedObject paramType,
        int paramIndex,
        @Nullable Object value
    ) throws SQLException, DBCException {
        if (value instanceof Float number && CommonUtils.toInt(paramType.getScale()) == 0) {
            statement.setDouble(paramIndex, number.doubleValue());
        } else {
            super.bindParameter(session, statement, paramType, paramIndex, value);
        }
    }

    @Override
    protected boolean isReadDecimalsAsDouble() {
        return true;
    }
}
