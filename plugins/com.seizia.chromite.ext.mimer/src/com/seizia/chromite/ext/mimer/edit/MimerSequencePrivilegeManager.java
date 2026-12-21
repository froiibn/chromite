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
import com.seizia.chromite.ext.mimer.model.MimerSequence;
import com.seizia.chromite.ext.mimer.model.MimerSequencePrivilege;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;

import java.util.Map;

/**
 * DROP (revoke) support for Mimer SQL sequence {@code USAGE} privileges in a sequence's
 * "Privileges" folder; the manager still holds the {@code GRANT USAGE ON SEQUENCE "s"."n" TO "ident" [WITH
 * GRANT OPTION]} / {@code REVOKE USAGE ON SEQUENCE "s"."n" FROM "ident"}. No {@code
 * [RESTRICT|CASCADE]} clause, same convention as {@link MimerObjectPrivilegeManager}/{@link
 * MimerRoutinePrivilegeManager}.
 * <p>
 * 설계: 이 관리자로 새 시퀀스 권한을 주지 않는다({@link #canCreateObject}가 거짓). 앱에서 주는 길은 Swing의 이름만 받는 New …뿐인데,
 * 그 이름(받을 대상)을 넣을 {@link MimerSequencePrivilege}가 {@code DBPNamedObject2}가 아니어서 늘 실패했다. 시퀀스 권한은 쿼리 창에서
 * {@code GRANT}로 준다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 새 시퀀스 권한 주기를 끔. 늘 실패하던 시퀀스 Privileges 폴더의 New …가 없어짐
 *   (결함 678, docs/chromite/model-fixes.md "Mimer의 이름만 받는 New …")
 *
 * @author Mimer Information Technology
 */
public class MimerSequencePrivilegeManager extends AbstractMimerPrivilegeManager<MimerSequencePrivilege, MimerSequence> {

    /**
     * Never: see the class Javadoc.
     */
    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return false;
    }

    @Nullable
    @Override
    public DBSObjectCache<MimerSequence, MimerSequencePrivilege> getObjectsCache(@NotNull MimerSequencePrivilege object) {
        return object.getSequence().getPrivilegeCache();
    }

    @NotNull
    @Override
    protected MimerSequencePrivilege createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        return new MimerSequencePrivilege((MimerSequence) container, getBaseObjectName());
    }
}
