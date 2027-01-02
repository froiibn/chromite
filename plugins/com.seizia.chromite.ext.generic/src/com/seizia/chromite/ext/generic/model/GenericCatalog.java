/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.ext.generic.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPIdentifierCase;
import com.seizia.chromite.model.DBPSystemObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.meta.IPropertyValueTransformer;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * GenericCatalog
 *
 * 설계: 스키마 목록은 카탈로그 잠금 안에서 한 번만 읽는다({@link #readSchemas}). 읽기마다 새 스키마 객체로 목록을 만들므로, 여러 작업이 목록을
 * 동시에 처음 읽으면(다시 연결한 뒤 열린 문서들이 노드를 함께 다시 찾을 때) 마지막에 끝난 목록이 캐시에 남고, 탐색기 노드는 먼저 끝난 목록의
 * 객체를 든다. 그러면 캐시의 객체로 노드를 찾지 못한다. 잠금을 기다린 작업은 다 읽은 목록을 그대로 받는다(객체 캐시의
 * {@code JDBCObjectCache#loadObjects}, {@link GenericObjectContainer}의 프로시저 목록과 같은 방식). 새로 고침도 같은 잠금 안에서 목록을 비워,
 * 새로 고침 전에 시작한 읽기가 끝난 뒤 옛 목록을 되살리지 않는다.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 스키마 목록을 한 번만 읽음. 동시에 처음 읽은 목록이 서로를 바꿔 탐색기 노드가 캐시에 없는 스키마 객체를 가리켰다
 *   (결함 617, docs/chromite/model-fixes.md "일반 모델 카탈로그의 스키마 목록 동시 읽기")
 * - 2027-01-02 Chromite: 서버에서 지운 스키마를 목록에서 뺌({@link #removeSchema}) (작업 1084,
 *   docs/chromite/navigator-refresh-dropped-object.md "스키마와 데이터베이스")
 */
public class GenericCatalog extends GenericObjectContainer implements DBSCatalog, DBPSystemObject {
    private final String catalogName;
    private List<GenericSchema> schemas;
    // The schema list has been read (it stays null for a meta model that reads none); read without the lock by getSchemas
    private volatile boolean isInitialized = false;

    public GenericCatalog(@NotNull GenericDataSource dataSource, @NotNull String catalogName)
    {
        super(dataSource);
        this.catalogName = catalogName;
    }

    @Override
    public GenericCatalog getCatalog()
    {
        return this;
    }

    @Override
    public GenericSchema getSchema()
    {
        return null;
    }

    @NotNull
    @Override
    public GenericCatalog getObject()
    {
        return this;
    }

    public Collection<GenericSchema> getSchemaList(DBRProgressMonitor monitor)
        throws DBException
    {
        if (getDataSource().isMergeEntities()) {
            return null;
        }
        return getSchemas(monitor);
    }

    @Association
    public Collection<GenericSchema> getSchemas(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        if (schemas == null && !isInitialized && !monitor.isForceCacheUsage()) {
            readSchemas(monitor);
        }
        return schemas;
    }

    /**
     * Reads the schema list once: a thread that waited for the lock finds it read and gets the same schema objects.
     */
    private synchronized void readSchemas(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (isInitialized) {
            return;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load catalog schemas")) {
            this.schemas = this.getDataSource().getMetaModel().loadSchemas(session, getDataSource(), this);
            this.isInitialized = true;
        }
    }

    /**
     * Takes a schema the server no longer has out of the list, which is replaced: others may be going through it.
     *
     * @return false if it is the only one: a catalog without schemas has its tables itself
     */
    synchronized boolean removeSchema(@NotNull GenericSchema schema) {
        if (schemas == null) {
            return true;
        }
        List<GenericSchema> others = new ArrayList<>(schemas);
        others.remove(schema);
        if (others.isEmpty()) {
            return false;
        }
        schemas = others;
        return true;
    }

    public GenericSchema getSchema(DBRProgressMonitor monitor, String name)
        throws DBException
    {
        return DBUtils.findObject(
            getSchemas(monitor),
            name,
            getDataSource().getSQLDialect().storesUnquotedCase() == DBPIdentifierCase.MIXED);
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 1, labelProvider = CatalogNameTermProvider.class)
    public String getName()
    {
        return catalogName;
    }

    @Nullable
    @Override
    public String getDescription()
    {
        return null;
    }

    @Override
    public DBSObject getParentObject()
    {
        return getDataSource();
    }

    @Override
    public void cacheStructure(@NotNull DBRProgressMonitor monitor, int scope) throws DBException
    {
        if (CommonUtils.isEmpty(getSchemas(monitor))) {
            // Cache tables only if we don't have schemas
            super.cacheStructure(monitor, scope);
        }
    }

    @Override
    public Collection<? extends DBSObject> getChildren(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        if (!CommonUtils.isEmpty(getSchemas(monitor))) {
            return getSchemas(monitor);
        } else {
            return getTables(monitor);
        }
    }

    @Override
    public DBSObject getChild(@NotNull DBRProgressMonitor monitor, @NotNull String childName)
        throws DBException
    {
        if (!CommonUtils.isEmpty(getSchemas(monitor))) {
            return getSchema(monitor, childName);
        } else {
            return super.getChild(monitor, childName);
        }
    }

    @NotNull
    @Override
    public Class<? extends DBSObject> getPrimaryChildType(@Nullable DBRProgressMonitor monitor)
        throws DBException
    {
        if (!CommonUtils.isEmpty(schemas) || (monitor != null && !CommonUtils.isEmpty(getSchemas(monitor)))) {
            return GenericSchema.class;
        } else {
            return GenericTable.class;
        }
    }

    @Override
    public synchronized DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        this.schemas = null;
        this.isInitialized = false;
        return super.refreshObject(monitor);
    }

    @Override
    public boolean isSystem() {
        return false;
    }

    public static class CatalogNameTermProvider implements IPropertyValueTransformer<DBSObject, String> {
        @Nullable
        @Override
        public String transform(@NotNull DBSObject object, @Nullable String value) throws IllegalArgumentException {
            String catalogTerm = object.getDataSource().getInfo().getCatalogTerm();
            if (!CommonUtils.isEmpty(catalogTerm)) {
                return catalogTerm + " " + ModelMessages.model_navigator_Name;
            }
            return ModelMessages.model_navigator_Name;
        }
    }
}
