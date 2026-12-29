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
package com.seizia.chromite.tools.sql.task;

import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBDatabaseException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.connection.DBPWriteHours;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionContextDefaults;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCServerTransaction;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatistics;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.exec.DBCUnansweredCommitException;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.fs.DBFUtils;
import com.seizia.chromite.model.navigator.DBNModel;
import com.seizia.chromite.model.navigator.DBNNode;
import com.seizia.chromite.model.navigator.DBNProject;
import com.seizia.chromite.model.navigator.DBNStreamData;
import com.seizia.chromite.model.qm.QMTransactionState;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.rm.RMControllerProvider;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.DBRRunnableContext;
import com.seizia.chromite.model.runtime.PrintStreamProgressMonitor;
import com.seizia.chromite.model.sql.SQLFileText;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLScriptCommitType;
import com.seizia.chromite.model.sql.SQLScriptContext;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.sql.SQLScriptErrorHandling;
import com.seizia.chromite.model.sql.exec.SQLIncludedScriptException;
import com.seizia.chromite.model.sql.exec.SQLScriptBatches;
import com.seizia.chromite.model.sql.exec.SQLScriptProcessor;
import com.seizia.chromite.model.sql.exec.SQLSessionStatementCheck;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.model.struct.rdb.DBSSchema;
import com.seizia.chromite.model.task.*;
import com.seizia.chromite.registry.ApplicationPolicyProvider;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.jobs.IdleTransactionMonitor;
import com.seizia.chromite.tools.sql.SQLScriptExecuteSettings;
import com.seizia.chromite.tools.sql.SessionPlace;
import com.seizia.chromite.tools.transfer.DTUtils;
import com.seizia.chromite.tools.transfer.internal.DTMessages;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.IOUtils;

