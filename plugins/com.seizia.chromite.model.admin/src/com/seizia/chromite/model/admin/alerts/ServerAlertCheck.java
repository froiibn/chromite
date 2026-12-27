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

import com.seizia.chromite.model.admin.ServerAdminProfile;
import com.seizia.chromite.model.connection.DBPConnectionType;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.sql.SQLException;

/**
 * One thing the server alerts watch on one connection.
 *
 * 설계: 확인마다 자기 간격, 자기 옵션, 자기 권한이 있다. 세션을 열고 닫는 일, 시간 제한, 실패 뒤 물러나기는 {@link ServerAlertWatch}가 모든 확인에
 * 똑같이 한다. 그래서 다음 확인(오래 열린 트랜잭션, 세션 한도, 디스크)은 이 클래스 하나를 더 두면 된다. 연결할 때마다 새로 만들어 알린 상태가
 * 다음 연결로 넘어가지 않는다. {@link #run}과 {@link #findMissingRight}은 알림의 작업 스레드에서만 부른다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 816, docs/chromite/server-alerts.md)
 */
abstract class ServerAlertCheck {

    /**
     * Whether the option of the connection's type is on.
     */
    abstract boolean isEnabled(@NotNull DBPConnectionType type);

    abstract long getIntervalMillis();

    /**
     * Asked once per connection, before the first {@link #run}: a login that may not see others' sessions gets no error from
     * some servers, only fewer rows, and "nothing blocked" would be a wrong answer.
     *
     * @return the statement that gives the login the missing right, or null when nothing is missing
     */
    @Nullable
    abstract String findMissingRight(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile) throws DBException, SQLException;

    /**
     * Reads the server and tells the user what is new.
     */
    abstract void run(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile, @NotNull DBPConnectionType type)
        throws DBException, SQLException;

    /**
     * No longer watched (option off, disconnected, session lost): takes back what is shown and forgets what was told.
     */
    abstract void stop();
}
