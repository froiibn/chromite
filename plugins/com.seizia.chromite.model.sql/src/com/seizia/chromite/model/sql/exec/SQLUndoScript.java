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

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.Column;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.Key;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.SelfReference;
import com.seizia.chromite.model.sql.messages.ModelSQLMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.sql.Clob;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The script that brings back the rows an UPDATE or DELETE is about to change: one UPDATE or INSERT per row, written from the
 * values read just before the statement runs ({@link SQLAffectedRowsPreview#save}).
 *
 * 설계:
 * <ul>
 *     <li>틀린 스크립트는 없는 것보다 나쁘다. 값, 키, 테이블 가운데 하나라도 확실하지 않으면 {@link SQLUndoRefusedException}으로 거절한다.</li>
 *     <li>UPDATE는 사용자가 SET에 쓴 열만 되돌린다. 다른 세션이 그사이 바꾼 다른 열을 건드리지 않는다. 서버가 UPDATE마다 스스로 바꾸는 열
 *     ({@link Column#refreshed})만 더한다.</li>
 *     <li>행은 기본 키나 NULL이 없는 유니크 키로만 찾는다. 모든 열로 만든 조건은 같은 값의 다른 행까지 바꿀 수 있다.</li>
 *     <li>UPDATE가 바꿀 수 있는 열({@link #getChangedColumns})이 든 키는 쓰지 않는다. SET의 열만이 아니라 서버가 계산하는 열과 자기 참조의 CASCADE가
 *     바꾸는 열도 그렇다. 실행한 뒤에는 저장한 키가 행을 찾지 못하거나 다른 행을 찾는다. 트리거가 키를 바꾸는지는 알 수 없어 머리글에 적는다.</li>
 *     <li>쓴 글을 쿼리 창과 같은 파서({@link SQLScriptBatches})로 다시 나눠 본다. 문장이 그대로 나오고 매개변수나 변수가 없을 때만 내준다.</li>
 *     <li>자기 테이블을 참조하는 행은 부모부터 넣는다. 순서를 정할 수 없으면(순환) 머리글에 알린다.</li>
 *     <li>스크립트에는 COMMIT도 BEGIN도 없다. 확정하는 것은 쿼리 창의 커밋 방식과 사용자다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (docs/chromite/undo-script.md)
 * - 2026-12-26 계산 열이 든 키로 다른 행을 되돌리던 것을 고침: 바뀔 수 있는 열이 든 키는 건너뛰고 다음 유니크 키를 찾음. 자기 참조의
 *   ON UPDATE SET NULL·SET DEFAULT를 거절하고, 키의 형식을 쓸 수 없을 때의 이유를 나눔
 * - 2026-12-27 조인한 문장은 세면서 읽은 테이블을 그대로 씀
 * - 2026-12-27 값 읽기, 머리글, 글 쓰기를 결과 표의 저장({@link SQLUndoRowChanges})과 함께 씀 (작업 766)
 * - 2026-12-27 외래 키의 ON DELETE로 함께 지워지거나 바뀌는 행도 저장({@link SQLUndoChildRows}) (작업 768)
 * - 2026-12-27 ON CONFLICT가 있는 SQLite 테이블을 거절: REPLACE가 말없이 지운 행이 스크립트에 없었다 (작업 767)
 */
public final class SQLUndoScript {

    private static final Log log = Log.getLog(SQLUndoScript.class);

    /**
     * Rows of one script at most.
     */
    public static final int MAX_ROWS = 10_000;

    /**
     * Bytes of one script at most.
     */
    public static final long MAX_SIZE = 50L * 1024 * 1024;

    private static final String COMMENT = "-- ";
    static final String NULL = "NULL";
    private static final int MAX_STATEMENT_COMMENT = 4000;
    private static final int CHECKED_STATEMENTS = 200;
    private static final int CHECKED_LENGTH = 256 * 1024;

    /**
     * Where the script goes.
     */
    public interface Output {
        /**
         * Opens the file of the script. Called once, and only when there are rows to save. The caller of
         * {@link SQLAffectedRowsPreview#save} deletes the file when that does not end with
         * {@link SQLAffectedRowsPreview.Status#DONE}.
         *
         * @param table the name of the table, without its schema
         * @param kind  what the script undoes, for the name of the file: UPDATE, DELETE or SAVE
         */
        @NotNull
        Writer open(@NotNull String table, @NotNull String kind) throws IOException;
    }

    /**
     * One row of a script whose order matters.
     *
     * @param values the literals by the names of the columns
     */
    record Row(@NotNull SQLUndoTable table, @NotNull String statement, @NotNull Map<String, String> values) {
    }

    /**
     * What a DELETE does to other rows by the ON DELETE actions of foreign keys.
     *
     * @param deleted tables with the rows deleted
     * @param changed tables with the rows whose reference is cleared
     * @param unsaved the tables whose rows a script does not bring back
     */
    public record ChildRows(@NotNull List<TableRows> deleted, @NotNull List<TableRows> changed, @NotNull List<String> unsaved) {
        public static final ChildRows NONE = new ChildRows(List.of(), List.of(), List.of());

        public boolean isEmpty() {
            return deleted.isEmpty() && changed.isEmpty() && unsaved.isEmpty();
        }
    }

    public record TableRows(@NotNull String table, long rows) {
        @NotNull
        @Override
        public String toString() {
            return table + " (" + "%,d".formatted(rows) + ")";
        }
    }

    private final DBPDataSource dataSource;
    private final SQLAffectedRowsQuery query;
    private final String statementText;
    private final SQLUndoTable table;
    // What SET or the INSERT writes
    private final List<Column> columns;
    // What WHERE compares, empty for a DELETE
    private final List<Column> keys;
    private final LiteralCheck literalCheck;
    // Null when the statement does nothing to other rows by a foreign key
    @Nullable
    private final SQLUndoChildRows childRows;
    // The rows of the statement itself, kept only when there are child rows
    private final List<Row> statementRows = new ArrayList<>();
    private boolean referrerHidden;

    private SQLUndoScript(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLAffectedRowsQuery query,
        @NotNull String statementText,
        @NotNull SQLUndoTable table,
        @NotNull List<Column> columns,
        @NotNull List<Column> keys,
        @Nullable SQLUndoChildRows childRows
    ) {
        this.dataSource = dataSource;
        this.query = query;
        this.statementText = statementText;
        this.table = table;
        this.columns = columns;
        this.keys = keys;
        this.literalCheck = new LiteralCheck(columns);
        this.childRows = childRows;
    }

    /**
     * Reads the catalog and decides whether a script can be made for the statement.
     *
     * @throws SQLUndoRefusedException when it can't
     */
    @NotNull
    static SQLUndoScript create(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLUndoTable.Reader reader,
        @NotNull SQLAffectedRowsQuery query,
        @NotNull String statementText
    ) throws DBException {
        SQLAffectedRowsQuery.Target target = query.getTarget();
        if (target.update() && target.setColumns() == null) {
            throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_set);
        }
        SQLUndoTable table = query.getTable() != null ? query.getTable() : SQLUndoTable.read(dataSource.getSQLDialect(), reader, target);
        if (table.conflictActions) {
            // REPLACE deletes other rows without counting them, also when the script inserts the deleted rows again
            throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_conflict);
        }
        List<Column> columns;
        List<Column> keys;
        if (target.update()) {
            Set<Column> set = new LinkedHashSet<>();
            for (SQLAffectedRowsQuery.Name name : target.setColumns()) {
                Column column = table.findColumn(name);
                if (column == null || !column.written()) {
                    throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_set);
                }
                set.add(column);
            }
            table.columns.stream().filter(Column::refreshed).forEach(set::add);
            keys = getKeyColumns(table, getChangedColumns(table, set));
            columns = List.copyOf(set);
        } else {
            columns = table.columns.stream().filter(Column::written).toList();
            keys = List.of();
        }
        List<Column> unknown = columns.stream().filter(column -> column.codec() == null).toList();
        if (!unknown.isEmpty() || columns.isEmpty()) {
            throw SQLUndoTable.refuseColumns(unknown);
        }
        return new SQLUndoScript(dataSource, query, statementText, table, columns, keys,
            target.update() ? null : SQLUndoChildRows.create(dataSource, reader, table, false));
    }

    /**
     * The columns that an UPDATE can change: those it sets, those the server computes (from any other column), and those that
     * follow a changed key by ON UPDATE CASCADE of a foreign key to the same table. The script undoes a cascade by itself: it
     * sets the old key again, and the server changes the rows that refer to it once more.
     *
     * @throws SQLUndoRefusedException when the server clears or replaces values of other rows of the table
     */
    @NotNull
    static Set<Column> getChangedColumns(@NotNull SQLUndoTable table, @NotNull Set<Column> set) throws DBException {
        Set<Column> changed = new LinkedHashSet<>(set);
        table.columns.stream().filter(column -> !column.written()).forEach(changed::add);
        boolean added = true;
        while (added) {
            added = false;
            for (SelfReference reference : table.selfReferences) {
                if (reference.parentColumns().stream().map(table::findColumn).noneMatch(changed::contains)) {
                    continue;
                }
                if (reference.onUpdate().startsWith("SET")) {
                    throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_cascade_update);
                }
                if (reference.isUpdateCascade()) {
                    added |= changed.addAll(reference.columns().stream().map(table::findColumn).toList());
                }
            }
        }
        return changed;
    }

    /**
     * The primary key, else the first unique key, that finds one row before and after the statement.
     *
     * @throws SQLUndoRefusedException when there is none
     */
    @NotNull
    static List<Column> getKeyColumns(@NotNull SQLUndoTable table, @NotNull Set<Column> changed) throws DBException {
        String refusal = ModelSQLMessages.model_sql_undo_refused_no_key;
        for (Key key : table.keys) {
            if (!key.identifying()) {
                continue;
            }
            List<Column> columns = key.columns().stream().map(table::findColumn).toList();
            if (columns.stream().anyMatch(changed::contains)) {
                refusal = ModelSQLMessages.model_sql_undo_refused_key_changed;
            } else if (columns.stream().allMatch(column -> column != null && column.codec() != null && column.codec().comparable())) {
                return columns;
            } else if (refusal.equals(ModelSQLMessages.model_sql_undo_refused_no_key)) {
                refusal = ModelSQLMessages.model_sql_undo_refused_key_type;
            }
        }
        throw new SQLUndoRefusedException(refusal);
    }

    boolean isFailureMayChange() {
        return table.failureMayChange || childRows != null && childRows.isFailureMayChange();
    }

    boolean hasChildRows() {
        return childRows != null;
    }

    @NotNull
    ChildRows getChildRows() {
        return childRows == null ? ChildRows.NONE : childRows.getChildRows();
    }

    /**
     * Rows of the statement that the database may leave out of its number, because other ones of them delete these too.
     */
    long countCascadedRows() {
        return childRows == null || table.cascadedRowsCounted ? 0 : childRows.countCascadedRows();
    }

    /**
     * Finds the other rows without reading what the script writes.
     */
    void findChildRows(@NotNull SQLUndoChildRows.RowSource source, long count) throws DBException {
        List<String> expressions = new ArrayList<>();
        addExpressions(expressions, childRows.getKeyColumns());
        if (!expressions.isEmpty()) {
            source.read(query.getRowsText(String.join(", ", expressions)), resultSet -> {
                while (resultSet.nextRow()) {
                    childRows.addRow(resultSet, 0);
                }
            });
        }
        childRows.read(source, count, 0, 0, false, List.of());
    }

    /**
     * Reads the rows of the statement from {@link #getRowsText} and keeps them for {@link #writeAll}, then the other rows.
     *
     * @param size what {@link #checkSize} gave
     */
    void readAll(@NotNull SQLUndoChildRows.RowSource source, long count, double size) throws DBException {
        long[] textSize = {0};
        int index = (table.getRowExpression() == null ? 0 : 1) + countExpressions(getReadColumns());
        source.read(getRowsText(), resultSet -> {
            while (resultSet.nextRow()) {
                Row row = readRow(resultSet);
                textSize[0] += row.statement().getBytes(StandardCharsets.UTF_8).length + 2;
                if (statementRows.size() == count) {
                    throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_changed);
                }
                if (textSize[0] > MAX_SIZE) {
                    throw refuseSize();
                }
                statementRows.add(row);
                childRows.addRow(resultSet, index);
            }
        });
        if (statementRows.size() != count) {
            throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_changed);
        }
        childRows.read(source, count, size, textSize[0], true, List.of());
    }

    /**
     * Asks whether the login may not see all foreign keys that point at the tables. Only where the database can say so.
     */
    void checkReferrers(@NotNull SQLUndoTable.Reader reader) {
        referrerHidden = !query.getTarget().update() && isReferrerHidden(reader, table, childRows);
    }

    static boolean isReferrerHidden(@NotNull SQLUndoTable.Reader reader, @NotNull SQLUndoTable table, @Nullable SQLUndoChildRows childRows) {
        List<List<String>> tables = new ArrayList<>(List.of(table.parts));
        if (childRows != null) {
            tables.addAll(childRows.getDeletedTables());
        }
        try {
            for (List<String> parts : tables) {
                if (table.isReferrerHidden(reader, parts)) {
                    return true;
                }
            }
        } catch (DBException e) {
            log.debug("Can't ask for the rights of the login: " + e.getClass().getName());
        }
        return false;
    }

    /**
     * Refuses more rows than a script takes.
     */
    static void checkCount(long count) throws DBException {
        if (count > MAX_ROWS) {
            throw new SQLUndoRefusedException(NLS.bind(ModelSQLMessages.model_sql_undo_refused_rows, "%,d".formatted(MAX_ROWS)));
        }
    }

    /**
     * Refuses rows whose values are larger than a script takes, before they are read.
     *
     * @return the size of the values, as far as their types have no small limit
     */
    double checkSize(@NotNull SQLUndoTable.Reader reader) throws DBException {
        String sizes = getSizeExpressions(getReadColumns());
        double size = sizes.isEmpty() ? 0 : getSize(SQLUndoTable.readRow(reader, query.getRowsText(sizes)));
        if (size > MAX_SIZE) {
            throw refuseSize();
        }
        return size;
    }

    /**
     * The select list for the size of the values of rows, empty when no type of the columns needs it.
     */
    @NotNull
    static String getSizeExpressions(@NotNull List<Column> columns) {
        return String.join(", ", columns.stream().filter(column -> column.codec().size() != null)
            .map(column -> "COALESCE(SUM(CAST(" + column.codec().size() + " AS DECIMAL(20))), 0)").toList());
    }

    static double getSize(@NotNull String[] sizes) {
        double size = 0;
        for (String value : sizes) {
            size += CommonUtils.toDouble(value);
        }
        return size;
    }

    @NotNull
    static SQLUndoRefusedException refuseSize() {
        return new SQLUndoRefusedException(NLS.bind(ModelSQLMessages.model_sql_undo_refused_size, MAX_SIZE / (1024 * 1024)));
    }

    @NotNull
    private List<Column> getReadColumns() {
        Set<Column> read = new LinkedHashSet<>(keys);
        read.addAll(columns);
        return List.copyOf(read);
    }

    /**
     * The SELECT of all rows as {@link #write} reads them.
     */
    @NotNull
    String getRowsText() {
        List<String> expressions = new ArrayList<>();
        if (table.getRowExpression() != null) {
            expressions.add(table.getRowExpression());
        }
        addExpressions(expressions, getReadColumns());
        if (childRows != null) {
            addExpressions(expressions, childRows.getKeyColumns());
        }
        return query.getRowsText(String.join(", ", expressions));
    }

    /**
     * Adds what {@link #readLiterals} reads.
     */
    static void addExpressions(@NotNull List<String> expressions, @NotNull List<Column> columns) {
        for (Column column : columns) {
            expressions.add("CASE WHEN " + column.quotedName() + " IS NULL THEN 1 ELSE 0 END");
            expressions.addAll(column.codec().expressions());
        }
    }

    /**
     * The number of expressions that {@link #addExpressions} adds.
     */
    static int countExpressions(@NotNull List<Column> columns) {
        return columns.stream().mapToInt(column -> 1 + column.codec().expressions().size()).sum();
    }

    /**
     * Writes the script for the rows of {@link #getRowsText}.
     *
     * @param count the number of rows expected
     */
    void write(@NotNull DBCResultSet resultSet, long count, @NotNull Output output) throws DBException {
        boolean update = query.getTarget().update();
        try (Writer writer = output.open(table.name, update ? "UPDATE" : "DELETE")) {
            ScriptWriter script = new ScriptWriter(dataSource, table, writer, !update);
            // INSERTs of a table that refers to itself are ordered when all are known
            boolean ordered = !update && !table.selfReferences.isEmpty();
            List<Row> rows = new ArrayList<>();
            if (!ordered) {
                writeHead(script, count, true);
            }
            long read = 0;
            long size = 0;
            while (resultSet.nextRow()) {
                if (++read > count) {
                    throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_changed);
                }
                Row row = readRow(resultSet);
                if (ordered) {
                    size += row.statement().length();
                    if (size > MAX_SIZE) {
                        throw refuseSize();
                    }
                    rows.add(row);
                } else {
                    script.addStatement(row.statement());
                }
            }
            if (read != count) {
                throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_changed);
            }
            if (ordered) {
                List<Row> sorted = sortParentsFirst(rows, table.selfReferences.stream()
                    .map(reference -> new SQLUndoChildRows.Link(table, reference.columns(), table, reference.parentColumns())).toList());
                writeHead(script, count, sorted != null);
                for (Row row : sorted != null ? sorted : rows) {
                    script.addStatement(row.statement());
                }
            }
            script.end();
        } catch (IOException e) {
            throw new DBException(CommonUtils.notEmpty(e.getMessage()), e);
        }
    }

    /**
     * Writes the script for the rows of {@link #readAll}: every table after those it refers to, then the references that were
     * cleared.
     */
    void writeAll(@NotNull Output output) throws DBException {
        List<Row> inserts = new ArrayList<>();
        boolean parentsFirst = true;
        for (SQLUndoChildRows.Group group : childRows.getInserts(statementRows)) {
            List<Row> sorted = sortParentsFirst(group.rows(), group.links());
            parentsFirst &= sorted != null;
            inserts.addAll(sorted != null ? sorted : group.rows());
        }
        try (Writer writer = output.open(table.name, "DELETE")) {
            ScriptWriter script = new ScriptWriter(dataSource, inserts.getFirst().table(), writer, true);
            writeHead(script, statementRows.size(), parentsFirst);
            for (Row row : inserts) {
                script.changeTable(row.table());
                script.addStatement(row.statement());
            }
            script.changeTable(null);
            for (Row row : childRows.getUpdates()) {
                script.addStatement(row.statement());
            }
            script.end();
        } catch (IOException e) {
            throw new DBException(CommonUtils.notEmpty(e.getMessage()), e);
        }
    }

    /**
     * Checks literals of the rows written on the server where the database needs it.
     */
    void checkValues(@NotNull SQLUndoTable.Reader reader) throws DBException {
        literalCheck.run(table, reader);
    }

    /**
     * The first literal of each column that is not NULL, to be checked on the server by the expression that finds its row again.
     */
    static final class LiteralCheck {
        private final Map<String, Map<Column, String>> literals = new LinkedHashMap<>();
        private final Set<Column> uncheckedColumns;

        LiteralCheck(@NotNull Collection<Column> columns) {
            uncheckedColumns = new LinkedHashSet<>(columns);
        }

        /**
         * @param row the value of {@link SQLUndoTable#getRowExpression}, null when there is none
         */
        void add(@Nullable String row, @NotNull Column column, @NotNull String literal) {
            if (row != null && uncheckedColumns.remove(column)) {
                literals.computeIfAbsent(row, k -> new LinkedHashMap<>()).put(column, literal);
            }
        }

        void run(@NotNull SQLUndoTable table, @NotNull SQLUndoTable.Reader reader) throws DBException {
            for (Map.Entry<String, Map<Column, String>> entry : literals.entrySet()) {
                Column wrong = table.checkRow(reader, entry.getKey(), List.copyOf(entry.getValue().keySet()), List.copyOf(entry.getValue().values()));
                if (wrong != null) {
                    throw SQLUndoTable.refuseColumns(List.of(wrong));
                }
            }
        }
    }

    @NotNull
    private Row readRow(@NotNull DBCResultSet resultSet) throws DBException {
        int index = 0;
        String rowKey = null;
        if (table.getRowExpression() != null) {
            rowKey = readText(resultSet.getAttributeValue(index++));
        }
        Map<Column, String> values = readLiterals(resultSet, index, getReadColumns(), keys);
        for (Column column : columns) {
            String literal = values.get(column);
            if (!literal.equals(NULL)) {
                literalCheck.add(rowKey, column, literal);
            }
        }
        List<String> written = columns.stream().map(values::get).toList();
        if (query.getTarget().update()) {
            return new Row(table, table.getUpdate(columns, written, keys, keys.stream().map(values::get).toList()), Map.of());
        }
        if (childRows != null) {
            return new Row(table, table.getInsert(columns, written), getValuesByName(values));
        }
        Map<String, String> referenceValues = new HashMap<>();
        for (SelfReference reference : table.selfReferences) {
            for (List<String> names : List.of(reference.columns(), reference.parentColumns())) {
                for (String name : names) {
                    Column column = table.findColumn(name);
                    referenceValues.put(name, column == null ? null : values.get(column));
                }
            }
        }
        return new Row(table, table.getInsert(columns, written), referenceValues);
    }

    @NotNull
    static Map<String, String> getValuesByName(@NotNull Map<Column, String> values) {
        Map<String, String> result = new HashMap<>();
        values.forEach((column, value) -> result.put(column.name(), value));
        return result;
    }

    /**
     * The literals of one row, read by {@link #addExpressions}.
     *
     * @param index the first column of the result set to read
     * @param keys  those of the columns that WHERE compares
     */
    @NotNull
    static Map<Column, String> readLiterals(
        @NotNull DBCResultSet resultSet,
        int index,
        @NotNull List<Column> columns,
        @NotNull Collection<Column> keys
    ) throws DBException {
        Map<Column, String> literals = new HashMap<>();
        for (Column column : columns) {
            boolean key = keys.contains(column);
            String literal = readLiteral(resultSet, index, column, key);
            if (key && literal.equals(NULL)) {
                throw SQLUndoTable.refuseColumns(List.of(column));
            }
            literals.put(column, literal);
            index += countExpressions(List.of(column));
        }
        return literals;
    }

    /**
     * @param key the literal is compared with the column, else assigned to it
     * @return {@link #NULL} for NULL
     */
    @NotNull
    static String readLiteral(@NotNull DBCResultSet resultSet, int index, @NotNull Column column, boolean key) throws DBException {
        if (SQLUndoTable.isTrue(readText(resultSet.getAttributeValue(index)))) {
            return NULL;
        }
        String[] texts = new String[column.codec().expressions().size()];
        for (int i = 0; i < texts.length; i++) {
            texts[i] = readText(resultSet.getAttributeValue(index + 1 + i));
        }
        // The server gave no text for a value that is there: a value longer than it can convert
        String literal = texts[0] == null || !SQLUndoText.isReadable(texts[0]) ? null : column.codec().writer().write(texts, key);
        if (literal == null || literal.isBlank()) {
            throw SQLUndoTable.refuseColumns(List.of(column));
        }
        return literal;
    }

    @Nullable
    static String readText(@Nullable Object value) throws DBException {
        if (value instanceof Clob clob) {
            StringBuilder text = new StringBuilder();
            char[] buffer = new char[8192];
            try (Reader reader = clob.getCharacterStream()) {
                for (int length = reader.read(buffer); length >= 0; length = reader.read(buffer)) {
                    text.append(buffer, 0, length);
                    if (text.length() > MAX_SIZE) {
                        throw refuseSize();
                    }
                }
            } catch (SQLException | IOException e) {
                throw new DBException("Can't read a large text", e);
            }
            return text.toString();
        }
        return value == null ? null : value.toString();
    }

    /**
     * The rows with every row after the rows it refers to, or null when they refer to each other in a circle.
     */
    @Nullable
    static List<Row> sortParentsFirst(@NotNull List<Row> rows, @NotNull List<SQLUndoChildRows.Link> links) {
        List<Map<String, Integer>> parents = new ArrayList<>();
        for (SQLUndoChildRows.Link link : links) {
            Map<String, Integer> index = new HashMap<>();
            for (int i = 0; i < rows.size(); i++) {
                String value = rows.get(i).table() == link.parent() ? getReferenceValue(rows.get(i), link.parentColumns()) : null;
                // Two rows that differ in case or trailing spaces only: which one is meant is not known
                if (value != null && index.put(value, i) != null) {
                    return null;
                }
            }
            parents.add(index);
        }
        List<Row> result = new ArrayList<>(rows.size());
        // 0 not visited, 1 its parents are being visited, 2 added
        int[] state = new int[rows.size()];
        List<Integer> path = new ArrayList<>();
        for (int start = 0; start < rows.size(); start++) {
            path.add(start);
            while (!path.isEmpty()) {
                int current = path.getLast();
                int next = -1;
                if (state[current] == 0) {
                    state[current] = 1;
                }
                if (state[current] == 1) {
                    for (int i = 0; i < parents.size() && next < 0; i++) {
                        SQLUndoChildRows.Link link = links.get(i);
                        String value = rows.get(current).table() == link.child()
                            ? getReferenceValue(rows.get(current), link.columns()) : null;
                        Integer parent = value == null ? null : parents.get(i).get(value);
                        if (parent != null && parent != current && state[parent] != 2) {
                            if (state[parent] == 1) {
                                return null;
                            }
                            next = parent;
                        }
                    }
                    if (next < 0) {
                        state[current] = 2;
                        result.add(rows.get(current));
                    }
                }
                if (next < 0) {
                    path.removeLast();
                } else {
                    path.add(next);
                }
            }
        }
        return result;
    }

    // Null when a column is NULL: the row refers to nothing. In the loosest reading of equality, as collations may have it
    @Nullable
    private static String getReferenceValue(@NotNull Row row, @NotNull List<String> columns) {
        StringBuilder result = new StringBuilder();
        for (String column : columns) {
            String value = row.values().get(column);
            if (value == null || value.equals(NULL)) {
                return null;
            }
            result.append(value.toUpperCase(Locale.ENGLISH).replaceFirst(" +'$", "'")).append('\n');
        }
        return result.toString();
    }

    private void writeHead(@NotNull ScriptWriter script, long count, boolean parentsFirst) throws DBException, IOException {
        boolean update = query.getTarget().update();
        List<String> lines = getHeadLines(dataSource, table);
        lines.add(NLS.bind(ModelSQLMessages.model_sql_undo_header_rows, count));
        addChildLines(lines, getChildRows(), referrerHidden);
        lines.add(ModelSQLMessages.model_sql_undo_header_statement);
        String statement = statementText.strip();
        boolean cut = statement.length() > MAX_STATEMENT_COMMENT;
        for (String line : (cut ? statement.substring(0, MAX_STATEMENT_COMMENT) + " ..." : statement).split("\\R")) {
            lines.add("  " + line);
        }
        addLimitLines(lines, table.triggers || childRows != null && childRows.hasTriggers(false),
            update || childRows != null && childRows.hasTriggers(true));
        if (!parentsFirst) {
            lines.add(ModelSQLMessages.model_sql_undo_header_order);
        }
        if (update && count > 1 && table.keys.stream().anyMatch(key -> columns.stream().anyMatch(column -> key.columns().contains(column.name())))) {
            lines.add(ModelSQLMessages.model_sql_undo_header_unique);
        }
        script.begin(lines);
    }

    /**
     * Adds what became of the rows of other tables.
     */
    static void addChildLines(@NotNull List<String> lines, @NotNull ChildRows children, boolean referrerHidden) {
        if (!children.deleted().isEmpty()) {
            lines.add(NLS.bind(ModelSQLMessages.model_sql_undo_header_child_deleted, join(children.deleted())));
        }
        if (!children.changed().isEmpty()) {
            lines.add(NLS.bind(ModelSQLMessages.model_sql_undo_header_child_changed, join(children.changed())));
        }
        if (!children.unsaved().isEmpty()) {
            lines.addAll(NLS.bind(ModelSQLMessages.model_sql_undo_header_unsaved, join(children.unsaved())).lines().toList());
        }
        if (referrerHidden) {
            lines.add(ModelSQLMessages.model_sql_undo_header_hidden);
        }
    }

    @NotNull
    private static String join(@NotNull List<?> tables) {
        return String.join(", ", tables.stream().map(Object::toString).toList());
    }

    /**
     * The first lines of the header.
     */
    @NotNull
    static List<String> getHeadLines(@NotNull DBPDataSource dataSource, @NotNull SQLUndoTable table) {
        List<String> lines = new ArrayList<>();
        lines.add(NLS.bind(ModelSQLMessages.model_sql_undo_header_title,
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ENGLISH).format(LocalDateTime.now())));
        lines.add(NLS.bind(ModelSQLMessages.model_sql_undo_header_connection, dataSource.getContainer().getName(), table.database));
        return lines;
    }

    /**
     * Adds what no script undoes.
     *
     * @param triggers a table of the script has triggers
     * @param keys     the script finds rows by their keys
     */
    static void addLimitLines(@NotNull List<String> lines, boolean triggers, boolean keys) {
        // A sentence a line
        lines.addAll(ModelSQLMessages.model_sql_undo_header_limits.lines().toList());
        if (triggers) {
            lines.add(ModelSQLMessages.model_sql_undo_header_triggers);
            if (keys) {
                lines.add(ModelSQLMessages.model_sql_undo_header_trigger_key);
            }
        }
    }

    /**
     * A line of the header of a script, with its line break.
     */
    @NotNull
    public static String getCommentLine(@NotNull String text) {
        return (COMMENT + SQLUndoText.toCommentText(text)).stripTrailing() + "\n";
    }

    /**
     * Writes the text in parts, each read back first as the query window reads it.
     */
    static final class ScriptWriter {
        private final DBPDataSource dataSource;
        private final Writer writer;
        // Around the statements when INSERTs are among them, null when the table needs nothing
        @Nullable
        private String prologue;
        @Nullable
        private String epilogue;
        // The table of the INSERTs, null for other statements
        @Nullable
        private SQLUndoTable insertTable;
        private final StringBuilder part = new StringBuilder();
        private final List<String> statements = new ArrayList<>();
        // The prologue is in the part being written
        private boolean first = true;
        private long size;

        ScriptWriter(@NotNull DBPDataSource dataSource, @NotNull SQLUndoTable table, @NotNull Writer writer, boolean inserts) {
            this.dataSource = dataSource;
            this.writer = writer;
            this.insertTable = inserts ? table : null;
            this.prologue = inserts ? table.getInsertPrologue() : null;
            this.epilogue = inserts ? table.getInsertEpilogue() : null;
        }

        void begin(@NotNull List<String> headLines) {
            for (String line : headLines) {
                part.append(getCommentLine(line));
            }
            part.append('\n');
            if (prologue != null) {
                part.append(prologue).append('\n');
            }
        }

        /**
         * The next statements are INSERTs into the table, or none with null.
         */
        void changeTable(@Nullable SQLUndoTable table) throws DBException, IOException {
            if (table == insertTable) {
                return;
            }
            String next = table == null ? null : table.getInsertPrologue();
            if (prologue != null || next != null) {
                end();
                first = true;
                prologue = next;
                epilogue = table == null ? null : table.getInsertEpilogue();
                if (prologue != null) {
                    part.append(prologue).append('\n');
                }
            }
            insertTable = table;
        }

        void end() throws DBException, IOException {
            if (epilogue != null) {
                part.append(epilogue).append('\n');
            }
            writePart(true);
        }

        void addStatement(@NotNull String statement) throws DBException, IOException {
            if (statement.indexOf('\n') >= 0 || statement.indexOf('\r') >= 0) {
                throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_unreadable);
            }
            statements.add(statement);
            part.append(statement).append(";\n");
            if (statements.size() >= CHECKED_STATEMENTS || part.length() >= CHECKED_LENGTH) {
                writePart(false);
            }
        }

        private void writePart(boolean last) throws DBException, IOException {
            String text = part.toString();
            size += text.getBytes(StandardCharsets.UTF_8).length;
            if (size > MAX_SIZE) {
                throw refuseSize();
            }
            // A block that opens in one part and closes in another is read to its end only when it is whole
            if (!isReadAsWritten((prologue != null && !first ? prologue + "\n" : "") + text + (epilogue != null && !last ? epilogue : ""))) {
                throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_unreadable);
            }
            first = false;
            writer.write(text);
            part.setLength(0);
            statements.clear();
        }

        private boolean isReadAsWritten(@NotNull String text) {
            if (text.contains("${")) {
                return false;
            }
            List<SQLScriptElement> elements = SQLScriptBatches.extractQueries(dataSource, text, 0, text.length());
            for (SQLScriptElement element : elements) {
                if (!(element instanceof SQLQuery statement) || !CommonUtils.isEmpty(statement.getParameters())) {
                    return false;
                }
            }
            if (SQLReadOnlyCheck.isTransactSql(dataSource.getSQLDialect())) {
                // One batch
                return statements.isEmpty()
                    || elements.size() == 1 && elements.getFirst().getText().contains(String.join(";\n", statements));
            }
            if (elements.size() != statements.size()) {
                return false;
            }
            for (int i = 0; i < elements.size(); i++) {
                // The first may have the header before it
                if (!elements.get(i).getText().endsWith(statements.get(i))) {
                    return false;
                }
            }
            return true;
        }
    }
}
