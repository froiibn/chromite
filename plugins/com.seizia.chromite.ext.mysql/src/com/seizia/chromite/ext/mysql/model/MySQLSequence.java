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
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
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
 *     <li>증가값·최솟값·최댓값·캐시·시작값·순환은 {@code updatable} 속성이라 Properties 창과 Object Details 속성 탭에서 고친다. 문장은
 *     {@code MySQLSequenceManager}가 바뀐 속성의 절만으로 만든 ALTER SEQUENCE다. 값을 쓰면 읽어 둔 DDL 글을 버려, DDL 보기가 서버의 글을 다시 읽는다.
 *     최솟값·최댓값을 비우면(NO MINVALUE·NO MAXVALUE) 서버가 정한 값을 다시 읽는다: 빈 값이 남으면 화면이 비어 보이고, 이 속성들은 모니터를 받아
 *     늦게 읽는 속성이라 다음 변경이 실패했을 때 되돌리기가 빈 이전 값을 "이미 같은 값"으로 보고 건너뛰었다({@code PropertySourceEditable}).
 *     ALTER SEQUENCE가 성공하면 관리자가 같은 세션에서 값을 다시 읽어({@link #readValues}), 화면은 서버가 가진 값을 보인다.</li>
 *     <li>DDL 글을 읽지 못하면(오류, 행 없음) {@code body}를 비워 둔 채 오류를 올리고, 다음 읽기가 서버에서 다시 읽는다. 오류 글을 정의로 두면
 *     새로 고치기 전까지 DDL 탭·Generate SQL이 그 글을 시퀀스의 정의처럼 썼다({@link MySQLTrigger}와 같음).</li>
 *     <li>DDL 생성기가 새로 읽기({@link DBPScriptObject#OPTION_REFRESH})를 청하면 DDL 글을 서버에서 다시 읽는다(트리거와 같음). 값은 다시 읽지
 *     않는다: 속성 창에서 고치고 아직 저장하지 않은 값일 수 있다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-05 Chromite: 정의를 읽을 때 값도 읽음. Schema Compare가 모니터 없는 조회로 양쪽 null을 받아 증가값·최솟값·최댓값 차이를 찾지 못했고,
 *   한쪽만 Object Explorer에서 본 시퀀스는 다르다고 나와 절 없는 ALTER SEQUENCE(1064)를 만들었다. 순환 여부 조회도 값을 읽음.
 *   DDL 글의 시퀀스 이름에 DB 이름을 붙임: 다른 DB의 창에 붙이면 그 DB에 만들어졌다(docs/chromite/schema-compare.md "MariaDB 시퀀스").
 * - 2026-12-15 Chromite: 증가값·최솟값·최댓값·캐시·시작값·순환을 고칠 수 있게 함(setter, 읽어 둔 DDL 글 버림)
 *   (앱 변경 400 P16, docs/chromite/swing-object-properties.md "SQL Server·MariaDB 시퀀스"). 최솟값·최댓값을 비우면 값을 다시 읽음,
 *   다시 읽을 때 순환 여부도 서버 값으로 둠(전에는 켜기만 했다)
 * - 2026-12-15 Chromite: 관리자용 모니터 없는 조회(캐시·시작값·순환)를 지움. 관리자는 명령에 담긴 값으로 문장을 만든다(앱 변경 400 검토).
 *   성공한 ALTER SEQUENCE의 세션에서 값을 다시 읽음({@link #readValues}): 미리 보기와 실행 사이에 읽힌 옛 값이 화면에 남았다
 * - 2026-12-20 Chromite: 읽지 못한 DDL 글을 {@code -- 오류 글} 주석으로 두지 않고 오류만 올림, 정의가 없으면(행 없음) 주석 대신 오류
 *   (결함 535, docs/chromite/table-ddl-read-errors.md "MySQL·MariaDB 개체의 정의")
 * - 2026-12-20 Chromite: 새로 읽기 옵션이면 DDL 글을 서버에서 다시 읽음(결함 538, 같은 문서 "새로 읽기")
 * - 2026-12-20 Chromite: 이름에 DB를 붙이는 메서드를 관리자에 엶. 정의 글 변경이 {@code USE} 쌍 대신 이름의 DB로 시퀀스의 DB에 만든다
 *   (결함 554, 같은 문서 "MySQL·MariaDB 관리자의 USE 쌍")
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
                readInfo(session);
            } catch (SQLException | DBCException e) {
                log.debug("Error reading sequence info", e);
            }
        }
    }

    private void readInfo(@NotNull JDBCSession session) throws SQLException, DBCException {
        try (JDBCStatement dbStat = session.createStatement()) {
            try (JDBCResultSet dbResult = dbStat.executeQuery("SELECT * FROM " + getFullyQualifiedName(DBPEvaluationContext.DDL))) {
                if (dbResult != null && dbResult.nextRow()) {
                    incrementBy = CommonUtils.toLong(JDBCUtils.safeGetObject(dbResult, "increment"));
                    minValue = CommonUtils.toLong(JDBCUtils.safeGetObject(dbResult, "minimum_value"));
                    maxValue = CommonUtils.toLong(JDBCUtils.safeGetObject(dbResult, "maximum_value"));
                    startValue = CommonUtils.toLong(JDBCUtils.safeGetObject(dbResult, "start_value"));
                    cacheSize = CommonUtils.toLong(JDBCUtils.safeGetObject(dbResult, "cache_size"));
                    // Read again after NO MINVALUE or NO MAXVALUE: the server's value either way
                    isCycle = JDBCUtils.safeGetInt(dbResult, "cycle_option") == 1;
                    isInfoLoaded = true;
                }
            }
        }
    }

    /**
     * Reads the values again in the session of a successful ALTER SEQUENCE: what the server keeps, also when a read
     * between the preview and the execution put the old values into this object.
     */
    public void readValues(@NotNull DBCSession session) throws DBCException {
        try {
            readInfo((JDBCSession) session);
        } catch (SQLException e) {
            throw new DBCException(e, session.getExecutionContext());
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

    @Property(viewable = true, editable = true, updatable = true, order = 2)
    public Number getIncrementBy(DBRProgressMonitor monitor) {
        if (incrementBy == null) {
            loadInfo(monitor);
        }
        return incrementBy;
    }

    public void setIncrementBy(Number incrementBy) {
        this.incrementBy = incrementBy;
        body = null;
    }

    @Override
    public Number getMinValue() {
        return minValue;
    }

    @Property(viewable = true, editable = true, updatable = true, order = 3)
    public Number getMinValue(DBRProgressMonitor monitor) {
        if (minValue == null) {
            loadInfo(monitor);
        }
        return minValue;
    }

    public void setMinValue(Number minValue) {
        this.minValue = minValue;
        body = null;
        if (minValue == null) {
            // NO MINVALUE: the server picks the value; the next read with a monitor reads it
            isInfoLoaded = false;
        }
    }

    @Override
    public Number getMaxValue() {
        return maxValue;
    }

    @Property(viewable = true, editable = true, updatable = true, order = 4)
    public Number getMaxValue(DBRProgressMonitor monitor) {
        if (maxValue == null) {
            loadInfo(monitor);
        }
        return maxValue;
    }

    public void setMaxValue(Number maxValue) {
        this.maxValue = maxValue;
        body = null;
        if (maxValue == null) {
            // NO MAXVALUE: as NO MINVALUE above
            isInfoLoaded = false;
        }
    }

    @Property(viewable = true, editable = true, updatable = true, order = 5)
    public Number getCache(DBRProgressMonitor monitor) {
        if (cacheSize == null) {
            loadInfo(monitor);
        }
        return cacheSize;
    }

    public void setCache(Number cacheSize) {
        this.cacheSize = cacheSize;
        body = null;
    }

    @Property(viewable = true, editable = true, updatable = true, order = 6)
    public Number getStartValue(DBRProgressMonitor monitor) {
        if (startValue == null) {
            loadInfo(monitor);
        }
        return startValue;
    }

    public void setStartValue(Number startValue) {
        this.startValue = startValue;
        body = null;
    }

    @Property(viewable = true, editable = true, updatable = true, order = 7)
    public boolean isCycle(DBRProgressMonitor monitor) {
        if (isPersisted) {
            loadInfo(monitor);
        }
        return isCycle;
    }

    public void setCycle(boolean cycle) {
        this.isCycle = cycle;
        body = null;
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
        // A refresh (the DDL generator asks for one) reads the server's current text, as MySQLTrigger. The values stay as
        // read: they may hold an edit of the properties that is not saved yet
        if (isPersisted && CommonUtils.getOption(options, DBPScriptObject.OPTION_REFRESH)) {
            body = null;
        }
        if (isPersisted) {
            // The values the monitor-less DBSSequence getters return (Schema Compare reads the definition first)
            loadInfo(monitor);
        }
        if (body == null && isPersisted) {
            try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read sequence declaration")) {
                try (JDBCPreparedStatement dbStat = session.prepareStatement("SHOW CREATE SEQUENCE " + getFullyQualifiedName(DBPEvaluationContext.DDL))) {
                    try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                        if (!dbResult.next()) {
                            throw new DBException("Sequence " + getFullyQualifiedName(DBPEvaluationContext.DDL) + " definition not found");
                        }
                        String sequenceDDL = JDBCUtils.safeGetString(dbResult, "Create Table");
                        if (!CommonUtils.isEmpty(sequenceDDL)) {
                            body = qualifySequenceName(sequenceDDL.replaceAll("CREATE SEQUENCE", "CREATE OR REPLACE SEQUENCE"));
                        }
                    }
                }
            } catch (SQLException e) {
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
     * The definition-text change of {@code MySQLSequenceManager} runs its text through this too, so that the statement
     * needs no {@code USE}.
     */
    @NotNull
    public String qualifySequenceName(@NotNull String statement) {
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
