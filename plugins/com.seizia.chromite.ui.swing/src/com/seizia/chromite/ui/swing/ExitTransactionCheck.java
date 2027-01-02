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

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.ai.tools.AgentSql;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCServerTransaction;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.qm.QMTransactionState;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.struct.DBSInstance;
import com.seizia.chromite.registry.DataSourceRegistry;
import com.seizia.chromite.runtime.jobs.IdleTransactionMonitor;
import com.seizia.chromite.runtime.jobs.TransactionRecoveryGuard;
import com.seizia.chromite.ui.swing.internal.ConnectionMessages;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.LifecycleMessages;
import com.seizia.chromite.ui.swing.internal.NavigatorMessages;
import com.seizia.chromite.ui.swing.internal.ObjectExplorerMessages;
import com.seizia.chromite.ui.swing.internal.UpdateMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import javax.swing.*;
import java.awt.*;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Before Chromite closes (window close, File &gt; Exit, [Restart now] of an update) and before a connection is
 * disconnected (Disconnect, Disconnect All / Others, a server group's Disconnect, Reconnect, Invalidate/Reconnect, Delete,
 * reconnect after editing it, Disconnect of the connection lost dialog), and before Object Explorer changes database
 * objects (Delete, Rename): asks what to do with the transactions that are not committed — Commit / Roll back / Cancel.
 * Nothing is committed or rolled back silently.
 *
 * 설계: 사용자 규칙 "트랜잭션 안전"(2026-11-07): 세션을 닫는 기능은 커밋하지 않은 트랜잭션을 먼저 찾아 커밋/롤백/취소를 묻는다.
 * 끝낼 때 플랫폼이 모든 연결을 닫으므로 그 전에 묻는다. SWT의 {@code ApplicationWorkbenchAdvisor.closeActiveTransactions}와
 * {@code DataSourceHandler.checkAndCloseActiveTransaction}(com.seizia.chromite.ui.editors.connection, #68에서 삭제)을 옮겼다.
 * <ul>
 *     <li>찾기: 열린 모든 연결의 모든 실행 문맥에 {@link QMTransactionState#isOpen()}(상태 줄·유휴 감시와 같은 규칙: DB가 무언가를
 *     쥐었다고 답했거나 명시적으로 시작한 트랜잭션, 자동 커밋 모드 포함. DB에 확인할 수 없는 것도 물으며 목록에 그렇게 적는다).
 *     AI 도우미·MCP 도구의 격리 문맥은 JDBC 연결을 직접 써서 쿼리 관리자에 기록이 없으므로 {@link AgentSql#hasPendingTransaction}으로
 *     따로 찾고, 같은 답으로 {@link AgentSql#endTransaction}이 끝낸다(도구의 커밋·롤백과 같은 경로).</li>
 *     <li>묻기: SWT는 문맥마다 물었지만 끝낼 때는 목록을 한 번에 보이고 답 하나를 모두에 적용한다(편집기 저장 질문과 같은 방식).
 *     취소하면 앱이 닫히지 않는다.</li>
 *     <li>끝내기: 다른 커밋·롤백과 같은 경로({@link IdleTransactionMonitor#commitOrRollback})를 진행 대화상자에서 한다. 하나라도 실패하면 오류를 보이고
 *     앱을 닫지 않는다(사용자가 직접 정하게). 실패한 것이 커밋이면 오류 글은 그 뒤 DB에 물은 답을 따른다: 트랜잭션이 남았으면 "끝내지 못했다",
 *     DB가 롤백했으면 변경이 저장되지 않았다, 알 수 없으면 그렇다고 쓴다.</li>
 *     <li>연결 끊기({@link #confirmDisconnect}): 연결을 끊으면 JDBC 연결을 닫으며 열린 트랜잭션이 롤백된다
 *     ({@code JDBCExecutionContext.close}). SWT는 끊기 전에 {@code DataSourceHandler.checkAndCloseActiveTransaction}으로 물었다.
 *     같은 찾기·질문·끝내기를 그 연결 하나에 한다. 취소하면 끊지 않고 트랜잭션도 그대로 둔다. 끊기, 다시 연결, 삭제,
 *     연결 편집 뒤 다시 연결이 모두 {@code ConnectionCommands}의 한 끊기 경로를 지나므로 그곳에서 부른다.</li>
 *     <li>연결이 끊긴 세션({@link TransactionRecoveryGuard#isSessionLost}): 커밋·롤백이 끊긴 연결에서 실패해 창을 닫거나 연결을 끊을 수 없었다.
 *     끊긴 세션에서는 끝낼 수 없으므로 커밋·롤백 대신 버리기·취소를 묻는다. 서버는 커밋하지 않은 것을 롤백하지만, 답이 오지 않은 커밋은 되었을 수 있다. 살아 있는 세션과 섞이면 한 질문에서 살아 있는 세션은
 *     커밋·롤백을 묻고 끊긴 세션은 버린다고 적는다. 커밋·롤백이 연결 끊김 오류를 내면 그때 버리기를 묻는다.</li>
 *     <li>답이 없는 세션({@link TransactionRecoveryGuard.SessionState#UNANSWERED}): 세션을 닫는 기능은 버리기·취소를 다른 질문보다 먼저 묻는다.
 *     커밋과 롤백은 답이 올 때까지 기다리기 때문이다. 먼저 묻는 것은 어느 질문에서 취소해도 아무것도 바뀌지 않게 하려는 것이다. 세션을 닫지 않는 기능(개체
 *     변경 등)에서는 살아 있는 세션처럼 묻고, 기다림은 진행 대화상자에서 취소한다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/auto-update.md "끝낼 때 트랜잭션")
 * - 2026-11-07 AI 에이전트 격리 문맥의 열린 트랜잭션도 찾아 같은 질문으로 끝냄(전에는 쿼리 관리자만 봐서 놓침, docs/chromite/ai-agent.md "트랜잭션 안전")
 * - 2026-11-07 연결 끊기 전 질문({@link #confirmDisconnect}): 끊기·다시 연결·삭제·편집 뒤 다시 연결이 열린 트랜잭션을 묻지 않고
 *   롤백하던 것을 막음. 찾기·질문·끝내기는 끝낼 때와 같은 코드 (docs/chromite/idle-transactions.md "연결 끊기 전 질문")
 * - 2026-11-07 쿼리 창 자기 세션이 끝나기 전 질문({@link #confirmEndSession}: 창 닫기, 연결 바꾸기, DB 인스턴스 바꾸기). 목록은 문맥 이름 대신
 *   그 문맥을 쓰는 쿼리 창 이름으로 보임(창마다 세션이 따로라 끊을 때 창별로 보임) (docs/chromite/transactions.md "쿼리 창마다 별도 연결")
 * - 2026-11-07 Object Explorer 개체 변경 전 질문({@link #confirmObjectChange}): 삭제·이름 바꾸기 DDL이 열린 트랜잭션을 함께 커밋하거나
 *   그 잠금을 기다리지 않게 (docs/chromite/swing-explorer-object-actions.md "트랜잭션")
 * - 2026-11-08 연결이 끊긴 세션은 커밋·롤백 대신 버리기·취소를 물음(전에는 실패해 창을 닫거나 끊을 수 없었음)
 *   (docs/chromite/transactions.md "끊긴 세션의 쿼리 창")
 * - 2026-11-08 Object Explorer Set as Default가 주 세션을 다른 데이터베이스 인스턴스로 옮기기 전 질문({@link #confirmDefaultChange})
 *   (docs/chromite/swing-explorer-productivity.md "기본 스키마")
 * - 2026-11-08 여러 연결 끊기(모두 끊기, 다른 연결 끊기, 서버 그룹 끊기)는 한 질문으로, 무효화·다시 연결(세션을 다시 엶) 전 질문
 *   ({@link #confirmReconnect}) (docs/chromite/connection-lifecycle.md)
 * - 2026-11-08 주석만: {@link #confirmObjectChange}를 새 개체 만들기와 테이블 디자이너 저장도 씀 (docs/chromite/swing-create-objects.md)
 * - 2026-11-08 열린 트랜잭션을 상태 줄과 같은 규칙(DB의 답)으로 찾음: 쥔 것 없는 SELECT만 한 세션은 묻지 않고, 자동 커밋 모드의
 *   BEGIN TRAN은 물음. 끝내기는 공용 경로(자동 커밋의 COMMIT/ROLLBACK 문장, 중첩 BEGIN TRAN). 확인할 수 없는 세션은 목록에 그렇게 적음
 *   (docs/chromite/idle-transactions.md "트랜잭션 상태")
 * - 2026-11-09 목록의 줄마다 종류를 적음(조회 트랜잭션: 읽기 잠금·스냅숏만, 변경 있음, 그 밖의 열린 트랜잭션). 둘 다 무언가를 쥐므로
 *   계속 묻는다 (docs/chromite/idle-transactions.md "조회만 한 트랜잭션 끝내기")
 * - 2026-11-12 주석만: 쿼리 창이 연결을 바꾸는 경우를 지움(쿼리 창은 한 서버의 창, 앱 변경 #69) (docs/chromite/swing-frontend.md "쿼리 창은 한 서버의 창")
 * - 2026-11-12 주석만: 쿼리 창의 연결 변경 명령이 다시 {@link #confirmEndSession}을 씀(앱 변경 #73) (docs/chromite/swing-frontend.md "쿼리 창의 연결 변경")
 * - 2026-11-28 주석만: {@link #confirmDefaultChange}를 Modify·Execute Procedure·새 개체 틀·Schema Compare 스크립트도 씀
 *   (docs/chromite/swing-sql-editor-session-ui.md "주 세션을 다른 DB로 옮기기 전 트랜잭션 질문")
 * - 2026-11-29 {@link #confirmWindowMove}: Query Library 실행이 공유 주 세션의 마지막 쿼리 창을 다른 DB의 주 세션으로 옮기기 전 질문.
 *   {@link #confirmDefaultChange}와 같은 제목·목록·단추, 설명 줄만 다름(기본값이 바뀌지 않고 주 세션도 옮기지 않으므로)
 *   (docs/chromite/swing-sql-editor-session-ui.md "Query Library 머리말 DB: 주 세션을 함께 쓰는 창")
 * - 2026-11-29 주석만: {@link #confirmDefaultChange}는 다시 Set as Default만 씀(Modify 등은 주 세션을 옮기지 않게 되어 그 질문을 지움)
 *   (docs/chromite/swing-sql-editor-session-ui.md "주 세션을 옮기던 명령: 개체의 DB/스키마에서 여는 창")
 * - 2026-12-02 {@link #confirmWindowLeave}: 기본 DB가 아닌 DB의 주 세션에서 도는 마지막 쿼리 창이 닫히거나 연결을 바꾸기 전 질문.
 *   전에는 묻지 않아 그 세션의 트랜잭션이 어느 창에도 보이지 않게 남았다(앱 변경 #212, docs/chromite/swing-sql-editor-session-ui.md
 *   "다른 DB에 묶인 마지막 창이 떠날 때")
 * - 2026-12-05 목록의 줄 종류에 "오류로 중단된 트랜잭션"(DB가 중단됨이라고 답함, 커밋해도 저장되지 않음)을 더함. 수동 커밋 쿼리 창의 문장이
 *   실패해 PostgreSQL이 트랜잭션을 중단한 세션이 이렇게 보인다. 전에는 "잠금 유지 또는 명시적으로 시작함"으로 보였다(앱 변경 #230,
 *   docs/chromite/transactions.md "실패한 개체 저장의 트랜잭션")
 * - 2026-12-07 커밋이 실패하면 DB에 트랜잭션이 남았는지 묻고({@code SwingIdleTransactionService.checkFailedCommit}) 그 답으로 알림:
 *   DB가 롤백했으면 변경이 저장되지 않았다고, 알 수 없으면 둘 다 주장하지 않는다. 전에는 늘 "트랜잭션을 끝내지 못했습니다"였다
 *   (앱 변경 300, docs/chromite/transactions.md "실패한 커밋 뒤의 트랜잭션")
 * - 2026-12-19 주석만: {@link #confirmWindowLeave}를 연결의 기본 DB의 주 세션에서 도는 마지막 창도 씀(결함 449,
 *   docs/chromite/swing-sql-editor-session-ui.md "함께 쓰는 주 세션의 마지막 창이 떠날 때")
 * - 2026-12-26 {@link #confirmObjectChange}: 질문이 열려 있는 동안 연결 유형의 쓰기 허용 시간이 끝났으면 거절. 쓰지 않는 백업은 질문만 하는
 *   {@link #confirmOpenTransactions}를 부름 (작업 722,
 *   docs/chromite/production-protection.md "쓰기 허용 시간")
 * - 2026-12-27 고른 커밋의 답이 오지 않고 연결이 끊겼으면 변경이 저장되었는지 알 수 없다고 물음. 전에는 "커밋하지 않은 변경은 이미
 *   사라졌습니다"라고 했는데 서버가 커밋했을 수 있다 (작업 797, docs/chromite/transactions.md "답이 오지 않은 커밋")
 * - 2026-12-27 에이전트의 트랜잭션도 커밋의 답이 오지 않으면 저장되었는지 알 수 없다고 말함 (작업 806,
 *   docs/chromite/ai-agent.md "연결이 끊긴 호출")
 * - 2026-12-27 고른 커밋이나 롤백이 실패한 까닭을 오류 창의 첫 줄 아래에 보임({@link SwingIdleTransactionService#describeFailedEnd}). 에이전트의
 *   트랜잭션은 드라이버의 오류만 보임: 그 예외의 글은 모델이 읽는 영어다 (작업 901, docs/chromite/transactions.md "실패한 커밋 뒤의 트랜잭션")
 * - 2026-12-27 커밋하다 연결이 끊긴 세션의 버리기 질문이 커밋을 보내기 전의 줄을 보임. 그때는 기록이 끝나 있어, 데이터 변경이 있던 트랜잭션을
 *   "잠금 유지 또는 명시적으로 시작함"이라고 했다 (작업 902, docs/chromite/transactions.md "답이 오지 않은 커밋")
 * - 2026-12-29 세션 목록을 읽지 못한 연결을 묻지 않고 넘기지 않음: 주 세션을 "확인할 수 없음"으로 물음 (작업 1296,
 *   docs/chromite/idle-transactions.md "앱의 기록이 없을 때")
 * - 2026-12-29 {@link #confirmPasswordChange} (작업 1309, docs/chromite/swing-conn-advanced.md "비밀번호 바꾸기")
 * - 2027-01-02 세션을 닫기 전에 답이 없는 세션은 커밋·롤백 대신 버리기·취소를 먼저 물음. 전에는 커밋이나 롤백을 고르면 서버의 답을 끝없이 기다렸다
 *   (작업 1453, docs/chromite/transactions.md "닫히지 않는 연결")
 */
final class ExitTransactionCheck {

    private static final Log log = Log.getLog(ExitTransactionCheck.class);

    private ExitTransactionCheck() {
    }

    /**
     * @return true when Chromite may close: no open transaction, or each one was committed or rolled back as asked
     */
    static boolean confirm(@NotNull Component parent) {
        return confirm(parent, DataSourceRegistry.getAllDataSources(), true, list -> NLS.bind(UpdateMessages.exit_txn_message, list), UpdateMessages.exit_txn_error);
    }

    /**
     * Before the connection is disconnected (Disconnect, Reconnect, Delete, reconnect after editing): asks Commit /
     * Roll back / Cancel when it has transactions that are not committed. Call in the EDT.
     *
     * @return true when it may be disconnected: no open transaction, or each one was committed or rolled back as asked
     */
    static boolean confirmDisconnect(@Nullable Component parent, @NotNull DBPDataSourceContainer container) {
        return confirm(parent, List.of(container), true, list -> NLS.bind(ConnectionMessages.disconnect_txn_message, container.getName(), list),
            ConnectionMessages.disconnect_txn_error);
    }

    /**
     * Before several connections are disconnected at once (Disconnect All, Disconnect Others, a server group's
     * Disconnect): one question for all of them. Call in the EDT.
     *
     * @return true when they may be disconnected: no open transaction, or each one was committed or rolled back as asked
     */
    static boolean confirmDisconnect(@Nullable Component parent, @NotNull Collection<? extends DBPDataSourceContainer> containers) {
        return confirm(parent, containers, true, list -> NLS.bind(LifecycleMessages.disconnect_many_txn_message, list),
            ConnectionMessages.disconnect_txn_error);
    }

    /**
     * Before Invalidate/Reconnect reopens the sessions of the connections (the connection and those that share its
     * network tunnel): reopening closes the old JDBC connections, which ends their transactions. Call in the EDT.
     *
     * @return true when they may be reconnected: no open transaction, or each one was committed or rolled back as asked
     */
    static boolean confirmReconnect(@Nullable Component parent, @NotNull Collection<? extends DBPDataSourceContainer> containers) {
        return confirm(parent, containers, true, list -> NLS.bind(LifecycleMessages.reconnect_txn_message, list),
            LifecycleMessages.reconnect_txn_error);
    }

    /**
     * Before a query window's own session ends (the window closes, changes its connection or its database instance):
     * asks Commit / Roll back / Cancel when the session has a transaction that is not committed. Call in the EDT.
     *
     * @param windowName the window's file name
     * @return true when the session may end: no open transaction, or it was committed or rolled back as asked
     */
    static boolean confirmEndSession(@Nullable Component parent, @NotNull DBCExecutionContext context, @NotNull String windowName) {
        if (!QMUtils.getTransactionState(context).isOpen()) {
            return true;
        }
        return confirm(parent, List.of(context), List.of(), true, list -> NLS.bind(ConnectionMessages.window_txn_message, windowName, list),
            ConnectionMessages.window_txn_error);
    }

    /**
     * Before Object Explorer's Set as Default moves the connection's main session to another database instance (a
     * PostgreSQL database: the windows that share the main session then use another server session, and the open
     * transaction would stay behind unseen): asks Commit / Roll back / Cancel when the session has a transaction that is
     * not committed. Call in the EDT.
     *
     * @param target the database or schema that becomes the default
     * @return true when the default may change: no open transaction, or it was committed or rolled back as asked
     */
    static boolean confirmDefaultChange(@Nullable Component parent, @NotNull DBCExecutionContext context, @NotNull String target) {
        return confirmMainSession(parent, context, target, ObjectExplorerMessages.oe_set_default_txn_message,
            ObjectExplorerMessages.oe_set_default_txn_error);
    }

    /**
     * Before a Query Library run moves the last query window of a shared main session to another database's main session
     * ({@code QueryLibraryEditor.confirmLeaveSession}): the session stays open and keeps its transaction, which no window
     * would show any more. The question of {@link #confirmDefaultChange}, with its own explanation (nothing becomes the
     * default, the main session does not move). Call in the EDT.
     *
     * @param target the database the window moves to
     * @return true when the window may move: no open transaction, or it was committed or rolled back as asked
     */
    static boolean confirmWindowMove(@Nullable Component parent, @NotNull DBCExecutionContext context, @NotNull String target) {
        return confirmMainSession(parent, context, target, ConnectionMessages.window_move_txn_message, ConnectionMessages.window_txn_error);
    }

    /**
     * Before the last query window that runs in a main session (the connection's, or that of another database the window
     * was bound to) closes or changes its connection ({@code SqlEditorPanel.confirmEndSession}): the session stays open
     * and keeps its transaction, which no window would show any more. The question of {@link #confirmWindowMove}, with
     * its own explanation; {@code {2}} names the session's database instance (the connection itself when its driver has
     * one instance). Call in the EDT.
     *
     * @return true when the window may leave: no open transaction, or it was committed or rolled back as asked
     */
    static boolean confirmWindowLeave(@Nullable Component parent, @NotNull DBCExecutionContext context) {
        return confirmMainSession(parent, context, context.getOwnerInstance().getName(), ConnectionMessages.window_leave_txn_message,
            ConnectionMessages.window_txn_error);
    }

    /**
     * Before the password of the connected user is changed in the user's session: the question of {@link #confirmObjectChange},
     * for that session only. Call in the EDT.
     *
     * @return true when the password may be changed: no open transaction, or it was committed or rolled back as asked
     */
    static boolean confirmPasswordChange(@Nullable Component parent, @NotNull DBCExecutionContext context) {
        return confirmMainSession(parent, context, "", NavigatorMessages.navigator_change_txn_message, //$NON-NLS-1$
            NavigatorMessages.navigator_change_txn_error);
    }

    /**
     * @param message {@code {0}} = the connection, {@code {1}} = the list of open transactions, {@code {2}} = the target
     * @param error   the error of a failed commit or rollback, {@code {0}} = the connection
     */
    private static boolean confirmMainSession(
        @Nullable Component parent,
        @NotNull DBCExecutionContext context,
        @NotNull String target,
        @NotNull String message,
        @NotNull String error
    ) {
        if (!QMUtils.getTransactionState(context).isOpen()) {
            return true;
        }
        DBPDataSourceContainer container = context.getDataSource().getContainer();
        return confirm(parent, List.of(context), List.of(), false, list -> NLS.bind(message, new Object[]{container.getName(), list, target}), error);
    }

    /**
     * Before Object Explorer or the table designer runs DDL on the connection (Delete, Rename, maintenance commands,
     * New object, designer Save): asks Commit / Roll back / Cancel when it has
     * transactions that are not committed. The model's command path commits after each command
     * ({@code AbstractCommandContext.saveChanges}) and some databases commit DDL implicitly, so an open transaction of the
     * same session would be committed with it; one of another session may hold locks the DDL waits for. Call in the EDT.
     *
     * @return true when the change may run: no open transaction, or each one was committed or rolled back as asked, and the
     *         connection may be written to now
     */
    static boolean confirmObjectChange(@Nullable Component parent, @NotNull DBPDataSourceContainer container) {
        return confirmOpenTransactions(parent, container)
            && SwingPlatformUI.checkWriteHours(List.of(container), parent, container.getName());
    }

    /**
     * The question of {@link #confirmObjectChange} for an action that ends the open transactions but does not write.
     */
    static boolean confirmOpenTransactions(@Nullable Component parent, @NotNull DBPDataSourceContainer container) {
        return confirm(parent, List.of(container), false, list -> NLS.bind(NavigatorMessages.navigator_change_txn_message, container.getName(), list),
            NavigatorMessages.navigator_change_txn_error);
    }

    /**
     * @param closes  whether the sessions are closed next: then one that does not answer can be given up. Otherwise it counts as
     *                live, and the commit or rollback waits for it in the progress dialog, where it can be canceled
     * @param message the question for the list of open transactions
     * @param error   the error of a failed commit or rollback, {@code {0}} = the connection
     */
    private static boolean confirm(
        @Nullable Component parent,
        @NotNull Collection<? extends DBPDataSourceContainer> containers,
        boolean closes,
        @NotNull Function<String, String> message,
        @NotNull String error
    ) {
        return confirm(parent, findActive(containers), findAgentActive(containers), closes, message, error);
    }

    private static boolean confirm(
        @Nullable Component parent,
        @NotNull List<DBCExecutionContext> active,
        @NotNull List<DBPDataSourceContainer> agentActive,
        boolean closes,
        @NotNull Function<String, String> message,
        @NotNull String error
    ) {
        if (active.isEmpty() && agentActive.isEmpty()) {
            return true;
        }
        List<DBCExecutionContext> agentSessions = closes
            ? agentActive.stream().flatMap(container -> AgentSql.getPendingSessions(container).stream()).toList() : List.of();
        Map<DBCExecutionContext, TransactionRecoveryGuard.SessionState> states = checkSessions(active, agentSessions);
        // Sessions whose connection is gone: Commit and Roll back cannot work there, and nothing is left to keep
        List<DBCExecutionContext> lost = filter(active, states, TransactionRecoveryGuard.SessionState.LOST);
        List<DBCExecutionContext> live = new ArrayList<>(active);
        live.removeAll(lost);
        List<DBCExecutionContext> agentUnanswered = filter(agentSessions, states, TransactionRecoveryGuard.SessionState.UNANSWERED);
        List<DBPDataSourceContainer> agentLive = new ArrayList<>(agentActive);
        if (closes) {
            // Commit and Roll back would wait in these for as long as the server is silent. Asked first: until the last question
            // is answered nothing is changed. What was not committed stays recorded as open until the session is closed, so
            // that the close does not take it for a session with nothing to lose
            List<DBCExecutionContext> unanswered = filter(active, states, TransactionRecoveryGuard.SessionState.UNANSWERED);
            live.removeAll(unanswered);
            agentLive.removeIf(container -> !AgentSql.getPendingSessions(container).isEmpty()
                && agentUnanswered.containsAll(AgentSql.getPendingSessions(container)));
            Set<String> names = new LinkedHashSet<>(describe(unanswered));
            agentUnanswered.forEach(session -> names.add(describeAgent(session.getDataSource().getContainer())));
            if (!names.isEmpty() && !askDiscard(parent, names, ConnectionMessages.unanswered_txn_message)) {
                return false;
            }
        }
        if (live.isEmpty() && agentLive.isEmpty()) {
            if (!lost.isEmpty() && !confirmDiscard(parent, lost, describe(lost), ConnectionMessages.lost_txn_message)) {
                return false;
            }
            closeAgentSessions(agentUnanswered);
            return true;
        }
        Set<String> names = new LinkedHashSet<>(describe(live));
        for (DBPDataSourceContainer container : agentLive) {
            names.add(describeAgent(container));
        }
        String question = message.apply(String.join("\n", names)); //$NON-NLS-1$
        if (!lost.isEmpty()) {
            question += NLS.bind(ConnectionMessages.lost_txn_note, String.join("\n", describe(lost))); //$NON-NLS-1$
        }
        String[] options = {UpdateMessages.exit_txn_commit, UpdateMessages.exit_txn_rollback, CoreMessages.common_cancel};
        int answer = JOptionPane.showOptionDialog(parent, question,
            UpdateMessages.exit_txn_title, JOptionPane.YES_NO_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[2]);
        if (answer != 0 && answer != 1) {
            return false;
        }
        boolean commit = answer == 0;
        for (DBCExecutionContext context : live) {
            // Read before it ends: when the connection is lost meanwhile, the query manager has no open transaction any more
            List<String> described = describe(List.of(context));
            try {
                ProgressDialog.runTask(UpdateMessages.exit_txn_progress, monitor -> {
                    try (DBCSession session = context.openSession(monitor, DBCExecutionPurpose.UTIL, "End active transaction")) { //$NON-NLS-1$
                        IdleTransactionMonitor.commitOrRollback(session, commit);
                    }
                    return null;
                });
            } catch (DBException e) {
                if (DBExecUtils.isConnectionLost(context.getDataSource(), e)) {
                    // The session was lost although the check did not tell (no answer in time, or lost since)
                    log.debug("The session of " + context.getDataSource().getContainer().getName() + " was lost: " + e.getMessage()); //$NON-NLS-1$ //$NON-NLS-2$
                    if (!confirmDiscard(parent, List.of(context), described,
                        commit ? ConnectionMessages.lost_txn_commit_message : ConnectionMessages.lost_txn_message)
                    ) {
                        return false;
                    }
                    continue;
                }
                log.warn("Cannot end the transaction of " + context.getDataSource().getContainer().getName(), e); //$NON-NLS-1$
                ErrorDialog.show(parent, UpdateMessages.exit_txn_title, SwingIdleTransactionService.describeFailedEnd(
                    commit ? checkFailedCommit(context, e) : SwingIdleTransactionService.FailedCommit.OPEN,
                    context.getDataSource().getContainer().getName(), error, e), e);
                return false;
            }
        }
        for (DBPDataSourceContainer container : agentLive) {
            try {
                ProgressDialog.runTask(UpdateMessages.exit_txn_progress,
                    monitor -> AgentSql.endTransaction(monitor, container, commit, agentUnanswered));
            } catch (DBException e) {
                log.warn("Cannot end the AI agent transaction of " + container.getName(), e); //$NON-NLS-1$
                ErrorDialog.show(parent, UpdateMessages.exit_txn_title, SwingIdleTransactionService.describeFailedEnd(
                    e instanceof AgentSql.CommitUnansweredException ? SwingIdleTransactionService.FailedCommit.LOST
                        : SwingIdleTransactionService.FailedCommit.OPEN,
                    // The text of the Agent's own exception is for the model
                    container.getName(), error, e.getCause() instanceof SQLException cause ? cause : e), e);
                return false;
            }
        }
        discard(lost);
        closeAgentSessions(agentUnanswered);
        return true;
    }

    private static void closeAgentSessions(@NotNull List<DBCExecutionContext> sessions) {
        if (sessions.isEmpty()) {
            return;
        }
        try {
            ProgressDialog.runTask(UpdateMessages.exit_txn_progress, monitor -> {
                AgentSql.closeSessions(sessions);
                return null;
            });
        } catch (DBException e) {
            // The close goes on without the dialog
            log.debug("Closing the AI agent sessions: " + e.getMessage()); //$NON-NLS-1$
        }
    }

    /**
     * After the user's Commit failed: what the database says about the transaction now, asked in the progress dialog
     * ({@link SwingIdleTransactionService#checkFailedCommit}); unknown when the question itself cannot run.
     */
    @NotNull
    private static SwingIdleTransactionService.FailedCommit checkFailedCommit(@NotNull DBCExecutionContext context, @NotNull DBException error) {
        try {
            return ProgressDialog.runTask(UpdateMessages.exit_txn_progress,
                monitor -> SwingIdleTransactionService.checkFailedCommit(monitor, context, error));
        } catch (DBException e) {
            log.debug("Cannot ask the transaction of " + context.getDataSource().getContainer().getName() + ": " + e.getMessage()); //$NON-NLS-1$ //$NON-NLS-2$
            return SwingIdleTransactionService.FailedCommit.UNKNOWN;
        }
    }

    /**
     * Asks Discard / Cancel for sessions whose connection was lost, and on Discard records that their transactions ended.
     *
     * @param described the sessions as {@link #describe} lists them
     * @param message   {@code {0}} = that list
     * @return true when they were discarded
     */
    private static boolean confirmDiscard(
        @Nullable Component parent,
        @NotNull List<DBCExecutionContext> lost,
        @NotNull List<String> described,
        @NotNull String message
    ) {
        if (!askDiscard(parent, described, message)) {
            return false;
        }
        discard(lost);
        return true;
    }

    private static boolean askDiscard(@Nullable Component parent, @NotNull Collection<String> described, @NotNull String message) {
        String[] options = {ConnectionMessages.lost_txn_discard, CoreMessages.common_cancel};
        return JOptionPane.showOptionDialog(parent,
            NLS.bind(message, String.join("\n", described)), //$NON-NLS-1$
            UpdateMessages.exit_txn_title, JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[1]) == 0;
    }

    private static void discard(@NotNull List<DBCExecutionContext> lost) {
        for (DBCExecutionContext context : lost) {
            log.info("Discarded the transaction of the lost session " + context.getDataSource().getContainer().getName() //$NON-NLS-1$
                + " (" + context.getContextName() + ")"); //$NON-NLS-1$ //$NON-NLS-2$
            TransactionRecoveryGuard.discardLostTransaction(context);
        }
    }

    /**
     * Asks the server of each session ({@link TransactionRecoveryGuard#checkSession}). A session that cannot be checked is
     * missing and counts as live, so it is asked about as before.
     */
    @NotNull
    private static Map<DBCExecutionContext, TransactionRecoveryGuard.SessionState> checkSessions(
        @NotNull List<DBCExecutionContext> active,
        @NotNull List<DBCExecutionContext> agentSessions
    ) {
        Set<DBCExecutionContext> sessions = new LinkedHashSet<>(active);
        sessions.addAll(agentSessions);
        if (sessions.isEmpty()) {
            return Map.of();
        }
        try {
            return ProgressDialog.runTask(ConnectionMessages.lost_txn_checking, monitor -> {
                Map<DBCExecutionContext, TransactionRecoveryGuard.SessionState> states = new HashMap<>();
                for (DBCExecutionContext context : sessions) {
                    states.put(context, TransactionRecoveryGuard.checkSession(monitor, context));
                }
                return states;
            });
        } catch (DBException e) {
            log.debug("Cannot check the sessions: " + e.getMessage()); //$NON-NLS-1$
            return Map.of();
        }
    }

    @NotNull
    private static List<DBCExecutionContext> filter(
        @NotNull List<DBCExecutionContext> sessions,
        @NotNull Map<DBCExecutionContext, TransactionRecoveryGuard.SessionState> states,
        @NotNull TransactionRecoveryGuard.SessionState state
    ) {
        return sessions.stream().filter(context -> states.get(context) == state).toList();
    }

    @NotNull
    private static String describeAgent(@NotNull DBPDataSourceContainer container) {
        return NLS.bind(UpdateMessages.exit_txn_agent_item, container.getName());
    }

    /**
     * The sessions as listed in the questions: the connection and the query windows that run in the session (a window's
     * own session, or the main context), else the context's name.
     */
    @NotNull
    private static List<String> describe(@NotNull List<DBCExecutionContext> contexts) {
        List<String> names = new ArrayList<>();
        for (DBCExecutionContext context : contexts) {
            String windows = SwingIdleTransactionService.describeQueryWindows(context);
            String name = context.getDataSource().getContainer().getName() + " (" + (windows != null ? windows : context.getContextName()) + ")"; //$NON-NLS-1$ //$NON-NLS-2$
            QMTransactionState state = QMUtils.getTransactionState(context);
            String item;
            if (state.isUnknown() || !state.isOpen()) {
                // Not open: the main session of a connection whose sessions can't be listed (findActive)
                item = UpdateMessages.exit_txn_unknown_item;
            } else if (state.isReadOnly()) {
                item = UpdateMessages.exit_txn_read_only_item;
            } else if (state.getHolds().contains(DBCServerTransaction.Hold.ABORTED)) {
                item = UpdateMessages.exit_txn_aborted_item;
            } else if (state.getHolds().contains(DBCServerTransaction.Hold.CHANGES)) {
                item = UpdateMessages.exit_txn_changes_item;
            } else {
                item = UpdateMessages.exit_txn_open_item;
            }
            names.add(NLS.bind(item, name));
        }
        return names;
    }

    /**
     * Connections where the AI agent tools left a transaction open. The agent runs SQL on raw JDBC connections of its own
     * isolated contexts, so the query manager never sees those statements and {@link QMUtils#getTransactionState} is closed
     * for them; {@link AgentSql} keeps the state itself (asked from the database after each write).
     */
    @NotNull
    private static List<DBPDataSourceContainer> findAgentActive(@NotNull Collection<? extends DBPDataSourceContainer> containers) {
        List<DBPDataSourceContainer> active = new ArrayList<>();
        for (DBPDataSourceContainer container : containers) {
            if (container.isConnected() && AgentSql.hasPendingTransaction(container)) {
                active.add(container);
            }
        }
        return active;
    }

    @NotNull
    private static List<DBCExecutionContext> findActive(@NotNull Collection<? extends DBPDataSourceContainer> containers) {
        List<DBCExecutionContext> active = new ArrayList<>();
        for (DBPDataSourceContainer container : containers) {
            DBPDataSource dataSource = container.getDataSource();
            if (!container.isConnected() || dataSource == null) {
                continue;
            }
            try {
                for (DBSInstance instance : dataSource.getAvailableInstances()) {
                    for (DBCExecutionContext context : instance.getAllContexts()) {
                        if (QMUtils.getTransactionState(context).isOpen()) {
                            active.add(context);
                        }
                    }
                }
            } catch (RuntimeException e) {
                log.warn("Cannot list the sessions of " + container.getName(), e); //$NON-NLS-1$
                DBCExecutionContext main = DBUtils.getDefaultContext(dataSource, false);
                if (main != null && !active.contains(main)) {
                    active.add(main);
                }
            }
        }
        return active;
    }
}
