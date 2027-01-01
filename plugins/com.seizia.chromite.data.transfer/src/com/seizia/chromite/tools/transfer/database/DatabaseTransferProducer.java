/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026 Chromite contributors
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

import org.eclipse.core.runtime.IAdaptable;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.data.DBDDataFilter;
import com.seizia.chromite.model.data.DBDDataReceiver;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.impl.AbstractExecutionSource;
import com.seizia.chromite.model.impl.DataSourceContextProvider;
import com.seizia.chromite.model.meta.DBSerializable;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.DBRRunnableContext;
import com.seizia.chromite.model.runtime.DBRRunnableParametrized;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLQueryContainer;
import com.seizia.chromite.model.sql.SQLScriptContext;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.sql.exec.SQLQueryRecovery;
import com.seizia.chromite.model.struct.DBSDataContainer;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.task.DBTTask;
import com.seizia.chromite.model.task.DBTTaskContext;
import com.seizia.chromite.model.task.DBTaskUtils;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.tools.sql.SessionPlace;
import com.seizia.chromite.tools.transfer.IDataTransferConsumer;
import com.seizia.chromite.tools.transfer.IDataTransferNodePrimary;
import com.seizia.chromite.tools.transfer.IDataTransferProcessor;
import com.seizia.chromite.tools.transfer.IDataTransferProducer;
import com.seizia.chromite.tools.transfer.internal.DTMessages;
import com.seizia.chromite.tools.transfer.serialize.DTObjectSerializer;
import com.seizia.chromite.tools.transfer.serialize.SerializerContext;
import com.seizia.chromite.tools.transfer.stream.StreamTransferConsumer;
import com.seizia.chromite.utils.GeneralUtils;
import org.eclipse.osgi.util.NLS;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.io.PrintWriter;
import java.lang.reflect.InvocationTargetException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Data container transfer producer
 *
 * 설계: 원본 읽기는 자기가 한 일만 되돌린다. 읽기 트랜잭션이 생산자의 것(새 연결, 생산자가 끈 자동 커밋, 또는 읽기 전 트랜잭션이 잃을 것을
 * 쥐지 않음 {@link QMUtils#isNothingToLose})일 때만 끝에서·세기 실패 때 트랜잭션 전체를 롤백한다. 사용자의 수동 커밋 세션(쿼리 창의 세션,
 * 연결의 기본 세션)에서 사용자의 일을 쥔 트랜잭션 안에서 읽으면 읽기 앞에 저장점을 잡아 보고(드라이버에 직접), 세기나 읽기가 실패하거나
 * 취소되면 그 저장점까지만 롤백한다(PostgreSQL은 실패한 문장이 트랜잭션을 중단 상태로 둔다). 읽기는 오래 걸릴 수 있어 사용자의 문장을 기다리게
 * 하지 않고, 저장점이 그 사이의 문장을 기억한다({@link DBCTransactionManager#setOwnSavepoint}). 저장점이 없으면 아무것도 롤백하지 않는다
 * (트랜잭션 안전 규칙, docs/chromite/transactions.md "데이터 전송 원본의 트랜잭션"). 자동 커밋 세션에 사용자가 BEGIN으로 연 트랜잭션이 있어도
 * ({@link QMUtils#isAutoCommitTransactionOpen}) 같다: 읽으려고 자동 커밋을 끄지 않고 그 트랜잭션 안에서 저장점을 잡고 읽는다. 가져온 행만 내보내는 설정({@code FetchedRowsPolicy},
 * {@code FLAG_USE_FETCHED_ROWS})도 같은 트랜잭션 처리를 거친다: 그 설정이면 원본은 쿼리 창의 가져온 행 컨테이너(Swing
 * {@code ResultSetFetchedRows})이고, 그 컨테이너는 플래그를 읽어 세기와 읽기에 DB로 문장을 보내지 않고 표의 행을 넘긴다. 저장점은 전과 같이
 * 쿼리 창의 세션에 잡고 놓는다.
 *
 * 변경 이력:
 * - 2026-11-08 Chromite: 구간으로 나눠 읽을 때 마지막(덜 찬) 구간의 통계도 더함. 전에는 그 구간의 행이 파일에는 쓰였지만 읽은 행 수에서
 *   빠졌다(1000행을 300행씩 읽으면 900) (docs/chromite/swing-data-transfer.md "고급 옵션")
 * - 2026-11-12 Chromite: 소비자에게 행을 넘긴 뒤에는 읽기를 복구로 되풀이하지 않음({@code DBExecUtils.preventRecovery}). 원본 연결이
 *   읽는 중에 끊기면 복구가 다시 연결해 처음 행부터 다시 읽어, 이미 넣은 행이 키 없는 테이블에 두 번 들어갔다. 소비자(넣기)의 오류가
 *   원본 쪽 분류로 연결 끊김이 될 때도 같았다 (docs/chromite/swing-data-transfer.md "연결이 끊긴 넣기")
 * - 2026-11-12 Chromite: 원본이 쿼리이면 읽기만 하는 쿼리일 때만 복구로 다시 읽음({@code SQLQueryRecovery.canReadAgain}, 앱 변경 #86).
 *   데이터를 바꾸는 쿼리(배치, 프로시저 호출)를 내보내다 연결이 끊기면 그 쿼리를 다시 실행했다 (docs/chromite/transactions.md "연결이 끊긴 쿼리")
 * - 2026-12-07 원본을 사용자의 수동 커밋 세션에서 읽을 때 사용자의 트랜잭션을 끝내지 않음(앱 변경 291). 저장점을 {@code supportsSavepoints()}가
 *   참일 때만 잡아 JDBC에서는 늘 없었고, 세기가 실패하면(모든 DB) 그리고 PostgreSQL에서는 내보내기가 끝날 때마다(성공해도)
 *   {@code Connection.rollback()}으로 쿼리 창의 열린 트랜잭션 전체(사용자의 변경 포함)를 묻지 않고 롤백했다
 *   (docs/chromite/transactions.md "데이터 전송 원본의 트랜잭션")
 * - 2026-12-07 가져온 행만 내보내는 설정에서도 같은 규칙으로 저장점을 잡음(앱 변경 291 검토 반영): 그 플래그는 질의를 막지 않는다
 * - 2026-12-15 주석만: 가져온 행 컨테이너가 {@code FLAG_USE_FETCHED_ROWS}를 읽어 문장을 보내지 않음(앱 변경 411,
 *   docs/chromite/swing-data-transfer.md "가져온 행 내보내기"). 트랜잭션 처리는 그대로다
 * - 2026-12-26 저장된 쿼리 원본: 연결하지 못했으면 아직 여는 중인 데이터 원본으로 넘어가지 않고 오류로 끝냄(결함 726,
 *   docs/chromite/connection-lifecycle.md "함께 온 연결 요청")
 * - 2026-12-26 자동 커밋에서 사용자가 BEGIN으로 연 트랜잭션을 롤백하지 않음. PostgreSQL에서 새 연결 없이 내보내면 자동 커밋을 끄고 끝에서
 *   트랜잭션 전체를 롤백해, 내보내기가 성공해도 사용자의 변경이 사라졌다 (작업 751, docs/chromite/transactions.md
 *   "자동 커밋에서 BEGIN으로 연 트랜잭션과 기능")
 * - 2026-12-27 새 연결 없는 내보내기가 연 트랜잭션을 모든 DB에서 끝냄. MariaDB에서 손대지 않은 창에 조회 트랜잭션이 남았다.
 *   읽는 동안 사용자가 그 세션에서 문장을 실행했으면 끝내지 않음. PostgreSQL의 자동 커밋 창에서는 그 문장이 읽기 트랜잭션에 들어가
 *   내보내기가 끝날 때 롤백됐다. 읽기가 실패해 그 문장도 되돌아갔으면 오류가 알림 (작업 769, docs/chromite/transactions.md "앱이 통째로 롤백해도 되는 트랜잭션")
 * - 2026-12-27 읽는 동안 사용자가 문장을 실행했는지 보는 것과 롤백을 한 동작으로 함 (작업 782,
 *   docs/chromite/transactions.md "묻고 롤백하기를 한 동작으로")
 * - 2026-12-27 사용자의 트랜잭션 안에서 읽다가 실패하면, 그 사이 사용자가 실행한 문장을 저장점까지의 롤백으로 말없이 되돌리지 않음. 오류가
 *   트랜잭션을 중단시켰으면(PostgreSQL) 되돌리고 알림 (작업 799, docs/chromite/transactions.md "앱의 저장점과 그 사이의 문장")
 * - 2026-12-27 읽다가 연결이 끊기면 다음 세션을 사용자의 커밋 방식으로 엶. 전에는 내보내기가 끈 자동 커밋이 꺼진 채 남았다
 *   (작업 802, docs/chromite/transactions.md "연결이 끊긴 세션의 커밋 방식")
 * - 2026-12-27 파일로 내보내다 읽기가 실패하면 원본의 오류만 알림. "대상은 쓴 행을 그대로 둔다"는 문구는 넣기에만 맞다 (작업 892,
 *   docs/chromite/swing-data-transfer.md "실패한 내보내기는 다 된 것처럼 보이지 않음")
 * - 2026-12-27 행이 없는 원본의 통계는 읽은 행을 0으로 둠. 통계를 더할 때 0이 버려져 읽지 않은 것과 같았다 (작업 896,
 *   docs/chromite/swing-data-transfer.md "읽기 좋은 Excel 파일")
 * - 2026-12-28 대량 로드는 읽기가 끝까지 된 뒤에 끝냄({@link DeliveryCounter#readRows}). 중간에 실패한 읽기의 행도 보냈다 (작업 1096,
 *   docs/chromite/swing-data-transfer.md "대량 로드의 오류")
 * - 2026-12-29 저장된 쿼리를 저장된 DB에서만 읽음({@link SavedTransferQuery}). 새 연결 없이 읽으면 저장된 DB를 보지 않았고, DB가 저장되지 않았으면 새 연결도
 *   주 세션이 옮겨 간 DB에서 시작했다. 작업의 실행 문맥은 새 세션에만 적용함: 사용자의 세션을 옮겼다 (작업 1241,
 *   docs/chromite/swing-data-transfer.md "저장된 쿼리가 읽는 DB")
 * - 2026-12-29 다른 테이블로 옮길 때 원본의 열을 하나씩 읽음({@link DBSDataContainer#FLAG_SEPARATE_COLUMNS}) (작업 1229,
 *   docs/chromite/swing-data-transfer.md "결과에 없는 원본 열")
 * - 2026-12-30 행 수를 제한한 읽기는 첫 행부터라고 말함. MariaDB와 MySQL에 {@code LIMIT -1, 1}을 보내 열 확인이 실패했다 (작업 1350,
 *   docs/chromite/swing-data-transfer.md "원본에서 사라진 열")
 * - 2026-12-30 행을 아직 주지 않은 넣기도 읽기가 돌아온 뒤에 끝내고, 끝까지 읽었는지 알림({@link DeliveryCounter#readRows}). 행이 없는 원본과
 *   실패한 읽기를 소비자가 가르지 못했다 (작업 1311, docs/chromite/swing-data-transfer.md "행이 없는 원본과 비우기")
 * - 2026-12-30 대상이 순간을 담는 열이면 MySQL·MariaDB 세션의 시간대를 읽기 전에 물음 (작업 1359, docs/chromite/swing-data-transfer.md
 *   "MySQL과 MariaDB의 TIMESTAMP")
 */
@DBSerializable("databaseTransferProducer")
public class DatabaseTransferProducer implements IDataTransferProducer<DatabaseProducerSettings>, IDataTransferNodePrimary {

    private static final Log log = Log.getLog(DatabaseTransferProducer.class);

    private final DBCStatistics producerStatistics = new DBCStatistics();

    private DBPDataSourceContainer dataSourceContainer;
    private DBSDataContainer dataContainer;
    private String objectId;
    @Nullable
    private DBDDataFilter dataFilter;
    @Nullable
    private String defaultCatalog;
    @Nullable
    private String defaultSchema;

    public DatabaseTransferProducer() {
    }

    public DatabaseTransferProducer(@NotNull DBSDataContainer dataContainer)
    {
        this.dataContainer = dataContainer;
    }

    public DatabaseTransferProducer(@NotNull DBSDataContainer dataContainer, @Nullable DBDDataFilter dataFilter)
    {
        this.dataContainer = dataContainer;
        this.dataFilter = dataFilter;
    }

    public void setDataContainer(@NotNull DBSDataContainer dataContainer) {
        this.dataContainer = dataContainer;
    }

    @Override
    public DBSDataContainer getDatabaseObject()
    {
        return dataContainer;
    }

    @Nullable
    @Override
    public DBPProject getProject() {
        return dataContainer == null ? null : DBUtils.getObjectOwnerProject(dataContainer);
    }

    @Override
    public String getObjectName() {
        final SQLQueryContainer queryContainer = GeneralUtils.adapt(dataContainer, SQLQueryContainer.class);
        if (queryContainer != null) {
            return CommonUtils.getSingleLineString(queryContainer.getQuery().toString());
        }
        return dataContainer == null ? objectId : DBUtils.getObjectFullName(dataContainer, DBPEvaluationContext.DML);
    }

    @Override
    public String getObjectFullName(@NotNull DBRProgressMonitor monitor) throws IOException {
        DBPDataSourceContainer container = getDataSourceContainer();
        return getObjectName() + (container == null ? "" : "@" + container.getName());
    }

    @Override
    public DBPImage getObjectIcon() {
        if (dataContainer instanceof DBPImageProvider) {
            return DBValueFormatting.getObjectImage(dataContainer);
        }
        return DBIcon.TREE_TABLE;
    }

    @Override
    public String getObjectContainerName() {
        DBPDataSourceContainer container = getDataSourceContainer();
        return container != null ? container.getName() : CommonUtils.notNull(objectId, "?");
    }

    @Override
    public DBPImage getObjectContainerIcon() {
        DBPDataSourceContainer container = getDataSourceContainer();
        return container != null ? container.getDriver().getIcon() : null;
    }

    @Override
    public boolean isConfigurationComplete() {
        return dataContainer != null;
    }

    @Override
    public DBPDataSourceContainer getDataSourceContainer() {
        if (dataContainer != null) {
            DBPDataSource dataSource = dataContainer.getDataSource();
            return dataSource == null ? null : dataSource.getContainer();
        }
        return dataSourceContainer;
    }

    @Nullable
    public String getDefaultCatalog() {
        return defaultCatalog;
    }

    public void setDefaultCatalog(@Nullable String defaultCatalog) {
        this.defaultCatalog = defaultCatalog;
    }

    @Nullable
    public String getDefaultSchema() {
        return defaultSchema;
    }

    public void setDefaultSchema(@Nullable String defaultSchema) {
        this.defaultSchema = defaultSchema;
    }

    /**
     * Refuses a read in the connection's main session when it is not where the saved query reads, before the target is
     * created or changed.
     */
    public void checkTransfer(@NotNull DBRProgressMonitor monitor, @NotNull DatabaseProducerSettings settings) throws DBException {
        if (dataContainer instanceof SavedTransferQuery query && !isReadInNewConnection(settings)) {
            query.checkMainSession(monitor);
        }
    }

    /**
     * Whether the read opens a connection of its own (embedded drivers have only one). Rows fetched before need none.
     */
    private boolean isReadInNewConnection(@NotNull DatabaseProducerSettings settings) {
        return settings.isOpenNewConnections() && settings.getFetchedRowsPolicy() == null
            && !dataContainer.getDataSource().getContainer().getDriver().isEmbedded();
    }

    @Override
    public void transferData(
        @NotNull DBRProgressMonitor monitor1,
        @NotNull IDataTransferConsumer consumer,
        @Nullable IDataTransferProcessor processor,
        @NotNull DatabaseProducerSettings settings,
        @Nullable DBTTask task,
        long maxRows
    ) throws DBException {
        String contextTask = DTMessages.data_transfer_wizard_job_task_export;

        DBSDataContainer databaseObject = getDatabaseObject();
        if (databaseObject == null) {
            throw new DBException("No input database object found");
        }
        DBPDataSource dataSource = databaseObject.getDataSource();
        assert (dataSource != null);

        // Rows handed to the consumer over all tries of the read: once there are any, the read is not repeated
        DeliveryCounter delivered = new DeliveryCounter(consumer);
        boolean mayRepeat = SQLQueryRecovery.canReadAgain(databaseObject);
        // The failed read took statements that the user had run in the session meanwhile with it
        boolean[] userWorkUndone = {false};
        DBRRunnableParametrized<DBRProgressMonitor> read = monitor -> {
            checkCanceled(monitor);

            long readFlags = DBSDataContainer.FLAG_NONE;

            var useFetchedRows = settings.getFetchedRowsPolicy();
            if (useFetchedRows != null) {
                readFlags |= DBSDataContainer.FLAG_USE_FETCHED_ROWS;
                if (useFetchedRows.selectedRowsOnly()) {
                    readFlags |= DBSDataContainer.FLAG_USE_SELECTED_ROWS;
                }
                if (useFetchedRows.selectedColumnsOnly()) {
                    readFlags |= DBSDataContainer.FLAG_USE_SELECTED_COLUMNS;
                }
            }
            if (consumer instanceof DatabaseTransferConsumer target) {
                readFlags |= DBSDataContainer.FLAG_SEPARATE_COLUMNS;
                target.setSelectedColumnsOnly(useFetchedRows != null && useFetchedRows.selectedColumnsOnly());
            }

            boolean newConnection = isReadInNewConnection(settings);
            boolean forceDataReadTransactions
                = Boolean.TRUE.equals(dataSource.getDataSourceFeature(DBPDataSource.FEATURE_LOB_REQUIRE_TRANSACTIONS));
            boolean selectiveExportFromUI = useFetchedRows != null;
            boolean extractInSegments = useFetchedRows == null &&
                settings.getExtractType() == DatabaseProducerSettings.ExtractType.SEGMENTS;

            DBCExecutionContext context;
            if (dataContainer instanceof DBPContextProvider contextProvider) {
                context = contextProvider.getExecutionContext();
            } else {
                context = DBUtils.getDefaultContext(dataContainer, false);
            }
            if (context == null) {
                throw new DBCException("Can't retrieve execution context from data container " + dataContainer);
            }
            if (dataContainer instanceof SavedTransferQuery query) {
                if (newConnection) {
                    context = query.openSession(monitor, "Data transfer producer");
                } else {
                    query.checkMainSession(monitor);
                }
            } else if (newConnection) {
                context = DBUtils.getObjectOwnerInstance(getDatabaseObject())
                    .openIsolatedContext(monitor, "Data transfer producer", context);
                DBExecUtils.setExecutionContextDefaults(monitor, dataSource, context, defaultCatalog, null, defaultSchema);
                if (task != null) {
                    DBTaskUtils.initFromContext(monitor, task, context);
                }
            }

            try (DBCSession session = context.openSession(monitor, DBCExecutionPurpose.UTIL, contextTask)) {
                Boolean oldAutoCommit = null;
                // Whether the read's transaction is the producer's own: then a rollback ends nothing the user had
                boolean ownTransaction = newConnection;
                // Before every question below: a statement the user starts while it is asked must count as run meanwhile
                DBCTransactionManager contextTransactions = DBUtils.getTransactionManager(context);
                long otherWork = contextTransactions == null ? 0 : contextTransactions.getOtherWork(session);
                DBCTransactionManager.OwnSavepoint savepoint = null;
                boolean readFailed = true;
                // A transaction the user began with a statement in an auto-commit session: turning auto-commit off would take it over
                boolean userTransaction = false;
                try {
                    try {
                        userTransaction = !ownTransaction && QMUtils.isAutoCommitTransactionOpen(context);
                    } catch (DBCException e) {
                        log.warn("Can't read the auto-commit state", e);
                    }
                    AbstractExecutionSource transferSource = new AbstractExecutionSource(dataContainer, context, consumer);
                    long rowFlags = readFlags;
                    if (!selectiveExportFromUI && (newConnection || forceDataReadTransactions) && !userTransaction) {
                        // Turn off auto-commit in source DB
                        // Auto-commit has to be turned off because some drivers allows to read LOBs and
                        // other complex structures only in transactional mode
                        try {
                            DBCTransactionManager txnManager = DBUtils.getTransactionManager(context);
                            if (txnManager != null && txnManager.isSupportsTransactions()) {
                                oldAutoCommit = txnManager.isAutoCommit();
                                txnManager.setAutoCommit(monitor, false);
                                if (oldAutoCommit) {
                                    // The transaction starts with the read. In a session shared with the user a statement of
                                    // theirs joins it, though they work in auto-commit mode
                                    ownTransaction = true;
                                }
                            }
                        } catch (DBCException e) {
                            log.warn("Can't change auto-commit", e);
                        }

                    }
                    if (!ownTransaction) {
                        // A session the producer did not open (a query window's, the connection's main one), in manual commit
                        // mode or with a transaction the user began with a statement.
                        // Also with fetched rows: the query window's fetched-rows container reads FLAG_USE_FETCHED_ROWS and
                        // sends no statement for the count or the read, but the savepoint is still taken here as before
                        DBCTransactionManager txnManager = DBUtils.getTransactionManager(context);
                        try {
                            if (userTransaction) {
                                savepoint = setReadSavepoint(session);
                            } else if (txnManager != null && txnManager.isSupportsTransactions() && !txnManager.isAutoCommit()) {
                                ownTransaction = QMUtils.isNothingToLose(context);
                                if (!ownTransaction) {
                                    savepoint = setReadSavepoint(session);
                                }
                            }
                        } catch (DBCException e) {
                            log.warn("Can't read the auto-commit state", e);
                        }
                    }
                    long totalRows = 0;
                    if (settings.isQueryRowCount() && dataContainer.isFeatureSupported(DBSDataContainer.FEATURE_DATA_COUNT)) {
                        checkCanceled(monitor);
                        monitor.beginTask(DTMessages.data_transfer_wizard_job_task_retrieve, 1);
                        try {
                            totalRows = dataContainer.countData(transferSource, session, dataFilter, readFlags);
                            checkCanceled(monitor);
                        } catch (Throwable e) {
                            log.warn("Can't retrieve row count from '" + dataContainer.getName() + "'", e);
                            // The read goes on: a failed count may have aborted the transaction (PostgreSQL)
                            if (undoOwnStatements(session, ownTransaction, otherWork, savepoint)) {
                                userWorkUndone[0] = true;
                                // The user's statement is undone with it: told below, not read on as if nothing had happened
                                throw e;
                            }
                        } finally {
                            monitor.done();
                        }
                    }

                    monitor.beginTask(DTMessages.data_transfer_wizard_job_task_export_table_data, (int) totalRows);

                    try {
                        monitor.subTask("Read data");
                        if (consumer instanceof DatabaseTransferConsumer target) {
                            // No statement can run in this session while its rows are being received
                            target.readSourceZone(session);
                        }

                        // Perform export
                        if (!extractInSegments) {
                            checkCanceled(monitor);
                            // Just do it in single query
                            producerStatistics.accumulate(delivered.readRows(session, () -> dataContainer.readData(
                                transferSource,
                                session,
                                delivered,
                                dataFilter,
                                // -1 means no range, and a limit needs one: it goes into the text of the query (LIMIT)
                                maxRows > 0 ? 0 : -1,
                                maxRows,
                                rowFlags,
                                settings.getFetchSize()
                            )));
                            checkCanceled(monitor);
                        } else {
                            // Read all data by segments
                            long offset = 0;
                            int segmentSize = settings.getSegmentSize();
                            for (; ; ) {
                                checkCanceled(monitor);
                                long segmentOffset = offset;
                                DBCStatistics statistics = delivered.readRows(session, () -> dataContainer.readData(
                                    transferSource, session, delivered, dataFilter, segmentOffset, segmentSize, rowFlags, settings.getFetchSize()));
                                checkCanceled(monitor);
                                // The last segment is not full: its rows count too
                                producerStatistics.accumulate(statistics);
                                if (statistics.getRowsFetched() < segmentSize) {
                                    // Done
                                    break;
                                }
                                offset += statistics.getRowsFetched();
                            }
                        }
                    } finally {
                        monitor.done();
                    }
                    readFailed = false;
                    if (delivered.rows == 0 && producerStatistics.getRowsFetched() < 0) {
                        // accumulate() adds only counts above zero: without this an empty source looks like one that was not read
                        producerStatistics.setRowsFetched(0);
                    }
                } finally {
                    if (ownTransaction || !selectiveExportFromUI && (newConnection || forceDataReadTransactions)) {
                        DBCTransactionManager txnManager = DBUtils.getTransactionManager(context);
                        if (txnManager != null && txnManager.isSupportsTransactions()) {
                            if (ownTransaction && !txnManager.isAutoCommit()) {
                                // Ends the read transaction, the producer's own (a new connection, auto-commit it turned off, or nothing to lose
                                // before): it would keep locks on the tables. Not when the user ran a statement in the session
                                // during the read: it is theirs now, and the switch back to auto-commit mode commits it, as they
                                // expect in that mode. After an error that aborted it (PostgreSQL) there is nothing left to
                                // keep, only to tell
                                try {
                                    if (!txnManager.rollbackOwn(session, otherWork) && isTransactionAborted(context)) {
                                        userWorkUndone[0] = true;
                                        if (Boolean.TRUE.equals(oldAutoCommit)) {
                                            txnManager.rollback(session, null);
                                        }
                                    }
                                } catch (DBCException e) {
                                    if (oldAutoCommit != null) {
                                        // The recovery reads again in a new session, which must begin in the user's mode
                                        txnManager.restoreLostSessionMode(oldAutoCommit);
                                    }
                                    throw e;
                                }
                            }
                            if (oldAutoCommit != null) {
                                txnManager.restoreAutoCommit(monitor, oldAutoCommit);
                            }
                        }
                    }
                    if (savepoint != null) {
                        if (readFailed) {
                            // A failed or canceled read may have aborted the user's transaction (PostgreSQL)
                            userWorkUndone[0] |= undoOwnStatements(session, false, otherWork, savepoint);
                        }
                        releaseReadSavepoint(savepoint);
                    }
                    if (newConnection) {
                        context.close();
                    }
                }
            }
        };
        DBExecUtils.tryExecuteRecover(monitor1, dataSource, monitor -> {
            try {
                read.run(monitor);
            } catch (Exception e) {
                if (userWorkUndone[0]) {
                    // Also after a cancel, which shows no error of its own
                    DBExecUtils.preventRecovery();
                    throw DatabaseTransferConsumer.stopException(
                        NLS.bind(DTMessages.database_transfer_producer_user_work_undone, getObjectName(), e.getMessage()), e);
                }
                if (!mayRepeat) {
                    // A query that may write (a batch, a procedure call): not run again by the recovery
                    DBExecUtils.preventRecovery();
                }
                if (delivered.rows > 0) {
                    // The recovery would read again from the first row and hand the rows over a second time (written
                    // twice into a table without a key). The rows already handed over stay where the consumer put them
                    log.debug("Reading " + getObjectName() + " failed after " + delivered.rows + " rows were handed over: not read again");
                    DBExecUtils.preventRecovery();
                    // A file keeps no rows of a failed export: the source's own error says it all
                    if (!delivered.consumerFailed && !delivered.bulkLoadStopped && !monitor.isCanceled()
                        && !(consumer instanceof StreamTransferConsumer)
                    ) {
                        throw DatabaseTransferConsumer.stopException(NLS.bind(DTMessages.database_transfer_producer_read_failed,
                            new Object[]{getObjectName(), delivered.rows, e.getMessage()}), e);
                    }
                }
                throw e;
            }
        });
    }

    private interface RowsRead {
        @NotNull
        DBCStatistics run() throws DBException;
    }

    /**
     * Counts the rows a read hands to the consumer, for the recovery to know whether the read may be repeated.
     * Ends a bulk load after the read ({@link #readRows}): the statement closes, and with it the receiver, also when the read
     * failed, and the consumer can't tell the two apart. A bulk load would send the rows of a cut read. A load that got no rows
     * yet ends after the read too: it would commit the emptying of its table for a source that could not be read.
     */
    private final class DeliveryCounter implements DBDDataReceiver {
        private final DBDDataReceiver consumer;
        private long rows;
        // The consumer failed (its own error is told as it is); otherwise a failed read is the source's
        private boolean consumerFailed;
        // A failed read ended a bulk load: the error says what stays in the table
        private boolean bulkLoadStopped;
        // Set when the read closed and its end is held
        private DBCResultSet heldRows;

        DeliveryCounter(@NotNull DBDDataReceiver consumer) {
            this.consumer = consumer;
        }

        @NotNull
        DBCStatistics readRows(@NotNull DBCSession session, @NotNull RowsRead read) throws DBException {
            heldRows = null;
            boolean readFailed = true;
            try {
                DBCStatistics statistics = read.run();
                readFailed = false;
                if (heldRows != null) {
                    ((DatabaseTransferConsumer) consumer).sourceRead();
                    endConsumer(session, heldRows);
                }
                return statistics;
            } catch (DBException e) {
                if (isBulkLoad() && !consumerFailed && rows > 0 && !session.getProgressMonitor().isCanceled()) {
                    bulkLoadStopped = true;
                    throw ((DatabaseTransferConsumer) consumer).stopLoad(
                        NLS.bind(DTMessages.database_transfer_producer_bulk_read_failed, getObjectName(), e.getMessage()), e);
                }
                throw e;
            } finally {
                if (isEndHeld()) {
                    if (readFailed && heldRows != null) {
                        try {
                            // Not the end of the source: restores the session (IDENTITY_INSERT), and commits nothing
                            consumer.fetchEnd(session, heldRows);
                        } catch (Throwable e) {
                            log.debug("Can't end the load of the failed read", e);
                        }
                    }
                    consumer.close();
                }
            }
        }

        private boolean isEndHeld() {
            return isBulkLoad() || rows == 0 && consumer instanceof DatabaseTransferConsumer;
        }

        private boolean isBulkLoad() {
            return consumer instanceof DatabaseTransferConsumer target && target.isBulkLoad();
        }

        @Override
        public void fetchStart(@NotNull DBCSession session, @NotNull DBCResultSet resultSet, long offset, long maxRows) throws DBException {
            consumer.fetchStart(session, resultSet, offset, maxRows);
        }

        @Override
        public void fetchRow(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) throws DBException {
            rows++;
            try {
                consumer.fetchRow(session, resultSet);
            } catch (Throwable e) {
                consumerFailed = true;
                throw e;
            }
        }

        @Override
        public void fetchEnd(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) throws DBException {
            if (isEndHeld()) {
                heldRows = resultSet;
                return;
            }
            endConsumer(session, resultSet);
        }

        private void endConsumer(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) throws DBException {
            try {
                consumer.fetchEnd(session, resultSet);
            } catch (Throwable e) {
                consumerFailed = true;
                throw e;
            }
        }

        @Override
        public void close() throws DBException {
            if (!isEndHeld()) {
                consumer.close();
            }
        }

        @NotNull
        @Override
        public DBCStatistics getStatistics() {
            return consumer.getStatistics();
        }

        @Override
        public String toString() {
            return String.valueOf(consumer);
        }
    }

    /**
     * A savepoint before the read in a session whose transaction may hold the user's work, or null when the
     * driver has none. The driver is asked by trying, as {@code DBDResultSetDataUpdater} and
     * {@code DatabaseTransferConsumer} do: {@code supportsSavepoints()} of JDBC data sources is always false (upstream).
     */
    @Nullable
    private static DBCTransactionManager.OwnSavepoint setReadSavepoint(@NotNull DBCSession session) {
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(session.getExecutionContext());
        try {
            return txnManager == null ? null : txnManager.setOwnSavepoint(session);
        } catch (Throwable e) {
            log.debug("Can't set a savepoint before the read: " + e.getMessage());
            return null;
        }
    }

    private static void releaseReadSavepoint(@NotNull DBCTransactionManager.OwnSavepoint savepoint) {
        try {
            savepoint.release();
        } catch (Throwable e) {
            // Oracle and SQL Server have no release: their savepoint stays until the transaction ends
            log.debug("Can't release the savepoint of the read: " + e.getMessage());
        }
    }

    /**
     * Undoes the statements of a failed count or read in the user's session, and nothing the transaction held before
     * them: the whole transaction when it is the producer's own, else back to the savepoint taken before the read. A
     * failed statement leaves PostgreSQL's transaction aborted until then. Without a savepoint (the driver has none) the
     * user's transaction is left as the failed statement left it: ending it would end the user's work with it.
     *
     * @param otherWork what the user had run in the session before the count or read
     * @return true when a statement that the user ran in the session meanwhile is undone with them: only after an error that
     * aborted the transaction (PostgreSQL). Otherwise nothing is rolled back after such a statement
     */
    private static boolean undoOwnStatements(
        @NotNull DBCSession session,
        boolean ownTransaction,
        long otherWork,
        @Nullable DBCTransactionManager.OwnSavepoint savepoint
    ) {
        DBCExecutionContext context = session.getExecutionContext();
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(context);
        if (txnManager == null || !ownTransaction && savepoint == null) {
            return false;
        }
        try {
            if (!ownTransaction) {
                return savepoint.rollback();
            }
            return !txnManager.isAutoCommit() && !txnManager.rollbackOwn(session, otherWork) && isTransactionAborted(context);
        } catch (Throwable e) {
            log.warn("Error rolling back the statements of the read", e);
            return false;
        }
    }

    private static boolean isTransactionAborted(@NotNull DBCExecutionContext context) {
        return context instanceof DBCTransactionProbe probe && probe.isTransactionAborted();
    }

    private static void checkCanceled(@NotNull DBRProgressMonitor monitor) throws DBInterruptedException {
        if (monitor.isCanceled()) {
            throw new DBInterruptedException("Data transfer was canceled");
        }
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof DatabaseTransferProducer &&
            CommonUtils.equalObjects(dataContainer, ((DatabaseTransferProducer) obj).dataContainer) &&
            CommonUtils.equalObjects(dataFilter, ((DatabaseTransferProducer) obj).dataFilter);
    }

    @Override
    @NotNull
    public DBCStatistics getStatistics() {
        return producerStatistics;
    }

    public static class ObjectSerializer implements DTObjectSerializer<DBTTask, DatabaseTransferProducer> {

        @Override
        public void serializeObject(@NotNull DBRRunnableContext runnableContext, @NotNull DBTTask context, @NotNull DatabaseTransferProducer object, @NotNull Map<String, Object> state) {
            DBSDataContainer dataContainer = object.dataContainer;
            if (dataContainer instanceof IAdaptable) {
                DBSDataContainer nestedDataContainer = ((IAdaptable) dataContainer).getAdapter(DBSDataContainer.class);
                if (nestedDataContainer != null) {
                    dataContainer = nestedDataContainer;
                }
            }
            if (dataContainer instanceof DBSEntity) {
                state.put("type", "entity");
                if (dataContainer.getDataSource() != null) {
                    state.put("project", dataContainer.getDataSource().getContainer().getProject().getName());
                }
                state.put("entityId", DBUtils.getObjectFullId(dataContainer));
            } else if (dataContainer instanceof SQLQueryContainer) {
                state.put("type", "query");
                SQLQueryContainer queryContainer = (SQLQueryContainer) dataContainer;
                DBPDataSourceContainer dataSource = queryContainer.getDataSourceContainer();
                if (dataSource != null) {
                    state.put("project", dataSource.getProject().getName());
                    state.put("dataSource", dataSource.getId());
                    if (object.defaultCatalog != null) {
                        state.put("defaultCatalog", object.defaultCatalog);
                    }
                    if (object.defaultSchema != null) {
                        state.put("defaultSchema", object.defaultSchema);
                    }
                }
                SQLScriptElement query = queryContainer.getQuery();
                state.put("query", query.getOriginalText());
            } else {
                state.put("type", "unknown");
                log.error("Unsupported producer data container: " + dataContainer);
            }
            if (object.dataFilter != null) {
                Map<String, Object> dataFilterState = new LinkedHashMap<>();
                object.dataFilter.serialize(dataFilterState);
                state.put("dataFilter", dataFilterState);
            }
        }

        @Override
        public DatabaseTransferProducer deserializeObject(
            @NotNull DBRRunnableContext runnableContext,
            @NotNull SerializerContext serializeContext,
            @NotNull DBTTask objectContext,
            @NotNull Map<String, Object> state
        ) throws DBException {
            DatabaseTransferProducer producer = new DatabaseTransferProducer();
            try {
                runnableContext.run(true, true, monitor -> {
                    try {
                        String selType = CommonUtils.toString(state.get("type"));
                        String projectName = CommonUtils.toString(state.get("project"));
                        DBPProject project = CommonUtils.isEmpty(projectName) ? null : DBWorkbench.getPlatform().getWorkspace().getProject(projectName);
                        if (project == null) {
                            project = objectContext.getProject();
                        }
                        switch (selType) {
                            case "entity": {
                                String id = CommonUtils.toString(state.get("entityId"));
                                String[] pathItems = id.split("/");
                                if (pathItems.length > 2) {
                                    producer.objectId = String.join("/", List.of(pathItems).subList(2, pathItems.length));
                                } else {
                                    producer.objectId = id;
                                }
                                producer.dataSourceContainer = DBUtils.findDataSourceByObjectId(project, id);
                                if (producer.dataSourceContainer != null && !serializeContext.isDataSourceFailed(producer.dataSourceContainer)) {
                                    try {
                                        producer.dataContainer = (DBSDataContainer) DBUtils.findObjectById(monitor, project, id, true);
                                    } catch (DBException e) {
                                        serializeContext.addError(e);
                                        serializeContext.addDataSourceFail(producer.dataSourceContainer);
                                    }
                                }
                                break;
                            }
                            case "query": {
                                String dsId = CommonUtils.toString(state.get("dataSource"));
                                String queryText = CommonUtils.toString(state.get("query"));
                                DBPDataSourceContainer ds = project.getDataSourceRegistry().getDataSource(dsId);
                                if (ds == null) {
                                    throw new DBCException("Can't find datasource "+ dsId);
                                }
                                if (!ds.isConnected() && !ds.connect(monitor, true, true)) {
                                    throw new DBCException("Can't connect to '" + ds.getName() + "'");
                                }
                                DBPDataSource dataSource = ds.getDataSource();
                                SQLQuery query = new SQLQuery(dataSource, queryText);
                                DataSourceContextProvider taskContextProvider = new DataSourceContextProvider(dataSource);
                                SQLScriptContext scriptContext = new SQLScriptContext(null,
                                    taskContextProvider, null, new PrintWriter(System.err, true), null);
                                scriptContext.setVariables(DBTaskUtils.getVariables(objectContext));
                                producer.defaultCatalog = CommonUtils.toString(state.get("defaultCatalog"), null);
                                producer.defaultSchema = CommonUtils.toString(state.get("defaultSchema"), null);
                                DBTTaskContext taskContext = DBTaskUtils.loadTaskContext(objectContext.getProperties());
                                producer.dataContainer = new SavedTransferQuery(
                                    taskContextProvider,
                                    query,
                                    scriptContext,
                                    new SessionPlace(
                                        taskContext != null && taskContext.getDefaultCatalog() != null
                                            ? taskContext.getDefaultCatalog() : producer.defaultCatalog,
                                        taskContext != null && taskContext.getDefaultSchema() != null
                                            ? taskContext.getDefaultSchema() : producer.defaultSchema));
                                break;
                            }
                            default:
                                serializeContext.addError(new DBException("Unsupported selector type: " + selType));
                                break;
                        }
                    } catch (Exception e) {
                        throw new InvocationTargetException(e);
                    }
                });
            } catch (InvocationTargetException e) {
                throw new DBCException("Error instantiating data producer", e.getTargetException());
            } catch (InterruptedException e) {
                throw new DBCException("Deserialization canceled", e);
            }

            return producer;
        }
    }
}
