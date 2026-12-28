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
package com.seizia.chromite.model.sql.exec;

import com.seizia.chromite.model.exec.plan.DBCPlan;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.util.List;

/**
 * Reads the execution plan out of the result set of a statement that the user typed to get one (PostgreSQL
 * {@code EXPLAIN}). A data source provides it as an adapter.
 *
 * 설계: {@link SQLActualPlanProvider}와 따로 둔다. 그 어댑터가 있으면 "실제 실행 계획 포함" 토글이 켜지고 아무 문장이나 계획을 함께 받는데,
 * 여기서는 사용자가 친 문장이 이미 돌려준 결과를 한 번 더 읽을 뿐이다. 세션을 받지 않으므로 서버에 아무것도 보내지 못한다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1130, docs/chromite/swing-sql-editor-plus.md "직접 친 EXPLAIN의 계획")
 */
public interface SQLPlanResultReader {

    /**
     * Whether a result set with these column labels is the plan that {@code query} asks for.
     */
    boolean isPlanResultSet(@NotNull String query, @NotNull List<String> columnLabels);

    /**
     * Reads the plan. Any failure, of whatever kind, means that the result set stays a result set only.
     *
     * @param values the first column of every row, as text
     * @return null when the result holds no plan, or one that can't be read with certainty
     */
    @Nullable
    PlanResult readPlan(@NotNull String query, @NotNull List<String> values) throws DBException;

    /**
     * @param actual whether the plan has the figures of a run (the statement was executed)
     */
    record PlanResult(@NotNull DBCPlan plan, boolean actual) {
    }
}
