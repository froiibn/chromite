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
package com.seizia.chromite.ext.postgresql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectState;
import com.seizia.chromite.model.struct.rdb.DBSTable;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.Map;

/**
 * PostgreSQL event trigger.
 *
 * 설계: the server has no function that writes an event trigger's definition, so the model writes it ({@code body}) from the
 * catalog row ({@code pg_event_trigger}: the name, the event, the command tags of {@code WHEN TAG IN} and the function) and
 * keeps it for the next reads. It is written again when the trigger is renamed and when the DDL generator or Modify asks for
 * a refresh ({@link DBPScriptObject#OPTION_REFRESH}): the function's name in it follows a rename of the function or its schema.
 * The DDL ends with the firing state when it is not origin ({@link #getEnabledStateDDL}); the body stays the CREATE statement.
 * The state and the comment are read again on a refresh, so the DDL and Modify write the server's current ones. They are read
 * by the trigger's OID: when the server no longer has it (dropped, or created again under a new OID by another connection) the
 * read fails with {@link PostgreUtils#makeDefinitionNotFoundError} until the trigger is refreshed, which reads it by name.
 * The firing state alone ({@link #refreshObjectState}) is read by name too.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: the definition is dropped on a rename; it was kept from the first read, so after a rename the DDL
 *   tab showed the old name and Modify dropped the trigger and created it again under the old name (defect 473,
 *   docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-19 Chromite: the definition has the {@code WHEN TAG IN} filter ({@code evttags}) and is written again on a refresh.
 *   It had no filter, so Modify (drop and create) made the trigger fire on every command of its event, and after a rename of
 *   its function's schema Modify dropped the trigger and failed to create it with the old schema name (defect 476,
 *   docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-19 Chromite: the DDL ends with the firing state ({@link #getEnabledStateDDL}, also used by the Modify script),
 *   and a refresh reads the state and the comment again; a disabled, replica or always event trigger's DDL and Modify created
 *   it enabled on origin (defect 478, docs/chromite/swing-source-editor.md).
 * - 2026-12-19 Chromite: a refresh whose OID no longer finds the trigger is an error; the DDL tab and Modify wrote the old
 *   trigger from the list read (defect 503, docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-19 Chromite: {@link #refreshObjectState} reads the state by name; by the old OID the state of an event trigger
 *   created again by another connection became null (defect 509, docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-20 Chromite: the ';' after the body before the comment and the state statements comes from
 *   {@code SQLUtils.getStatementEnd}: a body that ends with a comment (the text written when the function is not found) got the
 *   ';' in the comment (defect 519, docs/chromite/table-ddl-read-errors.md).
 */
public class PostgreEventTrigger extends PostgreTriggerBase {

    public enum TriggerEventTypes {
        ddl_command_start,
        ddl_command_end,
        login, // It is available starting with PostgreSQL version 18
        table_rewrite,
        sql_drop
    }

    private long objectId;
    private long routineId;
    private TriggerEventTypes eventType;
    private String enabledState;
    private String description;
    /** The command tags of {@code WHEN TAG IN}, null for none (the trigger fires on every command of its event). */
    @Nullable
    private String[] tags;
    private String body;

    PostgreEventTrigger(@NotNull PostgreDatabase database, @NotNull String name, @NotNull JDBCResultSet dbResult) {
        super(database, name, true);
        this.objectId = JDBCUtils.safeGetLong(dbResult, "oid");
        this.routineId = JDBCUtils.safeGetLong(dbResult, "evtfoid");
        String eventTypeName = JDBCUtils.safeGetString(dbResult, "evtevent");
        this.eventType = CommonUtils.valueOf(TriggerEventTypes.class, eventTypeName);
        this.enabledState = JDBCUtils.safeGetString(dbResult, "evtenabled");
        this.description = JDBCUtils.safeGetString(dbResult, "description");
        this.tags = PostgreUtils.safeGetStringArray(dbResult, "evttags");
    }

    public PostgreEventTrigger(@NotNull PostgreDatabase database, String name) {
        super(database, name, false);
    }

    @Override
    public void setName(@NotNull String name) {
        super.setName(name);
        if (isPersisted()) {
            // The definition names the trigger: after a rename it is written again under the new name
            body = null;
        }
    }

    @Override
    @Property(viewable = true, order = 2)
    public long getObjectId() {
        return objectId;
    }

    @Property(viewable = true, order = 3)
    public TriggerEventTypes getEventType() {
        return eventType;
    }

    public void setEventType(TriggerEventTypes eventType) {
        this.eventType = eventType;
    }

    @Override
    @Property(viewable = true, order = 4)
    public PostgreProcedure getFunction(DBRProgressMonitor monitor) throws DBException {
        if (routineId == 0) {
            return null;
        }
        return getDatabase().getProcedure(monitor, routineId);
    }

    public void setFunction(PostgreProcedure function) {
        this.routineId = function != null ? function.getObjectId() : 0;
    }

    @Override
    @Property(viewable = true, order = 5)
    public String getEnabledState() {
        return enabledState;
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        return DBUtils.getQuotedIdentifier(this);
    }

