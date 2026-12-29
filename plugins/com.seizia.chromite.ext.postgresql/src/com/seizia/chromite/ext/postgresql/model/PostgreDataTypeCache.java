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
package com.seizia.chromite.ext.postgresql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.LongKeyMap;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.sql.SQLException;
import java.util.*;

/**
 * PostgreDataTypeCache
 *
 * 설계: the schema's data types by name, and by OID ({@code dataTypeMap}) for the lookups of columns and arguments. A type read
 * again ({@link #refreshObject}) is found by its name, and the OID map follows its OID.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: {@link #refreshObject} reads a type again by schema and name; a refresh of a type node did not read
 *   its row, so a type another connection created again kept the old OID (defect 509, docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-20 Chromite: the lookup by name reads the relation kind as the other reads do: a type tells a table's row type from a
 *   standalone composite type by it (defect 521, docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-28 Chromite: a domain read again has the type ID and kind of its base type, as when the list is read (task 1063,
 *   docs/chromite/swing-data-transfer.md "PostgreSQL 값의 글").
 * - 2026-12-29 Chromite: a type is found by its OID also when the list of schemas doesn't have its schema (task 1187,
 *   docs/chromite/postgresql-unlisted-types.md).
 */
public class PostgreDataTypeCache extends JDBCObjectCache<PostgreSchema, PostgreDataType>
{
    private static final Log log = Log.getLog(PostgreDataTypeCache.class);

    private final LongKeyMap<PostgreDataType> dataTypeMap = new LongKeyMap<>();

    PostgreDataTypeCache() {
        setListOrderComparator(DBUtils.nameComparator());
        setCaseSensitive(false);
    }

    @NotNull
    @Override
    protected String getCacheName() {
        return "Data type cache";
    }

    @Override
    protected synchronized void loadObjects(DBRProgressMonitor monitor, PostgreSchema schema) throws DBException {
        super.loadObjects(monitor, schema);
        mapAliases(schema);

    }

    void loadDefaultTypes(PostgreSchema schema) {

        List<PostgreDataType> types = new ArrayList<>();
        for (Field oidField : PostgreOid.class.getDeclaredFields()) {
            if (!Modifier.isPublic(oidField.getModifiers()) || !Modifier.isStatic(oidField.getModifiers())) {
                continue;
            }
            try {
                Object typeId = oidField.get(null);
                String fieldName = oidField.getName().toLowerCase(Locale.ENGLISH);
                if (fieldName.endsWith("_array")) {
                    fieldName = fieldName.substring(0, fieldName.length() - 6) + "_";
                    //PostgreDataType type = new PostgreDataType(schema, CommonUtils.toInt(typeId), fieldName);
                    //types.add(type);
                    // Ignore array types
                    continue;
                } else {
                    PostgreDataType type = new PostgreDataType(schema, CommonUtils.toInt(typeId), fieldName);
                    types.add(type);
                }
            } catch (Exception e) {
                log.error(e);
            }
        }
        setCache(types);
        // Cache aliases
        mapAliases(schema);
    }

    void mapAliases(PostgreSchema schema) {
        // Cache aliases
        if (schema.isCatalogSchema()) {
            PostgreServerExtension serverType = schema.getDataSource().getServerType();
            mapDataTypeAliases(serverType.getDataTypeAliases(), false);
            if (serverType.supportSerialTypes()) {
                mapDataTypeAliases(PostgreConstants.SERIAL_TYPES, true);
            }
        }
    }

    private void mapDataTypeAliases(Map<String, String> aliases, boolean isSerialType) {
        // Add serial data types
        for (Map.Entry<String,String> aliasMapping : aliases.entrySet()) {
            String value = aliasMapping.getValue();
            PostgreDataType realType = getCachedObject(value);
            if (realType != null) {
                PostgreDataType serialType = new PostgreDataType(realType, aliasMapping.getKey());
                int typeId = -1;
                if (isSerialType) {
                    switch (value) {
                        case PostgreConstants.TYPE_INT4:
                            typeId = PostgreOid.SERIAL;
                            break;
                        case PostgreConstants.TYPE_INT2:
                            typeId = PostgreOid.SMALLSERIAL;
                            break;
                        case PostgreConstants.TYPE_INT8:
                            typeId = PostgreOid.BIGSERIAL;
                            break;
                    }
                    serialType.setTypeId(typeId);
                    serialType.setExtraDataType(true);
                }
                cacheObject(serialType);
            }
        }
    }


