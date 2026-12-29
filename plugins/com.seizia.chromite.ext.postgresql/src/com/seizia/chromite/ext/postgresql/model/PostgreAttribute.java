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
package com.seizia.chromite.ext.postgresql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.ext.postgresql.model.data.type.PostgreTypeHandler;
import com.seizia.chromite.ext.postgresql.model.data.type.PostgreTypeHandlerProvider;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCTableColumn;
import com.seizia.chromite.model.meta.IPropertyValueListProvider;
import com.seizia.chromite.model.meta.IPropertyValueValidator;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.struct.*;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.Pair;

import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

/**
 * PostgreAttribute
 *
 * 설계(Chromite): identity는 PostgreSQL이 받는 형식(smallint, integer, bigint)의 열에서만 정할 수 있다({@link #isIdentityType()}).
 * 다른 형식에 정하면 CREATE가 "identity column type must be smallint, integer, or bigint"로 실패한다. 정할 수 없다고 알려 주면
 * 다른 DB의 자동 생성 열을 옮기는 스키마 비교가 실패할 문장 대신 주석을 남긴다(Oracle NUMBER IDENTITY → numeric).
 * 정수 열은 serial로 다시 만들어도 같은 열과 시퀀스가 될 때만 serial(serial4, bigserial, smallserial)로 읽는다: NOT NULL이고, 열이 소유한
 * (pg_depend 'a') {@code <테이블>_<열>_seq} 시퀀스의 {@code nextval}이 기본값 그대로이고, 시퀀스의 옵션이 serial이 주는 값(열의 형식,
 * START·INCREMENT·MINVALUE·CACHE 1, 형식의 최댓값, NO CYCLE)일 때다(열 질의가 읽는다, PostgreSQL 10 전에는 옵션을 읽지 않는다).
 * 그 밖의 열은 pg_dump처럼 정수 형식과 기본값으로 쓰고, 시퀀스는 따로, 소유는 {@code ALTER SEQUENCE … OWNED BY}로 쓴다
 * ({@link PostgreSequence#getIdentityOf}, {@link PostgreSequence#getSequencesOwnedBy}).
 * 이 판단은 카탈로그가 PostgreSQL과 같다고 알려진 서버 형식({@link PostgreServerExtension#supportsSerialSequenceCatalog})에서만 한다.
 * 다른 서버 형식은 열 질의에 그 질의를 넣지 않고(실패하면 열을 하나도 읽지 못한다) 전의 규칙을 그대로 쓴다: 기본값이 {@code nextval(}로
 * 시작하고 {@code <테이블>_<열>_seq}를 품으면 serial.
 *
 * 변경 이력:
 * - 2026-12-06 identity 속성은 정수 형식의 열에서만 편집할 수 있음 (docs/chromite/schema-compare.md
 *   "Oracle IDENTITY와 PostgreSQL 소유 시퀀스")
 * - 2026-12-19 생성 열과 GENERATED ALWAYS identity는 데이터베이스가 늘 값을 만드는 열({@link #isGeneratedAlways()}): 결과 그리드에서
 *   읽기 전용 (결함 460, docs/chromite/swing-grid-editing.md "데이터베이스가 만드는 열")
 * - 2026-12-19 열 형식({@link #getFullTypeName}, ALTER COLUMN … TYPE에도 씀)은 {@link PostgreDataType#getTypeNameInSQL}: "char"와 길이 없는
 *   "bit"를 따옴표로 씀. 그대로 쓰면 character(1), bit(1)이 됨 (결함 470, docs/chromite/postgresql-type-names-in-sql.md)
 * - 2026-12-19 배열 열의 형식(varchar(8)[])을 받으면 형식 수정자를 요소 형식의 규칙으로 읽음({@link #setFullTypeName}). 일반 규칙은 괄호 앞
 *   이름만 남겨 배열 열을 요소 형식(varchar(5))으로 바꾸는 ALTER COLUMN … TYPE을 만들었다. [] 붙은 이름은 요소 형식을 먼저 찾아 그 배열
 *   형식으로 둠: interval day to second(1)[]처럼 요소 이름이 여러 낱말이면 배열 이름(_interval day to second)이 없다 (결함 475, 같은 문서)
 * - 2026-12-20 열을 serial로 읽는 것은 serial로 다시 만들면 같은 열과 시퀀스가 될 때뿐({@link #getSerialSequenceId}). 기본값의 이름
 *   모양만 보아 소유하지 않거나 다른 열이 소유한 시퀀스를 쓰는 열도 serial로 써서 둘째 시퀀스({@code …_seq1})가 생겼고, 옵션이 다른
 *   시퀀스는 옵션을 잃었다. 카탈로그가 같다고 알려진 서버 형식에서만, 다른 서버 형식은 전의 규칙 그대로 (결함 567,
 *   docs/chromite/postgresql-schema-ddl.md)
 * - 2026-12-28 속성에 친 char와 char(5)는 character({@link #getCatalogTypeName}): 1바이트 형식 "char"로 읽어 값의 첫 글자만 남거나 문법
 *   오류가 났다 (작업 1070, docs/chromite/postgresql-column-type-change.md)
 * - 2026-12-29 {@link #setDomainBaseType} (작업 903, docs/chromite/swing-data-transfer.md "도메인과 uuid")
 * - 2026-12-29 찾지 못한 형식 대신 varchar를 쓰지 않음({@link PostgreDatabase#readDataType}): DDL과 비교 스크립트가 열을 varchar로 만들거나 바꿨다
 *   (작업 1187, docs/chromite/postgresql-unlisted-types.md)
 * - 2026-12-29 NOT NULL 도메인의 열은 NULL 허용을 모른다고 알림({@link #isNullabilityKnown}): 데이터 전송이 NULL을 보내면 도메인이 거절한다. 열의
 *   NOT NULL은 그대로다 (작업 1191, docs/chromite/swing-data-transfer.md "기본값이 있는 열의 NULL")
 * - 2026-12-29 생성 열의 식과 종류를 스키마 비교가 읽고 새 열에 정함 (작업 853,
 *   docs/chromite/schema-compare.md "같은 제품의 생성 열")
 */
