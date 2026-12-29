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
package com.seizia.chromite.tasks.nativetool;

import org.eclipse.core.runtime.IStatus;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.access.DBAAuthCredentials;
import com.seizia.chromite.model.access.DBAAuthModel;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.connection.DBPNativeClientLocation;
import com.seizia.chromite.model.connection.DBPNativeClientLocationManager;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.fs.DBFUtils;
import com.seizia.chromite.model.impl.auth.AuthModelDatabaseNative;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.navigator.DBNDatabaseNode;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.DBRRunnableContext;
import com.seizia.chromite.model.runtime.DBRShellCommand;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.task.*;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.ProgressStreamReader;
import com.seizia.chromite.runtime.ui.UIServiceShellCommands;
import com.seizia.chromite.runtime.ui.UIServiceSystemAgent;
import com.seizia.chromite.tasks.nativetool.messages.NativeToolMessages;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.IOUtils;

import com.sun.nio.file.ExtendedOpenOption;
import java.io.*;
import java.lang.reflect.InvocationTargetException;
import java.nio.channels.FileChannel;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.text.NumberFormat;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;

/**
 * Runs a native database tool (dump, restore) for a task.
 *
 * 변경 이력:
 * - 2026-11-07 Chromite: {@link DumpCopierJob}이 아무것도 받지 못한 출력 파일(0바이트)을 지움. 도구가 출력 없이 실패하면
 *   빈 파일이 남아 MySQL 백업을 같은 이름으로 다시 실행할 수 없었다 (docs/chromite/swing-backup-restore.md "실패한 백업과 psql 오류")
 * - 2026-11-08 Chromite: 저장된 작업(임시 작업이 아닌 것)은 도구를 시작하기 전에 실제로 실행할 명령줄을 셸 명령 승인
 *   ({@link UIServiceShellCommands#validate})으로 묻는다({@link #approveSavedTaskCommand}). 저장된 작업의 설정은 사용자가 방금 입력한
 *   것이 아니므로 연결 이벤트 명령과 같이 다룬다. 대화상자와 Chromite Agent 도구가 만든 임시 작업은 묻지 않는다(사용자가 그 자리에서
 *   설정을 보고 실행함) (docs/chromite/shell-command-approval.md "저장된 네이티브 도구 작업")
 * - 2026-12-02 Chromite: 작업의 연결을 저장된 설정에서 알려 줌({@link DBTTaskInfoCollector}). 작업 실행기가 데이터베이스를 바꾸는 형식의
 *   작업(복원, 스크립트 실행)을 읽기 전용 연결에서 도구를 시작하기 전에 거절한다(앱 변경 226,
 *   docs/chromite/swing-sql-exec-safety.md "읽기 전용 연결의 작업 거절")
 * - 2026-12-25 Chromite: 도구를 시작하기 전에 클라이언트 파일을 내려받던 단계를 지움(작업 714,
 *   docs/chromite/swing-backup-restore.md "로컬 클라이언트")
 * - 2026-12-27 Chromite: 취소로 끝낸 도구는 종료 코드의 오류가 아니라 중단으로 끝남
 *   (작업 847, docs/chromite/swing-backup-restore.md "작업 창의 끝")
 * - 2026-12-29 Chromite: 스크립트를 UTF-8로 읽어 다시 쓰던 {@code TextFileTransformerJob}을 지움: 읽지 못한 바이트를 대체 문자로 바꿔 보냈다. 이제 모든
 *   도구가 파일을 바이트 그대로 받는다 (작업 1079, docs/chromite/script-file-charset.md)
 * - 2026-12-29 Chromite: 스크립트를 끝까지 보내지 못하면(취소, 읽기 오류, 앱 종료) 도구를 먼저 끝내고 입력을 나중에 닫음({@link #endTool}). 입력이 먼저 닫히면
 *   클라이언트가 그때까지 받은 글을 문장으로 실행한다: {@code WHERE} 앞에서 잘린 {@code DELETE}가 모든 행을 지웠다. 읽기 오류는 성공이 아니라 실패로
 *   끝남 (작업 1248, docs/chromite/swing-backup-restore.md "끝까지 보내지 못한 스크립트")
 * - 2026-12-29 Chromite: 도구의 출력을 {@code .incomplete} 파일에 쓰고, 끝까지 쓴 성공한 실행만 백업의 이름을 줌({@link DumpJob}). 쓰지 못한 백업은 취소할
 *   때까지 멈춰 있거나 잘린 파일을 남기고 성공으로 끝났다 (작업 1023, docs/chromite/swing-backup-restore.md "끝까지 쓰지 못한 백업")
 * - 2026-12-29 Chromite: 실행 중에 바뀐 스크립트는 실패로 끝나고 그 끝을 보내지 않음({@link ScriptFile}). 다른 프로그램이 파일을 줄이면 줄어든 곳이 파일의
 *   끝이 되어, 잘린 {@code DELETE}가 모든 행을 지우고 작업은 성공이었다 (작업 1283, docs/chromite/swing-backup-restore.md "실행 중에 바뀐 스크립트")
 * - 2026-12-29 Chromite: 스크립트 파일을 잡아 둘 수 있으면({@link #holdScript}) 클라이언트가 직접 읽게 함({@link #isScriptInput}). 앱이 강제로 끝나면 보내던
 *   스크립트가 잘려, {@code WHERE} 없는 {@code DELETE}가 실행되었다 (작업 1273, docs/chromite/swing-backup-restore.md "클라이언트가 직접 읽는 스크립트")
 * - 2026-12-29 Chromite: 아무도 쓰지 않는 도구의 표준 출력을 읽어서 버림({@link NullReaderJob}). 읽지 않으면 파이프가 찬 뒤 도구가 끝없이 기다렸다: psql로
 *   하는 복원이 멈췄다. 파일을 직접 읽는 복원도 앱이 끝날 때 함께 끝냄 (작업 1290, docs/chromite/swing-backup-restore.md "아무도 읽지 않는 출력")
 */
