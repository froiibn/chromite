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
package com.seizia.chromite.model.admin.alerts;

import com.seizia.chromite.ext.mssql.model.SQLServerDataSource;
import com.seizia.chromite.ext.mysql.model.MySQLDataSource;
import com.seizia.chromite.ext.oracle.model.OracleDataSource;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.ext.postgresql.model.impls.PostgreServerPostgreSQL;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.admin.BlockingSessionLock;
import com.seizia.chromite.model.admin.ServerAdminProfile;
import com.seizia.chromite.model.admin.locks.DBAServerLock;
import com.seizia.chromite.model.admin.locks.DBAServerLockItem;
import com.seizia.chromite.model.admin.locks.DBAServerLockManager;
import com.seizia.chromite.model.admin.oracle.OracleBlockingLock;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads which sessions wait for a lock and how long, one subclass per database.
 *
 * 설계: 15초마다 도는 질의는 가벼운 것 하나({@link #readWaits})다. 문장 글과 개체 이름까지 읽는 잠금 탭의 질의({@link #readChains},
 * {@code AbstractBlockingLockManager})는 기준보다 오래 기다리는 세션이 있을 때만 보낸다. 그래서 알림과 잠금 탭이 같은 막는 세션을 가리킨다.
 * <ul>
 *     <li>SQL Server: 잠금 대기({@code LCK_M_*})만 본다. {@code blocking_session_id}는 래치 대기에도 있다. 권한이 없는 로그인은 오류 없이 자기
 *     세션만 받으므로 권한을 먼저 묻는다. 사용자가 관리하는 서버(엔진 1–4)만 본다. Azure SQL Database, Synapse, Managed Instance, Babelfish는
 *     확인하지 못했다.</li>
 *     <li>PostgreSQL 9.6 이상: 대기 시작은 14부터 {@code pg_locks.waitstart}다. 그 전에는 서버가 알려 주지 않아({@code state_change}는 문장의
 *     시작) 처음 본 때부터 잰다. 그래서 확인 간격만큼 늦을 수 있고 이르지는 않다.</li>
 *     <li>Oracle 11g 이상: 사용자 세션의 잠금 대기({@code enq:}, {@code library cache})만 본다. {@code BLOCKING_SESSION}은 로그 기록기를 기다리는
 *     커밋에도 있다. RAC는 {@code GV$SESSION}이다. Diagnostics·Tuning Pack이 필요한 뷰는 쓰지 않는다.</li>
 *     <li>MySQL, MariaDB: InnoDB의 행 잠금 대기. 메타데이터 잠금은 잠금 탭처럼 보지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 816, docs/chromite/server-alerts.md)
 */
abstract class BlockedSessionsReader {

    /**
     * @return null when the alert is not offered for this database
     */
    @Nullable
    static BlockedSessionsReader create(@NotNull DBPDataSource dataSource) {
        if (dataSource instanceof SQLServerDataSource sqlServer && sqlServer.supportsDatabaseFiles()) {
            return new SQLServer();
        } else if (dataSource instanceof PostgreDataSource postgre
            && postgre.getServerType() instanceof PostgreServerPostgreSQL && postgre.isServerVersionAtLeast(9, 6)) {
            return postgre.isServerVersionAtLeast(14, 0) ? new Postgre() : new PostgreWithoutWaitStart();
        } else if (dataSource instanceof OracleDataSource oracle && oracle.isServerVersionAtLeast(11, 0)) {
            return new Oracle();
        } else if (dataSource instanceof MySQLDataSource mySQL) {
            return new MySQL(mySQL);
        }
        return null;
    }

    /**
     * The statement that gives the login the right this reader needs, or null when it has it.
     */
    @Nullable
    abstract String findMissingRight(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile) throws DBException, SQLException;

    /**
     * The sessions that wait for a lock, by the key of the lock manager's rows, with the milliseconds they have waited.
     */
    @NotNull
    abstract Map<Long, Long> readWaits(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile) throws SQLException;

    /**
     * Whether a session is more than its number: on Oracle RAC the numbers of the instances overlap.
     */
    boolean isMultiInstance(@NotNull ServerAdminProfile profile) {
        return false;
    }

    /**
     * The blocking chains as the Locks tab reads them, by the key of the session.
     */
    @NotNull
    static Map<Long, BlockingSessionLock> readChains(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile) throws DBException {
        DBAServerLockManager<DBAServerLock, DBAServerLockItem> manager = profile.getLockManager();
        if (manager == null) {
            return Map.of();
        }
        Map<Long, BlockingSessionLock> chains = new LinkedHashMap<>();
        for (DBAServerLock lock : manager.getLocks(session, null).values()) {
            if (lock instanceof BlockingSessionLock blockingLock) {
                chains.put(blockingLock.getId(), blockingLock);
            }
        }
        return chains;
    }

