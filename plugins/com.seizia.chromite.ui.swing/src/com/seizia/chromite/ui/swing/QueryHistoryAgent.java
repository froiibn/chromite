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
package com.seizia.chromite.ui.swing;

import com.seizia.chromite.model.ai.agent.AIToolAuditLog;
import com.seizia.chromite.model.ai.agent.AIToolClient;
import org.jkiss.code.NotNull;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * The changes of the Chromite Agent and of MCP clients as entries of the query history.
 *
 * 설계: 에이전트의 호출은 감사 기록({@link AIToolAuditLog})에 이미 있으므로 쿼리 기록에 또 쓰지 않고, 목록과 내보내기가 열 때 읽어 합친다. 감사 기록에 없는
 * 것(행 수, 트랜잭션의 끝, OS 사용자, 컴퓨터)은 비우거나 "알 수 없음"으로 둔다. 보관 기간은 쿼리 기록과 같게 거르고, 기록 지우기 전의 호출은 감사 기록에
 * 남아 있어도 보이지 않는다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 810, docs/chromite/swing-sql-editor-plus.md "쿼리 창 밖의 변경")
 */
final class QueryHistoryAgent {

    private QueryHistoryAgent() {
    }

    /**
     * Newest first. Reads the audit log: not for the UI thread.
     */
    @NotNull
    static List<QueryHistory.Entry> getEntries() {
        long from = Math.max(QueryHistory.getAgentClearedUntil(),
            System.currentTimeMillis() - Duration.ofDays(QueryHistory.getRetentionDays()).toMillis());
        List<QueryHistory.Entry> entries = new ArrayList<>();
        for (AIToolAuditLog.Change change : AIToolAuditLog.getInstance().readChanges()) {
            // The log has the end of the call
            long start = change.time() - change.durationMs();
            if (change.time() <= from) {
                continue;
            }
            entries.add(new QueryHistory.Entry(
                start,
                change.connectionId(),
                change.connectionName(),
                null,
                change.statement(),
                change.durationMs(),
                -1,
                switch (change.outcome()) {
                    case SUCCESS -> QueryHistory.Status.SUCCESS;
                    case CANCELED -> QueryHistory.Status.CANCELED;
                    default -> QueryHistory.Status.ERROR;
                },
                change.error(),
                null,
                null,
                null,
                null,
                change.client() == AIToolClient.MCP ? QueryHistory.Source.MCP : QueryHistory.Source.AGENT,
                null,
                null,
                null,
                null));
        }
        return entries.reversed();
    }
}
