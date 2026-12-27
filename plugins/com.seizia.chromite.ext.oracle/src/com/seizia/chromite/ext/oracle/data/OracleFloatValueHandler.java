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
package com.seizia.chromite.ext.oracle.data;

import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCNumberValueHandler;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.code.NotNull;

import java.math.BigDecimal;

/**
 * FLOAT values.
 *
 * 설계: Oracle's FLOAT(p), and with it REAL and DOUBLE PRECISION, which a table stores as FLOAT(63) and FLOAT(126), is a NUMBER
 * of up to 126 binary digits (about 38 decimal ones), but the driver reports it as the binary FLOAT of JDBC with a scale of -127.
 * The generic handler makes such a text a binary number, which keeps 7 or 16 digits, so the text becomes a BigDecimal here.
 *
 * 변경 이력:
 * - 2026-12-27 Chromite: created (task 917: 1073741823 typed into FLOAT(126) was stored as 1073741800).
 * - 2026-12-27 Also for attributes declared as REAL or DOUBLE PRECISION, which the generic handler makes binary numbers (task 922).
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

    @NotNull
    @Override
    public Object generateDefaultValue(@NotNull DBCSession session, @NotNull DBSTypedObject type) {
        return BigDecimal.ZERO;
    }
}
