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
package com.seizia.chromite.model.data.resultset;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDAttributeConstraint;
import com.seizia.chromite.model.data.DBDAttributeValue;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDDataFilter;
import com.seizia.chromite.model.data.DBDDataReceiver;
import com.seizia.chromite.model.data.resultset.DBDDataStatementInfo.Result;
import com.seizia.chromite.model.exec.DBCAttributeMetaData;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCLogicalOperator;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.DBCStatementType;
import com.seizia.chromite.model.exec.SessionStatementGuard;
import com.seizia.chromite.model.impl.AbstractExecutionSource;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSDataContainer;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityRounded;
import com.seizia.chromite.utils.ContentUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;

/**
 * Finds out whether a statement of a result set save changed its row, when the count of changed rows does not tell.
 *
 * 설계: 드라이버가 알린 행 수만으로는 저장되었는지 알 수 없는 때가 있다. 0은 행이 없다는 뜻일 수도, 같은 값이 이미 있다는 뜻(MySQL
 * {@code useAffectedRows})일 수도, 트리거가 센 수일 수도 있고, 수가 없을 수도 있으며(SQL Server {@code NOCOUNT}), {@code INSTEAD OF} 트리거의 1은
 * 행이 바뀌었다는 뜻이 아니다. 그래서 그런 때만 저장과 같은 세션에서 행을 키로 다시 읽어 보낸 값, 처음 읽은 값과 비교한다. 그 밖의 문장에는 읽기가
 * 늘지 않는다. 읽은 것으로 정할 수 없으면 어느 쪽도 말하지 않는다({@link Result#UNKNOWN}). 읽기가 실패해도 저장의 트랜잭션은 그대로다
 * ({@link SessionStatementGuard}).
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 930, docs/chromite/swing-grid-editing.md "행을 바꾸지 못한 저장")
 * - 2026-12-28 반올림되어 보이는 열은 저장된 값을 보낸 값과 비교함({@link #readStoredAsSent}). MySQL·MariaDB의 FLOAT을 똑같이 보이는 값으로
 *   고치면 저장되었는데 저장되지 않았다고 했다 (작업 961, 같은 문서 같은 절)
 * - 2026-12-28 지우기 전에 키의 행이 있는지 대신 수를 알림({@link #countFoundRows}), 고친 뒤의 키를 저장 엔진도 씀
 *   ({@link #getKeyAfterUpdate}) (작업 1032, 같은 문서 "여러 행을 바꾼 저장")
 * - 2026-12-29 비교할 큰 값을 읽지 못하면 결과를 모름. 전에는 읽지 못한 두 값이 같아 저장된 것으로 보았다
 *   (작업 1020, docs/chromite/swing-data-transfer.md "읽지 못한 큰 값")
 */
final class SavedRowCheck {

    private static final Log log = Log.getLog(SavedRowCheck.class);

    /**
     * @param rows     rows with the key, at most two are read
     * @param asSent   the row has the values that were sent
     * @param asLoaded the row has the values that the result set had loaded
     * @param unread   a large value couldn't be read, so asSent and asLoaded may be false for the same values
     */
    private record Found(int rows, boolean asSent, boolean asLoaded, boolean unread) {
    }

    private final DBCSession session;
    private final DBDDataStatementInfo statement;
    private final long changedRows;
    private final StoredRowKey storedRowKey;

    /**
     * @param storedRowKey the save's, which knows the rounded columns
     * @param changedRows rows changed as the driver told them, below zero when it did not
     */
    SavedRowCheck(
        @NotNull DBCSession session,
        @NotNull StoredRowKey storedRowKey,
        @NotNull DBDDataStatementInfo statement,
        long changedRows
    ) {
        this.session = session;
        this.storedRowKey = storedRowKey;
        this.statement = statement;
        this.changedRows = changedRows;
    }

