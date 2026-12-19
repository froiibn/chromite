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
package com.seizia.chromite.ext.hana.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.model.GenericSchema;
import com.seizia.chromite.ext.generic.model.GenericStructContainer;
import com.seizia.chromite.ext.generic.model.GenericTable;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.DBPObjectStatistics;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.DBObjectNameCaseTransformer;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import org.jkiss.utils.ByteNumberFormat;

import java.sql.SQLException;
import java.util.Collection;
import java.util.List;

/**
 * HANA table.
 *
 * 설계: 파티션({@link HANAPartition})은 이 테이블의 파티션 캐시에만 있고 스키마의 테이블 캐시에는 없다. 파티션의 새로 고침은 그 캐시를
 * 다시 읽어 같은 이름(파티션 번호)의 새 객체를 준다({@link #refreshPartition}).
 *
 * 변경 이력:
 * - 2026-12-20 {@link #refreshPartition}: 파티션의 새로 고침 (결함 518, docs/chromite/navigator-refresh-dropped-object.md)
 */
public class HANATable extends GenericTable implements DBPObjectStatistics {

    private final PartitionCache partitionCache = new PartitionCache();
    private long tableSize = -1;

    public HANATable(
        GenericStructContainer container,
        @Nullable String tableName,
        @Nullable String tableType,
        @Nullable JDBCResultSet dbResult)
    {
        super(container, tableName, tableType, dbResult);
    }

    @SuppressWarnings("unchecked")
    @Nullable
    @Override
    public List<? extends HANATableColumn> getAttributes(@NotNull DBRProgressMonitor monitor) throws DBException {
        return (List<? extends HANATableColumn>) super.getAttributes(monitor);
    }

    @Override
    public HANATableColumn getAttribute(@NotNull DBRProgressMonitor monitor, @NotNull String attributeName) throws DBException {
        return (HANATableColumn) super.getAttribute(monitor, attributeName);
    }

    @NotNull
    @Override
    @Property(viewable = true, editable = true, valueTransformer = DBObjectNameCaseTransformer.class, order = 1, visibleIf = HANANotPartitionedTable.class)
    public String getName() {
        return super.getName();
    }

    @Override
    @Property(viewable = true, order = 2, visibleIf = HANANotPartitionedTable.class)
    public String getTableType() {
        return super.getTableType();
    }

    @Override
    @NotNull
    @Property(viewable = true, optional = true, labelProvider = GenericSchema.SchemaNameTermProvider.class, order = 4, visibleIf = HANANotPartitionedTable.class)
    public GenericSchema getSchema() {
        return super.getSchema();
    }

    @Override
    @Property(viewable = true, length = PropertyLength.MULTILINE, order = 13, visibleIf = HANANotPartitionedTable.class)
    public String getDescription() {
        return super.getDescription();
    }

    @Override
    public boolean hasStatistics() {
        return tableSize != -1;
    }

    @Override
    public long getStatObjectSize() {
        return tableSize;
    }

    void fetchStatistics(JDBCResultSet dbResult) throws SQLException {
        tableSize = dbResult.getLong("DISK_SIZE");
    }

    @Property(category = DBConstants.CAT_STATISTICS, formatter = ByteNumberFormat.class)
    public Long getTableSize(DBRProgressMonitor monitor) throws DBException {
        if (tableSize == -1) {
            ((HANASchema) getSchema()).collectObjectStatistics(monitor, false, false);
        }
        return tableSize;
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (tableSize != -1) {
            tableSize = -1;
            ((HANASchema) getSchema()).resetStatistics();
        }
        return super.refreshObject(monitor);
    }

    @NotNull
    public Collection<HANAPartition> getPartitions(@NotNull DBRProgressMonitor monitor) throws DBException {
        return partitionCache.getAllObjects(monitor, this);
    }

    /**
     * Re-reads this table's partitions and returns the new object of the given partition, null when it is gone.
     * The other partition nodes keep their old objects until they are refreshed themselves.
     */
    @Nullable
    HANAPartition refreshPartition(@NotNull DBRProgressMonitor monitor, @NotNull HANAPartition partition) throws DBException {
        partitionCache.clearCache();
        return DBUtils.findObject(partitionCache.getAllObjects(monitor, this), partition.getName());
    }

    private static class PartitionCache extends JDBCObjectCache<HANATable, HANAPartition> {

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull HANATable table) throws SQLException {
            final JDBCPreparedStatement dbStat = session.prepareStatement("SELECT tp.*, "
            + "\nMEMORY_SIZE_IN_TOTAL, RECORD_COUNT, MEMORY_SIZE_IN_MAIN, MEMORY_SIZE_IN_DELTA, CREATE_TIME, LAST_MERGE_TIME, LAST_REPLAY_LOG_TIME, LOADED"
            + "\nFROM M_CS_TABLES mcs JOIN TABLE_PARTITIONS tp ON mcs.SCHEMA_NAME=tp.SCHEMA_NAME AND mcs.TABLE_NAME=tp.TABLE_NAME AND mcs.PART_ID=tp.PART_ID"
            + "\nWHERE tp.TABLE_NAME = ? AND tp.SCHEMA_NAME = ? ORDER BY tp.PART_ID");
            dbStat.setString(1, table.getName());
            dbStat.setString(2, table.getContainer().getName());
            return dbStat;
        }

        @Override
        protected HANAPartition fetchObject(
            @NotNull JDBCSession session,
            @NotNull HANATable table,
            @NotNull JDBCResultSet dbResult
        ) throws SQLException, DBException {
            int partition_id = JDBCUtils.safeGetInt(dbResult, "PART_ID");
            if (dbResult == null) {
                return null;
            }
            return new HANAPartition(table, partition_id, dbResult);
        }
    }
}
