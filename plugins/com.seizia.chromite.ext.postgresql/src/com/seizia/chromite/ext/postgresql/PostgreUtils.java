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

package com.seizia.chromite.ext.postgresql;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.ext.generic.model.GenericStructContainer;
import com.seizia.chromite.ext.postgresql.edit.PostgreCommandGrantPrivilege;
import com.seizia.chromite.ext.postgresql.edit.PostgreViewManager;
import com.seizia.chromite.ext.postgresql.internal.PostgreSQLMessages;
import com.seizia.chromite.ext.postgresql.model.*;
import com.seizia.chromite.ext.postgresql.model.impls.PostgreServerPostgreSQL;
import com.seizia.chromite.ext.postgresql.model.impls.PostgreServerType;
import com.seizia.chromite.ext.postgresql.model.impls.PostgreServerTypeRegistry;
import com.seizia.chromite.ext.postgresql.model.impls.cockroach.PostgreServerCockroachDB;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.connection.DBPDriverConfigurationType;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.edit.DBERegistry;
import com.seizia.chromite.model.exec.DBCEntityMetaData;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistActionComment;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCColumnMetaData;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.cache.AbstractObjectCache;
import com.seizia.chromite.runtime.DBWorkbench;
import org.eclipse.osgi.util.NLS;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.Pair;

