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

package com.seizia.chromite.model.impl.auth;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.preferences.ConfirmedShellCommandsStore;
import com.seizia.chromite.model.runtime.DBRProcessDescriptor;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.DBRShellCommand;
import com.seizia.chromite.model.runtime.DBRShellCommandLine;
import com.seizia.chromite.runtime.IVariableResolver;
import com.seizia.chromite.runtime.ui.UIServiceShellCommands;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

/**
 * Auth model that obtains the database password by running a shell command at connect time.
 *
 * The username is stored like the native model; the command is stored as an auth property.
 * No password is ever persisted - it is resolved on each connect from the command's stdout.
 *
 * 변경 이력:
 * - 2026-11-07 명령 승인: 승인 서비스가 없으면 승인 없이 실행하던 것을 {@link UIServiceShellCommands#validate}로 바꿔
 *   실행하지 않게 함(fail closed), 승인을 연결 범위로 기억, 승인 대화상자 문구를 ModelMessages로 옮김
 *   (docs/chromite/shell-command-approval.md)
 * - 2026-12-29 저장된 글과 풀린 인수를 함께 승인받음. 전에는 풀린 글이 승인 기록에 남았다: 그 항목을 지운다
 *   (작업 1176, docs/chromite/shell-command-approval.md "변수")
 */
public class AuthModelDatabaseShellCommand<CREDENTIALS extends AuthModelDatabaseShellCommandCredentials>
    extends AuthModelDatabaseNative<CREDENTIALS> {

    public static final String ID = "shell_command";

    @NotNull
    @Override
    public CREDENTIALS createCredentials() {
        return (CREDENTIALS) new AuthModelDatabaseShellCommandCredentials();
    }

    @NotNull
    @Override
    public CREDENTIALS loadCredentials(@NotNull DBPDataSourceContainer dataSource, @NotNull DBPConnectionConfiguration configuration) {
        CREDENTIALS credentials = super.loadCredentials(dataSource, configuration);
        credentials.setCommand(configuration.getAuthProperty(AuthModelDatabaseShellCommandCredentials.PROP_COMMAND));
        credentials.setWorkingDirectory(configuration.getAuthProperty(AuthModelDatabaseShellCommandCredentials.PROP_WORKING_DIR));
        credentials.setCommandTimeoutMs(CommonUtils.toInt(
            configuration.getAuthProperty(AuthModelDatabaseShellCommandCredentials.PROP_TIMEOUT),
            AuthModelDatabaseShellCommandCredentials.DEFAULT_TIMEOUT_MS));
        return credentials;
    }

    @Override
    public void saveCredentials(
        @NotNull DBPDataSourceContainer dataSource,
        @NotNull DBPConnectionConfiguration configuration,
        @NotNull CREDENTIALS credentials
    ) {
        configuration.setAuthProperty(AuthModelDatabaseShellCommandCredentials.PROP_COMMAND, credentials.getCommand());
        configuration.setAuthProperty(AuthModelDatabaseShellCommandCredentials.PROP_WORKING_DIR, credentials.getWorkingDirectory());
        configuration.setAuthProperty(AuthModelDatabaseShellCommandCredentials.PROP_TIMEOUT,
            String.valueOf(credentials.getCommandTimeoutMs()));
        // Password is produced at runtime, never persisted
        credentials.setUserPassword(null);
        super.saveCredentials(dataSource, configuration, credentials);
    }

    @NotNull
    @Override
    public Object initAuthentication(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSource dataSource,
        @NotNull CREDENTIALS credentials,
        @NotNull DBPConnectionConfiguration configuration,
        @NotNull Properties connProps
    ) throws DBException {
        credentials.setUserPassword(resolvePassword(monitor, dataSource.getContainer(), credentials));
        return super.initAuthentication(monitor, dataSource, credentials, configuration, connProps);
    }

    // Password field is not entered manually - it comes from the command output
    @Override
    public boolean isUserPasswordApplicable() {
        return false;
    }

    @NotNull
    private String resolvePassword(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @NotNull CREDENTIALS credentials
    ) throws DBException {
        String commandLine = credentials.getCommand();
        if (CommonUtils.isEmptyTrimmed(commandLine)) {
            throw new DBException("Password command is not configured");
        }

        monitor.subTask("Resolve password from shell command");
        DBRShellCommand command = new DBRShellCommand(commandLine);
        command.setEnabled(true);
        command.setWaitProcessFinish(true);
        command.setWorkingDirectory(credentials.getWorkingDirectory());
        Map<String, String> approvalContext = new LinkedHashMap<>();
        approvalContext.put(ModelMessages.model_shell_command_context_project, container.getProject().getName());
        approvalContext.put(ModelMessages.model_shell_command_context_connection, container.getName());
        approvalContext.put(ModelMessages.model_shell_command_context_event, ModelMessages.model_shell_command_event_password);
        IVariableResolver variables = container.getVariablesResolver(true);
        String approvalScope = UIServiceShellCommands.getConnectionScope(container);
        DBRShellCommandLine resolvedCommand = new DBRShellCommandLine(command, variables);
        if (approvalScope != null && resolvedCommand.hasVariables()) {
            DBRShellCommand writtenOut = new DBRShellCommand(GeneralUtils.replaceVariables(commandLine, variables));
            writtenOut.setWorkingDirectory(command.getWorkingDirectory());
            ConfirmedShellCommandsStore.getInstance().forgetWrittenOut(approvalScope, writtenOut);
        }
        UIServiceShellCommands.validate(resolvedCommand, approvalScope, approvalContext);
        DBRProcessDescriptor processDescriptor = new DBRProcessDescriptor(resolvedCommand);
        try {
            processDescriptor.execute();
            int exitCode = processDescriptor.waitFor(credentials.getCommandTimeoutMs());
            String output = CommonUtils.notEmpty(processDescriptor.dumpOutput());
            if (exitCode != 0) {
                String errors = CommonUtils.notEmpty(processDescriptor.dumpErrors()).trim();
                throw new DBException("Password command exited with code " + exitCode +
                    (errors.isEmpty() ? "" : ": " + errors));
            }
            String password = output.replace("\r", "");
            int newline = password.indexOf('\n');
            if (newline >= 0) {
                password = password.substring(0, newline);
            }
            password = password.trim();
            if (password.isEmpty()) {
                throw new DBException("Password command returned empty output");
            }
            return password;
        } finally {
            if (processDescriptor.isRunning()) {
                processDescriptor.terminate();
            }
        }
    }
}
