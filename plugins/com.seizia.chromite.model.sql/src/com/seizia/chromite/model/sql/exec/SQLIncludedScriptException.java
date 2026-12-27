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

import com.seizia.chromite.model.exec.DBCException;
import org.jkiss.code.NotNull;

/**
 * A script stopped at an error in a file it included with {@code @include}.
 *
 * 설계: 오류의 글은 서버나 거절의 글 그대로 원인({@link #getCause})에 두고 자리만 따로 준다. 자리를 글에 붙이는 곳은 실패 글을 만드는 쪽
 * ({@code SQLScriptExecuteHandler.describeFailure})이다: 글은 가장 안쪽 원인에서 만들어지므로 바깥 예외의 글에 넣은 자리는 보이지 않는다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 928, docs/chromite/swing-query-commands.md "@include")
 */
public class SQLIncludedScriptException extends DBCException {

    @NotNull
    private final String place;

    SQLIncludedScriptException(@NotNull String message, @NotNull Throwable cause, @NotNull String place) {
        super(message, cause);
        this.place = place;
    }

    /**
     * The included file and the line in it, as text for the user.
     */
    @NotNull
    public String getPlace() {
        return place;
    }
}