    @NotNull
    Result checkUpdate() {
        if (isCountTrusted()) {
            return Result.SAVED;
        }
        List<DBDAttributeValue> key = statement.getKeyAttributes();
        List<DBDAttributeValue> sent = statement.getUpdateAttributes();
        Found row = read(key, sent, statement.getLoadedAttributes());
        if (row == null || row.rows > 1) {
            return undecided();
        }
        if (row.rows == 1) {
            // Found by the key of the WHERE: without a count the statement changed it, if not to what was sent then to what the
            // server made of it (rounded, padded, set by a trigger)
            return row.asSent ? Result.SAVED : row.unread ? Result.UNKNOWN : row.asLoaded ? notSaved() : undecided(changedRows != 0);
        }
        List<DBDAttributeValue> newKey = getKeyAfterUpdate(statement);
        if (newKey.equals(key)) {
            return changedRows > 0 ? Result.UNKNOWN : notSaved();
        }
        row = read(newKey, List.of(), List.of());
        if (row == null) {
            return undecided();
        }
        // Without a count, a row with the new key may be another one that was there before
        return row.rows > 0 ? undecided() : changedRows > 0 ? Result.UNKNOWN : notSaved();
    }

    /**
     * @param foundBefore the row was there before the save's first DELETE, so if it is gone now, the save did it
     *                    (ON DELETE CASCADE within the table, a trigger)
     */
    @NotNull
    Result checkDelete(boolean foundBefore) {
        if (isCountTrusted()) {
            return Result.SAVED;
        }
        Found row = read(statement.getKeyAttributes(), List.of(), List.of());
        if (row == null) {
            return undecided();
        }
        // Not found and not deleted: gone already, or there under another key
        return row.rows > 0 || changedRows == 0 && !foundBefore ? notSaved() : Result.SAVED;
    }

    /**
     * @param key the key of the new row, empty when not known
     */
    @NotNull
    Result checkInsert(@NotNull List<DBDAttributeValue> key) {
        if (isCountTrusted() || changedRows < 0 && !statement.isCountMisleading()) {
            // Without a count too: an INSERT fails on a row it can't insert
            return Result.SAVED;
        }
        List<DBDAttributeValue> sent = statement.getKeyAttributes().stream()
            .filter(value -> !DBUtils.isNullValue(value.getValue())).toList();
        Found row = key.isEmpty() ? null : read(key, sent, List.of());
        if (row == null) {
            return undecided(changedRows != 0 && !statement.isReplaceable());
        }
        if (row.rows == 0) {
            return changedRows != 0 ? Result.UNKNOWN : notSaved();
        }
        return row.asSent ? Result.SAVED : row.unread ? Result.UNKNOWN : undecided(changedRows != 0);
    }

    /**
     * The rows that have the key of the statement: none also when they can't be read, and two when there are more.
     */
    int countFoundRows() {
        Found row = read(statement.getKeyAttributes(), List.of(), List.of());
        return row == null ? 0 : row.rows;
    }

    /**
     * The key of the row that an UPDATE changed, which is another one when it changed key columns.
     */
    @NotNull
    static List<DBDAttributeValue> getKeyAfterUpdate(@NotNull DBDDataStatementInfo statement) {
        return statement.getKeyAttributes().stream()
            .map(value -> statement.getUpdateAttributes().stream()
                .filter(sent -> sent.getAttribute() == value.getAttribute()).findFirst().orElse(value))
            .toList();
    }

    private boolean isCountTrusted() {
        return changedRows > 0 && !statement.isCountMisleading();
    }

    @NotNull
    private Result undecided() {
        return undecided(changedRows > 0);
    }

    @NotNull
    private static Result undecided(boolean changed) {
        return changed ? Result.SAVED : Result.UNKNOWN;
    }

    // A database without transactions may apply the statement later (ClickHouse mutations)
    @NotNull
    private Result notSaved() {
        return session.getDataSource().getInfo().supportsTransactions() ? Result.NOT_SAVED : Result.UNKNOWN;
    }

