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
package com.seizia.chromite.ext.mssql.model.generic;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.GenericSchema;
import com.seizia.chromite.ext.generic.model.GenericStructContainer;
import com.seizia.chromite.ext.generic.model.GenericTable;
import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPObjectStatistics;
import com.seizia.chromite.model.DBPObjectWithLazyDescription;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import org.jkiss.utils.ByteNumberFormat;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

/**
* SQL Server table
*
* 변경 이력:
* - 2026-12-20 Chromite: 정렬 규칙이 데이터베이스 기본값과 다른 열을 DDL을 쓸 때 한 번 읽어 둠({@link #getColumnCollation}), 새로 고치면 다시 읽음.
*   테이블 DDL이 {@code COLLATE}를 빠뜨려 실행한 열이 데이터베이스 기본 정렬 규칙이 되었다(결함 551, docs/chromite/model-fixes.md
*   "일반 SQL Server 모델의 열 길이와 정렬 규칙")
* - 2026-12-20 Chromite: 설명을 테이블의 DB의 {@code fn_listextendedproperty}로 읽음({@code db.sys.fn_listextendedproperty}). 전에는 실행 문맥의 기본
*   카탈로그로 {@code USE} 쌍을 쓸지 정했는데, jTDS 항목에서는 기본 카탈로그가 비어 세션의 DB(연결의 기본 DB)에서 읽어 다른 DB 테이블의 설명이
*   비었다(같은 스키마·이름의 테이블이 세션의 DB에 있으면 그 설명) (결함 576, docs/chromite/model-fixes.md "일반 SQL Server 모델의 다른 DB 개체")
* - 2026-12-20 Chromite: 인덱스·키·외래 키의 설명을 처음 물을 때 테이블마다 한 번 읽어 둠({@link #getChildDescription}), 새로 고치면 다시 읽음.
*   테이블의 설명을 nvarchar로 읽음. varchar로 바꿔 읽어 DB의 코드 페이지에 없는 글자(한글 등)가 '?'로 보였다 (결함 588,
*   docs/chromite/model-fixes.md "일반 SQL Server 모델의 설명")
* - 2026-12-20 Chromite: 열의 기본값 제약 조건(이름, 서버가 지은 이름인지, 설명)을 DDL이 처음 물을 때 테이블마다 한 번 읽어 둠
*   ({@link #getDefaultConstraint}). 테이블 DDL이 이름을 붙인 기본값 제약 조건의 이름과 설명을 쓴다 (결함 588, 결함 589의 전용 드라이버와 같게,
*   docs/chromite/model-fixes.md "일반 SQL Server 모델의 설명")
* - 2026-12-20 Chromite: 통계를 테이블의 DB·스키마·이름으로 읽음(전용 드라이버와 같은 문장, 카탈로그가 없으면 세션의 DB). 그 문장이 테이블을
*   전용 모델의 {@code SQLServerTable}로 바꾸다 ClassCastException이 나(카탈로그가 없는 연결은 NullPointerException) Table size와 Row Count가
*   비고 문장이 열린 채 남았다 (결함 620, docs/chromite/model-fixes.md "일반 SQL Server 모델의 테이블 통계")
* - 2026-12-21 Chromite: Pages를 SQL Server에서도 통계 문장의 {@code pages}(모든 페이지)로 채움. 전에는 Sybase만 채워 SQL Server에서 늘 0이었다
*   (결함 623, docs/chromite/model-fixes.md "일반 SQL Server 모델의 테이블 통계")
*/
public class SQLServerGenericTable extends GenericTable implements DBPObjectWithLazyDescription, DBPObjectStatistics {

    private static final Log log = Log.getLog(SQLServerGenericTable.class);

