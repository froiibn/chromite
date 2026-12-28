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
package com.seizia.chromite.ext.mysql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mysql.MySQLConstants;
import com.seizia.chromite.ext.mysql.MySQLMessages;
import com.seizia.chromite.ext.mysql.MySQLUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import org.eclipse.osgi.util.NLS;
import org.jkiss.utils.CommonUtils;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;

/**
 * A changed column of MySQL or MariaDB that can hold less than it does now. Without the strict sql_mode the server stores something
 * else for the rows that don't fit, and only warns.
 *
 * 설계: 열의 새 선언을 모델이 아니라 서버의 지금 선언과 비교한다. 다른 곳에서 열을 바꿨을 수 있기 때문이다. 더 적게 담는 부분마다 바뀔 행을 찾는 조건을
 * 하나씩 만들어 한 번의 SELECT로 묻는다. 줄어드는 부분이 없으면 테이블을 읽지 않는다. 조건을 만들 수 없는 변경(글을 수나 날짜로 등)은 서버에
 * 맡기고 스크립트의 주석으로만 알린다({@link #isNarrower}).
 *
 * 변경 이력:
 * - 2026-12-28 만듦 (작업 1071, docs/chromite/mysql-narrowed-columns.md)
 */
public final class MySQLNarrowedColumn {

    private static final Log log = Log.getLog(MySQLNarrowedColumn.class);

    private static final int EXAMPLE_LENGTH = 100;
    private static final int MAX_TYPE_LENGTH = 100;
    private static final int MAX_CHARACTER_BYTES = 4;
    private static final long UNLIMITED = Long.MAX_VALUE;

    private static final int ERROR_TABLE_ACCESS_DENIED = 1142;
    private static final int ERROR_COLUMN_ACCESS_DENIED = 1143;

    private static final BigDecimal MAX_FLOAT = new BigDecimal("3.4028234663852886E38"); //$NON-NLS-1$
    private static final int NO_SCALE = -1;

    // Other names the user can type for a type. The server lists only the names on the right
    private static final Map<String, String> SYNONYMS = Map.ofEntries(
        Map.entry("integer", "int"), //$NON-NLS-1$ //$NON-NLS-2$
        Map.entry("bool", "tinyint"), //$NON-NLS-1$ //$NON-NLS-2$
        Map.entry("boolean", "tinyint"), //$NON-NLS-1$ //$NON-NLS-2$
        Map.entry("middleint", "mediumint"), //$NON-NLS-1$ //$NON-NLS-2$
        Map.entry("dec", "decimal"), //$NON-NLS-1$ //$NON-NLS-2$
        Map.entry("numeric", "decimal"), //$NON-NLS-1$ //$NON-NLS-2$
        Map.entry("fixed", "decimal"), //$NON-NLS-1$ //$NON-NLS-2$
        Map.entry("real", "double"), //$NON-NLS-1$ //$NON-NLS-2$
        Map.entry("character", "char"), //$NON-NLS-1$ //$NON-NLS-2$
        Map.entry("nchar", "char"), //$NON-NLS-1$ //$NON-NLS-2$
        Map.entry("nvarchar", "varchar")); //$NON-NLS-1$ //$NON-NLS-2$

    /**
     * @param reason    a message with {0} for the type (or the character set) and {1} for an example
     * @param argument  the text for {0}
     * @param condition true for a row whose value would change
     */
    private record Loss(@NotNull String reason, @NotNull String argument, @NotNull String condition) {
    }

    /**
     * What a number column holds: from min to max, with scale digits after the point. No limit is null.
     */
    private record Range(@Nullable BigDecimal min, @Nullable BigDecimal max, int scale) {
    }

    private final MySQLTableColumn column;
    private final String tableName;
    // As they are on the server now
    private final String columnName;
    private final Type oldType;
    private final String oldCharset;
    private final Type newType;
    private final String newCharset;
    private final List<Loss> losses = new ArrayList<>();
    private boolean nullsRefusedInAnyMode;
    private boolean unknown;

