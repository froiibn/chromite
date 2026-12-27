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
import com.seizia.chromite.model.admin.ServerAdminProfile;
import com.seizia.chromite.model.admin.mssql.SQLServerLockManager;
import com.seizia.chromite.model.admin.mysql.MySQLLockManager;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Reads the transactions of the server that have been open for some time, one subclass per database.
 *
 * 설계: 경과 시간은 서버가 자기 시계로 센다. 이 컴퓨터의 시계와 시간대는 다를 수 있다.
 * <ul>
 *     <li>SQL Server: 데이터를 바꾼 트랜잭션만, 처음 바꾼 때부터 센다({@code database_transaction_begin_time}은 첫 로그 기록의 시각이고 읽기만 한
 *     트랜잭션은 비어 있다). 자동 커밋을 끈 프로그램은 조회만 해도 트랜잭션을 열어 두는데, 그런 세션을 모두 알리면 쓸 수 없는 알림이 된다.</li>
 *     <li>PostgreSQL 10 이상: 조회만 한 트랜잭션도 본다. 열려 있는 동안 VACUUM이 지난 행을 지우지 못한다. 그 전 버전은 서버의 작업을 가려내는
 *     {@code backend_type}과 권한을 줄 역할({@code pg_read_all_stats})이 없다.</li>
 *     <li>Oracle 11g 이상: 언두를 쓴 트랜잭션({@code V$TRANSACTION}, RAC는 {@code GV$TRANSACTION}).</li>
 *     <li>MySQL, MariaDB: InnoDB의 트랜잭션. 서버의 복제 스레드({@code system user})는 뺀다. {@code trx_started}는 서버 운영 체제의 시간대로 나오고
 *     {@code NOW()}는 세션의 시간대라 둘을 바로 빼면 시간대만큼 틀린다. 그래서 지금 시각을 {@code SYSTEM} 시간대로 바꾸어 뺀다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 816, docs/chromite/server-alerts.md)
 * - 2026-12-27 MySQL의 지금 시각을 {@link MySQLLockManager#INNODB_NOW}로 함께 씀 (작업 834)
 */
abstract class LongTransactionsReader {

    /**
     * @param session what the server calls the session; on Oracle RAC with the instance
     * @param key     tells this transaction from any other of the server, also from a later one of the same session
     */
    record Transaction(@NotNull String session, @Nullable String login, @NotNull String key, long ageMillis) {
    }

    /**
     * @return null when the alert is not offered for this database
     */
    @Nullable
    static LongTransactionsReader create(@NotNull DBPDataSource dataSource) {
        if (dataSource instanceof SQLServerDataSource sqlServer && sqlServer.supportsDatabaseFiles()) {
            return new SQLServer(sqlServer);
        } else if (dataSource instanceof PostgreDataSource postgre
            && postgre.getServerType() instanceof PostgreServerPostgreSQL && postgre.isServerVersionAtLeast(10, 0)) {
            return new Postgre();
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
    abstract String findMissingRight(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile) throws SQLException;

    /**
     * The transactions open for at least that long, the oldest first.
     */
    @NotNull
    abstract List<Transaction> read(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile, int minSeconds) throws SQLException;

    /**
     * @param query gives session, login, start as text and age in seconds, and takes the least age
     */
    @NotNull
    private static List<Transaction> read(@NotNull JDBCSession session, @NotNull String query, int minSeconds) throws SQLException {
        List<Transaction> transactions = new ArrayList<>();
        try (JDBCPreparedStatement dbStat = session.prepareStatement(query)) {
            dbStat.setInt(1, minSeconds);
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                while (dbResult.next()) {
                    String id = dbResult.getString(1);
                    transactions.add(new Transaction(
                        id, dbResult.getString(2), id + "|" + dbResult.getString(3), dbResult.getLong(4) * 1000)); //$NON-NLS-1$
                }
            }
        }
        return transactions;
    }

    private static final class SQLServer extends LongTransactionsReader {

        private static final String QUERY =
            "SELECT session_id, login_name, CONVERT(varchar(30), begin_time, 121), DATEDIFF(SECOND, begin_time, SYSDATETIME())\n" +
            "FROM (SELECT s.session_id, s.login_name, MIN(d.database_transaction_begin_time) AS begin_time\n" +
            "FROM sys.dm_tran_session_transactions t\n" +
            "JOIN sys.dm_tran_database_transactions d ON d.transaction_id = t.transaction_id\n" +
            "JOIN sys.dm_exec_sessions s ON s.session_id = t.session_id\n" +
            "WHERE s.is_user_process = 1 AND d.database_transaction_begin_time IS NOT NULL\n" +
            "GROUP BY s.session_id, s.login_name, t.transaction_id) x\n" +
            "WHERE DATEDIFF(SECOND, begin_time, SYSDATETIME()) >= ? ORDER BY begin_time"; //$NON-NLS-1$

        // The user has no permission to perform this action; VIEW SERVER STATE permission was denied
        private static final Set<Integer> REFUSED = Set.of(297, 300);

        private final SQLServerDataSource dataSource;

        SQLServer(@NotNull SQLServerDataSource dataSource) {
            this.dataSource = dataSource;
        }

        /**
         * By the query itself: SQL Server 2022 allows it with a smaller right than the lock waits need.
         */
        @Nullable
        @Override
        String findMissingRight(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile) throws SQLException {
            try {
                read(session, profile, 0);
                return null;
            } catch (SQLException e) {
                String grant = REFUSED.contains(e.getErrorCode()) ? new SQLServerLockManager(dataSource).findMissingGrant(session) : null;
                if (grant == null) {
                    throw e;
                }
                return grant;
            }
        }

        @NotNull
        @Override
        List<Transaction> read(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile, int minSeconds) throws SQLException {
            return LongTransactionsReader.read(session, QUERY, minSeconds);
        }
    }

    private static final class Postgre extends LongTransactionsReader {

        private static final String QUERY =
            "SELECT pid, usename, CAST(EXTRACT(EPOCH FROM xact_start) AS text),\n" +
            "CAST(EXTRACT(EPOCH FROM (pg_catalog.clock_timestamp() - xact_start)) AS bigint)\n" +
            "FROM pg_catalog.pg_stat_activity WHERE backend_type = 'client backend'\n" +
            "AND EXTRACT(EPOCH FROM (pg_catalog.clock_timestamp() - xact_start)) >= ? ORDER BY xact_start"; //$NON-NLS-1$

        /**
         * Asked for: without the right the server gives the sessions of others with an empty start, and no error.
         */
        @Nullable
        @Override
        String findMissingRight(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile) throws SQLException {
            profile.checkAccess(session);
            return profile.getAccess().notice() == null ? null : "GRANT pg_read_all_stats TO " + //$NON-NLS-1$
                ServerAlertCheck.readText(session, "SELECT pg_catalog.quote_ident(current_user)") + ";"; //$NON-NLS-1$ //$NON-NLS-2$
        }

        @NotNull
        @Override
        List<Transaction> read(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile, int minSeconds) throws SQLException {
            return LongTransactionsReader.read(session, QUERY, minSeconds);
        }
    }

    private static final class Oracle extends LongTransactionsReader {

        private static final String COLUMNS =
            "s.USERNAME, TO_CHAR(t.START_DATE, 'YYYYMMDDHH24MISS'), ROUND((SYSDATE - t.START_DATE) * 86400)\n"; //$NON-NLS-1$
        private static final String CONDITION =
            "WHERE s.TYPE = 'USER' AND (SYSDATE - t.START_DATE) * 86400 >= ? ORDER BY t.START_DATE"; //$NON-NLS-1$
        private static final String QUERY = "SELECT s.SID, " + COLUMNS + //$NON-NLS-1$
            "FROM V$TRANSACTION t JOIN V$SESSION s ON s.SADDR = t.SES_ADDR\n" + CONDITION; //$NON-NLS-1$
        private static final String RAC_QUERY = "SELECT s.SID || '@' || s.INST_ID, " + COLUMNS + //$NON-NLS-1$
            "FROM GV$TRANSACTION t JOIN GV$SESSION s ON s.INST_ID = t.INST_ID AND s.SADDR = t.SES_ADDR\n" + CONDITION; //$NON-NLS-1$

        // ORA-00942 table or view does not exist, ORA-01031 insufficient privileges
        private static final Set<Integer> REFUSED = Set.of(942, 1031);

        /**
         * Also finds out whether the database is RAC, which decides the views.
         */
        @Nullable
        @Override
        String findMissingRight(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile) throws SQLException {
            profile.checkAccess(session);
            try {
                read(session, profile, 0);
                return null;
            } catch (SQLException e) {
                if (!REFUSED.contains(e.getErrorCode())) {
                    throw e;
                }
                return ServerAlertCheck.getOracleGrant(session);
            }
        }

        @NotNull
        @Override
        List<Transaction> read(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile, int minSeconds) throws SQLException {
            return LongTransactionsReader.read(session, ServerAlertCheck.isMultiInstance(profile) ? RAC_QUERY : QUERY, minSeconds);
        }
    }

    private static final class MySQL extends LongTransactionsReader {

        private static final String AGE =
            "TIMESTAMPDIFF(SECOND, t.trx_started, " + MySQLLockManager.INNODB_NOW + ")"; //$NON-NLS-1$
        // Thread 0: a prepared transaction that was found after a restart and belongs to no session
        private static final String QUERY =
            "SELECT t.trx_mysql_thread_id, p.USER, t.trx_started, " + AGE + "\n" +
            "FROM information_schema.INNODB_TRX t\n" +
            "LEFT JOIN information_schema.PROCESSLIST p ON p.ID = t.trx_mysql_thread_id\n" +
            "WHERE t.trx_mysql_thread_id <> 0 AND COALESCE(p.USER, '') <> 'system user' AND " + AGE + " >= ?\n" +
            "ORDER BY t.trx_started"; //$NON-NLS-1$

        private final MySQLDataSource dataSource;

        MySQL(@NotNull MySQLDataSource dataSource) {
            this.dataSource = dataSource;
        }

        @Nullable
        @Override
        String findMissingRight(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile) throws SQLException {
            return new MySQLLockManager(dataSource).findMissingProcessGrant(session);
        }

        @NotNull
        @Override
        List<Transaction> read(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile, int minSeconds) throws SQLException {
            return LongTransactionsReader.read(session, QUERY, minSeconds);
        }
    }
}
