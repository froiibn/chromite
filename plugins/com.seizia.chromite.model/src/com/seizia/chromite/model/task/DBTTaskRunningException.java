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
package com.seizia.chromite.model.task;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;

/**
 * A run of a task was refused because the same task runs already.
 *
 * 설계: 작업 관리자가 실행을 등록할 때 던진다({@link DBTTaskManager#isTaskRunning}을 먼저 보아도 그 사이에 다른 실행이 시작될 수 있다).
 * 예약 실행은 이것을 실패가 아니라 건너뜀으로 적으므로 다른 오류와 구별되는 형식이 필요하다.
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성(결함 725, docs/chromite/task-scheduling.md "실행 중일 때만, 놓친 실행, 겹침, 서머타임")
 */
public class DBTTaskRunningException extends DBException {

    public DBTTaskRunningException(@NotNull DBTTask task) {
        super("Task '" + task.getName() + "' is running already");
    }
}
