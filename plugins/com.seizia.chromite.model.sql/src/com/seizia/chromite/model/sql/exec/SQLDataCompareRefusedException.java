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
 * Two tables can't be compared ({@link SQLDataCompare}). The message is the reason in the user's language, in one line and
 * without values.
 *
 * 설계: 오류와 구별한다. 거절은 앱이 테이블과 읽은 순서를 보고 정한 것이고, 화면은 이유를 한 줄로 보여 준다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (docs/chromite/data-compare.md)
 */
public final class SQLDataCompareRefusedException extends DBException {

    SQLDataCompareRefusedException(@NotNull String message) {
        super(message);
    }
}
