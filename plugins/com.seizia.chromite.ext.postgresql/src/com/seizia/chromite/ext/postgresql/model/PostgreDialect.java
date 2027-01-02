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
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.data.gis.handlers.GISGeometryLimits;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.ext.postgresql.internal.PostgreSQLMessages;
import com.seizia.chromite.ext.postgresql.model.data.PostgreBinaryFormatter;
import com.seizia.chromite.ext.postgresql.model.impls.PostgreServerPostgreSQL;
import com.seizia.chromite.ext.postgresql.model.impls.PostgreServerRisingWave;
import com.seizia.chromite.ext.postgresql.model.impls.materialize.PostgreServerMaterialize;
import com.seizia.chromite.ext.postgresql.model.impls.redshift.PostgreServerRedshift;
import com.seizia.chromite.ext.postgresql.sql.PostgreEscapeStringRule;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDBinaryFormatter;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCLogicalOperator;
import com.seizia.chromite.model.exec.DBCServerTransaction;
import com.seizia.chromite.model.exec.jdbc.JDBCDatabaseMetaData;
import com.seizia.chromite.model.exec.jdbc.JDBCServerSessionIdReader;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionProbe;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionStart;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.impl.jdbc.JDBCExecutionContext;
import com.seizia.chromite.model.impl.jdbc.JDBCSQLDialect;
import com.seizia.chromite.model.impl.sql.BasicSQLDialect;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.sql.SQLDialectFeatures;
import com.seizia.chromite.model.sql.*;
import com.seizia.chromite.model.sql.parser.SQLParserActionKind;
import com.seizia.chromite.model.sql.parser.rules.SQLDollarQuoteRule;
import com.seizia.chromite.model.sql.parser.tokens.SQLTokenType;
import com.seizia.chromite.model.sql.parser.tokens.predicates.TokenPredicateFactory;
import com.seizia.chromite.model.sql.parser.tokens.predicates.TokenPredicateNode;
import com.seizia.chromite.model.sql.parser.tokens.predicates.TokenPredicateSet;
import com.seizia.chromite.model.sql.parser.tokens.predicates.TokenPredicatesCondition;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.rdb.DBSProcedure;
import com.seizia.chromite.model.struct.rdb.DBSProcedureParameter;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;
import com.seizia.chromite.model.text.parser.TPRule;
import com.seizia.chromite.model.text.parser.TPRuleProvider;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.*;
import java.util.regex.Pattern;

/**
 * PostgreSQL dialect
 *
 * 설계: {@link #convertExternalDataType} maps foreign types that PostgreSQL knows under another name or that the
 * generic name search maps to the wrong kind (character LOBs became bytea, datetimeoffset lost its offset).
 *
 * 변경 이력:
 * - 2026-11-07 Chromite: data transfer type mapping — uniqueidentifier, character LOBs, timestamps with and without
 *   time zone (Oracle DATE has a time part); text and bytea never get a length (text(10485760) failed).
 * - 2026-11-07 Chromite: MariaDB uuid (a character type there) becomes uuid instead of varchar(36).
 * - 2026-11-07 Chromite: a one-bit BIT of another database (SQL Server bit) becomes boolean instead of bit.
 * - 2026-11-08 Chromite: a numeric without precision (display size 131089, e.g. an expression column of a query result)
 *   gets no modifiers in a new column; numeric(131089) failed (docs/chromite/swing-result-generate-sql.md).
 * - 2026-11-08 Chromite: {@link #probeTransaction}: what the session's transaction holds, asked from the server
 *   (docs/chromite/idle-transactions.md "PostgreSQL").
 * - 2026-11-09 Chromite: {@link #probeTransaction} also tells whether the transaction only reads (relation AccessShareLock
 *   and predicate SIReadLock only, no transaction id), for ending it in one click or automatically
 *   (docs/chromite/idle-transactions.md "조회만 한 트랜잭션 끝내기").
 * - 2026-11-28 Chromite: {@link #readServerSessionId}: the backend PID for the query window tab, from the driver without a
 *   statement (docs/chromite/swing-sql-editor-session-ui.md "탭의 세션 번호").
 * - 2026-12-08 Chromite: {@link #readDriverTransaction}: the protocol state {@link #probeTransaction} reads (one read, shared
 *   helpers), alone, for a commit the app must not send to an aborted transaction and for a typed COMMIT/END that ended
 *   one with a rollback (app change 287, docs/chromite/transactions.md "기록과 서버가 다를 때").
 * - 2026-12-17 Chromite: {@link #escapeScriptValue} quotes bit varying like bit; '101' was written as 101, an integer
 *   (defect 431, docs/chromite/swing-result-generate-sql.md "결과 칸의 SQL 값").
 * - 2026-12-19 Chromite: {@link #generateStoredProcedureCall} with cast parameters writes the cast type as SQL
 *   ({@link PostgreDataType#getTypeNameInSQL}); the display name made cast(:a as chr_470,d) and cast(:c as Other D) fail,
 *   and cast(:a as char) or cast(:b as bit) call no routine or cut the value (defect 470,
 *   docs/chromite/postgresql-type-names-in-sql.md).
 * - 2026-12-20 Chromite: {@link #makeRoutineBodyPredicates}: a function's or procedure's {@code BEGIN ATOMIC … END} body is
 *   one block of the statement; the script splitter ended the statement at the body's first ';' (defect 522,
 *   docs/chromite/swing-query-commands.md "PostgreSQL 스크립트 나누기").
 * - 2026-12-20 Chromite: {@link #isViewReplaceKeepingColumns}: {@code CREATE OR REPLACE VIEW} can't drop, rename or retype a
 *   column, so the schema compare script replaces a view in place only when its columns stay (defect 601,
 *   docs/chromite/schema-compare.md "뷰 바꾸기").
 * - 2026-12-25 Chromite: {@link #mustBeQuoted}: reading the server's type names, at the first query window or SQL preview,
 *   no longer changes which names are quoted (a column was name first and "name" later in the same session), and the
 *   reserved words listed as functions (current_date, localtime, …) are quoted (defect 709,
 *   docs/chromite/postgresql-type-names-in-sql.md "이름의 따옴표").
 * - 2026-12-26 Chromite: {@link #isTransactionAbortedByError}: the app's own statements in the user's session run in a
 *   savepoint (task 759, docs/chromite/transactions.md).
 * - 2026-12-27 Chromite: {@link #getSavepointQuery}: none on Redshift, Materialize and RisingWave, where the app's SAVEPOINT
 *   itself aborted the user's transaction (task 764, docs/chromite/transactions.md).
 * - 2026-12-27 Chromite: {@link #probeTransaction} tells of open cursors, and that settings and LISTEN are not in its answer:
 *   the app rolled back the user's transaction with them (task 769, docs/chromite/transactions.md).
 * - 2026-12-28 Chromite: {@link #isObjectNamePlain} on PostgreSQL itself: a DROP of the table "x", quotes included, dropped
 *   the table x. The other servers of this dialect were not checked (task 869, docs/chromite/model-fixes.md "따옴표로 싸인
 *   것처럼 보이는 이름").
 * - 2026-12-28 Chromite: {@link #escapeScriptValue} quotes the bits of a domain like those of its base type; they were a number,
 *   which the server refuses (task 1063, docs/chromite/swing-data-transfer.md "PostgreSQL 값의 글").
 * - 2026-12-28 Chromite: {@link #convertExternalDataType}: types only the source has no longer change their values without a
 *   message: Oracle ROWID was oid and its values NULL, SQL Server money was rounded to the two decimals of money, H2 CLOB was
 *   bytea (task 903, docs/chromite/swing-data-transfer.md "원본에만 있는 형식").
 * - 2026-12-28 Chromite: MySQL YEAR is int2, timestamp refused its values. Oracle SDO_GEOMETRY is text without PostGIS, not
 *   varchar(100) (task 903, docs/chromite/swing-data-transfer.md "대상이 거절하던 형식").
 * - 2026-12-29 Chromite: {@link #readBeforeFirstQuery}: {@link #probeTransaction} and the read of the current schema were the
 *   first query of the user's transaction, so SET TRANSACTION ISOLATION LEVEL after BEGIN was refused and the snapshot of
 *   REPEATABLE READ was too early (task 1139, docs/chromite/transactions.md "첫 질의 전의 트랜잭션").
 * - 2026-12-29 Chromite: DECFLOAT of H2 and DB2 is numeric. DECFLOAT(20) was numeric(20), without decimals (task 914,
 *   docs/chromite/swing-data-transfer.md "정밀도 없는 수").
 * - 2026-12-29 Chromite: {@link #isSameColumnName}: Redshift takes a and A for one column (task 1320,
 *   docs/chromite/swing-data-transfer.md "대상이 같은 이름으로 보는 두 열").
 * - 2027-01-02 Chromite: {@link #convertExternalDataType}: the geometries of other databases become geometry, without PostGIS text.
 *   MySQL's were bytea, point and polygon, which refused the values, or varchar(100) (task 1355, docs/chromite/swing-data-transfer.md "다른 DB의 기하를 옮길 새 열").
 * - 2027-01-02 Chromite: {@link #getUnlimitedDecimalType}: DECIMAL without precision of SQLite is numeric instead of double precision,
 *   which kept 16 digits (task 1405, docs/chromite/swing-data-transfer.md "정밀도 없는 수").
 * - 2027-01-02 Chromite: {@link #getColumnTypeModifiers} writes a scale below 0 (task 1422, docs/chromite/postgresql-negative-scale.md)
 * - 2027-01-02 Chromite: {@link #getCopiedType}: serial in a query result is copied to an integer column (task 1424,
 *   docs/chromite/swing-data-transfer.md "serial 열의 쿼리 결과")
 */
