/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
package com.seizia.chromite.ext.mssql.edit.generic;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.edit.GenericViewManager;
import com.seizia.chromite.ext.generic.model.GenericCatalog;
import com.seizia.chromite.ext.generic.model.GenericSchema;
import com.seizia.chromite.ext.generic.model.GenericStructContainer;
import com.seizia.chromite.ext.generic.model.GenericTableBase;
import com.seizia.chromite.ext.generic.model.GenericTableIndex;
import com.seizia.chromite.ext.generic.model.GenericView;
import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.ext.mssql.model.generic.SQLServerMetaModel;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBEObjectWithDependencies;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistActionComment;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * View manager of the generic SQL Server and Sybase model (the SQL Server jTDS and Sybase drivers).
 *
 * 설계: 뷰에 기대는 개체({@link #getDependentObjectsList})는 SQL Server 전용 드라이버의 {@code SQLServerViewManager}와 같이 그 뷰를 읽는
 * 같은 DB의 뷰다. 여러 뷰의 DDL({@code DBStructUtils.generateTableListDDL})이 뷰마다 그 뷰가 읽는 뷰 뒤에 쓰게 한다. 이 모델의 뷰에는
 * 개체 id가 없어 DB·스키마·이름으로 {@code OBJECT_ID}를 묻는다. Sybase에는 {@code sys.sql_expression_dependencies}가 없어 알리지 않는다
 * (고른 순서). {@code DROP VIEW}는 DB 이름을 받지 않으므로 뷰의 DB로 갔다가 세션의 DB로 돌아오는 {@code USE} 쌍 안에서 지운다
 * ({@link SQLServerGenericDatabaseSwitch}: 세션의 DB를 모르면 지우지 않고 오류). 고치기(Modify)는 SQL Server에서 정의의 {@code CREATE}를
 * {@code ALTER}로 바꾼 {@code ALTER VIEW}(SQL Server에는 {@code CREATE OR REPLACE}가 없다), Sybase에서 전처럼 {@code create or replace}이고,
 * 이 문장도 DB 이름을 받지 않으므로 같은 {@code USE} 쌍 안에 쓴다.
 * <p>
 * SQL Server의 {@code ALTER VIEW}는 인덱스된 뷰의 인덱스를 모두 지운다. 이 모델은 인덱스를 JDBC 메타데이터({@code getIndexInfo},
 * {@code sp_statistics})로 읽어 포함 열·필터·파일 그룹·옵션을 모르므로, 전용 드라이버처럼 다시 만들면 다른 인덱스가 된다. 그래서 다시 만들지 않고,
 * 뷰에 인덱스가 있으면 {@code ALTER VIEW} 앞에 몇 개가 지워지고 다시 만들어야 한다는 경고 주석을 쓴다({@link #getIndexWarning}). 인덱스는 글을
 * 만들 때 서버에서 다시 읽는다(그 사이 더한 인덱스도 지워지므로). 인덱스가 없는 뷰의 글은 그대로다.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 뷰를 읽는 뷰를 알림({@link DBEObjectWithDependencies}). 전용 드라이버만 알려 이 모델의 여러 뷰 DDL은 고른 순서였다
 *   (결함 536, docs/chromite/table-list-ddl.md)
 * - 2026-12-20 Chromite: 뷰의 DB에서 지움({@code USE} 쌍). 문장이 세션의 DB에서 돌아 다른 DB의 뷰는 3701로 실패했고, 세션의 DB에 같은
 *   스키마·이름의 뷰가 있으면 그것을 지웠다 (결함 576, docs/chromite/model-fixes.md "일반 SQL Server 모델의 다른 DB 개체")
 * - 2026-12-20 Chromite: SQL Server 뷰의 Modify를 뷰의 DB에서 도는 {@code ALTER VIEW}로 씀. 대문자 정의는 {@code CREATE VIEW} 그대로여서
 *   2714(이미 있음)로 실패했고, 소문자 정의는 {@code create or replace view}가 되어 102로 실패했으며, {@code USE}가 없어 다른 DB 창에 붙인
 *   글은 그 DB에 뷰를 만들 수 있었다 (결함 582, docs/chromite/model-fixes.md "일반 SQL Server 모델의 Modify와 카탈로그 없는 연결")
 * - 2026-12-20 Chromite: Sybase의 {@code create or replace}도 문장의 CREATE만 바꿈(방언을 넘김). 글에서 처음 나오는 소문자 create를
 *   바꿔 정의 앞 주석의 낱말이 바뀌었다 (결함 602, docs/chromite/mssql-schema-ddl.md "CREATE를 ALTER로")
 * - 2026-12-20 Chromite: SQL Server 뷰의 Modify가 뷰에 인덱스가 있으면 {@code ALTER VIEW} 앞에 경고 주석을 씀. 전에는 알리지 않고 인덱스를
 *   모두 잃었다 (결함 605, docs/chromite/mssql-schema-ddl.md "인덱스된 뷰의 수정")
 */
public class SQLServerGenericViewManager extends GenericViewManager implements DBEObjectWithDependencies {

    private static final String INDEXES_DROPPED =
        "WARNING: the view's %d %s will be dropped: ALTER VIEW drops them, and they must be created again after it"; //$NON-NLS-1$

    @Override
    protected void addObjectModifyActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actionList,
        @NotNull SQLObjectEditor<GenericTableBase, GenericStructContainer>.ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) {
        GenericTableBase view = command.getObject();
        // SQL Server has no CREATE OR REPLACE: ALTER VIEW, which runs where the session is (no database name)
        boolean sqlServer = view.getDataSource().getMetaModel() instanceof SQLServerMetaModel metaModel && metaModel.isSqlServer();
        String ddl = sqlServer
            ? SQLServerUtils.changeCreateToAlterDDL(view.getDataSource().getSQLDialect(), view.getDDL())
            : SQLServerUtils.changeCreateToCreateOrReplace(view.getDataSource().getSQLDialect(), view.getDDL());
        // Sybase (ASE) views have no indexes
        DBEPersistAction indexWarning = sqlServer ? getIndexWarning(monitor, view) : null;
        SQLServerGenericDatabaseSwitch.addActionsInDatabaseUnchecked(executionContext, actionList, view, view.getCatalog(),
            sqlServer ? "ALTER VIEW" : "CREATE OR REPLACE VIEW", options,
            () -> {
                if (indexWarning != null) {
                    actionList.add(indexWarning);
                }
                actionList.add(new SQLDatabasePersistAction("Alter view", ddl));
            });
    }

    /**
     * The comment written before {@code ALTER VIEW} when the view has indexes: the server drops every index of an indexed view,
     * and this model does not write them again (the class comment says why). The indexes are the server's now, read through the
     * JDBC metadata; when they can't be read, the comment is the read error. Null when the view has no index.
     */
    @Nullable
    private static DBEPersistAction getIndexWarning(@NotNull DBRProgressMonitor monitor, @NotNull GenericTableBase view) {
        // The server's indexes now: one made since the list was read would be dropped too
        view.getContainer().getIndexCache().clearObjectCache(view);
        Collection<? extends GenericTableIndex> indexes;
        try {
            indexes = view.getIndexes(monitor);
        } catch (DBException e) {
            return SQLDatabasePersistActionComment.makeReadErrorComment(view.getDataSource(), "Indexes", e); //$NON-NLS-1$
        }
        if (CommonUtils.isEmpty(indexes)) {
            return null;
        }
        int count = indexes.size();
        return new SQLDatabasePersistActionComment(view.getDataSource(),
            String.format(INDEXES_DROPPED, count, count == 1 ? "index" : "indexes")); //$NON-NLS-1$ //$NON-NLS-2$
    }

    @Override
    protected void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) {
        GenericTableBase view = command.getObject();
        SQLServerGenericDatabaseSwitch.addActionsInDatabaseUnchecked(executionContext, actions, view, view.getCatalog(), "DROP VIEW", options,
            () -> super.addObjectDeleteActions(monitor, executionContext, actions, command, options));
    }

    /**
     * On SQL Server, the views of the view's database whose query reads it, as the server records it
     * ({@code sys.sql_expression_dependencies}). Views of other databases that read it are not in this database's catalog.
     */
    @NotNull
    @Override
    public List<? extends DBSObject> getDependentObjectsList(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject object) throws DBException {
        if (!(object instanceof GenericView view) ||
            !(view.getDataSource().getMetaModel() instanceof SQLServerMetaModel metaModel) ||
            !metaModel.isSqlServer() ||
            view.getSchema() == null)
        {
            return List.of();
        }
        GenericCatalog catalog = view.getCatalog();
        String systemSchema = SQLServerUtils.getSystemSchemaFQN(
            view.getDataSource(), catalog == null ? null : catalog.getName(), SQLServerConstants.SQL_SERVER_SYSTEM_SCHEMA);
        String viewName = catalog == null ?
            DBUtils.getFullQualifiedName(view.getDataSource(), view.getSchema(), view) :
            DBUtils.getFullQualifiedName(view.getDataSource(), catalog, view.getSchema(), view);
        // Schema and name of each view; the views are looked up after the session is closed
        List<String[]> dependentNames = new ArrayList<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, view, "Read the views that read " + view.getName())) {
            // referencing_class 1: an object or a column of it (one row per column it reads)
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT DISTINCT s.name, o.name FROM " + systemSchema + ".sql_expression_dependencies d\n" +
                "JOIN " + systemSchema + ".objects o ON o.object_id = d.referencing_id\n" +
                "JOIN " + systemSchema + ".schemas s ON s.schema_id = o.schema_id\n" +
                "WHERE d.referenced_id = OBJECT_ID(?) AND d.referencing_class = 1 AND o.type = 'V' AND o.object_id <> d.referenced_id")) {
                dbStat.setString(1, viewName);
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        dependentNames.add(new String[] {dbResult.getString(1), dbResult.getString(2)});
                    }
                }
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
        }
        List<GenericView> dependents = new ArrayList<>();
        for (String[] names : dependentNames) {
            GenericSchema schema = catalog == null ? view.getDataSource().getSchema(names[0]) : catalog.getSchema(monitor, names[0]);
            GenericTableBase dependent = schema == null ? null : schema.getTable(monitor, names[1]);
            if (dependent instanceof GenericView dependentView && dependentView != view) {
                dependents.add(dependentView);
            }
        }
        return dependents;
    }
}