public abstract class AbstractNativeToolHandler<SETTINGS extends AbstractNativeToolSettings<BASE_OBJECT>, BASE_OBJECT extends DBSObject, PROCESS_ARG> implements DBTTaskHandler, DBTTaskImportTransformer, DBTTaskInfoCollector {

    private static final int END_TIMEOUT_SECONDS = 10;
    private static final int SCRIPT_BUFFER_SIZE = 100000;
    private static final String INCOMPLETE_FILE_SUFFIX = ".incomplete"; //$NON-NLS-1$

    private String taskErrorMessage;
    // Sends the script to the running tool or writes its output to the file, null if the tool does that itself
    private volatile FileJob fileJob;
    // The script or backup that the tool gets, as it was before anything read it. Null if it gets none
    private ScriptFile scriptFile;
    // The input of the running tool is the script file itself
    private volatile boolean scriptIsInput;

    @Override
    public boolean transformTaskState(@NotNull Map<String, Object> state, @NotNull Map<String, String> projectNames) {
        return DBTTaskImportTransformer.remapProjectReference(state, projectNames);
    }

    /**
     * The connection the task's tool connects to, from its saved settings (the key {@link AbstractNativeToolSettings#saveSettings}
     * writes), without connecting: the task runner refuses a task that changes the database on a read-only connection with it.
     */
    @Override
    public void collectTaskInfo(@NotNull DBTTask task, @NotNull TaskInformation information) {
        if (task.getProperties().get("dataSource") instanceof String dataSourceId) { //$NON-NLS-1$
            information.addDataSource(task.getProject().getDataSourceRegistry().getDataSource(dataSourceId));
        }
    }

    @Override
    @NotNull
    public DBTTaskRunStatus executeTask(
        @NotNull DBRRunnableContext runnableContext,
        @NotNull DBTTask task,
        @NotNull Locale locale,
        @NotNull Log log,
        @NotNull PrintStream logStream,
        @NotNull DBTTaskExecutionListener listener
    ) throws DBException {
        SETTINGS settings = createTaskSettings(runnableContext, task);
        settings.setLogWriter(logStream);
        if (!validateTaskParameters(task, settings, log)) {
            listener.taskFinished(task, null, new InterruptedException("Task parameters validation failed"), settings);
            log.error("Task parameters validation failed");
            return new DBTTaskRunStatus();
        }
        try {
            runnableContext.run(true, true, monitor -> {
                monitor.beginTask(task.getType().getName(), 1);
                monitor.subTask(task.getType().getName());

                Log.setLogWriter(logStream);
                listener.taskStarted(task);
                Throwable error = null;
                try {
                    String script = getScriptFile(settings);
                    if (script != null) {
                        scriptFile = ScriptFile.of(DBFUtils.resolvePathFromString(monitor, task.getProject(), script));
                    }
                    final boolean executionResult = doExecute(monitor, task, settings, log);
                    if (!executionResult) {
                        error = new DBCException("Task execution failed, reason: " + taskErrorMessage);
                    }
                } catch (Exception e) {
                    error = e;
                } finally {
                    listener.taskFinished(task, null, error, settings);
                    Log.setLogWriter(null);

                    monitor.worked(1);
                    monitor.done();
                }
            });
        } catch (InvocationTargetException e) {
            throw new DBException("Error executing native tool", e.getTargetException());
        } catch (InterruptedException e) {
            // ignore
        }
        return new DBTTaskRunStatus();
    }

    /**
     * The file whose statements or data the tool puts into the database, null if it doesn't.
     */
    @Nullable
    protected String getScriptFile(@NotNull SETTINGS settings) {
        return settings instanceof AbstractScriptExecuteSettings<?> script ? script.getInputFile() : null;
    }

