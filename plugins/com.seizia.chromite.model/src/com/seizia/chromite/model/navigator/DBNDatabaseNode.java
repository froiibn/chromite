/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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

import org.eclipse.core.runtime.Status;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.access.DBAObject;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.navigator.meta.DBXTreeFolder;
import com.seizia.chromite.model.navigator.meta.DBXTreeItem;
import com.seizia.chromite.model.navigator.meta.DBXTreeNode;
import com.seizia.chromite.model.navigator.meta.DBXTreeObject;
import com.seizia.chromite.model.runtime.DBRProgressListener;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.DBRRunnableParametrized;
import com.seizia.chromite.model.runtime.LocalCacheProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.model.struct.rdb.DBSPackage;
import com.seizia.chromite.model.struct.rdb.DBSSchema;
import com.seizia.chromite.model.struct.rdb.DBSSequence;
import com.seizia.chromite.runtime.DBInterruptedException;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.BeanUtils;
import org.jkiss.utils.CommonUtils;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.util.*;
import java.util.function.Function;

/**
 * DBNDatabaseNode
 *
 * 설계: 자식 읽기(getChildren, reloadChildren)는 노드 잠금 밖에서 DB를 읽고, 다 읽은 뒤 잠금 안에서 목록이 그 사이 바뀌지 않았을 때만
 * 자기 목록을 둔다(keepChildren). 잠금을 읽는 동안 쥐면 다른 읽기(UI 포함)가 모두 기다리고, 읽기 자신이 기다리는 것(연결, 대화상자)과
 * 교착할 수 있다(upstream이 2021년에 메서드 잠금을 뺀 이유). 두지 못한 읽기는 만든 노드를 버리고(discardNodes) 둔 목록을 준다.
 * 노드의 새로 고침(refreshNode)은 같은 객체의 다른 노드도 다시 읽는다(refreshOtherNodes, 2026-12-26 작업 756에서 더함). 상위 테이블의
 * Child tables 폴더와 Tables 폴더에 함께 보이는 테이블은 새로 고친 곳만 새 목록을 보였다(docs/chromite/navigator-refresh-second-node.md).
 *
 * 변경 이력:
 * - 2026-11-07 isCachedChildObject: 같은 객체 클래스를 받는 형제 폴더 중 객체를 담는 폴더를 캐시만 읽어 가린다
 *   (DBNModel#getParentNode, docs/chromite/swing-frontend.md "새 객체의 부모 폴더")
 * - 2026-12-15 removeChildNode: 객체가 같은 첫 자식이 아니라 그 자식 노드를 뺀다. 한 객체를 여러 폴더가 보일 때 모델이 노드마다
 *   뺀다(DBNModel#removeObjectNodes, 앱 변경 386, docs/chromite/swing-explorer-object-actions.md)
 * - 2026-12-19 refreshNode: 새로 고친 객체가 서버에 없으면(refreshObject가 null) 부모 폴더의 첫 자식 하나가 아니라 그 객체와 딸린
 *   객체의 노드를 모두 뺀다(DBNModel#removeObjectNodes). 첫 자식 하나만 빼서 스키마의 가상 Indexes·Triggers 폴더에 그 객체나
 *   딸린 인덱스·트리거가 남았다. 쓰지 않게 된 removeChildItem을 지움 (결함 512, docs/chromite/navigator-refresh-dropped-object.md)
 * - 2026-12-20 같은 노드의 자식을 동시에 처음 읽으면 먼저 끝난 읽기의 목록 하나만 두고 모든 호출자가 그 목록을 받음. 전에는 읽기마다 만든
 *   노드 중 마지막 목록이 남아, 다른 호출자는 모델 트리에 없는 노드(사건을 받지 못하고 모델에 등록된 채 남음)를 받았다. 취소되거나 실패하거나
 *   그 사이 자식이 지워진(연결 닫힘) 읽기와 새로 고침도 목록을 두지 않고 만든 노드를 버림 (결함 591, docs/chromite/navigator-children-read.md)
 * - 2026-12-26 열 목록을 읽은 뒤 열 아이콘이 쓰는 키도 읽음(readAttributeKeys, {@link DBSAttributeKeyReader}). 아이콘은 그릴 때 캐시만 보아서,
 *   키를 읽는 다른 일이 있기 전에는 기본 키 열에 열쇠가 없었다 (작업 755, docs/chromite/column-key-icons.md)
 * - 2026-12-28 {@link #readItemObjects}: 필터가 가린 객체까지 읽음. {@link #createDetachedNode}: 트리에 없는 객체(테이블을 합쳐 보이는 연결의
 *   스키마)의 노드. 스키마 비교가 가려진 것과 없는 것을 가른다 (작업 1073,
 *   docs/chromite/schema-compare.md "읽지 못한 것과 없는 것")
 * - 2027-01-02 새로 고친 목록이 비어도 옛 자식을 버림({@link #removeMissingNodes}). 한 종류의 마지막 객체를 다른 연결이 지우면 노드가 트리에서만
 *   빠지고 버려지지 않아, 열린 세부 정보와 디자이너가 지운 것을 몰랐다. 부모의 목록에 없는 노드도 객체가 지워지면 버림({@link #removeChildNode})
 *   (작업 1443, docs/chromite/navigator-refresh-dropped-object.md "한 종류의 마지막 개체")
 */
public abstract class DBNDatabaseNode extends DBNNode implements DBNLazyNode, DBSWrapper, DBPContextProvider, DBPDataSourceContainerProvider {

    private static final DBNDatabaseNode[] EMPTY_NODES = new DBNDatabaseNode[0];

    private volatile boolean locked;
    protected volatile DBNDatabaseNode[] childNodes;
    /**
     * Counts the replacements of the whole child list (a read kept, the children cleared), under the node's lock. A read
     * keeps its list only while the count is the one it started from ({@link #keepChildren}).
     */
    private int childrenVersion;
    private boolean filtered;

    protected DBNDatabaseNode(DBNNode parentNode) {
        super(parentNode);
    }

    void registerNode() {
        DBNModel model = getModel();
        if (model != null) {
            model.addNode(this, false);
        }
    }

