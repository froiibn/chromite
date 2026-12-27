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
package com.seizia.chromite.ext.mysql.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.data.gis.handlers.GISGeometryValueHandler;
import com.seizia.chromite.ext.mysql.MySQLUtils;
import com.seizia.chromite.ext.mysql.model.MySQLDataSource;
import com.seizia.chromite.ext.mysql.model.MySQLTableColumn;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.gis.DBGeometry;
import com.seizia.chromite.model.struct.DBSTypedObject;

/**
 * MySQLGeometryValueHandler
 *
 * 설계: 서버가 주는 값은 좌표계와 상관없이 x(경도), y(위도) 순서라 그대로 읽고 묶어 쓴다. 글자는 다르다. MySQL 8은 WKT의
 * 좌표를 좌표계가 정한 순서로 읽고, 4326 같은 지리 좌표계는 대부분 위도가 먼저다. 그래서 SQL 글에는 순서를 함께 쓴다.
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: MySQL 8의 SQL 글에 좌표 순서를 씀. 전에는 위도와 경도가 바뀌어 저장되었음. NATIVE 글자 대신
 *   리터럴({@link #getValueLiteral})로 옮김: 서버의 종류와 버전을 알아야 함 (작업 995, docs/chromite/swing-result-generate-sql.md)
 */
public class MySQLGeometryValueHandler extends GISGeometryValueHandler {

    static final MySQLGeometryValueHandler INSTANCE = new MySQLGeometryValueHandler();

    public MySQLGeometryValueHandler() {
        setInvertCoordinates(true);
        setLeadingSRID(true);
    }

    @Nullable
    @Override
    public DBGeometry getValueFromObject(@NotNull DBCSession session, @NotNull DBSTypedObject type, @Nullable Object object, boolean copy, boolean validateValue) throws DBCException {
        final DBGeometry geometry = super.getValueFromObject(session, type, object, copy, validateValue);
        if (geometry.getSRID() == 0) {
            if (type instanceof DBDAttributeBinding binding) {
                type = binding.getEntityAttribute();
            }
            if (type instanceof MySQLTableColumn c && c.getSrid() != null) {
                geometry.setSRID(c.getSrid());
            }
        }
        return geometry;
    }

    @Nullable
    @Override
    public String getValueLiteral(@NotNull DBPDataSource dataSource, @NotNull DBSTypedObject type, @NotNull Object value) {
        if (value instanceof DBDContent) {
            return null;
        }
        int srid = 0;
        if (value instanceof DBGeometry geometry) {
            srid = geometry.getSRID();
        }
        if (srid == 0) {
            if (type instanceof DBDAttributeBinding binding) {
                type = binding.getEntityAttribute();
            }
            if (type instanceof MySQLTableColumn c && c.getSrid() != null) {
                srid = c.getSrid();
            }
        }
        String text = "ST_GeomFromText('" + value + "'";
        if (srid != 0) {
            text += ", " + srid;
            if (dataSource instanceof MySQLDataSource mySQL && MySQLUtils.isAxisOrderSupported(mySQL)) {
                text += ", 'axis-order=long-lat'";
            }
        }
        return text + ")";
    }
}
