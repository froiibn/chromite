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
package com.seizia.chromite.model.ai.impl;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.ai.AISchemaGenerationOptions;
import com.seizia.chromite.model.ai.AISchemaGenerator;
import com.seizia.chromite.model.ai.agent.AISecretMask;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.edit.DBERegistry;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionContextDefaults;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLForeignKeyManager;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.rdb.DBSTable;
import com.seizia.chromite.model.struct.rdb.DBSTableForeignKey;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Describes tables and views to an AI provider as DDL.
 *
 * 설계: 이 글은 AI 제공자로만 간다({@code @ai}의 스냅샷, {@code getTableDetails}). 그래서 표 정의와 주석에 저장된 다른 서버의 비밀번호를 여기서
 * 가린다(docs/chromite/ai-agent.md "저장된 비밀번호 가리기").
 *
 * 변경 이력:
 * - 2026-12-24 표 정의와 주석의 비밀번호를 가림({@link AISecretMask}) (작업 703)
 * - 2026-12-27 뷰의 본문에 든 연결 문자열의 비밀번호를 가림(dblink, OPENDATASOURCE) (결함 811)
 */
public class AISchemaGeneratorImpl implements AISchemaGenerator {
    private static final Log log = Log.getLog(AISchemaGeneratorImpl.class);

    @Override
    public String generateSchema(
        @NotNull DBRProgressMonitor monitor,
        @Nullable DBCExecutionContext executionContext,
        @NotNull AISchemaGenerationOptions options,
        @NotNull DBSEntity entity
    ) throws DBException {
        StringBuilder ddl = new StringBuilder();

        if (options.sendFullDDL()) {
            String tableDDL = DBStructUtils.generateTableDDL(
                monitor,
                entity,
                Map.of(DBPScriptObject.OPTION_SKIP_DROPS, true),
                false
            );
            // A view's definition is SQL the user wrote; a table's may hold a remote server's password
            DBStructUtils.addDDLLine(ddl, DBUtils.isView(entity)
                ? AISecretMask.maskStatements(tableDDL) : AISecretMask.maskDefinition(tableDDL));
        } else {
            generateCustomDDL(monitor, executionContext, options, entity, ddl);
            ddl.append(SQLConstants.DEFAULT_STATEMENT_DELIMITER).append(GeneralUtils.getDefaultLineSeparator());
        }

        if (options.sendReferences() && executionContext != null) {
            if (entity instanceof DBSTable table) {
                // Always generate native DDL because it uses FQNs and ALTER TABLE syntax
                addReferencesDDL(monitor, executionContext, table, true, ddl);
            }
        }

        return ddl.toString().trim();
    }

