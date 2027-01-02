/*
 * Chromite - Database Workbench
 * Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.model.ai.tools;

import com.seizia.chromite.ext.oracle.model.OracleConstants;
import com.seizia.chromite.ext.oracle.model.OracleTableColumn;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.ext.sqlite.model.SQLiteAffinity;
import com.seizia.chromite.ext.sqlite.model.SQLiteDataSource;
import com.seizia.chromite.ext.sqlite.model.SQLiteDataType;
import com.seizia.chromite.ext.sqlite.model.SQLiteTableColumn;
import com.seizia.chromite.data.gis.handlers.GISGeometryLimits;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.ai.agent.AIToolArgumentException;
import com.seizia.chromite.model.impl.SimpleTypedObject;
import com.seizia.chromite.model.struct.DBSLimitedDecimal;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.model.struct.DBStructUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The numbers and times of a table that copyTable creates in another database.
 *
 * 설계: 수의 형식은 데이터 전송과 같은 대응({@link DBStructUtils#mapTargetDataType})에서, 담을 수 있는지는 같은 규칙({@link DBStructUtils#isNumberHeld})에서
 * 얻는다. 표를 따로 두었을 때 정밀도 없는 수가 MySQL의 {@code DECIMAL}, 곧 소수 없는 열이 되어 0.1이 0이 되었다. 다른 형식까지 그 대응을 쓰지 않는 것은 거기서
 * 고르는 형식(json, uuid, 시간대 있는 시각)의 값을 데이터 전송의 값 처리기가 만들기 때문이다. Agent는 글로 읽어 JDBC로 바로 넣는다. copyTable은 행을 모두 읽은
 * 뒤에 테이블을 만들므로, 담지 못하는 수는 테이블을 만들기 전에 거절한다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 904, docs/chromite/ai-agent.md "copyTable이 만드는 수와 시각의 열")
 * - 2026-12-30 이미 있는 SQLite 열에도 같은 규칙을 씀({@link #isHeldBySQLite}) (작업 1353, 같은 문서 "copyTable이 말없이 바꾸던 값")
 * - 2027-01-02 다른 DB의 기하를 옮길 새 열을 데이터 전송과 같은 형식으로 만듦({@link #getGeometryType}) (작업 1355,
 *   docs/chromite/ai-agent.md "copyTable이 만드는 기하 열")
 * - 2027-01-02 SQLite의 수 열을 첫 행이 아니라 모든 행으로 정함({@link #getSQLiteNumberType}): REAL이 4바이트 실수가 되어 자릿수를 잃었다 (작업 1406,
 *   docs/chromite/ai-agent.md "SQLite에서 옮기는 수 열")
 * - 2027-01-02 {@code NaN}과 무한대를 담는 새 열({@link #holdsNoNumber})에는 거절하지 않음 (작업 1420, 같은 문서 "NaN과 무한대")
 */
final class CopyTypes {

    // Oracle's driver tells this scale for NUMBER without digits and for FLOAT
    static final int ORACLE_NO_SCALE = -127;
    private static final int COMMON_FRACTION_DIGITS = 6;
    private static final int SQLSERVER_FRACTION_DIGITS = 7;
    private static final Set<Integer> INTEGER_TYPES = Set.of(Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT);
    // A double holds every whole number up to this one
    private static final long MAX_EXACT_DOUBLE = 1L << 53;
    private static final Pattern DIGITS = Pattern.compile("\\((\\d+)(?:\\s*,\\s*(\\d+))?\\)");
    private static final Pattern TIME_TYPE = Pattern.compile("(?i)(TIMESTAMP|DATETIME|TIME)\\b.*|DATETIME2\\b.*");
    private static final Pattern FRACTION = Pattern.compile("\\.(\\d+)");

    private CopyTypes() {
    }

