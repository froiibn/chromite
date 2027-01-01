/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
import com.seizia.chromite.data.gis.handlers.GISGeometryLimits;
import com.seizia.chromite.data.gis.handlers.GISGeometryValueHandler;
import com.seizia.chromite.data.gis.handlers.WKGUtils;
import com.seizia.chromite.ext.mysql.MySQLUtils;
import com.seizia.chromite.ext.mysql.model.MySQLDataSource;
import com.seizia.chromite.ext.mysql.model.MySQLTableColumn;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.gis.DBGeometry;
import com.seizia.chromite.model.impl.jdbc.data.JDBCContentBytes;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.utils.ContentUtils;
import org.jkiss.utils.CommonUtils;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.io.ByteOrderValues;
import org.locationtech.jts.io.ParseException;
import org.locationtech.jts.io.WKBConstants;
import org.locationtech.jts.io.WKBReader;
import org.locationtech.jts.io.WKBWriter;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.sql.SQLException;

/**
 * MySQLGeometryValueHandler
 *
 * 설계: 서버가 주는 값은 좌표계와 상관없이 x(경도), y(위도) 순서라 그대로 읽고 묶어 쓴다. 글자는 다르다. MySQL 8은 WKT의
 * 좌표를 좌표계가 정한 순서로 읽고, 4326 같은 지리 좌표계는 대부분 위도가 먼저다. 그래서 SQL 글에는 순서를 함께 쓴다.
 *
 * MySQL의 형식은 SRID 4바이트 뒤에 WKB가 온다. 다른 곳에서 온 바이트는 앞의 SRID가 없을 수 있어, 바이트 전체가 어느 형식인지 본다({@link #isWholeWKB}).
 * 둘 다 맞으면 MySQL의 형식이다. 앞의 몇 바이트만 보면 좌표를 SRID나 형식으로 읽을 수 있다.
 *
 * SQL Server의 형식은 알아보고 거절만 한다({@link #isWholeSQLServerForm}). 그 드라이버의 {@code Geometry} 클래스로 읽지 않는 까닭은 말없이 다른 기하를
 * 주는 값이 있기 때문이다: 21억을 넘는 정수 좌표는 2147483647이 되고, 묶음 안의 묶음은 도형이 다른 묶음으로 옮겨 간다(mssql-jdbc 13.4.0에서 확인).
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: MySQL 8의 SQL 글에 좌표 순서를 씀. 전에는 위도와 경도가 바뀌어 저장되었음. NATIVE 글자 대신
 *   리터럴({@link #getValueLiteral})로 옮김: 서버의 종류와 버전을 알아야 함 (작업 995, docs/chromite/swing-result-generate-sql.md)
 * - 2026-12-30 Chromite: SRID가 앞에 없는 WKB, 큰 값(BLOB, CLOB), 글만 가진 SQLite의 기하를 받음. 새로 받는 값에 Z나 M이 있으면 거절함
 *   (작업 1330, docs/chromite/swing-data-transfer.md "MySQL과 MariaDB의 기하 열")
 * - 2026-12-30 Chromite: 어디서 온 값이든 Z나 M이 있으면 거절함({@link #checkFlat}). 글자 열, CSV, 다른 DB의 기하에서는 말없이 빠졌다.
 *   서버의 값은 따로 읽어 거절하지 않음({@link #fetchColumnValue}) (작업 1335, 같은 문서의 같은 곳)
 * - 2026-12-30 Chromite: SQL Server의 기하를 옮길 방법과 함께 거절함. 전에는 "Unknown WKB type 12"였고, 빈 기하는 빈 MULTIPOINT로 읽혔다
 *   (작업 1333, 같은 문서의 같은 곳)
 * - 2026-12-30 Chromite: 서버에 값이 없는 빈 도형과 NaN·무한대 좌표를 거절함({@link #checkReadable}). 말없이 다른 값이나 읽지 못하는 값이 되었다.
 *   글로 읽히지 않는 값의 리터럴은 바이트로 씀({@link #getBytesLiteral}) (작업 1346, 같은 문서의 같은 곳)
 * - 2027-01-02 Chromite: 담지 못하는 기하를 넣기 전에도 답함({@link #getRefusedPart}) (작업 1355, 같은 문서
 *   "다른 DB의 기하를 옮길 새 열")
 */
