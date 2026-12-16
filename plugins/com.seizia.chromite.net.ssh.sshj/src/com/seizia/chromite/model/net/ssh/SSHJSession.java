/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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

import net.schmizz.sshj.SSHClient;
import net.schmizz.sshj.connection.channel.direct.LocalPortForwarder;
import net.schmizz.sshj.connection.channel.direct.Parameters;
import net.schmizz.sshj.sftp.SFTPClient;
import net.schmizz.sshj.xfer.InMemoryDestFile;
import net.schmizz.sshj.xfer.InMemorySourceFile;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.net.DBWHandlerConfiguration;
import com.seizia.chromite.model.net.ssh.config.SSHHostConfiguration;
import com.seizia.chromite.model.net.ssh.config.SSHPortForwardConfiguration;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * SSHJ session with its local port forwards.
 *
 * 변경 이력:
 * - 2026-12-16 로컬 포워드의 주소를 부르는 스레드에서 바인드한다. 전에는 듣는 스레드가 바인드하고 부르는 쪽은 성공에서만 풀리는 래치를
 *   기다려, 포트가 쓰이는 중이거나 주소가 없으면 연결이 끝나지 않았다(공유 세션의 잠금을 쥔 채). 세션을 닫을 때 남은 포워드의 로컬 포트도
 *   닫는다(클라이언트는 포워더를 모른다)(결함 435, docs/chromite/swing-conn-advanced.md "SSH 터널을 열다 실패할 때")
 */
public class SSHJSession extends AbstractSession {
    private static final Log log = Log.getLog(SSHJSession.class);

    private final Map<SSHPortForwardConfiguration, LocalPortListener> listeners = new ConcurrentHashMap<>();
    private final SSHJSessionController controller;

    private SSHClient client;

    public SSHJSession(@NotNull SSHJSessionController controller) {
        this.controller = controller;
    }

    @Override
    public void connect(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SSHHostConfiguration destination,
        @NotNull DBWHandlerConfiguration configuration
    ) throws DBException {
        client = controller.createNewSession(monitor, configuration, destination);
    }

    @Override
    public void disconnect(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBWHandlerConfiguration configuration,
        long timeout
    ) throws DBException {
        // The client does not know the listeners: close the local ports of forwards nobody removed
        for (LocalPortListener listener : listeners.values()) {
            listener.disconnect();
        }
        listeners.clear();

        try {
            // FIXME: timeout is not used
            client.disconnect();
        } catch (IOException e) {
            throw new DBException("Error disconnecting SSH session", e);
        }
    }

    @NotNull
    @Override
    public SSHPortForwardConfiguration setupPortForward(@NotNull SSHPortForwardConfiguration config) throws DBException {
        try {
            final LocalPortListener listener = LocalPortListener.setup(client, config);
            final SSHPortForwardConfiguration resolved = Objects.requireNonNull(listener.resolved);

            listeners.put(resolved, listener);

            return resolved;
        } catch (Exception e) {
            throw new DBException("Error setting up port forwarding on " + config.localHost() + ":" + config.localPort(), e);
        }
    }

    @Override
    public void removePortForward(@NotNull SSHPortForwardConfiguration configuration) throws DBException {
        final LocalPortListener listener = listeners.remove(configuration);
        if (listener == null) {
            throw new DBException("No such port forward configuration: " + configuration);
        }
        listener.disconnect();
    }

    @Override
    public void getFile(
        @NotNull String src,
        @NotNull OutputStream dst,
        @NotNull DBRProgressMonitor monitor
    ) throws IOException {
        try (SFTPClient client = openSftpClient()) {
            client.get(src, new InMemoryDestFile() {
                @Override
                public long getLength() {
                    return -1;
                }

                @Override
                public OutputStream getOutputStream() {
                    return dst;
                }

                @Override
                public OutputStream getOutputStream(boolean b) {
                    return dst;
                }
            });
        }
    }

    @Override
    public void putFile(
        @NotNull InputStream src,
        @NotNull String dst,
        @NotNull DBRProgressMonitor monitor
    ) throws IOException {
        try (SFTPClient client = openSftpClient()) {
            client.put(new InMemorySourceFile() {
                @Override
                public String getName() {
                    return "memory";  //$NON-NLS-1$
                }

                @Override
                public long getLength() {
                    return -1;
                }

                @Override
                public InputStream getInputStream() {
                    return src;
                }
            }, dst);
        }
    }

    @NotNull
    @Override
    public String getClientVersion() {
        return client.getTransport().getClientVersion();
    }

    @NotNull
    @Override
    public String getServerVersion() {
        return client.getTransport().getServerVersion();
    }

    @NotNull
    private SFTPClient openSftpClient() throws IOException {
        SFTPClient sftpClient = client.newSFTPClient();
        sftpClient.getFileTransfer().setPreserveAttributes(false);
        return sftpClient;
    }

    /**
     * Listens on the local address of a port forward and forwards each accepted connection through the client.
     * <p>
     * The local address is bound on the calling thread, so a port in use or an address that is not available fails the
     * set-up at once with its real cause. The listening thread only accepts.
     */
    private static class LocalPortListener extends Thread {
        private final LocalPortForwarder forwarder;
        private final SSHPortForwardConfiguration resolved;

        private LocalPortListener(@NotNull LocalPortForwarder forwarder, @NotNull SSHPortForwardConfiguration resolved) {
            super("Port forwarder listener (" + resolved + ")");
            this.forwarder = forwarder;
            this.resolved = resolved;
        }

        @NotNull
        public static LocalPortListener setup(
            @NotNull SSHClient client,
            @NotNull SSHPortForwardConfiguration config
        ) throws IOException {
            final ServerSocket socket = new ServerSocket(config.localPort(), 0, InetAddress.getByName(config.localHost()));
            final LocalPortListener listener;
            try {
                final Parameters parameters = new Parameters(config.localHost(), socket.getLocalPort(), config.remoteHost(), config.remotePort());
                listener = new LocalPortListener(
                    client.newLocalPortForwarder(parameters, socket),
                    new SSHPortForwardConfiguration(config.localHost(), socket.getLocalPort(), config.remoteHost(), config.remotePort()));
                listener.start();
                listener.awaitListening();
            } catch (IOException | RuntimeException e) {
                socket.close();
                throw e;
            }

            return listener;
        }

        @Override
        public void run() {
            try {
                forwarder.listen();
            } catch (IOException e) {
                log.error("Error while listening on the port forwarder", e);
            }
        }

        public void disconnect() {
            try {
                forwarder.close();
            } catch (Exception e) {
                log.error("Error while stopping port forwarding", e);
            }
        }

        /**
         * LocalPortForwarder.close needs the listening thread, which listen() records first: wait for it, but not past the
         * end of the thread (listen() failed).
         */
        private void awaitListening() throws IOException {
            while (!forwarder.isRunning()) {
                if (!isAlive()) {
                    throw new IOException("Port forwarder listener on " + resolved.localHost() + ":" + resolved.localPort() + " stopped");
                }
                Thread.yield();
            }
        }
    }
}