    private MySQLNarrowedColumn(
        @NotNull MySQLTableColumn column,
        @NotNull String tableName,
        @NotNull String columnName,
        @NotNull Type oldType,
        @Nullable String oldCharset,
        @NotNull String newCharset,
        @NotNull Type newType,
        boolean nullable
    ) {
        this.column = column;
        this.tableName = MySQLUtils.quoteName(column.getTable().getContainer().getName()) + "." + MySQLUtils.quoteName(tableName); //$NON-NLS-1$
        this.columnName = MySQLUtils.quoteName(columnName);
        this.oldType = oldType;
        this.oldCharset = oldCharset;
        this.newType = newType;
        this.newCharset = newCharset;
        findLosses(nullable);
    }

    /**
     * Whether the server is one of the two whose behavior is known. Others also speak MySQL's protocol.
     */
    public static boolean isSupported(@NotNull MySQLTableColumn column) {
        return column.getDataSource().getEngine(MySQLValueCheck.SERVER_ENGINE) != null;
    }

    /**
     * Reads the present definition of the column and compares it with the one in the model.
     *
     * @param tableName  the name of the table on the server, which a rename of the same save didn't change yet
     * @param columnName the name of the column on the server
     * @param newType    the type the statement will have
     * @return null if there is no such column, or its values are computed
     */
    @Nullable
    public static MySQLNarrowedColumn read(
        @NotNull JDBCSession session,
        @NotNull MySQLTableColumn column,
        @NotNull String tableName,
        @NotNull String columnName,
        @NotNull String newType
    ) throws SQLException {
        try (JDBCPreparedStatement statement = session.prepareStatement(
            "SELECT c.COLUMN_TYPE, c.CHARACTER_SET_NAME, c.IS_NULLABLE, c.EXTRA, t.TABLE_COLLATION " + //$NON-NLS-1$
                "FROM information_schema.COLUMNS c JOIN information_schema.TABLES t " + //$NON-NLS-1$
                "ON t.TABLE_SCHEMA=c.TABLE_SCHEMA AND t.TABLE_NAME=c.TABLE_NAME " + //$NON-NLS-1$
                "WHERE c.TABLE_SCHEMA=? AND c.TABLE_NAME=? AND c.COLUMN_NAME=?")) { //$NON-NLS-1$
            statement.setString(1, column.getTable().getContainer().getName());
            statement.setString(2, tableName);
            statement.setString(3, columnName);
            try (JDBCResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    return null;
                }
                String extra = CommonUtils.notEmpty(JDBCUtils.safeGetString(result, 4)).toUpperCase(Locale.ENGLISH)
                    .replace(MySQLConstants.EXTRA_INFO_DEFAULT_GENERATED, ""); //$NON-NLS-1$
                if (column.isGeneratedAlways() || extra.contains("GENERATED") || extra.contains("VIRTUAL") || extra.contains("PERSISTENT")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    return null;
                }
                // Without a character set the statement takes the one of the table
                String charset = column.getCharset() != null
                    ? column.getCharset().getName()
                    : CommonUtils.notEmpty(JDBCUtils.safeGetString(result, 5)).split("_")[0]; //$NON-NLS-1$
                return new MySQLNarrowedColumn(
                    column,
                    tableName,
                    columnName,
                    new Type(CommonUtils.notEmpty(JDBCUtils.safeGetString(result, 1))),
                    JDBCUtils.safeGetString(result, 2),
                    charset,
                    new Type(newType),
                    "YES".equals(JDBCUtils.safeGetString(result, 3))); //$NON-NLS-1$
            }
        }
    }

    /**
     * Whether the server might change values, by the definitions alone.
     */
    public boolean isNarrower() {
        return unknown || !losses.isEmpty();
    }

    /**
     * Looks for a row whose value the server would change and only warn.
     *
     * @throws DBException there is one
     */
    public void checkRows(@NotNull JDBCSession session) throws DBException, SQLException {
        if (losses.isEmpty()) {
            return;
        }
        String mode = CommonUtils.notEmpty(JDBCUtils.queryString(session, "SELECT @@sql_mode")); //$NON-NLS-1$
        boolean strict = mode.contains("STRICT_TRANS_TABLES") || mode.contains("STRICT_ALL_TABLES"); //$NON-NLS-1$ //$NON-NLS-2$
        List<Loss> checked = !strict ? losses : nullsRefusedInAnyMode ? losses.subList(0, 1) : List.of();
        if (checked.isEmpty()) {
            return;
        }
        session.getProgressMonitor().subTask(NLS.bind(MySQLMessages.narrowed_column_progress, column.getName()));
        StringBuilder query = new StringBuilder("SELECT CASE"); //$NON-NLS-1$
        for (int i = 0; i < checked.size(); i++) {
            query.append(" WHEN ").append(checked.get(i).condition()).append(" THEN ").append(i); //$NON-NLS-1$ //$NON-NLS-2$
        }
        query.append(" END, ").append(getExample()).append(" FROM ").append(tableName).append(" WHERE "); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        for (int i = 0; i < checked.size(); i++) {
            query.append(i == 0 ? "" : " OR ").append(checked.get(i).condition()); //$NON-NLS-1$ //$NON-NLS-2$
        }
        query.append(" LIMIT 1"); //$NON-NLS-1$
        try (JDBCPreparedStatement statement = session.prepareStatement(query.toString()); JDBCResultSet result = statement.executeQuery()) {
            if (!result.next()) {
                return;
            }
            Loss loss = checked.get(result.getInt(1));
            String example = CommonUtils.notEmpty(result.getString(2));
            if (example.length() > EXAMPLE_LENGTH) {
                example = example.substring(0, EXAMPLE_LENGTH) + "..."; //$NON-NLS-1$
            }
            throw new LossException(getMessage(loss, example), getMessage(loss, "?")); //$NON-NLS-1$
        } catch (SQLException e) {
            if (e.getErrorCode() != ERROR_TABLE_ACCESS_DENIED && e.getErrorCode() != ERROR_COLUMN_ACCESS_DENIED) {
                throw e;
            }
            // Who may change a table need not be allowed to read it
            log.warn("The rows of " + tableName + " can't be checked for the new type of " + columnName + ": no SELECT right");
        }
    }

    @NotNull
    private String getMessage(@NotNull Loss loss, @NotNull String example) {
        return NLS.bind(
            nullsRefusedInAnyMode && loss == losses.getFirst()
                ? MySQLMessages.narrowed_column_refused_any_mode : MySQLMessages.narrowed_column_refused,
            column.getName(),
            NLS.bind(loss.reason(), loss.argument(), example));
    }

    @NotNull
    private String getExample() {
        return oldType.isBinary()
            ? "HEX(LEFT(" + columnName + ", " + (EXAMPLE_LENGTH / 2 + 1) + "))" //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            : "LEFT(CONVERT(" + (oldType.name.equals("bit") ? columnName + "+0" : columnName) + //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                " USING utf8mb4), " + (EXAMPLE_LENGTH + 1) + ")"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    private void findLosses(boolean nullable) {
        boolean numbered = column.isAutoGenerated() ||
            CommonUtils.notEmpty(column.getExtraInfo()).toLowerCase(Locale.ENGLISH).contains(MySQLConstants.EXTRA_AUTO_INCREMENT);
        if (nullable && column.isRequired() && !numbered) {
            // MariaDB stores the present time for a NULL in a TIMESTAMP, whatever the sql_mode
            nullsRefusedInAnyMode = newType.name.equals("timestamp") && column.getDataSource().isMariaDBServer(); //$NON-NLS-1$
            losses.add(new Loss(MySQLMessages.narrowed_column_null, "", "(" + columnName + " IS NULL)")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }
        Range newRange = newType.getRange();
        if (newRange != null) {
            findNumberLosses(newRange);
        } else if (newType.isLabeled()) {
            findLabelLosses();
        } else if (newType.isText() || newType.isBinary()) {
            findTextLosses();
        } else if (newType.isTemporal()) {
            findTimeLosses();
        } else {
            unknown = !newType.name.equals(oldType.name);
        }
    }

    private void addRangeLoss(@NotNull String condition) {
        losses.add(new Loss(MySQLMessages.narrowed_column_out_of_range, newType.getTitle(), "(" + condition + ")")); //$NON-NLS-1$ //$NON-NLS-2$
    }

    private void findNumberLosses(@NotNull Range range) {
        Range oldRange = oldType.isTemporal() && !newType.name.equals("year") ? oldType.getTimeRange() : oldType.getRange(); //$NON-NLS-1$
        if (oldRange == null) {
            unknown = true;
            return;
        }
        String value = oldType.isTemporal() || oldType.name.equals("bit") || oldType.name.equals("year") //$NON-NLS-1$ //$NON-NLS-2$
            ? "(" + columnName + "+0)" : columnName; //$NON-NLS-1$ //$NON-NLS-2$
        // The server rounds in every mode, so only the rounded number counts
        String rounded = range.scale() == NO_SCALE ? value : "ROUND(" + value + ", " + range.scale() + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        if (range.min() != null && (oldRange.min() == null || oldRange.min().compareTo(range.min()) < 0)) {
            // The server takes 0 for the year 0000
            String zero = newType.name.equals("year") ? " AND " + rounded + " <> 0" : ""; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            addRangeLoss(rounded + " < " + range.min().toPlainString() + zero); //$NON-NLS-1$
        }
        if (range.max() != null && (oldRange.max() == null || oldRange.max().compareTo(range.max()) > 0)) {
            // Compared with the next number: as a DOUBLE, the greatest BIGINT is the same as the one after it
            addRangeLoss(range.scale() == NO_SCALE
                ? rounded + " > " + range.max().toPlainString() //$NON-NLS-1$
                : rounded + " >= " + range.max().add(BigDecimal.ONE.movePointLeft(range.scale())).toPlainString()); //$NON-NLS-1$
        }
    }

    private void findLabelLosses() {
        if (!oldType.isLabeled() && !oldType.isText()) {
            unknown = true;
            return;
        }
        if (oldType.isLabeled() && newType.members.containsAll(oldType.members) && (oldType.name.equals("enum") || newType.name.equals("set"))) { //$NON-NLS-1$ //$NON-NLS-2$
            return;
        }
        String collate = column.getCollation() == null ? "" : " COLLATE " + column.getCollation().getName(); //$NON-NLS-1$ //$NON-NLS-2$
        String value = "TRIM(TRAILING ' ' FROM CONVERT(" + columnName + " USING " + newCharset + "))" + collate; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        List<String> labels = new ArrayList<>();
        for (String member : newType.members) {
            if (!member.isEmpty()) {
                // In hex: how a backslash is read depends on the sql_mode
                labels.add("CONVERT(_utf8mb4 0x" + HexFormat.of().formatHex(member.getBytes(StandardCharsets.UTF_8)) + " USING " + newCharset + ")"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            }
        }
        String condition;
        if (labels.isEmpty()) {
            condition = ""; //$NON-NLS-1$
        } else if (newType.name.equals("enum")) { //$NON-NLS-1$
            condition = " AND " + value + " NOT IN (" + String.join(", ", labels) + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        } else {
            // As many labels are found as the value has parts
            List<String> found = new ArrayList<>();
            for (String label : labels) {
                found.add("(FIND_IN_SET(" + label + ", " + value + ") > 0)"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            }
            condition = " AND CHAR_LENGTH(" + value + ") - CHAR_LENGTH(REPLACE(" + value + ", ',', '')) + 1 <> " + String.join(" + ", found); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        }
        losses.add(new Loss(MySQLMessages.narrowed_column_label, newType.getTitle(), "(" + value + " <> ''" + condition + ")")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    private void findTextLosses() {
        long oldLength = oldType.getTextLength();
        if (oldLength < 0) {
            unknown = true;
            return;
        }
        // The padding of a CHAR column is no part of its values
        String value = oldType.name.equals("char") || newType.name.equals("char") //$NON-NLS-1$ //$NON-NLS-2$
            ? "TRIM(TRAILING ' ' FROM " + columnName + ")" : columnName; //$NON-NLS-1$ //$NON-NLS-2$
        String converted = "CONVERT(" + value + " USING " + newCharset + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        boolean sameCharset = oldType.isBinary() || newCharset.equals(oldCharset);
        boolean oldText = oldType.isText() || oldType.isLabeled();
        String length;
        long newLimit;
        long needed;
        if (newType.isBinary()) {
            newLimit = newType.getByteLimit(1);
            needed = oldType.isTextLengthInBytes() || !oldText ? oldLength : oldLength * getCharacterBytes(oldCharset);
            length = "LENGTH(" + columnName + ")"; //$NON-NLS-1$ //$NON-NLS-2$
        } else if (newType.isTextLengthInBytes()) {
            newLimit = newType.getByteLimit(getCharacterBytes(newCharset));
            needed = oldType.isTextLengthInBytes() && sameCharset || !oldText ? oldLength : oldLength * getCharacterBytes(newCharset);
            length = "LENGTH(" + converted + ")"; //$NON-NLS-1$ //$NON-NLS-2$
        } else {
            newLimit = newType.length < 0 ? newType.name.equals("char") ? 1 : UNLIMITED : newType.length; //$NON-NLS-1$
            needed = oldLength;
            length = "CHAR_LENGTH(" + (oldType.isBinary() ? converted : value) + ")"; //$NON-NLS-1$ //$NON-NLS-2$
        }
        if (needed > newLimit) {
            losses.add(new Loss(MySQLMessages.narrowed_column_too_long, newType.getTitle(), "(" + length + " > " + newLimit + ")")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }
        if (!newType.isBinary() && oldType.isBinary()) {
            // Bytes that are no text
            losses.add(new Loss(MySQLMessages.narrowed_column_character, newCharset,
                "(" + columnName + " IS NOT NULL AND NOT (CAST(" + converted + " AS BINARY) <=> CAST(" + columnName + " AS BINARY)))")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        } else if (!newType.isBinary() && oldText && !sameCharset && !newCharset.startsWith("utf8mb4") && !newCharset.startsWith("utf16")) { //$NON-NLS-1$ //$NON-NLS-2$
            losses.add(new Loss(MySQLMessages.narrowed_column_character, newCharset,
                "(CAST(CONVERT(CONVERT(" + columnName + " USING " + newCharset + ") USING utf8mb4) AS BINARY) <> " + //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    "CAST(CONVERT(" + columnName + " USING utf8mb4) AS BINARY))")); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    /**
     * Between the types of dates and times the server shortens in every mode, and a time without a day gets one. Only the limits of
     * a TIMESTAMP depend on the mode.
     */
    private void findTimeLosses() {
        if (!oldType.isTemporal()) {
            unknown = true;
        } else if (newType.name.equals("timestamp") && (oldType.name.equals("date") || oldType.name.equals("datetime"))) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            MySQLDataSource dataSource = column.getDataSource();
            boolean longer = dataSource.isMariaDBServer() && dataSource.isServerVersionAtLeast(11, 5);
            // As local times of the session, as the server compares them
            addRangeLoss(columnName + " <> 0 AND (" + columnName + " < FROM_UNIXTIME(1) OR " + columnName + " >= FROM_UNIXTIME(" + //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                (longer ? 0xFFFFFFFFL : Integer.MAX_VALUE) + ") + INTERVAL 1 SECOND)"); //$NON-NLS-1$
        }
    }

    private int getCharacterBytes(@Nullable String charsetName) {
        MySQLCharset charset = charsetName == null ? null : column.getDataSource().getCharset(charsetName);
        return charset == null || charset.getMaxLength() <= 0 ? MAX_CHARACTER_BYTES : charset.getMaxLength();
    }

    /**
     * The value goes only into the dialog. A log writes the text of an exception by its toString.
     */
    private static final class LossException extends DBException {
        private final String loggedMessage;

        LossException(@NotNull String message, @NotNull String loggedMessage) {
            super(message);
            this.loggedMessage = loggedMessage;
        }

        @Override
        public String toString() {
            return DBException.class.getName() + ": " + loggedMessage; //$NON-NLS-1$
        }
    }

    private static final class Type {
        private final String text;
        private final String name;
        private final int length;
        private final int scale;
        private final boolean unsigned;
        private final List<String> members;

        Type(@NotNull String text) {
            this.text = text.trim();
            String lower = this.text.toLowerCase(Locale.ENGLISH);
            Matcher matcher = MySQLValueCheck.TYPE.matcher(lower);
            boolean matches = matcher.matches();
            String typeName = matches ? matcher.group(1) : ""; //$NON-NLS-1$
            this.name = SYNONYMS.getOrDefault(typeName, typeName);
            this.length = matches ? CommonUtils.toInt(matcher.group(2), -1) : -1;
            this.scale = matches ? CommonUtils.toInt(matcher.group(3), -1) : -1;
            this.members = isLabeled() ? MySQLTableColumn.parseEnumValues(text) : List.of();
            this.unsigned = !isLabeled() && (lower.contains("unsigned") || lower.contains("zerofill")); //$NON-NLS-1$ //$NON-NLS-2$
        }

        @NotNull
        String getTitle() {
            return text.length() > MAX_TYPE_LENGTH ? text.substring(0, MAX_TYPE_LENGTH) + "..." : text; //$NON-NLS-1$
        }

        boolean isLabeled() {
            return name.equals("enum") || name.equals("set"); //$NON-NLS-1$ //$NON-NLS-2$
        }

        boolean isText() {
            return switch (name) {
                case "char", "varchar", "tinytext", "text", "mediumtext", "longtext", "json" -> true; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$
                default -> false;
            };
        }

        boolean isBinary() {
            return switch (name) {
                case "binary", "varbinary", "tinyblob", "blob", "mediumblob", "longblob" -> true; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
                default -> false;
            };
        }

        boolean isTemporal() {
            return switch (name) {
                case "date", "datetime", "timestamp", "time" -> true; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                default -> false;
            };
        }

        /**
         * @return what a column of numbers can hold, null for other types
         */
        @Nullable
        Range getRange() {
            return switch (name) {
                case "tinyint" -> getIntegerRange(8); //$NON-NLS-1$
                case "smallint" -> getIntegerRange(16); //$NON-NLS-1$
                case "mediumint" -> getIntegerRange(24); //$NON-NLS-1$
                case "int" -> getIntegerRange(32); //$NON-NLS-1$
                case "bigint" -> getIntegerRange(64); //$NON-NLS-1$
                case "bit" -> new Range(BigDecimal.ZERO, //$NON-NLS-1$
                    new BigDecimal(BigInteger.ONE.shiftLeft(Math.max(length, 1)).subtract(BigInteger.ONE)), 0);
                case "year" -> new Range(BigDecimal.valueOf(1901), BigDecimal.valueOf(2155), 0); //$NON-NLS-1$
                case "decimal" -> getDecimalRange(length < 0 ? 10 : length, Math.max(scale, 0)); //$NON-NLS-1$
                case "float", "double" -> { //$NON-NLS-1$ //$NON-NLS-2$
                    if (scale >= 0) {
                        yield getDecimalRange(length, scale);
                    }
                    // FLOAT(25) and more digits are a DOUBLE
                    BigDecimal max = name.equals("float") && length <= 24 ? MAX_FLOAT : null; //$NON-NLS-1$
                    yield new Range(unsigned ? BigDecimal.ZERO : max == null ? null : max.negate(), max, NO_SCALE);
                }
                default -> null;
            };
        }

        /**
         * @return the numbers the server makes of dates and times: the digits without the marks between them
         */
        @NotNull
        Range getTimeRange() {
            return switch (name) {
                case "date" -> new Range(BigDecimal.ZERO, BigDecimal.valueOf(99991231), 0); //$NON-NLS-1$
                case "time" -> new Range(BigDecimal.valueOf(-8385959), BigDecimal.valueOf(8385959), 0); //$NON-NLS-1$
                default -> new Range(BigDecimal.ZERO, BigDecimal.valueOf(99991231235959L), 0);
            };
        }

        @NotNull
        private Range getIntegerRange(int bits) {
            BigInteger count = BigInteger.ONE.shiftLeft(unsigned ? bits : bits - 1);
            return new Range(
                unsigned ? BigDecimal.ZERO : new BigDecimal(count.negate()),
                new BigDecimal(count.subtract(BigInteger.ONE)),
                0);
        }

        @NotNull
        private Range getDecimalRange(int precision, int digits) {
            BigDecimal max = BigDecimal.ONE.movePointRight(precision - digits).subtract(BigDecimal.ONE.movePointLeft(digits));
            return new Range(unsigned ? BigDecimal.ZERO : max.negate(), max, digits);
        }

        boolean isTextLengthInBytes() {
            return isBinary() || name.endsWith("text"); //$NON-NLS-1$
        }

        /**
         * @param characterBytes the most bytes of a character, for the length of a TEXT(n)
         */
        long getByteLimit(int characterBytes) {
            return switch (name) {
                case "binary" -> length < 0 ? 1 : length; //$NON-NLS-1$
                case "varbinary" -> length < 0 ? UNLIMITED : length; //$NON-NLS-1$
                case "tinytext", "tinyblob" -> 0xFF; //$NON-NLS-1$ //$NON-NLS-2$
                case "text", "blob" -> { //$NON-NLS-1$ //$NON-NLS-2$
                    // With a length the server takes the smallest type that holds it
                    long bytes = length < 0 ? 0xFFFF : (long) length * characterBytes;
                    yield bytes <= 0xFF ? 0xFF : bytes <= 0xFFFF ? 0xFFFF : bytes <= 0xFFFFFF ? 0xFFFFFF : 0xFFFFFFFFL;
                }
                case "mediumtext", "mediumblob" -> 0xFFFFFF; //$NON-NLS-1$ //$NON-NLS-2$
                default -> 0xFFFFFFFFL;
            };
        }

        /**
         * @return the most characters of a value as text, bytes for {@link #isTextLengthInBytes}. -1 for a type we don't know
         */
        long getTextLength() {
            if (isTextLengthInBytes()) {
                return getByteLimit(MAX_CHARACTER_BYTES);
            }
            return switch (name) {
                case "char", "varchar" -> length < 0 ? 1 : length; //$NON-NLS-1$ //$NON-NLS-2$
                case "json" -> 0xFFFFFFFFL; //$NON-NLS-1$
                case "enum" -> members.stream().mapToLong(member -> member.codePointCount(0, member.length())).max().orElse(0); //$NON-NLS-1$
                case "set" -> members.stream().mapToLong(member -> member.codePointCount(0, member.length()) + 1).sum(); //$NON-NLS-1$
                case "tinyint", "smallint", "mediumint", "int", "bigint", "year" -> { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
                    Range range = getRange();
                    // ZEROFILL fills up to the length
                    yield range == null || range.min() == null || range.max() == null ? -1 : Math.max(length,
                        Math.max(range.min().toPlainString().length(), range.max().toPlainString().length()));
                }
                // The sign, the point and the zero before it
                case "decimal" -> (length < 0 ? 10 : length) + 3L; //$NON-NLS-1$
                case "float", "double" -> scale >= 0 ? length + 3L : 24; //$NON-NLS-1$ //$NON-NLS-2$
                case "date" -> 10; //$NON-NLS-1$
                case "datetime", "timestamp" -> length > 0 ? 20 + length : 19; //$NON-NLS-1$ //$NON-NLS-2$
                case "time" -> length > 0 ? 11 + length : 10; //$NON-NLS-1$
                default -> -1;
            };
        }
    }
}
