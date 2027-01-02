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
package com.seizia.chromite.ext.mssql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.data.gis.handlers.GISGeometryLimits;
import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.model.generic.SQLServerGenericTableColumn;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataTypeProvider;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.exec.DBCServerTransaction;
import com.seizia.chromite.model.exec.jdbc.JDBCServerSessionIdReader;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionProbe;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLDialectFeatures;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.model.struct.DBStructUtils;
import org.jkiss.utils.CommonUtils;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SQL Server dialect
 *
 * 설계: {@link #convertExternalDataType} maps types of other databases for data transfer into new tables.
 * Character data of other databases is Unicode (PostgreSQL, MySQL utf8mb4, Oracle AL32UTF8) while varchar, char and
 * text follow the code page of the column collation (SQL_Latin1_General_CP1_CI_AS by default), so Korean text turned
 * into '?'. Character types therefore become nvarchar/nchar, as the SQL Server Import and Export Wizard does.
 *
 * 변경 이력:
 * - 2026-11-07 Chromite: data transfer type mapping — Unicode character types, uuid, JSON and LOBs, timestamps
 *   (datetime2/datetimeoffset instead of datetime), signed tinyint.
 * - 2026-11-08 Chromite: {@link #supportsMergeStatement} (MERGE since SQL Server 2008) for Generate SQL from result rows
 *   (docs/chromite/swing-result-generate-sql.md).
 * - 2026-11-08 Chromite: {@link #probeTransaction}: what the session's transaction holds, asked from the server
 *   (docs/chromite/idle-transactions.md "SQL Server").
 * - 2026-11-28 Chromite: {@link #readServerSessionId}: the SPID for the query window tab
 *   (docs/chromite/swing-sql-editor-session-ui.md "탭의 세션 번호").
 * - 2026-12-20 Chromite: {@link #isCommentBeforeCreateStored}: the server stores the comments before CREATE with a view, so
 *   generated scripts put no object name line there (task 586, docs/chromite/swing-explorer-object-actions.md
 *   "DDL 글의 객체 이름 줄").
 * - 2026-12-27 Chromite: {@link #probeTransaction} tells of open cursors that the end of the transaction closes (task 769,
 *   docs/chromite/transactions.md "앱이 통째로 롤백해도 되는 트랜잭션").
 * - 2026-12-27 Chromite: {@link #getRowKeyOperand}: the keys of varchar columns are compared as varchar (task 848,
 *   docs/chromite/swing-grid-editing.md "한 행을 찾는 조건의 문자 값").
 * - 2026-12-27 Chromite: {@link #getRowKeyOperand} writes an ASCII literal without the N instead of a CAST (task 856,
 *   docs/chromite/swing-result-generate-sql.md "키 조건의 문자 값").
 * - 2026-12-28 Chromite: {@link #convertExternalDataType}: a binary type without a length becomes varbinary(max), not one byte
 *   (task 976, docs/chromite/oracle-long.md).
 * - 2026-12-28 Chromite: {@link #probeTransaction}, {@link #readServerSessionId}: Babelfish and Fabric by the answer of the
 *   server. No driver matched the check for Fabric (task 954, docs/chromite/sqlserver-server-kind.md).
 * - 2026-12-28 Chromite: {@link #readServerSessionId}: the first session asks what the server is before it reads the number
 *   (task 1038, docs/chromite/sqlserver-server-kind.md).
 * - 2026-12-28 Chromite: {@link #commitMayLeaveTransaction}, {@link #isOpenAfterCommit}: a typed COMMIT no longer commits the outer transaction of a nested one
 *   (docs/chromite/transactions.md "중첩 트랜잭션의 커밋").
 * - 2026-12-28 Chromite: {@link #convertExternalDataType}: a CHAR(5) of SQLite, which pads nothing, becomes nvarchar(5)
 *   (task 1060, docs/chromite/sqlite-text-length.md).
 * - 2026-12-28 Chromite: {@link #readCommitMode}: a typed SET IMPLICIT_TRANSACTIONS or ANSI_DEFAULTS sets the commit mode of
 *   the window (task 998, docs/chromite/transactions.md "입력한 IMPLICIT_TRANSACTIONS").
 * - 2026-12-28 Chromite: {@link #convertExternalDataType}: types only the source has no longer change their values without a
 *   message: arrays and rows were varchar(100), which made '?' of Korean text, bit strings float, timetz a date, Oracle XMLTYPE
 *   garbled varbinary, and MySQL ENUM and SET nchar, which added spaces (task 903, docs/chromite/swing-data-transfer.md
 *   "원본에만 있는 형식").
 * - 2026-12-28 Chromite: MySQL YEAR is smallint (datetime refused its values), bit(n) varchar(n) (the server refuses bit(8)) and
 *   BIGINT UNSIGNED decimal(20,0) (task 903, docs/chromite/swing-data-transfer.md "대상이 거절하던 형식").
 * - 2026-12-29 Chromite: {@link #getUnlimitedDecimalType}: a number without precision (Oracle NUMBER, PostgreSQL numeric) gets a
 *   decimal(38,18) column. float kept about 16 digits without a message (task 914, docs/chromite/swing-data-transfer.md "정밀도 없는 수").
 * - 2027-01-02 Chromite: {@link #getCopiedType}: the copies of a rowversion column go to a binary(8) column (task 1355,
 *   docs/chromite/swing-data-transfer.md "rowversion의 복사").
 * - 2027-01-02 Chromite: {@link #convertExternalDataType}: the geometries of other databases become geometry. They were varbinary(max),
 *   which refused the values, or varchar(100) (task 1355, docs/chromite/swing-data-transfer.md "다른 DB의 기하를 옮길 새 열").
 * - 2027-01-02 Chromite: {@link #getDecimalLimits}: how many digits a new column can have (task 1407,
 *   docs/chromite/swing-data-transfer.md "대상보다 긴 십진수")
 * - 2027-01-02 Chromite: {@link #convertExternalDataType}: BFILE of Oracle is varbinary(max) like BLOB. It was varbinary(530) (task 1477,
 *   docs/chromite/swing-data-transfer.md "Oracle의 큰 값과 길이")
 */
public class SQLServerDialectMssql extends SQLServerDialectBase implements JDBCTransactionProbe, JDBCServerSessionIdReader {

    // Longest nvarchar(n)/nchar(n); longer or unbounded character data needs nvarchar(max)
    private static final int MAX_NCHAR_LENGTH = 4000;
    private static final String MAX_LENGTH_MODIFIER = "(MAX)";
    // Longest varchar(n)
    private static final int MAX_CHAR_LENGTH = 8000;

    // The collations SQL Server had before those of Windows (SQL_Latin1_General_CP1_CI_AS, the default in the US), each with
    // its code page in the name; CP1 is 1252
    private static final String SQL_COLLATION_PREFIX = "SQL_";
    private static final Pattern SQL_COLLATION_CODE_PAGE = Pattern.compile("_CP(\\d+)_");

    // One batch, so that the transaction count is read before anything else: in manual commit (IMPLICIT_TRANSACTIONS ON)
    // a SELECT from a DMV starts a transaction. The DMVs need VIEW SERVER STATE (2022: VIEW SERVER PERFORMANCE STATE);
    // without it the batch does not touch them, because an error would roll back a transaction under XACT_ABORT ON.
    // Not counted: schema stability locks on metadata (a query compiled in the transaction keeps Sch-S on the database
    // principal that owns the schema until it ends); they only block changing that principal or schema itself.
    // T-SQL cursors survive a commit and a rollback unless CURSOR_CLOSE_ON_COMMIT (@@OPTIONS & 4) is on.
    private static final String TRANSACTION_PROBE =
        "IF @@TRANCOUNT = 0 OR XACT_STATE() = -1" //$NON-NLS-1$
            + " OR (ISNULL(HAS_PERMS_BY_NAME(NULL, NULL, 'VIEW SERVER STATE'), 0) = 0" //$NON-NLS-1$
            + " AND ISNULL(HAS_PERMS_BY_NAME(NULL, NULL, 'VIEW SERVER PERFORMANCE STATE'), 0) = 0)\n" //$NON-NLS-1$
            + " SELECT @@TRANCOUNT, XACT_STATE(), @@OPTIONS & 2, CAST(NULL AS BIGINT), CAST(NULL AS INT), CAST(NULL AS BIT), CAST(NULL AS INT)\n" //$NON-NLS-1$
            + "ELSE SELECT @@TRANCOUNT, XACT_STATE(), @@OPTIONS & 2," //$NON-NLS-1$
            + " (SELECT SUM(d.database_transaction_log_record_count) FROM sys.dm_tran_database_transactions d" //$NON-NLS-1$
            + " JOIN sys.dm_tran_current_transaction c ON d.transaction_id = c.transaction_id)," //$NON-NLS-1$
            + " (SELECT COUNT(*) FROM sys.dm_tran_locks WHERE request_session_id = @@SPID" //$NON-NLS-1$
            + " AND request_owner_type = 'TRANSACTION' AND resource_type <> 'DATABASE'" //$NON-NLS-1$
            + " AND NOT (resource_type = 'METADATA' AND request_mode = 'Sch-S'))," //$NON-NLS-1$
            + " (SELECT transaction_is_snapshot FROM sys.dm_tran_current_transaction)," //$NON-NLS-1$
            + " CASE WHEN @@OPTIONS & 4 = 4 THEN (SELECT COUNT(*) FROM sys.dm_exec_cursors(@@SPID)" //$NON-NLS-1$
            + " WHERE is_open = 1 AND properties LIKE 'TSQL%') ELSE 0 END"; //$NON-NLS-1$

    // The options that set the commit mode; ANSI_DEFAULTS includes IMPLICIT_TRANSACTIONS
    private static final Pattern COMMIT_MODE_OPTION =
        Pattern.compile("\\b(IMPLICIT_TRANSACTIONS|ANSI_DEFAULTS)\\b", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    private static final String MICROSOFT_DRIVER_PACKAGE = "com.microsoft.sqlserver.jdbc."; //$NON-NLS-1$

    public SQLServerDialectMssql() {
        super("SQLServer", "sqlserver");
    }

    /**
     * The drivers send every string as nvarchar. A char or varchar column with an SQL collation is then compared by the
     * Unicode rules of the collation, not by those of its index: two keys the index holds apart ({@code ss} and {@code ß})
     * are equal, and the index is read from end to end. The value is made varchar on the server instead. The collations of
     * Windows have the same rules for both types, so those columns are compared as they were.
     * <p>
     * A character that the code page of the column does not have would become {@code ?}, or the letter most like it, and
     * match another row. Such a value is compared byte for byte, which no other row can match.
     * <p>
     * The generic model does not know the collation of a column. A value of ASCII characters is the same in every code page,
     * any other is compared byte for byte, which reads the whole index. It serves SQL Server 2000 too, which has only the
     * older of the two binary collations; they find the same values equal.
     * <p>
     * A literal of ASCII characters is written without the N, which makes it varchar. Any other keeps the N: without it the
     * server reads the literal in the code page of the current database, not of the column, and a character that is not
     * there becomes {@code ?}.
     */
    @NotNull
    @Override
    public String getRowKeyOperand(@NotNull DBSAttributeBase attribute, @NotNull String expression, @NotNull Object value) {
        DBSAttributeBase column = attribute instanceof DBDAttributeBinding binding ? binding.getEntityAttribute() : attribute;
        String typeName;
        String collation;
        if (column instanceof SQLServerTableColumn tableColumn) {
            // An alias type answers as the system type it is based on
            SQLServerDataType type = tableColumn.getDataType() instanceof SQLServerDataType dataType ? dataType.getSystemDataType() : null;
            typeName = type == null ? null : type.getName();
            collation = CommonUtils.notEmpty(tableColumn.getCollationName());
            if (!collation.startsWith(SQL_COLLATION_PREFIX)) {
                return expression;
            }
        } else if (column instanceof SQLServerGenericTableColumn tableColumn) {
            // An alias type is known by its JDBC type only
            typeName = tableColumn.getUserTypeSqlName() == null ? column.getTypeName()
                : column.getTypeID() == Types.CHAR || column.getTypeID() == Types.VARCHAR ? SQLServerConstants.TYPE_VARCHAR : null;
            collation = null;
        } else {
            return expression;
        }
        boolean literal = isQuotedString(expression);
        String text = literal ? expression : value instanceof String string ? string : null;
        if (text == null
            || !SQLServerConstants.TYPE_CHAR.equals(typeName) && !SQLServerConstants.TYPE_VARCHAR.equals(typeName)) {
            return expression;
        }
        boolean ascii = StandardCharsets.US_ASCII.newEncoder().canEncode(text);
        if (ascii && literal) {
            return expression.substring(expression.indexOf('\''));
        }
        if (!ascii && (collation == null || !isInCodePage(collation, text))) {
            return expression + " COLLATE Latin1_General_BIN" + (collation == null ? "" : "2");
        }
        return "CAST(" + expression + (ascii ? "" : " COLLATE " + collation) + " AS varchar("
            + (text.length() > MAX_CHAR_LENGTH ? "max" : MAX_CHAR_LENGTH) + "))";
    }

    private static boolean isInCodePage(@NotNull String sqlCollation, @NotNull String text) {
        Matcher matcher = SQL_COLLATION_CODE_PAGE.matcher(sqlCollation);
        if (!matcher.find()) {
            return false;
        }
        String charset = "Cp" + ("1".equals(matcher.group(1)) ? "1252" : matcher.group(1));
        return Charset.isSupported(charset) && Charset.forName(charset).newEncoder().canEncode(text);
    }

    /**
     * {@code SELECT @@SPID}: a SELECT that reads no table does not start a transaction under IMPLICIT_TRANSACTIONS (manual
     * commit). The same servers as {@link #probeTransaction}. The first session of a connection asks here what the server
     * is: nothing was sent on it before.
     */
    @Nullable
    @Override
    public String readServerSessionId(@NotNull DBPDataSource dataSource, @NotNull Connection connection) throws SQLException {
        if (!(dataSource instanceof SQLServerDataSource sqlServer)) {
            return null;
        }
        sqlServer.readServerProperties(connection);
        if (sqlServer.isBabelfish() || sqlServer.isServerlessOrFabric()) {
            return null;
        }
        try (Statement statement = connection.createStatement()) {
            statement.setQueryTimeout(READ_TIMEOUT_SECONDS);
            try (ResultSet rs = statement.executeQuery("SELECT @@SPID")) { //$NON-NLS-1$
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    /**
     * The transaction count, the implicit transactions option and, with the permission, the transaction's log records,
     * its locks (every session holds a shared DATABASE lock, which is not the transaction's), whether it is a SNAPSHOT
     * transaction and the open cursors its end closes. Under IMPLICIT_TRANSACTIONS (manual commit) a plain READ COMMITTED
     * SELECT leaves a transaction that holds nothing; an explicit BEGIN TRAN makes the count 2 there, and any count in
     * auto-commit mode is explicit.
     */
    @Nullable
    @Override
    public DBCServerTransaction probeTransaction(@NotNull DBPDataSource dataSource, @NotNull Connection connection) throws SQLException {
        if (!(dataSource instanceof SQLServerDataSource sqlServer) || sqlServer.isBabelfish() || sqlServer.isServerlessOrFabric()) {
            // Sybase, Babelfish (a PostgreSQL server) and Fabric do not have these functions and views
            return null;
        }
        try (Statement statement = connection.createStatement()) {
            statement.setQueryTimeout(TIMEOUT_SECONDS);
            try (ResultSet rs = statement.executeQuery(TRANSACTION_PROBE)) {
                if (!rs.next()) {
                    return DBCServerTransaction.FAILED;
                }
                int count = rs.getInt(1);
                if (count == 0) {
                    return DBCServerTransaction.NONE;
                }
                Set<DBCServerTransaction.Hold> holds = EnumSet.noneOf(DBCServerTransaction.Hold.class);
                if (rs.getInt(2) == -1) {
                    holds.add(DBCServerTransaction.Hold.ABORTED);
                }
                if (rs.getInt(3) == 0 || count > 1) {
                    holds.add(DBCServerTransaction.Hold.EXPLICIT);
                }
                long logRecords = rs.getLong(4);
                int locks = rs.getInt(5);
                if (rs.wasNull()) {
                    // No permission on the DMVs (or an uncommittable transaction)
                    return holds.isEmpty() ? DBCServerTransaction.UNVERIFIED : DBCServerTransaction.holding(holds);
                }
                if (logRecords > 0) {
                    holds.add(DBCServerTransaction.Hold.CHANGES);
                }
                if (locks > 0) {
                    holds.add(DBCServerTransaction.Hold.LOCKS);
                }
                if (rs.getBoolean(6)) {
                    holds.add(DBCServerTransaction.Hold.SNAPSHOT);
                }
                if (rs.getInt(7) > 0) {
                    holds.add(DBCServerTransaction.Hold.CURSOR);
                }
                // With a cursor alone it changed nothing, as without one
                return DBCServerTransaction.holding(holds, holds.equals(Set.of(DBCServerTransaction.Hold.CURSOR)));
            }
        }
    }

    /**
     * A COMMIT lowers the transaction count by one: after a BEGIN TRAN inside a transaction the outer one stays. Not for the
     * servers that {@link #probeTransaction} does not ask either: no later answer would correct a wrong one.
     */
    @Override
    public boolean commitMayLeaveTransaction(@NotNull DBPDataSource dataSource) {
        return dataSource instanceof SQLServerDataSource sqlServer && !sqlServer.isBabelfish() && !sqlServer.isServerlessOrFabric();
    }

    /**
     * A SELECT without FROM starts no transaction under IMPLICIT_TRANSACTIONS.
     */
    @Override
    public boolean isOpenAfterCommit(@NotNull DBPDataSource dataSource, @NotNull Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.setQueryTimeout(TIMEOUT_SECONDS);
            try (ResultSet rs = statement.executeQuery("SELECT @@TRANCOUNT")) { //$NON-NLS-1$
                return !rs.next() || rs.getInt(1) > 0;
            }
        }
    }

    @Override
    public boolean maySetCommitMode(@NotNull String query) {
        return COMMIT_MODE_OPTION.matcher(query).find();
    }

    /**
     * A SELECT that reads no table starts no transaction. The driver's switch to auto-commit sends a COMMIT, so it may follow
     * only without a transaction. Its switch to manual commit sends {@code set implicit_transactions on} alone in the
     * Microsoft driver (read in 13.4.0, and measured: an open transaction and its {@code @@TRANCOUNT} stay; older versions
     * that a user may configure, down to sqljdbc4, are not checked). JDBC lets a driver commit there too, so any other driver
     * (jTDS, not checked) may follow only without a transaction as well.
     */
    @Nullable
    @Override
    public CommitMode readCommitMode(@NotNull DBPDataSource dataSource, @NotNull Connection connection) throws SQLException {
        if (!(dataSource instanceof SQLServerDataSource sqlServer) || sqlServer.isBabelfish() || sqlServer.isServerlessOrFabric()) {
            return null;
        }
        try (Statement statement = connection.createStatement()) {
            statement.setQueryTimeout(TIMEOUT_SECONDS);
            try (ResultSet rs = statement.executeQuery("SELECT @@OPTIONS & 2, @@TRANCOUNT")) { //$NON-NLS-1$
                if (!rs.next()) {
                    return null;
                }
                boolean autoCommit = rs.getInt(1) == 0;
                boolean transactionOpen = rs.getInt(2) != 0;
                return new CommitMode(autoCommit, !transactionOpen
                    || !autoCommit && connection.getClass().getName().startsWith(MICROSOFT_DRIVER_PACKAGE));
            }
        }
    }

    @Override
    public void enterManualCommit(@NotNull Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("SET IMPLICIT_TRANSACTIONS ON"); //$NON-NLS-1$
        }
    }

    @NotNull
    @Override
    public SQLDialectFeatures getDialectFeatures() {
        return DialectFeatures.INSTANCE;
    }

    @Override
    public boolean supportsMergeStatement() {
        return true;
    }

    /**
     * The server keeps a view's or module's batch from its first line ({@code sys.sql_modules.definition}), comments before
     * {@code CREATE} included.
     */
    @Override
    public boolean isCommentBeforeCreateStored() {
        return true;
    }

    private static boolean isUnsigned(@NotNull DBSTypedObject type) {
        return CommonUtils.notEmpty(type.getFullTypeName()).toLowerCase(Locale.ENGLISH).contains("unsigned");
    }

    @Nullable
    @Override
    public String getUnlimitedDecimalType() {
        // 38 digits is the most the type has: 20 before the decimal point and 18 after it
        return SQLServerConstants.TYPE_DECIMAL + "(38,18)";
    }

    @NotNull
    @Override
    public DecimalLimits getDecimalLimits() {
        return new DecimalLimits(38, 38, 18);
    }

    @Nullable
    @Override
    public String getCopiedType(@NotNull DBSTypedObject type) {
        // rowversion, which the server and its driver call timestamp
        return SQLServerConstants.TYPE_TIMESTAMP.equalsIgnoreCase(type.getTypeName()) ? SQLServerConstants.TYPE_BINARY + "(8)" : null;
    }

    @Nullable
    @Override
    public String convertExternalDataType(
        @NotNull SQLDialect sourceDialect,
        @NotNull DBSTypedObject sourceTypedObject,
        @Nullable DBPDataTypeProvider targetTypeProvider
    ) {
        if (sourceDialect instanceof SQLServerDialectBase) {
            // Types of SQL Server (and Sybase) keep their own names and code pages
            return super.convertExternalDataType(sourceDialect, sourceTypedObject, targetTypeProvider);
        }
        String typeName = SQLUtils.stripColumnTypeModifiers(CommonUtils.notEmpty(sourceTypedObject.getTypeName())).toLowerCase(Locale.ENGLISH);
        int typeID = sourceTypedObject.getTypeID();
        if (GISGeometryLimits.isGeometryColumn(sourceTypedObject)
            && (targetTypeProvider == null || targetTypeProvider.getLocalDataType(SQLServerConstants.TYPE_GEOMETRY) != null)
        ) {
            // Also for a geography of PostGIS: the one here takes the direction of a ring for its inside. Sybase has no such type
            return SQLServerConstants.TYPE_GEOMETRY;
        }
        switch (typeName) {
            case "uuid":
            case SQLServerConstants.TYPE_UNIQUEIDENTIFIER:
                return SQLServerConstants.TYPE_UNIQUEIDENTIFIER;
            case "json":
            case "jsonb":
            case "clob":
            case "nclob":
                // JSON text and character LOBs are CONTENT, which the generic search maps to varbinary
                return SQLServerConstants.TYPE_NVARCHAR + MAX_LENGTH_MODIFIER;
            case "blob":
            case "bfile":
                // By the name: the driver of Oracle has a type number of its own for BFILE, and varbinary without a length holds one byte
                return SQLServerConstants.TYPE_VARBINARY + MAX_LENGTH_MODIFIER;
            case "xmltype":
            case "sys.xmltype":
                return SQLServerConstants.TYPE_XML;
            case "year":
                // MySQL reads it as a number
                return SQLServerConstants.TYPE_SMALLINT;
        }
        if (typeID == Types.BIT && CommonUtils.toInt(sourceTypedObject.getPrecision()) > 1) {
            // MySQL bit(n), which has its digits as the precision. The type of the same name here is a single one
            return SQLServerConstants.TYPE_VARCHAR + "(" + sourceTypedObject.getPrecision() + ")";
        }
        if (typeID == Types.BIGINT && isUnsigned(sourceTypedObject)) {
            // Its 20 digits, in a type that an identity column and a foreign key can have too
            return SQLServerConstants.TYPE_DECIMAL + "(20,0)";
        }
        String moneyModifiers = DBStructUtils.getMoneyModifiers(sourceTypedObject);
        if (moneyModifiers != null) {
            // PostgreSQL money holds a hundred times as much as the type of the same name here
            return SQLServerConstants.TYPE_DECIMAL + moneyModifiers;
        }
        Integer textLength = DBStructUtils.getForeignTextLength(sourceTypedObject, targetTypeProvider);
        if (textLength != null) {
            // Digits only, but an array can hold any character
            boolean bits = typeName.equals("bit") || typeName.equals("varbit");
            return bits
                ? SQLServerConstants.TYPE_VARCHAR + (textLength > 0 && textLength <= MAX_CHAR_LENGTH ? "(" + textLength + ")" : MAX_LENGTH_MODIFIER)
                : SQLServerConstants.TYPE_NVARCHAR + (textLength > 0 && textLength <= MAX_NCHAR_LENGTH ? "(" + textLength + ")" : MAX_LENGTH_MODIFIER);
        }
        if (typeID == Types.CLOB || typeID == Types.NCLOB) {
            return SQLServerConstants.TYPE_NVARCHAR + MAX_LENGTH_MODIFIER;
        }
        if (typeID == Types.BLOB) {
            return SQLServerConstants.TYPE_VARBINARY + MAX_LENGTH_MODIFIER;
        }
        if (DBStructUtils.isTimestamp(sourceTypedObject)) {
            // datetime has 1/300 s precision and starts in 1753; datetime2 holds every timestamp value
            return DBStructUtils.isTimestampWithTimeZone(sourceTypedObject) ?
                SQLServerConstants.TYPE_DATETIMEOFFSET : SQLServerConstants.TYPE_DATETIME2;
        }
        if (typeID == Types.TINYINT && !isUnsigned(sourceTypedObject)) {
            // SQL Server tinyint is unsigned (0..255), a signed TINYINT of other databases goes down to -128
            return SQLServerConstants.TYPE_SMALLINT;
        }
        if (sourceTypedObject.getDataKind() == DBPDataKind.BINARY && sourceTypedObject.getMaxLength() <= 0) {
            // Without a length varbinary holds one byte (Oracle LONG RAW)
            return SQLServerConstants.TYPE_VARBINARY + MAX_LENGTH_MODIFIER;
        }
        if (sourceTypedObject.getDataKind() == DBPDataKind.STRING) {
            boolean fixedLength = !DBStructUtils.isEnumOrSet(sourceTypedObject) && (
                typeID == Types.CHAR || typeID == Types.NCHAR || typeID != Types.VARCHAR
                && (typeName.equals(SQLServerConstants.TYPE_CHAR) || typeName.equals(SQLServerConstants.TYPE_NCHAR)
                || typeName.equals("bpchar") || typeName.equals("character")));
            long maxLength = sourceTypedObject.getMaxLength();
            if (maxLength > 0 && maxLength <= MAX_NCHAR_LENGTH) {
                return (fixedLength ? SQLServerConstants.TYPE_NCHAR : SQLServerConstants.TYPE_NVARCHAR) + "(" + maxLength + ")";
            }
            return SQLServerConstants.TYPE_NVARCHAR + MAX_LENGTH_MODIFIER;
        }
        return super.convertExternalDataType(sourceDialect, sourceTypedObject, targetTypeProvider);
    }

    private static class DialectFeatures extends SQLServerDialectBase.DialectFeatures {
        private static final DialectFeatures INSTANCE = new DialectFeatures();

        @NotNull
        @Override
        public Set<String> getSignatureModifierKeywords() {
            return Set.of("OUT", "OUTPUT", "READONLY");
        }

        @NotNull
        @Override
        public ProceduralSyntaxFamily getProceduralSyntaxFamily() {
            return ProceduralSyntaxFamily.TSQL;
        }

        /** T-SQL variables declared inside a procedure remain visible across nested BEGIN/END blocks.
         *
         * @see <a href="https://learn.microsoft.com/en-us/sql/t-sql/language-elements/declare-local-variable-transact-sql">DECLARE</a>
         */
        @NotNull
        @Override
        public LocalVariableVisibility getLocalVariableVisibility(@NotNull LocalVariableKind kind) {
            return LocalVariableVisibility.PROGRAM;
        }
    }

}
