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
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBDatabaseException;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObject;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * MySQLEvent
 *
 * 설계: DDL 글({@link #getObjectDefinitionText})의 이벤트 이름은 DB 이름을 붙인 이름이다. 루틴·뷰·표의 DDL 글처럼 어느 DB의 쿼리 창에
 * 붙여 실행해도 이 이벤트의 DB에 만들어진다.
 * DDL 글은 서버의 글이 아니라 이벤트 목록 행({@code information_schema.EVENTS})의 값으로 만든다. DDL 생성기가 새로 읽기
 * ({@link DBPScriptObject#OPTION_REFRESH})를 청하면 이 이벤트의 행을 다시 읽어 값을 바꾼 뒤 글을 만든다. 그러지 않으면 다른 연결이 이벤트를
 * 바꾸거나 지운 뒤에도 노드를 새로 고칠 때까지 처음 읽은 값의 글이 보였다({@link MySQLTrigger}와 같은 규칙). 행이 없으면 "definition not found"
 * 오류다.
 * 일정 절({@link #appendSchedule})과 상태 절({@link #getStatusClause})은 DDL 글과 관리자({@code MySQLEventManager})의 {@code ALTER EVENT}가
 * 함께 쓴다. 관리자가 일정의 한 조각만 바꿀 때 나머지 조각은 서버의 지금 값({@link #readCurrent})이다. 관리자의 ALTER EVENT가 성공하면 같은
 * 세션에서 값을 다시 읽는다({@link #readValues}). 이벤트 속성 대화상자({@code MySQLEventDefinition})도 상태 절과 간격 값 쓰기
 * ({@link #toIntervalValue})를 같은 규칙으로 쓴다.
 * Body 속성({@code EVENT_BODY})은 본문의 언어(늘 {@code SQL})이고 바꾸는 절이 없어 고칠 수 없다.
 *
 * 변경 이력:
 * - 2026-11-25 Chromite: DDL 글의 이벤트 이름에 DB 이름을 붙임. DB를 고르지 않은 새 쿼리 창에 붙이면 1046(No database selected),
 *   다른 DB의 창이면 그 DB에 만들어졌다(docs/chromite/swing-query-commands.md "저장 루틴 DDL 글을 그대로 실행 (MySQL·MariaDB, SQL Server)").
 * - 2026-12-20 Chromite: 새로 읽기 옵션이면 이벤트의 행을 다시 읽고 행이 없으면 오류(결함 543, docs/chromite/table-ddl-read-errors.md "새로 읽기").
 * - 2026-12-20 Chromite: 일정·상태 절을 관리자와 함께 쓰고, 서버의 지금 행을 읽는 {@link #readCurrent}, 변경 뒤 같은 세션에서 다시 읽는
 *   {@link #readValues}를 둠. Body 속성을 고칠 수 없게 함
 *   (결함 545, 같은 문서 "MySQL·MariaDB 이벤트의 속성 변경").
 * - 2026-12-20 Chromite: 상태 목록({@link #STATUSES})과 간격 값 쓰기({@link #toIntervalValue})를 관리자에서 옮겨 이벤트 속성
 *   대화상자({@code MySQLEventDefinition})와 함께 씀(결함 550, 같은 문서 "MySQL·MariaDB 이벤트 속성 대화상자").
 */
public class MySQLEvent implements MySQLSourceObject, DBPSaveableObject, DBPQualifiedObject {

    private static final String CAT_DETAILS = "Details";

    /**
     * The statuses {@code information_schema.EVENTS} gives (MariaDB SLAVESIDE_DISABLED, MySQL REPLICA_SIDE_DISABLED).
     */
    public static final List<String> STATUSES = List.of("ENABLED", "DISABLED", "SLAVESIDE_DISABLED", "REPLICA_SIDE_DISABLED"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$

    private MySQLCatalog catalog;
    private boolean persisted;
    private String name;
    private String definer;
    private String timeZone;
    private String eventBody;
    private String eventDefinition;
    private String eventType;
    private Date executeAt;
    private String intervalValue;
    private String intervalField;
    private String sqlMode;
    private Date starts;
    private Date ends;
    private String status;
    private String onCompletion;
    private Date created;
    private Date lastAltered;
    private Date lastExecuted;
    private String eventComment;
    private long originator;
    private MySQLCharset characterSetClient;
    private MySQLCollation collationConnection;
    private MySQLCollation databaseCollation;

    private transient String eventFullDefinitionText;

    public MySQLEvent(MySQLCatalog catalog, ResultSet dbResult)
        throws SQLException {
        this.catalog = catalog;
        this.persisted = true;

        this.loadInfo(dbResult);
    }

    public MySQLEvent(MySQLCatalog catalog, String name) {
        this.catalog = catalog;
        this.name = name;

        this.persisted = false;
    }

    private void loadInfo(ResultSet dbResult)
        throws SQLException {
        this.name = JDBCUtils.safeGetString(dbResult, "EVENT_NAME");
        this.definer = JDBCUtils.safeGetString(dbResult, "DEFINER");
        this.timeZone = JDBCUtils.safeGetString(dbResult, "TIME_ZONE");
        this.eventBody = JDBCUtils.safeGetString(dbResult, "EVENT_BODY");
        this.eventDefinition = JDBCUtils.safeGetString(dbResult, "EVENT_DEFINITION");
        this.eventType = JDBCUtils.safeGetString(dbResult, "EVENT_TYPE");
        this.executeAt = JDBCUtils.safeGetTimestamp(dbResult, "EXECUTE_AT");
        this.intervalValue = JDBCUtils.safeGetString(dbResult, "INTERVAL_VALUE");
        this.intervalField = JDBCUtils.safeGetString(dbResult, "INTERVAL_FIELD");
        this.sqlMode = JDBCUtils.safeGetString(dbResult, "SQL_MODE");
        this.starts = JDBCUtils.safeGetTimestamp(dbResult, "STARTS");
        this.ends = JDBCUtils.safeGetTimestamp(dbResult, "ENDS");
        this.status = JDBCUtils.safeGetString(dbResult, "STATUS");
        this.onCompletion = JDBCUtils.safeGetString(dbResult, "ON_COMPLETION");
        this.created = JDBCUtils.safeGetTimestamp(dbResult, "CREATED");
        this.lastAltered = JDBCUtils.safeGetTimestamp(dbResult, "LAST_ALTERED");
        this.lastExecuted = JDBCUtils.safeGetTimestamp(dbResult, "LAST_EXECUTED");
        this.eventComment = JDBCUtils.safeGetString(dbResult, "EVENT_COMMENT");
        this.originator = JDBCUtils.safeGetLong(dbResult, "ORIGINATOR");
        this.characterSetClient = getDataSource().getCharset(JDBCUtils.safeGetString(dbResult, "CHARACTER_SET_CLIENT"));
        this.collationConnection = getDataSource().getCollation(JDBCUtils.safeGetString(dbResult, "COLLATION_CONNECTION"));
        this.databaseCollation = getDataSource().getCollation(JDBCUtils.safeGetString(dbResult, "DATABASE_COLLATION"));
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
    @Property(viewable = true, length = PropertyLength.MULTILINE, category = CAT_DETAILS, order = 100, updatable = true)
    public String getDescription() {
        return eventComment;
    }

    @Override
    public DBSObject getParentObject() {
        return catalog;
    }

    @Override
    public MySQLDataSource getDataSource() {
        return catalog.getDataSource();
    }

    @Override
    public boolean isPersisted() {
        return persisted;
    }

    @Override
    public void setPersisted(boolean persisted) {
        this.persisted = persisted;
    }

    @Property(viewable = true, order = 10)
    public String getEventType() {
        return eventType;
    }

    @Property(viewable = true, order = 11)
    public Date getExecuteAt() {
        return executeAt;
    }

    @Property(viewable = true, order = 12, updatable = true)
    public String getIntervalValue() {
        return intervalValue;
    }

    @Property(viewable = true, order = 13, updatable = true)
    public String getIntervalField() {
        return intervalField;
    }

    @Property(viewable = true, category = CAT_DETAILS, order = 14)
    public String getEventBody() {
        return eventBody;
    }

    @Property(category = CAT_DETAILS, order = 30)
    public String getDefiner() {
        return definer;
    }

    @Property(category = CAT_DETAILS, order = 31)
    public String getTimeZone() {
        return timeZone;
    }

    @Property(category = CAT_DETAILS, order = 32)
    public String getSqlMode() {
        return sqlMode;
    }

    @Property(category = CAT_DETAILS, order = 33)
    public Date getStarts() {
        return starts;
    }

    @Property(category = CAT_DETAILS, order = 34)
    public Date getEnds() {
        return ends;
    }

    @Property(category = DBConstants.CAT_STATISTICS, order = 35, updatable = true)
    public String getStatus() {
        return status;
    }

    @Property(category = CAT_DETAILS, order = 36, updatable = true)
    public String getOnCompletion() {
        return onCompletion;
    }

    @Property(category = DBConstants.CAT_STATISTICS, order = 37)
    public Date getCreated() {
        return created;
    }

    @Property(category = DBConstants.CAT_STATISTICS, order = 38)
    public Date getLastAltered() {
        return lastAltered;
    }

    @Property(category = DBConstants.CAT_STATISTICS, order = 39)
    public Date getLastExecuted() {
        return lastExecuted;
    }

    @Property(category = CAT_DETAILS, order = 40)
    public long getOriginator() {
        return originator;
    }

    @Property(category = CAT_DETAILS, order = 41)
    public MySQLCharset getCharacterSetClient() {
        return characterSetClient;
    }

    @Property(category = CAT_DETAILS, order = 42)
    public MySQLCollation getCollationConnection() {
        return collationConnection;
    }

    @Property(category = CAT_DETAILS, order = 43)
    public MySQLCollation getDatabaseCollation() {
        return databaseCollation;
    }

    @NotNull
    @Override
    @Property(hidden = true, editable = true, updatable = true, order = -1)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        // A refresh (the DDL generator asks for one) reads the event's row again: the text is made of the row's values, and
        // another session may have changed or dropped the event since the list was read
        if (persisted && CommonUtils.getOption(options, DBPScriptObject.OPTION_REFRESH)) {
            eventFullDefinitionText = null;
            readInfo(monitor);
        }
        if (eventFullDefinitionText != null) {
            return eventFullDefinitionText;
        }
        StringBuilder sql = new StringBuilder();
        sql.append(CommonUtils.getOption(options, OPTION_OBJECT_ALTER) ? "ALTER" : "CREATE");
        sql.append(" EVENT ").append(getFullyQualifiedName(DBPEvaluationContext.DDL)).append("\n");
        appendSchedule(sql, intervalValue, intervalField, executeAt, starts, ends);
        if (!CommonUtils.isEmpty(onCompletion)) {
            sql.append("ON COMPLETION ").append(onCompletion).append("\n");
        }
        sql.append(getStatusClause(status)).append("\n");

        if (!CommonUtils.isEmpty(eventComment)) {
            sql.append("COMMENT '").append(SQLUtils.escapeString(getDataSource(), eventComment)).append("'\n");
        }
        sql.append("DO ").append(eventDefinition);
        return sql.toString();
    }

    /**
     * The ON SCHEDULE clause and its STARTS and ENDS lines, each line ending with a line break: EVERY when the interval
     * value and field are given, else AT the execution time (the current time when there is none). The interval value is
     * written as the server gives it (a compound one, as '1:30', comes quoted).
     */
    public static void appendSchedule(
        @NotNull StringBuilder sql,
        @Nullable String intervalValue,
        @Nullable String intervalField,
        @Nullable Date executeAt,
        @Nullable Date starts,
        @Nullable Date ends
    ) {
        DateFormat dateFormat = new SimpleDateFormat(DBConstants.DEFAULT_TIMESTAMP_FORMAT);
        if (intervalValue != null && intervalField != null) {
            sql.append("ON SCHEDULE EVERY ").append(intervalValue).append(" ").append(intervalField).append("\n");
        } else if (executeAt != null) {
            sql.append("ON SCHEDULE AT '").append(dateFormat.format(executeAt)).append("'\n");
        } else {
            sql.append("ON SCHEDULE AT CURRENT_TIMESTAMP\n");
        }
        if (starts != null) {
            sql.append("STARTS '").append(dateFormat.format(starts)).append("'\n");
        }
        if (ends != null) {
            sql.append("ENDS '").append(dateFormat.format(ends)).append("'\n");
        }
    }

    /**
     * An interval value as EVERY takes it: a number as it is, a compound value ('1:30' for HOUR_MINUTE) quoted. The server
     * gives a compound value quoted already, and the grid and the event dialog show it so; it is written as it is (quoting
     * it again sent '''1:30''', which the servers read leniently). A value typed without the quotes is quoted here.
     */
    @NotNull
    public static String toIntervalValue(@NotNull DBSObject object, @NotNull String value) {
        if (value.isEmpty() || value.matches("\\d+") || (value.length() > 1 && value.startsWith("'") && value.endsWith("'"))) {
            return value;
        }
        return SQLUtils.quoteString(object, value);
    }

    /**
     * The ENABLE / DISABLE clause of a status as {@code information_schema.EVENTS} gives it. Any status other than ENABLED
     * and DISABLED (SLAVESIDE_DISABLED, MySQL's REPLICA_SIDE_DISABLED) is DISABLE ON SLAVE, which MySQL 8.4 still takes.
     * A changed status is checked against {@link #STATUSES} before it is written (the manager, the event dialog).
     */
    @NotNull
    public static String getStatusClause(@Nullable String status) {
        return "ENABLED".equals(status) ? "ENABLE" :
            "DISABLED".equals(status) ? "DISABLE" : "DISABLE ON SLAVE";
    }

    /**
     * The event as the server has it now: a new object made of its row of {@code information_schema.EVENTS}. This object
     * keeps its values. No row (the event was dropped) is an error.
     */
    @NotNull
    public MySQLEvent readCurrent(@NotNull DBRProgressMonitor monitor) throws DBException {
        MySQLEvent[] current = new MySQLEvent[1];
        readRow(monitor, row -> current[0] = new MySQLEvent(catalog, row));
        return current[0];
    }

    /**
     * Reads the event's row of {@code information_schema.EVENTS} again, as the event list reads it. No row (the event was
     * dropped) is an error; the values read before stay.
     */
    private void readInfo(@NotNull DBRProgressMonitor monitor) throws DBException {
        readRow(monitor, this::loadInfo);
    }

    /**
     * Reads one row: the event's values, or a new event made of them.
     */
    private interface RowReader {
        void read(@NotNull ResultSet row) throws SQLException;
    }

    /**
     * Reads the event's values again in the session of a statement that changed the event (the manager's ALTER EVENT),
     * so that the values shown are the server's. No row is an error; the values read before stay.
     */
    public void readValues(@NotNull DBCSession session) throws DBException {
        readRow((JDBCSession) session, this::loadInfo);
    }

    /**
     * Reads the event's row of {@code information_schema.EVENTS} in a meta session; no row is an error.
     */
    private void readRow(@NotNull DBRProgressMonitor monitor, @NotNull RowReader reader) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read event definition")) {
            readRow(session, reader);
        }
    }

    private void readRow(@NotNull JDBCSession session, @NotNull RowReader reader) throws DBException {
        try (JDBCPreparedStatement dbStat = session.prepareStatement(
            "SELECT * FROM information_schema.EVENTS WHERE EVENT_SCHEMA=? AND EVENT_NAME=?")) {
            dbStat.setString(1, catalog.getName());
            dbStat.setString(2, name);
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                if (!dbResult.next()) {
                    throw new DBException("Event " + getFullyQualifiedName(DBPEvaluationContext.DDL) + " definition not found");
                }
                reader.read(dbResult);
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, getDataSource());
        }
    }

    public void setEventDefinition(String eventDefinition) {
        this.eventDefinition = eventDefinition;
    }

    @Override
    public void setObjectDefinitionText(String sourceText) {
        eventFullDefinitionText = sourceText;
    }

    public void setDescription(String description) {
        this.eventComment = description;
    }

    public void setIntervalField(String intervalField) {
        this.intervalField = intervalField;
    }

    public void setIntervalValue(String intervalValue) {
        this.intervalValue = intervalValue;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public void setOnCompletion(String onCompletion) {
        this.onCompletion = onCompletion;
    }

    public MySQLCatalog getCatalog() {
        return catalog;
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        return DBUtils.getFullQualifiedName(getDataSource(),
                catalog,
                this);
    }
}
