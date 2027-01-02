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
package com.seizia.chromite.tools.transfer.database;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.edit.*;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.impl.DBObjectNameCaseTransformer;
import com.seizia.chromite.model.impl.edit.AbstractCommandContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLCreateTableKeys;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLTableColumnManager;
import com.seizia.chromite.model.navigator.DBNModel;
import com.seizia.chromite.model.navigator.DBNUtils;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.preferences.DBPPropertyDescriptor;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLQueryContainer;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.model.struct.rdb.DBSSchema;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.properties.ObjectPropertyDescriptor;
import com.seizia.chromite.runtime.properties.PropertySourceEditable;
import com.seizia.chromite.tools.transfer.internal.DTActivator;
import org.jkiss.utils.BeanUtils;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.Pair;

import java.sql.Types;
import java.util.*;

/**
* DatabaseTransferUtils
*
* 변경 이력:
* - 2026-11-07 Chromite: 새 테이블(구조 DDL)에 원본 테이블의 기본 키를 만듦(ALTER TABLE … ADD PRIMARY KEY, 키 열은 NOT NULL).
*   이전에는 열만 만들어 복사한 테이블에 기본 키가 없었다 (docs/chromite/swing-data-transfer.md)
* - 2026-11-08 Chromite: 구조 DDL이 실패한 뒤 자동 생성 SQL로 대상을 만들거나 바꿀지 묻는 확인을 경고 확인으로 물음(아니요가 기본 단추)
*   (docs/chromite/model-fixes.md "작은 모델·안전·라이선스 수정")
* - 2026-12-16 Chromite: 새 테이블에 원본 주석을 먼저 넣고 매핑의 바뀐 속성을 그 뒤에 넣음. 테이블 속성에 적은 설명이 원본 주석으로
*   덮이던 것(결함 419, docs/chromite/swing-data-transfer.md "새 테이블 속성")
* - 2026-12-26 Chromite: 새 테이블의 기본 키를 대상이 할 수 있는 방법으로 만듦. ALTER TABLE이 없는 대상(SQLite 등)은 CREATE TABLE
*   안에 넣고, 키가 없는 대상에는 만들지 않음. 키 문장이 실패해 빈 테이블만 남던 것(결함 729, docs/chromite/swing-data-transfer.md
*   "남은 매핑과 기본 키")
* - 2026-12-26 Chromite: CREATE TABLE 안에 넣는 키의 규칙을 Schema Compare와 함께 쓰는 {@link SQLCreateTableKeys}로 옮김. 문장은 그대로
*   (결함 731, docs/chromite/schema-compare.md "ALTER TABLE이 없는 대상의 키")
* - 2026-12-27 Chromite: 대상 DDL을 취소하면 실행한 문장을 롤백하고, 되돌릴 수 없는 문장의 수를 돌려줌. 전에는 반만 만든 것을
*   커밋하고 다 만든 것처럼 돌아갔다 (작업 837, docs/chromite/swing-table-designer.md "저장을 취소할 때")
* - 2026-12-27 Chromite: MySQL·MariaDB의 새 열이 원본의 문자 집합과 정렬 규칙을 가짐. 대상의 기본값이 되어 ENUM 값이 알리지 않고 ?로
*   바뀌던 것 (작업 885, docs/chromite/swing-data-transfer.md "새 열의 문자 집합과 정렬 규칙")
* - 2026-12-28 Chromite: 새 열을 만들 때 원본의 열을 관리자에게 줌({@code SQLTableColumnManager.OPTION_SOURCE_COLUMN}). SQLite의 형식 없는 열과
*   ANY로 선언한 열은 형식 이름이 같다 (작업 960, docs/chromite/sqlite-untyped-columns.md)
 * - 2026-12-28 Chromite: 길이를 매핑이 정한 것으로 받음({@link MappedSourceColumn}). 전에는 원본 열이 이미 짧아져 있었다 (작업 1088)
 * - 2026-12-28 Chromite: {@link #executeDDL}은 오류 때도 실행한 문장의 수를 돌려주고, 수동 커밋이면 롤백함. 전에는 그 트랜잭션이 열린 채
 *   남았다 (작업 1128, docs/chromite/swing-data-transfer.md "대상 테이블을 만들다 취소하면")
 * - 2026-12-29 Chromite: 새 열에 원본의 자릿수를 옮기는 규칙을 스키마 비교와 함께 씀({@link DBStructUtils#copyDigits}) (작업 914)
 * - 2026-12-29 Chromite: 테이블의 열이 아닌 쿼리 결과의 열도 관리자에게 줌 (작업 1004, docs/chromite/sqlite-untyped-columns.md "쿼리 결과의 새 열")
 * - 2026-12-29 Chromite: 정밀도 없는 수의 새 열은 형식에 자릿수가 있어도 원본의 NOT NULL을 가짐. 전에는 자릿수 없는 DOUBLE이라 가졌다 (작업 914)
 * - 2026-12-29 Chromite: 새 테이블의 열이 원본 테이블의 NOT NULL을 형식과 관계없이 받고, 쿼리와 뷰의 것은 받지 않음({@link #isNotNullCopied})
 *   (작업 1230, docs/chromite/swing-data-transfer.md "새 테이블의 NOT NULL")
 * - 2026-12-29 Chromite: 원본의 주석을 아직 읽지 않았으면 읽음({@link #getSourceDescription}). Oracle의 주석은 화면에서 본 테이블의 것만 옮겨졌다
 *   (작업 1258, 같은 문서 "새 테이블의 주석")
 * - 2027-01-02 Chromite: 자동 생성 열의 값을 옮기지 않으면 새 테이블의 번호 열이 스스로 번호를 매김({@link #startNumbering}). 전에는 값도 번호도 없는
 *   NOT NULL 열이 되어 모든 행이 거절되었다 (작업 1395, 같은 문서 "번호를 옮기지 않는 새 테이블")
 * - 2027-01-02 Chromite: 번호를 매길 정수 열은 원본의 소수 자릿수를 받지 않음. NUMBER(9,2)에 bigint를 골라도 SQL Server와 H2에서 번호 열이 되지
 *   못했다 (작업 1435, 같은 문서 "번호를 옮기지 않는 새 테이블")
*/
public class DatabaseTransferUtils {