import java.io.*;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.CharacterCodingException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * SQLScriptExecuteHandler
 *
 * 설계 (Chromite, 사용자 규칙 "트랜잭션 안전"): 스크립트는 연결마다 작업 자신의 세션에서 돌고, Chromite는 그 세션의 트랜잭션을 묻지 않고
 * 끝내지 않는다.
 * <ul>
 *     <li>세션({@link #openSession}): SWT는 연결의 주 세션에서 돌려, 주 세션이 옮겨져 있으면 같은 작업이 다른 DB의 같은 이름 테이블을 바꿨다. 이제
 *     연결마다 새 세션을 열어 작업에 적은 DB(없으면 연결의 기본 DB)에 있는지 확인한다. 모든 연결의 세션을 첫 문장 전에 준비하므로, 한 연결에서 거절되면
 *     다른 연결에도 아무것도 보내지 않는다. 한 작업의 스크립트들은 연결의 그 세션 하나를 이어 쓴다({@code USE}와 임시 테이블이 다음 스크립트에 남음).</li>
 *     <li>끝나면 세션을 닫는다. 트랜잭션을 열어 두기로 했으면(예약 실행은 늘) 닫지 않는다: 닫으면 롤백된다. 그 세션은 {@link #KEPT_SESSIONS}가 기억하고,
 *     같은 작업의 다음 실행이 먼저 그 트랜잭션을 묻는다({@link #endKeptSessions}). 새 세션이 그 잠금을 기다리며 멈추지 않게 하기 위해서다.</li>
 *     <li>세션이 하나뿐인 연결({@link #isSingleSession})은 주 세션에서 돈다. 그 세션이 작업의 DB에 있을 때만 돌고, 아니면 옮기지 않고 거절한다.
 *     스크립트의 {@code USE}가 옮긴 세션은 끝날 때 있던 곳으로 되돌린다. 작업에도 연결에도 DB가 없는데 세션이 어느 DB에 있으면 그곳은 사용자나 앞의 작업이
 *     고른 곳이므로 거절한다({@link #checkSingleSession}). 첫 스크립트의 첫 문장이 {@code USE}면 그 DB가 작업에 적힌 것이라 실행한다({@link #startsWithUse}).</li>
 *     <li>SWT는 "자동 커밋"을 끄면 커밋 방식 {@code AT_END}로 스크립트 끝에 커밋하고 오류면 롤백했으며, 자동 커밋 연결에서는
 *     세션을 수동 커밋으로 바꿨다가 되돌려(JDBC가 그때 커밋) 결국 묻지 않고 커밋했다. 이제 세션의 커밋 방식은 바꾸지 않는다:
 *     자동 커밋 세션은 {@code AUTOCOMMIT}, 수동 커밋 세션은 {@code NO_COMMIT}로 돌린다. 작업의 "자동 커밋"을 켜면 사용자가 고른
 *     대로 문장마다 커밋한다(세션을 자동 커밋으로 바꿨다 되돌림, 앞 스크립트가 남긴 열린 트랜잭션이 없을 때만).</li>
 *     <li>오류에서 멈춤은 {@code STOP_COMMIT}이다. {@code NO_COMMIT}과 함께면 멈추기만 하고 커밋·롤백하지 않는다({@code STOP_ROLLBACK}은 롤백함).</li>
 *     <li>주 세션에서 도는 작업은 실행하기 전에 그 세션에 열린 트랜잭션이 있으면 커밋 / 롤백 / 취소를 묻는다(취소가 기본, 취소하면 실행하지 않음).
 *     스크립트가 남의 트랜잭션에 섞이지 않게 하기 위해서다.</li>
 *     <li>끝나면(오류로 멈춰도) 실행한 세션에 열린 트랜잭션이 있으면 커밋 / 롤백 / 열어 두기를 묻는다(열어 두기가 기본).
 *     열어 둔 트랜잭션은 열린 트랜잭션 목록, 유휴 트랜잭션 알림, 연결을 끊을 때의 질문이 보인다.</li>
 *     <li>열린 트랜잭션은 데이터 가져오기와 같은 규칙으로 찾는다({@link #hasOpenTransaction}): 수동 커밋의 쿼리 관리자 기록과, 상태 줄이 보이는
 *     DB의 답({@link QMUtils#getTransactionState}). 그래야 자동 커밋 세션에서 스크립트가 {@code BEGIN TRAN}으로 열고 끝내지 않은 트랜잭션도 묻는다.
 *     끝내기는 다른 질문과 같은 공용 경로({@link IdleTransactionMonitor#commitOrRollback})다: 자동 커밋에서 드라이버가 {@code commit()}을 거절한다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-08 트랜잭션 안전: 커밋 방식을 바꾸거나 묻지 않고 커밋·롤백하지 않음, 실행 전·후 열린 트랜잭션 질문
 *   (docs/chromite/swing-database-tasks.md "SQL 스크립트 작업")
 * - 2026-11-12 자동 커밋 세션의 명시적 트랜잭션도 실행 전·후에 물음. 수동 커밋 모드의 기록({@code isTransactionActive})만 보아
 *   {@code BEGIN TRAN}을 끝내지 않은 스크립트가 아무 질문 없이 트랜잭션을 열어 두었다(앱 변경 #106, 같은 문서)
 * - 2026-12-06 오류 무시로 실패한 문장이 있으면 실행 결과 글에 그 수를 더함(실행은 성공 그대로, 작업 실행에 성공·실패 사이 상태가 없음).
 *   절대 경로 스크립트 파일은 탐색기에서 찾지 않음: 찾기가 늘 실패하며 "Node … not found" 줄을 작업 로그에 남겼다. 앱 변경 267
 *   (docs/chromite/swing-database-tasks.md "SQL 스크립트 작업")
 * - 2026-12-06 끝내기 질문에서 커밋을 고르면 커밋 직전에 DB에 트랜잭션을 물어 로그에 실제 결과를 씀: 서버가 오류로 중단한 트랜잭션은
 *   "Not committed: the server rolled back …", 서버에 변경을 쥔 트랜잭션이 없으면 "Nothing to commit …". 전에는 PostgreSQL이 COMMIT을
 *   롤백으로 끝내도 "Committed"라고 썼다(드라이버가 오류 없이 돌아옴). 보내는 것은 그대로 사용자가 고른 커밋이다. 앱 변경 282
 *   (docs/chromite/transactions.md "실행 중인 작업의 트랜잭션 상태")
 * - 2026-12-11 무시한 오류 수를 실행 결과 글의 맨 앞에 둠: Database Tasks의 마지막 결과 칸이 결과 글을 한 줄로 보이고 기본 너비에서
 *   끝을 잘라, 오류를 건너뛴 실행이 깨끗한 성공처럼 보였다. 앱 변경 318 (docs/chromite/swing-database-tasks.md "건너뛴 오류")
 * - 2026-12-26 연결의 결과를 봄: 연결하지 못했으면 아직 여는 중인 데이터 원본으로 넘어가지 않고 그 오류로 끝냄(결함 726,
 *   docs/chromite/connection-lifecycle.md "함께 온 연결 요청")
 * - 2026-12-26 연결 유형의 쓰기 허용 시간 밖에 시작한 작업은 쓰는 문장을 거절({@link SQLScriptProcessor#setWriteHoursRefusal}). 시간은 작업이
 *   시작할 때 연결마다 한 번 봐서, 시간 안에 시작한 작업은 스크립트나 연결 사이에서 잘리지 않음 (작업 722,
 *   docs/chromite/production-protection.md "쓰기 허용 시간")
 * - 2026-12-26 실패한 실행의 기록에 까닭(서버 글과 번호·상태)과 스크립트 파일을 남김({@link #describeFailure}). 전에는 쓰기 허용 시간의 거절만 까닭이
 *   남고, 나머지는 "Error executing script '파일'"뿐이었다 (작업 737, docs/chromite/swing-database-tasks.md "실패의 까닭")
 * - 2026-12-26 연결의 주 세션 대신 작업 자신의 세션에서, 작업에 적은 DB·스키마(없으면 연결의 기본 DB)에서 시작 (작업 742, 같은 문서 "스크립트가 도는
 *   세션과 DB")
 * - 2026-12-27 열린 트랜잭션 질문에서 취소하면 오류({@link DBInterruptedException})로 끝남. 작업 실행기는 오류 없이 끝난 실행을 다 한 것으로 본다
 *   (작업 852, 같은 문서 "실행을 취소했을 때의 결과")
 * - 2026-12-27 끝내기 질문에서 고른 커밋이나 롤백이 실패하면 실행도 실패({@link #askEndTransaction}). 전에는 오류 창만 뜨고 변경이 저장되지 않은
 *   실행이 성공으로 기록됐다. 창은 트랜잭션이 끝났어도 열려 있다고 했다 (작업 883, 같은 문서 "끝내기 질문의 커밋이 실패했을 때")
 * - 2026-12-27 스크립트 문맥에 스크립트 파일을 넣어({@link ScriptFile}) {@code @include}의 상대 경로가 쿼리 창처럼 그 파일의 폴더에서 시작. 전에는
 *   저장한 스크립트인데도 "needs a saved script"로 실패했다 (작업 923, docs/chromite/swing-query-commands.md "@include")
 * - 2026-12-27 포함한 파일에서 실패하면 그 파일과 줄도 실패 글에 씀 (작업 928, docs/chromite/swing-query-commands.md "@include")
 * - 2026-12-28 SQL Server·Sybase에서 프로시저·함수·트리거의 정의부터 {@code GO} 배치 끝까지 통째로 보내고 {@code GO n}은 n번 되풀이함
 *   ({@link SQLScriptBatches#extractTaskQueries}). 전에는 {@code ;}마다 보내서, {@code BEGIN} 없는 프로시저가 첫 {@code ;}까지만 저장되고 본문의
 *   나머지가 스크립트의 문장으로 실행됐는데도 작업은 성공이었다 (작업 963, docs/chromite/swing-database-tasks.md "SQL Server 스크립트의 배치")
 * - 2026-12-28 글이 있는데 문장을 찾지 못한 스크립트는 실패({@link SQLScriptBatches#checkStatementsFound}). 전에는 아무것도 실행하지 않고 성공이었다
 *   (작업 978, 같은 문서 "문장을 찾지 못한 스크립트")
 * - 2026-12-28 앞 스크립트가 {@code SET autocommit}으로 수동 커밋을 켜고 트랜잭션을 남겼으면, 작업의 "자동 커밋"이 다음 스크립트 앞에서 그것을
 *   묻지 않고 커밋하지 않음. 다음 스크립트는 그 트랜잭션에 들어가고 끝에서 함께 묻는다 (작업 988, docs/chromite/transactions.md "입력한 SET autocommit")
 * - 2026-12-29 단일 연결의 세션이 어디 있는지 서버가 답하지 않으면 그 까닭으로, 어느 DB에도 있지 않으면 그렇다고 거절함 (작업 1219,
 *   docs/chromite/swing-database-tasks.md "스크립트가 도는 세션과 DB")
 * - 2026-12-29 단일 연결에서 작업에도 연결에도 DB(또는 스키마)가 없으면 세션이 있던 곳에서 돌던 것을 거절함. 사용자의 {@code USE}나 앞에 돈 작업이 옮긴 DB에
 *   아무 말 없이 썼다 (작업 1237, 같은 문서 같은 절)
 * - 2026-12-29 스크립트 파일을 쿼리 창과 같은 규칙으로 읽음({@link SQLFileText}). 창에서 열리는 CP949·UTF-16 파일을 거절하고, BOM이 있는 UTF-8 파일은 첫 문장이
 *   구문 오류였다 (작업 1079, docs/chromite/script-file-charset.md)
 */
public class SQLScriptExecuteHandler implements DBTTaskHandler, DBTTaskImportTransformer {

    /**
     * The sessions left open with a transaction the user chose to keep, or a scheduled run could not ask about, and the ID
     * of their task.
     */
    private static final Map<DBCExecutionContext, String> KEPT_SESSIONS = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * The session the scripts of a run use on one connection.
     *
     * @param before where the connection's only session was before the run; null for a session of the task's own
     */
    private record ScriptSession(@NotNull DBCExecutionContext context, @Nullable SessionPlace before) {
    }

    private final DBCStatistics totalStatistics = new DBCStatistics();
    // Statements of all scripts that failed while errors were ignored
    private int failedStatements;

    @Override
    public boolean transformTaskState(@NotNull Map<String, Object> state, @NotNull Map<String, String> projectNames) {
        boolean changed = DBTTaskImportTransformer.remapProjectReference(state, projectNames);
        for (Object dataSource : JSONUtils.getObjectList(state, "dataSources")) {
            changed |= DBTTaskImportTransformer.remapProjectReference(dataSource, projectNames);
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
        if (ApplicationPolicyProvider.getInstance().isPolicyEnabled(ApplicationPolicyProvider.POLICY_SQL_EXECUTION)) {
            throw new DBException("Error: SQL script execution is restricted by policy"); //$NON-NLS-1$
        }
        SQLScriptExecuteSettings settings = new SQLScriptExecuteSettings();
        settings.loadConfiguration(task);
        executeWithSettings(runnableContext, task, locale, log, logStream, listener, settings);
        DBTTaskRunStatus status = DBTTaskRunStatus.makeStatisticsStatus(totalStatistics);
        if (failedStatements > 0) {
            // The run succeeds as "ignore errors" asks (a run has no state between success and failure): the result says how many failed.
            // The count goes first: the Database Tasks table shows the text in one line and cuts its end at the column's default width
            String failed = NLS.bind(DTMessages.sql_script_task_errors_ignored, failedStatements);
            status.setResultMessage(status.getResultMessage() == null ? failed : failed + ", " + status.getResultMessage()); //$NON-NLS-1$
        }
        return status;
    }

    private void executeWithSettings(
        @NotNull DBRRunnableContext runnableContext,
        @NotNull DBTTask task,
        @NotNull Locale locale,
        @NotNull Log log,
        @NotNull PrintStream logStream,
        @NotNull DBTTaskExecutionListener listener,
        @NotNull SQLScriptExecuteSettings settings
    ) throws DBException {
        log.debug("SQL Scripts Execute");

        // Start consumers
        listener.taskStarted(task);
        Throwable error = null;
        try {
            runnableContext.run(true, true, monitor -> {
                try {
                    runScripts(new PrintStreamProgressMonitor(monitor, logStream), task, settings, log, logStream);
                } catch (Exception e) {
                    throw new InvocationTargetException(e);
                }
            });
        } catch (InvocationTargetException e) {
            error = e.getTargetException();
        } catch (InterruptedException e) {
            log.debug("Task canceled");
        }
        if (error != null) {
            log.error(error);
        }
        listener.taskFinished(task, null, error, settings);

        log.debug("SQL script execute completed");
    }

    private void runScripts(DBRProgressMonitor monitor, DBTTask task, SQLScriptExecuteSettings settings, Log log, PrintStream logStream) throws DBException {
        List<DBPDataSourceContainer> dataSources = settings.getDataSources();
        // Judged once for the whole task (see the class comment); no entry for a connection that may write
        Map<DBPDataSourceContainer, String> writeHoursRefusals = new HashMap<>();
        for (DBPDataSourceContainer dataSource : dataSources) {
            String refusal = DBPWriteHours.getRefusal(dataSource);
            if (refusal != null) {
                writeHoursRefusals.put(dataSource, refusal);
            }
        }
        // Their open transactions are asked about at the end, also after an error
        Map<DBPDataSourceContainer, ScriptSession> sessions = new LinkedHashMap<>();
        DBException scriptError = null;
        try {
            for (DBPDataSourceContainer dataSource : dataSources) {
                if (sessions.containsKey(dataSource)) {
                    continue;
                }
                ScriptSession session;
                try {
                    session = openSession(monitor, task, settings, dataSource, logStream);
                } catch (Throwable e) {
                    throw new DBException(describeReason(e), e);
                }
                if (session == null) {
                    // Not run: TaskRunJob records a canceled run
                    monitor.getNestedMonitor().setCanceled(true);
                    throw new DBInterruptedException("The question about an open transaction was canceled");
                }
                sessions.put(dataSource, session);
            }
            runScripts(monitor, task, settings, log, logStream, dataSources, writeHoursRefusals, sessions);
        } catch (DBException e) {
            scriptError = e;
            throw e;
        } finally {
            RuntimeException refused = null;
            DBException endError = null;
            for (ScriptSession session : sessions.values()) {
                try {
                    endSession(monitor, task, session, logStream);
                } catch (DBException e) {
                    endError = endError == null ? e : joinErrors(endError, e);
                } catch (RuntimeException e) {
                    // The question of a scheduled run (DBRQuestionRefusedException): the other sessions have to be ended too
                    refused = refused == null ? e : refused;
                }
            }
            if (refused != null) {
                throw refused;
            }
            if (endError != null) {
                // First, also after a cancel: it says what became of the changes
                throw scriptError == null ? endError : joinErrors(endError, scriptError);
            }
        }
    }

    /**
     * One error for the record of the run, which keeps a single message. The second error is suppressed, not a cause: a
     * canceled script must not make the failed commit read as canceled.
     */
    @NotNull
    private static DBException joinErrors(@NotNull DBException first, @NotNull DBException second) {
        DBException joined = new DBException(first.getMessage() + "\n" + second.getMessage(), first.getCause());
        joined.addSuppressed(second);
        return joined;
    }

    /**
     * Whether the scripts of a task run in the connection's main session because it has no other: "single connection"
     * connections and embedded databases, as for the query windows.
     */
    public static boolean isSingleSession(@NotNull DBPDataSourceContainer container) {
        return container.isForceUseSingleConnection() || container.getDriver().isEmbedded();
    }

    /**
     * Whether a transaction is open that a run of the task has to end first: in the connection's only session, or in a
     * session an earlier run of the task left open.
     */
    public static boolean hasOpenTransaction(@NotNull DBTTask task, @NotNull DBPDataSourceContainer container) {
        DBPDataSource dataSource = container.getDataSource();
        if (dataSource == null || !container.isConnected()) {
            return false;
        }
        if (isSingleSession(container)) {
            DBCExecutionContext context = DBUtils.getDefaultContext(dataSource, false);
            return context != null && hasOpenTransaction(context);
        }
        return getKeptSessions(task, dataSource).stream().anyMatch(SQLScriptExecuteHandler::hasOpenTransaction);
    }

    @NotNull
    private static List<DBCExecutionContext> getKeptSessions(@NotNull DBTTask task, @NotNull DBPDataSource dataSource) {
        synchronized (KEPT_SESSIONS) {
            return KEPT_SESSIONS.entrySet().stream()
                .filter(entry -> entry.getValue().equals(task.getId()) && entry.getKey().getDataSource() == dataSource)
                .map(Map.Entry::getKey).toList();
        }
    }

    /**
     * The session the scripts run in on a connection, in the database and schema they start in. Nothing of the scripts is
     * sent before this succeeded for every connection.
     *
     * @return null when the user canceled the question about an open transaction: the task must not run
     * @throws DBException also when the session is not in that database and schema
     */
    @Nullable
    private static ScriptSession openSession(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBTTask task,
        @NotNull SQLScriptExecuteSettings settings,
        @NotNull DBPDataSourceContainer container,
        @NotNull PrintStream logStream
    ) throws DBException {
        if (!container.isConnected() && !container.connect(monitor, true, true)) {
            throw new DBException("Can't connect to '" + container.getName() + "'");
        }
        DBPDataSource dataSource = container.getDataSource();
        if (dataSource == null) {
            throw new DBException("Can't obtain data source connection");
        }
        if (isSingleSession(container)) {
            DBCExecutionContext context = dataSource.getDefaultInstance().getDefaultContext(monitor, false);
            checkSingleSession(monitor, task, settings, context);
            if (!askOpenTransaction(monitor, task, context, DTMessages.sql_script_task_txn_before, logStream)) {
                return null;
            }
            // A rollback takes back a change of the schema made in the transaction (PostgreSQL)
            checkSingleSession(monitor, task, settings, context);
            return new ScriptSession(context, SessionPlace.read(monitor, context));
        }
        if (!endKeptSessions(monitor, task, dataSource, logStream)) {
            return null;
        }
        DBCExecutionContext context = dataSource.getDefaultInstance().openIsolatedContext(
            monitor, "SQL script task <" + task.getName() + ">", null); //$NON-NLS-1$ //$NON-NLS-2$
        try {
            settings.getStartPlace(container).apply(monitor, context);
        } catch (Throwable e) {
            context.close();
            throw new DBException(NLS.bind(DTMessages.sql_script_task_not_run, describeReason(e)));
        }
        return new ScriptSession(context, null);
    }

    /**
     * Refuses the run when the connection's only session is not where the scripts start: the session is the user's too, so
     * the task does not move it. When neither the task nor the connection says where they start, only a session that is
     * nowhere will do: any other place was chosen by somebody else.
     */
    private static void checkSingleSession(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBTTask task,
        @NotNull SQLScriptExecuteSettings settings,
        @NotNull DBCExecutionContext context
    ) throws DBException {
        DBPDataSourceContainer container = context.getDataSource().getContainer();
        SessionPlace start = settings.getStartPlace(container);
        SessionPlace unchosen;
        try {
            start.check(monitor, context);
            unchosen = start.findUnchosen(monitor, context, settings.isOtherDatabase(container));
        } catch (DBCException e) {
            // Not another place: the server did not tell where the session is
            throw new DBException(NLS.bind(DTMessages.sql_script_task_not_run, describeReason(e)));
        } catch (DBException e) {
            String actual = SessionPlace.read(monitor, context).getDisplayName();
            throw new DBException(NLS.bind(DTMessages.sql_script_task_not_run, NLS.bind(DTMessages.sql_script_task_single_session,
                new Object[]{container.getName(),
                    actual.isEmpty() ? DTMessages.sql_script_task_no_database : actual, start.getDisplayName()})));
        }
        if (unchosen != null && !startsWithUse(monitor, task, settings, context.getDataSource())) {
            throw new DBException(NLS.bind(DTMessages.sql_script_task_not_run, NLS.bind(
                unchosen.schema() == null ? DTMessages.sql_script_task_choose_database : DTMessages.sql_script_task_choose_schema,
                container.getName(), unchosen.getDisplayName())));
        }
    }

    /**
     * Whether the first statement of the first script is a {@code USE}: then the task itself says where it starts, wherever
     * the session is. Not when errors are ignored: a {@code USE} that fails would leave the next statements where the session is.
     */
    private static boolean startsWithUse(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBTTask task,
        @NotNull SQLScriptExecuteSettings settings,
        @NotNull DBPDataSource dataSource
    ) throws DBException {
        if (settings.isIgnoreErrors() || settings.getScriptFiles().isEmpty()) {
            return false;
        }
        String filePath = settings.getScriptFiles().getFirst();
        try {
            List<SQLScriptElement> elements = SQLScriptBatches.extractTaskQueries(
                dataSource, readScript(monitor, task.getProject(), filePath).text());
            return !elements.isEmpty() && elements.getFirst() instanceof SQLQuery query && SQLSessionStatementCheck.isUseOnly(dataSource, query);
        } catch (IOException e) {
            throw new DBException(describeFailure(filePath, e), e);
        }
    }

    /**
     * Asks about the transactions that earlier runs of the task left open and closes their sessions.
     *
     * @return false when the task must not run
     */
    private static boolean endKeptSessions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBTTask task,
        @NotNull DBPDataSource dataSource,
        @NotNull PrintStream logStream
    ) throws DBException {
        for (DBCExecutionContext context : getKeptSessions(task, dataSource)) {
            if (!askOpenTransaction(monitor, task, context, DTMessages.sql_script_task_txn_kept, logStream)) {
                return false;
            }
            if (hasOpenTransaction(context)) {
                throw new DBException(NLS.bind(DTMessages.sql_script_task_txn_error, dataSource.getContainer().getName()));
            }
            KEPT_SESSIONS.remove(context);
            context.close();
        }
        return true;
    }

    /**
     * After the scripts: the question about their transaction, then closes the task's own session or puts the connection's
     * only session back where it was.
     *
     * @throws DBException the transaction could not be ended as the user chose
     */
    private static void endSession(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBTTask task,
        @NotNull ScriptSession session,
        @NotNull PrintStream logStream
    ) throws DBException {
        DBCExecutionContext context = session.context();
        if (session.before() != null) {
            try {
                askEndTransaction(monitor, task, context, logStream);
            } finally {
                session.before().putBack(monitor, context);
            }
            return;
        }
        // Closing rolls back what is open: the database is asked, not only the record of the statements
        QMUtils.refreshTransactionState(context);
        try {
            askEndTransaction(monitor, task, context, logStream);
        } finally {
            if (hasOpenTransaction(context)) {
                KEPT_SESSIONS.put(context, task.getId());
            } else {
                try {
                    context.close();
                } catch (DBException e) {
                    logStream.println("Can't close the session of the task: " + e.getMessage()); //$NON-NLS-1$
                }
            }
        }
    }

    private void runScripts(
        DBRProgressMonitor monitor,
        DBTTask task,
        SQLScriptExecuteSettings settings,
        Log log,
        PrintStream logStream,
        List<DBPDataSourceContainer> dataSources,
        Map<DBPDataSourceContainer, String> writeHoursRefusals,
        Map<DBPDataSourceContainer, ScriptSession> sessions
    ) throws DBException {
        for (String filePath : settings.getScriptFiles()) {
            try {
                for (DBPDataSourceContainer dataSourceContainer : dataSources) {
                    ScriptFile script = readScript(monitor, task.getProject(), filePath);
                    DBCExecutionContext executionContext = sessions.get(dataSourceContainer).context();

                    log.debug("> Execute script [" + filePath + "] in [" + dataSourceContainer.getName() + "]");
                    DBCExecutionContextDefaults contextDefaults = executionContext.getContextDefaults();
                    if (contextDefaults != null) {
                        DBSCatalog defaultCatalog = contextDefaults.getDefaultCatalog();
                        if (defaultCatalog != null) {
                            log.debug("> Default catalog: " + defaultCatalog.getName());
                        }
                        DBSSchema defaultSchema = contextDefaults.getDefaultSchema();
                        if (defaultSchema != null) {
                            log.debug("> Default schema: " + defaultSchema.getName());
                        }
                    }

                    processScript(monitor, task, settings, executionContext, script,
                        writeHoursRefusals.get(dataSourceContainer), log, logStream);
                }
            } catch (Throwable e) {
                Throwable error = e instanceof InvocationTargetException ? ((InvocationTargetException) e).getTargetException() : e;
                throw new DBException(describeFailure(filePath, error), error);
            }
        }
    }

    /**
     * Why a script failed and which script it was: {@code reason (file)}, or {@code reason (included file, line) (file)} when
     * it failed in a file the script included. The record of the run keeps only this message, and a run nobody watched has to
     * say why it failed. The reason goes first, because the Database Tasks table cuts the end of the line.
     */
    @NotNull
    private static String describeFailure(@NotNull String filePath, @NotNull Throwable error) {
        String reason = describeReason(error);
        SQLIncludedScriptException included = CommonUtils.getCauseOfType(error, SQLIncludedScriptException.class);
        String place = (included == null ? "" : " (" + included.getPlace() + ")")
            + (reason.contains(filePath) ? "" : " (" + filePath + ")");
        // The first line is the one the table shows
        int lineEnd = reason.indexOf('\n');
        return lineEnd < 0 ? reason + place : reason.substring(0, lineEnd).stripTrailing() + place + reason.substring(lineEnd);
    }

    /**
     * The server's message with its number and state, else the message of the innermost cause (a refusal of the script
     * processor, a file that can't be read), without the messages of the layers between.
     */
    @NotNull
    private static String describeReason(@NotNull Throwable error) {
        Throwable cause = CommonUtils.getRootCause(error);
        String reason = GeneralUtils.makeStandardErrorMessage(cause);
        if (cause instanceof FileSystemException || cause instanceof CharacterCodingException) {
            // These carry only the file name or the length of the bad input
            reason = cause.getClass().getSimpleName() + ": " + reason;
        }
        SQLException sqlError = CommonUtils.getCauseOfType(error, SQLException.class);
        if (sqlError != null) {
            String sqlReason = new DBDatabaseException(sqlError, null).getMessage();
            // Below a driver's "can't connect" the network error says why
            reason = cause instanceof IOException && !sqlReason.contains(reason) ? sqlReason + "\n" + reason : sqlReason;
        }
        // Oracle's messages end with a line break
        return reason.strip();
    }

    private void processScript(DBRProgressMonitor monitor, DBTTask task, SQLScriptExecuteSettings settings, DBCExecutionContext executionContext, ScriptFile script, @Nullable String writeHoursRefusal, Log log, PrintStream logStream) throws DBException {
        PrintWriter logWriter = new PrintWriter(logStream, true);
        List<SQLScriptElement> scriptElements = SQLScriptBatches.extractTaskQueries(executionContext.getDataSource(), script.text());
        SQLScriptBatches.checkStatementsFound(executionContext.getDataSource(), script.text(), scriptElements);
        SQLScriptContext scriptContext = new SQLScriptContext(null, () -> executionContext, script.path(), logWriter, null);
        scriptContext.setVariables(DBTaskUtils.getVariables(task));
        SQLScriptDataReceiver dataReceiver = new SQLScriptDataReceiver();
        SQLScriptProcessor scriptProcessor = new SQLScriptProcessor(executionContext, scriptElements, scriptContext, dataReceiver, log);

        // The session keeps its commit mode and its transaction (see the class comment). The task's "Auto-commit" would commit
        // a transaction that an earlier script of the task left open: this script joins it, and the end asks about both
        scriptProcessor.setCommitType(settings.isAutoCommit() && !hasOpenTransaction(executionContext) || !isManualCommit(executionContext)
            ? SQLScriptCommitType.AUTOCOMMIT : SQLScriptCommitType.NO_COMMIT);
        scriptProcessor.setWriteHoursRefusal(writeHoursRefusal);
        scriptProcessor.setErrorHandling(settings.isIgnoreErrors() ? SQLScriptErrorHandling.IGNORE : SQLScriptErrorHandling.STOP_COMMIT);
        if (settings.isDumpQueryResultsToLog()) {
            dataReceiver.setDumpWriter(logWriter);
        }

        scriptProcessor.runScript(monitor);

        totalStatistics.accumulate(scriptProcessor.getTotalStatistics());
        failedStatements += scriptProcessor.getFailedStatementCount();
    }

    private static boolean isManualCommit(@NotNull DBCExecutionContext context) throws DBCException {
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(context);
        return txnManager != null && txnManager.isSupportsTransactions() && !txnManager.isAutoCommit();
    }

    /**
     * Before the first script runs: a transaction that is not committed in the session the scripts run in would take their
     * changes, and one an earlier run left open holds its locks. Asks Commit / Roll back / Cancel (Cancel is the default).
     *
     * @param question the text of the question: {0} is the connection, {1} the task
     * @return false when the task must not run
     */
    private static boolean askOpenTransaction(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBTTask task,
        @NotNull DBCExecutionContext context,
        @NotNull String question,
        @NotNull PrintStream logStream
    ) throws DBException {
        if (!hasOpenTransaction(context)) {
            return true;
        }
        String connection = context.getDataSource().getContainer().getName();
        List<String> labels = List.of(DTMessages.sql_script_task_txn_commit, DTMessages.sql_script_task_txn_rollback,
            DTMessages.sql_script_task_txn_cancel);
        int choice = DBWorkbench.getPlatformUI().showUserChoice(DTMessages.sql_script_task_txn_title,
            NLS.bind(question, connection, task.getName()), labels, List.of(), 2, 2).choiceIndex;
        if (choice != 0 && choice != 1) {
            logStream.println("Not run: the session of " + connection + " has a transaction that is not committed"); //$NON-NLS-1$ //$NON-NLS-2$
            return false;
        }
        endTransaction(monitor, context, choice == 0, logStream);
        return true;
    }

    /**
     * After the scripts (also after an error or a cancel): asks Commit / Roll back / Keep open when they left a transaction
     * that is not committed in the session (Keep open is the default). Nothing is committed or rolled back without the answer.
     *
     * @throws DBException the commit or rollback failed; the message says what became of the transaction
     */
    private static void askEndTransaction(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBTTask task,
        @NotNull DBCExecutionContext context,
        @NotNull PrintStream logStream
    ) throws DBException {
        if (!hasOpenTransaction(context)) {
            return;
        }
        String connection = context.getDataSource().getContainer().getName();
        List<String> labels = List.of(DTMessages.sql_script_task_txn_commit, DTMessages.sql_script_task_txn_rollback,
            DTMessages.sql_script_task_txn_keep);
        int choice = DBWorkbench.getPlatformUI().showUserChoice(DTMessages.sql_script_task_txn_title,
            NLS.bind(DTMessages.sql_script_task_txn_after, task.getName(), connection), labels, List.of(), 2, 2).choiceIndex;
        if (choice != 0 && choice != 1) {
            logStream.println("The transaction in the session of " + connection + " was left open"); //$NON-NLS-1$ //$NON-NLS-2$
            return;
        }
        try {
            endTransaction(monitor, context, choice == 0, logStream);
        } catch (DBException e) {
            logStream.println("Can't end the transaction in the session of " + connection + ": " + e.getMessage()); //$NON-NLS-1$ //$NON-NLS-2$
            String state;
            if (e instanceof DBCUnansweredCommitException) {
                state = e.getMessage();
            } else {
                // A refused COMMIT may have ended the transaction (PostgreSQL's deferred constraints), a lost connection ends it
                QMUtils.refreshTransactionState(context);
                boolean open = !DBExecUtils.isConnectionLost(context.getDataSource(), e) && hasOpenTransaction(context);
                state = NLS.bind(open ? DTMessages.sql_script_task_txn_error : DTMessages.sql_script_task_txn_not_ended, connection);
            }
            DBWorkbench.getPlatformUI().showError(DTMessages.sql_script_task_txn_title, state, e);
            throw new DBException(state + "\n" + describeReason(e), e);
        }
    }

    /**
     * The rule of the data import ({@code DatabaseTransferConsumer.endOpenTransaction}): the query manager's record of a
     * manual commit transaction, or the transaction the database holds as the status line shows it, which includes one
     * begun explicitly in auto-commit mode.
     */
    private static boolean hasOpenTransaction(@NotNull DBCExecutionContext context) {
        return QMUtils.isTransactionActive(context) || QMUtils.getTransactionState(context).isOpen();
    }

    /**
     * Ends the transaction as the user chose and logs what happened. Before a commit the database is asked about the
     * transaction ({@link QMUtils#refreshTransactionState}, no statement that ends it): the driver does not report what a
     * COMMIT did (pgjdbc ends a transaction the server aborted with a rollback and no error), so only that answer can
     * tell that the commit will save nothing. The user's choice is still what is sent.
     */
    private static void endTransaction(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        boolean commit,
        @NotNull PrintStream logStream
    ) throws DBException {
        QMTransactionState before = commit ? QMUtils.refreshTransactionState(context) : null;
        try (DBCSession session = context.openSession(monitor, DBCExecutionPurpose.UTIL, "End script task transaction")) { //$NON-NLS-1$
            IdleTransactionMonitor.commitOrRollback(session, commit);
        }
        String connection = context.getDataSource().getContainer().getName();
        if (before != null && before.getHolds().contains(DBCServerTransaction.Hold.ABORTED)) {
            // Only the database's answer adds ABORTED (PostgreSQL's failed transaction, SQL Server's XACT_STATE() = -1)
            logStream.println("Not committed: the server rolled back the transaction in the session of " + connection //$NON-NLS-1$
                + " (an error had aborted it)"); //$NON-NLS-1$
        } else if (before != null && before.isServerChecked() && before.getStatus() == QMTransactionState.Status.NONE) {
            // The server ended it before (SQL Server XACT_ABORT, a deadlock victim) or it held nothing
            logStream.println("Nothing to commit: the server held no transaction with changes in the session of " + connection); //$NON-NLS-1$
        } else {
            logStream.println((commit ? "Committed" : "Rolled back") + " the transaction in the session of " + connection); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }
    }

    @NotNull
    private static ScriptFile readScript(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPProject project,
        @NotNull String filePath
    ) throws DBException, IOException {
        DBNModel navigatorModel = project.getNavigatorModel();
        // A project resource path (SWT tasks) is looked up in the navigator. An absolute file path (the Swing task dialog
        // saves those) is never a navigator node: the lookup only failed and wrote "Node ... not found" to the task log
        if (navigatorModel != null && !new File(filePath).isAbsolute()) {
            DBNProject projectNode = navigatorModel.getRoot().getProjectNode(project);
            if (projectNode != null) {
                DBNNode fileNode = projectNode.findNodeByRelativePath(monitor, filePath);
                if (fileNode instanceof DBNStreamData sd) {
                    try (InputStream stream = sd.openInputStream()) {
                        Path nodePath = fileNode.getAdapter(Path.class);
                        return new ScriptFile(SQLFileText.decode(stream.readAllBytes()).text(),
                            nodePath != null && IOUtils.isLocalPath(nodePath) ? nodePath : null);
                    }
                }
            }
        }

        Path nioPath = DBFUtils.resolvePathFromString(monitor, project, filePath);
        if (!IOUtils.isLocalPath(nioPath)) {
            // Remote file
            return new ScriptFile(SQLFileText.decode(Files.readAllBytes(nioPath)).text(), null);
        }

        RMControllerProvider rmControllerProvider = DBUtils.getAdapter(RMControllerProvider.class, project);
        if (rmControllerProvider != null) {
            var rmController = rmControllerProvider.getResourceController();
            return new ScriptFile(SQLFileText.decode(rmController.getResourceContents(project.getId(), filePath)).text(), null);
        }
        var sqlFile = DTUtils.findProjectFile(project, filePath);
        if (sqlFile == null) {
            throw new DBException("File " + filePath + " is not found in project " + project.getId());
        }
        return new ScriptFile(SQLFileText.decode(Files.readAllBytes(sqlFile)).text(), sqlFile);
    }

    /**
     * @param path where the relative file names of the script's {@code @include} commands start, or null when the script is not a
     *     file of this computer
     */
    private record ScriptFile(@NotNull String text, @Nullable Path path) {
    }
}
