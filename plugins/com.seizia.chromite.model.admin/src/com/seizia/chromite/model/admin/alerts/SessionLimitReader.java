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

import com.seizia.chromite.ext.mysql.model.MySQLDataSource;
import com.seizia.chromite.ext.oracle.model.OracleDataSource;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.ext.postgresql.model.impls.PostgreServerPostgreSQL;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.SQLException;
import java.util.Set;

/**
 * Reads how many sessions a server has and how many it takes, one subclass per database.
 *
 * 설계: 보통 로그인이 새 세션을 열지 못하게 되는 때를 말해야 하므로, 서버가 자기나 관리자를 위해 잡아 둔 자리는 한도에서 뺀다.
 * <ul>
 *     <li>PostgreSQL 10 이상: 클라이언트 세션과 {@code max_connections}에서 관리자 몫을 뺀 수. 서버의 작업과 복제는 자리가 따로 있어 세지 않는다.
 *     권한이 없는 로그인에게는 다른 세션의 {@code backend_type}이 비어 보여, 데이터베이스와 사용자가 있는 세션을 센다(병렬 작업이 잠깐 섞일 수 있다).</li>
 *     <li>Oracle 11g 이상: 한도가 둘이라 더 찬 쪽. {@code processes}는 인스턴스 전체의 한도이고 백그라운드 프로세스의 자리를 뺀다. PDB에서는 다른
 *     컨테이너의 프로세스가 보이지 않아 실제보다 적게 셀 수 있지만 많게 세지는 않는다. {@code sessions}는 PDB마다 정할 수 있고 그 PDB의 사용자
 *     세션만 센다. {@code V$RESOURCE_LIMIT}은 PDB에서 비어 있어 쓰지 않는다.</li>
 *     <li>MySQL, MariaDB: {@code Threads_connected}와 {@code max_connections}.</li>
 *     <li>SQL Server: 두지 않는다. 한도가 32767이라 그 전에 다른 자원이 모자란다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 816, docs/chromite/server-alerts.md)
 */
abstract class SessionLimitReader {

    record Usage(long used, long limit) {

        boolean isAtLeast(int percent) {
            return used * 100 >= percent * limit;
        }
    }

    /**
     * @return null when the alert is not offered for this database
     */
    @Nullable
    static SessionLimitReader create(@NotNull DBPDataSource dataSource) {
        if (dataSource instanceof PostgreDataSource postgre
            && postgre.getServerType() instanceof PostgreServerPostgreSQL && postgre.isServerVersionAtLeast(10, 0)) {
            return new Postgre();
        } else if (dataSource instanceof OracleDataSource oracle && oracle.isServerVersionAtLeast(11, 0)) {
            return new Oracle();
        } else if (dataSource instanceof MySQLDataSource) {
            return new MySQL();
        }
        return null;
    }

    /**
     * The statement that gives the login the right this reader needs, or null when it has it.
     */
    @Nullable
    String findMissingRight(@NotNull JDBCSession session) throws SQLException {
        return null;
    }

    /**
     * @return null when the server has no limit
     */
    @Nullable
    abstract Usage read(@NotNull JDBCSession session) throws SQLException;

    /**
     * @param query gives the used number and the limit; with several rows the fullest counts
     */
    @Nullable
    private static Usage read(@NotNull JDBCSession session, @NotNull String query) throws SQLException {
        Usage fullest = null;
        try (JDBCPreparedStatement dbStat = session.prepareStatement(query);
             JDBCResultSet dbResult = dbStat.executeQuery()) {
            while (dbResult.next()) {
                Usage usage = new Usage(dbResult.getLong(1), dbResult.getLong(2));
                if (usage.limit() > 0 && (fullest == null || usage.used() * fullest.limit() > fullest.used() * usage.limit())) {
                    fullest = usage;
                }
            }
        }
        return fullest;
    }

    private static final class Postgre extends SessionLimitReader {

        // reserved_connections is new in PostgreSQL 16
        private static final String QUERY =
            "SELECT count(*), current_setting('max_connections')::int - current_setting('superuser_reserved_connections')::int\n" +
            "- COALESCE(current_setting('reserved_connections', true)::int, 0)\n" +
            "FROM pg_catalog.pg_stat_activity WHERE backend_type = 'client backend'\n" +
            "OR backend_type IS NULL AND datid IS NOT NULL AND usesysid IS NOT NULL"; //$NON-NLS-1$

        @Nullable
        @Override
        Usage read(@NotNull JDBCSession session) throws SQLException {
            return SessionLimitReader.read(session, QUERY);
        }
    }

    private static final class Oracle extends SessionLimitReader {

        private static final String QUERY =
            "SELECT p.PROCESSES - p.BACKGROUNDS, TO_NUMBER(v.VALUE) - p.BACKGROUNDS\n" +
            "FROM (SELECT COUNT(*) AS PROCESSES, COUNT(BACKGROUND) AS BACKGROUNDS FROM V$PROCESS) p, V$PARAMETER v WHERE v.NAME = 'processes'\n" +
            "UNION ALL\n" +
            "SELECT s.SESSIONS, TO_NUMBER(v.VALUE)\n" +
            "FROM (SELECT COUNT(*) AS SESSIONS FROM V$SESSION WHERE TYPE = 'USER') s, V$PARAMETER v WHERE v.NAME = 'sessions'"; //$NON-NLS-1$

        // ORA-00942 table or view does not exist, ORA-01031 insufficient privileges
        private static final Set<Integer> REFUSED = Set.of(942, 1031);

        @Nullable
        @Override
        String findMissingRight(@NotNull JDBCSession session) throws SQLException {
            try {
                read(session);
                return null;
            } catch (SQLException e) {
                if (!REFUSED.contains(e.getErrorCode())) {
                    throw e;
                }
                return ServerAlertCheck.getOracleGrant(session);
            }
        }

        @Nullable
        @Override
        Usage read(@NotNull JDBCSession session) throws SQLException {
            return SessionLimitReader.read(session, QUERY);
        }
    }

    private static final class MySQL extends SessionLimitReader {

        // The table with the status differs between MySQL and MariaDB, the statement does not
        private static final String USED_QUERY = "SHOW GLOBAL STATUS LIKE 'Threads_connected'"; //$NON-NLS-1$
        private static final String LIMIT_QUERY = "SELECT @@global.max_connections"; //$NON-NLS-1$

        @Nullable
        @Override
        Usage read(@NotNull JDBCSession session) throws SQLException {
            long used = readNumber(session, USED_QUERY, 2);
            long limit = readNumber(session, LIMIT_QUERY, 1);
            // TiDB, which speaks the same protocol, has 0 for no limit
            return limit <= 0 ? null : new Usage(used, limit);
        }

        private static long readNumber(@NotNull JDBCSession session, @NotNull String query, int column) throws SQLException {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(query);
                 JDBCResultSet dbResult = dbStat.executeQuery()) {
                return dbResult.next() ? dbResult.getLong(column) : 0;
            }
        }
    }
}
