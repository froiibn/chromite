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

package com.seizia.chromite.model.edit.prop;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPObject;
import com.seizia.chromite.model.DBPPersistedObject;
import com.seizia.chromite.model.edit.DBECommand;
import com.seizia.chromite.model.impl.edit.DBECommandAbstract;

import java.util.Map;

/**
 * Delete object command
 *
 * 설계: 같은 저장에서 만든 개체를 지우면 두 명령이 서로를 없앤다. 서버에 있는 개체를 고치거나 이름을 바꾼 뒤 지우면 앞의 명령만 없어지고 삭제가 남는다.
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 서버에 있는 개체의 삭제는 앞의 명령을 받아들임({@link #merge}). 앞의 명령과 함께 없어져, 열을 고치고 지운 저장이 아무 문장 없이
 *   성공했다고 했다 (작업 1103, docs/chromite/swing-table-designer.md "고친 열을 지우기")
 */
public abstract class DBECommandDeleteObject<OBJECT_TYPE extends DBPObject> extends DBECommandAbstract<OBJECT_TYPE> {

    //public static final String PROP_COMPOSITE_COMMAND = ".composite";

    public DBECommandDeleteObject(OBJECT_TYPE object, String title)
    {
        super(object, title);
    }

    /**
     * Null, which cancels both commands, for an object that is not saved yet. The delete of a saved object takes the place of
     * the previous command ({@code AbstractCommandContext}).
     */
    @Nullable
    @Override
    public DBECommand<?> merge(@Nullable DBECommand<?> prevCommand, @NotNull Map<Object, Object> userParams)
    {
        if (prevCommand != null && prevCommand.getObject() == getObject()) {
            return getObject() instanceof DBPPersistedObject object && object.isPersisted() ? this : null;
        }
        return this;
    }

}