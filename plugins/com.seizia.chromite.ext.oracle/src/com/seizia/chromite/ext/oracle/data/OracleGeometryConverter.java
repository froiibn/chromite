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
package com.seizia.chromite.ext.oracle.data;

import com.seizia.chromite.data.gis.handlers.WKGUtils;
import com.seizia.chromite.ext.oracle.model.OracleConstants;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.gis.DBGeometry;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;
import org.locationtech.jts.algorithm.Orientation;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.MultiLineString;
import org.locationtech.jts.geom.MultiPoint;
import org.locationtech.jts.geom.MultiPolygon;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.Polygon;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.sql.Struct;
import java.util.ArrayList;
import java.util.List;

/**
 * Makes SDO_GEOMETRY of the geometries of other databases and of WKT.
 * <p>
 * 설계: 객체를 앱이 만들어 매개 변수 하나로 보낸다. 서버의 {@code SDO_GEOMETRY(글, SRID)}를 쓰려면 문장을 바꿔야 하고 SRID에 NULL을 주지 못한다(PLS-307).
 * 도형을 바꾸지 못하면 묶을 때 거절한다. 그래야 데이터 전송이 그 행만 건너뛸 수 있다.
 * <p>
 * 변경 이력:
 * - 2026-12-30 처음 만듦 (작업 1263, docs/chromite/swing-data-transfer.md "Oracle의 SDO_GEOMETRY 열")
 * - 2027-01-02 도형과 요소의 번호를 {@link OracleGeometryReader}와 함께 씀 (작업 1384)
 * - 2027-01-02 담지 못하는 값을 묶기 전에도 앎({@link #getRefusedPart}). {@code NUMBER}를 넘는 좌표를 드라이버의 오류 대신 좌표를 말하며 거절함
 *   (작업 1355, 같은 문서 "다른 DB의 기하를 옮길 새 열")
 */
final class OracleGeometryConverter {

    private static final String TYPE_POINT = "MDSYS.SDO_POINT_TYPE"; //$NON-NLS-1$
    private static final String TYPE_ELEMENTS = "MDSYS.SDO_ELEM_INFO_ARRAY"; //$NON-NLS-1$
    private static final String TYPE_ORDINATES = "MDSYS.SDO_ORDINATE_ARRAY"; //$NON-NLS-1$

    // The last two digits of SDO_GTYPE
    static final int SHAPE_POINT = 1;
    private static final int SHAPE_LINE = 2;
    private static final int SHAPE_POLYGON = 3;
    private static final int SHAPE_COLLECTION = 4;
    private static final int SHAPE_MULTIPOINT = 5;
    private static final int SHAPE_MULTILINE = 6;
    static final int SHAPE_MULTIPOLYGON = 7;

    // SDO_ETYPE of SDO_ELEM_INFO
    static final int ELEMENT_POINT = 1;
    static final int ELEMENT_LINE = 2;
    static final int ELEMENT_OUTER_RING = 1003;
    static final int ELEMENT_INNER_RING = 2003;
    // SDO_INTERPRETATION: one point, or straight lines between the points
    static final int INTERPRETATION_SIMPLE = 1;

    // The first number that NUMBER doesn't hold
    private static final double ORDINATE_LIMIT = 1e126;

    private static final int MAX_ERROR_VALUE_LENGTH = 100;

    private final boolean hasZ;
    private final boolean hasM;
    private final List<Object> elements = new ArrayList<>();
    private final List<Object> ordinates = new ArrayList<>();

    private OracleGeometryConverter(@NotNull Geometry geometry) {
        boolean z = false;
        boolean m = false;
        for (Coordinate coordinate : geometry.getCoordinates()) {
            z |= !Double.isNaN(coordinate.getZ());
            m |= !Double.isNaN(coordinate.getM());
        }
        hasZ = z;
        hasM = m;
    }

    static boolean isGeometryType(@NotNull DBSTypedObject type) {
        String typeName = type.getTypeName();
        return OracleConstants.TYPE_FQ_GEOMETRY.equals(typeName)
            || OracleConstants.TYPE_FQ_GEOMETRY.substring(OracleConstants.TYPE_FQ_GEOMETRY.indexOf('.') + 1).equals(typeName);
    }