    private long tableSize = -1;
    private long rowCount;
    private long pages;
    // Column name -> collation, for the columns whose collation is not the database's default; null until the DDL needs it
    @Nullable
    private volatile Map<String, String> columnCollations;
    // Kind and name (SQLServerMetaModel.INDEX_DESCRIPTION, CONSTRAINT_DESCRIPTION) -> description, of the indexes, keys and
    // foreign keys that have one; null until a description is first asked for
    @Nullable
    private volatile Map<String, String> childDescriptions;
    // Column name -> its default constraint; null until a DDL first needs one
    @Nullable
    private volatile Map<String, DefaultConstraint> defaultConstraints;

    /**
     * A column's default constraint: its name, whether the server made the name up ({@code DF__…}, a DDL that runs elsewhere
     * gets another one) and its description (the constraint's own MS_Description, not the column's).
     */
    public record DefaultConstraint(@NotNull String name, boolean systemNamed, @Nullable String description) {
    }

    public SQLServerGenericTable(GenericStructContainer container, String tableName, String tableType, JDBCResultSet dbResult) {
        super(container, tableName, tableType, dbResult);
    }

    @Property(category = DBConstants.CAT_STATISTICS, order = 3, formatter = ByteNumberFormat.class)
    public long getTableSize(DBRProgressMonitor monitor) {
        readTableStats(monitor);
        return tableSize;
    }

    @Property(category = DBConstants.CAT_STATISTICS, order = 4)
    public Long getRowCount(DBRProgressMonitor monitor) {
        readTableStats(monitor);
        return rowCount;
    }

    @Property(category = DBConstants.CAT_STATISTICS, order = 5)
    public long getPages() {
        return pages;
    }

    @Nullable
    @Override
    public synchronized List<SQLServerGenericTableColumn> getAttributes(@NotNull DBRProgressMonitor monitor) throws DBException {
        return (List<SQLServerGenericTableColumn>) super.getAttributes(monitor);
    }

    @Override
    public SQLServerGenericTableColumn getAttribute(@NotNull DBRProgressMonitor monitor, @NotNull String attributeName) throws DBException {
        return (SQLServerGenericTableColumn)super.getAttribute(monitor, attributeName);
    }

    /**
     * The collation of the column when it is not the database's default, or null. The table's collations are read once,
     * when a DDL first needs one, rather than with the columns: the explorer and the completion read columns far more often.
     */
    @Nullable
    String getColumnCollation(@NotNull DBRProgressMonitor monitor, @NotNull String columnName) throws DBException {
        Map<String, String> collations = columnCollations;
        if (collations == null) {
            collations = ((SQLServerMetaModel) getDataSource().getMetaModel()).readColumnCollations(monitor, this);
            columnCollations = collations;
        }
        return collations.get(columnName);
    }

    /**
     * The description of the table's index, key or foreign key of that kind ({@code SQLServerMetaModel.INDEX_DESCRIPTION},
     * {@code CONSTRAINT_DESCRIPTION}) and name, or null. The table's descriptions are read once, when one is first asked
     * for: the generic model reads those lists through JDBC metadata, which has no description.
     */
    @Nullable
    String getChildDescription(@NotNull DBRProgressMonitor monitor, @NotNull String kind, @NotNull String name) throws DBException {
        Map<String, String> descriptions = childDescriptions;
        if (descriptions == null) {
            descriptions = ((SQLServerMetaModel) getDataSource().getMetaModel()).readTableChildDescriptions(monitor, this);
            childDescriptions = descriptions;
        }
        return descriptions.get(kind + name);
    }

    /**
     * The default constraint of the column, or null. The table's default constraints are read once, when a DDL first needs
     * one: JDBC column metadata gives the default's text only.
     */
    @Nullable
    public DefaultConstraint getDefaultConstraint(@NotNull DBRProgressMonitor monitor, @NotNull String columnName) throws DBException {
        Map<String, DefaultConstraint> constraints = defaultConstraints;
        if (constraints == null) {
            constraints = ((SQLServerMetaModel) getDataSource().getMetaModel()).readDefaultConstraints(monitor, this);
            defaultConstraints = constraints;
        }
        return constraints.get(columnName);
    }

