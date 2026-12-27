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

import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.exec.SQLDataCompare.Plan;
import com.seizia.chromite.model.sql.exec.SQLDataCompareDialect.State;
import com.seizia.chromite.model.sql.exec.SQLDataCompareDialect.Value;
import com.seizia.chromite.model.sql.exec.SQLDataCompareDialect.Writing;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.Column;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.ForeignKey;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.SelfReference;
import com.seizia.chromite.model.sql.messages.ModelSQLMessages;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.runtime.DBInterruptedException;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The script that gives the target of a comparison ({@link SQLDataCompare}) the rows of the source.
 *
 * 설계:
 * <ul>
 *     <li>비교는 값을 보일 만큼만 남기므로, 고른 행을 만들 때 키로 양쪽에서 온전히 다시 읽는다. 그 사이 갈래가 달라진 행(이제 같은 행도)은 넣지 않고 센다.</li>
 *     <li>지금의 원본 값을 정확히 쓸 수 있는 행만 넣는다. 비교하지 못한 값, 정확히 읽지 못한 값, 대상 열이 말없이 자르거나 반올림할 값이 있는 행은
 *     빼고 센다. 리터럴은 원본의 글을 대상 열의 형식으로 쓴다.</li>
 *     <li>UPDATE는 다른 열만 바꾸고 WHERE에는 키만 쓴다(되돌리기 스크립트와 같다). 비교하지 않은 열은 어느 문장에도 넣지 않는다.</li>
 *     <li>DELETE, UPDATE, INSERT 순서다: 고유한 값을 먼저 비운다. 자기를 참조하는 테이블은 INSERT(부모부터), UPDATE, DELETE(자식부터)다.
 *     먼저 지우면 다른 부모로 옮겨 갈 자식까지 CASCADE로 지워진다.</li>
 *     <li>여러 테이블은 스크립트 하나에 외래 키의 부모부터 쓴다. 고른 다른 테이블이 참조하는 테이블은 자기를 참조하는 테이블과 같이 다룬다:
 *     INSERT와 UPDATE를 먼저 하고, DELETE는 모든 테이블 뒤에 자식부터 한다. 서로 참조해 순서가 없는 테이블은 이름 순서로 쓰고 머리말에 적는다.</li>
 *     <li>행 수의 한도를 넘으면 거절한다. 일부만 든 스크립트를 말없이 만들지 않는다. 한도는 테이블 수와 관계없이 스크립트 하나의 것이다. 한 테이블만
 *     쓸 수 없으면 그 테이블을 빼고, 이름과 이유를 머리말과 결과({@link LeftOut})로 알린다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (docs/chromite/data-compare.md)
 * - 2026-12-27 여러 테이블을 외래 키 순서로 한 스크립트에 씀. 크기 한도를 파일에 쓰는 바이트로 셈: 글자로 세어 한글이 많으면 한도를 넘고도 읽지
 *   못하는 스크립트라고 알렸다 (작업 833)
 */
public final class SQLDataCompareScript {

    /**
     * Rows of one script at most.
     */
    public static final int MAX_ROWS = SQLUndoScript.MAX_ROWS;
    // Characters of the values read from each table, bytes of the statements of all tables
    static final long MAX_SIZE = SQLUndoScript.MAX_SIZE;

    public enum Change {
        /**
         * The rows that are only in the source.
         */
        INSERT,
        /**
         * The different rows.
         */
        UPDATE,
        /**
         * The rows that are only in the target.
         */
        DELETE
    }

    /**
     * A compared table.
     *
     * @param result  what the comparison of the same tables gave
     * @param changes the groups whose rows are written
     */
    public record Table(
        @NotNull DBSEntity source,
        @NotNull DBSEntity target,
        @NotNull SQLDataCompare.Result result,
        @NotNull Set<Change> changes
    ) {
        private long getCount() {
            return changes.stream().mapToLong(change -> getGroup(result, change).count()).sum();
        }
    }

    /**
     * A table that is not in the script.
     */
    public record LeftOut(@NotNull DBSEntity target, @NotNull DBException error) {
    }