    private static final Log log = Log.getLog(DatabaseTransferUtils.class);

    private static final boolean USE_STRUCT_DDL = true;

    // Properties of a new table that its columns take their character set from
    private static final Set<String> TABLE_COLLATION_PROPERTIES = Set.of("charset", "collation"); //$NON-NLS-1$ //$NON-NLS-2$

    private static final String ORACLE_DIALECT_ID = "oracle"; //$NON-NLS-1$

    // As the table designer names a new primary key
    private static final String PRIMARY_KEY_SUFFIX = "_pk";

    private static final Pair<DBPDataKind, String> DATA_TYPE_UNKNOWN = new Pair<>(DBPDataKind.UNKNOWN, null);
    private static final Pair<DBPDataKind, String> DATA_TYPE_INTEGER = new Pair<>(DBPDataKind.NUMERIC, "INTEGER");
    private static final Pair<DBPDataKind, String> DATA_TYPE_BIGINT = new Pair<>(DBPDataKind.NUMERIC, "BIGINT");
    private static final Pair<DBPDataKind, String> DATA_TYPE_REAL = new Pair<>(DBPDataKind.NUMERIC, "REAL");
    private static final Pair<DBPDataKind, String> DATA_TYPE_BOOLEAN = new Pair<>(DBPDataKind.BOOLEAN, "BOOLEAN");
    private static final Pair<DBPDataKind, String> DATA_TYPE_STRING = new Pair<>(DBPDataKind.STRING, "VARCHAR");
    private static final Pair<DBPDataKind, String> DATA_TYPE_NATIONAL_STRING = new Pair<>(DBPDataKind.STRING, "NVARCHAR");

    public static void refreshDatabaseModel(DBRProgressMonitor monitor, DatabaseConsumerSettings consumerSettings, DatabaseMappingContainer containerMapping) throws DBException {
        monitor.subTask("Refresh database model");
        DBSObjectContainer container = consumerSettings.getContainer();
        DBNModel navigatorModel = DBNUtils.getNavigatorModel(container);

        boolean refreshed = false;
        if (navigatorModel != null) {
            var containerNode = navigatorModel.getNodeByObject(monitor, container, false);
            if (containerNode != null) {
                containerNode.refreshNode(monitor, containerMapping);
                refreshed = true;
            }
        }
        if (!refreshed && container instanceof DBPRefreshableObject refreshableObject) {
            refreshableObject.refreshObject(monitor);
        }
        refreshDatabaseMappings(monitor, consumerSettings, containerMapping, false);
    }

    public static void refreshDatabaseMappings(@NotNull DBRProgressMonitor monitor, @NotNull DatabaseConsumerSettings consumerSettings, @Nullable DatabaseMappingContainer containerMapping, boolean force) throws DBException {
        DBSObjectContainer container = consumerSettings.getContainer();
        if (container == null) {
            log.debug("Null target container");
            return;
        }
        if (containerMapping == null) {
            log.debug("Null container mapping");
            return;
        }

        // Reflect database changes in mappings
        {
            boolean updateMappingTarget = false;
            boolean updateMappingAttributes = false;

            switch (containerMapping.getMappingType()) {
                case create:
                case recreate:
                    updateMappingTarget = true;
                    updateMappingAttributes = true;
                    break;
                case existing:
                    updateMappingTarget = false;
                    updateMappingAttributes = true;
                    break;
                default:
                    break;
            }

            if (updateMappingTarget || force) {
                monitor.subTask("Refresh database mappings");

                DBSObject newTarget = container.getChild(monitor, DBUtils.getUnQuotedIdentifier(container.getDataSource(), containerMapping.getTargetName()));
                if (newTarget == null) {
                    throw new DBCException("New table " + containerMapping.getTargetName() + " not found in container " + DBUtils.getObjectFullName(container, DBPEvaluationContext.UI));
                } else if (!(newTarget instanceof DBSDataManipulator)) {
                    throw new DBCException("New table " + DBUtils.getObjectFullName(newTarget, DBPEvaluationContext.UI) + " doesn't support data manipulation");
                }
                setMappingTarget(containerMapping, (DBSDataManipulator) newTarget);
            }

            if (updateMappingAttributes || force) {
                for (DatabaseMappingAttribute attr : containerMapping.getAttributeMappings(monitor)) {
                    if (attr.getMappingType() == DatabaseMappingType.create || (attr.getMappingType().isValid() && force)) {
                        attr.keepTypeOrigin();
                        attr.updateMappingType(monitor, false, false);
                        if (attr.getTarget() == null) {
                            log.debug("Can't find target attribute '" + attr.getTargetName() + "' in '" + containerMapping.getTargetName() + "'");
                        }
                    }
                }
            }
        }
    }

    static void setMappingTarget(
        @NotNull DatabaseMappingContainer containerMapping,
        @NotNull DBSDataManipulator target
    ) {
        containerMapping.setTarget(target);
        if (containerMapping.getMappingType() == DatabaseMappingType.create) {
            containerMapping.setMappingType(DatabaseMappingType.existing);
        }
    }

