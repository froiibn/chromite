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
package com.seizia.chromite.ext.h2.data;

import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCStringValueHandler;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;

/**
 * JSON of H2 as its text.
 *
 * 설계: 드라이버의 getObject는 JSON을 UTF-8 바이트로 준다. 보낼 때는 반대다. H2는 글로 받은 값을 JSON 문자열 하나로 저장하고
 * ({@code {"a":1}}이 {@code "{\"a\":1}"}이 된다), 바이트로 받은 값을 JSON으로 읽는다.
 * SQL에도 따옴표만 쓰면 JSON 문자열이 된다. 배열의 요소도 이 처리기가 읽고 쓴다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 909, docs/chromite/swing-data-transfer.md "H2의 JSON과 ROW")
 */
public class H2JSONValueHandler extends JDBCStringValueHandler {

    public static final H2JSONValueHandler INSTANCE = new H2JSONValueHandler();

    @Nullable
    @Override
    protected Object fetchColumnValue(
        @NotNull DBCSession session,
        @NotNull JDBCResultSet resultSet,
        @NotNull DBSTypedObject type,
        int index
    ) throws SQLException {
        return resultSet.getString(index);
    }

    @Override
    public void bindParameter(
        @NotNull JDBCSession session,
        @NotNull JDBCPreparedStatement statement,
        @NotNull DBSTypedObject paramType,
        int paramIndex,
        @Nullable Object value
    ) throws SQLException {
        if (value == null) {
            super.bindParameter(session, statement, paramType, paramIndex, null);
        } else {
            statement.setBytes(paramIndex, toBytes(value));
        }
    }

    @Nullable
    @Override
    public String getValueLiteral(@NotNull DBPDataSource dataSource, @NotNull DBSTypedObject type, @NotNull Object value) {
        return value instanceof String text ? "JSON " + dataSource.getSQLDialect().getQuotedString(text) : null;
    }

    @NotNull
    static byte[] toBytes(@NotNull Object value) {
        return value.toString().getBytes(StandardCharsets.UTF_8);
    }
}
