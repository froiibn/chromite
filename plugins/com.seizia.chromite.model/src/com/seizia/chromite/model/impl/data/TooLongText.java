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
package com.seizia.chromite.model.impl.data;

import org.jkiss.code.NotNull;

/**
 * A text that is longer than its source column declares and than the target column takes.
 *
 * 설계: SQLite는 선언한 길이를 지키지 않으므로 VARCHAR(5) 열에 더 긴 글자가 있을 수 있고, 대상 서버가 늘 거절하지는 않는다(뒤쪽 공백, strict 모드가 아닌
 * MySQL과 MariaDB는 말없이 자른다). 행을 읽을 때 오류를 내면 데이터 옮기기가 통째로 끝나므로, 이것으로 바꿔 두고 넣을 때 거절해 행을 건너뛸지 물을 수
 * 있게 한다({@link ExecuteBatchImpl}, {@link DateTimeCustomValueHandler.RefusedText}와 같은 방법).
 *
 * 변경 이력:
 * - 2026-12-28 만듦 (작업 1060, docs/chromite/sqlite-text-length.md)
 */
public record TooLongText(@NotNull String text) {
    @NotNull
    @Override
    public String toString() {
        return text;
    }
}
