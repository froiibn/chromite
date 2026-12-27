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
package com.seizia.chromite.runtime;

import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import org.jkiss.code.NotNull;

/**
 * Watches connected servers for the user (blocked sessions, long-open transactions, the session limit, disk space)
 * as the options of the connection types say.
 *
 * 설계: 서버를 확인하는 때는 이미 도는 3초 점검({@code DataSourceMonitorJob})이 준다. 그 작업은 모델 번들에 있고, 무엇을 어떻게 묻는지는 DB별
 * 잠금 조회가 있는 위 번들({@code com.seizia.chromite.model.admin})에 있다. 모델이 위 번들을 알 수 없으므로 {@link DBServiceUnrecordedSessions}처럼
 * 서비스({@code com.seizia.chromite.service} 확장)로 부른다. 서비스가 없으면 알림도 없다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 816, docs/chromite/server-alerts.md)
 */
public interface DBServiceServerAlerts {

    /**
     * Gives the alerts of a connected data source their turn. Called about every 3 seconds; must not wait for the server.
     */
    void check(@NotNull DBPDataSourceContainer container);

    /**
     * Called after each pass over the connected data sources: forgets the ones that are no longer connected.
     */
    void sweep();

    /**
     * Whether this is the session the alerts read the server with: neither its reads nor its age are the user's work.
     */
    boolean isAlertSession(@NotNull DBCExecutionContext context);

    /**
     * {@link #isAlertSession} of the running service; false without one.
     */
    static boolean isAlertContext(@NotNull DBCExecutionContext context) {
        DBServiceServerAlerts alerts = DBWorkbench.findService(DBServiceServerAlerts.class);
        return alerts != null && alerts.isAlertSession(context);
    }
}
