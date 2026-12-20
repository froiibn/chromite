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
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSAlias;
import com.seizia.chromite.model.struct.DBSObject;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Map;

/**
 * SQL Server synonym.
 *
 * 설계: 시노님의 글({@link #getObjectDefinitionText})은 서버가 둔 대상 이름({@code sys.synonyms.base_object_name}, 서버가 대괄호로 묶어 둠)을 그대로 쓴다.
 * 스크립트 개체라 DDL 탭, Generate SQL ▸ DDL, Agent의 DDL 도구가 이 글을 쓰고, 스키마 DDL도 같은 글을 쓴다. 설명(확장 속성
 * {@code MS_Description})은 시노님 목록과 함께 읽는다({@code SQLServerSchema.SynonymCache}).
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: {@code CREATE SYNONYM} 문({@code getCreateDefinition}). 스키마 DDL이 시노님을 쓰지 않아 그것을 읽는 뷰가 빈 DB에서
 *   실패했다 (결함 552, docs/chromite/mssql-schema-ddl.md)
 * - 2026-12-20 Chromite: 스크립트 개체({@link DBPScriptObject})로 함. 그 {@code CREATE SYNONYM} 문이 {@link #getObjectDefinitionText}다.
 *   DDL 탭이 없고 Generate SQL ▸ DDL이 메뉴에 없었다 (결함 560, docs/chromite/mssql-schema-ddl.md)
 * - 2026-12-20 Chromite: 설명을 읽어 Properties에 보이고(늘 비어 있었다), 주석을 쓰라는 DDL에서 {@code CREATE SYNONYM} 뒤에 씀. 설계의
 *   "Agent의 DDL 도구는 시노님을 찾지 못한다"를 지움: 그 도구는 froiibn/chromite#757부터 Object Explorer 폴더의 개체에서 찾는다 (결함 580,
 *   docs/chromite/mssql-schema-ddl.md "설명")
 */
public class SQLServerSynonym implements DBSAlias, DBSObject, DBPQualifiedObject, SQLServerObject, DBPScriptObject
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

    protected SQLServerSynonym(@NotNull SQLServerSchema schema, long objectId, @NotNull String name, @NotNull String targetObjectName,
                               @Nullable String description, boolean persisted) {
        this.schema = schema;
        this.objectId = objectId;
        this.name = name;
        this.targetObjectName = targetObjectName;
        this.description = description;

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
    @Property(viewable = true, length = PropertyLength.MULTILINE, order = 10)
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
     * The {@code CREATE SYNONYM} statement of the synonym, ended with a semicolon: its name with its schema (a synonym's
     * name takes no database) and the target's name as the server keeps it. The server does not check the target when the
     * synonym is created. With comments asked for ({@link DBPScriptObject#OPTION_INCLUDE_COMMENTS}) the description (the one
     * read with the synonym) follows in the same batch.
     */
    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) {
        String ddl = "CREATE SYNONYM " + DBUtils.getFullQualifiedName(getDataSource(), schema, this) + " FOR " + targetObjectName + ";";
        if (!CommonUtils.isEmpty(description) && CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS)) {
            ddl = SQLServerUtils.appendCommentStatements(ddl, List.of(
                SQLServerUtils.getLevelCommentStatement(schema.getDatabase(), description, false, "schema", schema.getName(), "synonym", name)));
        }
        return ddl;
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