    /**
     * Reads the row by its key, in the session of the save and so in its transaction.
     *
     * @return null when it can't be read
     */
    @Nullable
    private Found read(
        @NotNull List<DBDAttributeValue> key,
        @NotNull List<DBDAttributeValue> sent,
        @NotNull List<DBDAttributeValue> loaded
    ) {
        if (!(statement.getEntity() instanceof DBSDataContainer container)
            || !container.isFeatureSupported(DBSDataContainer.FEATURE_DATA_FILTER)) {
            return null;
        }
        DBRProgressMonitor monitor = session.getProgressMonitor();
        RowReceiver receiver;
        try (
            DBCSession readSession = session.getExecutionContext().openSession(
                monitor, DBCExecutionPurpose.UTIL, "Check the saved row");
            SessionStatementGuard guard = SessionStatementGuard.begin(readSession)
        ) {
            receiver = new RowReceiver(sent, loaded, readStoredAsSent(readSession, key, sent));
            container.readData(
                new AbstractExecutionSource(container, session.getExecutionContext(), this),
                readSession, receiver, new DBDDataFilter(createConstraints(key)), 0, 2, DBSDataContainer.FLAG_NONE, 0);
            guard.succeeded();
        } catch (Exception e) {
            log.debug("Can't read the saved row", e);
            return null;
        }
        // A canceled read ends without an error and without the row
        return monitor.isCanceled() ? null : new Found(receiver.rows, receiver.asSent, receiver.asLoaded, receiver.unread);
    }

    /**
     * Compares the sent values of columns that a result set shows rounded with the stored ones: what is shown may be the same
     * before and after the change.
     *
     * @return for each such column whether the row stores the sent value
     */
    @NotNull
    private Map<DBSAttributeBase, Boolean> readStoredAsSent(
        @NotNull DBCSession readSession,
        @NotNull List<DBDAttributeValue> key,
        @NotNull List<DBDAttributeValue> sent
    ) throws DBException {
        List<DBDAttributeValue> rounded = new ArrayList<>();
        StringJoiner expressions = new StringJoiner(", ");
        DBSEntity entity = statement.getEntity();
        Set<String> roundedNames = storedRowKey.getRoundedColumns(readSession, entity, sent);
        for (DBDAttributeValue value : sent) {
            String name = StoredRowKey.getColumnName(value);
            if (entity instanceof DBSEntityRounded table && roundedNames.contains(name) && !DBUtils.isNullValue(value.getValue())) {
                rounded.add(value);
                expressions.add(table.getStoredValueExpression(StoredRowKey.getQuotedColumn(session.getDataSource(), value)));
            }
        }
        Map<DBSAttributeBase, Boolean> result = new HashMap<>();
        if (rounded.isEmpty()) {
            return result;
        }
        StringBuilder query = new StringBuilder("SELECT ").append(expressions).append(" FROM ")
            .append(DBUtils.getObjectFullName(entity, DBPEvaluationContext.DML));
        SQLUtils.appendQueryConditions(entity.getDataSource(), query, null, new DBDDataFilter(createConstraints(key)));
        try (DBCStatement read = DBUtils.makeStatement(null, readSession, DBCStatementType.SCRIPT, query.toString(), 0, 0)) {
            if (read.executeStatement()) {
                try (DBCResultSet resultSet = read.openResultSet()) {
                    if (resultSet != null && resultSet.nextRow()) {
                        for (int i = 0; i < rounded.size(); i++) {
                            // As the column stores it: a typed value may have more digits
                            result.put(rounded.get(i).getAttribute(), resultSet.getAttributeValue(i) instanceof Number stored
                                && stored.floatValue() == (float) StoredRowKey.toDouble(rounded.get(i)));
                        }
                    }
                }
            }
        }
        return result;
    }

    /**
     * The conditions that find a row by its key.
     */
    @NotNull
    static List<DBDAttributeConstraint> createConstraints(@NotNull List<DBDAttributeValue> key) {
        List<DBDAttributeConstraint> constraints = new ArrayList<>();
        for (DBDAttributeValue value : key) {
            DBDAttributeConstraint constraint = new DBDAttributeConstraint(value.getAttribute(), constraints.size());
            if (DBUtils.isNullValue(value.getValue())) {
                constraint.setOperator(DBCLogicalOperator.IS_NULL);
            } else {
                constraint.setOperator(DBCLogicalOperator.EQUALS);
                constraint.setValue(value.getValue());
                constraint.setRowKey(true);
            }
            constraints.add(constraint);
        }
        return constraints;
    }

