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
package com.seizia.chromite.model.navigator;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBIconComposite;
import com.seizia.chromite.model.DBPImage;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.app.DBPPlatform;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.app.DBPWorkspace;
import com.seizia.chromite.model.auth.SMSessionContext;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSNavigatorObjectProvider;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectState;
import com.seizia.chromite.model.virtual.DBVUtils;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.RuntimeUtils;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * DBNModel.
 * Contains all objects which are shown in navigator tree.
 * Also ties DBSObjects to thee model (DBNNode).
 * *
 * It's strongly recommended to not put the same DBSObject in tree model multiple times.
 * It will work but some actions will not work well
 * (e.g. TreeViewer sometimes update only first TreeItem corresponding to model certain model object).
 *
 * 변경 이력:
 * - 2026-11-07 새 객체의 부모 폴더(getParentNode)와 걸러진 객체를 넣을 폴더(cacheNodeChildren)를 객체 클래스가 맞는 첫 폴더 대신
 *   객체를 담는 폴더로 고름(findObjectFolder). 같은 클래스를 받는 폴더가 여럿이면(SQL Server·Oracle·generic의 프로시저/함수)
 *   새 함수가 프로시저 폴더에 들어갔다 (docs/chromite/swing-frontend.md "새 객체의 부모 폴더")
 * - 2026-11-22 부모를 따라 노드를 찾을 때({@link #getNodeByObject(DBRProgressMonitor, DBSObject, boolean)}) 트리에 없는 객체는
 *   탐색기가 그 대신 보이는 객체({@link DBSNavigatorObjectProvider})의 노드를 찾음. 이름으로 찾은 목록 객체를 Ctrl+클릭하면 "찾지 못했습니다"였다
 *   (앱 변경 #166, docs/chromite/swing-sql-editor-ergonomics.md). 메모리만 보는 {@link #getNodeByObject(DBSObject)}와 이벤트 처리는 그대로다
 * - 2026-11-22 부모를 따라 내려갈 때(cacheNodeChildren) 항목 형식이 없는 폴더도 읽음: 형식을 적을 수 없는 트리(다른 번들이 공급자의 트리에
 *   더한 폴더)의 객체는 그 폴더가 펼쳐지기 전에는 노드를 찾지 못했다. 객체의 부모 노드에서, 형식 있는 폴더와 항목에 없을 때만 읽는다(앱 변경 #166)
 * - 2026-12-06 명시적으로 찾은 객체({@code addFiltered})가 시스템 객체라서만 트리에서 빠졌으면("시스템 개체 표시" 꺼짐) 객체 필터로 빠진
 *   객체처럼 노드를 더함. 쿼리 편집기에서 pg_class, sys.objects, information_schema.TABLES, sys.dual을 Ctrl+클릭하면
 *   "찾지 못했습니다"였다. 설정은 읽기만 한다 (앱 변경 262, docs/chromite/swing-sql-editor-ergonomics.md)
 * - 2026-12-15 지운 객체의 노드를 모두 뺌({@link #removeObjectNodes}): 그 객체를 보이는 노드 전부와 그 객체에 딸린 객체(부모를 따라 올라가면
 *   그 객체가 나오는 것)의 노드. 전에는 처음 찾은 노드 하나만 빠져서 스키마의 가상 Indexes·Triggers 폴더(SQL Server, PostgreSQL, Oracle,
 *   MySQL/MariaDB 등)가 새로 고칠 때까지 지운 인덱스·트리거와 지운 테이블의 인덱스·트리거를 보였다. 되돌린 삭제(스크립트 미리 보기에서 취소)가
 *   그 폴더들로 돌아오도록 추가 쪽도 읽은 폴더 중 캐시가 그 객체를 담는 폴더에 넣는다({@link #addObjectToListingFolders}).
 *   있는 노드만 다루고 아무것도 읽지 않는다 (앱 변경 386, docs/chromite/swing-explorer-object-actions.md)
 * - 2026-12-19 {@link #removeObjectNodes}를 노드의 새로 고침이 객체가 서버에 없다고 볼 때도 부른다(DBNDatabaseNode#refreshNode, 결함 512,
 *   docs/chromite/navigator-refresh-dropped-object.md)
 * - 2026-12-26 {@link #getObjectNodes}: 한 객체의 노드 전부를 줌. 노드의 새로 고침이 같은 객체의 다른 노드도 다시 읽는다
 *   (DBNDatabaseNode#refreshNode, 작업 756, docs/chromite/navigator-refresh-second-node.md)
 */
public class DBNModel {

    //TODO: create real resource root node
    //this 'node' exist to avoid collision between resource folders and other root nodes
    //example: you can create 'datasources' folder, and nodeUri will be the same as for DBNProjectDatabases
    public static final String FAKE_RESOURCE_ROOT_NODE = "resources";
    private static final Log log = Log.getLog(DBNModel.class);

    private record NodePath(@NotNull List<String> pathItems) {
        @NotNull
        @Override
        public String toString() {
            return DBNNode.NODE_URI_PREFIX + pathItems;
        }
    }

    private final DBPPlatform platform;
    private final DBPWorkspace modelWorkspace;
    private DBNRoot root;
    private final List<INavigatorListener> listeners = new ArrayList<>();
    private transient INavigatorListener[] listenersCopy = null;
    private final transient List<DBNEvent> eventCache = new ArrayList<>();
    private final Map<DBSObject, Object> nodeMap = new HashMap<>();
    private final List<Function<DBNNode, Boolean>> nodeFilters = new ArrayList<>();
    private EventProcessingJob eventProcessingJob;

    private SMSessionContext modelAuthContext;

    /**
     * Creates navigator model.
     *
     * @param workspace Model workspace. If null then this is global navigator model. Otherwise it points to a session-like object.
     */
    public DBNModel(@NotNull DBPPlatform platform, @Nullable DBPWorkspace workspace) {
        this.platform = platform;
        this.modelWorkspace = workspace;
    }

    @NotNull
    public DBPPlatform getPlatform() {
        return platform;
    }

    @Nullable
    public DBPWorkspace getModelWorkspace() {
        return modelWorkspace;
    }

    @Nullable
    public List<? extends DBPProject> getModelProjects() {
        return modelWorkspace == null ? null : modelWorkspace.getProjects();
    }

    public SMSessionContext getModelAuthContext() {
        return modelAuthContext;
    }

    public void setModelAuthContext(SMSessionContext modelAuthContext) {
        this.modelAuthContext = modelAuthContext;
    }

    public boolean isGlobal() {
        return modelWorkspace == null;
    }

    public void initialize() {
        if (this.root != null) {
            throw new IllegalStateException("Can't initialize navigator model more than once");
        }
        this.root = new DBNRoot(this);

        if (isGlobal()) {
          this.eventProcessingJob =  new EventProcessingJob();
          this.eventProcessingJob.schedule();
        }
    }

    public void dispose() {
        if (this.eventProcessingJob != null) {
            this.eventProcessingJob.cancel();
        }
        if (root != null) {
            this.root.dispose(false);
            synchronized (nodeMap) {
                this.nodeMap.clear();
            }
            this.root = null;
        }
        synchronized (this.listeners) {
            if (!listeners.isEmpty()) {
                for (INavigatorListener listener : listeners) {
                    log.warn("Listener '" + listener + "' is not unregistered from DBM model");
                }
            }
            this.listeners.clear();
            this.listenersCopy = null;
        }
    }

    @NotNull
    public DBNRoot getRoot() {
        return root;
    }

    protected DBNProject createProjectNode(DBNRoot parent, DBPProject project) {
        return new DBNProject(parent, project);
    }

    @Nullable
    public DBNDatabaseNode findNode(@NotNull DBSObject object) {
        if (object instanceof DBNDatabaseNode dbNode) {
            return dbNode;
        } else {
            return this.getNodeByObject(object);
        }
    }

    @Nullable
    public DBNDatabaseNode getNodeByObject(@NotNull DBSObject object) {
        if (object instanceof DBNDatabaseNode dbNode) {
            return dbNode;
        }
        object = DBUtils.getPublicObjectContainer(object);

        Object obj;
        synchronized (nodeMap) {
            obj = nodeMap.get(object);
        }
        if (obj == null) {
            return null;
        } else if (obj instanceof DBNDatabaseNode dbNode) {
            return dbNode;
        } else if (obj instanceof List) {
            @SuppressWarnings("unchecked")
            List<DBNDatabaseNode> nodeList = (List<DBNDatabaseNode>) obj;
            if (nodeList.isEmpty()) {
                return null;
            }
            if (nodeList.size() > 1) {
                for (DBNDatabaseNode node : nodeList) {
                    if (node instanceof DBNDatabaseItem && !node.getMeta().isVirtual()) {
                        return node;
                    }
                }
            }
            // Get just first one
            return nodeList.getFirst();
        } else {
            // Never be here
            throw new IllegalStateException();
        }
    }

    @Nullable
    public DBNDatabaseNode getNodeByObject(@NotNull DBRProgressMonitor monitor, @Nullable DBSObject object, boolean addFiltered) {
        if (object instanceof DBSNavigatorObjectProvider provider) {
            // An object that is not itself in the tree (a list object found by name): the node of the object shown for it
            object = provider.getNavigatorObject();
        }
        if (object instanceof DBSEntity entity) {
            try {
                object = DBVUtils.getRealEntity(monitor, entity);
            } catch (DBException e) {
                log.debug("Error dereferencing virtual entity", e);
            }
        }
        if (object == null) {
            return null;
        }
        DBNDatabaseNode node = getNodeByObject(object);
        if (node != null) {
            return node;
        }
        DBSObject[] path = DBUtils.getObjectPath(object, true);
        for (int i = 0; i < path.length - 1; i++) {
            DBSObject item = path[i];
            DBSObject nextItem = path[i + 1];
            node = getNodeByObject(item);
            if (node == null) {
                return null;
            }
            try {
                cacheNodeChildren(monitor, node, nextItem, addFiltered);
            } catch (DBException e) {
                log.error(e.getMessage());
                return null;
            }
        }
        return getNodeByObject(object);
    }

    @NotNull
    private static NodePath getNodePath(@NotNull String path) {
        String prefix = DBNNode.NODE_URI_PREFIX;
        if (path.startsWith(prefix)) {
            path = path.substring(prefix.length());
        }

        final List<String> items = CommonUtils.splitString(path, '/');
        items.replaceAll(DBNUtils::decodeNodePath);
        return new NodePath(items);
    }

    @Nullable
    public DBNDataSource getDataSourceByPath(@NotNull DBPProject project, @NotNull String path) {
        DBNProject projectNode = getRoot().getProjectNode(project);
        if (projectNode == null) {
            return null;
        }
        NodePath nodePath = getNodePath(path);
        DBNProjectDatabases databaseRootNode = projectNode.getDatabases();
        int rootDbNodeIndex = nodePath.pathItems.indexOf(databaseRootNode.getNodeId());
        if (rootDbNodeIndex < 0) {
            return null;
        }
        Map<String, DBNDataSource> datasourceById = Arrays.stream(databaseRootNode.getDataSources())
            .collect(Collectors.toMap(DBNDataSource::getNodeId, Function.identity()));
        for (int i = rootDbNodeIndex + 1; i < nodePath.pathItems.size(); i++) {
            // it can be folder name or datasource id
            String potentialDatasourceId = nodePath.pathItems.get(i);
            if (datasourceById.containsKey(potentialDatasourceId)) {
                return datasourceById.get(potentialDatasourceId);
            }
        }

        return null;
    }

    /**
     * Find node by path.
     * Deprecated - use getNodeByPath with project parameter
     */
    @Nullable
    public DBNNode getNodeByPath(@NotNull DBRProgressMonitor monitor, @NotNull String path) throws DBException {
        final NodePath nodePath = getNodePath(path);
        return findNodeByPath(monitor, getRoot(), nodePath, 0);
    }

    /**
     * Converts a project-relative path to the full node path.
     *
     * @param project      Project to which the path is relative
     * @param relativePath Path relative to the project node, without path prefix.
     * @return Full node path with prefix, or {@code null} if the project node is not found or the path is not valid.
     */
    @Nullable
    public String toProjectPath(@NotNull DBPProject project, @NotNull String relativePath) {
        DBNProject projectNode = getRoot().getProjectNode(project);
        if (projectNode == null) {
            log.debug("Project node not found");
            return null;
        }
        NodePath path = getNodePath(relativePath);
        return projectNode.getNodeUri() + '/' + path.pathItems.stream()
            .map(DBNUtils::encodeNodePath)
            .collect(Collectors.joining("/"));
    }

    @Nullable
    public DBNNode getNodeByPath(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPProject project,
        @NotNull String path
    ) throws DBException {
        DBNProject projectNode = getRoot().getProjectNode(project);
        if (projectNode == null) {
            log.debug("Project node not found");
            return null;
        }
        NodePath nodePath = getNodePath(path);
       
        String projectNodePath = projectNode.getNodeUri();
        if (!path.startsWith(projectNodePath)) {
            throw new DBException("Node from another project");
        }
        int nodeLevel = getNodePath(projectNodePath).pathItems.size();
        return findNodeByPath(monitor, projectNode, nodePath, nodeLevel);
    }

    @Nullable
    private DBNNode findNodeByPath(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBNNode currentNode,
        @NotNull NodePath nodePath,
        int currentLevel
    ) throws DBException {
        if (CommonUtils.isEmpty(nodePath.pathItems)) {
            return currentNode;
        }
        if (currentLevel >= nodePath.pathItems.size()) {
            throw new DBException("Node level " + currentLevel + " out of range: " + (nodePath.pathItems.size() - 1));
        }
        String expectedNodePathName = nodePath.pathItems.get(currentLevel);
        //skip fake root resource node
        //1 because project node is 0, fake resource node must be 1 in the path
        if (currentLevel == 1 && FAKE_RESOURCE_ROOT_NODE.equals(expectedNodePathName)) {
            currentLevel++;
            expectedNodePathName = nodePath.pathItems.get(currentLevel);
        }
        DBNNode[] children = currentNode.getChildren(monitor);

        DBNNode detectedNode = null;
        if (children != null) {
            for (DBNNode child : children) {
                if (child.getNodeId().equals(expectedNodePathName)) {
                    detectedNode = child;
                    break;
                }
            }
        }

        if (detectedNode == null) {
            log.debug("Node '" + expectedNodePathName + "' not found in parent node '"
                + currentNode.getNodeUri() + "'." + "\nAllowed children: " + Arrays.toString(children));
            return null;
        }
        if (detectedNode instanceof DBNNodeExtension nodeExtension) {
            detectedNode = nodeExtension.resolveRealNode();
            if (detectedNode == null) {
                log.error("Error resolving extension node for " + nodeExtension);
                return null;
            }
        }

        if (currentLevel == nodePath.pathItems.size() - 1) {
            return detectedNode;
        } else {
            return findNodeByPath(monitor, detectedNode, nodePath, currentLevel + 1);
        }
    }


    private boolean cacheNodeChildren(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBNDatabaseNode node,
        @NotNull DBSObject objectToCache,
        boolean addFiltered
    ) throws DBException {
        DBNDatabaseNode[] children = node.getChildren(monitor);
        boolean cached = false;
        if (!ArrayUtils.isEmpty(children)) {
            DBNDatabaseFolder objectFolder = null;
            if (addFiltered) {
                // Only the object's own folder may take it in when it was filtered out: sibling folders of the same
                // class list different objects (findObjectFolder). Read them first so that the choice sees their items.
                for (DBNDatabaseFolder folder : getObjectFolders(children, objectToCache)) {
                    folder.getChildren(monitor);
                }
                objectFolder = findObjectFolder(children, objectToCache);
            }
            for (DBNDatabaseNode child : children) {
                if (child instanceof DBNDatabaseFolder folder) {
                    Class<?> itemsClass = folder.getChildrenClass();
                    if (itemsClass != null && itemsClass.isAssignableFrom(objectToCache.getClass())) {
                        cached = cacheNodeChildren(monitor, child, objectToCache, addFiltered && folder == objectFolder);
                        if (cached) {
                            break;
                        }
                    }
                } else if (child.getObject() == objectToCache) {
                    cached = true;
                    break;
                }
            }
            if (getNodeByObject(objectToCache) == null
                && DBUtils.getPublicObjectContainer(objectToCache.getParentObject()) == node.getObject()) {
                // A folder without an item type (a provider's tree that cannot name the class of its items) may hold it.
                // Read only under the object's own parent and only when no typed folder or item held it: other lookups read no more
                for (DBNDatabaseNode child : children) {
                    if (child instanceof DBNDatabaseFolder folder && folder.getChildrenClass() == null) {
                        folder.getChildren(monitor);
                        if (getNodeByObject(objectToCache) != null) {
                            cached = true;
                            break;
                        }
                    }
                }
            }
        }
        if (!cached && addFiltered && (node.isFiltered() || isHiddenSystemObject(node, objectToCache))) {
            // It seems this object was filtered out, by the node's object filter or because the tree hides system objects
            // As it was requested explicitly - let's add new node
            node.addChildItem(objectToCache);
            return true;
        }
        return false;
    }

    /**
     * Whether the tree leaves the object out only because it is a system object and the connection does not show system
     * objects (DBNDatabaseNode.loadTreeItems). The setting is read, never changed.
     */
    private static boolean isHiddenSystemObject(@NotNull DBNDatabaseNode node, @NotNull DBSObject object) {
        return DBUtils.isSystemObject(object) && !DBUtils.isHiddenObject(object)
            && !node.getDataSourceContainer().getNavigatorSettings().isShowSystemObjects();
    }

    @Nullable
    public DBNDatabaseNode getParentNode(@NotNull DBSObject object) {
        DBNDatabaseNode node = getNodeByObject(object);
        if (node != null) {
            if (node.getParentNode() instanceof DBNDatabaseNode dbNode) {
                return dbNode;
            } else {
                log.error("Object's " + object.getName() + "' parent node is not a database node: " + node.getParentNode());
                return null;
            }
        }
        DBSObject[] path = DBUtils.getObjectPath(object, false);
        DBSObject parentObject = DBUtils.getStructuralParent(object);
        for (DBSObject item : path) {
            node = getNodeByObject(item);
            if (node == null) {
                // Parent node read
                return null;
            }
            DBNDatabaseNode[] children = node.getChildNodes();
            if (ArrayUtils.isEmpty(children)) {
                // Parent node is not read
                return null;
            }

            if (item == DBUtils.getPublicObjectContainer(parentObject)) {
                // Try to find parent node withing children
                DBNDatabaseFolder folder = findObjectFolder(children, object);
                if (folder != null) {
                    return folder;
                }
                // It is actual parent and there are no folders
                return node;
            }
        }
        // Not found
        return null;
    }

    /**
     * The folders among a node's children whose items take the object's class.
     */
    @NotNull
    private static List<DBNDatabaseFolder> getObjectFolders(@NotNull DBNDatabaseNode[] children, @NotNull DBSObject object) {
        List<DBNDatabaseFolder> folders = new ArrayList<>(2);
        for (DBNDatabaseNode child : children) {
            if (child instanceof DBNDatabaseFolder folder) {
                Class<?> itemsClass = folder.getChildrenClass();
                if (itemsClass != null && itemsClass.isAssignableFrom(object.getClass())) {
                    folders.add(folder);
                }
            }
        }
        return folders;
    }

    /**
     * The folder among a node's children that holds the object, or null when no folder takes its class.
     * <p>
     * Several sibling folders may take the same class and split the objects by the property of their items
     * (SQL Server, Oracle and generic "Procedures" and "Functions" both take procedure objects), so the class alone
     * does not tell the folder. Then a read folder whose items list the object (in the model caches, which already
     * hold a new object when its add event comes) is the one; else a folder not read yet, as a read folder that does
     * not list the object cannot be it; else the first. Nothing is read when one folder takes the class.
     */
    @Nullable
    private static DBNDatabaseFolder findObjectFolder(@NotNull DBNDatabaseNode[] children, @NotNull DBSObject object) {
        List<DBNDatabaseFolder> folders = getObjectFolders(children, object);
        if (folders.size() <= 1) {
            return folders.isEmpty() ? null : folders.getFirst();
        }
        DBNDatabaseFolder notRead = null;
        for (DBNDatabaseFolder folder : folders) {
            if (folder.getChildNodes() == null) {
                if (notRead == null) {
                    notRead = folder;
                }
            } else if (folder.isCachedChildObject(object)) {
                return folder;
            }
        }
        return notRead != null ? notRead : folders.getFirst();
    }

    void addNode(@NotNull DBNDatabaseNode node, boolean reflect) {
        synchronized (nodeMap) {
            Object obj = nodeMap.get(node.getObject());
            if (obj == null) {
                // New node
                nodeMap.put(node.getObject(), node);
            } else if (obj instanceof DBNNode no) {
                // Second node - make a list
                List<DBNNode> nodeList = new ArrayList<>(2);
                nodeList.add(no);
                nodeList.add(node);
                nodeMap.put(node.getObject(), nodeList);
            } else if (obj instanceof List<?>) {
                // Multiple nodes
                @SuppressWarnings("unchecked")
                List<DBNNode> nodeList = (List<DBNNode>) obj;
                nodeList.add(node);
            }
        }
        if (reflect) {
            this.fireNodeEvent(new DBNEvent(this, DBNEvent.Action.ADD, DBNEvent.NodeChange.LOAD, node));
        }
    }

    void removeNode(@NotNull DBNDatabaseNode node, boolean reflect) {
        boolean badNode = false;
        synchronized (nodeMap) {
            Object obj = nodeMap.get(node.getObject());
            if (obj == null) {
                // No found
                badNode = true;
            } else if (obj instanceof DBNNode) {
                // Just remove it
                if (nodeMap.remove(node.getObject()) != node) {
                    badNode = true;
                }
            } else if (obj instanceof List<?>) {
                // Multiple nodes
                @SuppressWarnings("unchecked")
                List<DBNNode> nodeList = (List<DBNNode>) obj;
                if (!nodeList.remove(node)) {
                    badNode = true;
                }
                if (nodeList.isEmpty()) {
                    nodeMap.remove(node.getObject());
                }
            }
        }
        if (badNode) {
            log.warn("Remove unregistered meta node object " + node.getNodeDisplayName());
        } else {
            if (reflect) {
                this.fireNodeEvent(new DBNEvent(this, DBNEvent.Action.REMOVE, DBNEvent.NodeChange.UNLOAD, node));
            }
        }
    }

    /**
     * Removes the nodes of a database object the model removed (dropped, a creation undone, or found gone by a refresh of its
     * node, {@link DBNDatabaseNode#refreshNode}): every node that shows the
     * object, and every node of an object that belongs to it (its parent chain reaches the object). An object can be shown
     * in several folders (a table's Indexes folder and the schema's virtual Indexes folder list the same index), and the
     * objects of a dropped table (its indexes and triggers) stay listed in such folders, where no event of their own comes.
     * <p>
     * Only nodes that exist are removed, each from its parent with its own remove event: nothing is read, a folder that
     * was never expanded stays unread. A node under another removed node goes with that node. The node map is only read
     * under its lock; the nodes are removed after it, as removing takes the lock again and fires events.
     */
    void removeObjectNodes(@NotNull DBSObject object) {
        DBSObject key = DBUtils.getPublicObjectContainer(object);
        Set<DBNDatabaseNode> removed = Collections.newSetFromMap(new IdentityHashMap<>());
        synchronized (nodeMap) {
            for (Map.Entry<DBSObject, Object> entry : nodeMap.entrySet()) {
                if (entry.getKey() != null && (entry.getKey() == key || isWithin(entry.getKey(), object, key))) {
                    for (DBNNode node : getNodeList(entry.getValue())) {
                        // Object nodes only: a folder's object is the folder itself, a connection is removed by its registry
                        if (node instanceof DBNDatabaseItem || node instanceof DBNDatabaseDynamicItem) {
                            removed.add((DBNDatabaseNode) node);
                        }
                    }
                }
            }
        }
        for (DBNDatabaseNode node : removed) {
            if (!hasAncestorIn(node, removed) && node.getParentNode() instanceof DBNDatabaseNode parent) {
                parent.removeChildNode(node);
            }
        }
    }

    /**
     * Adds an object the model added (created, or a removal undone) to the read folders that list it besides the parent
     * folder the caller added it to: the folders of the object's ancestors whose items, read from the model caches only,
     * list it (the schema's virtual Indexes folder for a new index). The counterpart of {@link #removeObjectNodes}: a
     * drop cancelled in its script preview brings the object back to every folder it left. Folders not read stay unread.
     */
    void addObjectToListingFolders(@NotNull DBSObject object) {
        List<DBNDatabaseFolder> folders = new ArrayList<>();
        synchronized (nodeMap) {
            for (Object value : nodeMap.values()) {
                for (DBNNode node : getNodeList(value)) {
                    if (node instanceof DBNDatabaseFolder folder && folder.getChildNodes() != null) {
                        Class<?> itemsClass = folder.getChildrenClass();
                        Object folderObject = folder.getValueObject();
                        if (itemsClass != null && itemsClass.isInstance(object) && folderObject instanceof DBSObject container
                            && isWithin(object, container, DBUtils.getPublicObjectContainer(container))) {
                            folders.add(folder);
                        }
                    }
                }
            }
        }
        for (DBNDatabaseFolder folder : folders) {
            // Sibling folders may take the same class and list different objects: the folder's own items tell
            if (!folder.hasChildItem(object) && folder.isCachedChildObject(object)) {
                folder.addChildItem(object);
            }
        }
    }

    /**
     * The nodes that show the object now: several folders may list the same one.
     */
    @NotNull
    List<DBNDatabaseNode> getObjectNodes(@NotNull DBSObject object) {
        List<DBNDatabaseNode> nodes = new ArrayList<>();
        synchronized (nodeMap) {
            Object value = nodeMap.get(object);
            if (value != null) {
                for (DBNNode node : getNodeList(value)) {
                    if (node instanceof DBNDatabaseNode databaseNode) {
                        nodes.add(databaseNode);
                    }
                }
            }
        }
        return nodes;
    }

    @NotNull
    private static List<DBNNode> getNodeList(@NotNull Object mapValue) {
        if (mapValue instanceof DBNNode node) {
            return List.of(node);
        }
        @SuppressWarnings("unchecked")
        List<DBNNode> nodeList = (List<DBNNode>) mapValue;
        return new ArrayList<>(nodeList);
    }

    /**
     * True if the container is among the object's parents (not the object itself).
     */
    private static boolean isWithin(@NotNull DBSObject object, @NotNull DBSObject container, @Nullable DBSObject publicContainer) {
        // Bounded walk: a broken parent chain must not hang the event thread
        DBSObject parent = object.getParentObject();
        for (int depth = 0; parent != null && depth < 64; depth++) {
            if (parent == container || parent == publicContainer) {
                return true;
            }
            parent = parent.getParentObject();
        }
        return false;
    }

    private static boolean hasAncestorIn(@NotNull DBNNode node, @NotNull Set<DBNDatabaseNode> nodes) {
        for (DBNNode parent = node.getParentNode(); parent != null; parent = parent.getParentNode()) {
            if (parent instanceof DBNDatabaseNode databaseNode && nodes.contains(databaseNode)) {
                return true;
            }
        }
        return false;
    }

    public void addListener(@NotNull INavigatorListener listener) {
        synchronized (this.listeners) {
            if (this.listeners.contains(listener)) {
                log.warn("Listener " + listener + " already registered in model");
            } else {
                this.listeners.add(listener);
            }
            this.listenersCopy = this.listeners.toArray(new INavigatorListener[0]);
        }
    }

    public void removeListener(@NotNull INavigatorListener listener) {
        synchronized (this.listeners) {
            if (!this.listeners.remove(listener)) {
                log.warn("Listener " + listener + " wasn't registered in model");
            }
            this.listenersCopy = this.listeners.toArray(new INavigatorListener[0]);
        }
    }

    public void fireNodeUpdate(@NotNull Object source, @NotNull DBNNode node, @NotNull DBNEvent.NodeChange nodeChange) {
        this.fireNodeEvent(new DBNEvent(source, DBNEvent.Action.UPDATE, nodeChange, node));
    }

    public void fireNodeEvent(@NotNull DBNEvent event) {
        if (!isGlobal() || platform.isShuttingDown()) {
            return;
        }
        synchronized (eventCache) {
            eventCache.add(event);
        }
    }

    @NotNull
    public static synchronized DBPImage getStateOverlayImage(@NotNull DBPImage image, @Nullable DBSObjectState state) {
        if (state == null) {
            // Empty state
            return image;
        }
        final DBPImage overlayImage = state.getOverlayImage();
        if (overlayImage == null) {
            // No overlay
            return image;
        }
        if (image instanceof DBIconComposite ic) {
            // driver icons may be shared by connected and disconnected data sources
            return new DBIconComposite(ic.getMain(), ic.isDisabled(), ic.getTopLeft(), ic.getTopRight(),
                ic.getBottomLeft(), overlayImage);
        }
        return new DBIconComposite(image, false, null, null, null, overlayImage);
    }

    public static void updateConfigAndRefreshDatabases(@NotNull DBNNode node) {
        for (DBNNode parentNode = node; parentNode != null; parentNode = parentNode.getParentNode()) {
            if (parentNode instanceof DBNProjectDatabases projectDatabases) {
                projectDatabases.getDataSourceRegistry().flushConfig();
                projectDatabases.refreshChildren();
                break;
            }
        }
    }

    public void ensureProjectLoaded(@NotNull DBPProject project) {
        DBNProject projectNode = root == null ? null : root.getProjectNode(project);
        if (projectNode != null) {
            projectNode.getDatabases();
        }
    }

    public void addFilter(@NotNull Function<DBNNode, Boolean> filter) {
        nodeFilters.add(filter);
    }

    boolean isNodeVisible(@NotNull DBNNode node) {
        if (!nodeFilters.isEmpty()) {
            for (Function<DBNNode, Boolean> f : nodeFilters) {
                if (!f.apply(node)) {
                    return false;
                }
            }
        }
        return true;
    }

    private class EventProcessingJob extends Job {

        EventProcessingJob() {
            super("Navigator notifier");
            setSystem(true);
        }

        @Override
        protected IStatus run(IProgressMonitor monitor) {
            Thread.currentThread().setName("Database navigator events processor");
            while (!platform.isShuttingDown()) {
                RuntimeUtils.pause(100);
                final INavigatorListener[] realListeners;
                synchronized (listeners) {
                    realListeners = listenersCopy;
                }
                if (realListeners == null || realListeners.length == 0) {
                    continue;
                }
                final DBNEvent[] realEvents;
                synchronized (eventCache) {
                    if (eventCache.isEmpty()) {
                        continue;
                    }
                    realEvents = eventCache.toArray(new DBNEvent[0]);
                    eventCache.clear();
                }

                try {
                    DBWorkbench.getPlatformUI().executeInMainThread(() -> {
                        for (DBNEvent realEvent : realEvents) {
                            for (INavigatorListener listener : listenersCopy) {
                                listener.nodeChanged(realEvent);
                            }
                        }
                    });
                } catch (Exception e) {
                    log.error(e);
                }
            }
            return Status.OK_STATUS;
        }
    }

}
