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
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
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
 *     <li>행 수의 한도를 넘으면 거절한다. 일부만 든 스크립트를 말없이 만들지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (docs/chromite/data-compare.md)
 */
public final class SQLDataCompareScript {

    /**
     * Rows of one script at most.
     */
    public static final int MAX_ROWS = SQLUndoScript.MAX_ROWS;
    // Characters: of the values read from each table, and of the statements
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
     * @param text     null when no row was left
     * @param changed  rows left out because they are not in the same group of the comparison any more
     * @param notExact rows left out because a value can't be compared or written exactly
     */
    public record Script(@Nullable String text, int inserts, int updates, int deletes, int changed, long notExact) {
    }

    private final DBRProgressMonitor monitor;
    private final SQLDataCompare compare;
    private final SQLDataCompare.Result result;
    private final Set<Change> changes;
    private final SQLDataCompareDialect source;
    private final SQLDataCompareDialect target;
    private final SQLUndoTable table;

    private Plan plan;
    private Map<String, Writing> writings;
    private List<ForeignKey> referrers;
    private boolean referrerHidden;
    private final Map<Change, List<SQLUndoScript.Row>> rows = new HashMap<>();
    private final Set<Column> updated = new LinkedHashSet<>();
    private long size;
    private int changed;
    private long notExact;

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
    }

    /**
     * Reads the rows of the chosen groups again, in sessions of its own, and writes the script. Nothing is run.
     *
     * @param result what the comparison of the same tables gave
     * @throws SQLDataCompareRefusedException when no script can be made
     */
    @NotNull
    public static Script create(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntity source,
        @NotNull DBSEntity target,
        @NotNull SQLDataCompare.Result result,
        @NotNull Set<Change> changes
    ) throws DBException {
        long count = changes.stream().mapToLong(change -> getGroup(result, change).count()).sum();
        if (count > MAX_ROWS) {
            throw SQLDataCompareDialect.refuse(ModelSQLMessages.model_sql_data_compare_script_refused_rows,
                "%,d".formatted(count), "%,d".formatted(MAX_ROWS));
        }
        SQLDataCompare compare = new SQLDataCompare(source, target);
        try {
            compare.open(monitor);
            SQLDataCompareScript script = new SQLDataCompareScript(monitor, compare, result, changes);
            script.prepare();
            if (changes.contains(Change.UPDATE) || result.different().count() == 0) {
                // They may be different as well
                script.notExact = result.notCompared().count();
            }
            script.readRows();
            return script.write();
        } catch (DBException e) {
            if (monitor.isCanceled()) {
                // Nothing is written, so whatever the canceled statement reports is the user's cancel
                throw new DBInterruptedException("Canceled", e);
            }
            throw e;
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
            referrers = table.readReferrers(reader, table.parts);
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

    private void readRows() throws DBException {
        int count = changes.stream().mapToInt(change -> getGroup(result, change).keys().size()).sum();
        int read = 0;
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
        size += written.statement().length();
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

    //////////////////////////////////////////////////////////////
    // Text

    @NotNull
    private Script write() throws DBException {
        List<SQLUndoScript.Row> inserts = rows.get(Change.INSERT);
        List<SQLUndoScript.Row> updates = rows.get(Change.UPDATE);
        List<SQLUndoScript.Row> deletes = rows.get(Change.DELETE);
        Script counts = new Script(null, inserts.size(), updates.size(), deletes.size(), changed, notExact);
        if (inserts.isEmpty() && updates.isEmpty() && deletes.isEmpty()) {
            return counts;
        }
        List<SQLUndoScript.Row> sortedInserts = sortParentsFirst(inserts);
        List<SQLUndoScript.Row> sortedDeletes = sortParentsFirst(deletes);
        StringWriter text = new StringWriter();
        try {
            SQLUndoScript.ScriptWriter writer = new SQLUndoScript.ScriptWriter(compare.target.getDataSource(), table, text, false);
            writer.begin(getHeadLines(counts, sortedInserts != null && sortedDeletes != null));
            if (sortedInserts != null) {
                inserts = sortedInserts;
            }
            deletes = sortedDeletes == null ? deletes : sortedDeletes.reversed();
            boolean insertsFirst = !table.selfReferences.isEmpty();
            if (insertsFirst) {
                addInserts(writer, inserts);
            } else {
                addStatements(writer, deletes);
            }
            addStatements(writer, updates);
            if (insertsFirst) {
                addStatements(writer, deletes);
            } else {
                addInserts(writer, inserts);
            }
            writer.end();
        } catch (SQLUndoRefusedException e) {
            throw SQLDataCompareDialect.refuse(ModelSQLMessages.model_sql_data_compare_script_refused_unreadable);
        } catch (IOException e) {
            throw new DBException(CommonUtils.notEmpty(e.getMessage()), e);
        }
        return new Script(text.toString(), counts.inserts(), counts.updates(), counts.deletes(), changed, notExact);
    }

    private void addInserts(@NotNull SQLUndoScript.ScriptWriter writer, @NotNull List<SQLUndoScript.Row> rows) throws DBException, IOException {
        if (!rows.isEmpty()) {
            writer.changeTable(table);
            addStatements(writer, rows);
            writer.changeTable(null);
        }
    }

    private static void addStatements(@NotNull SQLUndoScript.ScriptWriter writer, @NotNull List<SQLUndoScript.Row> rows)
        throws DBException, IOException {
        for (SQLUndoScript.Row row : rows) {
            writer.addStatement(row.statement());
        }
    }

    @NotNull
    private List<String> getHeadLines(@NotNull Script counts, boolean ordered) {
        List<String> lines = new ArrayList<>();
        lines.add(NLS.bind(ModelSQLMessages.model_sql_data_compare_script_title,
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ENGLISH).format(LocalDateTime.now())));
        for (SQLDataCompareSide side : List.of(compare.source, compare.target)) {
            lines.add(NLS.bind(ModelSQLMessages.model_sql_data_compare_script_table, new Object[]{
                side.label, side.getDataSource().getContainer().getName(), side.dialect.table.database}));
        }
        lines.add(NLS.bind(ModelSQLMessages.model_sql_data_compare_script_rows, new Object[]{
            "%,d".formatted(counts.inserts()), "%,d".formatted(counts.updates()), "%,d".formatted(counts.deletes())}));
        if (changed > 0) {
            lines.add(NLS.bind(ModelSQLMessages.model_sql_data_compare_script_changed, "%,d".formatted(changed)));
        }
        if (notExact > 0) {
            lines.add(NLS.bind(ModelSQLMessages.model_sql_data_compare_script_not_exact, "%,d".formatted(notExact)));
        }
        if (counts.inserts() + counts.updates() > 0 && !result.skippedColumns().isEmpty()) {
            lines.add(NLS.bind(ModelSQLMessages.model_sql_data_compare_script_columns, String.join(", ",
                result.skippedColumns().stream().map(column -> column.name() + " (" + column.reason() + ")").toList())));
        }
        lines.add(ModelSQLMessages.model_sql_data_compare_script_later);
        if (table.triggers) {
            lines.add(ModelSQLMessages.model_sql_data_compare_script_triggers);
        }
        Set<String> children = new LinkedHashSet<>();
        for (ForeignKey key : referrers) {
            if (counts.deletes() > 0 && key.isDeleteAction() || counts.updates() > 0 && key.isUpdateAction()
                && updated.stream().anyMatch(column -> containsIgnoreCase(key.parentColumns(), column.name()))) {
                children.add(String.join(".", key.child()));
            }
        }
        if (!children.isEmpty()) {
            lines.add(NLS.bind(ModelSQLMessages.model_sql_data_compare_script_children, String.join(", ", children)));
        }
        if (referrerHidden && counts.deletes() > 0) {
            lines.add(ModelSQLMessages.model_sql_undo_header_hidden);
        }
        if (!ordered) {
            lines.add(ModelSQLMessages.model_sql_data_compare_script_order);
        }
        if (counts.updates() > 1 && table.keys.stream().anyMatch(key -> updated.stream().anyMatch(column -> key.columns().contains(column.name())))) {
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
