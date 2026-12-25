/*
 * Chromite - Database Workbench
 * Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.model.sql.exec;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;

/**
 * No undo script can be made ({@link SQLUndoScript}). The message is the reason in the user's language, in one line and
 * without values.
 *
 * 설계: 오류와 구별한다. 거절은 앱이 문장, 테이블, 값을 보고 정한 것이고 이유를 그대로 보여 준다.
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (docs/chromite/undo-script.md)
 */
public final class SQLUndoRefusedException extends DBException {

    SQLUndoRefusedException(@NotNull String reason) {
        super(reason);
    }
}
