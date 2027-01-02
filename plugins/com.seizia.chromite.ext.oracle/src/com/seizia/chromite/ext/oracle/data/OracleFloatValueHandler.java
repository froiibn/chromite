/*
 * Chromite - Database Workbench
 * Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.ext.oracle.data;

import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCNumberValueHandler;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.code.NotNull;

import java.math.BigDecimal;
import java.sql.SQLException;

/**
 * FLOAT values.
 *
 * 설계: Oracle's FLOAT(p), and with it REAL and DOUBLE PRECISION, which a table stores as FLOAT(63) and FLOAT(126), is a NUMBER
 * of up to 126 binary digits (about 38 decimal ones), but the driver reports it as the binary FLOAT of JDBC with a scale of -127.
 * The generic handler makes such a text a binary number, which keeps 7 or 16 digits, so the text becomes a BigDecimal here.
 * A number of another database becomes one as well: the server makes 15 to 16 digits of a double, and a double has up to 17.
 *
 * 변경 이력:
 * - 2026-12-27 Chromite: created (task 917: 1073741823 typed into FLOAT(126) was stored as 1073741800).
 * - 2026-12-27 Also for attributes declared as REAL or DOUBLE PRECISION, which the generic handler makes binary numbers (task 922).
 * - 2027-01-02 Chromite: whole numbers and doubles are bound as decimals: 9007199254740991 of another database was stored as
 *   9007199000000000 or 9007199254740990 (task 1404, docs/chromite/swing-data-transfer.md "FLOAT 열로 옮기는 정수").
 */
public class OracleFloatValueHandler extends JDBCNumberValueHandler {

    public static final String TYPE_NAME_FLOAT = "FLOAT";
    public static final String TYPE_NAME_REAL = "REAL";
    public static final String TYPE_NAME_DOUBLE_PRECISION = "DOUBLE PRECISION";

    public OracleFloatValueHandler(@NotNull DBSTypedObject type, @NotNull DBDFormatSettings formatSettings) {
        super(type, formatSettings);
    }

    @Override
    public Class<? extends Number> getNumberType(DBSTypedObject type) {
        return BigDecimal.class;
    }

    @Override
    protected void bindParameter(
        @NotNull JDBCSession session,
        @NotNull JDBCPreparedStatement statement,
        @NotNull DBSTypedObject paramType,
        int paramIndex,
        Object value
    ) throws SQLException, DBCException {
        if (value instanceof Number number && !(value instanceof Float) && Double.isFinite(number.doubleValue())) {
            // The text of a double is the shortest one that no other double has
            value = new BigDecimal(number.toString());
        }
        super.bindParameter(session, statement, paramType, paramIndex, value);
    }

    @NotNull
    @Override
    public Object generateDefaultValue(@NotNull DBCSession session, @NotNull DBSTypedObject type) {
        return BigDecimal.ZERO;
    }
}
