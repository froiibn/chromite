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
package com.seizia.chromite.ext.postgresql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.postgresql.model.lock.PostgreLockManager;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectLookupCache;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSTypedObject;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

/**
 * PostgreServerExtension
 *
 * 설계(Chromite): 열 질의에 넣는 카탈로그 질의가 모든 서버 형식에서 되는지 알 수 없으면 그 질의를 기능으로 가린다. 질의 하나가 실패하면 그 서버는
 * 열을 하나도 읽지 못하기 때문이다. 기본값은 거짓이고, 카탈로그가 PostgreSQL과 같다고 알려진 서버 형식만 켠다.
 *
 * 변경 이력:
 * - 2026-12-20 {@link #supportsSerialSequenceCatalog}: 열을 serial로 읽는 판단을 카탈로그로 하는 서버 형식(PostgreSQL)만 켬
 *   (결함 567, docs/chromite/postgresql-schema-ddl.md "serial로 읽는 열")
 * - 2026-12-26 {@link #supportsMaterializedViewDataChanges}: 구체화된 뷰가 행 변경을 받는지를 서버 형식이 답함
 *   (작업 761, docs/chromite/materialized-view-data-changes.md)
 * - 2026-12-29 {@link #isStartSearchPathQuery}: 세션이 시작할 때의 경로는 한 번만 읽음 (작업 1139,
 *   docs/chromite/transactions.md "첫 질의 전의 트랜잭션")
 * - 2027-01-02 {@link #supportsUnlimitedNumeric}: 다른 DB의 정밀도 없는 수를 numeric으로 만들어도 되는지를 서버 형식이 답함 (작업 1405,
 *   docs/chromite/swing-data-transfer.md "정밀도 없는 수")
 * - 2027-01-02 {@link #supportsBaseColumnsInResults}: 결과 열이 어느 테이블의 열인지 서버가 알려 주는 말을 믿어도 되는지를 서버 형식이 답함
 *   (작업 1027, docs/chromite/swing-grid-editing.md "PostgreSQL이 알려 주는 열")
 */
public interface PostgreServerExtension {
    @NotNull
    String getServerTypeName();

    boolean supportsTransactions();

    boolean supportsOids();

    boolean supportsIndexes();

    /** True if supports foreign/imported keys */
    boolean supportsForeignKeys();

    boolean supportsMaterializedViews();

    /** True if the server may accept changed rows (INSERT, UPDATE, DELETE, TRUNCATE) in a materialized view */
    boolean supportsMaterializedViewDataChanges();

    boolean supportsPartitions();

    boolean supportsInheritance();

    boolean supportsTriggers();

    boolean supportsEventTriggers();

    /** True if supports objects dependencies metadata reading */
    boolean supportsDependencies();

    boolean supportsFunctionDefRead();

    boolean supportsFunctionCreate();

    boolean supportsRules();

    boolean supportsRowLevelSecurity();

    boolean supportsExtensions();

    boolean supportsEncodings();

    boolean supportsCollations();

    /**
     * True if database can read data from the pg_catalog.pg_language system view.
     */
    boolean supportsLanguages();

    boolean supportsTablespaces();

    boolean supportsSequences();

    @NotNull
    PostgreSequence createSequence(@NotNull PostgreSchema schema);

    boolean supportsRoles();

    boolean supportsSessionActivity();

    boolean supportsLocks();

    @NotNull
    default String getLocksQuery(@NotNull JDBCSession session) throws SQLException {
        return PostgreLockManager.LOCK_QUERY;
    }

    @NotNull
    default String getLockItemsQuery() {
        return PostgreLockManager.LOCK_ITEM_QUERY;
    }

    boolean supportsForeignServers();

    boolean supportsAggregates();

    boolean supportsResultSetLimits();

    boolean supportsClientInfo();

    boolean supportsStandardSearchPath();

    @NotNull
    default String getSearchPathQuery() {
        return "SELECT reset_val FROM pg_settings WHERE name = 'search_path'";
    }

    /**
     * Whether {@link #getSearchPathQuery} reads the path the session started with, which one read is enough for.
     */
    default boolean isStartSearchPathQuery() {
        return true;
    }

    boolean supportsRelationSizeCalc();

    boolean supportsExplainPlan();

    boolean supportsExplainPlanXML();

    boolean supportsExplainPlanVerbose();

    boolean supportsDatabaseDescription();

    boolean supportsTemporalAccessor();

    boolean supportsTablespaceLocation();

    boolean supportsTemplates();

    // Stored procedures support (workarounds for Redshift mostly)
    boolean supportsStoredProcedures();

    default boolean supportsProcedureReturnValue() {
        return false;
    }

    @NotNull
    String getProceduresSystemTable();
    @NotNull
    String getProceduresOidColumn();

    // Table DDL extraction
    @Nullable
    String readTableDDL(@NotNull DBRProgressMonitor monitor, @NotNull PostgreTableBase table) throws DBException;

    /** View/Materialized view DDL extraction */
    @Nullable
    String readViewDDL(@NotNull DBRProgressMonitor monitor, @NotNull PostgreViewBase view) throws DBException;

    // Custom schema cache.
    @NotNull
    JDBCObjectLookupCache<PostgreDatabase, PostgreSchema> createSchemaCache(@NotNull PostgreDatabase database);

    /**
     * @return relation or null if this relation type is not supported
     */
    @Nullable
    PostgreTableBase createRelationOfClass(
        @NotNull PostgreSchema schema,
        @NotNull PostgreClass.RelKind kind,
        @NotNull JDBCResultSet dbResult
    );

