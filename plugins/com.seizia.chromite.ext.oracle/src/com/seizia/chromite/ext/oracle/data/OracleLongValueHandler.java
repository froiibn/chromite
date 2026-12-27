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

import com.seizia.chromite.model.exec.DBCLogicalOperator;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCStringValueHandler;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.code.NotNull;

/**
 * The text of an Oracle LONG.
 *
 * 설계: LONG은 글이지만 서버가 비교, 정렬, 묶기를 모두 거절한다(ORA-00997, ORA-00932). 테이블에 묶이지 않은 결과의 열은 데이터 형식을 모르고
 * 처리기에 연산자를 물으므로 처리기도 같은 답을 한다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 976, docs/chromite/oracle-long.md)
 */
public class OracleLongValueHandler extends JDBCStringValueHandler {

    public static final OracleLongValueHandler INSTANCE = new OracleLongValueHandler();

    /**
     * What the server accepts for a LONG and a LONG RAW.
     */
    public static final DBCLogicalOperator[] OPERATORS = {DBCLogicalOperator.IS_NULL, DBCLogicalOperator.IS_NOT_NULL};

    @NotNull
    @Override
    public DBCLogicalOperator[] getSupportedOperators(@NotNull DBSTypedObject attribute) {
        return OPERATORS.clone();
    }
}
