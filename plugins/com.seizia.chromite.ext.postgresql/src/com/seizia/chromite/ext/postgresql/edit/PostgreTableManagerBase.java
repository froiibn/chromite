/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.ext.postgresql.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.ext.postgresql.model.*;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistActionComment;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLTableManager;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSEntityAssociation;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Postgre table manager
 *
 * 설계: the extra parts of the table's DDL (comments, column storage, owned sequences, triggers, rules, policies, partitions,
 * permissions) each read their own metadata, so each is caught on its own. A part, or a trigger or partition, that can't be
 * read is written as a one-line comment with the reason, and the parts after it follow: the DDL shows what is missing instead of
 * looking complete.
 * The table's trigger list may be older than the server's triggers, so a trigger's definition can fail on its own.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: a trigger whose definition can't be read is a comment in the table's DDL; it was the text "null"
 *   (defect 503, docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-19 Chromite: every extra part that can't be read is a comment and the later parts are still written; one try
 *   around all parts only logged the error and left out the rest of the DDL (defect 508,
 *   docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-19 Chromite: the comment is SQLDatabasePersistActionComment.makeReadErrorComment, shared with the generic table
 *   DDL (defect 511, docs/chromite/table-ddl-read-errors.md).
 * - 2026-12-20 Chromite: the trigger part is {@link #addTriggerActions}, and {@link #OPTION_DDL_SKIP_TRIGGERS} leaves it out, so
 *   the schema DDL writes the triggers after the routines (defect 521, docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-20 Chromite: the rule part is {@link #addRuleActions}, and {@link #OPTION_DDL_SKIP_RULES} leaves it out, so the
 *   schema DDL writes the rules after the routines; a rule that named a later table or a function made the script fail
 *   (defect 525, docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-20 Chromite: the policy part is {@link #addPolicyActions}, and {@link #OPTION_DDL_SKIP_POLICIES} leaves it out, so
 *   the schema DDL writes the policies after the routines; a policy that named a later table, a view or a function made the
 *   script fail. A view's rules have the heading "View Rules", as the view's DDL writes them too (defect 526,
 *   docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-20 Chromite: {@link #OPTION_DDL_SKIP_TRIGGERS} leaves a view's triggers out too; Modify of a view uses it (defect 527,
 *   docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-20 Chromite: the triggers, rules and policies are the table's attached objects
 *   ({@link DBPScriptObject#OPTION_DDL_SKIP_ATTACHED_OBJECTS} leaves them out, {@link #getTableDDL} with
 *   {@link DBPScriptObject#OPTION_DDL_ONLY_ATTACHED_OBJECTS} writes only them), so the DDL of several tables writes them after
 *   all tables and views (defect 529, docs/chromite/table-list-ddl.md).
 * - 2026-12-20 Chromite: the DDL of a table writes {@code ALTER SEQUENCE … OWNED BY} for each sequence a column owns without making
 *   it ({@link PostgreSequence#getSequencesOwnedBy}); the schema DDL lost that ownership (defect 563,
 *   docs/chromite/postgresql-schema-ddl.md).
 * - 2027-01-02 Chromite: a policy without a definition is a read error comment, the other policies are still written (task 1396,
 *   docs/chromite/model-fixes.md "행 보안 정책의 역할").
 * - 2027-01-02 Chromite: {@code FORCE ROW LEVEL SECURITY} is part of the table's DDL (task 1399, docs/chromite/model-fixes.md
 *   "테이블 DDL의 FORCE ROW LEVEL SECURITY").
 */
public abstract class PostgreTableManagerBase extends SQLTableManager<PostgreTableBase, PostgreSchema> {

    // Headings of the extra parts in the DDL; a part that can't be read is named by its heading
    private static final String PART_COLUMN_COMMENTS = "Column comments";
    private static final String PART_CONSTRAINT_COMMENTS = "Constraint comments";
    private static final String PART_COLUMN_STORAGE = "Column storage";
    private static final String PART_OWNED_SEQUENCES = "Owned sequences";
    private static final String PART_TRIGGERS = "Table Triggers";
    private static final String PART_RULES = "Table Rules";
    private static final String PART_VIEW_RULES = "View Rules";
    private static final String PART_POLICIES = "Table Policies";
    private static final String PART_PARTITIONS = "Partitions";
    private static final String PART_PERMISSIONS = "Permissions";

    /**
     * DDL option: leave the triggers out of the table's or view's DDL. The schema DDL writes a table's triggers
     * ({@link #addTriggerActions}) after the routines, as a trigger names its function, which does not exist yet where the table
     * is created. Modify of a view writes the view's statement without its triggers ({@code PostgreViewManager}): they stay on the
     * view it replaces.
     */
    public static final String OPTION_DDL_SKIP_TRIGGERS = "postgresql.ddl.skipTriggers"; //$NON-NLS-1$

    /**
     * DDL option: leave the rules out of the table's or view's DDL. The schema DDL writes them ({@link #addRuleActions}) after
     * the routines, as a rule's actions name other tables, views and functions, which may not exist yet where its table is
     * created.
     */
    public static final String OPTION_DDL_SKIP_RULES = "postgresql.ddl.skipRules"; //$NON-NLS-1$

    /**
     * DDL option: leave the policies out of the table's DDL. The schema DDL writes them ({@link #addPolicyActions}) after the
     * routines, as a policy's expressions name other tables, views and functions, which may not exist yet where its table is
     * created.
     */
    public static final String OPTION_DDL_SKIP_POLICIES = "postgresql.ddl.skipPolicies"; //$NON-NLS-1$

    @Override
    protected void addObjectExtraActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull NestedObjectCommand<PostgreTableBase, PropertyHandler> command, @NotNull Map<String, Object> options) {
        boolean isDDL = CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_SOURCE);
        PostgreTableBase table = command.getObject();
        // Add comments
        String comment;
        if (!table.isPersisted()) {
            Object descProp = command.getProperty(DBConstants.PROP_ID_DESCRIPTION);
            comment = descProp != null ? descProp.toString() : null;
        } else {
            comment = table.getDescription();
        }
        boolean showComments =
            CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS) ||
            CommonUtils.getOption(options, DBPScriptObject.OPTION_OBJECT_SAVE);
        if ((showComments && !CommonUtils.isEmpty(comment)) || command.hasProperty(DBConstants.PROP_ID_DESCRIPTION)) {
            actions.add(new SQLDatabasePersistAction(
                "Comment table",
                "COMMENT ON " + table.getTableTypeName() + " " + table.getFullyQualifiedName(DBPEvaluationContext.DDL) +
                    " IS " + SQLUtils.quoteString(table, CommonUtils.notEmpty(comment))));
        }
        if (isDDL || !table.isPersisted()) {
            // show comment commands for DDL and new objects
            PostgreDataSource dataSource = table.getDataSource();
            boolean addExtraActionComment =
                table.getDataSource().getContainer().getPreferenceStore().getBoolean(ModelPreferences.META_EXTRA_DDL_INFO);
            // Each part reads its own metadata and is caught on its own: a part that can't be read is a comment with the reason
            // in its place, and the parts after it are still written
            if (showComments) {
                // Column comments
                try {
                    boolean hasComments = false;
                    for (PostgreTableColumn column : CommonUtils.safeCollection(table.getAttributes(monitor))) {
                        if (!CommonUtils.isEmpty(column.getDescription())) {
                            if (!hasComments && addExtraActionComment) {
                                actions.add(new SQLDatabasePersistActionComment(dataSource, PART_COLUMN_COMMENTS));
                            }
                            PostgreTableColumnManager.addColumnCommentAction(actions, column);
                            hasComments = true;
                        }
                    }
                } catch (DBException e) {
                    addReadError(actions, dataSource, PART_COLUMN_COMMENTS, e);
                }
            }

            if (showComments && !table.isPartition() && !monitor.isCanceled()) {
                // Constraint comments
                try {
                    boolean hasComments = false;
                    for (PostgreTableConstraintBase constr : CommonUtils.safeCollection(table.getConstraints(monitor))) {
                        if (!CommonUtils.isEmpty(constr.getDescription())) {
                            if (!hasComments && addExtraActionComment) {
                                actions.add(new SQLDatabasePersistActionComment(dataSource, PART_CONSTRAINT_COMMENTS));
                            }
                            PostgreConstraintManager.addConstraintCommentAction(actions, constr);
                            hasComments = true;
                        }
                    }
                    for (DBSEntityAssociation fk : CommonUtils.safeCollection(table.getAssociations(monitor))) {
                        if (fk instanceof PostgreTableForeignKey && !CommonUtils.isEmpty(fk.getDescription())) {
                            if (!hasComments && addExtraActionComment) {
                                actions.add(new SQLDatabasePersistActionComment(dataSource, "Foreign key comments"));
                            }
                            PostgreConstraintManager.addConstraintCommentAction(actions, (PostgreTableForeignKey)fk);
                            hasComments = true;
                        }
                    }
                } catch (DBException e) {
                    addReadError(actions, dataSource, PART_CONSTRAINT_COMMENTS, e);
                }
            }

            // Column storage
            if (!table.isPartition() && !monitor.isCanceled()
                && table.getDataSource().getServerType().supportsAlterStorageStrategy()
                && !table.getDataSource().getServerType().supportsStorageModifier()) {
                try {
                    boolean hasStorage = false;
                    for (PostgreTableColumn column : CommonUtils.safeCollection(table.getAttributes(monitor))) {
                        if (!column.isHidden() && !column.hasDefaultStorage()) {
                            if (!hasStorage && addExtraActionComment) {
                                actions.add(new SQLDatabasePersistActionComment(dataSource, PART_COLUMN_STORAGE));
                            }
                            PostgreTableColumnManager.addColumnStorageAction(actions, column);
                            hasStorage = true;
                        }
                    }
                } catch (DBException e) {
                    addReadError(actions, dataSource, PART_COLUMN_STORAGE, e);
                }
            }

            // Sequences a column owns without making them (OWNED BY): the sequence exists before the table that may use it as
            // a default, and the ownership needs the table, so the table's DDL writes it (pg_dump writes it after the table too)
            if (table instanceof PostgreTable && table.isPersisted() && !monitor.isCanceled()
                && dataSource.getServerType().supportsSequences()) {
                try {
                    Map<PostgreSequence, PostgreTableColumn> ownedSequences = PostgreSequence.getSequencesOwnedBy(monitor, table);
                    if (!ownedSequences.isEmpty() && addExtraActionComment) {
                        actions.add(new SQLDatabasePersistActionComment(dataSource, PART_OWNED_SEQUENCES));
                    }
                    for (Map.Entry<PostgreSequence, PostgreTableColumn> entry : ownedSequences.entrySet()) {
                        actions.add(new SQLDatabasePersistAction(
                            "Set sequence owner",
                            "ALTER SEQUENCE " + entry.getKey().getFullyQualifiedName(DBPEvaluationContext.DDL) +
                                " OWNED BY " + table.getFullyQualifiedName(DBPEvaluationContext.DDL) +
                                "." + DBUtils.getQuotedIdentifier(entry.getValue())));
                    }
                } catch (DBException e) {
                    addReadError(actions, dataSource, PART_OWNED_SEQUENCES, e);
                }
            }

            // Triggers, rules and policies: left out where a list of tables writes them after all its tables and views
            boolean skipAttached = CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_SKIP_ATTACHED_OBJECTS);

            // Triggers
            if (!skipAttached && !CommonUtils.getOption(options, OPTION_DDL_SKIP_TRIGGERS)) {
                addTriggerActions(monitor, table, actions, options, addExtraActionComment);
            }

            // Rules
            if (!skipAttached && !CommonUtils.getOption(options, OPTION_DDL_SKIP_RULES)) {
                addRuleActions(monitor, table, actions, options, addExtraActionComment);
            }

            // Add RLS enable DDL
            if (table instanceof PostgreTable pgTable && pgTable.isHasRowLevelSecurity()) {
                actions.add(new SQLDatabasePersistAction(
                    "Enable row level security",
                    "ALTER TABLE " + table.getFullyQualifiedName(DBPEvaluationContext.DDL)
                        + " ENABLE ROW LEVEL SECURITY"
                ));
            }
            if (table instanceof PostgreTable pgTable && pgTable.isForceRowLevelSecurity()) {
                actions.add(new SQLDatabasePersistAction(
                    "Force row level security",
                    "ALTER TABLE " + table.getFullyQualifiedName(DBPEvaluationContext.DDL)
                        + " FORCE ROW LEVEL SECURITY"
                ));
            }

            // Policies
            if (!skipAttached && !CommonUtils.getOption(options, OPTION_DDL_SKIP_POLICIES)) {
                addPolicyActions(monitor, table, actions, options, addExtraActionComment);
            }

            // Partitions
            if (CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_PARTITIONS)
                && table instanceof PostgreTable
                && !monitor.isCanceled()
            ) {
                try {
                    PostgreTable postgreTable = (PostgreTable) table;
                    List<PostgreTableBase> partitions = postgreTable.getPartitions(monitor);
                    if (postgreTable.hasPartitions() && !CommonUtils.isEmpty(partitions)) {
                        if (addExtraActionComment) {
                            actions.add(new SQLDatabasePersistActionComment(dataSource, PART_PARTITIONS));
                        }
                        for (PostgreTableBase partition : partitions) {
                            try {
                                actions.add(
                                    new SQLDatabasePersistAction("Create partition", partition.getObjectDefinitionText(monitor, options)));
                            } catch (DBException e) {
                                // Each partition reads its own DDL; the reason may not name it
                                addReadError(actions, dataSource, partition.getFullyQualifiedName(DBPEvaluationContext.DDL), e);
                            }
                        }
                    }
                } catch (DBException e) {
                    addReadError(actions, dataSource, PART_PARTITIONS, e);
                }
            }

            if (isDDL && !table.isPartition() && !monitor.isCanceled()) {
                try {
                    PostgreUtils.getObjectGrantPermissionActions(monitor, table, actions, options);
                } catch (DBException e) {
                    addReadError(actions, dataSource, PART_PERMISSIONS, e);
                }
            }
        }
    }

    /**
     * With {@link DBPScriptObject#OPTION_DDL_ONLY_ATTACHED_OBJECTS}: only the parts of the table's DDL that
     * {@link DBPScriptObject#OPTION_DDL_SKIP_ATTACHED_OBJECTS} leaves out, as the table's DDL writes them (for a DDL source or a
     * new table, without the parts the PostgreSQL options leave out): triggers, rules, policies, then those of the partitions
     * the DDL includes.
     */
    @NotNull
    @Override
    public DBEPersistAction[] getTableDDL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull PostgreTableBase table,
        @NotNull Map<String, Object> options
    ) throws DBException {
        if (!CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_ONLY_ATTACHED_OBJECTS)) {
            return super.getTableDDL(monitor, table, options);
        }
        List<DBEPersistAction> actions = new ArrayList<>();
        if (CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_SOURCE) || !table.isPersisted()) {
            PostgreDataSource dataSource = table.getDataSource();
            boolean addHeading = dataSource.getContainer().getPreferenceStore().getBoolean(ModelPreferences.META_EXTRA_DDL_INFO);
            if (!CommonUtils.getOption(options, OPTION_DDL_SKIP_TRIGGERS)) {
                addTriggerActions(monitor, table, actions, options, addHeading);
            }
            if (!CommonUtils.getOption(options, OPTION_DDL_SKIP_RULES)) {
                addRuleActions(monitor, table, actions, options, addHeading);
            }
            if (!CommonUtils.getOption(options, OPTION_DDL_SKIP_POLICIES)) {
                addPolicyActions(monitor, table, actions, options, addHeading);
            }
            if (CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_PARTITIONS)
                && table instanceof PostgreTable postgreTable
                && !monitor.isCanceled()
            ) {
                try {
                    List<PostgreTableBase> partitions = postgreTable.getPartitions(monitor);
                    if (postgreTable.hasPartitions() && !CommonUtils.isEmpty(partitions)) {
                        for (PostgreTableBase partition : partitions) {
                            try {
                                // The partition's DDL with the same option: only its attached objects
                                String partitionDDL = partition.getObjectDefinitionText(monitor, options);
                                if (!CommonUtils.isEmptyTrimmed(partitionDDL)) {
                                    actions.add(new SQLDatabasePersistAction("Create partition objects", partitionDDL));
                                }
                            } catch (DBException e) {
                                addReadError(actions, dataSource, partition.getFullyQualifiedName(DBPEvaluationContext.DDL), e);
                            }
                        }
                    }
                } catch (DBException e) {
                    addReadError(actions, dataSource, PART_PARTITIONS, e);
                }
            }
        }
        return actions.toArray(new DBEPersistAction[0]);
    }

    /**
     * The trigger part of a table's DDL: the heading (with the connection's "extra DDL info" option) and each trigger's
     * definition. A trigger, or the trigger list, that can't be read is the read error comment in its place.
     */
    public static void addTriggerActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull PostgreTableBase table,
        @NotNull List<DBEPersistAction> actions,
        @NotNull Map<String, Object> options,
        boolean addHeading
    ) {
        if (!(table instanceof PostgreTableReal realTable) || table.isPartition() || monitor.isCanceled()) {
            return;
        }
        PostgreDataSource dataSource = table.getDataSource();
        try {
            Collection<PostgreTrigger> triggers = realTable.getTriggers(monitor);
            if (!CommonUtils.isEmpty(triggers)) {
                if (addHeading) {
                    actions.add(new SQLDatabasePersistActionComment(dataSource, PART_TRIGGERS));
                }

                for (PostgreTrigger trigger : triggers) {
                    try {
                        actions.add(new SQLDatabasePersistAction("Create trigger", trigger.getObjectDefinitionText(monitor, options)));
                    } catch (DBException e) {
                        // Each trigger reads its own definition (it may have been dropped or created again elsewhere
                        // since the table's triggers were read); the message names the trigger
                        addReadError(actions, dataSource, null, e);
                    }
                }
            }
        } catch (DBException e) {
            addReadError(actions, dataSource, PART_TRIGGERS, e);
        }
    }

    /**
     * The rule part of a table's or view's DDL ({@link PostgreViewBase#getObjectDefinitionText} writes a view's): the heading
     * (with the connection's "extra DDL info" option) and each rule's definition. The rule list that can't be read is the read
     * error comment in its place.
     */
    public static void addRuleActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull PostgreTableBase table,
        @NotNull List<DBEPersistAction> actions,
        @NotNull Map<String, Object> options,
        boolean addHeading
    ) {
        if (!(table instanceof PostgreTableReal realTable) || table.isPartition() || monitor.isCanceled()) {
            return;
        }
        PostgreDataSource dataSource = table.getDataSource();
        String part = table.isView() ? PART_VIEW_RULES : PART_RULES;
        try {
            Collection<PostgreRule> rules = realTable.getRules(monitor);
            if (!CommonUtils.isEmpty(rules)) {
                if (addHeading) {
                    actions.add(new SQLDatabasePersistActionComment(dataSource, part));
                }

                for (PostgreRule rule : rules) {
                    actions.add(new SQLDatabasePersistAction("Create rule", rule.getObjectDefinitionText(monitor, options)));
                }
            }
        } catch (DBException e) {
            addReadError(actions, dataSource, part, e);
        }
    }

    /**
     * The policy part of a table's DDL: the heading (with the connection's "extra DDL info" option) and each policy's
     * definition. The policy list or a policy that can't be read is the read error comment in its place.
     */
    public static void addPolicyActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull PostgreTableBase table,
        @NotNull List<DBEPersistAction> actions,
        @NotNull Map<String, Object> options,
        boolean addHeading
    ) {
        if (!(table instanceof PostgreTable pgTable)
            || !table.getDataSource().getServerType().supportsRowLevelSecurity()
            || monitor.isCanceled()
        ) {
            return;
        }
        PostgreDataSource dataSource = table.getDataSource();
        try {
            Collection<PostgreTablePolicy> policies = pgTable.getPolicies(monitor);
            if (!CommonUtils.isEmpty(policies)) {
                if (addHeading) {
                    actions.add(new SQLDatabasePersistActionComment(dataSource, PART_POLICIES));
                }
                for (PostgreTablePolicy policy : policies) {
                    try {
                        actions.add(new SQLDatabasePersistAction(
                            "Create policy",
                            policy.getObjectDefinitionText(monitor, options)
                        ));
                    } catch (DBException e) {
                        addReadError(actions, dataSource, PART_POLICIES, e);
                    }
                }
            }
        } catch (DBException e) {
            addReadError(actions, dataSource, PART_POLICIES, e);
        }
    }

    private static void addReadError(
        @NotNull List<DBEPersistAction> actions,
        @NotNull PostgreDataSource dataSource,
        @Nullable String part,
        @NotNull DBException error
    ) {
        log.debug("Can't read " + (part == null ? "a part" : part) + " of the table DDL", error);
        actions.add(SQLDatabasePersistActionComment.makeReadErrorComment(dataSource, part, error));
    }

    @Override
    protected boolean isIncludeIndexInDDL(DBRProgressMonitor monitor, DBSTableIndex index) throws DBException {
        return !((PostgreIndex)index).isPrimaryKeyIndex() && super.isIncludeIndexInDDL(monitor, index);
    }

    @Override
    protected boolean isIncludeDropInDDL(@NotNull PostgreTableBase table) {
        return !table.isPartition();
    }
}
