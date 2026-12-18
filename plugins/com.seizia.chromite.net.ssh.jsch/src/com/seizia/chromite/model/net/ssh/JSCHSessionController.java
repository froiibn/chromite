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

import com.jcraft.jsch.*;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.net.DBWHandlerConfiguration;
import com.seizia.chromite.model.net.ssh.config.SSHAuthConfiguration;
import com.seizia.chromite.model.net.ssh.config.SSHHostConfiguration;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.SecurityUtils;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.regex.Pattern;

/**
 * JSch SSH sessions.
 *
 * 변경 이력:
 * - 2026-11-08 호스트 키 별칭을 키 이름({@link SSHHostConfiguration#hostKeyHostname})으로: 점프 서버 뒤 서버가 모두
 *   {@code 127.0.0.1}로 확인되던 것을 고침(후속 29 a)
 * - 2026-12-19 취소하면 연결 중인 소켓을 닫아 바로 끝냄: JSch는 막힌 소켓 읽기에서 인터럽트를 보지 않아, 응답하지 않는 서버에서
 *   취소가 연결 시간 제한까지 기다렸다(결함 446, docs/chromite/swing-conn-advanced.md "SSH 터널을 열다 실패할 때")
 * - 2026-12-19 호스트 키 별칭을 OpenSSH의 known_hosts 이름으로(22가 아닌 포트는 {@code [호스트]:포트}): JSch는 별칭이 있으면 포트를
 *   붙이지 않아, 22가 아닌 포트의 서버는 OpenSSH·SSHJ가 쓴 줄과 맞지 않아 다시 묻고(아니요면 "reject HostKey") 포트 없는 줄을
 *   썼다(결함 450, docs/chromite/swing-conn-advanced.md "SSH 호스트 키 확인")
 */
public class JSCHSessionController extends AbstractSessionController<JSCHSession> {
    private static final Log log = Log.getLog(JSCHSessionController.class);

    public JSCHSessionController() {
        JSch.setLogger(new JschLogger());
    }

    @NotNull
    @Override
    protected JSCHSession createSession() {
        return new JSCHSession(this);
    }

    @NotNull
    protected Session createNewSession(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBWHandlerConfiguration configuration,
        @NotNull SSHHostConfiguration destination
    ) throws DBException {
        final JSch jsch = new JSch();
        final SSHAuthConfiguration auth = destination.auth();

        if (auth instanceof SSHAuthConfiguration.Password) {
            log.debug("SSHSessionController: Using password authentication");
        } else if (auth instanceof SSHAuthConfiguration.KeyFile key) {
            log.debug("SSHSessionController: Using public key authentication");
            try {
                addIdentityKeyFile(jsch, monitor, configuration.getDataSource(), Path.of(key.path()), key.password());
            } catch (Exception e) {
                throw new DBException("Error adding identity key", e);
            }
        } else if (auth instanceof SSHAuthConfiguration.KeyData key) {
            log.debug("SSHSessionController: Using public key authentication");
            try {
                addIdentityKeyValue(jsch, key.data(), key.password());
            } catch (Exception e) {
                throw new DBException("Error adding identity key", e);
            }
        } else if (auth instanceof SSHAuthConfiguration.Agent(String authSockPath)) {
            log.debug("SSHSessionController: Using agent authentication");
            jsch.setIdentityRepository(createAgentIdentityRepository(authSockPath));
        }

        try {
            final Session session = jsch.getSession(
                destination.username(),
                destination.hostname(),
                destination.port()
            );

            UserInfo userInfo = null;
            JSCHUserInfoPromptProvider userInfoPromptProvider = GeneralUtils.adapt(this, JSCHUserInfoPromptProvider.class);
            if (userInfoPromptProvider != null) {
                userInfo = userInfoPromptProvider.createUserInfoPrompt(destination, session);
            }
            if (userInfo == null) {
                userInfo = new JschUserInfo(auth);
            }

            session.setUserInfo(userInfo);
            // A server behind a jump server is reached through a local forward; its key is known under its own name
            session.setHostKeyAlias(getKnownHostsName(destination));
            session.setServerAliveInterval(configuration.getIntProperty(SSHConstants.PROP_ALIVE_INTERVAL));
            final int connectTimeout = configuration.getIntProperty(
                SSHConstants.PROP_CONNECT_TIMEOUT,
                SSHConstants.DEFAULT_CONNECT_TIMEOUT);
            session.setTimeout(connectTimeout);
            final CancelableSocketFactory socketFactory = new CancelableSocketFactory(connectTimeout);
            session.setSocketFactory(socketFactory);
            setupHostKeyVerification(jsch, session, configuration);

            if (auth instanceof SSHAuthConfiguration.Password) {
                session.setConfig("PreferredAuthentications", "password,keyboard-interactive");
            } else {
                session.setConfig("PreferredAuthentications", "publickey,keyboard-interactive,password");
            }

            final Thread cancelWatcher = startCancelWatcher(monitor, socketFactory);
            try {
                session.connect();
            } finally {
                cancelWatcher.interrupt();
            }

            return session;
        } catch (JSchException e) {
            throw new DBException("Failed to open JSch tunnel", e);
        }
    }

