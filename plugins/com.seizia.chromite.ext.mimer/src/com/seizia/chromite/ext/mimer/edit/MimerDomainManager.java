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
import com.seizia.chromite.ext.mimer.model.MimerDomain;
import com.seizia.chromite.ext.mimer.model.MimerSchema;
import com.seizia.chromite.ext.mimer.model.MimerUtils;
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
 * DROP support for Mimer SQL domains; {@link MimerDomain#buildCreateDDL()} still holds the CREATE
 * DDL the manager would emit, but nothing creates domains through it (see below). No
 * ALTER support beyond Comment: Mimer SQL has no {@code ALTER DOMAIN} statement at all (changing a
 * domain's type/default/check means dropping and recreating it, with the cascading side effects
 * that implies for every column that uses it - no safe place to hang an edit action for those).
 * {@code COMMENT ON DOMAIN} is independent of that and safe to support ({@link
 * #addObjectModifyActions}), so it's the domain's only actually-editable property. {@code DROP
 * DOMAIN} supports an optional {@code CASCADE} (default {@code RESTRICT}, fails loud on a domain
 * still in use) via the same stock delete-confirmation "Cascade" checkbox {@link
 * MimerSchemaManager} uses ({@code FEATURE_DELETE_CASCADE}), not a custom dialog.
 * <p>
 * 설계: 이 관리자로 새 도메인을 만들지 않는다({@link #canCreateObject}가 거짓). 앱에서 만드는 길은 Swing의 이름만 받는 New …뿐인데,
 * {@link MimerDomain}은 {@code DBPNamedObject2}가 아니어서 그 길이 이름을 넣지 못하고 늘 실패했다. 이름이 들어가더라도 도메인은 데이터 형식이
 * 있어야 하는데 이름만 길은 그것을 묻지 않는다(빈 형식의 {@code CREATE DOMAIN … AS}). 도메인은 쿼리 창에서 {@code CREATE DOMAIN}으로 만든다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 새 도메인 만들기를 끔. 늘 실패하던 New Domain…이 없어짐
 *   (결함 678, docs/chromite/model-fixes.md "Mimer의 이름만 받는 New …")
 *
 * @author Mimer Information Technology
 */
public class MimerDomainManager extends SQLObjectEditor<MimerDomain, MimerSchema> {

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
    public boolean canEditObject(@NotNull MimerDomain object) {
        return true;
    }

    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, MimerDomain> getObjectsCache(@NotNull MimerDomain object) {
        return object.getSchema().getDomainCache();
    }

    @NotNull
    @Override
    protected String getBaseObjectName() {
        return "NEW_DOMAIN";
    }

    @NotNull
    @Override
    protected MimerDomain createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        return new MimerDomain((MimerSchema) container, getBaseObjectName());
    }

    @Override
    protected void addObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectCreateCommand command,
        @NotNull Map<String, Object> options
    ) {
        actions.add(new SQLDatabasePersistAction("Create domain", command.getObject().buildCreateDDL()));
    }

    @Override
    protected void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) {
        MimerDomain domain = command.getObject();
        actions.add(MimerCascadeDropUtil.dropAction("Drop domain",
            "DROP DOMAIN \"" + domain.getSchema().getName().replace("\"", "\"\"")
                + "\".\"" + domain.getName().replace("\"", "\"\"") + "\"",
            options, "domain", domain.getName(), executionContext));
    }

    @Override
    protected void addObjectModifyActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actionList,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        if (!command.hasProperty("comment")) {
            return;
        }
        MimerDomain domain = command.getObject();
        String name = "\"" + domain.getSchema().getName().replace("\"", "\"\"")
            + "\".\"" + domain.getName().replace("\"", "\"\"") + "\"";
        MimerUtils.addCommentModifyAction(actionList, domain, "DOMAIN", name, "Comment domain", monitor);
    }
}
