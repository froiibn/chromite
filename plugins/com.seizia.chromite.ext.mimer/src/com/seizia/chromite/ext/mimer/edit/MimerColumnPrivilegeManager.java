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
import com.seizia.chromite.ext.mimer.model.MimerColumnPrivilege;
import com.seizia.chromite.ext.mimer.model.MimerTableColumn;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;

import java.util.Map;

/**
 * DROP (revoke) support for Mimer SQL column-restricted privileges in a table/view column's
 * "Privileges" folder (INSERT/UPDATE/REFERENCES scoped to just that column); the manager still
 * holds the {@code GRANT <type>("col") ON TABLE "s"."t" TO "ident" [WITH GRANT OPTION]} / {@code
 * REVOKE <type>("col") ON TABLE "s"."t" FROM "ident"}. No {@code [RESTRICT|CASCADE]}
 * clause, same convention as {@link MimerObjectPrivilegeManager}.
 * <p>
 * 설계: 이 관리자로 새 열 권한을 주지 않는다({@link #canCreateObject}가 거짓). 앱에서 주는 길은 Swing의 이름만 받는 New …뿐인데,
 * {@link MimerColumnPrivilege}는 {@code DBPNamedObject2}가 아니어서 그 길이 이름(받을 대상)을 넣지 못하고 늘 실패했다. 이름이 들어가더라도
 * 권한 종류(INSERT·UPDATE·REFERENCES)를 묻지 않아 늘 첫 종류({@code INSERT})가 된다.
 * 열 권한은 쿼리 창에서 {@code GRANT}로 준다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 새 열 권한 주기를 끔. 늘 실패하던 열 Privileges 폴더의 New …가 없어짐
 *   (결함 678, docs/chromite/model-fixes.md "Mimer의 이름만 받는 New …")
 *
 * @author Mimer Information Technology
 */
public class MimerColumnPrivilegeManager extends AbstractMimerPrivilegeManager<MimerColumnPrivilege, MimerTableColumn> {

    /**
     * Never: see the class Javadoc.
     */
    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return false;
    }

    @Nullable
    @Override
    public DBSObjectCache<MimerTableColumn, MimerColumnPrivilege> getObjectsCache(@NotNull MimerColumnPrivilege object) {
        return object.getColumn().getPrivilegeCache();
    }

    @NotNull
    @Override
    protected MimerColumnPrivilege createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        return new MimerColumnPrivilege((MimerTableColumn) container, getBaseObjectName(), MimerColumnPrivilege.PRIVILEGE_TYPES[0]);
    }
}
