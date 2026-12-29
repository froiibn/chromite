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
package com.seizia.chromite.ui.swing;

import com.seizia.chromite.ui.swing.internal.ConnectionMessages;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.ErrorMessages;
import com.seizia.chromite.ui.swing.internal.NavigatorMessages;
import com.seizia.chromite.ui.swing.internal.ObjectExplorerMessages;
import org.eclipse.core.runtime.IAdaptable;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.jobs.IJobChangeEvent;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.core.runtime.jobs.JobChangeAdapter;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPDataSourceFolder;
import com.seizia.chromite.model.access.DBAUserPasswordManager;
import com.seizia.chromite.model.access.DBAuthUtils;
import com.seizia.chromite.model.access.SessionPasswordChange;
import com.seizia.chromite.model.app.DBPDataSourceRegistry;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.connection.DBPAuthInfo;
import com.seizia.chromite.model.connection.DBPCompanyPolicy;
import com.seizia.chromite.model.connection.DBPWriteHours;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.navigator.DBNDataSource;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.registry.DataSourceDescriptor;
import com.seizia.chromite.runtime.DBServiceConnections;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.jobs.DefaultInvalidationFeedbackHandler;
import com.seizia.chromite.runtime.jobs.DisconnectJob;
import com.seizia.chromite.runtime.jobs.InvalidateJob;
import com.seizia.chromite.utils.DataSourceUtils;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 연결 명령: 새로 만들기, 편집, 읽기 전용 켜고 끄기, 이름 바꾸기, 복제, 삭제, 연결, 연결 끊기, 다시 연결. Object Explorer와 메뉴가 함께 쓴다.
 *
 * 설계: SWT의 명령 처리기({@code DataSourceHandler}, {@code DataSourceDescriptorManager.deleteObject},
 * {@code NavigatorHandlerObjectRename})에서 UI와 무관한 부분을 모델 코드로 그대로 따른다.
 * <ul>
 *     <li>연결: {@link SwingConnectionService}({@code DBServiceConnections})로 연결 Job을 예약한다(탐색기 펼치기와 같은 경로).</li>
 *     <li>연결 끊기: 모델의 {@link DisconnectJob}. 이미 연결·연결 끊기 중인 Job이 있으면 아무것도 하지 않는다
 *     ({@code DataSourceHandler.disconnectDataSource}와 같음). 끊으면 열린 트랜잭션이 롤백되므로 먼저 커밋/롤백/취소를 묻는다
 *     ({@link ExitTransactionCheck#confirmDisconnect}, SWT {@code checkAndCloseActiveTransaction}). 취소하면 끊지 않는다.
 *     다시 연결, 삭제, 연결 편집 뒤 다시 연결도 이 경로를 지난다.</li>
 *     <li>다시 연결: 연결 끊기가 끝난 뒤 연결한다({@code DataSourceHandler.reconnectDataSource}와 같음).</li>
 *     <li>여러 연결 끊기(모두 끊기, 다른 연결 끊기, 서버 그룹 끊기, SWT {@code DataSourceDisconnectAllHandler} 등): 열린 트랜잭션을
 *     한 질문으로 묻고(SWT는 연결마다 물었다) 취소하면 아무것도 끊지 않는다.</li>
 *     <li>무효화·다시 연결({@link #invalidate}, SWT {@code DataSourceInvalidateHandler}): 연결을 끊지 않고 세션만 다시 연다. 다시 여는
 *     연결 모두(같은 터널을 쓰는 연결 포함)의 열린 트랜잭션을 먼저 묻는다. 다시 열지 못한 세션이 있으면 연결 끊김 대화상자
 *     ({@link DatabaseErrorDialogs#showConnectionLost})가 끊기 / 다시 시도를 묻는다.</li>
 *     <li>삭제: 확인 뒤, 연결 중이면 끊고 나서 {@code DBPDataSourceRegistry.removeDataSource}(설정 파일 저장, 비밀 정보 삭제, 이벤트).</li>
 *     <li>이름 바꾸기: {@link DBNDataSource#rename}(이름 저장과 갱신 이벤트).</li>
 *     <li>복제: 레지스트리의 복사({@code DBPDataSourceRegistry#createDataSource(DBPDataSourceContainer)}, 새 ID)에 겹치지 않는 이름을 붙여 저장한다.
 *     SWT({@code DataSourceDescriptorManager}의 {@code copyFrom})보다 연결별 설정 저장소까지 복사한다.</li>
 * </ul>
 * 결과는 모델 이벤트로 Object Explorer와 상태 표시줄에 반영된다. 화면을 직접 고치지 않는다.
 * SWT에서 끊기 전에 하던 열린 편집기 저장 확인은 아직 없다(Swing 편집기는 저장 기능이 없다).
 *
 * 변경 이력:
 * - 2026-11-06 D단계: 최초 작성 (docs/chromite/swing-frontend.md "구현 현황 — D단계")
 * - 2026-11-06 Registered Servers: 새 연결 명령이 만든 연결을 돌려준다(docs/chromite/swing-registered-servers.md)
 * - 2026-11-06 화면 문구를 ConnectionMessages로 옮김(OS 언어를 따름)
 * - 2026-11-07 연결 끊기 오류 대화상자 제목을 모델 Job 이름("Disconnect from '…'") 대신 지역화된 문구로 바꿈 (docs/chromite/swing-frontend.md "오류 문구")
 * - 2026-11-07 {@link #editAutoCommit}: 연결 편집을 Auto-commit 칸에 초점을 두고 엶(쿼리 상태 줄의 커밋 방식 칸) (docs/chromite/swing-frontend.md "자동 커밋 상태")
 * - 2026-11-07 끊기 전 열린 트랜잭션 질문: 끊기·다시 연결·삭제가 수동 커밋의 열린 트랜잭션을 묻지 않고 롤백하던 것을 막음
 *   (docs/chromite/idle-transactions.md "연결 끊기 전 질문")
 * - 2026-11-08 연결 삭제 확인은 삭제 / 취소 단추(취소가 기본) (docs/chromite/swing-frontend.md "실행 확인의 기본 단추")
 * - 2026-11-08 연결 복제 {@link #duplicate} (docs/chromite/swing-explorer-productivity.md "Copy Special과 연결 복제")
 * - 2026-11-08 여러 연결 끊기와 무효화·다시 연결({@link #invalidate}) (docs/chromite/connection-lifecycle.md)
 * - 2026-11-08 {@link #changePassword}: 연결한 사용자의 비밀번호 바꾸기(SWT {@code connection.changeCurrentPassword}, 데이터베이스가
 *   {@code DBAUserPasswordManager}를 줄 때만) (docs/chromite/swing-conn-advanced.md "비밀번호 바꾸기")
 * - 2026-11-25 {@link #invalidate}가 끝나면 다시 연 연결의 쿼리 창들이 DB 선택·상태 줄을 다시 읽음. 다시 연 세션이 원래 DB를 받지 못하면
 *   (그새 지운 DB) 세션의 실제 DB를 가지는데 창은 옛 DB를 보였다(docs/chromite/swing-sql-editor-session-ui.md "다시 연결 뒤의 DB")
 * - 2026-12-15 {@link #toggleReadOnly}: 연결 메뉴에서 읽기 전용 연결을 켜고 끔(SWT {@code DataSourceReadonlyHandler}, 앱 변경 372).
 *   연결 대화상자의 체크 상자와 같은 설정과 같은 저장 뒤 단계(잠금 비밀번호, 연결 중이면 다시 연결 질문). SWT처럼 스스로 다시 열지 않는다
 *   (docs/chromite/swing-sql-exec-safety.md "연결 메뉴의 읽기 전용 켜고 끄기")
 * - 2026-12-15 {@link #connect(DBPDataSourceContainer, DBPAuthInfo)}, {@link #reconnect(DBPDataSourceContainer, DBPAuthInfo)}: 연결
 *   대화상자에서 입력했지만 저장하지 않은 로그인을 그 연결 한 번에 넘김(앱 변경 404, docs/chromite/swing-frontend.md "저장하지 않은 비밀번호로 연결")
 * - 2026-12-26 쓰기 전에 연결 이름을 입력하게 하는 연결 유형이면 암호 변경도 먼저 물음 (작업 721, docs/chromite/production-protection.md)
 * - 2026-12-26 {@link #changePassword}: 연결 유형의 쓰기 허용 시간 밖이면 거절, 새 암호를 묻는 동안 끝났으면 보내기 직전에 거절. 연결하는 중에
 *   서버가 요구하는 암호 변경은 이 길을 지나지 않아 막지 않음 (작업 722,
 *   docs/chromite/production-protection.md "쓰기 허용 시간")
 * - 2026-12-26 읽기 전용 연결 항목은 회사 정책이 아니라 사용자의 값을 바꿈 (작업 738, docs/chromite/company-policy.md)
 * - 2026-12-26 회사가 주는 연결은 지우거나 이름, 읽기 전용을 바꾸지 않음 (작업 740, docs/chromite/company-policy.md "회사가 주는 연결")
 * - 2026-12-27 연결 끊기 질문의 주인이 진행 창이 되지 않게 함: 진행 창이 끝나면 답하기 전에 함께 닫혔다 (작업 843,
 *   docs/chromite/cancel-busy-connection.md "창이 일보다 먼저 닫힘")
 * - 2026-12-29 {@link #changePassword}: 사용자의 세션에서 바꾸는 연결이면 열린 트랜잭션을 먼저 묻고, 바꾼 뒤 바로 커밋 (작업 1309,
 *   docs/chromite/swing-conn-advanced.md "비밀번호 바꾸기")
 */
final class ConnectionCommands {

    private ConnectionCommands() {
    }

    /**
     * @param folder server group of the new connection, or null for the top level
     * @return the new connection, or null if canceled
     */
    @Nullable
    static DBPDataSourceContainer newConnection(@Nullable Component parent, @Nullable DBPDataSourceFolder folder) {
        DBPProject project = DBWorkbench.getPlatform().getWorkspace().getActiveProject();
        if (project == null) {
            DBWorkbench.getPlatformUI().showError(ConnectionMessages.dialog_new_connection, ConnectionMessages.commands_no_project);
            return null;
        }
        return ConnectionDialog.openNew(getWindow(parent), project, folder);
    }

    static void edit(@Nullable Component parent, @NotNull DBPDataSourceContainer dataSource) {
        if (dataSource instanceof DataSourceDescriptor descriptor) {
            ConnectionDialog.openEdit(getWindow(parent), descriptor);
        }
    }

    /**
     * Edit Connection with the Auto-commit field focused: where the commit mode is changed.
     */
    /**
     * The current user's password manager of a connected database, or {@code null} when the database has none or the
     * connection has no user name (ChangeUserPasswordPropertyTester).
     */
    @Nullable
    static DBAUserPasswordManager getPasswordManager(@NotNull DBPDataSourceContainer dataSource) {
        if (!dataSource.isConnected() || CommonUtils.isEmpty(dataSource.getConnectionConfiguration().getUserName())
            || !(dataSource.getDataSource() instanceof IAdaptable adaptable)) {
            return null;
        }
        return adaptable.getAdapter(DBAUserPasswordManager.class);
    }

    /**
     * Changes the password of the connected user in the database (ChangePasswordDialogHandler): the model asks for the
     * new password, runs the database's own statement and then asks whether to save it in the connection. Asks about an open
     * transaction first when the statement runs in the user's session ({@link SessionPasswordChange}).
     */
    static void changePassword(@NotNull DBPDataSourceContainer dataSource) {
        DBAUserPasswordManager manager = getPasswordManager(dataSource);
        if (manager == null || !SwingPlatformUI.confirmWrite(dataSource, SwingPlatformUI.getDialogParent(),
            CommonUtils.notEmpty(dataSource.getActualConnectionConfiguration().getUserName()), ConnectionMessages.commands_change_password,
            ConnectionMessages.commands_change_password)) {
            return;
        }
        DBPDataSource database = dataSource.getDataSource();
        if (database == null) {
            return;
        }
        DBAUserPasswordManager sessionManager = new SessionPasswordChange(database, manager);
        DBAUserPasswordManager checkedManager = (monitor, userName, newPassword, oldPassword) -> {
            String refusal = DBPWriteHours.getRefusal(dataSource);
            if (refusal != null) {
                throw new DBException(refusal);
            }
            sessionManager.changeUserPassword(monitor, userName, newPassword, oldPassword);
        };
        try {
            DBCExecutionContext userSession = SessionPasswordChange.getUserSession(database);
            if (userSession != null
                && ProgressDialog.runTask(ConnectionMessages.commands_change_password,
                    monitor -> SessionPasswordChange.isUserTransactionOpen(userSession))
                && !ExitTransactionCheck.confirmPasswordChange(SwingPlatformUI.getDialogParent(), userSession)) {
                return;
            }
            ProgressDialog.runTask(ConnectionMessages.commands_change_password,
                monitor -> DBAuthUtils.promptAndChangePasswordForCurrentUser(monitor, dataSource, checkedManager));
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(ConnectionMessages.commands_change_password, ConnectionMessages.commands_change_password_error, e);
        }
    }

    static void editAutoCommit(@Nullable Component parent, @NotNull DBPDataSourceContainer dataSource) {
        if (dataSource instanceof DataSourceDescriptor descriptor) {
            ConnectionDialog.openEditAutoCommit(getWindow(parent), descriptor);
        }
    }

    /**
     * "Read-only connection" of the connection menus (SWT {@code DataSourceReadonlyHandler}): turns the setting of the
     * connection dialog's check box on or off and saves it, with the dialog's steps around a save. A locked connection
     * asks for its lock password first. The query window and the other commands read the setting when they run, so it
     * applies to them at once; the open sessions keep the driver's read-only state they were opened with, so a connected
     * connection is asked whether to reconnect (the dialog's question; reconnecting asks about open transactions).
     */
    static void toggleReadOnly(@Nullable Component parent, @NotNull DBPDataSourceContainer dataSource) {
        if (!(dataSource instanceof DataSourceDescriptor descriptor)
            || DBPCompanyPolicy.isPolicyConnection(descriptor)
            || descriptor.isLocked() && !ConnectionDialog.checkLockPassword(getWindow(parent), descriptor)) {
            return;
        }
        boolean readOnly = !descriptor.isOwnConnectionReadOnly();
        descriptor.setConnectionReadOnly(readOnly);
        if (!descriptor.persistConfiguration()) {
            // persistConfiguration has shown the error; the menu shows the saved state again
            descriptor.setConnectionReadOnly(!readOnly);
            return;
        }
        if (descriptor.isConnected() && DBWorkbench.getPlatformUI().confirmAction(ConnectionMessages.dialog_changed_title,
            NLS.bind(ConnectionMessages.dialog_changed_reconnect, descriptor.getName()))) {
            reconnect(descriptor);
        }
    }

    static void connect(@NotNull DBPDataSourceContainer dataSource) {
        if (dataSource.isConnected()) {
            return;
        }
        DBServiceConnections service = DBWorkbench.getService(DBServiceConnections.class);
        if (service != null) {
            try {
                // Schedules a connect job; its errors are shown by the service
                service.initConnection(null, dataSource, null);
            } catch (DBException e) {
                DBWorkbench.getPlatformUI().showError(ConnectionMessages.commands_connect_title,
                    NLS.bind(ConnectionMessages.commands_connect_error, dataSource.getName()), e);
            }
        }
    }

    /**
     * Connects with the login the user typed in the connection dialog but chose not to save: it goes to this connect
     * only ({@code DataSourceDescriptor.setConnectCredentials}), which uses it instead of asking. The connect drops it
     * when it ends; the job's end drops it too, for the cases where no connect ran (already connecting or connected).
     *
     * @param typedCredentials null to connect as {@link #connect(DBPDataSourceContainer)} does
     */
    static void connect(@NotNull DBPDataSourceContainer dataSource, @Nullable DBPAuthInfo typedCredentials) {
        if (typedCredentials == null || !(dataSource instanceof DataSourceDescriptor descriptor)) {
            connect(dataSource);
            return;
        }
        DBServiceConnections service = DBWorkbench.getService(DBServiceConnections.class);
        if (dataSource.isConnected() || service == null) {
            return;
        }
        descriptor.setConnectCredentials(typedCredentials);
        try {
            service.initConnection(null, dataSource, status -> {
                descriptor.setConnectCredentials(null);
                // The service shows the errors only when nobody listens
                SwingConnectionService.showConnectError(dataSource, status);
            });
        } catch (DBException e) {
            descriptor.setConnectCredentials(null);
            DBWorkbench.getPlatformUI().showError(ConnectionMessages.commands_connect_title,
                NLS.bind(ConnectionMessages.commands_connect_error, dataSource.getName()), e);
        }
    }

    /**
     * @return false when the user canceled because of an open transaction (the connection stays)
     */
    static boolean disconnect(@NotNull DBPDataSourceContainer dataSource) {
        return disconnect(dataSource, null);
    }

    static void reconnect(@NotNull DBPDataSourceContainer dataSource) {
        reconnect(dataSource, null);
    }

    /**
     * @param typedCredentials the login typed but not saved in the connection dialog, for the connect after the
     *                         disconnect only ({@link #connect(DBPDataSourceContainer, DBPAuthInfo)}); kept by nothing
     *                         else, so it is gone when the user cancels the disconnect
     */
    static void reconnect(@NotNull DBPDataSourceContainer dataSource, @Nullable DBPAuthInfo typedCredentials) {
        if (dataSource.isConnected()) {
            disconnect(dataSource, () -> connect(dataSource, typedCredentials));
        } else {
            connect(dataSource, typedCredentials);
        }
    }

    /**
     * Disconnects several connections (Disconnect All, Disconnect Others, a server group's Disconnect) after one
     * question about all their open transactions.
     *
     * @return false when the user canceled because of an open transaction (nothing is disconnected)
     */
    static boolean disconnect(@Nullable Component parent, @NotNull Collection<? extends DBPDataSourceContainer> dataSources) {
        List<DBPDataSourceContainer> connected = new ArrayList<>();
        for (DBPDataSourceContainer dataSource : dataSources) {
            // Already connecting or disconnecting ones are left alone, as for one connection
            if (dataSource.isConnected() && ArrayUtils.isEmpty(Job.getJobManager().find(dataSource))) {
                connected.add(dataSource);
            }
        }
        if (connected.isEmpty()) {
            return true;
        }
        // Closing the sessions rolls back their open transactions: ask first, once for all (user rule "transaction safety")
        if (!ExitTransactionCheck.confirmDisconnect(getWindow(parent), connected)) {
            return false;
        }
        for (DBPDataSourceContainer dataSource : connected) {
            scheduleDisconnect(dataSource, null);
        }
        return true;
    }

    /**
     * Invalidate/Reconnect (SWT {@code DataSourceInvalidateHandler}): reopens the sessions of the connection, and of the
     * connections that share its network tunnel, keeping the connection and its query windows. Asks about their open
     * transactions first, because reopening closes the old JDBC connections. When some session cannot be reopened, the
     * connection lost dialog offers Disconnect or Retry.
     */
    static void invalidate(@Nullable Component parent, @NotNull DBPDataSourceContainer container) {
        DBPDataSource dataSource = container.getDataSource();
        if (!container.isConnected() || dataSource == null) {
            connect(container);
            return;
        }
        if (!ArrayUtils.isEmpty(Job.getJobManager().find(container))) {
            // Already connecting, disconnecting or invalidating
            return;
        }
        Set<DBPDataSourceContainer> containers = new LinkedHashSet<>();
        InvalidateJob.collectDependentDataSources(dataSource, containers);
        if (!ExitTransactionCheck.confirmReconnect(getWindow(parent), containers)) {
            return;
        }
        InvalidateJob invalidateJob = new InvalidateJob(dataSource);
        invalidateJob.setFeedbackHandler(new DefaultInvalidationFeedbackHandler() {
            @Override
            public void onInvalidateFailure(@NotNull DBPDataSourceContainer failed, @NotNull Collection<InvalidateJob.ContextInvalidateResult> results) {
                // The connection lost dialog below tells it
            }
        });
        invalidateJob.addJobChangeListener(new JobChangeAdapter() {
            @Override
            public void done(IJobChangeEvent event) {
                // A reopened session that could not get its database or schema back (dropped since) holds the one the
                // server gave it: the query windows read their pickers and status lines again
                SwingUtilities.invokeLater(() -> {
                    for (Window window : Window.getWindows()) {
                        if (window instanceof ObjectExplorerPanel.QueryWindows queryWindows) {
                            containers.forEach(queryWindows::connectionDefaultsChanged);
                        }
                    }
                });
                Throwable error = null;
                for (InvalidateJob.ContextInvalidateResult result : invalidateJob.getInvalidateResults()) {
                    if (result.isError()) {
                        error = result.getException();
                    }
                }
                if (error != null) {
                    Throwable shown = error;
                    SwingUtilities.invokeLater(() -> DatabaseErrorDialogs.showConnectionLost(container, null, shown, true));
                }
            }
        });
        invalidateJob.schedule();
    }

    /**
     * Asks for confirmation, disconnects the connection if needed and removes it from its project.
     */
    static void delete(@Nullable Component parent, @NotNull DBPDataSourceContainer dataSource) {
        if (DBPCompanyPolicy.isPolicyConnection(dataSource)) {
            // The Delete key reaches here although the menu item is off
            return;
        }
        if (!SwingPlatformUI.confirmChange(
            getWindow(parent),
            NLS.bind(ConnectionMessages.commands_delete_confirm, dataSource.getName()),
            ConnectionMessages.commands_delete_title,
            NavigatorMessages.navigator_delete_button,
            JOptionPane.WARNING_MESSAGE)) {
            return;
        }
        Runnable remover = () -> dataSource.getRegistry().removeDataSource(dataSource);
        if (dataSource.isConnected()) {
            disconnect(dataSource, remover);
        } else {
            remover.run();
        }
    }

    /**
     * Duplicate Connection: a new connection with the same settings (driver, connection details and saved credentials,
     * network handlers, filters, connection-specific settings, server group) and a new unique name, saved in the same project.
     *
     * @return the new connection, or null if it could not be saved
     */
    @Nullable
    static DBPDataSourceContainer duplicate(@Nullable Component parent, @NotNull DBPDataSourceContainer source) {
        DBPDataSourceRegistry registry = source.getRegistry();
        try {
            // The registry's copy (new id) keeps more than SWT's copyFrom: the connection's own settings store too
            DBPDataSourceContainer copy = registry.createDataSource(source);
            copy.setName(DataSourceUtils.generateUniqueDataSourceName(registry, source.getName(), 1));
            registry.addDataSource(copy);
            return copy;
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(ConnectionMessages.dialog_new_connection,
                NLS.bind(ObjectExplorerMessages.oe_duplicate_error, source.getName()), e);
            return null;
        }
    }

    static void rename(@Nullable Component parent, @NotNull DBNDataSource node) {
        DBPDataSourceContainer dataSource = node.getDataSourceContainer();
        if (DBPCompanyPolicy.isPolicyConnection(dataSource)) {
            // The F2 key reaches here although the menu item is off
            return;
        }
        Object input = JOptionPane.showInputDialog(
            getWindow(parent),
            ConnectionMessages.commands_rename_prompt,
            ConnectionMessages.commands_rename_title,
            JOptionPane.PLAIN_MESSAGE,
            null,
            null,
            dataSource.getName());
        String newName = input == null ? null : input.toString().trim();
        if (newName == null || newName.isEmpty() || newName.equals(dataSource.getName())) {
            return;
        }
        try {
            // Only changes and saves the connection configuration: no database access
            node.rename(new VoidProgressMonitor(), newName);
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(ConnectionMessages.commands_rename_title,
                NLS.bind(ConnectionMessages.commands_rename_error, dataSource.getName()), e);
        }
    }

    /**
     * @param onFinish runs after the disconnect job (in the job's thread); without it errors are shown
     * @return false when the user canceled because of an open transaction (nothing is done, onFinish does not run)
     */
    private static boolean disconnect(@NotNull DBPDataSourceContainer dataSource, @Nullable Runnable onFinish) {
        if (!dataSource.isConnected()) {
            if (onFinish != null) {
                onFinish.run();
            }
            return true;
        }
        if (!ArrayUtils.isEmpty(Job.getJobManager().find(dataSource))) {
            // Already connecting or disconnecting
            return true;
        }
        // Closing the sessions rolls back their open transactions: ask first (user rule "transaction safety")
        if (!ExitTransactionCheck.confirmDisconnect(ProgressDialog.getOwnerWindow(), dataSource)) {
            return false;
        }
        scheduleDisconnect(dataSource, onFinish);
        return true;
    }

    /**
     * Schedules the disconnect job; the caller asked about the open transactions.
     *
     * @param onFinish runs after the job (in the job's thread); without it errors are shown
     */
    private static void scheduleDisconnect(@NotNull DBPDataSourceContainer dataSource, @Nullable Runnable onFinish) {
        DisconnectJob disconnectJob = new DisconnectJob(dataSource);
        disconnectJob.addJobChangeListener(new JobChangeAdapter() {
            @Override
            public void done(IJobChangeEvent event) {
                IStatus result = disconnectJob.getConnectStatus();
                if (onFinish != null) {
                    onFinish.run();
                } else if (result != null && !result.isOK()) {
                    // Localized title instead of the model job name ("Disconnect from '...'")
                    DBWorkbench.getPlatformUI().showError(CoreMessages.explorer_disconnect,
                        NLS.bind(ErrorMessages.error_disconnect, dataSource.getName()), result);
                }
            }
        });
        disconnectJob.schedule();
    }

    @Nullable
    private static Window getWindow(@Nullable Component component) {
        return component == null ? null : component instanceof Window window ? window : SwingUtilities.getWindowAncestor(component);
    }
}