    /**
     * @return the type of the transfers for a decimal. One that is wider than the target takes is mapped as a number without
     *     digits: the target's widest type leaves more room before the decimal point than its digits cut to the maximum
     */
    @NotNull
    static String getDecimalType(
        @NotNull DBPDataSource source,
        @NotNull DBPDataSource target,
        boolean oracle,
        @Nullable String sourceType,
        int precision,
        int scale
    ) {
        boolean digits = precision > 0 && scale != ORACLE_NO_SCALE &&
            !DBStructUtils.isDecimalFloat(new SimpleTypedObject(CommonUtils.notEmpty(sourceType)));
        if (digits) {
            // NUMBER(3,-2) holds 99900, NUMBER(2,5) holds 0.00099
            int wholePrecision = scale < 0 ? precision - scale : Math.max(precision, scale);
            int wholeScale = Math.max(scale, 0);
            String type = map(target, new SourceType(source, "NUMERIC", Types.NUMERIC, DBPDataKind.NUMERIC, wholePrecision, wholeScale));
            Matcher matcher = DIGITS.matcher(type);
            // The mapping leaves more than Oracle's 38 digits as they are
            if (!(oracle && wholePrecision > OracleConstants.NUMERIC_MAX_PRECISION) &&
                matcher.find() && Integer.parseInt(matcher.group(1)) >= wholePrecision && getScale(matcher) >= wholeScale) {
                return type;
            }
        }
        // The name under which every database knows a decimal whose digits are the value's own
        return map(target, new SourceType(source, "DECFLOAT", Types.NUMERIC, DBPDataKind.NUMERIC, null, null));
    }

    /**
     * The JDBC type that holds every number of a column of SQLite, whose type says nothing of its values. The driver tells the type
     * of the first row only, and calls numbers of 8 bytes REAL and FLOAT, which are 4 bytes elsewhere.
     *
     * @return the given type for a column of other values
     * @throws AIToolArgumentException a value is no number
     */
    static int getSQLiteNumberType(
        @NotNull SQLiteDataSource source,
        @NotNull List<List<Object>> rows,
        int column,
        @NotNull String name,
        int type,
        @NotNull String typeName
    ) throws AIToolArgumentException {
        boolean real = type == Types.REAL || type == Types.FLOAT || type == Types.DOUBLE;
        boolean decimal = type == Types.DECIMAL || type == Types.NUMERIC;
        boolean truth = type == Types.BOOLEAN;
        if (!real && !decimal && !truth && !INTEGER_TYPES.contains(type)) {
            return type;
        }
        long min = 0;
        long max = 0;
        boolean fraction = false;
        for (int r = 0; r < rows.size(); r++) {
            Object value = rows.get(r).get(column);
            if (value instanceof Double) {
                fraction = true;
            } else if (value instanceof Number number) {
                min = Math.min(min, number.longValue());
                max = Math.max(max, number.longValue());
            } else if (value != null && !(value instanceof Boolean)) {
                throw new AIToolArgumentException("Row " + (r + 1) + ", column '" + name + "': the value is no number, but this SQLite" +
                    " column has the type of numbers. No table was created. Create the target table with a type that holds both (such" +
                    " as a text type), then copy with createTarget false.");
            }
        }
        if (decimal) {
            return type;
        }
        if (real || fraction) {
            boolean exact = min < -MAX_EXACT_DOUBLE || max > MAX_EXACT_DOUBLE || !real &&
                source.getLocalDataType(typeName) instanceof SQLiteDataType dataType && dataType.getAffinity() == SQLiteAffinity.NUMERIC;
            return exact ? Types.NUMERIC : Types.DOUBLE;
        }
        if (min < Integer.MIN_VALUE || max > Integer.MAX_VALUE) {
            return Types.BIGINT;
        }
        boolean small = truth ? min == 0 && max <= 1 : min >= Short.MIN_VALUE && max <= Short.MAX_VALUE;
        return small || type == Types.BIGINT ? type : Types.INTEGER;
    }

    /**
     * The type of a time for a database that has no types of its own in the portable list.
     */
    @NotNull
    static String getTimeType(
        @NotNull DBPDataSource source,
        @NotNull DBPDataSource target,
        @NotNull String sourceType,
        int jdbcType,
        int fractionDigits
    ) {
        return map(target, new SourceType(source, sourceType, jdbcType, DBPDataKind.DATETIME, null, fractionDigits));
    }