public class MySQLGeometryValueHandler extends GISGeometryValueHandler implements GISGeometryLimits {

    static final MySQLGeometryValueHandler INSTANCE = new MySQLGeometryValueHandler();

    // Marks of the geometry type in extended WKB
    private static final int WKB_Z = 0x80000000;
    private static final int WKB_M = 0x40000000;
    private static final int WKB_SRID = 0x20000000;

    // Properties of a value in SQL Server's form. The others are: valid, more than a hemisphere
    private static final int SQL_SERVER_Z = 0x01;
    private static final int SQL_SERVER_M = 0x02;
    private static final int SQL_SERVER_SINGLE_POINT = 0x08;
    private static final int SQL_SERVER_SINGLE_LINE = 0x10;
    private static final int SQL_SERVER_PROPERTIES = 0x3F;

    private static final int MAX_ERROR_VALUE_LENGTH = 100;

    public MySQLGeometryValueHandler() {
        setInvertCoordinates(true);
        setLeadingSRID(true);
    }

    /**
     * The server's own value: always in its own form, and never refused.
     */
    @Nullable
    @Override
    protected Object fetchColumnValue(
        @NotNull DBCSession session,
        @NotNull JDBCResultSet resultSet,
        @NotNull DBSTypedObject type,
        int index
    ) throws DBCException, SQLException {
        return readValue(session, type, fetchBytes(resultSet, index), false, isFlipCoordinates());
    }

    @Nullable
    @Override
    public DBGeometry getValueFromObject(@NotNull DBCSession session, @NotNull DBSTypedObject type, @Nullable Object object, boolean copy, boolean validateValue) throws DBCException {
        final DBGeometry geometry = readValue(session, type, readForeignValue(session, object), copy, validateValue);
        checkFlat(geometry);
        if (!copy) {
            // A copy is of a value that this column has already
            checkReadable(geometry);
        }
        return geometry;
    }

