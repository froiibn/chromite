/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.ext.mssql.model.generic;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.GenericCatalog;
import com.seizia.chromite.ext.generic.model.GenericDataSource;
import com.seizia.chromite.ext.generic.model.GenericSchema;
import com.seizia.chromite.ext.generic.model.GenericTableBase;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.DBPObjectStatisticsCollector;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;

import java.sql.SQLException;

/**
* SQL Server schemas
*
* 변경 이력:
* - 2026-12-20 Chromite: 테이블 통계를 스키마 이름으로 읽음(SQL Server, 전용 드라이버와 같은 문장). 테이블마다 한 행이라 파티션된 테이블과 필터
*   인덱스가 있는 테이블도 전체 값이다. Sybase는 전처럼 소유자 uid로 읽는다 (결함 620, docs/chromite/model-fixes.md "일반 SQL Server 모델의
*   테이블 통계")
* - 2027-01-02 Chromite: 빈 스키마를 숨기는 목록으로는 지운 스키마인지 가리지 않음({@link #isDropped}) (작업 1084,
*   docs/chromite/navigator-refresh-dropped-object.md "스키마와 데이터베이스")
*/
public class SQLServerGenericSchema extends GenericSchema implements DBPObjectStatisticsCollector {

    private static final Log log = Log.getLog(SQLServerGenericSchema.class);

    private long schemaId;
    private boolean hasStatistics;

    public SQLServerGenericSchema(GenericDataSource dataSource, GenericCatalog catalog, String schemaName, long schemaId) {
        super(dataSource, catalog, schemaName);
        this.schemaId = schemaId;
    }

    @Property(viewable = true, order = 3)
    public long getSchemaId() {
        return schemaId;
    }

    /**
     * Without "Show all schemas" the list has no schema without objects: one that lost its last table is not dropped.
     */
    @Override
    protected boolean isDropped(@NotNull DBRProgressMonitor monitor) {
        return SQLServerUtils.isShowAllSchemas(getDataSource()) && super.isDropped(monitor);
    }

    @Override
    public boolean isStatisticsCollected() {
        return hasStatistics;
    }

    @Override
    public void collectObjectStatistics(@NotNull DBRProgressMonitor monitor, boolean totalSizeOnly, boolean forceRefresh) throws DBException {
        if (hasStatistics && !forceRefresh) {
            return;
        }
        boolean isSQLServer = ((SQLServerMetaModel) getDataSource().getMetaModel()).isSqlServer();
        if (!isSQLServer && !getDataSource().isServerVersionAtLeast(15, 0)) {
            hasStatistics = true;
            return;
        }
        GenericCatalog catalog = getCatalog();
        if (catalog == null) {
            log.debug("Can't read tables statistics due to lack of schemas catalog");
            return;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load table statistics")) {
            try (JDBCPreparedStatement dbStat = SQLServerUtils.prepareTableStatisticLoadStatement(
                session,
                getDataSource(),
                catalog,
                getName(),
                getSchemaId(),
                null,
                isSQLServer)) {
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        String tableName = dbResult.getString("name");
                        GenericTableBase table = getTable(monitor, tableName);
                        if (table instanceof SQLServerGenericTable) {
                            ((SQLServerGenericTable) table).fetchTableStats(dbResult);
                        }
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBCException("Error reading table statistics", e);
        } finally {
            hasStatistics = true;
        }
    }
}
