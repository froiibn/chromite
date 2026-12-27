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

import com.seizia.chromite.model.admin.security.Securable;
import com.seizia.chromite.model.admin.security.SecurityDialect;
import com.seizia.chromite.model.admin.security.SecurityPrincipal;
import com.seizia.chromite.model.admin.security.SecurityStatement;
import com.seizia.chromite.model.exec.CanceledChangesException;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.NavigatorMessages;
import com.seizia.chromite.ui.swing.internal.SecurityMessages;
import com.seizia.chromite.ui.swing.internal.ToolsMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPDataSourcePermission;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.navigator.DBNDatabaseFolder;
import com.seizia.chromite.model.navigator.DBNDatabaseNode;
import com.seizia.chromite.model.navigator.DBNEvent;
import com.seizia.chromite.model.navigator.DBNNode;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.runtime.DBWorkbench;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Object Explorer commands of the security editors: Properties of a login, user or role, New Login/User/Role…, Delete,
 * and Permissions… of a table, view, sequence or routine.
 *
 * 설계: 탐색기({@code ObjectExplorerPanel})에는 메뉴 항목만 두고 판단과 실행은 이 클래스가 한다(다른 기능과 겹치는 파일을 적게 고치기 위해).
 * DB별 차이는 모델 번들의 {@link SecurityDialect}가 맡는다. 변경은 SSMS 속성 창처럼 OK를 누르면 스크립트를 먼저 보여 주고
 * (테이블 디자이너의 저장과 같은 {@link ScriptPreviewDialog}) Execute를 고르면 실행한 뒤, SWT 편집기의 저장처럼 Logins·Roles·Users 폴더를 다시 읽는다
 * ({@code EntityEditor.saveCommandContext}). 폴더 노드의 새로 고침은 폴더의 부모 객체(SQL Server는 데이터 원본 전체)를 다시 읽어 트리 노드가 바뀌므로,
 * 트리가 그 폴더를 보여 주고 있으면 Object Explorer의 새로 고침(F5와 같은 경로, {@link ObjectExplorerPanel#refreshNavigatorNode})에 맡긴다.
 * 모델 이벤트만으로는 SQL Server 로그인 폴더에 새 로그인이 나타나지 않았다(2026-11-06 확인).
 *
 * 변경 이력:
 * - 2026-11-06 최초 작성 (docs/chromite/swing-security.md)
 * - 2026-11-08 삭제 확인(삭제 / 취소)과 스크립트 미리 보기({@link ScriptPreviewDialog#confirmChange})의 기본 단추를 취소로:
 *   Enter 두 번으로 DROP·GRANT가 실행되지 않게 (Object Explorer 삭제와 같음, docs/chromite/swing-security.md)
 * - 2026-11-08 미리 보기에서 Execute를 고른 뒤 그 연결의 열린 트랜잭션을 묻는다({@link ExitTransactionCheck#confirmObjectChange}, 사용자 규칙
 *   "트랜잭션 안전"): 실행은 격리된 연결이지만 GRANT·REVOKE·DROP은 사용자 세션의 열린 트랜잭션이 잡은 잠금을 기다릴 수 있다
 *   (Object Explorer 유지 관리 명령과 같은 흐름, docs/chromite/swing-security.md)
 * - 2026-11-28 "쿼리 창에서 열기"의 창이 실행과 같은 곳(대화상자를 연 개체의 DB/스키마, {@code SecurityDialect.getContext})에서 돈다. 전에는 연결의
 *   기본 DB에서 열려 PostgreSQL에서 다른 데이터베이스 표의 GRANT가 기본 DB의 같은 이름 표에 닿을 수 있었다
 *   (docs/chromite/swing-sql-editor-session-ui.md "개체에서 연 창의 DB")
 * - 2026-12-01 SQL Server 스크립트의 {@code USE}가 대화상자를 연 개체의 DB 밖으로도 가면(로그인의 사용자 매핑 등) 그 창을 {@code openMovingScript},
 *   그 DB로만 가면 {@code openPlacedScript}로 엶({@link #openInQueryWindow}): 주 세션을 함께 쓰는 창이 그 {@code USE}로 공유 세션을 옮기지 않고
 *   자기 세션에서 돈다. 전에는 성공해도 공유 세션이 마지막 {@code USE}의 DB에 남았다(앱 변경 #202,
 *   docs/chromite/swing-sql-editor-session-ui.md "여러 곳으로 옮겨 가는 글: 미리 보기·보안·복원 창")
 * - 2026-12-26 확인 질문에 연결 이름을 입력하는 줄({@link ConnectionNameRow}, 그런 연결 유형에서만) (작업 721, docs/chromite/production-protection.md)
 * - 2026-12-27 일부만 적용하고 취소되면 적용한 문장과 적용하지 않은 문장을 알리고, 창은 열어 둠 (작업 836, docs/chromite/swing-security.md "실행 중 취소")
 * - 2026-12-27 열어 둔 창이 이미 적용한 문장을 다시 보내지 않음({@link #withoutApplied}). 실패하면 앞에 적용된 문장도 알림
 *   (작업 839, docs/chromite/swing-security.md "일부만 적용된 뒤")
 */
final class SecurityCommands {

    private static final Log log = Log.getLog(SecurityCommands.class);

    /**
     * What happened to a script shown with {@link #applyScript}.
     */
    enum ApplyResult {
        /** Executed successfully */
        EXECUTED,
        /** Opened in a query window or canceled: the caller stays open */
        NOT_EXECUTED
    }

    private SecurityCommands() {
    }

    static boolean canOpenProperties(@Nullable DBSObject object) {
        SecurityDialect dialect = SecurityDialect.forObject(object);
        return dialect != null && dialect.isPrincipal(object);
    }

    static boolean canEditPermissions(@Nullable DBSObject object) {
        SecurityDialect dialect = SecurityDialect.forObject(object);
        return dialect != null && dialect.canEditPermissions(object);
    }

    /**
     * What "New …" creates in the selected node, or null if it is not a Logins, Roles or Users folder.
     */
    @Nullable
    static SecurityPrincipal.Kind getNewPrincipalKind(@Nullable DBNNode node) {
        if (!(node instanceof DBNDatabaseFolder folder) || folder.getChildrenClass() == null) {
            return null;
        }
        SecurityDialect dialect = SecurityDialect.forObject(folder.getParentObject());
        return dialect == null ? null : dialect.getNewPrincipalKind(folder.getChildrenClass());
    }

    @NotNull
    static String getNewPrincipalLabel(@Nullable SecurityPrincipal.Kind kind) {
        if (kind == null) {
            return SecurityMessages.security_new_login;
        }
        return switch (kind) {
            case LOGIN -> SecurityMessages.security_new_login;
            case USER -> SecurityMessages.security_new_user;
            case ROLE -> SecurityMessages.security_new_role;
        };
    }

    static void openProperties(@NotNull ObjectExplorerPanel owner, @NotNull DBSObject object, @NotNull ObjectExplorerPanel.QueryWindows queryWindows) {
        SecurityDialect dialect = SecurityDialect.forObject(object);
        if (dialect == null) {
            return;
        }
        SecurityPrincipal principal;
        try {
            principal = ProgressDialog.runTask(NLS.bind(SecurityMessages.security_progress_load, object.getName()),
                monitor -> dialect.loadPrincipal(monitor, object));
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(SecurityMessages.security_properties,
                NLS.bind(SecurityMessages.security_error_load, object.getName()), e);
            return;
        }
        PrincipalPropertiesDialog.show(owner, dialect, principal, queryWindows, null);
    }

    static void newPrincipal(@NotNull ObjectExplorerPanel owner, @NotNull DBNDatabaseFolder folder, @NotNull ObjectExplorerPanel.QueryWindows queryWindows) {
        SecurityPrincipal.Kind kind = getNewPrincipalKind(folder);
        SecurityDialect dialect = SecurityDialect.forObject(folder.getParentObject());
        if (kind == null || dialect == null) {
            return;
        }
        SecurityPrincipal principal;
        try {
            principal = ProgressDialog.runTask(getNewPrincipalLabel(kind), monitor -> dialect.newPrincipal(monitor, kind));
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(getNewPrincipalLabel(kind), null, e);
            return;
        }
        PrincipalPropertiesDialog.show(owner, dialect, principal, queryWindows, folder);
    }

    static void deletePrincipal(@NotNull ObjectExplorerPanel owner, @NotNull DBSObject object, @NotNull ObjectExplorerPanel.QueryWindows queryWindows) {
        SecurityDialect dialect = SecurityDialect.forObject(object);
        if (dialect == null || !dialect.isPrincipal(object)) {
            return;
        }
        Object[] buttons = {NavigatorMessages.navigator_delete_button, CoreMessages.common_cancel};
        // Cancel is the default button, as Object Explorer Delete: Enter must not start a DROP
        if (JOptionPane.showOptionDialog(owner, NLS.bind(SecurityMessages.security_drop_question, object.getName()),
            SecurityMessages.security_drop_title, JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, buttons, buttons[1]) != 0) {
            return;
        }
        SecurityPrincipal principal;
        try {
            principal = ProgressDialog.runTask(NLS.bind(SecurityMessages.security_progress_load, object.getName()),
                monitor -> dialect.loadPrincipal(monitor, object));
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(SecurityMessages.security_drop_title,
                NLS.bind(SecurityMessages.security_error_load, object.getName()), e);
            return;
        }
        applyScript(owner, NLS.bind(SecurityMessages.security_drop_title_object, object.getName()), dialect,
            dialect.generateDropScript(principal), new ArrayList<>(), queryWindows, owner, null, object);
    }

    static void openObjectPermissions(@NotNull ObjectExplorerPanel owner, @NotNull DBSObject object, @NotNull ObjectExplorerPanel.QueryWindows queryWindows) {
        SecurityDialect dialect = SecurityDialect.forObject(object);
        if (dialect == null) {
            return;
        }
        ObjectPermissionsDialog.Model model;
        try {
            model = ProgressDialog.runTask(NLS.bind(SecurityMessages.security_progress_load, object.getName()), monitor -> {
                Securable securable = dialect.toSecurable(monitor, object);
                if (securable == null) {
                    throw new DBException("Permissions are not supported for " + object.getName()); //$NON-NLS-1$
                }
                return new ObjectPermissionsDialog.Model(securable, dialect.loadObjectPermissions(monitor, securable));
            });
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(SecurityMessages.security_permissions,
                NLS.bind(SecurityMessages.security_error_load, object.getName()), e);
            return;
        }
        ObjectPermissionsDialog.show(owner, dialect, model, queryWindows);
    }

    /**
     * Shows the script with Execute; executes it and reads the changed node again.
     *
     * @param script          every statement of the change, as compared with the state the window read
     * @param applied         the statements that stayed from earlier calls of the window: they are not sent again, and the
     *                        ones that stay from this call are added
     * @param explorer        Object Explorer, which reads the changed folder again
     * @param refreshNode     navigator node to read again after executing (the folder of a new principal), or null
     * @param refreshParentOf an object whose parent node (the Logins, Roles or Users folder) is read again after executing, or null
     */
    @NotNull
    static ApplyResult applyScript(
        @NotNull Component owner,
        @NotNull String title,
        @NotNull SecurityDialect dialect,
        @NotNull List<SecurityStatement> script,
        @NotNull List<SecurityStatement> applied,
        @NotNull ObjectExplorerPanel.QueryWindows queryWindows,
        @NotNull ObjectExplorerPanel explorer,
        @Nullable DBNDatabaseNode refreshNode,
        @Nullable DBSObject refreshParentOf
    ) {
        List<SecurityStatement> statements = withoutApplied(owner, title, script, applied);
        if (statements == null) {
            return ApplyResult.NOT_EXECUTED;
        }
        if (statements.isEmpty()) {
            JOptionPane.showMessageDialog(owner, SecurityMessages.security_no_changes, title, JOptionPane.INFORMATION_MESSAGE);
            return ApplyResult.NOT_EXECUTED;
        }
        if (!dialect.getDataSource().getContainer().hasModifyPermission(DBPDataSourcePermission.PERMISSION_EDIT_METADATA)) {
            JOptionPane.showMessageDialog(owner, NLS.bind(SecurityMessages.security_error_metadata_restricted,
                dialect.getDataSource().getContainer().getName()), title, JOptionPane.WARNING_MESSAGE);
            return ApplyResult.NOT_EXECUTED;
        }
        String text = dialect.formatScript(statements);
        // Cancel is the default button: the script may DROP, GRANT or REVOKE
        ScriptPreviewDialog.Result choice = ScriptPreviewDialog.confirmChange(owner, dialect.getDataSource().getContainer(),
            NLS.bind(SecurityMessages.security_script_title, title), ToolsMessages.script_preview_execute_question, text);
        if (choice == ScriptPreviewDialog.Result.OPEN_IN_EDITOR) {
            openInQueryWindow(dialect, statements, text, queryWindows);
            return ApplyResult.NOT_EXECUTED;
        }
        if (choice != ScriptPreviewDialog.Result.EXECUTE
            || !ExitTransactionCheck.confirmObjectChange(owner, dialect.getDataSource().getContainer())) {
            return ApplyResult.NOT_EXECUTED;
        }
        // The node is looked up before executing: a dropped or renamed principal is still in the navigator model then
        DBNDatabaseNode[] node = {refreshNode};
        try {
            ProgressDialog.runTask(SecurityMessages.security_progress_apply, monitor -> {
                if (node[0] == null && refreshParentOf != null) {
                    DBNDatabaseNode objectNode = DBWorkbench.getPlatform().getNavigatorModel().getNodeByObject(monitor, refreshParentOf, false);
                    if (objectNode != null && objectNode.getParentNode() instanceof DBNDatabaseNode parentNode) {
                        node[0] = parentNode;
                    }
                }
                dialect.execute(monitor, statements);
                return null;
            });
            refresh(explorer, node[0]);
            return ApplyResult.EXECUTED;
        } catch (SecurityDialect.ExecutionException e) {
            List<SecurityStatement> stayed = statements.subList(0, e.getAppliedCount());
            DBWorkbench.getPlatformUI().showError(title, stayed.isEmpty()
                ? NLS.bind(SecurityMessages.security_error_apply, e.getStatement().displaySql())
                : NLS.bind(ToolsMessages.script_failed_partial, dialect.formatScript(stayed).strip(), e.getStatement().displaySql()), e);
            applied.addAll(stayed);
        } catch (CanceledChangesException e) {
            ScriptPreviewDialog.showCanceled(owner, title, dialect.formatScript(statements.subList(0, e.getAppliedCount())),
                dialect.formatScript(statements.subList(e.getAppliedCount(), statements.size())));
            applied.addAll(statements.subList(0, e.getAppliedCount()));
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(title, SecurityMessages.security_error_apply_generic, e);
        }
        // Statements before the failing one or the cancel may have been executed (DDL is not transactional everywhere)
        refresh(explorer, node[0]);
        return ApplyResult.NOT_EXECUTED;
    }

    /**
     * The statements still to send. The script is always the way from the state the window read to the edited one: when it
     * begins with the statements that stayed, the rest of it leads on from there. When it does not (the user changed
     * something that is already applied), no statement of it would undo that, so the window has to be opened again.
     *
     * @return null (after telling the user) if the window has to be opened again
     */
    @Nullable
    private static List<SecurityStatement> withoutApplied(
        @NotNull Component owner,
        @NotNull String title,
        @NotNull List<SecurityStatement> script,
        @NotNull List<SecurityStatement> applied
    ) {
        if (script.size() < applied.size() || !script.subList(0, applied.size()).equals(applied)) {
            JOptionPane.showMessageDialog(owner, SecurityMessages.security_error_already_applied, title, JOptionPane.WARNING_MESSAGE);
            return null;
        }
        return script.subList(applied.size(), script.size());
    }

    /**
     * Shows the script that OK would send, without Execute ("Script" button).
     *
     * @param applied the statements that stayed from earlier calls of {@link #applyScript}
     */
    static void showScript(
        @NotNull Component owner,
        @NotNull String title,
        @NotNull SecurityDialect dialect,
        @NotNull List<SecurityStatement> script,
        @NotNull List<SecurityStatement> applied,
        @NotNull ObjectExplorerPanel.QueryWindows queryWindows
    ) {
        List<SecurityStatement> statements = withoutApplied(owner, title, script, applied);
        if (statements == null) {
            return;
        }
        if (statements.isEmpty()) {
            JOptionPane.showMessageDialog(owner, SecurityMessages.security_no_changes, title, JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        String text = dialect.formatScript(statements);
        if (ScriptPreviewDialog.show(owner, NLS.bind(SecurityMessages.security_script_title, title), text, null) == ScriptPreviewDialog.Result.OPEN_IN_EDITOR) {
            openInQueryWindow(dialect, statements, text, queryWindows);
        }
    }

    /**
     * Opens the script in a new query window that runs where the execution runs (the database of the object the dialog was
     * opened for). The statements of a database (SQL Server users, roles and permissions) are shown after a {@code USE}
     * of it, with no switch back ({@link SecurityDialect#formatScript}): when every such database is the object's, the
     * window runs there; when another is too, or the object is in no database (a login's user mappings), the window runs
     * in a session of its own when it shares the main session, which those {@code USE}s would move.
     */
    private static void openInQueryWindow(
        @NotNull SecurityDialect dialect,
        @NotNull List<SecurityStatement> statements,
        @NotNull String script,
        @NotNull ObjectExplorerPanel.QueryWindows queryWindows
    ) {
        DBPDataSourceContainer container = dialect.getDataSource().getContainer();
        DBSObject context = dialect.getContext();
        DBSCatalog catalog = context instanceof DBSCatalog self ? self : DBUtils.getParentOfType(DBSCatalog.class, context);
        boolean switches = false;
        boolean leavesPlace = false;
        for (SecurityStatement statement : statements) {
            if (statement.database() != null) {
                switches = true;
                leavesPlace |= catalog == null || !statement.database().equals(catalog.getName());
            }
        }
        if (leavesPlace) {
            queryWindows.openMovingScript(container, context, script);
        } else if (switches) {
            queryWindows.openPlacedScript(container, context, script);
        } else {
            queryWindows.openScript(container, context, script, 0, false);
        }
    }

    /**
     * Reads the folder again: through Object Explorer when it shows the folder (the same path as F5, which also rebuilds the tree
     * nodes), otherwise only in the navigator model so that the next expansion shows the change.
     */
    private static void refresh(@NotNull ObjectExplorerPanel explorer, @Nullable DBNDatabaseNode node) {
        if (node == null || explorer.refreshNavigatorNode(node)) {
            return;
        }
        try {
            ProgressDialog.runTask(SecurityMessages.security_progress_apply, monitor -> node.refreshNode(monitor, DBNEvent.FORCE_REFRESH));
        } catch (DBException e) {
            log.debug("Refresh of " + node.getNodeDisplayName() + " failed", e); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }
}
