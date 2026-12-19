/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
package com.seizia.chromite.ext.postgresql.edit;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.ext.postgresql.model.*;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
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

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Postgre table manager
 *
 * 설계: the table's DDL lists its triggers from the table's trigger list, which may be older than the server's triggers. A trigger
 * whose definition can't be read is written as a comment with the reason, and the rest of the DDL follows.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: a trigger whose definition can't be read is a comment in the table's DDL; it was the text "null"
 *   (defect 503, docs/chromite/postgresql-ddl-after-rename.md).
 */
public abstract class PostgreTableManagerBase extends SQLTableManager<PostgreTableBase, PostgreSchema> {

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
            try {
                if (showComments) {
                    // Column comments
                    boolean hasComments = false;
                    for (PostgreTableColumn column : CommonUtils.safeCollection(table.getAttributes(monitor))) {
                        if (!CommonUtils.isEmpty(column.getDescription())) {
                            if (!hasComments && addExtraActionComment) {
                                actions.add(new SQLDatabasePersistActionComment(dataSource, "Column comments"));
                            }
                            PostgreTableColumnManager.addColumnCommentAction(actions, column);
                            hasComments = true;
                        }
                    }
                }

                if (showComments && !table.isPartition() && !monitor.isCanceled()) {
                    // Constraint comments
                    boolean hasComments = false;
                    for (PostgreTableConstraintBase constr : CommonUtils.safeCollection(table.getConstraints(monitor))) {
                        if (!CommonUtils.isEmpty(constr.getDescription())) {
                            if (!hasComments && addExtraActionComment) {
                                actions.add(new SQLDatabasePersistActionComment(dataSource, "Constraint comments"));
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
                }

                // Column storage
                if (!table.isPartition() && !monitor.isCanceled()
                    && table.getDataSource().getServerType().supportsAlterStorageStrategy()
                    && !table.getDataSource().getServerType().supportsStorageModifier()) {
                    boolean hasStorage = false;
                    for (PostgreTableColumn column : CommonUtils.safeCollection(table.getAttributes(monitor))) {
                        if (!column.isHidden() && !column.hasDefaultStorage()) {
                            if (!hasStorage && addExtraActionComment) {
                                actions.add(new SQLDatabasePersistActionComment(dataSource, "Column storage"));
                            }
                            PostgreTableColumnManager.addColumnStorageAction(actions, column);
                            hasStorage = true;
                        }
                    }
                }

                // Triggers
                if (table instanceof PostgreTableReal && !table.isPartition() && !monitor.isCanceled()) {
                    Collection<PostgreTrigger> triggers = ((PostgreTableReal) table).getTriggers(monitor);
                    if (!CommonUtils.isEmpty(triggers)) {
                        if (addExtraActionComment) {
                            actions.add(new SQLDatabasePersistActionComment(dataSource, "Table Triggers"));
                        }

                        for (PostgreTrigger trigger : triggers) {
                            try {
                                actions.add(new SQLDatabasePersistAction("Create trigger", trigger.getObjectDefinitionText(monitor, options)));
                            } catch (DBException e) {
                                // A trigger whose definition can't be read (dropped or created again elsewhere since the table's
                                // triggers were read) is a one-line comment with the reason in its place: thrown on, the error
                                // would only be logged below and the rest of the table's DDL left out
                                actions.add(new SQLDatabasePersistActionComment(dataSource,
                                    CommonUtils.notEmpty(e.getMessage()).replaceAll("\\s*\\R\\s*", " ")));
                            }
                        }
                    }
                }

                // Rules
                if (table instanceof PostgreTableReal && !table.isPartition() && !monitor.isCanceled()) {
                    Collection<PostgreRule> rules = ((PostgreTableReal) table).getRules(monitor);
                    if (!CommonUtils.isEmpty(rules)) {
                        if (addExtraActionComment) {
                            actions.add(new SQLDatabasePersistActionComment(dataSource, "Table Rules"));
                        }

                        for (PostgreRule rule : rules) {
                            actions.add(new SQLDatabasePersistAction("Create rule", rule.getObjectDefinitionText(monitor, options)));
                        }
                    }
                }

                // Add RLS enable DDL
                if (table instanceof PostgreTable pgTable && pgTable.isHasRowLevelSecurity()) {
                    actions.add(new SQLDatabasePersistAction(
                        "Enable row level security",
                        "ALTER TABLE " + table.getFullyQualifiedName(DBPEvaluationContext.DDL)
                            + " ENABLE ROW LEVEL SECURITY"
                    ));
                }

                // Add policy DDL
                if (table instanceof PostgreTable pgTable
                    && table.getDataSource().getServerType().supportsRowLevelSecurity()
                    && !monitor.isCanceled()
                ) {
                    Collection<PostgreTablePolicy> policies = pgTable.getPolicies(monitor);
                    if (!CommonUtils.isEmpty(policies)) {
                        if (addExtraActionComment) {
                            actions.add(new SQLDatabasePersistActionComment(dataSource, "Table Policies"));
                        }
                        for (PostgreTablePolicy policy : policies) {
                            actions.add(new SQLDatabasePersistAction(
                                "Create policy",
                                policy.getObjectDefinitionText(monitor, options)
                            ));
                        }
                    }
                }

                // Partitions
                if (CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_PARTITIONS)
                    && table instanceof PostgreTable
                    && !monitor.isCanceled()
                ) {
                    PostgreTable postgreTable = (PostgreTable) table;
                    List<PostgreTableBase> partitions = postgreTable.getPartitions(monitor);
                    if (postgreTable.hasPartitions() && !CommonUtils.isEmpty(partitions)) {
                        if (addExtraActionComment) {
                            actions.add(new SQLDatabasePersistActionComment(dataSource, "Partitions"));
                        }
                        for (PostgreTableBase partition : partitions) {
                            actions.add(
                                new SQLDatabasePersistAction("Create partition", partition.getObjectDefinitionText(monitor, options)));
                        }
                    }
                }

                if (isDDL && !table.isPartition() && !monitor.isCanceled()) {
                    PostgreUtils.getObjectGrantPermissionActions(monitor, table, actions, options);
                }
            } catch (DBException e) {
                log.error(e);
            }
        }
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
