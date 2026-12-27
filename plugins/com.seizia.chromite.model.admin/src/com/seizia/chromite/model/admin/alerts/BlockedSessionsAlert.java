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
import com.seizia.chromite.model.exec.DBCExecutionContext;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

/**
 * What the blocked sessions alert tells: the session at the root of the longest or widest blocking chain.
 *
 * 설계: 문장의 글은 넣지 않는다. 다른 사용자의 문장에 비밀번호가 있을 수 있고, 문장은 잠금 탭에서 본다. 경과 시간 대신 시작 시각({@code since})을
 * 넘긴다: 알림이 닫을 때까지 떠 있어도 틀린 글이 되지 않는다.
 *
 * @param blocker        the session's number as the server shows it (Oracle RAC: SID@instance)
 * @param blockerLogin   its login, null when the server does not say
 * @param ownContext     the session of this Chromite that blocks, null for another program's session
 * @param blockedCount   sessions that wait for it, directly or behind another waiting session
 * @param since          when the longest of these waits began
 * @param otherBlockers  further sessions that block others for too long
 * @param closed         to call when the user closed the alert or could not be shown it
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 816, docs/chromite/server-alerts.md)
 */
public record BlockedSessionsAlert(
    @NotNull DBPDataSourceContainer container,
    @NotNull String blocker,
    @Nullable String blockerLogin,
    @Nullable DBCExecutionContext ownContext,
    int blockedCount,
    long since,
    int otherBlockers,
    @NotNull Runnable closed
) {
}