    /**
     * @param text     null when no row was left
     * @param changed  rows left out because they are not in the same group of the comparison any more
     * @param notExact rows left out because a value can't be compared or written exactly
     */
    public record Script(
        @Nullable String text,
        int inserts,
        int updates,
        int deletes,
        int changed,
        long notExact,
        @NotNull List<LeftOut> leftOut
    ) {
    }

    /**
     * The tables with parents first.
     *
     * @param referenced those that rows of another one of them refer to
     * @param circles    those that refer to each other and so have no order
     */
    private record Order(
        @NotNull List<SQLDataCompareScript> tables,
        @NotNull Set<SQLDataCompareScript> referenced,
        @NotNull List<List<SQLDataCompareScript>> circles
    ) {
    }

    private final DBRProgressMonitor monitor;
    private final SQLDataCompare compare;
    private final SQLDataCompare.Result result;
    private final Set<Change> changes;
    private final SQLDataCompareDialect source;
    private final SQLDataCompareDialect target;
    private final SQLUndoTable table;
    private final String name;

    private Plan plan;
    private Map<String, Writing> writings;
    // Also when this session does not check them: the window that runs the script may
    private List<ForeignKey> referrers;
    private boolean foreignKeyChecked;
    private boolean referrerHidden;
    private final Map<Change, List<SQLUndoScript.Row>> rows = new HashMap<>();
    private final Set<Column> updated = new LinkedHashSet<>();
    private long size;
    private int changed;
    private long notExact;
    // The rows are in the order of the foreign keys of the table to itself
    private boolean sorted = true;

    private SQLDataCompareScript(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLDataCompare compare,
        @NotNull SQLDataCompare.Result result,
        @NotNull Set<Change> changes
    ) {
        this.monitor = monitor;
        this.compare = compare;
        this.result = result;
        this.changes = changes;
        this.source = compare.source.dialect;
        this.target = compare.target.dialect;
        this.table = target.table;
        this.name = table.parts.getLast();
    }

    /**
     * Reads the rows of the chosen groups again, in sessions of its own, and writes one script for all tables. Nothing is
     * run.
     *
     * @param tables with a chosen group each, their targets in one database
     * @throws SQLDataCompareRefusedException when no script can be made
     */
    @NotNull
    public static Script create(@NotNull DBRProgressMonitor monitor, @NotNull List<Table> tables) throws DBException {
        long count = tables.stream().mapToLong(Table::getCount).sum();
        if (count > MAX_ROWS) {
            throw SQLDataCompareDialect.refuse(ModelSQLMessages.model_sql_data_compare_script_refused_rows,
                "%,d".formatted(count), "%,d".formatted(MAX_ROWS));
        }
        List<SQLDataCompareScript> scripts = new ArrayList<>();
        Map<SQLDataCompareScript, Table> scriptTables = new HashMap<>();
        List<LeftOut> leftOut = new ArrayList<>();
        long size = 0;
        long read = 0;
        try (SQLDataCompareSide.Connections connections = new SQLDataCompareSide.Connections()) {
            for (Table table : tables) {
                try {
                    SQLDataCompareScript script = read(monitor, table, connections, read, count);
                    size += script.size;
                    scripts.add(script);
                    scriptTables.put(script, table);
                } catch (DBException e) {
                    if (monitor.isCanceled()) {
                        // Nothing is written, so whatever the canceled statement reports is the user's cancel
                        throw new DBInterruptedException("Canceled", e);
                    }
                    if (tables.size() == 1) {
                        throw e;
                    }
                    leftOut.add(new LeftOut(table.target(), e));
                    connections.close();
                }
                if (size > MAX_SIZE) {
                    throw refuseSize();
                }
                read += table.getCount();
            }
        }
        SQLDataCompareRefusedException unreadable =
            SQLDataCompareDialect.refuse(ModelSQLMessages.model_sql_data_compare_script_refused_unreadable);
        try {
            try {
                return write(scripts, leftOut);
            } catch (SQLUndoRefusedException e) {
                // One table must not keep the others from being written
                List<SQLDataCompareScript> refused = new ArrayList<>();
                for (SQLDataCompareScript script : scripts) {
                    if (!script.isReadAsWritten()) {
                        refused.add(script);
                        leftOut.add(new LeftOut(scriptTables.get(script).target(), unreadable));
                    }
                }
                if (refused.isEmpty() || tables.size() == 1) {
                    throw unreadable;
                }
                scripts.removeAll(refused);
                return write(scripts, leftOut);
            }
        } catch (SQLUndoRefusedException e) {
            throw unreadable;
        } catch (IOException e) {
            throw new DBException(CommonUtils.notEmpty(e.getMessage()), e);
        }
    }

