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

import com.seizia.chromite.ext.oracle.model.OracleDataSource;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.admin.ServerAdminProfile;
import com.seizia.chromite.model.admin.locks.DBAServerLockManager;
import com.seizia.chromite.model.admin.oracle.OracleBlockingLock;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPConnectionType;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.net.DBWHandlerConfiguration;
import com.seizia.chromite.model.struct.DBSInstance;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.Locale;

/**
 * One thing the server alerts watch on one connection.
 *
 * 설계: 확인마다 자기 간격, 자기 옵션, 자기 권한이 있다. 세션을 열고 닫는 일, 시간 제한, 실패 뒤 물러나기는 {@link ServerAlertWatch}가 모든 확인에
 * 똑같이 한다. 그래서 다음 확인(세션 한도, 디스크)은 이 클래스 하나를 더 두면 된다. 연결할 때마다 새로 만들어 알린 상태가
 * 다음 연결로 넘어가지 않는다. {@link #run}과 {@link #findMissingRight}은 알림의 작업 스레드에서만 부른다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 816, docs/chromite/server-alerts.md)
 * - 2026-12-27 확인들이 함께 쓰는 것(같은 서버, 자기 세션, RAC, Oracle 권한)을 {@code BlockedSessionsCheck}와 그 읽기에서 옮겨 옴 (작업 816)
 */
abstract class ServerAlertCheck {

    protected final DBPDataSourceContainer container;
    private final String serverKey;

    ServerAlertCheck(@NotNull DBPDataSourceContainer container, @NotNull DBPDataSource dataSource) {
        this.container = container;
        this.serverKey = getServerKey(container, dataSource instanceof OracleDataSource);
    }

    @NotNull
    abstract ServerAlertKind getKind();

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

    /**
     * Whether the other check's connection is to the same server, so that their session numbers mean the same.
     */
    final boolean isSameServer(@NotNull ServerAlertCheck other) {
        return serverKey.equals(other.serverKey);
    }

    /**
     * Two connections with the same key are to the same server, so their session numbers mean the same.
     *
     * @param withDatabase the address alone does not name the server: an Oracle listener serves several databases
     */
    @NotNull
    private static String getServerKey(@NotNull DBPDataSourceContainer container, boolean withDatabase) {
        DBPConnectionConfiguration configuration = container.getConnectionConfiguration();
        boolean forwarded = false;
        for (DBWHandlerConfiguration handler : configuration.getHandlers()) {
            forwarded |= handler.isEnabled();
        }
        if (forwarded || CommonUtils.isEmpty(configuration.getHostName())) {
            return container.getId();
        }
        return String.join("|", container.getDriver().getProviderId(), //$NON-NLS-1$
            configuration.getHostName().toLowerCase(Locale.ROOT),
            CommonUtils.notEmpty(configuration.getHostPort()),
            CommonUtils.notEmpty(configuration.getServerName()),
            withDatabase ? CommonUtils.notEmpty(configuration.getDatabaseName()) : ""); //$NON-NLS-1$
    }

    /**
     * The session of this Chromite with the server's number: of this connection or of another one to the same server.
     */
    @Nullable
    final DBCExecutionContext findOwnSession(@NotNull String sessionId) {
        for (DBPProject project : DBWorkbench.getPlatform().getWorkspace().getProjects()) {
            if (!project.isOpen() || !project.isRegistryLoaded()) {
                continue;
            }
            for (DBPDataSourceContainer other : project.getDataSourceRegistry().getDataSources()) {
                DBPDataSource source = other.isConnected() ? other.getDataSource() : null;
                if (source == null
                    || other != container && !getServerKey(other, source instanceof OracleDataSource).equals(serverKey)) {
                    continue;
                }
                for (DBSInstance instance : source.getAvailableInstances()) {
                    for (DBCExecutionContext context : instance.getAllContexts()) {
                        if (sessionId.equals(context.getServerSessionId())) {
                            return context;
                        }
                    }
                }
            }
        }
        return null;
    }

    /**
     * Whether a session is more than its number: on Oracle RAC the numbers of the instances overlap. Known only after
     * {@link ServerAdminProfile#checkAccess}.
     */
    static boolean isMultiInstance(@NotNull ServerAdminProfile profile) {
        DBAServerLockManager<?, ?> manager = profile.getLockManager();
        // The lock manager shows the instances only on RAC
        return manager != null && OracleBlockingLock.class.equals(manager.getLocksType());
    }

    /**
     * Gives the login all the views the alerts read on Oracle.
     */
    @NotNull
    static String getOracleGrant(@NotNull JDBCSession session) throws SQLException {
        return "GRANT SELECT_CATALOG_ROLE TO \"" + readText(session, "SELECT USER FROM DUAL") + "\";"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    @NotNull
    static String readText(@NotNull JDBCSession session, @NotNull String query) throws SQLException {
        try (JDBCPreparedStatement dbStat = session.prepareStatement(query);
             JDBCResultSet dbResult = dbStat.executeQuery()) {
            String text = dbResult.next() ? dbResult.getString(1) : null;
            return text == null ? "" : text; //$NON-NLS-1$
        }
    }
}
