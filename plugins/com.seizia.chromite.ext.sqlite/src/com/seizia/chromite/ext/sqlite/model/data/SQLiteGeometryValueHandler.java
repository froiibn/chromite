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
package com.seizia.chromite.ext.sqlite.model.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.data.gis.handlers.WKGUtils;
import com.seizia.chromite.ext.sqlite.model.SQLiteTableColumn;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.gis.DBGeometry;
import com.seizia.chromite.model.gis.GisConstants;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCAbstractValueHandler;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.utils.ContentUtils;
import org.jkiss.utils.CommonUtils;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.io.ByteArrayInStream;
import org.locationtech.jts.io.ByteOrderValues;
import org.locationtech.jts.io.Ordinate;
import org.locationtech.jts.io.WKBConstants;
import org.locationtech.jts.io.WKBReader;
import org.locationtech.jts.io.WKBWriter;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Arrays;
import java.util.EnumSet;

/**
 * SQLite geometry handler
 *
 * 설계: SQLite에는 기하 형식이 없어 열이 글자(WKT)나 GeoPackage의 이진 값을 담는다. 읽은 GeoPackage 값은 고치지 않았으면 읽은 바이트를 그대로 쓰고,
 * 다른 DB에서 온 기하와 고친 값은 좌표계 번호(SRID)를 담는 GeoPackage 값으로 쓴다. 한 열에 두 형식이 섞이지 않게, 이미 값이 있는 열에는
 * 그 열의 형식으로 쓴다({@link ColumnForm}). 형식은 처리기마다 한 번 읽으며, 데이터 전송은 열마다 처리기 하나를 쓴다.
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 기하를 WKT 글자로 써서 GeoPackage 열의 형식과 SRID를 잃고, 다른 DB에서 온 NULL을 Java 객체 이름으로 저장하던 것을
 *   고침. 헤더보다 짧은 이진 값을 읽지 못해 내보내기가 실패하던 것도 고침 (작업 980, docs/chromite/swing-data-transfer.md "기하 값")
 * - 2026-12-29 Chromite: 열의 형식과 WKT를 GeoPackage 값으로 바꾸는 것을 Agent의 행 도구도 씀({@link #getGeoPackageSRID}) (작업 1295,
 *   docs/chromite/ai-agent.md "SQLite의 기하 열에 넣는 값")
 */
public class SQLiteGeometryValueHandler extends JDBCAbstractValueHandler {
    public static final String[] GEOMETRY_TYPES = new String[]{
        "GEOMETRY",
        "POINT",
        "LINESTRING",
        "POLYGON",
        "MULTIPOINT",
        "MULTILINESTRING",
        "MULTIPOLYGON",
        "GEOMETRYCOLLECTION"
    };

    private static final Log log = Log.getLog(SQLiteGeometryValueHandler.class);

    // Rows read to find the form of a column: a column of many NULLs must not cost a scan of a large table
    private static final int FORM_SAMPLE_ROWS = 100_000;

    // Null until a value is written
    @Nullable
    private ColumnForm columnForm;

    @NotNull
    @Override
    public Class<?> getValueObjectType(@NotNull DBSTypedObject attribute) {
        return DBGeometry.class;
    }

    @Nullable
    @Override
    public Object getValueFromObject(
        @NotNull DBCSession session,
        @NotNull DBSTypedObject type,
        @Nullable Object object,
        boolean copy,
        boolean validateValue
    ) throws DBCException {
        Object value = readValue(session, object);
        if (value instanceof DBGeometry geometry) {
            DBGeometry stored = toColumnForm(session, type, geometry);
            return copy && stored == object ? stored.copy() : stored;
        }
        return value;
    }