    @NotNull
    private static SQLDataCompareScript read(
        @NotNull DBRProgressMonitor monitor,
        @NotNull Table table,
        @NotNull SQLDataCompareSide.Connections connections,
        long read,
        long count
    ) throws DBException {
        SQLDataCompare.Result result = table.result();
        for (Change change : table.changes()) {
            if (getGroup(result, change).count() > 0 && getGroup(result, change).keys().isEmpty()) {
                throw SQLDataCompareDialect.refuse(ModelSQLMessages.model_sql_data_compare_script_refused_keys);
            }
        }
        SQLDataCompare compare = new SQLDataCompare(table.source(), table.target(), connections);
        try {
            compare.open(monitor);
            SQLDataCompareScript script = new SQLDataCompareScript(monitor, compare, result, table.changes());
            script.prepare();
            if (table.changes().contains(Change.UPDATE) || result.different().count() == 0) {
                // They may be different as well
                script.notExact = result.notCompared().count();
            }
            script.readRows(read, count);
            return script;
        } finally {
            compare.close();
        }
    }

    @NotNull
    private static SQLDataCompare.Group getGroup(@NotNull SQLDataCompare.Result result, @NotNull Change change) {
        return switch (change) {
            case INSERT -> result.onlySource();
            case UPDATE -> result.different();
            case DELETE -> result.onlyTarget();
        };
    }

    private boolean isChosen(@NotNull Change change) {
        return changes.contains(change) && getGroup(result, change).count() > 0;
    }

    //////////////////////////////////////////////////////////////
    // Tables

    private void prepare() throws DBException {
        if (table.conflictActions) {
            // REPLACE deletes other rows without a word
            throw SQLDataCompareDialect.refuse(ModelSQLMessages.model_sql_data_compare_script_refused_conflict);
        }
        plan = getComparedPlan();
        try (DBCSession session = compare.target.openSession(monitor)) {
            SQLUndoTable.Reader reader = SQLDataCompareSide.getReader(session);
            writings = target.readWritings(reader);
            referrers = table.readDeclaredReferrers(reader, table.parts);
            foreignKeyChecked = table.isForeignKeyChecked(reader);
            referrerHidden = isChosen(Change.DELETE) && SQLUndoScript.isReferrerHidden(reader, table, null);
        }
        if (isChosen(Change.INSERT)) {
            Set<String> written = new LinkedHashSet<>(plan.target().stream().map(Column::name).toList());
            List<String> required = table.columns.stream().map(Column::name)
                .filter(name -> writings.containsKey(name) && writings.get(name).required() && !written.contains(name)).toList();
            if (!required.isEmpty()) {
                throw SQLDataCompareDialect.refuse(ModelSQLMessages.model_sql_data_compare_script_refused_required, String.join(", ", required));
            }
            List<String> refused = written.stream().filter(name -> !writings.containsKey(name) || !writings.get(name).inserted()).toList();
            if (!refused.isEmpty()) {
                throw SQLDataCompareDialect.refuse(ModelSQLMessages.model_sql_data_compare_script_refused_identity, String.join(", ", refused));
            }
        }
    }

    /**
     * The columns of the comparison, as the tables are now.
     */
    @NotNull
    private Plan getComparedPlan() throws DBException {
        Plan now = compare.createPlan();
        int keySize = now.keySize();
        List<String> names = SQLDataCompare.getNames(now, keySize, now.source().size());
        if (!SQLDataCompare.getNames(now, 0, keySize).equals(result.keyColumns()) || !names.containsAll(result.columns())) {
            throw SQLDataCompareDialect.refuse(ModelSQLMessages.model_sql_data_compare_script_refused_changed);
        }
        List<Column> sources = new ArrayList<>(now.source().subList(0, keySize));
        List<Column> targets = new ArrayList<>(now.target().subList(0, keySize));
        for (String name : result.columns()) {
            // Without those that turned out to be masked while they were compared
            int index = keySize + names.indexOf(name);
            sources.add(now.source().get(index));
            targets.add(now.target().get(index));
        }
        return new Plan(sources, targets, now.sourceOrders(), now.targetOrders(), now.skipped());
    }

