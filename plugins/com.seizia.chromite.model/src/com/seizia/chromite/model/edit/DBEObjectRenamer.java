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

package com.seizia.chromite.model.edit;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.struct.DBSObject;

import java.util.Map;

/**
 * Object describer.
 * Provide object's rename functions
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: {@link #OPTION_RENAME_LAST} (작업 1101, docs/chromite/swing-table-designer.md "테이블의 새 이름은 저장까지 디자이너에만")
 * - 2026-12-28 Chromite: {@link #OPTION_RENAMED_OBJECTS} (작업 1127, 같은 문서)
 */
public interface DBEObjectRenamer<OBJECT_TYPE extends DBSObject> extends DBEObjectManager<OBJECT_TYPE> {

    String PROP_OLD_NAME = "oldName";
    String PROP_NEW_NAME = "newName";
    /**
     * Boolean: the model gets the new name only when the save has renamed the object, and the rename is the last change of the
     * save. For an object that the rest of the application reads by its name while the rename is pending.
     */
    String OPTION_RENAME_LAST = "renameLast";
    /**
     * Option of {@link DBECommand#validateCommand}: a map whose keys are the objects the same save renames last. They give up
     * the names they still have in the model.
     */
    String OPTION_RENAMED_OBJECTS = "renamedObjects";

    /**
     * Describes object
     *
     *
     * @param commandContext command context. Implementation should add new command to it.
     * @param object object
     * @param newName new name. Not null only if UI somehow determine possible new name
     * @throws DBException on any error
     */
    void renameObject(
        @NotNull DBECommandContext commandContext,
        @NotNull OBJECT_TYPE object,
        @NotNull Map<String, Object> options,
        @NotNull String newName
    ) throws DBException;

    default boolean canRenameObject(@NotNull OBJECT_TYPE object) {
        return true;
    }

}