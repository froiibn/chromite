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
package com.seizia.chromite.ext.mysql.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mysql.model.MySQLCatalog;
import com.seizia.chromite.ext.mysql.model.MySQLEvent;
import com.seizia.chromite.ext.mysql.model.MySQLExecutionContext;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import org.jkiss.utils.CommonUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * MySQL and MariaDB event manager
 *
 * 설계: 속성 값의 변경(Properties 창, Object Details 속성 탭)은 바뀐 속성의 절만 적은 {@code ALTER EVENT}다({@code MySQLSequenceManager}와
 * 같음). 전에는 개체의 모든 값으로 모든 절을 썼다. 다른 연결이 일정·본문·상태를 바꾼 뒤 노드를 새로 고치지 않고 설명 하나만 바꾸면, 그 글이 처음
 * 읽은 일정·본문·상태로 되돌렸다. 절의 값은 개체가 아닌 명령의 값(사용자가 넣은 값)이다: 미리 보기 뒤 실행 때 문장을 다시 만든다.
 * 서버는 {@code ON SCHEDULE}을 받으면 일정 전체를 바꾼다(빠진 STARTS는 지금 시각, MySQL은 빠진 ENDS를 지움). 그래서 간격 값이나 단위 하나만
 * 바꿔도 일정 절 전체를 쓰고, 사용자가 바꾸지 않은 조각(단위나 값, STARTS, ENDS)은 서버의 지금 값({@link MySQLEvent#readCurrent})이다.
 * 이벤트의 Object Details가 열려 있으면 값 변경 알림에 DDL 탭이 행을 다시 읽어 개체의 값이 서버 값으로 돌아간다. 개체의 값으로 쓰던 때는 그래서
 * 실행된 글이 바꾼 값이 아닌 서버 값이라 아무것도 바뀌지 않았다(오류 없음). ALTER가 성공하면 같은 세션에서 값을 다시 읽는다({@code AlterEventAction}).
 * 절의 순서는 서버의 문법 순서다(ON SCHEDULE, ON COMPLETION, ENABLE/DISABLE, COMMENT). 이름과 Body는 고칠 수 없는 속성이라 RENAME·DO 절은
 * 속성 변경에서 나오지 않는다. 정의 글({@code objectDefinitionText})의 변경은 전처럼 그 글을 {@code ALTER EVENT}로 바꿔 쓴다.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 속성 변경은 바뀐 속성의 절만 적은 ALTER EVENT(결함 545, docs/chromite/table-ddl-read-errors.md
 *   "MySQL·MariaDB 이벤트의 속성 변경")
 */
public class MySQLEventManager extends SQLObjectEditor<MySQLEvent, MySQLCatalog> {

    private static final String PROP_INTERVAL_VALUE = "intervalValue"; //$NON-NLS-1$
    private static final String PROP_INTERVAL_FIELD = "intervalField"; //$NON-NLS-1$
    private static final String PROP_ON_COMPLETION = "onCompletion"; //$NON-NLS-1$
    private static final String PROP_STATUS = "status"; //$NON-NLS-1$
    private static final String PROP_DESCRIPTION = "description"; //$NON-NLS-1$

    /**
     * The statuses {@code information_schema.EVENTS} gives (MariaDB SLAVESIDE_DISABLED, MySQL REPLICA_SIDE_DISABLED).
     */
    private static final List<String> STATUSES = List.of("ENABLED", "DISABLED", "SLAVESIDE_DISABLED", "REPLICA_SIDE_DISABLED"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$

    public DBSObjectCache<MySQLCatalog, MySQLEvent> getObjectsCache(MySQLEvent object) {
        return object.getCatalog().getEventCache();
    }

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource) {
        return FEATURE_EDITOR_ON_CREATE;
    }

    @Nullable
    @Override
    protected MySQLEvent createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        return new MySQLEvent((MySQLCatalog) container, "NewEvent");
    }

    @Override
    protected void addObjectCreateActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectCreateCommand command, @NotNull Map<String, Object> options) {
        final MySQLEvent event = command.getObject();
        final StringBuilder script = new StringBuilder();
        try {
            script.append(event.getObjectDefinitionText(monitor, options));
        } catch (DBException e) {
            log.error(e);
        }

        makeEventActions(actions, executionContext, event, false, script.toString());
    }

    @Override
    protected void addObjectModifyActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actionList, @NotNull ObjectChangeCommand command, @NotNull Map<String, Object> options) throws DBException {
        final MySQLEvent event = command.getObject();
        if (!command.hasProperty(DBConstants.PARAM_OBJECT_DEFINITION_TEXT)) {
            // Property values: the changed clauses only, so that a change never writes back values another session changed
            String sql = buildAlterStatement(monitor, event, command);
            if (sql != null) {
                actionList.add(new AlterEventAction(event, sql));
            }
            return;
        }
        final StringBuilder script = new StringBuilder();
        options = new LinkedHashMap<>(options);
        options.put(DBPScriptObject.OPTION_OBJECT_ALTER, true);
        try {
            script.append(event.getObjectDefinitionText(monitor, options));
        } catch (DBException e) {
            log.error(e);
        }
        String ddlText = script.toString();
        if (ddlText.startsWith("CREATE ") || ddlText.startsWith("create ")) {
            ddlText = "ALTER " + ddlText.substring(7);
        }

        makeEventActions(actionList, executionContext, event, true, ddlText);
    }

    /**
     * ALTER EVENT with the clauses of the changed properties, in the server's order, or null when none of them gives a
     * clause. The values are the command's (see the class comment).
     */
    @Nullable
    private static String buildAlterStatement(
        @NotNull DBRProgressMonitor monitor,
        @NotNull MySQLEvent event,
        @NotNull ObjectChangeCommand command
    ) throws DBException {
        StringBuilder clauses = new StringBuilder();
        if (command.hasProperty(PROP_INTERVAL_VALUE) || command.hasProperty(PROP_INTERVAL_FIELD)) {
            // ON SCHEDULE replaces the whole schedule: the pieces not changed are the server's current ones
            MySQLEvent current = event.readCurrent(monitor);
            String intervalValue = command.hasProperty(PROP_INTERVAL_VALUE)
                ? toIntervalValue(event, getText(command, PROP_INTERVAL_VALUE)) : current.getIntervalValue();
            String intervalField = command.hasProperty(PROP_INTERVAL_FIELD) ? getText(command, PROP_INTERVAL_FIELD) : current.getIntervalField();
            if (CommonUtils.isEmpty(intervalValue) || CommonUtils.isEmpty(intervalField)) {
                throw new DBException("ON SCHEDULE EVERY of event " + event.getFullyQualifiedName(DBPEvaluationContext.DDL)
                    + " needs an interval value and an interval field"); //$NON-NLS-1$
            }
            MySQLEvent.appendSchedule(clauses, intervalValue, intervalField, null, current.getStarts(), current.getEnds());
        }
        if (command.hasProperty(PROP_ON_COMPLETION)) {
            String onCompletion = getText(command, PROP_ON_COMPLETION).replaceAll("\\s+", " ").toUpperCase(Locale.ENGLISH);
            if (!onCompletion.equals("PRESERVE") && !onCompletion.equals("NOT PRESERVE")) {
                throw new DBException("Unknown ON COMPLETION value '" + getText(command, PROP_ON_COMPLETION)
                    + "': PRESERVE or NOT PRESERVE"); //$NON-NLS-1$
            }
            clauses.append("ON COMPLETION ").append(onCompletion).append("\n");
        }
        if (command.hasProperty(PROP_STATUS)) {
            String status = getText(command, PROP_STATUS).toUpperCase(Locale.ENGLISH);
            if (!STATUSES.contains(status)) {
                throw new DBException("Unknown event status '" + getText(command, PROP_STATUS) + "': " + String.join(", ", STATUSES)); //$NON-NLS-1$
            }
            clauses.append(MySQLEvent.getStatusClause(status)).append("\n");
        }
        if (command.hasProperty(PROP_DESCRIPTION)) {
            // An empty comment removes it
            clauses.append("COMMENT '").append(SQLUtils.escapeString(event.getDataSource(), CommonUtils.toString(command.getProperty(PROP_DESCRIPTION))))
                .append("'\n");
        }
        if (clauses.isEmpty()) {
            return null;
        }
        return "ALTER EVENT " + event.getFullyQualifiedName(DBPEvaluationContext.DDL) + "\n" + clauses.substring(0, clauses.length() - 1);
    }

    /**
     * A text property's new value, trimmed; no value is empty.
     */
    @NotNull
    private static String getText(@NotNull ObjectChangeCommand command, @NotNull String id) {
        return CommonUtils.toString(command.getProperty(id)).trim();
    }

    /**
     * An interval value as EVERY takes it: a number as it is, a compound value ('1:30' for HOUR_MINUTE) quoted. The server
     * gives a compound value quoted already, and the grid shows it so; a value typed without the quotes is quoted here.
     */
    @NotNull
    private static String toIntervalValue(@NotNull MySQLEvent event, @NotNull String value) {
        if (value.isEmpty() || value.matches("\\d+") || (value.length() > 1 && value.startsWith("'") && value.endsWith("'"))) {
            return value;
        }
        return SQLUtils.quoteString(event, value);
    }

    private void makeEventActions(List<DBEPersistAction> actionList, DBCExecutionContext executionContext, MySQLEvent event, boolean alter, String ddlText) {
        MySQLCatalog curCatalog = ((MySQLExecutionContext)executionContext).getDefaultCatalog();
        if (curCatalog != event.getCatalog()) {
            actionList.add(new SQLDatabasePersistAction("Set current schema ", "USE " + DBUtils.getQuotedIdentifier(event.getCatalog()), false)); //$NON-NLS-2$
        }
        actionList.add(new SQLDatabasePersistAction(alter ? "Alter event" : "Create event", ddlText)); // $NON-NLS-2$
        if (curCatalog != null && curCatalog != event.getCatalog()) {
            actionList.add(new SQLDatabasePersistAction("Set current schema ", "USE " + DBUtils.getQuotedIdentifier(curCatalog), false)); //$NON-NLS-2$
        }
    }

    /**
     * ALTER EVENT that reads the event's values again after it succeeds, in the same session, so that the values shown
     * are the server's: the change, and what another session changed. A failed statement reads nothing.
     */
    private static class AlterEventAction extends SQLDatabasePersistAction {
        private final MySQLEvent event;

        AlterEventAction(@NotNull MySQLEvent event, @NotNull String script) {
            super("Alter event", script); //$NON-NLS-1$
            this.event = event;
        }

        @Override
        public void afterExecute(@NotNull DBCSession session, @Nullable Throwable error) {
            if (error != null) {
                return;
            }
            try {
                event.readValues(session);
            } catch (DBException e) {
                // The change is done; only the shown values may be the old ones until a refresh
                log.debug("Error reading event values after ALTER EVENT", e);
            }
        }
    }

    @Override
    protected void addObjectDeleteActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectDeleteCommand command, @NotNull Map<String, Object> options) {
        actions.add(new SQLDatabasePersistAction("Drop event", "DROP EVENT " + command.getObject().getFullyQualifiedName(DBPEvaluationContext.DDL)));
    }

}
