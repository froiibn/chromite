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
package com.seizia.chromite.data.gis.handlers;

import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.gis.DBGeometry;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.locationtech.jts.geom.Geometry;

/**
 * A value handler of geometry columns whose server doesn't store every geometry.
 *
 * 설계: 다른 DB의 기하를 옮길 새 열은 글자가 아니라 기하 형식이다. 글자 열은 모든 값을 받으므로, 기하 형식이 받지
 * 못하는 값은 행과 열, 피할 방법을 말하며 거절해야 한다. 서버의 오류는 행도 열도 말하지 않고, 어느 값인지는 대상의 처리기만 안다. 있는 테이블에는 쓰지 않는다:
 * 거기서는 전처럼 처리기나 서버가 거절한다.
 *
 * 변경 이력:
 * - 2027-01-02 최초 작성 (작업 1355, docs/chromite/swing-data-transfer.md "다른 DB의 기하를 옮길 새 열")
 */
public interface GISGeometryLimits {

    /**
     * What a geometry has that the column can't store, for a message.
     *
     * @return null if the column stores all of it
     */
    @Nullable
    String getRefusedPart(@NotNull Geometry geometry, int srid);

    /**
     * Whether the server reads a text that the app can't read as a geometry, such as one with a curve.
     */
    default boolean isReadByServer(@NotNull String text) {
        return false;
    }

    /**
     * Whether a geometry can stand in the text of a statement, not only in a parameter.
     */
    default boolean isWrittenInStatement() {
        return true;
    }

    /**
     * Whether the values of a column are geometries that the app reads, whatever its server calls the type. Not for SQL Server and
     * Oracle, whose handlers keep the form of the server.
     */
    static boolean isGeometryColumn(@NotNull DBSTypedObject column) {
        DBPDataSource dataSource = column instanceof DBSObject object ? object.getDataSource() : null;
        if (dataSource == null) {
            return false;
        }
        Class<?> valueType = DBUtils.findValueHandler(dataSource, column).getValueObjectType(column);
        return DBGeometry.class.isAssignableFrom(valueType) || Geometry.class.isAssignableFrom(valueType);
    }

    /**
     * @param handler the handler of the target column
     * @param value   a value of a column for which {@link #isGeometryColumn} is true
     * @param written whether the value is written into the text of the statement
     * @return null if the column stores the value, or if its handler knows no limits
     */
    @Nullable
    static String findRefusedPart(@NotNull DBDValueHandler handler, @Nullable Object value, boolean written) {
        if (!(handler instanceof GISGeometryLimits limits) || DBUtils.isNullValue(value)) {
            return null;
        }
        if (written && !limits.isWrittenInStatement()) {
            return "only as a parameter, not written into the statement";
        }
        if (value instanceof Geometry geometry) {
            return limits.getRefusedPart(geometry, geometry.getSRID());
        }
        if (value instanceof DBGeometry geometry && geometry.getGeometry() != null) {
            return limits.getRefusedPart(geometry.getGeometry(), geometry.getSRID());
        }
        if (value instanceof DBGeometry || value instanceof String) {
            // Of SQLite, which holds any text in such a column, or a curve of PostGIS
            String text = value.toString();
            if (text.isBlank() || limits.isReadByServer(text)) {
                return null;
            }
            try {
                DBGeometry parsed = WKGUtils.parseWKT(text);
                return parsed.getGeometry() == null ? null : limits.getRefusedPart(parsed.getGeometry(), parsed.getSRID());
            } catch (DBCException e) {
                return "not readable as a geometry";
            }
        }
        return "not readable as a geometry";
    }
}
