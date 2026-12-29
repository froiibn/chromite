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

import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.exec.DBCServerTransaction;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.Connection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * What a transaction holds before its first query, known from the statements sent instead of asked with a query.
 *
 * 설계: PostgreSQL은 앱이 보낸 SELECT도 사용자의 트랜잭션의 첫 질의로 센다. 그러면 뒤의 {@code SET TRANSACTION ISOLATION LEVEL}이 거절되고,
 * REPEATABLE READ의 스냅숏이 사용자의 첫 질의보다 먼저 잡힌다. 저장점으로 되돌려도 마찬가지다. 그래서 스냅숏을 잡지 않는 명령만 실행한 동안에는
 * 묻지 않고, 보낸 글에서 안 것으로 답한다. 어떤 명령이 그런지는 방언이 말한다({@link JDBCTransactionProbe#readBeforeFirstQuery}).
 * <ul>
 *     <li>트랜잭션이 없다는 말은 하지 않는다. 그것은 드라이버의 프로토콜 상태만 말한다.</li>
 *     <li>앱이 아는 문장이 트랜잭션을 연 것을 드라이버의 상태로 본 때만 시작하고, 모르는 문장, 오류, 저장점까지의 롤백, 세션을 거치지 않은
 *     쓰기({@link #forget})에서 끝난다. 끝나면 전처럼 서버에 묻는다.</li>
 *     <li>한 연결에 두 문장이 겹쳐 보내지면 뒤에 보낸 것만 남고, 둘 다 모르는 것으로 센다.</li>
 *     <li>드라이버의 연결마다 적는다. 다시 연결한 세션은 새 연결이라 아무것도 모르는 상태에서 시작하고, 연결로 묻는 모든 곳(쿼리 창, 유휴 트랜잭션 감시,
 *     Chromite Agent)이 같은 답을 받는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1139, docs/chromite/transactions.md "첫 질의 전의 트랜잭션")
 */
public final class JDBCTransactionStart {

    // A JDBCTransactionStart, or the Sending that decides it while its statement runs
    private static final Map<Connection, Object> states = Collections.synchronizedMap(new WeakHashMap<>());

    private final Set<DBCServerTransaction.Hold> holds;
    private final boolean placeChanged;

    private JDBCTransactionStart(@NotNull Set<DBCServerTransaction.Hold> holds, boolean placeChanged) {
        this.holds = holds;
        this.placeChanged = placeChanged;
    }

    /**
     * What one statement adds to a transaction without running a query in it.
     *
     * @param holds        what the transaction holds after it, as far as the statement tells
     * @param placeChanged whether it may change the session's current schema or user
     */
    public record Step(@NotNull Set<DBCServerTransaction.Hold> holds, boolean placeChanged) {
    }

    /**
     * A statement that is being sent. {@link #ended} must follow.
     */
    public static final class Sending {
        private final DBPDataSource dataSource;
        private final Connection connection;
        // Null: not known after the statement
        @Nullable
        private JDBCTransactionStart next;

        private Sending(@NotNull DBPDataSource dataSource, @NotNull Connection connection) {
            this.dataSource = dataSource;
            this.connection = connection;
        }

        public void ended(boolean succeeded) {
            // Nothing changes when another statement was sent or the transaction was forgotten meanwhile
            if (next != null && succeeded && isOpen(dataSource, connection)) {
                states.replace(connection, this, next);
            } else {
                states.remove(connection, this);
            }
        }
    }

    /**
     * Before a statement is sent. Until it ended the transaction counts as unknown.
     *
     * @param sql the whole text, null when it is not known
     */
    @NotNull
    public static Sending sending(@NotNull DBPDataSource dataSource, @NotNull Connection connection, @Nullable String sql) {
        Sending sending = new Sending(dataSource, connection);
        Object before = states.put(connection, sending);
        Step step = sql != null && !(before instanceof Sending) && dataSource.getSQLDialect() instanceof JDBCTransactionProbe probe
            ? probe.readBeforeFirstQuery(dataSource, sql) : null;
        if (step == null) {
            return sending;
        }
        DBCServerTransaction state = JDBCTransactionProbe.readDriver(dataSource, connection);
        if (state != null && state.kind() == DBCServerTransaction.Kind.NONE) {
            sending.next = new JDBCTransactionStart(step.holds(), step.placeChanged());
        } else if (state == null && before instanceof JDBCTransactionStart start) {
            Set<DBCServerTransaction.Hold> holds = EnumSet.noneOf(DBCServerTransaction.Hold.class);
            holds.addAll(start.holds);
            holds.addAll(step.holds());
            sending.next = new JDBCTransactionStart(holds, start.placeChanged || step.placeChanged());
        }
        return sending;
    }

    /**
     * Something that may run a query is sent on the connection past {@link #sending}, or the transaction ends or goes back to a
     * savepoint. Called before it.
     */
    public static void forget(@NotNull Connection connection) {
        states.remove(connection);
    }

    /**
     * The open transaction of the connection that has not run a query yet; null when there is none or it is not known.
     */
    @Nullable
    public static JDBCTransactionStart get(@NotNull DBPDataSource dataSource, @NotNull Connection connection) {
        return states.get(connection) instanceof JDBCTransactionStart start && isOpen(dataSource, connection) ? start : null;
    }

    /**
     * The answer the database would be asked for. More can be held than it says: settings and LISTEN end with a rollback too.
     */
    @NotNull
    public DBCServerTransaction getServerTransaction() {
        return DBCServerTransaction.holding(holds, false, true);
    }

    /**
     * Whether a statement of the transaction may have changed the session's current schema or user.
     */
    public boolean isPlaceChanged() {
        return placeChanged;
    }

    // Null: the driver says neither "none" nor "aborted"
    private static boolean isOpen(@NotNull DBPDataSource dataSource, @NotNull Connection connection) {
        return JDBCTransactionProbe.readDriver(dataSource, connection) == null;
    }
}
