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

import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.model.SQLServerDataSource;
import com.seizia.chromite.ext.oracle.model.OracleDataSource;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.admin.mssql.SQLServerLockManager;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Reads how full the places are where a server keeps its data, one subclass per database.
 *
 * 설계:
 * <ul>
 *     <li>SQL Server 2012 이상(Azure SQL Database 등은 제외): 데이터베이스 파일이 있는 볼륨. 볼륨 하나에 파일이 여럿이어도 한 곳이다. 파일 목록은 {@code sys.master_files}가 아니라
 *     {@code sys.dm_io_virtual_file_stats}에서 읽는다: 볼륨을 읽는 것과 같은 권한으로 모든 파일이 보인다. {@code sys.master_files}는 권한이 모자라면
 *     오류 없이 행을 뺀다. Linux의 서버는 볼륨의 이름을 비워 주므로 크기가 같으면 한 볼륨으로 보고, 파일이 있는 폴더로 부른다.
 *     파일의 최대 크기({@code max_size})는 보지 않는다: 파일 안이 얼마나 찼는지는 데이터베이스마다 들어가 물어야 한다.</li>
 *     <li>Oracle 11g 이상: 영구 테이블스페이스. 지금 크기가 아니라 자동 확장으로 닿을 수 있는 최대와 견준다. {@code DBA_TABLESPACE_USAGE_METRICS}의 크기가
 *     그 값이고, 디스크의 빈 공간이 모자라면 거기까지다. {@code DBA_DATA_FILES}의 {@code MAXBYTES}만 보면 최대가 32TB인 파일이 작은 디스크에서 다 차도
 *     모르고, {@code DBA_FREE_SPACE}는 큰 사전에서 느리다.
 *     언두와 임시 테이블스페이스는 서버가 스스로 다시 쓰므로 차 있는 것이 보통이라 뺀다.</li>
 *     <li>PostgreSQL, MySQL, MariaDB: 두지 않는다. 서버가 디스크의 빈 공간을 SQL로 알려 주지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 816, docs/chromite/server-alerts.md)
 */
abstract class DiskSpaceReader {

    /**
     * @param size bytes the volume has, or the tablespace can have
     */
    record Place(@NotNull String name, boolean tablespace, long free, long size) {

        boolean isAtLeast(int percent) {
            return getUsedShare() * 100 >= percent;
        }

        double getUsedShare() {
            return (double) (size - free) / size;
        }
    }

    /**
     * @return null when the alert is not offered for this database
     */
    @Nullable
    static DiskSpaceReader create(@NotNull DBPDataSource dataSource) {
        if (dataSource instanceof SQLServerDataSource sqlServer && sqlServer.supportsDatabaseFiles()
            && sqlServer.isServerVersionAtLeast(SQLServerConstants.SQL_SERVER_2012_VERSION_MAJOR, 0)) {
            return new SQLServer(sqlServer);
        } else if (dataSource instanceof OracleDataSource oracle && oracle.isServerVersionAtLeast(11, 0)) {
            return new Oracle();
        }
        return null;
    }

    /**
     * The statement that gives the login the right this reader needs, or null when it has it.
     */
    @Nullable
    final String findMissingRight(@NotNull JDBCSession session) throws SQLException {
        try {
            read(session);
            return null;
        } catch (SQLException e) {
            String grant = findGrant(session, e.getErrorCode());
            if (grant == null) {
                throw e;
            }
            return grant;
        }
    }

    /**
     * @param errorCode why the server refused the query
     * @return null when the reason was not a missing right
     */
    @Nullable
    protected abstract String findGrant(@NotNull JDBCSession session, int errorCode) throws SQLException;

    /**
     * Name, free bytes and size in bytes.
     */
    @NotNull
    protected abstract String getQuery();

    protected abstract boolean isTablespaces();

    /**
     * The places, the fullest first.
     */
    @NotNull
    final List<Place> read(@NotNull JDBCSession session) throws SQLException {
        List<Place> places = new ArrayList<>();
        try (JDBCPreparedStatement dbStat = session.prepareStatement(getQuery());
             JDBCResultSet dbResult = dbStat.executeQuery()) {
            while (dbResult.next()) {
                String name = dbResult.getString(1);
                long size = dbResult.getLong(3);
                if (name != null && size > 0) {
                    places.add(new Place(name, isTablespaces(), Math.max(0, dbResult.getLong(2)), size));
                }
            }
        }
        places.sort(Comparator.comparingDouble(Place::getUsedShare).reversed());
        return places;
    }

    private static final class SQLServer extends DiskSpaceReader {

        // A volume that is read-only does not get fuller. Without a mount point, files whose volumes have the same size are
        // taken to be on one volume; if they are not, the one with less space counts
        private static final String QUERY =
            "SELECT COALESCE(n.mount, MIN(LEFT(m.physical_name, LEN(m.physical_name) - CHARINDEX('/', REVERSE(m.physical_name)))),\n" +
            "MIN(DB_NAME(f.database_id))), MIN(v.available_bytes), MAX(v.total_bytes)\n" +
            "FROM sys.dm_io_virtual_file_stats(NULL, NULL) f\n" +
            "CROSS APPLY sys.dm_os_volume_stats(f.database_id, f.file_id) v\n" +
            "CROSS APPLY (SELECT NULLIF(v.volume_mount_point, '') AS mount) n\n" +
            "LEFT JOIN sys.master_files m ON m.database_id = f.database_id AND m.file_id = f.file_id\n" +
            "WHERE COALESCE(v.is_read_only, 0) = 0\n" +
            "GROUP BY n.mount, CASE WHEN n.mount IS NULL THEN v.total_bytes END"; //$NON-NLS-1$

        // The user has no permission to perform this action; VIEW SERVER STATE permission was denied
        private static final Set<Integer> REFUSED = Set.of(297, 300);

        private final SQLServerDataSource dataSource;

        SQLServer(@NotNull SQLServerDataSource dataSource) {
            this.dataSource = dataSource;
        }

        @Nullable
        @Override
        protected String findGrant(@NotNull JDBCSession session, int errorCode) throws SQLException {
            return REFUSED.contains(errorCode) ? new SQLServerLockManager(dataSource).findMissingGrant(session) : null;
        }

        @NotNull
        @Override
        protected String getQuery() {
            return QUERY;
        }

        @Override
        protected boolean isTablespaces() {
            return false;
        }
    }

    private static final class Oracle extends DiskSpaceReader {

        // Both views are in blocks of the tablespace
        private static final String QUERY =
            "SELECT m.TABLESPACE_NAME, (m.TABLESPACE_SIZE - m.USED_SPACE) * t.BLOCK_SIZE, m.TABLESPACE_SIZE * t.BLOCK_SIZE\n" +
            "FROM DBA_TABLESPACE_USAGE_METRICS m JOIN DBA_TABLESPACES t ON t.TABLESPACE_NAME = m.TABLESPACE_NAME\n" +
            "WHERE t.CONTENTS = 'PERMANENT'"; //$NON-NLS-1$

        // ORA-00942 table or view does not exist, ORA-01031 insufficient privileges
        private static final Set<Integer> REFUSED = Set.of(942, 1031);

        @Nullable
        @Override
        protected String findGrant(@NotNull JDBCSession session, int errorCode) throws SQLException {
            return REFUSED.contains(errorCode) ? ServerAlertCheck.getOracleGrant(session) : null;
        }

        @NotNull
        @Override
        protected String getQuery() {
            return QUERY;
        }

        @Override
        protected boolean isTablespaces() {
            return true;
        }
    }
}