    void unregisterNode(boolean reflect) {
        DBNModel model = getModel();
        if (model != null) {
            model.removeNode(this, reflect);
        }
    }

    @Override
    protected void dispose(boolean reflect) {
        clearChildren(reflect);
        super.dispose(reflect);
    }

    @NotNull
    @Override
    public String getNodeType() {
        if (getObject() == null) {
            return "";
        }
        DBXTreeNode meta = getMeta();
        return meta.getNodeTypeLabel(getObject().getDataSource(), null); //$NON-NLS-1$
    }

    @NotNull
    @Override
    public String getNodeDisplayName() {
        return CommonUtils.notNull(getPlainNodeName(false, true), "");
    }

    /**
     * Get name with parameters
     *
     * @param useSimpleName do not append any qualifiers to the name. Usually sued for functions like rename
     * @param showDefaults  return some default value if actual name is empty. otherwise returns null
     */
    @Nullable
    public String getPlainNodeName(boolean useSimpleName, boolean showDefaults) {
        DBSObject object = getObject();
        if (object == null) {
            return showDefaults ? DBConstants.NULL_VALUE_LABEL : null;
        }
        String objectName;
        if (!useSimpleName) {
            if (object instanceof DBPOverloadedObject ovrObject) {
                objectName = ovrObject.getOverloadedName();
            } else if (isVirtual() &&
                getParentNode() instanceof DBNDatabaseNode dbNode &&
                object.getParentObject() != null &&
                object.getParentObject() != dbNode.getValueObject())
            {
                objectName = object.getParentObject().getName() + "." + object.getName();
            } else {
                DBPDataSource dataSource = object.getDataSource();
                if (object instanceof DBSEntity && dataSource != null &&
                    dataSource.getContainer().getNavigatorSettings().isMergeEntities()
                ) {
                    objectName = DBUtils.getObjectFullName(object, DBPEvaluationContext.UI);
                } else {
                    objectName = object.getName();
                }
            }
        } else {
            objectName = object.getName();
        }

        if (showDefaults && CommonUtils.isEmpty(objectName)) {
            objectName = object.toString();
            if (CommonUtils.isEmpty(objectName)) {
                if (!object.isPersisted()) {
                    objectName = ""; //$NON-NLS-1$
                } else {
                    objectName = "...?"; //$NON-NLS-1$
                }
            }
        }
        return objectName;
    }

    @Nullable
    @Override
    public String getNodeBriefInfo() {
        if (getObject() instanceof DBPToolTipObject ttObject) {
            return ttObject.getObjectToolTip();
        } else {
            return super.getNodeBriefInfo();
        }
    }

    @NotNull
    @Override
    public String getNodeFullName() {
        if (getObject() instanceof DBPQualifiedObject qo) {
            return qo.getFullyQualifiedName(DBPEvaluationContext.UI);
        } else {
            return super.getNodeFullName();
        }
    }

    @Nullable
    @Override
    public String getNodeDescription() {
        return getObject() == null ? null : getObject().getDescription();
    }

    @Nullable
    @Override
    public DBPImage getNodeIcon() {
        final DBSObject object = getObject();
        DBPImage image = DBValueFormatting.getObjectImage(object, false);
        if (image == null) {
            DBXTreeNode meta = getMeta();
            image = meta.getIcon(this);
        }
        if (image != null && object instanceof DBPStatefulObject so) {
            image = DBNModel.getStateOverlayImage(image, so.getObjectState());
        }
        return image;
    }

    @Override
    public boolean allowsChildren() {
        return !isDisposed() && (this.getMeta().hasChildren(this) || hasDynamicStructChildren());
    }

    @Override
    public boolean allowsNavigableChildren() {
        return !isDisposed() && this.getMeta().hasChildren(this, true);
    }

