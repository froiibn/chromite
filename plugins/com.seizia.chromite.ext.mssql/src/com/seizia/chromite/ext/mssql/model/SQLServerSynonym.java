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
package com.seizia.chromite.ext.mssql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPQualifiedObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSAlias;
import com.seizia.chromite.model.struct.DBSObject;

/**
 * SQL Server synonym.
 *
 * 설계: 시노님의 글({@link #getCreateDefinition})은 서버가 둔 대상 이름({@code sys.synonyms.base_object_name}, 서버가 대괄호로 묶어 둠)을 그대로 쓴다.
 * 시노님은 스크립트 개체가 아니라(DDL 탭 없음) 스키마 DDL만 이 글을 쓴다.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: {@code CREATE SYNONYM} 문({@link #getCreateDefinition}). 스키마 DDL이 시노님을 쓰지 않아 그것을 읽는 뷰가 빈 DB에서
 *   실패했다 (결함 552, docs/chromite/mssql-schema-ddl.md)
 */
public class SQLServerSynonym implements DBSAlias, DBSObject, DBPQualifiedObject, SQLServerObject
{
    private static final Log log = Log.getLog(SQLServerSynonym.class);

    private long objectId;
    @NotNull
    private SQLServerSchema schema;
    @NotNull
    private String name;
    @NotNull
    private String targetObjectName;
    private String description;

    private boolean persisted;

    protected SQLServerSynonym(@NotNull SQLServerSchema schema, long objectId, @NotNull String name, @NotNull String targetObjectName, boolean persisted) {
        this.schema = schema;
        this.objectId = objectId;
        this.name = name;
        this.targetObjectName = targetObjectName;

        this.persisted = persisted;
    }

    @Property(viewable = false, order = 80)
    @Override
    public long getObjectId() {
        return objectId;
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 1)
    public String getName() {
        return name;
    }

    @Override
    public boolean isPersisted() {
        return persisted;
    }

    @Nullable
    @Override
    //@Property(viewable = true, multiline = true, order = 10)
    public String getDescription() {
        return description;
    }

    @NotNull
    @Override
    public SQLServerSchema getParentObject() {
        return schema;
    }

    @NotNull
    @Override
    public SQLServerDataSource getDataSource() {
        return schema.getDataSource();
    }

    @Nullable
    @Override
    public SQLServerDatabase getDatabase() {
        return schema.getDatabase();
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        if (context == DBPEvaluationContext.DDL ||
            !SQLServerUtils.supportsCrossDatabaseQueries(getDataSource()))
        {
            return DBUtils.getFullQualifiedName(getDataSource(), schema, this);
        }
        return DBUtils.getFullQualifiedName(getDataSource(),
            schema.getDatabase(),
            schema,
            this);
    }

    /**
     * The {@code CREATE SYNONYM} statement of the synonym: its name with its schema (a synonym's name takes no database) and
     * the target's name as the server keeps it. The server does not check the target when the synonym is created.
     */
    @NotNull
    public String getCreateDefinition() {
        return "CREATE SYNONYM " + DBUtils.getFullQualifiedName(getDataSource(), schema, this) + " FOR " + targetObjectName;
    }

    @Property(viewable = true, order = 20)
    @Override
    public DBSObject getTargetObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        String databaseName;
        String schemaName;
        String objectName;

        int divPos = targetObjectName.indexOf("].[");
        if (divPos == -1) {
            databaseName = schema.getDatabase().getName();
            schemaName = schema.getName();
            objectName = DBUtils.getUnQuotedIdentifier(getDataSource(), targetObjectName);
        } else {
            int divPos2 = targetObjectName.indexOf("].[", divPos + 1);
            if (divPos2 == -1) {
                databaseName = schema.getDatabase().getName();
                schemaName = DBUtils.getUnQuotedIdentifier(getDataSource(), targetObjectName.substring(0, divPos + 1));
                objectName = DBUtils.getUnQuotedIdentifier(getDataSource(), targetObjectName.substring(divPos + 2));
            } else {
                databaseName = DBUtils.getUnQuotedIdentifier(getDataSource(), targetObjectName.substring(0, divPos + 1));
                schemaName = DBUtils.getUnQuotedIdentifier(getDataSource(), targetObjectName.substring(divPos + 2, divPos2 + 1));
                objectName = DBUtils.getUnQuotedIdentifier(getDataSource(), targetObjectName.substring(divPos2 + 2));
            }
        }
        SQLServerDatabase database = schema.getDataSource().getDatabase(databaseName);
        if (database == null) {
            log.debug("Database '" + databaseName + "' not found for synonym '" + getName() + "'");
            return null;
        }
        SQLServerSchema targetSchema = database.getSchema(monitor, schemaName);
        if (targetSchema == null) {
            log.debug("Schema '" + schemaName + "' not found for synonym '" + getName() + "'");
            return null;
        }
        return targetSchema.getChild(monitor, objectName);
    }

}
