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
package com.seizia.chromite.model.struct.cache;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.meta.PropertyGroup;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import org.jkiss.utils.BeanUtils;
import org.jkiss.utils.CommonUtils;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.*;

/**
 * Various objects cache
 *
 * 변경 이력:
 * - 2026-12-26 Chromite: {@link #isSameObject}: a cache that holds two objects of one name tells which of them a row read again is
 *   (task 758, docs/chromite/oracle-materialized-view-names.md).
 * - 2026-12-28 Chromite: {@link #insertObject} puts one object into a list read before (task 1011,
 *   docs/chromite/swing-grid-editing.md "다른 연결이 만든 테이블의 결과").
 */
public abstract class AbstractObjectCache<OWNER extends DBSObject, OBJECT extends DBSObject>
    implements DBSObjectCache<OWNER, OBJECT> {
    private static final Log log = Log.getLog(AbstractObjectCache.class);

    private List<OBJECT> objectList;
    private Map<String, OBJECT> objectMap;
    protected volatile boolean fullCache = false;
    protected volatile boolean caseSensitive = true;

    private Comparator<OBJECT> listOrderComparator;
    // Use this monitor to void entire cache object locking
    private final Object cacheSync = new Object();

    protected AbstractObjectCache() {
    }

    public Object getCacheSync() {
        return cacheSync;
    }

    public void setCaseSensitive(boolean caseSensitive) {
        this.caseSensitive = caseSensitive;
    }

    public Comparator<OBJECT> getListOrderComparator() {
        return listOrderComparator;
    }

    public void setListOrderComparator(Comparator<OBJECT> listOrderComparator) {
        this.listOrderComparator = listOrderComparator;
    }

    @NotNull
    @Override
    public List<OBJECT> getCachedObjects() {
        synchronized (cacheSync) {
            return objectList == null ? Collections.emptyList() : objectList;
        }
    }

    public <SUB_TYPE> List<SUB_TYPE> getTypedObjects(@NotNull DBRProgressMonitor monitor, OWNER owner, Class<SUB_TYPE> type)
        throws DBException {
        List<SUB_TYPE> result = new ArrayList<>();
        for (OBJECT object : getAllObjects(monitor, owner)) {
            if (type.isInstance(object)) {
                result.add(type.cast(object));
            }
        }
        return result;
    }

    @Nullable
    @Override
    public OBJECT getCachedObject(@Nullable String name) {
        synchronized (cacheSync) {
            return objectList == null || name == null ? null : getObjectMap().get(caseSensitive ? name : name.toUpperCase());
        }
    }

    public int getCacheSize() {
        synchronized (cacheSync) {
            return objectList == null ? 0 : objectList.size();
        }
    }

    @Override
    public void cacheObject(@NotNull OBJECT object) {
        synchronized (cacheSync) {
            if (this.objectList == null) {
                this.objectList = new ArrayList<>();
            }
            detectCaseSensitivity(object);
            this.objectList.add(object);
            if (this.objectMap != null) {
                String name = getObjectName(object);
                if (checkDuplicateName(name, object)) {
                    this.objectMap.put(name, object);
                }
            }
        }
    }

    /**
     * Puts an object read by its name into the list at its place, unless the list has one of that name. The list is
     * replaced by a longer one: others may be going through it ({@link #getCachedObjects}).
     *
     * @return the object of that name in the list
     */
    @NotNull
    protected OBJECT insertObject(@NotNull OBJECT object) {
        synchronized (cacheSync) {
            if (objectList == null) {
                cacheObject(object);
                return object;
            }
            detectCaseSensitivity(object);
            OBJECT cachedObject = getObjectMap().get(getObjectName(object));
            if (cachedObject != null) {
                return cachedObject;
            }
            // A list without an order of its own is in that of the server, which is by name
            Comparator<? super OBJECT> order = listOrderComparator != null ? listOrderComparator : DBUtils.nameComparatorIgnoreCase();
            List<OBJECT> objects = new ArrayList<>(objectList);
            int index = 0;
            while (index < objects.size() && order.compare(objects.get(index), object) <= 0) {
                index++;
            }
            objects.add(index, object);
            objectList = objects;
            objectMap.put(getObjectName(object), object);
            return object;
        }
    }

    @Override
    public void removeObject(@NotNull OBJECT object, boolean resetFullCache) {
        synchronized (cacheSync) {
            if (this.objectList != null) {
                detectCaseSensitivity(object);
                this.objectList.remove(object);
                if (this.objectMap != null) {
                    this.objectMap.remove(getObjectName(object));
                }
            }
            if (resetFullCache) {
                fullCache = false;
            }
        }
    }

    @Override
    public void renameObject(@NotNull OBJECT object, @NotNull String oldName, @NotNull String newName) {
        synchronized (cacheSync) {
            if (this.objectMap != null) {
                if (!caseSensitive) {
                    oldName = oldName.toUpperCase(Locale.ENGLISH);
                    newName = newName.toUpperCase(Locale.ENGLISH);
                }
                if (this.objectMap.remove(oldName) == object) {
                    this.objectMap.put(newName, object);
                }
            }
        }
    }

    @Nullable
    public <SUB_TYPE> SUB_TYPE getObject(DBRProgressMonitor monitor, OWNER owner, String name, Class<SUB_TYPE> type)
        throws DBException {
        final OBJECT object = getObject(monitor, owner, name);
        return type.isInstance(object) ? type.cast(object) : null;
    }

    public boolean isEmpty() {
        return CommonUtils.isEmpty(objectList);
    }

    public boolean isFullyCached() {
        return this.fullCache;
    }

    public void setFullCache(boolean fullCache) {
        this.fullCache = fullCache;
    }

    @Override
    public void clearCache() {
        synchronized (cacheSync) {
            this.objectList = null;
            this.objectMap = null;
            this.fullCache = false;
        }
    }

    public void setCache(@NotNull List<OBJECT> objects) {
        synchronized (cacheSync) {
            this.objectList = objects;
            this.objectMap = null;
            this.fullCache = true;
        }
    }

    /**
     * Adds custom objects to cache after rea; cache data was read
     *
     * @param objectList object list which will be saved in the cache.
     *                   It can be modified by this functions
     */
    protected void addCustomObjects(
        @NotNull DBRProgressMonitor monitor,
        @NotNull OWNER owner,
        @NotNull List<OBJECT> objectList) throws DBException {

    }

    /**
     * Merges new cache with existing.
     * If the same objects ({@link #isSameObject}) were already cached - leave them in cache
     * (because they might be referenced somewhere).
     */
    protected void mergeCache(List<OBJECT> objects) {
        synchronized (cacheSync) {
            if (this.objectList != null) {
                // Merge lists
                objects = new ArrayList<>(objects);
                for (int i = 0; i < objects.size(); i++) {
                    OBJECT newObject = objects.get(i);
                    for (OBJECT oldObject : objectList) {
                        if (isSameObject(oldObject, newObject)) {
                            objects.set(i, oldObject);
                            break;
                        }
                    }
                }
            }
        }
        setCache(objects);
    }

    /**
     * Whether an object read again is the one already cached. The name tells it, unless the names in the cache are not unique.
     */
    protected boolean isSameObject(@NotNull OBJECT cachedObject, @NotNull OBJECT newObject) {
        return newObject.getName().equals(cachedObject.getName());
    }

    private Map<String, OBJECT> getObjectMap() {
        synchronized (cacheSync) {
            if (this.objectMap == null) {
                this.objectMap = new HashMap<>();
                if (!objectList.isEmpty()) {
                    detectCaseSensitivity(objectList.getFirst());
                }

                for (OBJECT object : objectList) {
                    String name = getObjectName(object);
                    if (checkDuplicateName(name, object)) {
                        this.objectMap.put(name, object);
                    }
                }
            }
            return this.objectMap;
        }
    }

    private boolean checkDuplicateName(String name, OBJECT object) {
        if (this.objectMap.containsKey(name)) {
            log.debug("Duplicate object name '" + name + "' in cache " + this.getClass().getSimpleName() + ". Last value: " + DBUtils.getObjectFullName(object, DBPEvaluationContext.DDL));
            return isValidDuplicateObject(object);
        }
        return true;
    }

    protected boolean isValidDuplicateObject(OBJECT object) {
        return false;
    }

    protected void detectCaseSensitivity(DBSObject object) {
        if (this.caseSensitive) {
            DBPDataSource dataSource = object.getDataSource();
            if (dataSource != null &&
                dataSource.getSQLDialect().storesUnquotedCase() == DBPIdentifierCase.MIXED) {
                this.caseSensitive = false;
            }
        }
    }

    protected boolean isValidObject(@NotNull DBRProgressMonitor monitor, @Nullable OWNER owner, @NotNull OBJECT object) throws DBException {
        return true;
    }

    protected void invalidateObjects(DBRProgressMonitor monitor, OWNER owner, Iterator<OBJECT> objectIter) throws DBException {

    }

    public void clearChildrenOf(DBSObject parent) {
        synchronized (cacheSync) {
            if (objectList == null) {
                return;
            }
            for (int i = 0; i < objectList.size(); ) {
                OBJECT object = objectList.get(i);
                if (object.getParentObject() == parent) {
                    this.objectList.remove(object);
                    if (this.objectMap != null) {
                        this.objectMap.remove(getObjectName(object));
                    }
                    fullCache = false;
                } else {
                    i++;
                }
            }
        }
    }

    @NotNull
    protected String getObjectName(@NotNull OBJECT object) {
        String name;
        if (object instanceof DBPUniqueObject) {
            name = ((DBPUniqueObject) object).getUniqueName();
        } else {
            name = object.getName();
        }
        if (name == null) {
            return null;
        }
        if (!caseSensitive) {
            return name.toUpperCase();
        }
        return name;
    }

    /**
     * Performs a deep copy of srcObject into dstObject.
     * Copies all fields (recursively) and clears all nested caches
     */
    protected void deepCopyCachedObject(@NotNull Object srcObject, @NotNull Object dstObject) {
        if (srcObject.getClass() != dstObject.getClass()) {
            log.error("Can't make object copy: src class " + srcObject.getClass().getName() + "' != dest class '" + dstObject.getClass().getName() + "'");
            return;
        }
        try {
            for (Class<?> theClass = srcObject.getClass(); theClass != Object.class; theClass = theClass.getSuperclass()) {
                final Field[] fields = theClass.getDeclaredFields();
                for (Field field : fields) {
                    final int modifiers = field.getModifiers();
                    if (Modifier.isStatic(modifiers) || Modifier.isTransient(modifiers)) {
                        continue;
                    }
                    field.setAccessible(true);
                    final Object srcValue = field.get(srcObject);
                    final Object dstValue = field.get(dstObject);
                    if (DBSObjectCache.class.isAssignableFrom(field.getType())) {
                        if (dstValue != null) {
                            ((DBSObjectCache<?, ?>) dstValue).clearCache();
                        }
                    } else if (Collection.class.isAssignableFrom(field.getType())) {
                        if (Modifier.isTransient(modifiers) && dstValue != null) {
                            ((Collection<?>) dstValue).clear();
                        }
                    } else {
                        if (isPropertyGroupField(field)) {
                            // This is a group of properties. Copy recursively
                            // Just in case check that values not null and have the same type
                            if (dstValue != null && srcValue != null && dstValue.getClass() == srcValue.getClass()) {
                                deepCopyCachedObject(srcValue, dstValue);
                            }
                        } else if (Modifier.isFinal(modifiers)) {
                            // Ignore final fields
                            continue;
                        } else {
                            // Just copy value
                            field.set(dstObject, srcValue);
                        }
                    }
                }
            }
        } catch (Throwable e) {
            log.error("Error copying object state", e);
        }
    }

    protected class CacheIterator implements Iterator<OBJECT> {
        private final Iterator<OBJECT> listIterator = objectList.iterator();
        private OBJECT curObject;

        public CacheIterator() {
        }

        @Override
        public boolean hasNext() {
            return listIterator.hasNext();
        }

        @Override
        public OBJECT next() {
            return (curObject = listIterator.next());
        }

        @Override
        public void remove() {
            listIterator.remove();
            if (objectMap != null) {
                objectMap.remove(getObjectName(curObject));
            }
        }
    }

    public static boolean isPropertyGroupField(Field field) {
        String getterName = "get" + Character.toUpperCase(field.getName().charAt(0)) + field.getName().substring(1);
        for (Method getter : field.getDeclaringClass().getMethods()) {
            if (getter.getName().equals(getterName) &&
                isPropertyGetter(getter) &&
                getter.getAnnotation(PropertyGroup.class) != null) {
                return true;
            }
        }
        return false;
    }

    public static boolean isPropertyGetter(Method method) {
        if (BeanUtils.isGetterName(method.getName())) {
            return method.getParameterTypes().length == 0 ||
                   (method.getParameterTypes().length == 1 && method.getParameterTypes()[0] == DBRProgressMonitor.class);
        }
        return false;
    }

}
