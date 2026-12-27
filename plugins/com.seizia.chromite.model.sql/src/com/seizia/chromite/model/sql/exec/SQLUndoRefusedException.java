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
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

/**
 * No undo script can be made ({@link SQLUndoScript}). The message is the reason in the user's language, in one line and
 * without values.
 *
 * 설계: 오류와 구별한다. 거절은 앱이 문장, 테이블, 값을 보고 정한 것이고 이유를 그대로 보여 준다.
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (docs/chromite/undo-script.md)
 * - 2026-12-27 테이블을 읽을 때의 이유를 글과 따로 알림({@link Reason}): 데이터 비교가 같은 테이블 읽기를 쓰고 제 글로 말한다
 *   (작업 833, docs/chromite/data-compare.md)
 */
public final class SQLUndoRefusedException extends DBException {

    /**
     * Why {@link SQLUndoTable#read} does not take a table, for callers that say it in other words.
     */
    enum Reason {
        DATABASE,
        TABLE,
        SESSION,
        TRIGGER,
        ROW_SECURITY,
        OTHER
    }

    private final Reason reason;
    @Nullable
    private final String detail;

    SQLUndoRefusedException(@NotNull String message) {
        this(Reason.OTHER, message, null);
    }

    /**
     * @param detail the session setting for {@link Reason#SESSION}
     */
    SQLUndoRefusedException(@NotNull Reason reason, @NotNull String message, @Nullable String detail) {
        super(message);
        this.reason = reason;
        this.detail = detail;
    }

    @NotNull
    Reason getReason() {
        return reason;
    }

    @Nullable
    String getDetail() {
        return detail;
    }
}
