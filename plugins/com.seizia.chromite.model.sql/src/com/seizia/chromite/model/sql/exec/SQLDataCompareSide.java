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
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.DBCStatementType;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRBlockingObject;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.exec.SQLDataCompareDialect.KeyOrder;
import com.seizia.chromite.model.sql.exec.SQLDataCompareDialect.State;
import com.seizia.chromite.model.sql.exec.SQLDataCompareDialect.Value;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.Column;
import com.seizia.chromite.model.sql.messages.ModelSQLMessages;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSInstance;
import com.seizia.chromite.runtime.DBInterruptedException;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * One of the two tables of a comparison ({@link SQLDataCompare}), read in the order of its key.
 *
 * 설계:
 * <ul>
 *     <li>격리된 연결을 따로 연다. 쿼리 창의 세션과 트랜잭션에 닿지 않고, 세션 설정을 바꾸어도 비교에만 듣는다.</li>
 *     <li>행은 제 작업에서 읽어 크기가 정해진 줄에 넣는다. 두 테이블을 함께 읽되 메모리에는 몇 묶음만 둔다. 작업이 따로여야 취소가 실행 중인 두
 *     문장에 모두 간다(취소는 작업의 가장 안쪽 문장 하나만 멈춘다).</li>
 *     <li>끝까지 읽지 않을 때는 결과를 닫기 전에 문장을 취소한다. SQL Server와 MySQL의 드라이버는 닫으면서 남은 행을 모두 받는다.</li>
 *     <li>앞 행보다 큰 키만 받는다. 서버의 정렬이 이 앱의 비교와 다르면 병합은 말없이 틀린 답을 낸다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (docs/chromite/data-compare.md)
 * - 2026-12-27 연결과 문장 실행을 스크립트({@link SQLDataCompareKeyReader})와 함께 씀
 * - 2026-12-27 여러 테이블이 차례로 같은 연결을 씀({@link Connections}): 테이블마다 새로 열면 작은 테이블에서는 여는 시간이 대부분이다 (작업 833)
 */
final class SQLDataCompareSide {

    private static final Log log = Log.getLog(SQLDataCompareSide.class);

    private static final String SESSION_NAME = "Chromite data compare";
    private static final int BATCHES = 4;
    private static final int BATCH_ROWS = 500;
    private static final int BATCH_TEXT = 1_000_000;
    private static final int POLL_MS = 100;

    /**
     * The sessions that the tables of one run take one after the other, opened when they are needed. Each table leaves its
     * session without a transaction. Closed after a failure, the next table gets a new one.
     */
    static final class Connections implements AutoCloseable {
        private final Connection source = new Connection();
        private final Connection target = new Connection();

        @Override
        public void close() {
            source.close();
            target.close();
        }
    }

    private static final class Connection {
        @Nullable
        private DBSInstance instance;
        @Nullable
        private DBCExecutionContext context;

        /**
         * @param settings run once, they last as long as the session
         */
        @NotNull
        DBCExecutionContext open(@NotNull DBRProgressMonitor monitor, @NotNull DBSInstance instance, @NotNull List<String> settings)
            throws DBException {
            if (context == null || this.instance != instance) {
                close();
                context = instance.openIsolatedContext(monitor, SESSION_NAME, null);
                this.instance = instance;
                try (DBCSession session = context.openSession(monitor, DBCExecutionPurpose.UTIL, SESSION_NAME)) {
                    SQLDataCompareDialect.setAutoCommit(session, true);
                    SQLUndoTable.Reader reader = getReader(session);
                    for (String setting : settings) {
                        reader.read(setting);
                    }
                }
            }
            return context;
        }

        void close() {
            if (context != null) {
                try {
                    context.close();
                } catch (DBException e) {
                    log.debug("The session of a comparison was not closed", e);
                }
                context = null;
            }
        }
    }

    private record Batch(@NotNull List<Value[]> rows, boolean last) {
    }

    private final DBSEntity entity;
    private final DBPDataSource dataSource;
    // The table as messages name it, with its side
    final String label;
    final SQLDataCompareDialect dialect;
    // Columns whose values turned out to be masked
    final Set<String> masked = new HashSet<>();

    private final Connection connection;
    // Null before the session is open
    @Nullable
    private DBCExecutionContext context;
    private List<Column> columns = List.of();
    private List<KeyOrder> keyOrders = List.of();

    @Nullable
    private ReadJob job;
    @Nullable
    private Batch batch;
    private int position;
    @Nullable
    private Value[] last;
    long rowCount;

