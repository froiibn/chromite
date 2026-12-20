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
package com.seizia.chromite.ext.mssql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSView;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.util.*;

/**
 * SQLServerView
 *
 * 설계: 정의 글({@link #getObjectDefinitionText})은 서버의 {@code CREATE VIEW}(sys.sql_modules) 그대로다. DDL 보기·CREATE 대상·
 * SQL 생성 ▸ DDL·스키마 비교가 이 글을 만들기 글로 쓰고, 바꾸기 글({@code ALTER VIEW})은 수정·ALTER 대상이 지나는 객체 관리자
 * ({@code SQLServerViewManager}, {@code changeCreateToAlterDDL})가 만든다. 프로시저·함수·트리거와 같은 나눔이다. 주석을 쓰라는 DDL에는
 * 뷰와 열의 설명이 정의 뒤의 배치로 붙는다(CREATE VIEW는 배치의 유일한 문장이어야 한다).
 *
 * 변경 이력:
 * - 2026-12-02 Chromite: 정의 글을 {@code ALTER VIEW}로 바꾸지 않음. CREATE 대상·DDL 보기가 {@code ALTER VIEW}를 보였고, 뷰가 없는 곳에서
 *   (스키마 비교의 대상, 지운 뒤 다시 만들기) 208 오류였다 (앱 변경 #219, docs/chromite/swing-explorer-object-actions.md
 *   "SQL Server 뷰의 CREATE 글")
 * - 2026-12-20 Chromite: DDL이 주석을 쓰라고 하면({@code OPTION_INCLUDE_COMMENTS}) 뷰와 열의 설명(MS_Description)을 정의 뒤의 배치에 씀.
 *   전에는 쓰지 않았다. 수정이 고치는 글({@link #getDDL})에는 넣지 않는다 (결함 574, docs/chromite/mssql-schema-ddl.md "설명")
 */
public class SQLServerView extends SQLServerTableBase implements DBSView {
    private static final Log log = Log.getLog(SQLServerView.class);

    private String ddl;

    public SQLServerView(SQLServerSchema schema)
    {
        super(schema);
    }

    public SQLServerView(@NotNull SQLServerSchema catalog, @NotNull ResultSet dbResult, @NotNull String name) {
        super(catalog, dbResult, name);
    }

    @Override
    public boolean isView()
    {
        return true;
    }

    @Override
    public List<SQLServerTableColumn> getAttributes(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        List<SQLServerTableColumn> childColumns = getContainer().getTableCache().getChildren(monitor, getContainer(), this);
        if (childColumns == null) {
            return Collections.emptyList();
        }
        List<SQLServerTableColumn> columns = new ArrayList<>(childColumns);
        columns.sort(DBUtils.orderComparator());
        return columns;
    }

    @Override
    public SQLServerTableColumn getAttribute(@NotNull DBRProgressMonitor monitor, @NotNull String attributeName)
        throws DBException
    {
        return getContainer().getTableCache().getChild(monitor, getContainer(), this, attributeName);
    }

    public SQLServerTableColumn getAttribute(@NotNull DBRProgressMonitor monitor, @NotNull long columnId)
        throws DBException
    {
        for (SQLServerTableColumn col : getAttributes(monitor)) {
            if (col.getObjectId() == columnId) {
                return col;
            }
        }
        log.error("Column '" + columnId + "' not found in table '" + getFullyQualifiedName(DBPEvaluationContext.DML) + "'");
        return null;
    }

    @Override
    @Association
    public Collection<SQLServerTableIndex> getIndexes(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        return null;
    }

    @Nullable
    @Override
    @Association
    public Collection<SQLServerTableUniqueKey> getConstraints(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        return null;
    }

    @Override
    @Association
    public Collection<SQLServerTableForeignKey> getReferences(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        return null;
    }

    @Override
    public Collection<SQLServerTableForeignKey> getAssociations(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        return null;
    }

    public String getDDL() {
        return ddl;
    }

    @NotNull
    @Override
    @Property(hidden = true, editable = true, updatable = true, order = -1)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        if (CommonUtils.getOption(options, DBPScriptObject.OPTION_REFRESH)) {
            ddl = null;
        }
        if (ddl == null) {
            if (isPersisted()) {
                // The server's CREATE VIEW, as View DDL and Script as CREATE show it; Modify's ALTER comes from the
                // manager (SQLServerViewManager), as for procedures and triggers
                ddl = SQLServerUtils.extractSource(monitor, this);
            } else {
                String createOrAlter = getDataSource().isAtLeastV16() ? "CREATE OR ALTER" : "ALTER";
                ddl = createOrAlter + " VIEW " + this.getFullyQualifiedName(DBPEvaluationContext.DDL) + " AS\n";
            }
        }
        if (isPersisted() && CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS)) {
            // The descriptions follow the DDL only in the returned text: the kept text is the source that Modify edits
            return SQLServerUtils.appendCommentBatch(getDataSource().getSQLDialect(), ddl, SQLServerUtils.getTableCommentStatements(monitor, this));
        }
        return ddl;
    }

    @Override
    public void setObjectDefinitionText(String source) {
        this.ddl = source;
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        this.ddl = null;

        return super.refreshObject(monitor);
    }

    @Override
    public boolean supportsObjectDefinitionOption(@NotNull String option) {
        return false;
    }

    @Override
    boolean supportsTriggers() {
        return true;
    }
}
