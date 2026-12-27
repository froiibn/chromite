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

/**
 * A column whose values the server may give out with fewer digits than it stores, so that several stored values look the same in
 * a result set.
 *
 * 설계: 내준 값으로는 저장된 행을 가리킬 수 없다. 열은 그런지와 저장된 값을 읽는 글만 알려 주고, 행을 찾는 일은 한 곳
 * ({@link com.seizia.chromite.model.data.resultset.StoredRowKey})에서 한다.
 *
 * 변경 이력:
 * - 2026-12-28 만듦 (작업 931, docs/chromite/swing-grid-editing.md "FLOAT 키로 찾는 행")
 */
public interface DBSAttributeRounded {

    boolean isRoundedInResults();

    /**
     * The condition, without the column, that every stored value meets which the server may give out as this one. Others may
     * meet it too.
     */
    @NotNull
    String getRoundedCondition(@NotNull Number value);

    /**
     * An expression with the stored value in all its digits.
     */
    @NotNull
    String getStoredValueExpression(@NotNull String columnName);
}
