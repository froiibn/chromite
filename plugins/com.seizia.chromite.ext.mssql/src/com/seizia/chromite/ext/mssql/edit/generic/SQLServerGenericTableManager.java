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
package com.seizia.chromite.ext.mssql.edit.generic;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.edit.GenericTableManager;
import com.seizia.chromite.ext.generic.model.GenericTableBase;
import com.seizia.chromite.ext.generic.model.GenericTableForeignKey;
import com.seizia.chromite.ext.generic.model.GenericTableIndex;
import com.seizia.chromite.ext.generic.model.GenericUniqueKey;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.ext.mssql.model.generic.SQLServerGenericForeignKey;
import com.seizia.chromite.ext.mssql.model.generic.SQLServerGenericIndex;
import com.seizia.chromite.ext.mssql.model.generic.SQLServerGenericTable;
import com.seizia.chromite.ext.mssql.model.generic.SQLServerGenericTableColumn;
import com.seizia.chromite.ext.mssql.model.generic.SQLServerGenericUniqueKey;
import com.seizia.chromite.ext.mssql.model.generic.SQLServerMetaModel;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * SQLServerGenericTableManager
 *
 * 설계: 저장된 테이블의 DDL이 주석을 쓰라고 하면({@code OPTION_INCLUDE_COMMENTS}) 전용 드라이버의 테이블 DDL({@code SQLServerBaseTableManager})처럼
 * 설명({@code MS_Description})을 테이블 문장들 뒤에 쓴다: 테이블, 열 선언이 이름을 붙인 기본값 제약 조건, {@code CREATE TABLE} 안의 기본 키·고유
 * 키(와 키가 만든 인덱스), 외래 키, 그리고 DDL이 {@code CREATE INDEX}로 쓰는 인덱스. 문장은 개체의 DB의 프로시저라
 * ({@code <DB>.sys.sp_addextendedproperty}, 카탈로그가 없으면 세션의 DB) 세션의 DB와 관계없이 개체의 DB에 쓴다. 이 모델은 열의 설명을 읽지
 * 않으므로 열 설명은 없다. 외래 키를 테이블 밖에서 따로 쓰는 글({@code OPTION_DDL_SKIP_FOREIGN_KEYS}과 {@code OPTION_DDL_ONLY_FOREIGN_KEYS}:
 * DDL 탭, 여러 테이블·스키마 DDL)에서는 외래 키의 설명을 그 문장을 쓰는 {@link SQLServerGenericForeignKeyManager}가 쓴다. 테이블 DDL은 그
 * 관리자를 자식 형식({@code CHILD_TYPES})으로 찾으므로 외래 키의 자식 형식을 {@link SQLServerGenericForeignKey}로, 키의 자식 형식을
 * {@link SQLServerGenericUniqueKey}({@link SQLServerGenericUniqueKeyManager}: 비클러스터형 기본 키)로 둔다. SQL Server 테이블의 DDL은
 * 따로 선 {@code CREATE INDEX} 가운데 클러스터형 인덱스를 먼저 쓴다({@link #getNestedOrderedCommands}): 앞선 비클러스터형 인덱스는 힙에
 * 만들어졌다가 클러스터형 인덱스를 만들 때 다시 만들어진다. Sybase 항목의 순서는 전과 같다.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 주석을 쓰는 테이블 DDL에 테이블·기본값 제약 조건·키·외래 키·인덱스의 설명을 씀({@link #addObjectExtraActions}).
 *   전에는 하나도 쓰지 않았다. 외래 키의 자식 형식을 SQLServerGenericForeignKey로 바꿔 따로 쓰는 외래 키 문장도 이 모듈의 관리자가 씀
 *   (결함 588, docs/chromite/model-fixes.md "일반 SQL Server 모델의 설명")
 * - 2026-12-20 Chromite: 키의 자식 형식을 SQLServerGenericUniqueKey로 바꿔 키 선언을 이 모듈의 관리자가 씀. SQL Server 테이블의 클러스터형
 *   인덱스를 다른 인덱스보다 먼저 씀. 인덱스는 이름 순이었다 (결함 612, docs/chromite/model-fixes.md "일반 SQL Server 모델의 클러스터형 인덱스")
 */
public class SQLServerGenericTableManager extends GenericTableManager {

    private static final Log log = Log.getLog(SQLServerGenericTableManager.class);

    private static final Class<? extends DBSObject>[] CHILD_TYPES = CommonUtils.array(
        SQLServerGenericTableColumn.class,
        SQLServerGenericUniqueKey.class,
        SQLServerGenericForeignKey.class,
        SQLServerGenericIndex.class
    );

    @NotNull
    @Override
    public Class<? extends DBSObject>[] getChildTypes() {
        return CHILD_TYPES;
    }

    /**
     * The table's statements in the generic order, except that on SQL Server the clustered index comes before the other
     * indexes (as the dedicated driver's table DDL writes it). The other indexes keep their order (by name). A primary key
     * is declared inside {@code CREATE TABLE}, before every index.
     */
    @NotNull
    @Override
    protected Collection<NestedObjectCommand> getNestedOrderedCommands(@NotNull StructCreateCommand structCommand) {
        Collection<NestedObjectCommand> ordered = super.getNestedOrderedCommands(structCommand);
        if (!(structCommand.getObject().getDataSource().getMetaModel() instanceof SQLServerMetaModel metaModel) || !metaModel.isSqlServer()) {
            return ordered;
        }
        List<NestedObjectCommand> commands = new ArrayList<>(ordered);
        // The generic order puts the indexes together: the clustered one moves to the place of the first
        int firstIndex = -1;
        List<NestedObjectCommand> clustered = new ArrayList<>();
        for (int i = 0; i < commands.size(); i++) {
            if (commands.get(i).getObject() instanceof GenericTableIndex index) {
                if (firstIndex < 0) {
                    firstIndex = i;
                }
                if (DBSIndexType.CLUSTERED.equals(index.getIndexType())) {
                    clustered.add(commands.get(i));
                }
            }
        }
        if (!clustered.isEmpty()) {
            commands.removeAll(clustered);
            commands.addAll(firstIndex, clustered);
        }
        return commands;
    }

    @Override
    protected void addObjectExtraActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull NestedObjectCommand<GenericTableBase, PropertyHandler> command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        super.addObjectExtraActions(monitor, executionContext, actions, command, options);
        GenericTableBase table = command.getObject();
        // The DDL of a saved table (not a save of its changed description), as the dedicated driver's table DDL
        if (table instanceof SQLServerGenericTable sqlServerTable && table.isPersisted() && table.getSchema() != null
            && !command.hasProperty(DBConstants.PROP_ID_DESCRIPTION) && CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS)
            && table.getDataSource().getMetaModel() instanceof SQLServerMetaModel metaModel && metaModel.readsDescriptions(table.getDataSource())) {
            for (String statement : getCommentStatements(monitor, sqlServerTable, options)) {
                actions.add(new SQLDatabasePersistAction("Set comment", statement));
            }
        }
    }

    /**
     * The statements of the descriptions the table DDL can carry, in the order of the dedicated driver's: the table, the
     * default constraints the column declarations name, the keys declared inside {@code CREATE TABLE} each followed by its
     * index's (the key's index is no {@code CREATE INDEX} of the DDL; the index has a description of its own), the foreign
     * keys declared there, then the indexes the DDL creates. A list that can't be read is left out (the DDL has a read error
     * comment in its place).
     */
    @NotNull
    private List<String> getCommentStatements(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLServerGenericTable table,
        @NotNull Map<String, Object> options
    ) {
        List<String> statements = new ArrayList<>();
        try {
            addStatement(statements, table, table.getDescription(monitor));
        } catch (DBException e) {
            log.debug("Can't read the description of " + table.getName(), e);
        }
        try {
            for (SQLServerGenericTableColumn column : CommonUtils.safeCollection(table.getAttributes(monitor))) {
                SQLServerGenericTable.DefaultConstraint constraint = DBUtils.isHiddenObject(column)
                    ? null : SQLServerGenericTableColumnManager.getDefaultConstraintNamedInDDL(monitor, column, options);
                if (constraint != null) {
                    addStatement(statements, table, constraint.description(), "constraint", constraint.name());
                }
            }
        } catch (DBException e) {
            log.debug("Can't read the default constraints of " + table.getName() + " for their descriptions", e);
        }
        List<GenericTableIndex> indexes = new ArrayList<>();
        try {
            if (!CommonUtils.getOption(options, DBPScriptObject.OPTION_SKIP_INDEXES)) {
                indexes.addAll(CommonUtils.safeCollection(table.getIndexes(monitor)));
            }
        } catch (DBException e) {
            log.debug("Can't read the indexes of " + table.getName() + " for their descriptions", e);
        }
        // The indexes of the keys the DDL declares: the DDL leaves them out (GenericTableManager.excludeFromDDL)
        Set<String> keyIndexes = new HashSet<>();
        try {
            if (!CommonUtils.getOption(options, DBPScriptObject.OPTION_SKIP_UNIQUE_KEYS)) {
                for (GenericUniqueKey key : CommonUtils.safeCollection(table.getConstraints(monitor))) {
                    if (!(key instanceof SQLServerGenericUniqueKey sqlServerKey) || !isIncludeConstraintInDDL(monitor, key)) {
                        continue;
                    }
                    addStatement(statements, table, sqlServerKey.getDescription(monitor), "constraint", key.getName());
                    keyIndexes.add(key.getName());
                    for (GenericTableIndex index : indexes) {
                        if (index instanceof SQLServerGenericIndex keyIndex && index.getName().equals(key.getName())) {
                            addStatement(statements, table, keyIndex.getDescription(monitor), "index", index.getName());
                        }
                    }
                }
            }
        } catch (DBException e) {
            log.debug("Can't read the keys of " + table.getName() + " for their descriptions", e);
        }
        try {
            if (!CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_SKIP_FOREIGN_KEYS)) {
                for (GenericTableForeignKey foreignKey : CommonUtils.safeCollection(table.getAssociations(monitor))) {
                    if (foreignKey instanceof SQLServerGenericForeignKey sqlServerForeignKey && !DBUtils.isHiddenObject(foreignKey)
                        && !DBUtils.isInheritedObject(foreignKey)) {
                        addStatement(statements, table, sqlServerForeignKey.getDescription(monitor), "constraint", foreignKey.getName());
                    }
                }
            }
        } catch (DBException e) {
            log.debug("Can't read the foreign keys of " + table.getName() + " for their descriptions", e);
        }
        for (GenericTableIndex index : indexes) {
            try {
                if (index instanceof SQLServerGenericIndex sqlServerIndex && !keyIndexes.contains(index.getName())
                    && isIncludeIndexInDDL(monitor, index)) {
                    addStatement(statements, table, sqlServerIndex.getDescription(monitor), "index", index.getName());
                }
            } catch (DBException e) {
                log.debug("Can't read the description of index " + index.getName(), e);
            }
        }
        return statements;
    }

    /**
     * The statement that sets the description of the table, or of its item of the level given, in the table's database;
     * none without a description.
     */
    private static void addStatement(
        @NotNull List<String> statements,
        @NotNull SQLServerGenericTable table,
        @Nullable String description,
        @NotNull String... itemLevel
    ) {
        if (CommonUtils.isEmpty(description)) {
            return;
        }
        String[] levels = new String[4 + itemLevel.length];
        levels[0] = "schema";
        levels[1] = table.getSchema().getName();
        levels[2] = "table";
        levels[3] = table.getName();
        System.arraycopy(itemLevel, 0, levels, 4, itemLevel.length);
        statements.add(SQLServerUtils.getLevelCommentStatement(table.getDataSource(),
            table.getCatalog() == null ? null : table.getCatalog().getName(), description, false, levels));
    }
}
