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

import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.runtime.ServiceRegistry;
import com.seizia.chromite.runtime.ui.UIServiceShellCommands;
import com.seizia.chromite.utils.RuntimeUtils;
import com.seizia.chromite.junit.ChromiteUnitTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 변경 이력:
 * - 2026-11-07 승인 범위 인자와 이벤트 문구에 맞춤. 승인 서비스가 없을 때 실행하던 것을 거부로 바꾼 동작에 맞춰
 *   {@code commandResolvesPasswordWithoutUiService}를 {@code commandIsRefusedWithoutUiService}로 바꿈
 *   (docs/chromite/shell-command-approval.md)
 * - 2026-12-29 서비스가 풀린 명령을 받는 계약에 맞춤 (작업 1176, docs/chromite/shell-command-approval.md "변수")
 */
public class AuthModelDatabaseShellCommandTest extends ChromiteUnitTest {
    @TempDir
    Path workingDirectory;

    private final AuthModelDatabaseShellCommand<AuthModelDatabaseShellCommandCredentials> authModel =
        new AuthModelDatabaseShellCommand<>();
    private final DBPConnectionConfiguration configuration = new DBPConnectionConfiguration();
    private final Properties connectionProperties = new Properties();
    private DBPDataSource dataSource;
    private DBPDataSourceContainer container;
    private UIServiceShellCommands shellCommandsService;
    private ServiceRegistry serviceRegistry;
    private Field registryInstanceField;
    private Object originalRegistry;

    @BeforeEach
    public void setUp() throws Exception {
        shellCommandsService = mock(UIServiceShellCommands.class);
        serviceRegistry = mock(ServiceRegistry.class);
        when(serviceRegistry.getService(UIServiceShellCommands.class)).thenReturn(shellCommandsService);
        // Substitute the UI service in the headless test application and restore the registry after each test.
        registryInstanceField = ServiceRegistry.class.getDeclaredField("instance");
        registryInstanceField.setAccessible(true);
        originalRegistry = registryInstanceField.get(null);
        registryInstanceField.set(null, serviceRegistry);

        dataSource = mock(DBPDataSource.class);
        container = mock(DBPDataSourceContainer.class);
        DBPProject project = mock(DBPProject.class);
        when(dataSource.getContainer()).thenReturn(container);
        when(container.getDriver()).thenReturn(mock(DBPDriver.class));
        when(container.getProject()).thenReturn(project);
        when(container.getName()).thenReturn("Test connection");
        when(project.getName()).thenReturn("Test project");
        configuration.setUserName("test-user");
        configuration.setAuthProperty(
            AuthModelDatabaseShellCommandCredentials.PROP_WORKING_DIR, workingDirectory.toString());
    }

    @AfterEach
    public void tearDown() throws Exception {
        registryInstanceField.set(null, originalRegistry);
    }

    @Test
    public void rejectedCommandDoesNotExecute() throws Exception {
        Path marker = workingDirectory.resolve("command-executed");
        String command = (RuntimeUtils.isWindows() ? "cmd /c " : "") + "mkdir \"" + marker + "\"";
        configuration.setAuthProperty(AuthModelDatabaseShellCommandCredentials.PROP_COMMAND, command);
        var credentials = authModel.loadCredentials(container, configuration);
        DBException rejection = new DBException("Command execution declined");
        doThrow(rejection).when(shellCommandsService).validateByUser(any(), any(), anyMap());

        DBException error = assertThrows(DBException.class, () ->
            authModel.initAuthentication(monitor, dataSource, credentials, configuration, connectionProperties));

        assertFalse(Files.exists(marker), "Declined password command must not execute");
        assertSame(rejection, error);
        assertNull(credentials.getUserPassword());
        assertFalse(connectionProperties.containsKey(DBConstants.DATA_SOURCE_PROPERTY_PASSWORD));
    }

    @Test
    public void approvedCommandResolvesPassword() throws Exception {
        String command = RuntimeUtils.isWindows() ? "cmd /c echo test-password" : "/bin/echo test-password";
        configuration.setAuthProperty(AuthModelDatabaseShellCommandCredentials.PROP_COMMAND, command);
        var credentials = authModel.loadCredentials(container, configuration);

        authModel.initAuthentication(monitor, dataSource, credentials, configuration, connectionProperties);

        verify(shellCommandsService).validateByUser(argThat(shellCommand ->
            command.equals(shellCommand.getCommand().getCommand())
                && workingDirectory.toString().equals(shellCommand.getCommand().getWorkingDirectory())
                && shellCommand.getCommand().isEnabled()
                && shellCommand.getCommand().isWaitProcessFinish()), isNull(), eq(Map.of(
                    ModelMessages.model_shell_command_context_project, "Test project",
                    ModelMessages.model_shell_command_context_connection, "Test connection",
                    ModelMessages.model_shell_command_context_event, ModelMessages.model_shell_command_event_password
                )));
        assertEquals("test-password", credentials.getUserPassword());
        assertEquals("test-password", connectionProperties.getProperty(DBConstants.DATA_SOURCE_PROPERTY_PASSWORD));
        assertEquals("test-user", connectionProperties.getProperty(DBConstants.DATA_SOURCE_PROPERTY_USER));
    }

    @Test
    public void commandIsRefusedWithoutUiService() throws Exception {
        when(serviceRegistry.getService(UIServiceShellCommands.class)).thenReturn(null);
        Path marker = workingDirectory.resolve("command-executed");
        String command = (RuntimeUtils.isWindows() ? "cmd /c " : "") + "mkdir \"" + marker + "\"";
        configuration.setAuthProperty(AuthModelDatabaseShellCommandCredentials.PROP_COMMAND, command);
        var credentials = authModel.loadCredentials(container, configuration);

        assertThrows(DBException.class, () ->
            authModel.initAuthentication(monitor, dataSource, credentials, configuration, connectionProperties));

        assertFalse(Files.exists(marker), "Without an approval service the password command must not execute");
        assertNull(credentials.getUserPassword());
        assertFalse(connectionProperties.containsKey(DBConstants.DATA_SOURCE_PROPERTY_PASSWORD));
        verifyNoInteractions(shellCommandsService);
    }

    @Test
    public void missingCommandDoesNotRequestApproval() {
        var credentials = authModel.loadCredentials(container, configuration);

        DBException error = assertThrows(DBException.class, () ->
            authModel.initAuthentication(monitor, dataSource, credentials, configuration, connectionProperties));

        assertEquals("Password command is not configured", error.getMessage());
        verifyNoInteractions(shellCommandsService);
    }
}