    /**
     * Whether the tool gets nothing but the script file through its input. It can read the file itself then.
     */
    protected boolean isScriptInput() {
        return false;
    }

    protected boolean isNativeClientHomeRequired() {
        return true;
    }

    protected boolean isMergeProcessStreams() {
        return false;
    }

    protected boolean needsModelRefresh() {
        return true;
    }

    private void validateClientHome(SETTINGS settings) throws DBCException {
        DBPDataSourceContainer dataSourceContainer = settings.getDataSourceContainer();
        if (isNativeClientHomeRequired()) {
            String clientHomeId = dataSourceContainer.getConnectionConfiguration().getClientHomeId();
            final DBPDriver driver = dataSourceContainer.getDriver();
            final List<DBPNativeClientLocation> clientLocations = driver.getNativeClientLocations();
            final DBPNativeClientLocationManager locationManager = driver.getNativeClientManager();
            if (locationManager != null) {
                clientLocations.addAll(locationManager.findLocalClientLocations());
            }
            if (clientHomeId == null) {
                if (!clientLocations.isEmpty()) {
                    settings.setClientHome(clientLocations.get(0));
                } else {
                    settings.setClientHome(null);
                }
                if (settings.getClientHome() == null) {
                    throw new DBCException("Client binaries location is not specified");
                }
            } else {
                DBPNativeClientLocation clientHome = DBUtils.findObject(clientLocations, clientHomeId);
                if (clientHome == null) {
                    clientHome = settings.findNativeClientHome(clientHomeId);
                }
                settings.setClientHome(clientHome);
            }
            if (settings.getClientHome() == null) {
                throw new DBCException("Local client home '" + clientHomeId + "' not found");
            }
        }
    }

    public abstract Collection<PROCESS_ARG> getRunInfo(SETTINGS settings);

    public Collection<BASE_OBJECT> getUpdatedObjects(PROCESS_ARG settings) {
        return Collections.emptyList();
    }

    protected abstract SETTINGS createTaskSettings(DBRRunnableContext context, DBTTask task) throws DBException;

    protected boolean validateTaskParameters(DBTTask task, SETTINGS settings, Log log) {
        return true;
    }

    abstract protected java.util.List<String> getCommandLine(SETTINGS settings, PROCESS_ARG arg) throws IOException;

    public abstract void fillProcessParameters(SETTINGS settings, PROCESS_ARG arg, List<String> cmd) throws IOException;

    protected void setupProcessParameters(DBRProgressMonitor monitor, SETTINGS settings, PROCESS_ARG arg, ProcessBuilder process) {
    }

    /**
     * Whether the log shows the output of the tool. Output that is neither shown nor written to a file is read and thrown away.
     */
    protected boolean isLogInputStream() {
        return true;
    }

    protected void startProcessHandler(
        DBRProgressMonitor monitor,
        DBTTask task,
        SETTINGS settings,
        PROCESS_ARG arg,
        ProcessBuilder processBuilder,
        Process process,
        Log log
    ) throws IOException, DBException {
        LogReaderJob logReaderJob = new LogReaderJob(
            task,
            settings,
            processBuilder,
            process,
            isLogInputStream());
        logReaderJob.start();
    }

