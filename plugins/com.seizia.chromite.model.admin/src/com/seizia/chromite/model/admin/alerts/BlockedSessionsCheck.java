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
import com.seizia.chromite.model.admin.BlockingSessionLock;
import com.seizia.chromite.model.admin.ServerAdminProfile;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPConnectionType;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.net.DBWHandlerConfiguration;
import com.seizia.chromite.model.struct.DBSInstance;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tells when sessions of the server wait for another session's lock longer than the connection type allows.
 *
 * 설계(언제 알리는가):
 * <ul>
 *     <li>연결 하나에 알림 창 하나이고, 여러 세션이 막고 있으면 가장 많이 막는 세션을 말하고 나머지는 수로 적는다.</li>
 *     <li>새로 막는 세션이 나타났을 때 알린다. 앞 확인의 사슬에 있던 세션이 맨 앞이 된 것은(막던 세션이 풀리고 기다리던 세션이 이어서 막음) 같은
 *     일이라 다시 알리지 않고, 떠 있는 알림의 글만 바꾼다.</li>
 *     <li>떠 있는 동안 기다리는 세션이 두 배로 늘면 그 글도 바꾼다. 처음의 작은 수가 남으면 문제를 작게 보게 된다.</li>
 *     <li>사용자가 닫은 알림은 문제가 그대로면 {@value #REPEAT_MILLIS}밀리초 뒤에 다시 알린다. 떠 있는 동안은 다시 알리지 않는다.</li>
 *     <li>두 번 이어서 막힌 세션이 없으면 끝난 것으로 본다. 한 번은 확인과 확인 사이의 우연일 수 있다.</li>
 *     <li>같은 서버의 연결이 둘이면 한쪽만 알린다({@link #isToldByOther}). 서버는 연결 설정의 주소로 견준다. 터널을 거친 연결의 주소는 서버를
 *     가리키지 않으므로 견주지 않는다.</li>
 *     <li>막는 세션이 이 Chromite의 것이면 그 세션을 함께 넘긴다: 사용자가 바로 풀 수 있는 유일한 경우다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 816, docs/chromite/server-alerts.md)
 */
final class BlockedSessionsCheck extends ServerAlertCheck {

    private static final long INTERVAL_MILLIS = 15_000;
    private static final long REPEAT_MILLIS = 600_000;
    private static final int CLEAN_CHECKS_TO_END = 2;

    // The checks that told about something, to not tell the same twice
    private static final Set<BlockedSessionsCheck> TELLING = ConcurrentHashMap.newKeySet();

    private final DBPDataSourceContainer container;
    private final BlockedSessionsReader reader;
    private final String serverKey;

    // Guarded by this. The sessions of the chains at the last check, blocking and waiting; empty when nothing was told
    private volatile Set<Long> chain = Set.of();
    private long shownRoot;
    private int shownWaiting;
    private int cleanChecks;
    // The shown alert, and when the user closed it
    private int alertNumber;
    private long closeTime;

    /**
     * A session that blocks others and waits for nobody, and the sessions behind it.
     */
    private static final class Blocker {
        final BlockingSessionLock root;
        // Sessions that wait for it, directly or behind another one, also those that wait for less than the limit
        int waiting;
        long longestWait;

        Blocker(@NotNull BlockingSessionLock root) {
            this.root = root;
        }
    }

    private BlockedSessionsCheck(
        @NotNull DBPDataSourceContainer container,
        @NotNull DBPDataSource dataSource,
        @NotNull BlockedSessionsReader reader
    ) {
        this.container = container;
        this.reader = reader;
        this.serverKey = getServerKey(container, dataSource instanceof OracleDataSource);
    }

    /**
     * @return null when the alert is not offered for this database
     */
    @Nullable
    static BlockedSessionsCheck create(@NotNull DBPDataSourceContainer container, @NotNull DBPDataSource dataSource) {
        BlockedSessionsReader reader = BlockedSessionsReader.create(dataSource);
        return reader == null ? null : new BlockedSessionsCheck(container, dataSource, reader);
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

    @Override
    boolean isEnabled(@NotNull DBPConnectionType type) {
        return type.isAlertBlockedSessions();
    }

    @Override
    long getIntervalMillis() {
        return INTERVAL_MILLIS;
    }

    @Nullable
    @Override
    String findMissingRight(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile) throws DBException, SQLException {
        return reader.findMissingRight(session, profile);
    }

    @Override
    void run(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile, @NotNull DBPConnectionType type)
        throws DBException, SQLException {
        long limit = type.getBlockedSessionsSeconds() * 1000L;
        Map<Long, Long> waits = new HashMap<>(reader.readWaits(session, profile));
        waits.values().removeIf(wait -> wait < limit);
        if (waits.isEmpty()) {
            nothingBlocked();
            return;
        }
        Map<Long, BlockingSessionLock> sessions = BlockedSessionsReader.readChains(session, profile);
        List<Blocker> blockers = findBlockers(sessions, waits);
        if (!blockers.isEmpty()) {
            // None: the locks were released between the two reads. The next check sees whether that is so
            blocked(blockers, sessions.keySet(), !reader.isMultiInstance(profile));
        }
    }

    /**
     * The blocking sessions, the one with the most waiting sessions first.
     */
    @NotNull
    private static List<Blocker> findBlockers(@NotNull Map<Long, BlockingSessionLock> sessions, @NotNull Map<Long, Long> waits) {
        Map<Long, Blocker> blockers = new LinkedHashMap<>();
        for (BlockingSessionLock waiting : sessions.values()) {
            BlockingSessionLock current = waiting;
            Set<Long> visited = new HashSet<>();
            while (current != null && current.getHoldID() != null && visited.add(current.getId())) {
                current = sessions.get(current.getHoldID());
            }
            // Still a waiting session: the chain is a circle, a deadlock that the server ends itself
            if (current != null && current.getHoldID() == null && !visited.isEmpty()) {
                BlockingSessionLock root = current;
                Blocker blocker = blockers.computeIfAbsent(root.getId(), id -> new Blocker(root));
                blocker.waiting++;
                blocker.longestWait = Math.max(blocker.longestWait, waits.getOrDefault(waiting.getId(), 0L));
            }
        }
        List<Blocker> result = new ArrayList<>(blockers.values());
        // Nobody behind it waits for longer than the limit
        result.removeIf(blocker -> blocker.longestWait == 0);
        result.sort((a, b) -> a.waiting != b.waiting ? b.waiting - a.waiting : Long.compare(b.longestWait, a.longestWait));
        return result;
    }

    private synchronized void blocked(@NotNull List<Blocker> blockers, @NotNull Set<Long> sessions, boolean ownSessions) {
        cleanChecks = 0;
        blockers.removeIf(blocker -> isToldByOther(blocker.root.getId()));
        if (blockers.isEmpty()) {
            return;
        }
        boolean isNew = false;
        boolean shownRemains = false;
        for (Blocker blocker : blockers) {
            isNew |= !chain.contains(blocker.root.getId());
            shownRemains |= blocker.root.getId() == shownRoot;
        }
        chain = Set.copyOf(sessions);
        TELLING.add(this);
        boolean open = closeTime == 0;
        boolean outdated = !shownRemains || blockers.getFirst().waiting >= 2 * shownWaiting;
        if (isNew || open && outdated || !open && System.currentTimeMillis() - closeTime >= REPEAT_MILLIS) {
            show(blockers, ownSessions);
        }
    }

    private void show(@NotNull List<Blocker> blockers, boolean ownSessions) {
        UIServiceServerAlerts ui = DBWorkbench.findService(UIServiceServerAlerts.class);
        if (ui == null) {
            return;
        }
        Blocker first = blockers.getFirst();
        shownRoot = first.root.getId();
        shownWaiting = first.waiting;
        closeTime = 0;
        int number = ++alertNumber;
        ui.showBlockedSessions(new BlockedSessionsAlert(
            container,
            first.root.getTitle(),
            first.root.getWaitUser(),
            ownSessions ? findOwnSession(first.root.getTitle()) : null,
            first.waiting,
            System.currentTimeMillis() - first.longestWait,
            blockers.size() - 1,
            () -> closed(number)));
    }

    private synchronized void closed(int number) {
        if (number == alertNumber && closeTime == 0) {
            closeTime = System.currentTimeMillis();
        }
    }

    private synchronized void nothingBlocked() {
        if (!chain.isEmpty() && ++cleanChecks >= CLEAN_CHECKS_TO_END) {
            end(true);
        }
    }

    @Override
    synchronized void stop() {
        if (!chain.isEmpty()) {
            end(false);
        }
    }

    private void end(boolean over) {
        chain = Set.of();
        cleanChecks = 0;
        closeTime = 0;
        alertNumber++;
        TELLING.remove(this);
        UIServiceServerAlerts ui = DBWorkbench.findService(UIServiceServerAlerts.class);
        if (ui != null) {
            ui.closeBlockedSessions(container, over);
        }
    }

    /**
     * Whether another connection to the same server already told about this blocking session.
     */
    private boolean isToldByOther(long blocker) {
        for (BlockedSessionsCheck other : TELLING) {
            // Without its lock, which the other one may hold while it asks this one: the set is replaced, never changed
            if (other != this && other.serverKey.equals(serverKey) && other.chain.contains(blocker)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The session of this Chromite with the server's number: of this connection or of another one to the same server.
     */
    @Nullable
    private DBCExecutionContext findOwnSession(@NotNull String sessionId) {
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
}
