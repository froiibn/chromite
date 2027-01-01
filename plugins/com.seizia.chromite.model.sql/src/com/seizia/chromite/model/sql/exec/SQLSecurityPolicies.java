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

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBDatabaseException;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.model.struct.rdb.DBSSchema;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The policies that hide rows or refuse changes of the tables and views of a schema: security policies of SQL Server, VPD policies of
 * Oracle. For who compares two schemas.
 *
 * 설계:
 * <ul>
 *     <li>{@link SQLRowSecurity}는 표 하나에 행을 숨길 수 있는지만 답하고, 이것은 스키마 전체의 정책을 글로 준다. 표마다 묻지 않고 질의 하나로 읽는다.</li>
 *     <li>SQL Server의 정책은 데이터베이스의 정책을 볼 권한이 있는 로그인에게만 모두 보인다. 그 권한을 같은 질의로 묻고, 없으면 보이는 것만 담고
 *     {@link #complete}가 거짓이다. 없는 정책과 보이지 않는 정책은 구별할 수 없다.</li>
 *     <li>Oracle은 로그인이 쓸 수 있는 개체의 정책을 보인다({@code ALL_POLICIES}). 카탈로그만 볼 수 있는 로그인은 개체가 보여도 정책이 빠지므로,
 *     볼 수 있으면 {@code DBA_POLICIES}를 읽는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2027-01-02 최초 작성 (작업 1400, docs/chromite/schema-compare.md "SQL Server와 Oracle의 보안 정책")
 *
 * @param complete whether the login sees all policies
 * @param policies the policies of each table or view that has any, by its name
 */
public record SQLSecurityPolicies(boolean complete, @NotNull Map<String, List<Policy>> policies) {

    public static final SQLSecurityPolicies NONE = new SQLSecurityPolicies(true, Map.of());

    /**
     * @param text what it does to the table or view, without its name
     */
    public record Policy(@NotNull String name, boolean enabled, @NotNull String text) {
    }

    /**
     * The policies of a table or view, in the order of their names.
     */
    @NotNull
    public List<Policy> getPolicies(@NotNull DBSObject table) {
        return policies.getOrDefault(table.getName(), List.of());
    }

    /**
     * Reads those of a schema. Other databases than these two get no query.
     */
    @NotNull
    public static SQLSecurityPolicies read(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject schema) throws DBException {
        DBPDataSource dataSource = schema.getDataSource();
        if (dataSource == null || !(schema instanceof DBSSchema)) {
            return NONE;
        }
        String dialectId = dataSource.getSQLDialect().getDialectId();
        if (!"sqlserver".equals(dialectId) && !"oracle".equals(dialectId)) {
            return NONE;
        }
        try (DBCSession session = DBUtils.openMetaSession(monitor, schema, "Read security policies of the schema")) {
            if (!(session instanceof Connection connection)) {
                return NONE;
            }
            return "oracle".equals(dialectId) ? readOracle(connection, dataSource, schema.getName())
                : readSQLServer(connection, DBUtils.getParentOfType(DBSCatalog.class, schema), schema.getName());
        } catch (SQLException e) {
            throw new DBDatabaseException(e, dataSource);
        }
    }

    @NotNull
    private static SQLSecurityPolicies readSQLServer(@NotNull Connection connection, @Nullable DBSCatalog database, @NotNull String schema)
        throws SQLException {
        // Not before SQL Server 2016
        if (readNumber(connection, "SELECT CASE WHEN OBJECT_ID(N'sys.security_policies') IS NULL THEN 0 ELSE 1 END") == 0) {
            return NONE;
        }
        String catalog = database == null ? "" : SQLRowSecurity.bracket(database.getName()) + ".";
        boolean complete = false;
        Map<String, Map<String, PolicyParts>> tables = new HashMap<>();
        try (PreparedStatement statement = connection.prepareStatement("SELECT d.visible, t.* FROM (SELECT"
            + " CASE WHEN HAS_PERMS_BY_NAME(n.name, 'DATABASE', 'VIEW DEFINITION') = 1"
            + " OR HAS_PERMS_BY_NAME(n.name, 'DATABASE', 'ALTER ANY SECURITY POLICY') = 1 THEN 1 ELSE 0 END AS visible"
            + " FROM (SELECT QUOTENAME(COALESCE(?, DB_NAME())) AS name) n) d"
            + " LEFT JOIN (SELECT o.name AS table_name, ys.name AS policy_schema, y.name AS policy_name, y.is_enabled,"
            + " p.predicate_type_desc, p.operation_desc, p.predicate_definition"
            + " FROM " + catalog + "sys.security_predicates p"
            + " JOIN " + catalog + "sys.security_policies y ON y.object_id = p.object_id"
            + " JOIN " + catalog + "sys.schemas ys ON ys.schema_id = y.schema_id"
            + " JOIN " + catalog + "sys.objects o ON o.object_id = p.target_object_id"
            + " JOIN " + catalog + "sys.schemas s ON s.schema_id = o.schema_id WHERE s.name = ?) t ON 1 = 1"
            + " ORDER BY t.table_name, t.policy_schema, t.policy_name, t.predicate_type_desc DESC, t.operation_desc, t.predicate_definition")) {
            statement.setString(1, database == null ? null : database.getName());
            statement.setString(2, schema);
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    complete = resultSet.getInt("visible") == 1;
                    String table = resultSet.getString("table_name");
                    if (table == null) {
                        continue;
                    }
                    String operation = resultSet.getString("operation_desc");
                    String definition = resultSet.getString("predicate_definition");
                    // A policy that is seen without its definition
                    complete &= definition != null;
                    addPart(tables, table, resultSet.getString("policy_schema") + "." + resultSet.getString("policy_name"),
                        resultSet.getBoolean("is_enabled"), resultSet.getString("predicate_type_desc") + " PREDICATE "
                            + Objects.requireNonNullElse(definition, "?") + (operation == null ? "" : " " + operation));
                }
            }
        }
        return new SQLSecurityPolicies(complete, getPolicies(tables));
    }

    @NotNull
    private static SQLSecurityPolicies readOracle(@NotNull Connection connection, @NotNull DBPDataSource dataSource, @NotNull String schema)
        throws SQLException {
        String prefix = readNumber(connection, "SELECT COUNT(*) FROM SYS.ALL_VIEWS"
            + " WHERE OWNER = 'SYS' AND VIEW_NAME IN ('DBA_POLICIES', 'DBA_SEC_RELEVANT_COLS')") == 2 ? "SYS.DBA_" : "SYS.ALL_";
        Map<String, Map<String, PolicyParts>> tables = new HashMap<>();
        try (PreparedStatement statement = connection.prepareStatement("SELECT p.OBJECT_NAME, p.POLICY_GROUP, p.POLICY_NAME, p.PF_OWNER, p.PACKAGE,"
            + " p.FUNCTION, p.SEL, p.INS, p.UPD, p.DEL, p.IDX, p.CHK_OPTION, p.ENABLE, c.SEC_REL_COLUMN, c.COLUMN_OPTION"
            + " FROM " + prefix + "POLICIES p LEFT JOIN " + prefix + "SEC_RELEVANT_COLS c ON c.OBJECT_OWNER = p.OBJECT_OWNER"
            + " AND c.OBJECT_NAME = p.OBJECT_NAME AND c.POLICY_GROUP = p.POLICY_GROUP AND c.POLICY_NAME = p.POLICY_NAME"
            + " WHERE p.OBJECT_OWNER = ? ORDER BY p.OBJECT_NAME, p.POLICY_GROUP, p.POLICY_NAME, c.SEC_REL_COLUMN")) {
            statement.setString(1, schema);
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    String group = resultSet.getString("POLICY_GROUP");
                    String name = resultSet.getString("POLICY_NAME");
                    String column = resultSet.getString("SEC_REL_COLUMN");
                    String table = resultSet.getString("OBJECT_NAME");
                    if (!"SYS_DEFAULT".equals(group)) {
                        name = group + "." + name;
                    }
                    if (!tables.containsKey(table) || !tables.get(table).containsKey(name)) {
                        addPart(tables, table, name, "YES".equals(resultSet.getString("ENABLE")), getOracleText(dataSource, resultSet));
                    }
                    if (column != null) {
                        // With ALL_ROWS the policy hides the values of the columns, not the rows
                        addPart(tables, table, name, true, "COLUMN " + DBUtils.getQuotedIdentifier(dataSource, column)
                            + ("ALL_ROWS".equals(resultSet.getString("COLUMN_OPTION")) ? " ALL_ROWS" : ""));
                    }
                }
            }
        }
        return new SQLSecurityPolicies(true, getPolicies(tables));
    }

    @NotNull
    private static String getOracleText(@NotNull DBPDataSource dataSource, @NotNull ResultSet resultSet) throws SQLException {
        List<String> function = new ArrayList<>();
        for (String column : List.of("PF_OWNER", "PACKAGE", "FUNCTION")) {
            String name = resultSet.getString(column);
            if (name != null) {
                function.add(DBUtils.getQuotedIdentifier(dataSource, name));
            }
        }
        Map<String, String> columns = new LinkedHashMap<>();
        columns.put("SEL", "SELECT");
        columns.put("INS", "INSERT");
        columns.put("UPD", "UPDATE");
        columns.put("DEL", "DELETE");
        columns.put("IDX", "INDEX");
        List<String> statements = new ArrayList<>();
        for (Map.Entry<String, String> column : columns.entrySet()) {
            if ("YES".equals(resultSet.getString(column.getKey()))) {
                statements.add(column.getValue());
            }
        }
        return String.join(".", function) + " FOR " + String.join("/", statements)
            + ("YES".equals(resultSet.getString("CHK_OPTION")) ? " WITH CHECK" : "");
    }

    private record PolicyParts(boolean enabled, @NotNull List<String> texts) {
    }

    private static void addPart(
        @NotNull Map<String, Map<String, PolicyParts>> tables,
        @NotNull String table,
        @NotNull String policy,
        boolean enabled,
        @NotNull String text
    ) {
        tables.computeIfAbsent(table, t -> new LinkedHashMap<>())
            .computeIfAbsent(policy, p -> new PolicyParts(enabled, new ArrayList<>())).texts().add(text);
    }

    @NotNull
    private static Map<String, List<Policy>> getPolicies(@NotNull Map<String, Map<String, PolicyParts>> tables) {
        Map<String, List<Policy>> result = new HashMap<>();
        tables.forEach((table, policies) -> result.put(table, policies.entrySet().stream()
            .map(policy -> new Policy(policy.getKey(), policy.getValue().enabled(), String.join(", ", policy.getValue().texts()))).toList()));
        return result;
    }

    private static int readNumber(@NotNull Connection connection, @NotNull String sql) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql); ResultSet resultSet = statement.executeQuery()) {
            return resultSet.next() ? resultSet.getInt(1) : 0;
        }
    }
}