    /**
     * @param source the side, for messages and for its session
     */
    SQLDataCompareSide(@NotNull DBSEntity entity, boolean source, @NotNull Connections connections) throws DBException {
        String label = source ? ModelSQLMessages.model_sql_data_compare_source : ModelSQLMessages.model_sql_data_compare_target;
        this.entity = entity;
        this.connection = source ? connections.source : connections.target;
        this.label = NLS.bind(label, DBUtils.getObjectFullName(entity, DBPEvaluationContext.UI));
        this.dataSource = entity.getDataSource();
        if (dataSource.getContainer().isForceUseSingleConnection()) {
            throw SQLDataCompareDialect.refuse(ModelSQLMessages.model_sql_data_compare_refused_single_connection,
                dataSource.getContainer().getName());
        }
        this.dialect = SQLDataCompareDialect.create(dataSource.getSQLDialect().getDialectId());
    }

    /**
     * Opens the session, unless a table before had it open, and reads the table's definition.
     */
    void open(@NotNull DBRProgressMonitor monitor, @NotNull Collection<String> notes) throws DBException {
        DBSInstance instance = DBUtils.getObjectOwnerInstance(entity);
        if (instance == null) {
            throw new DBException("Not connected");
        }
        context = connection.open(monitor, instance, dialect.getSessionSettings());
        try (DBCSession session = context.openSession(monitor, DBCExecutionPurpose.UTIL, SESSION_NAME)) {
            SQLDataCompareDialect.setAutoCommit(session, true);
            SQLUndoTable.Reader reader = getReader(session);
            dialect.beginCatalog(reader);
            String name = DBUtils.getObjectFullName(entity, DBPEvaluationContext.DML);
            try {
                dialect.table = SQLUndoTable.read(dataSource.getSQLDialect(), reader,
                    new SQLAffectedRowsQuery.Target(name, name, SQLUndoRowChanges.getNameParts(dataSource.getSQLDialect(), name), true, null));
            } catch (SQLUndoRefusedException e) {
                throw switch (e.getReason()) {
                    case DATABASE -> SQLDataCompareDialect.refuse(ModelSQLMessages.model_sql_data_compare_refused_database);
                    case SESSION -> SQLDataCompareDialect.refuse(ModelSQLMessages.model_sql_data_compare_refused_session, label, e.getDetail());
                    case TRIGGER -> SQLDataCompareDialect.refuse(ModelSQLMessages.model_sql_data_compare_refused_trigger, label);
                    case ROW_SECURITY -> SQLDataCompareDialect.refuse(ModelSQLMessages.model_sql_data_compare_refused_row_security, label);
                    default -> SQLDataCompareDialect.refuse(ModelSQLMessages.model_sql_data_compare_refused_table, label);
                };
            }
            dialect.read(reader, label, notes);
        }
    }

    @NotNull
    DBPDataSource getDataSource() {
        return dataSource;
    }

    /**
     * The session opened by {@link #open}, for the calling thread.
     */
    @NotNull
    DBCSession openSession(@NotNull DBRProgressMonitor monitor) {
        return context.openSession(monitor, DBCExecutionPurpose.UTIL, SESSION_NAME);
    }

    boolean isSameTable(@NotNull SQLDataCompareSide other) {
        return dataSource.getContainer() == other.dataSource.getContainer() && dialect.table.database.equals(other.dialect.table.database)
            && dialect.table.parts.equals(other.dialect.table.parts);
    }

    /**
     * Starts to read the rows.
     *
     * @param columns   those of the key first
     * @param keyOrders the order of each column of the key
     */
    void start(@NotNull List<Column> columns, @NotNull List<KeyOrder> keyOrders) {
        this.columns = columns;
        this.keyOrders = keyOrders;
        this.batch = null;
        this.position = 0;
        this.last = null;
        this.rowCount = 0;
        job = new ReadJob();
        job.joinCurrentJob();
        job.schedule();
    }

    /**
     * @return the next row, null after the last one
     */
    @Nullable
    Value[] next(@NotNull DBRProgressMonitor monitor) throws DBException {
        while (batch == null || position == batch.rows().size()) {
            if (batch != null && batch.last()) {
                return null;
            }
            batch = null;
            position = 0;
            batch = job.take(monitor);
        }
        Value[] row = batch.rows().get(position++);
        rowCount++;
        for (int i = 0; i < keyOrders.size(); i++) {
            if (row[i].state() != State.EXACT) {
                throw refuseKey(ModelSQLMessages.model_sql_data_compare_refused_key_value);
            }
        }
        if (last != null) {
            int order = compareKeys(last, row);
            if (order >= 0) {
                throw refuseKey(order == 0 ? ModelSQLMessages.model_sql_data_compare_refused_changed
                    : ModelSQLMessages.model_sql_data_compare_refused_order);
            }
        }
        last = row;
        return row;
    }

