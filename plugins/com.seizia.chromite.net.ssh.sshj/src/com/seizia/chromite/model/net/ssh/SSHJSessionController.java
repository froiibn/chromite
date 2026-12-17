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

import com.jcraft.jsch.Identity;
import net.schmizz.sshj.SSHClient;
import net.schmizz.sshj.common.LoggerFactory;
import net.schmizz.sshj.transport.verification.OpenSSHKnownHosts;
import net.schmizz.sshj.transport.verification.PromiscuousVerifier;
import net.schmizz.sshj.userauth.method.AuthMethod;
import net.schmizz.sshj.userauth.password.PasswordFinder;
import net.schmizz.sshj.userauth.password.PasswordUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.net.DBWHandlerConfiguration;
import com.seizia.chromite.model.net.ssh.config.SSHAuthConfiguration;
import com.seizia.chromite.model.net.ssh.config.SSHHostConfiguration;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.CommonUtils;
import org.slf4j.Logger;
import org.slf4j.helpers.NOPLogger;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.net.SocketFactory;

/**
 * SSHJ sessions.
 *
 * 변경 이력:
 * - 2026-12-16 연결이나 로그인이 실패하면 클라이언트를 닫음: 소켓과 읽기 스레드가 남았다(결함 435,
 *   docs/chromite/swing-conn-advanced.md "SSH 터널을 열다 실패할 때")
 * - 2026-12-17 서버 인사말을 SSH 연결 시간 제한 안에 기다리고(소켓 읽기 시간 제한), 취소하면 소켓을 닫아 끝냄: 인사말을
 *   보내지 않는 서버에서 연결이 끝나지 않았다. 빈 암호도 로그인에 보냄: 로그인을 건너뛰어 드라이버 시간 제한까지
 *   멈췄다(결함 439, 440)
 */
public class SSHJSessionController extends AbstractSessionController<SSHJSession> {
    private static final List<String> DEFAULT_KNOWN_HOSTS_FILE_NAMES = List.of("known_hosts", "known_hosts2");

    @NotNull
    @Override
    protected SSHJSession createSession() {
        return new SSHJSession(this);
    }

    @NotNull
    protected SSHClient createNewSession(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBWHandlerConfiguration configuration,
        @NotNull SSHHostConfiguration host
    ) throws DBException {
        final int connectTimeout = configuration.getIntProperty(
            SSHConstants.PROP_CONNECT_TIMEOUT,
            SSHConstants.DEFAULT_CONNECT_TIMEOUT);
        final int keepAliveInterval = configuration.getIntProperty(SSHConstants.PROP_ALIVE_INTERVAL) / 1000; // sshj uses seconds for keep-alive interval

        final SSHAuthConfiguration auth = host.auth();
        final SSHClient client = new SSHClient();
        final CancelableSocketFactory socketFactory = new CancelableSocketFactory();

        client.setSocketFactory(socketFactory);
        client.setConnectTimeout(connectTimeout);
        // The server greeting is read with the socket read timeout, 0 (wait forever) by default. sshj's reader thread
        // reads on after a read timeout, so an idle tunnel is not ended by it.
        client.setTimeout(connectTimeout);
        client.getConnection().getKeepAlive().setKeepAliveInterval(keepAliveInterval);
        client.getTransport().getConfig().setLoggerFactory(new FilterLoggerFactory());

        setupHostKeyVerification(client, configuration, host, DBWorkbench.getPlatform().getApplication().isHeadlessMode());

        monitor.subTask(String.format("Instantiate tunnel to %s:%d", host.hostname(), host.port()));

        final Thread cancelWatcher = startCancelWatcher(monitor, socketFactory);
        try {
            try {
                client.connect(host.hostname(), host.port());
            } catch (Exception e) {
                closeAfterFailure(client, e);
                if (hasCause(e, SocketTimeoutException.class)) {
                    throw new DBException(
                        "SSH server " + host.hostname() + ":" + host.port() + " did not answer within " + connectTimeout + " ms",
                        e
                    );
                }
                throw new DBException("Error establishing SSHJ tunnel", e);
            }

            try {
                authenticate(client, host, auth);
            } catch (DBException e) {
                closeAfterFailure(client, e);
                throw e;
            }
        } finally {
            cancelWatcher.interrupt();
        }

        return client;
    }

    /**
     * Cancel interrupts the connecting thread, but a blocked socket read ignores interrupts: closing the socket ends it.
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

    private static boolean hasCause(@NotNull Throwable error, @NotNull Class<? extends Throwable> type) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Without it a failed connect or login leaves the socket and the client's reader thread open.
     */
    private static void closeAfterFailure(@NotNull SSHClient client, @NotNull Exception failure) {
        try {
            client.close();
        } catch (Exception e) {
            failure.addSuppressed(e);
        }
    }

