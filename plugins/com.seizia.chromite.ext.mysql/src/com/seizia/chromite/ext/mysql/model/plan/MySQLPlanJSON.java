/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.ext.mysql.model.plan;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.mysql.model.MySQLDataSource;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.plan.DBCPlanCostNode;
import com.seizia.chromite.model.exec.plan.DBCPlanSourceFormat;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * MySQL JSON plan
 *
 * 변경 이력:
 * - 2026-12-27 EXPLAIN의 형식을 드라이버가 아니라 서버로 정함 (작업 824, docs/chromite/mysql-server-kind.md)
 */
public class MySQLPlanJSON extends MySQLPlanAbstract {

    private final String[] nodePropNames = new String[] {
        "ordering_operation", "grouping_operation", "nested_loop", "table",
        "attached_subqueries", "optimized_away_subqueries", "materialized_from_subquery", "duplicates_removal"
    };

    private static final Gson gson = new Gson();

    private List<MySQLPlanNodeJSON> rootNodes;
    private String jsonPlan;

    public MySQLPlanJSON(JDBCSession session, String query) throws DBCException {
        super((MySQLDataSource) session.getDataSource(), query);
        try (JDBCPreparedStatement dbStat = session.prepareStatement(getPlanQueryString())) {
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                List<MySQLPlanNodeJSON> nodes = new ArrayList<>();

                dbResult.next();
                jsonPlan = dbResult.getString(1);

                JsonObject planObject = gson.fromJson(jsonPlan, JsonObject.class);
                JsonObject queryBlock = planObject.getAsJsonObject("query_block");

                MySQLPlanNodeJSON rootNode = new MySQLPlanNodeJSON(null, "select", queryBlock);
/*
                for (Map.Entry<String, JsonElement> prop : queryBlock.entrySet()) {
                    JsonElement value = prop.getValue();
                    switch (prop.getKey()) {
                        case "select_id":
                            selectId = value.getAsLong();
                            break;
                        case "query_cost":
                            break;
                        case "message":
                            errorMessage = value.getAsString();
                            break;
                        default:
                            if (value instanceof JsonObject) {
                                MySQLPlanNodeJSON nodeJSON = new MySQLPlanNodeJSON(null, prop.getKey(), (JsonObject) value);
                                nodes.add(nodeJSON);
                            } else if (value instanceof JsonObject) {

                            }
                    }
                }
*/
                if (CommonUtils.isEmpty(rootNode.getNested()) && rootNode.getProperty("message") != null) {
                    throw new DBCException("Can't explain plan: " + rootNode.getProperty("message"));
                }
                nodes.add(rootNode);

                rootNodes = nodes;
            }
        } catch (SQLException e) {
            throw new DBCException(e, session.getExecutionContext());
        }
    }

    public MySQLPlanJSON(MySQLDataSource dataSource, String query, List<MySQLPlanNodeJSON> rootNodes) {
        super(dataSource, query);
        this.rootNodes = rootNodes;
    }

    @NotNull
    @Override
    public DBCPlanSourceFormat getPlanSourceDataFormat() {
        return DBCPlanSourceFormat.JSON;
    }

    @Nullable
    @Override
    public Object getPlanSourceData() {
        return jsonPlan;
    }

    @Nullable
    @Override
    public Object getPlanFeature(@NotNull String feature) {
        if (dataSource.isMariaDBServer()) {
            if (DBCPlanCostNode.FEATURE_PLAN_ROWS.equals(feature)) {
                return true;
            }
        } else {
            if (DBCPlanCostNode.FEATURE_PLAN_COST.equals(feature) ||
                DBCPlanCostNode.FEATURE_PLAN_ROWS.equals(feature)) {
                return true;
            }
        }
        return super.getPlanFeature(feature);
    }

    @NotNull
    @Override
    public String getQueryString() {
        return query;
    }

    @NotNull
    @Override
    public String getPlanQueryString() {
        return "EXPLAIN FORMAT=JSON " + query;
    }

    @NotNull
    @Override
    public List<MySQLPlanNodeJSON> getPlanNodes(@NotNull Map<String, Object> options) {
        return rootNodes;
    }

}
