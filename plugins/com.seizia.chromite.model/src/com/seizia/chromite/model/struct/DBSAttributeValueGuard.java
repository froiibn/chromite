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
package com.seizia.chromite.model.struct;

import org.jkiss.code.Nullable;
import com.seizia.chromite.model.exec.DBCException;

/**
 * A column whose server may store another value than the one it is given, without an error.
 *
 * 설계: 대부분의 서버는 열에 들어가지 않는 값을 거절하므로 앱은 값을 그대로 보내고 서버에 맡긴다. 거절하지 않는 서버의 열만 이것을 구현한다.
 * 값 처리기에 두지 않은 것은 처리기가 필터의 조건 값도 보내기 때문이다: {@code v < 5000000000}은 INT 열에도 맞는 조건이다.
 *
 * 변경 이력:
 * - 2026-12-27 만듦 (작업 937, docs/chromite/swing-data-transfer.md "정수 열에 들어가지 않는 수")
 */
public interface DBSAttributeValueGuard {

    /**
     * @throws DBCException when the server would store another value
     */
    void checkWrittenValue(@Nullable Object value) throws DBCException;
}
