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
package com.seizia.chromite.ext.cubrid.model.plan;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.plan.DBCPlanNode;
import com.seizia.chromite.model.exec.plan.DBCPlanSourceFormat;
import com.seizia.chromite.model.impl.plan.AbstractExecutionPlan;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * CUBRID execution plan read through the driver's {@code getQueryplan} ({@link CubridStatementProxy}).
 *
 * 설계: 계획을 읽는 문장은 세션의 감싼 문장이 아니라 드라이버의 문장이다(JDBC 밖의 {@code getQueryplan}을 부르기 위해). 감싼 문장이 아니어서
 * 세션이 닫아 주지 않으므로 계획을 읽은 뒤 성공해도 실패해도 여기서 닫는다. 닫기의 실패는 기록만 하고 읽은 계획이나 읽기 오류를 그대로 둔다.
 *
 * 변경 이력:
 * - 2026-12-22 Chromite: 계획마다 만든 드라이버 문장을 닫지 않던 것을 읽은 뒤 늘 닫음(결함 691, docs/chromite/model-fixes.md
 *   "CUBRID 실행 계획의 닫지 않은 문장")
 */
public class CubridPlanAnalyser extends AbstractExecutionPlan {

    private final List<CubridPlanNode> rootNodes = new ArrayList<>();
    private final String query;
    private final String planText;

    public CubridPlanAnalyser(@NotNull JDBCSession session, @NotNull String query)
            throws DBCException {
        this.query = query;
        try {
            Statement statement = session.getOriginal().createStatement();
            try {
                planText = CubridStatementProxy.getQueryplan(statement, query);
            } finally {
                DBUtils.closeSafely(statement);
            }
            List<CubridPlanNode> tempNode = new ArrayList<>();
            CubridPlanNode parent = new CubridPlanNode();
            long totalCost = 0;
            for (String fullText : planText.split("(?=Join graph segments)")) {
                if (CommonUtils.isNotEmpty(fullText)) {
                    CubridPlanNode node = new CubridPlanNode(fullText);
                    totalCost = totalCost + node.getCost();
                    tempNode.add(node);

                }
            }
            parent.setAllNestedNode(tempNode);
            parent.setCost(totalCost);
            rootNodes.add(parent);


        } catch (SQLException e) {
            throw new DBCException(e, session.getExecutionContext());
        }
    }

    @NotNull
    @Override
    public List<? extends DBCPlanNode> getPlanNodes(@NotNull Map<String, Object> options) {
        return rootNodes;
    }

    @NotNull
    @Override
    public String getQueryString() {
        return query;
    }

    @NotNull
    @Override
    public String getPlanQueryString() {
        return planText;
    }

    @NotNull
    @Override
    public DBCPlanSourceFormat getPlanSourceDataFormat() {
        return DBCPlanSourceFormat.TEXT;
    }

    @Nullable
    @Override
    public Object getPlanSourceData() {
        return planText;
    }
}