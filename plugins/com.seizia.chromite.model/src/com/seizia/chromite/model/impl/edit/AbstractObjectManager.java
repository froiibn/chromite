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
package com.seizia.chromite.model.impl.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.*;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSCompositeCache;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Abstract object manager
 *
 * 설계: 지우기 명령은 저장하기 전에도 모델 캐시에서 객체를 빼고, 되돌리면 다시 넣는다. 그 사이에 캐시를 다시 읽었으면(탐색기 새로 고침)
 * 서버의 객체가 새 인스턴스로 이미 들어 있으므로 옛 인스턴스를 넣지 않는다({@link DeleteObjectReflector}).
 *
 * 변경 이력:
 * - 2026-12-26 지우기를 되돌릴 때 캐시가 그 사이 다시 읽혔거나 비워졌으면 옛 객체를 넣지 않음. 같은 객체가 캐시와 탐색기에 두 번 있거나
 *   테이블에 그 열 하나만 있는 것처럼 보였다(작업 744, docs/chromite/schema-compare.md)
 */
public abstract class AbstractObjectManager<OBJECT_TYPE extends DBSObject> implements DBEObjectManager<OBJECT_TYPE> {

    protected static final Log log = Log.getLog(AbstractObjectManager.class);

    @Override
    public void executePersistAction(@NotNull DBCSession session, @NotNull DBECommand<OBJECT_TYPE> command, @NotNull DBEPersistAction action) throws DBException
    {
        DBExecUtils.executePersistAction(session, action);
    }

    public static abstract class AbstractObjectReflector<OBJECT_TYPE extends DBSObject> implements DBECommandReflector<OBJECT_TYPE, DBECommand<OBJECT_TYPE>> {
        private final DBEObjectMaker<OBJECT_TYPE, ? extends DBSObject> objectMaker;
        protected AbstractObjectReflector(DBEObjectMaker<OBJECT_TYPE, ? extends DBSObject> objectMaker)
        {
            this.objectMaker = objectMaker;
        }
        @Nullable
        protected DBSObjectCache<? extends DBSObject, OBJECT_TYPE> getModelCache(@NotNull OBJECT_TYPE object) {
            return objectMaker.getObjectsCache(object);
        }
        protected void cacheModelObject(OBJECT_TYPE object)
        {
            DBSObjectCache<? extends DBSObject, OBJECT_TYPE> cache = objectMaker.getObjectsCache(object);
            if (cache != null) {
                cache.cacheObject(object);
            }
        }
        protected void removeModelObject(OBJECT_TYPE object)
        {
            DBSObjectCache<? extends DBSObject, OBJECT_TYPE> cache = objectMaker.getObjectsCache(object);
            if (cache != null) {
                cache.removeObject(object, false);
            }
        }
    }

    public static class CreateObjectReflector<OBJECT_TYPE extends DBSObject> extends AbstractObjectReflector<OBJECT_TYPE> {
        public CreateObjectReflector(DBEObjectMaker<OBJECT_TYPE, ? extends DBSObject> objectMaker)
        {
            super(objectMaker);
        }

        @Override
        public void redoCommand(@NotNull DBECommand<OBJECT_TYPE> command)
        {
            cacheModelObject(command.getObject());
            Map<String, Object> options = null;
            if (command instanceof DBECommandWithOptions) {
                options = ((DBECommandWithOptions) command).getOptions();
            }
            DBUtils.fireObjectAdd(command.getObject(), options);
        }

        @Override
        public void undoCommand(@NotNull DBECommand<OBJECT_TYPE> command)
        {
            DBUtils.fireObjectRemove(command.getObject());
            removeModelObject(command.getObject());
        }
    }

    public static class DeleteObjectReflector<OBJECT_TYPE extends DBSObject> extends AbstractObjectReflector<OBJECT_TYPE> {
        // What the cache had when the object was removed, to see at undo whether it was read again since
        private boolean listCached;
        private Set<DBSObject> namesakes = Set.of();

        public DeleteObjectReflector(DBEObjectMaker<OBJECT_TYPE, ? extends DBSObject> objectMaker)
        {
            super(objectMaker);
        }

        @Override
        public void redoCommand(@NotNull DBECommand<OBJECT_TYPE> command)
        {
            List<OBJECT_TYPE> cached = getCachedList(command.getObject());
            listCached = cached != null;
            namesakes = getNamesakes(cached, command.getObject());
            DBUtils.fireObjectRemove(command.getObject());
            removeModelObject(command.getObject());
        }

        @Override
        public void undoCommand(@NotNull DBECommand<OBJECT_TYPE> command)
        {
            if (isReadAgain(command.getObject())) {
                return;
            }
            cacheModelObject(command.getObject());
            Map<String, Object> options = null;
            if (command instanceof DBECommandWithOptions) {
                options = ((DBECommandWithOptions) command).getOptions();
            }
            DBUtils.fireObjectAdd(command.getObject(), options);
        }

        /**
         * True if the cache was cleared (its next reader reads the object from the server) or already has the object, or a
         * new instance of it. Overloaded routines may share the name, so only an instance that was not there counts.
         */
        private boolean isReadAgain(@NotNull OBJECT_TYPE object) {
            List<OBJECT_TYPE> cached = getCachedList(object);
            if (cached == null) {
                return listCached;
            }
            for (OBJECT_TYPE other : cached) {
                if (other == object) {
                    return true;
                }
            }
            return !namesakes.containsAll(getNamesakes(cached, object));
        }

        /**
         * The object's list in the model (of its parent, in a cache by parent), null if it is not read.
         */
        @Nullable
        @SuppressWarnings("unchecked")
        private List<OBJECT_TYPE> getCachedList(@NotNull OBJECT_TYPE object) {
            DBSObjectCache<? extends DBSObject, OBJECT_TYPE> cache = getModelCache(object);
            List<OBJECT_TYPE> cached = null;
            if (cache instanceof DBSCompositeCache<?, ?>) {
                cached = ((DBSCompositeCache<DBSObject, OBJECT_TYPE>) cache).getCachedObjects(object.getParentObject());
            } else if (cache != null && cache.isFullyCached()) {
                cached = cache.getCachedObjects();
            }
            return cached == null ? null : new ArrayList<>(cached);
        }

        @NotNull
        private Set<DBSObject> getNamesakes(@Nullable List<OBJECT_TYPE> cached, @NotNull OBJECT_TYPE object) {
            Set<DBSObject> result = Collections.newSetFromMap(new IdentityHashMap<>());
            if (cached != null) {
                String name = DBUtils.getObjectUniqueName(object);
                for (OBJECT_TYPE other : cached) {
                    if (other != object && name.equals(DBUtils.getObjectUniqueName(other))) {
                        result.add(other);
                    }
                }
            }
            return result;
        }

    }

}