    private static final class RowReceiver implements DBDDataReceiver {
        private final List<DBDAttributeValue> sent;
        private final List<DBDAttributeValue> loaded;
        private final Map<DBSAttributeBase, Boolean> storedAsSent;
        private int rows;
        private boolean asSent;
        private boolean asLoaded;
        private boolean unread;

        RowReceiver(
            @NotNull List<DBDAttributeValue> sent,
            @NotNull List<DBDAttributeValue> loaded,
            @NotNull Map<DBSAttributeBase, Boolean> storedAsSent
        ) {
            this.sent = sent;
            this.loaded = loaded;
            this.storedAsSent = storedAsSent;
        }

        @Override
        public void fetchStart(@NotNull DBCSession session, @NotNull DBCResultSet resultSet, long offset, long maxRows) {
        }

        // Compared while the row is there: a LOB can't be read later
        @Override
        public void fetchRow(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) throws DBCException {
            if (++rows == 1) {
                asSent = !storedAsSent.containsValue(false) && hasValues(
                    session, resultSet, sent.stream().filter(value -> !storedAsSent.containsKey(value.getAttribute())).toList());
                asLoaded = !asSent && !loaded.isEmpty() && !storedAsSent.containsValue(true) && hasValues(session, resultSet, loaded);
            }
        }

        @Override
        public void fetchEnd(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) {
        }

        @Override
        public void close() {
        }

        private boolean hasValues(
            @NotNull DBCSession session,
            @NotNull DBCResultSet resultSet,
            @NotNull List<DBDAttributeValue> values
        ) throws DBCException {
            List<? extends DBCAttributeMetaData> columns = resultSet.getMeta().getAttributes();
            for (DBDAttributeValue value : values) {
                if (!(value.getAttribute() instanceof DBDAttributeBinding binding)) {
                    return false;
                }
                String name = binding.getEntityAttribute() != null ? binding.getEntityAttribute().getName() : binding.getName();
                DBCAttributeMetaData column = DBUtils.findObject(columns, name);
                if (column == null) {
                    return false;
                }
                Object current = binding.getValueHandler().fetchValueObject(session, resultSet, binding, columns.indexOf(column));
                try {
                    if (!isSame(session.getProgressMonitor(), current, value.getValue())) {
                        return false;
                    }
                } finally {
                    DBUtils.releaseValue(current);
                }
            }
            return true;
        }

        private boolean isSame(@NotNull DBRProgressMonitor monitor, @Nullable Object value1, @Nullable Object value2) {
            if (DBUtils.isNullValue(value1) || DBUtils.isNullValue(value2)) {
                return DBUtils.isNullValue(value1) && DBUtils.isNullValue(value2);
            }
            try {
                if (value1 instanceof DBDContent content1 && value2 instanceof DBDContent content2) {
                    if (ContentUtils.isTextContent(content1)) {
                        return Objects.equals(
                            ContentUtils.getContentStringValue(monitor, content1), ContentUtils.getContentStringValue(monitor, content2));
                    }
                    byte[] bytes = ContentUtils.getContentBinaryValue(monitor, content1);
                    return bytes != null && Arrays.equals(bytes, ContentUtils.getContentBinaryValue(monitor, content2));
                }
                if (value1 instanceof Number && value2 instanceof Number && value1.getClass() != value2.getClass()) {
                    // As texts: compared as doubles, neighboring large integers are the same
                    return new BigDecimal(value1.toString()).compareTo(new BigDecimal(value2.toString())) == 0;
                }
                return DBUtils.compareDataValues(value1, value2) == 0;
            } catch (DBCException e) {
                log.debug("Can't read the saved value", e);
                unread = true;
                return false;
            } catch (RuntimeException e) {
                log.debug("Can't compare the saved value", e);
                return false;
            }
        }
    }
}
