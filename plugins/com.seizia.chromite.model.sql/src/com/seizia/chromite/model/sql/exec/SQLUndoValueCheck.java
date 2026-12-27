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

import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.Column;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Proves that the values read for a script are those of the table, where a server can give other ones without saying so
 * ({@link SQLUndoTable#getRowExpression}). Does nothing for the other databases.
 *
 * 설계:
 * <ul>
 *     <li>모든 행의 모든 값을 증명한다. 가리는 규칙은 값마다 달라 한 행만 보아서는 모른다: 가린 모습과 우연히 같은 값(0, 빈칸 하나, 규칙에 맞지 않는
 *     글)은 그대로 통과한다.</li>
 *     <li>행마다 묻지 않고 {@value #ROWS_PER_QUERY}행씩 열마다 합 하나로 묻는다. 10,000행이면 질의 열 번이다.</li>
 *     <li>읽은 뒤에 증명하므로 그사이 다른 세션이 바꾼 행도 거절된다. 그런 행의 원래 값도 스크립트에 있으면 안 된다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성: 열마다 값이 있는 첫 행만 확인하던 것을 대신함 (작업 850, docs/chromite/undo-script.md "가린 값")
 */
final class SQLUndoValueCheck {

    static final int ROWS_PER_QUERY = 1000;

    /**
     * Rows of which the same columns were read.
     *
     * @param sums  by the column, the sum of {@link SQLUndoTable#getChecksum}
     * @param longs the values that the sums do not prove ({@link SQLUndoTable#isComparedWhole})
     */
    record Batch(@NotNull Set<String> rows, @NotNull Map<Column, BigInteger> sums, @NotNull List<Value> longs) {
    }

    record Value(@NotNull String row, @NotNull Column column, @NotNull String text) {
    }

    private final SQLUndoTable table;
    private final List<Batch> batches = new ArrayList<>();
    // By the columns read: the last batch, which takes more rows
    private final Map<Set<Column>, Batch> open = new HashMap<>();
    @Nullable
    private String row;
    private final Map<Column, BigInteger> rowSums = new LinkedHashMap<>();
    private final List<Value> rowLongs = new ArrayList<>();

    SQLUndoValueCheck(@NotNull SQLUndoTable table) {
        this.table = table;
    }

    /**
     * Adds what {@link #beginRow} reads.
     *
     * @return the number of expressions added
     */
    int addExpression(@NotNull List<String> expressions) {
        if (table.getRowExpression() == null) {
            return 0;
        }
        expressions.add(table.getRowExpression());
        return 1;
    }

    /**
     * @param index where the expression of {@link #addExpression} is
     */
    void beginRow(@NotNull DBCResultSet resultSet, int index) throws DBException {
        row = table.getRowExpression() == null ? null : SQLUndoScript.readText(resultSet.getAttributeValue(index));
        rowSums.clear();
        rowLongs.clear();
    }

    /**
     * @param texts what the expressions of the codec gave
     */
    void add(@NotNull Column column, @NotNull String[] texts) {
        if (row != null && !rowSums.containsKey(column)) {
            rowSums.put(column, table.getChecksum(column, texts));
            if (table.isComparedWhole(column, texts)) {
                rowLongs.add(new Value(row, column, texts[0]));
            }
        }
    }

    void endRow() {
        if (row == null || rowSums.isEmpty()) {
            return;
        }
        Set<Column> columns = Set.copyOf(rowSums.keySet());
        Batch batch = open.get(columns);
        if (batch == null || batch.rows().size() == ROWS_PER_QUERY) {
            batch = new Batch(new LinkedHashSet<>(), new LinkedHashMap<>(), new ArrayList<>());
            open.put(columns, batch);
            batches.add(batch);
        }
        if (batch.rows().add(row)) {
            for (Map.Entry<Column, BigInteger> entry : rowSums.entrySet()) {
                batch.sums().merge(entry.getKey(), entry.getValue(), BigInteger::add);
            }
            batch.longs().addAll(rowLongs);
        }
    }

    /**
     * Proves the rows added since the last call.
     *
     * @throws SQLUndoRefusedException when a value is not that of the table
     */
    void run(@NotNull SQLUndoTable.Reader reader) throws DBException {
        for (Batch batch : batches) {
            List<Column> other = table.findOtherValues(reader, batch);
            if (!other.isEmpty()) {
                throw SQLUndoTable.refuseOtherValues(other);
            }
        }
        batches.clear();
        open.clear();
    }
}
