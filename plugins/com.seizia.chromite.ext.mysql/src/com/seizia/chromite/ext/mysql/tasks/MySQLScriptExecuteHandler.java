/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.ext.mysql.tasks;

import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mysql.MySQLUtils;
import com.seizia.chromite.ext.mysql.model.MySQLCatalog;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.fs.DBFUtils;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.DBRRunnableContext;
import com.seizia.chromite.model.task.DBTTask;
import com.seizia.chromite.registry.task.TaskPreferenceStore;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.IOUtils;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Runs a script or restores a dump with the mysql/mariadb client.
 *
 * 설계: 파일은 스크립트든 덤프든 바이트 그대로 클라이언트에 보낸다. 글로 읽어 UTF-8로 다시 쓰면, 덤프에 그대로 든 BLOB 바이트와 {@code SET NAMES}로 자기
 * 문자 집합을 적은 파일의 글이 바뀐다. 바이트 그대로 보내면 틀릴 파일(UTF-16, 문자 집합을 적지 않은 UTF-8이 아닌 파일)은 클라이언트를 시작하기 전에
 * 거절한다({@link #checkEncoding}). 쿼리 창처럼 운영체제 문자 집합으로 읽지 않는 까닭은, 여기서는 글이 아닌 바이트일 수 있어 짐작이 되기 때문이다.
 *
 * 변경 이력:
 * - 2026-12-29 스크립트를 UTF-8로 읽어 다시 쓰지 않고 바이트 그대로 보냄. UTF-8이 아닌 글자와 BLOB 바이트가 대체 문자로 저장되는데도 실행은 성공이었다
 *   (작업 1079, docs/chromite/script-file-charset.md)
 * - 2026-12-29 클라이언트가 주석도 보내게 함. 루틴·트리거·이벤트의 본문이 주석 없이 저장되었다. 주석을 보내면 실행되지 않는 스크립트가 있어 먼저 살핌
 *   ({@link #checkComments}, 작업 1280, docs/chromite/swing-backup-restore.md "루틴 본문의 주석")
 * - 2026-12-29 파일을 잡아 둘 수 있으면 클라이언트가 직접 읽음({@link #isScriptInput}, 작업 1273,
 *   docs/chromite/swing-backup-restore.md "클라이언트가 직접 읽는 스크립트")
 */
public class MySQLScriptExecuteHandler extends MySQLNativeToolHandler<MySQLScriptExecuteSettings, MySQLCatalog, MySQLCatalog> {

    private static final String ARG_CHARACTER_SET = "--default-character-set"; //$NON-NLS-1$
    // SET NAMES or SET CHARACTER SET, as the dump tools write it too: /*!40101 SET NAMES utf8mb4 */;
    private static final Pattern CHARACTER_SET_STATEMENT = Pattern.compile(
        "^\\s*(/\\*!\\d*\\s*)?SET\\s+(NAMES|CHARACTER\\s+SET|CHARSET)\\s+(?!DEFAULT\\b)['\"]?\\w", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    private static final int MAX_STATEMENT_START = 200;
    private static final int CHECK_BUFFER_SIZE = 64 * 1024;
    // A client that doesn't know the option goes on with a warning: MySQL is going to remove it
    private static final String ARG_KEEP_COMMENTS = "--loose-comments"; //$NON-NLS-1$

    private boolean commentsKept;

    @Override
    public Collection<MySQLCatalog> getRunInfo(MySQLScriptExecuteSettings settings) {
        return settings.getDatabaseObjects();
    }

    @Override
    protected MySQLScriptExecuteSettings createTaskSettings(DBRRunnableContext context, DBTTask task) throws DBException {
        MySQLScriptExecuteSettings settings = new MySQLScriptExecuteSettings(task.getProject());
        boolean isImport = task.getType().getId().equals(MySQLTasks.TASK_DATABASE_RESTORE);
        settings.setImport(isImport);
        settings.loadSettings(context, new TaskPreferenceStore(task));

        return settings;
    }

    @Override
    protected boolean validateTaskParameters(DBTTask task, MySQLScriptExecuteSettings settings, Log log) {
        DBPDataSource dataSource = settings.getDataSourceContainer().getDataSource();
        if (settings.isImport() && dataSource != null && DBUtils.isReadOnly(dataSource)) {
            log.error(NLS.bind(ModelMessages.tasks_restore_readonly_message, dataSource.getName()));
            return false;
        }
        return true;
    }

    @Override
    protected List<String> getCommandLine(MySQLScriptExecuteSettings settings, MySQLCatalog arg) throws IOException {
        List<String> cmd = super.getCommandLine(settings, arg);
        if (settings.isVerbose()) {
            cmd.add("-v");
        }
        if (settings.isForeignKeyCheckDisabled()) {
            cmd.add("--init-command=SET SESSION FOREIGN_KEY_CHECKS=0;");
        }
        cmd.add(arg.getName());
        return cmd;
    }

    @Override
    public void fillProcessParameters(MySQLScriptExecuteSettings settings, MySQLCatalog arg, List<String> cmd) throws IOException {
        File dumpBinary = MySQLUtils.getClientExecutablePath(settings);
        String dumpPath = dumpBinary.getAbsolutePath();
        cmd.add(dumpPath);
        if (settings.getLogLevel() == MySQLScriptExecuteSettings.LogLevel.Debug) {
            cmd.add("--debug-info"); //$NON-NLS-1$
        }
        if (settings.isNoBeep()) {
            cmd.add("--no-beep"); //$NON-NLS-1$
        }
        if (commentsKept) {
            cmd.add(ARG_KEEP_COMMENTS);
        }
        settings.addExtraCommandArgs(cmd);
    }

    @Override
    protected boolean isScriptInput() {
        return true;
    }

    @Override
    protected boolean isMergeProcessStreams() {
        return true;
    }

    @Override
    protected void startProcessHandler(
        DBRProgressMonitor monitor,
        DBTTask task,
        MySQLScriptExecuteSettings settings,
        MySQLCatalog arg,
        ProcessBuilder processBuilder,
        Process process,
        Log log
    ) throws IOException, DBException {
        Path inputFile = DBFUtils.resolvePathFromString(monitor, task.getProject(), settings.getInputFile());
        if (!Files.exists(inputFile)) {
            throw new IOException("File '" + inputFile + "' doesn't exist");
        }
        super.startProcessHandler(monitor, task, settings, arg, processBuilder, process, log);
        sendScript(monitor, task, inputFile, process, log);
    }

    @Override
    protected boolean doExecute(DBRProgressMonitor monitor, DBTTask task, MySQLScriptExecuteSettings settings, Log log)
        throws DBException, InterruptedException {
        Path inputFile = DBFUtils.resolvePathFromString(monitor, task.getProject(), settings.getInputFile());
        if (Files.exists(inputFile)) {
            // Before the client starts: nothing of a script that would be stored wrong may reach the server
            if (!settings.isImport() && !CommonUtils.notEmpty(settings.getExtraCommandArgs()).contains(ARG_CHARACTER_SET)) {
                monitor.subTask("Check the encoding of the script"); //$NON-NLS-1$
                try {
                    checkEncoding(monitor, inputFile);
                } catch (IOException e) {
                    throw new DBException("Can't run the script '" + inputFile + "': " + e.getMessage(), e);
                }
            }
            checkComments(monitor, inputFile, settings, log);
        }
        return super.doExecute(monitor, task, settings, log);
    }

    /**
     * Decides whether the client sends the comments. By itself it leaves them out, except that of MySQL since 8.1. If they can't be
     * sent for certain it is started as before, without any option about them: to turn them off would lose them with that one.
     */
    private void checkComments(
        @NotNull DBRProgressMonitor monitor,
        @NotNull Path file,
        @NotNull MySQLScriptExecuteSettings settings,
        @NotNull Log log
    ) throws InterruptedException {
        String arguments = CommonUtils.notEmpty(settings.getExtraCommandArgs());
        if (arguments.contains("comments")) { //$NON-NLS-1$
            // The user decided
            return;
        }
        String problem;
        if (!IOUtils.isLocalPath(file)) {
            problem = "the file is not on this computer and was not checked"; //$NON-NLS-1$
        } else {
            monitor.subTask("Check the comments of the script"); //$NON-NLS-1$
            try (InputStream stream = new CancelableStream(monitor, Files.newInputStream(file))) {
                MySQLCommentChecker checker = new MySQLCommentChecker(stream, arguments);
                checker.read();
                if (!checker.isCommentStored()) {
                    return;
                }
                problem = checker.getProblem();
            } catch (IOException | RuntimeException e) {
                if (monitor.isCanceled()) {
                    throw new InterruptedException();
                }
                log.debug("Can't check the comments of the script", e);
                problem = "the file could not be checked: " + e.getMessage(); //$NON-NLS-1$
            }
        }
        commentsKept = problem == null;
        if (problem != null) {
            log.info("Comments in the bodies of routines, triggers and events may not be kept: " + problem); //$NON-NLS-1$
        }
    }

    /**
     * Stops reading with an error when the task is canceled.
     */
    private static final class CancelableStream extends FilterInputStream {
        private final DBRProgressMonitor monitor;

        private CancelableStream(@NotNull DBRProgressMonitor monitor, @NotNull InputStream input) {
            super(input);
            this.monitor = monitor;
        }

        @Override
        public int read(@NotNull byte[] bytes, int offset, int length) throws IOException {
            if (monitor.isCanceled()) {
                throw new InterruptedIOException();
            }
            return super.read(bytes, offset, length);
        }
    }

    /**
     * Refuses a script whose bytes the client would send in the wrong character set: UTF-16, or bytes that are not UTF-8
     * (the client's own character set) in a file that did not name its character set before them. Which one they are in
     * could only be guessed: a few bytes of a binary column read as Korean, too.
     */
    private static void checkEncoding(@NotNull DBRProgressMonitor monitor, @NotNull Path file) throws IOException, InterruptedException {
        long invalid;
        try (InputStream stream = Files.newInputStream(file)) {
            invalid = findInvalidUtf8(monitor, stream);
        }
        if (invalid < 0) {
            return;
        }
        try (InputStream stream = new BufferedInputStream(Files.newInputStream(file))) {
            if (invalid == 0) {
                int first = stream.read();
                int second = stream.read();
                if (first == 0xFF && second == 0xFE || first == 0xFE && second == 0xFF) {
                    throw new IOException("the client can't read UTF-16. Save the file as UTF-8"); //$NON-NLS-1$
                }
            } else if (isCharacterSetNamed(stream, invalid)) {
                return;
            }
        }
        throw new IOException("it is not UTF-8 text and does not name its character set. Save it as UTF-8, or start it with SET NAMES " //$NON-NLS-1$
            + "and the character set of the file"); //$NON-NLS-1$
    }

    /**
     * Position of the first byte that is not UTF-8 text, or -1. A dump can be larger than the memory.
     */
    private static long findInvalidUtf8(@NotNull DBRProgressMonitor monitor, @NotNull InputStream stream)
        throws IOException, InterruptedException {
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder();
        ByteBuffer bytes = ByteBuffer.allocate(CHECK_BUFFER_SIZE);
        CharBuffer chars = CharBuffer.allocate(CHECK_BUFFER_SIZE);
        long checked = 0;
        for (boolean end = false; !end; ) {
            if (monitor.isCanceled()) {
                // Of a file checked only in part nothing is known
                throw new InterruptedException();
            }
            int count = stream.read(bytes.array(), bytes.position(), bytes.remaining());
            end = count < 0;
            bytes.position(bytes.position() + Math.max(count, 0)).flip();
            CoderResult result = decoder.decode(bytes, chars.clear(), end);
            checked += bytes.position();
            if (result.isError()) {
                return checked;
            }
            bytes.compact();
        }
        return -1;
    }

    /**
     * Whether a line of the first {@code length} bytes is a statement that sets the character set of the text after it.
     */
    private static boolean isCharacterSetNamed(@NotNull InputStream stream, long length) throws IOException {
        StringBuilder line = new StringBuilder();
        for (long i = 0; i < length; i++) {
            int b = stream.read();
            if (b == '\n' || b < 0) {
                if (CHARACTER_SET_STATEMENT.matcher(line).find()) {
                    return true;
                }
                line.setLength(0);
            } else if (line.length() < MAX_STATEMENT_START) {
                line.append((char) b);
            }
        }
        return CHARACTER_SET_STATEMENT.matcher(line).find();
    }
}
