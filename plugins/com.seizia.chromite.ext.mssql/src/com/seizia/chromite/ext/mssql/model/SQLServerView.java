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
import com.seizia.chromite.DBDatabaseException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistActionComment;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;
import com.seizia.chromite.model.struct.rdb.DBSView;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

/**
 * SQLServerView
 *
 * 설계: 정의 글({@link #getObjectDefinitionText})은 서버의 {@code CREATE VIEW}(sys.sql_modules) 그대로다. DDL 보기·CREATE 대상·
 * SQL 생성 ▸ DDL·스키마 비교가 이 글을 만들기 글로 쓰고, 바꾸기 글({@code ALTER VIEW})은 수정·ALTER 대상이 지나는 객체 관리자
 * ({@code SQLServerViewManager}, {@code changeCreateToAlterDDL})가 만든다. 프로시저·함수·트리거와 같은 나눔이다. 주석을 쓰라는 DDL에는
 * 뷰와 열의 설명이 정의 뒤의 배치로 붙는다(CREATE VIEW는 배치의 유일한 문장이어야 한다). DDL 원본({@code OPTION_DDL_SOURCE}: DDL 탭,
 * View DDL, SQL 생성 ▸ DDL, 스키마 DDL, Agent의 DDL 도구)에는 그 뒤에 뷰의 인덱스가 인덱스마다 한 배치로 붙는다. 클러스터형 인덱스가 먼저다
 * (비클러스터형 인덱스와 {@code NOEXPAND}로 읽는 뷰가 그것을 요구한다). 스키마 비교가 비교하는 글(옵션 없음)과 {@code OPTION_SKIP_INDEXES}에는
 * 붙지 않는다. 뷰의 인덱스는 스키마의 인덱스 캐시에 있고, {@link #getIndexes}는 전처럼 비어 있다(탐색기와 결과 편집기의 키 찾기가 보던 것 그대로).
 * 인덱스마다의 글({@link #getIndexActions})은 수정의 {@code ALTER VIEW} 뒤에도 같은 순서로 쓰인다: {@code ALTER VIEW}가 뷰의 인덱스를 모두 지운다.
 * 뷰는 {@code OPTION_SKIP_INDEXES}를 받는다고 알린다({@link #supportsObjectDefinitionOption}). DB마다의 코드가 없는 스키마 비교는 그것으로
 * DDL 원본이 인덱스를 쓰는 뷰임을 알고, 바꾸거나 새로 만드는 뷰를 그 글로 쓴다(뷰를 지우면 인덱스도 지워진다).
 * {@code OPTION_OBJECT_ALTER}를 주면 글의 {@code CREATE}가 수정과 같은 {@code ALTER}다({@code changeCreateToAlterDDL}). 스키마 비교가 바뀐 뷰를
 * 지우지 않고 그 자리에서 바꾸는 글이다. {@code ALTER VIEW}는 뷰의 트리거·권한·설명을 두고 인덱스만 지우므로, DDL 원본이면 인덱스가 그 뒤에 온다.
 * 뷰의 인덱스는 {@link #getViewIndexes}로도 알린다. 스키마 비교가 정의가 같은 뷰의 인덱스를 테이블의 인덱스처럼 비교하고 바뀐 인덱스만 바꾼다.
 *
 * 변경 이력:
 * - 2026-12-02 Chromite: 정의 글을 {@code ALTER VIEW}로 바꾸지 않음. CREATE 대상·DDL 보기가 {@code ALTER VIEW}를 보였고, 뷰가 없는 곳에서
 *   (스키마 비교의 대상, 지운 뒤 다시 만들기) 208 오류였다 (앱 변경 #219, docs/chromite/swing-explorer-object-actions.md
 *   "SQL Server 뷰의 CREATE 글")
 * - 2026-12-20 Chromite: DDL이 주석을 쓰라고 하면({@code OPTION_INCLUDE_COMMENTS}) 뷰와 열의 설명(MS_Description)을 정의 뒤의 배치에 씀.
 *   전에는 쓰지 않았다. 수정이 고치는 글({@link #getDDL})에는 넣지 않는다 (결함 574, docs/chromite/mssql-schema-ddl.md "설명")
 * - 2026-12-20 Chromite: DDL 원본이 뷰 뒤에 뷰의 인덱스(와 주석을 쓰라고 하면 그 설명)를 씀. 인덱스된 뷰의 인덱스가 뷰 DDL에도 스키마 DDL에도
 *   없어, 실행한 DB에 인덱스가 없었고 {@code NOEXPAND}로 읽는 뷰가 8171로 실패했다. 뷰를 새로 고치면 그 인덱스도 다시 읽음
 *   (작업 593, docs/chromite/mssql-schema-ddl.md "인덱스된 뷰")
 * - 2026-12-20 Chromite: 인덱스마다의 글을 {@link #getIndexActions}로 냄. 수정의 {@code ALTER VIEW}가 지운 인덱스를 DDL과 같은 글로 다시 만든다
 *   (결함 596, docs/chromite/mssql-schema-ddl.md "인덱스된 뷰의 수정")
 * - 2026-12-20 Chromite: {@code OPTION_SKIP_INDEXES}를 받는다고 알림. 스키마 비교 스크립트가 바꾸는 뷰를 지우고 인덱스 없이 만들어 인덱스를
 *   알리지 않고 잃었다 (결함 599, docs/chromite/schema-compare.md "인덱스된 뷰")
 * - 2026-12-20 Chromite: {@code OPTION_OBJECT_ALTER}면 {@code ALTER VIEW} 글. 스키마 비교 스크립트가 바뀐 뷰를 지우고 다시 만들어 뷰의
 *   {@code INSTEAD OF} 트리거와 권한을 알리지 않고 잃었다 (결함 601, docs/chromite/schema-compare.md "뷰 바꾸기")
 * - 2026-12-20 Chromite: {@link #getViewIndexes}로 뷰의 인덱스를 알림. 스키마 비교가 뷰의 인덱스를 비교하지 않아 인덱스만 다른 뷰가 같다고
 *   나오고 스크립트에 들어가지 않았다 (작업 606, docs/chromite/schema-compare.md "뷰의 인덱스")
 * - 2026-12-22 Chromite: 확장 속성 문장의 수준 1 종류가 {@code 'View'}({@link #getExtendedPropertyLevelType}). 전에는 {@code 'Table'}이라
 *   뷰와 뷰 열의 확장 속성 추가·변경·삭제가 15135 오류였다 (결함 685, docs/chromite/model-fixes.md "SQL Server 뷰의 확장 속성")
 */