    public boolean hasChildren(@NotNull DBRProgressMonitor monitor, @NotNull DBXTreeNode childType) throws DBException {
        if (isDisposed()) {
            return false;
        }
        DBNDatabaseNode[] children = getChildren(monitor);
        if (!ArrayUtils.isEmpty(children)) {
            for (DBNDatabaseNode child : children) {
                if (child.getMeta() == childType) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Reads the children on the first call and keeps them. The read runs outside the node's lock: it connects and queries
     * the database, and a lock held across that would block every other reader of the node (the UI's included) and could
     * deadlock with what the read itself waits for. So first reads of one node can run at once, each making its own
     * child nodes. Only the read that finishes first keeps its list ({@link #keepChildren}); every other read discards
     * the nodes it made and returns the kept list, so every caller gets the nodes of the model's tree.
     */
    @Nullable
    @Override
    public DBNDatabaseNode[] getChildren(@NotNull DBRProgressMonitor monitor) throws DBException {
        boolean needsLoad;
        int version;
        synchronized (this) {
            needsLoad = childNodes == null && hasChildren(false);
            version = childrenVersion;
        }
        if (needsLoad && !monitor.isForceCacheUsage()) {
            if (this.initializeNode(monitor, null)) {
                final List<DBNDatabaseNode> tmpList = new ArrayList<>();
                boolean kept = false;
                try {
                    this.filtered = false;
                    loadChildren(monitor, getMeta(), null, tmpList, this, true);
                    kept = keepChildren(monitor, version, tmpList);
                } finally {
                    if (!kept) {
                        discardNodes(tmpList, null);
                    }
                }
                if (kept) {
                    this.afterChildRead();
                }
            } else {
                throw new DBInterruptedException("Connection was canceled");
            }
        }
        return childNodes;
    }

    protected void afterChildRead() {
        // Do nothing
    }

    /**
     * Makes a finished read of the children the node's child list, unless the read was cancelled (a cancelled read may
     * have stopped half way) or the list was replaced since the read started: another read of the same children finished
     * first (two first reads, or a read that the read itself caused on the same thread), or the children were cleared
     * (connection closed, node disposed). The node's lock is held only for this check and the assignment.
     *
     * @return true if the list was kept; otherwise the caller discards the nodes it made ({@link #discardNodes})
     */
    private boolean keepChildren(@NotNull DBRProgressMonitor monitor, int version, @NotNull List<DBNDatabaseNode> children) {
        if (monitor.isCanceled()) {
            return false;
        }
        synchronized (this) {
            if (version != childrenVersion) {
                return false;
            }
            childNodes = children.isEmpty() ? EMPTY_NODES : children.toArray(new DBNDatabaseNode[0]);
            childrenVersion++;
            return true;
        }
    }

    /**
     * Disposes the child nodes a read made but did not keep, except the nodes of the old list it reused. No events:
     * the nodes were never in the child list, so no listener knows them. A node registers itself in the model when it is
     * made, so a node that is not disposed would stay registered as a node of its object.
     */
    private static void discardNodes(@NotNull List<DBNDatabaseNode> nodes, @Nullable DBNDatabaseNode[] oldList) {
        Set<DBNDatabaseNode> reused = Collections.newSetFromMap(new IdentityHashMap<>());
        if (oldList != null) {
            Collections.addAll(reused, oldList);
        }
        for (DBNDatabaseNode node : nodes) {
            if (!reused.contains(node)) {
                DBNUtils.disposeNode(node, false);
            }
        }
    }

    @Nullable
    DBNDatabaseNode[] getChildNodes() {
        return childNodes;
    }

    boolean hasChildItem(@NotNull DBSObject object) {
        if (childNodes != null) {
            for (DBNDatabaseNode child : childNodes) {
                if (child.getObject() == object) {
                    return true;
                }
            }
        }
        return false;
    }

    void addChildItem(@NotNull DBSObject object) {
        DBXTreeNode metaChildren = getItemsMeta();
        if (metaChildren == null) {
            // There is no item meta. Maybe we are under some folder structure
            // Let's find a folder with right type
            metaChildren = getFolderMeta(object.getClass());
        }
        if (metaChildren != null) {
            final DBNDatabaseItem newChild = new DBNDatabaseItem(this, metaChildren, object);
            synchronized (this) {
                childNodes = ArrayUtils.add(DBNDatabaseNode.class, childNodes, newChild);
            }
            getModel().fireNodeEvent(new DBNEvent(this, DBNEvent.Action.ADD, DBNEvent.NodeChange.LOAD, newChild));
        } else {
            log.error("Cannot add child item to " + getNodeDisplayName() + ". Conditions doesn't met"); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    /**
     * Removes this child node itself, not the first child showing its object: the model removes every node of a removed
     * object ({@link DBNModel#removeObjectNodes}). A node that is not listed (hidden by a filter set after a window opened it)
     * is disposed too, which tells the window that the object is gone.
     */
    void removeChildNode(@NotNull DBNDatabaseNode child) {
        synchronized (this) {
            if (childNodes != null) {
                for (int i = 0; i < childNodes.length; i++) {
                    if (childNodes[i] == child) {
                        childNodes = ArrayUtils.remove(DBNDatabaseNode.class, childNodes, i);
                        break;
                    }
                }
            }
        }
        if (!child.isDisposed()) {
            DBNUtils.disposeNode(child, true);
        }
    }

    @Override
    void clearNode(boolean reflect) {
        clearChildren(reflect);
    }

    /**
     * Reorder children nodes
     */
    public void updateChildrenOrder(boolean reflect) {
        try {
            refreshNodeContent(new VoidProgressMonitor(), getObject(), this, reflect);
        } catch (DBException e) {
            log.error("Error reordering node children", e);
        }

    }

    @Override
    public boolean needsInitialization() {
        return childNodes == null && hasChildren(false);
    }

    @Override
    public boolean isLocked() {
        return locked || super.isLocked();
    }

    public boolean initializeNode(@Nullable DBRProgressMonitor monitor, @Nullable DBRProgressListener onFinish) throws DBException {
        if (onFinish != null) {
            onFinish.onTaskFinished(Status.OK_STATUS);
        }
        return true;
    }

    /**
     * Refreshes node.
     * If refresh cannot be done in this level then refreshes parent node.
     * Do not actually changes navigation tree. If some underlying object is refreshed it must fire DB model
     * event which will cause actual tree nodes refresh. Underlying object could present multiple times in
     * navigation model - each occurrence will be refreshed then.
     * An object whose refresh gives null no longer exists: its nodes and those of the objects that belong to it are removed.
     *
     * @param monitor progress monitor
     * @param source  source object
     * @return real refreshed node, or null if nothing was refreshed (a locked node) or the object no longer exists
     * @throws DBException on any internal exception
     */
    @Nullable
    @Override
    public DBNNode refreshNode(@NotNull DBRProgressMonitor monitor, @Nullable Object source) throws DBException {
        if (isLocked()) {
            log.warn("Attempt to refresh locked node '" + getNodeDisplayName() + "'"); //$NON-NLS-1$ //$NON-NLS-2$
            return null;
        }
        DBSObject object = getObject();
        if (object instanceof DBPRefreshableObject refreshableObject) {
            DBPDataSource dataSource = object.getDataSource();
            if (object.isPersisted() && dataSource != null) {
                DBSObject[] newObject = new DBSObject[1];
                // Taken before the refresh, which may give a new object: the nodes are registered with the old one
                List<DBNDatabaseNode> objectNodes = getModel().getObjectNodes(object);
                DBExecUtils.tryExecuteRecover(monitor, dataSource, param ->
                    newObject[0] = refreshableObject.refreshObject(monitor));
                if (newObject[0] == null) {
                    // The object is gone: every node of it (several folders may list it) and of the objects that belong to it
                    DBNModel model = getModel();
                    if (model != null) {
                        model.removeObjectNodes(object);
                    }
                    return null;
                } else {
                    refreshNodeContent(monitor, newObject[0], source, true);
                    refreshOtherNodes(monitor, newObject[0], objectNodes);
                    return this;
                }
            } else {
                // Not persisted node - nothing to refresh
                getModel().fireNodeUpdate(source, this, DBNEvent.NodeChange.REFRESH);
                return this;
            }
        } else {
            return super.refreshNode(monitor, source);
        }
    }

    /**
     * Shows the refreshed object in its other nodes too. Their children are read again only where they were read, mostly from
     * what this refresh put in the caches. The source of their events is the model, not the caller: a view leaves out the
     * events of its own refresh, as it shows the node it refreshed itself, but it does not know about these nodes.
     */
    private void refreshOtherNodes(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSObject newObject,
        @NotNull List<DBNDatabaseNode> objectNodes
    ) {
        for (DBNDatabaseNode node : objectNodes) {
            // A node below this one was read again with it; a locked node is being refreshed by someone else
            if (node == this || node.isDisposed() || node.isLocked() || node.isChildOf(this)) {
                continue;
            }
            if (monitor.isCanceled()) {
                return;
            }
            try {
                node.refreshNodeContent(monitor, newObject, getModel(), true);
            } catch (DBException e) {
                // The node the user refreshed is up to date
                log.warn("Can't refresh the other node of '" + node.getNodeDisplayName() + "'", e);
            }
        }
    }

    private void refreshNodeContent(final DBRProgressMonitor monitor, DBSObject newObject, Object source, boolean reflect)
    throws DBException {
        if (isDisposed()) {
            return;
        }
        this.locked = true;
        DBNModel model = getModel();
        try {
            if (newObject != getObject()) {
                reloadObject(monitor, newObject);
            }

            this.reloadChildren(monitor, source, reflect);

            if (reflect) model.fireNodeUpdate(source, this, DBNEvent.NodeChange.REFRESH);
        } finally {
            this.locked = false;
        }
    }

    private void clearChildren(boolean reflect) {
        DBNDatabaseNode[] childrenCopy;
        synchronized (this) {
            childrenCopy = childNodes == null ? null : Arrays.copyOf(childNodes, childNodes.length);
            childNodes = null;
            // A read still running started before this: it must not bring the cleared children back
            childrenVersion++;
        }
        if (childrenCopy != null) {
            for (DBNNode child : childrenCopy) {
                DBNUtils.disposeNode(child, reflect);
            }
        }
    }

    private void loadChildren(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBXTreeNode meta,
        @Nullable DBNDatabaseNode[] oldList,
        @NotNull List<DBNDatabaseNode> toList,
        @NotNull Object source,
        boolean reflect
    ) throws DBException {
        if (monitor.isCanceled()) {
            return;
        }

        List<DBXTreeNode> childMetas = meta.getChildren(this);
        if (CommonUtils.isEmpty(childMetas)) {
            // Get top-most parent node
            if (!isDynamicStructObject()) {
                return;
            }
            DBNDatabaseDynamicItem[] dsc = getDynamicStructChildren();
            if (dsc == null) {
                return;
            }
            Collections.addAll(toList, dsc);
            return;
        }
        DBSObject object = getObject();
        if (object == null) {
            // disposed?
            return;
        }
        DBPDataSourceContainer container = getDataSourceContainer();
        DBNBrowseSettings navSettings = container.getNavigatorSettings();
        final boolean showSystem = navSettings.isShowSystemObjects();
        final boolean showOnlyEntities = navSettings.isShowOnlyEntities();
        final boolean hideFolders = navSettings.isHideFolders();
        boolean mergeEntities = navSettings.isMergeEntities();
        boolean supportsOptionalFolders = false;
        DBPDataSource dataSource = container.getDataSource();
        if (dataSource instanceof DBPDataSourceWithOptionalElements swoe) {
            supportsOptionalFolders = swoe.hasOptionalFolders();
        }

        for (DBXTreeNode child : childMetas) {
            if (monitor.isCanceled()) {
                break;
            }
            if (showOnlyEntities && !isEntityMeta(child)) {
                continue;
            }

            if (child instanceof DBXTreeItem item) {
                /*if (hideSchemas && isSchemaItem(item)) {
                    // Merge
                } else */{
                    boolean isLoaded = loadTreeItems(monitor, item, oldList, toList, source, showSystem, hideFolders, mergeEntities, reflect);
                    if (!isLoaded && item.isOptional() && item.getRecursiveLink() == null) {
                        // This may occur only if no child nodes was read
                        // Then we try to go on next DBX level
                        loadChildren(monitor, item, oldList, toList, source, reflect);
                    }
                }
            } else if (child instanceof DBXTreeFolder treeFolder) {
                if (hideFolders || ((mergeEntities || supportsOptionalFolders) && treeFolder.isOptional())) {
                    if (child.isVirtual() || treeFolder.isAdminFolder()) {
                        continue;
                    }
                    // Fall down
                    loadChildren(monitor, child, oldList, toList, source, reflect);
                } else {
                    String optionalPath = treeFolder.getOptionalItem();
                    if (optionalPath != null) {
                        DBXTreeItem optionalItem = treeFolder.getChildByPath(optionalPath);
                        if (optionalItem == null) {
                            log.error("Optional item '" + optionalPath + "' not found in folder " + child.getId());
                        } else {
                            Object optionalValue = extractPropertyValue(monitor, getValueObject(), optionalItem);
                            if (optionalValue == null || (optionalValue instanceof Collection<?> col && col.isEmpty())) {
                                // Go on next DBX level
                                loadChildren(monitor, optionalItem, oldList, toList, source, reflect);
                                continue;
                            }
                        }
                    }
                    addNewOrRefreshOldNode(monitor, oldList, toList, source, reflect, treeFolder, n -> new DBNDatabaseFolder(this, n));
                }
            } else if (child instanceof DBXTreeObject treeObject) {
                if (hideFolders) {
                    continue;
                }
                addNewOrRefreshOldNode(monitor, oldList, toList, source, reflect, treeObject, n -> new DBNDatabaseObject(this, n));
            } else {
                log.warn("Unsupported meta node type: " + child); //$NON-NLS-1$
            }
        }

        if (reflect && filtered) {
            getModel().fireNodeUpdate(this, this, DBNEvent.NodeChange.REFRESH);
        }
    }

    private <T extends DBXTreeNode> void addNewOrRefreshOldNode(
        @NotNull DBRProgressMonitor monitor,
        @Nullable DBNDatabaseNode[] oldList,
        @NotNull List<DBNDatabaseNode> toList,
        @NotNull Object source,
        boolean reflect,
        @NotNull T child,
        @NotNull Function<? super T, DBNDatabaseNode> factory
    ) throws DBException {
        if (oldList != null) {
            // Try to find old object with the same meta
            for (DBNDatabaseNode oldObject : oldList) {
                if (oldObject.getMeta().equals(child)) {
                    oldObject.reloadChildren(monitor, source, reflect);
                    toList.add(oldObject);
                    return;
                }
            }
        }

        // Load new object
        toList.add(factory.apply(child));
    }

    public boolean isDynamicStructObject() {
        DBXTreeNode meta = getMeta();
        if (meta instanceof DBXTreeFolder folder) {
            List<DBXTreeNode> children = folder.getChildren(this);
            if (children.size() == 1) {
                meta = children.getFirst();
            }
        }
        if (meta instanceof DBXTreeItem item) {
            Class<?> childrenClass = getChildrenClass(item);
            return childrenClass != null && DBSTypedObject.class.isAssignableFrom(childrenClass);
        }
        return false;
    }

    protected DBNDatabaseDynamicItem[] getDynamicStructChildren() {
        if (getObject() instanceof DBSTypedObject typedObject) {
            DBSDataType dataType = DBUtils.getDataType(getDataSource(), typedObject);
            if (dataType instanceof DBSEntity dtEntity) {
                try {
                    List<? extends DBSEntityAttribute> attributes = dtEntity.getAttributes(new VoidProgressMonitor());
                    if (attributes == null) {
                        return null;
                    }
                    return attributes.stream().map(o -> new DBNDatabaseDynamicItem(this, o))
                        .toArray(DBNDatabaseDynamicItem[]::new);
                } catch (DBException e) {
                    log.error(e);
                }
            }
        }
        return new DBNDatabaseDynamicItem[0];
    }

    protected boolean hasDynamicStructChildren() {
        if (getObject() instanceof DBSTypedObject typedObject) {
            DBSDataType dataType = DBUtils.getDataType(getDataSource(), typedObject);
            return isStructDataType(dataType);
        }
        return false;
    }

    private static boolean isStructDataType(DBSDataType dataType) {
        if (dataType == null) {
            return false;
        }
        try {
            return switch (dataType.getDataKind()) {
                case ARRAY -> isStructDataType(dataType.getComponentType(new VoidProgressMonitor()));
                case STRUCT -> dataType instanceof DBSEntity;
                default -> false;
            };
        } catch (Exception e) {
            log.debug(e);
            return false;
        }
    }

    private boolean isEntityMeta(DBXTreeNode node) {
        Class<?> nodeChildClass = null;
        if (node instanceof DBXTreeItem treeItem) {
            nodeChildClass = getChildrenClass(treeItem);
        } else if (node instanceof DBXTreeFolder treeFolder) {
            nodeChildClass = getFolderChildrenClass(treeFolder);
        }
        if (nodeChildClass == null) {
            return false;
        }
        // Extra check for DBSDataType, DBSSequence, DBSPackage - in some databases they are entities but we don't wont them (PG, Oracle)
        return
            (DBSObjectContainer.class.isAssignableFrom(nodeChildClass) &&
                !DBSPackage.class.isAssignableFrom(nodeChildClass)) ||
                (DBSEntity.class.isAssignableFrom(nodeChildClass) &&
                    !DBSDataType.class.isAssignableFrom(nodeChildClass) &&
                    !DBSSequence.class.isAssignableFrom(nodeChildClass) &&
                    !DBSPackage.class.isAssignableFrom(nodeChildClass)) ||
                DBSEntityAttribute.class.isAssignableFrom(nodeChildClass) ||
                DBSInstance.class.isAssignableFrom(nodeChildClass);
    }

    /**
     * Reads the keys the icons of the listed columns show, while the list is still read in the background: painting an icon
     * must not read from the server. The columns are the answer here, so a server that refuses the keys costs only the marks.
     */
    private static void readAttributeKeys(@NotNull DBRProgressMonitor monitor, @NotNull Object owner, @NotNull Collection<?> items) {
        if (owner instanceof DBSAttributeKeyReader keyReader && items.iterator().next() instanceof DBSEntityAttribute
            && !monitor.isForceCacheUsage() && !monitor.isCanceled()) {
            try {
                keyReader.readAttributeKeys(monitor);
            } catch (Exception e) {
                log.debug("Can't read the keys of the listed columns", e);
            }
        }
    }

    /**
     * Extract items using reflect api
     *
     * @param monitor progress monitor
     * @param meta    items meta info
     * @param oldListCmp previous child items
     * @param toList  list ot add new items   @return true on success
     * @param showSystem include system objects
     * @param reflect @return true on success
     * @throws DBException on any DB error
     */
    private boolean loadTreeItems(
        DBRProgressMonitor monitor,
        DBXTreeItem meta,
        final DBNDatabaseNode[] oldListCmp,
        final List<DBNDatabaseNode> toList,
        Object source,
        boolean showSystem,
        boolean hideFolders,
        boolean mergeEntities,
        boolean reflect)
    throws DBException {
        if (this.isDisposed())
        {
            // Property reading can take really long time so this node can be disposed at this moment -
            // check it
            return false;
        }
        // Read property using reflection
        final Object valueObject = getValueObject();
        if (valueObject == null) {
            return false;
        }
        final PropertyValueReader valueReader = new PropertyValueReader(monitor, meta, valueObject);
        DBPDataSource dataSource = getDataSource();
        if (dataSource != null) {
            DBExecUtils.tryExecuteRecover(monitor, dataSource, valueReader);
        } else {
            try {
                valueReader.run(monitor);
            } catch (InvocationTargetException e) {
                throw new DBCException("Error reading child elements", e.getTargetException());
            } catch (InterruptedException e) {
                return false;
            }
        }
        final Object propertyValue = valueReader.propertyValue;
        if (propertyValue == null) {
            removeAllMissingNodes(monitor, meta, oldListCmp, toList);
            return false;
        }
        if (!(propertyValue instanceof Collection<?> itemList)) {
            log.warn("Bad property '" + meta.getPropertyName() + "' value: " + propertyValue.getClass().getName()); //$NON-NLS-1$ //$NON-NLS-2$
            return false;
        }

        final DBSObjectFilter filter = getNodeFilter(meta, false);
        this.filtered = filter != null && !filter.isNotApplicable();
        if (filter != null && dataSource != null) {
            filter.setCaseSensitive(dataSource.getSQLDialect().hasCaseSensitiveFiltration());
        }
        if (itemList.isEmpty()) {
            removeAllMissingNodes(monitor, meta, oldListCmp, toList);
            return false;
        }
        readAttributeKeys(monitor, valueObject, itemList);
        if (this.isDisposed()) {
            // Property reading can take really long time so this node can be disposed at this moment -
            // check it
            return false;
        }
        List<DBNDatabaseNode> oldList = new LinkedList<>();
        if (oldListCmp != null) {
            Collections.addAll(oldList, oldListCmp);
        }
        for (Object childItem : itemList) {
            if (childItem == null) {
                continue;
            }
            if (!(childItem instanceof DBSObject object)) {
                log.warn("Bad item type: " + childItem.getClass().getName()); //$NON-NLS-1$
                continue;
            }
            if (DBUtils.isHiddenObject(childItem)) {
                // Skip hidden objects
                continue;
            }
            if ((!showSystem && DBUtils.isSystemObject(childItem)) &&
                !(itemList.size() == 1 && (childItem instanceof DBSSchema || childItem instanceof DBSCatalog))) {
                // Show system catalog/schema in case when only one object in the itemList
                // Skip system objects
                continue;
            }
            if (hideFolders && (childItem instanceof DBAObject || childItem instanceof DBPSystemInfoObject)) {
                // Skip all DBA objects
                continue;
            }
            if (mergeEntities && childItem instanceof DBSSchema) {
                // Skip schemas in merge entities mode
                continue;
            }
            if (filter != null) {
                boolean isMatchingFilter;
                if (childItem instanceof DBPOverloadedObject overloadedObject) {
                    isMatchingFilter = filter.matchesAny(
                        object.getName(),
                        overloadedObject.getOverloadedName()
                    );
                } else {
                    isMatchingFilter = filter.matches(object.getName());
                }
                if (!isMatchingFilter) {
                    continue;
                }
            }
            boolean added = false;
            if (!oldList.isEmpty()) {
                // Check that new object is a replacement of old one
                for (Iterator<DBNDatabaseNode> iterator = oldList.iterator(); iterator.hasNext(); ) {
                    DBNDatabaseNode oldChild = iterator.next();
                    if (oldChild.getMeta() == meta && equalObjects(oldChild.getObject(), object)) {
                        oldChild.reloadObject(monitor, object);

                        if (oldChild.hasChildren(false) && !oldChild.needsInitialization()) {
                            // Refresh children recursive
                            oldChild.reloadChildren(monitor, source, reflect);
                        }

                        toList.add(oldChild);
                        added = true;
                        iterator.remove();
                        break;
                    }
                }
            }
            if (!added) {
                // Simply add new item
                DBNDatabaseItem treeItem = new DBNDatabaseItem(this, meta, object);
                toList.add(treeItem);
            }
        }

        removeMissingNodes(meta, oldList, itemList, toList);
        return true;
    }

    /**
     * The read gave no object of this type: its old nodes go as from a list that still has some. An empty list of a cancelled
     * read says nothing about the objects.
     */
    private void removeAllMissingNodes(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBXTreeItem meta,
        @Nullable DBNDatabaseNode[] oldList,
        @NotNull List<DBNDatabaseNode> toList
    ) {
        if (oldList != null && !monitor.isCanceled() && !isDisposed()) {
            removeMissingNodes(meta, List.of(oldList), List.of(), toList);
        }
    }

    /**
     * Disposes the old nodes of this type whose objects the read didn't give.
     */
    private static void removeMissingNodes(
        @NotNull DBXTreeItem meta,
        @NotNull List<DBNDatabaseNode> oldList,
        @NotNull Collection<?> itemList,
        @NotNull List<DBNDatabaseNode> toList
    ) {
        for (DBNDatabaseNode oldChild : oldList) {
            if (oldChild.getMeta() != meta) {
                // Wrong type
                continue;
            }
            if (isNonPersistedChild(oldChild)) {
                // Preserve newly-created (non-persisted) child across refresh.
                // Its underlying DBSObject isn't visible to the database query yet,
                // so the read can't find it. Disposing it would close
                // the in-progress entity editor and lose the user's work (#40920).
                toList.add(oldChild);
                continue;
            }
            boolean found = false;
            for (Object childItem : itemList) {
                if (childItem instanceof DBSObject && equalObjects(oldChild.getObject(), (DBSObject) childItem)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                // Remove old child object
                DBNUtils.disposeNode(oldChild, true);
            }
        }
    }

    // Preserve in-progress (non-persisted) children across a parent-node refresh: the
    // database query can't see them yet, but the user's open editor depends on them.
    private static boolean isNonPersistedChild(@NotNull DBNDatabaseNode child) {
        DBSObject object = child.getObject();
        return object != null && !object.isPersisted();
    }

    @Nullable
    @Override
    public DBCExecutionContext getExecutionContext() {
        if (!getDataSourceContainer().isConnected()) {
            return null;
        }
        return DBUtils.getDefaultContext(getObject(), true);
    }

    @NotNull
    public DBPDataSourceContainer getDataSourceContainer() {
        for (DBNNode p = getParentNode(); p != null; p = p.getParentNode()) {
            if (p instanceof DBNDataSource dataSource) {
                return dataSource.getDataSourceContainer();
            }
        }
        throw new IllegalStateException("No parent datasource node");
    }

    @Nullable
    public DBPDataSource getDataSource() {
        DBSObject object = getObject();
        if (object != null) {
            return object.getDataSource();
        }
        if (parentNode instanceof DBNDatabaseNode dbNode) {
            return dbNode.getDataSource();
        }
        throw new IllegalStateException("No datasource is associated with database node " + this);
    }

    public DBSObjectFilter getNodeFilter(DBXTreeItem meta, boolean firstMatch) {
        DBPDataSourceContainer dataSource = getDataSourceContainer();
        Class<?> childrenClass = this.getChildrenOrFolderClass(meta);
        if (childrenClass != null) {
            return dataSource.getObjectFilter(childrenClass, getFilterObject(), firstMatch);
        }
        return null;
    }

    @Nullable
    public DBSObject getFilterObject() {
        Object valueObject = getValueObject();
        return valueObject instanceof DBSObject dbsObject && !(valueObject instanceof DBPDataSource)
            ? dbsObject : null;
    }


    public boolean setNodeFilter(DBXTreeItem meta, @Nullable DBSObjectFilter filter, boolean saveConfiguration) {
        DBPDataSourceContainer dataSource = getDataSourceContainer();
        Class<?> childrenClass = this.getChildrenOrFolderClass(meta);
        if (childrenClass != null) {
            Object parentObject = getValueObject();
            if (parentObject instanceof DBPDataSource) {
                parentObject = null;
            }
            dataSource.setObjectFilter(
                childrenClass,
                (DBSObject) parentObject,
                filter);
            if (saveConfiguration) {
                dataSource.persistConfiguration();
            }
            return true;
        } else {
            log.error("Cannot detect child node type - can't save filter configuration");
            return false;
        }
    }

    @Override
    public boolean isFiltered() {
        return filtered;
    }

    @NotNull
    @Override
    public String getNodeId() {
        DBSObject object = getObject();
        if (object instanceof DBPUniqueObject uniqueObject) {
            return uniqueObject.getUniqueName();
        }
        String nodeId = super.getNodeId();
        if (object instanceof DBPObjectWithLongId longObject) {
            nodeId += "_" + longObject.getObjectId();
        }
        return nodeId;
    }

    /**
     * Reads the children again, reusing the nodes of objects still there. Like the first read ({@link #getChildren}) it
     * keeps its list only if it was not cancelled and the list was not replaced meanwhile ({@link #keepChildren}). A read
     * that keeps nothing discards the nodes it made; the old list stays, without the nodes the read already removed
     * (objects no longer on the server, disposed with their remove events).
     */
    private void reloadChildren(DBRProgressMonitor monitor, Object source, boolean reflect)
    throws DBException {
        DBNDatabaseNode[] oldChildren;
        int version;
        synchronized (this) {
            if (childNodes == null) {
                // Nothing to reload
                return;
            }
            oldChildren = Arrays.copyOf(childNodes, childNodes.length);
            version = childrenVersion;
        }
        List<DBNDatabaseNode> newChildren = new ArrayList<>();
        boolean kept = false;
        try {
            this.filtered = false;
            loadChildren(monitor, getMeta(), oldChildren, newChildren, source, reflect);
            kept = keepChildren(monitor, version, newChildren);
        } finally {
            if (!kept) {
                discardNodes(newChildren, oldChildren);
                synchronized (this) {
                    if (version == childrenVersion && childNodes != null) {
                        childNodes = Arrays.stream(childNodes).filter(child -> !child.isDisposed()).toArray(DBNDatabaseNode[]::new);
                    }
                }
            }
        }
    }

    protected static boolean equalObjects(DBSObject object1, DBSObject object2) {
        if (object1 == object2) {
            return true;
        }
        if (object1 == null || object2 == null) {
            return false;
        }
        while (object1 != null && object2 != null) {
            if (object1.getClass() != object2.getClass() ||
                !CommonUtils.equalObjects(DBUtils.getObjectUniqueName(object1), DBUtils.getObjectUniqueName(object2))) {
                return false;
            }
            object1 = object1.getParentObject();
            object2 = object2.getParentObject();
        }
        return true;
    }

    public abstract Object getValueObject();

    @NotNull
    public abstract DBXTreeNode getMeta();

    @Nullable
    public DBXTreeItem getItemsMeta() {
        List<DBXTreeNode> metaChildren = getMeta().getChildren(this);
        if (!metaChildren.isEmpty()) {
            for (DBXTreeNode cn : metaChildren) {
                if (cn instanceof DBXTreeItem treeItem) {
                    return treeItem;
                }
            }
            // No direct tree item children
            if (metaChildren.getFirst() instanceof DBXTreeFolder folder) {
                List<DBXTreeNode> children = folder.getChildren(this);
                return !children.isEmpty() && children.getFirst() instanceof DBXTreeItem treeItem ? treeItem : null;
            }
        }
        return null;
    }

    public DBXTreeFolder getFolderMeta(Class<?> childType) {
        List<DBXTreeNode> metaChildren = getMeta().getChildren(this);
        for (DBXTreeNode cn : metaChildren) {
            if (cn instanceof DBXTreeFolder treeFolder && childType.getName().equals(treeFolder.getType())) {
                return treeFolder;
            }
        }
        return null;
    }

    protected abstract boolean reloadObject(DBRProgressMonitor monitor, DBSObject object);

    public List<Class<?>> getChildrenTypes(DBXTreeNode useMeta) {
        List<DBXTreeNode> childMetas = useMeta == null ? getMeta().getChildren(this) : Collections.singletonList(useMeta);
        if (CommonUtils.isEmpty(childMetas)) {
            return Collections.emptyList();
        } else {
            List<Class<?>> result = new ArrayList<>();
            for (DBXTreeNode childMeta : childMetas) {
                if (childMeta instanceof DBXTreeItem treeItem) {
                    Class<?> childrenType = getChildrenClass(treeItem);
                    if (childrenType != null) {
                        result.add(childrenType);
                    }
                }
            }
            return result;
        }
    }

    public Class<?> getChildrenClass(DBXTreeItem childMeta) {
        if (childMeta == null) {
            log.debug("Null child meta specified");
            return null;
        }
        Object valueObject = getValueObject();
        if (valueObject == null) {
            return null;
        }
        Method getter = childMeta.getPropertyReadMethod(valueObject.getClass());
        if (getter == null) {
            return null;
        }
        Type propType = getter.getGenericReturnType();
        return BeanUtils.getCollectionType(propType);
    }

    public Class<?> getChildrenOrFolderClass(DBXTreeItem childMeta) {
        Class<?> childrenClass = this.getChildrenClass(childMeta);
        if (childrenClass == null && this instanceof DBNContainer dbnContainer) {
            childrenClass = dbnContainer.getChildrenClass();
        }
        return childrenClass;
    }

    /**
     * True when the property of this node's items lists the object, read from the model caches only
     * ({@link LocalCacheProgressMonitor}: no database query runs on the caller's thread, which may be the UI thread).
     * Tells apart sibling folders that take the same object class but list different objects ({@link DBNModel#getParentNode}).
     */
    boolean isCachedChildObject(@NotNull DBSObject object) {
        DBXTreeItem itemsMeta = getItemsMeta();
        Object valueObject = getValueObject();
        if (itemsMeta == null || valueObject == null) {
            return false;
        }
        try {
            Object items = extractPropertyValue(new LocalCacheProgressMonitor(new VoidProgressMonitor()), valueObject, itemsMeta);
            return items instanceof Collection<?> itemList && itemList.contains(object);
        } catch (DBException e) {
            log.debug("Can't read cached items of '" + getNodeDisplayName() + "'", e);
            return false;
        }
    }

    /**
     * A node for an object that the tree leaves out by a setting of the connection (a schema when the tables of all schemas
     * are shown together). It is not a child of this node and no view shows it; the caller disposes it.
     */
    @NotNull
    public DBNDatabaseNode createDetachedNode(@NotNull DBXTreeItem meta, @NotNull DBSObject object) {
        return new DBNDatabaseItem(this, meta, object);
    }

    /**
     * The objects an item of this node lists, also the ones the node leaves out: hidden by a filter, or system objects.
     */
    @NotNull
    public Collection<?> readItemObjects(@NotNull DBRProgressMonitor monitor, @NotNull DBXTreeItem meta) throws DBException {
        return extractPropertyValue(monitor, getValueObject(), meta) instanceof Collection<?> objects ? objects : List.of();
    }

    ////////////////////////////////////////////////////////////////////////////////////
    // Reflection utils

    private static Object extractPropertyValue(
        @NotNull DBRProgressMonitor monitor,
        Object object,
        DBXTreeItem meta
    ) throws DBException {
        // Read property using reflection
        if (object == null || meta == null) {
            return null;
        }
        String propertyName = meta.getPropertyName();

        if (propertyName.contains(".")) {
            // Extract property recursively
            for (String fieldName : propertyName.split("\\.")) {
                object = extractDynamicPropertyValue(monitor, object, fieldName);
                if (object == null) {
                    return null;
                }
            }
            return object;
        }
        try {
            Method getter = meta.getPropertyReadMethod(object.getClass());
            if (getter == null) {
                log.warn("Can't find property '" + propertyName + "' read method in '" + object.getClass().getName() + "'");
                return null;
            }
            Class<?>[] paramTypes = getter.getParameterTypes();
            if (paramTypes.length == 0) {
                // No params - just read it
                return getter.invoke(object);
            } else if (paramTypes.length == 1 && paramTypes[0] == DBRProgressMonitor.class) {
                // Read with progress monitor
                monitor.subTask(ModelMessages.model_navigator_load_.trim() + " " + propertyName);
                return getter.invoke(object, monitor);
            } else {
                log.warn("Can't read property '" + propertyName + "' - bad method signature: " + getter);
                return null;
            }
        } catch (IllegalAccessException ex) {
            log.warn("Error accessing items " + propertyName, ex);
            return null;
        } catch (InvocationTargetException ex) {
            if (ex.getTargetException() instanceof DBException dbe) {
                throw dbe;
            }
            throw new DBException("Can't read " + propertyName + ": " + ex.getTargetException().getMessage(), ex.getTargetException());
        }
    }

    private static Object extractDynamicPropertyValue(DBRProgressMonitor monitor, Object object, String propertyName) throws DBException {
        try {
            Method getter = DBXTreeItem.findPropertyReadMethod(object.getClass(), propertyName);
            if (getter == null) {
                log.warn("Can't find dynamic property '" + propertyName + "' read method in '" + object.getClass().getName() + "'");
                return null;
            }
            Class<?>[] paramTypes = getter.getParameterTypes();
            if (paramTypes.length == 0) {
                // No params - just read it
                return getter.invoke(object);
            } else if (paramTypes.length == 1 && paramTypes[0] == DBRProgressMonitor.class) {
                // Read with progress monitor
                return getter.invoke(object, monitor);
            } else {
                log.warn("Can't read property '" + propertyName + "' - bad method signature: " + getter);
                return null;
            }
        } catch (IllegalAccessException ex) {
            log.warn("Error accessing items " + propertyName, ex);
            return null;
        } catch (InvocationTargetException ex) {
            if (ex.getTargetException() instanceof DBException dbe) {
                throw dbe;
            }
            throw new DBException("Can't read " + propertyName + ": " + ex.getTargetException().getMessage(), ex.getTargetException());
        }
    }

    public boolean isVirtual() {
        for (DBNNode node = this; node != null; node = node.getParentNode()) {
            if (node instanceof DBNDatabaseNode dbNode) {
                DBXTreeNode meta = dbNode.getMeta();
                if (meta.isVirtual()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static class PropertyValueReader implements DBRRunnableParametrized<DBRProgressMonitor> {
        private final DBRProgressMonitor monitor;
        private final DBXTreeItem meta;
        private final Object valueObject;
        private Object propertyValue;

        PropertyValueReader(DBRProgressMonitor monitor, DBXTreeItem meta, Object valueObject) {
            this.monitor = monitor;
            this.meta = meta;
            this.valueObject = valueObject;
        }

        @Override
        public void run(DBRProgressMonitor param) throws InvocationTargetException, InterruptedException {
            try {
                propertyValue = extractPropertyValue(monitor, valueObject, meta);
            } catch (DBException e) {
                throw new InvocationTargetException(e);
            }
        }
    }
}
