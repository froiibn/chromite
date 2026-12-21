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
package com.seizia.chromite.ext.mimer.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mimer.model.MimerSchema;
import com.seizia.chromite.ext.mimer.model.MimerStatement;
import com.seizia.chromite.ext.mimer.model.MimerUtils;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.rm.RMConstants;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Map;

/**
 * CREATE/DROP support for Mimer SQL statements. Mimer SQL has no {@code ALTER STATEMENT} that
 * changes the text (only {@code ... REFRESH}, a recompile, not modeled here), so editing an
 * existing statement's body drops and recreates it - same pattern as {@link MimerModuleManager}.
 * {@code DROP STATEMENT} takes no {@code CASCADE} clause at all, unlike Domain/Schema/Trigger/
 * Module here, so no {@code FEATURE_DELETE_CASCADE}. {@link #addObjectCreateActions} executes {@link
 * MimerStatement#getObjectDefinitionText} verbatim.
 * <p>
 * 설계: {@link MimerModuleManager}와 같다. CREATE는 사용자가 쓴 {@code CREATE STATEMENT} 글 그대로이고, 새 문장의 글은 비어 있으므로 Swing에는
 * 이 관리자로 만드는 명령이 없다(이름만 받는 New … 길은 필수 속성인 글을 보고 이 종류를 뺀다, {@link MimerStatement#getObjectDefinitionText}).
 * 글이 비면 CREATE와 다시 만들기를 거절한다({@link #getDefinitionText}).
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 빈 글의 CREATE·다시 만들기를 거절함. 클래스 주석의 지운 SWT 구성기 대화상자와 소스 탭 설명을 지금 동작으로 고침
 *   (결함 674, docs/chromite/model-fixes.md "Mimer 모듈 만들기")
 *
 * @author Mimer Information Technology
 */
public class MimerStatementManager extends SQLObjectEditor<MimerStatement, MimerSchema> {

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource) {
        return FEATURE_EDITOR_ON_CREATE;
    }

    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return DBWorkbench.getPlatform().getWorkspace().hasRealmPermission(RMConstants.PERMISSION_METADATA_EDITOR);
    }

    @Override
    public boolean canEditObject(@NotNull MimerStatement object) {
        return true;
    }

    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, MimerStatement> getObjectsCache(@NotNull MimerStatement object) {
        return object.getSchema().getStatementCache();
    }

    @NotNull
    @Override
    protected String getBaseObjectName() {
        return "NEW_STATEMENT";
    }

    @NotNull
    @Override
    protected MimerStatement createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        return new MimerStatement((MimerSchema) container, getBaseObjectName());
    }

    @Override
    protected void addObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectCreateCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        actions.add(new SQLDatabasePersistAction("Create statement", getDefinitionText(monitor, command.getObject(), options)));
    }

    @Override
    protected void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) {
        actions.add(new SQLDatabasePersistAction("Drop statement", buildDropStatement(command.getObject())));
    }

    /**
     * See the class Javadoc - Mimer SQL has no text-changing {@code ALTER STATEMENT}, so editing an
     * existing statement's body means dropping and recreating it. Fires only when the body
     * actually changed.
     */
    @Override
    protected void addObjectModifyActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actionList,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        MimerStatement statement = command.getObject();
        if (command.hasProperty("objectDefinitionText")) {
            String definition = getDefinitionText(monitor, statement, options);
            actionList.add(new SQLDatabasePersistAction("Drop statement", buildDropStatement(statement)));
            actionList.add(new SQLDatabasePersistAction("Create statement", definition));
        }
        if (command.hasProperty("comment")) {
            String name = "\"" + statement.getSchema().getName().replace("\"", "\"\"")
                + "\".\"" + statement.getName().replace("\"", "\"\"") + "\"";
            MimerUtils.addCommentModifyAction(actionList, statement, "STATEMENT", name, "Comment statement", monitor);
        }
    }

    /**
     * The statement's {@code CREATE STATEMENT} text; an empty one (a new statement whose text was
     * never set) is refused rather than sent - see the class Javadoc.
     */
    @NotNull
    private static String getDefinitionText(
        @NotNull DBRProgressMonitor monitor,
        @NotNull MimerStatement statement,
        @NotNull Map<String, Object> options
    ) throws DBException {
        String definition = statement.getObjectDefinitionText(monitor, options);
        if (CommonUtils.isEmptyTrimmed(definition)) {
            throw new DBException("The CREATE STATEMENT text of the statement " + statement.getName() + " is empty");
        }
        return definition;
    }

    @NotNull
    private static String buildDropStatement(@NotNull MimerStatement statement) {
        return "DROP STATEMENT \"" + statement.getSchema().getName().replace("\"", "\"\"")
            + "\".\"" + statement.getName().replace("\"", "\"\"") + "\"";
    }
}
