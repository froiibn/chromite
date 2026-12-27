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
package com.seizia.chromite.model.ai.tools;

import com.seizia.chromite.Log;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * 진단 도구 한 번이 잠금을 기다리는 시간의 한도.
 *
 * 설계: SQL Server의 메타데이터 함수({@code OBJECT_ID}, {@code OBJECT_NAME})와 인덱스 통계 뷰, PostgreSQL의 크기 함수는 다른 세션이 커밋하지 않은
 * DDL로 잠근 객체에서 그 트랜잭션이 끝날 때까지 기다린다. 막힌 서버를 진단하려고 부른 도구가 함께 멈추므로 한도를 두고, 넘으면 그 부분을
 * "확인하지 못했다"로 알린다. MySQL·MariaDB·Oracle의 도구 질의는 그런 잠금을 기다리지 않아 두지 않는다.
 * <ul>
 *     <li>SQL Server는 세션 설정이라 끝날 때 전 값으로 되돌린다.</li>
 *     <li>PostgreSQL은 {@code set_config(.., true)}로 도구의 트랜잭션 안에서만 바꾸고, 열린 에이전트 트랜잭션이 이어질 수 있어 역시 되돌린다.
 *     자동 커밋이면 문장마다 트랜잭션이 끝나 듣지 않으므로 두지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 900, docs/chromite/swing-admin-tools.md "DDL 잠금 뒤의 읽기")
 */
final class LockWaitLimit implements AutoCloseable {

    private static final Log log = Log.getLog(LockWaitLimit.class);

    private static final int MILLIS = 3000;
    // SQL Server: the lock request time out period was exceeded
    private static final int SQLSERVER_LOCK_TIMEOUT = 1222;
    // PostgreSQL lock_not_available
    private static final String POSTGRES_LOCK_TIMEOUT = "55P03"; //$NON-NLS-1$

    static final String REASON = "another session holds a lock on an object this reads (usually a schema change that is not committed): gave up after " +
        MILLIS / 1000 + " s. getBlockingChain and listOpenTransactions show the session";

    private final Connection connection;
    @Nullable
    private final String restore;
    @Nullable
    private final String restoreValue;

    private LockWaitLimit(@NotNull Connection connection, @Nullable String restore, @Nullable String restoreValue) {
        this.connection = connection;
        this.restore = restore;
        this.restoreValue = restoreValue;
    }

    @NotNull
    static LockWaitLimit set(@NotNull Connection connection, @NotNull DbFamily family) throws SQLException {
        if (family == DbFamily.SQLSERVER) {
            String previous = read(connection, "SELECT @@LOCK_TIMEOUT"); //$NON-NLS-1$
            if (previous != null) {
                execute(connection, "SET LOCK_TIMEOUT " + MILLIS); //$NON-NLS-1$
                return new LockWaitLimit(connection, "SET LOCK_TIMEOUT " + previous, null); //$NON-NLS-1$
            }
        } else if (family == DbFamily.POSTGRESQL && !connection.getAutoCommit()) {
            // Not on every server with the PostgreSQL protocol; current_setting fails for an unknown name
            String previous = read(connection, "SELECT setting FROM pg_catalog.pg_settings WHERE name = 'lock_timeout'"); //$NON-NLS-1$
            if (previous != null) {
                LockWaitLimit limit = new LockWaitLimit(connection, "SELECT pg_catalog.set_config('lock_timeout', ?, true)", previous); //$NON-NLS-1$
                limit.apply(String.valueOf(MILLIS));
                return limit;
            }
        }
        return new LockWaitLimit(connection, null, null);
    }

    /**
     * Whether a statement failed because it waited too long for a lock.
     */
    static boolean isExceeded(@NotNull SQLException e) {
        return e.getErrorCode() == SQLSERVER_LOCK_TIMEOUT || POSTGRES_LOCK_TIMEOUT.equals(e.getSQLState());
    }

    @Override
    public void close() {
        if (restore == null) {
            return;
        }
        try {
            apply(restoreValue);
        } catch (SQLException e) {
            // The session or its transaction is gone, and the setting with it
            log.debug("Error restoring the lock timeout", e);
        }
    }

    private void apply(@Nullable String value) throws SQLException {
        if (value == null) {
            execute(connection, restore);
            return;
        }
        try (PreparedStatement statement = connection.prepareStatement(restore)) {
            statement.setString(1, value);
            statement.execute();
        }
    }

    private static void execute(@NotNull Connection connection, @NotNull String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    @Nullable
    private static String read(@NotNull Connection connection, @NotNull String sql) throws SQLException {
        try (Statement statement = connection.createStatement(); ResultSet resultSet = statement.executeQuery(sql)) {
            return resultSet.next() ? resultSet.getString(1) : null;
        }
    }
}
