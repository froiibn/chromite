/*
 * Chromite - Database Workbench
 * Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.ext.mysql.model.scheduler;

import com.seizia.chromite.ext.mysql.model.MySQLCatalog;
import com.seizia.chromite.ext.mysql.model.MySQLEvent;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The editable state of a MySQL / MariaDB event (the New Event / Event Properties dialog) and the CREATE EVENT or
 * ALTER EVENT statement.
 *
 * 설계: 기존 이벤트는 바뀐 절만 ALTER EVENT에 넣는다(일정 칸 하나라도 바뀌면 ON SCHEDULE 절 전체, 이름은 RENAME TO). 날짜는
 * {@code information_schema.EVENTS}의 값(이벤트의 시간대 기준)을 글자로 다룬다. CREATE/ALTER EVENT는 날짜를 세션 시간대로 읽고
 * 일정을 바꾸면 이벤트의 시간대도 세션 시간대가 되므로, 기존 이벤트의 일정을 바꿀 때는 먼저 세션 시간대를 이벤트의 시간대로 맞추고
 * ({@code SET time_zone}) ALTER EVENT 뒤에 세션의 원래 시간대로 되돌린다. 원래 시간대는 사용자 변수에 담아 두는 문장으로 글에 보인다:
 * 실행은 격리된 연결이라 상관없지만, 같은 글을 "쿼리 창으로 열기"·"스크립트"로 연 창은 자기 세션에서 실행해 그 세션에 이벤트의 시간대가
 * 남았다. 문장 하나로 끝내는 MariaDB의 {@code SET STATEMENT time_zone = … FOR ALTER EVENT …}는 MySQL에 없고, 쿼리 창이 본문
 * ({@code DO BEGIN … END})을 한 문장으로 두는 것은 {@code ALTER EVENT}로 시작하는 문장뿐이라 쓰지 않았다. ALTER EVENT가 실패해 창의 스크립트가
 * 멈추면 되돌리는 문장은 실행되지 않는다(창에 그 문장이 남아 있다). 새 이벤트는 그 연결의 시간대(서버 기본값)를 따른다.
 * 본문은 {@code information_schema.EVENTS.EVENT_DEFINITION}이고(DBeaver {@link MySQLEvent}에는 본문 게터가 없다) 창을 열 때 새로 읽는다.
 * 상태 절과 간격 값은 Properties 창의 변경({@code MySQLEventManager})과 같은 규칙으로 쓴다({@link MySQLEvent#getStatusClause},
 * {@link MySQLEvent#toIntervalValue}): 상태는 서버가 주는 값(MySQL 8.4 {@code REPLICA_SIDE_DISABLED}, MariaDB {@code SLAVESIDE_DISABLED})을
 * 그대로 두고 바뀐 때만 쓰며, 모르는 상태는 절로 바꾸지 않는다. 서버가 따옴표를 붙여 준 간격 값({@code '1:30'})은 그대로 쓴다.
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/swing-job-schedulers.md)
 * - 2026-12-20 상태 절은 {@link MySQLEvent#getStatusClause}, 간격 값은 {@link MySQLEvent#toIntervalValue}로 씀. 전에는 모르는 상태
 *   (MySQL 8.4의 {@code REPLICA_SIDE_DISABLED})를 {@code ENABLE}로 썼고, 대화상자는 그 이벤트의 상태 칸을 Enabled로 보여 다른 값만 바꿔도
 *   이벤트를 켰다. 겹친 단위의 간격 값에는 따옴표를 또 붙였다({@code '''1:30'''}) (결함 550, docs/chromite/table-ddl-read-errors.md
 *   "MySQL·MariaDB 이벤트 속성 대화상자")
 * - 2026-12-20 일정을 바꾸는 글이 세션의 시간대를 사용자 변수에 담고 ALTER EVENT 뒤에 되돌림. 쿼리 창으로 연 글을 실행하면 창의 세션에
 *   이벤트의 시간대가 남았다(결함 554, docs/chromite/swing-job-schedulers.md "MySQL 이벤트 시간대")
 * - 2026-12-29 Chromite: 서버의 이름은 따옴표로 싸인 것처럼 보여도 다시 쌈. 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 */
public class MySQLEventDefinition {