    @NotNull
    private static Object readValue(@NotNull DBCSession session, @Nullable Object object) throws DBCException {
        if (DBUtils.isNullValue(object)) {
            return new DBGeometry();
        } else if (object instanceof DBGeometry) {
            return object;
        } else if (object instanceof Geometry geometry) {
            return new DBGeometry(geometry);
        } else if (object instanceof DBDContent content) {
            return readValue(session, ContentUtils.isTextContent(content) ?
                ContentUtils.getContentStringValue(session.getProgressMonitor(), content) :
                ContentUtils.getContentBinaryValue(session.getProgressMonitor(), content));
        } else if (object instanceof byte[] bytes) {
            GeoPackageHeader header = GeoPackageHeader.read(bytes);
            if (header == null) {
                return object;
            }
            try {
                GeometryFactory geometryFactory = new GeometryFactory(new PrecisionModel(), header.srid());
                Geometry geometry = new WKBReader(geometryFactory).read(
                    new ByteArrayInStream(Arrays.copyOfRange(bytes, header.length(), bytes.length)));
                return new GeoPackageGeometry(geometry, header.srid(), bytes);
            } catch (Exception e) {
                log.debug("Error reading GeoPackage WKB", e);
                return object;
            }
        } else {
            return new DBGeometry(object, GisConstants.SRID_SIMPLE);
        }
    }

    @Nullable
    @Override
    protected Object fetchColumnValue(
        @NotNull DBCSession session,
        @NotNull JDBCResultSet resultSet,
        @NotNull DBSTypedObject type,
        int index
    ) throws DBCException, SQLException {
        return readValue(session, resultSet.getObject(index));
    }

    @Override
    protected void bindParameter(
        @NotNull JDBCSession session,
        @NotNull JDBCPreparedStatement statement,
        @NotNull DBSTypedObject paramType,
        int paramIndex,
        Object value
    ) throws DBCException, SQLException {
        if (DBUtils.isNullValue(value)) {
            statement.setNull(paramIndex, Types.VARCHAR);
        } else if (value instanceof DBGeometry geometry) {
            DBGeometry stored = toColumnForm(session, paramType, geometry);
            byte[] bytes = getGeoPackageBytes(stored);
            if (bytes != null) {
                statement.setBytes(paramIndex, bytes);
            } else {
                statement.setObject(paramIndex, stored.getString());
            }
        } else {
            statement.setObject(paramIndex, value);
        }
    }

    /**
     * As the value is stored: as bytes, or as its text.
     */
    @Nullable
    @Override
    public String getValueLiteral(@NotNull DBPDataSource dataSource, @NotNull DBSTypedObject type, @NotNull Object value) {
        if (!(value instanceof DBGeometry geometry)) {
            return null;
        }
        byte[] bytes = getGeoPackageBytes(geometry);
        SQLDialect dialect = dataSource.getSQLDialect();
        return bytes != null ? dialect.getNativeBinaryFormatter().toString(bytes, 0, bytes.length) :
            dialect.getQuotedString(CommonUtils.notEmpty(geometry.getString()));
    }

    /**
     * The value as the column holds its geometries: as text, or as a geometry with the column's SRID if it has none itself.
     */
    @NotNull
    private DBGeometry toColumnForm(
        @NotNull DBCSession session,
        @NotNull DBSTypedObject type,
        @NotNull DBGeometry value
    ) throws DBCException {
        DBSTypedObject column = type instanceof DBDAttributeBinding binding ? binding.getEntityAttribute() : type;
        if (value.isNull() || !(column instanceof SQLiteTableColumn tableColumn) || !tableColumn.isPersisted()
            || !(session instanceof JDBCSession jdbcSession)) {
            return value;
        }
        if (columnForm == null) {
            columnForm = ColumnForm.read(jdbcSession, tableColumn.getTable().getName(), tableColumn.getName(),
                tableColumn.getTable().getFullyQualifiedName(DBPEvaluationContext.DML), DBUtils.getQuotedIdentifier(tableColumn));
        }
        if (columnForm.text()) {
            return value.getGeometry() == null ? value : new DBGeometry(value.getString(), GisConstants.SRID_SIMPLE);
        }
        if (columnForm.geoPackageSRID() == null || value instanceof GeoPackageGeometry) {
            return value;
        }
        DBGeometry geometry = value;
        if (value.getGeometry() == null) {
            String text = CommonUtils.notEmpty(value.getString());
            if (CommonUtils.isEmptyTrimmed(text)) {
                // As in a number column
                return new DBGeometry();
            }
            try {
                geometry = WKGUtils.parseWKT(text);
            } catch (DBCException e) {
                log.debug("Not a WKT geometry", e);
                throw DBValueFormatting.getNotBoundError(text, column);
            }
        }
        return geometry.getSRID() == GisConstants.SRID_SIMPLE ?
            new DBGeometry((Object) geometry.getGeometry(), columnForm.geoPackageSRID()) : geometry;
    }

