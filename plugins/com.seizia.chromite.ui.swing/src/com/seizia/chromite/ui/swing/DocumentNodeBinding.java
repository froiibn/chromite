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
import com.seizia.chromite.model.DBPObjectWithLongId;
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
 * 문서(개체 세부 정보, 테이블 디자이너, ER 다이어그램)가 연 객체의 노드를 연결을 끊었다 다시 연결한 뒤에도 따라가게 하는 자리 기억.
 *
 * 설계:
 * <ul>
 *     <li>연결을 닫으면 모델은 그 아래 노드를 모두 버리고(연결 노드의 UNLOAD, 자식마다 사건은 없음), 다시 연결하면 같은 객체에 새 노드와 새
 *     객체를 만든다. 그래서 노드의 자리 — 연결 ID와 연결 노드 아래부터 그 노드까지의 노드 ID({@link DBNNode#getNodeId}) — 를 들고 있다가,
 *     연결이 닫히면 문서에 알리고({@link Listener#unbound}), 연결이 열리면 작업 스레드에서 그 자리를 한 단계씩 따라가 노드 ID가 같은 자식을 찾는다
 *     ({@link Listener#finding}, 찾으면 {@link Listener#found}, 없으면 {@link Listener#notFound}). 이름이 아니라 자리 전체로 찾으므로 다른 스키마·데이터베이스의 같은 이름 객체를
 *     고르지 않고, 노드 ID에는 객체 번호(PostgreSQL OID, SQL Server object_id)가 들어 있어 지우고 같은 이름으로 다시 만든 객체도 다른 객체다.
 *     연결이 닫혀 있으면 따라가지 않는다(연결 노드의 자식을 읽으면 연결하므로).</li>
 *     <li>한 연결의 문서들은 연결이 열리면 한꺼번에 찾는다. 같은 노드의 자식을 동시에 읽어도 모델은 목록 하나를 모두에게 주므로
 *     ({@code DBNDatabaseNode#getChildren}, docs/chromite/navigator-children-read.md) 찾기끼리 잠그지 않는다.</li>
 *     <li>문서마다 내비게이터 리스너는 이것 하나다. 사건을 먼저 처리하고(풀기, 다시 찾기, 자리 다시 읽기) 문서에 넘긴다({@link Listener#nodeChanged}):
 *     문서가 따로 들으면 리스너 순서에 따라 버려진 노드로 목록·DDL을 다시 읽을 수 있다.</li>
 *     <li>이름을 바꾸면 노드 ID도 바뀌므로 노드나 그 위 노드의 갱신 사건마다 자리를 다시 읽는다. 연결된 채 노드가 버려지면(지운 뒤 폴더 새로 고침)
 *     같은 길로 다시 찾는다.</li>
 *     <li>스크립트로 이름을 바꾸면 모델은 그 객체를 모르는 채 두었다가, 탐색기의 새로 고침에서 옛 노드를 버리고 새 이름의 노드를 새로 만든다. 노드 ID에
 *     이름이 들어 있어 자리로는 찾지 못하므로, 그 단계에서 노드 ID가 같은 자식이 없으면 객체 번호가 같은 같은 종류의 자식을 고른다
 *     ({@link #readNumbers}). 번호는 지우고 다시 만들면 바뀌므로 다시 만든 객체는 여전히 다른 객체다. 번호가 없는 드라이버의 객체는 이름이 바뀌면
 *     찾지 못한다(지운 것과 구별할 수 없음).</li>
 *     <li>문서의 모든 콜백과 사건 처리는 EDT에서 한다(내비게이터 사건은 EDT로 온다). 문서를 닫으면 {@link #dispose}로 리스너를 뗀다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-20 최초 작성: 테이블 디자이너와 ER 다이어그램이 연결을 끊었다 다시 연결한 뒤 새 노드를 찾음. 개체 세부 정보 문서(결함 585)의 자리
 *   기억을 이리로 옮겨 세 문서가 같은 코드를 씀 (결함 592, docs/chromite/swing-table-designer.md "연결을 끊었다 다시 연결하면",
 *   docs/chromite/swing-erd.md "연결을 끊었다 다시 연결하면", docs/chromite/swing-explorer-productivity.md "연결을 다시 열면 문서가 새 노드를 따른다")
 * - 2026-12-20 노드 ID가 같은 자식이 없으면 객체 번호가 같은 자식을 고름: 스크립트로 이름을 바꾼 뒤 탐색기를 새로 고치면 문서가 "더 없음"을
 *   보였다. 문서가 따르는 노드를 읽는 {@link #getNode} (결함 595, docs/chromite/swing-erd.md "이름을 바꾸면")
 */
final class DocumentNodeBinding {

    private static final Log log = Log.getLog(DocumentNodeBinding.class);

    /**
     * What the document does when its node is no longer the model's or was looked for again. EDT.
     */
    interface Listener {
        /**
         * The connection was closed (also while the node was looked for), or the node was removed: the document's objects are
         * no longer the model's; nothing may act on them.
         */
        void unbound();

        /**
         * The node is looked for again below the open connection.
         */
        default void finding() {
        }

        /**
         * The node was found again at its path below the open connection: the model's node of the same object.
         */
        void found(@NotNull DBNDatabaseNode node);

        /**
         * The connection is open but the path leads nowhere (the object was dropped), or the search failed.
         */
        void notFound(@Nullable Throwable error);

        /**
         * A navigator event, after the binding handled it ({@link DocumentNodeBinding#isBound} tells its state).
         */
        default void nodeChanged(@NotNull DBNEvent event) {
        }
    }

    private final DBPDataSourceRegistry registry;
    private final String connectionId;
    private final Listener listener;
    private final INavigatorListener navigatorListener = this::navigatorNodeChanged;
    private DBNDatabaseNode node;
    private List<String> nodePath;
    /**
     * The object numbers along {@link #nodePath} (null where an object has none).
     */
    private List<String> pathNumbers;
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
        pathNumbers = readNumbers(node);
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
     * Whether the node is the model's: false from the connection's close or the node's removal until it is found again.
     */
    boolean isBound() {
        return bound;
    }

    /**
     * The node the document follows: the model's while {@link #isBound}. A refresh may have put a new object in it.
     */
    @NotNull
    DBNDatabaseNode getNode() {
        return node;
    }

    /**
     * The connection's name for the document's messages ("Not connected to …").
     */
    @NotNull
    String getConnectionName() {
        DBPDataSourceContainer container = registry.getDataSource(connectionId);
        return container != null ? container.getName() : connectionId;
    }

    /**
     * The navigator ids of the nodes from below the connection's node down to the node (empty for the connection's own
     * node): the node's URI below its connection. An id holds the object's number where the driver has one (PostgreSQL OID,
     * SQL Server object_id), so an object dropped and created again under the same name has another path.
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
     * The object numbers along {@link #readPath}: the class and number of each node's object where the driver has one
     * (PostgreSQL OID, SQL Server object_id), else null. A rename keeps the number.
     */
    @NotNull
    private static List<String> readNumbers(@NotNull DBNNode node) {
        List<String> numbers = new ArrayList<>();
        for (DBNNode item = node; item != null && !(item instanceof DBNDataSource); item = item.getParentNode()) {
            numbers.addFirst(getObjectNumber(item));
        }
        return numbers;
    }

    @Nullable
    private static String getObjectNumber(@NotNull DBNNode node) {
        return node instanceof DBNDatabaseNode databaseNode && databaseNode.getObject() instanceof DBPObjectWithLongId numbered
            ? numbered.getClass().getName() + "#" + numbered.getObjectId() : null; //$NON-NLS-1$
    }

    /**
     * Whether the model removed the node: it, or a node above it below its connection, was disposed. (A folder disposed
     * with its connection's children does not say so itself; the connection's unload event tells that case.)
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
     * changes an id). Then the document gets the event. EDT.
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
            pathNumbers = readNumbers(node);
        }
        listener.nodeChanged(event);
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
        List<String> numbers = pathNumbers;
        listener.finding();
        findJob = new AbstractJob("Find " + String.join("/", path) + " again") { //$NON-NLS-1$ //$NON-NLS-2$
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                DBNDatabaseNode result = null;
                Throwable error = null;
                try {
                    result = findNode(monitor, path, numbers);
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
     * The node at the path below the open connection's node, matched by navigator id at every level (never by name alone),
     * else by the object's number at that level (renamed by a script; the refresh made a node with another id); null when
     * the connection is not open or the path leads nowhere.
     */
    @Nullable
    private DBNDatabaseNode findNode(@NotNull DBRProgressMonitor monitor, @NotNull List<String> path, @NotNull List<String> numbers)
        throws DBException {
        DBPDataSourceContainer container = registry.getDataSource(connectionId);
        if (container == null || !container.isConnected()) {
            return null;
        }
        DBNNode current = DBWorkbench.getPlatform().getNavigatorModel().getNodeByObject(container);
        for (int i = 0; i < path.size(); i++) {
            String id = path.get(i);
            String number = numbers.get(i);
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
                for (int c = 0; next == null && number != null && c < children.length; c++) {
                    if (number.equals(getObjectNumber(children[c]))) {
                        next = children[c];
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
            pathNumbers = readNumbers(found);
            bound = true;
            listener.found(found);
        } else if (connected) {
            listener.notFound(error);
        } else {
            // Closed again meanwhile: the next connect event looks again
            listener.unbound();
        }
    }

    private void cancelFind() {
        findSerial++;
        if (findJob != null) {
            findJob.cancel();
            findJob = null;
        }
    }
}
