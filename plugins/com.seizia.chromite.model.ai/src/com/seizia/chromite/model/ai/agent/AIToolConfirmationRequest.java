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
package com.seizia.chromite.model.ai.agent;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPDataSourceContainer;

import java.util.List;
import java.util.Map;

/**
 * What the confirmation UI shows before a CONFIRM tool runs.
 *
 * @param client     who called the tool
 * @param toolId     function ID (e.g. {@code runSql})
 * @param toolName   display name
 * @param access     effective permission class of this call
 * @param changesDatabase whether the call may change the database: not a read, and not one that only writes a file
 * @param connection connection the tool works on, or null
 * @param arguments  call arguments with secrets masked
 * @param preview    the exact SQL/DDL (or a description) the tool will run, or the text change it makes, or null when the tool has no preview
 * @param previewKind what the preview shows
 * @param reason     policy rule that asked for confirmation
 * @param pendingTransactions uncommitted transactions the call would end (ask Commit / Roll back / Cancel), usually empty
 * @param typeConnectionName the user types the connection's name to let the call run
 * @param transactionRisk how the call can end the transaction that is open in the session it runs in, or null
 * @param rowChange  the one UPDATE or DELETE that the call runs, to show its rows and offer an undo script, or null
 * @param otherRule  the other connection whose rule asks, or null
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/ai-agent.md "확인")
 * - 2026-11-08 미리 보기 종류(previewKind): 쿼리 창 글 고치기는 실행할 내용이 아니라 바뀌는 글을 보인다 (docs/chromite/ai-agent.md "편집기 도구")
 * - 2026-12-26 쓰기 전 연결 이름 입력(typeConnectionName) (작업 721, docs/chromite/ai-agent.md "운영 연결")
 * - 2026-12-27 바뀔 행과 되돌리기 스크립트(rowChange) (작업 767, docs/chromite/undo-script.md "Chromite Agent")
 * - 2026-12-28 사용자의 트랜잭션이 취소될 수 있음(작업 1010, docs/chromite/ai-agent.md "공유 세션에서 실패한 문장")
 * - 2026-12-29 트랜잭션이 커밋될 수도 있음(transactionRisk) (작업 1208, docs/chromite/ai-agent.md "열린 트랜잭션을 커밋할 수 있는 호출")
 * - 2026-12-29 둘째 연결의 규칙이 물음(otherRule) (작업 1231,
 *   docs/chromite/ai-agent.md "둘째 연결의 규칙")
 * - 2026-12-29 제목이 읽는 호출을 가름(changesDatabase) (작업 1265,
 *   docs/chromite/ai-agent.md "질문의 제목")
 */
public record AIToolConfirmationRequest(
    @NotNull AIToolClient client,
    @NotNull String toolId,
    @NotNull String toolName,
    @NotNull AIToolAccess access,
    boolean changesDatabase,
    @Nullable DBPDataSourceContainer connection,
    @NotNull Map<String, Object> arguments,
    @Nullable String preview,
    @NotNull AIToolPreviewProvider.Kind previewKind,
    @NotNull String reason,
    @NotNull List<AIPendingTransaction> pendingTransactions,
    boolean typeConnectionName,
    @Nullable AIToolTransactionRisk.Risk transactionRisk,
    @Nullable AIToolRowChange rowChange,
    @Nullable AIToolDecision.Other otherRule
) {
}
