/*
 * Chromite - Database Workbench
 * Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.ui.swing;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.app.DBPDataSourceRegistry;
import com.seizia.chromite.model.navigator.DBNDataSource;
import com.seizia.chromite.model.navigator.DBNDatabaseNode;
import com.seizia.chromite.model.navigator.DBNEvent;
import com.seizia.chromite.model.navigator.DBNNode;
import com.seizia.chromite.model.navigator.INavigatorListener;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.runtime.DBWorkbench;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import javax.swing.*;
import java.util.ArrayList;
import java.util.List;

/**
 * 문서(테이블 디자이너, ER 다이어그램)가 연 객체의 노드를 연결을 끊었다 다시 연결한 뒤에도 따라가게 하는 자리 기억.
 *
 * 설계:
 * <ul>
 *     <li>연결을 닫으면 모델은 그 아래 노드를 모두 버리고(연결 노드의 UNLOAD, 자식마다 사건은 없음), 다시 연결하면 같은 객체에 새 노드와 새
 *     객체를 만든다. 그래서 노드의 자리 — 연결 ID와 연결 노드 아래부터 그 노드까지의 노드 ID({@link DBNNode#getNodeId}) — 를 들고 있다가,
 *     연결이 닫히면 문서에 알리고({@link Listener#unbound}), 연결이 열리면 작업 스레드에서 그 자리를 한 단계씩 따라가 노드 ID가 같은 자식을 찾는다
 *     ({@link Listener#found}, 없으면 {@link Listener#notFound}). 이름이 아니라 자리 전체로 찾으므로 다른 스키마·데이터베이스의 같은 이름 객체를
 *     고르지 않고, 노드 ID에는 객체 번호(PostgreSQL OID, SQL Server object_id)가 들어 있어 지우고 같은 이름으로 다시 만든 객체도 다른 객체다.
 *     연결이 닫혀 있으면 따라가지 않는다(연결 노드의 자식을 읽으면 연결하므로).</li>
 *     <li>개체 세부 정보 문서({@code ObjectDetailsPanel}, 결함 585)가 같은 규칙을 자기 안에 둔다: 자리 읽기, 버려진 노드 판단, 찾기, 한 번에 하나씩
 *     찾는 잠금. 그 파일은 결함 592에서 고치지 않아(같은 때 모델 쪽 작업 591이 그 잠금을 다룸) 이 클래스는 그 코드를 따라 쓴 것이다. 두 곳을 고칠 때
 *     함께 고친다. 잠금은 따로라, 세부 정보 문서와 이 클래스의 찾기는 서로 기다리지 않는다(모델이 같은 노드의 자식을 동시에 두 번 읽는 문제는
 *     모델의 {@code DBNDatabaseNode.getChildren}에 있다).</li>
 *     <li>이름을 바꾸면 노드 ID도 바뀌므로 노드나 그 위 노드의 갱신 사건마다 자리를 다시 읽는다. 연결된 채 노드가 버려지면(지운 뒤 폴더 새로 고침)
 *     같은 길로 다시 찾는다.</li>
 *     <li>문서의 모든 콜백과 사건 처리는 EDT에서 한다(내비게이터 사건은 EDT로 온다). 문서를 닫으면 {@link #dispose}로 리스너를 뗀다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-20 최초 작성: 테이블 디자이너와 ER 다이어그램이 연결을 끊었다 다시 연결한 뒤 새 노드를 찾음 (결함 592,
 *   docs/chromite/swing-table-designer.md "연결을 끊었다 다시 연결하면", docs/chromite/swing-erd.md "연결을 끊었다 다시 연결하면")
 */
final class DocumentNodeBinding {

    private static final Log log = Log.getLog(DocumentNodeBinding.class);

    /**
     * Held while a binding looks for its node again: every document of a connection looks when it opens, and two reads of the
     * same node's children at once each make their own child nodes ({@code DBNDatabaseNode#getChildren} reads outside its
     * lock and keeps the last list), so a document could get a node the model's tree does not hold.
     */
    private static final Object FIND_LOCK = new Object();

    /**
     * What the document does when its node is no longer the model's or was looked for again. EDT.
     */
    interface Listener {
        /**
         * The connection was closed (or the node removed): the document's objects are no longer the model's; nothing may act
         * on them.
         */
        void unbound();

        /**
         * The node was found again at its path below the open connection: the model's node of the same object.
         */
        void found(@NotNull DBNDatabaseNode node);

        /**
         * The connection is open but the path leads nowhere (the object was dropped), or the search failed.
         */
        void notFound(@Nullable Throwable error);
    }

    private final DBPDataSourceRegistry registry;
    private final String connectionId;
    private final Listener listener;
    private final INavigatorListener navigatorListener = this::navigatorNodeChanged;
    private DBNDatabaseNode node;
    private List<String> nodePath;
    private boolean bound = true;
    private boolean disposed;
    @Nullable
    private AbstractJob findJob;
    private int findSerial;

    DocumentNodeBinding(@NotNull DBNDatabaseNode node, @NotNull Listener listener) {
        this.node = node;
        this.listener = listener;
        registry = node.getDataSourceContainer().getRegistry();
        connectionId = node.getDataSourceContainer().getId();
        nodePath = readPath(node);
        DBWorkbench.getPlatform().getNavigatorModel().addListener(navigatorListener);
    }

