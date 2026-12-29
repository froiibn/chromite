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
package com.seizia.chromite.ext.mssql.edit;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.ext.mssql.model.*;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBEObjectRenamer;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistActionComment;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLTableManager;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSEntityAssociation;
import com.seizia.chromite.model.struct.DBSEntityConstraint;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * SQLServer table manager
 *
 * 변경 이력:
 * - 2026-11-09 Chromite: {@code sp_rename}의 옛 이름(스키마까지 붙인 이름)을 문자열로 따옴표 처리. 전에는 {@code N'…'} 안에 그대로 넣어
 *   이름에 {@code '}가 있으면 문장이 깨졌다 (docs/chromite/swing-table-designer.md "sp_rename의 옛 이름")
 * - 2026-12-20 Chromite: 저장된 테이블의 DDL이 주석을 쓰라고 하면({@code OPTION_INCLUDE_COMMENTS}) 테이블과 열의 설명(MS_Description)을 씀.
 *   전에는 딸린 개체(전체 DDL)를 켤 때만 확장 속성으로 썼고, 그때는 설명을 한 번만 쓰도록 확장 속성에서 뺀다 (결함 574,
 *   docs/chromite/mssql-schema-ddl.md "설명")
 * - 2026-12-20 Chromite: 그때 {@code CREATE TABLE} 안에 선언한 기본 키·고유 키·외래 키의 설명도 씀({@link #getConstraintCommentStatements}).
 *   검사 제약 조건과 인덱스는 따로 선 문장이라 그 관리자가 문장 뒤에 쓴다 (결함 580, docs/chromite/mssql-schema-ddl.md "설명")
 * - 2026-12-20 Chromite: 열 선언이 이름을 붙인 기본값 제약 조건의 설명과, 키가 만드는 인덱스의 설명(인덱스의 것, 키 설명 다음)도 씀. 그 인덱스는
 *   테이블 DDL에 {@code CREATE INDEX}가 없어 설명이 빠졌다 (결함 589, docs/chromite/mssql-schema-ddl.md "설명")
 * - 2026-12-28 Chromite: sp_rename의 새 이름을 대괄호로 싸서 치면 벗겨서 넘김. 대괄호까지 이름이 되어 모델의 이름과 달랐다 (작업 869,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2026-12-29 Chromite: 이름을 바꿀 때 옛 이름을 서버의 이름으로 쌈. 따옴표로 싸인 것처럼 보이는 이름은 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 */
public abstract class SQLServerBaseTableManager<OBJECT extends SQLServerTableBase> extends SQLTableManager<OBJECT, SQLServerSchema> implements DBEObjectRenamer<OBJECT> {

    @Override
    public DBSObjectCache<SQLServerSchema, OBJECT> getObjectsCache(OBJECT object) {
        return (DBSObjectCache) object.getSchema().getTableCache();
    }

    @Override
    protected void addObjectExtraActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actionList, @NotNull NestedObjectCommand<OBJECT, PropertyHandler> command, @NotNull Map<String, Object> options) throws DBException {
        final OBJECT table = command.getObject();
        if (command.hasProperty(DBConstants.PROP_ID_DESCRIPTION)) {
            final String description = CommonUtils.toString(command.getProperty(DBConstants.PROP_ID_DESCRIPTION), null);
            boolean commentSet = SQLServerUtils.isCommentSet(
                monitor,
                table.getDatabase(),
                SQLServerObjectClass.OBJECT_OR_COLUMN,
                table.getObjectId(),
                0);
            if (!CommonUtils.isEmpty(description) || commentSet) {
                actionList.add(
                    new SQLDatabasePersistAction(
                        "Set table comment",
                        SQLServerUtils.getCommentStatement(table.getDatabase(), description, commentSet,
                            table.getSchema().getName(), table.isView() ? "view" : "table", table.getName(), null)));
            }
        }

        // The DDL of a saved table writes its description and its columns' when comments are asked for, as the table DDL of
        // the other drivers writes its comments (not only with the nested objects). A table type's description is not read.
        final boolean writeComments = table.isPersisted() && !SQLServerUtils.isTableType(table)
            && !command.hasProperty(DBConstants.PROP_ID_DESCRIPTION)
            && CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS);
        if (writeComments) {
            for (String statement : SQLServerUtils.getTableCommentStatements(monitor, table)) {
                actionList.add(new SQLDatabasePersistAction("Set comment", statement));
            }
            for (String statement : getConstraintCommentStatements(monitor, table, options)) {
                actionList.add(new SQLDatabasePersistAction("Set constraint comment", statement));
            }
        }

        if (CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_NESTED_OBJECTS)) {
            final Collection<SQLServerExtendedProperty> extendedProperties = new ArrayList<>(table.getExtendedProperties(monitor));
            for (SQLServerTableColumn attribute : CommonUtils.safeCollection(table.getAttributes(monitor))) {
                extendedProperties.addAll(attribute.getExtendedProperties(monitor));
            }
            if (writeComments) {
                // The descriptions are written above
                extendedProperties.removeIf(property -> SQLServerConstants.PROP_MS_DESCRIPTION.equalsIgnoreCase(property.getName()));
            }
            if (!extendedProperties.isEmpty()) {
                if (table.getDataSource().getContainer().getPreferenceStore().getBoolean(ModelPreferences.META_EXTRA_DDL_INFO)) {
                    actionList.add(new SQLDatabasePersistActionComment(
                        table.getDataSource(),
                        "Extended properties"
                    ));
                }

                for (SQLServerExtendedProperty extendedProperty : extendedProperties) {
                    actionList.add(new SQLDatabasePersistAction(
                        "Add extended property",
                        extendedProperty.getObjectDefinitionText(monitor, DBPScriptObject.EMPTY_OPTIONS)
                    ));
                }
            }
        }
    }

    /**
     * The statements of the descriptions of the constraints the table DDL declares inside {@code CREATE TABLE} (the same
     * options leave them out): they can only follow it. The default constraints the column declarations name, then the keys
     * and foreign keys. A key's index has a description of its own (class 7, apart from the key's class 1; the model shows
     * them apart, the key's under keys and the index's under indexes): the table DDL writes no {@code CREATE INDEX} for it,
     * so it follows the key's. A list the table DDL could not
     * read is a read error comment there already, so its descriptions are left out here.
     */
    @NotNull
    private List<String> getConstraintCommentStatements(@NotNull DBRProgressMonitor monitor, @NotNull OBJECT table, @NotNull Map<String, Object> options) {
        List<String> statements = new ArrayList<>();
        try {
            for (SQLServerTableColumn column : CommonUtils.safeCollection(table.getAttributes(monitor))) {
                // A default the DDL does not name gets another name where it runs: its description has nothing to name
                if (!CommonUtils.isEmpty(column.getDefaultConstraintDescription()) && !DBUtils.isHiddenObject(column)
                    && SQLServerTableColumnManager.isDefaultConstraintNamedInDDL(column, options)) {
                    statements.add(getConstraintCommentStatement(table, column.getDefaultConstraintName(), column.getDefaultConstraintDescription()));
                }
            }
        } catch (DBException e) {
            log.debug("Can't read the columns of " + table.getName() + " for their default constraints' descriptions", e);
        }
        List<DBSEntityConstraint> constraints = new ArrayList<>();
        try {
            if (!CommonUtils.getOption(options, DBPScriptObject.OPTION_SKIP_UNIQUE_KEYS)) {
                for (DBSEntityConstraint constraint : CommonUtils.safeCollection(table.getConstraints(monitor))) {
                    if (constraint instanceof SQLServerTableUniqueKey && isIncludeConstraintInDDL(monitor, constraint)) {
                        constraints.add(constraint);
                    }
                }
            }
        } catch (DBException e) {
            log.debug("Can't read the keys of " + table.getName() + " for their descriptions", e);
        }
        try {
            if (!CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_SKIP_FOREIGN_KEYS)) {
                for (DBSEntityAssociation association : CommonUtils.safeCollection(table.getAssociations(monitor))) {
                    if (association instanceof SQLServerTableForeignKey foreignKey && !DBUtils.isHiddenObject(foreignKey)
                        && !DBUtils.isInheritedObject(foreignKey)) {
                        constraints.add(foreignKey);
                    }
                }
            }
        } catch (DBException e) {
            log.debug("Can't read the foreign keys of " + table.getName() + " for their descriptions", e);
        }
        for (DBSEntityConstraint constraint : constraints) {
            if (!CommonUtils.isEmpty(constraint.getDescription())) {
                statements.add(getConstraintCommentStatement(table, constraint.getName(), constraint.getDescription()));
            }
            if (constraint instanceof SQLServerTableUniqueKey key && key.getIndex() != null
                && !CommonUtils.isEmpty(key.getIndex().getDescription()) && !isIndexInDDL(monitor, key.getIndex())) {
                statements.add(key.getIndex().getDescriptionStatement());
            }
        }
        return statements;
    }

    /**
     * Whether the table DDL writes the index itself, with its description after it (the index manager's): then it is not
     * written again with its key.
     */
    private boolean isIndexInDDL(@NotNull DBRProgressMonitor monitor, @NotNull SQLServerTableIndex index) {
        try {
            return isIncludeIndexInDDL(monitor, index);
        } catch (DBException e) {
            // The table DDL has a read error comment in that index's place and no CREATE INDEX
            log.debug("Can't decide whether index " + index.getName() + " is in the table DDL", e);
            return false;
        }
    }

    @NotNull
    private static String getConstraintCommentStatement(@NotNull SQLServerTableBase table, @NotNull String name, @NotNull String description) {
        return SQLServerUtils.getLevelCommentStatement(table.getDatabase(), description, false,
            "schema", table.getSchema().getName(), "table", table.getName(), "constraint", name);
    }

    @Override
    protected void addObjectRenameActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectRenameCommand command, @NotNull Map<String, Object> options)
    {
        OBJECT object = command.getObject();
        actions.add(
            new SQLDatabasePersistAction(
                "Rename table",
                "EXEC " + SQLServerUtils.getSystemTableName(object.getDatabase(), "sp_rename") + " " +
                    SQLUtils.quoteString(object.getDataSource(), object.getSchema().getFullyQualifiedName(DBPEvaluationContext.DML) + "." +
                        object.getDataSource().getSQLDialect().getQuotedObjectName(command.getOldName())) +
                    ", " + SQLUtils.quoteString(object.getDataSource(), DBUtils.getUnQuotedIdentifier(object.getDataSource(), command.getNewName())) +
                    ", 'OBJECT'")
        );
    }

    @Override
    public boolean canEditObject(@NotNull OBJECT object) {
        return !SQLServerUtils.isTableType(object) && super.canEditObject(object);
    }

    @Override
    public boolean canDeleteObject(@NotNull OBJECT object) {
        return !SQLServerUtils.isTableType(object) && super.canDeleteObject(object);
    }

}
