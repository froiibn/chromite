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

import com.seizia.chromite.model.exec.DBCException;
import org.jkiss.code.NotNull;

/**
 * A value of a row to insert that its target column must not take, with the error that says why.
 *
 * 설계: 대상 서버가 늘 거절하지는 않는 값이 있다(길이가 넘는 글자를 말없이 자르거나, 이진 값의 글을 글자로 저장한다). 행을 읽을 때 오류를 내면 데이터 옮기기가
 * 통째로 끝나므로, 이것으로 바꿔 두고 넣을 때 거절해 행을 건너뛸지 물을 수 있게 한다({@link ExecuteBatchImpl},
 * {@link DateTimeCustomValueHandler.RefusedText}와 같은 방법).
 *
 * 변경 이력:
 * - 2026-12-28 만듦. 긴 글자만 나타내던 TooLongText를 대신함 (작업 1007, docs/chromite/swing-data-transfer.md "가져온 이진 값",
 *   작업 1060, docs/chromite/sqlite-text-length.md)
 */
public record RefusedValue(@NotNull String text, @NotNull DBCException error) {
    @NotNull
    @Override
    public String toString() {
        return text;
    }
}
