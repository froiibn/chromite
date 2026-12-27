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
package com.seizia.chromite.ext.mssql.model.data;

import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCNumberValueHandler;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.code.NotNull;

/**
 * SQL Server {@code float} 값
 *
 * 설계: {@code float(25)}부터 {@code float(53)}은 8바이트 이진 실수인데 JDBC의 FLOAT, 소수 자리 0으로 알려진다. 공통 처리기는 그런 FLOAT을
 * 십진수일 수도 있다고 보아 BigDecimal로 바꾸고, 서버는 그것을 numeric으로 읽어 1e-40을 0으로 저장했다. {@code float(24)} 이하는 REAL로
 * 알려져 공통 처리기가 맡는다.
 *
 * 변경 이력:
 * - 2026-12-27 새로 만듦 (작업 922, docs/chromite/swing-grid-editing.md "실수 칸의 아주 크거나 작은 수")
 */
public class SQLServerFloatValueHandler extends JDBCNumberValueHandler {

    public SQLServerFloatValueHandler(@NotNull DBSTypedObject type, @NotNull DBDFormatSettings formatSettings) {
        super(type, formatSettings);
    }

    @Override
    public Class<? extends Number> getNumberType(DBSTypedObject type) {
        return Double.class;
    }

    @NotNull
    @Override
    public Object generateDefaultValue(@NotNull DBCSession session, @NotNull DBSTypedObject type) {
        return 0D;
    }
}