    public static final String STATUS_ENABLED = "ENABLED"; //$NON-NLS-1$
    public static final String STATUS_DISABLED = "DISABLED"; //$NON-NLS-1$
    /** Disabled on a replica, as MariaDB names it (the status a new choice of "disabled on replica" is set to) */
    public static final String STATUS_REPLICA_DISABLED = "SLAVESIDE_DISABLED"; //$NON-NLS-1$
    /** Disabled on a replica, as MySQL 8.4 names it */
    public static final String STATUS_REPLICA_SIDE_DISABLED = "REPLICA_SIDE_DISABLED"; //$NON-NLS-1$

    /** User variable that keeps the session time zone while ALTER EVENT runs in the event's time zone */
    private static final String SAVED_TIME_ZONE = "@chromite_saved_time_zone"; //$NON-NLS-1$

    /**
     * Interval units of {@code EVERY n unit}.
     */
    public static final List<String> INTERVAL_UNITS = List.of(
        "SECOND", "MINUTE", "HOUR", "DAY", "WEEK", "MONTH", "QUARTER", "YEAR", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$
        "MINUTE_SECOND", "HOUR_MINUTE", "HOUR_SECOND", "DAY_HOUR", "DAY_MINUTE", "DAY_SECOND", "YEAR_MONTH"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$

    private final MySQLCatalog catalog;
    @Nullable
    private final MySQLEventDefinition original;
    private String name = ""; //$NON-NLS-1$
    private boolean recurring = true;
    @Nullable
    private String executeAt;
    private String intervalValue = "1"; //$NON-NLS-1$
    private String intervalField = "DAY"; //$NON-NLS-1$
    @Nullable
    private String starts;
    @Nullable
    private String ends;
    private boolean preserve = true;
    private String status = STATUS_ENABLED;
    @Nullable
    private String comment;
    private String body = ""; //$NON-NLS-1$
    @Nullable
    private String timeZone;
    @Nullable
    private String lastExecuted;

    /**
     * A new event in a database.
     */
    public MySQLEventDefinition(@NotNull MySQLCatalog catalog) {
        this.catalog = catalog;
        this.original = null;
    }

    private MySQLEventDefinition(@NotNull MySQLCatalog catalog, @NotNull MySQLEventDefinition original) {
        this.catalog = catalog;
        this.original = original;
        name = original.name;
        recurring = original.recurring;
        executeAt = original.executeAt;
        intervalValue = original.intervalValue;
        intervalField = original.intervalField;
        starts = original.starts;
        ends = original.ends;
        preserve = original.preserve;
        status = original.status;
        comment = original.comment;
        body = original.body;
        timeZone = original.timeZone;
        lastExecuted = original.lastExecuted;
    }

    /**
     * Reads an event as it is now.
     */
    @NotNull
    public static MySQLEventDefinition load(@NotNull DBRProgressMonitor monitor, @NotNull MySQLEvent event) throws DBException {
        MySQLCatalog catalog = event.getCatalog();
        MySQLEventDefinition loaded = new MySQLEventDefinition(catalog);
        String dateFormat = "'%Y-%m-%d %H:%i:%s'"; //$NON-NLS-1$
        try (JDBCSession session = DBUtils.openMetaSession(monitor, catalog, "Read MySQL event")) { //$NON-NLS-1$
            try (JDBCPreparedStatement statement = session.prepareStatement(
                "SELECT EVENT_TYPE, DATE_FORMAT(EXECUTE_AT, " + dateFormat + ") AS EXECUTE_AT, INTERVAL_VALUE, INTERVAL_FIELD, " //$NON-NLS-1$ //$NON-NLS-2$
                    + "DATE_FORMAT(STARTS, " + dateFormat + ") AS STARTS, DATE_FORMAT(ENDS, " + dateFormat + ") AS ENDS, " //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    + "STATUS, ON_COMPLETION, EVENT_COMMENT, EVENT_DEFINITION, TIME_ZONE, " //$NON-NLS-1$
                    + "DATE_FORMAT(LAST_EXECUTED, " + dateFormat + ") AS LAST_EXECUTED " //$NON-NLS-1$ //$NON-NLS-2$
                    + "FROM information_schema.EVENTS WHERE EVENT_SCHEMA = ? AND EVENT_NAME = ?")) { //$NON-NLS-1$
                statement.setString(1, catalog.getName());
                statement.setString(2, event.getName());
                try (JDBCResultSet resultSet = statement.executeQuery()) {
                    if (!resultSet.next()) {
                        throw new DBException("Event " + event.getName() + " not found"); //$NON-NLS-1$ //$NON-NLS-2$
                    }
                    loaded.name = event.getName();
                    loaded.recurring = "RECURRING".equals(JDBCUtils.safeGetString(resultSet, "EVENT_TYPE")); //$NON-NLS-1$ //$NON-NLS-2$
                    loaded.executeAt = JDBCUtils.safeGetString(resultSet, "EXECUTE_AT"); //$NON-NLS-1$
                    loaded.intervalValue = CommonUtils.notEmpty(JDBCUtils.safeGetString(resultSet, "INTERVAL_VALUE")); //$NON-NLS-1$
                    loaded.intervalField = CommonUtils.notEmpty(JDBCUtils.safeGetString(resultSet, "INTERVAL_FIELD")); //$NON-NLS-1$
                    loaded.starts = JDBCUtils.safeGetString(resultSet, "STARTS"); //$NON-NLS-1$
                    loaded.ends = JDBCUtils.safeGetString(resultSet, "ENDS"); //$NON-NLS-1$
                    loaded.status = CommonUtils.notEmpty(JDBCUtils.safeGetString(resultSet, "STATUS")); //$NON-NLS-1$
                    loaded.preserve = "PRESERVE".equals(JDBCUtils.safeGetString(resultSet, "ON_COMPLETION")); //$NON-NLS-1$ //$NON-NLS-2$
                    loaded.comment = CommonUtils.nullIfEmpty(JDBCUtils.safeGetString(resultSet, "EVENT_COMMENT")); //$NON-NLS-1$
                    loaded.body = CommonUtils.notEmpty(JDBCUtils.safeGetString(resultSet, "EVENT_DEFINITION")); //$NON-NLS-1$
                    loaded.timeZone = JDBCUtils.safeGetString(resultSet, "TIME_ZONE"); //$NON-NLS-1$
                    loaded.lastExecuted = JDBCUtils.safeGetString(resultSet, "LAST_EXECUTED"); //$NON-NLS-1$
                }
            }
        } catch (SQLException e) {
            throw MySQLEventSchedulerException.wrap(e, catalog.getDataSource(), null);
        }
        return new MySQLEventDefinition(catalog, loaded);
    }

    public boolean isNew() {
        return original == null;
    }

    @NotNull
    public MySQLCatalog getCatalog() {
        return catalog;
    }

    @NotNull
    public String getName() {
        return name;
    }

    public void setName(@NotNull String name) {
        this.name = name.trim();
    }

    public boolean isRecurring() {
        return recurring;
    }

    public void setRecurring(boolean recurring) {
        this.recurring = recurring;
    }

    @Nullable
    public String getExecuteAt() {
        return executeAt;
    }

    public void setExecuteAt(@Nullable String executeAt) {
        this.executeAt = trimToNull(executeAt);
    }

    @NotNull
    public String getIntervalValue() {
        return intervalValue;
    }

    public void setIntervalValue(@NotNull String intervalValue) {
        this.intervalValue = intervalValue.trim();
    }

    @NotNull
    public String getIntervalField() {
        return intervalField;
    }

    public void setIntervalField(@NotNull String intervalField) {
        this.intervalField = intervalField;
    }

    @Nullable
    public String getStarts() {
        return starts;
    }

    public void setStarts(@Nullable String starts) {
        this.starts = trimToNull(starts);
    }

    @Nullable
    public String getEnds() {
        return ends;
    }

    public void setEnds(@Nullable String ends) {
        this.ends = trimToNull(ends);
    }

    public boolean isPreserve() {
        return preserve;
    }

    public void setPreserve(boolean preserve) {
        this.preserve = preserve;
    }

    @NotNull
    public String getStatus() {
        return status;
    }

    public void setStatus(@NotNull String status) {
        this.status = status;
    }

    /**
     * True for a status of an event disabled on a replica, in either server's name.
     */
    public static boolean isReplicaDisabled(@NotNull String status) {
        return STATUS_REPLICA_DISABLED.equals(status) || STATUS_REPLICA_SIDE_DISABLED.equals(status);
    }

    @Nullable
    public String getComment() {
        return comment;
    }

    public void setComment(@Nullable String comment) {
        this.comment = trimToNull(comment);
    }

    @NotNull
    public String getBody() {
        return body;
    }

    public void setBody(@NotNull String body) {
        this.body = body.trim();
    }

    /**
     * The time zone the event's dates are in (existing events), or null.
     */
    @Nullable
    public String getTimeZone() {
        return timeZone;
    }

    /**
     * When the event last ran (the only run information MySQL keeps), or null.
     */
    @Nullable
    public String getLastExecuted() {
        return lastExecuted;
    }

    @Nullable
    private static String trimToNull(@Nullable String value) {
        return value == null ? null : CommonUtils.nullIfEmpty(value.trim());
    }

    //////////////////////////////////////////////////////////
    // Statements

    /**
     * CREATE EVENT for a new event; for an existing one the ALTER EVENT of the changed clauses (with the session time zone
     * set to the event's first and set back after it when the schedule changes); empty when nothing changed.
     */
    @NotNull
    public List<String> generateStatements() {
        if (original == null) {
            StringBuilder sql = new StringBuilder("CREATE EVENT ").append(MySQLEventScheduler.eventName(catalog, name)); //$NON-NLS-1$
            sql.append("\nON SCHEDULE ").append(scheduleClause()); //$NON-NLS-1$
            sql.append("\nON COMPLETION ").append(preserve ? "PRESERVE" : "NOT PRESERVE"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            sql.append('\n').append(statusClause());
            if (comment != null) {
                sql.append("\nCOMMENT ").append(literal(comment)); //$NON-NLS-1$
            }
            sql.append("\nDO ").append(body); //$NON-NLS-1$
            return List.of(sql.toString());
        }
        List<String> clauses = new ArrayList<>();
        boolean scheduleChanged = recurring != original.recurring
            || (recurring
                ? !intervalValue.equals(original.intervalValue) || !intervalField.equals(original.intervalField)
                    || !Objects.equals(starts, original.starts) || !Objects.equals(ends, original.ends)
                : !Objects.equals(executeAt, original.executeAt));
        if (scheduleChanged) {
            clauses.add("ON SCHEDULE " + scheduleClause()); //$NON-NLS-1$
        }
        if (preserve != original.preserve) {
            clauses.add("ON COMPLETION " + (preserve ? "PRESERVE" : "NOT PRESERVE")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }
        if (!name.equals(original.name)) {
            clauses.add("RENAME TO " + MySQLEventScheduler.eventName(catalog, name)); //$NON-NLS-1$
        }
        if (!status.equals(original.status)) {
            clauses.add(statusClause());
        }
        if (!Objects.equals(comment, original.comment)) {
            clauses.add("COMMENT " + literal(CommonUtils.notEmpty(comment))); //$NON-NLS-1$
        }
        if (!body.equals(original.body)) {
            clauses.add("DO " + body); //$NON-NLS-1$
        }
        if (clauses.isEmpty()) {
            return List.of();
        }
        List<String> statements = new ArrayList<>();
        boolean setTimeZone = scheduleChanged && !CommonUtils.isEmpty(timeZone);
        if (setTimeZone) {
            // The dates are in the event's time zone; ALTER EVENT reads them in the session time zone. The session's own zone
            // is kept and set back, so that a query window that runs the script keeps its time zone
            statements.add("SET " + SAVED_TIME_ZONE + " = @@session.time_zone"); //$NON-NLS-1$ //$NON-NLS-2$
            statements.add("SET time_zone = " + literal(timeZone)); //$NON-NLS-1$
        }
        statements.add("ALTER EVENT " + MySQLEventScheduler.savedEventName(catalog, original.name) + "\n" + String.join("\n", clauses)); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        if (setTimeZone) {
            statements.add("SET time_zone = " + SAVED_TIME_ZONE); //$NON-NLS-1$
        }
        return statements;
    }

    @NotNull
    private String scheduleClause() {
        if (!recurring) {
            return "AT " + (executeAt == null ? "CURRENT_TIMESTAMP" : literal(executeAt)); //$NON-NLS-1$ //$NON-NLS-2$
        }
        StringBuilder clause = new StringBuilder("EVERY "); //$NON-NLS-1$
        clause.append(MySQLEvent.toIntervalValue(catalog, intervalValue)).append(' ').append(intervalField);
        if (starts != null) {
            clause.append(" STARTS ").append(literal(starts)); //$NON-NLS-1$
        }
        if (ends != null) {
            clause.append(" ENDS ").append(literal(ends)); //$NON-NLS-1$
        }
        return clause.toString();
    }

    /**
     * The ENABLE / DISABLE clause of the status. The dialog offers the known statuses and, for an event the server gives
     * another one, that status unchanged (no clause): an unknown status is never written.
     */
    @NotNull
    private String statusClause() {
        if (!MySQLEvent.STATUSES.contains(status)) {
            throw new IllegalStateException("Unknown event status '" + status + "'"); //$NON-NLS-1$ //$NON-NLS-2$
        }
        return MySQLEvent.getStatusClause(status);
    }

    @NotNull
    private String literal(@NotNull String value) {
        return SQLUtils.quoteString(catalog.getDataSource(), value);
    }
}
