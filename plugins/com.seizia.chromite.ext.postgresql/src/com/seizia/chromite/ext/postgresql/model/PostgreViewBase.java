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
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.ext.postgresql.edit.PostgreTableColumnManager;
import com.seizia.chromite.ext.postgresql.edit.PostgreTableManagerBase;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.DBObjectNameCaseTransformer;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistActionComment;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import com.seizia.chromite.model.struct.rdb.DBSView;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;


/**
 * PostgreViewBase
 *
 * 설계: the definition read from the server ({@code source}) is kept for the next reads and read again when the DDL generator
 * asks for a refresh ({@link DBPScriptObject#OPTION_REFRESH}). It names the view, so it is also dropped when the view is
 * renamed: Modify reads it without a refresh. It is read by the view's OID: when the server no longer has it (dropped, or
 * created again under a new OID by another connection) the read fails with {@link PostgreUtils#makeDefinitionNotFoundError},
 * the error of the other PostgreSQL objects read by OID, until the view is refreshed.
 * After the view's own statements come its comments, triggers, rules and permissions, as a table's DDL writes them. The rules
 * ({@link PostgreTableManagerBase#addRuleActions}) are written for a DDL source only ({@link DBPScriptObject#OPTION_DDL_SOURCE}:
 * the DDL tab, View DDL, Generate SQL), as the table's are, and not with {@link PostgreTableManagerBase#OPTION_DDL_SKIP_RULES}:
 * the schema DDL writes them at its end, after the objects their actions name. The triggers are left out with
 * {@link PostgreTableManagerBase#OPTION_DDL_SKIP_TRIGGERS}: Modify replaces the view's own statement only, and its triggers
 * stay on the view ({@code CREATE TRIGGER} again fails with "already exists"). The triggers and rules are the view's attached
 * objects: {@link DBPScriptObject#OPTION_DDL_SKIP_ATTACHED_OBJECTS} leaves both out and
 * {@link DBPScriptObject#OPTION_DDL_ONLY_ATTACHED_OBJECTS} writes only them, so the DDL of several tables and views writes them
 * after all of them.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: the definition is dropped on a rename; when it had been read before the rename, Modify wrote
 *   {@code CREATE OR REPLACE VIEW} with the old name, which would have created the view again under that name (defect 473,
 *   docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-19 Chromite: a view the OID no longer finds gives the error of the other PostgreSQL objects (it said "doesn't
 *   exist" of a view that had been created again) (defect 503, docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-20 Chromite: the view's rules are written after its triggers; the DDL tab, View DDL and Generate SQL showed none
 *   (defect 526, docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-20 Chromite: {@link PostgreTableManagerBase#OPTION_DDL_SKIP_TRIGGERS} leaves the triggers out; Modify of a view
 *   with an INSTEAD OF trigger wrote {@code create trigger} again and failed (defect 527, docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-20 Chromite: the triggers and rules are left out or written alone with the attached object options (defect 529,
 *   docs/chromite/table-list-ddl.md).
 */
public abstract class PostgreViewBase extends PostgreTableReal implements DBSView {

    private String source;

    public PostgreViewBase(PostgreSchema catalog)
    {
        super(catalog);
    }

    public PostgreViewBase(
        PostgreSchema catalog,
        ResultSet dbResult)
    {
        super(catalog, dbResult);
    }

    @NotNull
    @Property(viewable = true, editable = true, valueTransformer = DBObjectNameCaseTransformer.class, order = 1)
    @Override
    public String getName()
    {
        return super.getName();
    }

    @Override
    public void setName(@NotNull String name) {
        super.setName(name);
        if (isPersisted()) {
            // The definition read from the server names the view: after a rename it is read again under the new name
            source = null;
        }
    }

    @Override
    public boolean isView()
    {
        return true;
    }

    @Override
    public Collection<? extends DBSTableIndex> getIndexes(@NotNull DBRProgressMonitor monitor) throws DBException {
        return null;
    }

    public String getSource() {
        return source;
    }

    @NotNull
    @Override
    @Property(hidden = true, editable = true, updatable = true, order = -1)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException
    {
        if (CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_ONLY_ATTACHED_OBJECTS)) {
            // Only the triggers and rules, as the view's DDL writes them
            List<DBEPersistAction> attachedActions = new ArrayList<>();
            if (isPersisted()) {
                addAttachedObjectActions(monitor, attachedActions, options);
            }
            return attachedActions.isEmpty() ? "" : SQLUtils.generateScript(
                getDataSource(), attachedActions.toArray(new DBEPersistAction[0]), false);
        }
        boolean needRefresh = false;
        if (options != null) {
            needRefresh = CommonUtils.toBoolean(options.get(DBPScriptObject.OPTION_REFRESH));
        }

