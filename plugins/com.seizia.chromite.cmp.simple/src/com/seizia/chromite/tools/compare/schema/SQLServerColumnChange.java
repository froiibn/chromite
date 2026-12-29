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
package com.seizia.chromite.tools.compare.schema;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A SQL Server column change ({@code ALTER COLUMN}): whether the server refuses it for the types or for what uses the column,
 * and whether an index on the column can surely be made again after it.
 * <p>
 * 설계: 서버에서 잰 규칙만 모은 순수한 계산이다. 거절될 문장 앞에서 인덱스를 지우거나, 지운 인덱스를 다시 만들지 못하면 인덱스를 잃는다. 그래서 확실하지
 * 않으면 서버가 거절한다고, 인덱스는 만들 수 없다고 답한다.
 * <p>
 * 변경 이력:
 * - 2026-12-28 새로 만듦 (작업 1040, docs/chromite/schema-compare.md "인덱스가 있는 열 바꾸기")
 * - 2026-12-28 ALTER COLUMN에 다시 쓰는 SPARSE와 MASKED를 새 형식이 받는지 답함 (작업 1072, docs/chromite/schema-compare.md
 *   "SQL Server 열이 지키는 성질")
 * - 2026-12-29 SPARSE와 MASKED를 더하거나 지우는 문장을 막는 것({@link #isSparseRefusedBy}, {@link #isMaskRefusedBy})과 XML 스키마 컬렉션
 *   (작업 1076, docs/chromite/schema-compare.md "SQL Server 열의 성질")
 *
 * @param typeBefore      the column's full type name
 * @param typeAfter       the same as before when only the nullability changes
 * @param userType        the new type is a user type, whose base is not known here
 * @param becomesRequired NULL becomes NOT NULL
 * @param becomesNullable NOT NULL becomes NULL
 */
record SQLServerColumnChange(
    @NotNull String typeBefore,
    @NotNull String typeAfter,
    boolean userType,
    boolean becomesRequired,
    boolean becomesNullable
) {

    /**
     * What an index has a column for.
     */
    enum Use {
        KEY,
        INCLUDED,
        CONDITION
    }

    /**
     * The largest key of a nonclustered index. A longer declared key is made with a warning, but fails on a longer value.
     */
    private static final int MAX_KEY_BYTES = 1700;
    /**
     * More than any type without a length takes that can be a key, apart from sql_variant and hierarchyid.
     */
    private static final int MAX_FIXED_BYTES = 17;

    private static final Pattern TYPE = Pattern.compile("([a-z0-9_]+)(?:\\((max|\\d{1,5})(?:,(\\d{1,5}))?\\))?"); //$NON-NLS-1$
    private static final String LENGTH_MAX = "max"; //$NON-NLS-1$
    // With a schema collection
    private static final String XML_OF_SCHEMA = "xml("; //$NON-NLS-1$
    private static final List<String> INTEGERS = List.of("tinyint", "smallint", "int", "bigint"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    private static final Set<String> TEXTS = Set.of("char", "varchar"); //$NON-NLS-1$ //$NON-NLS-2$
    private static final Set<String> NATIONAL_TEXTS = Set.of("nchar", "nvarchar"); //$NON-NLS-1$ //$NON-NLS-2$
    private static final Set<String> VARIABLE_LENGTHS = Set.of("varchar", "nvarchar", "varbinary"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    private static final Set<String> BINARIES = Set.of("binary", "varbinary"); //$NON-NLS-1$ //$NON-NLS-2$
    private static final Set<String> NOT_INCLUDABLE = Set.of("text", "ntext", "image"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    private static final Set<Group> NOT_KEYS = Set.of(Group.OLD_TEXT, Group.IMAGE, Group.XML, Group.CLR);
    private static final Set<Group> NOT_COLUMN_STORE = Set.of(Group.OLD_TEXT, Group.IMAGE, Group.XML, Group.CLR, Group.VARIANT, Group.ROW_VERSION);
    private static final Set<Group> NOT_SPARSE = Set.of(Group.OLD_TEXT, Group.IMAGE, Group.ROW_VERSION);
    private static final Set<String> NOT_SPARSE_TYPES = Set.of("geography", "geometry"); //$NON-NLS-1$ //$NON-NLS-2$
    private static final Pattern MASK = Pattern.compile("(\\w+)\\((.*)\\)"); //$NON-NLS-1$
    private static final Pattern INTEGER = Pattern.compile("-?\\d+"); //$NON-NLS-1$
    private static final Set<String> IDENTITY_TYPES = Set.of("tinyint", "smallint", "int", "bigint", "numeric"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$

    /**
     * The types that ALTER COLUMN converts alike, with the groups it can convert them to ({@link #isConversionRefused} has the exceptions).
     */
    private enum Group {
        NUMBER("tinyint", "smallint", "int", "bigint", "numeric", "money", "smallmoney", "float", "real", "bit"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$
        TEXT("char", "varchar", "nchar", "nvarchar"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        OLD_TEXT("text", "ntext"), //$NON-NLS-1$ //$NON-NLS-2$
        OLD_DATE("datetime", "smalldatetime"), //$NON-NLS-1$ //$NON-NLS-2$
        DATE("date", "time", "datetime2", "datetimeoffset"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        BINARY("binary", "varbinary"), //$NON-NLS-1$ //$NON-NLS-2$
        IMAGE("image"), //$NON-NLS-1$
        UUID("uniqueidentifier"), //$NON-NLS-1$
        XML("xml"), //$NON-NLS-1$
        VARIANT("sql_variant"), //$NON-NLS-1$
        CLR("geography", "geometry", "hierarchyid"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        ROW_VERSION("timestamp", "rowversion"); //$NON-NLS-1$ //$NON-NLS-2$

        private final Set<String> types;

        Group(@NotNull String... types) {
            this.types = Set.of(types);
        }

        @Nullable
        static Group of(@Nullable Type type) {
            for (Group group : values()) {
                if (type != null && group.types.contains(type.name)) {
                    return group;
                }
            }
            return null;
        }

        @NotNull
        private Set<Group> getTargets() {
            return switch (this) {
                case NUMBER -> EnumSet.of(NUMBER, TEXT, OLD_DATE, BINARY, VARIANT);
                case TEXT -> EnumSet.complementOf(EnumSet.of(BINARY, ROW_VERSION));
                case OLD_TEXT -> EnumSet.of(TEXT, XML);
                case OLD_DATE, DATE -> EnumSet.of(OLD_DATE, DATE, TEXT, VARIANT);
                case BINARY -> EnumSet.complementOf(EnumSet.of(OLD_TEXT, DATE, ROW_VERSION));
                case IMAGE -> EnumSet.of(BINARY);
                case UUID -> EnumSet.of(TEXT, BINARY, VARIANT);
                case XML -> EnumSet.of(TEXT, BINARY);
                case VARIANT, CLR, ROW_VERSION -> EnumSet.noneOf(Group.class);
            };
        }
    }

    private record Type(@NotNull String name, @Nullable String length, @Nullable String scale) {
        @Nullable
        static Type parse(@NotNull String type) {
            String text = SchemaComparer.normalizeType(type);
            if (text.startsWith(XML_OF_SCHEMA)) {
                return new Type("xml", null, null); //$NON-NLS-1$
            }
            Matcher matcher = TYPE.matcher(text);
            return matcher.matches() ? new Type(matcher.group(1), matcher.group(2), matcher.group(3)) : null;
        }

        boolean isMax() {
            return LENGTH_MAX.equals(length);
        }
    }

    private boolean isTypeChanged() {
        return userType || !SchemaComparer.normalizeType(typeBefore).equals(SchemaComparer.normalizeType(typeAfter));
    }

    /**
     * The same type with another length, precision or scale, but not (max).
     */
    private boolean isSameType() {
        Type before = Type.parse(typeBefore);
        Type after = Type.parse(typeAfter);
        return !userType && before != null && after != null && before.name.equals(after.name) && before.isMax() == after.isMax();
    }

    /**
     * Whether the server has no conversion from the old type to the new one, whatever the column has. False for a type that is
     * not known here.
     */
    boolean isConversionRefused() {
        Type before = Type.parse(typeBefore);
        Type after = Type.parse(typeAfter);
        Group from = Group.of(before);
        Group to = Group.of(after);
        if (userType || from == null || to == null || before.name.equals(after.name)) {
            return false;
        }
        return !from.getTargets().contains(to)
            || before.isMax() && to == Group.VARIANT
            || NATIONAL_TEXTS.contains(before.name) && to == Group.IMAGE
            || from == Group.OLD_TEXT && to == Group.OLD_TEXT
            || from == Group.BINARY && Set.of("float", "real").contains(after.name) //$NON-NLS-1$ //$NON-NLS-2$
            || Set.of("date", "time").containsAll(Set.of(before.name, after.name)); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Whether a clustered columnstore index, which holds all columns, can't have the new type.
     */
    boolean isRefusedByColumnStore() {
        return userType || NOT_COLUMN_STORE.contains(Group.of(Type.parse(typeAfter)));
    }

    /**
     * Whether the server refuses the change for something else that uses the column or that the column is. The names are the
     * driver's ({@code SQLServerTableColumn.getAlterObstacles}); for one that is not known here, always.
     *
     * @param name the name of what uses the column, or the function of its mask; null when the kind says all
     */
    boolean isRefusedBy(@NotNull String obstacle, @Nullable String name) {
        Type before = Type.parse(typeBefore);
        Type after = Type.parse(typeAfter);
        return switch (obstacle) {
            case "INDEX", "STATISTICS", "PARTITION" -> isRefused(Use.KEY); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            case "CHECK", "DEFAULT" -> isTypeChanged() && !isSameType(); //$NON-NLS-1$ //$NON-NLS-2$
            case "FOREIGN KEY" -> isTypeChanged(); //$NON-NLS-1$
            case "IDENTITY" -> becomesNullable || isTypeChanged() //$NON-NLS-1$
                && (userType || after == null || !IDENTITY_TYPES.contains(after.name) || CommonUtils.toInt(after.scale) != 0);
            // Its rows can't be written again
            case "LEDGER" -> isTypeChanged() //$NON-NLS-1$
                && (userType || before == null || after == null || !before.name.equals(after.name) || !VARIABLE_LENGTHS.contains(after.name));
            case "SPARSE" -> becomesRequired || isTypeChanged() && isSparseRefused(); //$NON-NLS-1$
            case "MASKED" -> isTypeChanged() && (name == null || isMaskRefused(name)); //$NON-NLS-1$
            // Of the table: only a sparse column can't be in one
            case "DATA_COMPRESSION" -> false; //$NON-NLS-1$
            default -> true;
        };
    }

    /**
     * Whether something that uses the column or that the column is keeps the server from {@code ADD SPARSE} and
     * {@code DROP SPARSE}, which write the rows again. The names are those of {@link #isRefusedBy}. An index of the column does too.
     */
    static boolean isSparseRefusedBy(@NotNull String obstacle, boolean add) {
        return switch (obstacle) {
            case "CHECK", "FOREIGN KEY", "MASKED", "SPARSE" -> false; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            case "DATA_COMPRESSION" -> add; //$NON-NLS-1$
            default -> true;
        };
    }

    /**
     * The same for {@code ADD MASKED}. An index with the column in its condition does too.
     */
    static boolean isMaskRefusedBy(@NotNull String obstacle) {
        return switch (obstacle) {
            case "STATISTICS", "INDEX", "PARTITION", "CHECK", "FOREIGN KEY", "DEFAULT", "IDENTITY", "ROWGUIDCOL", "MASKED", "SPARSE", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$
                 "DATA_COMPRESSION" -> false; //$NON-NLS-1$
            default -> true;
        };
    }

    /**
     * Whether the new type can't be sparse.
     */
    boolean isSparseRefused() {
        Type after = Type.parse(typeAfter);
        return userType || Group.of(after) == null || NOT_SPARSE.contains(Group.of(after)) || NOT_SPARSE_TYPES.contains(after.name);
    }

    /**
     * Whether the new type can't have the mask the column has. The server takes a mask on xml with a schema collection
     * without an error, but doesn't keep it, so the values would be readable. The function's name and arguments as the server keeps them, such
     * as {@code partial(1, "x", 1)}, {@code random(1, 5)} and {@code datetime("Y")}.
     */
    boolean isMaskRefused(@NotNull String function) {
        if (SchemaComparer.normalizeType(typeAfter).startsWith(XML_OF_SCHEMA)) {
            return true;
        }
        Matcher mask = MASK.matcher(function.strip());
        Type after = Type.parse(typeAfter);
        if (!mask.matches()) {
            return true;
        }
        String arguments = mask.group(2);
        Group group = userType ? null : Group.of(after);
        return switch (mask.group(1).toLowerCase(Locale.ROOT)) {
            case "default" -> false; //$NON-NLS-1$
            case "email", "partial" -> group != Group.TEXT && group != Group.OLD_TEXT; //$NON-NLS-1$ //$NON-NLS-2$
            case "random" -> group != Group.NUMBER || !isMaskRangeIn(after, arguments); //$NON-NLS-1$
            case "datetime" -> group != Group.DATE && group != Group.OLD_DATE //$NON-NLS-1$
                // The part of the value that is shown as it is: a time has no date and a date no time
                || !("date".equals(after.name) ? "\"Y\" \"M\" \"D\"" : "time".equals(after.name) ? "\"h\" \"m\" \"s\"" : arguments) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                    .contains(arguments.strip());
            default -> true;
        };
    }

    /**
     * Whether both ends of a random mask are values of the number type. An integer type takes them only without a decimal point.
     */
    private static boolean isMaskRangeIn(@NotNull Type type, @NotNull String range) {
        BigDecimal min;
        BigDecimal max;
        switch (type.name) {
            case "tinyint" -> { //$NON-NLS-1$
                min = BigDecimal.ZERO;
                max = BigDecimal.valueOf(255);
            }
            case "smallint" -> { //$NON-NLS-1$
                min = BigDecimal.valueOf(Short.MIN_VALUE);
                max = BigDecimal.valueOf(Short.MAX_VALUE);
            }
            case "int" -> { //$NON-NLS-1$
                min = BigDecimal.valueOf(Integer.MIN_VALUE);
                max = BigDecimal.valueOf(Integer.MAX_VALUE);
            }
            case "bigint" -> { //$NON-NLS-1$
                min = BigDecimal.valueOf(Long.MIN_VALUE);
                max = BigDecimal.valueOf(Long.MAX_VALUE);
            }
            case "numeric" -> { //$NON-NLS-1$
                // The largest whole number: the server rounds the ends to the scale. Without a precision it is 18
                max = BigDecimal.TEN.pow(CommonUtils.toInt(type.length, 18) - CommonUtils.toInt(type.scale)).subtract(BigDecimal.ONE);
                min = max.negate();
            }
            case "smallmoney" -> { //$NON-NLS-1$
                max = BigDecimal.valueOf(214748);
                min = max.negate();
            }
            case "money" -> { //$NON-NLS-1$
                max = BigDecimal.valueOf(922337203685477L);
                min = max.negate();
            }
            case "float", "real" -> { //$NON-NLS-1$ //$NON-NLS-2$
                return true;
            }
            default -> {
                return false;
            }
        }
        for (String end : range.split(",")) { //$NON-NLS-1$
            String text = end.strip();
            if (INTEGERS.contains(type.name) && !INTEGER.matcher(text).matches()) {
                return false;
            }
            try {
                BigDecimal value = new BigDecimal(text);
                if (value.compareTo(min) < 0 || value.compareTo(max) > 0) {
                    return false;
                }
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether the server refuses the change while the index is there. A condition's column can't change at all. A key or an
     * included column can become NULL, and a varchar, nvarchar or varbinary can become longer, but not (max).
     */
    boolean isRefused(@NotNull Use use) {
        if (use == Use.CONDITION || becomesRequired) {
            return true;
        }
        if (!isTypeChanged()) {
            return false;
        }
        Type before = Type.parse(typeBefore);
        Type after = Type.parse(typeAfter);
        return userType || before == null || after == null || !before.name.equals(after.name) || !VARIABLE_LENGTHS.contains(after.name)
            || before.isMax() || after.isMax() || CommonUtils.toInt(before.length) > CommonUtils.toInt(after.length);
    }

    /**
     * Whether the index can be made again after the change, whatever the rows are.
     */
    boolean canBeRemade(@NotNull Use use, boolean unique) {
        if (!isTypeChanged()) {
            return true;
        }
        Type after = Type.parse(typeAfter);
        if (userType || after == null) {
            return false;
        }
        return switch (use) {
            case KEY -> !after.isMax() && Group.of(after) != null && !NOT_KEYS.contains(Group.of(after)) && (!unique || keepsValues());
            case INCLUDED -> !NOT_INCLUDABLE.contains(after.name);
            // The condition compares the column with constants of its old type
            case CONDITION -> keepsValues();
        };
    }

    /**
     * Whether different values stay different, so that a unique index still can be made. The server refuses a change that would
     * cut a text or overflow a number, but rounds and converts the rest without a word.
     */
    private boolean keepsValues() {
        Type before = Type.parse(typeBefore);
        Type after = Type.parse(typeAfter);
        if (before == null || after == null) {
            return false;
        }
        if (INTEGERS.contains(before.name)) {
            return INTEGERS.contains(after.name) || isDecimal(after);
        }
        if (isDecimal(before)) {
            return isDecimal(after) && CommonUtils.toInt(after.scale) >= CommonUtils.toInt(before.scale);
        }
        if (TEXTS.contains(before.name)) {
            return TEXTS.contains(after.name) || NATIONAL_TEXTS.contains(after.name);
        }
        if (NATIONAL_TEXTS.contains(before.name)) {
            return NATIONAL_TEXTS.contains(after.name);
        }
        if (BINARIES.contains(before.name)) {
            return BINARIES.contains(after.name);
        }
        // datetime2, time, datetimeoffset: fractional digits
        return before.name.equals(after.name) && before.length != null && after.length != null
            && CommonUtils.toInt(after.length) >= CommonUtils.toInt(before.length);
    }

    private static boolean isDecimal(@NotNull Type type) {
        // normalizeType calls decimal so
        return "numeric".equals(type.name); //$NON-NLS-1$
    }

    /**
     * Whether a key with the changed column fits the index: one that has become no longer does, as its values did before.
     *
     * @param otherBytes the length of the other key columns
     */
    boolean fitsKey(int otherBytes) {
        int after = getKeyBytes(typeAfter);
        return after <= getKeyBytes(typeBefore) || after + otherBytes <= MAX_KEY_BYTES;
    }

    static int getKeyBytes(@NotNull String typeName) {
        Type type = Type.parse(typeName);
        if (type == null || type.isMax()) {
            return MAX_KEY_BYTES;
        }
        if (NATIONAL_TEXTS.contains(type.name)) {
            return 2 * Math.max(1, CommonUtils.toInt(type.length));
        }
        return TEXTS.contains(type.name) || BINARIES.contains(type.name) ? Math.max(1, CommonUtils.toInt(type.length)) : MAX_FIXED_BYTES;
    }
}
