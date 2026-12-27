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

import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDAttributeValue;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.data.resultset.DBDDataStatementInfo;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.DBCStatementType;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.Column;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.Key;
import com.seizia.chromite.model.sql.messages.ModelSQLMessages;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBStructUtils;
import com.seizia.chromite.utils.GeneralUtils;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.io.Writer;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The undo script of a save of the result grid: one statement for each row that the save adds, changes or deletes.
 * {@link #create} decides whether a script can be made, {@link #readRows} reads the rows right before the first statement of the
 * save, {@link #write} writes the script right after its last one. The last two run in the transaction of the save.
 *
 * 설계:
 * <ul>
 *     <li>원래 값은 표에서 가져오지 않는다. 칸은 잘렸거나 서식이 있거나 오래되었을 수 있다. 저장 엔진이 행을 찾는 바로 그 조건({@link #createCondition},
 *     {@code JDBCTable}과 같은 글과 바인딩)으로 서버에서 읽는다. 그래야 읽은 행이 저장이 바꿀 행이다.</li>
 *     <li>문장은 저장이 실행한 순서의 거꾸로다. 저장이 지나온 상태는 모두 서버가 받아들인 상태이므로, 행 사이에서 자리를 바꾼 유니크 값도 자기 참조도
 *     따로 순서를 정할 필요가 없다. 그래서 다른 문장의 연쇄 동작이 바꿀 열을 함께 고친 저장은 거절한다: 그 열의 원래 값은 문장 사이에 달라진다.</li>
 *     <li>지운 행의 INSERT는 맨 뒤다. 함께 지워지거나 저장이 따로 지운 자식 행({@link SQLUndoChildRows})이 있으면 부모부터 넣고, 비워진 참조를 그다음에
 *     되돌린다. 저장이 고친 행의 테이블에서 다른 행도 지워지거나 비워지면 거절한다: 고친 행의 원래 참조가 부모보다 먼저 돌아올 수 있다.</li>
 *     <li>스크립트에 넣지 못하는 자식 테이블은 저장 확인이 알린 것만 넘어간다. 저장하면서 새로 알게 되면 저장을 실패시킨다: 사용자가 모르는 채
 *     빠지면 안 된다.</li>
 *     <li>저장이 바꾸지 않는 키가 있으면 그 키로 행을 찾는다. 없으면 저장한 뒤의 새 키를 서버에서 읽는다. 읽지 못한 행은 스크립트에 넣지 않고
 *     머리글에 적는다.</li>
 *     <li>연쇄 동작이 바꿀 수 있는 열이 든 키는 어느 행에도 쓰지 않는다. 다른 행의 문장을 되돌리는 동안 그 키가 달라진다.</li>
 *     <li>새 행의 키는 입력한 값이나 드라이버가 돌려준 값으로 찾는다. 이름 없이 하나만 주는 드라이버의 값은 카탈로그가 자동 증가 열이라고 하는 열에만
 *     쓴다. 입력한 0은 MySQL이 다음 번호로 바꾸므로 키로 보지 않는다. 표의 칸은 믿지 않는다: 표는 어느 열의 값인지 모르는 값을 넣지 않고 칸을 비워 둔다.</li>
 *     <li>트리거가 있는 테이블에서 입력한 새 키가 저장 전에 이미 있었으면 거절한다. 트리거가 새 행의 키를 바꿔도 저장이 성공해, 있던 행을 새 행으로
 *     볼 수 있다.</li>
 *     <li>저장이 0행을 바꾼 문장의 행은 되돌리지 않는다. 트리거가 있으면 예외다: 드라이버가 준 수가 트리거의 것일 수 있다.</li>
 *     <li>저장이 실패해도 문장이 남는 테이블(트랜잭션 없는 엔진)은 거절한다. 저장은 전부 아니면 전무여야 스크립트와 맞는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 766, docs/chromite/undo-script.md "결과 표의 저장")
 * - 2026-12-27 외래 키의 ON DELETE로 함께 지워지거나 바뀌는 행과, 저장이 자기 문장으로 지우는 자식 행("자식 행도 삭제")도 되돌림. 전에는 앞의 것을
 *   알리지 않았고, 자기 참조의 동작과 "자식 행도 삭제"는 거절했다 (작업 768)
 * - 2026-12-27 서버가 가릴 수 있는 값을 모든 행에서, 저장한 뒤 읽는 새 키까지 확인함({@link SQLUndoValueCheck}) (작업 850)
 * - 2026-12-27 {@link #getNameParts}를 데이터 비교({@link SQLDataCompareSide})도 씀 (작업 833)
 */
public final class SQLUndoRowChanges {

    private static final String KIND = "SAVE";
    // Rows named in the header at most, and the length of one name
    private static final int MAX_LISTED_ROWS = 20;
    private static final int MAX_LISTED_LENGTH = 200;

    /**
     * What only the result grid knows about the statements of its save.
     */
    public interface Source {
        /**
         * The changed columns of a row with their values as the grid read them, without those it did not read.
         */
        @NotNull
        Map<DBDAttributeBinding, Object> getLoadedValues(@NotNull DBDDataStatementInfo update);

        /**
         * What the driver gave back for a new row, by its names of the columns.
         */
        @NotNull
        List<DBDAttributeValue> getGeneratedValues(@NotNull DBDDataStatementInfo insert);

        /**
         * The rows that the database reported for a statement, negative when it did not.
         */
        long getChangedRows(@NotNull DBDDataStatementInfo statement);
    }

    /**
     * What a script holds.
     *
     * @param rows        rows that it brings back; without any there is no file
     * @param changedRows rows that the save changed as far as the database reported, negative when it did not
     * @param missingRows changed rows that are not in the script because their new key could not be read
     * @param unsavedTables other tables whose rows the script does not bring back
     */
    public record Saved(long rows, long changedRows, int missingRows, @NotNull List<String> unsavedTables) {
    }

    /**
     * A part of WHERE.
     *
     * @param attribute what the value is bound as, null for a name in the catalog or when the text has no parameter
     */
    private record Condition(@NotNull String text, @Nullable DBSAttributeBase attribute, @Nullable Object value) {
    }

    private interface RowReader {
        void read(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) throws DBException;
    }

    /**
     * An UPDATE or DELETE of the save.
     */
    private static final class Change {
        final DBDDataStatementInfo statement;
        // What SET or the INSERT writes
        final List<Column> columns;
        // Empty for a deleted row
        final List<Column> keys;
        // The save changes the key: WHERE needs the new one
        final boolean keyChanged;
        // Null while the row was not found
        @Nullable
        List<String> values;
        List<String> keyValues = List.of();
        // Tells a deleted row apart (SQLUndoChildRows), null when that is not needed
        @Nullable
        Object id;

        Change(@NotNull DBDDataStatementInfo statement, @NotNull List<Column> columns, @NotNull List<Column> keys, boolean keyChanged) {
            this.statement = statement;
            this.columns = columns;
            this.keys = keys;
            this.keyChanged = keyChanged;
        }
    }

    private final DBPDataSource dataSource;
    private final Source source;
    private final List<? extends DBDDataStatementInfo> deletes;
    private final List<? extends DBDDataStatementInfo> inserts;
    private final List<? extends DBDDataStatementInfo> updates;
    // Set by create
    private SQLUndoTable table;
    private final List<Change> deletedRows = new ArrayList<>();
    private final List<Change> updatedRows = new ArrayList<>();
    // The save's deletes of child rows, in their order
    private final List<DBDDataStatementInfo> childDeletes = new ArrayList<>();
    private DBSEntity entity;
    // Null when the deletes do nothing to rows of other statements
    @Nullable
    private SQLUndoChildRows childRows;
    private final Map<DBDDataStatementInfo, SQLUndoChildRows.Deletion> deletions = new LinkedHashMap<>();
    private boolean referrerHidden;
    private List<Column> insertKeys = List.of();
    private int staleRows;
    private int goneRows;

    private SQLUndoRowChanges(
        @NotNull DBPDataSource dataSource,
        @NotNull List<? extends DBDDataStatementInfo> deletes,
        @NotNull List<? extends DBDDataStatementInfo> inserts,
        @NotNull List<? extends DBDDataStatementInfo> updates,
        @NotNull Source source
    ) {
        this.dataSource = dataSource;
        this.deletes = deletes;
        this.inserts = inserts;
        this.updates = updates;
        this.source = source;
    }

    /**
     * Reads the catalog in the session of the save, before the save begins its transaction, and decides whether a script can be
     * made. The statements are those of the save, in the order they run: deletes, inserts, updates.
     *
     * @param findChildRows also read the rows of other tables that go along with the deleted ones, for {@link #getChildRows}
     * @throws SQLUndoRefusedException when it can't
     */
    @NotNull
    public static SQLUndoRowChanges create(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        @NotNull List<? extends DBDDataStatementInfo> deletes,
        @NotNull List<? extends DBDDataStatementInfo> inserts,
        @NotNull List<? extends DBDDataStatementInfo> updates,
        @NotNull Source source,
        boolean findChildRows
    ) throws DBException {
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(context);
        if (txnManager == null || !txnManager.isSupportsTransactions()) {
            // The part of a failed save that stays has no script: it is written after the last statement
            throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_no_transactions);
        }
        SQLUndoRowChanges changes = new SQLUndoRowChanges(context.getDataSource(), deletes, inserts, updates, source);
        SQLAffectedRowsPreview.Result result = SQLAffectedRowsPreview.read(context, monitor, (session, reader) -> {
            changes.plan(reader);
            if (findChildRows) {
                changes.readChildRows(session, reader, 0, 0);
            }
        });
        String refusal = switch (result.status()) {
            case DONE -> null;
            case OPEN_TRANSACTION -> throw refuseOpenTransaction();
            case NEXT_TRANSACTION -> ModelSQLMessages.model_sql_undo_refused_next_transaction;
            case SHARED_TRANSACTION -> ModelSQLMessages.model_sql_undo_refused_shared_transaction;
            case SERVER_AUTO_COMMIT_OFF -> ModelSQLMessages.model_sql_undo_refused_server_auto_commit;
            case NOT_COUNTABLE -> ModelSQLMessages.model_sql_undo_refused_session_settings;
            case CANCELED -> throw canceled();
            case FAILED, SESSION_NOT_FREE, TABLES_NOT_SAVED -> throw result.error() instanceof DBException e ? e
                : new DBException("Can't read the table of the undo script", result.error());
        };
        if (refusal != null) {
            throw new SQLUndoRefusedException(refusal);
        }
        return changes;
    }

    /**
     * The save runs in an open transaction in which a failure could not be undone.
     */
    @NotNull
    public static SQLUndoRefusedException refuseOpenTransaction() {
        return new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_open_transaction);
    }

    /**
     * What {@link #create} or {@link #readRows} found of the rows that go along with the deleted ones.
     */
    @NotNull
    public SQLUndoScript.ChildRows getChildRows() {
        return childRows == null ? SQLUndoScript.ChildRows.NONE : childRows.getChildRows();
    }

    private void plan(@NotNull SQLUndoTable.Reader reader) throws DBException {
        for (List<? extends DBDDataStatementInfo> statements : List.of(deletes, inserts, updates)) {
            for (DBDDataStatementInfo statement : statements) {
                if (statement.isCascade()) {
                    childDeletes.add(statement);
                    continue;
                }
                if (entity != null && entity != statement.getEntity()) {
                    throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_tables);
                }
                entity = statement.getEntity();
            }
        }
        if (entity == null) {
            throw SQLUndoTable.refuseTable();
        }
        SQLUndoScript.checkCount(countRows());
        SQLDialect dialect = dataSource.getSQLDialect();
        String name = DBUtils.getObjectFullName(entity, DBPEvaluationContext.DML);
        table = SQLUndoTable.read(dialect, reader,
            new SQLAffectedRowsQuery.Target(name, name, getNameParts(dialect, name), deletes.isEmpty(), null));
        if (!table.transactional) {
            throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_engine);
        }
        if (table.conflictActions) {
            throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_conflict);
        }
        if (!deletes.isEmpty()) {
            List<Column> columns = checkColumns(table.columns.stream().filter(Column::written).toList());
            for (DBDDataStatementInfo statement : deletes) {
                if (statement.isCascade()) {
                    continue;
                }
                checkKey(statement);
                deletedRows.add(new Change(statement, columns, List.of(), false));
            }
        }
        List<Set<Column>> sets = new ArrayList<>();
        Set<Column> setColumns = new HashSet<>();
        // What the server changes by itself in any row of the table: never known from what the save sends
        Set<Column> followingColumns = new LinkedHashSet<>();
        for (DBDDataStatementInfo statement : updates) {
            checkKey(statement);
            Set<Column> set = new LinkedHashSet<>();
            for (DBDAttributeValue value : statement.getUpdateAttributes()) {
                Column column = getColumn(value.getAttribute());
                if (column == null || !column.written()) {
                    throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_set);
                }
                set.add(column);
            }
            setColumns.addAll(set);
            Set<Column> changed = SQLUndoScript.getChangedColumns(table, set);
            // Also when this statement sets the column: the cascade changes it in the other rows
            table.selfReferences.stream().filter(reference -> reference.isUpdateCascade()
                && reference.parentColumns().stream().map(table::findColumn).anyMatch(changed::contains))
                .forEach(reference -> followingColumns.addAll(reference.columns().stream().map(table::findColumn).toList()));
            changed.removeAll(set);
            followingColumns.addAll(changed);
            table.columns.stream().filter(Column::refreshed).forEach(set::add);
            sets.add(set);
        }
        if (setColumns.stream().anyMatch(followingColumns::contains)) {
            throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_cascade_update);
        }
        for (int i = 0; i < updates.size(); i++) {
            Set<Column> changed = new LinkedHashSet<>(followingColumns);
            changed.addAll(sets.get(i));
            List<Column> keys = findKey(changed);
            boolean keyChanged = keys == null;
            if (keys == null) {
                changed.removeAll(setColumns);
                keys = SQLUndoScript.getKeyColumns(table, changed);
            }
            updatedRows.add(new Change(updates.get(i), checkColumns(List.copyOf(sets.get(i))), keys, keyChanged));
        }
        if (!inserts.isEmpty()) {
            insertKeys = SQLUndoScript.getKeyColumns(table, followingColumns);
        }
    }

    // The rows of the result
    private long countRows() {
        return (long) deletes.size() - childDeletes.size() + inserts.size() + updates.size();
    }

    /**
     * Reads the rows that go along with the deleted ones: by ON DELETE, and by the save's own statements for child rows.
     *
     * @param size     the size of the values of the save's rows
     * @param textSize the size of the INSERTs of its deleted rows
     */
    private void readChildRows(@NotNull DBCSession session, @NotNull SQLUndoTable.Reader reader, double size, long textSize)
        throws DBException {
        childRows = null;
        deletions.clear();
        SQLUndoChildRows rows = deletedRows.isEmpty() ? null
            : SQLUndoChildRows.create(dataSource, reader, table, !childDeletes.isEmpty());
        if (rows == null) {
            referrerHidden = !deletedRows.isEmpty() && SQLUndoScript.isReferrerHidden(reader, table, null);
            return;
        }
        if (!rows.getKeyColumns().isEmpty()) {
            SQLUndoValueCheck check = new SQLUndoValueCheck(table);
            List<String> expressions = new ArrayList<>();
            int index = check.addExpression(expressions);
            SQLUndoScript.addExpressions(expressions, rows.getKeyColumns());
            for (Change change : deletedRows) {
                read(session, String.join(", ", expressions), getConditions(change.statement), (readSession, resultSet) -> {
                    check.beginRow(resultSet, 0);
                    change.id = rows.addRow(resultSet, index, check);
                    check.endRow();
                });
            }
            check.run(reader);
        }
        for (DBDDataStatementInfo statement : childDeletes.reversed()) {
            List<Condition> conditions = getConditions(statement);
            deletions.put(statement, new SQLUndoChildRows.Deletion(getChildParts(statement.getEntity()), getText(conditions),
                (text, resultReader) -> execute(session, text, conditions, resultReader)));
        }
        rows.read((text, resultReader) -> execute(session, text, List.of(), resultReader),
            countRows(), size, textSize, true, List.copyOf(deletions.values()));
        if (session.getProgressMonitor().isCanceled()) {
            // A table that can't be read is left out, which must not hide a cancel
            throw canceled();
        }
        if (!rows.isTransactional()) {
            throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_engine);
        }
        if (!updates.isEmpty() && rows.isOwnTableAffected()) {
            // The original values of a changed row would come back before the row that it refers to
            throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_cascade);
        }
        referrerHidden = SQLUndoScript.isReferrerHidden(reader, table, rows);
        childRows = rows;
    }

    /**
     * The name of a child table as the catalog has it.
     */
    @NotNull
    private List<String> getChildParts(@NotNull DBSEntity child) throws DBException {
        DBSObject container = child.getParentObject();
        DBSObject tableContainer = entity.getParentObject();
        List<String> parts = new ArrayList<>(table.parts);
        parts.set(parts.size() - 1, child.getName());
        if (container != tableContainer) {
            if (container == null || tableContainer == null || container.getParentObject() != tableContainer.getParentObject()) {
                throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_child_rows);
            }
            parts.set(parts.size() - 2, container.getName());
        }
        return List.copyOf(parts);
    }

    @Nullable
    private List<Column> findKey(@NotNull Set<Column> changed) throws DBException {
        try {
            return SQLUndoScript.getKeyColumns(table, changed);
        } catch (SQLUndoRefusedException e) {
            return null;
        }
    }

    @NotNull
    static List<SQLAffectedRowsQuery.Name> getNameParts(@NotNull SQLDialect dialect, @NotNull String name) {
        String[][] quotes = dialect.getIdentifierQuoteStrings();
        List<SQLAffectedRowsQuery.Name> parts = new ArrayList<>();
        for (String part : SQLUtils.splitFullIdentifier(name, String.valueOf(dialect.getStructSeparator()), quotes, true)) {
            String text = quotes == null ? part : DBUtils.getUnQuotedIdentifier(part, quotes);
            parts.add(new SQLAffectedRowsQuery.Name(text, !text.equals(part)));
        }
        return parts;
    }

    @NotNull
    private static List<Column> checkColumns(@NotNull List<Column> columns) throws DBException {
        List<Column> unknown = columns.stream().filter(column -> column.codec() == null).toList();
        if (!unknown.isEmpty() || columns.isEmpty()) {
            throw SQLUndoTable.refuseColumns(unknown);
        }
        return columns;
    }

    /**
     * Refuses a save that finds its rows by something else than a key of the table (a virtual key): it may change several rows.
     */
    private void checkKey(@NotNull DBDDataStatementInfo statement) throws DBException {
        Set<String> names = new HashSet<>();
        for (DBDAttributeValue key : statement.getKeyAttributes()) {
            Column column = getColumn(key.getAttribute());
            if (column != null && !DBUtils.isNullValue(key.getValue())) {
                names.add(column.name());
            }
        }
        if (table.keys.stream().filter(Key::identifying).noneMatch(key -> names.containsAll(key.columns()))) {
            throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_grid_key);
        }
    }

    @Nullable
    private Column getColumn(@NotNull DBSAttributeBase attribute) {
        return !DBUtils.isPseudoAttribute(attribute) && attribute instanceof DBDAttributeBinding binding && binding.getEntityAttribute() != null
            ? table.findColumn(binding.getEntityAttribute().getName()) : null;
    }

    /**
     * Reads the rows that the save will change or delete.
     *
     * @param knownUnsaved the tables that the user was told the script does not bring back
     *                     ({@link SQLUndoScript.ChildRows#unsaved})
     */
    public void readRows(@NotNull DBCSession session, @NotNull Collection<String> knownUnsaved) throws DBException {
        List<Column> identity = findKey(Set.of());
        Set<Object> rows = new HashSet<>();
        SQLUndoValueCheck check = new SQLUndoValueCheck(table);
        double[] size = {0};
        for (List<Change> changes : List.of(deletedRows, updatedRows)) {
            for (Change change : changes) {
                List<Condition> conditions = getConditions(change.statement);
                Set<Column> readColumns = new LinkedHashSet<>(change.keys);
                readColumns.addAll(change.columns);
                String sizes = SQLUndoScript.getSizeExpressions(List.copyOf(readColumns));
                if (!sizes.isEmpty()) {
                    read(session, sizes, conditions, (readSession, resultSet) -> {
                        String[] values = new String[resultSet.getMeta().getAttributes().size()];
                        for (int i = 0; i < values.length; i++) {
                            values[i] = SQLUndoScript.readText(resultSet.getAttributeValue(i));
                        }
                        size[0] += SQLUndoScript.getSize(values);
                    });
                    if (size[0] > SQLUndoScript.MAX_SIZE) {
                        throw SQLUndoScript.refuseSize();
                    }
                }
                Object row = readRow(session, change, conditions, identity, check);
                if (row == null) {
                    goneRows++;
                } else if (!rows.add(row)) {
                    throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_same_row);
                }
            }
        }
        SQLUndoTable.Reader reader = getReader(session);
        check.run(reader);
        long textSize = 0;
        for (Change change : deletedRows) {
            textSize += change.values == null ? 0
                : table.getInsert(change.columns, change.values).getBytes(StandardCharsets.UTF_8).length + 2;
        }
        readChildRows(session, reader, size[0], textSize);
        List<String> unsaved = getChildRows().unsaved();
        if (!knownUnsaved.containsAll(unsaved)) {
            throw new SQLUndoRefusedException(
                NLS.bind(ModelSQLMessages.model_sql_undo_refused_unsaved_tables, String.join(", ", unsaved)));
        }
        if (table.triggers) {
            for (DBDDataStatementInfo insert : inserts) {
                List<Condition> conditions = findInsertedRow(insert, List.of());
                if (conditions != null) {
                    checkNewKey(session, conditions);
                }
            }
            for (Change change : updatedRows) {
                if (change.keyChanged && change.values != null) {
                    checkNewKey(session, getNewKey(change));
                }
            }
        }
    }

    // The rows of a query as texts
    @NotNull
    private static SQLUndoTable.Reader getReader(@NotNull DBCSession session) {
        return (text, parameters) -> {
            List<String[]> result = new ArrayList<>();
            execute(session, text, parameters.stream().map(name -> new Condition("", null, name)).toList(), (readSession, resultSet) -> {
                String[] values = new String[resultSet.getMeta().getAttributes().size()];
                for (int i = 0; i < values.length; i++) {
                    values[i] = SQLUndoScript.readText(resultSet.getAttributeValue(i));
                }
                result.add(values);
            });
            return result;
        };
    }

    private void checkNewKey(@NotNull DBCSession session, @NotNull List<Condition> conditions) throws DBException {
        read(session, "1", conditions, (readSession, resultSet) -> {
            throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_trigger_key);
        });
    }

    /**
     * @return what tells the row apart from the others, null when it is not there
     */
    @Nullable
    private Object readRow(
        @NotNull DBCSession session,
        @NotNull Change change,
        @NotNull List<Condition> conditions,
        @Nullable List<Column> identity,
        @NotNull SQLUndoValueCheck check
    ) throws DBException {
        List<String> expressions = new ArrayList<>();
        check.addExpression(expressions);
        List<List<Column>> parts = List.of(identity == null ? List.of() : identity, change.keys, change.columns);
        List<Integer> starts = new ArrayList<>();
        for (List<Column> part : parts) {
            starts.add(expressions.size());
            SQLUndoScript.addExpressions(expressions, part);
        }
        int loadedStart = expressions.size();
        List<Map.Entry<DBDAttributeBinding, Object>> loaded = change.keys.isEmpty() ? List.of()
            : source.getLoadedValues(change.statement).entrySet().stream().filter(entry -> isPlainValue(entry.getKey())).toList();
        for (Map.Entry<DBDAttributeBinding, Object> entry : loaded) {
            expressions.add(DBStructUtils.getAttributeName(entry.getKey()));
        }
        Object[] row = {null};
        read(session, String.join(", ", expressions), conditions, (readSession, resultSet) -> {
            if (change.values != null) {
                throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_grid_key);
            }
            check.beginRow(resultSet, 0);
            Map<Column, String> identityValues =
                SQLUndoScript.readLiterals(resultSet, starts.getFirst(), parts.getFirst(), parts.getFirst(), check);
            Map<Column, String> keyValues = SQLUndoScript.readLiterals(resultSet, starts.get(1), change.keys, change.keys, check);
            Map<Column, String> values = SQLUndoScript.readLiterals(resultSet, starts.get(2), change.columns, List.of(), check);
            check.endRow();
            change.keyValues = change.keys.stream().map(keyValues::get).toList();
            change.values = change.columns.stream().map(values::get).toList();
            row[0] = identity == null ? conditions.stream().map(Condition::value).map(String::valueOf).toList() : identityValues;
            for (int i = 0; i < loaded.size(); i++) {
                DBDAttributeBinding binding = loaded.get(i).getKey();
                Object value = binding.getValueHandler().fetchValueObject(readSession, resultSet, binding, loadedStart + i);
                if (DBUtils.compareDataValues(value, loaded.get(i).getValue()) != 0) {
                    staleRows++;
                    break;
                }
            }
        });
        return row[0];
    }

    private static boolean isPlainValue(@NotNull DBDAttributeBinding binding) {
        return switch (binding.getDataKind()) {
            case BOOLEAN, NUMERIC, STRING, DATETIME -> true;
            default -> false;
        };
    }

    /**
     * Writes the script, after the statements of the save ran.
     */
    @NotNull
    public Saved write(@NotNull DBCSession session, @NotNull SQLUndoScript.Output output) throws DBException {
        List<String> statements = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        long changedRows = 0;
        boolean counted = true;
        int[] counts = new int[3];
        // A trigger may give a new row another key than the one it was sent with, which may be that of a changed row now
        Set<List<String>> savedKeys = new HashSet<>();
        SQLUndoValueCheck check = new SQLUndoValueCheck(table);
        for (Change change : updatedRows.reversed()) {
            long changed = source.getChangedRows(change.statement);
            counted &= changed >= 0;
            changedRows += changed;
            if (!isUndone(change, changed)) {
                continue;
            }
            List<String> keyValues = change.keyChanged ? readKeys(session, change.keys, getNewKey(change), check) : change.keyValues;
            if (keyValues == null) {
                missing.add(describe(change.keys.stream().map(Column::name).toList(), change.keyValues));
            } else {
                if (change.keys.equals(insertKeys)) {
                    savedKeys.add(keyValues);
                }
                statements.add(table.getUpdate(change.columns, change.values, change.keys, keyValues));
                counts[1]++;
            }
        }
        for (DBDDataStatementInfo insert : inserts.reversed()) {
            if (!isChanged(source.getChangedRows(insert))) {
                // Skipped by a trigger: what the driver gives back as its key is that of an earlier row
                continue;
            }
            // The row is read back: no report is needed to know that it is there
            changedRows++;
            List<Condition> conditions = findInsertedRow(insert, source.getGeneratedValues(insert));
            List<String> keyValues = conditions == null ? null : readKeys(session, insertKeys, conditions, check);
            if (keyValues == null || !savedKeys.add(keyValues)) {
                missing.add(describe(insert));
            } else {
                statements.add(table.getDelete(insertKeys, keyValues));
                counts[0]++;
            }
        }
        check.run(getReader(session));
        List<SQLUndoScript.Row> inserts = new ArrayList<>();
        for (Change change : deletedRows.reversed()) {
            long changed = source.getChangedRows(change.statement);
            if (changed == 0 && change.id != null && childRows.isCascaded(change.id)) {
                // It was gone with another row of the save
                changed = 1;
            }
            counted &= changed >= 0;
            changedRows += changed;
            if (isUndone(change, changed)) {
                Map<Column, String> values = new HashMap<>();
                for (int i = 0; i < change.columns.size(); i++) {
                    values.put(change.columns.get(i), change.values.get(i));
                }
                inserts.add(new SQLUndoScript.Row(table, table.getInsert(change.columns, change.values), SQLUndoScript.getValuesByName(values)));
                counts[2]++;
            } else if (change.values != null && childRows != null) {
                throw refuseChanged();
            }
        }
        checkDeletions();
        Saved saved = new Saved((long) statements.size() + inserts.size(), counted ? changedRows : -1, missing.size(), getChildRows().unsaved());
        if (saved.rows() == 0) {
            return saved;
        }
        boolean parentsFirst = true;
        if (childRows != null) {
            List<SQLUndoScript.Row> sorted = new ArrayList<>();
            for (SQLUndoChildRows.Group group : childRows.getInserts(inserts)) {
                List<SQLUndoScript.Row> rows = SQLUndoScript.sortParentsFirst(group.rows(), group.links());
                // The save deleted its own rows one by one in the other direction
                parentsFirst &= rows != null || inserts.containsAll(group.rows());
                sorted.addAll(rows != null ? rows : group.rows());
            }
            inserts = sorted;
        }
        try (Writer writer = output.open(table.name, KIND)) {
            SQLUndoScript.ScriptWriter script =
                new SQLUndoScript.ScriptWriter(dataSource, table, writer, childRows == null && counts[2] > 0);
            script.begin(getHeadLines(counts, saved, missing, parentsFirst));
            for (String statement : statements) {
                script.addStatement(statement);
            }
            for (SQLUndoScript.Row row : inserts) {
                if (childRows != null) {
                    script.changeTable(row.table());
                }
                script.addStatement(row.statement());
            }
            if (childRows != null) {
                script.changeTable(null);
                for (SQLUndoScript.Row row : childRows.getUpdates()) {
                    script.addStatement(row.statement());
                }
            }
            script.end();
        } catch (IOException e) {
            throw new DBException(CommonUtils.notEmpty(e.getMessage()), e);
        }
        return saved;
    }

    // The save's own deletes of child rows must have deleted what was read
    private void checkDeletions() throws DBException {
        // By table: a row without a key may match several statements, and the first one deletes it
        Map<List<String>, Long> differences = new HashMap<>();
        Set<List<String>> unknown = new HashSet<>();
        for (Map.Entry<DBDDataStatementInfo, SQLUndoChildRows.Deletion> entry : deletions.entrySet()) {
            long changed = source.getChangedRows(entry.getKey());
            SQLUndoChildRows.Deletion deletion = entry.getValue();
            differences.merge(deletion.getParts(), changed - deletion.getRows(), Long::sum);
            if (changed < 0 || deletion.getRows() < 0 || childRows.hasTriggers(deletion)) {
                unknown.add(deletion.getParts());
            }
        }
        differences.keySet().removeAll(unknown);
        if (differences.values().stream().anyMatch(difference -> difference != 0)) {
            throw refuseChanged();
        }
    }

    @NotNull
    private static SQLUndoRefusedException refuseChanged() {
        return new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_changed);
    }

    private boolean isUndone(@NotNull Change change, long changedRows) {
        if (change.values == null) {
            return false;
        }
        if (!isChanged(changedRows)) {
            goneRows++;
            return false;
        }
        return true;
    }

    // With triggers the count may be that of a statement of theirs. SQLite never counts those
    private boolean isChanged(long changedRows) {
        return changedRows != 0 || table.triggers && !(table instanceof SQLUndoTableSQLite);
    }

    @NotNull
    private List<String> getHeadLines(
        @NotNull int[] counts,
        @NotNull Saved saved,
        @NotNull List<String> missing,
        boolean parentsFirst
    ) {
        List<String> lines = SQLUndoScript.getHeadLines(dataSource, table);
        lines.add(NLS.bind(ModelSQLMessages.model_sql_undo_header_grid, new Object[]{counts[0], counts[1], counts[2]}));
        SQLUndoScript.addChildLines(lines, getChildRows(), referrerHidden);
        if (!missing.isEmpty()) {
            lines.add(NLS.bind(ModelSQLMessages.model_sql_undo_header_missing, missing.size()));
            for (String row : missing.subList(0, Math.min(missing.size(), MAX_LISTED_ROWS))) {
                lines.add("  " + row);
            }
            if (missing.size() > MAX_LISTED_ROWS) {
                lines.add("  ...");
            }
        }
        if (goneRows > 0) {
            lines.add(NLS.bind(ModelSQLMessages.model_sql_undo_header_gone, goneRows));
        }
        if (staleRows > 0) {
            lines.add(NLS.bind(ModelSQLMessages.model_sql_undo_header_stale, staleRows));
        }
        if (saved.changedRows() < 0) {
            lines.add(ModelSQLMessages.model_sql_undo_header_no_count);
        } else if (saved.changedRows() != saved.rows() + saved.missingRows()) {
            lines.add(NLS.bind(ModelSQLMessages.model_sql_undo_header_count, saved.rows(), saved.changedRows()));
        }
        SQLUndoScript.addLimitLines(lines, table.triggers || childRows != null && childRows.hasTriggers(false),
            counts[0] + counts[1] > 0 || childRows != null && childRows.hasTriggers(true));
        if (!parentsFirst) {
            lines.add(ModelSQLMessages.model_sql_undo_header_order);
        }
        if (counts[0] > 0) {
            lines.add(ModelSQLMessages.model_sql_undo_header_added);
        }
        return lines;
    }

    @NotNull
    private static String describe(@NotNull DBDDataStatementInfo insert) {
        List<String> names = new ArrayList<>();
        List<String> values = new ArrayList<>();
        for (DBDAttributeValue value : insert.getKeyAttributes()) {
            if (!DBUtils.isNullValue(value.getValue()) && value.getAttribute() instanceof DBDAttributeBinding binding) {
                names.add(binding.getName());
                values.add(binding.getValueHandler().getValueDisplayString(binding, value.getValue(), DBDDisplayFormat.UI));
            }
        }
        return describe(names, values);
    }

    @NotNull
    private static String describe(@NotNull List<String> names, @NotNull List<String> values) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < names.size() && text.length() <= MAX_LISTED_LENGTH; i++) {
            text.append(i == 0 ? "" : ", ").append(names.get(i)).append(" = ").append(values.get(i));
        }
        return text.length() <= MAX_LISTED_LENGTH ? text.toString()
            : text.substring(0, GeneralUtils.characterEnd(text.toString(), MAX_LISTED_LENGTH)) + "...";
    }

    /**
     * The condition by which the save would find the row now: its key with the new values.
     */
    @NotNull
    private List<Condition> getNewKey(@NotNull Change change) {
        Map<DBSAttributeBase, DBDAttributeValue> newValues = new HashMap<>();
        for (DBDAttributeValue value : change.statement.getUpdateAttributes()) {
            newValues.put(value.getAttribute(), value);
        }
        return change.statement.getKeyAttributes().stream()
            .map(key -> createCondition(newValues.getOrDefault(key.getAttribute(), key))).toList();
    }

    /**
     * The condition that finds a new row by its key, null when a part of every key is not known.
     */
    @Nullable
    private List<Condition> findInsertedRow(@NotNull DBDDataStatementInfo insert, @NotNull List<DBDAttributeValue> generated) {
        SQLDialect dialect = dataSource.getSQLDialect();
        Map<String, Condition> known = new HashMap<>();
        for (DBDAttributeValue value : insert.getKeyAttributes()) {
            Column column = getColumn(value.getAttribute());
            if (column != null && !DBUtils.isNullValue(value.getValue())) {
                known.put(column.name(), createCondition(value));
            }
        }
        for (DBDAttributeValue value : generated) {
            DBSAttributeBase attribute = value.getAttribute();
            if (attribute.getDataKind() == DBPDataKind.ROWID) {
                // The locator is the pseudo column that the driver names; quoted, the name would mean an ordinary column
                return List.of(new Condition(attribute.getName() + " = ?", attribute, value.getValue()));
            }
            if (table instanceof SQLUndoTablePostgreSQL) {
                // The whole new row, each column by its name
                Column column = table.findColumn(attribute.getName());
                if (column != null) {
                    known.put(column.name(), new Condition(
                        column.quotedName() + " = " + dialect.getTypeCastClause(attribute, "?", true), attribute, value.getValue()));
                }
            }
        }
        Column generatedColumn = table.generatedColumn == null ? null : table.findColumn(table.generatedColumn);
        if (generatedColumn != null) {
            Condition typed = known.remove(generatedColumn.name());
            if (typed != null && !(CommonUtils.toDouble(typed.value()) == 0 && table instanceof SQLUndoTableMySQL)) {
                known.put(generatedColumn.name(), typed);
            } else if (typed == null && generated.size() == 1 && generated.getFirst().getValue() instanceof Number number) {
                known.put(generatedColumn.name(),
                    new Condition(generatedColumn.quotedName() + " = " + new BigDecimal(number.toString()).toPlainString(), null, null));
            }
        }
        for (Key key : table.keys) {
            if (key.identifying() && known.keySet().containsAll(key.columns())) {
                return key.columns().stream().map(known::get).toList();
            }
        }
        return null;
    }

    // How the save finds the rows of a statement
    @NotNull
    private List<Condition> getConditions(@NotNull DBDDataStatementInfo statement) {
        return statement.getKeyAttributes().stream().map(this::createCondition).toList();
    }

    @NotNull
    private static String getText(@NotNull List<Condition> conditions) {
        return String.join(" AND ", conditions.stream().map(Condition::text).toList());
    }

    /**
     * A key column as the save compares it (JDBCTable).
     */
    @NotNull
    private Condition createCondition(@NotNull DBDAttributeValue key) {
        SQLDialect dialect = dataSource.getSQLDialect();
        DBSAttributeBase attribute = key.getAttribute();
        String name = dialect.getCastedAttributeName(attribute, DBStructUtils.getAttributeName(attribute));
        return DBUtils.isNullValue(key.getValue()) ? new Condition(name + " IS NULL", null, null)
            : new Condition(name + " = " + dialect.getRowKeyOperand(
                attribute, dialect.getTypeCastClause(attribute, "?", true), key.getValue()), attribute, key.getValue());
    }

    /**
     * The literals of the key of one row, null when it is not found.
     */
    @Nullable
    private List<String> readKeys(
        @NotNull DBCSession session,
        @NotNull List<Column> keys,
        @NotNull List<Condition> conditions,
        @NotNull SQLUndoValueCheck check
    ) throws DBException {
        List<String> expressions = new ArrayList<>();
        int index = check.addExpression(expressions);
        SQLUndoScript.addExpressions(expressions, keys);
        List<Map<Column, String>> rows = new ArrayList<>();
        read(session, String.join(", ", expressions), conditions, (readSession, resultSet) -> {
            check.beginRow(resultSet, 0);
            rows.add(SQLUndoScript.readLiterals(resultSet, index, keys, keys, check));
            check.endRow();
        });
        return rows.size() == 1 ? keys.stream().map(rows.getFirst()::get).toList() : null;
    }

    private void read(
        @NotNull DBCSession session,
        @NotNull String expressions,
        @NotNull List<Condition> conditions,
        @NotNull RowReader reader
    ) throws DBException {
        execute(session, "SELECT " + expressions + " FROM " + table.fullName + " WHERE " + getText(conditions), conditions, reader);
    }

    private static void execute(
        @NotNull DBCSession session,
        @NotNull String text,
        @NotNull List<Condition> conditions,
        @NotNull RowReader reader
    ) throws DBException {
        execute(session, text, conditions, resultSet -> {
            while (resultSet.nextRow()) {
                reader.read(resultSet.getSession(), resultSet);
            }
        });
    }

    /**
     * Runs a SELECT in the transaction of the save. It is no statement of the user: nothing is logged.
     */
    private static void execute(
        @NotNull DBCSession session,
        @NotNull String text,
        @NotNull List<Condition> conditions,
        @NotNull SQLAffectedRowsPreview.ResultReader reader
    ) throws DBException {
        DBRProgressMonitor monitor = session.getProgressMonitor();
        if (monitor.isCanceled()) {
            throw canceled();
        }
        try (DBCSession readSession = session.getExecutionContext().openSession(monitor, DBCExecutionPurpose.UTIL, "Read the rows of a save")) {
            readSession.enableLogging(false);
            try (DBCStatement statement = readSession.prepareStatement(DBCStatementType.QUERY, text, false, false, false)) {
                int index = 0;
                for (Condition condition : conditions) {
                    if (condition.attribute() != null) {
                        DBDValueHandler handler = condition.attribute() instanceof DBDAttributeBinding binding ? binding.getValueHandler()
                            : DBUtils.findValueHandler(readSession, condition.attribute());
                        handler.bindValueObject(readSession, statement, condition.attribute(), index++, condition.value());
                    } else if (condition.value() instanceof String name) {
                        SQLUndoTable.bind(statement, index++, name);
                    }
                }
                if (statement.executeStatement()) {
                    try (DBCResultSet resultSet = statement.openResultSet()) {
                        if (resultSet != null) {
                            reader.read(resultSet);
                        }
                    }
                }
            }
        }
    }

    @NotNull
    private static DBCException canceled() {
        return new DBCException("Save was canceled");
    }
}
