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
import com.seizia.chromite.model.sql.exec.SQLUndoTable.Column;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.ForeignKey;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.Key;
import com.seizia.chromite.model.sql.messages.ModelSQLMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The rows that a DELETE deletes or changes besides those of its own table, by the ON DELETE actions of the foreign keys that
 * point at them, at every depth.
 *
 * 설계:
 * <ul>
 *     <li>지울 행에서 시작해 외래 키를 하나씩 따라간다. 자식 행은 부모 테이블과의 비교를 서버에 맡겨 찾는다(EXISTS). 부모 행은 이미 읽은 키의
 *     리터럴로 고른다. 자기 참조와 서로 참조하는 테이블도 같은 길로 끝까지 간다: 한 번 읽은 행은 다시 따라가지 않는다.</li>
 *     <li>한 테이블의 행은 모두 저장하거나 하나도 저장하지 않는다. 저장하지 못하는 테이블은 이름을 알리고, 문장의 테이블과 나머지는 그대로
 *     저장한다. 부모 행이 돌아오지 않으면 자식 행도 넣을 수 없으므로 그 아래 테이블도 이름을 알린다.</li>
 *     <li>읽을 수 없는 테이블의 아래에서는 행이 있는지 알 수 없다. 그때는 외래 키가 이어진 테이블을 모두 알린다. 빠진 것을 말하지 않는 것보다 낫다.</li>
 *     <li>SET NULL·SET DEFAULT의 행은 지워지는 행과 따로 센다({@link Node#delete}). 두 길로 함께 닿은 행은 지워진 행이다.</li>
 *     <li>스크립트에는 부모부터 넣고 바뀐 열은 마지막에 되돌린다. 테이블끼리 서로 참조하면 행 단위로 순서를 정하고, 그래도 정해지지 않으면 머리글에
 *     알린다. 순서에는 동작이 없는 외래 키도 본다.</li>
 *     <li>결과 표의 저장이 자기 문장으로 지우는 자식 행({@link Deletion})은 외래 키를 다 따라간 뒤에 더한다. 두 길로 닿은 행은 하나다. 키가 없는
 *     행은 값으로 같은지 본다: 값이 모두 같은 행은 어느 조건으로도 늘 함께 나온다.</li>
 *     <li>읽다가 데이터베이스가 거절한 테이블(권한 없음, 잠금 시간 초과)도 이름을 알린다. PostgreSQL은 예외다: 실패한 문장이 사용자의 트랜잭션을
 *     중단시키므로 저장점까지 롤백하도록 오류를 그대로 넘긴다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 768, docs/chromite/undo-script.md "함께 지워지는 행")
 * - 2026-12-27 행 보안의 거절을 글이 아니라 {@link SQLUndoRefusedException.Reason}으로 앎 (작업 833)
 */
final class SQLUndoChildRows {

    private static final Log log = Log.getLog(SQLUndoChildRows.class);

    // Keys of parent rows in one SELECT
    private static final int KEYS_PER_QUERY = 1000;
    // The same with more than one column: SQLite takes no deeper condition than 1000
    private static final int CONDITIONS_PER_QUERY = 200;
    // Kept free for the header and the lines around the INSERTs
    private static final int RESERVED_SIZE = 256 * 1024;
    // In the FROM of the SELECTs
    private static final String ROWS = "chr_rows";
    private static final String PARENT = "chr_parent";

    /**
     * Runs a SELECT whose values may be LOBs.
     */
    interface RowSource {
        void read(@NotNull String text, @NotNull SQLAffectedRowsPreview.ResultReader reader) throws DBException;
    }

    /**
     * A reference between two tables of the script, or of a table to itself.
     */
    record Link(
        @NotNull SQLUndoTable child,
        @NotNull List<String> columns,
        @NotNull SQLUndoTable parent,
        @NotNull List<String> parentColumns
    ) {
    }

    /**
     * A statement of the caller that deletes rows of a child table itself (a save with its child rows).
     */
    static final class Deletion {
        private final List<String> parts;
        private final String condition;
        private final RowSource source;
        private long rows = -1;

        /**
         * @param parts     the name of the table as in {@link SQLUndoTable#parts}
         * @param condition its WHERE
         * @param source    binds the parameters of the condition
         */
        Deletion(@NotNull List<String> parts, @NotNull String condition, @NotNull RowSource source) {
            this.parts = parts;
            this.condition = condition;
            this.source = source;
        }

        @NotNull
        List<String> getParts() {
            return parts;
        }

        /**
         * The rows that the statement deletes, without those that another one of the same table was read for; negative when
         * that is not known.
         */
        long getRows() {
            return rows;
        }
    }

    /**
     * Rows whose order is to be found by their references to each other.
     */
    record Group(@NotNull List<SQLUndoScript.Row> rows, @NotNull List<Link> links) {
    }

    private record NodeKey(@NotNull List<String> parts, boolean delete) {
    }

    private interface Reading {
        void read(@NotNull List<Map<Column, String>> found) throws DBException;
    }

    // Rows whose keys are to be followed
    private record Step(@NotNull Node node, @NotNull List<Map<Column, String>> keys) {
    }

    private static final class ChildRow {
        // As WHERE compares them
        final Map<Column, String> keys;
        final Map<Column, String> values;
        // What the server sets
        final Set<Column> set = new LinkedHashSet<>();

        ChildRow(@NotNull Map<Column, String> keys, @NotNull Map<Column, String> values) {
            this.keys = keys;
            this.values = values;
        }
    }

    /**
     * The deleted rows of one table, or its rows that lose their reference.
     */
    private static final class Node {
        final List<String> parts;
        final boolean delete;
        // The foreign keys that found rows
        final Set<String> sources = new HashSet<>();
        // The columns of these keys
        final Set<String> references = new LinkedHashSet<>();
        // By the key that tells the rows apart, or by an object of its own without one
        final Map<Object, ChildRow> rows = new LinkedHashMap<>();
        // The values of the rows without a key: equal ones are always found together
        final Set<Map<Column, String>> keylessRows = new HashSet<>();
        // Those of them that the caller's own statements delete
        final Set<Map<Column, String>> keylessDeletions = new HashSet<>();
        final List<SQLUndoScript.LiteralCheck> checks = new ArrayList<>();
        // Null until rows were found, and when it can't be read
        @Nullable
        SQLUndoTable table;
        // Null when no key tells the rows apart
        @Nullable
        List<Column> identity;
        List<Column> keyColumns = List.of();
        // What the INSERT writes
        List<Column> insertColumns = List.of();
        // What WHERE compares to set the columns back
        List<Column> updateKeys = List.of();
        // No script can be made for the table
        boolean refused;
        boolean unsaved;
        // Its rows are not read any more, nor what depends on them
        boolean closed;

        Node(@NotNull List<String> parts, boolean delete) {
            this.parts = parts;
            this.delete = delete;
        }

        boolean isSaved() {
            return !unsaved && !rows.isEmpty();
        }
    }

    private final DBPDataSource dataSource;
    private final SQLUndoTable.Reader reader;
    // The rows of the statement itself
    private final Node root;
    private final Set<Object> rootRows = new HashSet<>();
    private final List<Map<Column, String>> rootKeys = new ArrayList<>();
    private final Map<NodeKey, Node> nodes = new LinkedHashMap<>();
    // By the table that the keys point at
    private final Map<List<String>, List<ForeignKey>> referrers = new HashMap<>();
    private final Deque<Step> steps = new ArrayDeque<>();
    private RowSource source;
    // The keys of a row of the statement can't be written
    private boolean unreadable;
    private final Set<Object> cascadedIds = new HashSet<>();
    private long maxRows;
    private double freeSize;
    private long freeTextSize;
    private boolean withValues;

    private SQLUndoChildRows(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLUndoTable.Reader reader,
        @NotNull SQLUndoTable table,
        @NotNull List<ForeignKey> referrers
    ) throws DBException {
        this.dataSource = dataSource;
        this.reader = reader;
        this.root = new Node(table.parts, true);
        root.table = table;
        this.referrers.put(table.parts, referrers);
        root.identity = findIdentity(table);
        root.keyColumns = getDeleteKeyColumns(root);
    }

    /**
     * @param deletions the caller deletes rows of other tables itself
     * @return null when deleting rows of the table does nothing to other rows
     */
    @Nullable
    static SQLUndoChildRows create(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLUndoTable.Reader reader,
        @NotNull SQLUndoTable table,
        boolean deletions
    ) throws DBException {
        List<ForeignKey> referrers = table.readReferrers(reader, table.parts);
        return !deletions && referrers.stream().noneMatch(ForeignKey::isDeleteAction) ? null
            : new SQLUndoChildRows(dataSource, reader, table, referrers);
    }

    /**
     * The columns of the statement's rows that {@link #addRow} needs.
     */
    @NotNull
    List<Column> getKeyColumns() {
        return root.keyColumns;
    }

    /**
     * Adds a row that the statement itself deletes.
     *
     * @param index where {@link #getKeyColumns} begin
     * @return what tells the row apart ({@link #isCascaded}), null when nothing does
     */
    @Nullable
    Object addRow(@NotNull DBCResultSet resultSet, int index) throws DBException {
        Map<Column, String> keys;
        try {
            keys = readKeys(resultSet, index, root.keyColumns);
        } catch (SQLUndoRefusedException e) {
            unreadable = true;
            return null;
        }
        rootKeys.add(keys);
        if (root.identity == null) {
            return null;
        }
        Object id = root.identity.stream().map(keys::get).toList();
        rootRows.add(id);
        return id;
    }

    /**
     * Reads the other rows, after all rows of the statement were added.
     *
     * @param count    the rows of the statement; the limits hold for all rows together
     * @param size     the size of their values
     * @param textSize the size of their INSERTs
     * @param values   also read what the script writes, else only find the rows
     * @param deletions the caller's statements for rows of other tables, those that others refer to first
     */
    void read(
        @NotNull RowSource source,
        long count,
        double size,
        long textSize,
        boolean values,
        @NotNull List<Deletion> deletions
    ) throws DBException {
        this.source = source;
        this.maxRows = SQLUndoScript.MAX_ROWS - count;
        this.freeSize = SQLUndoScript.MAX_SIZE - RESERVED_SIZE - size;
        this.freeTextSize = SQLUndoScript.MAX_SIZE - RESERVED_SIZE - textSize;
        this.withValues = values;
        if (unreadable) {
            for (ForeignKey key : getReferrers(root)) {
                if (key.isDeleteAction()) {
                    close(getNode(key.child(), key.isDeleteCascade()));
                }
            }
        }
        steps.add(new Step(root, rootKeys));
        followSteps();
        for (Deletion deletion : deletions) {
            follow(deletion);
            followSteps();
        }
        dropDeletedRows();
        planUpdates();
        closeDependents();
        if (values) {
            checkValues();
            closeDependents();
            checkStatements();
            closeDependents();
        }
    }

    private void followSteps() throws DBException {
        while (!steps.isEmpty()) {
            Step step = steps.removeFirst();
            if (step.node().closed) {
                continue;
            }
            for (ForeignKey key : getReferrers(step.node())) {
                if (key.isDeleteAction()) {
                    follow(step, key);
                }
            }
        }
    }

    // The rows of one table that refer to the given rows by one key
    private void follow(@NotNull Step from, @NotNull ForeignKey key) throws DBException {
        Node child = getNode(key.child(), key.isDeleteCascade());
        child.references.addAll(key.columns());
        if (child.closed) {
            return;
        }
        SQLUndoTable parent = from.node().table;
        if (parent == null || !isFollowed(parent, key)) {
            close(child);
            return;
        }
        List<Column> parentColumns = key.parentColumns().stream().map(parent::findColumn).toList();
        Set<String> parents = new LinkedHashSet<>();
        for (Map<Column, String> keys : from.keys()) {
            List<String> literals = parentColumns.stream().map(keys::get).toList();
            if (!literals.contains(SQLUndoScript.NULL)) {
                parents.add(literals.size() == 1 ? literals.getFirst() : getConditions(parentColumns, literals));
            }
        }
        if (parents.isEmpty()) {
            return;
        }
        List<String> all = List.copyOf(parents);
        read(child, found -> {
            int step = parentColumns.size() == 1 ? KEYS_PER_QUERY : CONDITIONS_PER_QUERY;
            for (int i = 0; i < all.size() && !child.closed; i += step) {
                readRows(child, key, parentColumns, all.subList(i, Math.min(i + step, all.size())), found);
            }
        });
    }

    private void follow(@NotNull Deletion deletion) throws DBException {
        Node child = getNode(deletion.parts, true);
        if (!child.closed) {
            read(child, found -> readRows(child, deletion, found));
        }
    }

    // Adds rows of a table, whose keys are followed next
    private void read(@NotNull Node child, @NotNull Reading reading) throws DBException {
        List<Map<Column, String>> found = new ArrayList<>();
        try {
            load(child);
            reading.read(found);
        } catch (DBException e) {
            if (!(e instanceof SQLUndoRefusedException)) {
                if (root.table instanceof SQLUndoTablePostgreSQL) {
                    throw e;
                }
                // Without its message, which may hold a value
                log.debug("Can't read the rows of a child table: " + e.getClass().getName());
            }
            close(child);
        }
        if (!child.closed && child.isSaved() && countSavedRows() > maxRows) {
            close(child);
        }
        if (!child.closed && child.delete && !found.isEmpty()) {
            steps.add(new Step(child, found));
        }
    }

    @NotNull
    private static String getConditions(@NotNull List<Column> columns, @NotNull List<String> literals) {
        StringBuilder text = new StringBuilder("(");
        for (int i = 0; i < columns.size(); i++) {
            text.append(i == 0 ? "" : " AND ").append(PARENT).append('.').append(columns.get(i).quotedName()).append(" = ").append(literals.get(i));
        }
        return text.append(')').toString();
    }

    private void readRows(
        @NotNull Node child,
        @NotNull ForeignKey key,
        @NotNull List<Column> parentColumns,
        @NotNull List<String> parents,
        @NotNull List<Map<Column, String>> found
    ) throws DBException {
        StringBuilder rows = new StringBuilder(" FROM ").append(root.table.getFullName(child.parts)).append(' ').append(ROWS)
            .append(" WHERE EXISTS (SELECT 1 FROM ").append(key.parentName()).append(' ').append(PARENT).append(" WHERE ");
        for (int i = 0; i < parentColumns.size(); i++) {
            rows.append(PARENT).append('.').append(parentColumns.get(i).quotedName()).append(" = ").append(ROWS).append('.')
                .append(root.table.quote(key.columns().get(i))).append(" AND ");
        }
        rows.append(parentColumns.size() == 1
            ? PARENT + "." + parentColumns.getFirst().quotedName() + " IN (" + String.join(", ", parents) + ")"
            : "(" + String.join(" OR ", parents) + ")").append(')');
        long count = CommonUtils.toLong(SQLUndoTable.readRow(reader, "SELECT COUNT(*)" + rows)[0]);
        if (count == 0) {
            return;
        }
        child.sources.add(key.id());
        // Without a key that tells its rows apart, one found twice would be inserted twice
        boolean repeated = child.identity == null && (child.sources.size() > 1 || child.parts.equals(root.parts));
        if (child.table == null || repeated || isOtherPart(child.table)
            || child.rows.size() + count > SQLUndoScript.MAX_ROWS) {
            close(child);
            return;
        }
        Set<Column> set = Set.of();
        List<Column> values = child.insertColumns;
        if (!child.delete) {
            set = getSetColumns(child.table, key);
            values = List.copyOf(set);
            child.unsaved |= !isWritable(values);
        }
        if (child.unsaved) {
            values = List.of();
        }
        if (takeSize(source, child, values, rows.toString())
            && readFoundRows(source, child, withValues ? values : List.of(), set, rows.toString(), found, null) != count) {
            throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_changed);
        }
    }

    private void readRows(@NotNull Node child, @NotNull Deletion deletion, @NotNull List<Map<Column, String>> found) throws DBException {
        if (child.table == null || isOtherPart(child.table)) {
            close(child);
            return;
        }
        String rows = " FROM " + child.table.fullName + " " + ROWS + " WHERE " + deletion.condition;
        if (child.identity != null && !child.sources.isEmpty() && isFound(child, deletion, rows)) {
            // By an ON DELETE of a row that is deleted too
            return;
        }
        List<Column> values = child.unsaved ? List.of() : child.insertColumns;
        if (takeSize(deletion.source, child, values, rows)) {
            readFoundRows(deletion.source, child, withValues ? values : List.of(), Set.of(), rows, found, deletion);
        }
    }

    private boolean isFound(@NotNull Node child, @NotNull Deletion deletion, @NotNull String rows) throws DBException {
        List<String> expressions = new ArrayList<>();
        SQLUndoScript.addExpressions(expressions, child.identity);
        List<Object> ids = new ArrayList<>();
        deletion.source.read("SELECT " + String.join(", ", expressions) + rows, resultSet -> {
            while (resultSet.nextRow()) {
                Map<Column, String> keys = readKeys(resultSet, 0, child.identity);
                ids.add(child.identity.stream().map(keys::get).toList());
            }
        });
        deletion.rows = ids.size();
        return child.rows.keySet().containsAll(ids);
    }

    private boolean takeSize(@NotNull RowSource source, @NotNull Node child, @NotNull List<Column> values, @NotNull String rows)
        throws DBException {
        String sizes = SQLUndoScript.getSizeExpressions(values);
        if (!sizes.isEmpty()) {
            source.read("SELECT " + sizes + rows, resultSet -> {
                if (resultSet.nextRow()) {
                    String[] size = new String[resultSet.getMeta().getAttributes().size()];
                    for (int i = 0; i < size.length; i++) {
                        size[i] = SQLUndoScript.readText(resultSet.getAttributeValue(i));
                    }
                    freeSize -= SQLUndoScript.getSize(size);
                }
            });
            if (freeSize < 0) {
                close(child);
                return false;
            }
        }
        return true;
    }

    // Returns how many rows there were
    private long readFoundRows(
        @NotNull RowSource source,
        @NotNull Node child,
        @NotNull List<Column> values,
        @NotNull Set<Column> set,
        @NotNull String rows,
        @NotNull List<Map<Column, String>> found,
        @Nullable Deletion deletion
    ) throws DBException {
        SQLUndoScript.LiteralCheck check = new SQLUndoScript.LiteralCheck(values);
        child.checks.add(check);
        List<String> expressions = new ArrayList<>();
        String rowExpression = child.table.getRowExpression();
        if (rowExpression != null) {
            expressions.add(rowExpression);
        }
        SQLUndoScript.addExpressions(expressions, values);
        SQLUndoScript.addExpressions(expressions, child.keyColumns);
        if (expressions.isEmpty()) {
            expressions.add("1");
        }
        int first = rowExpression == null ? 0 : 1;
        long[] read = {0};
        List<Map<Column, String>> keylessRows = new ArrayList<>();
        List<Map<Column, String>> keylessDeletions = new ArrayList<>();
        source.read("SELECT " + String.join(", ", expressions) + rows, resultSet -> {
            while (resultSet.nextRow()) {
                read[0]++;
                Map<Column, String> literals = SQLUndoScript.readLiterals(resultSet, first, values, List.of());
                Map<Column, String> keys = readKeys(resultSet, first + SQLUndoScript.countExpressions(values), child.keyColumns);
                Object id = child.identity == null ? new Object() : child.identity.stream().map(keys::get).toList();
                if (deletion != null && child.identity == null && !child.keylessDeletions.contains(literals)) {
                    keylessDeletions.add(literals);
                }
                if (child.delete && isStatementRow(child, id)) {
                    cascadedIds.add(id);
                    continue;
                }
                if (child.identity == null && !literals.isEmpty()) {
                    if (child.keylessRows.contains(literals)) {
                        continue;
                    }
                    keylessRows.add(literals);
                }
                ChildRow row = child.rows.get(id);
                if (row == null) {
                    row = new ChildRow(keys, literals);
                    child.rows.put(id, row);
                    found.add(keys);
                } else {
                    row.values.putAll(literals);
                }
                row.set.addAll(set);
                if (rowExpression != null) {
                    String place = SQLUndoScript.readText(resultSet.getAttributeValue(0));
                    literals.forEach((column, literal) -> {
                        if (!literal.equals(SQLUndoScript.NULL)) {
                            check.add(place, column, literal);
                        }
                    });
                }
            }
        });
        child.keylessRows.addAll(keylessRows);
        if (deletion != null) {
            deletion.rows = child.identity != null ? read[0] : values.isEmpty() ? -1 : keylessDeletions.size();
            child.keylessDeletions.addAll(keylessDeletions);
        }
        return read[0];
    }

    /**
     * The literals of one row as WHERE compares them, {@link SQLUndoScript#NULL} for NULL.
     */
    @NotNull
    static Map<Column, String> readKeys(@NotNull DBCResultSet resultSet, int index, @NotNull List<Column> columns) throws DBException {
        Map<Column, String> keys = new HashMap<>();
        for (Column column : columns) {
            keys.put(column, SQLUndoScript.readLiteral(resultSet, index, column, true));
            index += SQLUndoScript.countExpressions(List.of(column));
        }
        return keys;
    }

    private boolean isStatementRow(@NotNull Node node, @NotNull Object id) {
        return node.parts.equals(root.parts) && rootRows.contains(id);
    }

    // PostgreSQL: rows of a partition are also rows of the table it belongs to, and would be saved twice
    private boolean isOtherPart(@NotNull SQLUndoTable table) {
        return !table.parts.equals(root.parts)
            && (table.partition || table.partitionRoot != null && table.partitionRoot.equals(root.table.partitionRoot));
    }

    /**
     * Reads what the script needs to know about a table. It stays without one when the table is refused: that matters only
     * when it has rows, unless the rows may be hidden from the login.
     */
    private void load(@NotNull Node node) throws DBException {
        if (node.table != null || node.refused) {
            return;
        }
        SQLUndoTable table;
        try {
            table = node.delete && node.parts.equals(root.parts) ? root.table
                : root.table.readTable(dataSource.getSQLDialect(), reader, node.parts, !node.delete);
        } catch (SQLUndoRefusedException e) {
            if (e.getReason() == SQLUndoRefusedException.Reason.ROW_SECURITY) {
                throw e;
            }
            node.refused = true;
            return;
        }
        if (table.conflictActions) {
            node.refused = true;
            return;
        }
        node.identity = findIdentity(table);
        node.table = table;
        if (node.delete) {
            node.keyColumns = getDeleteKeyColumns(node);
            node.insertColumns = table.columns.stream().filter(Column::written).toList();
            // The rows are followed all the same
            node.unsaved = !isWritable(node.insertColumns);
        } else {
            Set<Column> keyColumns = new LinkedHashSet<>();
            for (Key key : table.keys) {
                List<Column> columns = key.columns().stream().map(table::findColumn).toList();
                if (key.identifying() && isWritable(columns) && columns.stream().allMatch(column -> column.codec().comparable())) {
                    keyColumns.addAll(columns);
                }
            }
            node.keyColumns = List.copyOf(keyColumns);
        }
    }

    // What tells the rows apart and what other tables refer to
    @NotNull
    private List<Column> getDeleteKeyColumns(@NotNull Node node) throws DBException {
        Set<Column> columns = new LinkedHashSet<>(node.identity == null ? List.of() : node.identity);
        for (ForeignKey key : getReferrers(node)) {
            if (key.isDeleteAction() && isFollowed(node.table, key)) {
                key.parentColumns().stream().map(node.table::findColumn).forEach(columns::add);
            }
        }
        return List.copyOf(columns);
    }

    /**
     * Whether the rows of a foreign key can be found from the literals of the rows it refers to. InnoDB also takes a key that
     * refers to values that are not unique.
     */
    private static boolean isFollowed(@NotNull SQLUndoTable parent, @NotNull ForeignKey key) {
        List<Column> columns = key.parentColumns().stream().map(name -> name == null ? null : parent.findColumn(name)).toList();
        return key.certain() && isWritable(columns)
            && columns.stream().allMatch(column -> column.codec().comparable() && parent.isFoundInSession(column))
            && parent.keys.stream().anyMatch(unique -> unique.columns().equals(Set.copyOf(key.parentColumns())));
    }

    private static boolean isWritable(@NotNull Collection<Column> columns) {
        return !columns.isEmpty() && columns.stream().allMatch(column -> column != null && column.codec() != null);
    }

    @Nullable
    private static List<Column> findIdentity(@NotNull SQLUndoTable table) {
        try {
            return SQLUndoScript.getKeyColumns(table, Set.of());
        } catch (DBException e) {
            return null;
        }
    }

    // What the server sets for ON DELETE SET NULL or SET DEFAULT, and what it would set in the UPDATE that undoes it
    @NotNull
    private static Set<Column> getSetColumns(@NotNull SQLUndoTable table, @NotNull ForeignKey key) {
        Set<Column> columns = new LinkedHashSet<>();
        key.columns().stream().map(table::findColumn).forEach(columns::add);
        table.columns.stream().filter(Column::refreshed).forEach(columns::add);
        return columns;
    }

    @NotNull
    private Node getNode(@NotNull List<String> parts, boolean delete) {
        return nodes.computeIfAbsent(new NodeKey(parts, delete), key -> new Node(parts, delete));
    }

    @NotNull
    private List<ForeignKey> getReferrers(@NotNull Node node) throws DBException {
        List<ForeignKey> keys = referrers.get(node.parts);
        if (keys == null) {
            keys = root.table.readReferrers(reader, node.parts);
            referrers.put(node.parts, keys);
        }
        return keys;
    }

    /**
     * Gives up a table: its rows are not read, so neither are those that may have gone with them.
     */
    private void close(@NotNull Node node) throws DBException {
        if (node.closed) {
            return;
        }
        node.closed = true;
        node.unsaved = true;
        node.rows.clear();
        node.keylessRows.clear();
        node.checks.clear();
        if (node.delete) {
            for (ForeignKey key : getReferrers(node)) {
                if (key.isDeleteAction()) {
                    close(getNode(key.child(), key.isDeleteCascade()));
                }
            }
        }
    }

    private long countSavedRows() {
        return nodes.values().stream().filter(node -> !node.unsaved).mapToLong(node -> node.rows.size()).sum();
    }

    // A row that was to lose its reference may be deleted by another key
    private void dropDeletedRows() {
        for (Node node : nodes.values()) {
            if (!node.delete && node.identity != null) {
                Node deleted = nodes.get(new NodeKey(node.parts, true));
                node.rows.keySet().removeIf(id -> isStatementRow(node, id) || deleted != null && deleted.rows.containsKey(id));
            }
        }
    }

    private void planUpdates() throws DBException {
        for (Node node : List.copyOf(nodes.values())) {
            if (node.delete || !node.isSaved()) {
                continue;
            }
            Set<Column> set = new LinkedHashSet<>();
            node.rows.values().forEach(row -> set.addAll(row.set));
            Set<Column> changed;
            try {
                changed = SQLUndoScript.getChangedColumns(node.table, set);
                node.updateKeys = SQLUndoScript.getKeyColumns(node.table, changed);
            } catch (SQLUndoRefusedException e) {
                node.unsaved = true;
                continue;
            }
            changed.forEach(column -> node.references.add(column.name()));
        }
        for (Node node : List.copyOf(nodes.values())) {
            if (!node.delete && isAffected(node)) {
                closeUpdated(node, node.references);
            }
        }
    }

    // The rows that followed a cleared column by ON UPDATE do not follow it back
    private void closeUpdated(@NotNull Node node, @NotNull Collection<String> columns) throws DBException {
        for (ForeignKey key : getReferrers(node)) {
            if (key.isUpdateAction() && key.parentColumns().stream().anyMatch(columns::contains)) {
                Node child = getNode(key.child(), false);
                boolean known = child.closed && child.references.containsAll(key.columns());
                child.references.addAll(key.columns());
                close(child);
                if (!known) {
                    closeUpdated(child, List.copyOf(key.columns()));
                }
            }
        }
    }

    /**
     * Rows that refer to rows the script does not bring back can't be brought back either.
     */
    private void closeDependents() throws DBException {
        boolean changed = true;
        while (changed) {
            changed = false;
            for (Node node : List.copyOf(nodes.values())) {
                if (!node.unsaved) {
                    continue;
                }
                // A table is saved whole or not at all
                Node twin = nodes.get(new NodeKey(node.parts, !node.delete));
                if (twin != null && twin.isSaved() && isAffected(node)) {
                    twin.unsaved = true;
                    changed = true;
                }
                if (!node.delete) {
                    continue;
                }
                for (ForeignKey key : getReferrers(node)) {
                    for (boolean delete : new boolean[]{true, false}) {
                        Node child = nodes.get(new NodeKey(key.child(), delete));
                        if (child != null && child.isSaved() && (delete || key.isDeleteAction() && !key.isDeleteCascade())) {
                            child.unsaved = true;
                            changed = true;
                        }
                    }
                }
            }
        }
    }

    private void checkValues() throws DBException {
        for (Node node : nodes.values()) {
            if (node.isSaved()) {
                try {
                    for (SQLUndoScript.LiteralCheck check : node.checks) {
                        check.run(node.table, reader);
                    }
                } catch (SQLUndoRefusedException e) {
                    node.unsaved = true;
                }
            }
        }
    }

    // Each table by itself: one that the query window would not read as written must not cost the others their script
    private void checkStatements() throws DBException {
        long size = 0;
        for (Node node : nodes.values()) {
            if (!node.isSaved()) {
                continue;
            }
            List<SQLUndoScript.Row> rows = getRows(node);
            long nodeSize = rows.stream().mapToLong(row -> row.statement().getBytes(StandardCharsets.UTF_8).length + 2).sum();
            try {
                SQLUndoScript.ScriptWriter writer =
                    new SQLUndoScript.ScriptWriter(dataSource, node.table, Writer.nullWriter(), node.delete);
                writer.begin(List.of());
                for (SQLUndoScript.Row row : rows) {
                    writer.addStatement(row.statement());
                }
                writer.end();
                node.unsaved = size + nodeSize > freeTextSize;
            } catch (SQLUndoRefusedException e) {
                node.unsaved = true;
            } catch (IOException e) {
                throw new DBException("Can't check the script", e);
            }
            size += node.unsaved ? 0 : nodeSize;
        }
    }

    // Rows of a table that was given up may be there
    private static boolean isAffected(@NotNull Node node) {
        return node.closed || !node.rows.isEmpty();
    }

    @NotNull
    private static List<SQLUndoScript.Row> getRows(@NotNull Node node) {
        List<SQLUndoScript.Row> rows = new ArrayList<>(node.rows.size());
        for (ChildRow row : node.rows.values()) {
            List<Column> columns = node.delete ? node.insertColumns : List.copyOf(row.set);
            List<String> literals = columns.stream().map(row.values::get).toList();
            rows.add(new SQLUndoScript.Row(node.table, node.delete ? node.table.getInsert(columns, literals)
                : node.table.getUpdate(columns, literals, node.updateKeys, node.updateKeys.stream().map(row.keys::get).toList()),
                node.delete ? SQLUndoScript.getValuesByName(row.values) : Map.of()));
        }
        return rows;
    }

    /**
     * The INSERTs, the tables that others refer to first. Tables that refer to each other come together.
     *
     * @param statementRows the rows of the statement
     */
    @NotNull
    List<Group> getInserts(@NotNull List<SQLUndoScript.Row> statementRows) throws DBException {
        Map<List<String>, List<SQLUndoScript.Row>> rows = new LinkedHashMap<>();
        rows.put(root.parts, new ArrayList<>(statementRows));
        List<Node> tables = new ArrayList<>(List.of(root));
        for (Node node : nodes.values()) {
            if (node.delete && node.isSaved()) {
                if (!node.parts.equals(root.parts)) {
                    tables.add(node);
                }
                rows.computeIfAbsent(node.parts, parts -> new ArrayList<>()).addAll(getRows(node));
            }
        }
        List<Link> links = new ArrayList<>();
        for (Node parent : tables) {
            for (ForeignKey key : getReferrers(parent)) {
                for (Node child : tables) {
                    if (child.parts.equals(key.child())) {
                        links.add(new Link(child.table, key.columns(), parent.table, key.parentColumns()));
                    }
                }
            }
        }
        List<Group> groups = new ArrayList<>();
        while (!tables.isEmpty()) {
            Set<SQLUndoTable> left = new HashSet<>();
            tables.forEach(node -> left.add(node.table));
            List<Node> next = tables.stream().filter(node -> links.stream().noneMatch(link ->
                link.child() == node.table && link.parent() != node.table && left.contains(link.parent()))).toList();
            if (next.isEmpty()) {
                next = List.copyOf(tables);
            } else {
                next = next.subList(0, 1);
            }
            Set<SQLUndoTable> group = new HashSet<>();
            List<SQLUndoScript.Row> groupRows = new ArrayList<>();
            for (Node node : next) {
                group.add(node.table);
                groupRows.addAll(rows.get(node.parts));
            }
            groups.add(new Group(groupRows,
                links.stream().filter(link -> group.contains(link.child()) && group.contains(link.parent())).toList()));
            tables.removeAll(next);
        }
        return groups;
    }

    /**
     * The UPDATEs that set the cleared columns back, for after the INSERTs.
     */
    @NotNull
    List<SQLUndoScript.Row> getUpdates() {
        return nodes.values().stream().filter(node -> !node.delete && node.isSaved()).flatMap(node -> getRows(node).stream()).toList();
    }

    @NotNull
    SQLUndoScript.ChildRows getChildRows() {
        List<SQLUndoScript.TableRows> deleted = new ArrayList<>();
        List<SQLUndoScript.TableRows> changed = new ArrayList<>();
        Set<String> unsaved = new LinkedHashSet<>();
        for (Node node : nodes.values()) {
            String name = getDisplayName(node);
            if (node.unsaved && isAffected(node)) {
                // Its own rows are in the script
                unsaved.add(node.parts.equals(root.parts) ? NLS.bind(ModelSQLMessages.model_sql_undo_other_rows, name) : name);
            } else if (node.isSaved()) {
                (node.delete ? deleted : changed).add(new SQLUndoScript.TableRows(name, node.rows.size()));
            }
        }
        return new SQLUndoScript.ChildRows(deleted, changed, List.copyOf(unsaved));
    }

    // With its schema when that is not the one of the statement's table
    @NotNull
    private String getDisplayName(@NotNull Node node) {
        int size = node.parts.size();
        String schema = node.parts.get(size - 2);
        return schema.equals(root.parts.get(size - 2)) ? node.parts.getLast() : schema + "." + node.parts.getLast();
    }

    /**
     * The tables whose rows are deleted, by the parts of their names.
     */
    @NotNull
    List<List<String>> getDeletedTables() {
        return nodes.values().stream().filter(node -> node.delete && isAffected(node)).map(node -> node.parts).toList();
    }

    /**
     * Rows of the statement that other ones of them delete too.
     */
    long countCascadedRows() {
        return cascadedIds.size();
    }

    /**
     * Whether the row may be gone before its own statement, because another row of the statements deletes it too.
     *
     * @param id what {@link #addRow} gave
     */
    boolean isCascaded(@NotNull Object id) {
        Node others = nodes.get(new NodeKey(root.parts, true));
        return cascadedIds.contains(id) || others != null && others.closed;
    }

    /**
     * The table of the statement has other rows that are deleted or changed.
     */
    boolean isOwnTableAffected() {
        return nodes.values().stream().anyMatch(node -> node.parts.equals(root.parts) && isAffected(node));
    }

    /**
     * A rollback brings the rows of all tables back.
     */
    boolean isTransactional() {
        return nodes.values().stream().allMatch(node -> node.table == null || node.table.transactional);
    }

    /**
     * Whether the number that the database gives for a statement may be that of a trigger.
     */
    boolean hasTriggers(@NotNull Deletion deletion) {
        SQLUndoTable table = getNode(deletion.parts, true).table;
        return table == null || table.triggers;
    }

    boolean isFailureMayChange() {
        return nodes.values().stream().anyMatch(node -> isAffected(node) && (node.table == null || node.table.failureMayChange));
    }

    /**
     * @param updates only tables whose rows the script finds by a key
     */
    boolean hasTriggers(boolean updates) {
        return nodes.values().stream().anyMatch(node -> node.isSaved() && node.table.triggers && !(updates && node.delete));
    }
}
