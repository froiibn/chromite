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
package com.seizia.chromite.model.exec.jdbc;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.exec.DBCServerTransaction;
import com.seizia.chromite.model.exec.DBCTransactionProbe;
import com.seizia.chromite.model.sql.SQLDialect;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;

/**
 * A SQL dialect that can ask its database, on a session's own JDBC connection, what the session's transaction holds.
 *
 * 설계(docs/chromite/idle-transactions.md "트랜잭션 상태"): 원래 Chromite Agent에만 있던 DB별 질의({@code AgentSql.probeOpenTransaction})를
 * 방언으로 옮겨 쿼리 창 상태 줄, 유휴 트랜잭션 감시, 끝낼 때·끊을 때 질문, Agent가 한 규칙을 쓴다. 구현이 지켜야 하는 것:
 * <ul>
 *     <li>질의가 트랜잭션을 새로 시작하면 안 된다. 수동 커밋 SQL Server는 DMV를 읽는 SELECT로도, PostgreSQL 드라이버는 트랜잭션 밖의 아무
 *     문장 앞에서도, 직렬화 격리 Oracle은 SELECT로도 트랜잭션을 시작한다. 그래서 먼저 트랜잭션이 있는지를 시작하지 않는 방법(같은 배치의
 *     {@code @@TRANCOUNT}, 드라이버의 프로토콜 상태, PL/SQL 호출)으로 보고, 있을 때만 더 묻는다.</li>
 *     <li>질의가 실패해도 사용자의 트랜잭션을 바꾸면 안 된다(PostgreSQL은 오류가 트랜잭션을 중단시킨다, SQL Server {@code XACT_ABORT}는
 *     롤백한다). 권한이 없으면 오류를 내지 말고 {@link DBCServerTransaction#UNVERIFIED}로 답한다.</li>
 *     <li>시간 제한 {@value #TIMEOUT_SECONDS}초. 사용자 작업이 끝난 직후 같은 스레드에서 부르므로 오래 막으면 안 된다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성 (docs/chromite/idle-transactions.md "트랜잭션 상태")
 * - 2026-12-08 {@link #readDriverTransaction}, {@link #readDriver}, {@link #isAborted}, {@link #abortedCommitError}: 왕복 없이 드라이버가
 *   아는 트랜잭션 상태(PostgreSQL 프로토콜 상태). 앱이 보내는 커밋은 중단된 트랜잭션에 보내지 않고, 직접 입력한 COMMIT·END가 중단된
 *   트랜잭션을 끝냈으면 롤백으로 기록한다. 판단을 한곳(방언)에 두어 문맥·세션·Chromite Agent가 같은 규칙을 쓴다 (앱 변경 287,
 *   docs/chromite/transactions.md "기록과 서버가 다를 때")
 * - 2026-12-28 {@link #commitMayLeaveTransaction}, {@link #isOpenAfterCommit}: 커밋이 중첩 트랜잭션의 안쪽만 끝냈는지 물음
 *   (docs/chromite/transactions.md "중첩 트랜잭션의 커밋")
 * - 2026-12-28 {@link #maySetCommitMode}, {@link #readCommitMode}, {@link #enterManualCommit}: 드라이버가 모르게 문장이 바꾸는 커밋 방식(SQL Server
 *   {@code IMPLICIT_TRANSACTIONS})을 서버에 물음 (작업 998, docs/chromite/transactions.md "입력한 IMPLICIT_TRANSACTIONS")
 * - 2026-12-29 {@link #readReportedCommitMode}: MySQL 서버가 답마다 알리는 커밋 방식을 묻지 않고 읽음 (작업 1188,
 *   docs/chromite/transactions.md "MySQL이 알리는 커밋 방식")
 * - 2026-12-29 {@link #readBeforeFirstQuery}: 첫 질의 전의 트랜잭션에는 묻지 않고 보낸 문장에서 안 것으로 답함({@link JDBCTransactionStart}). 묻는
 *   질의가 사용자의 첫 질의가 되었다 (작업 1139, docs/chromite/transactions.md "첫 질의 전의 트랜잭션")
 */
public interface JDBCTransactionProbe {

    int TIMEOUT_SECONDS = 5;

    /**
     * Asks the database about the transaction of the connection's session.
     *
     * @return the answer, or null when this server has no probe (another server type behind the same dialect)
     */
    @Nullable
    DBCServerTransaction probeTransaction(@NotNull DBPDataSource dataSource, @NotNull Connection connection) throws SQLException;

    /**
     * The commit mode the server has for the session.
     *
     * @param driverMayFollow whether the driver can be switched to this mode now without ending a transaction
     */
    record CommitMode(boolean autoCommit, boolean driverMayFollow) {
    }

    /**
     * The commit mode the server reported with its last answer, as the driver keeps it. No round trip, and no wait for a
     * statement of another thread. Must not throw. An error answer may report nothing: then it is the mode from before it.
     *
     * @return true for auto-commit, or null when the server or the driver tells no such thing
     */
    @Nullable
    default Boolean readReportedCommitMode(@NotNull Connection connection) {
        return null;
    }

