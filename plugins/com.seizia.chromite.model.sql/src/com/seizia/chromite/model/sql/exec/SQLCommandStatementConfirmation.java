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

import com.seizia.chromite.model.DBPContextProvider;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLQuery;
import org.jkiss.code.NotNull;

/**
 * The session of a script run whose front end can ask about the one UPDATE or DELETE that a script command made, showing the
 * rows it hits and offering an undo script ({@code @ai}).
 *
 * 설계: 명령은 model.ai에 있고 실행의 상태(저장한 스크립트, 메시지)는 쿼리 창에 있다. 명령이 아는 것은 스크립트 문맥이 받은 세션 제공자뿐이므로 그
 * 제공자가 이 인터페이스로 묻는 일도 맡는다. 쿼리 창이 아닌 실행의 제공자는 이것이 아니며, 그때는 전처럼 SQL만 보이고 묻는다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 767, docs/chromite/undo-script.md "@ai")
 */
public interface SQLCommandStatementConfirmation extends DBPContextProvider {

    /**
     * Asks in the job thread of the run, right before the engine takes the statement.
     *
     * @param query the statement as it will be sent
     * @return whether to run it
     */
    boolean confirmUpdateOrDelete(
        @NotNull DBRProgressMonitor monitor,
        @NotNull String title,
        @NotNull String message,
        @NotNull SQLQuery query
    );
}