    //////////////////////////////////////////////////////////////
    // Rows

    /**
     * @param read  rows of other tables read before
     * @param count rows of all tables
     */
    private void readRows(long read, long count) throws DBException {
        try (SQLDataCompareKeyReader sourceReader = new SQLDataCompareKeyReader(monitor, compare.source, plan.source(), plan.keySize());
             SQLDataCompareKeyReader targetReader = new SQLDataCompareKeyReader(monitor, compare.target, plan.target(), plan.keySize())) {
            for (Change change : Change.values()) {
                rows.put(change, new ArrayList<>());
                List<Value[]> keys = isChosen(change) ? getGroup(result, change).keys() : List.of();
                for (int from = 0; from < keys.size(); from += SQLDataCompareKeyReader.MAX_KEYS) {
                    SQLDataCompareSide.checkCanceled(monitor);
                    monitor.subTask(NLS.bind(ModelSQLMessages.model_sql_data_compare_script_progress, "%,d".formatted(read), "%,d".formatted(count)));
                    List<Value[]> part = keys.subList(from, Math.min(from + SQLDataCompareKeyReader.MAX_KEYS, keys.size()));
                    Map<List<String>, SQLDataCompareKeyReader.Row> sources = sourceReader.find(part);
                    Map<List<String>, SQLDataCompareKeyReader.Row> targets = targetReader.find(part);
                    for (Value[] key : part) {
                        addRow(change, sources.get(sourceReader.getKey(key)), targets.get(targetReader.getKey(key)));
                    }
                    read += part.size();
                }
            }
        }
        sortRows(Change.INSERT);
        sortRows(Change.DELETE);
    }

    private void addRow(@NotNull Change change, @Nullable SQLDataCompareKeyReader.Row row, @Nullable SQLDataCompareKeyReader.Row other)
        throws DBException {
        if (row == SQLDataCompareKeyReader.UNKNOWN || other == SQLDataCompareKeyReader.UNKNOWN) {
            notExact++;
            return;
        }
        if ((row != null) != (change != Change.DELETE) || (other != null) != (change != Change.INSERT)) {
            changed++;
            return;
        }
        SQLUndoScript.Row written;
        if (change == Change.UPDATE) {
            List<Integer> different = getDifferentColumns(row, other);
            if (different != null && different.isEmpty()) {
                changed++;
                return;
            }
            written = different == null ? null : getUpdate(row, other, different);
        } else {
            written = change == Change.INSERT ? getInsert(row) : getDelete(other);
        }
        if (written == null) {
            notExact++;
            return;
        }
        // With the ";" and the line break
        size += written.statement().getBytes(StandardCharsets.UTF_8).length + 2;
        if (size > MAX_SIZE) {
            throw refuseSize();
        }
        rows.get(change).add(written);
    }

    /**
     * @return null when it is not known of all columns whether they are different
     */
    @Nullable
    private List<Integer> getDifferentColumns(@NotNull SQLDataCompareKeyReader.Row row, @NotNull SQLDataCompareKeyReader.Row other) {
        List<Integer> different = new ArrayList<>();
        for (int i = plan.keySize(); i < plan.source().size(); i++) {
            Boolean equal = SQLDataCompareDialect.isEqual(row.values()[i], source.getType(plan.source().get(i)),
                other.values()[i], target.getType(plan.target().get(i)));
            if (equal == null) {
                return null;
            }
            if (!equal) {
                different.add(i);
            }
        }
        return different;
    }

    // As the next ones, null when a value can't be written exactly
    @Nullable
    private SQLUndoScript.Row getInsert(@NotNull SQLDataCompareKeyReader.Row row) {
        List<String> values = new ArrayList<>();
        for (int i = 0; i < plan.target().size(); i++) {
            values.add(getSourceLiteral(row, i));
        }
        return values.contains(null) ? null
            : new SQLUndoScript.Row(table, table.getInsert(plan.target(), values), getReferenceValues(values));
    }

