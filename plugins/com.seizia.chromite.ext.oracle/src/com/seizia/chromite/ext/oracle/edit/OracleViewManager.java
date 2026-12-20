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
package com.seizia.chromite.ext.oracle.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.oracle.model.*;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.edit.prop.DBECommandComposite;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLTableManager;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.parser.SQLScriptParser;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * OracleViewManager
 *
 * 설계(Chromite): 정의를 바꾸는 저장(Modify)은 정의 글을 문장으로 나눠 그대로 보낸다. 글은 {@code DBMS_METADATA}의
 * {@code CREATE OR REPLACE VIEW}와 그 뒤에 DDL이 쓰는 뷰의 트리거, 권한(형식 FULL), 뷰·열 주석(형식 COMPACT 밖)이다. Oracle의
 * {@code CREATE OR REPLACE VIEW}는 권한을 두지만 뷰의 {@code INSTEAD OF} 트리거와 뷰·열 주석을 지우므로, 그것을 다시 쓰는 것은 글이다.
 * 글이 주석을 쓰지 않으면(형식 COMPACT, {@code ALL_VIEWS}로 만든 글, 문장 하나) 저장할 때 모델의 주석을 글 뒤에 더하고, 글이 주석을 쓰면
 * 더하지 않는다(두 번 쓰지 않게). 주석 속성만 바뀌면 뷰를 바꾸지 않고 {@code COMMENT ON TABLE}만 쓴다. 주석 값은 따옴표를 겹쳐 쓴다.
 *
 * 변경 이력:
 * - 2026-12-20 글이 문장 여럿이면 주석이 들어 있다고 보던 것을 글에 {@code COMMENT ON} 문장이 있는지로 바꿈. 형식 COMPACT에서 트리거가 있는
 *   뷰의 Modify 글이 주석 없이 뷰를 바꿔 뷰·열 주석을 알리지 않고 잃었다. 뷰 주석 값의 따옴표를 겹쳐 씀: 따옴표가 든 주석의 문장이
 *   실패했다 (결함 604, docs/chromite/swing-source-editor.md "Oracle 뷰의 Modify와 주석")
 */
public class OracleViewManager extends SQLTableManager<OracleView, OracleSchema> {

    // A statement of the definition text that writes a comment (the DDL writes view and column comments after the view)
    private static final Pattern COMMENT_STATEMENT = Pattern.compile("\\s*COMMENT\\s+ON\\b", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$

    private static final Class<? extends DBSObject>[] CHILD_TYPES = CommonUtils.array(
        OracleTableConstraint.class,
        OracleTableForeignKey.class);

    @NotNull
    @Override
    public Class<? extends DBSObject>[] getChildTypes() {
        return CHILD_TYPES;
    }

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource) {
        return FEATURE_EDITOR_ON_CREATE;
    }

    @Override
    protected void validateObjectProperties(
        @NotNull DBRProgressMonitor monitor,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        if (CommonUtils.isEmpty(command.getObject().getName())) {
            throw new DBException("View name cannot be empty");
        }
//        if (CommonUtils.isEmpty(command.getObject().getViewText())) {
//            throw new DBException("View definition cannot be empty");
//        }
    }

    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, OracleView> getObjectsCache(OracleView object) {
        return (DBSObjectCache) object.getSchema().getTableCache();
    }

    @NotNull
    @Override
    protected String getBaseObjectName() {
        return SQLTableManager.BASE_VIEW_NAME;
    }

    @Override
    protected OracleView createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        OracleSchema schema = (OracleSchema) container;
        OracleView newView = createView(schema);
        setNewObjectName(monitor, schema, newView);
        newView.setViewText("CREATE OR REPLACE VIEW " + newView.getFullyQualifiedName(DBPEvaluationContext.DDL) + " AS\nSELECT 1 AS A FROM DUAL");
        return newView;
    }

    @NotNull
    protected OracleView createView(@NotNull OracleSchema schema) {
        return new OracleView(schema, "NEW_VIEW"); //$NON-NLS-1$
    }

    @Override
    protected void addStructObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull StructCreateCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        createOrReplaceViewQuery(monitor, actions, command, options);
    }

    @Override
    protected void addObjectModifyActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actionList,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        createOrReplaceViewQuery(monitor, actionList, command, options);
    }

    @Override
    protected void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) {
        actions.add(
            new SQLDatabasePersistAction("Drop view", "DROP VIEW " + command.getObject().getFullyQualifiedName(DBPEvaluationContext.DDL)) //$NON-NLS-2$
        );
    }

    private void createOrReplaceViewQuery(
        @NotNull DBRProgressMonitor monitor,
        @NotNull List<DBEPersistAction> actions,
        @NotNull DBECommandComposite<OracleView, PropertyHandler> command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        final OracleView view = command.getObject();
        boolean hasComment = command.hasProperty("comment");
        // The definition text writes the comments itself (the DDL formats other than COMPACT): the model's aren't added again
        boolean textHasComments = false;
        if (!hasComment || command.getProperties().size() > 1) {
            String viewText = view.getObjectDefinitionText(monitor, options).trim();
            List<SQLScriptElement> sqlScriptElements = SQLScriptParser.parseScript(view.getDataSource(), viewText);
            if (sqlScriptElements.size() > 1) {
                // The view and what its DDL writes after it: triggers, grants, comments (see the class comment)
                for (SQLScriptElement scriptElement : sqlScriptElements) {
                    actions.add(new SQLDatabasePersistAction("Create view part", scriptElement.getText()));
                    textHasComments |= COMMENT_STATEMENT.matcher(
                        SQLUtils.stripComments(view.getDataSource().getSQLDialect(), scriptElement.getText())).lookingAt();
                }
            } else {
                while (viewText.endsWith(";")) {
                    viewText = viewText.substring(0, viewText.length() - 1);
                }
                actions.add(new SQLDatabasePersistAction("Create view", viewText));
            }
        }
        
        if (hasComment || (CommonUtils.getOption(options, DBPScriptObject.OPTION_OBJECT_SAVE) && !textHasComments && CommonUtils.isNotEmpty(view.getComment()))) {
            actions.add(new SQLDatabasePersistAction(
                "Comment table",
                "COMMENT ON TABLE " + view.getFullyQualifiedName(DBPEvaluationContext.DDL) +
                    " IS " + SQLUtils.quoteString(view.getDataSource(), CommonUtils.notEmpty(view.getComment()))));
        }

        if (!(hasComment && command.getProperties().size() == 1) && !textHasComments && CommonUtils.getOption(options, DBPScriptObject.OPTION_OBJECT_SAVE)) { // Add column comments only in save case
            // Column comments for the newly created table
            for (OracleTableColumn column : CommonUtils.safeCollection(view.getAttributes(monitor))) {
                if (!CommonUtils.isEmpty(column.getComment(monitor))) {
                    OracleTableColumnManager.addColumnCommentAction(actions, column, view);
                }
            }
        }
    }

}