public class PostgreDialect extends JDBCSQLDialect implements TPRuleProvider, SQLDataTypeConverter,
    SQLDialectDDLExtension, SQLDialectSchemaController, JDBCTransactionProbe, JDBCServerSessionIdReader {

    private static final String TYPE_NUMERIC = "numeric"; //$NON-NLS-1$
    private static final String TYPE_DECIMAL = "decimal"; //$NON-NLS-1$
    /**
     * Largest precision of a numeric column (the server's NUMERIC_MAX_PRECISION).
     */
    private static final int NUMERIC_MAX_PRECISION = 1000;

    // The session's granted locks besides its own virtual transaction id. Relations below FirstNormalObjectId (16384)
    // are system catalogs and views, pg_locks among them: their AccessShareLock blocks nobody's DDL and the probe itself
    // takes the one on pg_locks. A transaction id is assigned by the first write or row lock (FOR UPDATE/SHARE); with a
    // write-mode relation lock it means changes. The fourth column: no granted lock but relation AccessShareLock and the
    // predicate SIReadLock of SERIALIZABLE (a plain read); a transaction id (any write or row lock), an advisory lock or a
    // stronger relation lock (LOCK TABLE, nextval's RowExclusiveLock on a sequence) means more than reads. The fifth: a
    // cursor this transaction opened (DECLARE, a refcursor of a function); one WITH HOLD from an earlier transaction
    // survives. The unnamed portal is this query's own, C_n are pgjdbc's portals of results read in parts.
    private static final String TRANSACTION_PROBE =
        "SELECT EXISTS (SELECT 1 FROM pg_catalog.pg_locks l WHERE l.pid = pg_catalog.pg_backend_pid() AND l.locktype = 'transactionid')" //$NON-NLS-1$
            + " AND EXISTS (SELECT 1 FROM pg_catalog.pg_locks l WHERE l.pid = pg_catalog.pg_backend_pid() AND l.locktype = 'relation'" //$NON-NLS-1$
            + " AND l.mode NOT IN ('AccessShareLock', 'RowShareLock') AND l.relation >= 16384)," //$NON-NLS-1$
            + " (SELECT count(*) FROM pg_catalog.pg_locks l WHERE l.pid = pg_catalog.pg_backend_pid() AND l.granted" //$NON-NLS-1$
            + " AND l.locktype NOT IN ('virtualxid', 'transactionid') AND (l.relation IS NULL OR l.relation >= 16384))," //$NON-NLS-1$
            + " pg_catalog.current_setting('transaction_isolation')," //$NON-NLS-1$
            + " NOT EXISTS (SELECT 1 FROM pg_catalog.pg_locks l WHERE l.pid = pg_catalog.pg_backend_pid() AND l.granted" //$NON-NLS-1$
            + " AND l.locktype <> 'virtualxid' AND (l.relation IS NULL OR l.relation >= 16384)" //$NON-NLS-1$
            + " AND NOT (l.mode IN ('AccessShareLock', 'SIReadLock') AND l.locktype IN ('relation', 'page', 'tuple')))," //$NON-NLS-1$
            + " EXISTS (SELECT 1 FROM pg_catalog.pg_cursors c WHERE c.name !~ '^(C_[0-9]+)?$'" //$NON-NLS-1$
            + " AND c.creation_time >= pg_catalog.transaction_timestamp())"; //$NON-NLS-1$
    private static final Pattern BEGINNING =
        Pattern.compile("(?:BEGIN|START\\s+TRANSACTION|SET\\s+TRANSACTION)\\b", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    private static final Pattern LOCKING = Pattern.compile("LOCK\\b", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    private static final Pattern SETTING = Pattern.compile(
        "(?:SET|RESET|SHOW|SAVEPOINT|RELEASE|LISTEN|UNLISTEN|NOTIFY)\\b", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    // A setting that decides the current schema or user
    private static final Pattern PLACE_SETTING = Pattern.compile(
        "^(?:SET|RESET)\\b.*(?:search_path|\\bschema\\b|\\brole\\b|\\bauthorization\\b|\\ball\\b)", //$NON-NLS-1$
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final String PROBE_SAVEPOINT = "chromite_txn_probe"; //$NON-NLS-1$

    @NotNull
    @Override
    public SQLDialectFeatures getDialectFeatures() {
        return DialectFeatures.INSTANCE;
    }

    /**
     * The backend PID pgjdbc received at login (BackendKeyData), without a statement: in manual commit the driver sends
     * BEGIN before any statement outside a transaction. Only PostgreSQL servers, as {@link #probeTransaction}.
     */
    @Nullable
    @Override
    public String readServerSessionId(@NotNull DBPDataSource dataSource, @NotNull Connection connection) {
        if (!(dataSource instanceof PostgreDataSource pgDataSource) || !(pgDataSource.getServerType() instanceof PostgreServerPostgreSQL)) {
            return null;
        }
        try {
            Object pid = connection.getClass().getMethod("getBackendPID").invoke(connection); //$NON-NLS-1$
            // 0 when the server sent no BackendKeyData
            return pid instanceof Integer number && number > 0 ? number.toString() : null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            // Not pgjdbc
            return null;
        }
    }

    /**
     * Redshift folds the ASCII letters of quoted names too, unless enable_case_sensitive_identifier is on (off by default). Its
     * driver answers as PostgreSQL's does.
     */
    @Override
    public boolean isSameColumnName(@NotNull String first, @NotNull String second) {
        return serverExtension instanceof PostgreServerRedshift
            // This flag alone folds ASCII letters only
            ? Pattern.compile(Pattern.quote(first), Pattern.CASE_INSENSITIVE).matcher(second).matches()
            : super.isSameColumnName(first, second);
    }

    /**
     * Redshift, Materialize and RisingWave have no SAVEPOINT (their lists of SQL commands). The other server types with
     * transactions behind this dialect document it.
     */
    @Nullable
    @Override
    public String getSavepointQuery(@NotNull String name) {
        return serverExtension instanceof PostgreServerRedshift || serverExtension instanceof PostgreServerMaterialize
            || serverExtension instanceof PostgreServerRisingWave ? null : super.getSavepointQuery(name);
    }

    /**
     * PostgreSQL servers only, as {@link #probeTransaction}: some other servers behind this dialect have no savepoints, and the
     * failed SAVEPOINT would itself abort the transaction. The driver's protocol state tells whether one is open: the queries of
     * {@link #probeTransaction} would be three more round trips, in which a stop by the user could hit the probe itself.
     */
    @Override
    public boolean isTransactionAbortedByError(@NotNull DBCExecutionContext context) {
        if (!(serverExtension instanceof PostgreServerPostgreSQL) || !(context instanceof JDBCExecutionContext jdbcContext)) {
            return false;
        }
        Connection connection = jdbcContext.getConnectionOrNull();
        try {
            return connection != null && (!connection.getAutoCommit() || "OPEN".equals(readProtocolState(connection))); //$NON-NLS-1$
        } catch (SQLException | ReflectiveOperationException | RuntimeException e) {
            // Not pgjdbc, or closed
            return false;
        }
    }

    /**
     * pgjdbc's protocol state (the server's ReadyForQuery status) tells without a round trip whether there is a
     * transaction: in manual commit the driver sends BEGIN before any statement outside one, so a query would start one.
     * Inside a transaction the locks decide: a plain SELECT keeps AccessShareLock on its tables to the end, which blocks
     * ALTER, DROP and TRUNCATE of another session; {@code SELECT 1} holds nothing. REPEATABLE READ and SERIALIZABLE keep
     * their snapshot. The query runs in a savepoint: an error (a statement timeout) would otherwise abort the user's
     * transaction. Only PostgreSQL servers; the other server types behind this dialect fall back to statement classification.
     * The transaction only reads ({@link DBCServerTransaction#readsOnly()}) in manual commit when it has no transaction
     * id and no lock but the AccessShareLock of its reads and the SIReadLock of SERIALIZABLE: every data change and row
     * lock assigns a transaction id first, also one made by a function called from a SELECT.
     * The answer may miss things ({@link DBCServerTransaction#mayHoldMore()}): a rollback also reverts every SET of the
     * transaction, not only SET LOCAL, and drops its LISTEN, its NOTIFY and an exported snapshot, and no view shows those.
     */
    @Nullable
    @Override
    public DBCServerTransaction probeTransaction(@NotNull DBPDataSource dataSource, @NotNull Connection connection) throws SQLException {
        if (!isPostgreSQLServer(dataSource)) {
            return null;
        }
        String state;
        try {
            state = readProtocolState(connection);
        } catch (ReflectiveOperationException | RuntimeException e) {
            // Not pgjdbc: without the protocol state a query could start a transaction
            return null;
        }
        DBCServerTransaction known = fromProtocolState(state);
        if (known != null) {
            return known;
        }
        if (!"OPEN".equals(state)) { //$NON-NLS-1$
            return DBCServerTransaction.FAILED;
        }
        Set<DBCServerTransaction.Hold> holds = EnumSet.noneOf(DBCServerTransaction.Hold.class);
        if (connection.getAutoCommit()) {
            // The driver never begins one in auto-commit mode
            holds.add(DBCServerTransaction.Hold.EXPLICIT);
        }
        boolean readLocksOnly = false;
        try (Statement statement = connection.createStatement()) {
            statement.setQueryTimeout(TIMEOUT_SECONDS);
            statement.execute("SAVEPOINT " + PROBE_SAVEPOINT); //$NON-NLS-1$
            try (ResultSet rs = statement.executeQuery(TRANSACTION_PROBE)) {
                if (rs.next()) {
                    if (rs.getBoolean(1)) {
                        holds.add(DBCServerTransaction.Hold.CHANGES);
                    }
                    if (rs.getLong(2) > 0) {
                        holds.add(DBCServerTransaction.Hold.LOCKS);
                    }
                    String isolation = rs.getString(3);
                    if ("repeatable read".equals(isolation) || "serializable".equals(isolation)) { //$NON-NLS-1$ //$NON-NLS-2$
                        holds.add(DBCServerTransaction.Hold.SNAPSHOT);
                    }
                    readLocksOnly = rs.getBoolean(4);
                    if (rs.getBoolean(5)) {
                        holds.add(DBCServerTransaction.Hold.CURSOR);
                    }
                }
            } catch (SQLException e) {
                statement.execute("ROLLBACK TO SAVEPOINT " + PROBE_SAVEPOINT); //$NON-NLS-1$
                statement.execute("RELEASE SAVEPOINT " + PROBE_SAVEPOINT); //$NON-NLS-1$
                throw e;
            }
            statement.execute("RELEASE SAVEPOINT " + PROBE_SAVEPOINT); //$NON-NLS-1$
        }
        // Reads only: no changes, not begun explicitly (auto-commit), and the locks are those of plain reads
        return DBCServerTransaction.holding(holds, readLocksOnly && !holds.contains(DBCServerTransaction.Hold.CHANGES)
            && !holds.contains(DBCServerTransaction.Hold.EXPLICIT), true);
    }

    /**
     * The protocol state {@link #probeTransaction} reads first, alone: no transaction, or one an error aborted (the server
     * ends it with a rollback at COMMIT). Only PostgreSQL servers, as {@link #probeTransaction}; another server type or
     * driver behind this dialect answers null (not known to be aborted).
     */
    @Nullable
    @Override
    public DBCServerTransaction readDriverTransaction(@NotNull DBPDataSource dataSource, @NotNull Connection connection) {
        if (!isPostgreSQLServer(dataSource)) {
            return null;
        }
        try {
            return fromProtocolState(readProtocolState(connection));
        } catch (ReflectiveOperationException | RuntimeException e) {
            // Not pgjdbc
            return null;
        }
    }

    private static boolean isPostgreSQLServer(@NotNull DBPDataSource dataSource) {
        return dataSource instanceof PostgreDataSource pgDataSource && pgDataSource.getServerType() instanceof PostgreServerPostgreSQL;
    }

    // pgjdbc's TransactionState (IDLE, OPEN, FAILED): the server's last ReadyForQuery status, kept by the driver
    @Nullable
    private static String readProtocolState(@NotNull Connection connection) throws ReflectiveOperationException {
        Object value = connection.getClass().getMethod("getTransactionState").invoke(connection); //$NON-NLS-1$
        return value == null ? null : value.toString();
    }

    // PostgreSQL runs these without a snapshot. Any other statement, more than one, and ROLLBACK TO are not judged
    @Nullable
    @Override
    public JDBCTransactionStart.Step readBeforeFirstQuery(@NotNull DBPDataSource dataSource, @NotNull String query) {
        if (!isPostgreSQLServer(dataSource)) {
            return null;
        }
        String text = getSingleStatement(query);
        if (text == null) {
            return null;
        }
        if (BEGINNING.matcher(text).lookingAt()) {
            return new JDBCTransactionStart.Step(EnumSet.of(DBCServerTransaction.Hold.EXPLICIT), false);
        }
        if (LOCKING.matcher(text).lookingAt()) {
            return new JDBCTransactionStart.Step(EnumSet.of(DBCServerTransaction.Hold.LOCKS), false);
        }
        if (SETTING.matcher(text).lookingAt()) {
            return new JDBCTransactionStart.Step(
                EnumSet.noneOf(DBCServerTransaction.Hold.class), PLACE_SETTING.matcher(text).find());
        }
        return null;
    }

    // The text without the comments before it and the ';' after it; null when it may be more than one statement
    @Nullable
    private static String getSingleStatement(@NotNull String query) {
        String text = query.strip();
        while (text.endsWith(";")) { //$NON-NLS-1$
            text = text.substring(0, text.length() - 1).stripTrailing();
        }
        if (text.indexOf(';') >= 0) {
            return null;
        }
        while (true) {
            int end;
            if (text.startsWith("--")) { //$NON-NLS-1$
                end = text.indexOf('\n');
            } else if (text.startsWith("/*")) { //$NON-NLS-1$
                end = text.indexOf("*/"); //$NON-NLS-1$
                int nested = text.indexOf("/*", 2); //$NON-NLS-1$
                if (nested >= 0 && nested < end) {
                    return null;
                }
                end = end < 0 ? end : end + 1;
            } else {
                return text;
            }
            if (end < 0) {
                return null;
            }
            text = text.substring(end + 1).stripLeading();
        }
    }

    // The answer the protocol state gives by itself; null for OPEN (the locks decide) and anything unknown
    @Nullable
    private static DBCServerTransaction fromProtocolState(@Nullable String state) {
        if ("IDLE".equals(state)) { //$NON-NLS-1$
            return DBCServerTransaction.NONE;
        }
        if ("FAILED".equals(state)) { //$NON-NLS-1$
            return DBCServerTransaction.holding(EnumSet.of(DBCServerTransaction.Hold.ABORTED));
        }
        return null;
    }

    private static class DialectFeatures extends SQLDialectFeatures {
        static final DialectFeatures INSTANCE = new DialectFeatures();

        @NotNull
        @Override
        public TrailingSelectIntoSupport getTrailingSelectIntoSupport() {
            return TrailingSelectIntoSupport.PROCEDURAL;
        }

        @Override
        public boolean areRoutineTableResultColumnsBodyVisible() {
            return true;
        }

        @NotNull
        @Override
        public Set<String> getSignatureModifierKeywords() {
            Set<String> keywords = new HashSet<>(super.getSignatureModifierKeywords());
            keywords.add("VARIADIC");
            return Set.copyOf(keywords);
        }

        /** PL/pgSQL nested blocks can shadow declarations in an enclosing block.
         *
         * @see <a href="https://www.postgresql.org/docs/current/plpgsql-structure.html">PL/pgSQL structure</a>
         */
        @NotNull
        @Override
        public LocalVariableShadowing getLocalVariableShadowing(@NotNull LocalVariableKind kind) {
            return LocalVariableShadowing.ALLOW_OUTER;
        }

        @Override
        public EnumSet<ProjectionAliasVisibilityScope> getProjectionAliasVisibilityScope() {
            return EnumSet.of(
                ProjectionAliasVisibilityScope.GROUP_BY,
                ProjectionAliasVisibilityScope.ORDER_BY
            );
        }

        @NotNull
        @Override
        public GlobalVariableInfo[] getGlobalVariables() {
            return new GlobalVariableInfo[]{
                new GlobalVariableInfo("current_date", PostgreSQLMessages.global_variable_current_date_description, DBPDataKind.DATETIME),
                new GlobalVariableInfo("current_time", PostgreSQLMessages.global_variable_current_time_description, DBPDataKind.DATETIME),
                new GlobalVariableInfo("current_timestamp", PostgreSQLMessages.global_variable_current_timestamp_description, DBPDataKind.DATETIME),
                new GlobalVariableInfo("localtime", PostgreSQLMessages.global_variable_localtime_description, DBPDataKind.DATETIME),
                new GlobalVariableInfo("localtimestamp", PostgreSQLMessages.global_variable_localtimestamp_description, DBPDataKind.DATETIME),
                new GlobalVariableInfo("current_role", PostgreSQLMessages.global_variable_user_description, DBPDataKind.STRING),
                new GlobalVariableInfo("current_user", PostgreSQLMessages.global_variable_user_description, DBPDataKind.STRING),
                new GlobalVariableInfo("current_catalog ", PostgreSQLMessages.global_variable_current_catalog_description, DBPDataKind.STRING),
                new GlobalVariableInfo("current_schema", PostgreSQLMessages.global_variable_current_schema_description, DBPDataKind.STRING),
                new GlobalVariableInfo("session_user", PostgreSQLMessages.global_variable_session_user_description, DBPDataKind.STRING),
                new GlobalVariableInfo("system_user", PostgreSQLMessages.global_variable_system_user_description, DBPDataKind.STRING),
                new GlobalVariableInfo("user", PostgreSQLMessages.global_variable_user_description, DBPDataKind.STRING)
            };
        }
    }

    public static final String[] POSTGRE_NON_TRANSACTIONAL_KEYWORDS = ArrayUtils.concatArrays(
        BasicSQLDialect.NON_TRANSACTIONAL_KEYWORDS,
        new String[]{
            "SHOW", "SET"
        }
    );

    private static final String[][] PG_STRING_QUOTES = {
        {"'", "'"}
    };

    // No block words: BEGIN is also a transaction command. DO $$ ... $$ bodies are quoted bodies (SQLDollarQuoteRule), and
    // a routine's BEGIN ATOMIC ... END body is a block by makeRoutineBodyPredicates only
    public static final String[][] BLOCK_BOUND_KEYWORDS = {
//        {SQLConstants.BLOCK_BEGIN, SQLConstants.BLOCK_END},
//        {"LOOP", "END LOOP"}
    };

    private static final String[] EXEC_KEYWORDS = {
        "CALL"
    };

    public static final String AUTO_INCREMENT_KEYWORD = "AUTO_INCREMENT";

    //region KeyWords

    public static String[] POSTGRE_EXTRA_KEYWORDS = new String[]{
        "ABSENT",
        "ACCORDING",
        "ADA",
        "ADMIN",
//            "ARRAY_AGG",
//            "ARRAY_MAX_CARDINALITY",
        "BASE64",
        "BEGIN_FRAME",
        "BEGIN_PARTITION",
        "BERNOULLI",
        "BIT_LENGTH",
        "BLOCKED",
        "BOM",
        //"BREADTH",
//            "CATALOG_NAME",
//            "CHARACTER_SET_CATALOG",
//            "CHARACTER_SET_NAME",
//            "CHARACTER_SET_SCHEMA",
//            "CLASS_ORIGIN",
        //"COBOL",
//            "COLLATION_CATALOG",
//            "COLLATION_NAME",
//            "COLLATION_SCHEMA",
//            "COLUMN_NAME",
//            "COMMAND_FUNCTION",
//            "COMMAND_FUNCTION_CODE",
//            "CONDITION_NUMBER",
//            "CONNECTION_NAME",
//            "CONSTRAINT_CATALOG",
//            "CONSTRAINT_NAME",
//            "CONSTRAINT_SCHEMA",
        "CONTROL",
//            "CURRENT_ROW",
//            "DATALINK",
//            "DATETIME_INTERVAL_CODE",
//            "DATETIME_INTERVAL_PRECISION",
        //"DB",
        "DLNEWCOPY",
        "DLPREVIOUSCOPY",
        "DLURLCOMPLETE",
        "DLURLCOMPLETEONLY",
        "DLURLCOMPLETEWRITE",
        "DLURLPATH",
        "DLURLPATHONLY",
        "DLURLPATHWRITE",
        "DLURLSCHEME",
        "DLURLSERVER",
        "DLVALUE",
        "DYNAMIC_FUNCTION",
        "DYNAMIC_FUNCTION_CODE",
        "EMPTY",
        "END_FRAME",
        "END_PARTITION",
        "ENFORCED",
        "EXIT",
        "EXPRESSION",
        //"FILE",
        "FIRST_VALUE",
        //"FLAG",
        //"FORTRAN",
        "FRAME_ROW",
        "FS",
        "GROUPS",
        //"HEX",
        //"ID",
        "IGNORE",
        "IMMEDIATELY",
        "INCLUDE",
        "INDENT",
        "INTEGRITY",
        "KEY_MEMBER",
        "LAG",
        "LAST_VALUE",
        "LEAD",
        "LIBRARY",
        "LIKE_REGEX",
        //"LINK",
//            "MAX_CARDINALITY",
//            "MESSAGE_LENGTH",
//            "MESSAGE_OCTET_LENGTH",
//            "MESSAGE_TEXT",
        //"MODULE",
        //"NAME",
        //"NAMES",
        "NAMESPACE",
        //"NFC",
        //"NFD",
        //"NFKC",
        //"NFKD",
        "NIL",
        "NTH_VALUE",
        "NTILE",
        "NULLABLE",
        "OCCURRENCES_REGEX",
//            "PARAMETER_MODE",
//            "PARAMETER_NAME",
//            "PARAMETER_ORDINAL_POSITION",
//            "PARAMETER_SPECIFIC_CATALOG",
//            "PARAMETER_SPECIFIC_NAME",
//            "PARAMETER_SPECIFIC_SCHEMA",
        //"PASCAL",
        "PASSTHROUGH",
        "PERCENT",
        "PERIOD",
        "PERMISSION",
        //"PLI",
        //"PORTION",
        "POSITION_REGEX",
        "PRECEDES",
        "PROCEDURES",
        //"PUBLIC",
        "RECOVERY",
        "REQUIRING",
        "RESPECT",
        "RESTORE",
        "RULE",
//            "RETURNED_CARDINALITY",
//            "RETURNED_LENGTH",
//            "RETURNED_OCTET_LENGTH",
//            "RETURNED_SQLSTATE",
//            "ROUTINES",
//            "ROUTINE_CATALOG",
//            "ROUTINE_NAME",
//            "ROUTINE_SCHEMA",
        //"ROW_COUNT",
        //"SCHEMA_NAME",
        //"SCOPE_CATALOG",
        //"SCOPE_NAME",
        //"SCOPE_SCHEMA",
        //"SELECTIVE",
        //"SERVER_NAME",
        "SIMPLE",
        //"SPECIFIC_NAME",
        "SQLCODE",
        "SQLERROR",
        //"STATE",
        //"SUBCLASS_ORIGIN",
        //"SUBSTRING_REGEX",
        "SUCCEEDS",
        //"SYSTEM_TIME",
        //"TABLE_NAME",
        "TOKEN",
        //"TOP_LEVEL_COUNT",
        //"TRANSACTIONS_COMMITTED",
        //"TRANSACTIONS_ROLLED_BACK",
        //"TRANSACTION_ACTIVE",
        //"TRANSLATE_REGEX",
        //"TRIGGER_CATALOG",
        //"TRIGGER_NAME",
        //"TRIGGER_SCHEMA",
        //"TRIM_ARRAY",
        "UNLINK",
        "UNTYPED",
        //"URI",
        //"USER_DEFINED_TYPE_CATALOG",
        //"USER_DEFINED_TYPE_CODE",
        //"USER_DEFINED_TYPE_NAME",
        //"USER_DEFINED_TYPE_SCHEMA",        
        //"VALUE",
        //"VALUE_OF",
        "VERSIONING",
        "XMLAGG",
        "XMLBINARY",
        "XMLCAST",
        "XMLCOMMENT",
        "XMLDECLARATION",
        "XMLDOCUMENT",
        "XMLITERATE",
        "XMLQUERY",
        "XMLSCHEMA",
        "XMLTEXT",
        "XMLVALIDATE",
        "SQLERRM",
        "WHILE"
    };
    
    public static String[] POSTGRE_EXTRA_TYPES = new String[]{
        "UUID",
    };

    public static String[] POSTGRE_ONE_CHAR_KEYWORDS = new String[]{
        "C",
        "G",
        "K",
        "M",
        "T",
        "P"
    };
    //endregion

    //region FUNCTIONS KW

    public static String[] POSTGRE_FUNCTIONS_AGGREGATE = new String[]{
        "array_agg",
        "bit_and",
        "bit_or",
        "bool_and",
        "bool_or",
        "every",
        "json_agg",
        "jsonb_agg",
        "json_object_agg",
        "jsonb_object_agg",
        "mode",
        "string_agg",
        "xmlagg",
        "corr",
        "covar_pop",
        "covar_samp",
        "stddev",
        "stddev_pop",
        "stddev_samp",
        "variance",
        "var_pop",
        "var_samp"
    };

    public static String[] POSTGRE_FUNCTIONS_WINDOW = new String[]{
        "row_number",
        "rank",
        "dense_rank",
        "percent_rank",
        "cume_dist",
        "ntile",
        "lag",
        "lead",
        "first_value",
        "last_value",
        "nth_value"
    };


    public static String[] POSTGRE_FUNCTIONS_MATH = new String[]{
        "abs",
        "acos",
        "acosd",
        "asin",
        "asind",
        "atan",
        "atan2",
        "atan2d",
        "atand",
        "cbrt",
        "ceil",
        "ceiling",
        "cos",
        "cosd",
        "cosh",
        "cot",
        "cotd",
        "div",
        "exp",
        "floor",
        "gcd",
        "lcm",
        "ln",
        "log",
        "log10",
        "mod",
        "pi",
        "power",
        "random",
        "round",
        "scale",
        "setseed",
        "sin",
        "sind",
        "sinh",
        "sqrt",
        "tan",
        "tand",
        "trunc",
        "width_bucket"
    };
    public static String[] POSTGRE_FUNCTIONS_STRING = new String[]{
        "bit_length",
        "btrim",
        "chr",
        "concat_ws",
        "convert",
        "convert_from",
        "convert_to",
        "decode",
        "encode",
        "initcap",
        "left",
        "length",
        "lpad",
        "md5",
        "overlay",
        "parse_ident",
        "pg_client_encoding",
        "pg_backend_pid",
        "pg_database_size",
        "pg_sleep",
        "pg_terminate_backend",
        "position",
        "quote_ident",
        "quote_literal",
        "quote_nullable",
        "regexp_count",
        "regexp_instr",
        "regexp_like",
        "regexp_match",
        "regexp_matches",
        "regexp_replace",
        "regexp_split_to_array",
        "regexp_substr",
        "regexp_split_to_table",
        "replace",
        "reverse",
        "right",
        "rpad",
        "split_part",
        "strpos",
        "substring",
        "to_ascii",
        "to_hex",
        "translate",
        "treat",
        "unaccent"
    };

    public static String[] POSTGRE_FUNCTIONS_DATETIME = new String[]{
        "age",
        "clock_timestamp",
        "date_part",
        "date_trunc",
        "isfinite",
        "justify_days",
        "justify_hours",
        "justify_interval",
        "localtime",
        "localtimestamp",
        "make_date",
        "make_interval",
        "make_time",
        "make_timestamp",
        "make_timestamptz",
        "statement_timestamp",
        "timeofday",
        "to_timestamp",
        "transaction_timestamp"
    };

    public static String[] POSTGRE_FUNCTIONS_GEOMETRY = new String[]{
        "area",
        "center",
        "diagonal",
        "diameter",
        "height",
        "isclosed",
        "isopen",
        "npoints",
        "pclose",
        "popen",
        "radius",
        "slope",
        "width",
        "box",
        "bound_box",
        "circle",
        "line",
        "lseg",
        "path",
        "point",
        "polygon"
    };

    public static String[] POSTGRE_FUNCTIONS_NETWROK = new String[]{
        "abbrev",
        "broadcast",
        "family",
        "host",
        "hostmask",
        "masklen",
        "netmask",
        "network",
        "set_masklen",
        "text",
        "inet_same_family",
        "inet_merge",
        "macaddr8_set7bit"
    };

    public static String[] POSTGRE_FUNCTIONS_LO = new String[]{
        "lo_from_bytea",
        "lo_put",
        "lo_get",
        "lo_creat",
        "lo_create",
        "lo_unlink",
        "lo_import",
        "lo_export",
        "loread",
        "lowrite",
        "grouping",
        "cast"
    };

    public static String[] POSTGRE_FUNCTIONS_ADMIN = new String[]{
        "current_setting",
        "set_config",
        "brin_summarize_new_values",
        "brin_summarize_range",
        "brin_desummarize_range",
        "gin_clean_pending_list",
        "pg_cancel_backend",
        "pg_log_backend_memory_contexts",
        "pg_reload_conf",
        "pg_rotate_logfile",
        "pg_create_restore_point",
        "pg_current_wal_flush_lsn",
        "pg_current_wal_insert_lsn",
        "pg_current_wal_lsn",
        "pg_backup_start",
        "pg_backup_stop",
        "pg_switch_wal",
        "pg_walfile_name",
        "pg_walfile_name_offset",
        "pg_split_walfile_name",
        "pg_wal_lsn_diff",
        "pg_is_in_recovery",
        "pg_last_wal_receive_lsn",
        "pg_last_wal_replay_lsn",
        "pg_last_xact_replay_timestamp",
        "pg_get_wal_resource_managers",
        "pg_is_wal_replay_paused",
        "pg_get_wal_replay_pause_state",
        "pg_promote",
        "pg_wal_replay_pause",
        "pg_wal_replay_resume",
        "pg_export_snapshot",
        "pg_log_standby_snapshot",
        "pg_create_physical_replication_slot",
        "pg_drop_replication_slot",
        "pg_create_logical_replication_slot",
        "pg_copy_physical_replication_slot",
        "pg_copy_logical_replication_slot",
        "pg_logical_slot_get_changes",
        "pg_logical_slot_peek_changes",
        "pg_logical_slot_get_binary_changes",
        "pg_logical_slot_peek_binary_changes",
        "pg_replication_slot_advance",
        "pg_replication_origin_create",
        "pg_replication_origin_drop",
        "pg_replication_origin_oid",
        "pg_replication_origin_session_setup",
        "pg_replication_origin_session_reset",
        "pg_replication_origin_session_is_setup",
        "pg_replication_origin_session_progress",
        "pg_replication_origin_xact_setup",
        "pg_replication_origin_xact_reset",
        "pg_replication_origin_advance",
        "pg_replication_origin_progress",
        "pg_logical_emit_message",
        "pg_column_size",
        "pg_column_compression",
        "pg_indexes_size",
        "pg_relation_size",
        "pg_size_bytes",
        "pg_size_pretty",
        "pg_table_size",
        "pg_tablespace_size",
        "pg_total_relation_size",
        "pg_relation_filenode",
        "pg_relation_filepath",
        "pg_filenode_relation",
        "pg_collation_actual_version",
        "pg_database_collation_actual_version",
        "pg_import_system_collations",
        "pg_partition_tree",
        "pg_partition_ancestors",
        "pg_partition_root",
        "pg_ls_dir",
        "pg_ls_logdir",
        "pg_ls_waldir",
        "pg_ls_logicalmapdir",
        "pg_ls_logicalsnapdir",
        "pg_ls_replslotdir",
        "pg_ls_archive_statusdir",
        "pg_ls_tmpdir",
        "pg_read_file",
        "pg_read_binary_file",
        "pg_stat_file",
        "pg_advisory_lock",
        "pg_advisory_lock_shared",
        "pg_advisory_unlock",
        "pg_advisory_unlock_all",
        "pg_advisory_unlock_shared",
        "pg_advisory_xact_lock",
        "pg_advisory_xact_lock_shared",
        "pg_try_advisory_lock",
        "pg_try_advisory_lock_shared",
        "pg_try_advisory_xact_lock",
        "pg_try_advisory_xact_lock_shared"
    };

    public static String[] POSTGRE_FUNCTIONS_RANGE = new String[]{
        "isempty",
        "lower_inc",
        "upper_inc",
        "lower_inf",
        "upper_inf",
        "range_merge"
    };

    public static String[] POSTGRE_FUNCTIONS_TEXT_SEARCH = new String[]{
        "array_to_tsvector",
        "get_current_ts_config",
        "numnode",
        "plainto_tsquery",
        "phraseto_tsquery",
        "websearch_to_tsquery",
        "querytree",
        "setweight",
        "strip",
        "to_tsquery",
        "to_tsvector",
        "json_to_tsvector",
        "jsonb_to_tsvector",
        "ts_delete",
        "ts_filter",
        "ts_headline",
        "ts_rank",
        "ts_rank_cd",
        "ts_rewrite",
        "tsquery_phrase",
        "tsvector_to_array",
        "tsvector_update_trigger",
        "tsvector_update_trigger_column"
    };

    public static String[] POSTGRE_FUNCTIONS_BUILTIN = new String[] {
        "count"
    };


    public static String[] POSTGRE_FUNCTIONS_XML = new String[]{
        "xmlcomment",
        "xmlconcat",
        "xmlelement",
        "xmlforest",
        "xmlpi",
        "xmlroot",
        "xmlexists",
        "xml_is_well_formed",
        "xml_is_well_formed_document",
        "xml_is_well_formed_content",
        "xpath",
        "xpath_exists",
        "xmltable",
        "xmlnamespaces",
        "table_to_xml",
        "table_to_xmlschema",
        "table_to_xml_and_xmlschema",
        "query_to_xml",
        "query_to_xmlschema",
        "query_to_xml_and_xmlschema",
        "cursor_to_xml",
        "cursor_to_xmlschema",
        "schema_to_xml",
        "schema_to_xmlschema",
        "schema_to_xml_and_xmlschema",
        "database_to_xml",
        "database_to_xmlschema",
        "database_to_xml_and_xmlschema",
        "xmlattributes"
    };

    public static String[] POSTGRE_FUNCTIONS_JSON = new String[]{
        "to_json",
        "to_jsonb",
        "array_to_json",
        "row_to_json",
        "json_build_array",
        "jsonb_build_array",
        "json_build_object",
        "jsonb_build_object",
        "json_object",
        "jsonb_object",
        "json_array_length",
        "jsonb_array_length",
        "json_each",
        "jsonb_each",
        "json_each_text",
        "jsonb_each_text",
        "json_extract_path",
        "jsonb_extract_path",
        "json_object_keys",
        "jsonb_object_keys",
        "json_populate_record",
        "jsonb_populate_record",
        "json_populate_recordset",
        "jsonb_populate_recordset",
        "json_array_elements",
        "jsonb_array_elements",
        "json_array_elements_text",
        "jsonb_array_elements_text",
        "json_typeof",
        "jsonb_typeof",
        "json_to_record",
        "jsonb_to_record",
        "json_to_recordset",
        "jsonb_to_recordset",
        "json_strip_nulls",
        "jsonb_strip_nulls",
        "jsonb_set",
        "jsonb_insert",
        "jsonb_pretty"
    };

    public static String[] POSTGRE_FUNCTIONS_ARRAY = new String[]{
        "array_append",
        "array_cat",
        "array_ndims",
        "array_dims",
        "array_fill",
        "array_length",
        "array_lower",
        "array_position",
        "array_positions",
        "array_prepend",
        "array_remove",
        "array_replace",
        "array_to_string",
        "array_upper",
        "cardinality",
        "string_to_array",
        "unnest"
    };

    public static String[] POSTGRE_FUNCTIONS_INFO = new String[]{
        "current_database",
        "current_query",
        "current_schema",
        "current_schemas",
        "inet_client_addr",
        "inet_client_port",
        "inet_server_addr",
        "inet_server_port",
        "row_security_active",
        "format_type",
        "to_regclass",
        "to_regproc",
        "to_regprocedure",
        "to_regoper",
        "to_regoperator",
        "to_regtype",
        "to_regnamespace",
        "to_regrole",
        "col_description",
        "obj_description",
        "shobj_description",
        "txid_current",
        "txid_current_if_assigned",
        "txid_current_snapshot",
        "txid_snapshot_xip",
        "txid_snapshot_xmax",
        "txid_snapshot_xmin",
        "txid_visible_in_snapshot",
        "txid_status"
    };

    public static String[] POSTGRE_FUNCTIONS_COMPRASION = new String[]{
        "num_nonnulls",
        "num_nulls"
    };

    public static String[] POSTGRE_FUNCTIONS_FORMATTING = new String[]{
        "format",
        "to_char",
        "to_date",
        "to_number",
        "to_timestamp"
    };

    public static String[] POSTGRE_FUNCTIONS_ENUM = new String[]{
        "enum_first",
        "enum_last",
        "enum_range"
    };

    public static String[] POSTGRE_FUNCTIONS_SEQUENCE = new String[]{
        "currval",
        "lastval",
        "nextval",
        "setval"
    };

    public static String[] POSTGRE_FUNCTIONS_BINARY_STRING = new String[]{
        "bit_count",
        "get_bit",
        "get_byte",
        "set_bit",
        "set_byte",
        "substr"
    };

    public static String[] POSTGRE_FUNCTIONS_CONDITIONAL = new String[]{
        "coalesce",
        "nullif",
        "greatest",
        "least"
    };

    public static String[] POSTGRE_FUNCTIONS_TRIGGER = new String[]{
        "suppress_redundant_updates_trigger",
        "tsvector_update_trigger",
        "tsvector_update_trigger_column"
    };

    public static String[] POSTGRE_FUNCTIONS_SRF = new String[]{
        "generate_series",
        "generate_subscripts"
    };

    //endregion

    /**
     * Words PostgreSQL reserves that this dialect registers as functions, or not at all, for the SQL editor. The server
     * reads them as a value where a name is expected.
     */
    private static final Set<String> RESERVED_VALUE_WORDS = Set.of(
        "current_date", "current_role", "current_time", "current_timestamp", "current_user", "localtime", "localtimestamp"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$

    private PostgreServerExtension serverExtension;
    /**
     * The words (upper case) quoted as a type or another special word when the connection was opened; null before that.
     */
    private volatile Set<String> initialTypeWords;

    public PostgreDialect() {
        super("PostgreSQL", "postgresql");
        cachedDialectSkipTokenPredicates = makeRoutineBodyPredicates();
    }

    /**
     * The SQL-standard body of a function or procedure ({@code BEGIN ATOMIC … END}, PostgreSQL 14) is one block of the
     * statement: its statements end with ';' and the CREATE statement ends at the delimiter after its {@code END}. Only in
     * the routine's statement, so {@code BEGIN;} and {@code BEGIN ISOLATION LEVEL …} stay transaction commands; a
     * {@code CASE … END} in the body is a block of its own, so its {@code END} does not end the body. A {@code $$} body is a
     * string the parser does not look into for these words. The words match whatever type the scanner gives them (made
     * here, without a connection, so a script of a dialect not yet connected splits the same way).
     */
    @NotNull
    private static TokenPredicateSet makeRoutineBodyPredicates() {
        TokenPredicateFactory tt = new TokenPredicateFactory() {
            @Nullable
            @Override
            protected SQLTokenType classifyToken(@NotNull String tokenString) {
                return null;
            }
        };
        TokenPredicateNode routine = tt.sequence("CREATE", tt.optional("OR", "REPLACE"), tt.alternative("FUNCTION", "PROCEDURE"));
        return TokenPredicateSet.of(
            new TokenPredicatesCondition(SQLParserActionKind.BEGIN_BLOCK, routine, tt.sequence("BEGIN", "ATOMIC")),
            new TokenPredicatesCondition(SQLParserActionKind.BEGIN_BLOCK, routine, tt.token("CASE")),
            new TokenPredicatesCondition(SQLParserActionKind.END_BLOCK, routine, tt.token("END"))
        );
    }

    public void addExtraKeywords(String... keywords) {
        super.addSQLKeywords(Arrays.asList(keywords));
    }

    public void addExtraFunctions(String... functions) {
        super.addFunctions(Arrays.asList(functions));
    }
    
    public void initDriverSettings(JDBCSession session, JDBCDataSource dataSource, JDBCDatabaseMetaData metaData) {
        super.initDriverSettings(session, dataSource, metaData);

        addExtraKeywords(
            "SHOW",
            "TYPE",
            "USER",
            "COMMENT",
            "LATERAL",
            "MATERIALIZED",
            "ILIKE",
            "ELSIF",
            "ELSEIF",
            "ANALYSE",
            "ANALYZE",
            "CONCURRENTLY",
            "FREEZE",
            "MAINTAIN", // PostgreSQL 16+ table privilege (GRANT MAINTAIN ON TABLE ...)
            "LANGUAGE",
            "MODULE",
            "OFFSET",
            //"PUBLIC",
            "RETURNING",
            "VARIADIC",
            "PERFORM",
            "FOREACH",
            "LOOP",
            "PERFORM",
            "RAISE",
            "NOTICE",
            "CONFLICT",
            "EXTENSION",

            // "DEBUG", "INFO", "NOTICE", "WARNING", // levels
            // "MESSAGE", "DETAIL", "HINT", "ERRCODE", //options

            "DATATYPE",
            "TABLESPACE",
            "REFRESH"
        );

        addExtraKeywords(POSTGRE_EXTRA_KEYWORDS);
        // Not sure about one char keywords. May confuse users
        //addExtraKeywords(POSTGRE_ONE_CHAR_KEYWORDS);

        addExtraFunctions(PostgreConstants.POSTGIS_FUNCTIONS);

        addExtraFunctions(POSTGRE_FUNCTIONS_ADMIN);
        addExtraFunctions(POSTGRE_FUNCTIONS_AGGREGATE);
        addExtraFunctions(POSTGRE_FUNCTIONS_ARRAY);
        addExtraFunctions(POSTGRE_FUNCTIONS_BINARY_STRING);
        addExtraFunctions(POSTGRE_FUNCTIONS_COMPRASION);
        addExtraFunctions(POSTGRE_FUNCTIONS_CONDITIONAL);
        addExtraFunctions(POSTGRE_FUNCTIONS_DATETIME);
        addExtraFunctions(POSTGRE_FUNCTIONS_ENUM);
        addExtraFunctions(POSTGRE_FUNCTIONS_FORMATTING);
        addExtraFunctions(POSTGRE_FUNCTIONS_GEOMETRY);
        addExtraFunctions(POSTGRE_FUNCTIONS_INFO);
        addExtraFunctions(POSTGRE_FUNCTIONS_JSON);
        addExtraFunctions(POSTGRE_FUNCTIONS_LO);
        addExtraFunctions(POSTGRE_FUNCTIONS_MATH);
        addExtraFunctions(POSTGRE_FUNCTIONS_NETWROK);
        addExtraFunctions(POSTGRE_FUNCTIONS_RANGE);
        addExtraFunctions(POSTGRE_FUNCTIONS_SEQUENCE);
        addExtraFunctions(POSTGRE_FUNCTIONS_SRF);
        addExtraFunctions(POSTGRE_FUNCTIONS_STRING);
        addExtraFunctions(POSTGRE_FUNCTIONS_TEXT_SEARCH);
        addExtraFunctions(POSTGRE_FUNCTIONS_TRIGGER);
        addExtraFunctions(POSTGRE_FUNCTIONS_WINDOW);
        addExtraFunctions(POSTGRE_FUNCTIONS_XML);
        addExtraFunctions(POSTGRE_FUNCTIONS_BUILTIN);

        removeSQLKeyword("LENGTH");
        removeSQLKeyword("JSON");
        removeSQLKeyword("TEXT");
        removeSQLKeyword("FORMAT");
        removeSQLKeyword("WORK");

        if (dataSource instanceof PostgreDataSource) {
            serverExtension = ((PostgreDataSource) dataSource).getServerType();
            serverExtension.configureDialect(this);
            setObjectNamePlain(serverExtension.getClass() == PostgreServerPostgreSQL.class);
        }

        // #12723 Redshift driver returns wrong infor about unquoted case
        setUnquotedIdentCase(DBPIdentifierCase.LOWER);

        if (initialTypeWords == null) {
            // Only once: a refresh of the connection comes here again, maybe with the server's type names registered
            Set<String> words = new HashSet<>();
            for (String word : getReservedWords()) {
                if (isTypeWord(word)) {
                    words.add(word.toUpperCase(Locale.ENGLISH));
                }
            }
            initialTypeWords = words;
        }
    }

    private boolean isTypeWord(@NotNull String word) {
        DBPKeywordType type = getKeywordType(word);
        return type == DBPKeywordType.TYPE || type == DBPKeywordType.OTHER;
    }

    /**
     * The names of the server's types, user types included, become TYPE words when an editor first asks for them
     * ({@link #loadDataTypesFromDatabase}). That is for coloring and completion: PostgreSQL has type names in a namespace
     * of their own and reserves none of them, so such a word is quoted only for its case and characters, as before it was read.
     */
    @Override
    public boolean mustBeQuoted(@NotNull String str, boolean forceCaseSensitive) {
        if (RESERVED_VALUE_WORDS.contains(str.toLowerCase(Locale.ENGLISH))) {
            return true;
        }
        Set<String> typeWords = initialTypeWords;
        if (typeWords == null || !isTypeWord(str) || typeWords.contains(str.toUpperCase(Locale.ENGLISH))) {
            return super.mustBeQuoted(str, forceCaseSensitive);
        }
        return isQuoteIdentifiersAlways()
            || !validIdentifierStart(str.charAt(0))
            || forceCaseSensitive && !str.equals(str.toLowerCase())
            || !str.chars().allMatch(c -> validIdentifierPart((char) c, false));
    }

    @NotNull
    @Override
    protected DBPIdentifierCase getDefaultIdentifiersCase() {
        return DBPIdentifierCase.LOWER;
    }

    @Override
    public void addKeywords(Collection<String> set, DBPKeywordType type) {
        super.addKeywords(set, type);
    }

    @NotNull
    @Override
    public String[] getExecuteKeywords() {
        return EXEC_KEYWORDS;
    }

    @Override
    public char getStringEscapeCharacter() {
        if (serverExtension != null && serverExtension.supportsBackslashStringEscape()) {
            return '\\';
        }
        return super.getStringEscapeCharacter();
    }

    @Override
    public int getCatalogUsage() {
        return SQLDialect.USAGE_DML;
    }

    @Override
    public int getSchemaUsage() {
        return SQLDialect.USAGE_ALL;
    }

    @NotNull
    @Override
    public String[] getParametersPrefixes() {
        return new String[]{"$"};
    }

    @NotNull
    @Override
    public MultiValueInsertMode getDefaultMultiValueInsertMode() {
        return MultiValueInsertMode.GROUP_ROWS;
    }

    @Override
    public String[][] getBlockBoundStrings() {
        return BLOCK_BOUND_KEYWORDS;
    }

    @Override
    public boolean validIdentifierStart(char c) {
        return super.validIdentifierStart(c) || c == '_';
    }

    @Override
    public String getCastedAttributeName(@NotNull DBSAttributeBase attribute, String attributeName) {
        // This method actually works for special data types like JSON and XML.
        // Because column names in the condition in a table without key must be also cast, as data in getTypeCast method.
        if (attribute instanceof DBSObject sAttr && !DBUtils.isPseudoAttribute(attribute)) {
            if (!CommonUtils.equalObjects(attributeName, attribute.getName())) {
                // Must use explicit attribute name
                attributeName = DBUtils.getQuotedIdentifier(sAttr.getDataSource(), attributeName);
            } else {
                attributeName = DBUtils.getObjectFullName(sAttr.getDataSource(), attribute, DBPEvaluationContext.DML);
            }
        }
        return getCastedString(attribute, attributeName, true, true);
    }

    @NotNull
    @Override
    public String getTypeCastClause(
        @NotNull DBSTypedObject attribute,
        @NotNull String expression,
        boolean isInCondition,
        boolean exprIsAttrRef
    ) {
        // Some data for some types of columns data types must be cast. It can be simple casting only with data type name like "::pg_class" or casting with fully qualified names for user defined types like "::schemaName.testType".
        // Or very special clauses with JSON and XML columns, when we have to cast both column data and column name to text.
        return getCastedString(attribute, expression, isInCondition, false);
    }

    private String getCastedString(@NotNull DBSTypedObject attribute, String string, boolean isInCondition, boolean castColumnName) {
        if (attribute instanceof DBSTypedObjectEx toEx) {
            DBSDataType dataType = toEx.getDataType();
            if (dataType instanceof PostgreDataType pdt) {
                String typeCasting = pdt.getConditionTypeCasting(isInCondition, castColumnName);
                if (CommonUtils.isNotEmpty(typeCasting)) {
                    return string + typeCasting;
                }
            }
        }
        return string;
    }

    @NotNull
    @Override
    public String escapeScriptValue(DBSTypedObject attribute, @NotNull Object value, @NotNull String strValue) {
        boolean isPgObject = serverExtension != null && serverExtension.isPGObject(value);
        String typeName = PostgreUtils.getValueTypeName(attribute);
        if (isPgObject
            || PostgreConstants.TYPE_BIT.equals(typeName)
            || PostgreConstants.TYPE_VARBIT.equals(typeName)
            || PostgreConstants.TYPE_INTERVAL.equals(typeName)
            || attribute.getTypeID() == Types.OTHER
            || attribute.getTypeID() == Types.ARRAY
            || attribute.getTypeID() == Types.STRUCT) {
            // TODO: we need to add value handlers for all PG data types.
            // For now we use workaround: represent objects as strings
            return '\'' + escapeString(strValue) + '\'';
        }
        if (CommonUtils.isNaN(value) || CommonUtils.isInfinite(value)) {
            // These special values should be quoted
            // https://www.postgresql.org/docs/current/datatype-numeric.html#DATATYPE-NUMERIC-DECIMAL
            return '\'' + String.valueOf(value) + '\'';
        }
        return super.escapeScriptValue(attribute, value, strValue);
    }

    @NotNull
    @Override
    public String[][] getStringQuoteStrings() {
        return PG_STRING_QUOTES;
    }

    @Override
    public boolean supportsAliasInSelect() {
        return true;
    }

    @Override
    public boolean supportsAliasInConditions() {
        return false;
    }

    @Override
    public boolean supportsTableDropCascade() {
        return true;
    }

    /**
     * {@code CREATE OR REPLACE VIEW} keeps the view's columns and may only add columns after them.
     */
    @Override
    public boolean isViewReplaceKeepingColumns() {
        return true;
    }

    @Override
    public boolean supportsColumnAutoIncrement() {
        return false;
    }

    @Override
    public boolean supportsCommentQuery() {
        return true;
    }

    @Override
    public boolean supportsNestedComments() {
        return true;
    }

    @Nullable
    @Override
    public SQLExpressionFormatter getCaseInsensitiveExpressionFormatter(@NotNull DBCLogicalOperator operator) {
        if (operator == DBCLogicalOperator.LIKE) {
            return (left, right) -> left + " ILIKE " + right;
        }
        return super.getCaseInsensitiveExpressionFormatter(operator);
    }

    @NotNull
    @Override
    public DBDBinaryFormatter getNativeBinaryFormatter() {
        return PostgreBinaryFormatter.INSTANCE;
    }

    @Override
    protected void loadDataTypesFromDatabase(JDBCDataSource dataSource) {
        super.loadDataTypesFromDatabase(dataSource);
        addDataTypes(PostgreConstants.DATA_TYPE_ALIASES.keySet());
        addDataTypes(Arrays.asList(POSTGRE_EXTRA_TYPES));
    }

    @NotNull
    @Override
    public String[] getNonTransactionKeywords() {
        return POSTGRE_NON_TRANSACTIONAL_KEYWORDS;
    }

    @Override
    protected boolean isStoredProcedureCallIncludesOutParameters() {
        return false;
    }

    @NotNull
    @Override
    public TPRule[] extendRules(@Nullable DBPDataSourceContainer dataSource, @NotNull RulePosition position) {
        if (position == RulePosition.INITIAL || position == RulePosition.PARTITION) {
            boolean ddTagDefault = DBWorkbench.getPlatform().getPreferenceStore().getBoolean(PostgreConstants.PROP_DD_TAG_STRING);
            boolean ddTagIsString = dataSource == null
                ? ddTagDefault
                : CommonUtils.getBoolean(dataSource.getActualConnectionConfiguration().getProviderProperty(PostgreConstants.PROP_DD_TAG_STRING), ddTagDefault);

            boolean ddPlainDefault = DBWorkbench.getPlatform().getPreferenceStore().getBoolean(PostgreConstants.PROP_DD_PLAIN_STRING);
            boolean ddPlainIsString = dataSource == null
                ? ddPlainDefault
                : CommonUtils.getBoolean(dataSource.getActualConnectionConfiguration().getProviderProperty(PostgreConstants.PROP_DD_PLAIN_STRING), ddPlainDefault);

            return new TPRule[] {
                new SQLDollarQuoteRule(position == RulePosition.PARTITION, true, ddTagIsString, ddPlainIsString),
                new PostgreEscapeStringRule()
            };
        }
        return new TPRule[0];
    }

    @Override
    public boolean supportsInsertAllDefaultValuesStatement() {
        return true;
    }

    @Override
    public String getColumnTypeModifiers(@NotNull DBPDataSource dataSource, @NotNull DBSTypedObject column, @NotNull String typeName, @NotNull DBPDataKind dataKind) {
        String lowerTypeName = typeName.toLowerCase(Locale.ENGLISH);
        if (lowerTypeName.equals(PostgreConstants.TYPE_TEXT) || lowerTypeName.equals(PostgreConstants.TYPE_BYTEA)) {
            // These types have no length. The generic code adds the source length (SQL Server ntext, Oracle BLOB),
            // which made CREATE TABLE fail with text(10485760) or bytea(4000).
            return null;
        }
        if (lowerTypeName.equals(TYPE_NUMERIC) || lowerTypeName.equals(TYPE_DECIMAL)) {
            // A numeric without precision (a column or an expression such as price * 2 in a query result) is reported
            // with precision 0 and display size 131089, which the generic code takes as the precision: numeric(131089)
            // failed as a new column ("must be between 1 and 1000")
            long precision = CommonUtils.toInt(column.getPrecision());
            if (precision == 0) {
                precision = column.getMaxLength();
            }
            if (precision > NUMERIC_MAX_PRECISION) {
                return null;
            }
            if (column.getScale() != null && column.getScale() < 0 && precision > 0) {
                // The generic code writes none
                return "(" + precision + "," + column.getScale() + ")";
            }
        }
        return super.getColumnTypeModifiers(dataSource, column, typeName, dataKind);
    }

    @Nullable
    @Override
    public String getUnlimitedDecimalType() {
        return serverExtension != null && serverExtension.supportsUnlimitedNumeric() ? TYPE_NUMERIC : null;
    }

    /**
     * A column of a query result can hold NULL where its table column can't (outer joins). A new serial column would number these
     * rows by itself. A column of a copied table keeps the type.
     */
    @Nullable
    @Override
    public String getCopiedType(@NotNull DBSTypedObject type) {
        return type instanceof DBDAttributeBinding ? PostgreConstants.SERIAL_TYPES.get(type.getTypeName()) : null;
    }

    @Override
    public String convertExternalDataType(@NotNull SQLDialect sourceDialect, @NotNull DBSTypedObject sourceTypedObject, @Nullable DBPDataTypeProvider targetTypeProvider) {
        String typeName = sourceTypedObject.getTypeName();
        if (typeName == null) {
            return null;
        }
        String externalTypeName = typeName.toLowerCase(Locale.ENGLISH);
        String localDataType = null, dataTypeModifies = null;

        switch (externalTypeName) {
            case "xml":
            case "xmltype":
            case "sys.xmltype":
                localDataType = "xml";
                break;
            case "varchar2":
            case "nchar":
            case "nvarchar":
                localDataType = "varchar";
                if (sourceTypedObject.getMaxLength() > 0 &&
                    sourceTypedObject.getMaxLength() != Integer.MAX_VALUE &&
                    sourceTypedObject.getMaxLength() != Long.MAX_VALUE)
                {
                    dataTypeModifies = String.valueOf(sourceTypedObject.getMaxLength());
                }
                break;
            case "json":
            case "jsonb":
                localDataType = "jsonb";
                break;
            case "geometry":
            case "sdo_geometry":
            case "mdsys.sdo_geometry":
                localDataType = PostgreConstants.TYPE_GEOMETRY;
                break;
            case "number":
                localDataType = "numeric";
                if (sourceTypedObject.getPrecision() != null) {
                    dataTypeModifies = sourceTypedObject.getPrecision().toString();
                    if (sourceTypedObject.getScale() != null) {
                        dataTypeModifies += "," + sourceTypedObject.getScale();
                    }
                }
                break;
            case "decfloat":
                localDataType = TYPE_NUMERIC;
                break;
            case "uniqueidentifier":
            case "uuid":
                // MariaDB uuid is a character type, so the name search skipped PostgreSQL uuid (another data kind)
                // and created varchar(36)
                localDataType = PostgreConstants.TYPE_UUID;
                break;
            case "clob":
            case "nclob":
                // Character LOBs are CONTENT, which the generic search maps to bytea
                localDataType = PostgreConstants.TYPE_TEXT;
                break;
            case "year":
                // MySQL reads it as a number
                localDataType = PostgreConstants.TYPE_INT2;
                break;
        }
        // Point and polygon of MySQL are no types of the same name here
        boolean geometry = !(sourceDialect instanceof PostgreDialect) && GISGeometryLimits.isGeometryColumn(sourceTypedObject);
        if (geometry) {
            localDataType = PostgreConstants.TYPE_GEOMETRY;
        }
        if (PostgreConstants.TYPE_GEOMETRY.equals(localDataType) && targetTypeProvider != null
            && targetTypeProvider.getLocalDataType(PostgreConstants.TYPE_GEOMETRY) == null) {
            // No PostGIS here. The text of a geometry tells all of it, but the bytes of a server only that server reads
            localDataType = geometry ? PostgreConstants.TYPE_TEXT : null;
        }
        if (localDataType == null && sourceTypedObject.getTypeID() == Types.BIT && CommonUtils.toInt(sourceTypedObject.getPrecision()) <= 1
            && !(sourceDialect instanceof PostgreDialect)) {
            // A one-bit BIT (SQL Server bit, MySQL BIT(1)) is a true/false value; the name search found PostgreSQL bit,
            // which is a bit string
            localDataType = PostgreConstants.TYPE_BOOLEAN;
        }
        if (localDataType == null && !(sourceDialect instanceof PostgreDialect)) {
            String moneyModifiers = DBStructUtils.getMoneyModifiers(sourceTypedObject);
            Integer textLength = DBStructUtils.getForeignTextLength(sourceTypedObject, targetTypeProvider);
            if (moneyModifiers != null) {
                localDataType = TYPE_NUMERIC;
                dataTypeModifies = moneyModifiers.substring(1, moneyModifiers.length() - 1);
            } else if (textLength != null && textLength > 0) {
                localDataType = PostgreConstants.TYPE_VARCHAR;
                dataTypeModifies = String.valueOf(textLength);
            } else if (textLength != null || sourceTypedObject.getTypeID() == Types.CLOB) {
                localDataType = PostgreConstants.TYPE_TEXT;
            }
        }
        if (localDataType == null && DBStructUtils.isTimestamp(sourceTypedObject)) {
            // Oracle DATE (has a time part) and SQL Server datetimeoffset are not known by name
            localDataType = DBStructUtils.isTimestampWithTimeZone(sourceTypedObject) ?
                PostgreConstants.TYPE_TIMESTAMPTZ : PostgreConstants.TYPE_TIMESTAMP;
        }
        if (localDataType == null) {
            return null;
        }
        if (targetTypeProvider == null) {
            return localDataType;
        } else {
            DBSDataType dataType = targetTypeProvider.getLocalDataType(localDataType);
            if (dataType == null) {
                return null;
            }
            String targetTypeName = DBUtils.getObjectFullName(dataType, DBPEvaluationContext.DDL);
            if (dataTypeModifies != null) {
                targetTypeName += "(" + dataTypeModifies + ")";
            }
            return targetTypeName;
        }
    }

    @Nullable
    @Override
    public String getAutoIncrementKeyword() {
        return AUTO_INCREMENT_KEYWORD;
    }

    @Override
    public boolean supportsCreateIfExists() {
        return true;
    }

    @NotNull
    @Override
    public String getTimestampDataType() {
        return PostgreConstants.TYPE_TIMESTAMP;
    }

    @NotNull
    @Override
    public String getBigIntegerType() {
        return PostgreConstants.TYPE_BIGINT;
    }

    @NotNull
    @Override
    public String getClobDataType() {
        return PostgreConstants.TYPE_TEXT;
    }

    @NotNull
    @Override
    public String getBlobDataType() {
        return PostgreConstants.TYPE_BYTEA;
    }

    @NotNull
    @Override
    public String getUuidDataType() {
        return PostgreConstants.TYPE_UUID;
    }

    @NotNull
    @Override
    public String getBooleanDataType() {
        return PostgreConstants.TYPE_BOOLEAN;
    }

    @NotNull
    @Override
    public String getAlterColumnOperation() {
        return PostgreConstants.OPERATION_ALTER;
    }

    @Override
    public boolean supportsNoActionIndex() {
        return true;
    }

    @Override
    public boolean supportsAlterColumnSet() {
        return true;
    }

    @Override
    public boolean supportsAlterHasColumn() {
        return true;
    }

    @NotNull
    @Override
    public String getSchemaExistQuery(@NotNull String schemaName) {
        return "SELECT 1 FROM INFORMATION_SCHEMA.SCHEMATA WHERE SCHEMA_NAME = " + getQuotedString(schemaName);
    }

    @NotNull
    @Override
    public String getCreateSchemaQuery(@NotNull String schemaName) {
        return "CREATE SCHEMA " + schemaName;
    }

    @Override
    protected String getStoredProcedureCallInitialClause(DBSProcedure proc) {
        String[] executeKeywords = getExecuteKeywords();
        String qualifiedName = proc.getFullyQualifiedName(DBPEvaluationContext.DML);
        if (proc.getProcedureType() == DBSProcedureType.FUNCTION || ArrayUtils.isEmpty(executeKeywords)) {
            return SQLConstants.KEYWORD_SELECT + " * FROM " + qualifiedName;
        } else {
            return executeKeywords[0] + " " + qualifiedName;
        }
    }

    @Override
    public boolean isEscapeBackslash() {
        return serverExtension != null && serverExtension.supportsBackslashStringEscape();
    }

    @Override
    public void generateStoredProcedureCall(
            StringBuilder sql,
            DBSProcedure proc,
            Collection<? extends DBSProcedureParameter> parameters,
            boolean castParams
    ) {
        DBPPreferenceStore prefStore;
        DBPDataSource dataSource = proc.getDataSource();
        if (dataSource != null) {
            prefStore = dataSource.getContainer().getPreferenceStore();
        } else {
            prefStore = DBWorkbench.getPlatform().getPreferenceStore();
        }
        String namedParameterPrefix = prefStore.getString(ModelPreferences.SQL_NAMED_PARAMETERS_PREFIX);
        boolean useBrackets = useBracketsForExec(proc);
        if (useBrackets) {
            sql.append("{ ");
        }
        sql.append(getStoredProcedureCallInitialClause(proc)).append("(");

        List<DBSProcedureParameter> inParameters = new ArrayList<>();
        if (parameters != null) {
            inParameters.addAll(parameters);
        }
        if (!inParameters.isEmpty()) {
            boolean isProcedure = DBSProcedureType.PROCEDURE.equals(proc.getProcedureType());
            processParameters(sql, castParams, inParameters, namedParameterPrefix, isProcedure);
        }

        sql.append(")");
        String callEndClause = getProcedureCallEndClause(proc);
        if (!CommonUtils.isEmpty(callEndClause)) {
            sql.append(" ").append(callEndClause);
        }
        if (!useBrackets) {
            sql.append(";");
        } else {
            sql.append(" }");
        }
        sql.append("\n\n");
    }

    private void processParameters(StringBuilder sql, boolean castParams, List<DBSProcedureParameter> inParameters,
                                   String namedParameterPrefix, boolean isProcedure) {
        StringJoiner parametersJoiner = new StringJoiner(", ");

        for (DBSProcedureParameter parameter : inParameters) {
            // The cast type as SQL: an argument has no type modifier, and its type's display name may need quotes or a
            // schema ("a,b", "My Type", another schema's type) or mean another type bare ("char", bit)
            DBSTypedObject parameterType = parameter.getParameterType();
            String typeName = parameterType instanceof PostgreDataType dataType
                ? dataType.getTypeNameInSQL(-1)
                : parameterType.getFullTypeName();
            switch (parameter.getParameterKind()) {
                case INOUT:
                case IN:
                    if (castParams) {
                        parametersJoiner.add("cast(" + namedParameterPrefix + CommonUtils.escapeIdentifier(parameter.getName())
                                + " as " + typeName + ")");
                    } else {
                        parametersJoiner.add(namedParameterPrefix + CommonUtils.escapeIdentifier(parameter.getName()));
                    }
                    break;
                case OUT:
                    // PostgreSQL requires OUT parameters to be passed as NULL in procedure calls
                    if (isProcedure) {
                        parametersJoiner.add(SQLConstants.NULL_VALUE);
                    }
                    break;
                case RETURN:
                    continue;
                default:
                    if (isStoredProcedureCallIncludesOutParameters()) {
                        if (castParams) {
                            parametersJoiner.add("cast(? as " + typeName + ")");
                        } else {
                            parametersJoiner.add("?");
                        }
                    }
                    break;
            }
        }

        sql.append(parametersJoiner);
    }
}
