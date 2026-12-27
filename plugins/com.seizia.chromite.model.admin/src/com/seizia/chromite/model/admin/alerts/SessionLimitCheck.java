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

import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.admin.ServerAdminProfile;
import com.seizia.chromite.model.connection.DBPConnectionType;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.SQLException;
import java.util.HashSet;
import java.util.Set;

/**
 * Tells when the sessions of a server come close to the number it takes: past it, nobody can connect.
 *
 * 설계(언제 알리는가):
 * <ul>
 *     <li>비율을 넘을 때 한 번 알린다. 비율보다 {@link #MARGIN_PERCENT}포인트 아래로 내려가야 끝난 것으로 보고, 그때 알림을 닫고 다음에 넘으면 다시
 *     알린다. 비율 언저리에서 오르내리는 서버가 알림을 되풀이하지 않게 하기 위해서다.</li>
 *     <li>이 Chromite의 세션과 알림 세션도 센다. 서버의 자리를 똑같이 쓴다.</li>
 *     <li>같은 서버의 연결이 여럿이면 먼저 확인한 쪽만 알린다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 816, docs/chromite/server-alerts.md)
 */
final class SessionLimitCheck extends ServerAlertCheck {

    private static final long INTERVAL_MILLIS = 60_000;
    private static final int MARGIN_PERCENT = 5;

    // The checks that told and whose server is still close to its limit. Guarded by itself
    private static final Set<SessionLimitCheck> TELLING = new HashSet<>();

    private final SessionLimitReader reader;

    // Guarded by this
    private boolean shown;

    private SessionLimitCheck(
        @NotNull DBPDataSourceContainer container,
        @NotNull DBPDataSource dataSource,
        @NotNull SessionLimitReader reader
    ) {
        super(container, dataSource);
        this.reader = reader;
    }

    /**
     * @return null when the alert is not offered for this database
     */
    @Nullable
    static SessionLimitCheck create(@NotNull DBPDataSourceContainer container, @NotNull DBPDataSource dataSource) {
        SessionLimitReader reader = SessionLimitReader.create(dataSource);
        return reader == null ? null : new SessionLimitCheck(container, dataSource, reader);
    }

    @NotNull
    @Override
    ServerAlertKind getKind() {
        return ServerAlertKind.SESSION_LIMIT;
    }

    @Override
    boolean isEnabled(@NotNull DBPConnectionType type) {
        return type.isAlertSessionLimit();
    }

    @Override
    long getIntervalMillis() {
        return INTERVAL_MILLIS;
    }

    @Nullable
    @Override
    String findMissingRight(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile) throws SQLException {
        return reader.findMissingRight(session);
    }

    @Override
    void run(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile, @NotNull DBPConnectionType type) throws SQLException {
        SessionLimitReader.Usage usage = reader.read(session);
        if (usage != null) {
            update(usage, type.getSessionLimitPercent());
        }
    }

    private synchronized void update(@NotNull SessionLimitReader.Usage usage, int percent) {
        // Two connections to one server can be checked at the same time
        synchronized (TELLING) {
            if (TELLING.contains(this)) {
                if (usage.isAtLeast(percent - MARGIN_PERCENT)) {
                    return;
                }
                TELLING.remove(this);
            } else {
                if (!usage.isAtLeast(percent) || TELLING.stream().anyMatch(other -> other.isSameServer(this))) {
                    return;
                }
                TELLING.add(this);
            }
        }
        if (usage.isAtLeast(percent)) {
            show(usage);
        } else {
            close();
        }
    }

    private void show(@NotNull SessionLimitReader.Usage usage) {
        UIServiceServerAlerts ui = DBWorkbench.findService(UIServiceServerAlerts.class);
        if (ui != null) {
            shown = true;
            ui.showSessionLimit(new SessionLimitAlert(container, usage.used(), usage.limit(), System.currentTimeMillis(), this::closed));
        }
    }

    private synchronized void closed() {
        shown = false;
    }

    private void close() {
        UIServiceServerAlerts ui = DBWorkbench.findService(UIServiceServerAlerts.class);
        if (shown && ui != null) {
            ui.closeSessionLimit(container);
        }
        shown = false;
    }

    @Override
    synchronized void stop() {
        synchronized (TELLING) {
            TELLING.remove(this);
        }
        close();
    }
}