    /**
     * The type of the transfers for a column of geometries.
     *
     * @return null for a column of other values
     */
    @Nullable
    static String getGeometryType(@NotNull DBPDataSource source, @NotNull DBPDataSource target, @NotNull DBSTypedObject column) {
        SourceType type = new SourceType(source, column.getTypeName(), column.getTypeID(), column.getDataKind(), null, null);
        return GISGeometryLimits.isGeometryColumn(type) ? map(target, type) : null;
    }

    @NotNull
    private static String map(@NotNull DBPDataSource target, @NotNull SourceType type) {
        return DBStructUtils.mapTargetDataType(target, type, true);
    }

    private static int getScale(@NotNull Matcher digits) {
        return digits.group(2) == null ? 0 : Integer.parseInt(digits.group(2));
    }

    /**
     * Rounds the numbers of a column to the digits of its new type, before the table is created.
     *
     * @return what the copy changes, for the answer; null if nothing
     * @throws AIToolArgumentException a number does not fit
     */
    @Nullable
    static String fitNumbers(
        @NotNull List<List<Object>> rows,
        int column,
        @NotNull String name,
        @NotNull String type,
        @NotNull DBPDataSource target,
        boolean oracle
    ) throws AIToolArgumentException {
        Matcher matcher = DIGITS.matcher(type);
        boolean sqlite = target instanceof SQLiteDataSource;
        // SQLite doesn't keep to the digits of a type
        boolean fixed = !sqlite && matcher.find();
        CreatedDecimal created = fixed
            ? new CreatedDecimal(target, type, Integer.parseInt(matcher.group(1)), getScale(matcher), number -> getScale(matcher))
            : new CreatedDecimal(target, type, null, null, sqlite ? SQLiteTableColumn::getNumericScale
                : oracle ? OracleTableColumn::getNumberScale : BigDecimal::scale);
        int rounded = 0;
        for (int r = 0; r < rows.size(); r++) {
            Object value = rows.get(r).get(column);
            if (value == null || value instanceof Double number && !Double.isFinite(number) && holdsNoNumber(target, type, number)) {
                continue;
            }
            if (!DBStructUtils.isNumberHeld(created, value)) {
                throw new AIToolArgumentException("Row " + (r + 1) + ", column '" + name + "': the number " + value +
                    " does not fit " + type + ", the type that this copy gives the column. No table was created. Create the target" +
                    " table with a type that holds it (such as a text type), then copy with createTarget false.");
            }
            BigDecimal number = value instanceof BigDecimal decimal ? decimal.stripTrailingZeros()
                : value instanceof Double ? new BigDecimal(value.toString()).stripTrailingZeros() : null;
            if (number == null || number.signum() == 0) {
                continue;
            }
            Integer keptScale = created.getKeptScale(number);
            if (keptScale != null && number.scale() > keptScale) {
                rounded++;
                if (fixed) {
                    rows.get(r).set(column, number.setScale(keptScale, RoundingMode.HALF_UP));
                }
            }
        }
        return rounded == 0 ? null : "column '" + name + "' (" + type + "): " + rounded + " number(s) have more digits than the type keeps and were rounded";
    }

    /**
     * Whether a new column of the type holds NaN or the infinity. PostgreSQL has the infinities since version 14, and only without digits.
     */
    private static boolean holdsNoNumber(@NotNull DBPDataSource target, @NotNull String type, double value) {
        return target instanceof PostgreDataSource postgre
            ? Double.isNaN(value) || !DIGITS.matcher(type).find() && postgre.isServerVersionAtLeast(14, 0)
            : CopiedObjects.H2_PRODUCT.equals(target.getInfo().getDatabaseProductName()) && type.startsWith("DECFLOAT"); //$NON-NLS-1$
    }

