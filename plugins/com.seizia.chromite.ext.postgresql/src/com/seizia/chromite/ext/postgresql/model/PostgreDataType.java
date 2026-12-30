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
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.ext.postgresql.model.data.type.PostgreTypeHandler;
import com.seizia.chromite.ext.postgresql.model.data.type.PostgreTypeHandlerProvider;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.exec.DBCAttributeMetaData;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCFeatureNotSupportedException;
import com.seizia.chromite.model.exec.DBCLogicalOperator;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCDataType;
import com.seizia.chromite.model.meta.ForTest;
import com.seizia.chromite.model.meta.IPropertyValueValidator;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.generator.SQLGeneratorKindLiteral;
import com.seizia.chromite.model.struct.*;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.sql.Types;
import java.util.*;

/**
 * PostgreTypeType
 *
 * 설계: the type is written in SQL ({@link #getFullyQualifiedName}, {@link #getTypeNameInSQL}) as PostgreSQL's format_type
 * writes it, so that the text means this type: catalog types by name, other types schema-qualified and quoted, and the
 * catalog names whose bare word is another type or no type quoted ({@link #CATALOG_TYPES_QUOTED_IN_SQL}, bit without a modifier).
 * An array with a type modifier is written as its element type with the modifier and {@code []} (varchar(5)[]): the modifier
 * belongs to the element, and the array's own name (_varchar) takes none.
 * A refresh ({@link #refreshObject}) reads the type's row again by its schema and name ({@link PostgreDataTypeCache#refreshObject})
 * before the members, enum values and domain checks, which are read by the type's OID.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: "char" and "any" are quoted, and bit without a modifier is "bit"; bare, they made table DDL create
 *   character(1) and bit(1) columns and the CALL with cast parameters call no routine or cut bit values (defect 470,
 *   docs/chromite/postgresql-type-names-in-sql.md).
 * - 2026-12-19 Chromite: a composite type's DDL writes each member's type with the member's own type modifier
 *   ({@link #getTypeNameInSQL}), as table column DDL does; the generic length rule lost bit(3), varbit(5), timestamp(3) and
 *   interval fields, and wrote bit for "bit", so the DDL made other member types (defect 471,
 *   docs/chromite/postgresql-type-names-in-sql.md).
 * - 2026-12-19 Chromite: an array with a type modifier is written as its element type with the modifier and [] (varchar(5)[]);
 *   table DDL, composite DDL, ALTER COLUMN ... TYPE and the shown Data type wrote _varchar and _bit, which lose the element's
 *   length (defect 475, docs/chromite/postgresql-type-names-in-sql.md).
 * - 2026-12-19 Chromite: says whether false, 0 or '' is a value of the type ({@link #takesKindLiteral}): the SQL generator
 *   templates wrote '' for enums and 0 for bit strings, which the server refuses (defect 475,
 *   docs/chromite/swing-explorer-object-actions.md).
 * - 2026-12-19 Chromite: a refresh reads the type's row again by schema and name and drops the domain checks it read; it only
 *   cleared the members and enum values, which it then read by the old OID, so a type another connection created again showed
 *   no members ({@code AS ()}), no enum values and the old domain checks (defect 509, docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-20 Chromite: a range type's DDL is read from pg_range (SUBTYPE and the other parameters); it was written only when
 *   the range had a collation, without SUBTYPE, so it could not run. The type says whether the server makes it with another
 *   object ({@link #isMadeWithAnotherObject}) and which types it is made of ({@link #getTypesUsed}), for the schema DDL
 *   (defect 521, docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-20 Chromite: a base type's DEFAULT is a string literal (the catalog keeps a domain's default as an expression and a
 *   base type's as the value's text, {@link #getDefaultValueInSQL}), and ALIGNMENT, STORAGE and CATEGORY are written as
 *   CREATE TYPE takes them; the bare text, the byte count, the property names and the bare letter made the DDL fail or change
 *   the default and category (defect 525, docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-28 Chromite: a domain has the data kind of its base type, as it has its type ID, also when it is not read with
 *   the list of its schema and through another domain. A domain over bytea was no binary type (task 1063,
 *   docs/chromite/swing-data-transfer.md "PostgreSQL 값의 글").
 * - 2026-12-29 Chromite: the caller gives the schema of the type that is read, which the list of schemas need not have (task 1187,
 *   docs/chromite/postgresql-unlisted-types.md).
 * - 2026-12-29 Chromite: {@link #mayRefuseNull}: a NOT NULL domain refuses NULL in a column that takes it (task 1191,
 *   docs/chromite/swing-data-transfer.md "기본값이 있는 열의 NULL").
 * - 2026-12-30 Chromite: the commented DROP has the comment sign before each line of the name (task 1324,
 *   docs/chromite/script-comments.md)
 * - 2026-12-30 Chromite: the constraint names of a domain are quoted where they need it (task 1334,
 *   docs/chromite/quoted-names.md)
 * - 2026-12-30 Chromite: a domain's DDL has NOT NULL also on a server that keeps it only with the type, not as a constraint
 *   (before 17), and the schema of a collation outside pg_catalog (task 1343, docs/chromite/postgresql-schema-ddl.md)
 */