    /**
     * @return why Oracle can't store the geometry, null if it can
     */
    @Nullable
    static String getRefusedPart(@NotNull Geometry geometry) {
        try {
            new OracleGeometryConverter(geometry).addElements(geometry);
            return null;
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
    }

    /**
     * @param value a geometry of any database or its WKT, with or without {@code SRID=n;}
     * @return null for an empty text
     */
    @Nullable
    static Struct makeStruct(@NotNull JDBCSession session, @NotNull Object value) throws DBCException, SQLException {
        Geometry geometry;
        int srid;
        if (value instanceof Geometry shape) {
            geometry = shape;
            srid = shape.getSRID();
        } else if (value instanceof DBGeometry shape && shape.getGeometry() != null) {
            geometry = shape.getGeometry();
            srid = shape.getSRID();
        } else if (value instanceof DBGeometry || value instanceof String) {
            String text = value.toString();
            if (text.isBlank()) {
                return null;
            }
            DBGeometry parsed;
            try {
                parsed = WKGUtils.parseWKT(text);
            } catch (DBCException e) {
                throw refuse(value, e);
            }
            geometry = parsed.getGeometry();
            srid = value instanceof DBGeometry shape && shape.getSRID() != 0 ? shape.getSRID() : parsed.getSRID();
        } else {
            throw refuse(value, null);
        }
        return new OracleGeometryConverter(geometry).makeStruct(session, value, geometry, srid);
    }

    @NotNull
    private Struct makeStruct(@NotNull JDBCSession session, @NotNull Object value, @NotNull Geometry geometry, int srid)
        throws DBCException, SQLException {
        Object[] attributes = new Object[5];
        int dimensions = 2 + (hasZ ? 1 : 0) + (hasM ? 1 : 0);
        attributes[0] = dimensions * 1000 + (hasM ? dimensions * 100 : 0) + getShape(geometry);
        attributes[1] = srid == 0 ? null : srid;
        try {
            addElements(geometry);
        } catch (IllegalArgumentException e) {
            throw refuse(value, e);
        }
        if (geometry instanceof Point && !hasM) {
            // Where Oracle's own constructor puts a single point
            attributes[2] = session.getOriginal().createStruct(
                TYPE_POINT,
                new Object[] {ordinates.get(0), ordinates.get(1), hasZ ? ordinates.get(2) : null});
        } else {
            attributes[3] = OracleCollectionValueHandler.createArray(session, TYPE_ELEMENTS, elements.toArray());
            attributes[4] = OracleCollectionValueHandler.createArray(session, TYPE_ORDINATES, ordinates.toArray());
        }
        return session.getOriginal().createStruct(OracleConstants.TYPE_FQ_GEOMETRY, attributes);
    }

    private static int getShape(@NotNull Geometry geometry) {
        return switch (geometry) {
            case Point ignored -> SHAPE_POINT;
            case LineString ignored -> SHAPE_LINE;
            case Polygon ignored -> SHAPE_POLYGON;
            case MultiPoint ignored -> SHAPE_MULTIPOINT;
            case MultiLineString ignored -> SHAPE_MULTILINE;
            case MultiPolygon ignored -> SHAPE_MULTIPOLYGON;
            default -> SHAPE_COLLECTION;
        };
    }

    /**
     * Adds the parts one after another: Oracle has no collection inside a collection.
     */
    private void addElements(@NotNull Geometry geometry) {
        if (geometry.isEmpty()) {
            throw new IllegalArgumentException("Oracle has no empty shape");
        }
        switch (geometry) {
            case Point point -> addElement(ELEMENT_POINT, point.getCoordinates());
            case LineString line -> addElement(ELEMENT_LINE, line.getCoordinates());
            case Polygon polygon -> {
                addRing(ELEMENT_OUTER_RING, polygon.getExteriorRing(), true);
                for (int i = 0; i < polygon.getNumInteriorRing(); i++) {
                    addRing(ELEMENT_INNER_RING, polygon.getInteriorRingN(i), false);
                }
            }
            case GeometryCollection collection -> {
                for (int i = 0; i < collection.getNumGeometries(); i++) {
                    addElements(collection.getGeometryN(i));
                }
            }
            default -> throw new IllegalArgumentException("Oracle has no " + geometry.getGeometryType());
        }
    }

    /**
     * Oracle takes outer rings counterclockwise and inner ones clockwise, other databases take both.
     */
    private void addRing(int type, @NotNull LinearRing ring, boolean counterclockwise) {
        addElement(type, (Orientation.isCCW(ring.getCoordinates()) == counterclockwise ? ring : ring.reverse()).getCoordinates());
    }

    private void addElement(int type, @NotNull Coordinate[] coordinates) {
        elements.add(ordinates.size() + 1);
        elements.add(type);
        elements.add(INTERPRETATION_SIMPLE);
        for (Coordinate coordinate : coordinates) {
            addOrdinate(coordinate.getX());
            addOrdinate(coordinate.getY());
            if (hasZ) {
                addOrdinate(coordinate.getZ());
            }
            if (hasM) {
                addOrdinate(coordinate.getM());
            }
        }
    }

    private void addOrdinate(double ordinate) {
        if (!(Math.abs(ordinate) < ORDINATE_LIMIT)) {
            throw new IllegalArgumentException("Oracle can't store the coordinate " + ordinate);
        }
        // The digits that the other databases show for the number
        ordinates.add(BigDecimal.valueOf(ordinate));
    }

    @NotNull
    private static DBCException refuse(@NotNull Object value, @Nullable Exception cause) {
        String text = value instanceof byte[]
            ? "Binary value"
            : "Value [" + CommonUtils.truncateString(value.toString(), MAX_ERROR_VALUE_LENGTH) + "]";
        return new DBCException(text + " can't be stored as " + OracleConstants.TYPE_FQ_GEOMETRY, cause);
    }
}
