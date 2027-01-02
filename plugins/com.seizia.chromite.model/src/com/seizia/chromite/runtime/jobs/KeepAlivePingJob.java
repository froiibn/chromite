/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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

import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.jkiss.code.NotNull;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCUnansweredCheckException;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSInstance;
import com.seizia.chromite.runtime.DBServiceServerAlerts;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * KeepAlivePingJob
 *
 * 변경 이력:
 * - 2026-11-07 끊긴 문맥을 찾아도 다시 연결이 열린 트랜잭션을 끝내게 되면 다시 연결하지 않고 알림
 *   ({@link TransactionRecoveryGuard}, docs/chromite/transactions.md "오류 복구와 열린 트랜잭션")
 * - 2026-11-08 끊긴 문맥이 격리 문맥이면 데이터 소스 전체 대신 그 문맥만 다시 엶({@link TransactionRecoveryGuard#reopenLostSession},
 *   docs/chromite/transactions.md "끊긴 세션의 쿼리 창")
 * - 2026-12-27 서버 알림의 세션은 핑하지 않음: 스스로 서버에 묻고 있고, 끊겼을 때 다시 여는 때도 스스로 정한다
 *   (작업 816, docs/chromite/server-alerts.md "알림 세션")
 * - 2027-01-02 답이 없는 문맥은 끊긴 문맥과 따로 다룸({@link UnansweredSessions}). 전에는 살아 있다고 보아 아무것도 하지 않거나, 드라이버가 제한
 *   시간에 닫은 세션을 끊긴 것으로 보았다 (작업 1453, docs/chromite/transactions.md "답이 없는 연결 확인")
 */
class KeepAlivePingJob extends AbstractJob {
    private static final Log log = Log.getLog(KeepAlivePingJob.class);

    private static final Map<String, Integer> failedAttempts = new HashMap<>();

    private final DBPDataSource dataSource;
    private final boolean disconnectOnError;

    KeepAlivePingJob(DBPDataSource dataSource, boolean disconnectOnError) {
        super("Connection ping (" + dataSource.getContainer().getName() + ")");
        setUser(false);
        setSystem(true);
        this.dataSource = dataSource;
        this.disconnectOnError = disconnectOnError;
    }

    @NotNull
    @Override
    protected IStatus run(@NotNull DBRProgressMonitor monitor) {
        Exception deadContextError = null;
        boolean reconnectUnanswered = false;
        UnansweredSessions unanswered = UnansweredSessions.of(dataSource);
        for (final DBSInstance instance : dataSource.getAvailableInstances()) {
            for (final DBCExecutionContext context : instance.getAllContexts()) {
                if (DBServiceServerAlerts.isAlertContext(context)) {
                    continue;
                }
                if (unanswered.isReopening(context)) {
                    reconnectUnanswered |= unanswered.reopen(monitor, context);
                    continue;
                }
                try {
                    context.checkContextAlive(monitor);
                    unanswered.answered(context);
                } catch (DBCUnansweredCheckException e) {
                    reconnectUnanswered |= unanswered.unanswered(monitor, context, e);
                } catch (Exception e) {
                    unanswered.answered(context);
                    log.debug("Context [" + dataSource.getName() + "::" + context.getContextName() + "] check failed: " + e.getMessage());
                    if (TransactionRecoveryGuard.reopenLostSession(monitor, context, e, null)) {
                        // Only this isolated session was lost: it was reopened alone, the others keep theirs
                        continue;
                    }
                    deadContextError = e;
                    break;
                }
            }
        }
        if (deadContextError != null && TransactionRecoveryGuard.holdReconnect(dataSource, deadContextError, null, true)) {
            // Reconnecting would end open transactions without asking: leave the connection as it is, the user was told
            unanswered.roundEnded(monitor, dataSource);
            return Status.OK_STATUS;
        }
        if (deadContextError != null || reconnectUnanswered) {
            // Invalidate whole datasource. Do not log errors (as it can spam tons of logs)
            final List<InvalidateJob.ContextInvalidateResult> results = InvalidateJob.invalidateDataSource(
                monitor,
                dataSource,
                disconnectOnError,
                false,
                new DefaultInvalidationFeedbackHandler()
            );
            synchronized (failedAttempts) {
                String dsId = dataSource.getContainer().getId();
                if (InvalidateJob.anySucceeded(results) || disconnectOnError) {
                    log.debug("Datasource " + dataSource.getName() + " invalidated: " + results);
                    failedAttempts.remove(dsId);
                } else {
                    log.debug("Datasource " + dataSource.getName() + " invalidate failed: " + results);
                    Integer curAttempts = failedAttempts.get(dsId);
                    if (curAttempts == null) {
                        curAttempts = 1;
                    } else {
                        curAttempts++;
                    }
                    failedAttempts.put(dsId, curAttempts);
                }
            }
        }
        unanswered.roundEnded(monitor, dataSource);
        return Status.OK_STATUS;
    }

    public static int getFailedAttemptCount(DBPDataSource dataSource) {
        synchronized (failedAttempts) {
            Integer attempts = failedAttempts.get(dataSource.getContainer().getId());
            return attempts == null ? 0 : attempts;
        }
    }

}