    @Nullable
    private SQLUndoScript.Row getUpdate(
        @NotNull SQLDataCompareKeyReader.Row row,
        @NotNull SQLDataCompareKeyReader.Row other,
        @NotNull List<Integer> different
    ) {
        List<Column> columns = new ArrayList<>();
        List<String> values = new ArrayList<>();
        for (int i = plan.keySize(); i < plan.target().size(); i++) {
            Column column = plan.target().get(i);
            boolean changed = different.contains(i);
            // The server would set the others that it refreshes to the time of the UPDATE
            if (changed || column.refreshed()) {
                Writing writing = writings.get(column.name());
                columns.add(column);
                values.add(writing != null && writing.updated() ? getSourceLiteral(row, i) : null);
            }
        }
        List<String> keys = getKeyLiterals(other);
        if (values.contains(null) || keys.contains(null)) {
            return null;
        }
        updated.addAll(columns);
        return new SQLUndoScript.Row(table, table.getUpdate(columns, values, plan.target().subList(0, plan.keySize()), keys), Map.of());
    }

    @Nullable
    private SQLUndoScript.Row getDelete(@NotNull SQLDataCompareKeyReader.Row row) {
        List<String> keys = getKeyLiterals(row);
        if (keys.contains(null)) {
            return null;
        }
        List<String> values = new ArrayList<>();
        for (int i = 0; i < plan.target().size(); i++) {
            // Only for the order of the rows
            values.add(isReferenceColumn(plan.target().get(i)) ? getLiteral(row, i, false) : null);
        }
        return new SQLUndoScript.Row(table, table.getDelete(plan.target().subList(0, plan.keySize()), keys), getReferenceValues(values));
    }

    @Nullable
    private String getSourceLiteral(@NotNull SQLDataCompareKeyReader.Row row, int index) {
        Value value = row.values()[index];
        return value.state() == State.EXACT && !SQLDataCompareDialect.isKept(row.texts()[index],
            source.getType(plan.source().get(index)), target.getType(plan.target().get(index))) ? null : getLiteral(row, index, false);
    }