    /**
     * {@link #getChildDescription(DBRProgressMonitor, String, String)} when the descriptions were read, otherwise null.
     */
    @Nullable
    String getChildDescription(@NotNull String kind, @NotNull String name) {
        Map<String, String> descriptions = childDescriptions;
        return descriptions == null ? null : descriptions.get(kind + name);
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        columnCollations = null;
        childDescriptions = null;
        defaultConstraints = null;
        return super.refreshObject(monitor);
    }

/*
    @Override
    public String getOverloadedName() {
        //return getSchema().getName() + "." + getName();
        return getName();
    }
*/

    @Override
    public String getDescription() {
        return super.getDescription();
    }

    @Override
    @Property(viewable = true, length = PropertyLength.MULTILINE, order = 100)
    public String getDescription(@NotNull DBRProgressMonitor monitor) throws DBException {
        String description = getDescription();
        if (description != null || !isSqlServer()) {
            return description;
        }
        // Query row count
        try (JDBCSession session = DBUtils.openUtilSession(monitor, this, "Read table description")) {
            // The function of the table's database reads that database's properties, wherever the session is (SQL Server 2005
            // and later; before them, where there is no sys schema, the unqualified function reads the session's database)
            String function = getCatalog() != null && SQLServerUtils.supportsCrossDatabaseQueries(getDataSource())
                ? DBUtils.getQuotedIdentifier(getCatalog()) + "." + SQLServerConstants.SQL_SERVER_SYSTEM_SCHEMA + ".fn_listextendedproperty"
                : "fn_listextendedproperty";
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT cast(value as nvarchar(4000)) as value " +
                    "FROM " + function + " ('MS_DESCRIPTION', 'schema', ?, 'table', ?, default, default)"))
            {
                dbStat.setString(1, getSchema().getName());
                dbStat.setString(2, getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        description = dbResult.getString(1);
                    } else {
                        description = "";
                    }
                }

            } catch (SQLException e) {
                throw new DBDatabaseException(e, getDataSource());
            }
        }

        setDescription(description);
        return description;
    }

    @NotNull
    @Override
    public SQLServerGenericDataSource getDataSource() {
        return (SQLServerGenericDataSource)super.getDataSource();
    }

    private boolean isSqlServer() {
        return ((SQLServerMetaModel)getDataSource().getMetaModel()).isSqlServer();
    }

    @Override
    protected boolean isTruncateSupported() {
        return true;
    }

    void fetchTableStats(JDBCResultSet dbResult) {
        tableSize = JDBCUtils.safeGetLong(dbResult,"totalSize");
        if (isSqlServer()) {
            tableSize = tableSize * 1024;
        }
        pages = JDBCUtils.safeGetLong(dbResult,"pages");
        rowCount = JDBCUtils.safeGetLong(dbResult,"rows");
    }

    @Override
    public boolean hasStatistics() {
        return tableSize != -1;
    }

    @Override
    public long getStatObjectSize() {
        return tableSize;
    }

    private void readTableStats(DBRProgressMonitor monitor) {
        if (hasStatistics()) {
            return;
        }
        if (!isSqlServer() && !getDataSource().isServerVersionAtLeast(15, 0)) {
            tableSize = 0;
            return;
        }
        // SQL Server finds the table by its database, schema and table names (no catalog: the session's database); the
        // owner's uid is for the Sybase statement, and a schema read through JDBC metadata has none
        GenericSchema schema = getSchema();
        long schemaId = schema instanceof SQLServerGenericSchema serverSchema ? serverSchema.getSchemaId() : 0;
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load table statistics")) {
            try (JDBCPreparedStatement dbStat = SQLServerUtils.prepareTableStatisticLoadStatement(
                session,
                getDataSource(),
                getCatalog(),
                schema.getName(),
                schemaId,
                getName(),
                isSqlServer())) {
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        fetchTableStats(dbResult);
                    }
                }
            }
        } catch (SQLException | DBCException e) {
            log.debug("Error reading table statistics", e);
        }
    }
}
