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
package com.seizia.chromite.model.exec.plan;

import org.jkiss.code.NotNull;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Node lists of a plan for the model code that reads every node of it: the plan file writer
 * ({@code AbstractExecutionPlanSerializer}) and the Agent's execution plan tool.
 *
 * 설계: 모델은 {@link DBCPlanNode#getNested()}가 null일 수 있다고만 하고 노드 목록 안의 null은 막지 않는다(PostgreSQL TEXT 계획이 뿌리 null 하나를
 * 돌려준 적이 있다, 결함 644). null은 노드가 없는 것으로 보고 건너뛴다: null 하나가 나머지 계획을 가리지 않게. 노드의 게터가 던지는 런타임
 * 예외는 계획기의 결함이라 읽는 쪽이 고칠 수 없다. 노드를 읽는 쪽은 그 예외를 원인으로 둔 계획의 오류({@link #UNREADABLE_NODE})로 알린다.
 * 그러지 않으면 NPE의 JVM 글("Cannot invoke … because "node" is null")만 저장 오류나 도구 결과에 남는다.
 * 쿼리 창의 계획 보기(ui.swing {@code ExecutionPlanView})도 같은 규칙으로 null을 건너뛴다.
 *
 * 변경 이력:
 * - 2026-12-21 최초 작성: 계획 파일 쓰기와 Agent의 실행 계획 도구가 null 노드에서 NPE로 멈췄다 (결함 646,
 *   docs/chromite/model-fixes.md "계획 파일 쓰기와 Agent 실행 계획의 null 노드")
 */
public final class DBCPlanUtils {

    /**
     * Message of the error of a plan with a node that can't be read; its cause is the node's own error.
     */
    public static final String UNREADABLE_NODE = "The execution plan has a node that can't be read";

    private DBCPlanUtils() {
    }

    /**
     * The root nodes of a plan without nulls.
     */
    @NotNull
    public static List<DBCPlanNode> getRootNodes(@NotNull DBCPlan plan, @NotNull Map<String, Object> options) {
        return withoutNulls(plan.getPlanNodes(options));
    }

    /**
     * The children of a plan node: none when the node has no list, without nulls.
     */
    @NotNull
    public static List<DBCPlanNode> getChildNodes(@NotNull DBCPlanNode node) {
        return withoutNulls(CommonUtils.safeCollection(node.getNested()));
    }

    @NotNull
    private static List<DBCPlanNode> withoutNulls(@NotNull Collection<? extends DBCPlanNode> nodes) {
        List<DBCPlanNode> result = new ArrayList<>(nodes.size());
        for (DBCPlanNode node : nodes) {
            if (node != null) {
                result.add(node);
            }
        }
        return result;
    }
}
