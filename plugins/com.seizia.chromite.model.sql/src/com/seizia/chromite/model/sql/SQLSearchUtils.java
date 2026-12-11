/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.model.sql;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPIdentifierCase;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionContextDefaults;
import com.seizia.chromite.model.impl.DBObjectNameCaseTransformer;
import com.seizia.chromite.model.navigator.meta.DBXTreeItem;
import com.seizia.chromite.model.navigator.meta.DBXTreeNode;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.LocalCacheProgressMonitor;
import com.seizia.chromite.model.sql.completion.SQLCompletionRequest;
import com.seizia.chromite.model.sql.parser.SQLIdentifierDetector;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.rdb.DBSProcedure;
import com.seizia.chromite.model.struct.rdb.DBSProcedureContainer;
import com.seizia.chromite.model.struct.rdb.DBSSequence;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Metadata search utils
 *
 * 설계: 이름 찾기는 컨테이너의 {@link DBSObjectContainer#getChild}(테이블·뷰 등)와 루틴을 본다. 문장에서 이름으로 쓰는 시퀀스·시노님·인덱스는
 * 드라이버마다 getChild에 들어 있기도 하고 빠져 있기도 해서(SQL Server는 시노님·시퀀스·인덱스, Oracle은 설정에 따라 시노님·시퀀스,
 * PostgreSQL은 인덱스, MariaDB·MySQL은 시퀀스·인덱스가 빠짐), 아무 개체나 찾는 조회({@code anyObject})에서만 기존 조회가 모두 실패한 뒤
 * 이름이 가리키는 컨테이너의 시퀀스·시노님·인덱스 목록을 본다. 어느 목록인지는 드라이버의 Object Explorer 트리(plugin.xml)의
 * 항목 속성으로 알아내므로 드라이버를 구분하지 않고, getChild를 바꾸지 않아 트리와 다른 조회의 결과는 그대로다.
 * 세션이 아직 없는 데이터베이스({@link DBSInstanceLazy}, PostgreSQL)는 어느 조회도 들여다보지 않는다({@link DBStructUtils#isConnectedContainer}):
 * 그 데이터베이스에 자식을 물으면 세션이 열린다. 여는 것은 호출한 쪽이 정한다(쿼리 편집기의 Ctrl+클릭은 열고 마우스 올림은 열지 않음).
 *
 * 변경 이력:
 * - 2026-12-05 아무 개체 조회(쿼리 편집기 마우스 설명·Ctrl+클릭)가 시퀀스·시노님·인덱스도 찾음
 *   (앱 변경 246, docs/chromite/swing-sql-editor-ergonomics.md)
 * - 2026-12-05 시퀀스·시노님·인덱스 조회가 아직 열지 않은 PostgreSQL 데이터베이스에 스키마를 물어 그 데이터베이스의 세션을 열던 것
 *   (마우스 올림만으로 열림): {@code findNestedObjects}처럼 건너뜀 (앱 변경 252, docs/chromite/swing-sql-editor-ergonomics.md)
 * - 2026-12-11 {@code findObjectsByFQN}의 두 번째 찾기(대소문자를 데이터베이스에 맞춘 이름)가 첫 번째와 이름이 같으면 하지 않음: 없는 이름마다
 *   같은 메타데이터 조회를 두 번 보냈다 (앱 변경 274, docs/chromite/swing-sql-editor-ergonomics.md)
 */
public class SQLSearchUtils {
    private static final Log log = Log.getLog(SQLSearchUtils.class);

    // Kinds of objects named in statements that are not getChild children in most drivers, in lookup order
    private static final List<Class<? extends DBSObject>> NAMED_NON_CHILD_KINDS = List.of(DBSSequence.class, DBSAlias.class, DBSTableIndex.class);

    private record GetterKey(@NotNull DBXTreeNode navigatorRoot, @NotNull Class<?> containerClass) {
    }

    private static final Map<GetterKey, List<Method>> NAMED_NON_CHILD_GETTERS = new ConcurrentHashMap<>();

    @Nullable
    public static DBSObject findObjectByFQN(
        @NotNull DBRProgressMonitor monitor,
        @Nullable DBSObjectContainer objectContainer,
        @Nullable DBCExecutionContext executionContext,
        @NotNull List<String> nameList,
        boolean useAssistant,
        @NotNull SQLIdentifierDetector identifierDetector
    ) {
        return getFirstIfPresented(
            findObjectsByFQN(monitor, objectContainer, executionContext, nameList, useAssistant, identifierDetector, false, false)
        );
    }

    @Nullable
    public static DBSObject findObjectByFQN(
        @NotNull DBRProgressMonitor monitor,
        @Nullable DBSObjectContainer objectContainer,
        @Nullable SQLCompletionRequest request,
        @NotNull List<String> nameList
    ) {
        return getFirstIfPresented(findObjectsByFQN(
            monitor,
            objectContainer,
            request.getContext().getExecutionContext(),
            nameList,
            !request.isSimpleMode(),
            request.getWordDetector(),
            request.getContext().isSearchGlobally(),
            false
        ));
    }

    @Nullable
    private static <T> T getFirstIfPresented(@Nullable List<T> list) {
        if (list == null || list.isEmpty()) {
            return null;
        } else {
            return list.getFirst();
        }
    }

    @NotNull
    public static List<? extends DBSObject> findObjectsByFQN(
        @NotNull DBRProgressMonitor monitor,
        @Nullable DBSObjectContainer objectContainer,
        @Nullable DBCExecutionContext executionContext,
        @NotNull List<String> nameList,
        boolean useAssistant,
        @NotNull SQLIdentifierDetector identifierDetector,
        boolean anyObject
    ) {
        return findObjectsByFQN(monitor, objectContainer, executionContext, nameList, useAssistant, identifierDetector, false, anyObject);
    }

    @NotNull
    public static List<? extends DBSObject> findObjectsByFQN(
        @NotNull DBRProgressMonitor monitor,
        @Nullable DBSObjectContainer objectContainer,
        @Nullable DBCExecutionContext executionContext,
        @NotNull List<String> nameList,
        boolean useAssistant,
        @NotNull SQLIdentifierDetector identifierDetector,
        boolean isGlobalSearch,
        boolean anyObject
    ) {
        if (nameList.isEmpty()) {
            return Collections.emptyList();
        }
        DBPDataSource dataSource = objectContainer == null ? null : objectContainer.getDataSource();
        if (executionContext == null && dataSource != null) {
            executionContext = DBUtils.getDefaultContext(dataSource, true);
        }
        if (dataSource == null && executionContext != null) {
            dataSource = executionContext.getDataSource();
        }
        if (dataSource == null) {
            return Collections.emptyList();
        }
        DBRProgressMonitor mdMonitor = dataSource.getContainer().isExtraMetadataReadEnabled() ?
            monitor : new LocalCacheProgressMonitor(monitor);
        List<String> unquotedNames = null;
        if (!mdMonitor.isForceCacheUsage()) {
            unquotedNames = new ArrayList<>(nameList.size());
            for (String name : nameList) {
                unquotedNames.add(DBUtils.getUnQuotedIdentifier(dataSource, name));
            }

            List<? extends DBSObject> result = findObjectsByPath(
                mdMonitor, executionContext, objectContainer, unquotedNames, identifierDetector, useAssistant, isGlobalSearch, anyObject
            );
            if (!result.isEmpty()) {
                return result;
            }
        }
        {
            // Fix names (convert case or remove quotes)
            List<String> transformedNameList = new ArrayList<>(nameList);
            for (int i = 0; i < nameList.size(); i++) {
                String name = nameList.get(i);
                String unquotedName = DBUtils.getUnQuotedIdentifier(dataSource, name);
                if (!unquotedName.equals(name)) {
                    name = unquotedName;
                } else {
                    name = DBObjectNameCaseTransformer.transformName(objectContainer.getDataSource(), name);
                }
                transformedNameList.set(i, name);
            }
            if (transformedNameList.equals(unquotedNames)) {
                // The same names were just looked up and not found (already in the database's case): looking again
                // would only send the same metadata queries again
                return Collections.emptyList();
            }
            return findObjectsByPath(mdMonitor, executionContext, objectContainer, transformedNameList, identifierDetector, useAssistant, isGlobalSearch, anyObject);
        }
    }

    @Nullable
    public static DBSObject findObjectByPath(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull DBSObjectContainer objectContainer,
        @NotNull List<String> nameList,
        @NotNull SQLIdentifierDetector identifierDetector,
        boolean useAssistant
    ) {
        return getFirstIfPresented(
            findObjectsByPath(monitor, executionContext, objectContainer, nameList, identifierDetector, useAssistant, false, false)
        );
    }

    @NotNull
    public static List<? extends DBSObject> findObjectsByPath(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull DBSObjectContainer sc,
        @NotNull List<String> nameList,
        @NotNull SQLIdentifierDetector identifierDetector,
        boolean useAssistant,
        boolean isGlobalSearch,
        boolean anyObject
    ) {
        try {
            // Find using context defaults
            if (!nameList.isEmpty()) {
                DBCExecutionContextDefaults<?, ?> contextDefaults = executionContext.getContextDefaults();
                if (contextDefaults != null) {
                    if (nameList.size() == 1) {
                        DBSObjectContainer defaultSchema = contextDefaults.getDefaultSchema();
                        if (defaultSchema != null) {
                            DBSObject entity = defaultSchema.getChild(monitor, nameList.get(0));
                            if (entity != null) {
                                return List.of(entity);
                            } else if (anyObject && defaultSchema instanceof DBSProcedureContainer procsContainer) {
                                List<? extends DBSObject> objs = findProcedures(monitor, procsContainer, nameList.get(0));
                                if (objs.size() > 0) {
                                    return objs;
                                }
                            }
                        }
                    }
                    if (!nameList.isEmpty()) {
                        DBSObjectContainer catalog = contextDefaults.getDefaultCatalog();
                        if (catalog != null) {
                            DBSObject childObject = catalog.getChild(monitor, nameList.get(0));
                            if (childObject != null) {
                                if (nameList.size() == 1) {
                                    return List.of(childObject);
                                }
                                if (nameList.size() == 2) {
                                    if (childObject instanceof DBSObjectContainer schema) {
                                        DBSObject entity = schema.getChild(monitor, nameList.get(1));
                                        if (entity != null) {
                                            return List.of(entity);
                                        }
                                    }
                                    if (anyObject && childObject instanceof DBSProcedureContainer childProcsContainer) {
                                        List<? extends DBSObject> objs = findProcedures(monitor, childProcsContainer, nameList.get(1));
                                        if (objs.size() > 0) {
                                            return objs;
                                        }
                                    }
                                }
                            }
                            if (anyObject && catalog instanceof DBSProcedureContainer childProcsContainer) {
                                List<? extends DBSObject> objs = findProcedures(monitor, childProcsContainer, nameList.get(0));
                                if (!objs.isEmpty()) {
                                    return objs;
                                }
                            }
                        }
                    }
                }
            }

            // Find structu containers
            DBSObjectContainer originalContainer = sc;
            List<? extends DBSObject> childObject = null;
            while (childObject == null) {
                childObject = findNestedObjects(monitor, executionContext, sc, nameList, anyObject);
                if (childObject.isEmpty()) {
                    DBSObjectContainer parentSc = DBUtils.getParentAdapter(DBSObjectContainer.class, sc);
                    if (parentSc == null) {
                        break;
                    }
                    sc = parentSc;
                }
            }
            if (childObject.isEmpty() && anyObject && !nameList.isEmpty()) {
                List<? extends DBSObject> namedObjects = findNamedNonChildObjects(monitor, executionContext, originalContainer, nameList);
                if (!namedObjects.isEmpty()) {
                    return namedObjects;
                }
            }
            if (childObject.isEmpty() && nameList.size() <= 1) {
                if (useAssistant && !monitor.isForceCacheUsage()) {
                    // No such object found - may be it's start of table name
                    DBSStructureAssistant structureAssistant = DBUtils.getAdapter(DBSStructureAssistant.class, sc);
                    if (structureAssistant != null) {
                        String objectNameMask = nameList.get(0);
                        DBSStructureAssistant.ObjectsSearchParams params = new DBSStructureAssistant.ObjectsSearchParams(
                                structureAssistant.getAutoCompleteObjectTypes(),
                                identifierDetector.removeQuotes(objectNameMask)
                        );
                        params.setParentObject(sc);
                        params.setCaseSensitive(identifierDetector.isQuoted(objectNameMask));
                        params.setMaxResults(2);
                        params.setGlobalSearch(isGlobalSearch);
                        Collection<DBSObjectReference> tables = structureAssistant.findObjectsByMask(monitor, executionContext, params);
                        if (!tables.isEmpty()) {
                            return List.of(tables.iterator().next().resolveObject(monitor)); // consider all matching tables
                        }
                    }
                }
                return Collections.emptyList();
            } else {
                return childObject;
            }
        } catch (DBException e) {
            log.error(e);
            return Collections.emptyList();
        }
    }

    @NotNull
    public static List<? extends DBSObject> findNestedObjects(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull DBSObjectContainer parent,
        @NotNull List<String> names,
        boolean anyObject
    ) throws DBException {
        for (int i = 0; i < names.size(); i++) {
            if (monitor.isCanceled()) {
                break;
            }
            String childName = names.get(i);
            parent.cacheStructure(monitor, DBSObjectContainer.STRUCT_ENTITIES);
            DBSObject child = parent.getChild(monitor, childName);
            if (!DBStructUtils.isConnectedContainer(child)) {
                child = null;
            }
            if (anyObject && child == null && parent instanceof DBSProcedureContainer procsContainer
                && parent.getDataSource().getInfo().supportsStoredCode()
            ) {
                List<? extends DBSObject> objs = findProcedures(monitor, procsContainer, childName);
                if (objs.size() > 0) {
                    return objs;
                }
            }
            if (child == null) {
                break;
            }
            if (i == names.size() - 1) {
                return List.of(child);
            }
            if (child instanceof DBSObjectContainer oc) {
                parent = oc;
            } else {
                break;
            }
        }
        return Collections.emptyList();
    }

    /**
     * Sequences, synonyms and indexes by name ({@code anyObject} lookups only). They are named in statements
     * ({@code NEXT VALUE FOR s}, {@code s.NEXTVAL}, {@code FROM synonym}, {@code DROP INDEX i}, index hints) but are not
     * {@link DBSObjectContainer#getChild} children in most drivers. They are looked for only where the name points:
     * a one-part name in the default schema and catalog, a qualified name in the container its qualifier names.
     */
    @NotNull
    private static List<? extends DBSObject> findNamedNonChildObjects(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull DBSObjectContainer sc,
        @NotNull List<String> nameList
    ) throws DBException {
        List<String> path = nameList.subList(0, nameList.size() - 1);
        List<DBSObjectContainer> containers = new ArrayList<>();
        DBCExecutionContextDefaults<?, ?> contextDefaults = executionContext.getContextDefaults();
        if (contextDefaults != null) {
            if (path.isEmpty()) {
                addContainer(containers, contextDefaults.getDefaultSchema());
                addContainer(containers, contextDefaults.getDefaultCatalog());
            } else if (path.size() == 1 && contextDefaults.getDefaultCatalog() != null) {
                addContainer(containers, contextDefaults.getDefaultCatalog().getChild(monitor, path.getFirst()));
            }
        }
        if (!path.isEmpty()) {
            // The qualifier from the given container or its parents, as findNestedObjects reads it: a database not opened yet
            // (DBSInstanceLazy) is skipped there, and asking it for a child would open its sessions (a hover must not)
            for (DBSObjectContainer parent = sc; parent != null; parent = DBUtils.getParentAdapter(DBSObjectContainer.class, parent)) {
                DBSObject container = parent;
                for (String part : path) {
                    container = container instanceof DBSObjectContainer oc && DBStructUtils.isConnectedContainer(oc) ? oc.getChild(monitor, part) : null;
                }
                addContainer(containers, container);
            }
        }
        String name = nameList.getLast();
        for (DBSObjectContainer container : containers) {
            List<DBSObject> objects = findNamedNonChildObjects(monitor, container, name);
            if (!objects.isEmpty()) {
                return objects;
            }
        }
        return Collections.emptyList();
    }

    private static void addContainer(@NotNull List<DBSObjectContainer> containers, @Nullable DBSObject object) {
        // Reading the lists of a database not opened yet would open its sessions
        if (object instanceof DBSObjectContainer container && DBStructUtils.isConnectedContainer(container) && !containers.contains(container)) {
            containers.add(container);
        }
    }

    @NotNull
    private static List<DBSObject> findNamedNonChildObjects(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSObjectContainer container,
        @NotNull String name
    ) {
        DBPDataSource dataSource = container.getDataSource();
        if (dataSource == null) {
            return Collections.emptyList();
        }
        // The rule of the model caches (AbstractObjectCache): names of databases that keep unquoted names as written are case-insensitive
        boolean ignoreCase = dataSource.getSQLDialect().storesUnquotedCase() == DBPIdentifierCase.MIXED;
        for (Method getter : getNamedNonChildGetters(dataSource.getContainer().getDriver().getNavigatorRoot(), container.getClass())) {
            Object items;
            try {
                items = getter.getParameterCount() == 0 ? getter.invoke(container) : getter.invoke(container, monitor);
            } catch (Exception e) {
                log.debug("Can't read " + getter.getName() + " of " + container.getName(), e);
                continue;
            }
            if (items instanceof Collection<?> collection) {
                List<DBSObject> objects = new ArrayList<>();
                for (Object item : collection) {
                    if (item instanceof DBSObject object && (ignoreCase ? name.equalsIgnoreCase(object.getName()) : name.equals(object.getName()))) {
                        objects.add(object);
                    }
                }
                if (!objects.isEmpty()) {
                    return objects;
                }
            }
        }
        return Collections.emptyList();
    }

    /**
     * The getters of a container class that list its sequences, synonyms and indexes, in that order. The getters are the
     * properties of the driver's Object Explorer tree items (plugin.xml), so every driver that shows these objects is
     * covered without knowing the driver, and only those lists are read (each a model cache, read once).
     */
    @NotNull
    private static List<Method> getNamedNonChildGetters(@Nullable DBXTreeNode navigatorRoot, @NotNull Class<?> containerClass) {
        if (navigatorRoot == null) {
            return Collections.emptyList();
        }
        // One tree per data source provider; generic drivers share container classes between providers
        return NAMED_NON_CHILD_GETTERS.computeIfAbsent(new GetterKey(navigatorRoot, containerClass), key -> {
            Class<?> cls = key.containerClass();
            List<DBXTreeItem> items = new ArrayList<>();
            collectTreeItems(navigatorRoot, Collections.newSetFromMap(new IdentityHashMap<>()), items);
            List<Method> getters = new ArrayList<>();
            for (Class<?> kind : NAMED_NON_CHILD_KINDS) {
                for (DBXTreeItem item : items) {
                    Class<?> itemType = item.getPropertyName().contains(".") ? null : item.getPropertyOrCollectionItemType(cls);
                    Method getter = itemType != null && kind.isAssignableFrom(itemType) ? item.getPropertyReadMethod(cls) : null;
                    if (getter != null && Collection.class.isAssignableFrom(getter.getReturnType()) && !getters.contains(getter)) {
                        getters.add(getter);
                    }
                }
            }
            return getters;
        });
    }

    private static void collectTreeItems(@NotNull DBXTreeNode node, @NotNull Set<DBXTreeNode> visited, @NotNull List<DBXTreeItem> items) {
        for (DBXTreeNode child : node.getChildren(null)) {
            if (visited.add(child)) {
                if (child instanceof DBXTreeItem item) {
                    items.add(item);
                }
                collectTreeItems(child, visited, items);
            }
        }
    }

    @NotNull
    private static List<? extends DBSProcedure> findProcedures(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSProcedureContainer procsContainer,
        @NotNull String procedureName
    ) throws DBException {
        try {
            DBSProcedure child = procsContainer.getProcedure(monitor, procedureName);
            if (child != null) {
                return List.of(child);
            } else {
                Collection<? extends DBSProcedure> procs = procsContainer.getProcedures(monitor);
                if (procs != null) {
                    List<? extends DBSProcedure> matchedProcs = procs.stream().filter(p -> p.getName().equals(procedureName)).toList();
                    if (!matchedProcs.isEmpty()) {
                        return matchedProcs;
                    } else {
                        return Collections.emptyList();
                    }
                } else {
                    return Collections.emptyList();
                }
            }
        } catch (DBException e) {
            log.debug("Error loading procedures for semantic analysis", e);
            return Collections.emptyList();
        }
    }
}