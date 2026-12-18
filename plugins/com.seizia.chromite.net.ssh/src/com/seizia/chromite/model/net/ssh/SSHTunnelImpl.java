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
package com.seizia.chromite.model.net.ssh;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.exec.DBCInvalidatePhase;
import com.seizia.chromite.model.net.DBWHandlerConfiguration;
import com.seizia.chromite.model.net.DBWTunnel;
import com.seizia.chromite.model.net.DBWUtils;
import com.seizia.chromite.model.net.ssh.config.SSHAuthConfiguration;
import com.seizia.chromite.model.net.ssh.config.SSHHostConfiguration;
import com.seizia.chromite.model.net.ssh.config.SSHPortForwardConfiguration;
import com.seizia.chromite.model.net.ssh.registry.SSHSessionControllerDescriptor;
import com.seizia.chromite.model.net.ssh.registry.SSHSessionControllerRegistry;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * SSH tunnel
 *
 * 설계(Chromite): 로컬 포트 포워드는 설정이 비어 있으면 루프백(127.0.0.1)에서만 듣는다(설정 화면의 설명과 점프 서버 포워드와 같음).
 *
 * 변경 이력:
 * - 2026-11-06 비어 있는 {@code localHost}를 127.0.0.1로 바꿈. 빈 값은 JSch가 0.0.0.0(모든 인터페이스)으로 듣게 하고
 *   ({@code com.jcraft.jsch.PortWatcher.normalize}), 빈 포트 시험도 모든 인터페이스에서 했다
 *   (docs/chromite/swing-conn-advanced.md "SSH 터널의 로컬 주소")
 * - 2026-12-16 점프 서버 사슬의 뒤 서버에서 실패하면 앞 서버 세션을 놓음. 연결이 실패하면 closeTunnel은 세션이 없어 아무것도 놓지 않아,
 *   연결되지 않은 연결이 점프 서버 세션을 쥔 채 남았다(결함 435, docs/chromite/swing-conn-advanced.md "SSH 터널을 열다 실패할 때")
 * - 2026-12-16 {@link #getRequiredCredentials}: "비밀번호 저장"이 켜져 있어도 저장된 비밀번호·암호 문구가 비면 묻는다. 연결은 이제
 *   저장 여부와 관계없이 이 메서드에 묻는다(결함 436, docs/chromite/swing-conn-advanced.md "SSH 터널 비밀번호를 물을 때")
 * - 2026-12-19 {@link #getRequiredCredentials}의 점프 서버 TODO 해소: 연결이 점프 서버마다 그 서버 설정을 자기 서버 자리에 넣어 이
 *   메서드에 묻는다(결함 440, docs/chromite/swing-conn-advanced.md "SSH 터널 비밀번호를 물을 때")
 */
public class SSHTunnelImpl implements DBWTunnel {

    private static final Log log = Log.getLog(SSHTunnelImpl.class);
    private static final String DEF_IMPLEMENTATION = "sshj";

    private DBWHandlerConfiguration configuration;
    private SSHSessionController controller;
    private SSHSession session;
    private final List<Runnable> listeners = new ArrayList<>();

    @Nullable
    @Override
    public SSHSession getImplementation() {
        return session;
    }

    @Override
    public void addCloseListener(@NotNull Runnable listener) {
        this.listeners.add(listener);
    }

    @NotNull
    @Override
    public DBPConnectionConfiguration initializeHandler(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBWHandlerConfiguration configuration,
        @NotNull DBPConnectionConfiguration connectionInfo
    ) throws DBException {
        this.configuration = configuration;

        String implId = configuration.getStringProperty(SSHConstants.PROP_IMPLEMENTATION);
        if (CommonUtils.isEmpty(implId)) {
            // Backward compatibility
            implId = DEF_IMPLEMENTATION;
        }

        SSHSessionControllerDescriptor descriptor = SSHSessionControllerRegistry.getInstance().getDescriptor(implId);
        if (descriptor == null) {
            descriptor = SSHSessionControllerRegistry.getInstance().getDescriptor(DEF_IMPLEMENTATION);
        }
        if (descriptor == null) {
            throw new DBException("Can't find SSH tunnel implementation '" + implId + "'");
        }

        try {
            controller = descriptor.getInstance();
        } catch (DBException e) {
            throw new DBException("Can't create SSH tunnel implementation '" + implId + "'", e);
        }

        return initTunnel(monitor, configuration, connectionInfo, controller);
    }

    @Override
    public boolean matchesParameters(@NotNull String host, int port) {
        if (host.equals(configuration.getStringProperty(DBWHandlerConfiguration.PROP_HOST))) {
            int sshPort = configuration.getIntProperty(DBWHandlerConfiguration.PROP_PORT);
            return sshPort == port;
        }
        return false;
    }

    @NotNull
    @Override
    public AuthCredentials getRequiredCredentials(@NotNull DBWHandlerConfiguration configuration) throws DBException {
        if (!configuration.isEnabled() || !configuration.isSecured()) {
            return AuthCredentials.NONE;
        }

        // The handler's own server. The connection asks for each jump server too, giving it here in the place of the
        // handler's own server (DataSourceDescriptor.askForJumpServerPasswords)
        final SSHHostConfiguration[] hosts = SSHUtils.loadHostConfigurations(configuration, false);
        final SSHHostConfiguration host = hosts[hosts.length - 1];

        return switch (host.auth()) {
            // A saved but empty password or passphrase is asked like an unsaved one: SSHJ does not even try password
            // login without a value, and the connect then failed without a question
            case SSHAuthConfiguration.WithPassword password when password.savePassword() && password.password() != null ->
                AuthCredentials.NONE;
            case SSHAuthConfiguration.KeyFile key ->
                SSHUtils.isKeyFileEncrypted(key.path()) ? AuthCredentials.PASSWORD : AuthCredentials.NONE;
            case SSHAuthConfiguration.KeyData key ->
                SSHUtils.isKeyEncrypted(key.data()) ? AuthCredentials.PASSWORD : AuthCredentials.NONE;
            case SSHAuthConfiguration.Agent ignored -> AuthCredentials.NONE;
            default -> AuthCredentials.CREDENTIALS;
        };
    }

    @Override
    public void invalidateHandler(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSource dataSource,
        @NotNull DBCInvalidatePhase phase
    ) throws DBException {
        if (session == null) {
            return;
        }
        try {
            monitor.subTask("Invalidate SSH tunnel");
            controller.invalidate(
                monitor,
                session,
                phase,
                configuration,
                dataSource.getContainer().getPreferenceStore().getInt(ModelPreferences.CONNECTION_VALIDATION_TIMEOUT)
            );
        } catch (DBException e) {
            log.debug("Error invalidating SSH tunnel. Closing.", e);
            try {
                closeTunnel(monitor);
            } catch (Exception e1) {
                log.error("Error closing broken tunnel", e1);
            }
            throw new DBException("Error invalidating SSH tunnel", e);
        } finally {
            monitor.done();
        }
    }

    @Override
    public void closeTunnel(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (session != null) {
            try {
                controller.release(monitor, session, configuration, getReleaseTimeout());
            } catch (DBException e) {
                log.debug("Error releasing SSH session controller", e);
            }
        }
        for (Runnable listener : this.listeners) {
            listener.run();
        }
        this.listeners.clear();
    }

    @NotNull
    @Override
    public DBPDataSourceContainer[] getDependentDataSources() {
        return controller.getDependentDataSources(session);
    }

    @NotNull
    private DBPConnectionConfiguration initTunnel(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBWHandlerConfiguration configuration,
        @NotNull DBPConnectionConfiguration connectionInfo,
        @NotNull SSHSessionController controller
    ) throws DBException {
        final SSHHostConfiguration[] hosts = SSHUtils.loadHostConfigurations(configuration, true);
        final SSHPortForwardConfiguration portForward = loadPortForwardConfiguration(configuration, connectionInfo);
        final SSHSession[] sessions = new SSHSession[hosts.length];

        for (int index = 0; index < hosts.length; index++) {
            try {
                sessions[index] = controller.acquireSession(
                    monitor,
                    configuration,
                    hosts[index],
                    index != 0 ? sessions[index - 1] : null,
                    index == hosts.length - 1 ? portForward : null
                );
            } catch (Exception e) {
                // The failed hop gave back what it opened itself. Release the hops before it: the connect fails, so
                // closeTunnel will not (no session yet). Releasing the last acquired hop releases the whole chain.
                if (index != 0) {
                    releaseAfterFailure(monitor, controller, sessions[index - 1], e);
                }
                throw e;
            }
        }

        session = sessions[sessions.length - 1];

        connectionInfo = new DBPConnectionConfiguration(connectionInfo);
        DBWUtils.updateConfigWithTunnelInfo(configuration, connectionInfo, portForward.localHost(), portForward.localPort());
        return connectionInfo;
    }

    private void releaseAfterFailure(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SSHSessionController controller,
        @NotNull SSHSession session,
        @NotNull Exception failure
    ) {
        // A canceled connect interrupts this thread; the cleanup must still close the sockets
        boolean interrupted = Thread.interrupted();
        try {
            controller.release(monitor, session, configuration, getReleaseTimeout());
        } catch (Exception e) {
            failure.addSuppressed(e);
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private int getReleaseTimeout() {
        DBPDataSourceContainer container = configuration.getDataSource();
        return container != null
            ? container.getPreferenceStore().getInt(ModelPreferences.CONNECTION_VALIDATION_TIMEOUT)
            : 0;
    }

    @Nullable
    public SSHSessionController getController() {
        return controller;
    }

    @NotNull
    private static SSHPortForwardConfiguration loadPortForwardConfiguration(
        @NotNull DBWHandlerConfiguration configuration,
        @NotNull DBPConnectionConfiguration connectionInfo
    ) {
        String sshLocalHost = CommonUtils.toString(configuration.getProperty(SSHConstants.PROP_LOCAL_HOST));
        if (CommonUtils.isEmpty(sshLocalHost)) {
            // Loopback only, like the jump server forwards: JSch listens on all interfaces for an empty address
            sshLocalHost = DBConstants.HOST_LOCALHOST_IP;
        }

        int sshLocalPort = configuration.getIntProperty(SSHConstants.PROP_LOCAL_PORT);
        if (sshLocalPort == 0) {
            sshLocalPort = SSHUtils.findFreePort(sshLocalHost);
        }

        String sshRemoteHost = CommonUtils.toString(configuration.getProperty(SSHConstants.PROP_REMOTE_HOST));
        if (CommonUtils.isEmpty(sshRemoteHost)) {
            sshRemoteHost = CommonUtils.notEmpty(connectionInfo.getHostName());
        }

        int sshRemotePort = configuration.getIntProperty(SSHConstants.PROP_REMOTE_PORT);
        if (sshRemotePort == 0 && configuration.getDriver() != null) {
            sshRemotePort = CommonUtils.toInt(connectionInfo.getHostPort());
        }

        return new SSHPortForwardConfiguration(sshLocalHost, sshLocalPort, sshRemoteHost, sshRemotePort);
    }
}
