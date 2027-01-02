/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
package com.seizia.chromite.ext.sqlite.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.GenericTableBase;
import com.seizia.chromite.ext.generic.model.GenericTableColumn;
import com.seizia.chromite.ext.generic.model.GenericUniqueKey;
import com.seizia.chromite.ext.sqlite.SQLiteUtils;
import com.seizia.chromite.ext.sqlite.model.data.SQLiteValueHandler;
import com.seizia.chromite.ext.sqlite.edit.SQLiteTableDefinition;
import com.seizia.chromite.model.DBPNamedObject2;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.impl.DBDummyNumberTransformer;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.struct.DBSAttributeCollation;
import com.seizia.chromite.model.struct.DBSAttributeGenerated;
import com.seizia.chromite.model.struct.DBSAttributeValueGuard;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.DBSLimitedDecimal;
import com.seizia.chromite.model.struct.DBStructUtils;
import org.jkiss.utils.CommonUtils;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * SQLite table column
 *
 * 변경 이력:
 * - 2026-12-27 64비트를 넘는 정수가 반올림되어 저장될 때 거절함({@link #checkWrittenValue}) (작업 937,
 *   docs/chromite/swing-data-transfer.md "정수 열에 들어가지 않는 수")
 * - 2026-12-28 정수 열에 넣는 숫자가 아닌 글자를 거절함: SQLite는 글자를 그대로 저장한다 (작업 952, 같은 문서 "숫자 뒤에 남는 글자")
 * - 2026-12-28 정렬 규칙을 이름으로 주고받음({@link DBSAttributeCollation}): 스키마 비교와 데이터 전송이 새 열에서 말없이 빼서 비교와 UNIQUE가
 *   달라졌다. SQLite의 pragma에 없어 저장된 정의에서 읽고({@link #readCollations}), 묻는 때에만 읽는다 (작업 884,
 *   docs/chromite/schema-compare.md "PostgreSQL과 SQLite의 열 정렬 규칙")
 * - 2026-12-28 형식 없는 열과 ANY로 선언한 열을 구별함({@link #isKeepingValues}) (작업 960, docs/chromite/sqlite-untyped-columns.md)
 * - 2026-12-28 선언한 형식, 생성 식, CHECK를 숨은 속성으로 알려 줌: 스키마 비교가 그 차이를 보인다 (작업 960,
 *   docs/chromite/schema-compare.md "SQLite에서 알리기만 하는 차이")
 * - 2026-12-29 NUMERIC 열이 수의 몇 자리를 지키는지 알려 줌({@link #getKeptScale}) (작업 914, docs/chromite/swing-data-transfer.md "정밀도 없는 수")
 * - 2026-12-29 생성 열의 식을 다른 드라이버처럼 {@link DBSAttributeGenerated}로 알려 줌. 결과 그리드에서 생성 열이 읽기 전용이 된다 (작업 853,
 *   docs/chromite/schema-compare.md "같은 제품의 생성 열")
 * - 2026-12-30 수 열의 NaN을 데이터 전송에 알려 줌({@link #isStoredAsAnother}) (작업 1354, docs/chromite/sqlite-type-mapping.md "NaN과 값이 없는 기하")
 * - 2026-12-30 정수 열만이 아니라 SQLite가 수로 저장하는 모든 열에서, 가까운 실수로 바뀔 수를 거절함({@link #isStoredAsAnother}) (작업 1360,
 *   docs/chromite/sqlite-type-mapping.md "SQLite가 담지 못하는 수")
 * - 2027-01-02 정수의 배열은 정수 형식이 아님({@link #isIntegerType}): {@code INT[]} 열에 {@code {1,2}}를 넣는 것을 거절했다 (작업 1408,
 *   docs/chromite/sqlite-type-mapping.md "이름에 INT가 든 글자 열")
 * - 2027-01-02 번호를 옮기지 않는 데이터 전송의 새 테이블에서 번호 열이 됨({@link #startNumbering}) (작업 1395,
 *   docs/chromite/swing-data-transfer.md "번호를 옮기지 않는 새 테이블")
 * - 2027-01-02 형식이 받지 않는 길이 칸은 편집할 수 없음 (작업 1474, docs/chromite/swing-table-designer.md "형식이 받지 않는 숫자")
 */
public class SQLiteTableColumn extends GenericTableColumn implements DBPNamedObject2, DBSAttributeValueGuard, DBSAttributeCollation,
    DBSLimitedDecimal, DBSAttributeGenerated {

    private static final Log log = Log.getLog(SQLiteTableColumn.class);

    // The one type name whose column is the number of the row when it is the whole primary key. INT and BIGINT are not
    private static final String ROW_NUMBER_TYPE = "INTEGER";

    private static final BigDecimal MIN_INTEGER = BigDecimal.valueOf(Long.MIN_VALUE);
    private static final BigDecimal MAX_INTEGER = BigDecimal.valueOf(Long.MAX_VALUE);

    /** The collation of a column that declares none */
    public static final String COLLATION_BINARY = "BINARY";
    // SQLite refuses a column with a collation that the connection does not know; an application can register more than these
    private static final List<String> COLLATIONS = List.of(COLLATION_BINARY, "NOCASE", "RTRIM");

    // SQLite takes POINT and INTERVAL for integers too, but their values are texts
    private static final Pattern INTEGER_TYPE = Pattern.compile("(?i).*\\b(tiny|small|medium|big)?int(eger|\\d)?\\b.*");
    // INT[], NUMERIC[3], INT ARRAY, ARRAY<INT>. SQL Server's [int] is none
    private static final Pattern ARRAY_TYPE = Pattern.compile("(?i).+\\[\\d*]|.+\\sarray|array\\b.*");
    // What SQLite itself makes a number of
    private static final Pattern NUMERIC_TEXT = Pattern.compile("\\s*[+-]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?\\s*");

    // Null until it is read or set
    @Nullable
    private String collationName;
    private boolean keepingValues;

    public SQLiteTableColumn(GenericTableBase table, String columnName, String typeName, int valueType, int sourceType, int ordinalPosition, long columnSize, long charLength, Integer scale, Integer precision, int radix, boolean notNull, String remarks, String defaultValue, boolean autoIncrement, boolean autoGenerated) {
        super(table, columnName, typeName, valueType, sourceType, ordinalPosition, columnSize, charLength, scale, precision, radix, notNull, remarks, defaultValue, autoIncrement, autoGenerated);
    }

    /**
     * SQLite makes a floating-point number of an integer that needs more than 64 bits, and an INTEGER column keeps a text that is
     * no number as text, both without an error. An empty text is let through, the import of a CSV file gives it for an empty field.
     */
    @Override
    public void checkWrittenValue(@Nullable Object value) throws DBCException {
        if (value instanceof String text && !text.isBlank() && !isNumericText(text) &&
            isIntegerType(CommonUtils.notEmpty(getTypeName()))
        ) {
            throw DBValueFormatting.getNotBoundError(value, this);
        }
        // A NaN is refused when it is bound
        if (value != null && isStoredAsAnotherNumber(value)) {
            throw DBValueFormatting.getOutOfRangeError(value, getName(), this);
        }
    }

    @Nullable
    @Override
    public Integer getKeptScale(@NotNull BigDecimal number) {
        return getNumericScale(number);
    }

    @Override
    public boolean isStoredAsAnother(@NotNull Object value) {
        return CommonUtils.isNaN(value) ? !SQLiteValueHandler.isNaNStoredAsText(this) : isStoredAsAnotherNumber(value);
    }

    private boolean isStoredAsAnotherNumber(@NotNull Object value) {
        SQLiteAffinity affinity = getStorageAffinity();
        if (affinity != SQLiteAffinity.INTEGER && affinity != SQLiteAffinity.NUMERIC) {
            return false;
        }
        BigDecimal number;
        if (value instanceof BigDecimal decimal) {
            number = decimal;
        } else if (value instanceof BigInteger integer) {
            number = new BigDecimal(integer);
        } else if (value instanceof String text && isNumericText(text)) {
            // SQLite makes a number of it
            try {
                number = new BigDecimal(text.trim());
            } catch (NumberFormatException e) {
                // An exponent beyond any number of SQLite
                return true;
            }
        } else {
            return false;
        }
        if (affinity == SQLiteAffinity.NUMERIC) {
            return !DBStructUtils.isNumberKept(this, number);
        }
        if (number.compareTo(MIN_INTEGER) >= 0 && number.compareTo(MAX_INTEGER) <= 0) {
            return false;
        }
        double stored = number.doubleValue();
        return Double.isInfinite(stored) || new BigDecimal(stored).compareTo(number) != 0;
    }

    /**
     * How SQLite itself reads the declared type, by its rules in their order. The model takes DATE and names it doesn't know for texts.
     */
    @NotNull
    private SQLiteAffinity getStorageAffinity() {
        String type = CommonUtils.notEmpty(getTypeName()).toUpperCase(Locale.ENGLISH);
        if (type.contains("INT")) {
            return SQLiteAffinity.INTEGER;
        } else if (type.contains("CHAR") || type.contains("CLOB") || type.contains("TEXT")) {
            return SQLiteAffinity.TEXT;
        } else if (type.isEmpty() || type.contains("BLOB") || isKeepingValues()) {
            return SQLiteAffinity.BLOB;
        } else if (type.contains("REAL") || type.contains("FLOA") || type.contains("DOUB")) {
            return SQLiteAffinity.REAL;
        }
        return SQLiteAffinity.NUMERIC;
    }

    /**
     * For NUMERIC: an integer of 64 bits, any other number is a double.
     *
     * @return {@link #getKeptScale} of a NUMERIC column, also for one that is yet to be created
     */
    @Nullable
    public static Integer getNumericScale(@NotNull BigDecimal number) {
        if (number.scale() <= 0 && number.compareTo(MIN_INTEGER) >= 0 && number.compareTo(MAX_INTEGER) <= 0) {
            return 0;
        }
        double stored = number.doubleValue();
        if (Double.isInfinite(stored)) {
            return null;
        }
        if (new BigDecimal(Double.toString(stored)).compareTo(number) == 0) {
            // 0.1 too: every program shows the double as this number
            return number.scale();
        }
        // The smallest doubles have fewer digits than the others
        return Math.abs(stored) < Double.MIN_NORMAL ? null : (int) Math.floor(-Math.log10(Math.ulp(stored)));
    }

    /**
     * Whether a declared type is one of integers by its name: BIGINT, UNSIGNED BIG INT. SQLite's own rule, any name with INT in it,
     * takes POINT and INT[] too.
     */
    static boolean isIntegerType(@NotNull String typeName) {
        return INTEGER_TYPE.matcher(typeName).matches() && !isArrayType(typeName);
    }

    /**
     * Whether a declared type is one of arrays by its name. Their values are texts in SQLite, as {1,2}.
     */
    static boolean isArrayType(@NotNull String typeName) {
        return ARRAY_TYPE.matcher(typeName).matches();
    }

    /**
     * Whether SQLite reads this text as a number.
     */
    public static boolean isNumericText(@Nullable String text) {
        return text != null && NUMERIC_TEXT.matcher(text).matches();
    }

    @Nullable
    @Override
    public String getCollationName() {
        if (collationName == null && isPersisted() && !getTable().isView()) {
            try {
                readCollations(new VoidProgressMonitor());
            } catch (DBException e) {
                log.debug("Can't read the collation of column " + getName(), e);
            }
        }
        return collationName;
    }

    /**
     * Takes BINARY in place of a collation that SQLite does not have by itself.
     */
    @Override
    public void setCollationName(@Nullable String collationName) {
        this.collationName = collationName == null ? null
            : COLLATIONS.stream().filter(collationName::equalsIgnoreCase).findFirst().orElse(COLLATION_BINARY);
    }

    /**
     * Reads the collations of all columns of the table, which are in one text.
     */
    private void readCollations(@NotNull DBRProgressMonitor monitor) throws DBException {
        GenericTableBase table = getTable();
        SQLiteTableDefinition definition = SQLiteTableDefinition.parse(
            SQLiteUtils.readMasterDefinition(monitor, table, SQLiteObjectType.table, table.getName(), table));
        Map<String, String> collations = definition == null ? Map.of() : definition.getCollations();
        for (GenericTableColumn column : CommonUtils.safeCollection(table.getAttributes(monitor))) {
            if (column instanceof SQLiteTableColumn sqliteColumn && column.isPersisted()) {
                sqliteColumn.readCollation(collations);
            }
        }
        readCollation(collations);
    }

    private void readCollation(@NotNull Map<String, String> collations) {
        if (collationName == null) {
            collationName = collations.getOrDefault(getName().toLowerCase(Locale.ENGLISH), COLLATION_BINARY);
        }
    }

    /**
     * Whether a column of the type ANY keeps every value as it is: a column without a type, which the model gives this name, or
     * one of a STRICT table. A column declared ANY in another table does not: SQLite makes numbers of the texts that look like
     * one ('007' becomes 7), as for NUMERIC.
     */
    public boolean isKeepingValues() {
        return keepingValues;
    }

    public void setKeepingValues(boolean keepingValues) {
        this.keepingValues = keepingValues;
    }

    /**
     * The type with its length, as it is declared: {@code DECIMAL(10,2)}. The model has it without the length. Empty for a
     * column without a type, null when the table's definition is not known.
     */
    @Nullable
    @Property(hidden = true)
    public String getDeclaredType(@NotNull DBRProgressMonitor monitor) throws DBException {
        SQLiteTableDefinition definition = readDefinition(monitor);
        return definition == null ? null : definition.getDeclaredType(getName());
    }

    /**
     * SQLite refuses a value given for a generated column. AUTOINCREMENT takes one.
     */
    @Override
    public boolean isGeneratedAlways() {
        return isAutoGenerated() && !isAutoIncrement();
    }

    @Nullable
    @Override
    public String getGenerationExpression(@NotNull DBRProgressMonitor monitor) throws DBException {
        SQLiteTableDefinition definition = readDefinition(monitor);
        return definition == null ? null : definition.getGenerationExpression(getName());
    }

    @Override
    public boolean isGenerationStored(@NotNull DBRProgressMonitor monitor) throws DBException {
        SQLiteTableDefinition definition = readDefinition(monitor);
        return definition != null && definition.isStoredColumn(getName());
    }

    /**
     * The conditions of the CHECK constraints in the column's definition, null when the table's definition is not known.
     */
    @Nullable
    @Property(hidden = true)
    public List<String> getCheckConditions(@NotNull DBRProgressMonitor monitor) throws DBException {
        SQLiteTableDefinition definition = readDefinition(monitor);
        return definition == null ? null : definition.getChecks(getName());
    }

    @Override
    public boolean startNumbering(@NotNull KeyPlace place, boolean another) {
        if (place != KeyPlace.ONLY || !isIntegerType(getTypeName())) {
            return false;
        }
        // SQLite keeps integers of 8 bytes in every integer type, so nothing but the name changes
        typeName = ROW_NUMBER_TYPE;
        return true;
    }

    @Override
    public boolean isValueNeeded(@NotNull DBCSession session) throws DBCException {
        return isRequired() && !isAutoIncrement() && !isAutoGenerated() && CommonUtils.isEmpty(getDefaultValue())
            && !isRowNumber(session.getProgressMonitor());
    }

    private boolean isRowNumber(@NotNull DBRProgressMonitor monitor) throws DBCException {
        if (!ROW_NUMBER_TYPE.equalsIgnoreCase(getTypeName())) {
            return false;
        }
        try {
            for (GenericUniqueKey key : CommonUtils.safeCollection(getTable().getConstraints(monitor))) {
                if (key.getConstraintType() == DBSEntityConstraintType.PRIMARY_KEY) {
                    var columns = CommonUtils.safeCollection(key.getAttributeReferences(monitor));
                    return columns.size() == 1 && columns.iterator().next().getAttribute() == this;
                }
            }
        } catch (DBException e) {
            throw new DBCException("Can't read the primary key of " + getTable().getName(), e);
        }
        return false;
    }

    @Nullable
    private SQLiteTableDefinition readDefinition(@NotNull DBRProgressMonitor monitor) throws DBException {
        return isPersisted() && getTable() instanceof SQLiteTable table ? table.readDefinition(monitor) : null;
    }

    // Not a property
    @Override
    public boolean isAutoGenerated() {
        return super.isAutoGenerated();
    }

    @Property(viewable = true, editable = true, order = 52, editableExpr = "!object.table.persisted")
    @Override
    public boolean isAutoIncrement() {
        return super.isAutoIncrement();
    }

    @Property(viewable = true, editableExpr = "object.lengthTaken", order = 40, valueRenderer = DBDummyNumberTransformer.class)
    @Override
    public long getMaxLength() {
        return super.getMaxLength();
    }

    // Not a property
    @Override
    public Integer getScale() {
        return super.getScale();
    }

    // Not a property
    @Nullable
    @Override
    public Integer getPrecision() {
        return super.getPrecision();
    }
}