    @Override
    public void clearCache() {
        super.clearCache();
        synchronized (dataTypeMap) {
            dataTypeMap.clear();
        }
    }

    @Override
    public void removeObject(@NotNull PostgreDataType object, boolean resetFullCache) {
        super.removeObject(object, resetFullCache);
        synchronized (dataTypeMap) {
            dataTypeMap.remove(object.getObjectId());
        }
    }

    @Override
    public void cacheObject(@NotNull PostgreDataType object) {
        if (getCachedObject(object.getName()) != null) {

        } else {
            super.cacheObject(object);
            if (!object.isAlias() || object.isExtraDataType()) {
                synchronized (dataTypeMap) {
                    dataTypeMap.put(object.getObjectId(), object);
                }
            }
        }
    }

    @Override
    public void setCache(@NotNull List<PostgreDataType> postgreDataTypes) {
        super.setCache(postgreDataTypes);
        synchronized (dataTypeMap) {
            for (PostgreDataType dt : postgreDataTypes) {
                if (!dt.isAlias()) {
                    dataTypeMap.put(dt.getObjectId(), dt);
                }
            }
        }
    }

    static String getBaseTypeNameClause(@NotNull PostgreDataSource dataSource) {
        if (dataSource.isServerVersionAtLeast(7, 3)) {
            return "format_type(nullif(t.typbasetype, 0), t.typtypmod) as base_type_name";
        } else {
            return "NULL as base_type_name";
        }
    }