    /**
     * The keys as the target has them: it finds its row by them whatever type the source has.
     */
    @NotNull
    private List<String> getKeyLiterals(@NotNull SQLDataCompareKeyReader.Row row) {
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < plan.keySize(); i++) {
            keys.add(getLiteral(row, i, true));
        }
        return keys;
    }

    @Nullable
    private String getLiteral(@NotNull SQLDataCompareKeyReader.Row row, int index, boolean key) {
        Value value = row.values()[index];
        return switch (value.state()) {
            case NULL -> SQLUndoScript.NULL;
            case EXACT -> target.write(plan.target().get(index), row.texts()[index], value.type(), key);
            default -> null;
        };
    }

    //////////////////////////////////////////////////////////////
    // Order

    private boolean isReferenceColumn(@NotNull Column column) {
        return table.selfReferences.stream()
            .anyMatch(reference -> reference.columns().contains(column.name()) || reference.parentColumns().contains(column.name()));
    }

    @NotNull
    private Map<String, String> getReferenceValues(@NotNull List<String> values) {
        Map<String, String> result = new HashMap<>();
        if (!table.selfReferences.isEmpty()) {
            for (int i = 0; i < values.size(); i++) {
                result.put(plan.target().get(i).name(), values.get(i));
            }
        }
        return result;
    }

    private void sortRows(@NotNull Change change) {
        List<SQLUndoScript.Row> parentsFirst = sortParentsFirst(rows.get(change));
        if (parentsFirst == null) {
            sorted = false;
        } else {
            rows.put(change, change == Change.DELETE ? parentsFirst.reversed() : parentsFirst);
        }
    }

    /**
     * The rows with parents first, null when their order is not known.
     */
    @Nullable
    private List<SQLUndoScript.Row> sortParentsFirst(@NotNull List<SQLUndoScript.Row> rows) {
        if (table.selfReferences.isEmpty() || rows.size() < 2) {
            return rows;
        }
        Set<String> names = new LinkedHashSet<>(plan.target().stream().map(Column::name).toList());
        for (SelfReference reference : table.selfReferences) {
            if (!names.containsAll(reference.columns()) || !names.containsAll(reference.parentColumns())) {
                return null;
            }
        }
        return SQLUndoScript.sortParentsFirst(rows, table.selfReferences.stream()
            .map(reference -> new SQLUndoChildRows.Link(table, reference.columns(), table, reference.parentColumns())).toList());
    }

    /**
     * Parents first, else by name.
     */
    @NotNull
    private static Order sortTables(@NotNull List<SQLDataCompareScript> scripts) {
        Map<SQLDataCompareScript, Set<SQLDataCompareScript>> parents = new HashMap<>();
        Set<SQLDataCompareScript> referenced = new HashSet<>();
        scripts.forEach(script -> parents.put(script, new HashSet<>()));
        for (SQLDataCompareScript parent : scripts) {
            for (ForeignKey key : parent.referrers) {
                for (SQLDataCompareScript child : scripts) {
                    if (child.table.parts.equals(key.child())) {
                        referenced.add(parent);
                        if (child != parent) {
                            parents.get(child).add(parent);
                        }
                    }
                }
            }
        }
        List<SQLDataCompareScript> left = new ArrayList<>(scripts);
        left.sort(Comparator.comparing(script -> script.name));
        Order order = new Order(new ArrayList<>(), referenced, new ArrayList<>());
        while (!left.isEmpty()) {
            List<SQLDataCompareScript> next = left.stream()
                .filter(script -> parents.get(script).stream().noneMatch(left::contains)).limit(1).toList();
            if (next.isEmpty()) {
                next = findCircle(left, parents);
                order.circles().add(next);
            }
            order.tables().addAll(next);
            left.removeAll(next);
        }
        return order;
    }

    /**
     * Tables that refer to each other and to none of the others that are left.
     */
    @NotNull
    private static List<SQLDataCompareScript> findCircle(
        @NotNull List<SQLDataCompareScript> left,
        @NotNull Map<SQLDataCompareScript, Set<SQLDataCompareScript>> parents
    ) {
        Map<SQLDataCompareScript, Set<SQLDataCompareScript>> ancestors = new HashMap<>();
        for (SQLDataCompareScript script : left) {
            Set<SQLDataCompareScript> found = new HashSet<>();
            List<SQLDataCompareScript> open = new ArrayList<>(List.of(script));
            while (!open.isEmpty()) {
                for (SQLDataCompareScript parent : parents.get(open.removeLast())) {
                    if (left.contains(parent) && found.add(parent)) {
                        open.add(parent);
                    }
                }
            }
            ancestors.put(script, found);
        }
        for (SQLDataCompareScript script : left) {
            Set<SQLDataCompareScript> circle = ancestors.get(script);
            if (circle.stream().allMatch(parent -> ancestors.get(parent).contains(script))) {
                return left.stream().filter(circle::contains).toList();
            }
        }
        return List.copyOf(left);
    }

    //////////////////////////////////////////////////////////////
    // Text

    @NotNull
    private static Script write(@NotNull List<SQLDataCompareScript> scripts, @NotNull List<LeftOut> leftOut) throws DBException, IOException {
        Script counts = new Script(null, count(scripts, Change.INSERT), count(scripts, Change.UPDATE), count(scripts, Change.DELETE),
            scripts.stream().mapToInt(script -> script.changed).sum(), scripts.stream().mapToLong(script -> script.notExact).sum(), leftOut);
        if (counts.inserts() + counts.updates() + counts.deletes() == 0) {
            return counts;
        }
        Order order = sortTables(scripts);
        SQLDataCompareScript first = scripts.getFirst();
        StringWriter text = new StringWriter();
        SQLUndoScript.ScriptWriter writer =
            new SQLUndoScript.ScriptWriter(first.compare.target.getDataSource(), first.table, text, false);
        writer.begin(scripts.size() + leftOut.size() == 1 ? first.getHeadLines() : getHeadLines(order, counts));
        writeStatements(writer, order);
        writer.end();
        return new Script(text.toString(), counts.inserts(), counts.updates(), counts.deletes(), counts.changed(), counts.notExact(), leftOut);
    }

    private static int count(@NotNull List<SQLDataCompareScript> scripts, @NotNull Change change) {
        return scripts.stream().mapToInt(script -> script.rows.get(change).size()).sum();
    }

    /**
     * Whether the query window reads the statements of this table as they are written.
     */
    private boolean isReadAsWritten() throws DBException, IOException {
        try {
            SQLUndoScript.ScriptWriter writer =
                new SQLUndoScript.ScriptWriter(compare.target.getDataSource(), table, Writer.nullWriter(), false);
            writer.begin(List.of());
            writeStatements(writer, new Order(List.of(this), Set.of(), List.of()));
            writer.end();
            return true;
        } catch (SQLUndoRefusedException e) {
            return false;
        }
    }

    private static void writeStatements(@NotNull SQLUndoScript.ScriptWriter writer, @NotNull Order order) throws DBException, IOException {
        for (SQLDataCompareScript script : order.tables()) {
            if (script.isDeletedLast(order)) {
                script.addInserts(writer);
                script.addStatements(writer, Change.UPDATE);
            } else {
                script.addStatements(writer, Change.DELETE);
                script.addStatements(writer, Change.UPDATE);
                script.addInserts(writer);
            }
        }
        for (SQLDataCompareScript script : order.tables().reversed()) {
            if (script.isDeletedLast(order)) {
                script.addStatements(writer, Change.DELETE);
            }
        }
    }

    // Rows that refer to the deleted ones may have to move to the inserted ones first
    private boolean isDeletedLast(@NotNull Order order) {
        return !table.selfReferences.isEmpty() || order.referenced().contains(this);
    }

    private void addInserts(@NotNull SQLUndoScript.ScriptWriter writer) throws DBException, IOException {
        if (!rows.get(Change.INSERT).isEmpty()) {
            writer.changeTable(table);
            addStatements(writer, Change.INSERT);
            writer.changeTable(null);
        }
    }

    private void addStatements(@NotNull SQLUndoScript.ScriptWriter writer, @NotNull Change change) throws DBException, IOException {
        for (SQLUndoScript.Row row : rows.get(change)) {
            writer.addStatement(row.statement());
        }
    }

    /**
     * Those of a script for one table.
     */
    @NotNull
    private List<String> getHeadLines() {
        List<String> lines = new ArrayList<>();
        lines.add(getTitleLine());
        lines.add(getSideLine(compare.source, compare.source.label));
        lines.add(getSideLine(compare.target, compare.target.label));
        lines.addAll(getRowLines());
        lines.add(ModelSQLMessages.model_sql_data_compare_script_later);
        lines.addAll(getWarningLines(!table.selfReferences.isEmpty()));
        return lines;
    }

    /**
     * Those of a script for several tables: what holds for all of them, then each table in the order of the script.
     */
    @NotNull
    private static List<String> getHeadLines(@NotNull Order order, @NotNull Script counts) {
        SQLDataCompare first = order.tables().getFirst().compare;
        List<String> lines = new ArrayList<>();
        lines.add(getTitleLine());
        lines.add(getSideLine(first.source, NLS.bind(ModelSQLMessages.model_sql_data_compare_source, getPlace(first.source))));
        lines.add(getSideLine(first.target, NLS.bind(ModelSQLMessages.model_sql_data_compare_target, getPlace(first.target))));
        lines.add(getCountLine(counts.inserts(), counts.updates(), counts.deletes()));
        lines.add(ModelSQLMessages.model_sql_data_compare_script_later);
        for (List<SQLDataCompareScript> circle : order.circles()) {
            lines.add(NLS.bind(ModelSQLMessages.model_sql_data_compare_script_circle,
                String.join(", ", circle.stream().map(script -> script.name).toList())));
        }
        for (LeftOut table : counts.leftOut()) {
            lines.add(NLS.bind(ModelSQLMessages.model_sql_data_compare_script_left_out,
                table.target().getName(), CommonUtils.notEmpty(table.error().getMessage())));
        }
        for (SQLDataCompareScript script : order.tables()) {
            script.getRowLines().forEach(line -> lines.add(script.name + ": " + line));
            script.getWarningLines(script.isDeletedLast(order)).forEach(line -> lines.add(script.name + ": " + line));
        }
        return lines;
    }

    @NotNull
    private static String getTitleLine() {
        return NLS.bind(ModelSQLMessages.model_sql_data_compare_script_title,
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ENGLISH).format(LocalDateTime.now()));
    }

    @NotNull
    private static String getSideLine(@NotNull SQLDataCompareSide side, @NotNull String label) {
        return NLS.bind(ModelSQLMessages.model_sql_data_compare_script_table,
            new Object[]{label, side.getDataSource().getContainer().getName(), side.dialect.table.database});
    }

    // The schema that the table is in
    @NotNull
    private static String getPlace(@NotNull SQLDataCompareSide side) {
        SQLUndoTable table = side.dialect.table;
        return table.getFullName(table.parts.subList(0, table.parts.size() - 1));
    }

    @NotNull
    private static String getCountLine(int inserts, int updates, int deletes) {
        return NLS.bind(ModelSQLMessages.model_sql_data_compare_script_rows,
            new Object[]{"%,d".formatted(inserts), "%,d".formatted(updates), "%,d".formatted(deletes)});
    }

    @NotNull
    private List<String> getRowLines() {
        int inserts = rows.get(Change.INSERT).size();
        int updates = rows.get(Change.UPDATE).size();
        List<String> lines = new ArrayList<>();
        lines.add(getCountLine(inserts, updates, rows.get(Change.DELETE).size()));
        if (changed > 0) {
            lines.add(NLS.bind(ModelSQLMessages.model_sql_data_compare_script_changed, "%,d".formatted(changed)));
        }
        if (notExact > 0) {
            lines.add(NLS.bind(ModelSQLMessages.model_sql_data_compare_script_not_exact, "%,d".formatted(notExact)));
        }
        if (inserts + updates > 0 && !result.skippedColumns().isEmpty()) {
            lines.add(NLS.bind(ModelSQLMessages.model_sql_data_compare_script_columns, String.join(", ",
                result.skippedColumns().stream().map(column -> column.name() + " (" + column.reason() + ")").toList())));
        }
        return lines;
    }

    /**
     * @param deletedLast rows are inserted before others are deleted
     */
    @NotNull
    private List<String> getWarningLines(boolean deletedLast) {
        boolean updates = !rows.get(Change.UPDATE).isEmpty();
        boolean deletes = !rows.get(Change.DELETE).isEmpty();
        List<String> lines = new ArrayList<>();
        if (!updates && !deletes && rows.get(Change.INSERT).isEmpty()) {
            return lines;
        }
        if (table.triggers) {
            lines.add(ModelSQLMessages.model_sql_data_compare_script_triggers);
        }
        Set<String> children = new LinkedHashSet<>();
        for (ForeignKey key : referrers) {
            if (foreignKeyChecked && (deletes && key.isDeleteAction() || updates && key.isUpdateAction()
                && updated.stream().anyMatch(column -> containsIgnoreCase(key.parentColumns(), column.name())))) {
                children.add(String.join(".", key.child()));
            }
        }
        if (!children.isEmpty()) {
            lines.add(NLS.bind(ModelSQLMessages.model_sql_data_compare_script_children, String.join(", ", children)));
        }
        if (referrerHidden && deletes) {
            lines.add(ModelSQLMessages.model_sql_undo_header_hidden);
        }
        if (!sorted) {
            lines.add(ModelSQLMessages.model_sql_data_compare_script_order);
        }
        if (deletedLast && deletes && !rows.get(Change.INSERT).isEmpty() && table.keys.size() > 1 || rows.get(Change.UPDATE).size() > 1
            && table.keys.stream().anyMatch(key -> updated.stream().anyMatch(column -> key.columns().contains(column.name())))) {
            lines.add(ModelSQLMessages.model_sql_data_compare_script_unique);
        }
        return lines;
    }

    private static boolean containsIgnoreCase(@NotNull Collection<String> names, @NotNull String name) {
        return names.stream().anyMatch(name::equalsIgnoreCase);
    }

    @NotNull
    static SQLDataCompareRefusedException refuseSize() {
        return SQLDataCompareDialect.refuse(ModelSQLMessages.model_sql_data_compare_script_refused_size, MAX_SIZE / (1024 * 1024));
    }
}
