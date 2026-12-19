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
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
* Dependency
*
* 설계: the target object of a routine is found by the dependency's OID ({@link PostgreSchema#getProcedure(DBRProgressMonitor, long)}):
* the name the query gives ({@code proname}) has no argument types, so it does not tell overloads apart. For the same reason a
* routine entry is named as the navigator names the routine ({@link PostgreProcedure#getOverloadedName}, with its argument
* types) and shows the routine's own icon (function or procedure) and kind as its Type; the entry is found when the list is
* read.
*
* 변경 이력:
* - 2026-12-20 Chromite: a routine's target object is found by its OID; the target of a routine was never found (the
*   routine branch tested the rule type "R" and looked the rule's name up among the routines), and a lookup by name could
*   not tell overloads apart (defect 523, docs/chromite/postgresql-schema-ddl.md).
* - 2026-12-20 Chromite: a routine entry is named with its argument types and has the routine's icon, a rule entry the generic
*   dependency icon; the icons of rules (function) and routines (generic) were swapped, and overloads showed the same bare
*   name (defect 524, docs/chromite/postgresql-schema-ddl.md).
* - 2026-12-20 Chromite: a routine entry's Type is the routine's kind (Function, Procedure, Aggregate, Window); every routine
*   was "Procedure" (defect 525, docs/chromite/postgresql-schema-ddl.md).
*/
public class PostgreDependency implements PostgreObject, DBPOverloadedObject, DBPImageProvider {

    private static final Log log = Log.getLog(PostgreDependency.class);

    // The type of a routine entry whose routine was not found (dropped since the list was read): its kind is unknown
    private static final String ROUTINE_TYPE = "Routine";

    private final PostgreDatabase database;
    private final long objectId;
    private String depType;
    private String name;
    private String description;
    private String objectType;
    private String tableName;
    private String schemaName;
    private PostgreObject targetObject;

    public PostgreDependency(PostgreDatabase database, long objectId, String depType, String name, String description, String objectType, String tableName, String schemaName) {
        this.database = database;
        this.objectId = objectId;
        this.depType = depType;
        this.name = name;
        this.description = description;
        this.objectType = objectType;
        this.tableName = tableName;
        this.schemaName = schemaName;
    }

    @Override
    @Property(viewable = false)
    public long getObjectId() {
        return objectId;
    }

    @Override
    public boolean isPersisted() {
        return true;
    }

    @NotNull
    @Override
    public PostgreDataSource getDataSource() {
        return database.getDataSource();
    }

    @NotNull
    @Override
    public PostgreDatabase getDatabase() {
        return database;
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 1)
    public String getName() {
        return name;
    }

    @NotNull
    @Override
    public String getOverloadedName() {
        return name + " (" + depType + ")";
    }

    @Property(viewable = true, order = 2)
    public String getObjectType() {
        if (CommonUtils.isEmpty(objectType)) {
            return objectType;
        }
        // Disambiguate a routine ('p') from a partitioned table relkind ('p' + sub-object number). The query gives no kind of
        // routine: the routine found when the list was read tells it (function, procedure, aggregate or window function)
        if (isRoutine()) {
            return targetObject instanceof PostgreProcedure routine ? routine.getKind().getName() : ROUTINE_TYPE;
        }
        char code = objectType.charAt(0);
        return switch (code) {
            case 'r' -> "Table";
            case 'i' -> "Index";
            case 'I' -> "Partitioned Index";
            case 'S' -> "Sequence";
            case 't' -> "TOAST Table";
            case 'v' -> "View";
            case 'm' -> "Materialized View";
            case 'c' -> "Composite Type";
            case 'f' -> "Foreign Table";
            case 'p' -> "Partitioned Table";
            case 'T' -> "Trigger";
            case 'y' -> "Type";
            case 'n' -> "Schema";
            case 'l' -> "Language";
            case 'R' -> "Rule";
            case 'A' -> "Attribute";
            case 'C' -> getConstraintType(objectType);
            default -> objectType;
        };
    }

    private static String getConstraintType(String objectType) {
        return switch (objectType) {
            case "Cp" -> "Primary Key";
            case "Cf" -> "Foreign Key";
            case "Cu" -> "Unique Constraint";
            case "Cc" -> "Check Constraint";
            case "Cx" -> "Exclusion Constraint";
            default -> "Constraint";
        };
    }

    @Property(viewable = true, order = 3)
    public String getTableName() {
        return tableName;
    }

    @Property(viewable = true, order = 4)
    public String getSchemaName() {
        return schemaName;
    }

    @Property(viewable = true, order = 5)
    public PostgreObject getTargetObject(DBRProgressMonitor monitor) throws DBException {
        if (targetObject == null) {
            targetObject = findTargetObject(monitor);
        }
        return targetObject;
    }

    /**
     * A routine ({@code pg_proc}): "p" alone; a partitioned table is "p" with the column number.
     */
    private boolean isRoutine() {
        return "p".equals(objectType);
    }

    private PostgreObject findTargetObject(DBRProgressMonitor monitor) throws DBException {
        if (CommonUtils.isEmpty(schemaName)) {
            return null;
        }
        PostgreSchema schema = database.getSchema(monitor, schemaName);
        if (schema == null) {
            return null;
        }
        PostgreTableBase tableBase = null;
        if (!CommonUtils.isEmpty(tableName)) {
            tableBase = schema.getTableCache().getObject(monitor, schema, tableName);
        }
        if (objectType.startsWith("i")) {
            if (tableBase instanceof PostgreTable) {
                return DBUtils.findObject(((PostgreTable)tableBase).getIndexes(monitor), name);
            }
            return null;
        } else if (isRoutine()) {
            // By OID: the name of an overload is ambiguous
            return schema.getProcedure(monitor, objectId);
        } else if (objectType.startsWith("C")) {
            if (objectType.endsWith("f")) {
                if (tableBase instanceof PostgreTable) {
                    return DBUtils.findObject(((PostgreTable)tableBase).getForeignKeys(monitor), name);
                }
            } else {
                if (tableBase != null) {
                    Collection<PostgreTableConstraint> constraints = tableBase.getConstraints(monitor);
                    return constraints == null ? null : DBUtils.findObject(constraints, name);
                }
            }
            return null;
        } else if (objectType.startsWith("r")) {
            return tableBase;
        } else if (objectType.startsWith("A")) {
            if (tableBase != null) {
                return tableBase.getAttribute(monitor, name);
            }
            return null;
        } else if (objectType.startsWith("T")) {
            if (tableBase instanceof PostgreTable) {
                return ((PostgreTable)tableBase).getTrigger(monitor, name);
            }
            return null;
        } else if (objectType.startsWith("S")) {
            if (tableBase != null) {
                return tableBase.getSchema().getSequence(monitor, name);
            } else {
                return schema.getSequence(monitor, name);
            }
        }
        return null;
    }

    @Override
    public String getDescription() {
        return description;
    }

    @Override
    public DBPImage getObjectImage() {
        if (objectType.startsWith("i")) {
            return DBIcon.TREE_INDEX;
        } else if (isRoutine()) {
            // The routine's own icon, as the navigator shows it (function or procedure)
            return targetObject instanceof PostgreProcedure routine ? routine.getObjectImage() : DBIcon.TREE_FUNCTION;
        } else if (objectType.startsWith("C")) {
            if (objectType.endsWith("f")) {
                return DBIcon.TREE_FOREIGN_KEY;
            } else if (objectType.endsWith("p")) {
                return DBIcon.TREE_UNIQUE_KEY;
            } else {
                return DBIcon.TREE_CONSTRAINT;
            }
        } else if (objectType.startsWith("r")) {
            return DBIcon.TREE_TABLE;
        } else if (objectType.startsWith("A")) {
            return DBIcon.TREE_COLUMN;
        } else if (objectType.startsWith("T")) {
            return DBIcon.TREE_TRIGGER;
        } else if (objectType.startsWith("S")) {
            return DBIcon.TREE_SEQUENCE;
        }
        return DBIcon.TREE_REFERENCE;
    }

    @Override
    public DBSObject getParentObject() {
        return database;
    }

    /**
     * Reads list of dependent objects.
     * SQL query originally copy-pasted from pgAdmin sources with some modifications.
     */
    public static List<PostgreDependency> readDependencies(DBRProgressMonitor monitor, PostgreObject object, boolean dependents) throws DBCException {
        List<PostgreDependency> dependencies = new ArrayList<>();

        try (JDBCSession session = DBUtils.openMetaSession(monitor, object, "Load object dependencies")) {
            String queryObjId = dependents ? "objid" : "refobjid";
            String condObjId = dependents ? "refobjid" : "objid";
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT DISTINCT dep.deptype, dep.classid, dep." + queryObjId + ", cl.relkind, attr.attname,pg_get_expr(ad.adbin, ad.adrelid) adefval,\n" +
                    "    CASE WHEN cl.relkind IS NOT NULL THEN cl.relkind::text || COALESCE(dep.objsubid::text, '')::text\n" +
                    "        WHEN tg.oid IS NOT NULL THEN 'T'::text\n" +
                    "        WHEN ty.oid IS NOT NULL THEN 'y'::text\n" +
                    "        WHEN ns.oid IS NOT NULL THEN 'n'::text\n" +
                    "        WHEN pr.oid IS NOT NULL THEN 'p'::text\n" +
                    "        WHEN la.oid IS NOT NULL THEN 'l'::text\n" +
                    "        WHEN rw.oid IS NOT NULL THEN 'R'::text\n" +
                    "        WHEN co.oid IS NOT NULL THEN 'C'::text || contype::text\n" +
                    "        WHEN ad.oid IS NOT NULL THEN 'A'::text\n" +
                    "        ELSE ''\n" +
                    "    END AS type,\n" +
                    "    COALESCE(coc.relname, clrw.relname, tgr.relname) AS ownertable,\n" +
                    "    CASE WHEN cl.relname IS NOT NULL AND att.attname IS NOT NULL THEN cl.relname || '.' || att.attname\n" +
                    "    ELSE COALESCE(cl.relname, co.conname, pr.proname, tg.tgname, ty.typname, la.lanname, rw.rulename, ns.nspname)\n" +
                    "    END AS refname,\n" +
                    "    COALESCE(nsc.nspname, nso.nspname, nsp.nspname, nst.nspname, nsrw.nspname, tgrn.nspname) AS nspname\n" +
                    "FROM pg_depend dep\n" +
                    "LEFT JOIN pg_class cl ON dep." + queryObjId + "=cl.oid\n" +
                    "LEFT JOIN pg_attribute att ON dep." + queryObjId + "=att.attrelid AND dep.objsubid=att.attnum\n" +
                    "LEFT JOIN pg_namespace nsc ON cl.relnamespace=nsc.oid\n" +
                    "LEFT JOIN pg_proc pr ON dep." + queryObjId + "=pr.oid\n" +
                    "LEFT JOIN pg_namespace nsp ON pr.pronamespace=nsp.oid\n" +
                    "LEFT JOIN pg_trigger tg ON dep." + queryObjId + "=tg.oid\n" +
                    "LEFT JOIN pg_class tgr ON tg.tgrelid=tgr.oid\n" +
                    "LEFT JOIN pg_namespace tgrn ON tgr.relnamespace=tgrn.oid\n" +
                    "LEFT JOIN pg_type ty ON dep." + queryObjId + "=ty.oid\n" +
                    "LEFT JOIN pg_namespace nst ON ty.typnamespace=nst.oid\n" +
                    "LEFT JOIN pg_constraint co ON dep." + queryObjId + "=co.oid\n" +
                    "LEFT JOIN pg_class coc ON co.conrelid=coc.oid\n" +
                    "LEFT JOIN pg_namespace nso ON co.connamespace=nso.oid\n" +
                    "LEFT JOIN pg_rewrite rw ON dep." + queryObjId + "=rw.oid\n" +
                    "LEFT JOIN pg_class clrw ON clrw.oid=rw.ev_class\n" +
                    "LEFT JOIN pg_namespace nsrw ON clrw.relnamespace=nsrw.oid\n" +
                    "LEFT JOIN pg_language la ON dep." + queryObjId + "=la.oid\n" +
                    "LEFT JOIN pg_namespace ns ON dep." + queryObjId + "=ns.oid\n" +
                    "LEFT JOIN pg_attrdef ad ON ad.oid=dep." + queryObjId + "\n" +
                    "LEFT JOIN pg_attribute attr ON attr.attrelid=ad.adrelid and attr.attnum=ad.adnum\n" +
                    "WHERE dep." + condObjId + "=?\n" +
                    "ORDER BY type"))
            {
                dbStat.setLong(1, object.getObjectId());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        String tableName = JDBCUtils.safeGetString(dbResult, "ownertable");
                        String schemaName = JDBCUtils.safeGetString(dbResult, "nspname");
                        String objName = JDBCUtils.safeGetString(dbResult, "refname");
                        if (CommonUtils.isEmpty(objName)) {
                            objName = JDBCUtils.safeGetString(dbResult, "attname");
                        }
                        String objDesc = JDBCUtils.safeGetString(dbResult, "adefval");
                        PostgreDependency dependency = new PostgreDependency(
                            object.getDatabase(),
                            JDBCUtils.safeGetLong(dbResult, queryObjId),
                            JDBCUtils.safeGetString(dbResult, "deptype"),
                            objName,
                            objDesc,
                            JDBCUtils.safeGetString(dbResult, "type"),
                            tableName,
                            schemaName);
                        dependencies.add(dependency);
                    }
                }
            }
        } catch (Exception e) {
            throw new DBCException("Error reading dependencies", e);
        }
        // A routine is named as the navigator names it, with its argument types: the query gives the name alone, which
        // overloads share
        for (PostgreDependency dependency : dependencies) {
            if (dependency.isRoutine()) {
                try {
                    if (dependency.getTargetObject(monitor) instanceof PostgreProcedure routine) {
                        dependency.name = routine.getOverloadedName();
                    }
                } catch (DBException e) {
                    log.debug("Can't find routine " + dependency.name + " (" + dependency.objectId + ")", e);
                }
            }
        }

        return dependencies;
    }

}