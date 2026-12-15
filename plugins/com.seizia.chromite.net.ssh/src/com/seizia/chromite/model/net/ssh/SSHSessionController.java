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

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.exec.DBCInvalidatePhase;
import com.seizia.chromite.model.net.DBWHandlerConfiguration;
import com.seizia.chromite.model.net.ssh.config.SSHHostConfiguration;
import com.seizia.chromite.model.net.ssh.config.SSHPortForwardConfiguration;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;

/**
 * SSH session controller
 * <p><b>Usage Examples:</b>
 * <pre>
 *   SSHSessionController controller = ...
 *
 *   // create a simple tunnel to the specified host
 *   var host = new SSHHostConfiguration("user", "host", 22, ...);
 *   var session = controller.acquireSession(monitor, configuration, host, null, null);
 *
 *   // create a tunnel with a jump host in between
 *   var jumpHost = new SSHHostConfiguration("user", "jump-host", 22, ...);
 *   var destHost = new SSHHostConfiguration("user", "host", 22, ...);
 *   var jumpSession = controller.acquireSession(monitor, configuration, jumpHost, null, null);
 *   var destSession = controller.acquireSession(monitor, configuration, destHost, jumpSession, null);
 *
 *   // create a tunnel with port forwarding (remote :5678 -> local :1234)
 *   var host = new SSHHostConfiguration("user", "host", 22, ...);
 *   var portForward = new SSHPortForwardConfiguration("localhost", 1234, "", 5678);
 *   var session = controller.acquireSession(monitor, configuration, host, null, null);
 * </pre>
 *
 * 설계(Chromite): 공유 세션은 쓰는 연결이 놓을 때마다 수를 줄여 마지막 연결이 놓으면 닫힌다. 터널 목록 대화상자(Tools &gt; SSH Tunnels)가
 * 세션의 서버·포트 포워딩을 보이고, 연결된 연결 없이 남은 세션(연결이 터널을 여는 도중 실패하면 앞서 연 세션이 놓이지 않고 남는다)을
 * 닫을 수 있도록 {@link #getSessionDestination}, {@link #getSessionPortForwards}, {@link #closeSession}을 둔다.
 *
 * 변경 이력:
 * - 2026-12-16 세션의 서버·포트 포워딩 읽기와 남은 세션 닫기를 더함(docs/chromite/swing-conn-advanced.md "SSH 터널 목록")
 *
 * @see SSHSession
 */
public interface SSHSessionController {
    /**
     * Acquires SSH session that is connected to the specified destination.
     *
     * @param monitor       progress monitor
     * @param configuration client configuration
     * @param destination   destination host configuration
     * @param origin        origin session (optional). If specified, the session will be created as a nested
     *                      session of the origin session. This is useful for creating "jump" sessions.
     * @param portForward   port forward configuration (optional). May not be required if the session is a nested session.
     * @return SSH session
     * @throws DBException on any error
     */
    @NotNull
    SSHSession acquireSession(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBWHandlerConfiguration configuration,
        @NotNull SSHHostConfiguration destination,
        @Nullable SSHSession origin,
        @Nullable SSHPortForwardConfiguration portForward
    ) throws DBException;

    void invalidate(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SSHSession session,
        @NotNull DBCInvalidatePhase phase,
        @NotNull DBWHandlerConfiguration configuration,
        long timeout
    ) throws DBException;

    void release(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SSHSession session,
        @NotNull DBWHandlerConfiguration configuration,
        long timeout
    ) throws DBException;

    /**
     * Returns a list of shared sessions. A shared session is a session that can be used for multiple connections.
     */
    @NotNull
    SSHSession[] getSessions();

    @NotNull
    DBPDataSourceContainer[] getDependentDataSources(@NotNull SSHSession session);

    /**
     * The server a session of {@link #getSessions()} is connected to. A server behind a jump server is reached through a
     * local port forward of the jump server's session: the host name and port are that forward's address, the host key
     * name and port are the server's own.
     */
    @NotNull
    SSHHostConfiguration getSessionDestination(@NotNull SSHSession session);

    /**
     * The local port forwards a session of {@link #getSessions()} holds, with the local ports they listen on.
     * Does not wait for the session: a forward that is still starting is not listed yet.
     */
    @NotNull
    SSHPortForwardConfiguration[] getSessionPortForwards(@NotNull SSHSession session);

    /**
     * Closes a session of {@link #getSessions()} that no connected, connecting or disconnecting connection uses, with its
     * port forwards, and forgets it and the connections that still hold it. Connections that use it are disconnected
     * instead: the last one to release it closes it.
     *
     * @throws DBException when a connection that uses it is connected (its database sessions work through it), connecting
     *                     or disconnecting, or on an error
     */
    void closeSession(@NotNull DBRProgressMonitor monitor, @NotNull SSHSession session, long timeout) throws DBException;
}
