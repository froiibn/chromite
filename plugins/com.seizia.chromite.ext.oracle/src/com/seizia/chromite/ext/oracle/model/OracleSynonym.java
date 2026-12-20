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
package com.seizia.chromite.ext.oracle.model;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.impl.DBObjectNameCaseTransformer;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSAlias;
import com.seizia.chromite.model.struct.DBSObject;

import java.sql.ResultSet;
import java.util.Map;

/**
 * Oracle synonym
 *
 * 설계(Chromite): 동의어의 DDL({@link #getObjectDefinitionText})은 {@code ALL_SYNONYMS}에서 읽은 값으로 만든다. {@code DBMS_METADATA}를
 * 부르지 않는 것은 다른 스키마의 동의어에 {@code SELECT_CATALOG_ROLE}이 필요하기 때문이고, 동의어 문장에는 그 값(대상 소유자, 이름, DB 링크)
 * 밖의 것이 없다. 스크립트 개체라 DDL 탭, Generate SQL ▸ DDL, Agent의 DDL 도구(동의어를 찾았을 때)가 이 글을 쓰고, 스키마 DDL도 같은 글을 쓴다.
 *
 * 변경 이력:
 * - 2026-12-20 스키마 DDL이 쓰는 {@code CREATE OR REPLACE SYNONYM} 문장({@code getCreateStatement}) (결함 553, docs/chromite/oracle-schema-ddl.md)
 * - 2026-12-20 스크립트 개체({@link DBPScriptObject})로 함. 그 문장이 {@link #getObjectDefinitionText}다. DDL 탭이 없었고 Generate SQL ▸ DDL이
 *   메뉴에 없었으며 Agent의 DDL 도구는 "object editor not found"를 돌려주었다 (결함 572, docs/chromite/oracle-schema-ddl.md)
 */
public class OracleSynonym extends OracleSchemaObject implements DBSAlias, DBPScriptObject {

    private String objectOwner;
    private String objectTypeName;
    private String objectName;
    private String dbLink;

    public OracleSynonym(OracleSchema schema, ResultSet dbResult)
    {
        super(schema, JDBCUtils.safeGetString(dbResult, "SYNONYM_NAME"), true);
        this.objectTypeName = JDBCUtils.safeGetString(dbResult, OracleConstants.COLUMN_OBJECT_TYPE);
        this.objectOwner = JDBCUtils.safeGetString(dbResult, "TABLE_OWNER");
        this.objectName = JDBCUtils.safeGetString(dbResult, OracleConstants.COL_TABLE_NAME);
        this.dbLink = JDBCUtils.safeGetString(dbResult, "DB_LINK");
    }

    public OracleObjectType getObjectType()
    {
        return OracleObjectType.getByType(objectTypeName);
    }

    @NotNull
    @Override
    @Property(viewable = true, editable = true, valueTransformer = DBObjectNameCaseTransformer.class, order = 1)
    public String getName()
    {
        return super.getName();
    }

    @Property(viewable = true, order = 2)
    public String getObjectTypeName()
    {
        return objectTypeName;
    }

    @Property(viewable = true, order = 3)
    public Object getObjectOwner()
    {
        final OracleSchema schema = getDataSource().schemaCache.getCachedObject(objectOwner);
        return schema == null ? objectOwner : schema;
    }

    @Property(viewable = true, linkPossible = true, order = 4)
    public Object getObject(DBRProgressMonitor monitor) throws DBException
    {
        if (objectTypeName == null) {
            return null;
        }
        return OracleObjectType.resolveObject(
            monitor,
            getDataSource(),
            dbLink,
            objectTypeName,
            objectOwner,
            objectName);
    }

    @Property(viewable = true, order = 5)
    public Object getDbLink(DBRProgressMonitor monitor) throws DBException
    {
        return OracleDBLink.resolveObject(monitor, getSchema(), dbLink);
    }

    @Override
    public DBSObject getTargetObject(DBRProgressMonitor monitor) throws DBException {
        Object object = getObject(monitor);
        if (object instanceof DBSObject) {
            return (DBSObject) object;
        }
        return null;
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        if (OracleConstants.USER_PUBLIC.equals(getSchema().getName())) {
            return DBUtils.getQuotedIdentifier(this);
        }
        return super.getFullyQualifiedName(context);
    }

    /**
     * The statement that makes this synonym ({@code PUBLIC} for a synonym of the PUBLIC schema), from the values read with
     * it: the target's owner (none for a remote object named without one), name and database link. Oracle does not check the
     * target when it creates a synonym, so the statement runs before the target exists. Options are not read: the statement
     * has no parts to leave out, and the values are those the synonym list read (a refresh of the synonym reads them again).
     */
    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) {
        StringBuilder sql = new StringBuilder("CREATE OR REPLACE ");
        if (OracleConstants.USER_PUBLIC.equals(getSchema().getName())) {
            sql.append("PUBLIC ");
        }
        sql.append("SYNONYM ").append(getFullyQualifiedName(DBPEvaluationContext.DDL)).append(" FOR ");
        if (objectOwner != null && !objectOwner.isEmpty()) {
            sql.append(DBUtils.getQuotedIdentifier(getDataSource(), objectOwner)).append(".");
        }
        sql.append(DBUtils.getQuotedIdentifier(getDataSource(), objectName));
        if (dbLink != null && !dbLink.isEmpty()) {
            // A database link name is a dotted global name (or a plain name): written as the dictionary keeps it
            sql.append("@").append(dbLink);
        }
        return sql.toString();
    }
}