    /**
     * The server's name in known_hosts as OpenSSH and SSHJ write it: {@code [host]:port}, or the bare host on port 22.
     * JSch adds the port itself only without a host key alias; with an alias it checks and writes the alias as it is.
     */
    @NotNull
    private static String getKnownHostsName(@NotNull SSHHostConfiguration destination) {
        return destination.hostKeyPort() == SSHConstants.DEFAULT_PORT
            ? destination.hostKeyHostname()
            : "[" + destination.hostKeyHostname() + "]:" + destination.hostKeyPort(); //$NON-NLS-1$ //$NON-NLS-2$
    }

    private void setupHostKeyVerification(
        @NotNull JSch jsch,
        @NotNull Session session,
        @NotNull DBWHandlerConfiguration configuration
    ) throws JSchException {
        if (DBWorkbench.getPlatform().getApplication().isHeadlessMode() ||
            configuration.getBooleanProperty(SSHConstants.PROP_BYPASS_HOST_VERIFICATION)
        ) {
            session.setConfig("StrictHostKeyChecking", "no");
        } else {
            final File knownHosts = SSHUtils.getKnownSshHostsFileOrNull();
            if (knownHosts != null) {
                try {
                    jsch.setKnownHosts(knownHosts.getAbsolutePath());
                    session.setConfig("StrictHostKeyChecking", "ask");
                } catch (JSchException e) {
                    if (e.getCause() instanceof ArrayIndexOutOfBoundsException) {
                        if (DBWorkbench.getPlatformUI().confirmAction(
                            JSCHUIMessages.ssh_file_corrupted_dialog_title,
                            JSCHUIMessages.ssh_file_corrupted_dialog_message,
                            true
                        )) {
                            session.setConfig("StrictHostKeyChecking", "no");
                        } else {
                            throw e;
                        }
                    }
                }
            } else {
                session.setConfig("StrictHostKeyChecking", "ask");
            }
        }
    }

    private void addIdentityKeyValue(@NotNull JSch jsch, String keyValue, String password) throws JSchException {
        byte[] keyBinary = keyValue.getBytes(StandardCharsets.UTF_8);
        if (!CommonUtils.isEmpty(password)) {
            jsch.addIdentity("key", keyBinary, null, password.getBytes());
        } else {
            jsch.addIdentity("key", keyBinary, null, null);
        }
    }

    private void addIdentityKeyFile(
        @NotNull JSch jsch,
        @NotNull DBRProgressMonitor monitor,
        @Nullable DBPDataSourceContainer dataSource,
        @NotNull Path key,
        @Nullable String password
    ) throws JSchException {
        if (CommonUtils.isEmpty(password)) {
            jsch.addIdentity(key.toAbsolutePath().toString());
        } else {
            jsch.addIdentity(key.toAbsolutePath().toString(), password.getBytes(StandardCharsets.UTF_8));
        }
    }

