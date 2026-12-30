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
package com.seizia.chromite.model.struct;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.math.BigDecimal;

/**
 * A column of a type without a fixed precision that still can't keep every number, and changes the others without an error.
 *
 * 설계: 정밀도가 정해진 형식의 한도는 형식이 말해 준다. Oracle의 NUMBER와 SQLite의 NUMERIC은 한도가 값마다 달라 열이 답한다. 규칙은
 * {@link DBStructUtils#isNumberHeld}에 하나만 둔다.
 *
 * 변경 이력:
 * - 2026-12-29 새로 만듦 (작업 914, docs/chromite/swing-data-transfer.md "정밀도 없는 수")
 * - 2026-12-30 {@link #isStoredAsAnother}: 데이터 전송이 이미 있는 열에서도 행을 말하며 거절함 (작업 1354, docs/chromite/sqlite-type-mapping.md "NaN과 값이 없는 기하")
 */
public interface DBSLimitedDecimal {

    /**
     * @param number not 0, without trailing zeros
     * @return the number of decimals the column keeps of the number, negative if whole digits are lost, null if it can't store it
     */
    @Nullable
    Integer getKeptScale(@NotNull BigDecimal number);

    /**
     * Whether the column stores another value for this one without an error, whoever chose its type. Binding refuses the value too;
     * a transfer asks before, because it knows the row.
     *
     * @param value as the column's handler gives it
     */
    default boolean isStoredAsAnother(@NotNull Object value) {
        return false;
    }
}
