/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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

package com.seizia.chromite.ext.mysql;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mysql.model.MySQLDataSource;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.connection.DBPNativeClientLocation;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.tasks.nativetool.AbstractNativeToolSettings;
import com.seizia.chromite.utils.RuntimeUtils;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.time.YearMonth;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MySQL utils
 *
 * 변경 이력:
 * - 2026-12-27 ALTER USER와 열의 SRID를 드라이버가 아니라 서버로 정함 (작업 824, docs/chromite/mysql-server-kind.md)
 * - 2026-12-27 {@link #quoteName}: 서버가 준 이름을 그대로 가리키는 역따옴표 이름 (작업 865, docs/chromite/model-fixes.md
 *   "MySQL·MariaDB의 역따옴표가 든 데이터베이스 이름")
 * - 2026-12-27 {@link #isOutOfRange}: 정수와 비트 열의 범위. 모델의 열과 Agent의 쓰기 도구가 함께 쓴다 (작업 937,
 *   docs/chromite/swing-data-transfer.md "정수 열에 들어가지 않는 수")
 * - 2026-12-28 {@link #isAxisOrderSupported}: WKT의 좌표 순서를 받는 서버 (작업 995, docs/chromite/swing-result-generate-sql.md)
 * - 2026-12-28 {@link #isNoCalendarDate}: 0이 든 날짜와 그 달에 없는 날. 그리드와 Agent가 함께 쓴다 (작업 1113, docs/chromite/mysql-zero-dates.md)
 * - 2026-12-29 {@link #getCommonTypeName}: MySQL 8의 {@code geomcollection} (작업 1179, docs/chromite/model-fixes.md "MySQL 8의 GEOMETRYCOLLECTION")
 */
public class MySQLUtils {
    private static final Log log = Log.getLog(MySQLUtils.class);

    // The server writes the dates of a DATE, DATETIME and TIMESTAMP so
    private static final Pattern DATE_START = Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})(?!\\d)"); //$NON-NLS-1$

    private static final String COLUMN_POSTFIX_PRIV = "_priv";
    private static final Map<String, Integer> typeMap = new HashMap<>();

    static {
        typeMap.put("bit", java.sql.Types.BIT);
        typeMap.put("bool", java.sql.Types.BOOLEAN);
        typeMap.put("boolean", java.sql.Types.BOOLEAN);
        typeMap.put("tinyint", java.sql.Types.TINYINT);
        typeMap.put("smallint", java.sql.Types.SMALLINT);
        typeMap.put("mediumint", java.sql.Types.INTEGER);
        typeMap.put("int", java.sql.Types.INTEGER);
        typeMap.put("integer", java.sql.Types.INTEGER);
        typeMap.put("int24", java.sql.Types.INTEGER);
        typeMap.put("bigint", java.sql.Types.BIGINT);
        typeMap.put("real", java.sql.Types.DOUBLE);
        typeMap.put("float", java.sql.Types.REAL);
        typeMap.put("decimal", java.sql.Types.DECIMAL);
        typeMap.put("dec", java.sql.Types.DECIMAL);
        typeMap.put("numeric", java.sql.Types.DECIMAL);
        typeMap.put("double", java.sql.Types.DOUBLE);
        typeMap.put("double precision", java.sql.Types.DOUBLE);
        typeMap.put("char", java.sql.Types.CHAR);
        typeMap.put("varchar", java.sql.Types.VARCHAR);
        typeMap.put("date", java.sql.Types.DATE);
        typeMap.put("time", java.sql.Types.TIME);
        typeMap.put("year", java.sql.Types.DATE);
        typeMap.put("timestamp", java.sql.Types.TIMESTAMP);
        typeMap.put("datetime", java.sql.Types.TIMESTAMP);

        typeMap.put("tinyblob", java.sql.Types.BINARY);
        typeMap.put("blob", java.sql.Types.LONGVARBINARY);
        typeMap.put("mediumblob", java.sql.Types.LONGVARBINARY);
        typeMap.put("longblob", java.sql.Types.LONGVARBINARY);

        typeMap.put("tinytext", java.sql.Types.VARCHAR);
        typeMap.put("text", java.sql.Types.VARCHAR);
        typeMap.put("mediumtext", java.sql.Types.VARCHAR);
        typeMap.put("longtext", java.sql.Types.VARCHAR);

        typeMap.put(MySQLConstants.TYPE_NAME_ENUM, java.sql.Types.CHAR);
        typeMap.put(MySQLConstants.TYPE_NAME_SET, java.sql.Types.CHAR);
        typeMap.put("geometry", java.sql.Types.BINARY);
        typeMap.put("binary", java.sql.Types.BINARY);
        typeMap.put("varbinary", java.sql.Types.VARBINARY);
        typeMap.put(MySQLConstants.TYPE_UUID, Types.CHAR);
    }

    public static int typeNameToValueType(String typeName)
    {
        Integer valueType = typeMap.get(typeName.toLowerCase(Locale.ENGLISH));
        return valueType == null ? java.sql.Types.OTHER : valueType;
    }

    public static List<String> collectPrivilegeNames(ResultSet resultSet)
    {
        // Now collect all privileges columns
        try {
            List<String> privs = new ArrayList<>();
            ResultSetMetaData rsMetaData = resultSet.getMetaData();
            int colCount = rsMetaData.getColumnCount();
            for (int i = 0; i < colCount; i++) {
                String colName = rsMetaData.getColumnName(i + 1);
                if (colName.toLowerCase(Locale.ENGLISH).endsWith(COLUMN_POSTFIX_PRIV)) {
                    privs.add(colName.substring(0, colName.length() - COLUMN_POSTFIX_PRIV.length()));
                }
            }
            return privs;
        } catch (SQLException e) {
            log.debug(e);
            return Collections.emptyList();
        }
    }

    public static Map<String, Boolean> collectPrivileges(List<String> privNames, ResultSet resultSet)
    {
        // Now collect all privileges columns
        Map<String, Boolean> privs = new TreeMap<>();
        for (String privName : privNames) {
            privs.put(privName, "Y".equals(JDBCUtils.safeGetString(resultSet, privName + COLUMN_POSTFIX_PRIV)));
        }
        return privs;
    }


    public static String getMySQLConsoleBinaryName()
    {
        return RuntimeUtils.getNativeBinaryName("mysql");
    }

    @NotNull
    public static String getMariaDBConsoleBinaryName() {
        return RuntimeUtils.getNativeBinaryName("mariadb");
    }

    public static String determineCurrentDatabase(JDBCSession session) throws DBCException {
        // Get active schema
        try {
            try (JDBCPreparedStatement dbStat = session.prepareStatement("SELECT DATABASE()")) {
                try (JDBCResultSet resultSet = dbStat.executeQuery()) {
                    if (resultSet.next()) {
                        return resultSet.getString(1);
                    }
                    return null;
                }
            }
        } catch (SQLException e) {
            throw new DBCException(e, session.getExecutionContext());
        }
    }

    public static boolean isMariaDB(DBPDriver driver) {
        return MySQLConstants.DRIVER_CLASS_MARIA_DB.equals(
                driver.getDriverClassName());
    }

    /**
     * Whether a date in the server's form is one that no calendar has, so that no Java date is equal to it: the year, the month
     * or the day is zero, or the month has no such day (2026-02-31, which the server keeps with ALLOW_INVALID_DATES).
     */
    public static boolean isNoCalendarDate(@Nullable String text) {
        if (text == null) {
            return false;
        }
        Matcher date = DATE_START.matcher(text);
        if (!date.lookingAt()) {
            return false;
        }
        int year = Integer.parseInt(date.group(1));
        int month = Integer.parseInt(date.group(2));
        int day = Integer.parseInt(date.group(3));
        return year == 0 || month == 0 || day == 0 || month <= 12 && day > YearMonth.of(year, month).lengthOfMonth();
    }

    public static boolean isAlterUSerSupported(MySQLDataSource dataSource) {
        return dataSource.isMariaDBServer() ? dataSource.isServerVersionAtLeast(10, 2) : dataSource.isServerVersionAtLeast(5, 7);
    }

    /**
     * Check if column SRID ({@code SRID <srid>} attribute) is supported
     */
    public static boolean isColumnSridSupported(@NotNull MySQLDataSource dataSource) {
        // There's no any documentation in which version this feature was added
        return !dataSource.isMariaDBServer() && dataSource.isServerVersionAtLeast(8, 0);
    }

    /**
     * Whether the functions that read WKT take the order of the coordinates ({@code 'axis-order=long-lat'}). Such a server
     * needs it: it reads the text in the order of the coordinate system, which is latitude first for most geographic ones.
     * MariaDB and MySQL before 8 always read x first and refuse a third argument.
     */
    public static boolean isAxisOrderSupported(@NotNull MySQLDataSource dataSource) {
        return !dataSource.isMariaDBServer() && dataSource.isServerVersionAtLeast(8, 0);
    }

    /**
     * MySQL 8 says geomcollection for what it said before, and what MariaDB says and takes only. It takes both itself.
     */
    @Nullable
    public static String getCommonTypeName(@Nullable String serverTypeName) {
        return MySQLConstants.TYPE_GEOMCOLLECTION.equalsIgnoreCase(serverTypeName) ? MySQLConstants.TYPE_GEOMETRYCOLLECTION : serverTypeName;
    }

    /**
     * Check if given type name is a spatial data type
     */
    public static boolean isSpatialDataType(@NotNull String name) {
        // Switch expression looks ugly here, sorry
        switch (name.toLowerCase(Locale.ROOT)) {
            case MySQLConstants.TYPE_GEOMETRY:
            case MySQLConstants.TYPE_POINT:
            case MySQLConstants.TYPE_LINESTRING:
            case MySQLConstants.TYPE_POLYGON:
            case MySQLConstants.TYPE_MULTIPOINT:
            case MySQLConstants.TYPE_MULTILINESTRING:
            case MySQLConstants.TYPE_MULTIPOLYGON:
            case MySQLConstants.TYPE_GEOMETRYCOLLECTION:
                return true;
            default:
                return false;
        }
    }

    /**
     * The name in backticks, whatever it holds. The dialect's quoting returns a name that starts and ends with a backtick as
     * it is, taking it as quoted already: a DROP written so would drop the object named without the backticks.
     */
    @NotNull
    public static String quoteName(@NotNull String name) {
        return "`" + name.replace("`", "``") + "`"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    }

    @NotNull
    public static File getClientExecutablePath(@NotNull AbstractNativeToolSettings<?> settings) throws IOException {
        return getExecutablePath(settings, "mysql", "mariadb"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Whether an integer or bit column can't hold the number. Its fraction doesn't count.
     *
     * @param typeName name of the type without the word UNSIGNED
     * @param bitCount length of a BIT column
     */
    public static boolean isOutOfRange(@NotNull Number number, @NotNull String typeName, boolean unsigned, int bitCount) {
        boolean bit = typeName.equalsIgnoreCase("bit");
        int bits = switch (typeName.toLowerCase(Locale.ENGLISH)) {
            case "tinyint" -> 8;
            case "smallint" -> 16;
            case "mediumint" -> 24;
            case "int", "integer" -> 32;
            case "bigint" -> 64;
            case "bit" -> bitCount;
            default -> 0;
        };
        if (bits == 0) {
            return false;
        }
        BigDecimal decimal;
        try {
            decimal = new BigDecimal(number.toString());
        } catch (NumberFormatException e) {
            // NaN and Infinity
            return true;
        }
        BigDecimal limit = new BigDecimal(BigInteger.ONE.shiftLeft(unsigned || bit ? bits : bits - 1));
        BigDecimal lowest = unsigned || bit ? BigDecimal.ZERO : limit.negate();
        return decimal.compareTo(limit) >= 0 || decimal.compareTo(lowest.subtract(BigDecimal.ONE)) <= 0;
    }

    @NotNull
    public static File getDumpExecutablePath(@NotNull AbstractNativeToolSettings<?> settings) throws IOException {
        return getExecutablePath(settings, "mysqldump", "mariadb-dump"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    @NotNull
    private static File getExecutablePath(
        @NotNull AbstractNativeToolSettings<?> settings,
        @NotNull String mysqlName,
        @NotNull String mariaName
    ) throws IOException {
        DBPNativeClientLocation location = settings.getClientHome();
        if (location == null) {
            throw new IOException("MySQL client location is not specified");
        }
        try {
            return RuntimeUtils.getNativeClientBinary(location, MySQLConstants.BIN_FOLDER, mysqlName);
        } catch (IOException ignored) {
            return RuntimeUtils.getNativeClientBinary(location, MySQLConstants.BIN_FOLDER, mariaName);
        }
    }
}
