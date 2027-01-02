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
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPSystemObject;
import com.seizia.chromite.model.DBPVirtualObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.meta.IPropertyValueTransformer;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectFilter;
import com.seizia.chromite.model.struct.rdb.DBSSchema;
import org.jkiss.utils.CommonUtils;

import java.util.List;

/**
 * GenericSchema
 *
 * 변경 이력:
 * - 2027-01-02 Chromite: 새로 고치면 서버의 스키마 목록에 아직 있는지 확인함({@link #isDropped}). 서버에서 지운 스키마가 빈 스키마로 남았다
 *   (작업 1084, docs/chromite/navigator-refresh-dropped-object.md "스키마와 데이터베이스")
 */
public class GenericSchema extends GenericObjectContainer implements DBSSchema, DBPSystemObject, DBPVirtualObject {
    private static final Log log = Log.getLog(GenericSchema.class);

    @Nullable
    private final GenericCatalog catalog;
    @NotNull
    private final String schemaName;
    private boolean virtualSchema;

    public GenericSchema(@NotNull GenericDataSource dataSource, @Nullable GenericCatalog catalog, @NotNull String schemaName) {
        super(dataSource);
        this.catalog = catalog;
        this.schemaName = schemaName;
    }

    @Nullable
    @Override
    @Property(optional = true, order = 2, labelProvider = GenericCatalog.CatalogNameTermProvider.class)
    public GenericCatalog getCatalog() {
        return catalog;
    }

    @Override
    public GenericSchema getSchema() {
        return this;
    }

    @NotNull
    @Override
    public GenericSchema getObject() {
        return this;
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 1, labelProvider = SchemaNameTermProvider.class)
    public String getName() {
        return schemaName;
    }

    @Nullable
    @Override
    //@Property(viewable = true, multiline = true, order = 100)
    public String getDescription() {
        return null;
    }

    @Override
    public DBSObject getParentObject() {
        return catalog != null ? catalog : getDataSource().getContainer();
    }

    @NotNull
    @Override
    public Class<? extends DBSEntity> getPrimaryChildType(@Nullable DBRProgressMonitor monitor)
    throws DBException {
        return GenericTable.class;
    }

    @Override
    public boolean isSystem() {
        return getDataSource().getMetaModel().isSystemSchema(this);
    }

    @Override
    public boolean isVirtual() {
        return virtualSchema;
    }

    public void setVirtual(boolean nullSchema) {
        this.virtualSchema = nullSchema;
    }

    @Nullable
    @Override
    public synchronized DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (isDropped(monitor) && (catalog != null ? catalog.removeSchema(this) : getDataSource().removeSchema(this))) {
            return null;
        }
        return super.refreshObject(monitor);
    }

    /**
     * Whether the server no longer has the schema. There is no common query for one schema, so the list is read again. It
     * answers only when it is whole: read without an error, not empty and not filtered. A name that differs only in case
     * counts as the schema: it may have been written in another case than the server stores.
     */
    protected boolean isDropped(@NotNull DBRProgressMonitor monitor) {
        if (!isPersisted() || isVirtual()) {
            return false;
        }
        DBSObjectFilter filter = getDataSource().getContainer().getObjectFilter(GenericSchema.class, catalog, false);
        if (filter != null && !filter.isNotApplicable()) {
            return false;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Check schema")) {
            List<GenericSchema> schemas = getDataSource().getMetaModel().loadSchemas(session, getDataSource(), catalog);
            return !CommonUtils.isEmpty(schemas) && !monitor.isCanceled()
                && schemas.stream().noneMatch(schema -> schema.getName().equalsIgnoreCase(schemaName));
        } catch (Exception e) {
            // Drivers fail here in their own ways
            log.debug("Can't check whether schema '" + schemaName + "' exists", e);
            return false;
        }
    }

    public static class SchemaNameTermProvider implements IPropertyValueTransformer<DBSObject, String> {
        @Nullable
        @Override
        public String transform(@NotNull DBSObject object, @Nullable String value) throws IllegalArgumentException {
            String schemaTerm = object.getDataSource().getInfo().getSchemaTerm();
            if (!CommonUtils.isEmpty(schemaTerm)) {
                return schemaTerm + " " + ModelMessages.model_navigator_Name;
            }
            return ModelMessages.model_navigator_Name;
        }
    }

}
