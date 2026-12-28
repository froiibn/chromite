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

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.data.DBDBitStringValueHandler;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCAbstractValueHandler;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.sql.Types;

/**
 * PostgreBitStringValueHandler
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: NULL을 빈 글로 바꾸지 않음. 대량 로드가 varbit의 NULL을 빈 비트열로 저장하고 bit(n)과 배열은 거절되었다
 *   (작업 1063, docs/chromite/swing-data-transfer.md "PostgreSQL 값의 글")
 * - 2026-12-28 Chromite: 읽거나 복사한 빈 비트열을 {@link #EMPTY}로 가려 그대로 저장함. 친 빈 글처럼 NULL이 되었다
 *   (작업 1095, docs/chromite/swing-data-transfer.md "varbit의 빈 비트열")
 * - 2026-12-28 Chromite: 비트열의 처리기라고 말함({@link DBDBitStringValueHandler}) (작업 1105, 같은 문서 "비트 형식이 바탕인 도메인")
 */
public class PostgreBitStringValueHandler extends JDBCAbstractValueHandler implements DBDBitStringValueHandler {

    public static final PostgreBitStringValueHandler INSTANCE = new PostgreBitStringValueHandler();

    /**
     * The value of no bits, told from an empty text that was typed, which means NULL. Compared by identity: it stays a text for
     * all other code.
     */
    @SuppressWarnings("StringOperationCanBeSimplified")
    private static final String EMPTY = new String("");

    @Override
    protected String fetchColumnValue(@NotNull DBCSession session, @NotNull JDBCResultSet resultSet, @NotNull DBSTypedObject type, int index) throws SQLException {
        return markEmpty(resultSet.getString(index));
    }

    @Override
    protected void bindParameter(@NotNull JDBCSession session, @NotNull JDBCPreparedStatement statement, @NotNull DBSTypedObject paramType, int paramIndex, Object value) throws DBCException, SQLException {
        String strValue = CommonUtils.toString(value);
        if (strValue.isEmpty() && value != EMPTY) {
            statement.setNull(paramIndex, Types.OTHER);
        } else {
            statement.setObject(paramIndex, strValue, Types.OTHER);
        }
    }

    @NotNull
    @Override
    public Class<?> getValueObjectType(@NotNull DBSTypedObject attribute) {
        return String.class;
    }

    @Nullable
    @Override
    public String getValueFromObject(@NotNull DBCSession session, @NotNull DBSTypedObject type, @Nullable Object object, boolean copy, boolean validateValue) throws DBCException
    {
        String text = object == null ? null : object.toString();
        // Typed texts are validated, and a copy within the grid keeps what the cell has
        return copy || validateValue ? text : markEmpty(text);
    }

    @Nullable
    private static String markEmpty(@Nullable String text) {
        return text != null && text.isEmpty() ? EMPTY : text;
    }
}
