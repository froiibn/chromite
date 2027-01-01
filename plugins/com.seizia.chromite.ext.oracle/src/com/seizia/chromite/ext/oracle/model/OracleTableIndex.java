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
package com.seizia.chromite.ext.oracle.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPNamedObject2;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCTableIndex;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.meta.LazyProperty;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObjectLazy;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * OracleTableIndex
 *
 * 설계(Chromite): DDL 글({@link #getObjectDefinitionText})은 서버에서 읽어 두고, DDL 생성기가 새로 읽기({@link DBPScriptObject#OPTION_REFRESH})를
 * 청하면 다시 읽는다(뷰와 같음). 글을 넣는 편집기가 없으므로 잃을 글이 없다.
 *
 * 변경 이력:
 * - 2026-12-25 지워진 인덱스는 "권한이 없음" 대신 "… not found" 오류, 새로 읽기 옵션이면 다시 읽음. 한 번 읽은 인덱스는 다른 세션이 지운 뒤에도
 *   DDL 탭이 옛 글이었다 (결함 708, docs/chromite/swing-routines.md "DDL 권한과 취소")
 * - 2026-12-30 Chromite: 앱이 만드는 정의의 테이블스페이스 이름을 필요하면 따옴표로 쌈 (작업 1334,
 *   docs/chromite/quoted-names.md)
 * - 2027-01-02 Chromite: 식의 줄바꿈을 사전의 것으로 되돌림({@link OracleUtils#restoreIndexLineBreaks}) (작업 1365,
 *   docs/chromite/swing-sql-editor-plus.md "줄바꿈")
 */
public class OracleTableIndex extends JDBCTableIndex<OracleSchema, OracleTableBase>
    implements DBSObjectLazy, DBPScriptObject, DBPNamedObject2 {

    private Object tablespace;
    private boolean nonUnique;
    private List<OracleTableIndexColumn> columns;
    private String indexDDL;

    public OracleTableIndex(
        OracleSchema schema,
        OracleTableBase table,
        String indexName,
        ResultSet dbResult
    ) {
        super(schema, table, indexName, null, true);
        String indexTypeName = JDBCUtils.safeGetString(dbResult, "INDEX_TYPE");
        this.nonUnique = !"UNIQUE".equals(JDBCUtils.safeGetString(dbResult, "UNIQUENESS"));
        if (OracleConstants.INDEX_TYPE_NORMAL.getId().equals(indexTypeName)) {
            indexType = OracleConstants.INDEX_TYPE_NORMAL;
        } else if (OracleConstants.INDEX_TYPE_BITMAP.getId().equals(indexTypeName)) {
            indexType = OracleConstants.INDEX_TYPE_BITMAP;
        } else if (OracleConstants.INDEX_TYPE_FUNCTION_BASED_NORMAL.getId().equals(indexTypeName)) {
            indexType = OracleConstants.INDEX_TYPE_FUNCTION_BASED_NORMAL;
        } else if (OracleConstants.INDEX_TYPE_FUNCTION_BASED_BITMAP.getId().equals(indexTypeName)) {
            indexType = OracleConstants.INDEX_TYPE_FUNCTION_BASED_BITMAP;
        } else if (OracleConstants.INDEX_TYPE_DOMAIN.getId().equals(indexTypeName)) {
            indexType = OracleConstants.INDEX_TYPE_DOMAIN;
        } else {
            indexType = DBSIndexType.OTHER;
        }
        this.tablespace = JDBCUtils.safeGetString(dbResult, "TABLESPACE_NAME");
    }

    public OracleTableIndex(OracleSchema schema, OracleTableBase parent, String name, boolean unique, DBSIndexType indexType) {
        super(schema, parent, name, indexType, false);
        this.nonUnique = !unique;

    }

    @NotNull
    @Override
    public OracleDataSource getDataSource() {
        return getTable().getDataSource();
    }

    @Override
    @Property(viewable = true, order = 5)
    public boolean isUnique() {
        return !nonUnique;
    }

    public void setUnique(boolean unique) {
        this.nonUnique = !unique;
    }

    @Nullable
    @Override
    public Object getLazyReference(Object propertyId) {
        return tablespace;
    }

    @Property(viewable = true, order = 10)
    @LazyProperty(cacheValidator = OracleTablespace.TablespaceReferenceValidator.class)
    public Object getTablespace(DBRProgressMonitor monitor) throws DBException {
        return OracleTablespace.resolveTablespaceReference(monitor, this, null);
    }

    @Nullable
    @Override
    public String getDescription() {
        return null;
    }

    @Nullable
    @Override
    public List<OracleTableIndexColumn> getAttributeReferences(@Nullable DBRProgressMonitor monitor) {
        return columns;
    }

    @Nullable
    @Association
    public OracleTableIndexColumn getColumn(String columnName) {
        return DBUtils.findObject(columns, columnName);
    }

    void setColumns(List<OracleTableIndexColumn> columns) {
        this.columns = columns;
    }

    public void addColumn(OracleTableIndexColumn column) {
        if (columns == null) {
            columns = new ArrayList<>();
        }
        columns.add(column);
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        return DBUtils.getFullQualifiedName(
            getDataSource(),
            getTable().getContainer(),
            this
        );
    }

    @Override
    public String toString() {
        return getFullyQualifiedName(DBPEvaluationContext.UI);
    }

    @NotNull
    @Override
    @Property(hidden = true, editable = true, updatable = true, order = -1)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        if (isPersisted() && CommonUtils.getOption(options, DBPScriptObject.OPTION_REFRESH)) {
            indexDDL = null;
        }
        if (indexDDL == null && isPersisted()) {
            // DBMS_METADATA was introduced in Oracle 9i. On Oracle 8.x the call fails with
            // ORA-00904], so we reconstruct a minimal CREATE INDEX statement from cached metadata instead.
            if (getDataSource().isAtLeastV9()) {
                try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read index definition")) {
                    indexDDL = JDBCUtils.queryString(session, "SELECT DBMS_METADATA.GET_DDL('INDEX', ?, ?) TXT FROM DUAL",
                        getName(),
                        getTable().getSchema().getName()
                    );
                    if (indexDDL != null) {
                        indexDDL = OracleUtils.restoreIndexLineBreaks(monitor, this, indexDDL);
                    }
                } catch (SQLException e) {
                    OracleUtils.checkObjectExists(monitor, this, getTable().getSchema().getName(), "INDEX",
                        getFullyQualifiedName(DBPEvaluationContext.DDL), e);
                    throw new DBDatabaseException(e, getDataSource());
                }
            } else {
                indexDDL = buildIndexDDL();
            }
        }
        return indexDDL;
    }

    private @NotNull String buildIndexDDL() {
        StringBuilder ddl = new StringBuilder("CREATE ");
        if (!nonUnique) {
            ddl.append("UNIQUE ");
        } else if (OracleConstants.INDEX_TYPE_BITMAP.equals(indexType)
            || OracleConstants.INDEX_TYPE_FUNCTION_BASED_BITMAP.equals(indexType)) {
            ddl.append("BITMAP ");
        }
        ddl.append("INDEX ").append(getFullyQualifiedName(DBPEvaluationContext.DDL))
            .append(" ON ").append(getTable().getFullyQualifiedName(DBPEvaluationContext.DDL))
            .append(" (");
        if (columns != null) {
            boolean first = true;
            for (OracleTableIndexColumn col : columns) {
                if (!first) {
                    ddl.append(", ");
                }
                first = false;
                String expression = col.getColumnExpression();
                if (expression != null && !expression.isEmpty()) {
                    ddl.append(expression);
                } else if (col.getTableColumn() != null) {
                    ddl.append(DBUtils.getQuotedIdentifier(col.getTableColumn()));
                } else {
                    ddl.append(col.getName());
                }
                if (!col.isAscending()) {
                    ddl.append(" DESC");
                }
            }
        }
        ddl.append(")");
        if (tablespace instanceof OracleTablespace ts) {
            ddl.append("\nTABLESPACE ").append(DBUtils.getQuotedIdentifier(ts));
        } else if (tablespace instanceof String ts && !ts.isEmpty()) {
            ddl.append("\nTABLESPACE ").append(getDataSource().getSQLDialect().getQuotedObjectName(ts));
        }
        return ddl.toString();
    }
}
