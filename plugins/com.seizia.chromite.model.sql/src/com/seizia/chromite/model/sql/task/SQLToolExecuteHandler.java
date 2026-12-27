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
package com.seizia.chromite.model.sql.task;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistActionComment;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.DBRRunnableContext;
import com.seizia.chromite.model.runtime.PrintStreamProgressMonitor;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.exec.SQLUncommittedChanges;
import com.seizia.chromite.model.struct.DBSInstance;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.task.*;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.utils.RuntimeUtils;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Runs a SQL tool task (truncate, trigger enable/disable, materialized view refresh, statistics, vacuum and the like):
 * the statements the tool generates for each of the task's objects.
 *
 * 설계:
 * <ul>
 *     <li>작업의 연결을 저장된 설정의 개체 ID에서 알려 준다({@link #collectTaskInfo}, 연결하지 않음). 작업 실행기가 데이터베이스를 바꾸는
 *     형식({@code requiresMutability})의 작업을 읽기 전용 연결에서 문장을 보내기 전에 거절한다({@code ReadOnlyConnectionGuard.checkTask}).</li>
 *     <li>도구 문장은 대상 인스턴스마다 이 실행만의 격리된 실행 문맥에서 자동 커밋으로 실행하고 끝나면 닫는다. 전에는 연결의 주 문맥
 *     ({@code DBUtils.openUtilSession})에서 실행해, 주 세션을 함께 쓰는 쿼리 창(쿼리 창마다 별도 연결 안 함, 단일 연결)의 열린 트랜잭션에
 *     섞였다: VACUUM이 자동 커밋으로 바꾸며 그 트랜잭션을 커밋했고, MySQL·Oracle의 DDL(TRUNCATE 등)은 암시적으로 커밋했고, SQL Server·
 *     PostgreSQL의 DDL은 그 트랜잭션에 들어가 사용자가 롤백하면 성공한 작업이 되돌려졌다. 사용자의 트랜잭션을 묻지 않고 끝내지 않는다는
 *     규칙(트랜잭션 안전)에 따라 묻는 대신 닿지 않게 했다: 작업은 예약 실행처럼 화면 없이도 돌고, 유지 관리 대화상자({@code MaintenanceRunner})와
 *     Object Explorer 유지 관리 명령({@code ObjectMaintenanceActions})도 같은 이유로 격리된 문맥에서 실행한다.</li>
 *     <li>새로 연 문맥이 수동 커밋이면 자동 커밋으로 바꾼다. 방금 연 연결이라 열린 트랜잭션이 없다. 문장마다 결과(성공·오류)를 기록하고 다음
 *     문장을 계속하므로, 기록된 성공이 뒤에서 되돌려지지 않게 문장마다 커밋한다. VACUUM은 트랜잭션 블록 안에서 실행할 수 없다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-02 Chromite: 작업의 연결을 알려 줌({@link DBTTaskInfoCollector}). 읽기 전용 연결에서 저장된 SQL 도구 작업이 실행되던 것을 막음
 *   (앱 변경 233, docs/chromite/swing-sql-exec-safety.md "저장된 SQL 도구 작업의 읽기 전용 연결")
 * - 2026-12-02 Chromite: 도구 문장을 이 실행만의 격리된 자동 커밋 문맥에서 실행({@code isRunInAutoCommit} 삭제). 주 세션의 열린 트랜잭션을
 *   커밋하거나 그 안에 섞이던 것을 막음(앱 변경 235, docs/chromite/swing-sql-exec-safety.md "SQL 도구 작업의 실행 문맥")
 * - 2026-12-27 Chromite: 취소한 뒤의 개체를 처리했다고("Process [...]") 실행 기록에 적지 않음(작업 838,
 *   docs/chromite/swing-sql-exec-safety.md "SQL 도구 작업의 취소")
 * - 2026-12-27 Chromite: 취소로 멈춘 실행은 오류로 끝나고, 취소가 그 전의 오류를 덮지 않음 (작업 852,
 *   docs/chromite/swing-database-tasks.md "실행을 취소했을 때의 결과")
 * - 2026-12-27 Chromite: 멈춘 문장이 적용되었을 수 있으면 실행 기록이 말함 (작업 907, docs/chromite/transactions.md "드라이버가 만든 취소")
 */
public abstract class SQLToolExecuteHandler<OBJECT_TYPE extends DBSObject, SETTINGS extends SQLToolExecuteSettings<OBJECT_TYPE>>
    implements DBTTaskHandler, DBTTaskImportTransformer, DBTTaskInfoCollector {

    private final DBCStatistics statistics = new DBCStatistics();

    @Override
    public boolean transformTaskState(@NotNull Map<String, Object> state, @NotNull Map<String, String> projectNames) {
        boolean changed = false;
        for (Object object : JSONUtils.getObjectList(state, "objects")) {
            changed |= DBTTaskImportTransformer.remapProjectReference(object, projectNames);
        }
        return changed;
    }

    /**
     * The connections of the task's objects, from the saved object IDs (the connection's ID is the first part, as
     * {@link SQLToolExecuteSettings#saveConfiguration} writes it), without connecting: the task runner refuses a task that
     * changes the database on a read-only connection with it.
     */
    @Override
    public void collectTaskInfo(@NotNull DBTTask task, @NotNull TaskInformation information) {
        for (Map<String, Object> objectConfig : JSONUtils.getObjectList(task.getProperties(), "objects")) { //$NON-NLS-1$
            String objectId = CommonUtils.toString(objectConfig.get("objectId")); //$NON-NLS-1$
            if (!objectId.isEmpty()) {
                information.addDataSource(task.getProject().getDataSourceRegistry().getDataSource(objectId.split("/")[0])); //$NON-NLS-1$
            }
        }
    }

    @Override
    @NotNull
    public final DBTTaskRunStatus executeTask(
        @NotNull DBRRunnableContext runnableContext,
        @NotNull DBTTask task,
        @NotNull Locale locale,
        @NotNull Log log,
        @NotNull PrintStream logStream,
        @NotNull DBTTaskExecutionListener listener) throws DBException
    {
        SETTINGS settings = createToolSettings();
        settings.loadConfiguration(runnableContext, task.getProperties(), task.getProject());
        executeWithSettings(runnableContext, task, locale, log, logStream, listener, settings);
        return DBTTaskRunStatus.makeStatisticsStatus(statistics);
    }

    private void executeWithSettings(@NotNull DBRRunnableContext runnableContext, DBTTask task, @NotNull Locale locale, @NotNull Log log, PrintStream logStream, @NotNull DBTTaskExecutionListener listener, SETTINGS settings) throws DBException {
        Throwable error = null;
        try {
            runnableContext.run(true, true, monitor -> {
                try {
                    executeTool(new PrintStreamProgressMonitor(monitor, logStream), task, settings, log, logStream, listener);
                } catch (Exception e) {
                    throw new InvocationTargetException(e);
                }
            });
        } catch (InvocationTargetException e) {
            error = e.getTargetException();
        } catch (InterruptedException e) {
            log.debug("SQL tools canceled");
        }
        if (error != null) {
            log.error(error);
        }
    }

    private void executeTool(DBRProgressMonitor monitor, DBTTask task, SETTINGS settings, Log log, PrintStream outLog, DBTTaskExecutionListener listener) throws DBException, IOException {
        List<OBJECT_TYPE> objectList = settings.getObjectList();
        Exception lastError = null;
        // Work was left undone because of the cancel
        boolean stopped = false;
        // The tool's own connection per database instance of the objects, closed at the end
        Map<DBSInstance, DBCExecutionContext> contexts = new LinkedHashMap<>();

        listener.taskStarted(task);
        try {
            monitor.beginTask("Execute tool '" + task.getType().getName() + "'", objectList.size());
            List<Throwable> warnings = settings.getWarnings();
            if (!warnings.isEmpty()) {
                Throwable throwable = warnings.get(0);
                throw new DBCException("Tool execution error: " + throwable.getMessage(), throwable);
            }
            for (OBJECT_TYPE object : objectList) {
                if (monitor.isCanceled()) {
                    // The log names only the objects whose statements were sent
                    stopped = true;
                    break;
                }
                monitor.subTask("Process [" + DBUtils.getObjectFullName(object, DBPEvaluationContext.UI) + "]");
                DBCExecutionContext context = openToolContext(monitor, contexts, object);
                try (DBCSession session = context.openSession(monitor, DBCExecutionPurpose.UTIL, "Execute " + task.getType().getName())) {
                    List<DBEPersistAction> queries = new ArrayList<>();
                    generateObjectQueries(session, settings, queries, object);

                    for (DBEPersistAction action : queries) {
                        if (monitor.isCanceled()) {
                            stopped = true;
                            break;
                        }
                        if (!CommonUtils.isEmpty(action.getTitle())) {
                            monitor.subTask(action.getTitle());
                        }
                        try {
                            if (action instanceof SQLDatabasePersistActionComment) {
                                continue;
                            }
                            String script = action.getScript();
                            if (!CommonUtils.isEmpty(script)) {
                                try (final DBCStatement statement = session.prepareStatement(
                                    DBCStatementType.SCRIPT,
                                    script,
                                    false,
                                    false,
                                    false
                                )) {
                                    long startTime = System.currentTimeMillis();
                                    statement.executeStatement();
                                    long execTime = System.currentTimeMillis() - startTime;
                                    if (listener instanceof SQLToolRunListener) {
                                        if (action.getType() != DBEPersistAction.ActionType.INITIALIZER && action.getType() != DBEPersistAction.ActionType.FINALIZER) {
                                            SQLToolStatisticsSimple statisticsSimple = new SQLToolStatisticsSimple(object, false);
                                            if (SQLToolExecuteHandler.this instanceof SQLToolRunStatisticsGenerator) {
                                                List<? extends SQLToolStatistics> executeStatistics =
                                                        ((SQLToolRunStatisticsGenerator) SQLToolExecuteHandler.this).getExecuteStatistics(
                                                                object,
                                                                settings,
                                                                action,
                                                                session,
                                                                statement);
                                                monitor.subTask("\tFinished in " + RuntimeUtils.formatExecutionTime(execTime));
                                                if (!CommonUtils.isEmpty(executeStatistics)) {
                                                    for (SQLToolStatistics stat : executeStatistics) {
                                                        stat.setExecutionTime(execTime);
                                                    }
                                                    ((SQLToolRunListener) listener).handleActionStatistics(object, action, session, executeStatistics);
                                                } else {
                                                    ((SQLToolRunListener) listener).handleActionStatistics(object, action, session, Collections.singletonList(statisticsSimple));
                                                }
                                            } else {
                                                ((SQLToolRunListener) listener).handleActionStatistics(object, action, session, Collections.singletonList(statisticsSimple));
                                            }
                                        }
                                    }

                                    statistics.addStatementsCount();
                                    statistics.addExecuteTime(execTime);
                                    try {
                                        long updateCount = statement.getUpdateRowCount();
                                        if (updateCount >= 0) {
                                            statistics.addRowsUpdated(updateCount);
                                        }
                                    } catch (DBCException e) {
                                        // In some cases we can't read update count
                                        // This is bad but we can live with it
                                        // Just print a warning
                                        log.warn("Can't obtain update count", e);
                                    }
                                }
                            }
                        } catch (Exception e) {
                            lastError = chooseError(monitor, lastError, e);
                            log.debug("Error executing query", e);
                            outLog.println("Error executing query\n" + e.getMessage());
                            if (SQLUncommittedChanges.mayHaveBeenDone(context, new SQLQuery(session.getDataSource(), action.getScript()), e)) {
                                outLog.println("The statement may have been done: check the data");
                            }
                            if(listener instanceof SQLToolRunListener) {
                                SQLToolStatisticsSimple errorStat = new SQLToolStatisticsSimple(object, true);
                                errorStat.setStatusMessage(e.getMessage());
                                ((SQLToolRunListener) listener).handleActionStatistics(object, action, session, Collections.singletonList(errorStat));
                            }
                        } finally {
                            monitor.worked(1);
                        }
                    }
                }
                monitor.worked(1);
            }
        } catch (Exception e) {
            lastError = chooseError(monitor, lastError, e);
            log.debug(e);
            outLog.println("Process error\n" + e.getMessage());
        } finally {
            closeToolContexts(contexts, log);
            monitor.done();
        }
        if (stopped && lastError == null) {
            lastError = new DBInterruptedException("Canceled");
        }
        listener.taskFinished(task, null, lastError, settings);

        outLog.println("Tool execution finished");
        outLog.flush();
    }

    /**
     * The error the run ends with: the last one, but the cancel does not hide the error of a statement before it.
     */
    @NotNull
    private static Exception chooseError(@NotNull DBRProgressMonitor monitor, @Nullable Exception previous, @NotNull Exception error) {
        return previous != null && DBExecUtils.isCanceledByUser(monitor, null, error) ? previous : error;
    }

    /**
     * The tool's own execution context of the object's database instance: an isolated context opened for this run in
     * auto-commit mode, never the connection's main context, which query windows may share with an open transaction.
     */
    @NotNull
    private static DBCExecutionContext openToolContext(
        @NotNull DBRProgressMonitor monitor,
        @NotNull Map<DBSInstance, DBCExecutionContext> contexts,
        @NotNull DBSObject object
    ) throws DBException {
        DBSInstance instance = DBUtils.getObjectOwnerInstance(object);
        if (instance == null) {
            throw new DBCException("Not connected to " + object.getDataSource().getContainer().getName()); //$NON-NLS-1$
        }
        DBCExecutionContext context = contexts.get(instance);
        if (context == null) {
            context = instance.openIsolatedContext(monitor, "SQL tool", null); //$NON-NLS-1$
            contexts.put(instance, context);
            DBCTransactionManager txnManager = DBUtils.getTransactionManager(context);
            if (txnManager != null && !txnManager.isAutoCommit()) {
                // A new connection: no transaction is open yet
                txnManager.setAutoCommit(monitor, true);
            }
        }
        return context;
    }

    private static void closeToolContexts(@NotNull Map<DBSInstance, DBCExecutionContext> contexts, @NotNull Log log) {
        for (DBCExecutionContext context : contexts.values()) {
            try {
                context.close();
            } catch (Throwable e) {
                log.debug("Error closing the SQL tool connection", e); //$NON-NLS-1$
            }
        }
    }

    public String generateScript(DBRProgressMonitor monitor, SETTINGS settings) throws DBException {
        List<DBEPersistAction> queries = new ArrayList<>();

        List<OBJECT_TYPE> objectList = settings.getObjectList();
        for (OBJECT_TYPE object : objectList) {
            try (DBCSession session = DBUtils.openUtilSession(monitor, object, "Generate tool queries")) {
                generateObjectQueries(session, settings, queries, object);
            }
        }

        String script = queries.stream().map(DBEPersistAction::getScript).collect(Collectors.joining(";\n"));
        script = script.trim();
        if (!script.isEmpty()) {
            // Add trailing delimiter (join doesn't do it)
            script += ";\n";
        }
        return script;
    }

    @NotNull
    public abstract SETTINGS createToolSettings();

    public abstract void generateObjectQueries(DBCSession session, SETTINGS settings, List<DBEPersistAction> queries, OBJECT_TYPE object) throws DBCException;

    public boolean isRunInSeparateTransaction() {
        return false;
    }

    public boolean isNeedConfirmation() {
        return false;
    }

    public boolean isOpenTargetObjectsOnFinish() {
        return false;
    }

    public boolean needsRefreshOnFinish() {
        return false;
    }

}
