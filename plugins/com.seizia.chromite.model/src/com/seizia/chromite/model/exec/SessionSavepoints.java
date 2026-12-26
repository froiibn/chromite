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
package com.seizia.chromite.model.exec;

import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Savepoints a feature sets in the user's open transaction, to undo only its own statements in it.
 *
 * 설계: 수동 커밋에서는 드라이버의 저장점({@link DBCTransactionManager#setSavepoint})을 쓴다. 자동 커밋에서 사용자가 BEGIN으로 연 트랜잭션에는
 * 드라이버가 저장점을 만들지 않으므로(PostgreSQL·SQL Server는 거절하고, SQLite는 말없이 모드를 바꾼다) 방언의 저장점 문장
 * ({@link SQLDialect#getSavepointQuery})을 보낸다. 자동 커밋을 끄고 드라이버에 맡기지 않는 것은, 다시 켤 때 드라이버가 사용자의 트랜잭션을
 * 커밋하기 때문이다. 문장은 UTIL 세션으로 보내 사용자의 문장으로 세지 않는다: 트랜잭션 로그와 상태 줄의 문장 수에 들지 않고, T-SQL
 * {@code ROLLBACK TRANSACTION 이름}이 트랜잭션의 끝으로 보이지 않는다. 저장점이 없는 서버({@link #isSupported})에는 두 방식 모두 아무것도 보내지 않고
 * 실패한다. 드라이버는 그런 서버에도 문장을 보내고, 그 실패가 사용자의 트랜잭션을 중단시키기 때문이다.
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (작업 751, docs/chromite/transactions.md "자동 커밋에서 BEGIN으로 연 트랜잭션과 기능")
 * - 2026-12-27 저장점이 없는 서버에 보내지 않음 (작업 764, docs/chromite/transactions.md "저장점이 없는 서버")
 * - 2026-12-27 {@link #isReleaseSupported} (작업 799, docs/chromite/transactions.md "앱의 저장점과 그 사이의 문장")
 */
public final class SessionSavepoints {

    private static final String NAME_PREFIX = "chromite_sp_"; //$NON-NLS-1$

    // A name used again would replace or hide an outer savepoint of the same transaction
    private static final AtomicInteger COUNTER = new AtomicInteger();

    private SessionSavepoints() {
    }

    /**
     * Whether the server has savepoints, by its dialect. For code that sets one itself, not with {@link #set}: ask before.
     */
    public static boolean isSupported(@NotNull DBPDataSource dataSource) {
        return dataSource.getSQLDialect().getSavepointQuery(NAME_PREFIX) != null;
    }

    /**
     * Whether the server can release a savepoint, by its dialect. A driver may still have no release (Oracle).
     */
    public static boolean isReleaseSupported(@NotNull DBPDataSource dataSource) {
        return dataSource.getSQLDialect().getReleaseSavepointQuery(NAME_PREFIX) != null;
    }

    /**
     * Sets a savepoint in the open transaction. In auto-commit mode call it only when the user has a transaction open there
     * ({@link com.seizia.chromite.model.qm.QMUtils#isAutoCommitTransactionOpen}).
     *
     * @throws DBException the server has no savepoints (nothing was sent), or the driver or the database set none
     */
    @NotNull
    public static DBCSavepoint set(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context) throws DBException {
        if (!isSupported(context.getDataSource())) {
            throw new DBCException("The database has no savepoints");
        }
        DBCTransactionManager txnManager = getTransactionManager(context);
        if (!txnManager.isAutoCommit()) {
            return txnManager.setSavepoint(monitor, null);
        }
        int id = COUNTER.incrementAndGet();
        StatementSavepoint savepoint = new StatementSavepoint(context, id, NAME_PREFIX + id);
        execute(monitor, context, getDialect(context).getSavepointQuery(savepoint.getName()));
        return savepoint;
    }

    /**
     * Rolls back to a savepoint of {@link #set}; the transaction stays open. Runs also after the user canceled the work it undoes.
     */
    public static void rollback(@NotNull DBCSession session, @NotNull DBCSavepoint savepoint) throws DBException {
        DBCExecutionContext context = session.getExecutionContext();
        if (savepoint instanceof StatementSavepoint) {
            execute(new VoidProgressMonitor(), context, getDialect(context).getRollbackToSavepointQuery(savepoint.getName()));
        } else {
            getTransactionManager(context).rollback(session, savepoint);
        }
    }

    /**
     * Releases a savepoint of {@link #set}. Fails where the driver has no release (Oracle, SQL Server): the savepoint then stays until the
     * transaction ends.
     */
    public static void release(@NotNull DBRProgressMonitor monitor, @NotNull DBCSavepoint savepoint) throws DBException {
        DBCExecutionContext context = savepoint.getContext();
        if (savepoint instanceof StatementSavepoint) {
            execute(monitor, context, getDialect(context).getReleaseSavepointQuery(savepoint.getName()));
        } else {
            getTransactionManager(context).releaseSavepoint(monitor, savepoint);
        }
    }

    private static void execute(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        @Nullable String query
    ) throws DBException {
        if (query == null) {
            return;
        }
        try (
            DBCSession session = context.openSession(monitor, DBCExecutionPurpose.UTIL, "Savepoint");
            DBCStatement statement = DBUtils.createStatement(session, query, false)
        ) {
            statement.executeStatement();
        }
    }

    @NotNull
    private static SQLDialect getDialect(@NotNull DBCExecutionContext context) {
        return context.getDataSource().getSQLDialect();
    }

    @NotNull
    private static DBCTransactionManager getTransactionManager(@NotNull DBCExecutionContext context) throws DBCException {
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(context);
        if (txnManager == null) {
            throw new DBCException("The session has no transactions");
        }
        return txnManager;
    }

    /**
     * A savepoint set with a statement, in an auto-commit session.
     */
    private record StatementSavepoint(@NotNull DBCExecutionContext context, int id, @NotNull String name) implements DBCSavepoint {
        @Override
        public int getId() {
            return id;
        }

        @NotNull
        @Override
        public String getName() {
            return name;
        }

        @NotNull
        @Override
        public DBCExecutionContext getContext() {
            return context;
        }
    }
}
