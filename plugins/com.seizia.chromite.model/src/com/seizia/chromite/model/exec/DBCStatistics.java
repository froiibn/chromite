/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
package com.seizia.chromite.model.exec;

import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import java.util.*;

/**
 * Execution statistics
 *
 * 변경 이력:
 * - 2026-12-27 Chromite: INSERT 변형이 오류 없이 넣지 않은 행의 수({@link #getRowsLeftOut}). 드라이버가 수를 말하지 않은 실행이 섞이면
 *   적어도 그만큼이라는 표시를 함께 둠({@link #isRowsLeftOutPartial}) (작업 919, docs/chromite/swing-data-transfer.md "INSERT 변형이 넣지 않은 행")
 * - 2026-12-27 Chromite: 바꾼 행의 수에도 적어도 그만큼이라는 표시를 둠({@link #isRowsUpdatedPartial}) (작업 921, docs/chromite/swing-data-transfer.md "넣은 행의 수")
 */
public class DBCStatistics implements DBCExecutionResult {

    private final long startTime;
    private long rowsUpdated = -1;
    private boolean rowsUpdatedPartial;
    private long rowsFetched = -1;
    private long rowsLeftOut;
    private boolean rowsLeftOutPartial;
    private long executeTime;
    private long fetchTime;
    private int statementsCount;
    private String queryText;
    private Map<String, Object> infoMap;
    private List<String> messages;
    private Throwable error;
    private List<Throwable> warnings;

    public DBCStatistics() {
        this.startTime = System.currentTimeMillis();
    }

    public long getRowsUpdated() {
        return rowsUpdated;
    }

    public void setRowsUpdated(long rowsUpdated) {
        this.rowsUpdated = rowsUpdated;
    }

    public void addRowsUpdated(long rowsUpdated) {
        if (rowsUpdated < 0) {
            return;
        }
        if (this.rowsUpdated == -1) {
            this.rowsUpdated = 0;
        }
        this.rowsUpdated += rowsUpdated;
    }

    /**
     * @return true when a statement ran and the rows it changed are not known: {@link #getRowsUpdated} counts the others
     */
    public boolean isRowsUpdatedPartial() {
        return rowsUpdatedPartial;
    }

    public void setRowsUpdatedPartial(boolean rowsUpdatedPartial) {
        this.rowsUpdatedPartial = rowsUpdatedPartial;
    }

    public long getRowsFetched() {
        return rowsFetched;
    }

    public void setRowsFetched(long rowsFetched) {
        this.rowsFetched = rowsFetched;
    }

    /**
     * @return rows sent to the database that an INSERT variant left out without an error (INSERT IGNORE)
     */
    public long getRowsLeftOut() {
        return rowsLeftOut;
    }

    /**
     * @return true when the rows an execution left out are not known: {@link #getRowsLeftOut} counts the others
     */
    public boolean isRowsLeftOutPartial() {
        return rowsLeftOutPartial;
    }

    /**
     * @param rowsLeftOut rows an execution left out, below zero when that is not known
     */
    public void addRowsLeftOut(long rowsLeftOut) {
        if (rowsLeftOut < 0) {
            rowsLeftOutPartial = true;
        } else {
            this.rowsLeftOut += rowsLeftOut;
        }
    }

    public long getExecuteTime() {
        return executeTime;
    }

    public void setExecuteTime(long executeTime) {
        this.executeTime = executeTime;
    }

    public void addExecuteTime(long executeTime) {
        this.executeTime += executeTime;
    }

    public void addExecuteTime() {
        this.executeTime += (System.currentTimeMillis() - startTime);
    }

    public long getFetchTime() {
        return fetchTime;
    }

    public void setFetchTime(long fetchTime) {
        this.fetchTime = fetchTime;
    }

    public void addFetchTime(long fetchTime) {
        this.fetchTime += fetchTime;
    }

    public long getTotalTime() {
        return executeTime + fetchTime;
    }

    public long getEndTime() {
        return startTime + getTotalTime();
    }

    public long getStartTime() {
        return this.startTime;

    }

    public int getStatementsCount() {
        return statementsCount;
    }

    public void setStatementsCount(int statementsCount) {
        this.statementsCount = statementsCount;
    }

    public void addStatementsCount() {
        this.statementsCount++;
    }


    public String getQueryText() {
        return queryText;
    }

    public void setQueryText(String queryText) {
        this.queryText = queryText;
    }

    public List<String> getMessages() {
        return messages;
    }

    public void addMessage(String message) {
        if (messages == null) {
            messages = new ArrayList<>();
        }
        messages.add(message);
    }

    public Map<String, Object> getInfo() {
        if (infoMap == null) {
            return Collections.emptyMap();
        }
        return infoMap;
    }

    public void addInfo(String name, Object value) {
        if (infoMap == null) {
            infoMap = new LinkedHashMap<>();
        }
        infoMap.put(name, value);
    }

    public boolean isEmpty() {
        return executeTime <= 0 && fetchTime <= 0 && statementsCount == 0;
    }

    public void accumulate(@Nullable DBCStatistics stat) {
        if (stat == null) {
            return;
        }
        if (stat.rowsUpdated >= 0) {
            if (rowsUpdated < 0) rowsUpdated = 0;
            rowsUpdated += stat.rowsUpdated;
        }
        rowsUpdatedPartial |= stat.rowsUpdatedPartial;
        if (stat.rowsFetched > 0) {
            if (rowsFetched < 0) rowsFetched = 0;
            rowsFetched += stat.rowsFetched;
        }
        rowsLeftOut += stat.rowsLeftOut;
        rowsLeftOutPartial |= stat.rowsLeftOutPartial;
        executeTime += stat.executeTime;
        fetchTime += stat.fetchTime;
        statementsCount += stat.statementsCount;
        if (!CommonUtils.isEmpty(stat.messages)) {
            for (String message : stat.messages) {
                addMessage(message);
            }
        }
        if (!CommonUtils.isEmpty(stat.infoMap)) {
            for (Map.Entry<String, Object> info : stat.infoMap.entrySet()) {
                addInfo(info.getKey(), info.getValue());
            }
        }
    }

    public void reset() {
        rowsUpdated = -1;
        rowsUpdatedPartial = false;
        rowsFetched = -1;
        rowsLeftOut = 0;
        rowsLeftOutPartial = false;
        executeTime = 0;
        fetchTime = 0;
        statementsCount = 0;
        messages = null;
        infoMap = null;
    }

    @Nullable
    @Override
    public Throwable getError() {
        return error;
    }

    public void setError(Throwable error) {
        this.error = error;
    }

    @Nullable
    @Override
    public List<Throwable> getWarnings() {
        return warnings;
    }

    public void addWarning(Throwable warning) {
        if (warnings == null) {
            warnings = new ArrayList<>();
        }
        warnings.add(warning);
    }
}