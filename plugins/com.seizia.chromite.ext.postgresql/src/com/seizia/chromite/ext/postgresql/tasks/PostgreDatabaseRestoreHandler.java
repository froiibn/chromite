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
package com.seizia.chromite.ext.postgresql.tasks;

import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.internal.PostgreSQLMessages;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.fs.DBFUtils;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.DBRRunnableContext;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.task.DBTTask;
import com.seizia.chromite.registry.task.TaskPreferenceStore;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * Restores a backup with psql or pg_restore.
 *
 * 변경 이력:
 * - 2026-12-29 Chromite: 백업 파일을 알려 줌({@link #getScriptFile}). 실행 중에 바뀐 파일은 실패로 끝난다 (작업 1283,
 *   docs/chromite/swing-backup-restore.md "실행 중에 바뀐 스크립트")
 * - 2026-12-29 Chromite: 종료 코드 1은 실패로 끝남({@link RestoreErrorsException}). 저장한 작업과 예약 실행은 경고 알림만 띄우고 성공으로
 *   끝났다 (작업 1297, docs/chromite/swing-backup-restore.md "종료 코드 1")
 */
public class PostgreDatabaseRestoreHandler extends PostgreNativeToolHandler<PostgreDatabaseRestoreSettings, DBSObject, PostgreDatabaseRestoreInfo> {

    private boolean errorsReported;

    @Override
    public Collection<PostgreDatabaseRestoreInfo> getRunInfo(PostgreDatabaseRestoreSettings settings) {
        return Collections.singletonList(settings.getRestoreInfo());
    }

    @Override
    protected PostgreDatabaseRestoreSettings createTaskSettings(DBRRunnableContext context, DBTTask task) throws DBException {
        PostgreDatabaseRestoreSettings settings = new PostgreDatabaseRestoreSettings(task.getProject());
        settings.loadSettings(context, new TaskPreferenceStore(task));

        return settings;
    }

    @Override
    protected boolean validateTaskParameters(DBTTask task, PostgreDatabaseRestoreSettings settings, Log log) {
        if (task.getType().getId().equals(PostgreSQLTasks.TASK_DATABASE_BACKUP)) {
            final File dir = new File(settings.getOutputFilePattern());
            if (!dir.exists()) {
                if (!dir.mkdirs()) {
                    log.error("Can't create directory '" + dir.getAbsolutePath() + "'");
                    return false;
                }
            }
        } else if (task.getType().getId().equals(PostgreSQLTasks.TASK_DATABASE_RESTORE)) {
            DBPDataSource dataSource = settings.getDataSourceContainer().getDataSource();
            if (dataSource != null && DBUtils.isReadOnly(settings.getDataSourceContainer().getDataSource())) {
                log.error(NLS.bind(ModelMessages.tasks_restore_readonly_message, dataSource.getName()));
                return false; 
            }
        }
        return true;
    }

    @Override
    protected boolean needsModelRefresh() {
        return true;
    }

    @Override
    public boolean isVerbose() {
        return true;
    }

    @Override
    public void fillProcessParameters(
        PostgreDatabaseRestoreSettings settings,
        PostgreDatabaseRestoreInfo arg,
        List<String> cmd
    ) throws IOException {
        super.fillProcessParameters(settings, arg, cmd);

        // only supported by pg_restore
        if (settings.getFormat() != PostgreBackupRestoreSettings.ExportFormat.PLAIN) {
            if (settings.isCleanFirst()) {
                cmd.add("--clean");
            }
            if (settings.isNoOwner()) {
                cmd.add("--no-owner");
            }
            if (settings.isCreateDatabase()) {
                cmd.add("--create");
            }
        }
    }

    @Override
    protected boolean isExportWizard() {
        return false;
    }

    @Override
    protected List<String> getCommandLine(PostgreDatabaseRestoreSettings settings, PostgreDatabaseRestoreInfo arg) throws IOException {
        List<String> cmd = new ArrayList<>();
        fillProcessParameters(settings, arg, cmd);

        if (settings.getFormat() != PostgreBackupRestoreSettings.ExportFormat.PLAIN) {
            cmd.add("--format=" + settings.getFormat().getId());
        }
        cmd.add("--dbname=" + settings.getRestoreInfo().getDatabase()); // database name here can be used without quotes

        if (settings.getFormat() == PostgreBackupRestoreSettings.ExportFormat.PLAIN) {
            if (!isUseStreamTransfer(settings.getInputFile())) {
                cmd.add("--file=" + settings.getInputFile());
            }
        } else {
            if (!isUseStreamTransfer(settings.getInputFile()) ||
                settings.getFormat() == PostgreBackupRestoreSettings.ExportFormat.DIRECTORY
            ) {
                cmd.add(settings.getInputFile());
            }
        }

        return cmd;
    }

    @Override
    protected String getScriptFile(@NotNull PostgreDatabaseRestoreSettings settings) {
        return settings.getInputFile();
    }

    @Override
    protected boolean isLogInputStream() {
        return false;
    }

    @Override
    protected boolean isMergeProcessStreams() {
        return false;
    }

    @Override
    protected void startProcessHandler(DBRProgressMonitor monitor, DBTTask task, PostgreDatabaseRestoreSettings settings, PostgreDatabaseRestoreInfo arg, ProcessBuilder processBuilder, Process process, Log log) throws IOException, DBException {
        final Path inputFile = DBFUtils.resolvePathFromString(monitor, task.getProject(), settings.getInputFile());
        if (!Files.exists(inputFile)) {
            throw new IOException("File '" + inputFile + "' doesn't exist");
        }
        super.startProcessHandler(monitor, task, settings, arg, processBuilder, process, log);
        if (isUseStreamTransfer(inputFile.toUri().toString()) && settings.getFormat() != PostgreBackupRestoreSettings.ExportFormat.DIRECTORY) {
            new BinaryFileTransformerJob(monitor, task, inputFile, process.getOutputStream(), log).start();
        }
    }

    @Override
    public void validateErrorCode(int exitCode) throws IOException {
        if (exitCode == 1) {
            errorsReported = true;
        } else {
            super.validateErrorCode(exitCode);
        }
    }

    @Override
    protected boolean doExecute(
        DBRProgressMonitor monitor,
        DBTTask task,
        PostgreDatabaseRestoreSettings settings,
        Log log
    ) throws DBException, InterruptedException {
        boolean success = super.doExecute(monitor, task, settings, log);
        if (errorsReported) {
            // Only now: the objects that were restored are shown by the refresh at the end of the run
            throw new RestoreErrorsException(settings);
        }
        return success;
    }

    /**
     * The tool ended with exit code 1. psql does so for an error of its own (a file it can't open, a wrong option), pg_restore
     * for any error: a login that failed as well as one object of many. The code doesn't tell how much was restored.
     */
    public static class RestoreErrorsException extends DBException {
        private RestoreErrorsException(@NotNull PostgreDatabaseRestoreSettings settings) {
            super(describe(settings));
        }

        @NotNull
        private static String describe(@NotNull PostgreDatabaseRestoreSettings settings) {
            boolean psql = settings.getFormat() == PostgreBackupRestoreSettings.ExportFormat.PLAIN;
            String message = NLS.bind(PostgreSQLMessages.restore_errors_reported, psql ? "psql" : "pg_restore"); //$NON-NLS-1$ //$NON-NLS-2$
            return psql || !settings.isCleanFirst() ? message : message + "\n" + PostgreSQLMessages.restore_errors_clean; //$NON-NLS-1$
        }
    }

}
