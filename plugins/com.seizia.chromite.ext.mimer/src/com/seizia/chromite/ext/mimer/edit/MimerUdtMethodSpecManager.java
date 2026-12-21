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
import com.seizia.chromite.ext.mimer.model.MimerUdtMethodSpec;
import com.seizia.chromite.ext.mimer.model.MimerUserDefinedType;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEObjectManager;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.navigator.DBNDatabaseFolder;
import com.seizia.chromite.model.navigator.meta.DBXTreeItem;
import com.seizia.chromite.model.navigator.meta.DBXTreeNode;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Map;

/**
 * CREATE/edit/DROP for the first, signature-only phase of a Mimer SQL user-defined type method -
 * see {@link MimerUdtMethodSpec}'s Javadoc for the full two-phase picture. The "Constructor/
 * Instance/Static Methods" tree folders (mixed with real, defined {@code MimerUdtMethod} rows -
 * see {@link MimerUserDefinedType#getConstructorMethodsAndSpecs}/etc.) all bind to this class;
 * {@link #detectMethodKind} would pre-seed a new specification's kind from the folder it is
 * created in, same "one class, folder detection" pattern as {@link
 * MimerProcedureManager#detectProcedureType}. Creating one takes two separate DDL statements
 * ("Add Method Specification" then "Create Method").
 * <p>
 * 설계: 이 관리자로 새 메서드 명세를 만들지 않는다({@link #canCreateObject}가 거짓). 앱에서 만드는 길은 Swing의 이름만 받는 New …뿐인데,
 * {@link MimerUdtMethodSpec}은 {@code DBPNamedObject2}가 아니어서 그 길이 이름을 넣지 못하고 늘 실패했다. 이름이 들어가더라도 명세는 매개변수와
 * 반환 형식, 본문이 있어야 하는데 이름만 길은 그것을 묻지 않고, 본문은 자리 표시({@code -- TODO})로 실행된다. 사용자가 쓰지 않은 메서드를 서버에
 * 만들지 않도록 메서드는 쿼리 창에서 {@code ALTER TYPE … ADD METHOD}와 {@code CREATE METHOD}로 만든다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 새 메서드 명세 만들기를 끔. 늘 실패하던 Constructor·Instance·Static Methods 폴더의 New …가 없어짐. 클래스 주석의 지운
 *   SWT 만들기 대화상자와 소스 탭 설명을 지움(결함 678, docs/chromite/model-fixes.md "Mimer의 이름만 받는 New …")
 *
 * @author Mimer Information Technology
 */
public class MimerUdtMethodSpecManager extends SQLObjectEditor<MimerUdtMethodSpec, MimerUserDefinedType> {

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource) {
        return FEATURE_EDITOR_ON_CREATE | FEATURE_DELETE_CASCADE;
    }

    /**
     * Never: see the class Javadoc.
     */
    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return false;
    }

    @Override
    public boolean canEditObject(@NotNull MimerUdtMethodSpec object) {
        return true;
    }

    @Nullable
    @Override
    public DBSObjectCache<MimerUserDefinedType, MimerUdtMethodSpec> getObjectsCache(@NotNull MimerUdtMethodSpec object) {
        return object.getType().getMethodSpecCache();
    }

    @NotNull
    @Override
    protected String getBaseObjectName() {
        return "NEW_METHOD";
    }

    @NotNull
    @Override
    protected MimerUdtMethodSpec createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        MimerUserDefinedType type = (MimerUserDefinedType) container;
        String kind = detectMethodKind(options);
        String name = "CONSTRUCTOR METHOD".equals(kind) ? type.getName() : getBaseObjectName();
        return new MimerUdtMethodSpec(type, kind, name);
    }

    /**
     * Reads the actually-clicked {@code DBNDatabaseFolder} from {@link
     * DBEObjectManager#OPTION_CONTAINER} and its {@code <items property="...">} binding so
     * "Create New" pre-selects the right kind even though all three folders share one Java class
     * - see {@link MimerProcedureManager#detectProcedureType} for the identical trick. Falls back
     * to {@code INSTANCE METHOD} if the folder can't be identified.
     */
    @NotNull
    private static String detectMethodKind(@NotNull Map<String, Object> options) {
        if (options.get(DBEObjectManager.OPTION_CONTAINER) instanceof DBNDatabaseFolder folder) {
            for (DBXTreeNode child : folder.getMeta().getChildren(folder)) {
                if (child instanceof DBXTreeItem item) {
                    switch (CommonUtils.notEmpty(item.getPropertyName())) {
                        case "constructorMethodsAndSpecs":
                            return "CONSTRUCTOR METHOD";
                        case "staticMethodsAndSpecs":
                            return "STATIC METHOD";
                        default:
                            // Not a recognized folder property - keep looking at the other children.
                            break;
                    }
                }
            }
        }
        return "INSTANCE METHOD";
    }

    /**
     * Emits both DDL statements together, not just the {@code ADD METHOD} spec. {@code
     * FEATURE_EDITOR_ON_CREATE} keeps the object as one still-uncommitted {@code
     * ObjectCreateCommand} for the entire time the auto-opened Source tab is being edited - the
     * Source tab's own Save doesn't trigger a separate persist of an already-existing object
     * (which would route through {@link #addObjectModifyActions} instead), it just mutates
     * {@link MimerUdtMethodSpec#setObjectDefinitionText} on the same still-pending object, and
     * the one eventual Save/Execute the user sees runs only this method. By the time it runs, the
     * Source tab has already mutated {@code command.getObject()}'s source field, so {@link
     * MimerUdtMethodSpec#buildCreateBodyDDL} reflects the real, edited body rather than the
     * placeholder.
     */
    @Override
    protected void addObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectCreateCommand command,
        @NotNull Map<String, Object> options
    ) {
        MimerUdtMethodSpec spec = command.getObject();
        actions.add(new SQLDatabasePersistAction("Add method specification", spec.buildAddSpecificationDDL()));
        actions.add(new SQLDatabasePersistAction("Create method", spec.buildCreateBodyDDL()));
    }

    @Override
    protected void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) {
        boolean cascade = MimerCascadeDropUtil.isCascade(options);
        actions.add(MimerCascadeDropUtil.confirmedDrop("Drop method specification",
            command.getObject().buildDropDDL(cascade), cascade, "method specification", command.getObject().getName(), executionContext));
    }

    /**
     * Supplies the body for an already-declared specification - {@code CREATE SPECIFIC METHOD
     * "s"."specificName" BEGIN ... END}, fired via the Source tab's Save (see {@link
     * MimerUdtMethodSpec#getObjectDefinitionText}). Once this runs, the spec has a matching
     * {@code ROUTINES} row and "graduates" to a real {@link com.seizia.chromite.ext.mimer.model.MimerUdtMethod}
     * on next refresh - this manager has no further use for the object after that.
     */
    @Override
    protected void addObjectModifyActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actionList,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) {
        if (command.hasProperty("objectDefinitionText")) {
            actionList.add(new SQLDatabasePersistAction("Create method", command.getObject().buildCreateBodyDDL()));
        }
    }
}
