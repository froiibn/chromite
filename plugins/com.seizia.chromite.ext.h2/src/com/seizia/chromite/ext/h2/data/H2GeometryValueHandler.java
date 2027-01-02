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

import com.seizia.chromite.ext.h2.model.H2SQLDialect;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.gis.DBGeometry;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCAbstractValueHandler;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.io.WKTWriter;

import java.sql.SQLException;

/**
 * GEOMETRY of H2.
 *
 * 설계: 값은 드라이버가 준 기하 객체 그대로 둔다. 보낼 때는 H2가 저장하는 형식(SRID, Z, M이 든 WKB)의 바이트로 보낸다.
 * 받은 글은 서버가 읽게 한다: H2는 기하가 아닌 글을 거절하고 {@code SRID=4326;} 앞말도 안다. 앱의 WKT 읽기는 읽지 못한 SRID를 0으로 본다.
 * 보이는 글에는 SRID, Z, M이 있다. 파일로 내보낸 값과 고친 칸을 다시 읽으면 같은 값이 된다. 배열의 요소도 이 글이다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1315, docs/chromite/swing-data-transfer.md "H2의 기하 열")
 * - 2026-12-29 SRID, Z, M을 칸을 고칠 때만이 아니라 모든 글에 씀. 배열 요소의 처리기({@code H2ElementValueHandler})를 합침 (작업 1315)
 * - 2027-01-02 값의 형식을 기하라고 답함: 결과 표의 공간 보기가 이것으로 기하 열을 안다 (작업 1323,
 *   docs/chromite/swing-result-charts-spatial.md "기하 값 읽기")
 * - 2027-01-02 Agent의 읽는 도구도 같은 글을 씀({@link #getText}) (작업 1420, docs/chromite/ai-agent.md "H2의 JSON과 ROW")
 */
public class H2GeometryValueHandler extends JDBCAbstractValueHandler {

    public static final H2GeometryValueHandler INSTANCE = new H2GeometryValueHandler();

    private static final PrecisionModel ALL_DIGITS = new PrecisionModel(1e300);

    @NotNull
    @Override
    public Class<?> getValueObjectType(@NotNull DBSTypedObject attribute) {
        return Geometry.class;
    }

    @Nullable
    @Override
    protected Object fetchColumnValue(
        @NotNull DBCSession session,
        @NotNull JDBCResultSet resultSet,
        @NotNull DBSTypedObject type,
        int index
    ) throws SQLException {
        return resultSet.getObject(index);
    }

    @Nullable
    @Override
    public Object getValueFromObject(
        @NotNull DBCSession session,
        @NotNull DBSTypedObject type,
        @Nullable Object object,
        boolean copy,
        boolean validateValue
    ) {
        // An empty text is NULL, as in a number column
        return object instanceof String text && text.isBlank() ? null : object;
    }

    @Override
    protected void bindParameter(
        @NotNull JDBCSession session,
        @NotNull JDBCPreparedStatement statement,
        @NotNull DBSTypedObject paramType,
        int paramIndex,
        @Nullable Object value
    ) throws DBCException, SQLException {
        if (DBUtils.isNullValue(value)) {
            statement.setNull(paramIndex, paramType.getTypeID());
            return;
        }
        Object geometry = value instanceof DBGeometry dbGeometry ? dbGeometry.getRawValue() : value;
        switch (geometry) {
            case Geometry jtsGeometry -> statement.setBytes(paramIndex, H2SQLDialect.getExtendedWKB(jtsGeometry));
            case byte[] bytes -> statement.setBytes(paramIndex, bytes);
            case String text when value == geometry -> statement.setString(paramIndex, text);
            case null, default -> {
                if (!(value instanceof DBGeometry dbGeometry)) {
                    throw DBValueFormatting.getNotBoundError(value, paramType);
                }
                // A geometry of another database that is no JTS one
                statement.setString(paramIndex, getSRIDPrefix(dbGeometry.getSRID()) + dbGeometry.getString());
            }
        }
    }

    @NotNull
    @Override
    public String getValueDisplayString(@NotNull DBSTypedObject column, @Nullable Object value, @NotNull DBDDisplayFormat format) {
        return value instanceof Geometry geometry ? getText(geometry) : super.getValueDisplayString(column, value, format);
    }

    /**
     * The text as H2 writes it, with the SRID, Z and M.
     */
    @NotNull
    public static String getText(@NotNull Geometry geometry) {
        WKTWriter writer = new WKTWriter(4);
        writer.setOutputOrdinates(H2SQLDialect.getOrdinates(geometry));
        // Every digit of a coordinate: the default rounds to 16
        writer.setPrecisionModel(ALL_DIGITS);
        return getSRIDPrefix(geometry.getSRID()) + writer.write(geometry);
    }

    @NotNull
    private static String getSRIDPrefix(int srid) {
        return srid == 0 ? "" : "SRID=" + srid + ";";
    }
}
