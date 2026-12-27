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

import java.util.Set;

/**
 * Shows what the server alerts found. All methods are called from background threads and must not block.
 *
 * 설계: 확인과 "언제 다시 알리는가"는 모델({@link ServerAlertWatch}, {@link ServerAlertCheck})이 정하고, 보이는 글과 알림 창은 UI 번들이
 * 이 서비스로 한다(AGENTS-Architecture.md 모델/UI 분리, {@code UIServiceIdleTransactions}와 같은 방식). 서비스가 없으면(헤드리스) 알릴 곳이
 * 없으므로 확인도 하지 않는다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 816, docs/chromite/server-alerts.md)
 * - 2026-12-27 오래 열린 트랜잭션. 권한과 실패의 알림이 어느 알림의 것인지 받음 (작업 816)
 * - 2026-12-27 세션 한도 (작업 816)
 * - 2026-12-28 디스크 공간 (작업 816)
 */
public interface UIServiceServerAlerts {

    /**
     * Shows the alert until the user closes it, in place of the one of the same connection.
     */
    void showBlockedSessions(@NotNull BlockedSessionsAlert alert);

    /**
     * Closes the connection's alert, if it is still shown.
     *
     * @param over the blocking is over (told briefly in place of a shown alert), not merely no longer watched
     */
    void closeBlockedSessions(@NotNull DBPDataSourceContainer container, boolean over);

    /**
     * Shows the alert until the user closes it, in place of the one of the same connection.
     */
    void showLongTransaction(@NotNull LongTransactionAlert alert);

    /**
     * Closes the connection's alert, if it is still shown: the transactions have ended or are no longer watched.
     */
    void closeLongTransaction(@NotNull DBPDataSourceContainer container);

    /**
     * Shows the alert until the user closes it, in place of the one of the same connection.
     */
    void showSessionLimit(@NotNull SessionLimitAlert alert);

    /**
     * Closes the connection's alert, if it is still shown: there is room again, or it is no longer watched.
     */
    void closeSessionLimit(@NotNull DBPDataSourceContainer container);

    /**
     * Shows the alert until the user closes it, in place of the one of the same connection.
     */
    void showDiskSpace(@NotNull DiskSpaceAlert alert);

    /**
     * Closes the connection's alert, if it is still shown: there is space again, or it is no longer watched.
     */
    void closeDiskSpace(@NotNull DBPDataSourceContainer container);

    /**
     * The login may not read what these alerts need: they are not checked until the next connect.
     *
     * @param grant the statements a DBA can run to allow it
     */
    void showMissingRight(@NotNull DBPDataSourceContainer container, @NotNull Set<ServerAlertKind> kinds, @NotNull String grant);

    /**
     * The alert session was lost or could not be opened: not checked until the connection opens another session.
     *
     * @param error null when another part of Chromite closed the session (a reconnect that failed)
     */
    void showPaused(@NotNull DBPDataSourceContainer container, @Nullable Throwable error);

    /**
     * Several checks in a row failed, or one has had no answer for a long time; Chromite goes on trying, less and less often.
     *
     * @param kind  what is not checked
     * @param error null when the server did not answer in time
     */
    void showFailing(@NotNull DBPDataSourceContainer container, @NotNull ServerAlertKind kind, @Nullable Throwable error);

    /**
     * Closes the notice of {@link #showPaused} or {@link #showFailing}: the checks work again or are no longer wanted.
     */
    void closeProblem(@NotNull DBPDataSourceContainer container);
}
