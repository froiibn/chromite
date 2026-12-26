/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026 Chromite contributors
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
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.utils.GeneralUtils;

/**
 * Connect job.
 * Always returns OK status.
 * To get real status use getConectStatus.
 *
 * 변경 이력:
 * - 2026-11-07 작업 이름("Connect to 'X'")을 ModelMessages로 옮김. 진행 대화상자에 보인다
 *   (docs/chromite/swing-l10n.md "남은 한국어 문구 정리")
 * - 2026-11-08 사용자가 취소해 생긴 연결 실패는 오류가 아니라 취소 상태로 둠: 쿼리 창의 중지가 "연결하지 못했습니다" 오류 창을 띄웠다
 *   (docs/chromite/swing-followup-fixes.md "작은 화면 수정")
 * - 2026-12-26 취소된 뒤의 끊기는 이 작업이 연 연결에만: 연결이 진행 중인 다른 연결의 결과를 받을 수 있게 되어, 기다리던 작업의 취소가 남의
 *   연결을 끊지 않게 함(결함 726, docs/chromite/connection-lifecycle.md "함께 온 연결 요청")
 */
public class ConnectJob extends AbstractJob {

    private static final Log log = Log.getLog(ConnectJob.class);

    private volatile Thread connectThread;
    protected boolean initialize = true;
    protected boolean reflect = true;
    protected Throwable connectError;
    protected IStatus connectStatus;
    protected final DBPDataSourceContainer container;

    public ConnectJob(@NotNull DBPDataSourceContainer container) {
        super(NLS.bind(ModelMessages.runtime_connect_job_name, container.getName()));
        setUser(true);
        this.container = container;
    }

    public @Nullable IStatus getConnectStatus() {
        return connectStatus;
    }

    public @Nullable Throwable getConnectError() {
        return connectError;
    }

    @NotNull
    @Override
    protected IStatus run(@NotNull DBRProgressMonitor monitor) {
        try {
            if (container.getDriver().getDriverStub() != null) {
                throw new DBException(
                    "Driver " + container.getDriver().getFullName()+ " is not available." +
                    " Please see the connection page for more info.");
            }

            Thread connectionThread = getThread();
            connectThread = connectionThread;
            String oldName = connectionThread == null ? null : connectionThread.getName();
            if (reflect && connectionThread != null) {
                connectionThread.setName(getName());
            }

            try {
                final boolean connected = container.connect(monitor, initialize, reflect);
                connectThread = null;

                if (monitor.isCanceled()) {
                    if (connected && !container.isOpenedByAnother(monitor)) {
                        // Some drivers ignore interruption and complete initialization after cancellation.
                        // Use a fresh monitor so the cleanup itself cannot be canceled.
                        boolean interrupted = Thread.interrupted();
                        try {
                            container.disconnect(new VoidProgressMonitor());
                        } finally {
                            if (interrupted) {
                                Thread.currentThread().interrupt();
                            }
                        }
                    }
                    connectStatus = Status.CANCEL_STATUS;
                } else {
                    connectStatus = connected ? Status.OK_STATUS : Status.CANCEL_STATUS;
                }
            } finally {
                if (oldName != null) {
                    connectionThread.setName(oldName);
                }
                connectThread = null;
            }
        }
        catch (Throwable ex) {
            if (monitor.isCanceled()) {
                // The user canceled: the failure is its consequence ("Connection has been canceled" from the data source,
                // or the driver's interrupted connect), not a connection error to report
                log.debug("Connection canceled", ex);
                connectStatus = Status.CANCEL_STATUS;
            } else {
                connectError = ex;
                connectStatus = GeneralUtils.makeExceptionStatus(ex);
            }
        }

        return Status.OK_STATUS;
    }

    public @NotNull IStatus runSync(@NotNull DBRProgressMonitor monitor) {
        AbstractJob curJob = CURRENT_JOB.get();
        if (curJob != null) {
            curJob.setAttachedJob(this);
        }
        Thread cancelWatcher = null;
        try {
            setThread(Thread.currentThread());
            reflect = false;
            if (curJob == null) {
                // Runnable contexts have no owner job to forward monitor cancellation.
                cancelWatcher = Thread.ofVirtual().name("Connection cancel watcher").start(() -> {
                    try {
                        while (true) {
                            if (monitor.isCanceled() && connectThread != null) {
                                canceling();
                                return;
                            }
                            Thread.sleep(50);
                        }
                    } catch (InterruptedException ignored) {
                    }
                });
            }
            return run(monitor);
        } finally {
            if (cancelWatcher != null) {
                cancelWatcher.interrupt();
            }
            if (curJob != null) {
                curJob.setAttachedJob(null);
            }
        }
    }

    @Override
    public boolean belongsTo(Object family)
    {
        return container == family;
    }

    @Override
    protected void canceling() {
        if (connectThread != null) {
            connectThread.interrupt();
        }
    }

}
