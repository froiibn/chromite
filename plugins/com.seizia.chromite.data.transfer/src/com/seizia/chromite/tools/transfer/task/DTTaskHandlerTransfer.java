/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.tools.transfer.task;

import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.core.runtime.jobs.JobGroup;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.connection.DBPWriteHours;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.exec.DBCStatistics;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.DBRRunnableContext;
import com.seizia.chromite.model.runtime.DBRRunnableWithProgress;
import com.seizia.chromite.model.runtime.ProxyProgressMonitor;
import com.seizia.chromite.model.struct.DBSDataContainer;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.task.*;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.tools.transfer.*;
import com.seizia.chromite.tools.transfer.database.CopiedRowSecurity;
import com.seizia.chromite.tools.transfer.database.DatabaseConsumerSettings;
import com.seizia.chromite.tools.transfer.database.DatabaseMappingContainer;
import com.seizia.chromite.tools.transfer.database.DatabaseMappingType;
import com.seizia.chromite.tools.transfer.database.DatabaseProducerSettings;
import com.seizia.chromite.tools.transfer.database.DatabaseTransferConsumer;
import com.seizia.chromite.tools.transfer.database.DatabaseTransferProducer;
import com.seizia.chromite.tools.transfer.internal.DTMessages;
import com.seizia.chromite.tools.transfer.registry.DataTransferEventProcessorDescriptor;
import com.seizia.chromite.tools.transfer.registry.DataTransferRegistry;
import com.seizia.chromite.tools.transfer.stream.StreamConsumerSettings;
import com.seizia.chromite.tools.transfer.stream.StreamProducerSettings;
import com.seizia.chromite.tools.transfer.stream.StreamTransferConsumer;
import com.seizia.chromite.tools.transfer.stream.StreamTransferProducer;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * DTTaskHandlerTransfer
 *
 * 변경 이력(Chromite):
 * - 2026-12-26 대상 DB 연결이 연결 유형의 쓰기 허용 시간 밖이면 시작하기 전에 거절({@link #checkWriteHours}). 테이블마다 준비하는 소비자가 아니라
 *   여기서 한 번 보아, 시간 안에 시작한 전송은 테이블 사이에서 잘리지 않음 (작업 722,
 *   docs/chromite/production-protection.md "쓰기 허용 시간")
 * - 2026-12-27 동시에 읽는 작업들의 보내지 못한 취소를 전송을 시작한 작업이 알리고 다시 보냄. 작업이 하나면 전송을 시작한 작업의 취소가
 *   같은 모니터로 그 문장에 닿으므로 잇지 않음 (작업 787, docs/chromite/cancel-busy-connection.md "보내지 못한 취소")
 * - 2026-12-27 설정을 읽거나 준비하다 취소된 전송도 오류로 끝남. 전에는 아무것도 하지 않고 오류 없이 끝났다 (작업 852,
 *   docs/chromite/swing-database-tasks.md "실행을 취소했을 때의 결과")
 * - 2026-12-27 하나의 파일에 쓰는 원본들은 동시에 읽지 않고, 실패·취소한 전송은 다 되지 않은 파일을 남기지 않음. 저장된 작업은 대체 폴더에
 *   쓰지 않음 (작업 892, docs/chromite/swing-data-transfer.md "실패한 내보내기는 다 된 것처럼 보이지 않음")
 * - 2026-12-27 저장된 작업의 결과 글이 건너뛴 중복 행의 수를 말함 (작업 915,
 *   docs/chromite/swing-data-transfer.md "고유 키를 어기는 행만 건너뛰기")
 * - 2026-12-27 INSERT 변형이 넣지 않은 행의 수도 말함 (작업 919, docs/chromite/swing-data-transfer.md "INSERT 변형이 넣지 않은 행")
 * - 2026-12-28 원본을 찾거나 읽지 못한 저장된 작업은 대상을 바꾸기 전에 끝남({@link #checkSources}). 전에는 대상에 테이블이나 열을 만든 뒤에
 *   실패했다 (작업 1078, docs/chromite/swing-data-transfer.md "가져올 파일의 인코딩")
 * - 2026-12-27 행이 하나도 없던 전송의 결과 글이 읽은 행 0을 말함 (작업 896, docs/chromite/swing-data-transfer.md "읽기 좋은 Excel 파일")
 * - 2026-12-28 계산하지 못해 NULL로 쓴 칸의 수도 말함 (작업 1026, docs/chromite/swing-saved-filters-virtual-columns.md "식의 결과")
 * - 2026-12-28 대상 테이블을 만들다 오류로 멈추면 이미 만들어져 빈 채로 남은 테이블들을 말함({@link #addCreatedTables}) (작업 1128,
 *   docs/chromite/swing-data-transfer.md "대상 테이블을 만들다 취소하면")
 * - 2026-12-28 가져올 파일을 모두 검사한 뒤에 대상을 준비함({@link StreamTransferProducer#checkTransfer}) (작업 1007,
 *   docs/chromite/swing-data-transfer.md "가져온 이진 값")
 * - 2026-12-29 저장된 쿼리를 읽을 주 세션이 다른 DB에 있으면 대상을 준비하기 전에 거절함({@link DatabaseTransferProducer#checkTransfer}) (작업 1241,
 *   docs/chromite/swing-data-transfer.md "저장된 쿼리가 읽는 DB")
 * - 2026-12-29 다시 만들 대상을 하나라도 지우기 전에 원본 테이블의 열을 모두 확인함({@link DatabaseTransferConsumer#checkSourceColumns})
 *   (작업 1249, docs/chromite/swing-data-transfer.md "결과에 없는 원본 열")
 * - 2026-12-29 모든 열을 건너뛴 테이블이 하나라도 있으면 대상을 준비하기 전에 거절함({@link DatabaseTransferConsumer#checkMappedColumns})
 *   (작업 1269, docs/chromite/swing-data-transfer.md "모든 열을 건너뛴 테이블")
 * - 2026-12-29 결과의 글에서 카운터를 옮기는 문장을 다른 글과 줄로 나눔 (작업 1275, docs/chromite/swing-data-transfer.md "번호를 매기는 카운터")
 * - 2026-12-29 저장한 매핑에 없는 원본 열을 이미 있는 대상 테이블에 더하지 않고 알림({@link #skipUnknownColumns}) (작업 1256, docs/chromite/swing-data-transfer.md "저장한 작업이 모르는 열")
 * - 2026-12-29 저장한 매핑이 옮기는 열이 원본에 없으면 아무것도 쓰기 전에 거절함({@link #checkSavedColumns}) (작업 1302, 같은 문서 "원본에서 사라진 열")
 * - 2027-01-02 원본의 행 보안을 대상을 준비하기 전에 읽어 로그와 결과에 적음 (작업 1399, 같은 문서 "행 보안이 있는 테이블의 복사")
 */
public class DTTaskHandlerTransfer implements DBTTaskHandler, DBTTaskInfoCollector, DBTTaskImportTransformer {
    private static final Log log = Log.getLog(DTTaskHandlerTransfer.class);

    // The name of a query is its whole text
    private static final int MAX_SOURCE_NAME_LENGTH = 100;

    private final DBCStatistics totalStatistics = new DBCStatistics();
    // What the transfer did not carry over, without asking
    private String losses;
    // The transfer succeeded and no source had a row
    private boolean noRows;

    @Override
    public boolean transformTaskState(@NotNull Map<String, Object> state, @NotNull Map<String, String> projectNames) {
        boolean changed = false;
        for (Object producer : JSONUtils.getObjectList(state, "producers")) {
            if (producer instanceof Map<?, ?> node && "databaseTransferProducer".equals(node.get("type"))) {
                changed |= DBTTaskImportTransformer.remapProjectReference(node.get("location"), projectNames);
            }
        }
        return changed;
    }

    @Override
    @NotNull
    public DBTTaskRunStatus executeTask(
        @NotNull DBRRunnableContext runnableContext,
        @NotNull DBTTask task,
        @NotNull Locale locale,
        @NotNull Log log,
        @NotNull PrintStream logStream,
        @NotNull DBTTaskExecutionListener listener) throws DBException
    {
        DataTransferSettings[] settings = new DataTransferSettings[1];
        try {
            runnableContext.run(true, true, monitor -> {
                settings[0] = loadSettings(monitor, task, log);
                if (isColumnBack(monitor, settings[0])) {
                    settings[0] = loadSettings(monitor, task, log);
                }
            });
        } catch (InvocationTargetException e) {
            throw new DBException("Error loading task settings", e.getTargetException());
        } catch (InterruptedException | OperationCanceledException e) {
            throw new DBInterruptedException("Data transfer was canceled", e);
        }
        checkSources(settings[0]);
        skipUnknownColumns(settings[0], log);
        checkSavedColumns(settings[0]);
        executeWithSettings(runnableContext, task, locale, log, logStream, listener, settings[0]);

        DBTTaskRunStatus status = DBTTaskRunStatus.makeStatisticsStatus(totalStatistics);
        if (noRows) {
            String noRowsText = NLS.bind(ModelMessages.task_rows_fetched_message_part, 0);
            status.setResultMessage(status.getResultMessage() == null ? noRowsText : noRowsText + ", " + status.getResultMessage()); //$NON-NLS-1$
        }
        if (losses != null) {
            // First, as the ignored errors of a script task: the Database Tasks table cuts the end of the text
            // A statement to copy ends it when a counter is behind
            String separator = losses.endsWith(";") ? " \n" : ", "; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            status.setResultMessage(status.getResultMessage() == null ? losses : losses + separator + status.getResultMessage());
        }
        return status;
    }

    @NotNull
    private static DataTransferSettings loadSettings(@NotNull DBRProgressMonitor monitor, @NotNull DBTTask task, @NotNull Log log) {
        DataTransferSettings settings = new DataTransferSettings(monitor, task, log, Collections.emptyMap(), new DataTransferState(), true);
        settings.loadNodeSettings(monitor);
        return settings;
    }

    @NotNull
    private static Collection<DatabaseMappingContainer> getTargetMappings(@NotNull DataTransferSettings settings) {
        return settings.getNodeSettings(settings.getConsumer()) instanceof DatabaseConsumerSettings consumerSettings
            ? consumerSettings.getDataMappings().values() : List.of();
    }

    private static boolean isColumnBack(@NotNull DBRProgressMonitor monitor, @NotNull DataTransferSettings settings) {
        boolean back = false;
        for (DatabaseMappingContainer mapping : getTargetMappings(settings)) {
            try {
                back |= mapping.isColumnBack(monitor);
            } catch (DBException e) {
                log.debug("Can't refresh the source", e);
            }
        }
        return back;
    }

    public void executeWithSettings(
        @NotNull DBRRunnableContext runnableContext,
        @Nullable DBTTask task,
        @NotNull Locale locale,
        @NotNull Log log,
        @Nullable PrintStream logStream,
        @NotNull DBTTaskExecutionListener listener,
        DataTransferSettings settings
    ) throws DBException {
        checkWriteHours(settings);
        listener.taskStarted(task);
        int indexOfLastPipeWithDisabledReferentialIntegrity = -1;
        try {
            indexOfLastPipeWithDisabledReferentialIntegrity = initializePipes(runnableContext, settings, task);
            // Before the run, so that the log of a failed one has it too
            List<CopiedRowSecurity> rowSecurity = settings.getDataPipes().stream().flatMap(pipe -> pipe.getRowSecurity().stream()).toList();
            CopiedRowSecurity.describe(rowSecurity).forEach(log::warn);
            String unknownRowSecurity = CopiedRowSecurity.describeUnknown(rowSecurity);
            if (unknownRowSecurity != null) {
                log.warn(unknownRowSecurity);
            }
            Throwable error = runDataTransferJobs(runnableContext, task, locale, log, logStream, listener, settings);
            listener.taskFinished(task, null, error, settings);
        } catch (InvocationTargetException e) {
            DBWorkbench.getPlatformUI().showError(
                DTMessages.data_transfer_task_handler_unexpected_error_title,
                DTMessages.data_transfer_task_handler_unexpected_error_message,
                e.getCause()
            );
            throw new DBException("Error starting data transfer", e);
        } catch (InterruptedException | OperationCanceledException e) {
            listener.taskFinished(task, null, new DBInterruptedException("Data transfer was canceled", e), settings);
        } finally {
            restoreReferentialIntegrity(
                runnableContext,
                settings.getDataPipes().subList(0, indexOfLastPipeWithDisabledReferentialIntegrity + 1)
            );
        }
    }

    /**
     * Before the target is prepared, which creates, changes or empties it. One source that can't be read stops all of them.
     *
     * @throws DBException a source of the task is gone or can't be read
     */
    private static void checkSources(@NotNull DataTransferSettings settings) throws DBException {
        Throwable error = settings.getState().getSourceError();
        if (error != null) {
            // The result of a task keeps only the text of this error
            String message = GeneralUtils.getExceptionMessage(error);
            String cause = GeneralUtils.getExceptionMessage(CommonUtils.getRootCause(error));
            if (!message.contains(cause)) {
                message += ": " + cause;
            }
            throw new DBException(NLS.bind(DTMessages.data_transfer_task_handler_source_not_read, message), error);
        }
        for (DataTransferPipe pipe : settings.getDataPipes()) {
            IDataTransferProducer<?> producer = pipe.getProducer();
            if (producer != null && !producer.isConfigurationComplete()) {
                // The table is gone: it is looked up without an error
                throw new DBException(NLS.bind(DTMessages.data_transfer_task_handler_source_not_found, producer.getObjectName()));
            }
        }
    }

    /**
     * Only here: the wizard shows the mapping with the new columns, and the user confirms it.
     */
    private static void skipUnknownColumns(@NotNull DataTransferSettings settings, @NotNull Log log) {
        for (DatabaseMappingContainer mapping : getTargetMappings(settings)) {
            mapping.skipUnknownAttributes();
            if (!mapping.getColumnsNotMapped().isEmpty()) {
                // Before the run, so that the log of a failed one has it too
                log.warn(NLS.bind(DTMessages.database_transfer_consumer_columns_not_mapped,
                    String.join(", ", mapping.getColumnsNotMapped()))); //$NON-NLS-1$
            }
        }
    }

    /**
     * Before anything is written, for all tables: the target would get its defaults in place of the values.
     *
     * @throws DBException the source doesn't have a column that the saved mapping transfers
     */
    private static void checkSavedColumns(@NotNull DataTransferSettings settings) throws DBException {
        List<String> lines = new ArrayList<>();
        List<String> notMapped = new ArrayList<>();
        for (DatabaseMappingContainer mapping : getTargetMappings(settings)) {
            if (mapping.getMappingType() != DatabaseMappingType.skip && !mapping.getColumnsGone().isEmpty()) {
                lines.add(NLS.bind(DTMessages.data_transfer_task_handler_columns_gone,
                    CommonUtils.truncateString(mapping.getSource().getName(), MAX_SOURCE_NAME_LENGTH), String.join(", ", mapping.getColumnsGone()))); //$NON-NLS-1$
                notMapped.addAll(mapping.getColumnsNotMapped());
            }
        }
        if (!lines.isEmpty()) {
            if (!notMapped.isEmpty()) {
                // One of them can be the old column with a new name
                lines.add(NLS.bind(DTMessages.database_transfer_consumer_columns_not_mapped, String.join(", ", notMapped))); //$NON-NLS-1$
            }
            throw new DBException(String.join(" \n", lines)); //$NON-NLS-1$
        }
    }

    /**
     * @throws DBException the transfer writes to a connection outside the write hours of its type
     */
    private static void checkWriteHours(@NotNull DataTransferSettings settings) throws DBException {
        for (DataTransferPipe pipe : settings.getDataPipes()) {
            DBSObject target = null;
            if (pipe.getConsumer() instanceof DatabaseTransferConsumer consumer) {
                target = consumer.getTargetObject();
                // The container of a table that is not chosen or not created yet; it may be the connection itself, not connected
                if (target == null && settings.getNodeSettings(settings.getConsumer()) instanceof DatabaseConsumerSettings consumerSettings) {
                    target = consumerSettings.getContainer();
                }
            }
            DBPDataSourceContainer connection = target instanceof DBPDataSourceContainer container ? container
                : target == null || target.getDataSource() == null ? null : target.getDataSource().getContainer();
            String refusal = connection == null ? null : DBPWriteHours.getRefusal(connection);
            if (refusal != null) {
                throw new DBException(refusal);
            }
        }
    }

    private int initializePipes(
        @NotNull DBRRunnableContext runnableContext,
        @NotNull DataTransferSettings settings,
        @Nullable DBTTask task
    ) throws InvocationTargetException, InterruptedException, DBException {
        int[] indexOfLastPipeWithDisabledReferentialIntegrity = new int[]{-1};
        int[] startedPipes = {0};
        DBException[] dbException = {null};
        List<DataTransferPipe> dataPipes = settings.getDataPipes();

        runnableContext.run(true, false, monitor -> {
            monitor.beginTask("Initialize pipes", dataPipes.size());
            try {
                Object consumerRuntimeParameters = settings.getNodeSettings(settings.getConsumer()).prepareRuntimeParameters();
                if (consumerRuntimeParameters instanceof StreamConsumerSettings.ConsumerRuntimeParameters streamParameters) {
                    streamParameters.fallbackFolderAllowed = task == null || task.isTemporary();
                }
                for (int i = 0; i < dataPipes.size(); i++) {
                    DataTransferPipe pipe = dataPipes.get(i);
                    if (pipe.getProducer() instanceof StreamTransferProducer producer) {
                        // All files before the first target is prepared
                        pipe.initPipe(settings, i, dataPipes.size());
                        producer.checkTransfer(
                            monitor,
                            pipe.getConsumer(),
                            settings.getProcessor() == null ? null : settings.getProcessor().getInstance(),
                            (StreamProducerSettings) settings.getNodeSettings(producer));
                    } else if (pipe.getProducer() instanceof DatabaseTransferProducer producer) {
                        DatabaseProducerSettings producerSettings = (DatabaseProducerSettings) settings.getNodeSettings(producer);
                        producer.checkTransfer(monitor, producerSettings);
                        if (pipe.getConsumer() instanceof DatabaseTransferConsumer consumer) {
                            // Likewise before the first target is dropped
                            pipe.initPipe(settings, i, dataPipes.size());
                            consumer.checkSourceColumns(monitor, producerSettings, dataPipes.size() > 1);
                        }
                    }
                    if (pipe.getConsumer() instanceof DatabaseTransferConsumer consumer) {
                        consumer.checkMappedColumns(monitor);
                    }
                }
                if (settings.getNodeSettings(settings.getConsumer()) instanceof DatabaseConsumerSettings consumerSettings) {
                    for (DataTransferPipe pipe : dataPipes) {
                        DatabaseMappingContainer mapping = pipe.getProducer() != null
                            && pipe.getProducer().getDatabaseObject() instanceof DBSDataContainer source
                            ? consumerSettings.getDataMapping(source) : null;
                        pipe.setRowSecurity(mapping == null ? List.of() : CopiedRowSecurity.read(monitor, List.of(mapping)));
                    }
                }
                for (int i = 0; i < dataPipes.size(); i++) {
                    DataTransferPipe pipe = dataPipes.get(i);
                    pipe.initPipe(settings, i, dataPipes.size());
                    startedPipes[0]++;
                    IDataTransferConsumer<?, ?> consumer = pipe.getConsumer();
                    consumer.setRuntimeParameters(consumerRuntimeParameters);
                    try {
                        consumer.startTransfer(monitor);
                    } catch (DBException e) {
                        consumer.finishTransfer(monitor, e, task, true);
                        throw e;
                    }
                    if (enableReferentialIntegrity(consumer, monitor, false)) {
                        indexOfLastPipeWithDisabledReferentialIntegrity[0] = i;
                    }
                    monitor.worked(1);
                }
            } catch (DBException e) {
                dbException[0] = addCreatedTables(e, dataPipes.subList(0, startedPipes[0]));
            } finally {
                monitor.done();
            }
        });
        if (dbException[0] != null) {
            throw dbException[0];
        }

        return indexOfLastPipeWithDisabledReferentialIntegrity[0];
    }

    /**
     * All tables are created before the first row is loaded, so an error at one of them leaves those before it empty.
     */
    @NotNull
    private static DBException addCreatedTables(@NotNull DBException error, @NotNull List<DataTransferPipe> pipes) {
        String tables = pipes.stream()
            .map(DataTransferPipe::getConsumer)
            .filter(DatabaseTransferConsumer.class::isInstance)
            .map(consumer -> ((DatabaseTransferConsumer) consumer).getCreatedTableName())
            .filter(Objects::nonNull)
            .collect(Collectors.joining(", ")); //$NON-NLS-1$
        if (tables.isEmpty()) {
            return error;
        }
        String message = NLS.bind(DTMessages.data_transfer_task_handler_empty_tables_left, tables)
            + "\n\n" + error.getMessage(); //$NON-NLS-1$
        // The history of a saved task keeps only the text of this error, so the server's own message goes into it
        Throwable cause = error.getCause();
        if (cause != null && !CommonUtils.isEmpty(cause.getMessage())) {
            message += "\n\n" + cause.getMessage(); //$NON-NLS-1$
        }
        // A cancel is an error here: the tables it leaves would be hidden behind "canceled"
        return new DBException(message, cause);
    }

    @Nullable
    private Throwable runDataTransferJobs(
        @NotNull DBRRunnableContext runnableContext,
        DBTTask task,
        @NotNull Locale locale,
        @NotNull Log log,
        @Nullable PrintStream logStream,
        @NotNull DBTTaskExecutionListener listener,
        @NotNull DataTransferSettings settings
    ) {
        final List<DataTransferPipe> dataPipes = settings.getDataPipes();
        // The sources of a single file are written one after another
        final boolean singleFile = settings.getNodeSettings(settings.getConsumer()) instanceof StreamConsumerSettings streamSettings
            && streamSettings.isUseSingleFile();
        final int totalJobs = singleFile ? Math.min(dataPipes.size(), 1) : Math.min(dataPipes.size(), settings.getMaxJobCount());
        if (totalJobs == 0) {
            return null;
        }
        TaskExecutor taskExecutor = new TaskExecutor(
            settings, task, listener, log, logStream, dataPipes, totalJobs);
        try {
            runnableContext.run(true, true, taskExecutor);
        } catch (InvocationTargetException e) {
            Throwable error = taskExecutor.error;
            if (error == null) {
                error = e.getTargetException();
            } else {
                error.addSuppressed(e.getTargetException());
            }
            return error;
        } catch (InterruptedException | OperationCanceledException e) {
            log.debug("Data transfer was interrupted", e);
            taskExecutor.recordException(new DBInterruptedException("Data transfer was canceled", e));
        }
        return taskExecutor.error;
    }

    private void restoreReferentialIntegrity(@NotNull DBRRunnableContext runnableContext,
                                             @NotNull List<DataTransferPipe> pipes) throws DBException {
        DBException[] firstDBException = {null};
        try {
            runnableContext.run(true, false, monitor -> {
                try {
                    monitor.beginTask("Post transfer work", pipes.size());
                    for (DataTransferPipe pipe: pipes) {
                        try {
                            enableReferentialIntegrity(pipe.getConsumer(), monitor, true);
                        } catch (DBException e) {
                            log.debug("enabling referential integrity unexpectedly failed", e);
                            if (firstDBException[0] == null) {
                                firstDBException[0] = e;
                            }
                        }
                        monitor.worked(1);
                    }
                } finally {
                    monitor.done();
                }
            });
        } catch (InterruptedException | OperationCanceledException e) {
            //ignore
        } catch (InvocationTargetException e) {
            DBWorkbench.getPlatformUI().showError(
                DTMessages.data_transfer_task_handler_resoring_referential_integrity_unexpected_error_title,
                DTMessages.data_transfer_task_handler_resoring_referential_integrity_unexpected_error_message,
                e.getCause()
            );
        }
        if (firstDBException[0] != null) {
            throw new DBException("Unable to restore referential integrity properly", firstDBException[0]);
        }
    }

    private static boolean enableReferentialIntegrity(
        @NotNull IDataTransferConsumer<?, ?> consumer,
        @NotNull DBRProgressMonitor monitor,
        boolean enable
    ) throws DBException {
        if (!(consumer instanceof DatabaseTransferConsumer)) {
            return false;
        }
        DatabaseTransferConsumer databaseTransferConsumer = (DatabaseTransferConsumer) consumer;
        DatabaseConsumerSettings settings = databaseTransferConsumer.getSettings();
        if (settings.isDisableReferentialIntegrity() && databaseTransferConsumer.supportsChangingReferentialIntegrity(monitor)) {
            databaseTransferConsumer.enableReferentialIntegrity(monitor, enable);
            return true;
        }
        return false;
    }

    @Override
    public void collectTaskInfo(@NotNull DBTTask task, @NotNull TaskInformation information) {
        DataTransferSettings.collectTaskInfo(task, information);
    }

    private class TaskExecutor implements DBRRunnableWithProgress {
        private final DataTransferSettings settings;
        private final DBTTask task;
        private final DBTTaskExecutionListener listener;
        private final Log log;
        private final PrintStream logStream;
        private final List<DataTransferPipe> dataPipes;
        private final int totalJobs;
        private Throwable error;

        public TaskExecutor(
            DataTransferSettings settings,
            DBTTask task,
            DBTTaskExecutionListener listener,
            Log log,
            PrintStream logStream,
            List<DataTransferPipe> dataPipes,
            int totalJobs
        ) {
            this.totalJobs = totalJobs;
            this.settings = settings;
            this.task = task;
            this.listener = listener;
            this.log = log;
            this.logStream = logStream;
            this.dataPipes = dataPipes;
        }

        @Override
        public void run(DBRProgressMonitor monitor) {
            final JobGroup group;
            if (totalJobs > 1) {
                group = new JobGroup("Data transfer", totalJobs, totalJobs);
            } else {
                group = null;
            }
            settings.resetTaskRuns();

            final DataTransferJob[] jobs = new DataTransferJob[totalJobs];
            for (int i = 0; i < totalJobs; i++) {
                DataTransferJob job = new DataTransferJob(settings, task, log, logStream, totalJobs == 1 ? monitor : null, i);
                job.setJobGroup(group);
                if (group != null) {
                    job.joinCurrentJob();
                }
                job.schedule();
                jobs[i] = job;
            }

            monitor.beginTask("Performing data transfer in parallel", settings.getDataPipes().size());
            boolean canceled = false;
            boolean interrupted = false;
            try {
                if (group != null) {
                    try {
                        group.join(0, new ProxyProgressMonitor(monitor));
                    } catch (InterruptedException | OperationCanceledException e) {
                        monitor.getNestedMonitor().setCanceled(true);
                        group.cancel();
                        canceled = true;
                        interrupted = e instanceof InterruptedException;
                    }
                }

                if (!canceled) {
                    for (DataTransferJob job : jobs) {
                        if (group == null) {
                            try {
                                while (true) {
                                    // Try to join with monitor checks
                                    if (!job.join(1000, monitor.getNestedMonitor())) {
                                        if (monitor.isCanceled()) {
                                            canceled = true;
                                            break;
                                        }
                                        continue;
                                    }
                                    break;
                                }
                            } catch (InterruptedException | OperationCanceledException e) {
                                canceled = true;
                                interrupted = e instanceof InterruptedException;
                            }
                        }
                        if (canceled || monitor.isCanceled()) {
                            monitor.getNestedMonitor().setCanceled(true);
                            canceled = true;
                            break;
                        }
                    }
                }
                if (canceled || monitor.isCanceled()) {
                    for (DataTransferJob job : jobs) {
                        job.cancel();
                    }
                    // Wait without the canceled monitor before accessing any consumer state.
                    for (DataTransferJob job : jobs) {
                        while (true) {
                            try {
                                job.join();
                                break;
                            } catch (InterruptedException e) {
                                interrupted = true;
                            }
                        }
                    }
                    if (interrupted) {
                        Thread.currentThread().interrupt();
                    }
                }

                for (DataTransferJob job : jobs) {
                    IStatus result = job.getResult();
                    if (result == null) {
                        // jobs canceled before starting have no result
                        canceled = true;
                        continue;
                    }
                    if (result.matches(IStatus.CANCEL)) {
                        canceled = true;
                    }
                    if (result.getException() != null) {
                        recordException(result.getException());
                    }
                    totalStatistics.accumulate(job.getTotalStatistics());
                }
                if (canceled || monitor.isCanceled()) {
                    recordException(new DBInterruptedException("Data transfer was canceled"));
                    return;
                }

                losses = DTUtils.describeLosses(dataPipes);
                noRows = error == null && dataPipes.stream().allMatch(
                    pipe -> pipe.getProducer() != null && pipe.getProducer().getStatistics().getRowsFetched() == 0);

                monitor.done();
                monitor.beginTask("Finalizing data transfer", 1);

                // End of transfer - signal last pipe about it
                dataPipes.getLast().getConsumer().finishTransfer(monitor, error, task, true);
            } catch (DBException e) {
                recordException(e);
            } finally {
                if (error != null) {
                    // A cancel between two sources of a single file ends no consumer
                    for (DataTransferPipe pipe : dataPipes) {
                        if (pipe.getConsumer() instanceof StreamTransferConsumer consumer) {
                            consumer.discardOutput(error);
                        }
                    }
                }
                monitor.done();
            }

            if (settings.getNodeSettings(settings.getConsumer()) instanceof StreamConsumerSettings streamSettings) {
                processBatchEvents(monitor, streamSettings);
            }
        }

        private void processBatchEvents(@NotNull DBRProgressMonitor monitor, @NotNull StreamConsumerSettings streamSettings) {
            List<StreamTransferConsumer> consumers = dataPipes.stream()
                .map(DataTransferPipe::getConsumer)
                .filter(StreamTransferConsumer.class::isInstance)
                .map(StreamTransferConsumer.class::cast)
                .toList();
            if (consumers.isEmpty()) {
                return;
            }
            Throwable transferError = error;
            DataTransferRegistry registry = DataTransferRegistry.getInstance();
            for (Map.Entry<String, Map<String, Object>> entry : streamSettings.getEventProcessors().entrySet()) {
                DataTransferEventProcessorDescriptor descriptor = registry.getEventProcessorById(entry.getKey());
                if (descriptor == null) {
                    log.debug("Can't find event processor '" + entry.getKey() + "'");
                    continue;
                }
                try {
                    if (descriptor.create() instanceof IDataTransferBatchEventProcessor<?> processor) {
                        processStreamBatch(processor, monitor, consumers, transferError, entry.getValue());
                    }
                } catch (DBException e) {
                    DBWorkbench.getPlatformUI().showError(
                        "Transfer event processor",
                        "Error executing data transfer event processor '" + descriptor.getLabel() + "'",
                        e
                    );
                    log.error("Error executing event processor '" + descriptor.getLabel() + "'", e);
                    recordException(e);
                }
            }
        }

        @SuppressWarnings("unchecked")
        private void processStreamBatch(
            @NotNull IDataTransferBatchEventProcessor<?> processor,
            @NotNull DBRProgressMonitor monitor,
            @NotNull List<StreamTransferConsumer> consumers,
            @Nullable Throwable transferError,
            @NotNull Map<String, Object> processorSettings
        ) throws DBException {
            // These processors are selected from stream consumer settings.
            ((IDataTransferBatchEventProcessor<StreamTransferConsumer>) processor)
                .processBatch(monitor, consumers, transferError, task, processorSettings);
        }

        private void recordException(@NotNull Throwable e) {
            if (error == null) {
                error = e;
            } else {
                error.addSuppressed(e);
            }
        }
    }
}
