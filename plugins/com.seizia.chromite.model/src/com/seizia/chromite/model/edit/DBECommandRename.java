/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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

import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;

import java.util.Collection;
import java.util.Map;

/**
 * Object change command
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 모델이 저장까지 서버의 이름을 지키는 이름 바꾸기({@link #isRunLast})와 새 이름({@link #getNameOnServer})
 *   (작업 1101, docs/chromite/swing-table-designer.md "테이블의 새 이름은 저장까지 디자이너에만")
 * - 2026-12-28 Chromite: 이름을 맞바꾸는 저장이 임시 이름을 거치게 할 수 있음({@link #getRenameActions}, {@link #getSiblingNames},
 *   {@link #setNameInModel}) (작업 1127·1080, 같은 문서)
 */
public interface DBECommandRename {

    /**
     * Whether the object keeps its old name in the model until the save has renamed it, and the rename runs after all other
     * changes of the save ({@link DBEObjectRenamer#OPTION_RENAME_LAST}).
     */
    boolean isRunLast();

    /**
     * The name the object has on the server after the rename: without the quotes the user may have typed.
     */
    @NotNull
    String getNameOnServer();

    /**
     * The new name as it was given.
     */
    @NotNull
    String getNewName();

    /**
     * The statements that rename the object from one name to another, maybe not from its present name or not to its new one.
     */
    @NotNull
    DBEPersistAction[] getRenameActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull Map<String, Object> options,
        @NotNull String fromName,
        @NotNull String toName
    ) throws DBException;

    /**
     * The names of the objects the model has read beside this one, its own included.
     */
    @NotNull
    Collection<String> getSiblingNames();

    /**
     * Gives the object in the model the name that a statement of {@link #getRenameActions} gave it on the server.
     */
    void setNameInModel(@NotNull String name);
}