    @NotNull
    @Override
    protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull PostgreSchema owner) throws SQLException {
        // Initially cache only base types (everything but composite and some arrays)
        PostgreDataSource dataSource = owner.getDataSource();
        boolean readAllTypes = dataSource.supportReadingAllDataTypes();
        boolean supportsSysTypColumn = owner.getDatabase().supportsSysTypCategoryColumn(session);
        StringBuilder sql = new StringBuilder(256);
        sql.append("SELECT t.oid,t.*,c.relkind,").append(getBaseTypeNameClause(dataSource)).append(", d.description" +
            "\nFROM pg_catalog.pg_type t");
        if (!readAllTypes && supportsSysTypColumn) {
            sql.append("\nLEFT OUTER JOIN pg_catalog.pg_type et ON et.oid=t.typelem ");
        }
        sql.append("\nLEFT OUTER JOIN pg_catalog.pg_class c ON c.oid=t.typrelid" +
            "\nLEFT OUTER JOIN pg_catalog.pg_description d ON t.oid=d.objoid" +
            "\nWHERE t.typname IS NOT NULL");
        if (!readAllTypes) {
            sql.append("\nAND (c.relkind IS NULL OR c.relkind = 'c')");
            if (supportsSysTypColumn) {
                sql.append(" AND (et.typcategory IS NULL OR et.typcategory <> 'C')");
            }
        }
        sql.append("\nAND t.typnamespace=? ");
        final JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString());
        dbStat.setLong(1, owner.getObjectId());
        return dbStat;
    }

    @Override
    protected PostgreDataType fetchObject(@NotNull JDBCSession session, @NotNull PostgreSchema owner, @NotNull JDBCResultSet dbResult) throws SQLException, DBException
    {
        return PostgreDataType.readDataType(session, owner, dbResult, true);
    }

    @Override
    protected void invalidateObjects(DBRProgressMonitor monitor, PostgreSchema schema, Iterator<PostgreDataType> objectIter) {
        // Resolve value type IDs (#3731)
        while (objectIter.hasNext()) {
            PostgreDataType dt = objectIter.next();
            dt.resolveValueTypeFromBaseType(monitor);
        }
    }

    public PostgreDataType getDataType(long oid) {
        synchronized (dataTypeMap) {
            return dataTypeMap.get(oid);
        }
    }

    /**
     * Reads a data type of the schema again by its name (refresh of its node) into the cached object, or removes it and gives
     * null when the schema no longer has it. The OID map follows the row's OID: it changes when another connection drops the
     * type and creates it again.
     */
    @Nullable
    PostgreDataType refreshObject(@NotNull DBRProgressMonitor monitor, @NotNull PostgreSchema schema, @NotNull PostgreDataType type)
        throws DBException {
        PostgreDataType newType;
        try (JDBCSession session = DBUtils.openMetaSession(monitor, schema, "Reload data type '" + type.getName() + "'");
             JDBCPreparedStatement dbStat = session.prepareStatement(
                 "SELECT t.oid,t.*,c.relkind," + getBaseTypeNameClause(schema.getDataSource()) + ", d.description" +
                     "\nFROM pg_catalog.pg_type t" +
                     "\nLEFT OUTER JOIN pg_catalog.pg_class c ON c.oid=t.typrelid" +
                     "\nLEFT OUTER JOIN pg_catalog.pg_description d ON t.oid=d.objoid" +
                     "\nWHERE t.typnamespace=? AND t.typname=?")) {
            dbStat.setLong(1, schema.getObjectId());
            dbStat.setString(2, type.getName());
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                newType = dbResult.next() ? fetchObject(session, schema, dbResult) : null;
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, schema.getDataSource());
        }
        if (newType == null) {
            removeObject(type, false);
            return null;
        }
        long oldId = type.getObjectId();
        deepCopyCachedObject(newType, type);
        type.resolveValueTypeFromBaseType(monitor);
        if (type.getObjectId() != oldId) {
            synchronized (dataTypeMap) {
                dataTypeMap.remove(oldId);
                dataTypeMap.put(type.getObjectId(), type);
            }
        }
        return type;
    }

    @NotNull
    static PostgreDataType resolveDataType(@NotNull DBRProgressMonitor monitor, @NotNull PostgreDatabase database, long oid) throws SQLException, DBException {
        // Initially cache only base types (everything but composite and arrays)
        try (JDBCSession session = database.openTypeSession(monitor, "Resolve data type by OID")) {
            try (final JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT t.oid,t.*,c.relkind," + getBaseTypeNameClause(database.getDataSource()) + " FROM pg_catalog.pg_type t" +
                    "\nLEFT OUTER JOIN pg_class c ON c.oid=t.typrelid" +
                    "\nLEFT OUTER JOIN pg_catalog.pg_description d ON t.oid=d.objoid" +
                    "\nWHERE t.oid=? ")) {
                dbStat.setLong(1, oid);
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        long schemaOid = JDBCUtils.safeGetLong(dbResult, "typnamespace");
                        PostgreSchema schema = database.getTypeSchema(monitor, schemaOid);
                        if (schema == null) {
                            throw new DBException("Schema " + schemaOid + " not found for data type " + oid);
                        }
                        // The schema can have been read with its types only now
                        PostgreDataType knownType = schema.getDataTypeCache().getDataType(oid);
                        if (knownType != null) {
                            return knownType;
                        }
                        PostgreDataType dataType = PostgreDataType.readDataType(session, schema, dbResult, false);
                        if (dataType != null) {
                            return dataType;
                        }
                    }
                    throw new DBException("Data type " + oid + " not found in database " + database.getName());
                }
            }
        }
    }

    /**
     * @param typeSchema the schema of the type, or null for any of the listed ones: only a name with its schema means a type of
     *     a schema that the list doesn't have
     */
    @NotNull
    static PostgreDataType resolveDataType(
        @NotNull DBRProgressMonitor monitor,
        @NotNull PostgreDatabase database,
        @Nullable PostgreSchema typeSchema,
        @NotNull String name
    ) throws SQLException, DBException {
        // Initially cache only base types (everything but composite and arrays)
        try (JDBCSession session = database.openTypeSession(monitor, "Resolve data type by name")) {
            try (final JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT t.oid,t.*,c.relkind," + getBaseTypeNameClause(database.getDataSource()) + " FROM pg_catalog.pg_type t" +
                    "\nLEFT OUTER JOIN pg_class c ON c.oid=t.typrelid" +
                    "\nLEFT OUTER JOIN pg_catalog.pg_description d ON t.oid=d.objoid" +
                    "\nWHERE t.typname=? " + (typeSchema == null ? "" : "AND t.typnamespace=?"))) {
                dbStat.setString(1, name);
                if (typeSchema != null) {
                    dbStat.setLong(2, typeSchema.getObjectId());
                }
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        long schemaOid = JDBCUtils.safeGetLong(dbResult, "typnamespace");
                        PostgreSchema schema = typeSchema != null ? typeSchema : database.getSchema(monitor, schemaOid);
                        if (schema == null) {
                            throw new DBException("Schema " + schemaOid + " not found for data type " + name);
                        }
                        PostgreDataType dataType = PostgreDataType.readDataType(session, schema, dbResult, false);
                        if (dataType != null) {
                            return dataType;
                        }
                    }
                    throw new DBException("Data type " + name + " not found in database " + database.getName());
                }
            }
            //dbStat;
        }
    }

}
