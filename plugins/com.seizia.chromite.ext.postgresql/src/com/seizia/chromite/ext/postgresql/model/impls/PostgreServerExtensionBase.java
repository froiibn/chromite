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
package com.seizia.chromite.ext.postgresql.model.impls;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.ext.postgresql.model.*;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * PostgreServerExtensionBase
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: {@link #supportsSerialSequenceCatalog}는 기본 거짓. 카탈로그가 같다고 알려진 서버 형식만 켠다(결함 567,
 *   docs/chromite/postgresql-schema-ddl.md)
 * - 2026-12-26 Chromite: {@link #supportsMaterializedViewDataChanges}는 기본 거짓. PostgreSQL과 그 계열은 구체화된 뷰의 행 변경을 늘
 *   거절한다(작업 761, docs/chromite/materialized-view-data-changes.md)
 * - 2026-12-29 Chromite: {@link #getTableModifiers}가 읽기 오류를 올림. 로그에만 남아 INHERITS, TABLESPACE, SERVER가 없는 문장이 나왔다.
 *   찾지 못한 상위 테이블도 오류이고, 찾지 못한 테이블스페이스는 주석이다
 *   (작업 1083, docs/chromite/table-ddl-read-errors.md)
 * - 2026-12-30 Chromite: {@link #getTableModifiers}: 테이블스페이스의 이름을 필요하면 따옴표로 쌈 (작업 1334,
 *   docs/chromite/quoted-names.md)
 * - 2027-01-02 Chromite: {@link #supportsUnlimitedNumeric}는 기본 거짓. 자릿수를 정하는 서버 형식이 있고, 거기서는 소수가 말없이 사라진다
 *   (작업 1405, docs/chromite/swing-data-transfer.md "정밀도 없는 수")
 * - 2027-01-02 Chromite: {@link #supportsBaseColumnsInResults}는 기본 거짓 (작업 1027, docs/chromite/swing-grid-editing.md
 *   "PostgreSQL이 알려 주는 열")
 * - 2027-01-02 Chromite: {@link #readObjectPermissions}: 읽지 못한 열 권한을 빈 권한과 구별함 (작업 1460, docs/chromite/postgresql-ddl-permissions.md)
 */
public abstract class PostgreServerExtensionBase implements PostgreServerExtension {

    public static final int TRUNCATE_TOOL_MODE_SUPPORT_ONLY_ONE_TABLE = 1;
    public static final int TRUNCATE_TOOL_MODE_SUPPORT_IDENTITIES = 1 << 1;
    public static final int TRUNCATE_TOOL_MODE_SUPPORT_CASCADE = 1 << 2;

    private static final Log log = Log.getLog(PostgreServerExtensionBase.class);

    protected final PostgreDataSource dataSource;

    protected PostgreServerExtensionBase(PostgreDataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public boolean supportsTransactions() {
        return true;
    }

    @Override
    public boolean supportsOids() {
        return true;
    }

    @Override
    public boolean supportsIndexes() {
        return true;
    }

    @Override
    public boolean supportsForeignKeys() {
        return true;
    }

    @Override
    public boolean supportsMaterializedViews() {
        return dataSource.isServerVersionAtLeast(9, 3);
    }

    @Override
    public boolean supportsMaterializedViewDataChanges() {
        return false;
    }

    @Override
    public boolean supportsPartitions() {
        return dataSource.isServerVersionAtLeast(10, 0);
    }

    @Override
    public boolean supportsInheritance() {
        return true;
    }

    @Override
    public boolean supportsTriggers() {
        return true;
    }

    @Override
    public boolean supportsEventTriggers() {
        return false;
    }

    @Override
    public boolean supportsDependencies() {
        return true;
    }

    @Override
    public boolean supportsFunctionCreate() {
        return true;
    }

    @Override
    public boolean supportsRules() {
        return true;
    }

    @Override
    public boolean supportsRowLevelSecurity() {
        return false;
    }

    @Override
    public boolean supportsExtensions() {
        return dataSource.isServerVersionAtLeast(9, 1);
    }

    @Override
    public boolean supportsEncodings() {
        return true;
    }

    @Override
    public boolean supportsCollations() {
        return dataSource.isServerVersionAtLeast(9, 1);
    }

    @Override
    public boolean supportsLanguages() {
        return true;
    }

    @Override
    public boolean supportsTablespaces() {
        return true;
    }

    @Override
    public boolean supportsSequences() {
        return true;//dataSource.isServerVersionAtLeast(10, 0);
    }

    @NotNull
    @Override
    public PostgreSequence createSequence(@NotNull PostgreSchema schema) {
        return new PostgreSequence(schema);
    }

    @Override
    public boolean supportsRoles() {
        return dataSource.isServerVersionAtLeast(8, 1);
    }

    @Override
    public boolean supportsSessionActivity() {
        return dataSource.isServerVersionAtLeast(9, 3);
    }

    @Override
    public boolean supportsLocks() {
        return dataSource.isServerVersionAtLeast(9, 3);
    }

    @Override
    public boolean supportsForeignServers() {
        return dataSource.isServerVersionAtLeast(8, 4);
    }

    @Override
    public boolean supportsAggregates() {
        return true;
    }

    @Override
    public boolean supportsResultSetLimits() {
        return true;
    }

    @Override
    public boolean supportsClientInfo() {
        return true;
    }

    @Override
    public boolean supportsStandardSearchPath() {
        return true;
    }

    @Nullable
    @Override
    public String readTableDDL(@NotNull DBRProgressMonitor monitor, @NotNull PostgreTableBase table) throws DBException {
        return null;
    }

    @Nullable
    @Override
    public String readViewDDL(@NotNull DBRProgressMonitor monitor, @NotNull PostgreViewBase view) throws DBException {
        return null;
    }

    @Override
    public boolean supportsTemplates() {
        return true;
    }

    @NotNull
    @Override
    public PostgreDatabase.SchemaCache createSchemaCache(@NotNull PostgreDatabase database) {
        return new PostgreDatabase.SchemaCache();
    }

    @Nullable
    @Override
    public PostgreTableBase createRelationOfClass(@NotNull PostgreSchema schema, @NotNull PostgreClass.RelKind kind, @NotNull JDBCResultSet dbResult) {
        if (kind == PostgreClass.RelKind.r) {
            return new PostgreTableRegular(schema, dbResult);
        } else if (kind == PostgreClass.RelKind.R) {
                return new PostgreTablePartition(schema, dbResult);    
        } else if (kind == PostgreClass.RelKind.v) {
            return new PostgreView(schema, dbResult);
        } else if (kind == PostgreClass.RelKind.m) {
            return new PostgreMaterializedView(schema, dbResult);
        } else if (kind == PostgreClass.RelKind.f) {
            return new PostgreTableForeign(schema, dbResult);
        } else if (kind == PostgreClass.RelKind.S) {
            return new PostgreSequence(schema, dbResult);
        } else if (kind == PostgreClass.RelKind.t) {
            return new PostgreTableRegular(schema, dbResult);
        } else if (kind == PostgreClass.RelKind.p) {
            return new PostgreTableRegular(schema, dbResult);
        } else {
            log.debug("Unsupported PG class: '" + kind + "'");
            return null;
        }
    }

    @NotNull
    @Override
    public PostgreTableBase createNewRelation(
        @NotNull DBRProgressMonitor monitor,
        @NotNull PostgreSchema schema,
        @NotNull PostgreClass.RelKind kind,
        @Nullable Object copyFrom
    ) throws DBException {
        if (kind == PostgreClass.RelKind.v) {
            return new PostgreView(schema);
        } else if (kind == PostgreClass.RelKind.m) {
            return new PostgreMaterializedView(schema);
        } else if (kind == PostgreClass.RelKind.f) {
            return new PostgreTableForeign(schema);
        } else if (kind == PostgreClass.RelKind.S) {
            return new PostgreSequence(schema);
        } else {
            if (copyFrom instanceof PostgreTableRegular) {
                return new PostgreTableRegular(monitor, schema, (PostgreTableRegular) copyFrom);
            }
            return new PostgreTableRegular(schema);
        }
    }

    @Override
    public boolean supportsRelationSizeCalc() {
        return true;
    }

    @Override
    public boolean supportsFunctionDefRead() {
        return dataSource.isServerVersionAtLeast(8, 4);
    }


    @Override
    public void configureDialect(@NotNull PostgreDialect dialect) {

    }

    @NotNull
    @Override
    public String getTableModifiers(@NotNull DBRProgressMonitor monitor, @NotNull PostgreTableBase tableBase, boolean alter, @NotNull String delimiter)
        throws DBException {
        StringBuilder ddl = new StringBuilder();
        if (tableBase instanceof PostgreTable table) {
            if (!alter) {
                final List<PostgreTableInheritance> superTables = table.getSuperInheritance(monitor);
                if (table.isSuperTableMissing() && !table.isPartition()) {
                    throw new DBException("Can't read the parent table of " + table.getFullyQualifiedName(DBPEvaluationContext.DDL));
                }
                if (!CommonUtils.isEmpty(superTables) && ! tableBase.isPartition()) {
                    ddl.append(delimiter).append("INHERITS (");
                    for (int i = 0; i < superTables.size(); i++) {
                        if (i > 0) ddl.append(",");
                        ddl.append(superTables.get(i).getAssociatedEntity().getFullyQualifiedName(DBPEvaluationContext.DDL));
                    }
                    ddl.append(")");
                }
                if (!CommonUtils.isEmpty(table.getPartitionKey())) {
                    ddl.append(delimiter).append("PARTITION BY ").append(table.getPartitionKey());
                }
            }
            if (tableBase instanceof PostgreTablePartition && !alter) {
                String expression = ((PostgreTablePartition) tableBase).getPartitionExpression();
                if (CommonUtils.isNotEmpty(expression)) {
                    ddl.append(" ").append(expression);
                }
            }
        }

        if (tableBase instanceof PostgreTableRegular) {
            if (!alter) {
                createUsingClause((PostgreTableRegular) tableBase, ddl);
            }
        }

        if (tableBase instanceof PostgreTableRegular table) {
            if (!alter) {
                ddl.append(createWithClause(table, tableBase));
            }
            boolean hasOtherSpecs = false;
            if (table.isTablespaceSpecified()) {
                PostgreTablespace tablespace = table.getTablespace(monitor);
                if (tablespace != null) {
                    if (!alter) {
                        ddl.append(delimiter).append("TABLESPACE ").append(DBUtils.getQuotedIdentifier(tablespace));
                    }
                    hasOtherSpecs = true;
                } else if (!alter) {
                    ddl.append(delimiter).append("/* TABLESPACE is not written: the tablespace of the table was not found */");
                    hasOtherSpecs = true;
                }
            }
            if (!alter && hasOtherSpecs) {
                ddl.append(delimiter);
            }
        } else if (tableBase instanceof PostgreTableForeign table) {
            String foreignServerName = table.getForeignServerName();
            if (CommonUtils.isEmpty(foreignServerName)) {
                PostgreForeignServer foreignServer = table.getForeignServer(monitor);
                if (foreignServer != null) {
                    foreignServerName = DBUtils.getQuotedIdentifier(foreignServer);
                } else if (table.isPersisted()) {
                    throw new DBException("Can't read the foreign server of table " + table.getFullyQualifiedName(DBPEvaluationContext.DDL));
                }
            }
            if (foreignServerName != null) {
                ddl.append(delimiter).append("SERVER ").append(foreignServerName);
            }
            String[] foreignOptions = table.getForeignOptions(monitor);
            if (!ArrayUtils.isEmpty(foreignOptions)) {
                ddl.append(delimiter).append("OPTIONS ").append(PostgreUtils.getOptionsString(table.getDataSource(), foreignOptions));
            }
        }
        tableBase.appendTableModifiers(monitor, ddl);

        return ddl.toString();
    }

    @Override
    public void initDefaultSSLConfig(@NotNull DBPConnectionConfiguration connectionInfo, @NotNull Map<String, String> props) {
        if (connectionInfo.getProperty(PostgreConstants.PROP_SSL) == null) {
            // We need to disable SSL explicitly (see #4928)
            props.put(PostgreConstants.PROP_SSL, "false");
        }
    }

    @NotNull
    @Override
    public List<PostgrePrivilege> readObjectPermissions(@NotNull DBRProgressMonitor monitor, @NotNull PostgreTableBase object, boolean includeNestedObjects) throws DBException {
        List<PostgrePrivilege> tablePermissions = PostgreUtils.extractPermissionsFromACL(monitor, object, object.getAcl(), false);
        if (!includeNestedObjects || tablePermissions == PostgreUtils.UNREAD_PERMISSIONS) {
            return tablePermissions;
        }
        tablePermissions = new ArrayList<>(tablePermissions);
        for (PostgreTableColumn column : CommonUtils.safeCollection(object.getAttributes(monitor))) {
            if (column.getAcl() == null || column.isHidden()) {
                continue;
            }
            Collection<PostgrePrivilege> columnPermissions = column.getPrivileges(monitor, true);
            if (columnPermissions == PostgreUtils.UNREAD_PERMISSIONS) {
                return PostgreUtils.UNREAD_PERMISSIONS;
            }
            tablePermissions.addAll(columnPermissions);
        }

        return tablePermissions;
    }

    @NotNull
    @Override
    public Map<String, String> getDataTypeAliases() {
        return PostgreConstants.DATA_TYPE_ALIASES;
    }

    @Override
    public boolean supportsTableStatistics() {
        return true;
    }

    @Override
    public boolean supportsEntityMetadataInResults() {
        return false;
    }

    @Override
    public boolean supportsBaseColumnsInResults() {
        return false;
    }

    @Override
    public boolean supportsExplainPlan() {
        return true;
    }

    @Override
    public boolean supportsExplainPlanXML() {
        return dataSource.isServerVersionAtLeast(9, 0);
    }

    @Override
    public boolean supportsExplainPlanVerbose() {
        return true;
    }

    @Override
    public boolean supportsDatabaseDescription() {
        return dataSource.isServerVersionAtLeast(9, 4);
    }

    @Override
    public boolean supportsTemporalAccessor() {
        // Disable temporal accessor (which stands for java.util.Date).
        // It doesn't make sense as PG server doesn't support timezones.
        // Everything is in UTC.
        return false;
    }

    @Override
    public boolean supportsTablespaceLocation() {
        return dataSource.isServerVersionAtLeast(9, 2);
    }

    @Override
    public boolean supportsStoredProcedures() {
        return dataSource.isServerVersionAtLeast(11, 0);
    }

    @NotNull
    @Override
    public String getProceduresSystemTable() {
        return "pg_proc";
    }

    @NotNull
    @Override
    public String getProceduresOidColumn() {
        return "oid";
    }

    public String createWithClause(PostgreTableRegular table, PostgreTableBase tableBase) {
        StringBuilder withClauseBuilder = new StringBuilder();

        boolean hasExtraOptions = dataSource.isServerVersionAtLeast(8, 2) && table.getRelOptions() != null;
        boolean tableSupportOids = table.getDataSource().getServerType().supportsOids() && table.isHasOids() && table.getDataSource().getServerType().supportsHasOidsColumn();

        List<String> extraOptions = new ArrayList<>();

        if (tableSupportOids) {
            extraOptions.add("OIDS=TRUE");
        }
        if (hasExtraOptions) {
            extraOptions.addAll(Arrays.asList(table.getRelOptions()));
        }

        if (!CommonUtils.isEmpty(extraOptions)) {
            withClauseBuilder.append("\nWITH (");
            for (int i = 0; i < extraOptions.size(); i++) {
                if (i > 0) {
                    withClauseBuilder.append(",");
                }
                withClauseBuilder.append("\n\t");
                withClauseBuilder.append(extraOptions.get(i));
            }
            withClauseBuilder.append("\n)");
        }

        return withClauseBuilder.toString();
    }

    public void createUsingClause(@NotNull PostgreTableRegular table, @NotNull StringBuilder ddl) {
        // Do nothing
    }

    @Override
    public boolean supportsPGConstraintExpressionColumn() {
        return true;
    }

    @Override
    public boolean supportsHasOidsColumn() {
        return true;
    }

    @Override
    public boolean supportsColumnsRequiring() {
        return true;
    }

    @Override
    public boolean supportsDatabaseSize() {
        return false;
    }

    @Override
    public boolean isAlterTableAtomic() {
        return false;
    }

    @Override
    public boolean supportsSuperusers() {
        return true;
    }

    @Override
    public boolean supportsRolesWithCreateDBAbility() {
        return supportsRoles();
    }

    @Override
    public boolean supportsRoleReplication() {
        return dataSource.isServerVersionAtLeast(9, 1);
    }

    @Override
    public boolean supportsRoleBypassRLS() {
        return dataSource.isServerVersionAtLeast(9, 5);
    }

    @Override
    public boolean supportsCommentsOnRole() {
        return supportsRoles();
    }

    @Override
    public boolean supportsDefaultPrivileges() {
        return dataSource.isServerVersionAtLeast(9, 0);
    }

    @Override
    public boolean supportSerialTypes() {
        return true;
    }

    @Override
    public boolean supportsSerialSequenceCatalog() {
        return false;
    }

    @Override
    public boolean supportsExternalTypes() {
        return false;
    }

    @Override
    public boolean supportsUnlimitedNumeric() {
        return false;
    }

    @Override
    public boolean supportsBackslashStringEscape() {
        return false;
    }

    @Override
    public boolean supportsDisablingAllTriggers() {
        return false;
    }

    @Override
    public boolean supportsGeneratedColumns() {
        return false;
    }

    @Override
    public boolean isHiddenRowidColumn(@NotNull PostgreAttribute<?> attribute) {
        return false;
    }

    @Override
    public boolean supportsShowingOfExtraComments() {
        return true;
    }

    @Override
    public boolean supportsKeyAndIndexRename() {
        return false;
    }

    @Override
    public boolean supportsAlterStorageStrategy() {
        return false;
    }

    @Override
    public boolean supportsStorageModifier() {
        return false;
    }

    @Override
    public boolean supportsAlterUserChangePassword() {
        return false;
    }

    @Override
    public boolean supportsCopyFromStdIn() {
        return false;
    }

    @Override
    public int getParameterBindType(@NotNull DBSTypedObject type, @NotNull Object value) {
        return Types.OTHER;
    }

    @Override
    public int getTruncateToolModes() {
        return TRUNCATE_TOOL_MODE_SUPPORT_ONLY_ONE_TABLE | TRUNCATE_TOOL_MODE_SUPPORT_IDENTITIES | TRUNCATE_TOOL_MODE_SUPPORT_CASCADE;
    }

    @Override
    public boolean supportsAcl() {
        return true;
    }

    @Override
    public boolean supportsCustomDataTypes() {
        return true;
    }

    @Override
    public boolean supportsDistinctForStatementsWithAcl() {
        return true;
    }

    @Override
    public boolean supportsOpFamily() {
        return  dataSource.isServerVersionAtLeast(8, 3);
    }

    @Override
    public boolean supportsAlterTableColumnWithUSING() {
        return dataSource.isServerVersionAtLeast(8, 0);
    }

    @Override
    public boolean supportsAlterTableForViewRename() {
        return false;
    }

    @Override
    public boolean supportsNativeClient() {
        return true;
    }

    @Override
    public boolean supportsJobs() {
        return false;
    }

    @Override
    public boolean isPGObject(@NotNull Object object) {
        String className = object.getClass().getName();
        return PostgreConstants.PG_OBJECT_CLASS.equals(className);
    }
}
