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
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.IPropertyValueTransformer;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.format.SQLFormatUtils;
import com.seizia.chromite.model.struct.DBSActionTiming;
import com.seizia.chromite.model.struct.DBSEntityElement;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectState;
import com.seizia.chromite.model.struct.rdb.DBSManipulationType;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * PostgreTrigger
 *
 * 설계: the definition read from the server ({@code pg_get_triggerdef}) is kept for the next reads, but it names the trigger,
 * its table and the table's schema: it is dropped when the trigger is renamed and read again when the DDL generator asks for
 * a refresh ({@link DBPScriptObject#OPTION_REFRESH}, as views do), so the DDL tab, the table's DDL and Modify write the
 * server's current names. The DDL (DDL tab, table DDL) ends with the firing state when it is not origin
 * ({@link #getEnabledStateDDL}): {@code pg_get_triggerdef} does not write it and a created trigger fires on origin. The state
 * and the comment are read again with the definition, so the DDL and Modify write the server's current ones. The definition is
 * read by the trigger's OID: when the server no longer has it (dropped, or created again under a new OID by another connection)
 * the read fails with {@link PostgreUtils#makeDefinitionNotFoundError} until the trigger is refreshed, which reads it by name.
 * The firing state alone ({@link #refreshObjectState}) is read by the table and name too.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: the definition is dropped on a rename and read again on a refresh; it was kept from the first read,
 *   so after a rename of the trigger or its table the DDL tab showed the old names and Modify dropped the trigger and created
 *   it again under the old name (defect 473, docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-19 Chromite: the DDL ends with the firing state ({@link #getEnabledStateDDL}, also used by the Modify script),
 *   and a refresh reads the state and the comment with the definition; a disabled trigger's DDL and Modify created it enabled
 *   (defect 478, docs/chromite/swing-source-editor.md).
 * - 2026-12-19 Chromite: a definition the OID no longer finds is an error; the missing row became the text "null" in the DDL
 *   tab and the table's DDL, and Modify's script only dropped the trigger (defect 503, docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-19 Chromite: {@link #refreshObjectState} reads the state by the table and name; by the old OID the state of a
 *   trigger created again by another connection became null (defect 509, docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-20 Chromite: the ';' after the body before the comment and the state statements comes from
 *   {@code SQLUtils.getStatementEnd}: a body that ends with a comment got the ';' in the comment, and one that ends with ';'
 *   got a second one (defect 519, docs/chromite/table-ddl-read-errors.md).
 */
public class PostgreTrigger extends PostgreTriggerBase implements DBSEntityElement
{
    private static final Log log = Log.getLog(PostgreTrigger.class);

    /* Bits within tgtype */
    private static final int TRIGGER_TYPE_ROW        = (1 << 0);
    private static final int TRIGGER_TYPE_BEFORE     = (1 << 1);
    private static final int TRIGGER_TYPE_INSERT     = (1 << 2);
    private static final int TRIGGER_TYPE_DELETE     = (1 << 3);
    private static final int TRIGGER_TYPE_UPDATE     = (1 << 4);
    private static final int TRIGGER_TYPE_TRUNCATE   = (1 << 5);
    private static final int TRIGGER_TYPE_INSTEAD    = (1 << 6);

    private PostgreTableReal table;
    private long objectId;
    private String enabledState;
    private String whenExpression;
    private long functionSchemaId;
    private long functionId;
    private DBSActionTiming actionTiming;
    private DBSManipulationType[] manipulationTypes;
    private PostgreTriggerType type;
    private PostgreTableColumn[] columnRefs;
    protected String description;
    private String body;

    public PostgreTrigger(
        @NotNull DBRProgressMonitor monitor,
        @NotNull PostgreTableReal table,
        @NotNull String triggerName,
        @NotNull ResultSet dbResult) throws DBException {
        super(table.getDatabase(), triggerName, true);
        this.table = table;
        this.objectId = JDBCUtils.safeGetLong(dbResult, "oid");
        this.enabledState = JDBCUtils.safeGetString(dbResult, "tgenabled");
        this.whenExpression = JDBCUtils.safeGetString(dbResult, "tgqual");

        // Get procedure
        this.functionSchemaId = JDBCUtils.safeGetLong(dbResult, "func_schema_id");
        this.functionId = JDBCUtils.safeGetLong(dbResult, "tgfoid");

        // Parse trigger type bits
        int tgType = JDBCUtils.safeGetInt(dbResult, "tgtype");
        if (CommonUtils.isBitSet(tgType, TRIGGER_TYPE_BEFORE)) {
            actionTiming = DBSActionTiming.BEFORE;
        } else if (CommonUtils.isBitSet(tgType, TRIGGER_TYPE_INSTEAD)) {
            actionTiming = DBSActionTiming.INSTEAD;
        } else {
            actionTiming = DBSActionTiming.AFTER;
        }
        List<DBSManipulationType> mt = new ArrayList<>(1);
        if (CommonUtils.isBitSet(tgType, TRIGGER_TYPE_INSERT)) {
            mt.add(DBSManipulationType.INSERT);
        }
        if (CommonUtils.isBitSet(tgType, TRIGGER_TYPE_DELETE)) {
            mt.add(DBSManipulationType.DELETE);
        }
        if (CommonUtils.isBitSet(tgType, TRIGGER_TYPE_UPDATE)) {
            mt.add(DBSManipulationType.UPDATE);
        }
        if (CommonUtils.isBitSet(tgType, TRIGGER_TYPE_TRUNCATE)) {
            mt.add(DBSManipulationType.TRUNCATE);
        }
        this.manipulationTypes = mt.toArray(new DBSManipulationType[0]);

        if (CommonUtils.isBitSet(tgType, TRIGGER_TYPE_ROW)) {
            type = PostgreTriggerType.ROW;
        } else {
            type = PostgreTriggerType.STATEMENT;
        }

        Object attrNumbersObject = JDBCUtils.safeGetObject(dbResult, "tgattr");
        if (attrNumbersObject != null) {
            int[] attrNumbers = PostgreUtils.getIntVector(attrNumbersObject, getDataSource());
            if (attrNumbers != null) {
                int attrCount = attrNumbers.length;
                columnRefs = new PostgreTableColumn[attrCount];
                for (int i = 0; i < attrCount; i++) {
                    int colNumber = attrNumbers[i];
                    final PostgreTableColumn attr = PostgreUtils.getAttributeByNum(getTable().getAttributes(monitor), colNumber);
                    if (attr == null) {
                        log.warn("Bad trigger attribute ref index: " + colNumber);
                        continue;
                    }
                    columnRefs[i] = attr;
                }
            }
        }

        this.description = JDBCUtils.safeGetString(dbResult, "description");
    }

    public PostgreTrigger(@NotNull PostgreTableReal parent, @NotNull String name) {
        super(parent.getDatabase(), name, false);
        this.table = parent;
        this.name = name;
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 1)
    public String getName() {
        return name;
    }

    public void setName(@NotNull String name) {
        this.name = name;
        if (isPersisted()) {
            // The definition read from the server names the trigger: after a rename it is read again under the new name
            body = null;
        }
    }

    @Property(viewable = true, order = 2)
    public DBSActionTiming getActionTiming() {
        return actionTiming;
    }

    @Property(viewable = true, order = 3)
    public DBSManipulationType[] getManipulationTypes() {
        return manipulationTypes;
    }

    @Property(viewable = true, order = 4)
    public PostgreTriggerType getType() {
        return type;
    }

    @Property(viewable = true, order = 5, valueRenderer = ColumnNameTransformer.class)
    public PostgreTableColumn[] getColumnRefs() {
        return columnRefs;
    }

    @Property(viewable = true, order = 6)
    public String getEnabledState() {
        return enabledState;
    }

    @Override
    public PostgreTableBase getTable()
    {
        return table;
    }

    @Override
    @Property(viewable = true, order = 10)
    public long getObjectId() {
        return objectId;
    }

    @Property(viewable = true, order = 11)
    public String getWhenExpression()
    {
        return whenExpression;
    }

    @Override
    @Property(viewable = true, order = 12)
    public PostgreProcedure getFunction(DBRProgressMonitor monitor) throws DBException {
        if (functionId == 0) {
            return null;
        }
        return getDatabase().getProcedure(monitor, functionSchemaId, functionId);
    }

    public void setFunction(PostgreProcedure function) {
        if (function == null){
            this.functionId = 0;
            this.functionSchemaId = 0;
        } else{
            this.functionId = function.getObjectId();
            this.functionSchemaId = function.getSchema().getObjectId();
        }
    }

    @Property(viewable = true, editable = true, updatable = true, length = PropertyLength.MULTILINE, order = 100)
    @Nullable
    @Override
    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    @NotNull
    @Override
    public PostgreTableReal getParentObject()
    {
        return table;
    }

    @NotNull
    @Override
    public PostgreDataSource getDataSource()
    {
        return table.getDataSource();
    }

    @NotNull
    @Override
    public PostgreDatabase getDatabase() {
        return table.getDatabase();
    }

    @NotNull
    @Property(hidden = true, editable = true, updatable = true, order = -1)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        StringBuilder ddl = new StringBuilder();
        // A refresh (the DDL generator and Modify ask for one) reads the server's current definition: a rename of the table or
        // an ALTER since the last read changed the names in it. The firing state and the comment are read with it: the DDL and
        // the Modify script write them after the definition, and another session may have changed them since the list was read
        if (CommonUtils.isEmpty(body) || isPersisted() && CommonUtils.getOption(options, DBPScriptObject.OPTION_REFRESH)) {
            if (isPersisted()) {
                try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read trigger definition");
                     JDBCPreparedStatement dbStat = session.prepareStatement(
                         "SELECT pg_catalog.pg_get_triggerdef(t.oid) AS definition,t.tgenabled,d.description" +
                         "\nFROM pg_catalog.pg_trigger t" +
                         "\nLEFT OUTER JOIN pg_catalog.pg_description d ON d.objoid=t.oid AND d.objsubid=0" +
                         "\nWHERE t.oid=?")) {
                    dbStat.setLong(1, objectId);
                    body = null;
                    try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                        if (dbResult.next()) {
                            body = JDBCUtils.safeGetString(dbResult, "definition");
                            enabledState = JDBCUtils.safeGetString(dbResult, "tgenabled");
                            description = JDBCUtils.safeGetString(dbResult, "description");
                        }
                    }
                    // No row: the trigger was dropped, or dropped and created again under a new OID, since it was read
                    if (body == null) {
                        throw PostgreUtils.makeDefinitionNotFoundError(this);
                    }
                    body = SQLFormatUtils.formatSQL(getDataSource(), body);
                } catch (SQLException e) {
                    throw new DBDatabaseException(e, getDataSource());
                }
            } else {
                body = "CREATE TRIGGER " + DBUtils.getQuotedIdentifier(this)
                    + "\n    AFTER INSERT"
                    + "\n    ON " + table.getFullyQualifiedName(DBPEvaluationContext.DDL)
                    + "\n    FOR EACH ROW"
                    + "\n    EXECUTE PROCEDURE " + getFunction(monitor).getFullyQualifiedName(DBPEvaluationContext.DDL) + "();\n";
            }
        }

        ddl.append(body);
        // The delimiter after each statement as the script parser reads it: none after one that has it, and after a comment's line,
        // not into the comment, when the body ends with a comment
        SQLDialect dialect = getDataSource().getSQLDialect();
        if (!CommonUtils.isEmpty(getDescription()) && CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS)) {
            ddl.append(SQLUtils.getStatementEnd(dialect, ddl.toString(), SQLConstants.DEFAULT_STATEMENT_DELIMITER, "\n"))
                .append("\n\nCOMMENT ON TRIGGER ").append(DBUtils.getQuotedIdentifier(this))
                .append(" ON ").append(getTable().getFullyQualifiedName(DBPEvaluationContext.DDL))
                .append(" IS ")
                .append(SQLUtils.quoteString(this, getDescription())).append(";");
        }
        // The DDL creates the trigger on origin: a disabled, replica or always trigger needs its state after it. The body
        // itself stays the CREATE statement alone (Modify writes its script from the body)
        String enabledStateDDL = getEnabledStateDDL();
        if (enabledStateDDL != null && CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_SOURCE)) {
            ddl.append(SQLUtils.getStatementEnd(dialect, ddl.toString(), SQLConstants.DEFAULT_STATEMENT_DELIMITER, "\n"));
            ddl.append("\n\n").append(enabledStateDDL).append(";");
        }

        return ddl.toString();
    }

    /**
     * {@code ALTER TABLE … DISABLE TRIGGER} (or {@code ENABLE REPLICA}/{@code ENABLE ALWAYS}) that gives the trigger its firing
     * state after a {@code CREATE TRIGGER}; null when it fires on origin, as a created trigger does.
     */
    @Nullable
    public String getEnabledStateDDL() {
        String clause = getEnabledStateClause();
        if (clause == null) {
            return null;
        }
        return "ALTER TABLE " + getTable().getFullyQualifiedName(DBPEvaluationContext.DDL) + " " + clause + " TRIGGER "
            + DBUtils.getQuotedIdentifier(this);
    }

    @Override
    public void setObjectDefinitionText(String sourceText) {
        this.body = sourceText;
    }

    public String getBody() {
        return body;
    }

    @Nullable
    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        PostgreTableReal.TriggerCache triggerCache = getParentObject().getTriggerCache();
        if (triggerCache != null) {
            return triggerCache.refreshObject(monitor, getParentObject(), this);
        }
        return null;
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        return DBUtils.getFullQualifiedName(getDataSource(),
                getParentObject(),
                this);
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
                // By the table and name, as the trigger cache reads it again: the OID changes when the trigger is created again
                enabledState = JDBCUtils.queryString(session,
                    "SELECT tgenabled FROM pg_catalog.pg_trigger WHERE tgrelid=? AND tgname=?", table.getObjectId(), getName());
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
        }

    }

    @Override
    public String toString() {
        return getFullyQualifiedName(DBPEvaluationContext.UI);
    }

    public static class ColumnNameTransformer implements IPropertyValueTransformer {
        @Nullable
        @Override
        public Object transform(@NotNull Object object, @Nullable Object value) throws IllegalArgumentException {
            if (value instanceof PostgreTableColumn[]) {
                StringBuilder sb = new StringBuilder();
                for (PostgreTableColumn col : (PostgreTableColumn[])value) {
                    if (sb.length() > 0) sb.append(", ");
                    sb.append(col.getName());
                }
                return sb.toString();
            }
            return value;
        }
    }

}
