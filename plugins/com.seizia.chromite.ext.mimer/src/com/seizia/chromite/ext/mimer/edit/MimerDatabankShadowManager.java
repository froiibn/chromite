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
import com.seizia.chromite.ext.mimer.model.MimerDatabank;
import com.seizia.chromite.ext.mimer.model.MimerDatabankShadow;
import com.seizia.chromite.ext.mimer.model.MimerUtils;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;

import java.util.List;
import java.util.Map;

/**
 * DROP support for Mimer SQL databank shadows ({@code DROP SHADOW ...}; the manager still holds
 * the {@code CREATE SHADOW ... FOR ... IN '...'} it would emit, but nothing creates shadows through
 * it, see below), plus modify support for the two grid-editable properties:
 * the online/offline transition ({@code SET SHADOW ...}, see
 * {@link MimerDatabankShadow#buildSetOnlineDDL}) via the "Change state" dropdown, and the file
 * name ({@code ALTER SHADOW ... INTO '...'}, see {@link MimerDatabankShadow#buildAlterFileNameDDL}).
 * The third {@code ALTER SHADOW} form, {@code ADD ... PAGES}, is a navigator action instead
 * ({@code MimerShadowAddPagesHandler}), and {@code TO MASTER} another.
 * <p>
 * See "CREATE SHADOW", "DROP" (Shadow), "SET SHADOW", and "ALTER SHADOW" in the
 * <a href="https://docs.mimer.com/MimerSqlManual/latest">Mimer SQL Manual</a>.
 * <p>
 * 설계: 이 관리자로 새 섀도를 만들지 않는다({@link #canCreateObject}가 거짓). 앱에서 만드는 길은 Swing의 이름만 받는 New …뿐인데,
 * {@link MimerDatabankShadow}는 {@code DBPNamedObject2}가 아니어서 그 길이 이름을 넣지 못하고 늘 실패했다. 이름이 들어가더라도 섀도는 새 파일
 * 이름({@code IN '…'}, 설명서상 필수)이 있어야 하는데 이름만 길은 그것을 묻지 않는다. 섀도는 쿼리 창에서 {@code CREATE SHADOW}로 만든다.
 * 그래서 {@code SQLDB}(섀도를 둘 수 없는 임시 데이터뱅크)를 따로 거절하던 검사도 지웠다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 새 섀도 만들기를 끔. 늘 실패하던 데이터뱅크 Shadows 폴더의 New …가 없어짐
 *   (결함 678, docs/chromite/model-fixes.md "Mimer의 이름만 받는 New …")
 *
 * @author Mimer Information Technology
 */
public class MimerDatabankShadowManager extends SQLObjectEditor<MimerDatabankShadow, MimerDatabank> {

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource) {
        return FEATURE_SAVE_IMMEDIATELY;
    }

    /**
     * Never: see the class Javadoc.
     */
    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return false;
    }

    @Override
    public boolean canEditObject(@NotNull MimerDatabankShadow object) {
        // Only the "Change state" dropdown - nothing else on a persisted shadow is editable.
        return true;
    }

    @Nullable
    @Override
    public DBSObjectCache<MimerDatabank, MimerDatabankShadow> getObjectsCache(@NotNull MimerDatabankShadow object) {
        return object.getDatabank().getShadowCache();
    }

    @NotNull
    @Override
    protected String getBaseObjectName() {
        return "NEW_SHADOW";
    }

    @NotNull
    @Override
    protected MimerDatabankShadow createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        return new MimerDatabankShadow((MimerDatabank) container, getBaseObjectName());
    }

    @Override
    protected void addObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectCreateCommand command,
        @NotNull Map<String, Object> options
    ) {
        actions.add(new SQLDatabasePersistAction("Create shadow", command.getObject().buildCreateDDL()));
    }

    @Override
    protected void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) {
        actions.add(new SQLDatabasePersistAction("Drop shadow", command.getObject().buildDropDDL()));
    }

    @Override
    protected void addObjectModifyActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actionList,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) {
        if (command.hasProperty("fileName")) {
            MimerDatabankShadow shadow = command.getObject();
            String ddl = shadow.buildAlterFileNameDDL();
            if (ddl != null) {
                actionList.add(MimerFileRenameUtil.confirmedRenameAction(
                    "Set shadow file", ddl, null, shadow.getFileName(), null));
            }
        }
        if (command.hasProperty("onlineTransition")) {
            MimerDatabankShadow shadow = command.getObject();
            String onlineDDL = shadow.buildSetOnlineDDL();
            if (onlineDDL != null) {
                boolean goesOnline = MimerUtils.stateGoesOnline(shadow.getOnlineTransition());
                // See MimerDatabankManager - flip the checkbox, reset the dropdown, reload the editor.
                actionList.add(new SQLDatabasePersistAction("Set shadow online state", onlineDDL) {
                    @Override
                    public void afterExecute(@NotNull DBCSession session, @Nullable Throwable error) {
                        if (error == null) {
                            shadow.setOnline(goesOnline);
                            shadow.setOnlineTransition(MimerUtils.ONLINE_NOCHANGE);
                            MimerUtils.refreshObjectEditor(shadow);
                        }
                    }
                });
            }
        }
    }
}