    @NotNull
    private DBGeometry readValue(
        @NotNull DBCSession session,
        @NotNull DBSTypedObject type,
        @Nullable Object value,
        boolean copy,
        boolean validateValue
    ) throws DBCException {
        final DBGeometry geometry = super.getValueFromObject(session, type, value, copy, validateValue);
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

    /**
     * A large value, the text of a geometry that has only a text (SQLite) and plain WKB, in a form that the general handler reads.
     *
     * @return the value itself if it is none of them
     */
    @Nullable
    private static Object readForeignValue(@NotNull DBCSession session, @Nullable Object object) throws DBCException {
        Object value = object;
        if (object instanceof DBDContent content && !(object instanceof JDBCContentBytes) && !content.isNull()) {
            value = ContentUtils.isTextContent(content)
                ? ContentUtils.getContentStringValue(session.getProgressMonitor(), content)
                : ContentUtils.getContentBinaryValue(session.getProgressMonitor(), content);
        } else if (object instanceof DBGeometry geometry && geometry.getRawValue() instanceof String text) {
            DBGeometry parsed = WKGUtils.parseWKT(text);
            if (parsed.getSRID() == 0) {
                parsed.setSRID(geometry.getSRID());
            }
            value = parsed;
        }
        byte[] bytes = value instanceof JDBCContentBytes content ? content.getRawValue() : value instanceof byte[] array ? array : null;
        if (bytes != null && !isWholeWKB(bytes, Integer.BYTES)) {
            if (isWholeWKB(bytes, 0)) {
                try {
                    value = new WKBReader().read(bytes);
                } catch (ParseException | RuntimeException e) {
                    throw new DBCException("Error parsing geometry value from WKB", e);
                }
            } else if (isWholeSQLServerForm(bytes)) {
                throw new DBCException("The column can't read the binary form of SQL Server's geometry and geography. "
                    + "Use STAsBinary() or ToString() of the value in the source query");
            }
        }
        return value;
    }

    /**
     * Whether the bytes are one geometry or geography in the form that SQL Server stores and its driver gives ([MS-SSCLRT] 2.1).
     * WKBReader takes the empty ones for an empty multipoint.
     */
    private static boolean isWholeSQLServerForm(@NotNull byte[] bytes) {
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        try {
            // SRID
            buffer.getInt();
            int version = buffer.get();
            int properties = buffer.get();
            if (version != 1 && version != 2 || (properties & ~SQL_SERVER_PROPERTIES) != 0) {
                return false;
            }
            int pointLength = (2 + ((properties & SQL_SERVER_Z) != 0 ? 1 : 0) + ((properties & SQL_SERVER_M) != 0 ? 1 : 0)) * Double.BYTES;
            if ((properties & SQL_SERVER_SINGLE_POINT) != 0) {
                skip(buffer, 1, pointLength);
            } else if ((properties & SQL_SERVER_SINGLE_LINE) != 0) {
                skip(buffer, 2, pointLength);
            } else {
                skip(buffer, readCount(buffer), pointLength);
                // Figures: an attribute and an offset
                skip(buffer, readCount(buffer), Byte.BYTES + Integer.BYTES);
                // Shapes: two offsets and a type
                skip(buffer, readCount(buffer), 2 * Integer.BYTES + Byte.BYTES);
                if (version == 2 && buffer.hasRemaining()) {
                    // Segments of curves
                    skip(buffer, readCount(buffer), Byte.BYTES);
                }
            }
        } catch (BufferUnderflowException e) {
            return false;
        }
        return !buffer.hasRemaining();
    }

    /**
     * Whether the bytes from the offset to the end are one WKB geometry. WKBReader tells neither bytes that are left nor a wrong
     * byte order, and of a stream it takes any count, for which the memory may not be enough.
     */
    private static boolean isWholeWKB(@NotNull byte[] bytes, int offset) {
        if (bytes.length <= offset) {
            return false;
        }
        ByteBuffer buffer = ByteBuffer.wrap(bytes, offset, bytes.length - offset);
        try {
            // Not recursive: a collection can be in a collection, and so on
            for (long geometries = 1; geometries > 0; geometries--) {
                byte order = buffer.get();
                if (order != WKBConstants.wkbXDR && order != WKBConstants.wkbNDR) {
                    return false;
                }
                buffer.order(order == WKBConstants.wkbXDR ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN);
                int type = buffer.getInt();
                int code = type & ~(WKB_Z | WKB_M | WKB_SRID);
                // ISO WKB: 1000 more with Z, 2000 more with M
                int isoDimensions = code / 1000;
                if (code < 0 || isoDimensions > 3) {
                    return false;
                }
                if ((type & WKB_SRID) != 0) {
                    buffer.getInt();
                }
                boolean hasZ = (type & WKB_Z) != 0 || (isoDimensions & 1) != 0;
                boolean hasM = (type & WKB_M) != 0 || (isoDimensions & 2) != 0;
                int pointLength = (2 + (hasZ ? 1 : 0) + (hasM ? 1 : 0)) * Double.BYTES;
                switch (code % 1000) {
                    case WKBConstants.wkbPoint -> skip(buffer, 1, pointLength);
                    case WKBConstants.wkbLineString -> skip(buffer, readCount(buffer), pointLength);
                    case WKBConstants.wkbPolygon -> {
                        for (long rings = readCount(buffer); rings > 0; rings--) {
                            skip(buffer, readCount(buffer), pointLength);
                        }
                    }
                    case WKBConstants.wkbMultiPoint, WKBConstants.wkbMultiLineString, WKBConstants.wkbMultiPolygon,
                        WKBConstants.wkbGeometryCollection -> geometries += readCount(buffer);
                    default -> {
                        return false;
                    }
                }
            }
        } catch (BufferUnderflowException e) {
            return false;
        }
        return !buffer.hasRemaining();
    }

    private static long readCount(@NotNull ByteBuffer buffer) {
        return Integer.toUnsignedLong(buffer.getInt());
    }

    private static void skip(@NotNull ByteBuffer buffer, long count, int itemLength) {
        long length = count * itemLength;
        if (length > buffer.remaining()) {
            throw new BufferUnderflowException();
        }
        buffer.position(buffer.position() + (int) length);
    }

    @Nullable
    @Override
    public String getRefusedPart(@NotNull Geometry geometry, int srid) {
        return hasZOrM(geometry) ? "Z and M" : getUnreadablePart(geometry);
    }

    /**
     * The server has no Z and M, and what is sent to it leaves them out without an error.
     */
    private static void checkFlat(@NotNull DBGeometry value) throws DBCException {
        if (value.getGeometry() != null && hasZOrM(value.getGeometry())) {
            throw new DBCException("The column can't store the Z and M of the geometry ["
                + CommonUtils.truncateString(value.toString(), MAX_ERROR_VALUE_LENGTH) + "]");
        }
    }

    private static boolean hasZOrM(@NotNull Geometry geometry) {
        for (Coordinate coordinate : geometry.getCoordinates()) {
            if (!Double.isNaN(coordinate.getZ()) || !Double.isNaN(coordinate.getM())) {
                return true;
            }
        }
        return false;
    }

    /**
     * The servers know no empty shape but an empty collection, and no coordinate without a number. MySQL stores most of them as a
     * value that it can't read, MariaDB as another geometry (POINT(0 0) for an empty point), both without an error.
     */
    private static void checkReadable(@NotNull DBGeometry value) throws DBCException {
        String reason = value.getGeometry() == null ? null : getUnreadablePart(value.getGeometry());
        if (reason != null) {
            throw new DBCException("The column can't store the " + reason + " of the geometry ["
                + CommonUtils.truncateString(value.toString(), MAX_ERROR_VALUE_LENGTH) + "]");
        }
    }

    @Nullable
    private static String getUnreadablePart(@NotNull Geometry geometry) {
        return hasEmptyShape(geometry, false) ? "empty shape" : !isFinite(geometry) ? "NaN or infinite coordinates" : null;
    }

    /**
     * @param collections whether an empty collection counts too
     */
    private static boolean hasEmptyShape(@NotNull Geometry geometry, boolean collections) {
        if (geometry instanceof GeometryCollection) {
            if (geometry.getNumGeometries() == 0) {
                return collections || !isPlainCollection(geometry);
            }
            for (int i = 0; i < geometry.getNumGeometries(); i++) {
                if (hasEmptyShape(geometry.getGeometryN(i), collections)) {
                    return true;
                }
            }
            return false;
        }
        if (geometry instanceof Polygon polygon) {
            for (int i = 0; i < polygon.getNumInteriorRing(); i++) {
                if (polygon.getInteriorRingN(i).isEmpty()) {
                    return true;
                }
            }
        }
        return geometry.isEmpty();
    }

    // The classes of multipoints, multilines and multipolygons are collections too
    private static boolean isPlainCollection(@NotNull Geometry geometry) {
        return Geometry.TYPENAME_GEOMETRYCOLLECTION.equals(geometry.getGeometryType());
    }

    private static boolean isFinite(@NotNull Geometry geometry) {
        for (Coordinate coordinate : geometry.getCoordinates()) {
            if (!Double.isFinite(coordinate.getX()) || !Double.isFinite(coordinate.getY())) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether the server reads the text of the geometry as this geometry. MariaDB makes NULL of a collection with an empty one in it.
     */
    private static boolean isReadableText(@NotNull Geometry geometry) {
        return isFinite(geometry)
            && (!hasEmptyShape(geometry, true) || isPlainCollection(geometry) && geometry.getNumGeometries() == 0);
    }

    /**
     * The bytes that the server stores, which it takes for a geometry column as they are.
     */
    @NotNull
    private static String getBytesLiteral(@NotNull Geometry geometry, int srid) {
        byte[] wkb = new WKBWriter(2, ByteOrderValues.LITTLE_ENDIAN, false).write(geometry);
        ByteBuffer bytes = ByteBuffer.allocate(Integer.BYTES + wkb.length).order(ByteOrder.LITTLE_ENDIAN).putInt(srid).put(wkb);
        return "0x" + WKBWriter.toHex(bytes.array());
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
        if (value instanceof DBGeometry geometry && geometry.getGeometry() != null && !isReadableText(geometry.getGeometry())) {
            return getBytesLiteral(geometry.getGeometry(), srid);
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
