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
package com.seizia.chromite.ext.postgresql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPHiddenObject;
import com.seizia.chromite.model.DBPNamedObject2;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCTableIndex;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSDescriptionStatement;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;
import org.jkiss.utils.ByteNumberFormat;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * PostgreIndex
 *
 * 설계: the definition read from the server ({@code pg_get_indexdef}) is kept for the next reads, but it names the index, its
 * table and the table's schema: it is read again when the DDL generator asks for a refresh
 * ({@link DBPScriptObject#OPTION_REFRESH}, as views do), so the DDL tab and the table's DDL write the server's current names.
 * It is read by the index's OID: when the server no longer has it (dropped, or created again under a new OID by another
 * connection) the read fails with {@link PostgreUtils#makeDefinitionNotFoundError} until the index is refreshed. The table's
 * DDL then writes the index the model declares ({@code PostgreIndexManager.addObjectCreateActions}).
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: the definition is read again on a refresh; it was kept from the first read, so after a rename of the
 *   index or its table the DDL tab and the table's DDL showed the old names (defect 473,
 *   docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-19 Chromite: the index of an exclusion constraint counts as a key's index ({@link #isPrimaryKeyIndex}) as those of
 *   primary keys and unique constraints do; the table's DDL wrote it again as CREATE INDEX after the constraint, which fails
 *   with "relation already exists" (defect 479, docs/chromite/postgresql-table-ddl-constraints.md).
 * - 2026-12-19 Chromite: a definition the OID no longer finds ({@code pg_get_indexdef} gives NULL) is an error; the index's DDL
 *   tab was empty and the materialized view's DDL wrote "null" for it (defect 503, docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-27 Chromite: tells a key that can match several rows ({@link #canMatchSeveralRows}; task 828,
 *   docs/chromite/swing-grid-editing.md).
 * - 2027-01-02 Chromite: gives the statement that describes an index made again ({@link #getDescriptionStatement}) to Schema
 *   Compare (task 1484, docs/chromite/schema-compare.md "다시 만드는 개체의 설명").
 */
public class PostgreIndex extends JDBCTableIndex<PostgreSchema, PostgreTableBase>
        implements PostgreObject, PostgreScriptObject, DBPHiddenObject, DBPNamedObject2, DBSDescriptionStatement {
    private long indexId;
    private boolean isUnique;
    private boolean isPrimary; // Primary index - implicit
    private boolean isExclusion;
    private boolean isImmediate;
    private boolean isClustered;
    private boolean isValid;
    private boolean isCheckXMin;
    private boolean isReady;
    private String description;
    private List<PostgreIndexColumn> columns = new ArrayList<>();
    private long amId;
    private long tablespaceId;
    private String predicateExpression;
    private long indexRelSize;
    private long indexNumScans;

    private transient boolean isPrimaryKeyIndex;
    private transient String indexDDL;

    public PostgreIndex(DBRProgressMonitor monitor, PostgreTableBase parent, String indexName, ResultSet dbResult) throws DBException {
        super(
            parent.getContainer().getSchema(),
            parent,
            indexName,
            DBSIndexType.UNKNOWN,
            true);
        this.indexId = JDBCUtils.safeGetLong(dbResult, "indexrelid");
        this.isUnique = JDBCUtils.safeGetBoolean(dbResult, "indisunique");
        this.isPrimary = JDBCUtils.safeGetBoolean(dbResult, "indisprimary");
        this.isExclusion = JDBCUtils.safeGetBoolean(dbResult, "indisexclusion");
        this.isImmediate = JDBCUtils.safeGetBoolean(dbResult, "indimmediate");
        this.isClustered = JDBCUtils.safeGetBoolean(dbResult, "indisclustered");
        this.isValid = JDBCUtils.safeGetBoolean(dbResult, "indisvalid");
        this.isCheckXMin = JDBCUtils.safeGetBoolean(dbResult, "indcheckxmin");
        this.isReady = JDBCUtils.safeGetBoolean(dbResult, "indisready");

        this.description = JDBCUtils.safeGetString(dbResult, "description");
        this.amId = JDBCUtils.safeGetLong(dbResult, "relam");
        this.tablespaceId = JDBCUtils.safeGetLong(dbResult, "reltablespace");

        if (getDataSource().isServerVersionAtLeast(7, 4)) {
            this.predicateExpression = JDBCUtils.safeGetString(dbResult, "pred_expr");
        }
        if (getDataSource().getServerType().supportsRelationSizeCalc()) {
            this.indexRelSize = JDBCUtils.safeGetLong(dbResult, "index_rel_size");
            this.indexNumScans = JDBCUtils.safeGetLong(dbResult, "index_num_scans");
        }

        // The index of a primary key, unique or exclusion constraint is made by its constraint (same name): the table DDL,
        // a copy of the table and a drop of the index go through the constraint
        if (this.isUnique || this.isExclusion) {
            PostgreTableConstraintBase ownerConstraint = parent.getConstraint(monitor, getName());
            if (ownerConstraint != null
                && (ownerConstraint.getConstraintType().isUnique() || ownerConstraint.getConstraintType() == PostgreConstants.CONSTRAINT_EXCLUSIVE)) {
                this.isPrimaryKeyIndex = true;
            }
        }
    }

    public PostgreIndex(PostgreTableBase parent, String name, DBSIndexType indexType, boolean unique) {
        super(parent.getContainer().getSchema(), parent, name, indexType, false);
        this.isUnique = unique;
    }

    public PostgreIndex(DBRProgressMonitor monitor, PostgreTable owner, PostgreIndex srcIndex) throws DBException {
        super(owner.getSchema(), owner, srcIndex, false);
        this.isUnique = srcIndex.isUnique;
        this.isPrimary = srcIndex.isPrimary;
        this.isExclusion = srcIndex.isExclusion;
        this.isImmediate = srcIndex.isImmediate;
        this.isClustered = srcIndex.isClustered;
        this.isValid = srcIndex.isValid;
        this.isCheckXMin = srcIndex.isCheckXMin;
        this.isReady = srcIndex.isReady;
        this.description = srcIndex.description;

        // Make index name unique
        int postfix = 1;
        PostgreSchema.IndexCache cache = owner.getSchema().getIndexCache();
        while (cache != null && cache.getObject(monitor, owner.getSchema(), getName()) != null) {
            setName(srcIndex.getName() + "_" + postfix);
            postfix++;
        }

        for (PostgreIndexColumn sourceColumn : CommonUtils.safeCollection(srcIndex.getAttributeReferences(monitor))) {
            this.columns.add(new PostgreIndexColumn(monitor, this, sourceColumn));
        }
    }

    @NotNull
    @Override
    public PostgreDataSource getDataSource() {
        return getTable().getDataSource();
    }

    @NotNull
    @Override
    public PostgreDatabase getDatabase() {
        return getTable().getDatabase();
    }

    @Override
    public long getObjectId() {
        return indexId;
    }

    @Override
    @Property(viewable = true, order = 5)
    public boolean isUnique() {
        return isUnique;
    }

    public void setUnique(boolean unique) {
        isUnique = unique;
    }

    @Override
    @Property(viewable = false, order = 20)
    public boolean isPrimary() {
        return isPrimary;
    }

    @Property(viewable = false, order = 21)
    public boolean isExclusion() {
        return isExclusion;
    }

    @Property(viewable = false, order = 22)
    public boolean isImmediate() {
        return isImmediate;
    }

    @Property(viewable = false, order = 23)
    public boolean isClustered() {
        return isClustered;
    }

    @Property(viewable = false, order = 24)
    public boolean isValid() {
        return isValid;
    }

    /**
     * The index of a deferrable key is checked at the end of the statement or transaction. A key made with ALTER TABLE ONLY on
     * a partitioned table is not valid until each partition has its own: rows with the same key can be in two partitions.
     */
    @Override
    public boolean canMatchSeveralRows(@NotNull DBRProgressMonitor monitor) {
        return !isValid || !isImmediate;
    }

    @Property(viewable = false, order = 25)
    public boolean isCheckXMin() {
        return isCheckXMin;
    }

    @Property(viewable = false, order = 26)
    public boolean isReady() {
        return isReady;
    }

    public DBSIndexType getIndexType() {
        return super.getIndexType();
    }

    @Property(viewable = true, order = 27)
    public String getPredicateExpression() {
        return predicateExpression;
    }

    @Property(viewable = true, order = 28, formatter = ByteNumberFormat.class)
    public long getIndexRelSize() {
        return indexRelSize;
    }

    @Property(viewable = false, order = 29)
    public long getIndexNumScans() {
        return indexNumScans;
    }

    @Nullable
    @Override
    @Property(viewable = true, length = PropertyLength.MULTILINE, order = 100)
    public String getDescription() {
        return description;
    }

    @NotNull
    @Override
    public String getDescriptionStatement(@NotNull String name, @NotNull String description) {
        return "COMMENT ON INDEX " + DBUtils.getQuotedIdentifier(getTable().getContainer()) + "." +
            getDataSource().getSQLDialect().getQuotedObjectName(name) + " IS " + SQLUtils.quoteString(this, description);
    }

    @Nullable
    @Property(viewable = true, order = 30)
    public PostgreAccessMethod getAccessMethod(DBRProgressMonitor monitor) throws DBException {
        if (amId <= 0) {
            return null;
        }
        return PostgreUtils.getObjectById(monitor, getTable().getDatabase().accessMethodCache, getTable().getDatabase(), amId);
    }

    @Nullable
    @Property(viewable = true, order = 31)
    public PostgreTablespace getTablespace(DBRProgressMonitor monitor) throws DBException {
        if (tablespaceId <= 0) {
            return getDatabase().getDefaultTablespace(monitor);
        }
        return getDatabase().getTablespace(monitor, tablespaceId);
    }

    @Nullable
    @Override
    public List<PostgreIndexColumn> getAttributeReferences(@Nullable DBRProgressMonitor monitor) {
        return columns;
    }

    public PostgreIndexColumn getColumn(String columnName) {
        return DBUtils.findObject(columns, columnName);
    }

    void setColumns(List<PostgreIndexColumn> columns) {
        this.columns = columns;
    }

    public void addColumn(PostgreIndexColumn column) {
        if (columns == null) {
            columns = new ArrayList<>();
        }
        columns.add(column);
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        return DBUtils.getFullQualifiedName(getDataSource(),
            getTable().getContainer(),
            this);
    }

    public boolean isPrimaryKeyIndex() {
        return isPrimaryKeyIndex;
    }

    @NotNull
    @Override
    @Property(hidden = true, editable = true, updatable = true, order = -1)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        // A refresh (the DDL generator asks for one) reads the server's current definition: a rename of the index or its
        // table since the last read changed the names in it
        if (isPersisted() && (indexDDL == null || CommonUtils.getOption(options, DBPScriptObject.OPTION_REFRESH))) {
            try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read index definition")) {
                indexDDL = JDBCUtils.queryString(session, "SELECT pg_catalog.pg_get_indexdef(?)", indexId);
            } catch (SQLException e) {
                throw new DBDatabaseException(e, getDataSource());
            }
            // NULL: the index was dropped, or dropped and created again under a new OID, since it was read
            if (indexDDL == null) {
                throw PostgreUtils.makeDefinitionNotFoundError(this);
            }
        }
        return indexDDL;
    }

    @Override
    public void setObjectDefinitionText(String sourceText) {

    }

    @Override
    public boolean isHidden() {
        // We show all indexes (#8126)
        return false;
        //return isPrimaryKeyIndex;
    }

    @Override
    public String toString() {
        return getName() + "(" + columns + ")";
    }

}
