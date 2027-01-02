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
package com.seizia.chromite.model.ai.tools;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.ai.agent.AIToolArgumentException;
import com.seizia.chromite.model.ai.agent.AIToolExecutor;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSAttributeCounter;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tells in the answer of a tool that wrote rows which counters are not past the numbers it wrote.
 * <p>
 * 설계: PostgreSQL의 시퀀스와 Oracle의 identity는 문장이 준 번호를 따라가지 않아서, 다음에 번호 없이 넣는 행이 중복 키로 실패할 수 있다. 데이터 전송과 같은
 * 카운터({@link DBSAttributeCounter})를 행이 들어간 뒤에 읽어 답의 {@code note}에 알리고 고치는 문장을 준다. 카운터는 옮기지 않는다: 사용자가 정한다.
 * 읽기는 {@link AgentSql.Mode#METADATA}로 따로 실행한다. 트랜잭션을 남기지 않고, 에이전트의 열린 트랜잭션 안에서는 세이브포인트로 되돌리며,
 * 실패해도 이미 들어간 행의 답은 그대로다. 호출이 만든 테이블은 카운터가 1부터 센다는 것을 이미 알아서 읽지 않는다({@link #addNewTableNote}): 커밋하지 않은
 * 테이블은 모델의 세션에 보이지 않는다.
 * <p>
 * 변경 이력:
 * - 2027-01-02 {@code copyTable}이 만든 테이블의 카운터도 알림({@link #addNewTableNote}) (작업 1434, docs/chromite/ai-agent.md "넣은 번호와 카운터")
 * - 2026-12-29 처음 만듦 (작업 1298, docs/chromite/ai-agent.md "넣은 번호와 카운터")
 */
final class WrittenNumbers {

    private static final Log log = Log.getLog(WrittenNumbers.class);

    // By column. A call has few rows and so all numbers
    private final Map<String, Range> ranges = new LinkedHashMap<>();
    private final boolean counted;

    private record Range(@NotNull BigDecimal smallest, @NotNull BigDecimal largest) {
        @NotNull
        private Range with(@NotNull Range other) {
            return new Range(smallest.min(other.smallest), largest.max(other.largest));
        }
    }

    WrittenNumbers(@NotNull DbFamily family) {
        // The counters of the others follow, or their drivers don't tell. Their tables need not be looked up in the model
        this.counted = family == DbFamily.POSTGRESQL || family == DbFamily.ORACLE;
    }

    /**
     * @param value of JSON, of a CSV file or of a copied row
     */
    void add(@NotNull String column, @NotNull AgentValues.ColumnType type, @Nullable Object value) {
        if (!counted || value == null || !AgentValues.isNumber(type.jdbcType())
            || !(value instanceof Number || value instanceof String || value instanceof JsonPrimitive)) {
            return;
        }
        String text = value instanceof JsonPrimitive primitive ? primitive.getAsString() : value.toString();
        try {
            BigDecimal number = new BigDecimal(text.trim());
            ranges.merge(column, new Range(number, number), Range::with);
        } catch (NumberFormatException e) {
            // An empty cell, NaN
        }
    }

    /**
     * Adds a {@code note} when a counter is behind. Called when the rows are in the table.
     */
    void addNote(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @Nullable String database,
        @NotNull AgentNames.QName table,
        @NotNull JsonObject result
    ) {
        if (ranges.isEmpty() || monitor.isCanceled()) {
            return;
        }
        try {
            List<String> behind = AgentSql.run(monitor, container, database, AgentSql.Mode.METADATA,
                (connection, runner) -> findBehind(runner, table));
            addNote(result, behind);
        } catch (DBException | RuntimeException e) {
            log.warn("Can't read the counters of " + table.display() + ": " + AIToolExecutor.getMessage(e));
        }
    }

    /**
     * Adds a {@code note} for the serial columns of a PostgreSQL table that the call made.
     */
    void addNewTableNote(
        @NotNull DBPDataSource dataSource,
        @NotNull AgentNames.QName table,
        @NotNull List<String> countedColumns,
        @NotNull JsonObject result
    ) throws AIToolArgumentException {
        List<String> behind = new ArrayList<>();
        for (String column : countedColumns) {
            Range range = ranges.get(column);
            if (range != null && range.largest().signum() > 0) {
                String name = table.quoted(dataSource);
                behind.add(describe(table, column, BigDecimal.ONE, range.largest(),
                    "SELECT setval(pg_get_serial_sequence(" + SQLUtils.quoteString(dataSource, name) + ", " +
                        SQLUtils.quoteString(dataSource, column) + "), MAX(" + AgentNames.quote(dataSource, column) + ")) FROM " + name));
            }
        }
        addNote(result, behind);
    }

    private static void addNote(@NotNull JsonObject result, @NotNull List<String> behind) {
        if (!behind.isEmpty()) {
            String note = String.join("; ", behind) + ". The counter was not moved: tell the user, and ask before running the statement.";
            result.addProperty("note", result.has("note") ? result.get("note").getAsString() + " " + note : note);
        }
    }

    @NotNull
    private static String describe(
        @NotNull AgentNames.QName table,
        @NotNull String column,
        @NotNull BigDecimal next,
        @NotNull BigDecimal number,
        @NotNull String correction
    ) {
        return table.display() + "." + column + ": the counter (" + next.toPlainString() + ") is not past the number written (" +
            number.toPlainString() + "), so a new row without a number can fail or repeat a number. To move it: " + correction;
    }

    @NotNull
    private List<String> findBehind(@NotNull AgentSql.Runner runner, @NotNull AgentNames.QName table) throws DBException {
        DBRProgressMonitor monitor = runner.getMonitor();
        DBPDataSource dataSource = runner.getSession().getDataSource();
        DBCExecutionContext context = runner.getSession().getExecutionContext();
        DBSObjectContainer root = DBUtils.getAdapter(DBSObjectContainer.class, dataSource);
        DBSEntity entity = root == null ? null : AgentModelLookup.find(monitor, dataSource, table.catalog(), table.schema(), () -> {
            if (!(DBUtils.getObjectByPath(monitor, context, root, table.catalog(), table.schema(), table.name()) instanceof DBSEntity found)) {
                return null;
            }
            for (String column : ranges.keySet()) {
                if (found.getAttribute(monitor, column) == null) {
                    return null;
                }
            }
            return found;
        });
        List<String> behind = new ArrayList<>();
        if (entity == null) {
            return behind;
        }
        for (Map.Entry<String, Range> e : ranges.entrySet()) {
            if (!(entity.getAttribute(monitor, e.getKey()) instanceof DBSAttributeCounter column) || !column.isCounted()) {
                continue;
            }
            DBSAttributeCounter.Counter counter = column.readCounter(runner.getSession());
            BigDecimal number = counter == null ? null : counter.descending() ? e.getValue().smallest() : e.getValue().largest();
            if (number != null && counter.isBehind(number)) {
                behind.add(describe(table, e.getKey(), counter.next(), number, counter.correction()));
            }
        }
        return behind;
    }
}
