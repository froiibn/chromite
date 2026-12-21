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
import com.seizia.chromite.ext.mimer.model.MimerGroup;
import com.seizia.chromite.ext.mimer.model.MimerIdentGroupMembership;
import com.seizia.chromite.ext.mimer.model.MimerProgram;
import com.seizia.chromite.ext.mimer.model.MimerUser;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;

import java.util.Map;

/**
 * DROP support for the reverse-direction "Group Memberships" folder under {@link
 * MimerUser}/{@link MimerGroup}/{@link MimerProgram} - the same {@code REVOKE MEMBER} DDL as
 * {@link MimerGroupMemberManager}, just issued with the ident implicit (whichever folder this
 * is); both manage the identical grant. The manager still holds the {@code GRANT MEMBER} it would
 * emit, but nothing creates memberships through it (see below).
 * <p>
 * 설계: 이 관리자로 새 그룹 소속을 만들지 않는다({@link #canCreateObject}가 거짓). 앱에서 만드는 길은 Swing의 이름만 받는 New …뿐인데,
 * 그 이름(그룹)을 넣을 {@link MimerIdentGroupMembership}이 {@code DBPNamedObject2}가 아니어서 늘 실패했다. 그룹에 구성원을 넣는 것은
 * 그룹의 Members 폴더(New …, {@link MimerGroupMemberManager})나 쿼리 창의 {@code GRANT MEMBER}로 한다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 새 그룹 소속 만들기를 끔. 늘 실패하던 사용자·그룹·프로그램 Group Memberships 폴더의 New …가 없어짐. 클래스 주석의 지운 SWT 만들기 대화상자 설명을 지움
 *   (결함 678, docs/chromite/model-fixes.md "Mimer의 이름만 받는 New …")
 *
 * @author Mimer Information Technology
 */
public class MimerIdentGroupMembershipManager extends AbstractMimerPrivilegeManager<MimerIdentGroupMembership, DBSObject> {

    /**
     * Never: see the class Javadoc.
     */
    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return false;
    }

    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, MimerIdentGroupMembership> getObjectsCache(@NotNull MimerIdentGroupMembership object) {
        DBSObject ident = object.getIdent();
        if (ident instanceof MimerUser user) {
            return user.getGroupMembershipCache();
        } else if (ident instanceof MimerGroup group) {
            return group.getGroupMembershipCache();
        } else if (ident instanceof MimerProgram program) {
            return program.getGroupMembershipCache();
        }
        return null;
    }

    @NotNull
    @Override
    protected String getBaseObjectName() {
        return "NEW_GROUP";
    }

    @NotNull
    @Override
    protected MimerIdentGroupMembership createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        return new MimerIdentGroupMembership((DBSObject) container, getBaseObjectName());
    }

    @NotNull
    @Override
    protected String getGrantActionLabel() {
        return "Grant membership";
    }

    @NotNull
    @Override
    protected String getRevokeActionLabel() {
        return "Revoke membership";
    }
}