    /**
     * Method generates array of actions for table creation for containers with correct mapping type.
     * Has old code inside with the simple table creations.
     *
     * @param monitor progress monitor
     * @param executionContext execution context for DDL generation
     * @param schema table container
     * @param containerMapping mapping container can not be null
     * @param changedProperties list of properties what feature table must have
     * @return array of persist actions table creation
     * @throws DBException on any DB error
     */
    public static DBEPersistAction[] generateTargetTableDDL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull DBSObjectContainer schema,
        @NotNull DatabaseMappingContainer containerMapping,
        @Nullable Map<DBPPropertyDescriptor, Object> changedProperties) throws DBException {
        return generateTargetTableDDL(monitor, executionContext, schema, containerMapping, changedProperties, null);
    }

    /**
     * Method generates array of actions for table creation and optional key migration.
     *
     * @param monitor progress monitor
     * @param executionContext execution context for DDL generation
     * @param schema table container
     * @param containerMapping mapping container can not be null
     * @param changedProperties list of properties what feature table must have
     * @param consumerSettings transfer settings; when set, PK/FK migration flags are respected
     * @return array of persist actions table creation
     * @throws DBException on any DB error
     */
    @NotNull
    public static DBEPersistAction[] generateTargetTableDDL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull DBSObjectContainer schema,
        @NotNull DatabaseMappingContainer containerMapping,
        @Nullable Map<DBPPropertyDescriptor, Object> changedProperties,
        @Nullable DatabaseConsumerSettings consumerSettings
    ) throws DBException {
        if (containerMapping.getMappingType() == DatabaseMappingType.skip) {
            return new DBEPersistAction[0];
        }
        boolean hasExtraTargetStructure = consumerSettings != null && consumerSettings.hasExtraTargetStructure();
        // Check whether we have any changes in mappings
        if (containerMapping.getMappingType() == DatabaseMappingType.existing) {
            boolean hasChanges = false;
            for (DatabaseMappingAttribute attr : containerMapping.getAttributeMappings(monitor)) {
                if (attr.getMappingType() != DatabaseMappingType.existing &&
                    attr.getMappingType() != DatabaseMappingType.skip) {
                    hasChanges = true;
                    break;
                }
            }
            if (!hasChanges && !hasExtraTargetStructure) {
                return new DBEPersistAction[0];
            }
        }
        monitor.subTask("Validate table structure table '" + containerMapping.getTargetName() + "'");
        if (USE_STRUCT_DDL) {
            try {
                final List<DBEPersistAction> actions = new ArrayList<>();
                generateStructTableDDL(monitor, executionContext, schema, containerMapping, actions, changedProperties, !hasExtraTargetStructure);
                if (hasExtraTargetStructure) {
                    Collections.addAll(actions, consumerSettings.generateExtraTargetTableDDL(
                        monitor, executionContext, schema, containerMapping));
                }
                return actions.toArray(DBEPersistAction[]::new);
            } catch (DBException e) {
                DBWorkbench.getPlatformUI().showError("Can't create or update target table", null, e);
                if (!DBWorkbench.getPlatformUI().confirmAction(
                    "Generate DDL automatically",
                    "Do you want to create or update target object with auto-generated SQL script?",
                    true)) {
                    throw new DBException("Target table create or update was canceled");
                }
            }
        }

        // Struct doesn't work (no proper object managers?)
        // Try plain SQL mode

        DBPDataSource dataSource = executionContext.getDataSource();

        String tableName;
        if (containerMapping.getMappingType() == DatabaseMappingType.create) {
            tableName = getTransformedName(dataSource, containerMapping.getTargetName(), false);
        } else {
            tableName = DBObjectNameCaseTransformer.transformName(dataSource, containerMapping.getTargetName());
        }
        containerMapping.setTargetName(tableName);

        if (CommonUtils.isEmpty(tableName)) {
            return new DBEPersistAction[0];
        }

        List<DBEPersistAction> actions = new ArrayList<>();
        StringBuilder sql = new StringBuilder(500);

        if (containerMapping.getMappingType() == DatabaseMappingType.recreate && containerMapping.getTarget() != null) {
            sql.append("DROP TABLE ");
            getTableFullName(schema, dataSource, sql, tableName);
            sql.append(dataSource.getSQLDialect().getScriptDelimiters()[0]);
        }

        if (containerMapping.hasNewTargetObject()) {
            sql.append("CREATE TABLE ");
            getTableFullName(schema, dataSource, sql, tableName);
            sql.append("(\n");
            Map<DBSAttributeBase, DatabaseMappingAttribute> mappedAttrs = new HashMap<>();
            for (DatabaseMappingAttribute attr : containerMapping.getAttributeMappings(monitor)) {
                if (attr.getMappingType() != DatabaseMappingType.create) {
                    continue;
                }
                if (!mappedAttrs.isEmpty()) {
                    sql.append(",\n");
                }
                sql.append("\t");
                appendAttributeClause(monitor, dataSource, sql, attr);
                mappedAttrs.put(attr.getSource(), attr);
            }
            if (!hasExtraTargetStructure && containerMapping.getSource() instanceof DBSEntity) {
                // Make primary key
                Collection<? extends DBSEntityAttribute> identifier = DBUtils.getBestTableIdentifier(monitor, (DBSEntity) containerMapping.getSource());
                if (!CommonUtils.isEmpty(identifier)) {
                    boolean idMapped = true;
                    for (DBSEntityAttribute idAttr : identifier) {
                        if (!mappedAttrs.containsKey(idAttr)) {
                            idMapped = false;
                            break;
                        }
                    }
                    if (idMapped) {
                        sql.append(",\n\tPRIMARY KEY (");
                        boolean hasAttr = false;
                        for (DBSEntityAttribute idAttr : identifier) {
                            DatabaseMappingAttribute mappedAttr = mappedAttrs.get(idAttr);
                            if (hasAttr) sql.append(",");
                            sql.append(DBUtils.getQuotedIdentifier(dataSource, mappedAttr.getTargetName()));
                            hasAttr = true;
                        }
                        sql.append(")\n");
                    }
                }
            }
            sql.append(")");
            actions.add(new SQLDatabasePersistAction("Table DDL", sql.toString()));
        } else {
            for (DatabaseMappingAttribute attr : containerMapping.getAttributeMappings(monitor)) {
                if (attr.getMappingType() == DatabaseMappingType.create) {
                    actions.add(generateTargetAttributeDDL(monitor, dataSource, attr));
                }
            }
        }
        if (hasExtraTargetStructure) {
            Collections.addAll(actions, consumerSettings.generateExtraTargetTableDDL(
                monitor, executionContext, schema, containerMapping));
        }
        return actions.toArray(new DBEPersistAction[0]);
    }

    /**
     * Transform target mapping name by mapping rules (if we have them)
     *
     * @param dataSource for preferences and dialect info
     * @param targetName name for transformation
     * @param skipCaseChanging true if we do not want to change name case of the original name
     * @return transformed target name (container or attribute)
     */
    @NotNull
    public static String getTransformedName(@NotNull DBPDataSource dataSource, @NotNull String targetName, boolean skipCaseChanging) {
        String finalName = targetName;
        DBPPreferenceStore dbpPreferenceStore = dataSource.getContainer().getPreferenceStore();
        DBPPreferenceStore store = DTActivator.getDefault().getPreferences();
        MappingNameCase nameCase = MappingNameCase.getCaseFromPreferences(dbpPreferenceStore, store);
        MappingReplaceMechanism mechanism = MappingReplaceMechanism.getCaseFromPreferences(dbpPreferenceStore, store);
        if (nameCase != MappingNameCase.DEFAULT) {
            finalName = nameCase.getIdentifierCase().transform(targetName);
        } else if (!skipCaseChanging && mechanism != MappingReplaceMechanism.CAMELCASE) {
            finalName = DBObjectNameCaseTransformer.transformName(dataSource, targetName);
        }
        if (mechanism != MappingReplaceMechanism.ABSENT && CommonUtils.isNotEmpty(finalName) && finalName.contains(" ")) {
            if (MappingReplaceMechanism.UNDERSCORES == mechanism) {
                finalName = finalName.replaceAll(" ", "_");
            } else if (MappingReplaceMechanism.CAMELCASE == mechanism
                && !(nameCase == MappingNameCase.DEFAULT && dataSource.getSQLDialect().storesUnquotedCase() == DBPIdentifierCase.UPPER)
                && nameCase != MappingNameCase.UPPER // No need to transform upper case names
            ) {
                String camelCaseName = CommonUtils.toCamelCase(finalName);
                if (CommonUtils.isNotEmpty(camelCaseName)) {
                    finalName = camelCaseName.replaceAll(" ", "");
                }
            }
        }
        if (CommonUtils.isNotEmpty(finalName)) {
            // Add quotes for the result name if needed
            return DBUtils.getQuotedIdentifier(dataSource, finalName);
        }
        log.debug("Can't transform target attribute name");
        return targetName;
    }

    private static void getTableFullName(
        @Nullable DBSObjectContainer schema,
        @NotNull DBPDataSource dataSource,
        @NotNull StringBuilder sql,
        @NotNull String tableName
    ) {
        if (schema instanceof DBSSchema || schema instanceof DBSCatalog) {
            sql.append(DBUtils.getFullyQualifiedName(dataSource, schema.getName(), tableName));
        } else {
            sql.append(DBUtils.getQuotedIdentifier(dataSource, tableName));
        }
    }

    @NotNull
    private static SQLObjectEditor<DBSEntity, ?> getTableManager(
        @NotNull DBERegistry editorsRegistry,
        @NotNull Class<? extends DBSObject> tableClass
    ) throws DBException {
        SQLObjectEditor<DBSEntity, ?> tableManager = editorsRegistry.getObjectManager(tableClass, SQLObjectEditor.class);
        if (tableManager == null) {
            throw new DBException("Table manager not found for '" + tableClass.getName() + "'");
        }
        return tableManager;
    }

    @NotNull
    private static Class<? extends DBSObject> getTableClass(@Nullable DBRProgressMonitor monitor, @NotNull DBSObjectContainer schema)
            throws DBException {
        Class<? extends DBSObject> tableClass = schema.getPrimaryChildType(monitor);
        if (!DBSEntity.class.isAssignableFrom(tableClass)) {
            throw new DBException("Wrong table container child type: " + tableClass.getName());
        }
        return tableClass;
    }

    /**
     * This method returns object of the feature new created table and fill the table creating actions list
     *
     * @param monitor progress monitor
     * @param executionContext not null execution context to get datasource etc.
     * @param schema feature table container
     * @param containerMapping mapping container
     * @param actions will be filled by persist actions
     * @param changedProperties list of properties what feature table must have
     * @param createPrimaryKey whether a new table gets the primary key of the source table (if the target can have one)
     * @return DBSEntity table object that can be used as temporary to work with its properties, for example
     * @throws DBException on any DB error
     */
    @NotNull
    public static DBSEntity generateStructTableDDL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull DBSObjectContainer schema,
        @NotNull DatabaseMappingContainer containerMapping,
        @NotNull List<DBEPersistAction> actions,
        @Nullable Map<DBPPropertyDescriptor, Object> changedProperties,
        boolean createPrimaryKey
    ) throws DBException {
        final DBERegistry editorsRegistry = DBWorkbench.getPlatform().getEditorsRegistry();

        try {
            Class<? extends DBSObject> tableClass = getTableClass(monitor, schema);
            SQLObjectEditor<DBSEntity, ?> tableManager = getTableManager(editorsRegistry, tableClass);
            if (!tableManager.canCreateObject(schema)) {
                throw new DBException("Table create is not supported by driver " + schema.getDataSource().getContainer().getDriver().getName());
            }
            Class<? extends DBSEntityAttribute> attrClass;
            SQLObjectEditor<DBSEntityAttribute, ?> attributeManager;
            Class<? extends DBSEntityConstraint> keyClass = null;
            if (executionContext.getDataSource().getInfo().isDynamicMetadata()) {
                attrClass = null;
                attributeManager = null;
            } else {
                if (!(tableManager instanceof DBEStructEditor<?> dbeStructEditor)) {
                    throw new DBException(
                        "Table create not supported by " + executionContext.getDataSource().getContainer().getDriver().getName());
                }
                Class<?>[] childTypes = dbeStructEditor.getChildTypes();
                attrClass = BeanUtils.findAssignableType(childTypes, DBSEntityAttribute.class);
                if (attrClass == null) {
                    throw new DBException("Column manager not found for '" + tableClass.getName() + "'");
                }
                attributeManager = editorsRegistry.getObjectManager(attrClass, SQLObjectEditor.class);
                keyClass = BeanUtils.findAssignableType(childTypes, DBSEntityConstraint.class);
            }

            Map<String, Object> options = new HashMap<>();
            options.put(SQLObjectEditor.OPTION_SKIP_CONFIGURATION, true);
            options.put(DBPScriptObject.OPTION_INCLUDE_COMMENTS, true);

            DBECommandContext commandContext = new TargetCommandContext(executionContext);

            String tableFinalName;

            DBSEntity table;
            DBECommand createCommand = null;
            if (containerMapping.getMappingType() == DatabaseMappingType.create || (
                containerMapping.getMappingType() == DatabaseMappingType.recreate && containerMapping.getTarget() == null)) {
                table = tableManager.createNewObject(monitor, commandContext, schema, null, options);
                // The source comment first: a description set in the mapping's table properties replaces it
                transferComment(monitor, commandContext, table, getSourceDescription(monitor, containerMapping.getSource()));
                applyPropertyChanges(monitor, changedProperties, commandContext, containerMapping, table);
                tableFinalName = getTableFinalName(containerMapping.getTargetName(), tableClass, table, true);
                createCommand = tableManager.makeCreateCommand(table, options);
            } else {
                table = (DBSEntity) containerMapping.getTarget();
                if (table == null) {
                    throw new DBException("Internal error - target table not set");
                }
                if (containerMapping.getMappingType() == DatabaseMappingType.recreate) {
                    tableManager.deleteObject(commandContext, table, options);
                    table = tableManager.createNewObject(
                        monitor,
                        commandContext,
                        table.getParentObject(),
                        null,
                        options);
                    transferComment(monitor, commandContext, table, getSourceDescription(monitor, containerMapping.getSource()));
                    applyPropertyChanges(monitor, changedProperties, commandContext, containerMapping, table);
                    tableFinalName = getTableFinalName(containerMapping.getTargetName(), tableClass, table, false);
                    createCommand = tableManager.makeCreateCommand(table, options);
                } else {
                    tableFinalName = table.getName();
                }
            }

            // Columns of the source primary key, for a new table only
            List<String> primaryKeyNames = createPrimaryKey && createCommand != null ?
                getPrimaryKeyNames(monitor, containerMapping.getSource()) : Collections.emptyList();
            Map<String, DBSEntityAttribute> primaryKeyColumns = new HashMap<>();
            // Columns of a new table that need a value but get none, because the option to copy generated ones is off, by their
            // source columns
            Map<DBSAttributeBase, DBSAttributeNumbering> numberingColumns = new LinkedHashMap<>();
            boolean tableCollationSet = createCommand != null && isTableCollationSet(changedProperties, containerMapping);
            if (attributeManager != null) {
                for (DatabaseMappingAttribute attributeMapping : containerMapping.getAttributeMappings(monitor)) {
                    if (attributeMapping.getMappingType() != DatabaseMappingType.create) {
                        continue;
                    }
                    options.put(
                        SQLTableColumnManager.OPTION_SOURCE_COLUMN,
                        attributeMapping.getSourceTableColumn() != null ? attributeMapping.getSourceTableColumn() : attributeMapping.getSource());
                    DBSEntityAttribute newAttribute = attributeManager.createNewObject(monitor, commandContext, table, null, options);
                    if (!(newAttribute instanceof DBPNamedObject2 namedObject2)) {
                        throw new DBException("Table column name cannot be set for " + attrClass.getName());
                    }
                    namedObject2.setName(getTransformedName(newAttribute.getDataSource(), attributeMapping.getTargetName(), false));
                    DBSAttributeBase mappingSource = attributeMapping.getSource();
                    boolean primaryKeyColumn = mappingSource != null && primaryKeyNames.contains(mappingSource.getName());
                    if (primaryKeyColumn) {
                        primaryKeyColumns.put(mappingSource.getName(), newAttribute);
                    }

                    // Set attribute properties
                    if (newAttribute instanceof DBSTypedObjectExt2 typedAttr) {
                        boolean typeModifiersSet = false;
                        if (typedAttr instanceof DBSTypedObjectExt3 typedObjectExt3) {
                            String fullTargetTypeName = attributeMapping.getTargetType(executionContext.getDataSource(), true);
                            typeModifiersSet = fullTargetTypeName.contains("(");
                            typedObjectExt3.setFullTypeName(fullTargetTypeName);
                        } else {
                            String targetAttrType = attributeMapping.getTargetType(executionContext.getDataSource(), false);
                            typedAttr.setTypeName(targetAttrType);
                        }

                        if (!typeModifiersSet) {
                            DBSAttributeBase sourceAttr = attributeMapping.getSource();
                            if (sourceAttr != null) {
                                DBStructUtils.copyDigits(
                                    sourceAttr,
                                    MappedSourceColumn.of(sourceAttr, executionContext.getDataSource()).getMaxLength(),
                                    typedAttr);
                            }
                        }
                        // A key column must be NOT NULL (SQL Server rejects ADD PRIMARY KEY on a nullable column)
                        typedAttr.setRequired(primaryKeyColumn
                            || createCommand != null && isNotNullCopied(containerMapping.getSource(), attributeMapping, newAttribute));
                    }

                    if (newAttribute instanceof DBSAttributeCollation collationAttr) {
                        String collation = attributeMapping.getTargetCollation(monitor);
                        if (collation == null && !tableCollationSet) {
                            collation = attributeMapping.getSameTypeCollation(executionContext.getDataSource(), newAttribute);
                        }
                        collationAttr.setCollationName(collation);
                    }

                    if (createCommand != null && !containerMapping.getSettings().isTransferAutoGeneratedColumns()
                        && newAttribute.isRequired()
                        && mappingSource instanceof DBSAttributeNumbering numberingSource && numberingSource.isNumbering()
                        && newAttribute instanceof DBSAttributeNumbering numbering) {
                        if (newAttribute instanceof DBSTypedObjectExt2 typedAttr && isIntegerType(newAttribute)) {
                            // It has the decimals of its source, and the drivers number no column with decimals
                            typedAttr.setScale(null);
                        }
                        numberingColumns.put(mappingSource, numbering);
                    }

                    transferComment(monitor, commandContext, newAttribute, getSourceDescription(monitor, attributeMapping.getSource()));
                    var attrCache = attributeManager.getObjectsCache(newAttribute);
                    if (attrCache != null) {
                        attrCache.cacheObject(newAttribute);
                    }

                    SQLObjectEditor.ObjectCreateCommand attrCreateCommand = attributeManager.makeCreateCommand(newAttribute, options);
                    if (createCommand instanceof DBECommandAggregator<?> aggregator) {
                        aggregator.aggregateCommand(attrCreateCommand);
                    }
                }
            }

            // No key when a key column is not copied or the target has no keys (its table or key manager says so)
            SQLObjectEditor<DBSEntityConstraint, ?> keyManager =
                keyClass == null || primaryKeyNames.isEmpty() || primaryKeyColumns.size() != primaryKeyNames.size() ?
                    null : editorsRegistry.getObjectManager(keyClass, SQLObjectEditor.class);
            boolean canCreateKey = keyManager != null && keyManager.canCreateObject(table);
            boolean keyNeeded = startNumbering(numberingColumns, canCreateKey ? primaryKeyNames : List.of());
            boolean keyInTable = canCreateKey && (keyNeeded || SQLCreateTableKeys.isRequired(executionContext.getDataSource()));
            if (keyInTable) {
                // A key can't be added later here: the create command takes the new key into CREATE TABLE
                SQLDialect dialect = SQLUtils.getDialectFromDataSource(executionContext.getDataSource());
                SQLCreateTableKeys.createKey(monitor, commandContext, keyManager, table, DBSEntityConstraintType.PRIMARY_KEY,
                    dialect.getUnquotedIdentifier(tableFinalName) + PRIMARY_KEY_SUFFIX,
                    primaryKeyNames.stream().map(primaryKeyColumns::get).toList(), options);
            }

            containerMapping.setTargetName(tableFinalName);

            actions.addAll(
                DBExecUtils.getActionsListFromCommandContext(
                    monitor,
                    commandContext,
                    executionContext,
                    options,
                    null));
            if (canCreateKey && !keyInTable) {
                // The same statement in every database that can add a key; the database names the key
                StringBuilder sql = new StringBuilder();
                sql.append("ALTER TABLE ").append(DBUtils.getObjectFullName(table, DBPEvaluationContext.DDL)).append(" ADD PRIMARY KEY (");
                for (int i = 0; i < primaryKeyNames.size(); i++) {
                    if (i > 0) {
                        sql.append(", ");
                    }
                    sql.append(DBUtils.getQuotedIdentifier(primaryKeyColumns.get(primaryKeyNames.get(i))));
                }
                sql.append(")");
                actions.add(new SQLDatabasePersistAction("Create primary key", sql.toString()));
            }
            return table;
        } catch (DBException e) {
            throw new DBException("Can't create or modify target table", e);
        }
    }

    /**
     * @param newColumn a new column knows its type by the name only
     */
    private static boolean isIntegerType(@NotNull DBSEntityAttribute newColumn) {
        DBSDataType type = DBUtils.getLocalDataType(newColumn.getDataSource(), newColumn.getTypeName());
        return type != null && switch (type.getTypeID()) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT -> true;
            default -> false;
        };
    }

    /**
     * Makes columns of a new table number the rows by themselves. Their source columns do, and their values are not copied.
     *
     * @return whether the server wants the primary key together with such a column
     */
    private static boolean startNumbering(
        @NotNull Map<DBSAttributeBase, DBSAttributeNumbering> columns,
        @NotNull List<String> primaryKeyNames
    ) {
        boolean another = false;
        boolean keyNeeded = false;
        for (Map.Entry<DBSAttributeBase, DBSAttributeNumbering> column : columns.entrySet()) {
            if (column.getValue().startNumbering(getKeyPlace(primaryKeyNames, column.getKey().getName()), another)) {
                another = true;
                keyNeeded |= column.getValue().isKeyNeededForNumbering();
            }
        }
        return keyNeeded;
    }

    @NotNull
    static DBSAttributeNumbering.KeyPlace getKeyPlace(@NotNull List<String> primaryKeyNames, @NotNull String column) {
        if (primaryKeyNames.indexOf(column) != 0) {
            return DBSAttributeNumbering.KeyPlace.NONE;
        }
        return primaryKeyNames.size() == 1 ? DBSAttributeNumbering.KeyPlace.ONLY : DBSAttributeNumbering.KeyPlace.FIRST;
    }

    /**
     * Column names of the primary key of a source table, in key order; empty for other sources and tables without
     * one. Only a declared primary key counts: a unique key may allow NULL, which a primary key does not.
     */
    @NotNull
    static List<String> getPrimaryKeyNames(@NotNull DBRProgressMonitor monitor, @Nullable DBSObject source) throws DBException {
        if (!(source instanceof DBSEntity entity)) {
            return Collections.emptyList();
        }
        Collection<? extends DBSEntityConstraint> constraints = entity.getConstraints(monitor);
        if (constraints != null) {
            for (DBSEntityConstraint constraint : constraints) {
                if (constraint.getConstraintType() == DBSEntityConstraintType.PRIMARY_KEY && constraint instanceof DBSEntityReferrer referrer) {
                    List<String> names = new ArrayList<>();
                    for (DBSEntityAttribute attribute : DBUtils.getEntityAttributes(monitor, referrer)) {
                        names.add(attribute.getName());
                    }
                    return names;
                }
            }
        }
        return Collections.emptyList();
    }

    /**
     * Whether a column of a new table gets the NOT NULL of its source column ({@link #isSourceNotNullCopied}).
     */
    private static boolean isNotNullCopied(
        @NotNull DBSDataContainer source,
        @NotNull DatabaseMappingAttribute mapping,
        @NotNull DBSEntityAttribute newColumn
    ) {
        if (!isSourceNotNullCopied(source, mapping)) {
            return false;
        }
        // Oracle stores '' as NULL, and other databases have it in NOT NULL columns
        boolean text = newColumn.getDataKind() == DBPDataKind.STRING || newColumn.getDataKind() == DBPDataKind.CONTENT;
        return !text || !ORACLE_DIALECT_ID.equals(newColumn.getDataSource().getSQLDialect().getDialectId())
            || source.getDataSource() != null && ORACLE_DIALECT_ID.equals(source.getDataSource().getSQLDialect().getDialectId());
    }

    /**
     * Whether the NOT NULL of a source column holds for the copied values: of a table only. What a query says about its columns is
     * a guess of the driver or the column of a table behind an outer join, and views are queries. The server doesn't check the rows
     * of a foreign table, and a transformer can make NULL of any value.
     */
    static boolean isSourceNotNullCopied(@Nullable DBSDataContainer source, @NotNull DatabaseMappingAttribute mapping) {
        return mapping.getSource() != null && mapping.getSource().isRequired() && mapping.getTransformer() == null
            && source instanceof DBSEntity table && !DBUtils.isView(table)
            && !(source instanceof DBPForeignObject foreign && foreign.isForeignObject());
    }

    /**
     * The comment of a source table or column. A query has none: its description is a text of the application. One that can't
     * be read is left out with a warning in the log: some servers of the MySQL family don't answer the query for it, and the
     * rows can be copied all the same.
     */
    @Nullable
    private static String getSourceDescription(@NotNull DBRProgressMonitor monitor, @Nullable Object source) throws DBException {
        if (source instanceof DBPObjectWithLazyDescription lazyDescribed) {
            try {
                return lazyDescribed.getDescription(monitor);
            } catch (DBException e) {
                if (monitor.isCanceled()) {
                    throw e;
                }
                log.warn("Comment of '" + (source instanceof DBPNamedObject named ? DBUtils.getObjectFullName(named, DBPEvaluationContext.UI) : source)
                    + "' can't be read and is not copied: " + e.getMessage(), e);
                return null;
            }
        }
        return source instanceof DBPObjectWithDescription described && !(source instanceof SQLQueryContainer) ? described.getDescription() : null;
    }

    private static void transferComment(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext commandContext,
        @NotNull DBSObject target,
        @Nullable String description
    ) {
        if (CommonUtils.isEmpty(description) || !(target instanceof DBSDescriptionEditable descEditable)) {
            return;
        }
        PropertySourceEditable propertySource = new PropertySourceEditable(commandContext, target, target);
        propertySource.collectProperties();
        DBPPropertyDescriptor descProperty = propertySource.getProperty(DBConstants.PROP_ID_DESCRIPTION);
        if (descProperty instanceof ObjectPropertyDescriptor objectProperty) {
            if (objectProperty.isEditPossible(target)) {
                propertySource.setPropertyValue(monitor, target, objectProperty, description);
            }
        } else {
            descEditable.setDescription(description);
        }
    }

    /**
     * Whether the user chose the character set or the collation of the new table, which its columns must follow then. The
     * mapping holds only the properties that were changed (by id only in a saved task), never those the new table has itself.
     */
    private static boolean isTableCollationSet(
        @Nullable Map<DBPPropertyDescriptor, Object> changedProperties,
        @NotNull DatabaseMappingContainer containerMapping
    ) {
        if (!CommonUtils.isEmpty(changedProperties)) {
            return changedProperties.keySet().stream().anyMatch(property -> TABLE_COLLATION_PROPERTIES.contains(property.getId()));
        }
        Map<String, Object> saved = containerMapping.getRawChangedPropertiesMap();
        return saved != null && saved.keySet().stream().anyMatch(TABLE_COLLATION_PROPERTIES::contains);
    }

    public static void applyPropertyChanges(
        @Nullable DBRProgressMonitor monitor,
        @Nullable Map<DBPPropertyDescriptor, Object> changedProperties,
        @Nullable DBECommandContext commandContext,
        @Nullable DatabaseMappingContainer containerMapping,
        @NotNull DBSEntity table
    ) {
        PropertySourceEditable propertySource = new PropertySourceEditable(commandContext, table, table);
        if (CommonUtils.isEmpty(changedProperties) && containerMapping != null
            && !CommonUtils.isEmpty(containerMapping.getRawChangedPropertiesMap())) {
            // Probably it is the task with saved properties map
            // But this map has only the id of ObjectPropertyDescriptor
            // So we should find the correct properties and bound them
            propertySource.collectProperties();
            Map<String, Object> rawChangedPropertiesMap = containerMapping.getRawChangedPropertiesMap();
            for (Map.Entry<String, Object> entry : rawChangedPropertiesMap.entrySet()) {
                DBPPropertyDescriptor property = propertySource.getProperty(entry.getKey());
                if (property != null) {
                    propertySource.addChangedProperties(property, entry.getValue());
                }
            }
            changedProperties = propertySource.getChangedPropertiesValues();
        }
        if (!CommonUtils.isEmpty(changedProperties)) {
            for (Map.Entry<DBPPropertyDescriptor, Object> entry : changedProperties.entrySet()) {
                propertySource.setPropertyValue(monitor, table, (ObjectPropertyDescriptor) entry.getKey(), entry.getValue());
            }
        }
    }

    @NotNull
    private static String getTableFinalName(
        @NotNull String targetName,
        @NotNull Class<? extends DBSObject> tableClass,
        @Nullable DBSEntity table,
        boolean extraTransform
    ) throws DBException {
        if (table == null) {
            throw new DBException("Internal error - target table not set");
        }
        if (table.getDataSource() == null) {
            return targetName;
        }
        String tableFinalName;
        if (extraTransform) {
            tableFinalName = getTransformedName(table.getDataSource(), targetName, false);
        } else {
            tableFinalName = DBObjectNameCaseTransformer.transformName(table.getDataSource(), targetName);
        }
        if (table instanceof DBPNamedObject2 namedObject2 && tableFinalName != null) {
            namedObject2.setName(tableFinalName);
        } else {
            throw new DBException("Table name cannot be set for " + tableClass.getName());
        }
        return tableFinalName;
    }

    @NotNull
    static DBEPersistAction generateTargetAttributeDDL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSource dataSource,
        @NotNull DatabaseMappingAttribute attribute
    ) {
        StringBuilder sql = new StringBuilder(500);
        sql.append("ALTER TABLE ").append(DBUtils.getObjectFullName(attribute.getParent().getTarget(), DBPEvaluationContext.DDL))
            .append(" ADD ");
        appendAttributeClause(monitor, dataSource, sql, attribute);
        return new SQLDatabasePersistAction(sql.toString());
    }

    private static void appendAttributeClause(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSource dataSource,
        @NotNull StringBuilder sql,
        @NotNull DatabaseMappingAttribute attr
    ) {
        String attrName = getTransformedName(dataSource, attr.getTargetName(), false);
        sql.append(DBUtils.getQuotedIdentifier(dataSource, attrName)).append(" ").append(attr.getTargetType(dataSource, true));
        String collation = attr.getTargetCollation(monitor);
        if (!CommonUtils.isEmpty(collation)) {
            sql.append(" COLLATE ").append(collation);
        }
        if (SQLUtils.getDialectFromDataSource(dataSource).supportsNullability()) {
            if (attr.getSource() != null && attr.getSource().isRequired()) {
                sql.append(" NOT NULL");
            }
        }
    }

    /**
     * @param applied how many of the actions are applied: all of them, or after a cancel or an error the first ones that stay in
     *     the database
     * @param error the error of the next action, null after a cancel
     */
    public record DDLResult(int applied, @Nullable DBException error) {
    }

    /**
     * Runs the DDL of a target and commits it. After a cancel or an error, the statements that ran are rolled back where the
     * session is in a transaction that holds DDL (the caller ended the user's own before, so it has only these statements).
     */
    @NotNull
    public static DDLResult executeDDL(@NotNull DBCSession session, @NotNull DBEPersistAction[] actions) throws DBException {
        if (actions.length == 0) {
            return new DDLResult(0, null);
        }
        ensureHasEditMetadataPermission(session.getDataSource().getContainer());
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(session.getExecutionContext());
        boolean inTransaction = txnManager != null && txnManager.isSupportsTransactions() && !txnManager.isAutoCommit();
        // Process actions
        int applied = 0;
        DBException error = null;
        try {
            // One by one: an error doesn't tell how many ran before it
            while (applied < actions.length && DBExecUtils.executePersistActions(session, new DBEPersistAction[]{actions[applied]}) > 0) {
                applied++;
            }
        } catch (DBException e) {
            error = e;
        }
        if (inTransaction) {
            if (applied < actions.length && !txnManager.isDdlCommitting()) {
                try {
                    txnManager.rollback(session, null);
                } catch (DBException e) {
                    if (error == null) {
                        throw e;
                    }
                    error.addSuppressed(e);
                }
                return new DDLResult(0, error);
            }
            if (error == null) {
                // Commit DDL changes
                txnManager.commit(session);
            }
        }
        return new DDLResult(applied, error);
    }

    @Nullable
    static DBSDataManipulator createTargetDynamicTable(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull DBSObjectContainer schema,
        @NotNull DatabaseMappingContainer containerMapping,
        boolean recreate
    ) throws DBException {
        ensureHasEditMetadataPermission(executionContext.getDataSource().getContainer());
        final DBERegistry editorsRegistry = DBWorkbench.getPlatform().getEditorsRegistry();

        Class<? extends DBSObject> tableClass = getTableClass(monitor, schema);
        SQLObjectEditor tableManager = getTableManager(editorsRegistry, tableClass);
        DBECommandContext commandContext = new TargetCommandContext(executionContext);
        Map<String, Object> options = new HashMap<>();
        options.put(SQLObjectEditor.OPTION_SKIP_CONFIGURATION, true);
        if (recreate && containerMapping.getTarget() != null) {
            tableManager.deleteObject(commandContext, containerMapping.getTarget(), options);
            commandContext.saveChanges(monitor, options);
        }
        DBSObject targetEntity = tableManager.createNewObject(monitor, commandContext, schema, null, options);
        if (targetEntity == null) {
            throw new DBException("Null target entity returned");
        }
        if (targetEntity instanceof DBPNamedObject2) {
            ((DBPNamedObject2) targetEntity).setName(containerMapping.getTargetName());
        } else {
            throw new DBException("Can not set name for target entity '" + targetEntity.getClass().getName() + "'");
        }
        commandContext.saveChanges(monitor, options);
        if (targetEntity instanceof DBSDataManipulator dataManipulator) {
            if (targetEntity instanceof DBSDocumentContainer && tableManager.getObjectsCache(targetEntity) == null) {
                return dataManipulator;
            }
            return null;
        }
        throw new DBException("Target entity doesn't support data manipulation: '" + targetEntity.getClass().getName() + "'");
    }

    @NotNull
    public static Pair<DBPDataKind, String> getDataType(@Nullable String value) {
        if (CommonUtils.isEmpty(value)) {
            return DATA_TYPE_UNKNOWN;
        }

        char firstChar = value.charAt(0);
        if (isNumericStart(firstChar)) {
            Pair<DBPDataKind, String> numeric = tryClassifyNumber(value);
            if (numeric != null) {
                return numeric;
            }
        }

        if (value.equalsIgnoreCase("true") || value.equalsIgnoreCase("false")) {
            return DATA_TYPE_BOOLEAN;
        }
        if (!SQLUtils.isLatinLetter(firstChar)) {
            return DATA_TYPE_NATIONAL_STRING;
        }
        return DATA_TYPE_STRING;
    }

    private static boolean isNumericStart(char c) {
        return Character.isDigit(c) || c == '+' || c == '-' || c == '.';
    }

    @Nullable
    private static Pair<DBPDataKind, String> tryClassifyNumber(@NotNull String value) {
        try {
            Integer.parseInt(value);
            return DATA_TYPE_INTEGER;
        } catch (NumberFormatException ignore) {
        }
        try {
            Long.parseLong(value);
            return DATA_TYPE_BIGINT;
        } catch (NumberFormatException ignore) {
        }
        try {
            Double.parseDouble(value);
            return DATA_TYPE_REAL;
        } catch (NumberFormatException ignore) {
            return null;
        }
    }

    private static void ensureHasEditMetadataPermission(@NotNull DBPDataSourceContainer container) throws DBCException {
        if (!container.hasModifyPermission(DBPDataSourcePermission.PERMISSION_EDIT_METADATA)) {
            throw new DBCException("New table creation in database [" + container.getName() + "] restricted by connection configuration");
        }
    }

    public static class TargetCommandContext extends AbstractCommandContext implements DBETransientObjectContext {
        public TargetCommandContext(DBCExecutionContext executionContext) {
            super(executionContext, true);
        }
    }
}
