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
package com.seizia.chromite.ext.postgresql.model.jdbc;

import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCColumnMetaData;
import com.seizia.chromite.model.meta.Property;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;

/**
 * A column of a query result.
 *
 * 설계: 서버는 결과 열이 어느 테이블의 몇 번째 열인지 함께 보낸다(별칭, 하위 쿼리, CTE를 지나도 같다). {@link #getName}은 별칭이므로 그 열의 이름을
 * 따로 둔다. 결과를 만들 때 읽는다: 드라이버는 이름을 서버에 물어 테이블 이름과 함께 한 번에 받고, 나중에는 연결이 다른 일을 하고 있을 수 있다.
 *
 * 드라이버는 시퀀스에서 값을 얻는 열의 형식을 serial로 준다. 그것은 형식이 아니라 테이블의 열을 선언하는 말이라, 결과 열은 정수 형식으로 둔다. 드라이버의
 * 메타데이터는 그대로다: Agent의 copyTable은 테이블을 통째로 읽고 그 이름으로 새 열을 만든다.
 *
 * 변경 이력:
 * - 2027-01-02 {@link #getTypeName}: serial을 정수 형식으로 읽음 (작업 1424, docs/chromite/swing-data-transfer.md "serial 열의 쿼리 결과")
 * - 2027-01-02 최초 작성 (작업 1027, docs/chromite/swing-grid-editing.md "PostgreSQL이 알려 주는 열")
 */
class PostgreColumnMetaData extends JDBCColumnMetaData {
    private static final Log log = Log.getLog(PostgreColumnMetaData.class);

    private final String baseColumnName;

    PostgreColumnMetaData(
        @NotNull PostgreResultSetMetaDataImpl resultSetMeta,
        int ordinalPosition,
        boolean baseColumns
    ) throws SQLException {
        super(resultSetMeta, ordinalPosition);
        String name = null;
        try {
            name = baseColumns ? resultSetMeta.getBaseColumnName(ordinalPosition + 1) : null;
        } catch (SQLException e) {
            log.debug("Can't get base column name: " + e.getMessage());
        }
        this.baseColumnName = CommonUtils.nullIfEmpty(name);
    }

    @Nullable
    @Override
    public String getBaseColumnName() {
        return baseColumnName;
    }

    @NotNull
    @Property(viewable = true, category = PROP_CATEGORY_COLUMN, order = 4)
    @Override
    public String getTypeName() {
        String typeName = super.getTypeName();
        return PostgreConstants.SERIAL_TYPES.getOrDefault(typeName, typeName);
    }
}
