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
package com.seizia.chromite.model.sql.exec;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.model.struct.rdb.DBSSchema;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * The row security of a table, for what a copy of the table has to say.
 *
 * 설계:
 * <ul>
 *     <li>행 보안은 서버가 행을 말없이 빼는 기능이라, 복사한 행이 모자라도 오류가 없다. 그래서 읽기 전에 카탈로그에 묻는다.</li>
 *     <li>PostgreSQL은 이 로그인에게 적용되는지를 서버가 답한다({@code row_security_active}: 슈퍼유저, BYPASSRLS, FORCE가 없는 소유자는 아님).
 *     SQL Server와 Oracle은 정책의 함수가 정하므로 정책이 있으면 숨길 수 있다고 본다.</li>
 *     <li>SQL Server의 정책은 권한이 있어야 보인다. 권한이 없으면 정책이 없다고 하지 않고 알 수 없다고 한다({@link Hiding#UNKNOWN}).</li>
 *     <li>Agent의 도구는 객체 없이 연결과 이름만 가지므로 {@link Connection}으로 읽는다. 열린 트랜잭션에서 오류를 내지 않게, 기능이 없는 서버인지
 *     먼저 묻는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2027-01-02 최초 작성 (작업 1399, docs/chromite/swing-data-transfer.md "행 보안이 있는 테이블의 복사")
 *
 * @param enabled whether the table has row security that is switched on
 * @param hiding  whether it can hide rows from this login
 */
public record SQLRowSecurity(boolean enabled, @NotNull Hiding hiding) {

    private static final Log log = Log.getLog(SQLRowSecurity.class);

    private static final SQLRowSecurity NONE = new SQLRowSecurity(false, Hiding.NO);
    private static final SQLRowSecurity UNKNOWN = new SQLRowSecurity(false, Hiding.UNKNOWN);

    public enum Hiding {
        NO,
        POSSIBLE,
        UNKNOWN
    }

    /**
     * Reads it in a session of the object's database.
     */
    @NotNull
    public static SQLRowSecurity read(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject table) {
        DBPDataSource dataSource = table.getDataSource();
        if (dataSource == null || !isSupported(dataSource.getSQLDialect().getDialectId())) {
            return NONE;
        }
        DBSCatalog catalog = DBUtils.getParentOfType(DBSCatalog.class, table);
        DBSSchema schema = DBUtils.getParentOfType(DBSSchema.class, table);
        try (DBCSession session = DBUtils.openMetaSession(monitor, table, "Read row security")) {
            return session instanceof Connection connection
                ? read(connection, dataSource.getSQLDialect().getDialectId(), catalog == null ? null : catalog.getName(),
                    schema == null ? null : schema.getName(), table.getName())
                : NONE;
        } catch (DBException e) {
            log.debug("Can't read the row security of " + table.getName(), e);
            return UNKNOWN;
        }
    }

    /**
     * @param database null for the one of the connection
     * @param schema   null for the current one of the session
     */
    @NotNull
    public static SQLRowSecurity read(
        @NotNull Connection connection,
        @NotNull String dialectId,
        @Nullable String database,
        @Nullable String schema,
        @NotNull String table
    ) {
        try {
            return switch (dialectId) {
                case "postgresql" -> readPostgreSQL(connection, schema, table);
                case "sqlserver" -> readSQLServer(connection, database, schema, table);
                case "oracle" -> readOracle(connection, schema, table);
                default -> NONE;
            };
        } catch (SQLException e) {
            log.debug("Can't read the row security of " + table, e);
            return UNKNOWN;
        }
    }

    private static boolean isSupported(@NotNull String dialectId) {
        return switch (dialectId) {
            case "postgresql", "sqlserver", "oracle" -> true;
            default -> false;
        };
    }

    @NotNull
    private static SQLRowSecurity readPostgreSQL(@NotNull Connection connection, @Nullable String schema, @NotNull String table)
        throws SQLException {
        // Not in PostgreSQL before 9.5 and some of its relatives
        int[] server = readNumbers(connection, 1, "SELECT COUNT(*) FROM pg_catalog.pg_proc WHERE proname = 'row_security_active'");
        if (server == null || server[0] == 0) {
            return NONE;
        }
        int[] security = readNumbers(connection, 2, "SELECT CASE WHEN c.relrowsecurity THEN 1 ELSE 0 END,"
            + " CASE WHEN c.relrowsecurity AND pg_catalog.row_security_active(c.oid) THEN 1 ELSE 0 END"
            + " FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace"
            + " WHERE n.nspname = COALESCE(?, current_schema()) AND c.relname = ?", schema, table);
        return security == null ? NONE : new SQLRowSecurity(security[0] > 0, security[1] > 0 ? Hiding.POSSIBLE : Hiding.NO);
    }

    @NotNull
    private static SQLRowSecurity readSQLServer(
        @NotNull Connection connection,
        @Nullable String database,
        @Nullable String schema,
        @NotNull String table
    ) throws SQLException {
        // Not before SQL Server 2016
        int[] server = readNumbers(connection, 1,
            "SELECT CASE WHEN OBJECT_ID(N'sys.security_policies') IS NULL THEN 0 ELSE 1 END");
        if (server == null || server[0] == 0) {
            return NONE;
        }
        String catalog = database == null ? "" : bracket(database) + ".";
        String name = catalog + (schema == null ? (database == null ? "" : ".") : bracket(schema) + ".") + bracket(table);
        int[] security = readNumbers(connection, 3, "SELECT COUNT(p.predicate_type), COALESCE(SUM(CASE WHEN p.predicate_type = 0 THEN 1 ELSE 0 END), 0),"
            + " CASE WHEN HAS_PERMS_BY_NAME(d.name, 'DATABASE', 'VIEW DEFINITION') = 1"
            + " OR HAS_PERMS_BY_NAME(d.name, 'DATABASE', 'ALTER ANY SECURITY POLICY') = 1 THEN 1 ELSE 0 END"
            + " FROM (SELECT QUOTENAME(COALESCE(?, DB_NAME())) AS name) d"
            + " LEFT JOIN (SELECT p.predicate_type FROM " + catalog + "sys.security_predicates p"
            + " JOIN " + catalog + "sys.security_policies y ON y.object_id = p.object_id"
            + " WHERE p.target_object_id = OBJECT_ID(?) AND y.is_enabled = 1) p ON 1 = 1 GROUP BY d.name", database, name);
        if (security == null) {
            return UNKNOWN;
        }
        return new SQLRowSecurity(security[0] > 0,
            security[1] > 0 ? Hiding.POSSIBLE : security[2] > 0 ? Hiding.NO : Hiding.UNKNOWN);
    }

    @NotNull
    private static SQLRowSecurity readOracle(@NotNull Connection connection, @Nullable String schema, @NotNull String table)
        throws SQLException {
        int[] security = readNumbers(connection, 2, "SELECT COUNT(*), COUNT(CASE WHEN SEL = 'YES' THEN 1 END) FROM ALL_POLICIES"
            + " WHERE ENABLE = 'YES' AND OBJECT_OWNER = COALESCE(?, SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA')) AND OBJECT_NAME = ?",
            schema, table);
        return security == null ? NONE : new SQLRowSecurity(security[0] > 0, security[1] > 0 ? Hiding.POSSIBLE : Hiding.NO);
    }

    @NotNull
    private static String bracket(@NotNull String name) {
        return "[" + name.replace("]", "]]") + "]";
    }

    /**
     * @return the numbers of the first row, null when there is none
     */
    @Nullable
    private static int[] readNumbers(@NotNull Connection connection, int count, @NotNull String sql, @NotNull String... parameters)
        throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                statement.setString(i + 1, parameters[i]);
            }
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    return null;
                }
                int[] numbers = new int[count];
                for (int i = 0; i < count; i++) {
                    numbers[i] = resultSet.getInt(i + 1);
                }
                return numbers;
            }
        }
    }
}
