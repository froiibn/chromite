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
import com.seizia.chromite.ext.generic.model.GenericTableBase;
import com.seizia.chromite.ext.mimer.model.MimerObjectPrivilege;
import com.seizia.chromite.ext.mimer.model.MimerTable;
import com.seizia.chromite.ext.mimer.model.MimerView;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;

import java.util.Map;

/**
 * DROP (revoke) support for Mimer SQL table/view privileges in a table's or view's "Privileges"
 * folder (SELECT/INSERT/UPDATE/DELETE/REFERENCES/ALL); the manager still holds the {@code GRANT <type> ON
 * TABLE "s"."t" TO "ident" [WITH GRANT OPTION]} / {@code REVOKE <type> ON TABLE "s"."t" FROM
 * "ident"} (no {@code [RESTRICT|CASCADE]} clause - fails loud rather than silently revoking
 * privileges the grantee held only through this grant, same convention as {@link
 * MimerGroupMemberManager}). Shared by both {@code MimerTable} and {@code MimerView} - Mimer SQL
 * addresses both with {@code ON TABLE}, see {@link MimerObjectPrivilege}.
 * <p>
 * 설계: 이 관리자로 새 표·뷰 권한을 주지 않는다({@link #canCreateObject}가 거짓). 앱에서 주는 길은 Swing의 이름만 받는 New …뿐인데,
 * {@link MimerObjectPrivilege}는 {@code DBPNamedObject2}가 아니어서 그 길이 이름(받을 대상)을 넣지 못하고 늘 실패했다. 이름이 들어가더라도
 * 권한 종류(SELECT·INSERT 등)를 묻지 않아 늘 첫 종류({@code SELECT})가 된다.
 * 표·뷰 권한은 쿼리 창에서 {@code GRANT}로 준다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 새 표·뷰 권한 주기를 끔. 늘 실패하던 표·뷰 Privileges 폴더의 New …가 없어짐
 *   (결함 678, docs/chromite/model-fixes.md "Mimer의 이름만 받는 New …")
 *
 * @author Mimer Information Technology
 */
public class MimerObjectPrivilegeManager extends AbstractMimerPrivilegeManager<MimerObjectPrivilege, GenericTableBase> {

    /**
     * Never: see the class Javadoc.
     */
    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return false;
    }

    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, MimerObjectPrivilege> getObjectsCache(@NotNull MimerObjectPrivilege object) {
        GenericTableBase table = object.getTable();
        if (table instanceof MimerTable mimerTable) {
            return mimerTable.getPrivilegeCache();
        }
        if (table instanceof MimerView mimerView) {
            return mimerView.getPrivilegeCache();
        }
        return null;
    }

    @NotNull
    @Override
    protected MimerObjectPrivilege createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        return new MimerObjectPrivilege((GenericTableBase) container, getBaseObjectName(), MimerObjectPrivilege.PRIVILEGE_TYPES[0]);
    }
}