    @NotNull
    @Override
    @Property(hidden = true, editable = true, updatable = true, order = -1)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        StringBuilder ddl = new StringBuilder();
        PostgreProcedure function = getFunction(monitor);
        if (function == null) {
            return "-- Event trigger definition is not available - can't read trigger function";
        }
        // A refresh (the DDL generator and Modify ask for one) writes it again: the function or its schema may have been renamed
        if (CommonUtils.isEmpty(body) || isPersisted() && CommonUtils.getOption(options, DBPScriptObject.OPTION_REFRESH)) {
            if (isPersisted()) {
                readStateAndComment(monitor);
            }
            StringBuilder definition = new StringBuilder("CREATE EVENT TRIGGER ").append(getFullyQualifiedName(DBPEvaluationContext.DDL))
                .append(" ON ").append(eventType);
            if (tags != null && tags.length > 0) {
                definition.append("\n\tWHEN TAG IN (");
                for (int i = 0; i < tags.length; i++) {
                    definition.append(i == 0 ? "" : ", ").append(SQLUtils.quoteString(this, tags[i]));
                }
                definition.append(")");
            }
            definition.append("\n\tEXECUTE ").append(function.getProcedureTypeName()).append(" ").append(function.getFullQualifiedSignature());
            body = definition.toString();
        }
        ddl.append(body); // Body is the main part of the trigger DDL. It doesn't include comments

        // The delimiter after each statement as the script parser reads it: none after one that has it, and after a comment's line,
        // not into the comment, when the body ends with a comment
        SQLDialect dialect = getDataSource().getSQLDialect();
        if (!CommonUtils.isEmpty(getDescription()) && CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS)) {
            ddl.append(SQLUtils.getStatementEnd(dialect, ddl.toString(), SQLConstants.DEFAULT_STATEMENT_DELIMITER, "\n"))
                .append("\n\nCOMMENT ON EVENT TRIGGER ").append(DBUtils.getQuotedIdentifier(this))
                .append(" IS ")
                .append(SQLUtils.quoteString(this, getDescription())).append(";");
        }
        // The DDL creates the trigger enabled on origin: a disabled, replica or always trigger needs its state after it
        String enabledStateDDL = getEnabledStateDDL();
        if (enabledStateDDL != null && CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_SOURCE)) {
            ddl.append(SQLUtils.getStatementEnd(dialect, ddl.toString(), SQLConstants.DEFAULT_STATEMENT_DELIMITER, "\n"));
            ddl.append("\n\n").append(enabledStateDDL).append(";");
        }

        return ddl.toString();
    }

    /**
     * {@code ALTER EVENT TRIGGER … DISABLE} (or {@code ENABLE REPLICA}/{@code ENABLE ALWAYS}) that gives the trigger its firing
     * state after a {@code CREATE EVENT TRIGGER}; null when it fires on origin, as a created event trigger does.
     */
    @Nullable
    public String getEnabledStateDDL() {
        String clause = getEnabledStateClause();
        return clause == null ? null : "ALTER EVENT TRIGGER " + DBUtils.getQuotedIdentifier(this) + " " + clause;
    }

    /**
     * Reads the firing state and the comment again: the DDL and the Modify script write them after the definition, and another
     * session may have changed them since the list was read. Fails when the server no longer has the trigger's OID.
     */
    private void readStateAndComment(@NotNull DBRProgressMonitor monitor) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read event trigger state");
             JDBCPreparedStatement dbStat = session.prepareStatement(
                 "SELECT e.evtenabled,d.description FROM pg_catalog.pg_event_trigger e" +
                 "\nLEFT OUTER JOIN pg_catalog.pg_description d ON d.objoid=e.oid AND d.objsubid=0" +
                 "\nWHERE e.oid=?")) {
            dbStat.setLong(1, objectId);
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                if (!dbResult.next()) {
                    // The trigger was dropped, or dropped and created again under a new OID, since it was read: the event,
                    // tags and function the definition is written from are those of the old one
                    throw PostgreUtils.makeDefinitionNotFoundError(this);
                }
                enabledState = JDBCUtils.safeGetString(dbResult, "evtenabled");
                description = JDBCUtils.safeGetString(dbResult, "description");
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, getDataSource());
        }
    }

    @Override
    public void setObjectDefinitionText(String sourceText) {
        this.body = sourceText;
    }

    @Override
    public String getBody() {
        return body;
    }

    @Nullable
    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        return getDatabase().getEventTriggersCache().refreshObject(monitor, getDatabase(), this);
    }

    @NotNull
    @Override
    public DBSObjectState getObjectState() {
        if ("D".equals(enabledState)) {
            return DBSObjectState.INVALID;
        }
        return DBSObjectState.NORMAL;
    }

    @Override
    public void refreshObjectState(@NotNull DBRProgressMonitor monitor) throws DBCException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Refresh triggers state")) {
            try {
                // By name, as the event trigger cache reads it again: the OID changes when the trigger is created again
                enabledState = JDBCUtils.queryString(session, "SELECT evtenabled FROM pg_catalog.pg_event_trigger WHERE evtname=?", getName());
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
        }
    }

    @NotNull
    @Override
    public DBSObject getParentObject() {
        return getDatabase();
    }

    @Override
    public DBSTable getTable() {
        // Event triggers belong to databases
        return null;
    }

    @Nullable
    @Override
    @Property(viewable = true, editable = true, updatable = true, length = PropertyLength.MULTILINE, order = 100)
    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }
}