    /**
     * Whether a statement may set the commit mode on the server without the driver noticing. Then the server is asked
     * ({@link #readCommitMode}): the text alone doesn't tell which mode the session has after it.
     */
    default boolean maySetCommitMode(@NotNull String query) {
        return false;
    }

    /**
     * Asks the server for the session's commit mode. Must not start a transaction.
     *
     * @return the mode, or null when this server can't be asked
     */
    @Nullable
    default CommitMode readCommitMode(@NotNull DBPDataSource dataSource, @NotNull Connection connection) throws SQLException {
        return null;
    }

    /**
     * Switches the server to manual commit for a driver that says manual commit already and so would send nothing. An open
     * transaction stays open.
     */
    default void enterManualCommit(@NotNull Connection connection) throws SQLException {
        throw new SQLFeatureNotSupportedException();
    }

    /**
     * What the driver already knows about the session's transaction, without a round trip and without starting one.
     * Must not throw.
     *
     * @return {@link DBCServerTransaction#NONE} (no transaction), a holding answer with
     * {@link DBCServerTransaction.Hold#ABORTED} (an error aborted it: a commit would roll it back), or null when the
     * driver cannot tell or the transaction is open and not aborted
     */
    @Nullable
    default DBCServerTransaction readDriverTransaction(@NotNull DBPDataSource dataSource, @NotNull Connection connection) {
        return null;
    }

    /**
     * Whether a COMMIT ends only the innermost of nested transactions here, and the server can be asked what is left
     * ({@link #isOpenAfterCommit}). No round trip.
     */
    default boolean commitMayLeaveTransaction(@NotNull DBPDataSource dataSource) {
        return false;
    }

    /**
     * Whether the session still has a transaction after a COMMIT statement of the user. Asked only where
     * {@link #commitMayLeaveTransaction}. Must not start a transaction.
     */
    default boolean isOpenAfterCommit(@NotNull DBPDataSource dataSource, @NotNull Connection connection) throws SQLException {
        return false;
    }

    /**
     * What a statement adds to a transaction that has run no query yet, if it runs none itself ({@link JDBCTransactionStart}).
     * No round trip. Must not throw.
     *
     * @param query the whole text sent
     * @return null when it may run a query, or it is not known
     */
    @Nullable
    default JDBCTransactionStart.Step readBeforeFirstQuery(@NotNull DBPDataSource dataSource, @NotNull String query) {
        return null;
    }

    /**
     * {@link #readDriverTransaction} through the data source's dialect, without throwing.
     *
     * @return the answer, or null when the dialect or the driver cannot tell
     */
    @Nullable
    static DBCServerTransaction readDriver(@NotNull DBPDataSource dataSource, @NotNull Connection connection) {
        if (!(dataSource.getSQLDialect() instanceof JDBCTransactionProbe probe)) {
            return null;
        }
        try {
            return probe.readDriverTransaction(dataSource, connection);
        } catch (Throwable e) {
            Log.getLog(JDBCTransactionProbe.class).debug("Can't read the driver's transaction state: " + e.getMessage());
            return null;
        }
    }

    /**
     * Whether the driver knows that an error aborted the session's transaction (a commit would end it with a rollback).
     * False when it cannot tell.
     */
    static boolean isAborted(@NotNull DBPDataSource dataSource, @NotNull Connection connection) {
        DBCServerTransaction state = readDriver(dataSource, connection);
        return state != null && state.holds().contains(DBCServerTransaction.Hold.ABORTED);
    }

    /**
     * The failure of a commit that was not sent because the transaction is aborted ({@link #isAborted}). No SQL state:
     * PostgreSQL's 25P02 would send the error to the execution recovery, which ends an aborted transaction.
     */
    @NotNull
    static SQLException abortedCommitError() {
        return new SQLException(DBCTransactionProbe.ABORTED_COMMIT_MESSAGE);
    }

    /**
     * Asks through the data source's dialect, without throwing.
     *
     * @return the answer ({@link DBCServerTransaction#FAILED} when the question failed), or null when the database has no probe
     */
    @Nullable
    static DBCServerTransaction probe(@NotNull DBPDataSource dataSource, @NotNull Connection connection) {
        SQLDialect dialect = dataSource.getSQLDialect();
        if (!(dialect instanceof JDBCTransactionProbe probe)) {
            return null;
        }
        JDBCTransactionStart start = JDBCTransactionStart.get(dataSource, connection);
        if (start != null) {
            // The question would be the transaction's first query
            return start.getServerTransaction();
        }
        try {
            return probe.probeTransaction(dataSource, connection);
        } catch (Throwable e) {
            Log.getLog(JDBCTransactionProbe.class).debug("Can't ask " + dataSource.getContainer().getName()
                + " about the session's transaction: " + e.getMessage());
            return DBCServerTransaction.FAILED;
        }
    }
}
