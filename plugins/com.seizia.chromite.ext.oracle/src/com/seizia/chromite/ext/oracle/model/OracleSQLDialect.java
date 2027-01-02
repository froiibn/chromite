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
package com.seizia.chromite.ext.oracle.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.data.gis.handlers.GISGeometryLimits;
import com.seizia.chromite.ext.oracle.data.OracleBinaryFormatter;
import com.seizia.chromite.ext.oracle.internal.OracleMessages;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.data.DBDBinaryFormatter;
import com.seizia.chromite.model.exec.DBCLogicalOperator;
import com.seizia.chromite.model.exec.DBCServerTransaction;
import com.seizia.chromite.model.exec.jdbc.JDBCDatabaseMetaData;
import com.seizia.chromite.model.exec.jdbc.JDBCServerSessionIdReader;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionProbe;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.impl.jdbc.JDBCSQLDialect;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.sql.BasicSQLDialect;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.*;
import com.seizia.chromite.model.sql.SQLDialectFeatures;
import com.seizia.chromite.model.sql.parser.SQLParserActionKind;
import com.seizia.chromite.model.sql.parser.tokens.SQLTokenType;
import com.seizia.chromite.model.sql.parser.tokens.predicates.TokenPredicateFactory;
import com.seizia.chromite.model.sql.parser.tokens.predicates.TokenPredicateSet;
import com.seizia.chromite.model.sql.parser.tokens.predicates.TokenPredicatesCondition;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.model.struct.DBStructUtils;
import com.seizia.chromite.model.struct.rdb.DBSProcedure;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.SecurityUtils;

