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
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPQualifiedObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSSequence;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MySQLSequence (MariaDB)
 *
 * 설계:
 * <ul>
 *     <li>값(증가값·최솟값·최댓값·시작값·캐시·순환)은 시퀀스 표를 읽어({@link #loadInfo}) 늦게 채운다. 모니터를 받는 속성 조회(Object Explorer)와
 *     정의 읽기({@link #getObjectDefinitionText})가 읽는다. 모니터가 없는 {@link DBSSequence} 조회(Schema Compare)는 정의를 먼저 읽고 부르므로
 *     읽은 값을 돌려준다. PostgreSQL 시퀀스가 정의를 만들며 값을 읽는 것({@code PostgreSequence#getAdditionalInfo})과 같다.</li>
 *     <li>DDL 글은 서버의 SHOW CREATE SEQUENCE 글이고, 시퀀스 이름에 DB 이름이 없으면 붙인다. 프로시저·트리거·이벤트의 DDL 글
 *     ({@code MySQLProcedure#normalizeCreateStatement}, {@link MySQLTrigger})과 같아, 어느 DB의 쿼리 창에 붙여 실행해도 이 시퀀스의 DB에 만들어진다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-05 Chromite: 정의를 읽을 때 값도 읽음. Schema Compare가 모니터 없는 조회로 양쪽 null을 받아 증가값·최솟값·최댓값 차이를 찾지 못했고,
 *   한쪽만 Object Explorer에서 본 시퀀스는 다르다고 나와 절 없는 ALTER SEQUENCE(1064)를 만들었다. 순환 여부 조회도 값을 읽음.
 *   DDL 글의 시퀀스 이름에 DB 이름을 붙임: 다른 DB의 창에 붙이면 그 DB에 만들어졌다(docs/chromite/schema-compare.md "MariaDB 시퀀스").
 */
public class MySQLSequence implements DBSSequence, MySQLSourceObject, DBPQualifiedObject {

    private static final Log log = Log.getLog(MySQLSequence.class);

    // The sequence name after CREATE [OR REPLACE] SEQUENCE [IF NOT EXISTS], and the dot that follows a database name
    private static final Pattern SEQUENCE_NAME = Pattern.compile(
        "^(.*?\\bSEQUENCE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?)(`(?:[^`]|``)+`|[\\w$]+)(\\s*\\.)?", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private final long MAX_SEQUENCE_VALUE = 9223372036854775806L;
    private final long MIN_SEQUENCE_VALUE = -9223372036854775807L;

    private MySQLCatalog sequenceCatalog;
    private String name;
    private String body;
    private Number incrementBy;
    private Number minValue;
    private Number maxValue;
    private Number startValue;
    private Number cacheSize;
    private boolean isCycle;

    private boolean isPersisted;

    private boolean isInfoLoaded;

    public MySQLSequence(@NotNull MySQLCatalog mySQLCatalog, String sequenceName) {
        this.sequenceCatalog = mySQLCatalog;
        this.name = sequenceName;
        this.isPersisted = true;
    }

    public MySQLSequence(@NotNull MySQLCatalog mySQLCatalog, String sequenceName, boolean persisted) {
        this.sequenceCatalog = mySQLCatalog;
        this.name = sequenceName;
        this.isPersisted = persisted;
        incrementBy = 1;
        minValue = 1;
        maxValue = MAX_SEQUENCE_VALUE;
        cacheSize = 1000;
        isCycle = false;
    }

    private void loadInfo(DBRProgressMonitor monitor) {
        if (!isInfoLoaded && !CommonUtils.isEmpty(name)) {
            try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load sequence info")) {
                try (JDBCStatement dbStat = session.createStatement()) {
                    try (JDBCResultSet dbResult = dbStat.executeQuery("SELECT * FROM " + getFullyQualifiedName(DBPEvaluationContext.DDL))) {
                        if (dbResult != null && dbResult.nextRow()) {
                            incrementBy = CommonUtils.toLong(JDBCUtils.safeGetObject(dbResult, "increment"));
                            minValue = CommonUtils.toLong(JDBCUtils.safeGetObject(dbResult, "minimum_value"));
                            maxValue = CommonUtils.toLong(JDBCUtils.safeGetObject(dbResult, "maximum_value"));
                            startValue = CommonUtils.toLong(JDBCUtils.safeGetObject(dbResult, "start_value"));
                            cacheSize = CommonUtils.toLong(JDBCUtils.safeGetObject(dbResult, "cache_size"));
                            int cycleOption = JDBCUtils.safeGetInt(dbResult, "cycle_option");
                            if (cycleOption == 1) {
                                isCycle = true;
                            }
                            isInfoLoaded = true;
                        }
                    }
                }
            } catch (SQLException | DBCException e) {
                log.debug("Error reading sequence info", e);
            }
        }
    }

    @Override
    public Number getLastValue() {
        // SELECT LASTVAL(name)
        return null;
    }

    @Override
    public Number getIncrementBy() {
        return incrementBy;
    }

    @Property(viewable = true, order = 2)
    public Number getIncrementBy(DBRProgressMonitor monitor) {
        if (incrementBy == null) {
            loadInfo(monitor);
        }
        return incrementBy;
    }

    @Override
    public Number getMinValue() {
        return minValue;
    }

    @Property(viewable = true, order = 3)
    public Number getMinValue(DBRProgressMonitor monitor) {
        if (minValue == null) {
            loadInfo(monitor);
        }
        return minValue;
    }

    @Override
    public Number getMaxValue() {
        return maxValue;
    }

    @Property(viewable = true, order = 4)
    public Number getMaxValue(DBRProgressMonitor monitor) {
        if (maxValue == null) {
            loadInfo(monitor);
        }
        return maxValue;
    }

    @Property(viewable = true, order = 5)
    public Number getCache(DBRProgressMonitor monitor) {
        if (cacheSize == null) {
            loadInfo(monitor);
        }
        return cacheSize;
    }

    @Property(viewable = true, order = 6)
    public Number getStartValue(DBRProgressMonitor monitor) {
        if (startValue == null) {
            loadInfo(monitor);
        }
        return startValue;
    }

    @Property(viewable = true, order = 7)
    public boolean isCycle(DBRProgressMonitor monitor) {
        if (isPersisted) {
            loadInfo(monitor);
        }
        return isCycle;
    }

    @Nullable
    @Override
    public DBSObject getParentObject() {
        return sequenceCatalog;
    }

    @NotNull
    @Override
    public DBPDataSource getDataSource() {
        return sequenceCatalog.getDataSource();
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 1)
    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    @Nullable
    @Override
    public String getDescription() {
        return null;
    }

    @Override
    public boolean isPersisted() {
        return isPersisted;
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        return DBUtils.getFullQualifiedName(getDataSource(),
                sequenceCatalog,
                this);
    }

    @Override
    public void setObjectDefinitionText(String sourceText) throws DBException {
        body = sourceText;
    }

    @NotNull
    @Override
    @Property(hidden = true, editable = true, updatable = true)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        if (isPersisted) {
            // The values the monitor-less DBSSequence getters return (Schema Compare reads the definition first)
            loadInfo(monitor);
        }
        if (body == null && isPersisted) {
            try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read sequence declaration")) {
                try (JDBCPreparedStatement dbStat = session.prepareStatement("SHOW CREATE SEQUENCE " + getFullyQualifiedName(DBPEvaluationContext.DDL))) {
                    try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                        if (dbResult.next()) {
                            String sequenceDDL = JDBCUtils.safeGetString(dbResult, "Create Table");
                            if (!CommonUtils.isEmpty(sequenceDDL)) {
                                body = qualifySequenceName(sequenceDDL.replaceAll("CREATE SEQUENCE", "CREATE OR REPLACE SEQUENCE"));
                            }
                        } else {
                            body = "-- Sequence definition not found in catalog";
                        }
                    }
                }
            } catch (SQLException e) {
                body = "-- " + e.getMessage();
                throw new DBDatabaseException(e, getDataSource());
            }
        } else if (body == null && !CommonUtils.isEmpty(name)) {
            StringBuilder sb = new StringBuilder();
            sb.append("CREATE OR REPLACE SEQUENCE ").append(getFullyQualifiedName(DBPEvaluationContext.DDL)).append(" ");
            if (incrementBy != null) {
                sb.append("INCREMENT BY ").append(getIncrementBy()).append(" ");
            }
            if (minValue != null && minValue.longValue() != MIN_SEQUENCE_VALUE) {
                sb.append("MINVALUE ").append(getMinValue()).append(" ");
            }
            if (maxValue != null && maxValue.longValue() != MAX_SEQUENCE_VALUE) {
                sb.append("MAXVALUE ").append(getMaxValue()).append(" ");
            }
            if (isCycle) {
                sb.append("CYCLE ");
            } else {
                sb.append("NOCYCLE ");
            }
            if (cacheSize != null && cacheSize.longValue() != 1000) {
                sb.append("CACHE ").append(cacheSize).append(" ");
            }
            return sb.toString();
        }
        return body;
    }

    /**
     * The statement with the sequence's database before the sequence name, unless the statement names a database already.
     */
    private String qualifySequenceName(String statement) {
        Matcher matcher = SEQUENCE_NAME.matcher(statement);
        if (!matcher.find() || matcher.group(3) != null) {
            return statement;
        }
        return statement.substring(0, matcher.start(2)) + DBUtils.getQuotedIdentifier(sequenceCatalog) + "." + statement.substring(matcher.start(2));
    }

    public MySQLCatalog getCatalog() {
        return sequenceCatalog;
    }
}