        if (source == null || needRefresh) {
            if (isPersisted()) {
                source = getDataSource().getServerType().readViewDDL(monitor, this);
                if (source == null) {
                    try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read view definition")) {

                        String definition = fetchViewQueryResultIfItNull(session);
                        source = PostgreUtils.getViewDDL(monitor, this, definition, options);
                        String extDefinition = readExtraDefinition(session, options);
                        if (extDefinition != null) {
                            this.source += "\n" + extDefinition;
                        }
                    } catch (SQLException e) {
                        throw new DBException("Error reading view definition: " + e.getMessage(), e);
                    }
                }
            } else {
                source = "";
            }
        }

        List<DBEPersistAction> actions = new ArrayList<>();
        if (CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS)) {
            if (getDescription() != null) {
                actions.add(
                    new SQLDatabasePersistAction("Comment",
                        "COMMENT ON " + getTableTypeName() + " " + getFullyQualifiedName(DBPEvaluationContext.DDL) + " IS " + SQLUtils.quoteString(this, getDescription())));
            }

            for (PostgreTableColumn column : CommonUtils.safeCollection(getAttributes(monitor))) {
                if (!CommonUtils.isEmpty(column.getDescription())) {
                    PostgreTableColumnManager.addColumnCommentAction(actions, column);
                }
            }

        }
        if (isPersisted() && !CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_SKIP_ATTACHED_OBJECTS)) {
            addAttachedObjectActions(monitor, actions, options);
        }
        if (isPersisted() && CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_PERMISSIONS)) {
            PostgreUtils.getObjectGrantPermissionActions(monitor, this, actions, options);
        }

        StringBuilder ddl = new StringBuilder(source);
        if (!actions.isEmpty()) {
            ddl.append("\n\n").append(SQLUtils.generateScript(
                getDataSource(), actions.toArray(new DBEPersistAction[0]), false));
        }

        return ddl.toString();
    }

    /**
     * The view's attached objects in its DDL: its triggers (without {@link PostgreTableManagerBase#OPTION_DDL_SKIP_TRIGGERS}),
     * then its rules (for a DDL source, without {@link PostgreTableManagerBase#OPTION_DDL_SKIP_RULES}).
     */
    private void addAttachedObjectActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull List<DBEPersistAction> actions,
        @NotNull Map<String, Object> options
    ) throws DBException {
        Collection<PostgreTrigger> triggers = CommonUtils.getOption(options, PostgreTableManagerBase.OPTION_DDL_SKIP_TRIGGERS)
            ? List.of() : getTriggers(monitor);
        if (!CommonUtils.isEmpty(triggers)) {
            if (getDataSource().getContainer().getPreferenceStore().getBoolean(ModelPreferences.META_EXTRA_DDL_INFO)) {
                actions.add(new SQLDatabasePersistActionComment(getDataSource(), "View Triggers"));
            }
            for (PostgreTrigger trigger : triggers) {
                actions.add(new SQLDatabasePersistAction("Create trigger", trigger.getObjectDefinitionText(monitor, options)));
            }
        }
        if (CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_SOURCE)
            && !CommonUtils.getOption(options, PostgreTableManagerBase.OPTION_DDL_SKIP_RULES)) {
            PostgreTableManagerBase.addRuleActions(monitor, this, actions, options,
                getDataSource().getContainer().getPreferenceStore().getBoolean(ModelPreferences.META_EXTRA_DDL_INFO));
        }
    }

    private String fetchViewQueryResultIfItNull(JDBCSession session) throws SQLException, DBException {
        // Do not use view id as a parameter. For some reason it doesn't work for Redshift
        String definition = JDBCUtils.queryString(session, "SELECT pg_get_viewdef(" + getObjectId() + ", true)");
        if (definition == null) {
            // The view was dropped, or dropped and created again under a new OID, since it was read
            throw PostgreUtils.makeDefinitionNotFoundError(this);
        }
        return definition;
    }

    protected String readExtraDefinition(JDBCSession session, Map<String, Object> options) throws DBException {
        return null;
    }

    @Override
    public void setObjectDefinitionText(String sourceText) {
        this.source = sourceText;
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        this.source = null;
        return super.refreshObject(monitor);
    }
}
