/*
 * Chromite - Database Workbench
 * Copyright (C) 2027 Chromite contributors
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
package com.seizia.chromite.runtime.jobs;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCUnansweredCheckException;
import com.seizia.chromite.model.qm.QMTransactionState;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSInstance;
import com.seizia.chromite.runtime.DBServiceServerAlerts;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.ui.UIServiceIdleTransactions;
import org.jkiss.code.NotNull;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * The sessions of each connection whose keep-alive check the server has not answered, and what is done about them.
 *
 * 설계: 답이 없다고 세션이 끊긴 것은 아니다. 네트워크가 돌아오면 임시 테이블도 열린 트랜잭션도 그대로 있다. 그래서 사용자나 Agent가 쓰는 세션은 답이 없다는
 * 것만으로 바꾸지 않고 한 번 알린 뒤 다시 연결을 사용자에게 맡긴다. 앱의 메타데이터 읽기만 한 세션은 잃을 것이 없고, 멈춘 채로 두면 탐색기가 멈추므로 같은 확인이
 * 두 번째 차례에도 답을 받지 못하면 그 세션만 새로 연다. 혼자 열 수 없으면(함께 쓰는 터널이 멈춤) 전체를 다시 연결하는데, 사용자나 Agent가 쓰는 세션이 하나라도 있으면
 * 하지 않는다.
 *
 * 변경 이력:
 * - 2027-01-02 최초 작성 (작업 1453, docs/chromite/transactions.md "답이 없는 연결 확인")
 */
final class UnansweredSessions {

    private static final Log log = Log.getLog(UnansweredSessions.class);

    // Weak, so that a new connection starts a new incident
    private static final Map<DBPDataSource, UnansweredSessions> incidents = new WeakHashMap<>();

    /**
     * @param checkStart the check that waits, {@link DBCUnansweredCheckException#getCheckStart}
     * @param reopening  the session was closed here and no new one could be opened
     */
    private record Unanswered(long checkStart, boolean reopening) {
    }

    private final Map<DBCExecutionContext, Unanswered> sessions = new LinkedHashMap<>();
    private boolean told;

    private UnansweredSessions() {
    }

    /**
     * Of the connection's keep-alive, which runs one round at a time.
     */
    @NotNull
    static UnansweredSessions of(@NotNull DBPDataSource dataSource) {
        synchronized (incidents) {
            return incidents.computeIfAbsent(dataSource, key -> new UnansweredSessions());
        }
    }

    /**
     * Whether an earlier round closed the session to replace it and found no connection for the new one. It is not lost:
     * {@link #reopen} tries again.
     */
    boolean isReopening(@NotNull DBCExecutionContext context) {
        Unanswered unanswered = sessions.get(context);
        return unanswered != null && unanswered.reopening() && !context.isConnected();
    }

    void answered(@NotNull DBCExecutionContext context) {
        sessions.remove(context);
    }

    /**
     * The check of the session was not answered in this round.
     *
     * @return true when the whole connection has to be reconnected, which takes nothing from the user or the Agent
     */
    boolean unanswered(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context, @NotNull DBCUnansweredCheckException error) {
        Unanswered previous = sessions.put(context, new Unanswered(error.getCheckStart(), false));
        boolean again = previous != null && previous.checkStart() == error.getCheckStart();
        log.debug("Session " + getName(context) + " has not answered" + (again ? " for another round" : ""));
        return again && reopen(monitor, context);
    }

    /**
     * Replaces the session if it has only the app's own reads, and touches no other.
     *
     * @return as {@link #unanswered}
     */
    boolean reopen(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context) {
        DBSInstance instance = context.getOwnerInstance();
        Object lock = instance.getExclusiveLock().acquireExclusiveLock();
        try {
            if (!isOwnReadsOnly(monitor, context)) {
                return false;
            }
            context.invalidateContext(monitor);
            sessions.remove(context);
            log.info("Session " + getName(context) + " did not answer and was replaced alone");
            return false;
        } catch (Exception e) {
            log.debug("Session " + getName(context) + " could not be replaced alone: " + e.getMessage());
            sessions.put(context, new Unanswered(0, true));
        } finally {
            instance.getExclusiveLock().releaseExclusiveLock(lock);
        }
        return !isAnyInUse(monitor, context.getDataSource());
    }

    /**
     * The round is over: tells the user once about the sessions that do not answer and stay as they are, and takes the notice
     * back when there are none any more.
     */
    void roundEnded(@NotNull DBRProgressMonitor monitor, @NotNull DBPDataSource dataSource) {
        for (Iterator<DBCExecutionContext> iterator = sessions.keySet().iterator(); iterator.hasNext(); ) {
            DBCExecutionContext context = iterator.next();
            if (!List.of(context.getOwnerInstance().getAllContexts()).contains(context)) {
                // Closed meanwhile
                iterator.remove();
            }
        }
        List<DBCExecutionContext> waiting = sessions.entrySet().stream()
            .filter(entry -> entry.getValue().reopening() ? !entry.getKey().isConnected() : !isOwnReadsOnly(monitor, entry.getKey()))
            .map(Map.Entry::getKey)
            .toList();
        if (told == !waiting.isEmpty()) {
            return;
        }
        told = !waiting.isEmpty();
        UIServiceIdleTransactions ui = DBWorkbench.findService(UIServiceIdleTransactions.class);
        if (ui != null) {
            ui.showUnansweredSessions(dataSource, waiting);
        }
    }

    /**
     * Whether a new session in place of this one takes nothing from the user or the Agent: it is the metadata session, or the
     * main session before anything but metadata reads ran in it, and it has no open transaction.
     */
    private static boolean isOwnReadsOnly(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context) {
        QMTransactionState transaction = QMUtils.getTransactionState(context);
        if (transaction.isOpen() || transaction.isExecuting()) {
            return false;
        }
        DBSInstance instance = context.getOwnerInstance();
        DBCExecutionContext main = instance.getDefaultContext(monitor, false);
        return context == main ? context.isMetadataReadsOnly() : context == instance.getDefaultContext(monitor, true);
    }

    /**
     * Whether a session that a whole reconnect would close, of this connection or of one that shares its tunnel, is the user's
     * or the Agent's.
     */
    private static boolean isAnyInUse(@NotNull DBRProgressMonitor monitor, @NotNull DBPDataSource dataSource) {
        Set<DBPDataSourceContainer> containers = new LinkedHashSet<>();
        InvalidateJob.collectDependentDataSources(dataSource, containers);
        List<DBCExecutionContext> contexts = new ArrayList<>();
        for (DBPDataSourceContainer container : containers) {
            DBPDataSource other = container.getDataSource();
            if (other != null) {
                for (DBSInstance instance : other.getAvailableInstances()) {
                    contexts.addAll(List.of(instance.getAllContexts()));
                }
            }
        }
        return contexts.stream().anyMatch(context -> !DBServiceServerAlerts.isAlertContext(context) && !isOwnReadsOnly(monitor, context));
    }

    @NotNull
    private static String getName(@NotNull DBCExecutionContext context) {
        return context.getDataSource().getContainer().getName() + "::" + context.getContextName();
    }
}
