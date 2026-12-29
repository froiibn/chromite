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
package com.seizia.chromite.tools.transfer.database;

import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSAttributeCounter;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.tools.transfer.internal.DTMessages;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The numbers a load writes into columns whose counter doesn't follow them.
 * <p>
 * 설계: 넣은 번호 가운데 가장 큰 것과 가장 작은 것만 있으면 카운터가 뒤처졌는지 알 수 있어서 테이블을 다시 읽지 않는다. 넣지 못한 행의 번호는 세지 않아야 하므로
 * 행은 소비자의 묶음과 같은 순서로 들고 있다가 실행이 성공하면 합치고, 커밋해야 센다. INSERT 변형(ON CONFLICT DO NOTHING)은 어느 행을 뺐는지 말하지 않는다.
 * 그런 실행의 번호는 따로 두고, 그것으로만 뒤처졌으면 테이블의 번호를 인덱스로 읽어 확인한다.
 * <p>
 * 변경 이력:
 * - 2026-12-29 처음 만듦 (작업 1275, docs/chromite/swing-data-transfer.md "번호를 매기는 카운터")
 */
final class TransferredNumbers {

    private static final Log log = Log.getLog(TransferredNumbers.class);

    private final List<Column> columns;
    // By row, in the order of the rows the batch holds
    private final List<BigDecimal[]> held = new ArrayList<>();

    private TransferredNumbers(@NotNull List<Column> columns) {
        this.columns = columns;
    }

    /**
     * @return null when no column has such a counter
     */
    @Nullable
    static TransferredNumbers of(@NotNull List<DBSAttributeBase> attributes) {
        List<Column> columns = new ArrayList<>();
        for (int i = 0; i < attributes.size(); i++) {
            if (attributes.get(i) instanceof DBSEntityAttribute attribute && attribute instanceof DBSAttributeCounter counter
                && attribute.getDataKind() == DBPDataKind.NUMERIC && counter.isCounted()) {
                columns.add(new Column(i, attribute, counter, new Range(), new Range(), new Range(), new Range()));
            }
        }
        return columns.isEmpty() ? null : new TransferredNumbers(columns);
    }

    /**
     * A row was added to the batch.
     */
    void hold(@NotNull Object[] row) {
        held.add(columns.stream().map(column -> toNumber(row[column.index])).toArray(BigDecimal[]::new));
    }

    /**
     * The held rows were executed.
     *
     * @param certain false when the server left out some of them
     */
    void executed(boolean certain) {
        execute(held, certain);
        held.clear();
    }

    /**
     * The batch drops its first rows after a failed execution.
     */
    void skipped(int applied, int failed) {
        execute(held.subList(0, Math.min(applied, held.size())), true);
        held.subList(0, Math.min(applied + failed, held.size())).clear();
    }

    private void execute(@NotNull List<BigDecimal[]> rows, boolean certain) {
        for (BigDecimal[] row : rows) {
            for (int i = 0; i < row.length; i++) {
                if (row[i] != null) {
                    Column column = columns.get(i);
                    (certain ? column.executed : column.executedUncertain).add(row[i]);
                }
            }
        }
    }

    void committed() {
        for (Column column : columns) {
            column.executed.moveTo(column.committed);
            column.executedUncertain.moveTo(column.committedUncertain);
        }
    }

    boolean isEmpty() {
        return columns.stream().allMatch(column -> column.committed.largest == null && column.committedUncertain.largest == null);
    }

    /**
     * Reads the counters of the columns. A counter that can't be read is only logged: the rows are in the table.
     *
     * @return a line for each column whose counter is behind, by the column's name
     */
    @NotNull
    Map<String, String> describeCountersBehind(@NotNull DBCSession session) {
        Map<String, String> lines = new LinkedHashMap<>();
        for (Column column : columns) {
            if (column.committed.largest == null && column.committedUncertain.largest == null) {
                continue;
            }
            String name = DBUtils.getObjectFullName(column.attribute.getParentObject(), DBPEvaluationContext.UI)
                + "." + column.attribute.getName(); //$NON-NLS-1$
            try {
                DBSAttributeCounter.Counter counter = column.counter.readCounter(session);
                if (counter == null) {
                    log.debug("The counter of " + name + " is not known");
                    continue;
                }
                BigDecimal number = column.committed.getLast(counter.descending());
                if (number == null || !counter.isBehind(number)) {
                    number = column.committedUncertain.getLast(counter.descending());
                    if (number != null && counter.isBehind(number)) {
                        number = column.counter.readLastNumber(session, counter.descending());
                    }
                }
                if (number != null && counter.isBehind(number)) {
                    lines.put(name, NLS.bind(DTMessages.database_transfer_consumer_counter_behind,
                        new Object[]{name, counter.next().toPlainString(), number.toPlainString(), counter.correction()}));
                }
            } catch (DBException | RuntimeException e) {
                log.warn("Can't read the counter of " + name + ": " + e.getMessage());
            }
        }
        return lines;
    }

    @Nullable
    private static BigDecimal toNumber(@Nullable Object value) {
        if (!(value instanceof Number)) {
            return null;
        }
        try {
            return new BigDecimal(value.toString());
        } catch (NumberFormatException e) {
            // NaN and infinity
            return null;
        }
    }

    private record Column(
        int index,
        @NotNull DBSEntityAttribute attribute,
        @NotNull DBSAttributeCounter counter,
        @NotNull Range executed,
        @NotNull Range executedUncertain,
        @NotNull Range committed,
        @NotNull Range committedUncertain
    ) {
    }

    private static class Range {
        private BigDecimal smallest;
        private BigDecimal largest;

        void add(@NotNull BigDecimal number) {
            smallest = smallest == null ? number : smallest.min(number);
            largest = largest == null ? number : largest.max(number);
        }

        void moveTo(@NotNull Range other) {
            if (largest != null) {
                other.add(smallest);
                other.add(largest);
                smallest = null;
                largest = null;
            }
        }

        @Nullable
        BigDecimal getLast(boolean descending) {
            return descending ? smallest : largest;
        }
    }
}