    /**
     * The SRID of the GeoPackage geometries of a column, as a save finds it.
     *
     * @return null if the column holds texts, or holds nothing yet and no GeoPackage declares it
     */
    @Nullable
    public static Integer getGeoPackageSRID(
        @NotNull Connection connection,
        @NotNull String table,
        @NotNull String column,
        @NotNull String quotedTable,
        @NotNull String quotedColumn
    ) throws DBCException {
        return ColumnForm.read(connection, table, column, quotedTable, quotedColumn).geoPackageSRID();
    }

    /**
     * @param wkt  WKT, or EWKT with an SRID of its own
     * @param srid the SRID of a text without one
     */
    @NotNull
    public static byte[] toGeoPackage(@NotNull String wkt, int srid) throws DBCException {
        DBGeometry value = WKGUtils.parseWKT(wkt);
        Geometry geometry = value.getGeometry();
        if (geometry == null) {
            throw new DBCException("GeoPackage can't hold the geometry");
        }
        return toGeoPackage(geometry, value.getSRID() == GisConstants.SRID_SIMPLE ? srid : value.getSRID());
    }

    /**
     * The GeoPackage form of a geometry, or null for a value that is kept as its text.
     */
    @Nullable
    private static byte[] getGeoPackageBytes(@NotNull DBGeometry value) {
        if (value instanceof GeoPackageGeometry stored && stored.getSRID() == stored.storedSRID) {
            return stored.bytes;
        }
        Geometry geometry = value.getGeometry();
        if (geometry == null) {
            return null;
        }
        return toGeoPackage(geometry, value.getSRID());
    }

    @NotNull
    private static byte[] toGeoPackage(@NotNull Geometry geometry, int srid) {
        EnumSet<Ordinate> ordinates = EnumSet.of(Ordinate.X, Ordinate.Y);
        Coordinate first = geometry.getCoordinate();
        if (first != null && !Double.isNaN(first.getZ())) {
            ordinates.add(Ordinate.Z);
        }
        if (first != null && !Double.isNaN(first.getM())) {
            ordinates.add(Ordinate.M);
        }
        WKBWriter writer = new WKBWriter(ordinates.size(), ByteOrderValues.LITTLE_ENDIAN);
        writer.setOutputOrdinates(ordinates);
        ByteBuffer wkb = ByteBuffer.wrap(writer.write(geometry)).order(ByteOrder.LITTLE_ENDIAN);
        convertToStandardTypes(wkb, ordinates);

        // As other programs write it: a point is its own envelope, and an empty geometry has none
        boolean envelope = !geometry.isEmpty() && !(geometry instanceof Point);
        ByteBuffer buffer = ByteBuffer.allocate(GeoPackageHeader.MIN_LENGTH + (envelope ? 4 * Double.BYTES : 0) + wkb.capacity())
            .order(ByteOrder.LITTLE_ENDIAN);
        buffer.put((byte) 'G').put((byte) 'P').put((byte) 0);
        buffer.put((byte) (GeoPackageHeader.LITTLE_ENDIAN | (envelope ? GeoPackageHeader.ENVELOPE_XY : 0)
            | (geometry.isEmpty() ? GeoPackageHeader.EMPTY : 0)));
        buffer.putInt(srid);
        if (envelope) {
            Envelope bounds = geometry.getEnvelopeInternal();
            buffer.putDouble(bounds.getMinX()).putDouble(bounds.getMaxX()).putDouble(bounds.getMinY()).putDouble(bounds.getMaxY());
        }
        return buffer.put(wkb.rewind()).array();
    }

    /**
     * JTS marks Z and M by the high bits of a type (extended WKB). GeoPackage wants the types of ISO WKB: 1000 more with Z,
     * 2000 more with M.
     */
    private static void convertToStandardTypes(@NotNull ByteBuffer wkb, @NotNull EnumSet<Ordinate> ordinates) {
        wkb.get(); // the byte order
        int type = wkb.getInt(wkb.position()) & 0xFF;
        wkb.putInt(type + (ordinates.contains(Ordinate.Z) ? 1000 : 0) + (ordinates.contains(Ordinate.M) ? 2000 : 0));
        int pointLength = ordinates.size() * Double.BYTES;
        if (type == WKBConstants.wkbPoint) {
            wkb.position(wkb.position() + pointLength);
            return;
        }
        int count = wkb.getInt();
        if (type == WKBConstants.wkbLineString) {
            wkb.position(wkb.position() + count * pointLength);
            return;
        }
        for (int i = 0; i < count; i++) {
            if (type == WKBConstants.wkbPolygon) {
                int points = wkb.getInt();
                wkb.position(wkb.position() + points * pointLength);
            } else {
                convertToStandardTypes(wkb, ordinates);
            }
        }
    }