    public boolean executeProcess(
        DBRProgressMonitor monitor,
        DBTTask task,
        SETTINGS settings,
        PROCESS_ARG arg,
        Log log
    ) throws IOException, InterruptedException {
        monitor.beginTask(task.getType().getName(), 1);
        fileJob = null;
        scriptIsInput = false;
        FileChannel scriptHold = null;
        Process process = null;
        Thread shutdownHook = null;
        try {
            monitor.subTask("Start native tool " + getClass().getSimpleName());
            final List<String> commandLine = getCommandLine(settings, arg);
            if (!task.isTemporary()) {
                approveSavedTaskCommand(task, settings, commandLine);
            }
            final File execPath = new File(commandLine.get(0));

            ProcessBuilder processBuilder = new ProcessBuilder(commandLine);
            processBuilder.directory(execPath.getParentFile());
            if (this.isMergeProcessStreams()) {
                processBuilder.redirectErrorStream(true);
            }
            setupProcessParameters(monitor, settings, arg, processBuilder);
            scriptHold = holdScript();
            if (scriptHold != null && isScriptInput()) {
                readScript(monitor, log);
                processBuilder.redirectInput(scriptFile.path.toFile());
                scriptIsInput = true;
            }
            process = processBuilder.start();
            Process tool = process;
            // Before the tool gets anything: when the application ends, the system closes the tool's input. A tool that gets no
            // script, or has got all of it from here, may go on to its end. One that reads the script itself must not: nobody would see it.
            Thread hook = new Thread(() -> {
                if (scriptFile != null && !(fileJob instanceof BinaryFileTransformerJob scriptJob && scriptJob.complete)) {
                    endTool(tool, log);
                }
            }, "End native tool"); //$NON-NLS-1$
            Runtime.getRuntime().addShutdownHook(hook);
            shutdownHook = hook;
            startProcessHandler(monitor, task, settings, arg, processBuilder, process, log);
            if (!isLogInputStream() && !(fileJob instanceof DumpJob)) {
                // Nobody uses this output, but the tool waits when the pipe is full
                new NullReaderJob(task, process.getInputStream()).start();
            }

            monitor.subTask("Executing");
            Thread.sleep(100);

            boolean stopped = false;
            for (; ; ) {
                Thread.sleep(100);
                if (monitor.isCanceled() && process.isAlive()) {
                    if (scriptIsInput || fileJob instanceof BinaryFileTransformerJob) {
                        endTool(process, log);
                    } else {
                        // On Linux and macOS a request to end: pg_dump and pg_restore then cancel their statement on the server
                        process.destroy();
                    }
                    stopped = true;
                }
                if (!stopped && fileJob != null && fileJob.error != null) {
                    throw fileJob.error;
                }
                try {
                    final int exitCode = process.exitValue();
                    if (stopped && exitCode != 0) {
                        // The exit code of a tool that was stopped here is not an error of the tool
                        if (scriptFile != null && !(fileJob instanceof BinaryFileTransformerJob scriptJob && !scriptJob.sent)) {
                            settings.getLogWriter().println(NativeToolMessages.native_tool_handler_log_script_stopped);
                        }
                        throw new InterruptedException();
                    }
                    validateErrorCode(exitCode);
                    if (fileJob instanceof DumpJob dumpJob) {
                        dumpJob.finish();
                    }
                    if (scriptFile != null && !(fileJob instanceof BinaryFileTransformerJob) && scriptFile.isChanged()) {
                        // The tool read it itself
                        throw new IOException("The file '" + scriptFile.path + "' was changed while the tool read it. What the tool " +
                            "did with it is not certain");
                    }
                } catch (IllegalThreadStateException e) {
                    // Still running
                    continue;
                }
                break;
            }
            //process.waitFor();
        } catch (IOException e) {
            log.error("IO error: " + e.getMessage());
            throw e;
        } catch (DBException e) {
            log.error("Process error: " + e.getMessage());
            throw new IOException(e);
        } finally {
            if (process != null && process.isAlive()) {
                endTool(process, log);
            }
            if (scriptHold != null) {
                IOUtils.close(scriptHold);
            }
            if (fileJob instanceof DumpJob dumpJob && !dumpJob.dumpComplete) {
                dumpJob.reportIncomplete(settings.getLogWriter());
            }
            if (shutdownHook != null) {
                try {
                    Runtime.getRuntime().removeShutdownHook(shutdownHook);
                } catch (IllegalStateException e) {
                    // The application is ending, and the hook is running
                }
            }
            monitor.done();
        }
        return CommonUtils.isEmpty(taskErrorMessage);
    }

