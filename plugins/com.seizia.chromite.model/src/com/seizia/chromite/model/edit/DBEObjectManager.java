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
import com.seizia.chromite.model.DBPObject;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;

import java.util.List;

/**
 * DBEObjectManager
 *
 * 변경 이력:
 * - 2026-11-15 {@link #OPTION_DELETE_CONTENTS}, {@link #OPTION_DELETE_DATA_FILES}: 삭제 명령의 옵션(Altibase 테이블스페이스,
 *   docs/chromite/altibase.md "테이블스페이스 관리")
 * - 2026-12-28 Chromite: 저장의 첫 문장 전에 거절할 자리 {@link #checkBeforeSave}를 추가. DDL마다 커밋하는 서버에서는 문장 직전의 거절이 저장을 반만
 *   남긴다. 기본은 아무것도 하지 않음 (작업 1071, docs/chromite/mysql-narrowed-columns.md)
 */
public interface DBEObjectManager<OBJECT_TYPE extends DBPObject> {

    /**
     * New object container.
     * Usually it is a navigator node (DBNNode).
     */
    String OPTION_CONTAINER = "container";
    /**
     * Object type (class)
     */
    String OPTION_OBJECT_TYPE = "objectType";
    String OPTION_DELETE_CASCADE = "deleteCascade";
    String OPTION_CLOSE_EXISTING_CONNECTIONS = "closeExistingConnections";
    String OPTION_DELETE_CONTENTS = "deleteContents";
    String OPTION_DELETE_DATA_FILES = "deleteDataFiles";
    String OPTION_UI_SOURCE = "uiSource";
    String OPTION_ACTIVE_EDITOR = "activeEditor";

    void executePersistAction(
        @NotNull DBCSession session,
        @NotNull DBECommand<OBJECT_TYPE> command,
        @NotNull DBEPersistAction action
    ) throws DBException;

    /**
     * Called for each command of a save before the first statement of any of them, to refuse a change that the server would
     * make with a loss. The objects still have the names on the server that a pending rename changes. Not called for a preview
     * or a script.
     *
     * @param commands all commands of the save, in their order
     * @throws DBException nothing is saved
     */
    default void checkBeforeSave(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull DBECommand<OBJECT_TYPE> command,
        @NotNull List<DBECommand<?>> commands
    ) throws DBException {
    }

}