    /**
     * How a column holds its geometries: by the declaration of the GeoPackage, else by the first value.
     *
     * @param text           as text (WKT)
     * @param geoPackageSRID the SRID of its GeoPackage values, null if it holds none
     */
    private record ColumnForm(boolean text, @Nullable Integer geoPackageSRID) {

        @NotNull
        private static ColumnForm read(
            @NotNull Connection connection,
            @NotNull String table,
            @NotNull String column,
            @NotNull String quotedTable,
            @NotNull String quotedColumn
        ) throws DBCException {
            try {
                if (JDBCUtils.queryString(connection, "SELECT name FROM sqlite_master WHERE name='gpkg_geometry_columns'") != null) {
                    Number srid = JDBCUtils.queryObject(connection,
                        "SELECT srs_id FROM gpkg_geometry_columns WHERE lower(table_name)=lower(?) AND lower(column_name)=lower(?)",
                        table, column);
                    if (srid != null) {
                        return new ColumnForm(false, srid.intValue());
                    }
                }
                Object value = JDBCUtils.queryObject(connection, "SELECT substr(c,1," + GeoPackageHeader.MIN_LENGTH + ") FROM (SELECT "
                    + quotedColumn + " AS c FROM " + quotedTable + " LIMIT " + FORM_SAMPLE_ROWS
                    + ") WHERE c IS NOT NULL LIMIT 1");
                GeoPackageHeader header = value instanceof byte[] bytes ? GeoPackageHeader.read(bytes) : null;
                return new ColumnForm(value instanceof String, header == null ? null : header.srid());
            } catch (SQLException e) {
                throw new DBCException("Error reading the geometry form of column " + column, e);
            }
        }
    }

    /**
     * The header of a GeoPackage geometry (http://www.geopackage.org/spec121/index.html#gpb_format).
     *
     * @param length the header's length with the envelope; the WKB follows
     */
    private record GeoPackageHeader(int srid, int length) {

        private static final int MIN_LENGTH = 8;
        private static final int LITTLE_ENDIAN = 1;
        private static final int ENVELOPE_XY = 1 << 1;
        private static final int EMPTY = 1 << 4;

        /**
         * Null if the bytes don't begin with a GeoPackage header.
         */
        @Nullable
        private static GeoPackageHeader read(@NotNull byte[] bytes) {
            if (bytes.length < MIN_LENGTH || bytes[0] != 'G' || bytes[1] != 'P' || bytes[2] != 0) {
                return null;
            }
            byte flags = bytes[3];
            int srid = ByteBuffer.wrap(bytes, 4, Integer.BYTES)
                .order(CommonUtils.isBitSet(flags, LITTLE_ENDIAN) ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN).getInt();
            int envelopeLength = switch ((flags >> 1) & 0b111) {
                case 1 -> 32;
                case 2, 3 -> 48;
                case 4 -> 64;
                default -> 0;
            };
            return new GeoPackageHeader(srid, Math.min(MIN_LENGTH + envelopeLength, bytes.length));
        }
    }

    /**
     * A geometry with the bytes it was read from, so that a value nobody edited is written as it was: with its envelope,
     * and in a form that JTS reads but would write another way.
     */
    private static final class GeoPackageGeometry extends DBGeometry {
        private final byte[] bytes;
        private final int storedSRID;

        private GeoPackageGeometry(@NotNull Geometry geometry, int srid, @NotNull byte[] bytes) {
            super(geometry, srid);
            this.bytes = bytes;
            this.storedSRID = srid;
        }

        private GeoPackageGeometry(@NotNull GeoPackageGeometry source) {
            super(source);
            this.bytes = source.bytes;
            this.storedSRID = source.storedSRID;
        }

        @Override
        public DBGeometry copy() {
            return new GeoPackageGeometry(this);
        }
    }
}
