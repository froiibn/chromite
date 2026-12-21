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
package com.seizia.chromite.ext.hana.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.model.GenericCatalog;
import com.seizia.chromite.ext.generic.model.GenericDataSource;
import com.seizia.chromite.ext.generic.model.GenericSchema;
import com.seizia.chromite.ext.generic.model.GenericTableBase;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPNamedObject2;
import com.seizia.chromite.model.DBPObjectStatisticsCollector;
import com.seizia.chromite.model.DBPQualifiedObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSObject;

import java.sql.SQLException;

/**
 * 설계: 이름은 이 클래스의 필드이고 {@link GenericSchema}의 이름 필드는 쓰지 않는다({@link #getName}이 이 필드를 돌려줌).
 * {@link DBPNamedObject2}라서 탐색기의 New Schema… 이름 대화상자가 새 스키마의 이름을 넣고, 이름 바꾸기(관리자의
 * {@code RENAME SCHEMA})의 반영기가 이 객체의 이름과 스키마 캐시를 새 이름으로 바꾼다.
 *
 * 변경 이력:
 * - 2026-12-21 {@link DBPNamedObject2}: 이름만 받는 New Schema…를 되살림. 이름 바꾸기가 서버에서는 성공해도 모델의 이름과
 *   캐시를 바꾸지 않던 것도 함께 고쳐짐(반영기가 {@link DBPNamedObject2}만 바꿈). 작업 681,
 *   docs/chromite/swing-create-objects.md "이름을 받지 못하는 종류"
 */
public class HANASchema extends GenericSchema implements DBPNamedObject2, DBPQualifiedObject, DBPObjectStatisticsCollector {

    @NotNull
    private String schemaName;
    private boolean hasStatistics;
	
    public HANASchema(@NotNull GenericDataSource dataSource, @Nullable GenericCatalog catalog, @NotNull String schemaName) {
        super(dataSource, catalog, schemaName);
        this.schemaName = schemaName;
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 1)
    public String getName() {
        return schemaName;
    }

    @Override
    public void setName(@NotNull String schemaName) {
        this.schemaName = schemaName;
    }

    @NotNull
    @Override
    public Class<? extends DBSEntity> getPrimaryChildType(@Nullable DBRProgressMonitor monitor) throws DBException {
        return HANATable.class;
    }
    
    public boolean hasOnlySynonyms() { 
    	return HANAConstants.SCHEMA_PUBLIC.equals(getName()); 
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        return DBUtils.getFullQualifiedName(getDataSource(), this);
    }

    @Override
    public boolean isStatisticsCollected() {
        return hasStatistics;
    }

    @Override
    public synchronized DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        hasStatistics = false;
        return super.refreshObject(monitor);
    }

    void resetStatistics() {
        hasStatistics = false;
    }

    @Override
    public void collectObjectStatistics(@NotNull DBRProgressMonitor monitor, boolean totalSizeOnly, boolean forceRefresh) throws DBException {
        if (hasStatistics || forceRefresh) {
            return;
        }
        try (DBCSession session = DBUtils.openMetaSession(monitor, this, "Read relation statistics")) {
            try (JDBCPreparedStatement dbStat = ((JDBCSession) session).prepareStatement(
                "SELECT TABLE_NAME, DISK_SIZE\n" +
                    "FROM SYS.M_TABLE_PERSISTENCE_STATISTICS\n" +
                    "WHERE SCHEMA_NAME = ?\n" +
                    "ORDER BY TABLE_NAME"))
            {
                dbStat.setString(1, getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        String tableName = dbResult.getString("TABLE_NAME");
                        GenericTableBase table = getTable(monitor, tableName);
                        if (table instanceof HANATable) {
                            ((HANATable) table).fetchStatistics(dbResult);
                        }
                    }
                }
            } catch (SQLException e) {
                throw new DBCException("Error reading schema relation statistics", e);
            }
        } finally {
            hasStatistics = true;
        }
    }
}
