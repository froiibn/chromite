/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.model.exec;

import com.seizia.chromite.model.sql.SQLQuery;

/**
 * 변경 이력:
 * - 2027-01-02 {@link #isLimitedByTextOnly} (작업 1475, docs/chromite/model-fixes.md "함수 안을 자르던 행 수 제한")
 */
public interface DBCQueryTransformProviderExt {

    boolean isForceTransform(DBCSession session, SQLQuery sqlQuery);
    
    /**
     * Check if limit can be set for the query

     * @param query to check
     * @return if limit can be applied to the provided query
     */
    boolean isLimitApplicableTo(SQLQuery query);

    /**
     * Whether only the text of a statement may limit its rows: the row limit of the driver would change what the statement
     * answers. The transformer for {@link DBCQueryTransformType#RESULT_SET_LIMIT} then decides for every statement, and one that
     * can't take a limit is sent without any; the reader stops at the last row it needs. To read on, the rows before the offset
     * are read and passed over: a scrollable result without a limit would hold all the rows first.
     */
    default boolean isLimitedByTextOnly() {
        return false;
    }
}
