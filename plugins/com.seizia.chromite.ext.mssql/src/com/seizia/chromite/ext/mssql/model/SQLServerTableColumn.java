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
package com.seizia.chromite.ext.mssql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.exec.DBCConnectException;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.DBPositiveNumberTransformer;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCColumnKeyType;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCTableColumn;
import com.seizia.chromite.model.meta.*;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.rdb.DBSTableColumn;
import com.seizia.chromite.model.struct.rdb.DBSTableConstraintColumn;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.Pair;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * SQLServerTableColumn
 *
 * 변경 이력:
 * - 2026-12-11 Chromite: IDENTITY 시작값·증가값({@link IdentityInfo})을 숨은 속성으로 내놓고 새 열에서 정할 수 있게 함. 새 열은 SQL Server의
 *   기본값(1, 1)에서 시작하고 저장되지 않은 열은 DB를 읽지 않는다. 카탈로그 값이 NULL이면 기본값을 둔다(0이면 {@code IDENTITY(0,0)}).
 *   전에는 새 열에 값을 넣을 길이 없어 Schema Compare가 만든 표가 원본 {@code IDENTITY(5,2)}에도 {@code IDENTITY(1,1)}이었고, 시작값·증가값을 비교하지도 않았다 (앱 변경 #281,
 *   docs/chromite/schema-compare.md "SQL Server IDENTITY 시작값·증가값")
 * - 2026-12-19 Chromite: 계산 열, rowversion, IDENTITY는 데이터베이스가 늘 값을 만드는 열({@link #isGeneratedAlways()}): 결과 그리드에서
 *   읽기 전용 (결함 460, docs/chromite/swing-grid-editing.md "데이터베이스가 만드는 열")
 * - 2026-12-20 Chromite: 스키마가 붙은 형식 이름({@code sales.phone})은 표의 데이터베이스에서 사용자 정의 형식을 찾고({@link #setTypeName}),
 *   datetime2·time·datetimeoffset의 괄호 값 하나는 소수 초 자릿수(scale)로 받음({@link #setFullTypeName}). 전에는 Schema Compare가
 *   새 열의 {@code dbo.code}를 찾지 못해 다른 형식으로 썼고 {@code datetime2(3)}을 {@code datetime2(0)}으로 썼다 (결함 548,
 *   docs/chromite/schema-compare.md "사용자 정의 형식")
 * - 2026-12-20 Chromite: 기본값 제약 조건의 설명({@link #getDefaultConstraintDescription})과 시스템 이름 여부를 열 목록과 함께 읽음. 테이블 DDL이
 *   제약 조건 이름과 그 설명을 쓴다 (결함 589, docs/chromite/mssql-schema-ddl.md "설명")
 * - 2026-12-22 Chromite: 확장 속성 문장의 수준 1 종류가 열의 테이블·뷰의 것. 전에는 늘 {@code 'Table'}이라 뷰 열의 확장 속성이 15135
 *   오류였다 (결함 685, docs/chromite/model-fixes.md "SQL Server 뷰의 확장 속성")
 * - 2026-12-26 Chromite: 열쇠 아이콘이 기본 키의 열을 뜻함({@link #isInUniqueKey}). 전에는 IDENTITY 열에 보이고, IDENTITY가 아닌 기본 키 열에는
 *   없었다 (작업 757, docs/chromite/column-key-icons.md)
 * - 2026-12-28 Chromite: 기원전 날짜와 율리우스력에만 있는 윤일을 거절함({@link #checkWrittenValue}). 드라이버가 서기 날짜나 다음 날로 보냈다
 *   (작업 968, docs/chromite/bc-dates.md "다른 달력의 날짜")
 * - 2026-12-28 Chromite: 서버가 열 변경을 거절하게 만드는 것을 숨은 속성으로 알려 줌({@link #getAlterObstacles}): 스키마 비교가 거절될 열을
 *   바꾸지 않고 인덱스를 남긴다 (작업 1040, docs/chromite/schema-compare.md "인덱스가 있는 열 바꾸기")
 * - 2026-12-28 Chromite: ALTER COLUMN에 다시 쓰지 않으면 서버가 말없이 지우는 성질을 읽음({@link #readRepeatedAttributes}): 가림(MASKED)이
 *   지워지면 보면 안 되는 사용자에게 값이 보인다 (작업 1072, docs/chromite/schema-compare.md "SQL Server 열이 지키는 성질")
 * - 2026-12-28 Chromite: 형식을 바꿀 때 자릿수가 없는 옛 형식의 0을 버림({@link #setDataType}): 글자 열이 {@code datetime2(0)}이 되어
 *   소수 초를 잃었다 (작업 903, docs/chromite/schema-compare.md "바꾸는 열의 크기")
 * - 2026-12-29 Chromite: SPARSE, MASKED, XML 스키마 컬렉션, ROWGUIDCOL, COLUMN_SET을 숨은 속성으로 내놓고 새 열이 원본의 것을 받음
 *   ({@link #copyAttributes}). 새 테이블과 DDL에서 말없이 빠졌다 (작업 1076, docs/chromite/mssql-schema-ddl.md "열의 성질")
 * - 2026-12-29 Chromite: 시스템 버전 관리 테이블의 기간 열({@link #getPeriodClause}). 숨은 열은 새 테이블에서 빠지고 다른 하나는 보통 열이 되었다
 *   (작업 1212, docs/chromite/mssql-schema-ddl.md "시스템 버전 관리 테이블")
 * - 2026-12-29 Chromite: ENCRYPTED({@link #getEncryption})와 FILESTREAM. 말없이 빠져서 새 테이블의 열이 암호화되지 않았고, ALTER COLUMN은 암호화를
 *   풀려 했다 (작업 1212, docs/chromite/mssql-schema-ddl.md "암호화한 열")
 * - 2026-12-29 Chromite: varchar, char, text 열의 코드 페이지에 없는 글자를 거절함({@link #getSessionGuard}). 서버가 {@code 가}를 {@code ?}로,
 *   {@code é}를 {@code e}로 말없이 저장했다 (작업 1242, docs/chromite/swing-data-transfer.md "SQL Server varchar 열의 글자")
 * - 2026-12-29 Chromite: 서버의 이름은 따옴표로 싸인 것처럼 보여도 다시 쌈. 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2026-12-29 Chromite: 계산 열의 식과 PERSISTED를 스키마 비교가 읽고 새 열에 정함 (작업 853,
 *   docs/chromite/schema-compare.md "같은 제품의 생성 열")
 * - 2026-12-29 Chromite: ALTER COLUMN이 DEFAULT 제약 조건을 둔 채 되는지 답함({@link #isDefaultInTheWay}) (작업 1074,
 *   docs/chromite/schema-compare.md "SQL Server 기본값 제약 조건")
 * - 2026-12-30 Chromite: 서버가 로그인에게 정의를 보여 주지 않는 기본값과 계산 열을 없는 것과 구별함({@link #getHiddenDefinition}): 비교의 스크립트가
 *   대상의 기본값을 지웠고, 계산 열이 보통 열로 보였다 (작업 1368, docs/chromite/schema-compare.md "SQL Server의 숨은 기본값과 식")
 * - 2027-01-02 Chromite: {@link #startNumbering}: 번호를 옮기지 않는 데이터 전송의 새 테이블에서 열이 스스로 번호를 매김 (작업 1395,
 *   docs/chromite/swing-data-transfer.md "번호를 옮기지 않는 새 테이블")
 * - 2027-01-02 Chromite: 형식이 받지 않는 길이·정밀도·소수 자릿수 칸은 편집할 수 없음({@link DBSTypeNumbers}). 적은 숫자가 말없이 없어졌다
 *   (작업 1474, docs/chromite/swing-table-designer.md "형식이 받지 않는 숫자")
 */
public class SQLServerTableColumn extends JDBCTableColumn<SQLServerTableBase> implements
    DBSTableColumn, DBSTypedObjectEx, DBPNamedObject2, DBPOrderedObject, DBPHiddenObject,
    SQLServerObject, JDBCColumnKeyType, DBSTypedObjectExt4<SQLServerDataType>, DBPRefreshableObject,
    SQLServerExtendedPropertyOwner, DBSDescriptionEditable, DBSAttributeCollation, DBSAttributeGenerated,
    DBSAttributeValueGuard, DBSAttributeNumbering, DBSTypeNumbers {
    private static final Log log = Log.getLog(SQLServerTableColumn.class);

    private static final int GENERATED_AS_ROW_START = 1;
    private static final int GENERATED_AS_ROW_END = 2;
    private static final int ENCRYPTED_DETERMINISTIC = 1;

    // Before the name of a schema collection whose column takes whole documents only
    private static final String XML_DOCUMENT = "DOCUMENT ";

    // What getHiddenDefinition says
    private static final String HIDDEN_DEFAULT = "DEFAULT";
    private static final String HIDDEN_EXPRESSION = "AS";

    private static final Set<String> TYPES_WITH_MAX = Set.of(
        SQLServerConstants.TYPE_VARCHAR,
        SQLServerConstants.TYPE_NVARCHAR,
        SQLServerConstants.TYPE_VARBINARY
    );
    private static final Set<String> TYPES_WITH_SCALE = Set.of(
        SQLServerConstants.TYPE_DECIMAL,
        SQLServerConstants.TYPE_NUMERIC,
        SQLServerConstants.TYPE_DATETIME2,
        SQLServerConstants.TYPE_TIME,
        SQLServerConstants.TYPE_DATETIMEOFFSET);

    // Those that take an IDENTITY, the last two without decimals only
    private static final Set<String> IDENTITY_TYPES = Set.of("tinyint", "smallint", "int", "bigint", "decimal", "numeric");
    // Their characters are those of the collation's code page
    private static final Set<String> CODE_PAGE_TYPES = Set.of(
        SQLServerConstants.TYPE_CHAR,
        SQLServerConstants.TYPE_VARCHAR,
        SQLServerConstants.TYPE_TEXT);

    private long objectId;
    private int userTypeId;
    private SQLServerDataType dataType;
    private boolean scaleOfCatalog;
    private String collationName;
    private String description;
    private boolean hidden;
    private boolean computedPersisted;
    private String computedDefinition;
    // Without VIEW DEFINITION on the table the server says that there is one, but not what it is
    private boolean computedDefinitionHidden;
    private boolean defaultHidden;
    private boolean sparse;
    private boolean columnSet;
    private boolean rowGuidCol;
    // sys.columns.generated_always_type
    private int generatedAlwaysType;
    // Their values are read when asked for: few columns have them
    private boolean masked;
    private String maskingFunction;
    private long xmlCollectionId;
    private boolean xmlDocument;
    private String xmlSchema;
    private String missingXmlSchema;
    private boolean xmlSchemaUnread;
    // sys.columns.encryption_type
    private int encryptionType;
    private String encryptionAlgorithm;
    private long encryptionKeyId;
    private String encryptionKey;
    private String missingEncryptionKey;
    private boolean encryptionLeftOut;
    private boolean filestream;
    private boolean filestreamLeftOut;
    private String copiedTypeName;
    private String defaultConstraintName;
    private boolean defaultConstraintSystemNamed;
    private String defaultConstraintDescription;
    private IdentityInfo identityInfo = new IdentityInfo();

    private final SQLServerExtendedPropertyCache extendedPropertyCache = new SQLServerExtendedPropertyCache();

    /**
     * IDENTITY(seed, increment) of the column. A new column, and a value the catalog gives as NULL, keep SQL Server's
     * defaults (1, 1), so a seed of 0 or a negative increment read or set is written as it is. Seed and increment are
     * hidden properties: Schema Compare compares them and sets them on a new column (they can't change on a saved column).
     */
    public static class IdentityInfo {
        // SQL Server's IDENTITY without arguments
        private static final long DEFAULT_VALUE = 1;

        private long seedValue = DEFAULT_VALUE;
        private long incrementValue = DEFAULT_VALUE;
        private long lastValue;
        private boolean loaded;

        @Property(hidden = true, editable = true, order = 58)
        public long getSeedValue() {
            return seedValue;
        }

        public void setSeedValue(long seedValue) {
            this.seedValue = seedValue;
        }

        @Property(hidden = true, editable = true, order = 59)
        public long getIncrementValue() {
            return incrementValue;
        }

        public void setIncrementValue(long incrementValue) {
            this.incrementValue = incrementValue;
        }

        @Property(viewable = false, order = 60)
        public long getLastValue() {
            return lastValue;
        }
    }

    /**
     * What a column loses without a word when {@code ALTER COLUMN} doesn't repeat it. The collation is not here: it is read
     * with the column.
     *
     * @param xmlSchema       the argument of the xml type, such as {@code DOCUMENT [dbo].[orders]}
     * @param maskingFunction as the body of a string literal: the server keeps it with its quotes doubled
     * @param encryption      like {@link #getEncryption}: without it the server tries to decrypt the column
     */
    public record RepeatedAttributes(@Nullable String xmlSchema, boolean sparse, @Nullable String maskingFunction, @Nullable String encryption) {
    }

    public static class IdentityInfoValidator implements IPropertyCacheValidator<SQLServerTableColumn> {
        @Override
        public boolean isPropertyCached(@NotNull SQLServerTableColumn object, @NotNull Object propertyId) {
            return object.identityInfo.loaded;
        }
    }

    public SQLServerTableColumn(SQLServerTableBase table) {
        super(table, false);
    }

    public SQLServerTableColumn(
        DBRProgressMonitor monitor,
        SQLServerTableBase table,
        ResultSet dbResult)
        throws DBException {
        super(table, true);
        loadInfo(monitor, dbResult);
    }

    // Copy constructor
    public SQLServerTableColumn(
        DBRProgressMonitor monitor,
        SQLServerTableBase table,
        DBSEntityAttribute source)
        throws DBException {
        super(table, source, false);
        this.description = source.getDescription();
        if (source instanceof SQLServerTableColumn) {
            SQLServerTableColumn mySource = (SQLServerTableColumn) source;
            // Copy
        }
    }

    private void loadInfo(DBRProgressMonitor monitor, ResultSet dbResult)
        throws DBException {
        this.objectId = JDBCUtils.safeGetLong(dbResult, "column_id");

        setName(JDBCUtils.safeGetString(dbResult, "name"));
        setOrdinalPosition(JDBCUtils.safeGetInt(dbResult, "column_id"));

        this.userTypeId = JDBCUtils.safeGetInt(dbResult, "user_type_id");
        this.dataType = getTable().getDatabase().getDataTypeByUserTypeId(monitor, userTypeId);
        if (this.dataType == null) {
            throw new DBCException("Data type '" + userTypeId + "' not found for column '" + getName() + "'");
        }
        if (getDataSource().supportsColumnProperty()) {
            this.maxLength = JDBCUtils.safeGetLong(dbResult, "char_max_length");
        }
        if (this.maxLength == 0) {
            this.maxLength = JDBCUtils.safeGetInt(dbResult, "max_length");
            this.maxLength = SQLServerUtils.getDisplayMaxLength(getDataSource(), getTypeName(), CommonUtils.toInt(this.maxLength));
        }
        setRequired(JDBCUtils.safeGetInt(dbResult, "is_nullable") == 0);
        setScale(JDBCUtils.safeGetInteger(dbResult, "scale"));
        scaleOfCatalog = true;
        setPrecision(JDBCUtils.safeGetInteger(dbResult, "precision"));
        setAutoGenerated(JDBCUtils.safeGetInt(dbResult, "is_identity") != 0);
        setValueType(dataType.getTypeID());

        this.hidden = JDBCUtils.safeGetInt(dbResult, "is_hidden") != 0;
        this.collationName = JDBCUtils.safeGetString(dbResult, "collation_name");
        String dv = JDBCUtils.safeGetString(dbResult, "default_definition");
        String defaultName = JDBCUtils.safeGetString(dbResult, "default_constraint_name");
        this.defaultHidden = dv == null && defaultName != null;
        if (!CommonUtils.isEmpty(dv) || defaultHidden) {
            // Remove redundant brackets
            while (dv != null && dv.startsWith("(") && dv.endsWith(")")) {
                dv = dv.substring(1, dv.length() - 1);
            }
            this.setDefaultValue(dv);
            this.defaultConstraintName = defaultName;
            this.defaultConstraintSystemNamed = JDBCUtils.safeGetInt(dbResult, "default_constraint_system_named") != 0;
            this.defaultConstraintDescription = JDBCUtils.safeGetString(dbResult, "default_constraint_description");
        }
        this.description = JDBCUtils.safeGetString(dbResult, "description");
        this.computedPersisted = JDBCUtils.safeGetInt(dbResult, "is_persisted") != 0;
        this.computedDefinition = JDBCUtils.safeGetString(dbResult, "computed_definition");
        this.computedDefinitionHidden = computedDefinition == null && JDBCUtils.safeGetBoolean(dbResult, "is_computed");
        this.sparse = JDBCUtils.safeGetBoolean(dbResult, "is_sparse");
        this.columnSet = JDBCUtils.safeGetBoolean(dbResult, "is_column_set");
        this.rowGuidCol = JDBCUtils.safeGetBoolean(dbResult, "is_rowguidcol");
        this.generatedAlwaysType = JDBCUtils.safeGetInt(dbResult, "generated_always_type");
        this.masked = JDBCUtils.safeGetBoolean(dbResult, "is_masked");
        this.xmlCollectionId = JDBCUtils.safeGetLong(dbResult, "xml_collection_id");
        this.xmlDocument = JDBCUtils.safeGetBoolean(dbResult, "is_xml_document");
        this.encryptionType = JDBCUtils.safeGetInt(dbResult, "encryption_type");
        this.encryptionAlgorithm = JDBCUtils.safeGetString(dbResult, "encryption_algorithm_name");
        this.encryptionKeyId = JDBCUtils.safeGetLong(dbResult, "column_encryption_key_id");
        this.filestream = JDBCUtils.safeGetBoolean(dbResult, "is_filestream");
    }

    @NotNull
    @Override
    public SQLServerDataSource getDataSource() {
        return getTable().getDataSource();
    }

    //@Property(viewable = true, editable = true, updatable = true, order = 20, listProvider = ColumnTypeNameListProvider.class)
    @NotNull
    public String getFullTypeName() {
        if (dataType == null) {
            return String.valueOf(userTypeId);
        }

        String typeName = dataType.getName();
        String typeModifiers = SQLUtils.getColumnTypeModifiers(getDataSource(), this, typeName, dataType.getDataKind());
        return typeModifiers == null ? typeName : (typeName + CommonUtils.notEmpty(typeModifiers));
    }

    @NotNull
    @Override
    public String getTypeName() {
        return dataType == null ? String.valueOf(userTypeId) : dataType.getTypeName();
    }

    /**
     * A name with a schema ({@code sales.phone}, quoted or not) is a user type of the table's database. The inherited
     * lookup asks the data source, which knows the system types only, and left the column's type unchanged, so a new
     * column given {@code dbo.code} kept the type it had before.
     */
    @Override
    public void setTypeName(@NotNull String typeName) throws DBException {
        SQLServerDataType userType = findUserType(typeName);
        if (userType == null) {
            super.setTypeName(typeName);
            return;
        }
        setDataType(userType);
        setValueType(userType.getTypeID());
    }

    @Nullable
    private SQLServerDataType findUserType(@NotNull String typeName) throws DBException {
        SQLDialect dialect = getDataSource().getSQLDialect();
        String[] parts = SQLUtils.splitFullIdentifier(typeName, dialect.getStructSeparator(), dialect.getIdentifierQuoteStrings());
        if (parts.length != 2) {
            return null;
        }
        for (SQLServerDataType type : getTable().getDatabase().getDataTypes(new VoidProgressMonitor())) {
            // The type's SQL name is schema.name (the type keeps no schema object), compared without quotes
            if (type.isUserType() && Arrays.equals(parts, SQLUtils.splitFullIdentifier(
                type.getFullyQualifiedName(DBPEvaluationContext.DDL), dialect.getStructSeparator(), dialect.getIdentifierQuoteStrings()))) {
                return type;
            }
        }
        return null;
    }

    /**
     * SQL Server writes the fractional seconds of datetime2, time and datetimeoffset from the scale
     * ({@link SQLServerDialectBase#getColumnTypeModifiers}). The inherited parse puts a single modifier into the length and
     * the precision only, so a new column given {@code datetime2(3)} was written {@code datetime2(0)}.
     */
    @Override
    public void setFullTypeName(@NotNull String fullTypeName) throws DBException {
        super.setFullTypeName(fullTypeName);
        int start = fullTypeName.indexOf('(');
        int end = start == -1 ? -1 : fullTypeName.indexOf(')', start);
        if (end == -1) {
            return;
        }
        String plainTypeName = fullTypeName.substring(0, start).trim();
        String modifier = fullTypeName.substring(start + 1, end).trim();
        if (modifier.indexOf(',') == -1 && (SQLServerConstants.TYPE_DATETIME2.equalsIgnoreCase(plainTypeName)
            || SQLServerConstants.TYPE_TIME.equalsIgnoreCase(plainTypeName)
            || SQLServerConstants.TYPE_DATETIMEOFFSET.equalsIgnoreCase(plainTypeName))) {
            setScale(CommonUtils.toInt(modifier, -1));
        }
    }

    @Override
    @Property(viewable = true, editable = true, updatable = true, order = 40, listProvider = DataTypeListProvider.class)
    public DBSDataType getDataType() {
        return dataType;
    }

    /**
     * The catalog has scale 0 for a type without a scale. A new type must not take it: a varchar column changed to
     * datetime2 was written {@code datetime2(0)}, which rounds to seconds. A 0 that the user gave stays.
     */
    @Override
    public void setDataType(@NotNull SQLServerDataType dataType) {
        if (scaleOfCatalog && this.dataType != null && !TYPES_WITH_SCALE.contains(this.dataType.getTypeName())
            && CommonUtils.toInt(getScale()) == 0) {
            setScale(null);
        }
        this.dataType = dataType;
        this.typeName = dataType.getTypeName();
    }

    @Override
    @Property(viewable = true, editableExpr = "object.lengthTaken", updatableExpr = "object.lengthTaken", order = 41)
    public long getMaxLength() {
        return super.getMaxLength();
    }

    @Nullable
    @Override
    @Property(viewable = true, editableExpr = "object.scaleTaken", updatableExpr = "object.scaleTaken", valueRenderer = DBPositiveNumberTransformer.class, order = 43)
    public Integer getScale() {
        return super.getScale();
    }

    /**
     * The dialect writes {@code bit(7)}, which the server refuses.
     */
    @Override
    public boolean isPrecisionTaken() {
        return !SQLServerConstants.TYPE_BIT.equalsIgnoreCase(getTypeName()) && DBSTypeNumbers.super.isPrecisionTaken();
    }

    @Override
    public void setScale(@Nullable Integer scale) {
        super.setScale(scale);
        scaleOfCatalog = false;
    }

    @Nullable
    @Override
    @Property(viewable = true, editableExpr = "object.precisionTaken", updatableExpr = "object.precisionTaken", valueRenderer = DBPositiveNumberTransformer.class, order = 44)
    public Integer getPrecision() {
        return super.getPrecision();
    }

    @Property(viewable = true, editable = true, updatable = true, order = 50)
    @Override
    public boolean isRequired() {
        return super.isRequired();
    }

    @Override
    public boolean isAutoGenerated() {
        // Computed columns are "auto-generated" (from supplied definition)
        return super.isAutoGenerated() || isTimestamp() || isComputed();
    }

    public boolean isComputed() {
        return computedDefinitionHidden || CommonUtils.isNotEmpty(computedDefinition);
    }

    /**
     * Whether the column has a default that the server doesn't show to this login. One that is set here replaces it.
     */
    public boolean isDefaultHidden() {
        return defaultHidden && CommonUtils.isEmpty(getDefaultValue());
    }

    /**
     * The clause of the column whose definition the server doesn't show to this login: {@code DEFAULT}, {@code AS} for a computed
     * column, or null. The column must not look as if it had none.
     */
    @Nullable
    @Property(hidden = true)
    public String getHiddenDefinition() {
        return computedDefinitionHidden ? HIDDEN_EXPRESSION : isDefaultHidden() ? HIDDEN_DEFAULT : null;
    }

    /**
     * Computed and rowversion values are always made by the server. An IDENTITY value is given only with IDENTITY_INSERT
     * on, which the result set editor doesn't set, and is never updated.
     */
    @Override
    public boolean isGeneratedAlways() {
        return isAutoGenerated();
    }

    @Nullable
    @Override
    public String getGenerationExpression(@NotNull DBRProgressMonitor monitor) {
        return CommonUtils.nullIfEmpty(computedDefinition);
    }

    @Override
    public boolean isGenerationStored(@NotNull DBRProgressMonitor monitor) {
        return computedPersisted;
    }

    @Override
    public void setGeneration(@NotNull String expression, boolean stored) {
        setComputedDefinition(expression);
        this.computedPersisted = stored;
    }

    /**
     * The server refuses such a day of a datetimeoffset itself: it gets the value as text.
     */
    @Override
    public void checkWrittenValue(@Nullable Object value) throws DBCException {
        if (value != null && getTypeID() != Types.TIME && getDataKind() == DBPDataKind.DATETIME &&
            !SQLServerConstants.TYPE_DATETIMEOFFSET.equals(getTypeName()) && !DateTimeDataFormatter.isGregorianDay(value)
        ) {
            throw DBValueFormatting.getOtherCalendarError(value, this);
        }
    }

    @NotNull
    @Override
    public DBSAttributeValueGuard getSessionGuard(@NotNull DBCSession session, @NotNull NullUse nullUse) {
        SQLServerDataType type = dataType == null ? null : dataType.getSystemDataType();
        if (type == null || CommonUtils.isEmpty(collationName) || !CODE_PAGE_TYPES.contains(type.getName())) {
            return this;
        }
        String columnType = getFullTypeName();
        return value -> getDataSource().checkCodePage(session.getProgressMonitor(), getName(), columnType, collationName, value);
    }

    public boolean isTimestamp() {
        return dataType.getName().equals(SQLServerConstants.TYPE_TIMESTAMP);
    }

    @Property(viewable = true, editable = true, order = 55)
    public boolean isIdentity() {
        // We have to do that to avoid treating computed column as an identity column (see #isAutoGenerated)
        return super.isAutoGenerated();
    }

    public void setIdentity(boolean identity) {
        super.setAutoGenerated(identity);
    }

    @Override
    public boolean isNumbering() {
        return isIdentity();
    }

    @Override
    public boolean startNumbering(@NotNull KeyPlace place, boolean another) {
        SQLServerDataType type = dataType == null ? null : dataType.getSystemDataType();
        if (another || type == null || !IDENTITY_TYPES.contains(type.getName()) || CommonUtils.toInt(getScale()) != 0) {
            return false;
        }
        setIdentity(true);
        return true;
    }

    @Override
    public boolean isValueNeeded(@NotNull DBCSession session) {
        return isRequired() && !isAutoGenerated() && CommonUtils.isEmpty(getDefaultValue()) && !isDefaultHidden();
    }

    @Property(viewable = true, editable = true, updatable = true, order = 70)
    @Override
    public String getDefaultValue() {
        return super.getDefaultValue();
    }

    @Nullable
    public String getDefaultConstraintName() {
        return defaultConstraintName;
    }

    /**
     * Whether the server made up the default constraint's name ({@code DF__<table>__<column>__<hash>}): a DDL that runs elsewhere
     * gets another such name, so it can't name the constraint.
     */
    public boolean isDefaultConstraintSystemNamed() {
        return defaultConstraintSystemNamed;
    }

    /**
     * The description of the default constraint (its own MS_Description, not the column's), read with the column list.
     */
    @Nullable
    public String getDefaultConstraintDescription() {
        return defaultConstraintDescription;
    }

    @NotNull
    @Override
    public DBPDataKind getDataKind() {
        return dataType == null ? DBPDataKind.UNKNOWN : dataType.getDataKind();
    }

    @Nullable
    @Override
    @Property(viewable = true, editable = true, updatable = true, order = 75)
    public String getCollationName() {
        return collationName;
    }

    @Override
    public void setCollationName(@Nullable String collationName) {
        this.collationName = collationName;
    }

    @Property(editable = true, order = 76)
    public String getComputedDefinition() {
        return computedDefinition;
    }

    public void setComputedDefinition(String computedDefinition) {
        this.computedDefinition = computedDefinition;
        this.computedDefinitionHidden = false;
    }

    @Property(editable = true, order = 77)
    public boolean isComputedPersisted() {
        return computedPersisted;
    }

    public void setComputedPersisted(boolean computedPersisted) {
        this.computedPersisted = computedPersisted;
    }

    @Property(hidden = true, editable = true, updatable = true)
    public boolean isSparse() {
        return sparse;
    }

    public void setSparse(boolean sparse) {
        this.sparse = sparse;
    }

    /**
     * Whether the column has all sparse columns of the table in one XML value. It can only be made so.
     */
    @Property(hidden = true)
    public boolean isColumnSet() {
        return columnSet;
    }

    @Property(hidden = true, editable = true, updatable = true)
    public boolean isRowGuidCol() {
        return rowGuidCol;
    }

    public void setRowGuidCol(boolean rowGuidCol) {
        this.rowGuidCol = rowGuidCol;
    }

    /**
     * Whether the column has the start of the time in which a row of a temporal table is valid.
     */
    public boolean isPeriodStart() {
        return generatedAlwaysType == GENERATED_AS_ROW_START;
    }

    /**
     * Whether the column has the end of that time.
     */
    public boolean isPeriodEnd() {
        return generatedAlwaysType == GENERATED_AS_ROW_END;
    }

    /**
     * What makes the column one of a temporal table's period, as its declaration has it, null for another column. Such a column
     * can be hidden, but it belongs to the table's definition.
     */
    @Nullable
    @Property(hidden = true)
    public String getPeriodClause() {
        return !isPeriodStart() && !isPeriodEnd() ? null
            : "GENERATED ALWAYS AS ROW " + (isPeriodStart() ? "START" : "END") + (hidden ? " HIDDEN" : "");
    }

    /**
     * How the client encrypts the column's values (Always Encrypted), as the declaration has it, null for another column. Fails
     * like {@link #getMaskingFunction}.
     */
    @Nullable
    @Property(hidden = true)
    public String getEncryption(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (encryptionType == 0) {
            return null;
        }
        if (encryptionKey == null) {
            encryptionKey = readAttribute(monitor, session -> readEncryptionKey(session, encryptionKeyId));
        }
        return getEncryptionClause(encryptionType, encryptionAlgorithm, encryptionKey);
    }

    @NotNull
    private String getEncryptionClause(int type, @NotNull String algorithm, @NotNull String key) {
        return "ENCRYPTED WITH (COLUMN_ENCRYPTION_KEY = " + getDataSource().getSQLDialect().getQuotedObjectName(key) + ", ENCRYPTION_TYPE = "
            + (type == ENCRYPTED_DETERMINISTIC ? "DETERMINISTIC" : "RANDOMIZED") + ", ALGORITHM = '" + algorithm + "')";
    }

    @NotNull
    private String readEncryptionKey(@NotNull JDBCSession session, long keyId) throws SQLException, DBException {
        String name = JDBCUtils.queryString(session,
            "SELECT name FROM " + getSystemTableName("column_encryption_keys") + " WHERE column_encryption_key_id = ?", keyId);
        if (CommonUtils.isEmpty(name)) {
            throw new DBException("Can't read the column encryption key of the column " + getName());
        }
        return name;
    }

    /**
     * The column encryption key that a new column needs and its database doesn't have.
     */
    @Nullable
    @Property(hidden = true)
    public String getMissingEncryptionKey() {
        return missingEncryptionKey;
    }

    /**
     * Whether a new column isn't encrypted, unlike the one it is made like.
     */
    public boolean isEncryptionLeftOut() {
        return encryptionLeftOut;
    }

    /**
     * Whether the values are in files of the server.
     */
    @Property(hidden = true)
    public boolean isFilestream() {
        return filestream;
    }

    /**
     * Whether a new column has no FILESTREAM, unlike the one it is made like: that needs a filegroup and a setting of the server.
     */
    public boolean isFilestreamLeftOut() {
        return filestreamLeftOut;
    }

    /**
     * The function of the data mask as the body of a string literal, null without a mask. Fails when there is one that can't be
     * read: the column must not look like one without a mask.
     */
    @Nullable
    @Property(hidden = true, editable = true, updatable = true)
    public String getMaskingFunction(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (masked && maskingFunction == null) {
            maskingFunction = readAttribute(monitor, this::readMaskingFunction);
        }
        return maskingFunction;
    }

    public void setMaskingFunction(@Nullable String maskingFunction) {
        this.maskingFunction = maskingFunction;
        this.masked = maskingFunction != null;
    }

    /**
     * The argument of the xml type ({@link RepeatedAttributes#xmlSchema}), null without a schema collection. Fails like
     * {@link #getMaskingFunction}.
     */
    @Nullable
    @Property(hidden = true, editable = true, updatable = true)
    public String getXmlSchema(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (xmlCollectionId != 0 && xmlSchema == null) {
            xmlSchema = readAttribute(monitor, session -> readXmlSchema(session, xmlCollectionId, xmlDocument));
        }
        return xmlSchema;
    }

    public void setXmlSchema(@Nullable String xmlSchema) {
        this.xmlSchema = xmlSchema;
        this.xmlCollectionId = 0;
    }

    /**
     * Whether the server doesn't show which schema collection the column, or the one it is made like, has: the right to read a
     * table doesn't include the collections of its columns. Then the DDL and a new column are plain xml with a comment: unlike
     * a mask, a collection hides no value. An error that isn't about the collection, such as a lost connection, is thrown.
     */
    public boolean isXmlSchemaUnread(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (!xmlSchemaUnread) {
            try {
                getXmlSchema(monitor);
            } catch (DBException e) {
                for (Throwable cause = e; cause != null; cause = cause.getCause()) {
                    if (cause instanceof DBCConnectException) {
                        throw e;
                    }
                }
                if (monitor.isCanceled() || DBExecUtils.isAnswerLost(getDataSource(), e) || DBExecUtils.isExecutionCanceled(getDataSource(), e)
                    || DBExecUtils.discoverErrorType(getDataSource(), e) == DBPErrorAssistant.ErrorType.TRANSACTION_ABORTED) {
                    throw e;
                }
                log.debug("Can't read the XML schema collection of " + getName(), e);
                return true;
            }
        }
        return xmlSchemaUnread;
    }

    /**
     * The schema collection a new column can't have because its database has none of this name.
     */
    @Nullable
    @Property(hidden = true)
    public String getMissingXmlSchema(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (missingXmlSchema == null && !isPersisted() && xmlSchema != null && !isXmlSchemaThere(monitor, xmlSchema)) {
            return xmlSchema;
        }
        return missingXmlSchema;
    }

    /**
     * Whether a new column has the type of the column it is made like ({@link #copyAttributes}): what the server takes with that
     * type it may refuse with another.
     */
    public boolean isCopiedType() {
        return copiedTypeName == null || copiedTypeName.equals(getTypeName());
    }

    /**
     * Gives a new column the attributes of another SQL Server column, which can be of another database. A collection of the
     * source table's schema is looked for in the schema of this table.
     *
     * @param wholeTable the table is made too: a saved table can have what refuses SPARSE and ROWGUIDCOL
     * @param likeSource whether the table is or gets like the source's: only then it can be a column set, or in a new table a
     *                    period column
     */
    public void copyAttributes(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLServerTableColumn source,
        boolean wholeTable,
        boolean likeSource
    ) throws DBException {
        this.copiedTypeName = source.getTypeName();
        this.sparse = wholeTable && source.isSparse();
        this.rowGuidCol = wholeTable && source.isRowGuidCol();
        this.columnSet = likeSource && source.isColumnSet();
        if (likeSource && !getTable().isPersisted()) {
            this.generatedAlwaysType = source.isPeriodStart() || source.isPeriodEnd() ? source.generatedAlwaysType : 0;
            this.hidden = generatedAlwaysType != 0 && source.isHidden();
        }
        if (source.encryptionType != 0) {
            // A data transfer writes values that the server takes from a client with the key only
            this.encryptionLeftOut = !likeSource;
            if (likeSource) {
                source.getEncryption(monitor);
                String key = source.encryptionKey;
                if (readAttribute(monitor, session -> JDBCUtils.queryString(session,
                    "SELECT name FROM " + getSystemTableName("column_encryption_keys") + " WHERE name = ?", key)) == null) {
                    this.missingEncryptionKey = key;
                } else {
                    this.encryptionType = source.encryptionType;
                    this.encryptionAlgorithm = source.encryptionAlgorithm;
                    this.encryptionKey = key;
                }
            }
        }
        this.filestreamLeftOut = source.filestream;
        setMaskingFunction(source.getMaskingFunction(monitor));
        this.xmlSchemaUnread = source.isXmlSchemaUnread(monitor);
        String collection = xmlSchemaUnread ? null : source.getXmlSchema(monitor);
        if (collection != null) {
            String document = collection.startsWith(XML_DOCUMENT) ? XML_DOCUMENT : "";
            String name = collection.substring(document.length());
            String sourceSchema = quoteName(source.getTable().getSchema().getName()) + ".";
            if (name.startsWith(sourceSchema)) {
                name = quoteName(getTable().getSchema().getName()) + "." + name.substring(sourceSchema.length());
            }
            if (isXmlSchemaThere(monitor, name)) {
                setXmlSchema(document + name);
            } else {
                missingXmlSchema = name;
            }
        }
    }

    /**
     * What the server's QUOTENAME makes of a name.
     */
    @NotNull
    private static String quoteName(@NotNull String name) {
        return "[" + name.replace("]", "]]") + "]";
    }

    /**
     * Whether the database of the table has the collection.
     *
     * @param xmlSchema like {@link #getXmlSchema}
     */
    private boolean isXmlSchemaThere(@NotNull DBRProgressMonitor monitor, @NotNull String xmlSchema) throws DBException {
        String name = xmlSchema.startsWith(XML_DOCUMENT) ? xmlSchema.substring(XML_DOCUMENT.length()) : xmlSchema;
        return readAttribute(monitor, session -> JDBCUtils.queryString(session,
            "SELECT x.name FROM " + getSystemTableName("xml_schema_collections") + " x JOIN " + getSystemTableName("schemas")
                + " s ON s.schema_id = x.schema_id WHERE QUOTENAME(s.name) + '.' + QUOTENAME(x.name) = ?", name)) != null;
    }

    @Property(viewable = false, order = 80)
    @Override
    public boolean isHidden() {
        return hidden;
    }

    @Nullable
    @Override
    @Property(viewable = true, editable = true, updatable = true, length = PropertyLength.MULTILINE, order = 100)
    public String getDescription() {
        return description;
    }

    @Override
    public void setDescription(@Nullable String description) {
        this.description = description;
    }

    @Override
    @Property(viewable = false, order = 80)
    public long getObjectId() {
        return objectId;
    }

    @Override
    protected JDBCColumnKeyType getKeyType() {
        return this;
    }

    /**
     * In the primary key, from what is read already: the icon asks while it is painted. The key cache comes first, as it follows
     * a key dropped or created here before the table is refreshed; it can hold a key without its columns (its index was not read).
     */
    @Override
    public boolean isInUniqueKey() {
        List<SQLServerTableUniqueKey> keys = getTable().getContainer().getUniqueConstraintCache().getCachedObjects(getTable());
        if (keys != null) {
            SQLServerTableUniqueKey primaryKey = null;
            for (SQLServerTableUniqueKey key : keys) {
                if (key.getConstraintType() == DBSEntityConstraintType.PRIMARY_KEY) {
                    primaryKey = key;
                    break;
                }
            }
            if (primaryKey == null) {
                return false;
            }
            List<DBSTableConstraintColumn> columns = primaryKey.getAttributeReferences(null);
            if (columns != null) {
                for (DBSTableConstraintColumn column : columns) {
                    if (column.getAttribute() == this || isPersisted() && column.getAttribute() instanceof SQLServerTableColumn keyColumn
                        && keyColumn.isPersisted() && keyColumn.getObjectId() == getObjectId()) {
                        return true;
                    }
                }
                return false;
            }
        }
        Set<Long> keyColumns = getTable().getPrimaryKeyColumns();
        return keyColumns != null && isPersisted() && keyColumns.contains(getObjectId());
    }

    @Override
    public boolean isInReferenceKey() {
        return false;
    }

    @Nullable
    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        extendedPropertyCache.clearCache();
        return this;
    }

    //////////////////////////////////////////////////
    // Extended Properties

    @Association
    @NotNull
    public Collection<SQLServerExtendedProperty> getExtendedProperties(@NotNull DBRProgressMonitor monitor) throws DBException {
        return extendedPropertyCache.getAllObjects(monitor, this);
    }

    @Override
    public long getMajorObjectId() {
        return getTable().getObjectId();
    }

    @Override
    public long getMinorObjectId() {
        return getObjectId();
    }

    @Override
    public Pair<String, SQLServerObject> getExtendedPropertyObject(@NotNull DBRProgressMonitor monitor, int level) {
        switch (level) {
            case 0:
                return new Pair<>("Schema", getTable().getSchema());
            case 1:
                return new Pair<>(getTable().getExtendedPropertyLevelType(), getTable());
            case 2:
                return new Pair<>("Column", this);
            default:
                return null;
        }
    }

    @NotNull
    @Override
    public SQLServerObjectClass getExtendedPropertyObjectClass() {
        return SQLServerObjectClass.OBJECT_OR_COLUMN;
    }

    @NotNull
    @Override
    public SQLServerExtendedPropertyCache getExtendedPropertyCache() {
        return extendedPropertyCache;
    }

    @NotNull
    @Override
    public SQLServerDatabase getDatabase() {
        return getTable().getDatabase();
    }

    @PropertyGroup()
    @LazyProperty(cacheValidator = IdentityInfoValidator.class)
    public IdentityInfo getIdentityInfo(DBRProgressMonitor monitor) throws DBCException {
        if (!identityInfo.loaded) {
            // A column not saved yet has nothing stored: it keeps the values set on it
            if (!isIdentity() || !isPersisted()) {
                identityInfo.loaded = true;
            } else {
                loadIdentityInfo(monitor);
            }
        }
        return identityInfo;
    }

    /**
     * Reads the attributes from the server each time: they are not in the model, and an old value would remove or change a
     * mask. Fails when the column has one that can't be read. By the column's id: a column renamed in the same save has its new
     * name here already, which the server doesn't know yet or another column has.
     */
    @NotNull
    public RepeatedAttributes readRepeatedAttributes(@NotNull DBRProgressMonitor monitor) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read column attributes")) {
            boolean sparse;
            boolean masked;
            boolean document;
            long xmlCollectionId;
            int encryptedAs;
            String algorithm;
            long keyId;
            // All columns: those of later server versions are not there in an earlier one
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT * FROM " + getSystemTableName("columns") + " WHERE object_id = ? AND column_id = ?")) {
                dbStat.setLong(1, getTable().getObjectId());
                dbStat.setLong(2, getObjectId());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (!dbResult.next()) {
                        throw new DBException("Can't read the attributes of the column " + getName());
                    }
                    sparse = JDBCUtils.safeGetBoolean(dbResult, "is_sparse");
                    masked = JDBCUtils.safeGetBoolean(dbResult, "is_masked");
                    document = JDBCUtils.safeGetBoolean(dbResult, "is_xml_document");
                    xmlCollectionId = JDBCUtils.safeGetLong(dbResult, "xml_collection_id");
                    encryptedAs = JDBCUtils.safeGetInt(dbResult, "encryption_type");
                    algorithm = JDBCUtils.safeGetString(dbResult, "encryption_algorithm_name");
                    keyId = JDBCUtils.safeGetLong(dbResult, "column_encryption_key_id");
                }
            }
            return new RepeatedAttributes(xmlCollectionId == 0 ? null : readXmlSchema(session, xmlCollectionId, document), sparse,
                masked ? readMaskingFunction(session) : null,
                encryptedAs == 0 ? null : getEncryptionClause(encryptedAs, algorithm, readEncryptionKey(session, keyId)));
        } catch (SQLException e) {
            throw new DBCException("Error reading the column attributes", e);
        }
    }

    /**
     * The default that the server has, also when another one is set here.
     */
    @NotNull
    public String readDefaultDefinition(@NotNull DBRProgressMonitor monitor) throws DBException {
        String definition = readAttribute(monitor, session -> JDBCUtils.queryString(session,
            "SELECT definition FROM " + getSystemTableName("default_constraints") + " WHERE parent_object_id = ? AND parent_column_id = ?",
            getTable().getObjectId(), getObjectId()));
        if (definition == null) {
            throw new DBException("Can't read the default of the column " + getName());
        }
        return definition;
    }

    /**
     * Whether {@code ALTER COLUMN} to this column's type fails while the column has its DEFAULT constraint (5074). The server takes
     * another length, other digits, collation and nullability with the constraint in place, but no other type and no change
     * from or to {@code max}.
     */
    public boolean isDefaultInTheWay(@NotNull DBRProgressMonitor monitor) throws DBException {
        // The model has the new type already
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read column type");
             JDBCPreparedStatement dbStat = session.prepareStatement(
                 "SELECT user_type_id, max_length FROM " + getSystemTableName("columns") + " WHERE object_id = ? AND column_id = ?")) {
            dbStat.setLong(1, getTable().getObjectId());
            dbStat.setLong(2, getObjectId());
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                if (!dbResult.next()) {
                    throw new DBException("Can't read the type of the column " + getName());
                }
                if (dataType == null || dataType.getObjectId() != JDBCUtils.safeGetLong(dbResult, "user_type_id")) {
                    return true;
                }
                boolean max = JDBCUtils.safeGetInt(dbResult, "max_length") == -1;
                return TYPES_WITH_MAX.contains(getTypeName()) && max != getFullTypeName().toLowerCase(Locale.ROOT).endsWith("(max)"); //$NON-NLS-1$
            }
        } catch (SQLException e) {
            throw new DBCException("Error reading the column type", e);
        }
    }

    private interface AttributeReader {
        @Nullable
        String read(@NotNull JDBCSession session) throws SQLException, DBException;
    }

    @Nullable
    private String readAttribute(@NotNull DBRProgressMonitor monitor, @NotNull AttributeReader reader) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read column attributes")) {
            return reader.read(session);
        } catch (SQLException e) {
            throw new DBCException("Error reading the column attributes", e);
        }
    }

    @NotNull
    private String readMaskingFunction(@NotNull JDBCSession session) throws SQLException, DBException {
        String function = JDBCUtils.queryString(session,
            "SELECT masking_function FROM " + getSystemTableName("masked_columns") + " WHERE object_id = ? AND column_id = ?",
            getTable().getObjectId(), getObjectId());
        if (CommonUtils.isEmpty(function)) {
            throw new DBException("Can't read the masking function of the column " + getName());
        }
        return function;
    }

    @NotNull
    private String readXmlSchema(@NotNull JDBCSession session, long collectionId, boolean document) throws SQLException, DBException {
        String name = JDBCUtils.queryString(session,
            "SELECT QUOTENAME(s.name) + '.' + QUOTENAME(x.name) FROM " + getSystemTableName("xml_schema_collections") + " x JOIN "
                + getSystemTableName("schemas") + " s ON s.schema_id = x.schema_id WHERE x.xml_collection_id = ?",
            collectionId);
        if (CommonUtils.isEmpty(name)) {
            throw new DBException("Can't read the XML schema collection of the column " + getName());
        }
        return (document ? XML_DOCUMENT : "") + name;
    }

    /**
     * What can make the server refuse an {@code ALTER COLUMN} of this column, indexes aside, by kind with the names: what uses
     * the column, and what the column or its table is (without names, but with the function of a mask). Whether it does depends on the change; the DEFAULT
     * constraint isn't here, as the column's own statements drop and make it again. A change also reaches the history table of
     * a system-versioned table, so what uses the column there counts too, its indexes included. Schema Compare reads it by
     * this name. {@code sql_dependencies} rather than its successor, which only db_owner can read by default.
     */
    @NotNull
    @Property(hidden = true)
    public Map<String, List<String>> getAlterObstacles(@NotNull DBRProgressMonitor monitor) throws DBException {
        Map<String, List<String>> obstacles = new LinkedHashMap<>();
        // Written again with the change, which the new type or NOT NULL may not take
        RepeatedAttributes repeated = readRepeatedAttributes(monitor);
        addObstacle(obstacles, repeated.sparse(), "SPARSE");
        if (repeated.maskingFunction() != null) {
            obstacles.put("MASKED", List.of(repeated.maskingFunction()));
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read what uses the column")) {
            long tableId = getTable().getObjectId();
            // All columns: those of later server versions are not there in an earlier one
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT * FROM " + getSystemTableName("columns") + " WHERE object_id = ? AND name = ?")) {
                dbStat.setLong(1, tableId);
                dbStat.setString(2, getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        addObstacle(obstacles, JDBCUtils.safeGetBoolean(dbResult, "is_identity"), "IDENTITY");
                        addObstacle(obstacles, JDBCUtils.safeGetBoolean(dbResult, "is_rowguidcol"), "ROWGUIDCOL");
                        addObstacle(obstacles, JDBCUtils.safeGetBoolean(dbResult, "is_computed"), "COMPUTED");
                        addObstacle(obstacles, JDBCUtils.safeGetBoolean(dbResult, "is_column_set"), "COLUMN_SET");
                        addObstacle(obstacles, JDBCUtils.safeGetBoolean(dbResult, "is_filestream"), "FILESTREAM");
                        addObstacle(obstacles, JDBCUtils.safeGetInt(dbResult, "generated_always_type") != 0, "GENERATED ALWAYS");
                        addObstacle(obstacles, JDBCUtils.safeGetInt(dbResult, "encryption_type") != 0, "ENCRYPTED");
                    }
                }
            }
            long historyTableId = 0;
            try (JDBCPreparedStatement dbStat = session.prepareStatement("SELECT * FROM " + getSystemTableName("tables") + " WHERE object_id = ?")) {
                dbStat.setLong(1, tableId);
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        historyTableId = JDBCUtils.safeGetLong(dbResult, "history_table_id");
                        // 1: the history table of another
                        addObstacle(obstacles, JDBCUtils.safeGetInt(dbResult, "temporal_type") == 1, "HISTORY TABLE");
                        addObstacle(obstacles, JDBCUtils.safeGetInt(dbResult, "ledger_type") != 0, "LEDGER");
                    }
                }
            }
            // 3: a clustered columnstore index, which holds all columns
            try (JDBCPreparedStatement dbStat = session.prepareStatement("SELECT DISTINCT data_compression_desc FROM "
                + getSystemTableName("partitions") + " WHERE object_id = ? AND (data_compression IN (1, 2) OR data_compression >= 3 AND index_id <= 1)")) {
                dbStat.setLong(1, tableId);
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        obstacles.computeIfAbsent("DATA_COMPRESSION", kind -> new ArrayList<>()).add(dbResult.getString(1));
                    }
                }
            }
            readColumnUses(session, tableId, false, obstacles);
            if (historyTableId != 0) {
                readColumnUses(session, historyTableId, true, obstacles);
            }
        } catch (SQLException e) {
            throw new DBCException("Error reading what uses the column", e);
        }
        return obstacles;
    }

    private void readColumnUses(
        @NotNull JDBCSession session,
        long tableId,
        boolean historyTable,
        @NotNull Map<String, List<String>> obstacles
    ) throws SQLException {
        String owner = historyTable ? "c.table_name + '.' + " : "";
        String filtered = " AND CHARINDEX(QUOTENAME(c.name), %s.filter_definition) > 0";
        List<String> queries = new ArrayList<>(List.of(
            "SELECT 'STATISTICS', " + owner + "s.name FROM c JOIN " + getSystemTableName("stats_columns") + " sc ON sc.object_id = c.object_id AND sc.column_id = c.column_id"
                + " JOIN " + getSystemTableName("stats") + " s ON s.object_id = sc.object_id AND s.stats_id = sc.stats_id WHERE s.user_created = 1",
            "SELECT 'FILTERED STATISTICS', " + owner + "s.name FROM c JOIN " + getSystemTableName("stats") + " s ON s.object_id = c.object_id"
                + " WHERE s.user_created = 1" + String.format(filtered, "s"),
            // Class 1: from an object bound to the schema
            "SELECT CASE WHEN d.object_id = d.referenced_major_id THEN 'COMPUTED COLUMN' WHEN o.type = 'C' THEN 'CHECK' WHEN o.type = 'V' THEN 'VIEW'"
                + " WHEN o.type = 'SP' THEN 'SECURITY POLICY' WHEN o.type IN ('FN', 'IF', 'TF') THEN 'FUNCTION' ELSE 'OBJECT' END,"
                + " CASE WHEN d.object_id = d.referenced_major_id THEN cc.name WHEN o.type = 'C' THEN o.name ELSE os.name + '.' + o.name END"
                + " FROM c JOIN " + getSystemTableName("sql_dependencies") + " d ON d.class = 1 AND d.referenced_major_id = c.object_id"
                + " AND d.referenced_minor_id = c.column_id JOIN " + getSystemTableName("objects") + " o ON o.object_id = d.object_id"
                + " JOIN " + getSystemTableName("schemas") + " os ON os.schema_id = o.schema_id"
                + " LEFT JOIN " + getSystemTableName("columns") + " cc ON cc.object_id = d.object_id AND cc.column_id = d.column_id",
            "SELECT 'FOREIGN KEY', fs.name + '.' + ft.name + '.' + f.name FROM c JOIN " + getSystemTableName("foreign_key_columns") + " fc"
                + " ON fc.parent_object_id = c.object_id AND fc.parent_column_id = c.column_id"
                + " OR fc.referenced_object_id = c.object_id AND fc.referenced_column_id = c.column_id"
                + " JOIN " + getSystemTableName("foreign_keys") + " f ON f.object_id = fc.constraint_object_id"
                + " JOIN " + getSystemTableName("tables") + " ft ON ft.object_id = f.parent_object_id"
                + " JOIN " + getSystemTableName("schemas") + " fs ON fs.schema_id = ft.schema_id",
            // A default made with CREATE DEFAULT and bound to the column has no parent
            "SELECT 'DEFAULT', " + owner + "o.name FROM c JOIN " + getSystemTableName("objects") + " o ON o.object_id = c.default_object_id"
                + (historyTable ? "" : " WHERE o.parent_object_id = 0"),
            "SELECT 'PARTITION', ds.name FROM c JOIN " + getSystemTableName("index_columns") + " ic ON ic.object_id = c.object_id"
                + " AND ic.column_id = c.column_id AND ic.partition_ordinal > 0 AND ic.index_id IN (0, 1)"
                + " JOIN " + getSystemTableName("indexes") + " i ON i.object_id = ic.object_id AND i.index_id = ic.index_id"
                + " JOIN " + getSystemTableName("data_spaces") + " ds ON ds.data_space_id = i.data_space_id",
            "SELECT 'FULLTEXT INDEX', c.name FROM c JOIN " + getSystemTableName("fulltext_index_columns") + " fi ON fi.object_id = c.object_id"
                + " AND (fi.column_id = c.column_id OR fi.type_column_id = c.column_id)"));
        if (historyTable) {
            queries.add("SELECT 'INDEX', " + owner + "i.name FROM c JOIN " + getSystemTableName("index_columns") + " ic ON ic.object_id = c.object_id"
                + " AND ic.column_id = c.column_id JOIN " + getSystemTableName("indexes") + " i ON i.object_id = ic.object_id AND i.index_id = ic.index_id"
                + " WHERE i.type IN (1, 2)");
            queries.add("SELECT 'FILTERED INDEX', " + owner + "i.name FROM c JOIN " + getSystemTableName("indexes") + " i ON i.object_id = c.object_id"
                + " WHERE i.has_filter = 1" + String.format(filtered, "i"));
        }
        String sql = "WITH c AS (SELECT cs.object_id, cs.column_id, cs.name, cs.default_object_id, t.name AS table_name FROM " + getSystemTableName("columns")
            + " cs JOIN " + getSystemTableName("tables") + " t ON t.object_id = cs.object_id WHERE cs.object_id = ? AND cs.name = ?)\n" + String.join("\nUNION\n", queries);
        try (JDBCPreparedStatement dbStat = session.prepareStatement(sql)) {
            dbStat.setLong(1, tableId);
            dbStat.setString(2, getName());
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                while (dbResult.next()) {
                    obstacles.computeIfAbsent(dbResult.getString(1), kind -> new ArrayList<>()).add(dbResult.getString(2));
                }
            }
        }
    }

    private static void addObstacle(@NotNull Map<String, List<String>> obstacles, boolean present, @NotNull String kind) {
        if (present) {
            obstacles.put(kind, new ArrayList<>());
        }
    }

    @NotNull
    private String getSystemTableName(@NotNull String name) {
        return SQLServerUtils.getSystemTableName(getTable().getDatabase(), name);
    }

    private void loadIdentityInfo(DBRProgressMonitor monitor) throws DBCException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load column identity info")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT seed_value,increment_value,last_value FROM " +
                    SQLServerUtils.getSystemTableName(getTable().getDatabase(), "identity_columns") + " WHERE object_id=?")) {
                dbStat.setLong(1, getTable().getObjectId());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        // Both are nullable sql_variant: a NULL gives the default (1), never IDENTITY(0,0), which SQL Server refuses
                        identityInfo.seedValue = CommonUtils.toLong(JDBCUtils.safeGetObject(dbResult, "seed_value"), IdentityInfo.DEFAULT_VALUE);
                        identityInfo.incrementValue = CommonUtils.toLong(JDBCUtils.safeGetObject(dbResult, "increment_value"), IdentityInfo.DEFAULT_VALUE);
                        identityInfo.lastValue = CommonUtils.toLong(JDBCUtils.safeGetObject(dbResult, "last_value"));
                    }
                    identityInfo.loaded = true;
                }
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
        }
    }

    public static class DataTypeListProvider implements IPropertyValueListProvider<SQLServerTableColumn> {
        @Override
        public boolean allowCustomValue() {
            return false;
        }

        @Nullable
        @Override
        public Object[] getPossibleValues(SQLServerTableColumn object) {
            List<SQLServerDataType> allTypes = new ArrayList<>(object.getDataSource().getLocalDataTypes());
            try {
                List<SQLServerDataType> schemaTypes = object.getTable().getSchema().getDataTypes(new VoidProgressMonitor())
                        .stream().filter(type -> !type.isTableType()).toList(); //do not show table types in types list
                allTypes.addAll(schemaTypes);
            } catch (DBException e) {
                log.debug("Error getting schema data types", e);
            }
            return allTypes.toArray();
        }
    }
}