import java.lang.reflect.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Types;
import java.util.*;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * postgresql utils
 *
 * 설계: function argument defaults are split from the one text the server writes for the whole list
 * ({@link #splitExpressionList}), not read per argument with {@code pg_get_function_arg_default}: that function exists only
 * from PostgreSQL 9.4, and the other servers of this driver family (Greenplum, GaussDB, Kingbase and the rest) give their
 * routines the same {@code arg_defaults} column from their own queries.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: {@link #splitExpressionList} splits function argument defaults by SQL quoting and brackets; they were
 *   read as a CSV line, so a comma inside a literal, call or array, or a line break inside a literal, gave defaults to the
 *   wrong parameters (defect 467, docs/chromite/postgresql-routine-defaults.md).
 * - 2026-12-19 Chromite: {@link #resolveTypeFullName} finds a type written as a quoted name without a schema ("char", "bit"),
 *   the text a column of those types now shows and writes (defect 470, docs/chromite/postgresql-type-names-in-sql.md).
 * - 2026-12-19 Chromite: {@link #makeDefinitionNotFoundError}, the error the models give when their OID no longer finds their
 *   definition (defect 503, docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-19 Chromite: the comment written in place of a part of an object's extra DDL that could not be read (defect 508)
 *   moved to SQLDatabasePersistActionComment.makeReadErrorComment, shared with the generic table DDL (defect 511,
 *   docs/chromite/table-ddl-read-errors.md).
 * - 2026-12-25 Chromite: {@link #getOptionsString} quotes the option names and values as SQL; a value with a quote or a name
 *   that is not a plain identifier gave DDL that does not run (defect 704, docs/chromite/postgresql-foreign-options.md).
 * - 2026-12-28 Chromite: {@link #getDomainBaseType}, {@link #getValueTypeName}: the value of a domain is one of its base
 *   type (task 1063,
 *   docs/chromite/swing-data-transfer.md "PostgreSQL 값의 글").
 * - 2026-12-29 Chromite: {@link #getDomainOverBaseType}, which has the length and the digits of the base type (task 903,
 *   docs/chromite/swing-data-transfer.md "도메인과 uuid").
 * - 2026-12-29 Chromite: a type name with a schema is found also when the list of schemas doesn't have that schema. The type of a
 *   result's column is that of its table's column: by its name alone, a type of that name in another schema was taken, and
 *   changing an array or composite was refused (task 1187, docs/chromite/postgresql-unlisted-types.md).
 * - 2026-12-29 extractPermissionsFromACL: 권한을 준 역할도 받은 역할처럼 ACL 글의 따옴표를 벗김 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2026-12-30 Chromite: {@link #getAlwaysQuotedName}: a quote in the name is doubled (task 1334,
 *   docs/chromite/quoted-names.md)
 * - 2027-01-02 Chromite: {@link #getNumericScale}: the scale of numeric(10,-1) was read as 2047 (task 1422,
 *   docs/chromite/postgresql-negative-scale.md)
 * - 2027-01-02 Chromite: {@link #getObjectGrantPermissionActions} revokes what the owner and PUBLIC of a new object have and those of
 *   the original don't, also for an empty ACL, which {@link #UNREAD_PERMISSIONS} tells apart from one that can't be read
 *   (task 1460, docs/chromite/postgresql-ddl-permissions.md)
 */
public class PostgreUtils {

    private static final Log log = Log.getLog(PostgreUtils.class);

    private static final int UNKNOWN_LENGTH = -1;

    public static final int NUMERIC_MAX_SCALE = 1000;
    // The type modifier has the scale in 11 bits, with its sign
    private static final int NUMERIC_SCALE_VALUES = 0x0800;

    private static final Pattern ROLE_TYPE_PATTERN = Pattern.compile("^\\w+\\s+");

    /**
     * The permissions of an object whose ACL can't be read, to compare by identity. Any other empty list means that nobody has
     * any, not even the owner.
     */
    public static final List<PostgrePrivilege> UNREAD_PERMISSIONS = Collections.unmodifiableList(new ArrayList<>());

    /**
     * @param scale the scale as the type modifier and the JDBC driver have it: 2047 for the -1 of numeric(10,-1)
     */
    public static int getNumericScale(int scale) {
        return scale > NUMERIC_MAX_SCALE ? scale - NUMERIC_SCALE_VALUES : scale;
    }

    public static String getObjectComment(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericStructContainer container,
        @NotNull String schema,
        @NotNull String object
    ) {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, container, "Load PostgreSQL description")) {
            return JDBCUtils.queryString(
                    session,
                """
                    select description from pg_catalog.pg_description
                    join pg_catalog.pg_class on pg_description.objoid = pg_class.oid
                    join pg_catalog.pg_namespace on pg_class.relnamespace = pg_namespace.oid
                    where pg_class.relname = ? and pg_namespace.nspname=?""", object, schema);
        } catch (Exception e) {
            log.debug(e);
            return null;
        }
    }

    public static String getDefaultDataTypeName(@NotNull DBPDataKind dataKind) {
        return switch (dataKind) {
            case BOOLEAN -> "bool";
            case NUMERIC -> "int";
            case STRING -> "varchar";
            case DATETIME -> "timestamp";
            case BINARY -> "bytea";
            case CONTENT -> "bytea";
            case ROWID -> "oid";
            default -> "varchar";
        };
    }

    public static <T extends PostgreAttribute<?>> T getAttributeByNum(@NotNull Collection<T> attrs, int attNum) {
        for (T attr : attrs) {
            if (attr.getOrdinalPosition() == attNum) {
                return attr;
            }
        }
        return null;
    }

    @Nullable
    public static Object extractPGObjectValue(@Nullable Object pgObject, @NotNull DBPDataSource dataSource) {
        if (pgObject == null) {
            return null;
        }
        if (!isPgObject(dataSource, pgObject)) {
            return pgObject;
        }
        try {
            return pgObject.getClass().getMethod("getValue").invoke(pgObject);
        } catch (Exception e) {
            log.debug("Can't extract value from " + pgObject.getClass().getName(), e);
        }
        return null;
    }

    public static boolean supportsTypeCategory(@NotNull JDBCDataSource dataSource) {
        return dataSource.isServerVersionAtLeast(8, 4);
    }

    @Nullable
    public static <OWNER extends DBSObject, OBJECT extends PostgreObject> OBJECT getObjectById(
            @Nullable DBRProgressMonitor monitor,
            @NotNull AbstractObjectCache<OWNER, OBJECT> cache,
            @NotNull OWNER owner,
            long objectId)
            throws DBException {
        Collection<OBJECT> objects;
        if (monitor == null) {
            // The monitor is null. Let's find our object in the cached objects list.
            objects = cache.getCachedObjects();
        } else {
            objects = cache.getAllObjects(monitor, owner);
        }
        for (OBJECT object : objects) {
            if (object.getObjectId() == objectId) {
                return object;
            }
        }
        return null;
    }

    /**
     * The error of a definition read by the object's OID that the server no longer has: the object was dropped, or dropped and
     * created again under a new OID (another connection, a script), after the model read it. Refreshing the object reads it
     * again by name. The definition is not written in its place: a missing row read as an empty definition became the text
     * "null" in the DDL, and Modify made a script from it that only dropped the object.
     */
    @NotNull
    public static DBException makeDefinitionNotFoundError(@NotNull DBSObject object) {
        return new DBException(NLS.bind(PostgreSQLMessages.error_definition_not_found,
            DBUtils.getObjectFullName(object, DBPEvaluationContext.UI)));
    }

    public static long[] getIdVector(@Nullable Object pgObject, @NotNull DBPDataSource dataSource) {
        Object pgVector = extractPGObjectValue(pgObject, dataSource);
        if (pgVector == null) {
            return null;
        }
        switch (pgVector) {
            case String vector -> {
                if (vector.isEmpty()) {
                    return null;
                }
                final String[] strings = vector.split(PostgreConstants.DEFAULT_ARRAY_DELIMITER);
                final long[] ids = new long[strings.length];
                for (int i = 0; i < strings.length; i++) {
                    ids[i] = CommonUtils.toLong(strings[i]);
                }
                return ids;
            }
            case long[] longs -> {
                return longs;
            }
            case Long[] objVector -> {
                long[] result = new long[objVector.length];
                for (int i = 0; i < objVector.length; i++) {
                    result[i] = objVector[i];
                }
                return result;
            }
            case Number number -> {
                return new long[] {number.longValue()};
            }
            case java.sql.Array array1 -> {
                try {
                    Object array = ((java.sql.Array) pgVector).getArray();
                    if (array == null) {
                        return null;
                    }
                    int length = Array.getLength(array);
                    long[] result = new long[length];
                    for (int i = 0; i < length; i++) {
                        Object item = Array.get(array, i);
                        if (item instanceof Number) {
                            result[i] = ((Number) item).longValue();
                        } else if (item != null) {
                            throw new IllegalArgumentException("Bad array item type: " + item.getClass().getName());
                        }
                    }
                    return result;
                } catch (SQLException e) {
                    throw new IllegalArgumentException("Error reading array value: " + pgVector);
                }
            }
            default -> throw new IllegalArgumentException("Unsupported vector type: " + pgVector.getClass().getName());
        }
    }

    public static int[] getIntVector(@Nullable Object pgObject, @NotNull DBPDataSource dataSource) {
        Object pgVector = extractPGObjectValue(pgObject, dataSource);
        if (pgVector == null) {
            return null;
        }
        if (pgVector instanceof String vector) {
            if (vector.isEmpty()) {
                return null;
            }
            final String[] strings = vector.split(PostgreConstants.DEFAULT_ARRAY_DELIMITER);
            final int[] ids = new int[strings.length];
            for (int i = 0; i < strings.length; i++) {
                ids[i] = CommonUtils.toInt(strings[i]);
            }
            return ids;
        } else if (pgVector instanceof int[] intVector) {
            return intVector;
        } else if (pgVector instanceof Integer[] objVector) {
            int[] result = new int[objVector.length];
            for (int i = 0; i < objVector.length; i++) {
                result[i] = objVector[i];
            }
            return result;
        } else if (pgVector instanceof Number number) {
            return new int[]{number.intValue()};
        } else if (pgVector instanceof java.sql.Array pgArray) {
            try {
                Object array = pgArray.getArray();
                if (array == null) {
                    return null;
                }
                int length = Array.getLength(array);
                int[] result = new int[length];
                for (int i = 0; i < length; i++) {
                    Object item = Array.get(array, i);
                    if (item instanceof Number) {
                        result[i] = ((Number) item).intValue();
                    } else if (item != null) {
                        throw new IllegalArgumentException("Bad array item type: " + item.getClass().getName());
                    }
                }
                return result;
            } catch (SQLException e) {
                throw new IllegalArgumentException("Error reading array value: " + pgVector);
            }
        } else {
            throw new IllegalArgumentException("Unsupported vector type: " + pgVector.getClass().getName());
        }
    }

    public static int getAttributePrecision(long typeOid, int typeMod) {
        //typeOid = convertArrayToBaseOid(typeOid);
        return switch ((int) typeOid) {
            case PostgreOid.INT2 -> 5;
            case PostgreOid.OID, PostgreOid.INT4 -> 10;
            case PostgreOid.INT8 -> 19;
            case PostgreOid.FLOAT4 ->
                // For float4 and float8, we can normally only get 6 and 15
                // significant digits out, but extra_float_digits may raise
                // that number by up to two digits.
                8;
            case PostgreOid.FLOAT8 -> 17;
            case PostgreOid.NUMERIC -> {
                if (typeMod == -1)
                    yield 0;
                yield ((typeMod - 4) & 0xFFFF0000) >> 16;
            }
            case PostgreOid.CHAR, PostgreOid.BOOL -> 1;
            case PostgreOid.BPCHAR, PostgreOid.VARCHAR -> {
                if (typeMod == -1)
                    yield UNKNOWN_LENGTH;
                yield typeMod - 4;
            }

            // datetime types get the
            // "length in characters of the String representation"
            case PostgreOid.DATE, PostgreOid.TIME, PostgreOid.TIMETZ, PostgreOid.INTERVAL, PostgreOid.TIMESTAMP, PostgreOid.TIMESTAMPTZ ->
                getDisplaySize(typeOid, typeMod);
            case PostgreOid.BIT -> typeMod;
            case PostgreOid.VARBIT -> {
                if (typeMod == -1)
                    yield UNKNOWN_LENGTH;
                yield typeMod;
            }
            default -> UNKNOWN_LENGTH;
        };
    }

    public static int getDisplaySize(long oid, int typmod) {
        //oid = convertArrayToBaseOid(oid);
        switch ((int) oid) {
            case PostgreOid.INT2:
                return 6; // -32768 to +32767
            case PostgreOid.INT4:
                return 11; // -2147483648 to +2147483647
            case PostgreOid.OID:
                return 10; // 0 to 4294967295
            case PostgreOid.INT8:
                return 20; // -9223372036854775808 to +9223372036854775807
            case PostgreOid.FLOAT4:
                // varies based upon the extra_float_digits GUC.
                // These values are for the longest possible length.
                return 15; // sign + 9 digits + decimal point + e + sign + 2 digits
            case PostgreOid.FLOAT8:
                return 25; // sign + 18 digits + decimal point + e + sign + 3 digits
            case PostgreOid.CHAR:
                return 1;
            case PostgreOid.BOOL:
                return 1;
            case PostgreOid.DATE:
                return 13; // "4713-01-01 BC" to  "01/01/4713 BC" - "31/12/32767"
            case PostgreOid.TIME:
            case PostgreOid.TIMETZ:
            case PostgreOid.TIMESTAMP:
            case PostgreOid.TIMESTAMPTZ:
                // Calculate the number of decimal digits + the decimal point.
                int secondSize = switch (typmod) {
                    case -1 -> 6 + 1;
                    case 0 -> 0;
                    case 1 ->
                        // Bizarrely SELECT '0:0:0.1'::time(1); returns 2 digits.
                        2 + 1;
                    default -> typmod + 1;
                };

                // We assume the worst case scenario for all of these.
                // time = '00:00:00' = 8
                // date = '5874897-12-31' = 13 (although at large values second precision is lost)
                // date = '294276-11-20' = 12 --enable-integer-datetimes
                // zone = '+11:30' = 6;

                switch ((int) oid) {
                    case PostgreOid.TIME:
                        return 8 + secondSize;
                    case PostgreOid.TIMETZ:
                        return 8 + secondSize + 6;
                    case PostgreOid.TIMESTAMP:
                        return 13 + 1 + 8 + secondSize;
                    case PostgreOid.TIMESTAMPTZ:
                        return 13 + 1 + 8 + secondSize + 6;
                }
            case PostgreOid.INTERVAL:
                return 49; // SELECT LENGTH('-123456789 years 11 months 33 days 23 hours 10.123456 seconds'::interval);
            case PostgreOid.VARCHAR:
            case PostgreOid.BPCHAR:
                if (typmod == -1)
                    return UNKNOWN_LENGTH;
                return typmod - 4;
            case PostgreOid.NUMERIC:
                if (typmod == -1)
                    return 131089; // SELECT LENGTH(pow(10::numeric,131071)); 131071 = 2^17-1
                int precision = (typmod - 4 >> 16) & 0xffff;
                int scale = (typmod - 4) & 0xffff;
                // sign + digits + decimal point (only if we have nonzero scale)
                return 1 + precision + (scale != 0 ? 1 : 0);
            case PostgreOid.BIT:
                return typmod;
            case PostgreOid.VARBIT:
                if (typmod == -1)
                    return UNKNOWN_LENGTH;
                return typmod;
            case PostgreOid.TEXT:
            case PostgreOid.BYTEA:
                return UNKNOWN_LENGTH;
            default:
                return UNKNOWN_LENGTH;
        }
    }

    /**
     * @return the type that a domain is made of, through every domain in between; null for a type that is no domain
     */
    @Nullable
    public static PostgreDataType getDomainBaseType(@NotNull DBSTypedObject typedObject) {
        PostgreDataType domain = getDomainOverBaseType(typedObject);
        // Read already, with the domain (PostgreDataType.resolveValueTypeFromBaseType)
        return domain == null ? null : domain.getBaseType(new VoidProgressMonitor());
    }

    /**
     * @return the domain made of the base type itself, not of another domain; null for a type that is no domain
     */
    @Nullable
    public static PostgreDataType getDomainOverBaseType(@NotNull DBSTypedObject typedObject) {
        // A column of a result is bound to the column of its table
        DBSTypedObject valueType = typedObject instanceof DBSTypedObjectEx typedObjectEx ? typedObjectEx.getDataType() : typedObject;
        PostgreDataType dataType = valueType instanceof PostgreDataType type ? type : null;
        PostgreDataType domain = null;
        while (dataType != null && dataType.getTypeType() == PostgreTypeType.d) {
            domain = dataType;
            dataType = dataType.getBaseType(new VoidProgressMonitor());
        }
        return domain;
    }

    /**
     * @return the name of the type whose values an object has: of the base type for a domain
     */
    @Nullable
    public static String getValueTypeName(@NotNull DBSTypedObject typedObject) {
        PostgreDataType baseType = getDomainBaseType(typedObject);
        return baseType == null ? typedObject.getTypeName() : baseType.getTypeName();
    }

    public static PostgreDataType findDataType(
        @NotNull DBCSession session,
        @NotNull PostgreDataSource dataSource,
        @NotNull DBSTypedObject type
    ) throws DBCException {
        if (type instanceof PostgreDataType dt) {
            return dt;
        } else if (type instanceof DBSTypedObjectEx typedObject && typedObject.getDataType() instanceof PostgreDataType dt) {
            return dt;
        } else {
            DBRProgressMonitor monitor = session.getProgressMonitor();
            PostgreDatabase lookedUpDatabase = null;
            if (type instanceof JDBCColumnMetaData cmd) {
                try {
                    DBCEntityMetaData entityMetaData = cmd.getEntityMetaData();
                    if (entityMetaData != null) {
                        DBSEntity docEntity = DBUtils.getEntityFromMetaData(monitor, session.getExecutionContext(), entityMetaData);
                        if (docEntity != null) {
                            DBSEntityAttribute attribute = docEntity.getAttribute(monitor, cmd.getName());
                            if (attribute instanceof DBSTypedObjectEx tee) {
                                DBSDataType dataType = tee.getDataType();
                                if (dataType instanceof PostgreDataType dt) {
                                    return dt;
                                }
                            }
                        }
                    }
                    {
                        String databaseName = cmd.getCatalogName();
                        PostgreDatabase database = dataSource.getDatabase(databaseName);
                        if (database != null) {
                            lookedUpDatabase = database;
                            String typeName = type.getTypeName();
                            if (PostgreUtils.isCompositeTypeName(typeName)) {
                                // Type name in JDBCColumnMetaData can be fully qualified and quoted.
                                // Normalize it for the lookup in getDataType().
                                String[] identifiers = SQLUtils.splitFullIdentifier(
                                    typeName, ".", dataSource.getSQLDialect().getIdentifierQuoteStrings(), false);
                                if (!ArrayUtils.isEmpty(identifiers)) {
                                    typeName = identifiers[identifiers.length - 1];
                                    if (identifiers.length == 2) {
                                        // Most likely, in the identifiers array we have the name of the scheme and the name of the data type in this case
                                        // Try to find data type in the schema data type cache
                                        // Do not forget to turn on the PG connection setting "Read all data types" to have arrays, tables, etc. types in the data type cache
                                        String schemaName = identifiers[0];
                                        PostgreSchema schema = database.getTypeSchema(monitor, schemaName);
                                        if (schema != null) {
                                            PostgreDataType dataType = database.getDataType(monitor, schema, typeName);
                                            if (dataType != null) {
                                                return dataType;
                                            }
                                        }
                                    }
                                }
                            }
                            // JDBC can report a temporary row type that the metadata connection cannot resolve.
                            PostgreDataType dataType = database.getDataType(monitor, typeName, type.getTypeID() != Types.STRUCT);
                            if (dataType != null) {
                                return dataType;
                            }
                        }
                    }
                } catch (DBException e) {
                    throw new DBCException("Error extracting column " + type + " data type", e);
                }
            }

            String typeName = type.getTypeName();
            DBSInstance ownerInstance = session.getExecutionContext().getOwnerInstance();
            if (ownerInstance instanceof PostgreDatabase pdb && pdb != lookedUpDatabase) {
                PostgreDataType localDataType = pdb.getDataType(
                    monitor, typeName, !(type instanceof JDBCColumnMetaData) || type.getTypeID() != Types.STRUCT);
                if (localDataType != null) {
                    return localDataType;
                }
            }
            return dataSource.getLocalDataType(typeName);
        }
    }

    @Nullable
    public static PostgreDataType resolveTypeFullName(
        @NotNull DBRProgressMonitor monitor,
        @NotNull PostgreSchema schema,
        @NotNull String fullTypeName
    ) throws DBException {
        return resolveTypeFullName(monitor, schema.getDataSource(), schema.getDatabase(), schema, fullTypeName);
    }

    @Nullable
    public static PostgreDataType resolveTypeFullName(
        @NotNull DBRProgressMonitor monitor, @NotNull PostgreDatabase database, @NotNull String fullTypeName
    ) throws DBException {
        return resolveTypeFullName(monitor, database.getDataSource(), database, database.getMetaContext().getDefaultSchema(), fullTypeName);
    }

    @Nullable
    public static PostgreDataType resolveTypeFullName(
        @NotNull DBRProgressMonitor monitor, @NotNull PostgreDataSource dataSource, @NotNull String fullTypeName
    ) throws DBException {
        return resolveTypeFullName(
            monitor, dataSource, dataSource.getDefaultInstance(),
            dataSource.getDefaultInstance().getMetaContext().getDefaultSchema(), fullTypeName
        );
    }

    @Nullable
    private static PostgreDataType resolveTypeFullName(
        @NotNull DBRProgressMonitor monitor,
        @NotNull PostgreDataSource dataSource,
        @NotNull PostgreDatabase database,
        @NotNull PostgreSchema schema,
        @NotNull String fullTypeName
    ) throws DBException {
        String[] parts = splitTypeNameIdentifier(dataSource, fullTypeName);
        // A quoted name without a schema is the type of that name: "char" and "bit" are how a column of those catalog
        // types is shown and written (PostgreDataType#getTypeNameInSQL), and the name must lead back to the type
        final String identifier = parts.length == 1 ? parts[0] : DBUtils.getTypeModifiers(fullTypeName).getFirst();

        // Try to get cashed data type from specified schema
        PostgreDataType dataType = schema.getDataTypeCache().getObject(monitor, schema, identifier);
        if (dataType != null) {
            return dataType;
        }
        // Try to resolve local data type in specified database
        dataType = database.getLocalDataType(identifier);
        if (dataType != null) {
            return dataType;
        } else if (parts.length > 1) {
            // Search data type in schema from fullTypeName part
            PostgreSchema resolvedSchema = database.getTypeSchema(monitor, parts[0]);
            if (resolvedSchema != null) {
                String schemaTypeName;
                if (parts.length == 2) {
                    schemaTypeName = parts[1];
                } else {
                    schemaTypeName = DBUtils.getFullyQualifiedName(dataSource, Arrays.copyOfRange(parts, 1, parts.length));
                }

                dataType = resolvedSchema.getDataTypeCache().getObject(monitor, resolvedSchema, schemaTypeName);
                if (dataType != null) {
                    return dataType;
                }
            }
        }

        // Try to resolve local data type in specified data source
        dataType = dataSource.getLocalDataType(identifier);
        if (dataType != null) {
            return dataType;
        } else if (parts.length > 1) {
            // Search data type in database from fullTypeName part
            PostgreDatabase resolvedDatabase = dataSource.getDatabase(parts[0]);
            if (resolvedDatabase != null) {
                String dbTypeName;
                if (parts.length == 2) {
                    dbTypeName = parts[1];
                } else {
                    dbTypeName = DBUtils.getFullyQualifiedName(dataSource, Arrays.copyOfRange(parts, 1, parts.length));
                }
                // Try to resolve local data type in database from fullTypeName part
                dataType = resolvedDatabase.getLocalDataType(dbTypeName);
                if (dataType != null) {
                    return dataType;
                } else if (parts.length > 2) {
                    // Search data type in database and schema from fullTypeName part
                    PostgreSchema resolvedSchema = resolvedDatabase.getTypeSchema(monitor, parts[1]);
                    if (resolvedSchema != null) {
                        String dbSchemaTypeName;
                        if (parts.length == 3) {
                            dbSchemaTypeName = parts[2];
                        } else {
                            dbSchemaTypeName = DBUtils.getFullyQualifiedName(dataSource, Arrays.copyOfRange(parts, 2, parts.length));
                        }
                        dataType = resolvedSchema.getDataTypeCache().getObject(monitor, resolvedSchema, dbSchemaTypeName);
                        if (dataType != null) {
                            return dataType;
                        }
                    }
                }
            }
        }
        return null;
    }

    @NotNull
    private static String[] splitTypeNameIdentifier(
        @NotNull PostgreDataSource dataSource, @NotNull String fullTypeName
    ) throws DBException {
        final Pair<String, String[]> typeNameInfo = DBUtils.getTypeModifiers(fullTypeName);
        final String identifier = typeNameInfo.getFirst();

        String[] parts;
        if (PostgreUtils.isCompositeTypeName(identifier)) {
            parts = SQLUtils.splitFullIdentifier(identifier, ".", dataSource.getSQLDialect().getIdentifierQuoteStrings(), false);
        } else {
            parts = new String[]{identifier};
        }

        return parts;
    }
    
    private static boolean isCompositeTypeName(@NotNull String typeName) {
        return typeName.startsWith("\"") || typeName.contains(".");
    }

    public static void setArrayParameter(
        @NotNull JDBCPreparedStatement dbStat,
        int index,
        @NotNull List<? extends PostgreObject> objectList
    ) throws SQLException {
        for (int i = 0; i < objectList.size(); i++) {
            dbStat.setLong(index + i, objectList.get(i).getObjectId());
        }
    }

    public static String getViewDDL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull PostgreViewBase view,
        @NotNull String definition,
        @NotNull Map<String, Object> options
    ) throws DBException {
        String clearSQLDefinition = SQLUtils.stripComments(view.getDataSource().getSQLDialect(), definition);
        // In some cases view definition already has view header (e.g. Redshift + with no schema binding)
        if (clearSQLDefinition.toLowerCase(Locale.ENGLISH).startsWith("create ")) {
            return definition;
        }
        StringBuilder sql = new StringBuilder(view instanceof PostgreView ? "CREATE OR REPLACE " : "CREATE ");
        sql.append(view.getTableTypeName()).append(" ").append(DBUtils.getEntityScriptName(view, options));

        final DBERegistry editorsRegistry = DBWorkbench.getPlatform().getEditorsRegistry();
        final PostgreViewManager entityEditor = editorsRegistry.getObjectManager(view.getClass(), PostgreViewManager.class);
        if (entityEditor != null) {
            entityEditor.appendViewDeclarationPrefix(monitor, sql, view);
        }
        definition = definition.trim();
        while (definition.endsWith(";")) {
            definition = definition.substring(0, definition.length() - 1);
        }
        sql.append("\nAS ").append(definition);
        if (entityEditor != null) {
            entityEditor.appendViewDeclarationPostfix(monitor, sql, view);
        }
        view.appendTableModifiers(monitor, sql);
        sql.append(";");
        return sql.toString();
    }

    @NotNull
    public static PostgreServerType getServerType(@NotNull DBPDriver driver) {
        String serverTypeName = CommonUtils.toString(driver.getDriverParameter(PostgreConstants.PROP_SERVER_TYPE));
        if (CommonUtils.isEmpty(serverTypeName)) {
            serverTypeName = PostgreServerPostgreSQL.TYPE_ID;
        }
        PostgreServerType serverType = PostgreServerTypeRegistry.getInstance().getServerType(serverTypeName);
        if (serverType == null) {
            throw new IllegalStateException("PostgreSQL server type '" + serverTypeName + "' not found");
        }
        return serverType;
    }

    @NotNull
    public static Set<PostgreRoleReference> extractGranteesFromACL(@NotNull PostgreDatabase database, @NotNull String[] acl) {
        final Set<PostgreRoleReference> grantees = new HashSet<>();
        for (String aclValue : acl) {
            if (CommonUtils.isEmpty(aclValue)) {
                continue;
            }
            int divPos = aclValue.indexOf('=');
            if (divPos == -1) {
                log.warn("Bad ACL item: " + aclValue);
                continue;
            }
            PostgreRoleReference grantee = extractGranteeName(database, aclValue, divPos);
            grantees.add(grantee);
        }
        return grantees;
    }

    // FIXME consider user/group/role name like "test test", "test=test", "test,test", "test\"test" and user name like "group" or "role"
    @NotNull
    public static List<PostgrePrivilege> extractPermissionsFromACL(
        @NotNull PostgrePrivilegeOwner owner,
        @NotNull String[] acl,
        boolean isDefault
    ) {
        List<PostgrePrivilege> permissions = new ArrayList<>();
        for (String aclValue : acl) {
            if (CommonUtils.isEmpty(aclValue)) {
                continue;
            }
            int divPos = aclValue.indexOf('=');
            if (divPos == -1) {
                log.warn("Bad ACL item: " + aclValue);
                continue;
            }
            PostgreRoleReference grantee = extractGranteeName(owner.getDatabase(), aclValue, divPos);
            String permString = aclValue.substring(divPos + 1);
            int divPos2 = permString.indexOf('/');
            if (divPos2 == -1) {
                log.warn("Bad permissions string: " + permString);
                continue;
            }
            String privString = permString.substring(0, divPos2);
            // The ACL text quotes a name such as my-role
            String grantorName = DBUtils.getUnQuotedIdentifier(owner.getDatabase().getDataSource(), permString.substring(divPos2 + 1));
            PostgreRoleReference grantor = new PostgreRoleReference(owner.getDatabase(), grantorName, null);
            List<PostgrePrivilegeGrant> privileges = new ArrayList<>();
            for (int k = 0; k < privString.length(); k++) {
                char pCode = privString.charAt(k);
                boolean withGrantOption = false;
                if (k < privString.length() - 1 && privString.charAt(k + 1) == '*') {
                    withGrantOption = true;
                    k++;
                }
                privileges.add(new PostgrePrivilegeGrant(
                    grantor,
                    grantee,
                    owner.getDatabase().getName(),
                    owner.getSchema().getName(),
                    owner.getName(),
                    PostgrePrivilegeType.getByCode(pCode),
                    withGrantOption,
                    false
                ));
            }
            if (isDefault) {
                permissions.add(new PostgreDefaultPrivilege(owner, grantee, grantor, privileges));
            } else {
                permissions.add(new PostgreObjectPrivilege(owner, grantee, privileges));
            }
        }
        return permissions;
    }

    @NotNull
    private static PostgreRoleReference extractGranteeName(@NotNull PostgreDatabase database, @NotNull String aclValue, int divPos) {
        String grantee = aclValue.substring(0, divPos).trim();
        String granteeType = null;
        if (grantee.isEmpty()) {
            grantee = "public";
        } else {
            Matcher m = ROLE_TYPE_PATTERN.matcher(grantee);
            if (m.find()) {
                int prefixEnd = m.end();
                if (prefixEnd < grantee.length()) {
                    granteeType = grantee.substring(0, prefixEnd).trim();
                    grantee = grantee.substring(prefixEnd).trim();
                }
            }
            grantee = DBUtils.getUnQuotedIdentifier(database.getDataSource(), grantee);
        }
        return new PostgreRoleReference(database, grantee, granteeType);
    }

    @NotNull
    public static List<PostgrePrivilege> extractPermissionsFromACL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull PostgrePrivilegeOwner owner,
        @Nullable Object acl,
        boolean isDefault
    ) throws DBException {
        if (!(acl instanceof java.sql.Array)) {
            if (acl == null) {
                // Special case. NULL ACL means the object has default privileges:
                // all privileges are granted to the object owner plus the default PUBLIC
                // privileges for the specific object type (e.g. EXECUTE for procedures).
                PostgreRole objectOwner = owner.getOwner(monitor);
                PostgreRoleReference granteeReference = objectOwner == null ? null : objectOwner.getRoleReference();

                List<PostgrePrivilegeGrant> privileges = new ArrayList<>();
                privileges.add(
                        new PostgrePrivilegeGrant(
                                granteeReference,
                                granteeReference,
                                owner.getDatabase().getName(),
                                owner.getSchema().getName(),
                                owner.getName(),
                                PostgrePrivilegeType.ALL,
                                false,
                                false));
                List<PostgrePrivilege> permissions = new ArrayList<>();
                permissions.add(new PostgreObjectPrivilege(owner, granteeReference, privileges));
                if (owner instanceof PostgreProcedure) {
                    // Procedures and functions are granted EXECUTE to PUBLIC by default (#11061)
                    PostgreRoleReference publicReference = new PostgreRoleReference(
                        owner.getDatabase(),
                        PostgreConstants.PUBLIC_ROLE_NAME,
                        null
                    );
                    privileges = new ArrayList<>();
                    privileges.add(new PostgrePrivilegeGrant(
                            granteeReference,
                            publicReference,
                            owner.getDatabase().getName(),
                            owner.getSchema().getName(),
                            owner.getName(),
                            PostgrePrivilegeType.EXECUTE,
                            false,
                            false));
                    permissions.add(new PostgreObjectPrivilege(owner, publicReference, privileges));
                }
                return permissions;
            }
            log.warn("Can't read the permissions of " + owner.getName() + " from " + acl.getClass().getName());
            return UNREAD_PERMISSIONS;
        }
        Object itemArray;
        try {
            itemArray = ((java.sql.Array) acl).getArray();
        } catch (SQLException e) {
            log.error(e);
            return UNREAD_PERMISSIONS;
        }
        int aclValuesCount = Array.getLength(itemArray);
        String[] aclValues = new String[aclValuesCount];
        for (int i = 0; i < aclValuesCount; i++) {
            Object aclItem = Array.get(itemArray, i);
            String aclValue = CommonUtils.toString(extractPGObjectValue(aclItem, owner.getDataSource()));
            // Quoted role names are stored with escaped quotes. We don't need quotes here (#13477)
            aclValue = aclValue.replace("\\\"", "\"");
            aclValues[i] = aclValue;
        }
        return extractPermissionsFromACL(owner, aclValues, isDefault);
    }

    /**
     * A name on the server in double quotes, also when it needs none: for the clauses that always had them, so that their text
     * stays the same. Other clauses quote with {@link DBUtils#getQuotedIdentifier}.
     */
    @NotNull
    public static String getAlwaysQuotedName(@NotNull String name) {
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }

    /**
     * The option list of an OPTIONS clause from a catalog's options column (fdwoptions, srvoptions, umoptions, ftoptions,
     * attfdwoptions). The catalog holds each option as the plain text {@code name=value}, so both parts are quoted here as
     * SQL. A name cannot hold {@code =}: the first one ends it, the others belong to the value.
     */
    @NotNull
    public static String getOptionsString(@NotNull DBPDataSource dataSource, @NotNull String[] options) {
        StringBuilder opt = new StringBuilder();
        opt.append("(");
        if (!ArrayUtils.isEmpty(options)) {
            for (int i = 0; i < options.length; i++) {
                String option = options[i];
                if (i > 0) opt.append(", ");
                int divPos = option.indexOf('=');
                if (divPos < 0) {
                    opt.append(DBUtils.getQuotedIdentifier(dataSource, option));
                } else {
                    opt.append(DBUtils.getQuotedIdentifier(dataSource, option.substring(0, divPos)))
                        .append(" ")
                        .append(SQLUtils.quoteString(dataSource, option.substring(divPos + 1)));
                }
            }
        }
        opt.append(")");
        return opt.toString();
    }

    @NotNull
    public static String getObjectTypeName(@NotNull PostgrePrivilegeOwner object) {
        return switch (object) {
            case PostgreSequence ignored -> "SEQUENCE";
            // GRANT/REVOKE accept only FUNCTION or PROCEDURE, aggregates and window functions use FUNCTION
            case PostgreProcedure postgreProcedure -> postgreProcedure.getKind() == PostgreProcedureKind.p ? "PROCEDURE" : "FUNCTION";
            case PostgreSchema ignored2 -> "SCHEMA";
            case PostgreDatabase ignored3 -> "DATABASE";
            default -> "TABLE";
        };
    }

    @NotNull
    public static String getObjectUniqueName(PostgrePrivilegeOwner object, Map<String, Object> options) {
        if (object instanceof PostgreProcedure) {
            return ((PostgreProcedure) object).getFullQualifiedSignature();
        } else {
            return DBUtils.getEntityScriptName(object, options);
        }
    }

    public static void getObjectGrantPermissionActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull PostgrePrivilegeOwner object,
        @NotNull List<DBEPersistAction> actions,
        @NotNull Map<String, Object> options
    ) throws DBException {
        if (object.isPersisted() && CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_PERMISSIONS)) {
            DBCExecutionContext executionContext = DBUtils.getDefaultContext(object, true);
            if (object.getDataSource().getContainer().getPreferenceStore().getBoolean(ModelPreferences.META_EXTRA_DDL_INFO)) {
                actions.add(new SQLDatabasePersistActionComment(object.getDataSource(), "Permissions"));
            }

            // Owner
            PostgreRole owner = object.getOwner(monitor);
            if (owner != null) {
                String alterScript = object.generateChangeOwnerQuery(DBUtils.getQuotedIdentifier(owner), options);
                if (!CommonUtils.isEmpty(alterScript)) {
                    actions.add(new SQLDatabasePersistAction("Owner change", alterScript));
                }
            }

            // Permissions
            Collection<PostgrePrivilege> permissions = object.getPrivileges(monitor, true);
            if (permissions == UNREAD_PERMISSIONS) {
                actions.add(new SQLDatabasePersistActionComment(object.getDataSource(), "Permissions: the access list could not be read"));
                return;
            }
            if (permissions == null) {
                return;
            }
            // A new object has permissions of its own, so re-running the DDL must revoke those that the ACL no longer has, as pg_dump does
            if (object instanceof PostgreProcedure && getGrantedTypes(object, permissions, PostgreConstants.PUBLIC_ROLE_NAME).isEmpty()) {
                // EXECUTE of a function or procedure
                addRevokeAll(monitor, object, PostgreConstants.PUBLIC_ROLE_NAME, actions, executionContext, options);
            }
            // CockroachDB lists grants only, and the owner has everything without one
            if (owner != null && !(object instanceof PostgreRole) && !(object.getDataSource().getServerType() instanceof PostgreServerCockroachDB)) {
                Set<PostgrePrivilegeType> granted = getGrantedTypes(object, permissions, owner.getName());
                if (!granted.contains(PostgrePrivilegeType.ALL)
                    && !granted.containsAll(getAllPrivilegeTypes(object.getDataSource(), object.getClass()))
                ) {
                    addRevokeAll(monitor, object, owner.getName(), actions, executionContext, options);
                }
            }
            for (PostgrePrivilege permission : permissions) {
                DBSObject target = permission.getOwner() instanceof PostgreTableColumn column ? column : object;
                Collections.addAll(actions,
                    new PostgreCommandGrantPrivilege(permission.getOwner(), true, target, permission, permission.getPrivileges())
                        .getPersistActions(monitor, executionContext, options));
            }
        }
    }

    private static void addRevokeAll(
        @NotNull DBRProgressMonitor monitor,
        @NotNull PostgrePrivilegeOwner object,
        @NotNull String roleName,
        @NotNull List<DBEPersistAction> actions,
        @NotNull DBCExecutionContext executionContext,
        @NotNull Map<String, Object> options
    ) {
        PostgreObjectPrivilege privilege = new PostgreObjectPrivilege(
            object,
            new PostgreRoleReference(object.getDatabase(), roleName, null),
            Collections.emptyList()
        );
        Collections.addAll(actions,
            new PostgreCommandGrantPrivilege(object, false, object, privilege, new PostgrePrivilegeType[]{PostgrePrivilegeType.ALL})
                .getPersistActions(monitor, executionContext, options));
    }

    /**
     * What a role has of the object itself, without the permissions of its columns and the default ones of a schema.
     */
    @NotNull
    private static Set<PostgrePrivilegeType> getGrantedTypes(
        @NotNull PostgrePrivilegeOwner object,
        @NotNull Collection<PostgrePrivilege> permissions,
        @NotNull String roleName
    ) {
        Set<PostgrePrivilegeType> types = EnumSet.noneOf(PostgrePrivilegeType.class);
        for (PostgrePrivilege permission : permissions) {
            if (permission instanceof PostgreObjectPrivilege objectPrivilege
                && !(permission instanceof PostgreDefaultPrivilege)
                && permission.getOwner() == object
                && objectPrivilege.getGrantee() != null
                && roleName.equals(objectPrivilege.getGrantee().getRoleName())
            ) {
                types.addAll(Arrays.asList(permission.getPrivileges()));
            }
        }
        return types;
    }

    /**
     * The types that ALL means for an object. For the server a view is a table here, also where the type is of no use for it.
     */
    @NotNull
    public static Set<PostgrePrivilegeType> getAllPrivilegeTypes(@NotNull PostgreDataSource dataSource, @NotNull Class<?> objectClass) {
        Class<?> typesOf = PostgreTableBase.class.isAssignableFrom(objectClass) && !PostgreSequence.class.isAssignableFrom(objectClass) ?
            PostgreTable.class : objectClass;
        Set<PostgrePrivilegeType> types = EnumSet.noneOf(PostgrePrivilegeType.class);
        for (PostgrePrivilegeType type : dataSource.getSupportedPrivilegeTypes()) {
            if (type.isValid() && type.supportsType(typesOf)) {
                types.add(type);
            }
        }
        return types;
    }

    public static boolean isGISDataType(@NotNull String typeName) {
        return PostgreConstants.TYPE_GEOMETRY.equals(typeName) ||
                PostgreConstants.TYPE_GEOGRAPHY.equals(typeName);
    }

    @NotNull
    public static String getRealSchemaName(@NotNull PostgreExecutionContext executionContext, @NotNull String name) {
        String activeUser = executionContext.getActiveUser();
        return activeUser == null ? name : name.replace(PostgreConstants.USER_VARIABLE, activeUser);
    }

    /**
     * Usually, we can check the info about system columns (whether existing or not, depending on the server version) in the documentation.
     * But sometimes, this approach is not working.
     * In this case, we can directly check the existing system column on the database.
     * If the column doesn't exist, then there will be an exception
     *
     * @param tableName name of the system table
     * @param columnName name of the system column. Use "*" param, if you need to check access to the full table/view.
     * @return query for the system column checking
     */
    @NotNull
    public static String getQueryForSystemColumnChecking(@NotNull String tableName, @NotNull String columnName) {
        return "SELECT " + columnName + " FROM pg_catalog." + tableName + " WHERE 1<>1 LIMIT 1";
    }

    /**
     * Returns state of the meta object existence from the system catalogs.
     *
     * @param session to execute a query
     * @param tableName name of the required table
     * @param columnName name of the required column or symbol *
     * @return state of the meta object existence in the system data
     */
    public static boolean isMetaObjectExists(@NotNull JDBCSession session, @NotNull String tableName, @NotNull String columnName) {
        try {
            JDBCUtils.queryString(session, getQueryForSystemColumnChecking(tableName, columnName));
            return true;
        } catch (SQLException e) {
            log.debug("Error reading system information from the " + tableName + " table: " + e.getMessage());
        }
        return false;
    }

    /**
     * Retrieves delimiter used for separating array elements of the given type.
     *
     * @param type type to get array delimiter for
     * @return a type-specific array delimiter, or {@code ","} if the given type is not a postgres data type.
     */
    @NotNull
    public static String getArrayDelimiter(@NotNull DBSTypedObject type) {
        if (type instanceof PostgreDataType) {
            return ((PostgreDataType) type).getArrayDelimiter();
        } else {
            return ",";
        }
    }

    /**
     * Attempts to retrieve an array using {@link ResultSet#getArray(String)}, and if it can't
     * be done due to an exception, falls back to manually parsing the string representation
     * of an array retrieved using {@link ResultSet#getString(String)}.
     *
     * @param dbResult   a result set to retrieve data from
     * @param columnName a name of a column to retrieve data from
     * @param converter  a function that takes string representation of an element and returns {@code T}
     * @param generator  a function that takes a length and creates array of {@code T}
     * @return array elements
     * @see PostgreValueParser#parsePrimitiveArray(String, Function, IntFunction)
     */
    @SuppressWarnings("unchecked")
    @Nullable
    public static <T> T[] safeGetArray(
        @NotNull ResultSet dbResult,
        @NotNull String columnName,
        @NotNull Function<String, T> converter,
        @NotNull IntFunction<T[]> generator
    ) {
        Exception exception = null;

        try {
            final java.sql.Array value = dbResult.getArray(columnName);
            return value != null ? (T[]) value.getArray() : null;
        } catch (SQLFeatureNotSupportedException | UnsupportedOperationException | IncompatibleClassChangeError ignored) {
            // Some drivers (ODBC) might not have an implementation for that API, just ignore and try with a string
        } catch (Exception e) {
            exception = e;
        }

        try {
            final String value = dbResult.getString(columnName);
            return value != null ? PostgreValueParser.parsePrimitiveArray(value, converter, generator) : null;
        } catch (Exception e) {
            if (exception == null) {
                exception = e;
            }
        }

        log.debug("Can't get column '" + columnName + "': " + exception.getMessage());
        return null;
    }

    /**
     * Attempts to retrieve an array of strings from the result set under the given {@code columnName}.
     *
     * @see #safeGetArray(ResultSet, String, Function, IntFunction)
     */
    @Nullable
    public static String[] safeGetStringArray(@NotNull ResultSet dbResult, @NotNull String columnName) {
        return safeGetArray(dbResult, columnName, Function.identity(), String[]::new);
    }

    /**
     * Attempts to retrieve an array of shorts from the result set under the given {@code columnName}.
     *
     * @see #safeGetArray(ResultSet, String, Function, IntFunction)
     */
    @Nullable
    public static Number[] safeGetNumberArray(@NotNull ResultSet dbResult, @NotNull String columnName) {
        return safeGetArray(dbResult, columnName, PostgreUtils::parseNumber, Number[]::new);
    }

    /**
     * Attempts to retrieve an array of booleans from the result set under the given {@code columnName}.
     *
     * @see #safeGetArray(ResultSet, String, Function, IntFunction)
     */
    @Nullable
    public static Boolean[] safeGetBooleanArray(@NotNull ResultSet dbResult, @NotNull String columnName) {
        return safeGetArray(dbResult, columnName, Boolean::valueOf, Boolean[]::new);
    }

    /**
     * Splits a list of SQL expressions as the server writes it ({@code pg_get_expr(pg_proc.proargdefaults, 0)}: the
     * argument defaults of a function, separated by {@code ", "}) into its expressions, each trimmed. A comma separates only
     * outside string literals ({@code '...'} with {@code ''}, {@code E'...'} with backslash escapes), quoted identifiers
     * ({@code "..."} with {@code ""}), dollar quotes and parentheses or brackets, so {@code 'a,b'::text},
     * {@code COALESCE(1, 2)}, {@code ARRAY[1, 2]}, {@code '...'::"a,b"} and a literal with a line break stay one expression.
     *
     * @throws DBCException if a literal, quoted identifier or bracket is not closed
     */
    @NotNull
    public static String[] splitExpressionList(@NotNull String text) throws DBCException {
        if (text.isBlank()) {
            return new String[0];
        }
        final List<String> expressions = new ArrayList<>();
        int start = 0;
        int depth = 0;
        for (int i = 0; i < text.length(); i++) {
            final char ch = text.charAt(i);
            switch (ch) {
                case '\'' -> i = skipQuoted(text, i, isEscapeStringPrefix(text, i));
                case '"' -> i = skipQuoted(text, i, false);
                case '$' -> i = skipDollarQuote(text, i);
                case '(', '[' -> depth++;
                case ')', ']' -> {
                    if (--depth < 0) {
                        throw new DBCException("Unbalanced '" + ch + "' in expression list");
                    }
                }
                case ',' -> {
                    if (depth == 0) {
                        expressions.add(text.substring(start, i).trim());
                        start = i + 1;
                    }
                }
                default -> {
                }
            }
        }
        if (depth != 0) {
            throw new DBCException("Unclosed bracket in expression list");
        }
        expressions.add(text.substring(start).trim());
        return expressions.toArray(new String[0]);
    }

    /**
     * {@code E'...'}: the quote follows an {@code E} that does not end an identifier or keyword.
     */
    private static boolean isEscapeStringPrefix(@NotNull String text, int quote) {
        return quote > 0 && Character.toUpperCase(text.charAt(quote - 1)) == 'E'
            && (quote == 1 || !isIdentifierPart(text.charAt(quote - 2)));
    }

    /**
     * Returns the index of the quote that closes the literal or identifier opened at {@code open}; a doubled quote is one
     * quote inside it, and in an escape string a backslash takes the next character.
     */
    private static int skipQuoted(@NotNull String text, int open, boolean backslashEscapes) throws DBCException {
        final char quote = text.charAt(open);
        for (int i = open + 1; i < text.length(); i++) {
            final char ch = text.charAt(i);
            if (backslashEscapes && ch == '\\') {
                i++;
            } else if (ch == quote) {
                if (i + 1 < text.length() && text.charAt(i + 1) == quote) {
                    i++;
                } else {
                    return i;
                }
            }
        }
        throw new DBCException("Unclosed " + quote + " in expression list");
    }

    /**
     * Returns the index of the last character of the dollar-quoted string ({@code $$...$$}, {@code $tag$...$tag$}) opened at
     * {@code dollar}, or {@code dollar} itself when the {@code $} opens none (a parameter {@code $1}, or part of an identifier).
     */
    private static int skipDollarQuote(@NotNull String text, int dollar) throws DBCException {
        if (dollar > 0 && isIdentifierPart(text.charAt(dollar - 1))) {
            return dollar;
        }
        int tagEnd = dollar + 1;
        while (tagEnd < text.length() && text.charAt(tagEnd) != '$') {
            final char ch = text.charAt(tagEnd);
            if (!(Character.isLetter(ch) || ch == '_' || (tagEnd > dollar + 1 && Character.isDigit(ch)))) {
                return dollar;
            }
            tagEnd++;
        }
        if (tagEnd == text.length()) {
            return dollar;
        }
        final String tag = text.substring(dollar, tagEnd + 1);
        final int close = text.indexOf(tag, tagEnd + 1);
        if (close < 0) {
            throw new DBCException("Unclosed " + tag + " in expression list");
        }
        return close + tag.length() - 1;
    }

    private static boolean isIdentifierPart(char ch) {
        return Character.isLetterOrDigit(ch) || ch == '_' || ch == '$';
    }

    @NotNull
    private static Number parseNumber(@NotNull String str) {
        try {
            return Long.parseLong(str);
        } catch (NumberFormatException e) {
            return Double.parseDouble(str);
        }
    }

    /*
       TODO consider using {@link com.seizia.chromite.model.DBUtils#getConnectivityParameters(DBPConnectionConfiguration, DBPDriver)}.
     */
    @Nullable
    public static String getDatabaseNameFromConfiguration(@NotNull DBPConnectionConfiguration configuration) {
        String activeDatabaseName = null;
        if (configuration.getConfigurationType() == DBPDriverConfigurationType.MANUAL) {
            activeDatabaseName = configuration.getBootstrap().getDefaultCatalogName();
            if (CommonUtils.isEmpty(activeDatabaseName)) {
                activeDatabaseName = configuration.getDatabaseName();
            }
        } else {
            String url = configuration.getUrl();
            Pattern pattern = Pattern.compile("^.*?://[^/]+/([^?#]+)(?:[?#].*)?$");
            Matcher matcher = pattern.matcher(url);
            if (matcher.find()) {
                activeDatabaseName = matcher.group(1).replace("%2F", "/");
            }
        }
        return activeDatabaseName;
    }


    @NotNull
    public static String updateDatabaseNameInURL(@NotNull String url, @NotNull String dbName) {
        int divPos = url.lastIndexOf('/');
        if (divPos > 0) {
            int lastPos = getLastNonDatabaseCharPos(divPos, url);
            return url.substring(0, divPos + 1) + dbName + url.substring(lastPos);
        } else {
            return url + "/" + dbName;
        }
    }

    private static int getLastNonDatabaseCharPos(int divPos, @NotNull String url) {
        int lastPos = -1;
        for (int i = divPos + 1; i < url.length(); i++) {
            char c = url.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '_' && c != '$' && c != '.' && c != '-') {
                lastPos = i;
                break;
            }
        }
        if (lastPos < 0) {
            lastPos = url.length();
        }
        return lastPos;
    }

    public static boolean isPgObject(@NotNull DBPDataSource dataSource, @Nullable Object object) {
        if (object != null && dataSource instanceof PostgreDataSource postgreDataSource) {
            return postgreDataSource.getServerType().isPGObject(object);
        }
        return false;
    }
}
