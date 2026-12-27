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

import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.exec.SQLDataCompareDialect.KeyOrder;
import com.seizia.chromite.model.sql.exec.SQLDataCompareDialect.State;
import com.seizia.chromite.model.sql.exec.SQLDataCompareDialect.Type;
import com.seizia.chromite.model.sql.exec.SQLDataCompareDialect.Value;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.Column;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.Key;
import com.seizia.chromite.model.sql.messages.ModelSQLMessages;
import com.seizia.chromite.model.struct.DBSEntity;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Compares the rows of two tables by their key.
 *
 * 설계:
 * <ul>
 *     <li>두 테이블을 키 순서로 흘려 읽으며 병합한다. 메모리는 행 수와 상관없고, 서버에 임시 테이블을 만들지 않으며, 서로 모르는 두 서버의 테이블도
 *     비교한다.</li>
 *     <li>세는 것은 정확하고, 보여 줄 행은 갈래마다 정한 만큼만 둔다({@link #MAX_ROWS}, {@link #MAX_TEXT}). 값은 화면에 보일 만큼만 자르고 키는 온전히
 *     둔다.</li>
 *     <li>같다고도 다르다고도 할 수 없는 값(너무 큰 값, 글로 정확히 바뀌지 않는 값)은 그렇다고 따로 센다. 가려진 열과 형식이 다른 열은 비교하지 않고
 *     이유를 준다.</li>
 *     <li>읽고 나서 가려진 열을 알게 되면(Oracle) 그 열을 빼고 처음부터 다시 비교한다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (docs/chromite/data-compare.md)
 * - 2026-12-27 스크립트({@link SQLDataCompareScript})가 다시 읽을 키를 갈래마다 남김
 * - 2026-12-27 남기는 행과 키의 한도를 여러 테이블의 비교({@link SQLDataCompareTables}) 전체에 하나로 둠({@link Limits})
 */
public final class SQLDataCompare {

    /**
     * Rows kept of each group.
     */
    public static final int MAX_ROWS = 3000;
    // Characters kept of each group
    private static final long MAX_TEXT = 12_000_000;
    private static final int MAX_DIFFERENT_TEXT = 1000;
    private static final int MAX_OTHER_TEXT = 200;
    // Characters shown before the first difference of long texts
    private static final int BEFORE_DIFFERENCE = 40;
    private static final int PROGRESS_MS = 200;

    /**
     * Told in the thread of the comparison, a few times a second.
     */
    interface Progress {
        void rowsRead(long sourceRows, long targetRows);
    }

    public enum Comparison {
        EQUAL,
        DIFFERENT,
        UNKNOWN
    }

    /**
     * A value as it is shown.
     *
     * @param text null for NULL and for a value that was not read
     * @param size of a value that was not read, else 0
     * @param cutBefore the text has more before this part
     * @param cutAfter  the text has more after this part
     * @param type      of the value where the two values differ in it, else empty (SQLite: a value has a type of its own)
     */
    public record Text(@Nullable String text, long size, boolean cutBefore, boolean cutAfter, @NotNull String type) {
        /**
         * A whole text.
         */
        public Text(@Nullable String text) {
            this(text, 0, false, false, "");
        }

        public boolean isNull() {
            return text == null && size == 0;
        }
    }

    /**
     * A column of a row.
     *
     * @param source null when the row is not in the source
     * @param target null when the row is not in the target
     */
    public record Cell(@Nullable Text source, @Nullable Text target, @NotNull Comparison comparison) {
    }

    /**
     * @param key   the values of the key, whole
     * @param cells the other columns
     */
    public record Row(@NotNull List<String> key, @NotNull List<Cell> cells) {
    }

    /**
     * @param count all rows of the group
     * @param rows  the first of them
     * @param keys  those of all rows, empty when there are more than a script takes or than are kept of all tables of a run,
     *              and for rows that no script can be made for
     */
    public record Group(long count, @NotNull List<Row> rows, @NotNull List<Value[]> keys) {
    }

    public record SkippedColumn(@NotNull String name, @NotNull String reason) {
    }

    /**
     * @param keyColumns  the names of the columns of the key
     * @param columns     the names of the other compared columns
     * @param notCompared rows without a known difference in which a value could not be compared
     * @param notes       what the user has to know about the result
     */
    public record Result(
        @NotNull List<String> keyColumns,
        @NotNull List<String> columns,
        @NotNull List<SkippedColumn> skippedColumns,
        @NotNull Group onlySource,
        @NotNull Group onlyTarget,
        @NotNull Group different,
        @NotNull Group notCompared,
        long equalCount,
        long sourceCount,
        long targetCount,
        @NotNull List<String> notes
    ) {
    }

    /**
     * What may be kept of the tables of one run, so that many tables take no more memory than one. The rows are shared out
     * evenly: every table shows some. The keys go to whoever needs them, most tables have few differences.
     */
    static final class Limits {
        // Of each group of a table
        private final int rows;
        private final long text;
        // Of all tables that are still to be compared
        private int keys = 3 * SQLDataCompareScript.MAX_ROWS;

        Limits(int tables) {
            rows = Math.max(1, MAX_ROWS / tables);
            text = Math.max(1, MAX_TEXT / tables);
        }
    }

    private static final class GroupBuilder {
        private final Limits limits;
        private long count;
        private long size;
        private boolean keysKept;
        private final List<Row> rows = new ArrayList<>();
        private final List<Value[]> keys = new ArrayList<>();

        /**
         * @param keysKept a script can be made of the rows
         */
        GroupBuilder(@NotNull Limits limits, boolean keysKept) {
            this.limits = limits;
            this.keysKept = keysKept;
        }

        void count(@NotNull Value[] row, int keySize) {
            count++;
            if (!keysKept) {
                return;
            }
            if (count <= SQLDataCompareScript.MAX_ROWS && limits.keys > 0) {
                keys.add(Arrays.copyOf(row, keySize));
                limits.keys--;
            } else {
                limits.keys += keys.size();
                keys.clear();
                keysKept = false;
            }
        }

        boolean isOpen() {
            return rows.size() < limits.rows && size < limits.text;
        }

        void add(@NotNull Row row) {
            rows.add(row);
            row.key().forEach(text -> size += text.length());
            for (Cell cell : row.cells()) {
                size += getLength(cell.source()) + getLength(cell.target());
            }
        }

        private static int getLength(@Nullable Text text) {
            return text == null || text.text() == null ? 0 : text.text().length();
        }

        @NotNull
        Group build() {
            return new Group(count, rows, keys);
        }
    }

    /**
     * The columns that are read, those of the key first.
     */
    record Plan(
        @NotNull List<Column> source,
        @NotNull List<Column> target,
        @NotNull List<KeyOrder> sourceOrders,
        @NotNull List<KeyOrder> targetOrders,
        @NotNull List<SkippedColumn> skipped
    ) {
        int keySize() {
            return sourceOrders.size();
        }
    }

    final SQLDataCompareSide source;
    final SQLDataCompareSide target;
    private final Set<String> notes = new LinkedHashSet<>();

    SQLDataCompare(@NotNull DBSEntity source, @NotNull DBSEntity target, @NotNull SQLDataCompareSide.Connections connections)
        throws DBException {
        this.source = new SQLDataCompareSide(source, true, connections);
        this.target = new SQLDataCompareSide(target, false, connections);
    }

    /**
     * Compares two tables.
     *
     * @throws SQLDataCompareRefusedException when they can't be compared
     */
    @NotNull
    static Result compare(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntity source,
        @NotNull DBSEntity target,
        @NotNull Progress progress,
        @NotNull Limits limits,
        @NotNull SQLDataCompareSide.Connections connections
    ) throws DBException {
        SQLDataCompare compare = create(source, target, connections);
        try {
            return compare.run(monitor, progress, limits);
        } finally {
            compare.close();
        }
    }

    /**
     * Refuses what the two connections and objects tell without asking the servers.
     */
    @NotNull
    static SQLDataCompare create(
        @NotNull DBSEntity source,
        @NotNull DBSEntity target,
        @NotNull SQLDataCompareSide.Connections connections
    ) throws DBException {
        if (source == target) {
            throw refuse(ModelSQLMessages.model_sql_data_compare_refused_same);
        }
        if (!source.getDataSource().getSQLDialect().getDialectId().equals(target.getDataSource().getSQLDialect().getDialectId())) {
            throw refuse(ModelSQLMessages.model_sql_data_compare_refused_types);
        }
        return new SQLDataCompare(source, target, connections);
    }

    void open(@NotNull DBRProgressMonitor monitor) throws DBException {
        source.open(monitor, notes);
        target.open(monitor, notes);
    }

    /**
     * Stops the reading. The sessions stay open for the next table.
     */
    void close() {
        // Both first: each waits for its own statement
        source.cancel();
        target.cancel();
        source.await();
        target.await();
    }

    @NotNull
    private Result run(@NotNull DBRProgressMonitor monitor, @NotNull Progress progress, @NotNull Limits limits) throws DBException {
        open(monitor);
        if (source.isSameTable(target)) {
            throw refuse(ModelSQLMessages.model_sql_data_compare_refused_same);
        }
        while (true) {
            Plan plan = createPlan();
            int masked = source.masked.size() + target.masked.size();
            int keys = limits.keys;
            Result result = null;
            try {
                Result read = merge(monitor, plan, progress, limits);
                source.await();
                target.await();
                if (source.masked.size() + target.masked.size() == masked) {
                    result = read;
                    return result;
                }
            } finally {
                if (result == null) {
                    // Nothing of it is kept
                    limits.keys = keys;
                }
            }
        }
    }

    //////////////////////////////////////////////////////////////
    // Columns

    @NotNull
    Plan createPlan() throws DBException {
        List<SkippedColumn> skipped = new ArrayList<>();
        List<Column[]> pairs = new ArrayList<>();
        List<Column> targetsLeft = new ArrayList<>(target.dialect.table.columns);
        Key key = findKey();
        for (Column column : source.dialect.table.columns) {
            Column other = findPair(column);
            if (other == null) {
                skipped.add(new SkippedColumn(column.name(), ModelSQLMessages.model_sql_data_compare_column_only_source));
                continue;
            }
            targetsLeft.remove(other);
            if (key.columns().contains(column.name())) {
                continue;
            }
            String reason = getSkipReason(column, other);
            if (reason == null && !(column.written() && other.written())) {
                reason = ModelSQLMessages.model_sql_data_compare_column_generated;
            }
            if (reason != null) {
                skipped.add(new SkippedColumn(column.name(), reason));
            } else {
                pairs.add(new Column[]{column, other});
            }
        }
        targetsLeft.forEach(column ->
            skipped.add(new SkippedColumn(column.name(), ModelSQLMessages.model_sql_data_compare_column_only_target)));

        Plan plan = new Plan(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), skipped);
        for (String name : key.columns()) {
            Column column = source.dialect.table.findColumn(name);
            Column other = findPair(column);
            plan.source().add(column);
            plan.target().add(other);
            plan.sourceOrders().add(source.dialect.getKeyOrder(column));
            plan.targetOrders().add(target.dialect.getKeyOrder(other));
        }
        for (Column[] pair : pairs) {
            plan.source().add(pair[0]);
            plan.target().add(pair[1]);
        }
        checkCount(source, plan.source());
        checkCount(target, plan.target());
        return plan;
    }

    private static void checkCount(@NotNull SQLDataCompareSide side, @NotNull List<Column> columns) throws DBException {
        if (columns.stream().mapToInt(column -> side.dialect.getExpressions(column).size()).sum() > side.dialect.getMaxExpressions()) {
            throw refuse(ModelSQLMessages.model_sql_data_compare_refused_columns, side.label);
        }
    }

    /**
     * The column of the target with the same name, or with the only name that differs in case.
     */
    @Nullable
    private Column findPair(@NotNull Column column) {
        Column other = target.dialect.table.findColumnIgnoreCase(column.name());
        return other == null || other.name().equals(column.name()) ? other
            : source.dialect.table.findColumn(other.name()) == null && source.dialect.table.findColumnIgnoreCase(other.name()) == column
            ? other : null;
    }

    @Nullable
    private String getSkipReason(@NotNull Column column, @NotNull Column other) {
        if (isMasked(column, other)) {
            return ModelSQLMessages.model_sql_data_compare_column_masked;
        }
        Type type = source.dialect.getType(column);
        Type otherType = target.dialect.getType(other);
        if (column.codec() == null || other.codec() == null) {
            return NLS.bind(ModelSQLMessages.model_sql_data_compare_column_unreadable, column.codec() == null ? type.name() : otherType.name());
        }
        if (!type.isComparable(otherType)) {
            return NLS.bind(ModelSQLMessages.model_sql_data_compare_column_type, type.name(), otherType.name());
        }
        return source.dialect.isProvable(column) && target.dialect.isProvable(other) ? null
            : ModelSQLMessages.model_sql_data_compare_column_mask_unknown;
    }

    private boolean isMasked(@NotNull Column column, @NotNull Column other) {
        return source.dialect.getType(column).masked() || target.dialect.getType(other).masked()
            || source.masked.contains(column.name()) || target.masked.contains(other.name());
    }

    /**
     * The first key of the source that is also one of the target and that both read in the same order.
     */
    @NotNull
    private Key findKey() throws DBException {
        SQLDataCompareRefusedException refusal = null;
        for (Key key : source.dialect.table.keys) {
            List<Column[]> pairs = new ArrayList<>();
            for (String name : key.columns()) {
                Column column = source.dialect.table.findColumn(name);
                Column other = column == null ? null : findPair(column);
                if (other != null) {
                    pairs.add(new Column[]{column, other});
                }
            }
            Set<String> names = new LinkedHashSet<>(pairs.stream().map(pair -> pair[1].name()).toList());
            if (!key.identifying() || pairs.size() != key.columns().size()
                || target.dialect.table.keys.stream().noneMatch(other -> other.identifying() && other.columns().equals(names))) {
                continue;
            }
            List<String> masked = new ArrayList<>();
            List<String> unordered = new ArrayList<>();
            for (Column[] pair : pairs) {
                String reason = getSkipReason(pair[0], pair[1]);
                if (isMasked(pair[0], pair[1])) {
                    masked.add(pair[0].name());
                } else if (reason != null) {
                    unordered.add(pair[0].name() + " (" + reason + ")");
                } else if (!isSameOrder(source.dialect.getKeyOrder(pair[0]), target.dialect.getKeyOrder(pair[1]))) {
                    unordered.add(pair[0].name());
                }
            }
            if (masked.isEmpty() && unordered.isEmpty()) {
                return key;
            }
            if (refusal == null) {
                refusal = masked.isEmpty()
                    ? refuse(ModelSQLMessages.model_sql_data_compare_refused_key_type, String.join(", ", unordered))
                    : refuse(ModelSQLMessages.model_sql_data_compare_refused_key_masked, String.join(", ", masked));
            }
        }
        throw refusal != null ? refusal : refuse(ModelSQLMessages.model_sql_data_compare_refused_no_key);
    }

    private static boolean isSameOrder(@Nullable KeyOrder order, @Nullable KeyOrder other) {
        return order != null && other != null && order.name().equals(other.name());
    }

    //////////////////////////////////////////////////////////////
    // Rows

    @NotNull
    private Result merge(@NotNull DBRProgressMonitor monitor, @NotNull Plan plan, @NotNull Progress progress, @NotNull Limits limits)
        throws DBException {
        GroupBuilder onlySource = new GroupBuilder(limits, true);
        GroupBuilder onlyTarget = new GroupBuilder(limits, true);
        GroupBuilder different = new GroupBuilder(limits, true);
        GroupBuilder notCompared = new GroupBuilder(limits, false);
        long equal = 0;
        long told = 0;
        source.start(plan.source(), plan.sourceOrders());
        target.start(plan.target(), plan.targetOrders());
        progress.rowsRead(0, 0);
        Value[] row = source.next(monitor);
        Value[] other = target.next(monitor);
        while (row != null || other != null) {
            int order = row == null ? 1 : other == null ? -1 : source.compareKeys(row, other);
            if (order < 0) {
                addOneSide(onlySource, plan, row, true);
            } else if (order > 0) {
                addOneSide(onlyTarget, plan, other, false);
            } else {
                Comparison comparison = addBoth(different, notCompared, plan, row, other);
                equal += comparison == Comparison.EQUAL ? 1 : 0;
            }
            row = order <= 0 ? source.next(monitor) : row;
            other = order >= 0 ? target.next(monitor) : other;
            long now = System.nanoTime() / 1_000_000;
            if (now - told > PROGRESS_MS) {
                told = now;
                progress.rowsRead(source.rowCount, target.rowCount);
            }
        }
        return new Result(getNames(plan, 0, plan.keySize()), getNames(plan, plan.keySize(), plan.source().size()), plan.skipped(),
            onlySource.build(), onlyTarget.build(), different.build(), notCompared.build(), equal, source.rowCount, target.rowCount,
            List.copyOf(notes));
    }

    @NotNull
    static List<String> getNames(@NotNull Plan plan, int from, int to) {
        return plan.source().subList(from, to).stream().map(Column::name).toList();
    }

    private static void addOneSide(@NotNull GroupBuilder group, @NotNull Plan plan, @NotNull Value[] row, boolean source) {
        group.count(row, plan.keySize());
        if (group.isOpen()) {
            List<Cell> cells = new ArrayList<>();
            for (int i = plan.keySize(); i < row.length; i++) {
                Text text = getText(row[i], 0, MAX_OTHER_TEXT, false);
                cells.add(new Cell(source ? text : null, source ? null : text, Comparison.DIFFERENT));
            }
            group.add(new Row(getKey(plan, row), cells));
        }
    }

    @NotNull
    private Comparison addBoth(
        @NotNull GroupBuilder different,
        @NotNull GroupBuilder notCompared,
        @NotNull Plan plan,
        @NotNull Value[] row,
        @NotNull Value[] other
    ) {
        Comparison[] comparisons = new Comparison[row.length];
        Comparison result = Comparison.EQUAL;
        for (int i = plan.keySize(); i < row.length; i++) {
            Boolean equal = SQLDataCompareDialect.isEqual(row[i], source.dialect.getType(plan.source().get(i)),
                other[i], target.dialect.getType(plan.target().get(i)));
            comparisons[i] = equal == null ? Comparison.UNKNOWN : equal ? Comparison.EQUAL : Comparison.DIFFERENT;
            if (comparisons[i] == Comparison.DIFFERENT || comparisons[i] == Comparison.UNKNOWN && result == Comparison.EQUAL) {
                result = comparisons[i];
            }
        }
        if (result == Comparison.EQUAL) {
            return result;
        }
        GroupBuilder group = result == Comparison.DIFFERENT ? different : notCompared;
        group.count(row, plan.keySize());
        if (group.isOpen()) {
            List<Cell> cells = new ArrayList<>();
            for (int i = plan.keySize(); i < row.length; i++) {
                boolean same = comparisons[i] == Comparison.EQUAL;
                int from = same ? 0 : getStart(row[i].text(), other[i].text());
                int length = same ? MAX_OTHER_TEXT : MAX_DIFFERENT_TEXT;
                boolean withType = !row[i].type().equals(other[i].type());
                cells.add(new Cell(getText(row[i], from, length, withType), getText(other[i], from, length, withType), comparisons[i]));
            }
            group.add(new Row(getKey(plan, row), cells));
        }
        return result;
    }

    @NotNull
    private static List<String> getKey(@NotNull Plan plan, @NotNull Value[] row) {
        List<String> key = new ArrayList<>(plan.keySize());
        for (int i = 0; i < plan.keySize(); i++) {
            key.add(row[i].text());
        }
        return key;
    }

    /**
     * Where to begin with two long texts, so that the first difference is seen.
     */
    private static int getStart(@Nullable String text, @Nullable String other) {
        if (text == null || other == null) {
            return 0;
        }
        int same = 0;
        while (same < text.length() && same < other.length() && text.charAt(same) == other.charAt(same)) {
            same++;
        }
        return same <= 2 * BEFORE_DIFFERENCE ? 0 : same - BEFORE_DIFFERENCE;
    }

    @NotNull
    private static Text getText(@NotNull Value value, int from, int length, boolean withType) {
        String text = value.text();
        String type = withType ? value.type() : "";
        if (text == null) {
            return new Text(null, value.state() == State.NULL ? 0 : Math.max(1, value.size()), false, false, type);
        }
        // Not between the halves of a character
        int start = from > 0 && from < text.length() && Character.isLowSurrogate(text.charAt(from)) ? from - 1 : Math.min(from, text.length());
        int end = Math.min(text.length(), start + length);
        if (end < text.length() && Character.isLowSurrogate(text.charAt(end))) {
            end--;
        }
        return new Text(text.substring(start, end), 0, start > 0, end < text.length(), type);
    }

    @NotNull
    private static SQLDataCompareRefusedException refuse(@NotNull String message, @NotNull Object... values) {
        return SQLDataCompareDialect.refuse(message, values);
    }
}
