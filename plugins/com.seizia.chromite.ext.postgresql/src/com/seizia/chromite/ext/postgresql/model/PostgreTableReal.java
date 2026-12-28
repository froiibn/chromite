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
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPObjectStatistics;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.AbstractExecutionSource;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectLookupCache;
import com.seizia.chromite.model.impl.struct.RelationalObjectType;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSDataContainer;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectType;
import org.jkiss.utils.ByteNumberFormat;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * PostgreTable base
 *
 * 설계: tables and views have triggers and rules (tables also policies), which name other objects and which nothing else in
 * their DDL needs. They answer the attached object options ({@link DBPScriptObject#OPTION_DDL_SKIP_ATTACHED_OBJECTS}), so the
 * DDL of several tables and views writes them after all of them.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: supports the attached object options (defect 529, docs/chromite/table-list-ddl.md).
 * - 2026-12-28 Chromite: tells that an INSTEAD rule replaces changes of rows ({@link #isRowChangeReplaced}; task 1032,
 *   docs/chromite/swing-grid-editing.md "여러 행을 바꾼 저장").
 */
public abstract class PostgreTableReal extends PostgreTableBase implements DBPObjectStatistics
{
    private static final Log log = Log.getLog(PostgreTableReal.class);

    protected long rowCountEstimate;
    protected transient volatile Long rowCount;
    protected transient volatile Long diskSpace;
    protected transient volatile long tableRelSize;
    private final TriggerCache triggerCache = getDataSource().getServerType().supportsTriggers() ? new TriggerCache() : null;
    private final RuleCache ruleCache = getDataSource().getServerType().supportsRules() ? new RuleCache() : null;

    public boolean isRefreshSchemaStatisticsOnTableRefresh () {
        return true;
    }

    protected PostgreTableReal(PostgreTableContainer container)
    {
        super(container);
    }

    protected PostgreTableReal(
        PostgreTableContainer container,
        ResultSet dbResult)
    {
        super(container, dbResult);

        this.rowCountEstimate = JDBCUtils.safeGetLong(dbResult, "reltuples");
    }

    // Copy constructor
    public PostgreTableReal(DBRProgressMonitor monitor, PostgreTableContainer container, PostgreTableReal source, boolean persisted) throws DBException {
        super(monitor, container, source, persisted);

        for (PostgreTableConstraint srcConstr : CommonUtils.safeCollection(source.getConstraints(monitor))) {
            PostgreTableConstraint constr = new PostgreTableConstraint(monitor, this, srcConstr);
            getSchema().getConstraintCache().cacheObject(constr);
        }
    }

    @Nullable
    public TriggerCache getTriggerCache() {
        return triggerCache;
    }

    @Override
    public boolean supportsObjectDefinitionOption(@NotNull String option) {
        // The triggers, rules and policies: the table's DDL (PostgreTableManagerBase) and the view's (PostgreViewBase) leave
        // them out or write only them
        if (DBPScriptObject.OPTION_DDL_SKIP_ATTACHED_OBJECTS.equals(option) || DBPScriptObject.OPTION_DDL_ONLY_ATTACHED_OBJECTS.equals(option)) {
            return true;
        }
        return super.supportsObjectDefinitionOption(option);
    }

    @Property(category = DBConstants.CAT_STATISTICS, viewable = true, order = 22)
    public long getRowCountEstimate() {
        return rowCountEstimate;
    }

    @Property(category = DBConstants.CAT_STATISTICS, viewable = false, expensive = true, order = 23)
    public Long getRowCount(DBRProgressMonitor monitor)
    {
        if (rowCount != null) {
            return rowCount;
        }
        if (!isPersisted()) {
            // Do not count rows for views
            return null;
        }

        // Query row count
        try (DBCSession session = DBUtils.openMetaSession(monitor, this, "Read row count")) {
            rowCount = countData(new AbstractExecutionSource(this, session.getExecutionContext(), this), session, null, DBSDataContainer.FLAG_NONE);
        } catch (DBException e) {
            log.debug("Can't fetch row count", e);
        }
        if (rowCount == null) {
            rowCount = -1L;
        }

        return rowCount;
    }

    @Property(category = DBConstants.CAT_STATISTICS, viewable = false, order = 24, formatter = ByteNumberFormat.class)
    public Long getDiskSpace(DBRProgressMonitor monitor)
    {
        readTableStats(monitor);

        return diskSpace;
    }

    @Property(category = DBConstants.CAT_STATISTICS, viewable = false, order = 25, formatter = ByteNumberFormat.class)
    public long getRelationSize(DBRProgressMonitor monitor) {
        readTableStats(monitor);
        return tableRelSize;
    }

    @Override
    public boolean hasStatistics() {
        return diskSpace != null;
    }

    @Override
    public long getStatObjectSize() {
        return diskSpace == null ? 0 : diskSpace;
    }

    private void readTableStats(DBRProgressMonitor monitor) {
        if (diskSpace != null || !getDataSource().getServerType().supportsTableStatistics()) {
            return;
        }
        if (!isPersisted() || this instanceof PostgreView || !getDataSource().isServerVersionAtLeast(8, 1)) {
            // Do not count rows for views
            return;
        }
        if (!getDataSource().getServerType().supportsRelationSizeCalc()) {
            return;
        }
        try {
            // Query disk size
            try (DBCSession session = DBUtils.openMetaSession(monitor, this, "Calculate relation size on disk")) {
                readTableStatistics((JDBCSession) session);
            } catch (Exception e) {
                log.debug("Can't fetch disk space", e);
            }
        } finally {
            if (diskSpace == null) {
                diskSpace = -1L;
            }
        }
    }

    protected void readTableStatistics(@NotNull JDBCSession session) throws DBException, SQLException {
        if (!getDataSource().getServerType().supportsTableStatistics()) {
            return;
        }
        try (JDBCPreparedStatement dbStat = session.prepareStatement(
            "select " +
                    "pg_catalog.pg_total_relation_size(?) as total_rel_size," +
                    "pg_catalog.pg_relation_size(?) as rel_size"))
        {
            dbStat.setLong(1, getObjectId());
            dbStat.setLong(2, getObjectId());
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                if (dbResult.next()) {
                    fetchStatistics(dbResult);
                }
            }
        }
    }

    protected void fetchStatistics(JDBCResultSet dbResult) throws DBException, SQLException {
        diskSpace = dbResult.getLong("total_rel_size");
        tableRelSize = dbResult.getLong("rel_size");
    }

    @Override
    public Collection<PostgreTableConstraint> getConstraints(@NotNull DBRProgressMonitor monitor) throws DBException {
        return getSchema().getConstraintCache().getTypedObjects(monitor, getSchema(), this, PostgreTableConstraint.class);
    }

    public PostgreTableConstraintBase getConstraint(@NotNull DBRProgressMonitor monitor, String ukName)
        throws DBException
    {
        return getSchema().getConstraintCache().getObject(monitor, getSchema(), this, ukName);
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (this.diskSpace != null && isRefreshSchemaStatisticsOnTableRefresh()) {
            // Re-read statistics on the next try
            getSchema().resetStatistics();
            this.diskSpace = null;
        }
        this.rowCount = null;
        this.tableRelSize = 0;

        return super.refreshObject(monitor);
    }

    @Nullable
    @Association
    public List<PostgreTrigger> getTriggers(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        return triggerCache != null ? triggerCache.getAllObjects(monitor, this) : List.of();
    }

    @Nullable
    public PostgreTrigger getTrigger(DBRProgressMonitor monitor, String name)
        throws DBException
    {
        return triggerCache != null ? triggerCache.getObject(monitor, this, name) : null;
    }

    @Association
    public Collection<PostgreRule> getRules(DBRProgressMonitor monitor)
        throws DBException
    {
        return ruleCache != null ? ruleCache.getAllObjects(monitor, this) : Collections.emptyList();
    }

    @Override
    public boolean isRowChangeReplaced(@NotNull DBRProgressMonitor monitor) throws DBException {
        return getRules(monitor).stream().anyMatch(PostgreRule::isInstead);
    }

    @Override
    public void setObjectDefinitionText(String sourceText) throws DBException {
        throw new DBException("Table DDL is read-only");
    }

    @NotNull
    @Override
    public DBSObjectType getObjectType() {
        return RelationalObjectType.TYPE_TABLE;
    }

    class TriggerCache extends JDBCObjectLookupCache<PostgreTableReal, PostgreTrigger> {

        @NotNull
        @Override
        public JDBCStatement prepareLookupStatement(@NotNull JDBCSession session, @NotNull PostgreTableReal owner, @Nullable PostgreTrigger object, @Nullable String objectName) throws SQLException {
            String statement = "SELECT x.oid,x.*,p.pronamespace as func_schema_id,d.description" +
                "\nFROM pg_catalog.pg_trigger x" +
                "\nLEFT OUTER JOIN pg_catalog.pg_proc p ON p.oid=x.tgfoid " +
                "\nLEFT OUTER JOIN pg_catalog.pg_description d ON d.objoid=x.oid AND d.objsubid=0 " +
                "\nWHERE x.tgrelid = ?" +
                (object != null || CommonUtils.isNotEmpty(objectName) ? "\nAND x.tgname = ?" : "") +
                (getDataSource().isServerVersionAtLeast(9, 0) ? " AND NOT x.tgisinternal" : "");
            JDBCPreparedStatement prepareStatement = session.prepareStatement(statement);
            prepareStatement.setLong(1, owner.getObjectId());
            if (object != null || CommonUtils.isNotEmpty(objectName)) {
                prepareStatement.setString(2, object != null ? object.getName() : objectName);
            }
            return prepareStatement;
        }

        @Override
        protected PostgreTrigger fetchObject(@NotNull JDBCSession session, @NotNull PostgreTableReal owner, @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            String name = JDBCUtils.safeGetString(dbResult, "tgname");
            if (CommonUtils.isEmpty(name)) {
                return null;
            }
            return new PostgreTrigger(session.getProgressMonitor(), owner, name, dbResult);
        }

    }

    class RuleCache extends JDBCObjectCache<PostgreTableReal, PostgreRule> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull PostgreTableReal owner)
            throws SQLException
        {
            return session.prepareStatement(
                "SELECT r.oid,r.*, pg_get_ruledef(r.oid) AS definition\n" +
                    "FROM pg_rewrite r\n" +
                    "WHERE r.ev_class=" + owner.getObjectId() + " AND r.rulename <> '_RETURN'::name");
        }

        @Override
        protected PostgreRule fetchObject(@NotNull JDBCSession session, @NotNull PostgreTableReal owner, @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            return new PostgreRule(session.getProgressMonitor(), owner, dbResult);
        }

    }

}
