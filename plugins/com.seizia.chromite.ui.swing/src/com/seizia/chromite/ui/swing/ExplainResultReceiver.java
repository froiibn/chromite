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
package com.seizia.chromite.ui.swing;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.data.DBDDataReceiver;
import com.seizia.chromite.model.exec.DBCAttributeMetaData;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatistics;
import com.seizia.chromite.model.sql.exec.SQLPlanResultReader;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLXML;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Result receiver of a connection that can read the plan out of a typed {@code EXPLAIN} ({@link SQLPlanResultReader}): the
 * result goes to the grid receiver as it is, and the plan in it to the Execution plan tab as well.
 *
 * 설계: 결과 표 수신기를 감싸기만 한다. 모든 호출을 먼저 그대로 넘기고, 계획 결과 집합일 때만 첫 열의 글을 한도까지 따로 모은다.
 * 여기서 난 오류는 어떤 것이든 디버그 로그에만 남긴다. 사용자는 문장의 결과를 받았고 계획 그림은 덤이라, 실행이 실패하거나 스크립트가 멈추면
 * 안 된다. 최대 행 수에 닿은 결과는 뒤가 잘렸을 수 있어 계획으로 읽지 않는다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1130, docs/chromite/swing-sql-editor-plus.md "직접 친 EXPLAIN의 계획")
 */
final class ExplainResultReceiver implements DBDDataReceiver {

    private static final Log log = Log.getLog(ExplainResultReceiver.class);

    private static final int MAX_PLAN_ROWS = 10_000;
    private static final int MAX_PLAN_LENGTH = 2_000_000;

    private final DBDDataReceiver gridReceiver;
    private final SQLPlanResultReader reader;
    private final String query;
    private final Consumer<ExecutionPlanView.Entry> planConsumer;
    private long maxRows;
    // The first column of a plan result set; null for any other one, and once it can't be a whole plan
    @Nullable
    private List<String> planValues;
    private int planLength;

    /**
     * @param planConsumer receives the plan in the job thread
     */
    ExplainResultReceiver(
        @NotNull DBDDataReceiver gridReceiver,
        @NotNull SQLPlanResultReader reader,
        @NotNull String query,
        @NotNull Consumer<ExecutionPlanView.Entry> planConsumer
    ) {
        this.gridReceiver = gridReceiver;
        this.reader = reader;
        this.query = query;
        this.planConsumer = planConsumer;
    }

    @Override
    public void fetchStart(@NotNull DBCSession session, @NotNull DBCResultSet resultSet, long offset, long maxRows) throws DBException {
        gridReceiver.fetchStart(session, resultSet, offset, maxRows);
        this.maxRows = maxRows;
        try {
            List<String> labels = resultSet.getMeta().getAttributes().stream().map(DBCAttributeMetaData::getLabel).toList();
            planValues = reader.isPlanResultSet(query, labels) ? new ArrayList<>() : null;
        } catch (Throwable e) {
            log.debug("Can't tell whether the result is a plan", e); //$NON-NLS-1$
        }
    }

    @Override
    public void fetchRow(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) throws DBException {
        gridReceiver.fetchRow(session, resultSet);
        if (planValues == null) {
            return;
        }
        try {
            Object value = resultSet.getAttributeValue(0);
            String text = value instanceof SQLXML xml ? xml.getString() : CommonUtils.toString(value);
            planLength += text.length();
            if (planLength > MAX_PLAN_LENGTH || planValues.size() == MAX_PLAN_ROWS) {
                planValues = null;
                return;
            }
            planValues.add(text);
            if (planValues.size() == maxRows) {
                planValues = null;
            }
        } catch (Throwable e) {
            log.debug("Can't read the plan of the statement", e); //$NON-NLS-1$
            planValues = null;
        }
    }

    @Override
    public void fetchEnd(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) throws DBException {
        gridReceiver.fetchEnd(session, resultSet);
    }

    @NotNull
    @Override
    public DBCStatistics getStatistics() {
        return gridReceiver.getStatistics();
    }

    @Override
    public void close() throws DBException {
        gridReceiver.close();
        if (CommonUtils.isEmpty(planValues)) {
            return;
        }
        try {
            SQLPlanResultReader.PlanResult result = reader.readPlan(query, planValues);
            if (result != null) {
                planConsumer.accept(new ExecutionPlanView.Entry(query, result.plan(), null, result.actual()));
            }
        } catch (Throwable e) {
            log.debug("Can't read the plan of the statement", e); //$NON-NLS-1$
        }
        planValues = null;
    }
}