    /**
     * Cancel interrupts the connecting thread, but JSch's blocked socket reads ignore interrupts and end only at the
     * connect timeout: closing the socket ends them at once.
     */
    @NotNull
    private static Thread startCancelWatcher(@NotNull DBRProgressMonitor monitor, @NotNull CancelableSocketFactory socketFactory) {
        return Thread.ofVirtual().name("SSH connect cancel watcher").start(() -> {
            try {
                while (!monitor.isCanceled()) {
                    Thread.sleep(50);
                }
                socketFactory.cancel();
            } catch (InterruptedException ignored) {
                // The connect ended
            }
        });
    }

    /**
     * Keeps the session's socket so the cancel watcher can close it; a socket created after the cancel is closed at once.
     * Opens the socket with the connect timeout, as JSch does without a socket factory.
     */
    private static final class CancelableSocketFactory implements SocketFactory {
        private final int connectTimeout;
        private volatile Socket socket;
        private volatile boolean canceled;

        CancelableSocketFactory(int connectTimeout) {
            this.connectTimeout = connectTimeout;
        }

        void cancel() {
            canceled = true;
            closeQuietly(socket);
        }

        @Override
        public Socket createSocket(String host, int port) throws IOException {
            Socket created = new Socket();
            socket = created;
            if (canceled) {
                closeQuietly(created);
            }
            try {
                created.connect(new InetSocketAddress(host, port), Math.max(connectTimeout, 0));
            } catch (IOException e) {
                closeQuietly(created);
                throw e;
            }
            return created;
        }

        @Override
        public InputStream getInputStream(Socket socket) throws IOException {
            return socket.getInputStream();
        }

        @Override
        public OutputStream getOutputStream(Socket socket) throws IOException {
            return socket.getOutputStream();
        }

        private static void closeQuietly(@Nullable Socket target) {
            if (target != null) {
                try {
                    target.close();
                } catch (IOException ignored) {
                    // The connecting thread reports the failure
                }
            }
        }
    }

    private record JschUserInfo(@NotNull SSHAuthConfiguration configuration) implements UserInfo, UIKeyboardInteractive {
        @Override
        public String getPassphrase() {
            return ((SSHAuthConfiguration.WithPassword) configuration).password();
        }

        @Override
        public String getPassword() {
            return getPassphrase();
        }

        @Override
        public boolean promptPassword(String message) {
            return true;
        }

        @Override
        public boolean promptPassphrase(String message) {
            return true;
        }

        @Override
        public boolean promptYesNo(String message) {
            return false;
        }

        @Override
        public void showMessage(String message) {
            log.info(message);
        }

        @Override
        public String[] promptKeyboardInteractive(
            String destination,
            String name,
            String instruction,
            String[] prompt,
            boolean[] echo
        ) {
            log.debug("JSCH keyboard interactive auth");
            return new String[]{getPassphrase()};
        }
    }

    private static class JschLogger implements Logger {
        private static final Pattern[] SENSITIVE_DATA_PATTERNS = {
            Pattern.compile("^Connecting to (.*?) port"),
            Pattern.compile("^Disconnecting from (.*?) port"),
            Pattern.compile("^Host '(.*?)'"),
            Pattern.compile("^Permanently added '(.*?)'")
        };

        @Override
        public boolean isEnabled(int level) {
            return true;
        }

        @Override
        public void log(int level, String message) {
            String levelStr = switch (level) {
                case INFO -> "INFO";
                case WARN -> "WARN";
                case ERROR -> "ERROR";
                case FATAL -> "FATAL";
                default -> "DEBUG";
            };

            for (Pattern pattern : SENSITIVE_DATA_PATTERNS) {
                message = CommonUtils.replaceFirstGroup(message, pattern, 1, SecurityUtils::mask);
            }

            log.debug("SSH: " + levelStr + ": " + message);
        }
    }
}