    private void authenticate(
        @NotNull SSHClient client,
        @NotNull SSHHostConfiguration host,
        @NotNull SSHAuthConfiguration auth
    ) throws DBException {
        if (auth instanceof SSHAuthConfiguration.Password password) {
            try {
                // An empty password is sent too: skipping the login left the tunnel unauthenticated and the connect hanging
                client.authPassword(host.username(), CommonUtils.notEmpty(password.password()));
            } catch (Throwable e) {
                throw new DBException("SSH password authentication failed", e);
            }
        } else if (auth instanceof SSHAuthConfiguration.KeyFile key) {
            if (CommonUtils.isEmpty(key.password())) {
                try {
                    client.authPublickey(host.username(), key.path());
                } catch (Throwable e) {
                    throw new DBException("SSH public key authentication failed", e);
                }
            } else {
                try {
                    client.authPublickey(host.username(), client.loadKeys(key.path(), key.password().toCharArray()));
                } catch (Throwable e) {
                    throw new DBException("SSH public key (encrypted) authentication failed", e);
                }
            }
        } else if (auth instanceof SSHAuthConfiguration.KeyData key) {
            final PasswordFinder finder = CommonUtils.isEmpty(key.password())
                ? null
                : PasswordUtils.createOneOff(key.password().toCharArray());
            try {
                client.authPublickey(host.username(), client.loadKeys(key.data(), null, finder));
            } catch (Throwable e) {
                throw new DBException("SSH public key authentication failed", e);
            }
        } else if (auth instanceof SSHAuthConfiguration.Agent(String authSockPath)) {
            final List<AuthMethod> methods = new ArrayList<>();
            try {
                for (Object identity : createAgentIdentityRepository(authSockPath).getIdentities()) {
                    methods.add(new ChromiteAuthAgent((Identity) identity));
                }
                client.auth(host.username(), methods);
            } catch (Throwable e) {
                throw new DBException("SSH agent authentication failed", e);
            }
        }
    }

    static void setupHostKeyVerification(
        @NotNull SSHClient client,
        @NotNull DBWHandlerConfiguration configuration,
        @NotNull SSHHostConfiguration actualHostConfiguration,
        boolean headless
    ) throws DBException {
        if (headless || configuration.getBooleanProperty(SSHConstants.PROP_BYPASS_HOST_VERIFICATION)) {
            client.addHostKeyVerifier(new PromiscuousVerifier());
            client.getTransport().getConfig().setVerifyHostKeyCertificates(false);
        } else {
            loadKnownHosts(client, SSHUtils.getKnownSshHostsFileOrDefault(), actualHostConfiguration);
            loadDefaultKnownHosts(client, OpenSSHKnownHosts.detectSSHDir());
        }
    }

    static void loadDefaultKnownHosts(@NotNull SSHClient client, @Nullable File sshDirectory) throws DBException {
        if (sshDirectory != null) {
            // Load separately to report the failing path instead of SSHJ's generic "Could not load known_hosts" error.
            for (String fileName : DEFAULT_KNOWN_HOSTS_FILE_NAMES) {
                loadKnownHosts(client, new File(sshDirectory, fileName), null);
            }
        }
    }

    static void loadKnownHosts(
        @NotNull SSHClient client,
        @NotNull File knownHostsFile,
        @Nullable SSHHostConfiguration actualHostConfiguration
    ) throws DBException {
        try {
            if (actualHostConfiguration != null) {
                client.addHostKeyVerifier(new KnownHostsVerifier(knownHostsFile, actualHostConfiguration));
            } else {
                client.loadKnownHosts(knownHostsFile);
            }
        } catch (IOException | RuntimeException e) {
            throw new DBException(
                "Could not load SSH known hosts file '" + knownHostsFile.getAbsolutePath() +
                    "'. Check that the file is readable and contains valid OpenSSH host keys.",
                e
            );
        }
    }

    /**
     * Keeps the client's socket so the cancel watcher can close it; a socket created after the cancel is closed at once.
     */
    private static final class CancelableSocketFactory extends SocketFactory {
        private final SocketFactory delegate = SocketFactory.getDefault();
        private volatile Socket socket;
        private volatile boolean canceled;

        void cancel() {
            canceled = true;
            closeQuietly(socket);
        }

        @NotNull
        private Socket register(@NotNull Socket created) {
            socket = created;
            if (canceled) {
                closeQuietly(created);
            }
            return created;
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

        @Override
        public Socket createSocket() throws IOException {
            return register(delegate.createSocket());
        }

        @Override
        public Socket createSocket(String host, int port) throws IOException {
            return register(delegate.createSocket(host, port));
        }

        @Override
        public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
            return register(delegate.createSocket(host, port, localHost, localPort));
        }

        @Override
        public Socket createSocket(InetAddress host, int port) throws IOException {
            return register(delegate.createSocket(host, port));
        }

        @Override
        public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
            return register(delegate.createSocket(address, port, localAddress, localPort));
        }
    }

    private static class FilterLoggerFactory implements LoggerFactory {
        private static final Set<String> FILTERED_OUT_CLASSES = Set.of("net.schmizz.sshj.common.StreamCopier");

        @Override
        public Logger getLogger(String s) {
            if (FILTERED_OUT_CLASSES.contains(s)) {
                return NOPLogger.NOP_LOGGER;
            } else {
                return org.slf4j.LoggerFactory.getLogger(s);
            }
        }

        @Override
        public Logger getLogger(Class<?> cls) {
            return getLogger(cls.getName());
        }
    }
}
