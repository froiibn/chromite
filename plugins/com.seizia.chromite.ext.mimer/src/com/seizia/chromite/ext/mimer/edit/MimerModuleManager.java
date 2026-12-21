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
import com.seizia.chromite.ext.mimer.model.MimerModule;
import com.seizia.chromite.ext.mimer.model.MimerSchema;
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
 * CREATE/DROP support for Mimer SQL modules. Mimer SQL has no {@code ALTER MODULE}, so editing an
 * existing module's body drops and recreates it (the drop half never carries {@code CASCADE},
 * unlike a plain delete via the stock delete-confirmation checkbox). {@link
 * #addObjectCreateActions} executes {@link MimerModule#getObjectDefinitionText} verbatim.
 * <p>
 * 설계: 모듈의 CREATE는 사용자가 쓴 {@code CREATE MODULE} 글 그대로다. 관리자가 지어낸 틀(자리 표시 루틴)을 실행하지 않는다. 새 모듈의 글은
 * 비어 있으므로 Swing에는 이 관리자로 모듈을 만드는 명령이 없다(이름만 받는 New … 길은 필수 속성인 글을 보고 이 종류를 뺀다,
 * {@link MimerModule#getObjectDefinitionText}). 모듈은 쿼리 창에서 {@code CREATE MODULE}로 만든다. 글이 비면 CREATE와 다시 만들기를 거절한다
 * ({@link #getDefinitionText}): 빈 문장을 보내지 않고, 다시 만들기에서는 DROP만 실행되어 모듈을 잃지 않게 한다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 빈 글의 CREATE·다시 만들기를 거절함. 클래스 주석의 지운 SWT 구성기 대화상자와 소스 탭 설명을 지금 동작으로 고침
 *   (결함 674, docs/chromite/model-fixes.md "Mimer 모듈 만들기")
 *
 * @author Mimer Information Technology
 */
public class MimerModuleManager extends SQLObjectEditor<MimerModule, MimerSchema> {

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource) {
        return FEATURE_EDITOR_ON_CREATE | FEATURE_DELETE_CASCADE;
    }

    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return DBWorkbench.getPlatform().getWorkspace().hasRealmPermission(RMConstants.PERMISSION_METADATA_EDITOR);
    }

    @Override
    public boolean canEditObject(@NotNull MimerModule object) {
        return true;
    }

    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, MimerModule> getObjectsCache(@NotNull MimerModule object) {
        return object.getSchema().getModuleCache();
    }

    @NotNull
    @Override
    protected String getBaseObjectName() {
        return "NEW_MODULE";
    }

    @NotNull
    @Override
    protected MimerModule createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        return new MimerModule((MimerSchema) container, getBaseObjectName());
    }

    @Override
    protected void addObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectCreateCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        actions.add(new SQLDatabasePersistAction("Create module", getDefinitionText(monitor, command.getObject(), options)));
    }

    @Override
    protected void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) {
        MimerModule module = command.getObject();
        actions.add(MimerCascadeDropUtil.dropAction("Drop module",
            buildDropStatement(module), options, "module", module.getName(), executionContext));
    }

    /**
     * See the class Javadoc - Mimer SQL has no {@code ALTER MODULE}, so editing an existing module's
     * body means dropping and recreating it. Fires only when the body actually changed.
     */
    @Override
    protected void addObjectModifyActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actionList,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        MimerModule module = command.getObject();
        if (command.hasProperty("objectDefinitionText")) {
            String definition = getDefinitionText(monitor, module, options);
            actionList.add(new SQLDatabasePersistAction("Drop module", buildDropStatement(module)));
            actionList.add(new SQLDatabasePersistAction("Create module", definition));
        }
        if (command.hasProperty("comment")) {
            String name = "\"" + module.getSchema().getName().replace("\"", "\"\"")
                + "\".\"" + module.getName().replace("\"", "\"\"") + "\"";
            MimerUtils.addCommentModifyAction(actionList, module, "MODULE", name, "Comment module", monitor);
        }
    }

    /**
     * The module's {@code CREATE MODULE} text; an empty one (a new module whose text was never set)
     * is refused rather than sent - see the class Javadoc.
     */
    @NotNull
    private static String getDefinitionText(
        @NotNull DBRProgressMonitor monitor,
        @NotNull MimerModule module,
        @NotNull Map<String, Object> options
    ) throws DBException {
        String definition = module.getObjectDefinitionText(monitor, options);
        if (CommonUtils.isEmptyTrimmed(definition)) {
            throw new DBException("The CREATE MODULE text of the module " + module.getName() + " is empty");
        }
        return definition;
    }

    @NotNull
    private static String buildDropStatement(@NotNull MimerModule module) {
        // The optional CASCADE is appended by MimerCascadeDropUtil when the delete-confirmation
        // "Cascade" box is ticked; the drop-recreate edit path never cascades.
        return "DROP MODULE \"" + module.getSchema().getName().replace("\"", "\"\"")
            + "\".\"" + module.getName().replace("\"", "\"\"") + "\"";
    }
}
