/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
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
package com.seizia.chromite.ext.oracle.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.oracle.model.OracleObjectStatus;
import com.seizia.chromite.ext.oracle.model.OracleTableBase;
import com.seizia.chromite.ext.oracle.model.OracleTableColumn;
import com.seizia.chromite.ext.oracle.model.OracleTableConstraint;
import com.seizia.chromite.ext.oracle.model.OracleTableConstraintColumn;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.DBECommandAbstract;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLConstraintManager;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Map;

/**
 * Oracle constraint manager
 *
 * 설계: Oracle의 열은 기본 키에 들어 있기만 해도 NOT NULL이고, 키를 지우면 그 NOT NULL도 없어진다. 디자이너가 저장할 때는 화면에 보이는 대로
 * 남도록 키를 지운 뒤 열에 NOT NULL을 다시 건다. 그 밖의 호출(스키마 비교, 탐색기의 삭제)은 키만 지운다: 비교는 원본의 열에 맞춰 스스로 건다.
 *
 * 변경 이력:
 * - 2027-01-02 디자이너에서 키를 지우면 열이 말없이 NULL 허용이 되던 것을 고침({@link #addObjectDeleteActions}) (작업 1469,
 *   docs/chromite/swing-table-designer.md "Oracle의 기본 키와 NOT NULL")
 */
public class OracleConstraintManager extends SQLConstraintManager<OracleTableConstraint, OracleTableBase> {

    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, OracleTableConstraint> getObjectsCache(OracleTableConstraint object)
    {
        return object.getParentObject().getSchema().getConstraintCache();
    }

    @Override
    protected OracleTableConstraint createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull final Object container,
        @Nullable Object from,
        @NotNull Map<String, Object> options
    ) {
        OracleTableBase table = (OracleTableBase) container;

        return new OracleTableConstraint(
            table,
            "",
            DBSEntityConstraintType.UNIQUE_KEY,
            null,
            OracleObjectStatus.ENABLED);
    }

    @Override
    protected String getDropConstraintPattern(OracleTableConstraint constraint)
    {
        String clause = "CONSTRAINT"; //$NON-NLS-1$;

        String tableType = constraint.getTable().isView() ? "VIEW" : "TABLE";

        return "ALTER " + tableType + " " + PATTERN_ITEM_TABLE + " DROP " + clause + " " + PATTERN_ITEM_CONSTRAINT; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    @Override
    protected void addObjectCreateActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions,
                                          @NotNull ObjectCreateCommand command, @NotNull Map<String, Object> options)
    {
    	OracleTableConstraint constraint = command.getObject();
        boolean isView = constraint.getTable().isView();
        String tableType = isView ? "VIEW" : "TABLE";
    	OracleTableBase table = constraint.getTable();
        actions.add(
                new SQLDatabasePersistAction(
                    ModelMessages.model_jdbc_create_new_constraint,
                    "ALTER " + tableType + " " + table.getFullyQualifiedName(DBPEvaluationContext.DDL) +
                        "\nADD " + getNestedDeclaration(monitor, table, command, options) +
                    " "  + (!isView && constraint.getStatus() == OracleObjectStatus.ENABLED ? "ENABLE" : "DISABLE" ) +
                    (isView ? " NOVALIDATE" : "")
                	));
    }

    @Override
    protected void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) {
        super.addObjectDeleteActions(monitor, executionContext, actions, command, options);
        OracleTableConstraint key = command.getObject();
        if (key.getConstraintType() != DBSEntityConstraintType.PRIMARY_KEY || !CommonUtils.getOption(options, DBPScriptObject.OPTION_OBJECT_SAVE)) {
            return;
        }
        try {
            OracleTableBase table = key.getTable();
            List<OracleTableColumn> columns = CommonUtils.safeList(table.getAttributes(monitor));
            for (OracleTableConstraintColumn keyColumn : CommonUtils.safeCollection(key.getAttributeReferences(monitor))) {
                OracleTableColumn column = keyColumn.getAttribute();
                // Not for a column that goes too or gets its NOT NULL from the new key
                if (!columns.contains(column) || !column.isRequired() || isInPrimaryKey(monitor, column)) {
                    continue;
                }
                OracleTableColumn.OwnNotNull own = column.getOwnNotNull(monitor);
                if (own == null || !own.enabled()) {
                    actions.add(new SQLDatabasePersistAction(
                        "Keep NOT NULL", //$NON-NLS-1$
                        "ALTER TABLE " + table.getFullyQualifiedName(DBPEvaluationContext.DDL) + " MODIFY " + //$NON-NLS-1$ //$NON-NLS-2$
                            (own == null ? DBUtils.getQuotedIdentifier(column) + " NOT NULL" : //$NON-NLS-1$
                                "CONSTRAINT " + DBUtils.getQuotedIdentifier(column.getDataSource(), own.name()) + " ENABLE"))); //$NON-NLS-1$ //$NON-NLS-2$
                }
            }
        } catch (DBException e) {
            throw ColumnsReadException.carry(ColumnsReadException.COLUMNS, key, e);
        }
    }

    /**
     * Whether the primary key has the column: the new one if the same save changes the key, none if it drops the key.
     */
    static boolean isInPrimaryKey(@NotNull DBRProgressMonitor monitor, @NotNull OracleTableColumn column) throws DBException {
        for (OracleTableConstraint constraint : CommonUtils.safeCollection(column.getTable().getConstraints(monitor))) {
            if (constraint.getConstraintType() == DBSEntityConstraintType.PRIMARY_KEY
                && CommonUtils.safeCollection(constraint.getAttributeReferences(monitor)).stream().anyMatch(ref -> ref.getAttribute() == column)
            ) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected void appendConstraintDefinition(@NotNull StringBuilder decl, @NotNull DBECommandAbstract<OracleTableConstraint> command) {
        if (command.getObject().getConstraintType() == DBSEntityConstraintType.CHECK) {
            decl.append(" (").append((command.getObject()).getSearchCondition()).append(")");
        } else {
            super.appendConstraintDefinition(decl, command);
        }
    }
}