    /**
     * Whether SQLite keeps enough of a number in a NUMERIC column, by the rule of the transfers.
     */
    static boolean isHeldBySQLite(@NotNull DBPDataSource dataSource, @NotNull BigDecimal number) {
        return DBStructUtils.isNumberHeld(
            new CreatedDecimal(dataSource, "NUMERIC", null, null, SQLiteTableColumn::getNumericScale), number);
    }

    /**
     * @return the times of a column that lose digits of their seconds in its new type, for the answer; null if none does
     */
    @Nullable
    static String findCutTimes(
        @NotNull List<List<Object>> rows,
        int column,
        @NotNull String name,
        @NotNull String type,
        boolean sqlServer
    ) {
        if (!TIME_TYPE.matcher(type).matches()) {
            return null;
        }
        Matcher matcher = DIGITS.matcher(type);
        int digits = matcher.find() ? Integer.parseInt(matcher.group(1)) : sqlServer ? SQLSERVER_FRACTION_DIGITS : COMMON_FRACTION_DIGITS;
        int cut = 0;
        for (List<Object> row : rows) {
            if (row.get(column) instanceof String text) {
                Matcher fraction = FRACTION.matcher(text);
                if (fraction.find() && fraction.group(1).length() > digits &&
                    fraction.group(1).substring(digits).chars().anyMatch(c -> c != '0')
                ) {
                    cut++;
                }
            }
        }
        return cut == 0 ? null : "column '" + name + "' (" + type + "): " + cut + " time(s) have more than the " + digits +
            " digits after the second that the type keeps and lost the rest";
    }

    /**
     * A column of the query that reads the source. An object of its database, because the mapping asks the target's own rules
     * about foreign types for those only.
     */
    private static class SourceType extends SimpleTypedObject implements DBSObject {
        private final DBPDataSource dataSource;
        private final int typeId;
        private final DBPDataKind kind;
        @Nullable
        private final Integer precision;
        @Nullable
        private final Integer scale;

        SourceType(
            @NotNull DBPDataSource dataSource,
            @NotNull String name,
            int typeId,
            @NotNull DBPDataKind kind,
            @Nullable Integer precision,
            @Nullable Integer scale
        ) {
            super(name);
            this.dataSource = dataSource;
            this.typeId = typeId;
            this.kind = kind;
            this.precision = precision;
            this.scale = scale;
        }

        @NotNull
        @Override
        public String getName() {
            return getTypeName();
        }

        @Nullable
        @Override
        public String getDescription() {
            return null;
        }

        @Override
        public boolean isPersisted() {
            return false;
        }

        @NotNull
        @Override
        public DBSObject getParentObject() {
            return dataSource;
        }

        @NotNull
        @Override
        public DBPDataSource getDataSource() {
            return dataSource;
        }

        // MySQL takes the types of MariaDB as they are written, and the reverse
        @NotNull
        @Override
        public String getFullTypeName() {
            return precision == null ? getTypeName() : getTypeName() + "(" + precision + "," + scale + ")";
        }

        @Override
        public int getTypeID() {
            return typeId;
        }

        @NotNull
        @Override
        public DBPDataKind getDataKind() {
            return kind;
        }

        @Nullable
        @Override
        public Integer getPrecision() {
            return precision;
        }

        @Nullable
        @Override
        public Integer getScale() {
            return scale;
        }
    }

    /**
     * A column for the rule of the transfers: one that does not exist yet, or one of SQLite, whose type says nothing of its digits.
     */
    private static final class CreatedDecimal extends SourceType implements DBSLimitedDecimal {
        private final Function<BigDecimal, Integer> keptScale;

        CreatedDecimal(
            @NotNull DBPDataSource dataSource,
            @NotNull String name,
            @Nullable Integer precision,
            @Nullable Integer scale,
            @NotNull Function<BigDecimal, Integer> keptScale
        ) {
            super(dataSource, name, Types.NUMERIC, DBPDataKind.NUMERIC, precision, scale);
            this.keptScale = keptScale;
        }

        @Nullable
        @Override
        public Integer getKeptScale(@NotNull BigDecimal number) {
            return keptScale.apply(number);
        }
    }
}