    int compareKeys(@NotNull Value[] row, @NotNull Value[] other) throws DBException {
        try {
            for (int i = 0; i < keyOrders.size(); i++) {
                int order = keyOrders.get(i).comparator().compare(row[i], other[i]);
                if (order != 0) {
                    return order;
                }
            }
            return 0;
        } catch (NumberFormatException e) {
            throw refuseKey(ModelSQLMessages.model_sql_data_compare_refused_key_value);
        }
    }

    // A masked key is neither in order nor unique
    @NotNull
    private SQLDataCompareRefusedException refuseKey(@NotNull String message) {
        return SQLDataCompareDialect.refuse(
            dialect.isMaskUnknown() ? ModelSQLMessages.model_sql_data_compare_refused_key_mask_unknown : message, label);
    }

    /**
     * Asks the running statement to stop.
     */
    void cancel() {
        if (job != null) {
            job.cancel();
        }
    }

    /**
     * Waits until nothing runs in the session any more.
     */
    void await() {
        boolean interrupted = false;
        while (job != null) {
            try {
                job.join();
                job = null;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    //////////////////////////////////////////////////////////////
    // Reading

    interface RowsReader {
        void read(@NotNull DBCResultSet resultSet) throws DBException;
    }

    static void execute(
        @NotNull DBCSession session,
        @NotNull String text,
        @NotNull List<String> parameters,
        int fetchRows,
        @NotNull RowsReader rowsReader
    ) throws DBException {
        // As plain text, as the undo script reads
        DBCStatementType type = parameters.isEmpty() ? DBCStatementType.SCRIPT : DBCStatementType.QUERY;
        try (DBCStatement statement = session.prepareStatement(type, text, false, false, false)) {
            for (int i = 0; i < parameters.size(); i++) {
                SQLUndoTable.bind(statement, i, parameters.get(i));
            }
            if (fetchRows != 0) {
                statement.setResultsFetchSize(fetchRows);
            }
            checkCanceled(session.getProgressMonitor());
            if (statement.executeStatement()) {
                DBCResultSet resultSet = statement.openResultSet();
                if (resultSet != null) {
                    try (resultSet) {
                        boolean finished = false;
                        try {
                            rowsReader.read(resultSet);
                            finished = true;
                        } finally {
                            if (!finished) {
                                cancelRest(session);
                            }
                        }
                    }
                }
            }
            checkCanceled(session.getProgressMonitor());
        }
    }

    // Before the result is closed: some drivers read the rest of the rows to close it
    private static void cancelRest(@NotNull DBCSession session) {
        if (session instanceof DBRBlockingObject block) {
            try {
                block.cancelBlock(session.getProgressMonitor(), null);
            } catch (DBException e) {
                log.debug("The rest of the rows can't be canceled", e);
            }
        }
    }

    static void checkCanceled(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (monitor.isCanceled()) {
            throw new DBInterruptedException("Canceled");
        }
    }

    static void endTransaction(@NotNull DBCSession session) {
        DBCTransactionManager transactions = DBUtils.getTransactionManager(session.getExecutionContext());
        try {
            if (transactions != null && !transactions.isAutoCommit()) {
                transactions.rollback(session, null);
            }
        } catch (DBException e) {
            // The session is closed next, which ends it as well
            log.debug("The read of a compared table was not rolled back", e);
        }
    }

    @NotNull
    static SQLUndoTable.Reader getReader(@NotNull DBCSession session) {
        return (text, parameters) -> {
            List<String[]> rows = new ArrayList<>();
            execute(session, text, parameters, 0, resultSet -> {
                int count = resultSet.getMeta().getAttributes().size();
                while (resultSet.nextRow()) {
                    rows.add(readTexts(resultSet, 0, count));
                }
            });
            return rows;
        };
    }

    @NotNull
    private static String[] readTexts(@NotNull DBCResultSet resultSet, int from, int count) throws DBException {
        String[] texts = new String[count];
        for (int i = 0; i < count; i++) {
            texts[i] = SQLUndoScript.readText(resultSet.getAttributeValue(from + i));
        }
        return texts;
    }

    static long getSize(@NotNull String[] texts) {
        long size = 0;
        for (String text : texts) {
            size += text == null ? 0 : text.length();
        }
        return size;
    }

    /**
     * What a SELECT asks for the columns, and its rows.
     */
    static final class RowFormat {
        private final SQLDataCompareDialect dialect;
        private final List<Column> columns;
        private final List<String> expressions = new ArrayList<>();
        private final int[] counts;

        RowFormat(@NotNull SQLDataCompareDialect dialect, @NotNull List<Column> columns) {
            this.dialect = dialect;
            this.columns = columns;
            this.counts = new int[columns.size()];
            for (int i = 0; i < counts.length; i++) {
                List<String> column = dialect.getExpressions(columns.get(i));
                expressions.addAll(column);
                counts[i] = column.size();
            }
        }

        @NotNull
        String getExpressions() {
            return String.join(", ", expressions);
        }

        /**
         * @param texts gets the text of each value as the server gave it
         */
        @NotNull
        Value[] read(@NotNull DBCResultSet resultSet, @NotNull String[] texts) throws DBException {
            Value[] row = new Value[counts.length];
            for (int i = 0, from = 0; i < counts.length; from += counts[i++]) {
                Column column = columns.get(i);
                String[] value = readTexts(resultSet, from, counts[i]);
                dialect.textRead(i, column, value[1]);
                row[i] = dialect.getValue(column, value);
                texts[i] = value[1];
            }
            return row;
        }
    }

    private final class ReadJob extends AbstractJob {

        private final BlockingQueue<Batch> batches = new ArrayBlockingQueue<>(BATCHES);
        @Nullable
        private volatile Throwable error;
        private volatile boolean ended;

        ReadJob() {
            super("Read " + entity.getName());
        }

        @NotNull
        Batch take(@NotNull DBRProgressMonitor monitor) throws DBException {
            while (true) {
                checkCanceled(monitor);
                // Before the queue is asked: nothing is added after the end
                boolean ended = this.ended;
                Batch next;
                try {
                    next = batches.poll(ended ? 0 : POLL_MS, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new DBInterruptedException("Interrupted");
                }
                if (next != null) {
                    return next;
                }
                if (ended) {
                    throw error instanceof DBException e ? e : new DBException("Can't read the rows", error);
                }
            }
        }

        @NotNull
        @Override
        protected IStatus run(@NotNull DBRProgressMonitor monitor) {
            try (DBCSession session = context.openSession(monitor, DBCExecutionPurpose.UTIL, SESSION_NAME)) {
                try {
                    readRows(session);
                } finally {
                    endTransaction(session);
                }
            } catch (Throwable e) {
                // The other side tells it: the comparison stops at the first one
                error = e;
            } finally {
                ended = true;
            }
            return Status.OK_STATUS;
        }

        private void readRows(@NotNull DBCSession session) throws DBException {
            SQLUndoTable.Reader reader = getReader(session);
            dialect.begin(session, reader);
            int fetchRows = dialect.getFetchRows(session, reader, columns);
            dialect.beginRows(columns.size());
            RowFormat format = new RowFormat(dialect, columns);
            String text = "SELECT " + format.getExpressions() + " FROM " + dialect.table.fullName + " t ORDER BY "
                + String.join(", ", keyOrders.stream().map(KeyOrder::expression).toList());
            List<Value[]> rows = new ArrayList<>();
            execute(session, text, List.of(), fetchRows, resultSet -> {
                List<Value[]> part = new ArrayList<>(BATCH_ROWS);
                long size = 0;
                while (resultSet.nextRow()) {
                    String[] texts = new String[columns.size()];
                    part.add(format.read(resultSet, texts));
                    size += getSize(texts);
                    if (part.size() == BATCH_ROWS || size > BATCH_TEXT) {
                        put(session.getProgressMonitor(), new Batch(part, false));
                        part = new ArrayList<>(BATCH_ROWS);
                        size = 0;
                    }
                    checkCanceled(session.getProgressMonitor());
                }
                rows.addAll(part);
            });
            // Known before the comparison sees the end
            dialect.findMasked(reader, columns, "").forEach(column -> masked.add(column.name()));
            put(session.getProgressMonitor(), new Batch(rows, true));
        }

        private void put(@NotNull DBRProgressMonitor monitor, @NotNull Batch next) throws DBException {
            try {
                while (!batches.offer(next, POLL_MS, TimeUnit.MILLISECONDS)) {
                    checkCanceled(monitor);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new DBInterruptedException("Interrupted");
            }
        }
    }
}
