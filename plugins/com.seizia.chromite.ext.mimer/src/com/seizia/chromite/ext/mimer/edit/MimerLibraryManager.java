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
import com.seizia.chromite.ext.mimer.model.MimerDataSource;
import com.seizia.chromite.ext.mimer.model.MimerLibrary;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;

import java.util.List;
import java.util.Map;

/**
 * DROP support for Mimer SQL external libraries; {@link MimerLibrary#buildCreateDDL()} still
 * holds the CREATE DDL the manager would emit, but nothing creates libraries through it (see
 * below). No ALTER support - Mimer SQL has no {@code
 * ALTER LIBRARY}. {@code DROP LIBRARY} supports an optional {@code CASCADE} (default
 * {@code RESTRICT}, dropping a library with {@code CASCADE} in effect also
 * drops every routine implemented by it) via the same delete-confirmation "Cascade"
 * checkbox {@link MimerSchemaManager}/{@link MimerDomainManager} use ({@code
 * FEATURE_DELETE_CASCADE}).
 * <p>
 * 설계: 이 관리자로 새 라이브러리를 만들지 않는다({@link #canCreateObject}가 거짓). 앱에서 만드는 길은 Swing의 이름만 받는 New …뿐인데,
 * {@link MimerLibrary}는 {@code DBPNamedObject2}가 아니어서 그 길이 이름을 넣지 못하고 늘 실패했다. 이름이 들어가더라도 라이브러리는 파일이
 * 있어야 하는데 이름만 길은 그것을 묻지 않는다({@code FILE ''}). 라이브러리는 쿼리 창에서 {@code CREATE LIBRARY}로 만든다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 새 라이브러리 만들기를 끔. 늘 실패하던 New Library…가 없어짐
 *   (결함 678, docs/chromite/model-fixes.md "Mimer의 이름만 받는 New …")
 *
 * @author Mimer Information Technology
 */
public class MimerLibraryManager extends SQLObjectEditor<MimerLibrary, MimerDataSource> {

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource) {
        return FEATURE_SAVE_IMMEDIATELY | FEATURE_DELETE_CASCADE;
    }

    /**
     * Never: see the class Javadoc.
     */
    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return false;
    }

    @Override
    public boolean canEditObject(@NotNull MimerLibrary object) {
        return false;
    }

    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, MimerLibrary> getObjectsCache(@NotNull MimerLibrary object) {
        return object.getDataSource().getLibraryCache();
    }

    @NotNull
    @Override
    protected String getBaseObjectName() {
        return "NEW_LIBRARY";
    }

    @NotNull
    @Override
    protected MimerLibrary createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        return new MimerLibrary((MimerDataSource) container, getBaseObjectName());
    }

    @Override
    protected void addObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectCreateCommand command,
        @NotNull Map<String, Object> options
    ) {
        actions.add(new SQLDatabasePersistAction("Create library", command.getObject().buildCreateDDL()));
    }

    @Override
    protected void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) {
        MimerLibrary library = command.getObject();
        actions.add(MimerCascadeDropUtil.dropAction("Drop library",
            "DROP LIBRARY \"" + library.getName().replace("\"", "\"\"") + "\"",
            options, "library", library.getName(), executionContext));
    }
}