    /**
     * Stops following the model (the document closed).
     */
    void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        cancelFind();
        DBWorkbench.getPlatform().getNavigatorModel().removeListener(navigatorListener);
    }

    /**
     * The navigator ids of the nodes from below the connection's node down to the node: the node's URI below its connection.
     */
    @NotNull
    private static List<String> readPath(@NotNull DBNNode node) {
        List<String> path = new ArrayList<>();
        for (DBNNode item = node; item != null && !(item instanceof DBNDataSource); item = item.getParentNode()) {
            path.addFirst(item.getNodeId());
        }
        return path;
    }

    /**
     * Whether the model removed the node: it, or a node above it below its connection, was disposed.
     */
    private static boolean isRemoved(@NotNull DBNNode node) {
        for (DBNNode item = node; item != null; item = item.getParentNode()) {
            if (item.isDisposed()) {
                return true;
            }
            if (item instanceof DBNDataSource) {
                break;
            }
        }
        return false;
    }

    /**
     * The connection's unload (closed) or a removed node unbinds the document; while it is unbound, any other update of its
     * open connection looks for the node again. An update of the node or of a node above it reads the path again (a rename
     * changes an id). EDT.
     */
    private void navigatorNodeChanged(@NotNull DBNEvent event) {
        if (disposed) {
            return;
        }
        DBNNode changed = event.getNode();
        if (event.getAction() == DBNEvent.Action.UPDATE && changed instanceof DBNDataSource dataSourceNode
            && connectionId.equals(dataSourceNode.getDataSourceContainer().getId())) {
            if (event.getNodeChange() == DBNEvent.NodeChange.UNLOAD) {
                // Closed: the model disposed every node below the connection
                unbind();
            } else if (!bound && dataSourceNode.getDataSourceContainer().isConnected()) {
                // Opened again (or its children were read): the model makes new nodes, as Object Explorer reads them on expanding
                find();
            }
        }
        if (bound && isRemoved(node)) {
            // Removed by the model (dropped, or replaced by a refresh of a node above it): found again at its path while the
            // connection is open, else shown as gone
            unbind();
            find();
        }
        if (bound && event.getAction() == DBNEvent.Action.UPDATE && !node.isDisposed() && (changed == node || node.isChildOf(changed))) {
            nodePath = readPath(node);
        }
    }

    private void unbind() {
        cancelFind();
        if (bound) {
            bound = false;
            listener.unbound();
        }
    }

    /**
     * Finds the node again at its path below its connection's node, reading the children on the way as Object Explorer does
     * on expanding them. A connection that is not open is never opened for this (the next connect event looks again). A
     * search that is running ends with what it finds.
     */
    private void find() {
        if (findJob != null) {
            return;
        }
        int serial = ++findSerial;
        List<String> path = nodePath;
        findJob = new AbstractJob("Find " + String.join("/", path) + " again") { //$NON-NLS-1$ //$NON-NLS-2$
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                DBNDatabaseNode result = null;
                Throwable error = null;
                try {
                    synchronized (FIND_LOCK) {
                        result = findNode(monitor, path);
                    }
                } catch (Throwable e) {
                    log.debug("Error finding " + String.join("/", path) + " again", e); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    error = e;
                }
                DBNDatabaseNode found = result;
                Throwable findError = error;
                SwingUtilities.invokeLater(() -> foundOrNot(serial, found, findError));
                return Status.OK_STATUS;
            }
        };
        findJob.schedule();
    }

    /**
     * The node at the path below the open connection's node, matched by navigator id at every level (never by name alone);
     * null when the connection is not open or the path leads nowhere.
     */
    @Nullable
    private DBNDatabaseNode findNode(@NotNull DBRProgressMonitor monitor, @NotNull List<String> path) throws DBException {
        DBPDataSourceContainer container = registry.getDataSource(connectionId);
        if (container == null || !container.isConnected()) {
            return null;
        }
        DBNNode current = DBWorkbench.getPlatform().getNavigatorModel().getNodeByObject(container);
        for (String id : path) {
            // Reading the children of a closed connection's node would open it: stop when it was closed meanwhile
            if (!(current instanceof DBNDatabaseNode parent) || monitor.isCanceled() || !container.isConnected()) {
                return null;
            }
            DBNNode next = null;
            DBNNode[] children = parent.getChildren(monitor);
            if (children != null) {
                for (DBNNode child : children) {
                    if (id.equals(child.getNodeId())) {
                        next = child;
                        break;
                    }
                }
            }
            current = next;
        }
        return current instanceof DBNDatabaseNode found && !isRemoved(found) ? found : null;
    }

    /**
     * Hands the result of {@link #find} to the document. EDT.
     */
    private void foundOrNot(int serial, @Nullable DBNDatabaseNode found, @Nullable Throwable error) {
        if (serial != findSerial || disposed) {
            return;
        }
        findJob = null;
        DBPDataSourceContainer container = registry.getDataSource(connectionId);
        boolean connected = container != null && container.isConnected();
        if (found != null && connected && !isRemoved(found)) {
            node = found;
            nodePath = readPath(found);
            bound = true;
            listener.found(found);
        } else if (connected) {
            listener.notFound(error);
        }
        // Closed again meanwhile: the document already shows that, and the next connect event looks again
    }

    private void cancelFind() {
        findSerial++;
        if (findJob != null) {
            findJob.cancel();
            findJob = null;
        }
    }
}