    /**
     * Rows of a session number and its wait in milliseconds; a session with several waits counts with the longest.
     */
    @NotNull
    private static Map<Long, Long> readWaits(@NotNull JDBCSession session, @NotNull String query) throws SQLException {
        Map<Long, Long> waits = new LinkedHashMap<>();
        try (JDBCPreparedStatement dbStat = session.prepareStatement(query);
             JDBCResultSet dbResult = dbStat.executeQuery()) {
            while (dbResult.next()) {
                waits.merge(dbResult.getLong(1), dbResult.getLong(2), Math::max);
            }
        }
        return waits;
    }

    @NotNull
    private static String readText(@NotNull JDBCSession session, @NotNull String query) throws SQLException {
        try (JDBCPreparedStatement dbStat = session.prepareStatement(query);
             JDBCResultSet dbResult = dbStat.executeQuery()) {
            String text = dbResult.next() ? dbResult.getString(1) : null;
            return text == null ? "" : text; //$NON-NLS-1$
        }
    }

    /**
     * Whether the server refused the read with one of these error numbers.
     */
    private static boolean isRefused(@NotNull Throwable error, @NotNull Set<Integer> errorCodes) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sqlError && errorCodes.contains(sqlError.getErrorCode())) {
                return true;
            }
        }
        return false;
    }

    private static final class SQLServer extends BlockedSessionsReader {

        private static final String WAITS_QUERY =
            "SELECT session_id, wait_time FROM sys.dm_exec_requests\n" +
            "WHERE blocking_session_id <> 0 AND blocking_session_id <> session_id AND wait_type LIKE N'LCK[_]M[_]%'"; //$NON-NLS-1$
        // VIEW SERVER PERFORMANCE STATE: SQL Server 2022, null before
        private static final String RIGHTS_QUERY =
            "SELECT HAS_PERMS_BY_NAME(NULL, NULL, 'VIEW SERVER STATE'),\n" +
            "HAS_PERMS_BY_NAME(NULL, NULL, 'VIEW SERVER PERFORMANCE STATE'), QUOTENAME(ORIGINAL_LOGIN())"; //$NON-NLS-1$
        private static final Set<Integer> REFUSED = Set.of(297, 300);

        @Nullable
        @Override
        String findMissingRight(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile) throws DBException, SQLException {
            String login;
            boolean performanceState;
            try (JDBCPreparedStatement dbStat = session.prepareStatement(RIGHTS_QUERY);
                 JDBCResultSet dbResult = dbStat.executeQuery()) {
                dbResult.next();
                if (dbResult.getInt(1) == 1) {
                    return null;
                }
                performanceState = dbResult.getInt(2) == 1;
                login = dbResult.getString(3);
            }
            if (!performanceState) {
                return grant(login);
            }
            // The requests can be read; the connections of the blocking sessions need the security state on SQL Server 2022
            try {
                readChains(session, profile);
                return null;
            } catch (DBException e) {
                if (isRefused(e, REFUSED)) {
                    return grant(login);
                }
                throw e;
            }
        }

        @NotNull
        private static String grant(@NotNull String login) {
            return "USE master; GRANT VIEW SERVER STATE TO " + login + ";"; //$NON-NLS-1$ //$NON-NLS-2$
        }

        @NotNull
        @Override
        Map<Long, Long> readWaits(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile) throws SQLException {
            return BlockedSessionsReader.readWaits(session, WAITS_QUERY);
        }
    }

    private static class Postgre extends BlockedSessionsReader {

        private static final String WAITS_QUERY =
            "SELECT pid, CAST(EXTRACT(EPOCH FROM (pg_catalog.clock_timestamp() - pg_catalog.min(waitstart))) * 1000 AS bigint)\n" +
            "FROM pg_catalog.pg_locks WHERE NOT granted GROUP BY pid"; //$NON-NLS-1$

        /**
         * Every login reads the locks of all sessions and their users.
         */
        @Nullable
        @Override
        String findMissingRight(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile) {
            return null;
        }

        @NotNull
        @Override
        Map<Long, Long> readWaits(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile) throws SQLException {
            return BlockedSessionsReader.readWaits(session, WAITS_QUERY);
        }
    }

    private static final class PostgreWithoutWaitStart extends Postgre {

        // What tells one wait from the next one of the same process
        private static final String WAITS_QUERY =
            "SELECT pid, pg_catalog.concat_ws('/', pid, virtualtransaction, locktype, mode, database, relation, page, tuple,\n" +
            "virtualxid, transactionid, classid, objid, objsubid) FROM pg_catalog.pg_locks WHERE NOT granted"; //$NON-NLS-1$

        private Map<String, Long> firstSeen = new HashMap<>();

        @NotNull
        @Override
        Map<Long, Long> readWaits(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile) throws SQLException {
            long now = System.currentTimeMillis();
            Map<String, Long> seen = new HashMap<>();
            Map<Long, Long> waits = new LinkedHashMap<>();
            try (JDBCPreparedStatement dbStat = session.prepareStatement(WAITS_QUERY);
                 JDBCResultSet dbResult = dbStat.executeQuery()) {
                while (dbResult.next()) {
                    String wait = dbResult.getString(2);
                    long since = firstSeen.getOrDefault(wait, now);
                    seen.put(wait, since);
                    waits.merge(dbResult.getLong(1), now - since, Math::max);
                }
            }
            firstSeen = seen;
            return waits;
        }
    }

    private static final class Oracle extends BlockedSessionsReader {

        private static final String LOCK_WAITS =
            "WHERE BLOCKING_SESSION IS NOT NULL AND BLOCKING_SESSION_STATUS = 'VALID' AND TYPE = 'USER' AND STATE = 'WAITING'\n" +
            "AND (EVENT LIKE 'enq:%' OR EVENT LIKE 'library cache%')"; //$NON-NLS-1$
        private static final String WAITS_QUERY = "SELECT SID, WAIT_TIME_MICRO / 1000 FROM V$SESSION\n" + LOCK_WAITS; //$NON-NLS-1$
        private static final String RAC_WAITS_QUERY =
            "SELECT INST_ID, SID, WAIT_TIME_MICRO / 1000 FROM GV$SESSION\n" + LOCK_WAITS; //$NON-NLS-1$

        /**
         * Also finds out whether the database is RAC, which decides the views of the lock manager.
         */
        @Nullable
        @Override
        String findMissingRight(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile) throws SQLException {
            profile.checkAccess(session);
            if (profile.getAccess().canReadLocks()) {
                return null;
            }
            String login = readText(session, "SELECT USER FROM DUAL"); //$NON-NLS-1$
            return "GRANT SELECT_CATALOG_ROLE TO \"" + login + "\";"; //$NON-NLS-1$ //$NON-NLS-2$
        }

        @Override
        boolean isMultiInstance(@NotNull ServerAdminProfile profile) {
            DBAServerLockManager<?, ?> manager = profile.getLockManager();
            // The lock manager shows the instances only on RAC
            return manager != null && OracleBlockingLock.class.equals(manager.getLocksType());
        }

        @NotNull
        @Override
        Map<Long, Long> readWaits(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile) throws SQLException {
            if (!isMultiInstance(profile)) {
                return BlockedSessionsReader.readWaits(session, WAITS_QUERY);
            }
            Map<Long, Long> waits = new LinkedHashMap<>();
            try (JDBCPreparedStatement dbStat = session.prepareStatement(RAC_WAITS_QUERY);
                 JDBCResultSet dbResult = dbStat.executeQuery()) {
                while (dbResult.next()) {
                    waits.put(OracleBlockingLock.sessionKey(dbResult.getInt(1), dbResult.getLong(2)), dbResult.getLong(3));
                }
            }
            return waits;
        }
    }

    private static final class MySQL extends BlockedSessionsReader {

        private static final String WAITS_QUERY =
            "SELECT trx_mysql_thread_id, TIMESTAMPDIFF(SECOND, trx_wait_started, NOW()) * 1000\n" +
            "FROM information_schema.INNODB_TRX WHERE trx_state = 'LOCK WAIT'"; //$NON-NLS-1$
        // Database, table, column, privilege and routine access denied, and a view whose tables may not be read
        private static final Set<Integer> REFUSED = Set.of(1044, 1142, 1143, 1227, 1356, 1370);

        private final MySQLDataSource dataSource;

        MySQL(@NotNull MySQLDataSource dataSource) {
            this.dataSource = dataSource;
        }

        @Nullable
        @Override
        String findMissingRight(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile) throws DBException, SQLException {
            try {
                readWaits(session, profile);
                readChains(session, profile);
                return null;
            } catch (DBException | SQLException e) {
                if (!isRefused(e, REFUSED)) {
                    throw e;
                }
            }
            String account = quoteAccount(readText(session, "SELECT CURRENT_USER()")); //$NON-NLS-1$
            List<String> grants = new ArrayList<>();
            grants.add("GRANT PROCESS ON *.* TO " + account + ";"); //$NON-NLS-1$ //$NON-NLS-2$
            if (dataSource.supportsSysSchema()) {
                // The view that names the blocking session, and the functions in it
                grants.add("GRANT SELECT, EXECUTE ON sys.* TO " + account + ";"); //$NON-NLS-1$ //$NON-NLS-2$
                if (!dataSource.isMariaDB() && dataSource.isServerVersionAtLeast(8, 0)) {
                    grants.add("GRANT SELECT ON performance_schema.* TO " + account + ";"); //$NON-NLS-1$ //$NON-NLS-2$
                }
            }
            return String.join("\n", grants); //$NON-NLS-1$
        }

        /**
         * 'user'@'host' of CURRENT_USER(), which gives them without quotes. The host has no @, the user may.
         */
        @NotNull
        private static String quoteAccount(@NotNull String account) {
            int at = account.lastIndexOf('@');
            return at < 0 ? quote(account) : quote(account.substring(0, at)) + "@" + quote(account.substring(at + 1)); //$NON-NLS-1$
        }

        @NotNull
        private static String quote(@NotNull String name) {
            return "'" + name.replace("\\", "\\\\").replace("'", "''") + "'"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
        }

        @NotNull
        @Override
        Map<Long, Long> readWaits(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile) throws SQLException {
            return BlockedSessionsReader.readWaits(session, WAITS_QUERY);
        }
    }
}
