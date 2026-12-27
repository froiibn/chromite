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

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.runtime.DBServiceServerAlerts;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.code.NotNull;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * The server alerts of all connections: one {@link ServerAlertWatch} for each that has an alert turned on.
 *
 * 설계: 옵션이 꺼진 연결에는 아무것도 만들지 않는다. 점검 작업({@code DataSourceMonitorJob})의 스레드에서 불리므로 서버를 기다리지 않고, 예외도
 * 밖으로 내지 않는다: 예외가 나가면 유휴 트랜잭션 감시까지 멈춘다. 단일 연결(드라이버가 세션을 하나만 허용, SQL Server MFA 인증)과 임베디드
 * DB는 보지 않는다. 알림이 쓸 자기 세션을 열 수 없고, 사용자의 세션으로는 묻지 않는다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 816, docs/chromite/server-alerts.md)
 */
public class ServerAlertsService implements DBServiceServerAlerts {

    private static final Log log = Log.getLog(ServerAlertsService.class);

    // Guarded by itself
    private final Map<DBPDataSourceContainer, ServerAlertWatch> watches = new IdentityHashMap<>();

    @Override
    public void check(@NotNull DBPDataSourceContainer container) {
        try {
            ServerAlertWatch watch;
            synchronized (watches) {
                watch = watches.get(container);
                if (watch == null) {
                    if (!isWatched(container)) {
                        return;
                    }
                    watch = new ServerAlertWatch(container);
                    watches.put(container, watch);
                }
            }
            watch.pass();
        } catch (Throwable e) {
            log.error("Error watching the server of " + container.getName(), e);
        }
    }

    private static boolean isWatched(@NotNull DBPDataSourceContainer container) {
        return ServerAlertWatch.isAnyEnabled(container.getConnectionConfiguration().getConnectionType())
            && DBWorkbench.findService(UIServiceServerAlerts.class) != null;
    }

    @Override
    public void sweep() {
        List<ServerAlertWatch> current;
        synchronized (watches) {
            current = new ArrayList<>(watches.values());
        }
        for (ServerAlertWatch watch : current) {
            try {
                if (watch.isOver()) {
                    synchronized (watches) {
                        watches.remove(watch.getContainer());
                    }
                }
            } catch (Throwable e) {
                log.error("Error ending the alerts of " + watch.getContainer().getName(), e);
            }
        }
    }

    @Override
    public boolean isAlertSession(@NotNull DBCExecutionContext context) {
        synchronized (watches) {
            for (ServerAlertWatch watch : watches.values()) {
                if (watch.isSession(context)) {
                    return true;
                }
            }
        }
        return false;
    }
}
