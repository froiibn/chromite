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
package com.seizia.chromite.ext.postgresql.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.postgresql.model.PostgreMaterializedView;
import com.seizia.chromite.ext.postgresql.model.PostgreSchema;
import com.seizia.chromite.ext.postgresql.model.PostgreTablespace;
import com.seizia.chromite.ext.postgresql.model.PostgreViewBase;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLTableManager;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Map;

/**
 * PostgreViewManager
 *
 * 설계: a materialized view has no {@code CREATE OR REPLACE}: Modify drops it and runs its definition, which makes its indexes
 * again ({@code PostgreMaterializedView.readExtraDefinition}), then writes its comment again.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: Modify writes the view's comment again after making it; dropping the view dropped the comment without
 *   a word (defect 643, docs/chromite/model-fixes.md "일반 모델 구체화된 뷰의 Modify").
 * - 2026-12-29 Chromite: a tablespace that isn't found is a comment in the DDL; the clause was missing without a word (task 1083,
 *   docs/chromite/table-ddl-read-errors.md).
 * - 2026-12-30 Chromite: SET TABLESPACE quotes the name where it needs it, as the DDL does (task 1334,
 *   docs/chromite/quoted-names.md)
 */
public class PostgreMViewManager extends PostgreViewManager {

    @Override
    protected PostgreMaterializedView createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        PostgreSchema schema = (PostgreSchema)container;
        PostgreMaterializedView newMV = new PostgreMaterializedView(schema);
        newMV.setName("new_mview"); //$NON-NLS-1$
        setNewObjectName(monitor, schema, newMV);
        return newMV;
    }

    @NotNull
    @Override
    protected String getBaseObjectName() {
        return SQLTableManager.BASE_MATERIALIZED_VIEW_NAME;
    }

    @Override
    protected void createOrReplaceViewQuery(
        @NotNull DBRProgressMonitor monitor,
        @NotNull List<DBEPersistAction> actions,
        @NotNull PostgreViewBase view,
        @NotNull Map<String, Object> options
    ) throws DBException {
        super.createOrReplaceViewQuery(monitor, actions, view, options);
        // Indexes DDL
    }

    @Override
    public void appendViewDeclarationPrefix(DBRProgressMonitor monitor, StringBuilder sqlBuf, PostgreViewBase view) throws DBException {
        PostgreMaterializedView mview = (PostgreMaterializedView) view;
        String[] relOptions = mview.getRelOptions();
        if (!ArrayUtils.isEmpty(relOptions)) {
            sqlBuf.append("\nWITH(").append(String.join("," , relOptions)).append(")");
        }
        PostgreTablespace tablespace = mview.getTablespace(monitor);
        if (tablespace  != null) {
            sqlBuf.append("\nTABLESPACE ").append(DBUtils.getQuotedIdentifier(tablespace));
        } else if (mview.isPersisted()) {
            sqlBuf.append("\n/* TABLESPACE is not written: the tablespace of the view was not found */");
        }
    }

    @Override
    public void appendViewDeclarationPostfix(DBRProgressMonitor monitor, StringBuilder sqlBuf, PostgreViewBase view) {
        PostgreMaterializedView mview = (PostgreMaterializedView)view;
        boolean withData = mview.isWithData();
        sqlBuf.append("\n").append(withData ? "WITH DATA" : "WITH NO DATA");
    }

    @Override
    protected void addObjectModifyActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actionList, @NotNull ObjectChangeCommand command, @NotNull Map<String, Object> options) throws DBException {
        final PostgreMaterializedView mView = (PostgreMaterializedView) command.getObject();
        if (!command.hasProperty(DBConstants.PROP_ID_DESCRIPTION) || command.getProperties().size() > 1) {
            super.addObjectDeleteActions(monitor, executionContext, actionList, new ObjectDeleteCommand(mView, "Drop view"), options);
            super.addObjectModifyActions(monitor, executionContext, actionList, command, options);
            if (!command.hasProperty(DBConstants.PROP_ID_DESCRIPTION) && !CommonUtils.isEmpty(mView.getDescription())) {
                // Dropping the view dropped its comment (a changed comment is written by addObjectExtraActions)
                addCommentAction(actionList, mView);
            }
        }
        if (command.hasProperty("tablespace")) {
            final String alterPrefix = "ALTER " + mView.getTableTypeName() + " " + command.getObject().getFullyQualifiedName(DBPEvaluationContext.DDL) + " ";
            actionList.add(new SQLDatabasePersistAction(alterPrefix + "SET TABLESPACE " + DBUtils.getQuotedIdentifier(mView.getTablespace(monitor))));
        }
    }


}

