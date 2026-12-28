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
package com.seizia.chromite.ext.mssql.model.data;

import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.gis.DBGeometry;
import com.seizia.chromite.model.impl.jdbc.data.JDBCContentChars;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCContentValueHandler;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

/**
 * Handler of geometry and geography.
 *
 * 설계: 값은 서버의 이진 형식 그대로 다룬다. 좌표계 번호(SRID)가 그 안에 있어 복제와 복사가 값을 바꾸지 않는다. 다른 DB의 기하는 WKT 글로 묶고, 서버는
 * 글에 없는 SRID를 정해진 값으로 채운다. 값의 SRID가 그와 다르면 말없이 다른 좌표계의 값이 되므로 거절한다. 이진 형식을 여기서 만들지 않는 까닭은
 * 그 안에 도형이 올바른지도 적혀 있고, 그것은 서버만 확인하기 때문이다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1056, docs/chromite/swing-data-transfer.md "SQL Server의 기하 열")
 * - 2026-12-28 {@link #checkSRID}: Agent도 같은 규칙을 씀 (작업 1108, docs/chromite/ai-agent.md "SQL Server의 기하 열")
 */
public class SQLServerSpatialValueHandler extends JDBCContentValueHandler {

    public static final SQLServerSpatialValueHandler INSTANCE = new SQLServerSpatialValueHandler();

    // The SRID the server gives to a text
    private static final int GEOGRAPHY_SRID = 4326;
    private static final int GEOMETRY_SRID = 0;
    private static final int MAX_ERROR_VALUE_LENGTH = 100;

    @Override
    public DBDContent getValueFromObject(
        @NotNull DBCSession session,
        @NotNull DBSTypedObject type,
        @Nullable Object object,
        boolean copy,
        boolean validateValue
    ) throws DBCException {
        if (object instanceof DBGeometry geometry && !geometry.isNull()) {
            checkSRID(geometry, type.getTypeName(), type instanceof DBSAttributeBase column
                ? "column '" + column.getName() + "' (" + type.getFullTypeName() + ")"
                : type.getFullTypeName());
        }
        return super.getValueFromObject(session, type, object, copy, validateValue);
    }

    /**
     * Refuses a value that goes to the server as WKT, which has no SRID, if the server would give it another one.
     *
     * @param typeName geometry or geography
     * @param target   what the message calls the place of the value
     */
    public static void checkSRID(@NotNull DBGeometry geometry, @NotNull String typeName, @NotNull String target) throws DBCException {
        int srid = SQLServerConstants.TYPE_GEOGRAPHY.equals(typeName) ? GEOGRAPHY_SRID : GEOMETRY_SRID;
        // 0 stands for a value that knows none
        if (geometry.getSRID() != 0 && geometry.getSRID() != srid) {
            throw new DBCException("Value [" + CommonUtils.truncateString(geometry.toString(), MAX_ERROR_VALUE_LENGTH) + "] of the SRID " +
                geometry.getSRID() + " can't be stored in " + target + ": it would get the SRID " + srid);
        }
    }

    @Nullable
    @Override
    public String getValueLiteral(@NotNull DBPDataSource dataSource, @NotNull DBSTypedObject type, @NotNull Object value) {
        // The data kind is binary, so a text would be written without quotes
        return value instanceof JDBCContentChars text
            ? dataSource.getSQLDialect().getQuotedString(CommonUtils.notEmpty(text.getDisplayString(DBDDisplayFormat.EDIT)))
            : null;
    }
}
