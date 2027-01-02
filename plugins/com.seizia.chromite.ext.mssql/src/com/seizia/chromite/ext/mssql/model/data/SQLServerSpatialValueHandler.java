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

import com.seizia.chromite.data.gis.handlers.GISGeometryLimits;
import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDValueBinder;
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
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Handler of geometry and geography.
 *
 * 설계: 값은 서버의 이진 형식 그대로 다룬다. 좌표계 번호(SRID)가 그 안에 있어 복제와 복사가 값을 바꾸지 않는다. 다른 DB의 기하는 WKT 글로 묶고, 서버는
 * 글에 없는 SRID를 정해진 값으로 채운다. 값의 SRID가 그와 다르면 말없이 다른 좌표계의 값이 되므로, 그런 값은 SRID를 앞에 붙인 글({@code SRID=n;WKT})로
 * 묶고 문장이 그 글에서 SRID를 읽어 {@code STGeomFromText}에 준다. 매개 변수가 하나여야 매개 변수를 세는 전송 엔진을 그대로 쓰고, SRID가 문장이 아니라
 * 값에 있어야 SRID가 다른 행도 문장 하나로 보낸다. 이진 형식을 여기서 만들지 않는 까닭은 그 안에 도형이 올바른지도 적혀 있고, 그것은 서버만 확인하기
 * 때문이다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1056, docs/chromite/swing-data-transfer.md "SQL Server의 기하 열")
 * - 2026-12-28 {@link #checkSRID}: Agent도 같은 규칙을 씀 (작업 1108, docs/chromite/ai-agent.md "SQL Server의 기하 열")
 * - 2026-12-29 다른 SRID의 값을 거절하지 않고 SRID와 함께 저장함({@link #makeQueryBind}). 글자 열과 CSV의 WKT를 16진수로 읽지 않고 받음
 *   (작업 1100, docs/chromite/swing-data-transfer.md "SQL Server의 기하 열")
 * - 2027-01-02 서버가 받지 않는 기하를 넣기 전에 답함({@link #getRefusedPart}). 서버가 읽지 못하는 30자 넘는 좌표를 지수로 씀({@link #shortenNumbers}):
 *   {@code 1.2246467991473532E-16}처럼 0에 가까운 좌표도 거절되었다. SQLite 기하 열의
 *   빈 글은 글자 열의 것처럼 NULL이 됨 (작업 1355, 같은 문서 "다른 DB의 기하를 옮길 새 열")
 */
public class SQLServerSpatialValueHandler extends JDBCContentValueHandler implements DBDValueBinder, GISGeometryLimits {

    public static final SQLServerSpatialValueHandler INSTANCE = new SQLServerSpatialValueHandler();

    // The SRID the server gives to a text
    private static final int GEOGRAPHY_SRID = 4326;
    private static final int GEOMETRY_SRID = 0;
    private static final int MAX_ERROR_VALUE_LENGTH = 100;

    private static final String SRID_PREFIX = "SRID=";
    // The server's function gets both arguments from the one parameter
    private static final String BIND_WITH_SRID = "(SELECT %s::STGeomFromText(STUFF(v,1,CHARINDEX(';',v),''),"
        + "CONVERT(int,SUBSTRING(v,6,CHARINDEX(';',v)-6))) FROM (SELECT CONVERT(nvarchar(max),?) v) p)";
    // No value in hexadecimal digits looks like this. The groups are the SRID and the shapes
    private static final Pattern WKT = Pattern.compile(
        "\\s*(?:SRID\\s*=\\s*(\\d{1,9})\\s*;)?\\s*([A-Z]+(?:\\s+(?:Z|M|ZM))?(?:\\s*\\(.*|\\s+EMPTY\\s*)|FULLGLOBE\\s*)",
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    // The server reads at most 30 characters of a number, and WKT is written without exponents
    private static final Pattern LONG_NUMBER = Pattern.compile("[-+.0-9]{31,}");
    // Curves, which the app doesn't read
    private static final Pattern CURVE = Pattern.compile("\\b(?:CIRCULARSTRING|COMPOUNDCURVE|CURVEPOLYGON)\\b", Pattern.CASE_INSENSITIVE);
    private static final int MAX_SRID = 999_999;
    private static final Pattern Z_WORD = Pattern.compile("\\bZM?(?=\\s*(?:\\(|EMPTY))", Pattern.CASE_INSENSITIVE);

    @Override
    public DBDContent getValueFromObject(
        @NotNull DBCSession session,
        @NotNull DBSTypedObject type,
        @Nullable Object object,
        boolean copy,
        boolean validateValue
    ) throws DBCException {
        String text = object instanceof DBGeometry geometry && !geometry.isNull() ? geometry.toString()
            : object instanceof String string ? string
            : null;
        if (text != null && text.isBlank()) {
            // As for a number: no value of these types is empty. SQLite gives such a text of a geometry column as a geometry
            return super.getValueFromObject(session, type, null, copy, validateValue);
        }
        Matcher wkt = text == null ? null : WKT.matcher(text);
        if (wkt == null || !wkt.matches()) {
            if (text != null && object instanceof DBGeometry geometry) {
                checkSRID(geometry, type.getTypeName(), type.getFullTypeName());
            }
            return super.getValueFromObject(session, type, object, copy, validateValue);
        }
        int srid = wkt.group(1) != null ? Integer.parseInt(wkt.group(1)) : object instanceof DBGeometry geometry ? geometry.getSRID() : 0;
        // The server reads the third and the fourth number as Z and M, and refuses the words for them
        String shape = shortenNumbers(Z_WORD.matcher(wkt.group(2)).replaceAll(""));
        return new JDBCContentChars(
            session.getExecutionContext(),
            isServerSRID(srid, type.getTypeName()) ? shape : SRID_PREFIX + srid + ";" + shape);
    }

    @NotNull
    private static String shortenNumbers(@NotNull String wkt) {
        return LONG_NUMBER.matcher(wkt).replaceAll(number -> {
            try {
                return Double.toString(Double.parseDouble(number.group()));
            } catch (NumberFormatException e) {
                // For the server to refuse
                return number.group();
            }
        });
    }

    @Nullable
    @Override
    public String getRefusedPart(@NotNull Geometry geometry, int srid) {
        if (srid < 0 || srid > MAX_SRID) {
            return "SRID " + srid;
        }
        for (Coordinate coordinate : geometry.getCoordinates()) {
            if (!Double.isFinite(coordinate.getX()) || !Double.isFinite(coordinate.getY())) {
                return "NaN or infinite coordinates";
            }
            if (!Double.isNaN(coordinate.getM()) && Double.isNaN(coordinate.getZ())) {
                return "M without Z";
            }
        }
        return null;
    }

    @Override
    public boolean isReadByServer(@NotNull String text) {
        return CURVE.matcher(text).find();
    }

    /**
     * A plain parameter for bytes, NULL and a text that gets its SRID from the server.
     */
    @NotNull
    @Override
    public String makeQueryBind(@NotNull DBSAttributeBase attribute, @Nullable Object value) {
        return getTextWithSRID(value) == null ? "?" : BIND_WITH_SRID.formatted(attribute.getTypeName());
    }

    @Nullable
    private static String getTextWithSRID(@Nullable Object value) {
        return value instanceof JDBCContentChars chars && chars.getRawValue() instanceof String text && text.startsWith(SRID_PREFIX)
            ? text
            : null;
    }

    private static boolean isServerSRID(int srid, @NotNull String typeName) {
        // 0 stands for a value that knows none
        return srid == 0 || srid == getServerSRID(typeName);
    }

    private static int getServerSRID(@NotNull String typeName) {
        return SQLServerConstants.TYPE_GEOGRAPHY.equals(typeName) ? GEOGRAPHY_SRID : GEOMETRY_SRID;
    }

    /**
     * Refuses a value if the server would give it another SRID. For a text that is sent without {@link #makeQueryBind}.
     *
     * @param typeName geometry or geography
     * @param target   what the message calls the place of the value
     */
    public static void checkSRID(@NotNull DBGeometry geometry, @NotNull String typeName, @NotNull String target) throws DBCException {
        if (!isServerSRID(geometry.getSRID(), typeName)) {
            throw new DBCException("Value [" + CommonUtils.truncateString(geometry.toString(), MAX_ERROR_VALUE_LENGTH) + "] of the SRID " +
                geometry.getSRID() + " can't be stored in " + target + ": it would get the SRID " + getServerSRID(typeName));
        }
    }

    @Nullable
    @Override
    public String getValueLiteral(@NotNull DBPDataSource dataSource, @NotNull DBSTypedObject type, @NotNull Object value) {
        String text = getTextWithSRID(value);
        if (text != null) {
            int end = text.indexOf(';');
            return type.getTypeName() + "::STGeomFromText(" + dataSource.getSQLDialect().getQuotedString(text.substring(end + 1))
                + ", " + text.substring(SRID_PREFIX.length(), end) + ")";
        }
        // The data kind is binary, so a text would be written without quotes
        return value instanceof JDBCContentChars chars
            ? dataSource.getSQLDialect().getQuotedString(CommonUtils.notEmpty(chars.getDisplayString(DBDDisplayFormat.EDIT)))
            : null;
    }
}