import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Oracle SQL dialect
 *
 * 설계: {@link #convertExternalDataType} maps types of other databases for data transfer into new tables. Unbounded
 * character types (PostgreSQL text, SQL Server nvarchar(max)) became VARCHAR2(100) or VARCHAR2(4000) and cut values,
 * so they become CLOB; uuid became an unrelated object type. Bounded character types become VARCHAR2(n CHAR) or
 * CHAR(n CHAR): the other databases count characters, VARCHAR2(n) counts bytes by default. NVARCHAR2 is not used:
 * the database character set (AL32UTF8 by default) holds every character, NVARCHAR2 is limited to 2000 characters and
 * needs national character binding.
 *
 * 변경 이력:
 * - 2026-11-07 Chromite: data transfer type mapping — unbounded character types, uuid, timestamps with time zone,
 *   time of day (Oracle has no TIME type), IEEE floating point values (BINARY_FLOAT/BINARY_DOUBLE).
 * - 2026-11-07 Chromite: character length semantics — VARCHAR2(n CHAR)/CHAR(n CHAR) for character types of other
 *   databases, and "(n CHAR)" in the DDL of columns that count characters ({@link OracleTableColumn}); NUMBER without
 *   precision and scale stays NUMBER (it became NUMBER(38), an integer).
 * - 2026-11-07 Chromite: the VARCHAR2 limit of the converter follows MAX_STRING_SIZE (32767 when EXTENDED, read from
 *   V$PARAMETER when the login may read it; 4000 otherwise).
 * - 2026-11-08 Chromite: any failure of the MAX_STRING_SIZE probe keeps 4000 (only SQLException was caught; a session without
 *   a statement threw NullPointerException out of the dialect setup and broke 11 SQL parser tests, docs/chromite/regression-tests.md).
 * - 2026-11-08 Chromite: {@link #supportsMergeStatement} (MERGE since Oracle 9i) for Generate SQL from result rows
 *   (docs/chromite/swing-result-generate-sql.md).
 * - 2026-11-08 Chromite: {@link #probeTransaction}: whether the session has a transaction, asked from the server
 *   (docs/chromite/idle-transactions.md "Oracle").
 * - 2026-11-25 Chromite: a routine whose body is a call specification (AS LANGUAGE JAVA|C, AS EXTERNAL, AS MLE) ends the
 *   declaration header its AS / IS opened ({@link #makeDialectSkipTokenPredicatesImpl}, END_BLOCK): the script splitter
 *   waited for a BEGIN that never came and sent the following statements with it as one statement. SQLScriptParser then
 *   ends the statement at the call spec's ";" and keeps it, as after END
 *   (docs/chromite/swing-query-commands.md "본문 없는 Oracle 루틴의 문장 나누기").
 * - 2026-11-25 Chromite: a function implemented by a type or package (AGGREGATE USING, PIPELINED [ROW|TABLE POLYMORPHIC]
 *   USING) is a routine without a body too (END_BLOCK at its USING, with no header open): it was cut right but sent
 *   without its ";" and stored INVALID, PLS-00103 (docs/chromite/swing-query-commands.md "Oracle 스크립트 나누기 2").
 * - 2026-11-25 Chromite: CREATE TYPE BODY opens a block as CREATE PACKAGE BODY does (BEGIN_BLOCK): the splitter cut a type
 *   body at the END of its first member and sent the rest as statements of their own, ORA-00900
 *   (docs/chromite/swing-query-commands.md "Oracle 스크립트 나누기 2").
 * - 2026-11-25 Chromite: a subprogram declared in a standalone routine's declarations opens a header of its own
 *   (NESTED_BLOCK_HEADER at its PROCEDURE / FUNCTION word): its BEGIN closed the routine's header and its END ended the
 *   statement (docs/chromite/swing-query-commands.md "Oracle 스크립트 나누기 2").
 * - 2026-11-25 Chromite: the EXISTS of 23ai CREATE ... IF NOT EXISTS ends the block the IF rule opened at its NOT (END_BLOCK):
 *   the splitter joined every following statement into it (docs/chromite/swing-query-commands.md "Oracle 스크립트 나누기 2").
 * - 2026-11-25 Chromite: a package body's AS / IS opens a declaration header as a routine's does (BLOCK_HEADER, with
 *   NESTED_BLOCK_HEADER and the call-spec END_BLOCK for its subprograms), in place of the block its prefix opened
 *   (BEGIN_BLOCK). That block counted BEGIN / END pairs, and the BEGIN of an initialization part has no END of its own: the
 *   splitter joined every following statement into the body (docs/chromite/swing-query-commands.md "Oracle 스크립트 나누기 3").
 * - 2026-11-25 Chromite: NESTED_BLOCK_HEADER and the call-spec END_BLOCK also hold in anonymous blocks (DECLARE) and triggers,
 *   and after DECLARE: a subprogram of a DECLARE section opens a header of its own there. The splitter cut a DECLARE section
 *   whose subprogram held a subprogram, or declarations, at that subprogram's END (docs/chromite/swing-query-commands.md
 *   "Oracle 스크립트 나누기 3").
 * - 2026-11-28 Chromite: {@link #readServerSessionId}: the SID for the query window tab, through a PL/SQL call
 *   (docs/chromite/swing-sql-editor-session-ui.md "탭의 세션 번호").
 * - 2026-12-15 Chromite: the dialect features say that a PL/SQL statement calls a routine by its name alone, so
 *   completion offers procedures and packages at a statement start inside a block
 *   (docs/chromite/swing-sql-completion.md "PL/SQL 블록 안의 이름만 쓴 호출").
 * - 2026-12-16 Chromite: {@link #supportsTypeConstructor}: object and collection values in statements made from data are
 *   constructor calls {@code SCHEMA.TYPE(…)}; they were the grid text ({@code [Seoul, 04524]}, {@code {'a','b'}}), which
 *   Oracle can't run (defect 425, docs/chromite/swing-result-generate-sql.md "구조체 값").
 * - 2026-12-20 Chromite: {@link #isTableChangeUnderViewAllowed}: Oracle drops a table, or drops or changes a column or the
 *   primary key, under a view and marks the view INVALID; {@code CREATE OR REPLACE VIEW} makes it VALID again (checked on
 *   23.26). Schema Compare dropped such a view before the table change and lost the target's grants on it
 *   (defect 604, docs/chromite/schema-compare.md "뷰 바꾸기").
 * - 2026-12-28 Chromite: {@link #convertExternalDataType}: a text of SQLite becomes VARCHAR2 only when any text of its length
 *   fits the bytes of VARCHAR2 (task 1060, docs/chromite/sqlite-text-length.md).
 * - 2026-12-28 Chromite: {@link #convertExternalDataType}: types only the source has no longer change their values without a
 *   message: SQL Server money was REAL, bit strings a number, timetz a date, H2 CLOB a BLOB, and MySQL ENUM and SET CHAR, which
 *   added spaces (task 903, docs/chromite/swing-data-transfer.md "원본에만 있는 형식").
 * - 2026-12-28 Chromite: MySQL YEAR is NUMBER(4), TIMESTAMP refused its values. JSON has no length: the server refuses every one
 *   (ORA-03077) (task 903, docs/chromite/swing-data-transfer.md "대상이 거절하던 형식").
 * - 2026-12-29 Chromite: a type of a schema gets no length ({@link #getColumnTypeModifiers}). SYS.XMLTYPE(2000) and
 *   SYS.ANYDATA(3752) were refused, ORA-03060 (task 1152, docs/chromite/schema-compare.md "Oracle의 스키마에 속한 형식").
 * - 2026-12-29 Chromite: {@link #getTypeNameWithDigits} for columns of tables and query results, and a new
 *   column for a text of a query result counts its length in characters (task 1150, docs/chromite/swing-data-transfer.md "Oracle 쿼리 결과의 형식").
 * - 2026-12-29 Chromite: {@link #getColumnTypeModifiers} writes (*,2) and FLOAT(20) as typed (task 1168,
 *   docs/chromite/swing-table-designer.md "Oracle의 NUMBER").
 * - 2026-12-29 Chromite: {@link #escapeScriptValue} quotes both INTERVAL types in statements made from data. They were
 *   {@code 1 2:3:4.0}, which Oracle can't read (task 1181, docs/chromite/swing-data-transfer.md "Oracle SQL 내보내기의 BLOB과 INTERVAL").
 * - 2026-12-29 Chromite: {@link #getImplicitCommit}: DDL commits what was open. The answer of the server says only that there is
 *   a transaction, so a row lock after {@code INSERT; DROP TABLE} was shown as uncommitted changes (task 1165,
 *   docs/chromite/idle-transactions.md "커밋하는 다른 문장").
 * - 2026-12-29 Chromite: DECFLOAT of H2 and DB2 is NUMBER, as DECIMAL(38,0) it lost its decimals (task 914,
 *   docs/chromite/swing-data-transfer.md "정밀도 없는 수").
 * - 2026-12-29 Chromite: {@link #getImplicitCommit} knows CREATE PRIVATE TEMPORARY TABLE … ON COMMIT PRESERVE DEFINITION, which
 *   commits too (task 1175, docs/chromite/idle-transactions.md "커밋하는 다른 문장").
 * - 2027-01-02 Chromite: {@link #convertExternalDataType}: the point, linestring, polygon … columns of MySQL and MariaDB become
 *   SDO_GEOMETRY as geometry does. They were VARCHAR2(100) (task 1355, docs/chromite/swing-data-transfer.md "다른 DB의 기하를 옮길 새 열").
 * - 2027-01-02 Chromite: {@link #getUnlimitedDecimalType}: DECIMAL without precision of SQLite is NUMBER instead of DOUBLE PRECISION
 *   (task 1404, docs/chromite/swing-data-transfer.md "정밀도 없는 수").
 * - 2027-01-02 Chromite: {@link #takesAnyScale} (task 1422, docs/chromite/postgresql-negative-scale.md).
 * - 2027-01-02 Chromite: {@link #getDecimalLimits}: how many digits a new column can have (task 1407,
 *   docs/chromite/swing-data-transfer.md "대상보다 긴 십진수")
 */
public class OracleSQLDialect extends JDBCSQLDialect
    implements SQLDataTypeConverter, SQLDialectDDLExtension, SQLDialectSchemaController, JDBCTransactionProbe,
    JDBCServerSessionIdReader {
    private static final Log log = Log.getLog(OracleSQLDialect.class);

    private static final String SQLITE_DIALECT_ID = "sqlite"; //$NON-NLS-1$
    // INTERVAL DAY TO SECOND of a table's column, INTERVALDS of a query's
    private static final String TYPE_NAME_PREFIX_INTERVAL = "INTERVAL"; //$NON-NLS-1$
    // In AL32UTF8
    private static final int MAX_CHARACTER_BYTES = 4;
    // A PL/SQL call: a SELECT of the function would itself begin a transaction in a SERIALIZABLE session
    private static final String TRANSACTION_PROBE = "BEGIN ? := DBMS_TRANSACTION.LOCAL_TRANSACTION_ID; END;"; //$NON-NLS-1$
    // A PL/SQL call for the same reason (SELECT … FROM dual began one in a SERIALIZABLE session on the test server)
    private static final String SESSION_ID_READ = "BEGIN ? := SYS_CONTEXT('USERENV', 'SID'); END;"; //$NON-NLS-1$

    /**
     * The SID of the session, through a PL/SQL call, which begins no transaction also in a SERIALIZABLE session.
     */
    @Nullable
    @Override
    public String readServerSessionId(@NotNull DBPDataSource dataSource, @NotNull Connection connection) throws SQLException {
        try (CallableStatement call = connection.prepareCall(SESSION_ID_READ)) {
            call.setQueryTimeout(READ_TIMEOUT_SECONDS);
            call.registerOutParameter(1, Types.VARCHAR);
            call.execute();
            return call.getString(1);
        }
    }

    /**
     * Oracle begins a transaction only with something to end: a change, a row or table lock (SELECT FOR UPDATE, LOCK
     * TABLE, also a DML that changed no row), SET TRANSACTION, or a SERIALIZABLE or READ ONLY transaction's snapshot. A
     * plain READ COMMITTED SELECT begins none. What it holds is in V$TRANSACTION and V$LOCK, which most logins may not
     * read, so the answer says only that there is one; the query manager adds what it saw run.
     */
    @Nullable
    @Override
    public DBCServerTransaction probeTransaction(@NotNull DBPDataSource dataSource, @NotNull Connection connection) throws SQLException {
        try (CallableStatement call = connection.prepareCall(TRANSACTION_PROBE)) {
            call.setQueryTimeout(TIMEOUT_SECONDS);
            call.registerOutParameter(1, Types.VARCHAR);
            call.execute();
            return call.getString(1) == null ? DBCServerTransaction.NONE
                : new DBCServerTransaction(DBCServerTransaction.Kind.HOLDING, Set.of());
        }
    }

    // Measured on 23.26. Left out because they keep the transaction, always or in one of their forms: ALTER SESSION, LOCK TABLE,
    // SET ROLE, EXPLAIN PLAN. Left out because nothing was measured: ALTER of kinds that are not listed, ALTER SYSTEM, AUDIT. A
    // block may run a DDL unseen. CREATE PRIVATE TEMPORARY TABLE commits only with ON COMMIT PRESERVE DEFINITION: these words
    // may stand in a string or a comment, so after one of those nothing is said.
    private static final Pattern COMMITTING_DDL = Pattern.compile(
        "(?:\\s+|--[^\\n]*(?:\\n|$)|/\\*.*?\\*/)*+(?:CREATE\\s+(?!PRIVATE\\b)[A-Z]" //$NON-NLS-1$
            + "|CREATE\\s+PRIVATE\\s+TEMPORARY\\s+TABLE\\s[^'\"/-]*\\bON\\s+COMMIT\\s+PRESERVE\\s+DEFINITION\\b|DROP\\s|TRUNCATE\\s|RENAME\\s|COMMENT\\s+ON\\s|GRANT\\s|REVOKE\\s" //$NON-NLS-1$
            + "|ANALYZE\\s|PURGE\\s" //$NON-NLS-1$
            + "|ALTER\\s+(?:TABLE|INDEX|(?:MATERIALIZED\\s+)?VIEW|SEQUENCE|TRIGGER|PROCEDURE|FUNCTION|PACKAGE|TYPE)\\s).*", //$NON-NLS-1$
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    /**
     * A DDL statement commits before and after it runs. Only for Oracle itself: servers that merely speak its dialect
     * (YashanDB) were not measured.
     */
    @NotNull
    @Override
    public SQLImplicitCommit getImplicitCommit(@NotNull DBPDataSource dataSource, @NotNull String statement) {
        return "Oracle".equalsIgnoreCase(dataSource.getInfo().getDatabaseProductName()) //$NON-NLS-1$
            && COMMITTING_DDL.matcher(statement).matches() ? SQLImplicitCommit.ENDS : SQLImplicitCommit.NONE;
    }

    // Text form of a UUID (8-4-4-4-12 hex digits)
    private static final int UUID_TEXT_LENGTH = 36;
    // Longest VARCHAR2 with the default MAX_STRING_SIZE = STANDARD and with MAX_STRING_SIZE = EXTENDED (12c and later)
    private static final long MAX_VARCHAR2_LENGTH_STANDARD = 4000;
    private static final long MAX_VARCHAR2_LENGTH_EXTENDED = 32767;
    private static final String MAX_STRING_SIZE_EXTENDED = "EXTENDED";
    private static final String TYPE_NAME_TIMESTAMP_WITH_TIME_ZONE = "TIMESTAMP WITH TIME ZONE";
    private static final String TYPE_NAME_BINARY_FLOAT = "BINARY_FLOAT";
    private static final String TYPE_NAME_BINARY_DOUBLE = "BINARY_DOUBLE";
    private static final String TYPE_NAME_CHAR = "CHAR";
    // Binary digits of an IEEE single precision value: JDBC FLOAT up to this precision is single precision
    private static final int MAX_BINARY_FLOAT_PRECISION = 24;

    private static final String[] EXEC_KEYWORDS = new String[]{"call"};

    private static final String[] ORACLE_NON_TRANSACTIONAL_KEYWORDS = ArrayUtils.concatArrays(
        BasicSQLDialect.NON_TRANSACTIONAL_KEYWORDS,
        new String[]{
            "CREATE", "ALTER", "DROP",
            "ANALYZE", "VALIDATE",
        }
    );

    private static final String[][] ORACLE_BEGIN_END_BLOCK = new String[][]{
        {SQLConstants.BLOCK_BEGIN, SQLConstants.BLOCK_END},
        {"LOOP", SQLConstants.BLOCK_END + " LOOP"},
        {SQLConstants.KEYWORD_CASE, SQLConstants.BLOCK_END + " " + SQLConstants.KEYWORD_CASE},
    };

    private static final String[] ORACLE_BLOCK_HEADERS = new String[]{
        "DECLARE",
        "PACKAGE"
    };

    private static final String[] ORACLE_INNER_BLOCK_PREFIXES = new String[]{
        "AS",
        "IS",
    };

    private static final String[] ADVANCED_KEYWORDS = {
        "REPLACE",
        "PACKAGE",
        "FUNCTION",
        "TYPE",
        "BODY",
        "RECORD",
        "TRIGGER",
        "MATERIALIZED",
        "IF",
        "EACH",
        "RETURN",
        "WRAPPED",
        "AFTER",
        "BEFORE",
        "DATABASE",
        "ANALYZE",
        "VALIDATE",
        "STRUCTURE",
        "COMPUTE",
        "STATISTICS",
        "LOOP",
        "WHILE",
        "BULK",
        "ELSIF",
        "EXIT",
        "SUBPARTITION",
        "TEMPFILE",
        "DATAFILE",
        "TABLESPACE",
        "LATERAL"
    };

    private static final SQLDialectFeatures.GlobalVariableInfo[] GLOBAL_VARIABLES = {
        new SQLDialectFeatures.GlobalVariableInfo("SYSDATE", OracleMessages.global_variable_sysdate, DBPDataKind.DATETIME),
        new SQLDialectFeatures.GlobalVariableInfo("SYSTIMESTAMP", OracleMessages.global_variable_systimestamp, DBPDataKind.DATETIME),
        new SQLDialectFeatures.GlobalVariableInfo("DBTIMEZONE", OracleMessages.global_variable_dbtimezone, DBPDataKind.DATETIME),
        new SQLDialectFeatures.GlobalVariableInfo("SESSIONTIMEZONE", OracleMessages.global_variable_sessiontimezone, DBPDataKind.DATETIME),
        new SQLDialectFeatures.GlobalVariableInfo("CURRENT_DATE", OracleMessages.global_variable_current_date, DBPDataKind.DATETIME),
        new SQLDialectFeatures.GlobalVariableInfo("CURRENT_TIMESTAMP", OracleMessages.global_variable_current_timestamp, DBPDataKind.DATETIME),
        new SQLDialectFeatures.GlobalVariableInfo("ORA_INVOKING_USER", OracleMessages.global_variable_ora_invoking_user, DBPDataKind.STRING),
        new SQLDialectFeatures.GlobalVariableInfo("ORA_INVOKING_USERID", OracleMessages.global_variable_ora_invoking_userid, DBPDataKind.NUMERIC),
        new SQLDialectFeatures.GlobalVariableInfo("UID", OracleMessages.global_variable_uid, DBPDataKind.NUMERIC),
        new SQLDialectFeatures.GlobalVariableInfo("USER", OracleMessages.global_variable_user, DBPDataKind.STRING),
    };

    private static final String AUTO_INCREMENT_KEYWORD = "GENERATED ALWAYS AS IDENTITY";
    private boolean crlfBroken;
    private DBPPreferenceStore preferenceStore;
    private long maxVarchar2Length = MAX_VARCHAR2_LENGTH_STANDARD;

    public OracleSQLDialect() {
        super("Oracle", "oracle");
        setUnquotedIdentCase(DBPIdentifierCase.UPPER);
    }

    public void initDriverSettings(JDBCSession session, JDBCDataSource dataSource, JDBCDatabaseMetaData metaData) {
        super.initDriverSettings(session, dataSource, metaData);
        crlfBroken = !dataSource.isServerVersionAtLeast(11, 0);
        preferenceStore = dataSource.getContainer().getPreferenceStore();
        maxVarchar2Length = readMaxVarchar2Length(session);

        addFunctions(
            Arrays.asList(
                "SUBSTR", "APPROX_COUNT_DISTINCT",
                "REGEXP_SUBSTR", "REGEXP_INSTR", "REGEXP_REPLACE", "REGEXP_LIKE", "REGEXP_COUNT",
                // Additions from #323
                //Number Functions:
                "BITAND",
                "COSH",
                "NANVL",
                "REMAINDER",
                "SINH",
                "TANH",
                "TRUNC",

                //Character Functions Returning Character Values:
                "CHR",
                "INITCAP",
                "LPAD",
                "NLS_INITCAP",
                "NLS_LOWER",
                "NLSSORT",
                "NLS_UPPER",
                "RPAD",
                "REVERSE",
                "SUBSTRB",
                "SUBSTRC",
                "SUBSTR2",
                "SUBSTR4",

                // NLS Character Functions:
                "NLS_CHARSET_DECL_LEN",
                "NLS_CHARSET_ID",
                "NLS_CHARSET_NAME",

                //Character Functions Returning Number VALUES:
                "INSTR",
                "INSTRB",
                "INSTRC",
                "INSTR2",
                "INSTR4",
                "LENGTHB",
                "LENGTH",

                //Datetime Functions:
                "ADD_MONTHS",
                "FROM_TZ",
                "LAST_DAY",
                "MONTHS_BETWEEN",
                "NEW_TIME",
                "NEXT_DAY",
                "NUMTODSINTERVAL",
                "NUMTOYMINTERVAL",
                "SYS_EXTRACT_UTC",
                "TO_CHAR",
                "TO_TIMESTAMP",
                "TO_TIMESTAMP_TZ",
                "TO_DSINTERVAL",
                "TO_YMINTERVAL",
                "TRUNC",
                "TZ_OFFSET",

                //General Comparison Functions:
                "GREATEST",
                "LEAST",

                //Conversion Functions:
                "ASCIISTR",
                "BIN_TO_NUM",
                "CHARTOROWID",
                "COMPOSE",
                "DECOMPOSE",
                "HEXTORAW",
                "NUMTODSINTERVAL",
                "NUMTOYMINTERVAL",
                "RAWTOHEX",
                "RAWTONHEX",
                "ROWIDTOCHAR",
                "ROWIDTONCHAR",
                "SCN_TO_TIMESTAMP",
                "TIMESTAMP_TO_SCN",
                "TO_BINARY_DOUBLE",
                "TO_BINARY_FLOAT",
                "TO_CHAR",
                "TO_CLOB",
                "TO_DATE",
                "TO_DSINTERVAL",
                "TO_LOB",
                "TO_MULTI_BYTE",
                "TO_NCHAR",
                "TO_NCLOB",
                "TO_NUMBER",
                "TO_DSINTERVAL",
                "TO_SINGLE_BYTE",
                "TO_TIMESTAMP",
                "TO_TIMESTAMP_TZ",
                "TO_YMINTERVAL",
                "TO_YMINTERVAL",
                "UNISTR",

                //Large Object Functions:
                "BFILENAME",
                "EMPTY_BLOB",
                "EMPTY_CLOB",

                //Collection Functions:
                "POWERMULTISET",
                "POWERMULTISET_BY_CARDINALITY",

                //Hierarchical FUNCTION:
                "SYS_CONNECT_BY_PATH",

                //Data Mining Functions:
                "CLUSTER_ID",
                "CLUSTER_PROBABILITY",
                "CLUSTER_SET",
                "FEATURE_ID",
                "FEATURE_SET",
                "FEATURE_VALUE",
                "PREDICTION",
                "PREDICTION_COST",
                "PREDICTION_DETAILS",
                "PREDICTION_PROBABILITY",
                "PREDICTION_SET",

                //XML Functions:
                "APPENDCHILDXML",
                "DELETEXML",
                "DEPTH",
                "EXISTSNODE",
                "EXTRACTVALUE",
                "INSERTCHILDXML",
                "INSERTXMLBEFORE",
                "PATH",
                "SYS_DBURIGEN",
                "SYS_XMLAGG",
                "SYS_XMLGEN",
                "UPDATEXML",
                "XMLAGG",
                "XMLCDATA",
                "XMLCOLATTVAL",
                "XMLCOMMENT",
                "XMLCONCAT",
                "XMLFOREST",
                "XMLPARSE",
                "XMLPI",
                "XMLQUERY",
                "XMLROOT",
                "XMLSEQUENCE",
                "XMLSERIALIZE",
                "XMLTABLE",
                "XMLTRANSFORM",

                //Encoding and Decoding Functions:
                "DECODE",
                "DUMP",
                "ORA_HASH",
                "VSIZE",

                //NULL-Related Functions:
                "LNNVL",
                "NVL",
                "NVL2",

                //Environment and Identifier Functions:
                "SYS_CONTEXT",
                "SYS_GUID",
                "SYS_TYPEID",
                "UID",
                "USERENV",

                //Aggregate Functions:
                "CORR_S",
                "CORR_K",
                "FIRST",
                "GROUP_ID",
                "GROUPING_ID",
                "LAST",
                "MEDIAN",
                "STATS_BINOMIAL_TEST",
                "STATS_CROSSTAB",
                "STATS_F_TEST",
                "STATS_KS_TEST",
                "STATS_MODE",
                "STATS_MW_TEST",
                "STATS_ONE_WAY_ANOVA",
                "STATS_T_TEST_ONE",
                "STATS_T_TEST_PAIRED",
                "STATS_T_TEST_INDEP",
                "STATS_T_TEST_INDEPU",
                "STATS_WSR_TEST",
                "STDDEV",
                "VARIANCE",

                //Analytic Functions:
                "FIRST",
                "FIRST_VALUE",
                "LAG",
                "LAST",
                "LAST_VALUE",
                "LEAD",
                "NTILE",
                "RATIO_TO_REPORT",
                "STDDEV",
                "VARIANCE",
                "COALESCE",

                //Object Reference Functions:
                "MAKE_REF",
                "REFTOHEX",

                //Model Functions:
                "CV",
                "ITERATION_NUMBER",
                "PRESENTNNV",
                "PRESENTV",
                "PREVIOUS",

                // Other #4134
                "EXTRACT",
                "LISTAGG",
                "OVER",
                "RANK"
            ));
        removeSQLKeyword("SYSTEM");

        for (String kw : ADVANCED_KEYWORDS) {
            addSQLKeyword(kw);
        }

        // Added keywords for Oracle KEEP clause support
        addSQLKeyword("KEEP");
        addSQLKeyword("DENSE_RANK");

        addKeywords(Arrays.stream(GLOBAL_VARIABLES).map(SQLDialectFeatures.GlobalVariableInfo::name).toList(), DBPKeywordType.OTHER);
        turnFunctionIntoKeyword("TRUNCATE");

        super.cachedDialectSkipTokenPredicates = this.makeDialectSkipTokenPredicates(dataSource);
    }

    /**
     * The longest VARCHAR2 of the database: MAX_STRING_SIZE = EXTENDED raises it from 4000 to 32767 bytes.
     * V$PARAMETER needs SELECT_CATALOG_ROLE or a grant, and servers before 12c have no such parameter: then the
     * STANDARD limit is kept (a longer string becomes CLOB, which holds every value). Any failure of the probe (also a
     * driver or session that gives no statement or result) keeps the STANDARD limit: the dialect is set up while connecting
     * and for parsing, which a metadata probe must never break.
     */
    private static long readMaxVarchar2Length(@NotNull JDBCSession session) {
        try {
            String maxStringSize = JDBCUtils.queryString(session, "SELECT VALUE FROM V$PARAMETER WHERE NAME = 'max_string_size'"); //$NON-NLS-1$
            if (MAX_STRING_SIZE_EXTENDED.equalsIgnoreCase(CommonUtils.trim(maxStringSize))) {
                return MAX_VARCHAR2_LENGTH_EXTENDED;
            }
        } catch (Exception e) {
            log.debug("Can't read MAX_STRING_SIZE: " + e.getMessage()); //$NON-NLS-1$
        }
        return MAX_VARCHAR2_LENGTH_STANDARD;
    }

    @Override
    protected void loadDataTypesFromDatabase(JDBCDataSource dataSource) {
        super.loadDataTypesFromDatabase(dataSource);
        addDataTypes(OracleDataType.PREDEFINED_TYPES.keySet());
    }

    @Override
    public String[][] getBlockBoundStrings() {
        return ORACLE_BEGIN_END_BLOCK;
    }

    @Override
    public String[] getBlockHeaderStrings() {
        return ORACLE_BLOCK_HEADERS;
    }

    @Nullable
    @Override
    public String[] getInnerBlockPrefixes() {
        return ORACLE_INNER_BLOCK_PREFIXES;
    }

    @NotNull
    @Override
    public String[] getExecuteKeywords() {
        return EXEC_KEYWORDS;
    }

    @NotNull
    @Override
    public MultiValueInsertMode getDefaultMultiValueInsertMode() {
        return MultiValueInsertMode.INSERT_ALL;
    }

    @Override
    public String getLikeEscapeClause(@NotNull String escapeChar) {
        return " ESCAPE " + getQuotedString(escapeChar);
    }

    @NotNull
    @Override
    public String escapeScriptValue(DBSTypedObject attribute, @NotNull Object value, @NotNull String strValue) {
        if (CommonUtils.isNaN(value) || CommonUtils.isInfinite(value)) {
            // These special values should be quoted, as shown in the example below
            // https://docs.oracle.com/cd/B19306_01/server.102/b14200/functions090.htm
            return '\'' + String.valueOf(value) + '\'';
        }
        if (attribute.getTypeName().startsWith(TYPE_NAME_PREFIX_INTERVAL)) {
            // An object of the driver, whose text is no literal: 1 2:3:4.0
            return getQuotedString(strValue);
        }
        return super.escapeScriptValue(attribute, value, strValue);
    }

    @Override
    public boolean supportsAliasInSelect() {
        return true;
    }

    @Override
    public boolean supportsAliasInUpdate() {
        return true;
    }

    @Override
    public boolean supportsAsKeywordBeforeAliasInFromClause() {
        return false;
    }

    @Override
    public boolean supportsTableDropCascade() {
        return true;
    }

    @Nullable
    @Override
    public SQLExpressionFormatter getCaseInsensitiveExpressionFormatter(@NotNull DBCLogicalOperator operator) {
        if (operator == DBCLogicalOperator.LIKE) {
            return (left, right) -> "UPPER(" + left + ") LIKE UPPER(" + right + ")";
        }
        return super.getCaseInsensitiveExpressionFormatter(operator);
    }

    @Override
    public boolean isDelimiterAfterBlock() {
        return true;
    }

    @NotNull
    @Override
    public DBDBinaryFormatter getNativeBinaryFormatter() {
        return OracleBinaryFormatter.INSTANCE;
    }

    @Nullable
    @Override
    public String getDualTableName() {
        return "DUAL";
    }

    @Override
    public boolean supportsMergeStatement() {
        return true;
    }

    @Override
    public boolean supportsTypeConstructor() {
        return true;
    }

    @Override
    public boolean isTableChangeUnderViewAllowed() {
        return true;
    }

    @NotNull
    @Override
    public String[] getNonTransactionKeywords() {
        return ORACLE_NON_TRANSACTIONAL_KEYWORDS;
    }

    @Override
    protected String getStoredProcedureCallInitialClause(DBSProcedure proc) {
        if (proc.getProcedureType() == DBSProcedureType.FUNCTION) {
            return SQLConstants.KEYWORD_SELECT + " " + proc.getFullyQualifiedName(DBPEvaluationContext.DML);
        } else {
            return "CALL " + proc.getFullyQualifiedName(DBPEvaluationContext.DML);
        }
    }

    @NotNull
    @Override
    protected String getProcedureCallEndClause(DBSProcedure procedure) {
        if (procedure.getProcedureType() == DBSProcedureType.FUNCTION) {
            return "FROM DUAL";
        }
        return super.getProcedureCallEndClause(procedure);
    }

    @Override
    public boolean isDisableScriptEscapeProcessing() {
        return preferenceStore == null || preferenceStore.getBoolean(OracleConstants.PREF_DISABLE_SCRIPT_ESCAPE_PROCESSING);
    }

    @Override
    public boolean supportsUuid() {
        return false;
    }

    @NotNull
    @Override
    public String[] getScriptDelimiters() {
        return super.getScriptDelimiters();
    }

    @Override
    public boolean isCRLFBroken() {
        return crlfBroken;
    }

    @Override
    public String getColumnTypeModifiers(@NotNull DBPDataSource dataSource, @NotNull DBSTypedObject column, @NotNull String typeName, @NotNull DBPDataKind dataKind) {
        if (typeName.indexOf(SQLConstants.STRUCT_SEPARATOR) > 0) {
            // A type of a schema (SYS.XMLTYPE, MDSYS.SDO_GEOMETRY, object types): the length that the catalog gives is that of the
            // stored value, and Oracle refuses SYS.XMLTYPE(2000)
            return "";
        }
        if (column instanceof OracleTableColumn oracleColumn && oracleColumn.getTypedDigits() != null) {
            return oracleColumn.getTypedDigits();
        }
        Integer scale;
        switch (typeName) {
            case OracleConstants.TYPE_NUMBER:
            case OracleConstants.TYPE_DECIMAL:
                DBSDataType dataType = DBUtils.getDataType(column);
                scale = column.getScale();
                int precision = CommonUtils.toInt(column.getPrecision());
                if (precision == 0 && dataType != null && scale != null && scale == dataType.getMinScale()) {
                    return "";
                }
                if (precision == 0 && scale == null) {
                    // No precision and no scale (PostgreSQL numeric copied to a new column): NUMBER(38) is an
                    // integer and cut the fraction, NUMBER keeps every value of up to 38 digits
                    return "";
                }
                if (precision == 0 || precision > OracleConstants.NUMERIC_MAX_PRECISION) {
                    precision = OracleConstants.NUMERIC_MAX_PRECISION;
                }
                if (scale != null || precision > 0) {
                    // 38 - is default precision value. And we can not add scale here.
                    // It will be changed to 0 automatically after table creation from the Oracle side.
                    return "(" + (precision > 0 ? precision : "38") + (scale != null ? "," + scale : "") +  ")";
                }
                break;
            case OracleConstants.TYPE_INTERVAL_DAY_SECOND:
                // This interval type has fractional seconds precision. In bounds from 0 to 9. We can show this parameter.
                // The day precision stands inside the type name, as INTERVAL DAY(2) TO SECOND(6): OracleTableColumn.getFullTypeName
                scale = column.getScale();
                if (scale == null) {
                    return "";
                }
                if (scale < 0 || scale > 9) {
                    scale = OracleConstants.INTERVAL_DEFAULT_SECONDS_PRECISION;
                }
                return "(" + scale + ")";
            case OracleConstants.TYPE_NAME_VARCHAR2:
            case TYPE_NAME_CHAR:
                String lengthModifier = super.getColumnTypeModifiers(dataSource, column, typeName, dataKind);
                if (lengthModifier != null && lengthModifier.endsWith(")")
                    && column instanceof OracleTableColumn oracleColumn && oracleColumn.isCharLengthSemantics()) {
                    // Without the qualifier the length counts bytes (default NLS_LENGTH_SEMANTICS = BYTE)
                    return lengthModifier.substring(0, lengthModifier.length() - 1) + " " + OracleTableColumn.CHAR_LENGTH_SEMANTICS + ")";
                }
                return lengthModifier;
            case OracleConstants.TYPE_NAME_BFILE:
            case OracleConstants.TYPE_NAME_CFILE:
            case OracleConstants.TYPE_CONTENT_POINTER:
            case OracleConstants.TYPE_LONG:
            case OracleConstants.TYPE_LONG_RAW:
            case OracleConstants.TYPE_OCTET:
            case OracleConstants.TYPE_INTERVAL_YEAR_MONTH:
            case OracleConstants.TYPE_NAME_JSON:
                // Don't add modifiers to these types
                return "";
        }
        return super.getColumnTypeModifiers(dataSource, column, typeName, dataKind);
    }

    @Nullable
    @Override
    public String getTypeNameWithDigits(@NotNull DBSTypedObject typedObject, boolean newColumn) {
        if (typedObject instanceof OracleTableColumn column) {
            return column.getTypeWithDigits();
        }
        if (!(typedObject instanceof OracleColumnMetaData column)) {
            return null;
        }
        String typeName = column.getTypeName();
        int length = CommonUtils.toInt(column.getPrecision());
        if (newColumn && length > 0 && (typeName.equals(OracleConstants.TYPE_NAME_VARCHAR2) || typeName.equals(TYPE_NAME_CHAR))) {
            // The driver doesn't tell whether the length counts bytes or characters, and characters hold every value of as many bytes
            return typeName + "(" + length + " " + OracleTableColumn.CHAR_LENGTH_SEMANTICS + ")";
        }
        return column.getTypeWithDigits();
    }

    @Override
    public String getUnlimitedDecimalType() {
        return OracleConstants.TYPE_NUMBER;
    }

    @Override
    public boolean takesAnyScale() {
        return true;
    }

    @NotNull
    @Override
    public DecimalLimits getDecimalLimits() {
        return new DecimalLimits(38, 127, 127);
    }

    @Override
    public String convertExternalDataType(@NotNull SQLDialect sourceDialect, @NotNull DBSTypedObject sourceTypedObject, @Nullable DBPDataTypeProvider targetTypeProvider) {
        String type = super.convertExternalDataType(sourceDialect, sourceTypedObject, targetTypeProvider);
        if (type != null) {
            return type;
        }
        String externalTypeName = sourceTypedObject.getTypeName().toUpperCase(Locale.ENGLISH);
        String localDataType = null, dataTypeModifies = null;

        switch (externalTypeName) {
            case "XML":
            case "XMLTYPE":
                localDataType = OracleConstants.TYPE_FQ_XML;
                break;
            case "JSON":
            case "JSONB":
                localDataType = "JSON";
                break;
            case "GEOMETRY":
            case "GEOGRAPHY":
            case "SDO_GEOMETRY":
                localDataType = OracleConstants.TYPE_FQ_GEOMETRY;
                break;
            case "NUMERIC":
                localDataType = OracleConstants.TYPE_NUMBER;
                if (sourceTypedObject.getPrecision() != null) {
                    dataTypeModifies = sourceTypedObject.getPrecision().toString();
                    if (sourceTypedObject.getScale() != null) {
                        dataTypeModifies += "," + sourceTypedObject.getScale();
                    }
                }
                break;
            case "DECFLOAT":
                localDataType = OracleConstants.TYPE_NUMBER;
                break;
            case "UUID":
            case "UNIQUEIDENTIFIER":
                localDataType = OracleConstants.TYPE_NAME_VARCHAR2;
                dataTypeModifies = String.valueOf(UUID_TEXT_LENGTH);
                break;
            case "OID":
                // PostgreSQL's 4 bytes without a sign, which INTEGER holds here as every other integer
                localDataType = "INTEGER";
                break;
            case "YEAR":
                // MySQL reads it as a number
                localDataType = OracleConstants.TYPE_NUMBER;
                dataTypeModifies = "4";
                break;
        }
        boolean geometry = !(sourceDialect instanceof OracleSQLDialect) && GISGeometryLimits.isGeometryColumn(sourceTypedObject);
        if (geometry) {
            localDataType = OracleConstants.TYPE_FQ_GEOMETRY;
        }
        if (localDataType == null && !(sourceDialect instanceof OracleSQLDialect)) {
            String moneyModifiers = DBStructUtils.getMoneyModifiers(sourceTypedObject);
            Integer textLength = DBStructUtils.getForeignTextLength(sourceTypedObject, targetTypeProvider);
            if (moneyModifiers != null) {
                localDataType = OracleConstants.TYPE_NUMBER;
                dataTypeModifies = moneyModifiers.substring(1, moneyModifiers.length() - 1);
            } else if (textLength != null && textLength > 0 && textLength <= maxVarchar2Length) {
                localDataType = OracleConstants.TYPE_NAME_VARCHAR2;
                dataTypeModifies = textLength + " " + OracleTableColumn.CHAR_LENGTH_SEMANTICS;
            } else if (textLength != null || sourceTypedObject.getTypeID() == Types.CLOB) {
                localDataType = OracleConstants.TYPE_CLOB;
            }
        }
        if (localDataType == null && DBStructUtils.isTimestampWithTimeZone(sourceTypedObject)) {
            // timestamptz, datetimeoffset: TIMESTAMP would drop the offset
            localDataType = TYPE_NAME_TIMESTAMP_WITH_TIME_ZONE;
        }
        if (localDataType == null) {
            // FLOAT, REAL and DOUBLE PRECISION of Oracle are decimal NUMBER types (exponent up to 125), so IEEE values
            // of other databases overflowed; BINARY_FLOAT/BINARY_DOUBLE hold them
            Integer precision = sourceTypedObject.getPrecision();
            switch (sourceTypedObject.getTypeID()) {
                case Types.REAL -> localDataType = TYPE_NAME_BINARY_FLOAT;
                case Types.DOUBLE -> localDataType = TYPE_NAME_BINARY_DOUBLE;
                case Types.FLOAT -> localDataType = precision != null && precision > 0 && precision <= MAX_BINARY_FLOAT_PRECISION ?
                    TYPE_NAME_BINARY_FLOAT : TYPE_NAME_BINARY_DOUBLE;
            }
        }
        if (localDataType == null && (sourceTypedObject.getTypeID() == Types.TIME || sourceTypedObject.getTypeID() == Types.TIME_WITH_TIMEZONE)) {
            // Oracle has no TIME type (CREATE TABLE failed with ORA-00902): keep the time of day on 1970-01-01
            localDataType = OracleConstants.TYPE_NAME_TIMESTAMP;
        }
        if (localDataType == null && sourceTypedObject.getDataKind() == DBPDataKind.STRING) {
            long maxLength = sourceTypedObject.getMaxLength();
            // VARCHAR2(4000 CHAR) still holds 4000 bytes at most. The columns of the servers keep VARCHAR2, for its indexes
            long neededLength = SQLITE_DIALECT_ID.equals(sourceDialect.getDialectId()) ? maxLength * MAX_CHARACTER_BYTES : maxLength;
            if (maxLength <= 0 || neededLength > maxVarchar2Length) {
                localDataType = OracleConstants.TYPE_CLOB;
            } else {
                // Lengths of other databases count characters, VARCHAR2(n) counts bytes with the default
                // NLS_LENGTH_SEMANTICS = BYTE (100 Korean characters need 300 bytes in AL32UTF8, ORA-12899).
                // VARCHAR2 rather than VARCHAR, which Oracle does not recommend.
                int typeID = sourceTypedObject.getTypeID();
                localDataType = (typeID == Types.CHAR || typeID == Types.NCHAR) && !DBStructUtils.isEnumOrSet(sourceTypedObject)
                    ? TYPE_NAME_CHAR : OracleConstants.TYPE_NAME_VARCHAR2;
                dataTypeModifies = maxLength + " " + OracleTableColumn.CHAR_LENGTH_SEMANTICS;
            }
        }
        if (localDataType == null) {
            return null;
        }
        if (targetTypeProvider != null) {
            try {
                DBSDataType dataType = targetTypeProvider.resolveDataType(new VoidProgressMonitor(), localDataType);
                if (dataType == null) {
                    // A server without Oracle Spatial keeps the text of a geometry
                    return geometry ? OracleConstants.TYPE_CLOB : null;
                }
                String targetTypeName = DBUtils.getObjectFullName(dataType, DBPEvaluationContext.DDL);
                if (dataTypeModifies != null) {
                    targetTypeName += "(" + dataTypeModifies + ")";
                }
                return targetTypeName;
            } catch (DBException e) {
                log.debug("Error resolving local data type", e);
                return null;
            }
        }
        return localDataType;
    }

    @NotNull
    @Override
    protected TokenPredicateSet makeDialectSkipTokenPredicatesImpl(@NotNull JDBCDataSource dataSource, @NotNull TokenPredicateFactory tt) {

        // Oracle SQL references could be found from https://docs.oracle.com/en/database/oracle/oracle-database/
        // by following through Get Started links till the SQL Language Reference link presented

        TokenPredicateSet conditions = TokenPredicateSet.of(
            // A type body holds member subprograms and ends with its own END (CREATE TYPE BODY). It has no initialization
            // section, so a block opened on the statement's prefix and closed by the END that pairs with it holds the whole body
            new TokenPredicatesCondition(
                SQLParserActionKind.BEGIN_BLOCK,
                tt.sequence(
                    "CREATE",
                    tt.optional("OR", "REPLACE"),
                    tt.optional(tt.alternative("EDITIONABLE", "NONEDITIONABLE")),
                    "TYPE", "BODY"
                ),
                tt.sequence()
            ),
            // https://docs.oracle.com/en/database/oracle/oracle-database/21/sqlrf/CREATE-FUNCTION.html#GUID-156AEDAC-ADD0-4E46-AA56-6D1F7CA63306
            // https://docs.oracle.com/en/database/oracle/oracle-database/21/sqlrf/CREATE-PROCEDURE.html#GUID-771879D8-BBFD-4D87-8A6C-290102142DA3
            // not fully described, only some cases partially discovered
            new TokenPredicatesCondition(
                SQLParserActionKind.SKIP_SUFFIX_TERM,
                tt.sequence(
                    "CREATE",
                    tt.optional("OR", "REPLACE"),
                    tt.optional(tt.alternative("EDITIONABLE", "NONEDITIONABLE")),
                    tt.alternative("FUNCTION", "PROCEDURE")
                ),
                tt.sequence(tt.alternative(
                    tt.sequence("RETURN", SQLTokenType.T_TYPE),
                    "deterministor", "pipelined", "parallel_enable", "result_cache",
                    ")",
                    tt.sequence("procedure", SQLTokenType.T_OTHER),
                    tt.sequence(SQLTokenType.T_OTHER, SQLTokenType.T_TYPE)
                ), ";")
            ),
            new TokenPredicatesCondition(
                SQLParserActionKind.BEGIN_BLOCK,
                tt.sequence(),
                tt.sequence(tt.not("END"), "IF", tt.not("EXISTS"))
            ),
            // 23ai CREATE ... IF NOT EXISTS: the rule above opened a block at its NOT (it sees one word after IF), and nothing
            // ends that block. Its EXISTS ends it, as BigQuery's dialect does for the same clause. IF EXISTS (ALTER, DROP) opens none
            new TokenPredicatesCondition(
                SQLParserActionKind.END_BLOCK,
                tt.token("CREATE"),
                tt.sequence("IF", "NOT", "EXISTS")
            ),
            // The AS / IS of a routine or a package body opens its declaration section, which the BEGIN of its body or its
            // initialization part closes, or the END of a package body without one. A package body counted BEGIN / END pairs
            // from its prefix instead, and the BEGIN of an initialization part has no END of its own (the body's END closes
            // both), so every following statement joined it
            // https://docs.oracle.com/en/database/oracle/oracle-database/12.2/lnpls/CREATE-PACKAGE-BODY-statement.html#GUID-68526FF2-96A1-4F14-A10B-4DD3E1CD80BE
            new TokenPredicatesCondition(
                SQLParserActionKind.BLOCK_HEADER,
                tt.sequence(
                        "CREATE",
                        tt.optional("OR", "REPLACE"),
                        tt.optional(tt.alternative("EDITIONABLE", "NONEDITIONABLE")),
                        tt.alternative("FUNCTION", "PROCEDURE", tt.sequence("PACKAGE", "BODY"))
                ),
                tt.alternative("AS", "IS")
            ),
            // A subprogram declared in that declaration section (PROCEDURE / FUNCTION as the first word of a declaration, after
            // the AS / IS or after the ";" of the previous one) has its own heading, AS / IS, declarations and BEGIN ... END: the
            // script parser opens a header for it inside the routine's or package body's, so that its BEGIN does not close that.
            // The DECLARE section of an anonymous block or a trigger (and a DECLARE block inside those units) holds such
            // subprograms too: there the parser opens the header inside the DECLARE's
            new TokenPredicatesCondition(
                SQLParserActionKind.NESTED_BLOCK_HEADER,
                tt.alternative(
                    tt.sequence(
                        "CREATE",
                        tt.optional("OR", "REPLACE"),
                        tt.optional(tt.alternative("EDITIONABLE", "NONEDITIONABLE")),
                        tt.alternative("FUNCTION", "PROCEDURE", tt.sequence("PACKAGE", "BODY"), "TRIGGER")
                    ),
                    "DECLARE"
                ),
                tt.sequence(tt.alternative(";", "AS", "IS", "DECLARE"), tt.alternative("PROCEDURE", "FUNCTION"))
            ),
            // A call specification is the whole body of its routine: no BEGIN follows to end the header that the AS / IS above
            // opened, so its first words end it. Java and C (LANGUAGE JAVA|C, the older EXTERNAL NAME|LIBRARY) and MLE
            // (MLE MODULE|LANGUAGE, 23ai). Two words, not LANGUAGE alone, so that a declaration of a variable named LANGUAGE,
            // EXTERNAL or MLE still opens the declaration section. AGGREGATE / PIPELINED USING has no AS / IS and opens nothing.
            // The script parser takes it only right after the AS / IS that opened the header and then ends the statement at the
            // next ";" (SQLScriptParser); after a nested subprogram's AS / IS it ends only that subprogram's header (a package
            // body's subprograms too: "FUNCTION f RETURN NUMBER AS LANGUAGE JAVA NAME '…';", and those of a DECLARE section:
            // "DECLARE PROCEDURE c IS LANGUAGE C …; BEGIN … END;")
            new TokenPredicatesCondition(
                SQLParserActionKind.END_BLOCK,
                tt.alternative(
                    tt.sequence(
                        "CREATE",
                        tt.optional("OR", "REPLACE"),
                        tt.optional(tt.alternative("EDITIONABLE", "NONEDITIONABLE")),
                        tt.alternative("FUNCTION", "PROCEDURE", tt.sequence("PACKAGE", "BODY"), "TRIGGER")
                    ),
                    "DECLARE"
                ),
                tt.sequence(
                    tt.alternative("AS", "IS"),
                    tt.alternative(
                        tt.sequence("LANGUAGE", tt.alternative("JAVA", "C")),
                        tt.sequence("EXTERNAL", tt.alternative("NAME", "LIBRARY")),
                        tt.sequence("MLE", tt.alternative("MODULE", "LANGUAGE"))
                    )
                )
            ),
            // A function implemented by a type or package (AGGREGATE USING, PIPELINED USING, PIPELINED ROW|TABLE POLYMORPHIC
            // USING) has no body and no AS / IS either: no header is open when its USING comes, and the script parser takes an
            // END_BLOCK with no block open as such a routine, ended at the next ";" which it keeps (PLS-00103 without it)
            new TokenPredicatesCondition(
                SQLParserActionKind.END_BLOCK,
                tt.sequence(
                    "CREATE",
                    tt.optional("OR", "REPLACE"),
                    tt.optional(tt.alternative("EDITIONABLE", "NONEDITIONABLE")),
                    "FUNCTION"
                ),
                tt.sequence(tt.alternative("AGGREGATE", "PIPELINED", "POLYMORPHIC"), "USING")
            )
        );



        if (dataSource.isServerVersionAtLeast(12, 1)) {
            // for WITH procedures and functions prepending select clause introduced in 12.1
            //     https://oracle-base.com/articles/12c/with-clause-enhancements-12cr1
            // notation presented in https://docs.oracle.com/en/database/oracle/oracle-database/18/sqlrf/SELECT.html
            // but missing in https://docs.oracle.com/cd/E11882_01/server.112/e41084/statements_10002.htm
            conditions.add(new TokenPredicatesCondition(
                SQLParserActionKind.SKIP_SUFFIX_TERM,
                tt.token("WITH"),
                tt.sequence("END", ";")
            ));
        }

        return conditions;
    }

    @Override
    public boolean hasCaseSensitiveFiltration() {
        return true;
    }

    @Override
    public boolean supportsAliasInConditions() {
        return false;
    }

    @Override
    public String getOffsetLimitQueryPart(int offset, int limit) {
        return String.format("OFFSET %d ROWS FETCH NEXT %d ROWS ONLY", offset, limit);
    }

    @Override
    public String getClobComparingPart(@NotNull String columnName) {
        return "DBMS_LOB.COMPARE(%s,?) = 0".formatted(columnName);
    }

    @Nullable
    @Override
    public String getAutoIncrementKeyword() {
        return AUTO_INCREMENT_KEYWORD;
    }

    @Override
    public boolean supportsCreateIfExists() {
        return false;
    }

    @Override
    public String getTextDataType() {
        return getClobDataType();
    }

    @NotNull
    @Override
    public String getTimestampDataType() {
        return OracleConstants.TYPE_NAME_TIMESTAMP;
    }

    @NotNull
    @Override
    public String getBigIntegerType() {
        return OracleConstants.TYPE_NUMBER;
    }

    @NotNull
    @Override
    public String getClobDataType() {
        return OracleConstants.TYPE_CLOB;
    }

    @Override
    public String getNClobDataType() {
        return OracleConstants.TYPE_NCLOB;
    }

    @NotNull
    @Override
    public String getBlobDataType() {
        return OracleConstants.TYPE_NAME_BLOB;
    }

    @NotNull
    @Override
    public String getUuidDataType() {
        return OracleConstants.TYPE_UUID;
    }

    @NotNull
    @Override
    public String getBooleanDataType() {
        return OracleConstants.TYPE_BOOLEAN;
    }

    @NotNull
    @Override
    public String getAlterColumnOperation() {
        return OracleConstants.OPERATION_MODIFY;
    }

    @Override
    public boolean supportsNoActionIndex() {
        return false;
    }

    @Override
    public boolean supportsAlterColumnSet() {
        return false;
    }

    @Override
    public boolean supportsAlterHasColumn() {
        return false;
    }

    @Override
    public boolean needsDefaultDataTypes() {
        return false;
    }

    @NotNull
    @Override
    public String getSchemaExistQuery(@NotNull String schemaName) {
        return "SELECT 1 FROM all_users WHERE USERNAME='" + schemaName + "'";
    }

    @NotNull
    @Override
    public String getCreateSchemaQuery(@NotNull String schemaName) {
        return "CREATE USER " + schemaName + " IDENTIFIED BY \"" + SecurityUtils.generatePassword(10) + "\"";
    }

    @NotNull
    @Override
    public String toSortableTextColumn(@NotNull String columnName) {
        return "DBMS_LOB.SUBSTR(" + columnName + ", 1000, 1)";
    }

    @NotNull
    @Override
    public SQLDialectFeatures getDialectFeatures() {
        return DialectFeatures.INSTANCE;
    }

    private static final class DialectFeatures extends SQLDialectFeatures {
        private static final DialectFeatures INSTANCE = new DialectFeatures();

        /** Oracle resolves a column before a same-named PL/SQL variable or parameter in static SQL.

         @see <a href="https://docs.oracle.com/en/database/oracle/oracle-database/19/lnpls/column-name-precedence.html">Column name precedence</a>
         */
        @NotNull
        @Override
        public ProceduralVariableConflictPolicy getProceduralVariableConflictPolicy() {
            return ProceduralVariableConflictPolicy.PREFER_COLUMN;
        }

        @NotNull
        @Override
        public Set<String> getSignatureModifierKeywords() {
            return Set.of("IN", "OUT", "NOCOPY");
        }

        /** A nested PL/SQL unit can redeclare an identifier from an enclosing unit.

         @see <a href="https://docs.oracle.com/en/database/oracle/oracle-database/19/lnpls/scope-and-visibility-identifiers.html">Identifier scope</a>
         */
        @NotNull
        @Override
        public LocalVariableShadowing getLocalVariableShadowing(@NotNull LocalVariableKind kind) {
            return LocalVariableShadowing.ALLOW_OUTER;
        }

        @NotNull
        @Override
        public EnumSet<ProjectionAliasVisibilityScope> getProjectionAliasVisibilityScope() {
            return EnumSet.of(
                ProjectionAliasVisibilityScope.ORDER_BY
            );
        }

        @NotNull
        @Override
        public GlobalVariableInfo[] getGlobalVariables() {
            return GLOBAL_VARIABLES;
        }

        /** A PL/SQL statement calls a procedure by its name ({@code proc(1);}, {@code pkg.proc;}). */
        @Override
        public boolean isRoutineCallByNameInBlocks() {
            return true;
        }
    }
}