    @NotNull
    PostgreTableBase createNewRelation(
        @NotNull DBRProgressMonitor monitor,
        @NotNull PostgreSchema schema,
        @NotNull PostgreClass.RelKind kind,
        @Nullable Object copyFrom
    ) throws DBException;

    void configureDialect(@NotNull PostgreDialect dialect);

    @NotNull
    String getTableModifiers(
        @NotNull DBRProgressMonitor monitor,
        @NotNull PostgreTableBase tableBase,
        boolean alter,
        @NotNull String delimiter
    ) throws DBException;

    // Initializes SSL config if SSL wasn't enabled explicitly. By default disables SSL explicitly.
    void initDefaultSSLConfig(@NotNull DBPConnectionConfiguration connectionInfo, @NotNull Map<String, String> props);

    @NotNull
    List<PostgrePrivilege> readObjectPermissions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull PostgreTableBase object,
        boolean includeNestedObjects
    ) throws DBException;

    @NotNull
    Map<String, String> getDataTypeAliases();

    boolean supportsTableStatistics();

    // True if driver returns source table name in ResultSetMetaData.
    // It works for original PG driver but doesn't work for many forks (e.g. Redshift).
    boolean supportsEntityMetadataInResults();

    /**
     * True if the server names the table column of a result column also behind aliases, subqueries and CTEs. The grid writes
     * to that column, so only server types where this was checked say so.
     */
    boolean supportsBaseColumnsInResults();

    /** True if supports special column with check constraint expression */
    boolean supportsPGConstraintExpressionColumn();

    /** True if supports special "Has OIDs" metadata column*/
    boolean supportsHasOidsColumn();

    /** True if supports NULL/NOT NULL column data types modifiers */
    boolean supportsColumnsRequiring();

    boolean supportsDatabaseSize();

    boolean isAlterTableAtomic();

    // Roles

    boolean supportsSuperusers();

    boolean supportsRolesWithCreateDBAbility();

    /** True if supports role replication parameter.
     * "A role must have this attribute (or be a superuser) in order to be able to connect to the server in replication mode (physical or logical replication)
     * and in order to be able to create or drop replication slots."
     * */
    boolean supportsRoleReplication();

    /** True if supports role BYPASSRLS parameter.
     * "These clauses determine whether a role bypasses every row-level security (RLS) policy."
     * */
    boolean supportsRoleBypassRLS();

    /**
     * Determines whether the database supports syntax like {@code COMMENT ON ROLE roleName IS 'comment'} or not
     */
    boolean supportsCommentsOnRole();

    /**
     * Determines whether the database supports syntax like {@code ALTER DEFAULT PRIVILEGES FOR roleName...} or not
     */
    boolean supportsDefaultPrivileges();

    // Data types

    /** True if supports serials - serial types are auto-incrementing integer data types */
    boolean supportSerialTypes();

    /**
     * True if the column query may read the sequence a column makes as serial from the catalog (pg_depend, pg_get_expr,
     * regclass text, pg_sequence from 10) and decide serial columns by it. False keeps the older rule (the default's text holds
     * {@code <table>_<column>_seq}) for server types whose catalog is not known to give the same answers.
     */
    boolean supportsSerialSequenceCatalog();

    /** True if supports external types - types from another databases (like Athena). These types in this case will be turned into fake types */
    boolean supportsExternalTypes();

    /**
     * True if a numeric column without precision holds numbers of any length with any number of decimals. In Redshift it is
     * numeric(18,0), which rounds every fraction away.
     */
    boolean supportsUnlimitedNumeric();

    boolean supportsBackslashStringEscape();

    /** The ability to disable triggers need for the data transfer */
    boolean supportsDisablingAllTriggers();

    /** True if supports table generated columns */
    boolean supportsGeneratedColumns();

    /** True if supports table rowid columns. Rowid columns usually replace primary key in the table */
    boolean isHiddenRowidColumn(@NotNull PostgreAttribute<?> attribute);

    /** Nor all databases support all types of columns. Also, some databases return comments with table DDL from the server-side */
    boolean supportsShowingOfExtraComments();

    boolean supportsKeyAndIndexRename();

    /** True if supports altered storage strategies (TOAST) */
    boolean supportsAlterStorageStrategy();
    boolean supportsStorageModifier();

    /** Makes it possible to change the name of the user of the current user via UI */
    boolean supportsAlterUserChangePassword();

    /** COPY FROM STDIN is special command for the better table insert performance */
    boolean supportsCopyFromStdIn();

    int getParameterBindType(@NotNull DBSTypedObject type, @NotNull Object value);

    /** Necessary for the "Truncate table" tool */
    int getTruncateToolModes();

    boolean supportsAcl();

    boolean supportsCustomDataTypes();

    boolean supportsDistinctForStatementsWithAcl();

    /** True if supports operator families as access methods (System Info) */
    boolean supportsOpFamily();

    /**
     * Determines whether the database supports syntax
     * like {@code ALTER TABLE tableName ALTER COLUMN columnName USING columnName::dataTypeName} or not
     */
    boolean supportsAlterTableColumnWithUSING();

    /**
     * Determines whether the database supports syntax
     * like {@code ALTER TABLE schema.view RENAME TO schema.view_new}
     * or use standard {@code ALTER VIEW schema.view RENAME TO schema.view_new}.
     */
    boolean supportsAlterTableForViewRename();

    /**
     * True if database can use pg_dump and pg_restore clients without errors.
     */
    boolean supportsNativeClient();

    boolean supportsJobs();

    /**
     * Determines if the provided object is a PostgreSQL-specific object (PGObject) like {@code com.amazon.redshift.util.RedshiftObject}.
     */
    boolean isPGObject(@NotNull Object object);
}
