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
package com.seizia.chromite.ext.mysql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPNamedObject2;
import com.seizia.chromite.model.DBPRefreshableObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCStructCache;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCTable;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCTableColumn;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSEntityRounded;
import com.seizia.chromite.model.struct.DBSEntitySeparateColumns;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBStructUtils;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import org.jkiss.utils.CommonUtils;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * MySQLTable base
 *
 * 설계: 저장된 표·뷰의 DDL({@link #getDDL})은 서버의 {@code SHOW CREATE TABLE/VIEW} 글이다. 서버가 글을 주지 않으면 오류를 올린다. 글 대신
 * 설명 문구를 돌려주면 DDL 탭·Generate SQL이 그 문구를 실행할 수 없는 DDL로 보였다.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 행이 없으면 {@code DDL is not available} 글 대신 오류 (결함 535, docs/chromite/table-ddl-read-errors.md
 *   "MySQL·MariaDB 개체의 정의")
 * - 2026-12-28 Chromite: 어느 FLOAT 열이 반올림되어 오는지 서버에 묻고 저장된 값을 읽는 글을 알려 줌({@link DBSEntityRounded}) (작업 966,
 *   docs/chromite/swing-grid-editing.md "FLOAT 키로 찾는 행")
 * - 2026-12-29 Chromite: INVISIBLE 열이 있는 테이블의 열({@link #getSeparateColumns}) (작업 1246, docs/chromite/swing-data-transfer.md
 *   "INVISIBLE 열")
 */
public abstract class MySQLTableBase extends JDBCTable<MySQLDataSource, MySQLCatalog>
    implements DBPNamedObject2,DBPRefreshableObject, MySQLSourceObject, DBSEntityRounded, DBSEntitySeparateColumns
{
    private static final Log log = Log.getLog(MySQLTableBase.class);

    // More than the half of the sixth digit that a FLOAT is rounded by when it is sent
    private static final double FLOAT_ROUNDING = 1e-5;

    private boolean isPartition;

    protected MySQLTableBase(MySQLCatalog catalog)
    {
        super(catalog, false);
    }

    // Copy constructor
    protected MySQLTableBase(DBRProgressMonitor monitor, MySQLCatalog catalog, DBSEntity source) throws DBException {
        super(catalog, source, false);

        DBSObjectCache<MySQLTableBase, MySQLTableColumn> colCache = getContainer().getTableCache().getChildrenCache(this);
        // Copy columns
        for (DBSEntityAttribute srcColumn : CommonUtils.safeCollection(source.getAttributes(monitor))) {
            if (DBUtils.isHiddenObject(srcColumn)) {
                continue;
            }
            MySQLTableColumn column = new MySQLTableColumn(monitor, this, srcColumn);
            colCache.cacheObject(column);
        }
    }

    protected MySQLTableBase(
        MySQLCatalog catalog,
        ResultSet dbResult)
    {
        super(catalog, JDBCUtils.safeGetString(dbResult, 1), true);
    }

    public boolean isPartition() {
        return isPartition;
    }

    public void setPartition(boolean partition) {
        isPartition = partition;
    }

    @Override
    public JDBCStructCache<MySQLCatalog, ? extends JDBCTable, ? extends JDBCTableColumn> getCache()
    {
        return getContainer().getTableCache();
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context)
    {
        return DBUtils.getFullQualifiedName(getDataSource(),
            getContainer(),
            this);
    }

    @Override
    public List<MySQLTableColumn> getAttributes(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        List<MySQLTableColumn> childColumns = getContainer().getTableCache().getChildren(monitor, getContainer(), this);
        if (childColumns == null) {
            return Collections.emptyList();
        }
        List<MySQLTableColumn> columns = new ArrayList<>(childColumns);
        columns.sort(DBUtils.orderComparator());
        return columns;
    }

    /**
     * The columns of a table with INVISIBLE ones, which {@code SELECT *} leaves out. Without the key the server made itself: its
     * numbers mean nothing outside the table, and would collide with those of a target that has such a key too.
     */
    @Nullable
    @Override
    public List<MySQLTableColumn> getSeparateColumns(@NotNull DBRProgressMonitor monitor) throws DBException {
        List<MySQLTableColumn> columns = getAttributes(monitor);
        if (columns.stream().noneMatch(MySQLTableColumn::isInvisible)) {
            return null;
        }
        return columns.stream().filter(column -> !column.isGeneratedInvisibleKey()).toList();
    }

    @Override
    public MySQLTableColumn getAttribute(@NotNull DBRProgressMonitor monitor, @NotNull String attributeName)
        throws DBException
    {
        return getContainer().getTableCache().getChild(monitor, getContainer(), this, attributeName);
    }

    public List<MySQLTableColumn> getCachedAttributes()
    {
        DBSObjectCache<MySQLTableBase, MySQLTableColumn> childrenCache = getContainer().getTableCache().getChildrenCache(this);
        if (childrenCache != null) {
            return childrenCache.getCachedObjects();
        }
        return Collections.emptyList();
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException
    {
        return getContainer().getTableCache().refreshObject(monitor, getContainer(), this);
    }

    public String getDDL(DBRProgressMonitor monitor, Map<String, Object> options)
        throws DBException
    {
        if (!isPersisted()) {
            return DBStructUtils.generateTableDDL(monitor, this, options, false);
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Retrieve table DDL")) {
            try (PreparedStatement dbStat = session.prepareStatement(
                "SHOW CREATE " + (isView() ? "VIEW" : "TABLE") + " " + getFullyQualifiedName(DBPEvaluationContext.DDL))) {
                try (ResultSet dbResult = dbStat.executeQuery()) {
                    if (!dbResult.next()) {
                        throw new DBException((isView() ? "View " : "Table ") + getFullyQualifiedName(DBPEvaluationContext.DDL) + " definition not found");
                    }
                    if (isView()) {
                        return dbResult.getString("Create View");
                    } else {
                        return dbResult.getString("Create Table");
                    }
                }
            }
        } catch (SQLException ex) {
            throw new DBDatabaseException(ex, getDataSource());
        }
    }

    /**
     * The server sends a FLOAT with six digits: 1234567 and 1234570 look the same. FLOAT(M,D) comes with all it stores.
     * SHOW COLUMNS and not information_schema: it fails with the server's reason (no such table, no right) where the other gives
     * no rows, and it knows a temporary table.
     */
    @NotNull
    @Override
    public Set<String> readRoundedColumns(@NotNull DBCSession session) throws DBException {
        Set<String> result = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        try (JDBCPreparedStatement dbStat = ((JDBCSession) session).prepareStatement(
            "SHOW COLUMNS FROM " + getFullyQualifiedName(DBPEvaluationContext.DML));
             JDBCResultSet dbResult = dbStat.executeQuery()
        ) {
            while (dbResult.next()) {
                String type = CommonUtils.notEmpty(dbResult.getString(2)).toLowerCase(Locale.ENGLISH);
                if (type.startsWith("float") && !type.contains("(")) {
                    result.add(dbResult.getString(1));
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, session.getDataSource());
        }
        return result;
    }

    // A range, so that the index is used. MySQL finds nothing up to a bound that no FLOAT can be
    @NotNull
    @Override
    public String getRoundedCondition(double value) {
        double margin = Math.abs(value) * FLOAT_ROUNDING + Float.MIN_VALUE;
        return "BETWEEN " + Math.max(value - margin, -Float.MAX_VALUE) + " AND " + Math.min(value + margin, Float.MAX_VALUE);
    }

    @NotNull
    @Override
    public String getStoredValueExpression(@NotNull String columnName) {
        return columnName + " + 0e0";
    }
}