public class SQLServerView extends SQLServerTableBase implements DBSView {
    private static final Log log = Log.getLog(SQLServerView.class);

    // The comment of an index that can't be written names it as the index manager's comment does (SQLServerIndexManager)
    private static final String PART_INDEX = "Index"; //$NON-NLS-1$
    private static final String INDEX_DEFINITION_NOT_READ = "the server gave no definition"; //$NON-NLS-1$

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

    @NotNull
    @Override
    String getExtendedPropertyLevelType() {
        return "View";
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

    /**
     * The view's indexes, from the schema's index cache (as {@link #getIndexActions} reads them); {@link #getIndexes} stays
     * null for Object Explorer and the result editor's key lookup.
     */
    @NotNull
    @Override
    public Collection<SQLServerTableIndex> getViewIndexes(@NotNull DBRProgressMonitor monitor) throws DBException {
        return CommonUtils.safeCollection(getContainer().getIndexCache().getObjects(monitor, getContainer(), this));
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
        if (!isPersisted()) {
            return ddl;
        }
        // The descriptions and indexes follow the DDL only in the returned text: the kept text is the source that Modify edits
        String text = ddl;
        if (CommonUtils.getOption(options, DBPScriptObject.OPTION_OBJECT_ALTER)) {
            // In place, as Modify writes it: ALTER VIEW keeps the view's triggers, permissions and descriptions
            text = SQLServerUtils.changeCreateToAlterDDL(getDataSource(), text);
        }
        if (CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS)) {
            text = SQLServerUtils.appendCommentBatch(getDataSource().getSQLDialect(), text, SQLServerUtils.getTableCommentStatements(monitor, this));
        }
        if (CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_SOURCE) && !CommonUtils.getOption(options, DBPScriptObject.OPTION_SKIP_INDEXES)) {
            text = appendIndexBatches(monitor, text, options);
        }
        return text;
    }

    /**
     * The view's DDL with each index of the view after it in a batch of its own ({@link #getIndexActions}), as SSMS scripts
     * an indexed view. A view whose source the server does not give (encrypted) gets no index: the view itself is not created.
     */
    @NotNull
    private String appendIndexBatches(@NotNull DBRProgressMonitor monitor, @NotNull String text, @NotNull Map<String, Object> options) throws DBException {
        SQLDialect dialect = getDataSource().getSQLDialect();
        String[] batchDelimiters = dialect.getBatchDelimiters();
        if (ArrayUtils.isEmpty(batchDelimiters) || CommonUtils.isEmptyTrimmed(SQLUtils.stripComments(dialect, text))) {
            return text;
        }
        List<DBEPersistAction> indexActions = getIndexActions(monitor, options);
        if (indexActions.isEmpty()) {
            return text;
        }
        StringBuilder sql = new StringBuilder(text.stripTrailing());
        for (DBEPersistAction indexAction : indexActions) {
            sql.append("\n").append(batchDelimiters[0]).append("\n").append(indexAction.getScript());
        }
        return sql.append("\n").toString();
    }

    /**
     * The statements that make the view's indexes, one action per index, the clustered index first (a nonclustered index
     * and a view that reads this one {@code WITH (NOEXPAND)} need it), then by index id. Each is the index's own DDL (the
     * index's DDL tab, with its description when comments are asked for) ending with {@code ;}; an index whose DDL can't
     * be read is the one-line comment of the error. The view's DDL source writes them after the view, and Modify after its
     * {@code ALTER VIEW}, which drops every index of the view ({@code SQLServerViewManager}).
     */
    @NotNull
    public List<DBEPersistAction> getIndexActions(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        // The schema's index cache holds the views' indexes too (getIndexes stays empty for a view, as before)
        Collection<SQLServerTableIndex> cachedIndexes = getViewIndexes(monitor);
        if (CommonUtils.isEmpty(cachedIndexes)) {
            return List.of();
        }
        List<SQLServerTableIndex> indexes = new ArrayList<>(cachedIndexes);
        indexes.sort(Comparator.comparing((SQLServerTableIndex index) -> index.getIndexType() != DBSIndexType.CLUSTERED)
            .thenComparingLong(SQLServerTableIndex::getObjectId));
        List<DBEPersistAction> actions = new ArrayList<>();
        for (SQLServerTableIndex index : indexes) {
            try {
                String indexDDL = CommonUtils.notEmpty(index.getObjectDefinitionText(monitor, options)).strip();
                if (indexDDL.isEmpty()) {
                    throw new DBException(INDEX_DEFINITION_NOT_READ);
                }
                if (!indexDDL.endsWith(";")) {
                    indexDDL += ";";
                }
                actions.add(new SQLDatabasePersistAction("Create index", indexDDL)); //$NON-NLS-1$
            } catch (DBException e) {
                // The definition's error names only what was read; the server's message and error number are its cause's
                DBException reason = e.getCause() instanceof SQLException sqlError ? new DBDatabaseException(sqlError, getDataSource()) : e;
                actions.add(SQLDatabasePersistActionComment.makeReadErrorComment(getDataSource(), PART_INDEX + " " + index.getName(), reason));
            }
        }
        return actions;
    }

    @Override
    public void setObjectDefinitionText(String source) {
        this.ddl = source;
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        this.ddl = null;
        // The view's DDL writes its indexes: read them again, as a table's refresh does
        getContainer().getIndexCache().clearObjectCache(this);

        return super.refreshObject(monitor);
    }

    /**
     * {@code OPTION_SKIP_INDEXES}: the DDL source writes the view's indexes after it, and this option leaves them out.
     * {@code OPTION_OBJECT_ALTER}: the view's {@code ALTER VIEW}, which changes it in place.
     */
    @Override
    public boolean supportsObjectDefinitionOption(@NotNull String option) {
        return DBPScriptObject.OPTION_SKIP_INDEXES.equals(option) || DBPScriptObject.OPTION_OBJECT_ALTER.equals(option);
    }

    @Override
    boolean supportsTriggers() {
        return true;
    }
}