    /**
     * Ends the tool and the processes it started, and closes its input only when they are gone. A client that sees the end of its
     * input runs what it has got as a statement, also a DELETE whose WHERE was not sent yet.
     */
    private static void endTool(@NotNull Process process, @NotNull Log log) {
        // The tool may be a script that started the client: the client has the same input
        List<ProcessHandle> processes = new ArrayList<>();
        processes.add(process.toHandle());
        process.descendants().forEach(processes::add);
        processes.forEach(ProcessHandle::destroyForcibly);
        try {
            CompletableFuture.allOf(processes.stream().map(ProcessHandle::onExit).toArray(CompletableFuture[]::new))
                .orTimeout(END_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .join();
        } catch (CompletionException e) {
            log.error("The native tool did not end, so its input is left open", e);
            return;
        }
        try {
            process.getOutputStream().close();
        } catch (IOException e) {
            log.debug("Can't close the input of the ended tool", e);
        }
    }

    /**
     * Opens the script so that no other program can change, shorten or delete it until the tool has ended. Only Windows can do that,
     * and not if another program has it open for writing.
     *
     * @return null if the file can't be held
     */
    @Nullable
    private FileChannel holdScript() {
        if (scriptFile == null || !scriptFile.regular || !IOUtils.isFileFromDefaultFS(scriptFile.path)) {
            return null;
        }
        try {
            return FileChannel.open(
                scriptFile.path, StandardOpenOption.READ, ExtendedOpenOption.NOSHARE_WRITE, ExtendedOpenOption.NOSHARE_DELETE);
        } catch (IOException | UnsupportedOperationException e) {
            // Not logged: the script is sent as on other systems then, and the log of the run would show an error
            return null;
        }
    }

    /**
     * Reads the held script to its end once: what can't be read must fail before the tool runs a part of it.
     */
    private void readScript(@NotNull DBRProgressMonitor monitor, @NotNull Log log) throws IOException, InterruptedException {
        monitor.subTask("Read the script");
        if (scriptFile.isChanged()) {
            throw createChangedError(scriptFile.path, false);
        }
        try (InputStream stream = Files.newInputStream(scriptFile.path)) {
            byte[] buffer = new byte[SCRIPT_BUFFER_SIZE];
            while (stream.read(buffer) >= 0) {
                if (monitor.isCanceled()) {
                    throw new InterruptedException();
                }
            }
        } catch (IOException e) {
            log.debug("Can't read the script", e);
            throw createReadError(scriptFile.path, e, false);
        }
    }

    /**
     * Has no cause: the user is shown the innermost error, which would hide what was executed.
     */
    @NotNull
    private static IOException createReadError(@NotNull Path file, @NotNull Throwable e, boolean sent) {
        return new IOException("Can't read the script '" + file + "' to its end: " + describe(e) + (sent
            ? ". Statements before that place may already have been executed"
            : ". Nothing of it was executed"));
    }

    @NotNull
    private static IOException createChangedError(@NotNull Path file, boolean sent) {
        return new IOException("The script '" + file + "' was changed during the run, so the run was stopped" + (sent
            ? ". Statements of it may already have been executed"
            : ". Nothing of it was executed"));
    }

    @NotNull
    private static String describe(@NotNull Throwable e) {
        // The message of a FileSystemException is often only the path
        return e instanceof IOException && !(e instanceof FileSystemException) && e.getMessage() != null ? e.getMessage() : e.toString();
    }

    /**
     * Asks the user to approve the exact command line of a saved task before the tool starts (the same approval as the
     * connection event commands). The password is not in the command line of the PostgreSQL and MySQL tools; anything
     * that ends with a password is masked as in the run log. A script run shows its script file as an input redirection.
     *
     * @throws InterruptedException the user declined: the run stops as when a task confirmation is declined
     */
    private void approveSavedTaskCommand(@NotNull DBTTask task, @NotNull SETTINGS settings, @NotNull List<String> commandLine)
        throws InterruptedException {
        StringBuilder text = new StringBuilder();
        for (String arg : commandLine) {
            if (NativeToolUtils.isSecureString(settings, arg)) {
                arg = "******"; //$NON-NLS-1$
            }
            if (!text.isEmpty()) {
                text.append(' ');
            }
            text.append(arg.isEmpty() || arg.indexOf(' ') >= 0 ? "\"" + arg + "\"" : arg); //$NON-NLS-1$ //$NON-NLS-2$
        }
        if (settings instanceof AbstractScriptExecuteSettings<?> script && !CommonUtils.isEmpty(script.getInputFile())) {
            // A script run gets its script through the standard input, not in the arguments: which file runs is part of what is approved
            text.append(" < ").append(script.getInputFile()); //$NON-NLS-1$
        }
        DBRShellCommand command = new DBRShellCommand(text.toString());
        command.setWorkingDirectory(new File(commandLine.get(0)).getParent());
        Map<String, String> context = new LinkedHashMap<>();
        context.put(ModelMessages.model_shell_command_context_project, task.getProject().getDisplayName());
        context.put(ModelMessages.model_shell_command_context_task, task.getName() + " (" + task.getType().getName() + ")"); //$NON-NLS-1$ //$NON-NLS-2$
        DBPDataSourceContainer container = settings.getDataSourceContainer();
        if (container != null) {
            context.put(ModelMessages.model_shell_command_context_connection, container.getName());
        }
        context.put(ModelMessages.model_shell_command_context_event, ModelMessages.model_shell_command_event_saved_task);
        try {
            UIServiceShellCommands.validate(command, UIServiceShellCommands.getTaskScope(task), context);
        } catch (DBException e) {
            InterruptedException declined = new InterruptedException(e.getMessage());
            declined.initCause(e);
            throw declined;
        }
    }

    public void validateErrorCode(int exitCode) throws IOException {
        if (exitCode != 0) {
            throw new IOException("Process failed (exit code = " + exitCode + "). See error log.");
        }
    }

    protected void notifyToolFinish(String toolName, long workTime) {
        // Notify agent
        UIServiceSystemAgent serviceSystemAgent = DBWorkbench.getService(UIServiceSystemAgent.class);
        if (serviceSystemAgent != null && workTime > serviceSystemAgent.getLongOperationTimeout() * 1000) {
            serviceSystemAgent.notifyAgent(toolName, IStatus.INFO);
        }
    }

    protected boolean doExecute(DBRProgressMonitor monitor, DBTTask task, SETTINGS settings, Log log) throws DBException, InterruptedException {
        validateClientHome(settings);

        long startTime = System.currentTimeMillis();

        boolean isSuccess = true;
        try {
            for (PROCESS_ARG arg : getRunInfo(settings)) {
                if (monitor.isCanceled()) break;
                if (!executeProcess(monitor, task, settings, arg, log)) {
                    isSuccess = false;
                }
            }

            boolean refreshObjects = isSuccess && !monitor.isCanceled();
            var navigatorModel = task.getProject().getNavigatorModel();
            if (navigatorModel != null && refreshObjects && needsModelRefresh()) {
                // Refresh navigator node (script execution can change everything inside)
                for (BASE_OBJECT object : settings.getDatabaseObjects()) {
                    final DBNDatabaseNode node = navigatorModel.findNode(object);
                    if (node != null) {
                        node.refreshNode(monitor, this);
                    }
                }
            }
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            log.error(e);
            throw new DBException("Error executing process", e);
        }
        if (monitor.isCanceled()) {
            throw new InterruptedException();
        }

        long workTime = System.currentTimeMillis() - startTime;
        notifyToolFinish(task.getType().getName() + " - " + task.getName() + " has finished", workTime);
        return isSuccess;
    }

    /**
     * Moves a file between the disk and the tool. An error ends the tool and fails the run.
     */
    private abstract class FileJob extends Thread {
        protected volatile IOException error;

        protected FileJob(String name) {
            super(name);
            fileJob = this;
        }
    }

    /**
     * Writes the output of the tool to a file. The file has a name of its own until it is complete, so a file with the name of the
     * backup is never the beginning of one.
     */
    public abstract class DumpJob extends FileJob {
        protected DBRProgressMonitor monitor;
        protected InputStream input;
        protected Path outFile;
        protected Log log;
        private final Path backupFile;
        private final boolean replaceBackup;
        // Which read of the output is waiting now, 0 if none is
        private volatile long reading;
        private long reads;
        private volatile boolean dumpComplete;

        protected DumpJob(String name, DBRProgressMonitor monitor, InputStream stream, Path backupFile, Log log) {
            super(name);
            this.monitor = monitor;
            this.input = new FilterInputStream(stream) {
                @Override
                public int read() throws IOException {
                    reading = ++reads;
                    try {
                        return super.read();
                    } finally {
                        reading = 0;
                    }
                }

                @Override
                public int read(byte[] b, int off, int len) throws IOException {
                    reading = ++reads;
                    try {
                        return super.read(b, off, len);
                    } finally {
                        reading = 0;
                    }
                }
            };
            this.outFile = getIncompleteFile(backupFile);
            this.log = log;
            this.backupFile = backupFile;
            // A handler that never overwrites a backup has checked that before
            this.replaceBackup = Files.exists(backupFile);
        }

        @Override
        public final void run() {
            try {
                runDump();
            } catch (Throwable e) {
                log.debug("Can't write the output of the tool", e);
                // Without the cause, as in BinaryFileTransformerJob
                error = new IOException("The backup was not written to its end in '" + outFile + "': " + describe(e));
            }
        }

        protected abstract void runDump()
            throws IOException;

        /**
         * Waits until the file is complete and gives it the name of the backup. Called when the tool has ended.
         */
        private void finish() throws IOException, InterruptedException {
            // Writing may take its time (a remote file is sent when it is closed). But the tool has ended, so there is nothing to
            // wait for in a read, unless a process that the tool left behind still holds its output.
            int waiting = 0;
            long lastRead = 0;
            while (isAlive()) {
                if (monitor.isCanceled()) {
                    throw new InterruptedException();
                }
                join(100);
                long read = reading;
                waiting = read != 0 && read == lastRead ? waiting + 1 : 0;
                lastRead = read;
                if (waiting > END_TIMEOUT_SECONDS * 10) {
                    throw new IOException("The tool has ended, but another process still holds its output. The backup in '" + outFile +
                        "' may be incomplete");
                }
            }
            if (error != null) {
                throw error;
            }
            dumpComplete = true;
            if (!Files.exists(outFile)) {
                // The tool wrote nothing: see deleteIfEmpty
                return;
            }
            try {
                if (replaceBackup) {
                    Files.move(outFile, backupFile, StandardCopyOption.REPLACE_EXISTING);
                } else {
                    Files.move(outFile, backupFile);
                }
            } catch (IOException | RuntimeException e) {
                log.debug("Can't rename the backup", e);
                throw new BackupNotRenamedException("The backup is complete, but it could not be renamed to '" + backupFile +
                    "'. It is in '" + outFile + "': " + describe(e));
            }
        }

        private void reportIncomplete(@NotNull PrintStream logWriter) {
            try {
                // The tool is gone, so this ends at once. The file is closed then, and the Agent's tool can delete it
                join(TimeUnit.SECONDS.toMillis(END_TIMEOUT_SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (Files.exists(outFile)) {
                logWriter.println(NLS.bind(NativeToolMessages.native_tool_handler_log_incomplete_file, outFile));
            }
        }
    }

    /**
     * The backup is complete, but has the name of an incomplete one. Has no cause, so that it is the innermost error.
     */
    public static class BackupNotRenamedException extends IOException {
        private BackupNotRenamedException(@NotNull String message) {
            super(message);
        }
    }

    /**
     * Where a backup that Chromite writes itself is until it is complete.
     */
    @NotNull
    public static Path getIncompleteFile(@NotNull Path backupFile) {
        return backupFile.resolveSibling(backupFile.getFileName() + INCOMPLETE_FILE_SUFFIX);
    }

    public class DumpCopierJob extends DumpJob {
        public DumpCopierJob(DBRProgressMonitor monitor, String name, InputStream stream, Path outFile, Log log) {
            super(name, monitor, stream, outFile, log);
        }

        @Override
        public void runDump() throws IOException {
            monitor.beginTask(getName(), 100);
            long totalBytesDumped = 0;
            long prevStatusUpdateTime = 0;
            byte[] buffer = new byte[10000];
            try {
                NumberFormat numberFormat = NumberFormat.getInstance();

                try (OutputStream output = Files.newOutputStream(outFile)) {
                    for (; ; ) {
                        int count = input.read(buffer);
                        if (count <= 0) {
                            break;
                        }
                        totalBytesDumped += count;
                        long currentTime = System.currentTimeMillis();
                        if (currentTime - prevStatusUpdateTime > 300) {
                            if (!DBWorkbench.getPlatform().getApplication().isHeadlessMode()) {
                                monitor.subTask(numberFormat.format(totalBytesDumped) + " bytes");
                            }
                            prevStatusUpdateTime = currentTime;
                        }
                        output.write(buffer, 0, count);
                    }
                    output.flush();
                }
                deleteIfEmpty(outFile, totalBytesDumped, log);
            } finally {
                monitor.done();
            }
        }
    }

    /**
     * A tool that fails before writing anything (bad login, bad option) leaves no empty file behind: it looks like a
     * backup.
     */
    protected static void deleteIfEmpty(@NotNull Path outFile, long bytesWritten, @NotNull Log log) {
        if (bytesWritten > 0) {
            return;
        }
        try {
            Files.deleteIfExists(outFile);
        } catch (IOException e) {
            log.debug("Can't delete empty output file " + outFile, e);
        }
    }

    /**
     * A script at a certain time. If another program shortens it meanwhile, its reader takes that place for its end.
     */
    private record ScriptFile(@NotNull Path path, boolean regular, long size, @NotNull FileTime modified, @Nullable Object key) {

        @NotNull
        private static ScriptFile of(@NotNull Path path) throws IOException {
            if (!Files.exists(path)) {
                throw new IOException("File '" + path + "' doesn't exist");
            }
            BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
            return new ScriptFile(path, attributes.isRegularFile(), attributes.size(), attributes.lastModifiedTime(), attributes.fileKey());
        }

        /**
         * Always false for a directory or a pipe: they change when they are used.
         */
        private boolean isChanged() throws IOException {
            return regular && (!Files.exists(path) || !equals(of(path)));
        }
    }

    /**
     * Sends the script to the tool, unless the tool reads it itself.
     */
    protected final void sendScript(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBTTask task,
        @NotNull Path inputFile,
        @NotNull Process process,
        @NotNull Log log
    ) {
        if (!scriptIsInput) {
            new BinaryFileTransformerJob(monitor, task, inputFile, process.getOutputStream(), log).start();
        }
    }

    /**
     * Sends a script to the tool. Closes the tool's input only after the whole script: see {@link #endTool}.
     */
    public class BinaryFileTransformerJob extends FileJob {
        private final DBRProgressMonitor monitor;
        private final DBTTask task;
        private final OutputStream output;
        private final Path inputFile;
        private final Log log;
        private volatile boolean sent;
        private volatile boolean complete;

        public BinaryFileTransformerJob(DBRProgressMonitor monitor, DBTTask task, Path inputFile, OutputStream stream, Log log) {
            super(task.getName());
            this.monitor = monitor;
            this.task = task;
            this.output = stream;
            this.inputFile = inputFile;
            this.log = log;
        }

        @Override
        public void run() {
            try (InputStream scriptStream = new ProgressStreamReader(
                monitor,
                task.getName(),
                Files.newInputStream(inputFile),
                scriptFile.size())
            ) {
                // What was checked before the tool started must be what is sent
                boolean changed = scriptFile.isChanged();
                long read = 0;
                byte[] buffer = new byte[SCRIPT_BUFFER_SIZE];
                for (int size; !changed && (size = scriptStream.read(buffer)) >= 0; read += size) {
                    if (monitor.isCanceled() || !send(buffer, size)) {
                        return;
                    }
                }
                if (changed || read < scriptFile.size() || scriptFile.isChanged()) {
                    error = createChangedError(inputFile, sent);
                    return;
                }
            } catch (Throwable e) {
                log.debug("Can't read the script", e);
                error = createReadError(inputFile, e, sent);
                return;
            }
            complete = true;
            try {
                output.close();
            } catch (IOException e) {
                log.error(e);
            }
        }

        private boolean send(@NotNull byte[] buffer, int size) {
            sent = true;
            try {
                output.write(buffer, 0, size);
                output.flush();
                return true;
            } catch (IOException e) {
                // The tool has ended, and its exit code tells whether that is an error: a script may quit it
                log.error(e);
                return false;
            }
        }
    }

    private class LogReaderJob extends Thread {
        private final DBTTask task;
        private final SETTINGS settings;
        private final PrintStream logWriter;
        private final ProcessBuilder processBuilder;
        private final Process input;
        private final boolean isLogInputStream;

        protected LogReaderJob(DBTTask task, SETTINGS settings, ProcessBuilder processBuilder, Process stream, boolean isLogInputStream) {
            super("Log reader for " + task.getName());
            this.task = task;
            this.settings = settings;
            this.logWriter = settings.getLogWriter();
            this.processBuilder = processBuilder;
            this.input = stream;
            this.isLogInputStream = isLogInputStream;
        }

        @Override
        public void run() {
            String lf = GeneralUtils.getDefaultLineSeparator();
            List<String> command = processBuilder.command();

            // Dump command line
            StringBuilder cmdString = new StringBuilder();
            for (String cmd : command) {
                if (NativeToolUtils.isSecureString(settings, cmd)) {
                    cmd = "******";
                }
                if (cmdString.length() > 0) cmdString.append(' ');
                cmdString.append(cmd);
            }
            cmdString.append(lf);

            try {
                logWriter.print(cmdString);

                logWriter.print(
                    NLS.bind(NativeToolMessages.native_tool_handler_log_task, task.getName(), new Date() + lf));
                logWriter.flush();


                if (isLogInputStream) {
                    Thread readInputThread = new Thread("Reading process input stream") {
                        @Override
                        public void run() {
                            try {
                                readStream(input.getInputStream());
                            } catch (IOException e) {
                                logWriter.println(e.getMessage() + lf);
                            }
                        }
                    };
                    readInputThread.start();
                    String errorMessage = readStream(input.getErrorStream());
                    if (!CommonUtils.isEmpty(errorMessage)) {
                        taskErrorMessage = errorMessage;
                    }
                    try {
                        readInputThread.join();
                    } catch (InterruptedException ignore) {
                        // ignore
                    }
                } else {
                    readStream(input.getErrorStream());
                }
            } catch (IOException e) {
                // just skip
                logWriter.println(e.getMessage() + lf);
            } finally {
                logWriter.print(NLS.bind(NativeToolMessages.native_tool_handler_log_finished_task, task.getName(),
                    new Date() + lf));
                logWriter.flush();
            }
        }
        
        private String readStream(@NotNull InputStream inputStream) throws IOException {
            StringBuilder message = new StringBuilder();
            try (Reader reader = new InputStreamReader(inputStream, GeneralUtils.getDefaultConsoleEncoding())) {
                StringBuilder buf = new StringBuilder();
                for (; ; ) {
                    int b = reader.read();
                    if (b == -1) {
                        break;
                    }
                    buf.append((char) b);
                    if (b == '\n') {
                        message.append(buf);
                        logWriter.println(buf);
                        logWriter.flush();
                        buf.setLength(0);
                    }
                    //int avail = input.available();
                }
            }
            return message.toString();
        }
    }

    private class NullReaderJob extends Thread {
        private InputStream input;

        protected NullReaderJob(DBTTask task, InputStream stream) {
            super("Task " + task.getName() + " output reader");
            this.input = stream;
        }

        @Override
        public void run() {
            try {
                byte[] buffer = new byte[1000];
                for (; ; ) {
                    int count = input.read(buffer);
                    if (count <= 0) {
                        break;
                    }
                }
            } catch (IOException e) {
                // just skip
            }
        }
    }

    protected String getDataSourcePassword(DBRProgressMonitor monitor, SETTINGS settings) {
        // Try to obtain password through auth model (makes sense for IAM-like models)
        String userPassword = null;
        DBPDataSourceContainer dataSourceContainer = settings.getDataSourceContainer();
        DBPConnectionConfiguration cfg = new DBPConnectionConfiguration(dataSourceContainer.getActualConnectionConfiguration());
        DBAAuthModel authModel = cfg.getAuthModel();
        if (authModel != AuthModelDatabaseNative.INSTANCE) {
            DBAAuthCredentials credentials = authModel.loadCredentials(dataSourceContainer, cfg);
            try {
                Properties connProperties = new Properties();
                authModel.initAuthentication(monitor, dataSourceContainer.getDataSource(), credentials, cfg, connProperties);
                Object authPassword = connProperties.get(DBConstants.DATA_SOURCE_PROPERTY_PASSWORD);
                if (authPassword != null) {
                    userPassword = CommonUtils.toString(authPassword);
                }
            } catch (DBException e) {
                // ignore
            }
        }
        if (CommonUtils.isEmpty(userPassword)) {
            userPassword = dataSourceContainer.getActualConnectionConfiguration().getUserPassword();
        }
        return userPassword;
    }

}
