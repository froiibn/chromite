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
package com.seizia.chromite.model.admin.alerts;

import com.seizia.chromite.model.DBPDataSourceContainer;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

/**
 * What the long transactions alert tells: one session whose transaction has been open for longer than the limit.
 *
 * 설계: {@link BlockedSessionsAlert}처럼 문장의 글은 넣지 않고, 경과 시간 대신 시작 시각({@code since})을 넘긴다.
 *
 * @param session the session as the Processes tab names it; on Oracle RAC with the instance
 * @param since   when the transaction began, by this computer's clock
 * @param others  further transactions over the limit
 * @param closed  to be called when the user closes the notice
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 816, docs/chromite/server-alerts.md)
 */
public record LongTransactionAlert(
    @NotNull DBPDataSourceContainer container,
    @NotNull String session,
    @Nullable String login,
    long since,
    int others,
    @NotNull Runnable closed
) {
}