public abstract class PostgreAttribute<OWNER extends DBSEntity & PostgreObject> extends JDBCTableColumn<OWNER>
    implements PostgreObject, DBSTypedObjectEx, DBPNamedObject2, DBPHiddenObject, DBPInheritedObject, DBSTypedObjectExt4<PostgreDataType>, DBSTypedObjectEx2, DBSDescriptionEditable,
    DBSAttributeGenerated
{

    // pg_attribute.attgenerated
    private static final String GENERATED_STORED = "s";
    private static final String GENERATED_VIRTUAL = "v";
    private static final Log log = Log.getLog(PostgreAttribute.class);

    private PostgreDataType dataType;
    private String comment;
    private long charLength;
    private int arrayDim;
    private int inheritorsCount;
    private String description;
    @Nullable
    private PostgreAttributeIdentity identity;
    private boolean isLocal;
    private long collationId;
    private Object acl;
    private long typeId;
    private int typeMod;
    @Nullable
    private String[] foreignTableColumnOptions;
    @Nullable
    private String defaultValue;
    @Nullable
    private boolean isGeneratedColumn;
    @Nullable
    private String generatedColumnType;
    private long depObjectId;
    // The sequence this column makes as a serial column, 0 when it is not read as serial
    private long serialSequenceId;
    private PostgreAttributeStorage storage;

    protected PostgreAttribute(
        OWNER table)
    {
        super(table, false);
        this.isLocal = true;
    }

    public PostgreAttribute(
        DBRProgressMonitor monitor, OWNER table,
        JDBCResultSet dbResult)
        throws DBException
    {
        super(table, true);
        loadInfo(monitor, dbResult);
    }

    public PostgreAttribute(
        DBRProgressMonitor monitor,
        OWNER table,
        PostgreAttribute source)
        throws DBException
    {
        super(table, source, true);

        this.dataType = source.dataType;
        this.comment = source.comment;
        this.charLength = source.charLength;
        this.arrayDim = source.arrayDim;
        this.inheritorsCount = source.inheritorsCount;
        this.description = source.description;
        this.identity = source.identity;
        this.isLocal = source.isLocal;
        this.collationId = source.collationId;
        this.acl = source.acl;
        this.typeId = source.typeId;
        this.typeMod = source.typeMod;
        this.defaultValue = source.defaultValue;
        this.isGeneratedColumn = source.isGeneratedColumn;
        this.generatedColumnType = source.generatedColumnType;
        this.storage = source.storage;
    }

    @NotNull
    @Override
    public PostgreDatabase getDatabase() {
        return getTable().getDatabase();
    }

    @Override
    public long getObjectId() {
        return getOrdinalPosition();
    }

    private void loadInfo(DBRProgressMonitor monitor, JDBCResultSet dbResult)
        throws DBException
    {
        PostgreDataSource dataSource = getDataSource();
        PostgreServerExtension serverType = dataSource.getServerType();

        setName(JDBCUtils.safeGetString(dbResult, "attname"));
        setOrdinalPosition(JDBCUtils.safeGetInt(dbResult, "attnum"));
        setRequired(JDBCUtils.safeGetBoolean(dbResult, "attnotnull"));
        typeId = JDBCUtils.safeGetLong(dbResult, "atttypid");
        defaultValue = JDBCUtils.safeGetString(dbResult, "def_value");
        boolean serial;
        if (serverType.supportsSequences() && serverType.supportsSerialSequenceCatalog()) {
            // Serial only where creating the column as serial again gives the same column and sequence (see the class comment)
            if (supportsDependencies()) {
                serialSequenceId = JDBCUtils.safeGetLong(dbResult, "serial_seq");
            }
            serial = serialSequenceId != 0 && isRequired();
        } else {
            // The older rule, for server types whose catalog the column query does not ask (see the class comment)
            String serialValuePattern = getParentObject().getName() + "_" + getName() + "_seq";
            serial = CommonUtils.isNotEmpty(defaultValue) && defaultValue.startsWith("nextval(") && defaultValue.contains(serialValuePattern);
        }
        if ((typeId == PostgreOid.INT2 || typeId == PostgreOid.INT4 || typeId == PostgreOid.INT8) && serial) {
            if (typeId == PostgreOid.INT4) {
                typeId = PostgreOid.SERIAL;
            } else if (typeId == PostgreOid.INT2) {
                typeId = PostgreOid.SMALLSERIAL;
            } else if (typeId == PostgreOid.INT8) {
                typeId = PostgreOid.BIGSERIAL;
            }
        } else {
            serialSequenceId = 0;
        }
        if (!CommonUtils.isEmpty(defaultValue) && serverType.supportsGeneratedColumns()) {
            String generatedColumn = JDBCUtils.safeGetString(dbResult, "attgenerated");
            // PostgreSQL 12/13 documentation says: "If a zero byte (''), then not a generated column. Otherwise, s = stored, v = virtual. (Other values might be added in the future)"
            if (!CommonUtils.isEmpty(generatedColumn)) {
                isGeneratedColumn = true;
                generatedColumnType = generatedColumn;
            }
        }
        //setDefaultValue(defaultValue);
        typeMod = JDBCUtils.safeGetInt(dbResult, "atttypmod");
        dataType = getTable().getDatabase().readDataType(monitor, typeId, typeMod);
        // TODO: [#2824] Perhaps we should just use type names declared in pg_catalog
        // Replacing them with "convenient" types names migh cause some issues
        if (false && dataType.getCanonicalName() != null && dataSource.isServerVersionAtLeast(9, 6)) {
            // se canonical type names. But only for PG >= 9.6 (because I can't test with earlier versions)
            PostgreDataType canonicalType = getTable().getDatabase().getDataType(monitor, dataType.getCanonicalName());
            if (canonicalType != null) {
                this.dataType = canonicalType;
            }
        }
        //setTypeName(dataType.getTypeName());
        setValueType(dataType.getTypeID());
        this.description = JDBCUtils.safeGetString(dbResult, "description");
        this.arrayDim = JDBCUtils.safeGetInt(dbResult, "attndims");
        this.inheritorsCount = JDBCUtils.safeGetInt(dbResult, "attinhcount");
        this.isLocal =
            !serverType.supportsInheritance() ||
            JDBCUtils.safeGetBoolean(dbResult, "attislocal", true);
        if (serverType.supportsAlterStorageStrategy()) {
            this.storage = PostgreAttributeStorage.getByCode(JDBCUtils.safeGetString(dbResult, "attstorage"));
        }

        if (dataSource.isServerVersionAtLeast(10, 0)) {
            String identityStr = JDBCUtils.safeGetString(dbResult, "attidentity");
            if (!CommonUtils.isEmpty(identityStr)) {
                identity = PostgreAttributeIdentity.getByCode(identityStr);
            }
        }

        // Collation
        if (serverType.supportsCollations()) {
            this.collationId = JDBCUtils.safeGetLong(dbResult, "attcollation");
        }

        if (serverType.supportsAcl()) {
            this.acl = JDBCUtils.safeGetObject(dbResult, "attacl");
        }

        if (getTable() instanceof PostgreTableForeign) {
            foreignTableColumnOptions = PostgreUtils.safeGetStringArray(dbResult, "attfdwoptions");
        }

        setPersisted(true);

        if (supportsDependencies() && serverType.supportsSequences()) {
            this.depObjectId = JDBCUtils.safeGetLong(dbResult, "objid"); // ID of object which has dependency with this column
        }
    }

    protected boolean supportsDependencies() {
        return false;
    }

    @NotNull
    @Override
    public PostgreDataSource getDataSource()
    {
        return getTable().getDataSource();
    }

    public Object getAcl() {
        return acl;
    }

    @Nullable
    @Override
    public PostgreDataType getDataType() {
        return dataType;
    }

    @Override
    public void setDataType(@NotNull PostgreDataType dataType) {
        this.dataType = dataType;
        this.typeName = dataType.getTypeName();
        this.valueType = dataType.getTypeID();
    }

    @NotNull
    @Override
    public DBPDataKind getDataKind() {
        return dataType == null ? super.getDataKind() : dataType.getDataKind();
    }

    @Override
    public long getMaxLength() {
        final PostgreTypeHandler handler = PostgreTypeHandlerProvider.getTypeHandler(dataType);
        if (handler != null) {
            final Integer length = handler.getTypeLength(dataType, typeMod);
            if (length != null) {
                return length;
            }
        }
        return PostgreUtils.getDisplaySize(typeId, typeMod);
    }

    @Override
    public void setMaxLength(long maxLength) {
        log.debug("Attribute does not support updating its max length");
    }

    @Nullable
    @Override
    public Integer getPrecision() {
        final PostgreTypeHandler handler = PostgreTypeHandlerProvider.getTypeHandler(dataType);
        if (handler != null) {
            return handler.getTypePrecision(dataType, typeMod);
        }
        return null;
    }

    @Override
    public void setPrecision(@Nullable Integer precision) {
        log.debug("Attribute does not support updating its precision");
    }

    @Override
    public Integer getScale() {
        final PostgreTypeHandler handler = PostgreTypeHandlerProvider.getTypeHandler(dataType);
        if (handler != null) {
            return handler.getTypeScale(dataType, typeMod);
        }
        return null;
    }

    @Override
    public void setScale(@Nullable Integer scale) {
        log.debug("Attribute does not support updating its scale");
    }

    @Nullable
    @Property(viewable = true, editableExpr = "!object.table.view && object.isIdentityType()", order = 28)
    public PostgreAttributeIdentity getIdentity() {
        return identity;
    }

    /**
     * Whether the column's type takes an identity: PostgreSQL makes identities of smallint, integer and bigint only
     * ("identity column type must be smallint, integer, or bigint").
     */
    public boolean isIdentityType() {
        if (dataType == null) {
            return false;
        }
        long typeOid = dataType.getObjectId();
        return typeOid == PostgreOid.INT2 || typeOid == PostgreOid.INT4 || typeOid == PostgreOid.INT8;
    }

    public void setIdentity(PostgreAttributeIdentity identity) {
        this.identity = identity;
    }

    @Property(order = 29)
    public boolean isLocal() {
        return isLocal;
    }

    @Override
    @Property(viewable = true, editableExpr = "!object.table.view", updatableExpr = "!object.table.view", order = 50)
    public boolean isRequired()
    {
        return super.isRequired();
    }

    @Override
    public boolean isNullabilityKnown() {
        // The column has no NOT NULL of its own, so isRequired must not say so: it would get into the DDL
        return dataType != null && !dataType.mayRefuseNull();
    }

    @Override
    public boolean isAutoGenerated()
    {
        if (isGeneratedColumn || identity != null) {
            return true;
        }
        // Also check sequence in def value
        final String def = getDefaultValue();
        return def != null && def.contains("nextval(");
    }

    /**
     * A generated column, or an identity GENERATED ALWAYS (a statement sets its value only with OVERRIDING SYSTEM VALUE,
     * which the result set editor doesn't write; UPDATE only to DEFAULT). Serial columns and identities BY DEFAULT take
     * a given value.
     */
    @Override
    public boolean isGeneratedAlways() {
        return isGeneratedColumn || identity == PostgreAttributeIdentity.GENERATED_ALWAYS;
    }

    @Nullable
    @Override
    public String getGenerationExpression(@NotNull DBRProgressMonitor monitor) {
        return getGeneratedValue();
    }

    @Override
    public boolean isGenerationStored(@NotNull DBRProgressMonitor monitor) {
        return isGeneratedColumn && !GENERATED_VIRTUAL.equals(generatedColumnType);
    }

    @Override
    public void setGeneration(@NotNull String expression, boolean stored) {
        this.isGeneratedColumn = true;
        this.generatedColumnType = stored ? GENERATED_STORED : GENERATED_VIRTUAL;
        this.defaultValue = expression;
    }

    @Nullable
    @Override
    @Property(viewable = true, editableExpr = "!object.table.view", updatableExpr = "!object.table.view", order = 70)
    public String getDefaultValue()
    {
        if (isGeneratedColumn) {
            return null;
        }
        return defaultValue;
    }

    @Override
    public void setDefaultValue(@Nullable String defaultValue) {
        this.defaultValue = defaultValue;
    }

    @Nullable
    @Property(order = 80)
    public String getGeneratedValue()
    {
        if (isGeneratedColumn) {
            return defaultValue;
        }
        return null;
    }

    @NotNull
    public String getGeneratedColumnTypeName() {
        return GENERATED_VIRTUAL.equals(generatedColumnType) ? "VIRTUAL" : "STORED";
    }

    public boolean supportsAlterStorageStrategy() {
        return getDataSource().getServerType().supportsAlterStorageStrategy();
    }

    @Nullable
    @Property(order = 85, visibleIf = AttributeStorageValueValidator.class, editableExpr = "object.supportsAlterStorageStrategy()", updatableExpr = "object.supportsAlterStorageStrategy()", listProvider = StorageListProvider.class)
    public PostgreAttributeStorage getStorage() {
        return this.storage;
    }

    public void setStorage(PostgreAttributeStorage storage) {
        this.storage = storage;
    }

    public boolean hasDefaultStorage() {
        return getStorage() == null
            || (getDataType().getStorage() == null && getStorage() == PostgreAttributeStorage.PLAIN)
            || (getStorage().getCode().equals(getDataType().getStorage().name()));
    }

    public long getTypeId() {
        return typeId;
    }

    public int getTypeMod() {
        return typeMod;
    }

    public void setTypeMod(int typeMod) {
        this.typeMod = typeMod;
    }

    /**
     * Gives the column the base type of its domain, with the length and the digits the domain has.
     */
    protected void setDomainBaseType(@NotNull PostgreDataType baseType, int baseTypeMod) {
        setDataType(baseType);
        this.typeId = baseType.getObjectId();
        this.typeMod = baseTypeMod;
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

    public long getDepObjectId() {
        return depObjectId;
    }

    /**
     * The OID of the sequence this column makes as a serial column (the column is read as serial), 0 otherwise.
     */
    public long getSerialSequenceId() {
        return serialSequenceId;
    }

    @Property(viewable = true, editableExpr = "!object.table.view", updatableExpr = "!object.table.view", order = 30, listProvider = CollationListProvider.class)
    public PostgreCollation getCollation(DBRProgressMonitor monitor) throws DBException {
        if (collationId <= 0 || !getDataSource().getServerType().supportsCollations()) {
            return null;
        } else {
            return getDatabase().getCollation(monitor, collationId);
        }
    }

    public void setCollation(PostgreCollation collation) {
        this.collationId = collation == null ? 0 : collation.getObjectId();
    }

    @Override
    public boolean isHidden() {
        if (isPersisted()) {
            return getOrdinalPosition() < 0 || getDataSource().getServerType().isHiddenRowidColumn(this);
        }
        return false;
    }

    @Override
    public boolean isInherited() {
        return !isLocal;
    }

    @NotNull
    @Override
    public String getTypeName() {
        if (dataType != null) {
            return dataType.getTypeName();
        }
        return typeName;
    }

    @Override
    public void setTypeName(@NotNull String typeName) throws DBException {
        final PostgreDataType dataType = resolveOrCreateDataType(typeName);
        this.typeName = typeName;
        this.typeId = dataType.getTypeID();
        this.dataType = dataType;
    }

    @NotNull
    @Override
    @Property(viewable = true, editableExpr = "!object.table.view", updatableExpr = "!object.table.view", order = 20, listProvider = DataTypeListProvider.class)
    public String getFullTypeName() {
        if (dataType == null) {
            return getTypeName();
        }
        // As SQL ("char", "bit" without a length), since ALTER COLUMN ... TYPE writes this text
        return dataType.getTypeNameInSQL(typeMod);
    }

    @Override
    public void setFullTypeName(@NotNull String fullTypeName) throws DBException {
        final Pair<String, String[]> type = DBUtils.getTypeModifiers(fullTypeName);
        final String typeName = getCatalogTypeName(type.getFirst());
        final String[] typeMods = type.getSecond();

        final PostgreDataType dataType = resolveOrCreateArrayOrDataType(typeName);
        final PostgreDataType elementType = dataType.getArrayElementType();
        if (elementType != null) {
            // An array's type modifier is its element's (varchar(8)[] is _varchar with the typmod of varchar(8)). The generic
            // rule below keeps only the name before the modifier and would make the column its element type.
            final PostgreTypeHandler handler = PostgreTypeHandlerProvider.getTypeHandler(elementType);
            this.typeMod = handler == null ? -1 : handler.getTypeModifiers(elementType, getArrayElementTypeName(typeName, elementType), typeMods);
            this.typeId = dataType.getTypeID();
            this.dataType = dataType;
            return;
        }
        final PostgreTypeHandler handler = PostgreTypeHandlerProvider.getTypeHandler(dataType);
        if (handler != null) {
            this.typeMod = handler.getTypeModifiers(dataType, typeName, typeMods);
            this.typeId = dataType.getTypeID();
            this.dataType = dataType;
        } else {
            super.setFullTypeName(fullTypeName);
        }
    }

    /**
     * A typed char is SQL's character, whose catalog name is bpchar. The catalog's own char is the one-byte type written
     * {@code "char"}, which keeps the first character of a text.
     */
    @NotNull
    private static String getCatalogTypeName(@NotNull String typeName) {
        final String elementName = removeArraySuffix(typeName);
        return PostgreConstants.TYPE_CHAR.equalsIgnoreCase(elementName)
            ? PostgreConstants.TYPE_BPCHAR + typeName.trim().substring(elementName.length()) : typeName;
    }

    /**
     * The element's type name in an array type name without its modifier ("interval day to second[]" gives "interval day to
     * second", which the interval handler reads fields from); the element type's name for the array's own name (_interval).
     */
    @NotNull
    private static String getArrayElementTypeName(@NotNull String arrayTypeName, @NotNull PostgreDataType elementType) {
        final String name = removeArraySuffix(arrayTypeName);
        return name.equals(arrayTypeName.trim()) ? elementType.getName() : name;
    }

    @NotNull
    private static String removeArraySuffix(@NotNull String typeName) {
        String name = typeName.trim();
        while (name.endsWith("[]")) {
            name = name.substring(0, name.length() - 2).trim();
        }
        return name;
    }

    /**
     * The type of a type name; a name with [] is the array type of its element. The element is found first because an element
     * name with words ("interval day to second", "character varying") has no array type of its own name (_interval day to
     * second), so the text shown for such an array column would not lead back to its type.
     */
    @NotNull
    private PostgreDataType resolveOrCreateArrayOrDataType(@NotNull String typeName) throws DBException {
        final String elementName = removeArraySuffix(typeName);
        if (!elementName.equals(typeName.trim())) {
            final VoidProgressMonitor monitor = new VoidProgressMonitor();
            final PostgreDataType elementType = PostgreUtils.resolveTypeFullName(monitor, getSchema(), elementName);
            final PostgreDataType arrayType = elementType == null ? null : elementType.getArrayItemType(monitor);
            if (arrayType != null) {
                return arrayType;
            }
        }
        return resolveOrCreateDataType(typeName);
    }

    @Nullable
    public String[] getForeignTableColumnOptions() {
        return foreignTableColumnOptions;
    }

    @NotNull
    public abstract PostgreSchema getSchema();

    @NotNull
    private PostgreDataType resolveOrCreateDataType(@NotNull String typeName) throws DBException {
        PostgreDataType dataType = PostgreUtils.resolveTypeFullName(new VoidProgressMonitor(), getSchema(), typeName);
        if (dataType == null) {
            // retry search in local schema types and create some data type on failure
            dataType = findDataType(getSchema(), typeName);
        }
        return dataType;
    }
    
    @NotNull
    private static PostgreDataType findDataType(@NotNull PostgreSchema schema, @NotNull String typeName) throws DBException {
        PostgreDataType dataType = schema.getDataSource().getLocalDataType(typeName);
        if (dataType == null) {
            dataType = schema.getDatabase().getDataType(null, typeName);
        }
        if (dataType == null && schema.getDataSource().getServerType().supportsExternalTypes()) {
            log.debug("Can't find specified data type by name: '" + typeName + "', creating a fake type");
            dataType = new PostgreDataType(schema, Types.OTHER, typeName);
            schema.getDataTypeCache().cacheObject(dataType);
        }
        if (dataType == null) {
            throw new DBException("Can't find specified data type by name: '" + typeName + "'");
        }
        return dataType;
    }

    public static class DataTypeListProvider implements IPropertyValueListProvider<PostgreAttribute<?>> {

        @Override
        public boolean allowCustomValue() {
            return true;
        }

        @Nullable
        @Override
        public Object[] getPossibleValues(PostgreAttribute<?> column) {
            List<PostgreDataType> types = new ArrayList<>();
            try {
                Collection<PostgreSchema> schemas = column.getDatabase().getSchemas(new VoidProgressMonitor());
                for (PostgreSchema schema : schemas) {
                    List<PostgreDataType> dataTypes = schema.getDataTypeCache().getCachedObjects();
                    types.addAll(dataTypes);
                }
            } catch (DBException e) {
                log.debug("Can't get data types from database schemas", e);
                types.addAll(column.getDatabase().getLocalDataTypes());
            }
            return types.stream()
                .map(DBSTypedObject::getTypeName)
                .sorted(Comparator
                    .comparing((String name) -> name.startsWith("_")) // Sort the arrays data types at the end of the list
                    .thenComparing(Function.identity()))
                .toArray(String[]::new);
        }
    }

    public static class CollationListProvider implements IPropertyValueListProvider<PostgreAttribute> {
        @Override
        public boolean allowCustomValue() {
            return false;
        }

        @Nullable
        @Override
        public Object[] getPossibleValues(PostgreAttribute object) {
            try {
                Collection<PostgreCollation> collations = object.getDatabase().getCollations(new VoidProgressMonitor());
                if (collations == null) {
                    return new Object[0];
                }
                return collations.toArray();
            } catch (DBException e) {
                log.error(e);
                return new Object[0];
            }
        }
    }

    public static class AttributeStorageValueValidator implements IPropertyValueValidator<PostgreAttribute, Object> {

        @Override
        public boolean isValidValue(@NotNull PostgreAttribute object, @Nullable Object value) throws IllegalArgumentException {
            return object.getTable() instanceof PostgreTable && object.getDataSource().getServerType().supportsAlterStorageStrategy();
        }
    }

    public static class StorageListProvider implements IPropertyValueListProvider<PostgreAttribute> {
        @Override
        public boolean allowCustomValue() {
            return false;
        }

        @Nullable
        @Override
        public Object[] getPossibleValues(PostgreAttribute object) {
            return PostgreAttributeStorage.getValues(object.getDataSource());
        }
    }

    @Nullable
    @Override
    public DBSTypeDescriptor getTypeDescriptor(@NotNull DBRProgressMonitor monitor) {
        PostgreDataType type = this.getDataType();
        return this.arrayDim > 0 && type != null && type.isArray()
            ? new PostgreArrayAttrTypeDescriptor(false, this.arrayDim, type, type.getElementType(monitor))
            : null;
    }

    /**
     * Represents the type description for the attribute of the array type
     * <p>
     * Array column type in postgre can
     *     either be completely indexed through all the dimensions till the single item reflected with its data type,
     *     or sliced with any other way of indexing producing an array of the same structural type.
     * Partial exposure is questionable, didn't find working example for PostgreSQL, but some other databases supports that.
     */
    private static class PostgreArrayAttrTypeDescriptor implements DBSTypeDescriptor {
        private final boolean isItemType;
        private final int arrayDim;
        private final PostgreDataType arrayType;
        private final PostgreDataType elementType;

        public  PostgreArrayAttrTypeDescriptor(boolean isItemType, int arrayDim, PostgreDataType arrayType, PostgreDataType elementType) {
            this.isItemType = isItemType;
            this.arrayDim = arrayDim;
            this.arrayType = arrayType;
            this.elementType = elementType;
        }

        @Nullable
        @Override
        public DBSDataType getUnderlyingType() {
            if (this.isItemType) {
                return this.elementType;
            } else if (this.arrayDim == this.arrayType.getArrayDim()) {
                return this.arrayType;
            } else {
                return null;
            }
        }

        @NotNull
        @Override
        public Kind getKind() {
            return !isItemType ? Kind.INDEXABLE : Kind.UNKNOWN;
        }

        @NotNull
        @Override
        public String getTypeName() {
            return this.elementType.getFullTypeName() + "[]".repeat(isItemType ? 0 : arrayDim);
        }

        @Override
        public int getIndexableDimensions() {
            return isItemType ? 0 : arrayDim;
        }

        @Nullable
        @Override
        public DBSTypeDescriptor getIndexableItemType(int depth, boolean[] slicingSpecOrNull) {
            // TODO clarify postgre indexing and slicing rules
            if (isItemType) {
                return null;
            } else {
                if (slicingSpecOrNull == null) {
                    return depth == arrayDim ? new PostgreArrayAttrTypeDescriptor(true, this.arrayDim, this.arrayType, this.elementType)
                        : (depth > arrayDim ? null : this);
                } else if (slicingSpecOrNull.length != arrayDim) {
                    return slicingSpecOrNull.length > arrayDim ? null : this;
                } else {
                    for (int i = 0; i < slicingSpecOrNull.length; i++) {
                        if (slicingSpecOrNull[i]) {
                            return this;
                        }
                    }
                    return new PostgreArrayAttrTypeDescriptor(true, this.arrayDim, this.arrayType, this.elementType);
                }
            }
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof PostgreArrayAttrTypeDescriptor other && ((
                    !this.isItemType && !other.isItemType && this.arrayDim == other.arrayDim && this.arrayType.equals(other.arrayType) && this.elementType.equals(other.elementType)
                ) || (
                    this.isItemType && other.isItemType && this.elementType.equals(other.elementType)
                ));
        }
    }
    
}