public class PostgreDataType extends JDBCDataType<PostgreSchema> 
    implements PostgreClass, DBSDataTypeSerial, PostgreScriptObject, DBPQualifiedObject, DBPImageProvider, DBSBindableDataType, DBPNamedObject2,
    SQLGeneratorKindLiteral {

    private static final Log log = Log.getLog(PostgreDataType.class);

    //private static final String CAT_MAIN = "Main";
    private static final String CAT_MISC = "Miscellaneous";
    private static final String CAT_MODIFIERS = "Modifiers";
    private static final String CAT_FUNCTIONS = "Functions";
    private static final String CAT_ARRAY = "Array";

    private static final String[] OID_TYPES = new String[] {
        "regproc",
        "regprocedure",
        "regoper",
        "regoperator",
        "regnamespace",
        "regclass",
        "regtype",
        "regconfig",
        "regdictionary",
        "regrole",
    };

    private static final String TYPE_ANY = "any";

    /**
     * What format_type gives for an OID that is no type.
     */
    static final String UNKNOWN_TYPE_NAME = "???";

    /**
     * Catalog types whose bare name in SQL is not the type: {@code char} is character(1) and {@code any} is a reserved word.
     * Every pg_catalog type of PostgreSQL 17 was compared with what its bare name resolves to: besides these, only bit
     * differs (bit(1) bare, see {@link #getTypeNameInSQL}). The other catalog names that are SQL keywords (varchar, numeric,
     * time, timestamp, interval, json) mean the same type bare and stay bare, as format_type writes them.
     */
    private static final Set<String> CATALOG_TYPES_QUOTED_IN_SQL = Set.of(PostgreConstants.TYPE_CHAR, TYPE_ANY);

    private static final String[] VECTOR_TYPES = {
        "int2vector",
        "oidvector"
    };

    private final boolean alias;

    private long typeId;
    private PostgreTypeType typeType;
    private PostgreTypeCategory typeCategory;
    private DBPDataKind dataKind;

    private final long ownerId;
    private boolean isByValue;
    private boolean isPreferred;
    private String arrayDelimiter;
    private long classId;
    private long elementTypeId;
    private long arrayItemTypeId;
    private String inputFunc;
    private String outputFunc;
    private String receiveFunc;
    private String sendFunc;
    private String modInFunc;
    private String modOutFunc;
    private String analyzeFunc;
    private PostgreTypeAlign align = PostgreTypeAlign.c;
    private PostgreTypeStorage storage = PostgreTypeStorage.p;
    private boolean isNotNull;
    private long baseTypeId;
    private int typeMod;
    private String baseTypeName;
    private int arrayDim;
    private long collationId;
    private String defaultValue;
    private boolean defaultIsExpression;
    private String canonicalName;
    private List<String> constraintsText;
    // Whether constraintsText has the NOT NULL of a domain
    private boolean notNullConstraint;
    private String description;
    private boolean extraDataType;
    // pg_class.relkind of the relation of a composite type (typrelid): 'c' for a standalone composite type, the relation's kind
    // for the row type of a table, view or other relation; null for other types or when the query gave none
    private String relationKind;

    private final AttributeCache attributeCache;
    private Object[] enumValues;

    public PostgreDataType(@NotNull JDBCSession session, @NotNull PostgreSchema schema, long typeId, int valueType, String name, int length, JDBCResultSet dbResult) throws DBException {
        super(schema, valueType, name, null, false, true, length, -1, -1);
        this.alias = false;
        if (schema.isCatalogSchema()) {
            this.canonicalName = PostgreConstants.DATA_TYPE_CANONICAL_NAMES.get(name);
        }
        this.typeId = typeId;
        this.typeType = PostgreTypeType.b;
        String typTypeStr = JDBCUtils.safeGetString(dbResult, "typtype"); //$NON-NLS-1$
        try {
            if (typTypeStr != null && !typTypeStr.isEmpty()) {
                this.typeType = PostgreTypeType.valueOf(typTypeStr.toLowerCase(Locale.ENGLISH));
            }
        } catch (Throwable e) {
            log.debug("Invalid type type [" + typTypeStr + "] - " + e.getMessage());
        }
        this.typeCategory = PostgreTypeCategory.X;
        boolean supportsCategory = session.getDataSource().isServerVersionAtLeast(8, 4);
        if (supportsCategory) {
            String typCategoryStr = JDBCUtils.safeGetString(dbResult, "typcategory"); //$NON-NLS-1$
            try {
                if (typCategoryStr != null && !typCategoryStr.isEmpty()) {
                    this.typeCategory = PostgreTypeCategory.valueOf(typCategoryStr.toUpperCase(Locale.ENGLISH));
                }
            } catch (Throwable e) {
                log.debug("Invalid type category [" + typCategoryStr + "] - " + e.getMessage());
            }
        }

        if (typeType == PostgreTypeType.e) {
            // Enums are strings
            this.dataKind = DBPDataKind.STRING;
        } else if (PostgreConstants.TYPE_RECORD.equals(name)) {
            // Anonymous record values have members even though pg_type has no fixed attributes for them.
            this.dataKind = DBPDataKind.STRUCT;
        } else {
            this.dataKind = JDBCDataSource.getDataKind(getName(), valueType);
            if (this.dataKind == DBPDataKind.OBJECT) {
                if (PostgreConstants.TYPE_JSONB.equals(name) || PostgreConstants.TYPE_JSON.equals(name)) {
                    this.dataKind = DBPDataKind.CONTENT;
                } else if (PostgreConstants.TYPE_INTERVAL.equals(name)) {
                    this.dataKind = DBPDataKind.DATETIME;
                }
            }
        }

        this.ownerId = JDBCUtils.safeGetLong(dbResult, "typowner"); //$NON-NLS-1$
        this.isByValue = JDBCUtils.safeGetBoolean(dbResult, "typbyval"); //$NON-NLS-1$
        if (getDataSource().isServerVersionAtLeast(8, 4)) {
            this.isPreferred = JDBCUtils.safeGetBoolean(dbResult, "typispreferred"); //$NON-NLS-1$
        }
        this.arrayDelimiter = JDBCUtils.safeGetString(dbResult, "typdelim"); //$NON-NLS-1$
        this.classId = JDBCUtils.safeGetLong(dbResult, "typrelid"); //$NON-NLS-1$
        if (this.classId != 0) {
            this.relationKind = JDBCUtils.safeGetString(dbResult, "relkind"); //$NON-NLS-1$
        }
        this.elementTypeId = JDBCUtils.safeGetLong(dbResult, "typelem"); //$NON-NLS-1$
        if (getDataSource().getServerType().supportsCustomDataTypes()) {
            this.inputFunc = JDBCUtils.safeGetString(dbResult, "typinput"); //$NON-NLS-1$
            this.outputFunc = JDBCUtils.safeGetString(dbResult, "typoutput"); //$NON-NLS-1$
            this.receiveFunc = JDBCUtils.safeGetString(dbResult, "typreceive"); //$NON-NLS-1$
            this.sendFunc = JDBCUtils.safeGetString(dbResult, "typsend"); //$NON-NLS-1$
        }
        if (getDataSource().isServerVersionAtLeast(8, 3)) {
            this.arrayItemTypeId = JDBCUtils.safeGetLong(dbResult, "typarray"); //$NON-NLS-1$
            this.modInFunc = JDBCUtils.safeGetString(dbResult, "typmodin"); //$NON-NLS-1$
            this.modOutFunc = JDBCUtils.safeGetString(dbResult, "typmodout"); //$NON-NLS-1$
        }
        this.analyzeFunc = JDBCUtils.safeGetString(dbResult, "typanalyze"); //$NON-NLS-1$
        String typAlignStr = JDBCUtils.safeGetString(dbResult, "typalign"); //$NON-NLS-1$
        if (!CommonUtils.isEmpty(typAlignStr)) {
            try {
                this.align = PostgreTypeAlign.valueOf(typAlignStr);
            } catch (Exception e) {
                log.debug("Invalid type align [" + typAlignStr + "] - " + e.getMessage());
            }
        }
        String typStorageStr = JDBCUtils.safeGetString(dbResult, "typstorage"); //$NON-NLS-1$
        if (!CommonUtils.isEmpty(typStorageStr)) {
            try {
                this.storage = PostgreTypeStorage.valueOf(typStorageStr);
            } catch (Exception e) {
                log.debug("Invalid type storage [" + typStorageStr + "] - " + e.getMessage());
            }
        }
        this.isNotNull = JDBCUtils.safeGetBoolean(dbResult, "typnotnull"); //$NON-NLS-1$
        this.baseTypeId = JDBCUtils.safeGetLong(dbResult, "typbasetype"); //$NON-NLS-1$
        this.typeMod = JDBCUtils.safeGetInt(dbResult, "typtypmod"); //$NON-NLS-1$
        this.baseTypeName = JDBCUtils.safeGetString(dbResult, "base_type_name"); //$NON-NLS-1$
        this.arrayDim = JDBCUtils.safeGetInt(dbResult, "typndims"); //$NON-NLS-1$
        if (getDataSource().getServerType().supportsCollations()) {
            this.collationId = JDBCUtils.safeGetLong(dbResult, "typcollation"); //$NON-NLS-1$
        }
        this.defaultValue = JDBCUtils.safeGetString(dbResult, "typdefault"); //$NON-NLS-1$
        // typdefaultbin (a domain's default) makes typdefault an expression; without it typdefault is the value's text
        this.defaultIsExpression = JDBCUtils.safeGetString(dbResult, "typdefaultbin") != null; //$NON-NLS-1$

        this.attributeCache = hasAttributes() ? new AttributeCache() : null;

        if (typeCategory == PostgreTypeCategory.E) {
            readEnumValues(session.getProgressMonitor());
        }
        description = JDBCUtils.safeGetString(dbResult, "description"); //$NON-NLS-1$
    }

    PostgreDataType(PostgreDataType realType, String aliasName) {
        super(realType.getParentObject(), realType);
        setName(aliasName);
        this.alias = true;

        this.typeId = realType.typeId;
        this.typeType = realType.typeType;
        this.typeCategory = realType.typeCategory;
        this.dataKind = realType.dataKind;

        this.ownerId = realType.ownerId;
        this.isByValue = realType.isByValue;
        this.isPreferred = realType.isPreferred;
        this.arrayDelimiter = realType.arrayDelimiter;
        this.classId = realType.classId;
        this.relationKind = realType.relationKind;
        this.elementTypeId = realType.elementTypeId;
        this.arrayItemTypeId = realType.arrayItemTypeId;
        this.inputFunc = realType.inputFunc;
        this.outputFunc = realType.outputFunc;
        this.receiveFunc = realType.receiveFunc;
        this.sendFunc = realType.sendFunc;
        this.modInFunc = realType.modInFunc;
        this.modOutFunc = realType.modOutFunc;
        this.analyzeFunc = realType.analyzeFunc;
        this.align = realType.align;
        this.storage = realType.storage;
        this.isNotNull = realType.isNotNull;
        this.baseTypeId = realType.baseTypeId;
        this.typeMod = realType.typeMod;
        this.arrayDim = realType.arrayDim;
        this.collationId = realType.collationId;
        this.defaultValue = realType.defaultValue;
        this.defaultIsExpression = realType.defaultIsExpression;

        this.attributeCache = null;
        this.enumValues = null;
    }

    @ForTest
    public PostgreDataType(PostgreSchema schema, int valueType, String name) {
        super(schema, valueType, name, null, false, false, -1, -1, -1);
        alias = false;
        ownerId = 0;
        attributeCache = null;
    }

    @Override
    public boolean isSerialDataType() {
        return PostgreConstants.SERIAL_TYPES.containsKey(getFullTypeName());
    }

    @NotNull
    @Override
    public DBSDataType getBaseDataType() {
        String baseTypeName = PostgreConstants.SERIAL_TYPES.get(getFullTypeName());
        return getDataSource().getLocalDataType(baseTypeName);
    }

    void resolveValueTypeFromBaseType(DBRProgressMonitor monitor) {
        if (baseTypeId > 0) {
            PostgreDataType baseType = getBaseType(monitor);
            if (baseType == null) {
                log.debug("Can't find type '" + getFullTypeName() + "' base type " + baseTypeId);
            } else {
                // The base type can be a domain that has not been resolved yet
                baseType.resolveValueTypeFromBaseType(monitor);
                if (getTypeID() != baseType.getTypeID()) {
                    //log.debug(getFullTypeName() + " type ID resolved to " + baseType.getTypeID());
                    setTypeID(baseType.getTypeID());
                }
                dataKind = baseType.getDataKind();
            }
        }
    }

    @Nullable
    String getConditionTypeCasting(boolean isInCondition, boolean castColumnName) {
        final String typeName = getTypeName();
        if (isInCondition && typeCategory == PostgreTypeCategory.E) {
            return "::text";
        }
        if (isInCondition && (PostgreConstants.TYPE_JSON.equals(typeName) || PostgreConstants.TYPE_XML.equals(typeName))) {
            // Convert value in text for json or xml columns in where condition
            // This strange case only for tables without keys
            return "::text";
        }
        if (!castColumnName && (ArrayUtils.contains(PostgreDataType.getOidTypes(), typeName) || getTypeID() == Types.OTHER)) {
            // Cast special dataTypes and use full names for user defined types
            return "::" + getFullyQualifiedName(DBPEvaluationContext.DDL);
        }
        return null;
    }

    public boolean isAlias() {
        return alias;
    }

    public void setTypeId(long typeId) {
        this.typeId = typeId;
    }

    public boolean isExtraDataType() {
        return extraDataType;
    }

    public void setExtraDataType(boolean extraDataType) {
        this.extraDataType = extraDataType;
    }

    private void readEnumValues(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (getDataSource().isSupportsEnumTable()) {
            List<PostgreEnumValue> cachedObjects = getDatabase().getEnumValueCache()
                .getAllObjects(monitor, getDatabase());
            enumValues = cachedObjects.stream()
                .filter(e -> e.getEnumTypId() == getObjectId())
                .sorted(Comparator.comparing(PostgreEnumValue::getEnumSortOrder))
                .map(PostgreEnumValue::getEnumLabel)
                .toArray();
        }
    }

    private void readNewEnumValues(DBRProgressMonitor monitor) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Refresh enum values")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT e.enumlabel \n" +
                    "FROM pg_catalog.pg_enum e\n" +
                    "WHERE e.enumtypid=?\n" +
                    "ORDER BY e.enumsortorder")) {
                dbStat.setLong(1, getObjectId());
                try (JDBCResultSet rs = dbStat.executeQuery()) {
                    List<String> values = new ArrayList<>();
                    while (rs.nextRow()) {
                        values.add(JDBCUtils.safeGetString(rs, 1));
                    }
                    enumValues = values.toArray();
                }
            } catch (SQLException e) {
                throw new DBDatabaseException("Error reading enum values", e, getDataSource());
            }
        }
    }

    public static String[] getOidTypes() {
      return OID_TYPES;
    }

    @NotNull
    @Override
    @Property(viewable = true, editable = true, order = 1)
    public String getName() {
        return super.getName();
    }

    @NotNull
    @Override
    public String getFullTypeName() {
        return super.getFullTypeName();
    }

    public String getCanonicalName() {
        return canonicalName;
    }

    @NotNull
    @Override
    public PostgreDataSource getDataSource() {
        return (PostgreDataSource) super.getDataSource();
    }

    @NotNull
    @Override
    public PostgreDatabase getDatabase() {
        return getParentObject().getDatabase();
    }

    @NotNull
    @Override
    public DBPDataKind getDataKind() {
        if (dataKind != null) {
            return dataKind;
        }
        return super.getDataKind();
    }

    @Nullable
    @Override
    public DBSDataType getComponentType(@NotNull DBRProgressMonitor monitor) throws DBException {
        return getElementType(monitor);
    }

    @Nullable
    @Override
    public Object geTypeExtension() {
        return typeCategory;
    }
    
    @Override
    public boolean isStructurallyConsistentTypeWith(@NotNull DBCAttributeMetaData metaData) {
        return super.isStructurallyConsistentTypeWith(metaData) || typeCategory == PostgreTypeCategory.E;
    }

    @Override
    @Property(viewable = false, order = 9)
    public long getObjectId() {
        return typeId;
    }

    @Property(viewable = true, order = 10)
    public PostgreTypeType getTypeType() {
        return typeType;
    }

    @Property(viewable = true, order = 11)
    public PostgreTypeCategory getTypeCategory() {
        return typeCategory;
    }

    @Property(viewable = true, optional = true, order = 12)
    public PostgreDataType getBaseType(DBRProgressMonitor monitor) {
        return getDatabase().getDataType(monitor, baseTypeId);
    }

    public boolean isArray() {
        return elementTypeId != 0;
    }

    /**
     * The element type of an array type (not of a domain over one): a column of the array keeps the element's type modifier
     * (varchar(5)[] is _varchar with atttypmod 9), a domain keeps its own.
     */
    @Nullable
    public PostgreDataType getArrayElementType() {
        if (typeCategory != PostgreTypeCategory.A || typeType == PostgreTypeType.d || elementTypeId == 0) {
            return null;
        }
        return getDatabase().getDataType(new VoidProgressMonitor(), elementTypeId);
    }

    @Property(viewable = true, optional = true, order = 13)
    public PostgreDataType getElementType(DBRProgressMonitor monitor) {
        if (typeType == PostgreTypeType.d) {
            return getBaseType(monitor).getElementType(monitor);
        }
        return elementTypeId == 0 ? null : getDatabase().getDataType(monitor, elementTypeId);
    }

    @Property(order = 15)
    public PostgreRole getOwner(DBRProgressMonitor monitor) throws DBException {
        return getDatabase().getRoleById(monitor, ownerId);
    }

    @Property(category = CAT_MISC)
    public boolean isByValue() {
        return isByValue;
    }

    @Property(category = CAT_MISC)
    public boolean isPreferred() {
        return isPreferred;
    }

    @Property(category = CAT_MISC)
    public String getDefaultValue() {
        return defaultValue;
    }

    @Property(category = CAT_FUNCTIONS)
    public String getInputFunc() {
        return inputFunc;
    }

    @Property(category = CAT_FUNCTIONS)
    public String getOutputFunc() {
        return outputFunc;
    }

    @Property(category = CAT_FUNCTIONS)
    public String getReceiveFunc() {
        return receiveFunc;
    }

    @Property(category = CAT_FUNCTIONS)
    public String getSendFunc() {
        return sendFunc;
    }

    @Property(category = CAT_FUNCTIONS)
    public String getModInFunc() {
        return modInFunc;
    }

    @Property(category = CAT_FUNCTIONS)
    public String getModOutFunc() {
        return modOutFunc;
    }

    @Property(category = CAT_FUNCTIONS)
    public String getAnalyzeFunc() {
        return analyzeFunc;
    }

    @Property(category = CAT_MODIFIERS)
    public PostgreTypeAlign getAlign() {
        return align;
    }

    @Property(category = CAT_MODIFIERS)
    public PostgreTypeStorage getStorage() {
        return storage;
    }

    @Property(category = CAT_MODIFIERS)
    public boolean isNotNull() {
        return isNotNull;
    }

    /**
     * Whether a NULL of this type may be refused: by a domain that is NOT NULL or is based on such a domain. A type without an
     * OID was not read, so it may be one. A CHECK of a domain is not looked at.
     */
    boolean mayRefuseNull() {
        PostgreDataType type = this;
        while (type != null && type.typeId > 0 && !type.isNotNull) {
            if (type.baseTypeId <= 0) {
                return false;
            }
            type = type.getBaseType(new VoidProgressMonitor());
        }
        return true;
    }

    @Property(category = CAT_MODIFIERS)
    public int getTypeMod() {
        return typeMod;
    }

    @Property(category = CAT_MODIFIERS)
    public PostgreCollation getCollationId(DBRProgressMonitor monitor) throws DBException {
        if (collationId != 0 && getDataSource().getServerType().supportsCollations()) {
            return getDatabase().getCollation(monitor, collationId);
        }
        return null;
    }

    @Property(name = "Constraints", length = PropertyLength.MULTILINE)
    public List<String> getConstraintsDefinition(DBRProgressMonitor monitor) throws DBException {
        if (typeType != PostgreTypeType.d) {
            return null;
        }
        if (constraintsText != null) {
            return constraintsText;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read domain constraint value")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT concat(pg_catalog.quote_ident(c.conname), ' ', pg_catalog.pg_get_constraintdef(oid, true)), c.contype\r\n"
                    + "FROM pg_catalog.pg_constraint c\r\n"
                    + "WHERE contypid = " + getObjectId());
                 JDBCResultSet dbResult = dbStat.executeQuery()) {
                List<String> definitions = new ArrayList<>();
                boolean notNull = false;
                while (dbResult.next()) {
                    definitions.add(dbResult.getString(1));
                    notNull |= "n".equals(dbResult.getString(2));
                }
                this.notNullConstraint = notNull;
                this.constraintsText = definitions;
            } catch (SQLException e) {
                throw new DBCException("Error reading domain constraint value", e, session.getExecutionContext());
            }
        }
        return this.constraintsText;
    }

    @Property(category = CAT_ARRAY)
    public String getArrayDelimiter() {
        return arrayDelimiter;
    }

    /**
     * Returns array type whose element is this type
     */
    @Property(category = CAT_ARRAY)
    public PostgreDataType getArrayItemType(DBRProgressMonitor monitor) {
        return arrayItemTypeId == 0 ? null : getDatabase().getDataType(monitor, arrayItemTypeId);
    }

    // Plain type
    public boolean isPlainType() {
        return arrayItemTypeId != 0;
    }

    @Property(category = CAT_ARRAY)
    public int getArrayDim() {
        return arrayDim;
    }

    public boolean hasAttributes() {
        return typeType == PostgreTypeType.c && classId >= 0;
    }

    /**
     * Whether the server makes this type itself together with another object: an array type (with its element type), the row
     * type of a table, view or other relation (with the relation) and the multirange type of a range type (with the range
     * type). Such a type has no DDL of its own, and a script that created it would clash with that object. A standalone
     * composite type ({@code CREATE TYPE ... AS (...)}, relation kind 'c') is a type of its own.
     */
    public boolean isMadeWithAnotherObject() {
        return isArray()
            || typeType == PostgreTypeType.m
            || typeType == PostgreTypeType.c && relationKind != null && !RelKind.c.getCode().equals(relationKind);
    }

    /**
     * The types that must exist before this type is created: a domain's base type, a composite type's member types and a
     * range type's subtype; an array stands for its element type. The schema DDL writes a schema's types in this order.
     */
    @NotNull
    List<PostgreDataType> getTypesUsed(@NotNull DBRProgressMonitor monitor) throws DBException {
        List<PostgreDataType> used = new ArrayList<>();
        switch (typeType) {
            case d -> used.add(getBaseType(monitor));
            case c -> {
                for (PostgreDataTypeAttribute attribute : CommonUtils.safeCollection(getAttributes(monitor))) {
                    used.add(attribute.getDataType());
                }
            }
            case r -> used.add(getDatabase().getDataType(monitor, readRangeDefinition(monitor).subtypeId()));
            default -> {
            }
        }
        List<PostgreDataType> types = new ArrayList<>();
        for (PostgreDataType type : used) {
            if (type != null && type.isArray()) {
                type = getDatabase().getDataType(monitor, type.elementTypeId);
            }
            if (type != null) {
                types.add(type);
            }
        }
        return types;
    }

    /**
     * A range type's row of {@code pg_range}, with the names its DDL writes: the operator class and the collation only when
     * they are not the subtype's defaults, the functions when set, the multirange type from PostgreSQL 14 (null otherwise).
     */
    private record RangeDefinition(
        long subtypeId,
        @NotNull String subtypeName,
        @Nullable String operatorClass,
        @Nullable String collation,
        @Nullable String canonical,
        @Nullable String subtypeDiff,
        @Nullable String multirangeType
    ) {
    }

    @NotNull
    private RangeDefinition readRangeDefinition(@NotNull DBRProgressMonitor monitor) throws DBException {
        boolean hasMultirange = getDataSource().isServerVersionAtLeast(14, 0);
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read range type definition");
             JDBCPreparedStatement dbStat = session.prepareStatement(
                 "SELECT r.rngsubtype,pg_catalog.format_type(r.rngsubtype, NULL) AS subtype_name," +
                 "\nCASE WHEN opc.opcdefault THEN NULL ELSE pg_catalog.quote_ident(opcn.nspname) || '.' || pg_catalog.quote_ident(opc.opcname) END AS opclass_name," +
                 "\nCASE WHEN r.rngcollation = st.typcollation THEN NULL ELSE pg_catalog.quote_ident(colln.nspname) || '.' || pg_catalog.quote_ident(coll.collname) END AS collation_name," +
                 "\npg_catalog.quote_ident(cann.nspname) || '.' || pg_catalog.quote_ident(can.proname) AS canonical_name," +
                 "\npg_catalog.quote_ident(diffn.nspname) || '.' || pg_catalog.quote_ident(diff.proname) AS subtype_diff_name," +
                 (hasMultirange ?
                     "\npg_catalog.quote_ident(mrn.nspname) || '.' || pg_catalog.quote_ident(mr.typname) AS multirange_name" :
                     "\nNULL AS multirange_name") +
                 "\nFROM pg_catalog.pg_range r" +
                 "\nJOIN pg_catalog.pg_type st ON st.oid = r.rngsubtype" +
                 "\nLEFT OUTER JOIN pg_catalog.pg_opclass opc ON opc.oid = r.rngsubopc" +
                 "\nLEFT OUTER JOIN pg_catalog.pg_namespace opcn ON opcn.oid = opc.opcnamespace" +
                 "\nLEFT OUTER JOIN pg_catalog.pg_collation coll ON coll.oid = r.rngcollation" +
                 "\nLEFT OUTER JOIN pg_catalog.pg_namespace colln ON colln.oid = coll.collnamespace" +
                 "\nLEFT OUTER JOIN pg_catalog.pg_proc can ON can.oid = r.rngcanonical" +
                 "\nLEFT OUTER JOIN pg_catalog.pg_namespace cann ON cann.oid = can.pronamespace" +
                 "\nLEFT OUTER JOIN pg_catalog.pg_proc diff ON diff.oid = r.rngsubdiff" +
                 "\nLEFT OUTER JOIN pg_catalog.pg_namespace diffn ON diffn.oid = diff.pronamespace" +
                 (hasMultirange ?
                     "\nLEFT OUTER JOIN pg_catalog.pg_type mr ON mr.oid = r.rngmultitypid" +
                     "\nLEFT OUTER JOIN pg_catalog.pg_namespace mrn ON mrn.oid = mr.typnamespace" : "") +
                 "\nWHERE r.rngtypid = ?")) {
            dbStat.setLong(1, getObjectId());
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                // No row: the type was dropped, or dropped and created again under a new OID, since it was read
                if (!dbResult.next()) {
                    throw PostgreUtils.makeDefinitionNotFoundError(this);
                }
                return new RangeDefinition(
                    JDBCUtils.safeGetLong(dbResult, "rngsubtype"),
                    CommonUtils.notEmpty(JDBCUtils.safeGetString(dbResult, "subtype_name")),
                    JDBCUtils.safeGetString(dbResult, "opclass_name"),
                    JDBCUtils.safeGetString(dbResult, "collation_name"),
                    JDBCUtils.safeGetString(dbResult, "canonical_name"),
                    JDBCUtils.safeGetString(dbResult, "subtype_diff_name"),
                    JDBCUtils.safeGetString(dbResult, "multirange_name"));
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, getDataSource());
        }
    }

    @NotNull
    @Override
    public DBSEntityType getEntityType() {
        return DBSEntityType.TYPE;
    }

    @NotNull
    @Override
    public List<? extends DBSContextBoundAttribute> bindAttributesToContext(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBDAttributeBinding memberContext
    ) throws DBException {
        List<PostgreDataTypeAttribute> attrs = this.getAttributes(monitor);
        if (attrs == null) {
            return null;
        }

        DBSEntityAttribute entityAttribute = memberContext.getTopParent().getEntityAttribute();
        DBSEntity container = entityAttribute == null ? this : entityAttribute.getParentObject();

        List<PostgreDataBoundTypeAttribute<?>> boundAttrs = new ArrayList<>(attrs.size());
        for (PostgreDataTypeAttribute attr : attrs) {
            boundAttrs.add(new PostgreDataBoundTypeAttribute(monitor, container, memberContext, attr));
        }
        return boundAttrs;
    }

    @Override
    public List<PostgreDataTypeAttribute> getAttributes(@NotNull DBRProgressMonitor monitor) throws DBException {
        return attributeCache == null ? null : attributeCache.getAllObjects(monitor, this);
    }

    @Override
    public PostgreDataTypeAttribute getAttribute(@NotNull DBRProgressMonitor monitor, @NotNull String attributeName) throws DBException {
        return attributeCache == null ? null : attributeCache.getObject(monitor, this, attributeName);
    }

    @Override
    public Collection<? extends DBSEntityConstraint> getConstraints(@NotNull DBRProgressMonitor monitor) throws DBException {
        return null;
    }

    @Override
    public Collection<? extends DBSEntityAssociation> getAssociations(@NotNull DBRProgressMonitor monitor) throws DBException {
        return null;
    }

    @Override
    public Collection<? extends DBSEntityAssociation> getReferences(@NotNull DBRProgressMonitor monitor) throws DBException {
        return null;
    }

    @NotNull
    @Override
    public DBCLogicalOperator[] getSupportedOperators(@NotNull DBSTypedObject attribute) {
        if (dataKind == DBPDataKind.STRING) {
            if (typeCategory == PostgreTypeCategory.S || typeCategory == PostgreTypeCategory.E || typeCategory == PostgreTypeCategory.X) {
                return new DBCLogicalOperator[]{
                    DBCLogicalOperator.IS_NULL,
                    DBCLogicalOperator.IS_NOT_NULL,
                    DBCLogicalOperator.EQUALS,
                    DBCLogicalOperator.NOT_EQUALS,
                    DBCLogicalOperator.GREATER,
                    DBCLogicalOperator.LESS,
                    DBCLogicalOperator.LIKE,
                    DBCLogicalOperator.ILIKE,
                    DBCLogicalOperator.IN,
                };
            } else {
                return new DBCLogicalOperator[] {
                    DBCLogicalOperator.IS_NULL,
                    DBCLogicalOperator.IS_NOT_NULL
                };
            }
        } else if (dataKind == DBPDataKind.OBJECT && (typeCategory == PostgreTypeCategory.G || typeCategory == PostgreTypeCategory.U)) {
            List<DBCLogicalOperator> operators = new ArrayList<DBCLogicalOperator>();
            if (attribute instanceof DBSAttributeBase && !((DBSAttributeBase) attribute).isRequired()) {
                operators.add(DBCLogicalOperator.IS_NULL);
                operators.add(DBCLogicalOperator.IS_NOT_NULL);
            }
            operators.add(DBCLogicalOperator.EQUALS);
            return operators.toArray(new DBCLogicalOperator[0]);
        }
        return super.getSupportedOperators(attribute);
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        // The members, enum values and domain checks are read by the type's OID, which changes when another connection drops
        // the type and creates it again: the type's row is read again by its schema and name first
        if (!alias && isPersisted() && getParentObject().getDataTypeCache().refreshObject(monitor, getParentObject(), this) == null) {
            return null;
        }
        if (attributeCache != null) {
            attributeCache.clearCache();
        }
        if (enumValues != null) {
            getDatabase().getEnumValueCache().clearCache();
            enumValues = null;
        }
        constraintsText = null;
        return this;
    }

    @Property(viewable = true, order = 16, visibleIf = EnumTypeValidator.class)
    public Object[] getEnumValues(DBRProgressMonitor monitor) {
        if (typeCategory == PostgreTypeCategory.E && ArrayUtils.isEmpty(enumValues)) {
            try {
                readEnumValues(monitor);
                if (ArrayUtils.isEmpty(enumValues)) {
                    // Probably new objects not cached yet. Let's read them.
                    readNewEnumValues(monitor);
                }
            } catch (DBException e) {
                log.error("Can't read enum values of type " + getFullTypeName());
                enumValues = new Object[]{0};
            }
        }
        return enumValues;
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        final PostgreSchema owner = getParentObject();
        if (owner == null || owner.getName().equals(PostgreConstants.CATALOG_SCHEMA_NAME)) {
            if (owner != null && CATALOG_TYPES_QUOTED_IN_SQL.contains(getName())) {
                return DBUtils.getQuotedIdentifier(owner.getDataSource(), getName(), true, true);
            }
            return getName();
        } else {
            return DBUtils.getQuotedIdentifier(owner) + "." + DBUtils.getQuotedIdentifier(this);
        }
    }

    /**
     * The type in SQL with the type modifier {@code typeMod} (-1: none), as a column, a composite type member or a cast
     * declares it: the qualified name and the modifier text of the type's handler. bit without a modifier is "bit", as
     * format_type writes it, because bare bit is bit(1): a column made from a bit literal (CREATE TABLE AS) or a cast of a bit
     * argument would lose bits. An array with a modifier is its element type with the modifier and [] (varchar(5)[], as
     * format_type writes it): the array's name takes no modifier. Without one the array keeps its name (_varchar, _bit), since
     * varchar[] is the same type but bit[] would be bit(1)[].
     */
    @NotNull
    public String getTypeNameInSQL(int typeMod) {
        if (typeMod >= 0) {
            final PostgreDataType elementType = getArrayElementType();
            if (elementType != null) {
                return elementType.getTypeNameInSQL(typeMod) + "[]";
            }
        }
        final PostgreTypeHandler handler = PostgreTypeHandlerProvider.getTypeHandler(this);
        final String modifiers = handler == null ? "" : handler.getTypeModifiersString(this, typeMod);
        final PostgreSchema owner = getParentObject();
        if (modifiers.isEmpty() && getObjectId() == PostgreOid.BIT && owner != null && owner.isCatalogSchema()) {
            return DBUtils.getQuotedIdentifier(owner.getDataSource(), getName(), true, true);
        }
        return getFullyQualifiedName(DBPEvaluationContext.DDL) + modifiers;
    }

    /**
     * Whether false, 0 or '' (the literal of the type's data kind) is a value of the type: only for a type of the matching
     * category (boolean, numeric, string). An enum and the reg* types are strings to the model but refuse '', a bit string is a
     * number to the model but refuses 0. A category PostgreSQL does not define, or none (servers without typcategory), keeps
     * the literal.
     */
    @Override
    public boolean takesKindLiteral() {
        final PostgreTypeCategory kindCategory = switch (getDataKind()) {
            case BOOLEAN -> PostgreTypeCategory.B;
            case NUMERIC -> PostgreTypeCategory.N;
            case STRING -> PostgreTypeCategory.S;
            default -> null;
        };
        if (kindCategory == null || typeCategory == null || typeCategory == PostgreTypeCategory.X || typeCategory == PostgreTypeCategory.Y) {
            return true;
        }
        return typeCategory == kindCategory;
    }

    @Nullable
    @Override
    public DBPImage getObjectImage() {
        if (PostgreConstants.TYPE_JSONB.equals(getName()) || PostgreConstants.TYPE_JSON.equals(getName())) {
            return DBIcon.TYPE_JSON;
        }
        return null;
    }

    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        StringBuilder sql = new StringBuilder();

        if (typeType == PostgreTypeType.d) {
            sql.append(SQLUtils.toCommentLines(getDataSource(), "DROP DOMAIN " + getFullyQualifiedName(DBPEvaluationContext.DDL) + ";")); //$NON-NLS-1$ //$NON-NLS-2$
        } else {
            sql.append(SQLUtils.toCommentLines(getDataSource(), "DROP TYPE " + getFullyQualifiedName(DBPEvaluationContext.DDL) + ";")); //$NON-NLS-1$ //$NON-NLS-2$
        }
        sql.append("\n\n"); //$NON-NLS-1$

        switch (typeType) {
            case p: {
                sql.append("CREATE TYPE ").append(getFullyQualifiedName(DBPEvaluationContext.DDL)).append(";"); //$NON-NLS-1$ //$NON-NLS-2$
                break;
            }
            case d: {
                sql.append("CREATE DOMAIN ").append(getFullyQualifiedName(DBPEvaluationContext.DDL)).append(" AS "); //$NON-NLS-1$ //$NON-NLS-2$
                if (baseTypeName != null) {
                    sql.append(baseTypeName);
                } else {
                    sql.append(getBaseType(monitor).getFullyQualifiedName(DBPEvaluationContext.DDL));
                }
                PostgreCollation collation = getCollationId(monitor);
                if (collation != null) {
                    sql.append("\n\tCOLLATE "); //$NON-NLS-1$
                    sql.append(collation.getSchemaPrefixInSQL(monitor)).append(DBUtils.getQuotedIdentifier(collation));
                }
                if (!CommonUtils.isEmpty(defaultValue)) {
                    sql.append("\n\tDEFAULT ").append(getDefaultValueInSQL()); //$NON-NLS-1$
                }
                List<String> constraints = getConstraintsDefinition(monitor);
                if (isNotNull && !notNullConstraint) {
                    sql.append("\n\tNOT NULL"); //$NON-NLS-1$
                }
                for (String constraint : constraints) {
                    if (!CommonUtils.isEmpty(constraint)) {
                        sql.append("\n\tCONSTRAINT ").append(constraint); //$NON-NLS-1$
                    }
                }

                sql.append(";"); //$NON-NLS-1$
                break;
            }
            case e: {
                sql.append("CREATE TYPE ").append(getFullyQualifiedName(DBPEvaluationContext.DDL)).append(" AS ENUM (\n"); //$NON-NLS-1$ //$NON-NLS-2$
                if (enumValues != null) {
                    for (int i = 0; i < enumValues.length; i++) {
                        Object item = enumValues[i];
                        sql.append("\t").append(SQLUtils.quoteString(this, CommonUtils.toString(item)));
                        if (i < enumValues.length - 1) sql.append(",\n"); //$NON-NLS-1$
                    }
                }
                sql.append(");\n"); //$NON-NLS-1$
                break;
            }
            case r: {
                // The range's own row (pg_range), written as pg_dump writes it. The multirange type is named because the
                // server makes it with the range under a default name, which the user may have changed
                RangeDefinition range = readRangeDefinition(monitor);
                PostgreDataType subtype = getDatabase().getDataType(monitor, range.subtypeId());
                sql.append("CREATE TYPE ").append(getFullyQualifiedName(DBPEvaluationContext.DDL)).append(" AS RANGE ("); //$NON-NLS-1$ //$NON-NLS-2$
                appendCreateTypeParameter(sql, "SUBTYPE", subtype == null ? range.subtypeName() : subtype.getFullyQualifiedName(DBPEvaluationContext.DDL));
                appendCreateTypeParameter(sql, "SUBTYPE_OPCLASS", range.operatorClass());
                appendCreateTypeParameter(sql, "COLLATION", range.collation());
                appendCreateTypeParameter(sql, "CANONICAL", range.canonical());
                appendCreateTypeParameter(sql, "SUBTYPE_DIFF", range.subtypeDiff());
                appendCreateTypeParameter(sql, "MULTIRANGE_TYPE_NAME", range.multirangeType());
                sql.append(");\n"); //$NON-NLS-1$
                break;
            }
            case b: {
                sql.append("CREATE TYPE ").append(getFullyQualifiedName(DBPEvaluationContext.DDL)).append(" ("); //$NON-NLS-1$ //$NON-NLS-2$

                if (isValidFuncRef(inputFunc)) appendCreateTypeParameter(sql, "INPUT", inputFunc);
                if (isValidFuncRef(outputFunc)) appendCreateTypeParameter(sql, "OUTPUT", outputFunc);
                if (isValidFuncRef(receiveFunc)) appendCreateTypeParameter(sql, "RECEIVE", receiveFunc);
                if (isValidFuncRef(sendFunc)) appendCreateTypeParameter(sql, "SEND", sendFunc);
                if (isValidFuncRef(modInFunc)) appendCreateTypeParameter(sql, "TYPMOD_IN", modInFunc);
                if (isValidFuncRef(modOutFunc)) appendCreateTypeParameter(sql, "TYPMOD_OUT", modOutFunc);
                if (isValidFuncRef(analyzeFunc)) appendCreateTypeParameter(sql, "ANALYZE", analyzeFunc);
                if (getMaxLength() > 0) appendCreateTypeParameter(sql, "INTERNALLENGTH", getMaxLength());
                if (isByValue) appendCreateTypeParameter(sql, "PASSEDBYVALUE");
                // The words CREATE TYPE takes, as pg_dump writes them: the alignment and storage names the properties show
                // (int, any, ...) and their byte counts are not among them, and a bare category letter would be read as a
                // lower-case name. The alignment is always written: an omitted one is int4, not char
                if (align != null) appendCreateTypeParameter(sql, "ALIGNMENT", getAlignmentInSQL(align));
                if (storage != null) appendCreateTypeParameter(sql, "STORAGE", getStorageInSQL(storage));
                if (typeCategory != null) appendCreateTypeParameter(sql, "CATEGORY", SQLUtils.quoteString(this, typeCategory.name()));
                if (isPreferred) appendCreateTypeParameter(sql, "PREFERRED", isPreferred);
                appendCreateTypeParameter(sql, "DEFAULT", getDefaultValueInSQL());

                PostgreDataType elementType = getElementType(monitor);
                if (elementType != null) {
                    appendCreateTypeParameter(sql, "ELEMENT", elementType.getFullyQualifiedName(DBPEvaluationContext.DDL));
                }
                if (!CommonUtils.isEmpty(arrayDelimiter)) appendCreateTypeParameter(sql, "DELIMITER", SQLUtils.quoteString(getDataSource(), arrayDelimiter));
                if (collationId != 0) appendCreateTypeParameter(sql, "COLLATABLE", true);

                sql.append(");\n"); //$NON-NLS-1$
                break;
            }
            case c: {
                sql.append("CREATE TYPE ").append(getFullyQualifiedName(DBPEvaluationContext.DDL)).append(" AS ("); //$NON-NLS-1$ //$NON-NLS-2$
                Collection<PostgreDataTypeAttribute> attributes = getAttributes(monitor);
                if (!CommonUtils.isEmpty(attributes)) {
                    boolean first = true;
                    for (PostgreDataTypeAttribute attr : attributes) {
                        if (!first) sql.append(","); //$NON-NLS-1$
                        first = false;

                        // The member's type as SQL with its own type modifier, as a table column's DDL writes it: not its
                        // bare name ("a,b", another schema's type, "char"), and not the generic length rule, which lost
                        // bit(3), varbit(5), timestamp(3) and interval fields and wrote bit for "bit"
                        final PostgreDataType attrType = attr.getDataType();
                        sql.append("\n\t") //$NON-NLS-1$
                            .append(DBUtils.getQuotedIdentifier(attr)).append(" "); //$NON-NLS-1$
                        if (attrType == null) {
                            sql.append(attr.getTypeName());
                            String modifiers = SQLUtils.getColumnTypeModifiers(getDataSource(), attr, attr.getTypeName(), attr.getDataKind());
                            if (modifiers != null) sql.append(modifiers);
                        } else {
                            sql.append(attrType.getTypeNameInSQL(attr.getTypeMod()));
                        }
                    }
                }
                sql.append(");\n"); //$NON-NLS-1$
                break;
            }
            default: {
                sql.append(SQLUtils.toCommentLines(
                    getDataSource(),
                    "Data type " + getFullyQualifiedName(DBPEvaluationContext.UI) + " (" + typeType.getName() + ") DDL is not supported"
                )).append("\n");
                break;
            }
        }

        String description = getDescription();
        if (!CommonUtils.isEmpty(description)) {
            sql.append("\nCOMMENT ON TYPE ") //$NON-NLS-1$
                    .append(getFullyQualifiedName(DBPEvaluationContext.DDL))
                    .append(" IS ") //$NON-NLS-1$
                    .append(SQLUtils.quoteString(this, description))
                    .append(";"); //$NON-NLS-1$
        }

        return sql.toString();
    }

    private boolean isValidFuncRef(String func) {
        return !CommonUtils.isEmpty(func) && !func.equals("-"); //$NON-NLS-1$
    }

    /**
     * The default as SQL. With {@code typdefaultbin} (a domain's default) the catalog's {@code typdefault} is an expression;
     * without it (a base type's default) it is the value's text, which the type's input function reads, and is written as a
     * string literal of the dialect, as pg_dump writes it.
     */
    @Nullable
    private String getDefaultValueInSQL() {
        if (defaultValue == null || defaultIsExpression) {
            return defaultValue;
        }
        return SQLUtils.quoteString(this, defaultValue);
    }

    @NotNull
    private static String getAlignmentInSQL(@NotNull PostgreTypeAlign align) {
        return switch (align) {
            case c -> "char"; //$NON-NLS-1$
            case s -> "int2"; //$NON-NLS-1$
            case i -> "int4"; //$NON-NLS-1$
            case d -> "double"; //$NON-NLS-1$
        };
    }

    @NotNull
    private static String getStorageInSQL(@NotNull PostgreTypeStorage storage) {
        return switch (storage) {
            case p -> "plain"; //$NON-NLS-1$
            case e -> "external"; //$NON-NLS-1$
            case m -> "main"; //$NON-NLS-1$
            case x -> "extended"; //$NON-NLS-1$
        };
    }

    private void appendCreateTypeParameter(@NotNull StringBuilder sql, @NotNull String name, @Nullable Object value) {
        if (value == null) {
            return;
        }
        if (sql.charAt(sql.length() - 1)!= '(') {
            sql.append(","); //$NON-NLS-1$
        }
        sql.append("\n\t").append(name).append(" = ").append(value); //$NON-NLS-1$ //$NON-NLS-2$
    }

    private void appendCreateTypeParameter(@NotNull StringBuilder sql, @NotNull String name) {
        if (Character.isLetterOrDigit(sql.charAt(sql.length() - 1))) {
            sql.append(",");//$NON-NLS-1$
        }
        sql.append("\n\t").append(name); //$NON-NLS-1$
    }

    @Override
    public void setObjectDefinitionText(String sourceText) throws DBException {
        throw new DBCFeatureNotSupportedException();
    }

    class AttributeCache extends JDBCObjectCache<PostgreDataType, PostgreDataTypeAttribute> {

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull PostgreDataType postgreDataType) throws SQLException {
            JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT c.relname,row_number() OVER (ORDER BY a.attnum) as attnum,a.*,pg_catalog.pg_get_expr(ad.adbin, ad.adrelid, true) as def_value,dsc.description" +
                "\nFROM pg_catalog.pg_attribute a" +
                "\nINNER JOIN pg_catalog.pg_class c ON (a.attrelid=c.oid)" +
                "\nLEFT OUTER JOIN pg_catalog.pg_attrdef ad ON (a.attrelid=ad.adrelid AND a.attnum = ad.adnum)" +
                "\nLEFT OUTER JOIN pg_catalog.pg_description dsc ON (c.oid=dsc.objoid AND a.attnum = dsc.objsubid)" +
                "\nWHERE a.attnum > 0 AND NOT a.attisdropped AND c.oid=?" +
                "\nORDER BY a.attnum");
            dbStat.setLong(1, postgreDataType.classId);
            return dbStat;
        }

        @Override
        protected PostgreDataTypeAttribute fetchObject(@NotNull JDBCSession session, @NotNull PostgreDataType postgreDataType, @NotNull JDBCResultSet resultSet) throws SQLException, DBException {
            return new PostgreDataTypeAttribute(session.getProgressMonitor(), postgreDataType, resultSet);
        }
    }

    @Property(order = 100, length = PropertyLength.MULTILINE, editable = true, viewable = true, updatable = true)
    @Override
    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public static PostgreDataType readDataType(@NotNull JDBCSession session, @NotNull PostgreSchema dataTypeSchema, @NotNull JDBCResultSet dbResult, boolean skipTables) throws SQLException, DBException
    {
        long typeId = JDBCUtils.safeGetLong(dbResult, "oid"); //$NON-NLS-1$
        String name = JDBCUtils.safeGetString(dbResult, "typname"); //$NON-NLS-1$
        if (CommonUtils.isEmpty(name)) {
            log.debug("Empty name for data type " + typeId);
            return null;
        }
        boolean readAllTypes = dataTypeSchema.getDataSource().supportReadingAllDataTypes();
        if (!readAllTypes && skipTables) {
            String relKind = JDBCUtils.safeGetString(dbResult, "relkind"); //$NON-NLS-1$
            if (relKind != null) {
                try {
                    final RelKind tableType = RelKind.valueOf(relKind);
                    if (tableType != RelKind.c) {
                        // No a composite data type - skip it
                        return null;
                    }
                } catch (Exception e) {
                    log.debug(e.getMessage());
                }
            }
        }
        int typeLength = JDBCUtils.safeGetInt(dbResult, "typlen"); //$NON-NLS-1$
        PostgreTypeCategory typeCategory;
        final String catString =
            PostgreUtils.supportsTypeCategory(session.getDataSource()) ? JDBCUtils.safeGetString(dbResult, "typcategory") : null; //$NON-NLS-1$
        if (catString == null) {
            typeCategory = null;
        } else {
            try {
                typeCategory = PostgreTypeCategory.valueOf(catString.toUpperCase());
            } catch (IllegalArgumentException e) {
                log.debug(e);
                typeCategory = null;
            }
        }

        int valueType;
        if (ArrayUtils.contains(OID_TYPES, name) || ArrayUtils.contains(VECTOR_TYPES, name) || name.equals(PostgreConstants.TYPE_HSTORE)) {
            valueType = Types.VARCHAR;
        } else {
            if (typeCategory == null) {
                final long typElem = JDBCUtils.safeGetLong(dbResult, "typelem");
                // In old PostgreSQL versions
                switch ((int) typeId) {
                    case PostgreOid.BIT:
                        valueType = Types.BIT;
                        break;
                    case PostgreOid.BOOL:
                        valueType = Types.BOOLEAN;
                        break;
                    case PostgreOid.INT2:
                        valueType = Types.SMALLINT;
                        break;
                    case PostgreOid.INT4:
                        valueType = Types.INTEGER;
                        break;
                    case PostgreOid.INT8:
                        valueType = Types.BIGINT;
                        break;
                    case PostgreOid.FLOAT4:
                        valueType = Types.FLOAT;
                        break;
                    case PostgreOid.FLOAT8:
                        valueType = Types.DOUBLE;
                        break;
                    case PostgreOid.NUMERIC:
                        valueType = Types.NUMERIC;
                        break;
                    case PostgreOid.CHAR:
                        valueType = Types.CHAR;
                        break;
                    case PostgreOid.VARCHAR:
                        valueType = Types.VARCHAR;
                        break;
                    case PostgreOid.DATE:
                        valueType = Types.DATE;
                        break;
                    case PostgreOid.TIME:
                    case PostgreOid.TIMETZ:
                        valueType = Types.TIME;
                        break;
                    case PostgreOid.TIMESTAMP:
                    case PostgreOid.TIMESTAMPTZ:
                        valueType = Types.TIMESTAMP;
                        break;
                    case PostgreOid.BYTEA:
                        valueType = Types.BINARY;
                        break;
                    case PostgreOid.BPCHAR:
                        valueType = Types.CHAR;
                        break;
                    case PostgreOid.XML:
                        valueType = Types.SQLXML;
                        break;
                    case PostgreOid.NAME:
                        valueType = Types.VARCHAR;
                        break;
                    case PostgreOid.OID:
                    case PostgreOid.BOX:
                        valueType = Types.OTHER;
                        break;
                    default:
                        if (typElem > 0 && typeLength < 0) {
                            valueType = Types.ARRAY;
                        } else {
                            valueType = Types.OTHER;
                        }
                        break;
                }
            } else {
                switch (typeCategory) {
                    case A:
                        valueType = Types.ARRAY;
                        break;
                    case P:
                        valueType = Types.OTHER;
                        break;
                    case B:
                        valueType = Types.BOOLEAN;
                        break;
                    case C:
                        valueType = Types.STRUCT;
                        break;
                    case D:
                        if (typeLength == 4) {
                            valueType = Types.DATE;
                        } else {
                            switch ((int) typeId) {
                                case PostgreOid.DATE:
                                    valueType = Types.DATE;
                                    break;
                                case PostgreOid.TIME:
                                case PostgreOid.TIMETZ:
                                    valueType = Types.TIME;
                                    break;
                                case PostgreOid.TIMESTAMP:
                                case PostgreOid.TIMESTAMPTZ:
                                    valueType = Types.TIMESTAMP;
                                    break;
                                default:
                                    valueType = Types.TIMESTAMP;
                                    break;
                            }
                        }
                        break;
                    case N:
                        valueType = Types.NUMERIC;
                        // Kind of a hack (#7459). Don't know any better way to distinguish floats from integers
                        String outputF = JDBCUtils.safeGetString(dbResult, "typoutput");
                        if (name.equals("numeric")) {
                            valueType = Types.NUMERIC;
                        } else if (outputF != null && outputF.startsWith("float")) {
                            switch (typeLength) {
                                case 4:
                                    valueType = Types.FLOAT;
                                    break;
                                case 8:
                                    valueType = Types.DOUBLE;
                                    break;
                            }
                        } else {
                            switch (typeLength) {
                                case 2:
                                    valueType = Types.SMALLINT;
                                    break;
                                case 4:
                                    valueType = Types.INTEGER;
                                    break;
                                case 8:
                                    valueType = Types.BIGINT;
                                    break;
                            }
                        }
                        break;
                    case S:
                        //                if (name.equals("text")) {
                        //                    valueType = Types.CLOB;
                        //                } else {
                        valueType = Types.VARCHAR;
                        //                }
                        break;
                    case U:
                        switch (name) {
                            case "bytea":
                                valueType = Types.BINARY;
                                break;
                            case PostgreConstants.TYPE_XML:
                                valueType = Types.SQLXML;
                                break;
                            case "int1":
                            case "uint1":
                            case "uint2":
                                valueType = Types.SMALLINT;
                                break;
                            case "uint4":
                                valueType = Types.INTEGER;
                                break;
                            case "uint8":
                                // All (u)int+number types are custom, from pguint extension. Pguint is popular and we know that these types are numeric
                                valueType = Types.BIGINT;
                                break;
                            default:
                                valueType = Types.OTHER;
                                break;
                        }
                        break;
                    case V:
                        valueType = Types.NUMERIC;
                        break;
                    default:
                        valueType = Types.OTHER;
                        break;
                }
            }
        }

        return new PostgreDataType(
            session,
            dataTypeSchema,
            typeId,
            valueType,
            name,
            typeLength,
            dbResult);
    }

    public static class EnumTypeValidator implements IPropertyValueValidator<PostgreDataType, Object> {
        @Override
        public boolean isValidValue(@NotNull PostgreDataType object, @Nullable Object value) throws IllegalArgumentException {
            return object.getTypeCategory() == PostgreTypeCategory.E;
        }
    }

}