    private void addReferencesDDL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull DBSTable table,
        boolean nativeDDL,
        @NotNull StringBuilder ddl
    ) {
        try {
            Collection<? extends DBSEntityAssociation> references = table.getReferences(monitor);
            if (!CommonUtils.isEmpty(references)) {
                final DBERegistry editorsRegistry = DBWorkbench.getPlatform().getEditorsRegistry();
                for (DBSEntityAssociation refKey : references) {
                    if (refKey instanceof DBSTableForeignKey tfk) {
                        String fkScript;
                        if (nativeDDL) {
                            final SQLObjectEditor<?, ?> entityEditor = editorsRegistry.getObjectManager(
                                refKey.getClass(),
                                SQLObjectEditor.class
                            );
                            if (entityEditor instanceof SQLForeignKeyManager fkm) {
                                DBEPersistAction[] ddlActions = fkm.makeCreateCommand(tfk, Map.of())
                                    .getPersistActions(monitor, executionContext, Map.of());
                                fkScript = SQLUtils.generateScript(
                                    table.getDataSource(),
                                    ddlActions,
                                    false
                                );
                            } else {
                                fkScript = null;
                            }
                        } else {
                            fkScript = describeForeignKey(monitor, refKey);
                        }
                        if (!CommonUtils.isEmpty(fkScript)) {
                            DBStructUtils.addDDLLine(ddl, fkScript);
                        }
                    }
                }
            }
        } catch (DBException e) {
            log.debug("Error reading table '" + table.getFullyQualifiedName(DBPEvaluationContext.DDL) +
                "' references", e);
        }
    }

    @NotNull
    private String generateCustomDDL(
        @NotNull DBRProgressMonitor monitor,
        @Nullable DBCExecutionContext executionContext,
        @NotNull AISchemaGenerationOptions options,
        @NotNull DBSEntity table,
        @NotNull StringBuilder ddl
    ) throws DBException {
        String name = options.useFQN() || requiresFqn(table, executionContext)
            ? DBUtils.getObjectFullName(table.getDataSource(), table, DBPEvaluationContext.DDL)
            : DBUtils.getQuotedIdentifier(table);

        if (options.sendObjectComment()) {
            String tableDescription = describe(table);
            if (!tableDescription.isBlank()) {
                ddl.append(tableDescription).append("\n");
            }
        }

        if (DBUtils.isView(table)) {
            ddl.append("CREATE VIEW ");
        } else {
            ddl.append("CREATE TABLE ");
        }

        ddl.append(name);

        List<? extends DBSEntityAttribute> attributes = table.getAttributes(monitor);

        if (attributes == null || attributes.isEmpty()) {
            return ddl.append(");").toString();
        }

        StringJoiner joiner = new StringJoiner(",", " (", ") ");
        attributes.forEach(attr -> {
            if (DBUtils.isHiddenObject(attr)) {
                return;
            }

            joiner.add(
                DBUtils.getQuotedIdentifier(attr)
                    + (options.sendColumnTypes() ? " " + attr.getTypeName() : "")
                    + (options.sendObjectComment() && !describe(attr).isBlank() ? describe(attr) : "")
            );
        });

        if (options.sendConstraints()) {
            describeTableKeys(monitor, table).forEach(joiner::add);
        }

        if (options.sendForeignKeys()) {
            describeForeignKeys(monitor, table).forEach(joiner::add);
        }

        ddl.append(joiner);
        return ddl.toString();
    }

    private static boolean requiresFqn(
        @NotNull DBSObject obj,
        @Nullable DBCExecutionContext ctx
    ) {
        if (ctx == null || ctx.getContextDefaults() == null) {
            return false;
        }
        DBSObject parent = obj.getParentObject();
        DBCExecutionContextDefaults<?, ?> def = ctx.getContextDefaults();
        return parent != null
            && !(parent.equals(def.getDefaultCatalog()) || parent.equals(def.getDefaultSchema()));
    }

    private List<String> describeTableKeys(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntity entity
    ) throws DBException {
        Collection<? extends DBSEntityConstraint> constraints = entity.getConstraints(monitor);
        if (CommonUtils.isEmpty(constraints)) {
            return List.of();
        }

        List<String> keyDescriptions = new ArrayList<>(constraints.size());
        for (DBSEntityConstraint c : constraints) {
            String description = describeConstraint(monitor, c);
            if (!CommonUtils.isEmpty(description)) {
                keyDescriptions.add(description);
            }
        }

        return keyDescriptions;
    }

    @Nullable
    private String describeConstraint(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntityConstraint constraint
    ) throws DBException {
        DBSEntityConstraintType type = constraint.getConstraintType();
        if (type != DBSEntityConstraintType.PRIMARY_KEY
            && type != DBSEntityConstraintType.UNIQUE_KEY) {
            return null;
        }

        List<? extends DBSEntityAttributeRef> refs = ((DBSEntityReferrer) constraint).getAttributeReferences(monitor);
        if (CommonUtils.isEmpty(refs)) {
            return null;
        }

        String attrs = refs.stream()
            .map(DBSEntityAttributeRef::getAttribute)
            .filter(Objects::nonNull)
            .map(DBPNamedObject::getName)
            .collect(Collectors.joining(", ", "(", ")"));

        return (type == DBSEntityConstraintType.PRIMARY_KEY ? "PRIMARY KEY " : "UNIQUE ") + attrs;
    }


    @NotNull
    private List<String> describeForeignKeys(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntity object
    ) throws DBException {
        Collection<? extends DBSEntityAssociation> associations = object.getAssociations(monitor);
        if (associations == null || associations.isEmpty()) {
            return List.of();
        }

        List<String> fkDdls = new ArrayList<>(associations.size());
        for (DBSEntityAssociation association : associations) {
            String fkDescription = describeForeignKey(monitor, association);
            if (!CommonUtils.isEmpty(fkDescription)) {
                fkDdls.add(fkDescription);
            }
        }

        return fkDdls;
    }

    @Nullable
    private String describeForeignKey(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntityAssociation association
    ) throws DBException {
        if (!(association instanceof DBSEntityReferrer referrer)) {
            return null;
        }

        StringBuilder description = new StringBuilder();

        DBSEntity refEntity = association.getAssociatedEntity();
        List<? extends DBSEntityAttributeRef> refAttrs = referrer.getAttributeReferences(monitor);
        if (refEntity == null || CommonUtils.isEmpty(refAttrs)) {
            return null;
        }

        String attrs = refAttrs.stream()
            .map(DBSEntityAttributeRef::getAttribute)
            .filter(Objects::nonNull)
            .map(DBPNamedObject::getName)
            .collect(Collectors.joining(", ", "(", ")"));

        description.append("FOREIGN KEY ")
            .append(attrs)
            .append(" REFERENCES ").append(refEntity.getName());

        return description.toString();
    }

    @NotNull
    private static String describe(@NotNull DBPObjectWithDescription object) {
        String description = object.getDescription();
        if (description == null || description.isBlank()) {
            return "";
        } else {
            return "-- " + AISecretMask.maskComment(description) + "\n";
        }
    }
}
