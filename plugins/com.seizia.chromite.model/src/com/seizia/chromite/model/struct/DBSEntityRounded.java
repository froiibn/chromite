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

import com.seizia.chromite.model.exec.DBCSession;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;

import java.util.Set;

/**
 * A table whose server may give out values of some columns with fewer digits than it stores, so that several stored values look the
 * same in a result set.
 *
 * 설계: 내준 값으로는 저장된 행을 가리킬 수 없다. 테이블은 그런 열과 저장된 값을 읽는 글만 알려 주고, 행을 찾는 일은 한 곳
 * ({@link com.seizia.chromite.model.data.resultset.StoredRowKey})에서 한다. 어느 열인지는 읽어 둔 열의 형식이 아니라 서버에 묻는다: 테이블을 읽은 뒤
 * 다른 연결이 열의 형식을 바꾸면 읽어 둔 형식으로는 다른 행을 고친다.
 *
 * 변경 이력:
 * - 2026-12-28 만듦 (작업 931, docs/chromite/swing-grid-editing.md "FLOAT 키로 찾는 행")
 * - 2026-12-28 열의 성질({@code DBSAttributeRounded})에서 테이블에 묻는 것으로 바꿈 (작업 966, 같은 문서 같은 절)
 */
public interface DBSEntityRounded {

    /**
     * Asks the server for the names of these columns. Letter case of a name does not matter in the returned set.
     *
     * @throws DBException the server gave no answer: any column may be such a one
     */
    @NotNull
    Set<String> readRoundedColumns(@NotNull DBCSession session) throws DBException;

    /**
     * The condition, without the column, that every stored value meets which the server may give out as this one. Others may
     * meet it too.
     */
    @NotNull
    String getRoundedCondition(double value);

    /**
     * An expression with the stored value in all its digits.
     */
    @NotNull
    String getStoredValueExpression(@NotNull String columnName);
}
