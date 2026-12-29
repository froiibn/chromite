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
package com.seizia.chromite.model.access;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.qm.QMTransactionState;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.struct.DBSInstance;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.sql.SQLException;

/**
 * Changes the password of a connected user so that the change is final when it returns, and ends no transaction of the user's.
 *
 * 설계: 데이터베이스별 {@link DBAUserPasswordManager}는 메타데이터 세션에서 문장만 보낸다. 그 세션은 보통 자동 커밋인 앱의 세션이지만, 세션을
 * 하나만 쓰는 연결에서는 사용자의 세션이다. 수동 커밋이면 바꾼 비밀번호가 커밋되지 않은 채 남고(PostgreSQL, SQL Server), DDL이 스스로 커밋하는
 * 데이터베이스(Oracle)에서는 사용자의 트랜잭션이 함께 커밋된다. 문장을 기록에 남기지 않으므로(비밀번호가 들어 있다) 앱은 그 트랜잭션을 모른다.
 * 데이터베이스마다 고치지 않고 한 곳에서 감싼다: 사용자의 트랜잭션이 있으면 보내지 않고, 없으면 바꾼 뒤 바로 커밋한다. 확인부터 커밋까지 연결을
 * 쥐어({@link DBCTransactionManager#holdConnection}) 다른 창의 문장이 이 트랜잭션에 들어오지 않게 한다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1309, docs/chromite/swing-conn-advanced.md "비밀번호 바꾸기")
 */
public final class SessionPasswordChange implements DBAUserPasswordManager {

    private static final Log log = Log.getLog(SessionPasswordChange.class);

    private final DBPDataSource dataSource;
    private final DBAUserPasswordManager manager;

    public SessionPasswordChange(@NotNull DBPDataSource dataSource, @NotNull DBAUserPasswordManager manager) {
        this.dataSource = dataSource;
        this.manager = manager;
    }

    /**
     * The user's session when the password change runs in it, or null when the app has a session of its own for it.
     */
    @Nullable
    public static DBCExecutionContext getUserSession(@NotNull DBPDataSource dataSource) {
        // As DBUtils.openMetaSession, which the managers use
        DBSInstance instance = dataSource.getDefaultInstance();
        DBCExecutionContext context = instance.getDefaultContext(new VoidProgressMonitor(), false);
        return context == instance.getDefaultContext(new VoidProgressMonitor(), true) ? context : null;
    }

    /**
     * Whether the session has a transaction that the password change would end or join. The app's own reads don't count.
     * Asks the database; never call in the UI thread.
     */
    public static boolean isUserTransactionOpen(@NotNull DBCExecutionContext context) {
        QMTransactionState state = QMUtils.refreshTransactionState(context);
        return state.isOpen() && !state.isNothingToLose();
    }

    /**
     * @throws UnknownResultException the change or its commit was sent, and it is not known whether it was done
     */
    @Override
    public void changeUserPassword(
        @NotNull DBRProgressMonitor monitor,
        @NotNull String userName,
        @NotNull String newPassword,
        @NotNull String oldPassword
    ) throws DBException {
        DBCExecutionContext context = getUserSession(dataSource);
        DBCTransactionManager txnManager = context == null ? null : DBUtils.getTransactionManager(context);
        if (txnManager == null || !txnManager.isSupportsTransactions()) {
            sendChange(monitor, userName, newPassword, oldPassword);
            return;
        }
        try (DBCSession session = context.openSession(monitor, DBCExecutionPurpose.META, "Change user password");
             DBCTransactionManager.ConnectionHold hold = txnManager.holdConnection(session)) {
            // Again: another window may have begun one while the new password was typed
            if (isUserTransactionOpen(context)) {
                throw new DBException(NLS.bind(
                    ModelMessages.dialog_user_password_change_open_transaction_message, dataSource.getContainer().getName()));
            }
            boolean commit = !txnManager.isAutoCommit();
            try {
                sendChange(monitor, userName, newPassword, oldPassword);
            } catch (DBException | RuntimeException e) {
                if (commit) {
                    rollback(txnManager, session);
                }
                throw e;
            }
            if (commit) {
                try {
                    txnManager.commit(session);
                } catch (DBCException e) {
                    rollback(txnManager, session);
                    throw new UnknownResultException(e);
                }
            }
        }
    }

    private void sendChange(
        @NotNull DBRProgressMonitor monitor,
        @NotNull String userName,
        @NotNull String newPassword,
        @NotNull String oldPassword
    ) throws DBException {
        try {
            manager.changeUserPassword(monitor, userName, newPassword, oldPassword);
        } catch (DBException e) {
            DBException error = withoutStatement(e);
            throw DBExecUtils.isStatementAnswerLost(dataSource, e) ? new UnknownResultException(error) : error;
        }
    }

    /**
     * Oracle's driver puts the statement, with the password in it, in the cause of its error, and the log prints the causes.
     */
    @NotNull
    private static DBException withoutStatement(@NotNull DBException error) {
        for (Throwable cause = error.getCause(); cause != null && cause.getCause() != cause; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                SQLException copy = new SQLException(sql.getMessage(), sql.getSQLState(), sql.getErrorCode());
                copy.setStackTrace(sql.getStackTrace());
                return new DBCException(error.getMessage(), copy);
            }
        }
        return error;
    }

    /**
     * Nothing of the user's is in the transaction: there was none before the change, and the connection was held since.
     */
    private static void rollback(@NotNull DBCTransactionManager txnManager, @NotNull DBCSession session) {
        try {
            txnManager.rollback(session, null);
        } catch (DBCException e) {
            log.debug("Can't roll back the failed password change", e);
        }
    }

    /**
     * It is not known whether the password was changed.
     */
    public static final class UnknownResultException extends DBException {
        private UnknownResultException(@NotNull DBException cause) {
            super(cause.getMessage(), cause);
        }
    }
}
