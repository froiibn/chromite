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
import com.seizia.chromite.ext.mimer.model.MimerProcedure;
import com.seizia.chromite.ext.mimer.model.MimerRoutinePrivilege;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;

import java.util.Map;

/**
 * DROP (revoke) support for Mimer SQL procedure/function EXECUTE privileges in a routine's
 * "Privileges" folder; the manager still holds the {@code GRANT EXECUTE ON PROCEDURE|FUNCTION
 * "s"."r" TO "ident" [WITH GRANT OPTION]} / {@code REVOKE EXECUTE ON PROCEDURE|FUNCTION "s"."r"
 * FROM "ident"} - see {@link MimerRoutinePrivilege} for the keyword choice. No {@code
 * [RESTRICT|CASCADE]} clause, same convention as {@link MimerObjectPrivilegeManager}.
 * <p>
 * 설계: 이 관리자로 새 루틴 권한을 주지 않는다({@link #canCreateObject}가 거짓). 앱에서 주는 길은 Swing의 이름만 받는 New …뿐인데,
 * 그 이름(받을 대상)을 넣을 {@link MimerRoutinePrivilege}가 {@code DBPNamedObject2}가 아니어서 늘 실패했다. 루틴 권한은 쿼리 창에서
 * {@code GRANT}로 준다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 새 루틴 권한 주기를 끔. 늘 실패하던 프로시저·함수 Privileges 폴더의 New …가 없어짐
 *   (결함 678, docs/chromite/model-fixes.md "Mimer의 이름만 받는 New …")
 *
 * @author Mimer Information Technology
 */
public class MimerRoutinePrivilegeManager extends AbstractMimerPrivilegeManager<MimerRoutinePrivilege, MimerProcedure> {

    /**
     * Never: see the class Javadoc.
     */
    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return false;
    }

    @Nullable
    @Override
    public DBSObjectCache<MimerProcedure, MimerRoutinePrivilege> getObjectsCache(@NotNull MimerRoutinePrivilege object) {
        return object.getProcedure().getPrivilegeCache();
    }

    @NotNull
    @Override
    protected MimerRoutinePrivilege createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        return new MimerRoutinePrivilege((MimerProcedure) container, getBaseObjectName());
    }
}
