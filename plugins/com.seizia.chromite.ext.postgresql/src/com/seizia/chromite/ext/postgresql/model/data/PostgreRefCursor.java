/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.ext.postgresql.model.data;

import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.data.DBDValue;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

/**
 * Cursor references (named)
 *
 * 설계: 커서의 이름만 가진 값이다. 커서는 사용자의 트랜잭션에 있고, 함수가 연 커서는 사용자가 {@code FETCH}로 읽는다. 앱이 읽거나 옮기거나 닫으면
 * 사용자의 {@code FETCH}가 실패하거나 다른 행을 준다: 뒤로 갈 수 없는 커서는 위치를 되돌릴 수 없고, 저장점까지 롤백해도 커서의 위치는 돌아오지
 * 않는다. 그래서 행을 여는 커서 값({@code DBDCursor})이 아니고, 행을 읽는 문장({@link #getFetchStatement})만 알려 준다
 * (docs/chromite/swing-value-editors.md "PostgreSQL 커서").
 *
 * 변경 이력:
 * - 2026-12-26 행을 열지 않고 커서를 닫지 않음. 결과 표가 행을 읽고 닫아 사용자의 다음 {@code FETCH}가 실패하고
 *   트랜잭션이 중단되었다. 이름이 NULL이면 NULL 값이다 (작업 763)
 */
public class PostgreRefCursor implements DBDValue {

    @Nullable
    private final String cursorName;

    public PostgreRefCursor(@Nullable String cursorName) {
        this.cursorName = cursorName;
    }

    @Nullable
    @Override
    public Object getRawValue() {
        return cursorName;
    }

    @Override
    public boolean isNull() {
        return cursorName == null;
    }

    @Override
    public boolean isModified() {
        return false;
    }

    @Override
    public void release() {
        // Holds a name only; the cursor is the user's
    }

    /**
     * The statement that reads the cursor's rows, for the user to run (not for a NULL value).
     */
    @NotNull
    public String getFetchStatement() {
        return "FETCH ALL IN \"" + cursorName.replace("\"", "\"\"") + "\";"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    }

    @Override
    public String toString() {
        return cursorName == null ? DBConstants.NULL_VALUE_LABEL : cursorName;
    }

}
