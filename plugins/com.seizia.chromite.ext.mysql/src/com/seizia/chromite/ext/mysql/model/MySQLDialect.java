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
package com.seizia.chromite.ext.mysql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mysql.MySQLConstants;
import com.seizia.chromite.ext.mysql.MySQLUtils;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataTypeProvider;
import com.seizia.chromite.model.DBPIdentifierCase;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDBinaryFormatter;
import com.seizia.chromite.model.exec.DBCAttributeMetaData;
import com.seizia.chromite.model.exec.DBCServerTransaction;
import com.seizia.chromite.model.exec.jdbc.JDBCDatabaseMetaData;
import com.seizia.chromite.model.exec.jdbc.JDBCServerSessionIdReader;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionProbe;
import com.seizia.chromite.model.impl.data.formatters.BinaryFormatterHexNative;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.impl.jdbc.JDBCSQLDialect;
import com.seizia.chromite.model.impl.sql.BasicSQLDialect;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialectFeatures;
import com.seizia.chromite.model.sql.*;
import com.seizia.chromite.model.sql.parser.SQLParserActionKind;
import com.seizia.chromite.model.sql.parser.tokens.predicates.SQLTokenEntry;
import com.seizia.chromite.model.sql.parser.tokens.predicates.TokenPredicateFactory;
import com.seizia.chromite.model.sql.parser.tokens.predicates.TokenPredicateNode;
import com.seizia.chromite.model.sql.parser.tokens.predicates.TokenPredicateSet;
import com.seizia.chromite.model.sql.parser.tokens.predicates.TokenPredicatesCondition;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.model.struct.DBStructUtils;
import com.seizia.chromite.model.struct.rdb.DBSProcedure;
import com.seizia.chromite.model.struct.rdb.DBSProcedureParameter;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MySQL dialect
 *
 * 설계: {@link #convertExternalDataType} maps types of other databases for data transfer into new tables where the
 * generic name search picks a MySQL type that is narrower or needs a length: TIMESTAMP only covers 1970..2038, TEXT
 * holds 64 KB, VARBINARY/BINARY need a length, and JSON or character LOBs of other databases are CONTENT, which the
 * generic search maps to LONGBLOB.
 *
 * 변경 이력:
 * - 2026-11-07 Chromite: data transfer type mapping — timestamps, uuid, JSON, unbounded text and binary data, LOBs,
 *   TINYINT of other databases.
 * - 2026-11-08 Chromite: {@link #probeTransaction}: whether the session has a transaction, asked from the server
 *   (docs/chromite/idle-transactions.md "MySQL, MariaDB").
 * - 2026-11-09 Chromite: {@link #probeTransaction} tells that the transaction only reads when INNODB_TRX shows no changed
 *   row and no InnoDB lock, read again 0.11 s later so that the view's copy is current (docs/chromite/idle-transactions.md
 *   "조회만 한 트랜잭션 끝내기").
 * - 2026-11-25 Chromite: {@link #makeDialectSkipTokenPredicatesImpl}: 저장 프로그램(프로시저·함수·트리거·이벤트)의
 *   {@code BEGIN … END} 본문을 한 문장으로 둔다. DDL 보기 글처럼 {@code DELIMITER} 없이 쓴 루틴이 본문의 첫 {@code ;}에서 나뉘어
 *   1064 오류가 났다(docs/chromite/swing-query-commands.md "저장 루틴 DDL 글을 그대로 실행 (MySQL·MariaDB, SQL Server)").
 * - 2026-11-28 Chromite: {@link #readServerSessionId}: the connection ID for the query window tab
 *   (docs/chromite/swing-sql-editor-session-ui.md "탭의 세션 번호").
 * - 2026-12-03 Chromite: {@link #generateStoredProcedureCall}: 프로시저의 {@code { CALL … }} 뒤에 문장 구분자 {@code ;}를 둔다.
 *   SQL 생성 ▸ CALL에서 루틴 둘 이상의 글이 구분자 없이 이어져 F5가 한 문장으로 보내 1064 등으로 실패했다(앱 변경 #228,
 *   docs/chromite/swing-explorer-object-actions.md "SQL 생성 ▸ CALL의 MySQL·MariaDB 글").
 * - 2026-12-12 Chromite: {@link #getExecutableCommentPrefixes}: 서버가 실행하는 주석({@code /*!}, MariaDB {@code /*M!})을 알린다. 읽기 전용
 *   판단이 그 안의 쓰는 문장과 읽기·쓰기 전환을 주석으로 건너뛰어 보냈다(앱 변경 327, docs/chromite/swing-sql-exec-safety.md
 *   "MariaDB·MySQL 실행 주석과 SET STATEMENT").
 * - 2026-12-17 Chromite: {@link #getNativeBinaryFormatter}: 빈 이진 값은 {@code X''}. 일반 형식의 {@code 0x}는 MySQL 리터럴이 아니라
 *   SQL 생성·Copy As SQL의 문장이 1054(알 수 없는 열)로 실패했다(결함 431, docs/chromite/swing-result-generate-sql.md "결과 칸의 SQL 값").
 * - 2026-12-27 Chromite: 이름을 문자열처럼 이스케이프하던 {@code quoteIdentifier}를 지웠다. 역따옴표 안의 역슬래시는 보통 글자라서
 *   이름 {@code b\s}가 다른 이름 {@code b\\s}로 나갔다(작업 854, docs/chromite/model-fixes.md "MySQL·MariaDB의 역슬래시가 든 이름").
 * - 2026-12-27 Chromite: {@link #escapeString}: 물음표 앞의 역슬래시도 두 번 쓴다. 서버가 지워 값 {@code a\?b}가 {@code a?b}로 저장되고 그런 키를
 *   찾지 못했다(작업 864, docs/chromite/model-fixes.md "MySQL·MariaDB 문자열의 물음표 앞 역슬래시").
 * - 2026-12-27 Chromite: {@link #isBackslashPlainInBackticks}: 역따옴표 이름의 역슬래시는 보통 글자(작업 872, docs/chromite/model-fixes.md
 *   "SQL 포맷터와 역슬래시").
 * - 2026-12-28 Chromite: {@link #getRowKeyOperand}: FLOAT 키의 리터럴을 저장된 수의 자릿수로 씀(작업 931, docs/chromite/swing-grid-editing.md
 *   "FLOAT 키로 찾는 행").
 * - 2026-12-28 Chromite: {@link #isObjectNamePlain}: MySQL과 MariaDB의 이름은 역따옴표로 시작하고 끝나도 그것이 이름의 글자다. 다른 드라이버의
 *   TiDB와 OceanBase는 확인하지 못해 그대로다(작업 869, docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름").
 * - 2026-12-28 Chromite: 키 값의 글({@link #getRowKeyOperand})을 읽어 둔 열이 아니라 결과의 형식으로 정한다. FLOAT에서 DOUBLE로 바뀐 열의 키 0.1이
 *   0.10000000149011612가 되어, 저장 뒤 그 행을 다시 읽으면 다른 행의 값이 보였다(작업 966, docs/chromite/swing-grid-editing.md "FLOAT 키로 찾는 행").
 * - 2026-12-28 Chromite: {@link #convertExternalDataType}: SQLite 테이블의 글자 열을 길이대로 만들면 한 행의 한도(65535바이트)를 넘을 때는 키와
 *   인덱스의 열만 길이대로, 나머지는 LONGTEXT로 만든다. 서버가 테이블을 만들지 않는다(작업 1060, docs/chromite/sqlite-text-length.md).
 * - 2026-12-28 Chromite: {@link #getSchemaExistQuery}: 이름을 패턴이 아니라 그대로 견준다(작업 1117, docs/chromite/model-fixes.md
 *   "MySQL·MariaDB의 패턴으로 읽히는 테이블 이름").
 * - 2026-12-28 Chromite: {@link #convertExternalDataType}: 다른 DB에만 있는 형식의 값이 말없이 바뀌지 않게 한다. Oracle RAW는 BINARY가 되어
 *   뒤에 0이 붙고, XML은 LONGBLOB이 되어 끝이 잘리고, money는 FLOAT가 되어 반올림되고, 비트열과 timetz는 수와 날짜가 되고, TIME은 소수 초를
 *   잃었다(작업 903, docs/chromite/swing-data-transfer.md "원본에만 있는 형식").
 * - 2026-12-28 Chromite: 255바이트가 넘는 고정 길이 이진 형식은 VARBINARY로 만들고, 이진 열을 모두 합쳐 한 행에 들어가지 않으면 긴 것은
 *   LONGBLOB으로 만든다. 서버가 CREATE TABLE을 거절했다(작업 903, docs/chromite/swing-data-transfer.md "대상이 거절하던 형식").
 * - 2026-12-28 Chromite: {@link #makeDialectSkipTokenPredicatesImpl}: MariaDB의 루틴 밖 복합문({@code BEGIN NOT ATOMIC}, {@code IF},
 *   {@code WHILE} 등)도 한 문장이다. 본문의 {@code ;}마다 나뉘어 1064로 실패했고, 오류 뒤에도 계속하면 본문의 문장이 조건 없이 따로
 *   실행되었다(작업 978, docs/chromite/swing-query-commands.md "본문 안의 END IF와 MariaDB의 단독 복합문").
 * - 2026-12-29 Chromite: {@link #getTypeNameWithDigits}: 쿼리 결과의 식(NOW(6) 등)을 새 열로 만들 때 DATETIME, TIMESTAMP, TIME의 소수 초 자릿수를
 *   쓴다. 자릿수 없는 형식은 초까지만 담는다. MySQL과 TiDB 사이의 복사는 테이블 열의 자릿수도 잃었다({@link #convertExternalDataType})
 *   (작업 1160, docs/chromite/swing-data-transfer.md "MySQL 쿼리 결과의 소수 초").
 * - 2026-12-29 Chromite: {@link #isQuotedNameText}: 큰따옴표의 이름은 {@code ANSI_QUOTES}가 없는 세션에서 글이다(작업 1047,
 *   docs/chromite/swing-grid-editing.md "결과 열이 어느 테이블의 열인지").
 * - 2026-12-29 Chromite: {@link #getFamilyTypeName}: MySQL, MariaDB, TiDB, OceanBase 사이의 새 열은 원본의 형식을 그대로 쓴다. 이름만 옮겨 ENUM(3),
 *   MEDIUMTEXT(255) 같은 틀린 글이 되고, 부호 없는 BIGINT는 BIGINT, JSON은 VARCHAR(100)이 되었다. 쿼리 결과의 식도 같은 제품 안에서 틀렸다
 *   ({@link #getTypeNameWithDigits}): DECIMAL(10,2) UNSIGNED가 DECIMAL UNSIGNED가 되어 소수가 말없이 사라졌다 (작업 1179,
 *   docs/chromite/swing-data-transfer.md "MySQL 계열 서버 사이의 형식").
 * - 2026-12-29 Chromite: {@link #getImplicitCommit}: START TRANSACTION, LOCK TABLES, DDL은 열려 있던 것을 커밋한다.
 *   {@link #probeTransaction}은 INNODB_TRX에 없는 열린 트랜잭션에 변경이 없다고 답한다. 이미 커밋된 INSERT가 "변경 있음"으로
 *   보였다(작업 1165, docs/chromite/idle-transactions.md "커밋하는 다른 문장").
 * - 2026-12-29 Chromite: {@link #readReportedCommitMode}, {@link #readCommitMode}: 문장이나 프로시저가 바꾼 커밋 방식을 서버의 상태 비트로 안다.
 *   MySQL에서 {@code SET autocommit = 1} 뒤에도 창이 수동 커밋으로 보였다(작업 1188, docs/chromite/transactions.md "MySQL이 알리는 커밋 방식").
 * - 2026-12-29 Chromite: {@link #getJoinKinds}: MySQL과 MariaDB에는 RIGHT JOIN이 있고 FULL JOIN이 없다. MariaDB 드라이버는 FULL JOIN이 있다고
 *   답한다(docs/chromite/query-designer.md).
 * - 2026-12-29 Chromite: {@link #getUnlimitedDecimalType}: 정밀도 없는 수(Oracle NUMBER, PostgreSQL numeric)의 새 열은 DECIMAL(65,30)이다. DOUBLE은 약
 *   16자리만 말없이 남겼다(작업 914, docs/chromite/swing-data-transfer.md "정밀도 없는 수").
 * - 2027-01-02 Chromite: {@link #getDecimalLimits}: how many digits a new column can have (task 1407,
 *   docs/chromite/swing-data-transfer.md "대상보다 긴 십진수")
 * - 2027-01-02 Chromite: {@link #isTableChangeUnderViewAllowed}: MySQL과 MariaDB는 뷰가 읽는 테이블도 바꾸거나 지운다(작업 1452,
 *   docs/chromite/schema-compare.md "뷰 바꾸기")
 */
public class MySQLDialect extends JDBCSQLDialect implements SQLDialectSchemaController, SQLDialectDDLExtension, JDBCTransactionProbe,
    JDBCServerSessionIdReader {

    private static final Log log = Log.getLog(MySQLDialect.class);

    // Target types of convertExternalDataType
    private static final String TYPE_NAME_UUID = "UUID";
    private static final String TYPE_NAME_UUID_TEXT = "CHAR(36)";
    private static final String TYPE_NAME_JSON = "JSON";
    private static final String TYPE_NAME_LONGTEXT = "LONGTEXT";
    private static final String TYPE_NAME_LONGBLOB = "LONGBLOB";
    private static final String TYPE_NAME_DATETIME_MICROS = "DATETIME(6)";
    private static final String TYPE_NAME_TIME_MICROS = "TIME(6)";
    private static final String TYPE_NAME_SMALLINT = "SMALLINT";
    private static final String TYPE_NAME_DECIMAL = "DECIMAL";
    private static final String TYPE_NAME_VARCHAR = "VARCHAR";
    private static final String TYPE_NAME_VARBINARY = "VARBINARY";
    // VARCHAR holds 65535 bytes, that is 16383 utf8mb4 characters; VARBINARY holds 65535 bytes
    private static final long MAX_VARCHAR_CHARACTERS = 16383;
    private static final long MAX_VARBINARY_LENGTH = 65535;
    private static final long MAX_BINARY_LENGTH = 255;
    // A longer column can't be in a key
    private static final long MAX_KEY_LENGTH = 3072;
    // The columns of a row together, LONGTEXT and LONGBLOB with their pointers only
    private static final long MAX_ROW_LENGTH = 65535;
    private static final int MAX_CHARACTER_BYTES = 4;
    // More than a column without a length of its own takes: a pointer, a number, a time, and the bit for NULL
    private static final int OTHER_COLUMN_BYTES = 13;
    private static final String SQLITE_DIALECT_ID = "sqlite"; //$NON-NLS-1$
    // The others don't have them
    private static final Set<String> MARIADB_TYPES = Set.of(MySQLConstants.TYPE_UUID, "inet4", "inet6");

    // The generic 0x… literal, but an empty value is X'': 0x without digits is no MySQL literal (an unknown column)
    private static final String EMPTY_BINARY_LITERAL = "X''";
    private static final DBDBinaryFormatter BINARY_FORMATTER = new BinaryFormatterHexNative() {
        @NotNull
        @Override
        public String toString(@NotNull byte[] bytes, int offset, int length) {
            return length == 0 ? EMPTY_BINARY_LITERAL : super.toString(bytes, offset, length);
        }

        @NotNull
        @Override
        public byte[] toBytes(@NotNull String string) {
            return EMPTY_BINARY_LITERAL.equalsIgnoreCase(string) ? new byte[0] : super.toBytes(string);
        }
    };
    // The client protocol's status flags, which come with every answer but an error
    private static final int SERVER_STATUS_IN_TRANS = 1;
    private static final int SERVER_STATUS_AUTOCOMMIT = 2;
    private static final String MARIADB_DRIVER_PACKAGE = "org.mariadb."; //$NON-NLS-1$
    // The server gives a FLOAT without a fixed number of decimals this one
    private static final int DECIMALS_NOT_FIXED = 31;
    private static final int MAX_FRACTION_DIGITS = 6;
    // Characters before the fraction, with its point: 2024-01-02 03:04:05. and -838:59:59.
    private static final int DATETIME_LENGTH_BEFORE_FRACTION = 20;
    private static final int TIME_LENGTH_BEFORE_FRACTION = 11;

    // InnoDB fills INNODB_TRX from a cache refreshed when it is read and older than 0.1 s; a read this much later is current
    private static final long INNODB_TRX_REFRESH_MILLIS = 110;
    private static final String INNODB_TRX_QUERY =
        "SELECT trx_rows_modified, trx_lock_structs FROM information_schema.INNODB_TRX WHERE trx_mysql_thread_id = CONNECTION_ID()"; //$NON-NLS-1$

    private static final String INNODB_ENGINE = "InnoDB"; //$NON-NLS-1$
    private static final String SEQUENCE_ENGINE = "SEQUENCE"; //$NON-NLS-1$
    private static final String PERFORMANCE_SCHEMA_ENGINE = "PERFORMANCE_SCHEMA"; //$NON-NLS-1$

    // Spaces and comments that no version of the server runs
    private static final String BLANK = "(?:\\s+|--\\s[^\\n]*(?:\\n|$)|#[^\\n]*(?:\\n|$)|/\\*(?!M?!).*?\\*/)*+"; //$NON-NLS-1$
    // Nothing after the first semicolon, wherever it stands: a text may hold more statements (allowMultiQueries), and the
    // ones after the commit are open. A routine with several statements in its body is not told apart from that
    private static final Pattern COMMITTING_STATEMENT = Pattern.compile(
        BLANK + "(?:(?<begins>START\\s+TRANSACTION(?:[\\s,]+(?:READ\\s+ONLY|READ\\s+WRITE|WITH\\s+CONSISTENT\\s+SNAPSHOT))*+" //$NON-NLS-1$
            + "|BEGIN(?:\\s+WORK)?|LOCK\\s+TABLES?\\s[^;]*+)" //$NON-NLS-1$
            + "|(?:(?:CREATE(?:\\s+OR\\s+REPLACE)?|ALTER|DROP)\\s+(?:TABLES?|(?:UNIQUE\\s+)?INDEX|VIEW|DATABASE|SCHEMA|FUNCTION|PROCEDURE|TRIGGER|EVENT)" //$NON-NLS-1$
            + "|RENAME\\s+TABLES?|TRUNCATE|ANALYZE\\s+(?:LOCAL\\s+)?TABLES?)\\s[^;]*+)" //$NON-NLS-1$
            + BLANK + "(?:;" + BLANK + ")?", //$NON-NLS-1$ //$NON-NLS-2$
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    // The login may read INNODB_TRX (PROCESS privilege); false after the first refusal
    private volatile boolean innodbTrxReadable = true;

    /**
     * {@code SELECT CONNECTION_ID()}: a SELECT that reads no table starts no transaction in manual commit (the server
     * status flags stay without SERVER_STATUS_IN_TRANS, INNODB_TRX lists nothing).
     */
    @Nullable
    @Override
    public String readServerSessionId(@NotNull DBPDataSource dataSource, @NotNull Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.setQueryTimeout(READ_TIMEOUT_SECONDS);
            try (ResultSet rs = statement.executeQuery("SELECT CONNECTION_ID()")) { //$NON-NLS-1$
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    /**
     * Whether the session is in a transaction, from the server status flags of the last OK packet as the driver keeps
     * them ({@code DO 0} first, so that they are fresh: an error packet carries none). The flags and MariaDB's
     * {@code @@in_transaction} need no privilege, unlike INNODB_TRX (PROCESS) and performance_schema. Any transaction
     * counts: a table read in one keeps its metadata lock to the end and blocks ALTER TABLE of another session (INNODB_TRX
     * lists such a plain read with no row lock), an empty START TRANSACTION was begun explicitly, and in auto-commit mode
     * every transaction was. What it holds comes from INNODB_TRX when the login may read it (changed rows, InnoDB lock
     * structures; the view is refreshed at most every 0.1 s, so it is a description, not the decision), else it is the
     * tables' metadata locks. Not seen: a read of a non-transactional (MyISAM) table in manual commit, whose metadata lock
     * the server does not report as a transaction.
     * The transaction only reads ({@link DBCServerTransaction#readsOnly()}) in manual commit when INNODB_TRX lists it with
     * no modified row and no InnoDB lock structure (a plain read: its read view and the tables' shared metadata locks).
     * Without PROCESS that is unknown and the answer does not say so: the statements alone cannot tell, a SELECT may call
     * a function that changes data. The view is a copy refreshed at most every 0.1 s (another session may have just
     * refreshed it): before saying "reads only", or when it does not list the transaction yet, it is read again 0.11 s
     * later, which makes InnoDB refresh it. A transaction that it still does not list has changed and locked no
     * InnoDB row ({@link DBCServerTransaction#noChanges()}): it was begun explicitly, or a MariaDB EXPLAIN keeps the metadata
     * lock of its table. Not said when another engine of the server has transactions too, whose changes are listed nowhere
     * ({@link #isInnodbOnly}).
     */
    @Nullable
    @Override
    public DBCServerTransaction probeTransaction(@NotNull DBPDataSource dataSource, @NotNull Connection connection) throws SQLException {
        Boolean inTransaction;
        Set<DBCServerTransaction.Hold> holds = EnumSet.noneOf(DBCServerTransaction.Hold.class);
        try (Statement statement = connection.createStatement()) {
            statement.setQueryTimeout(TIMEOUT_SECONDS);
            statement.execute("DO 0"); //$NON-NLS-1$
            inTransaction = readServerStatus(connection, SERVER_STATUS_IN_TRANS);
            if (inTransaction == null) {
                try (ResultSet rs = statement.executeQuery("SELECT @@in_transaction")) { //$NON-NLS-1$
                    inTransaction = rs.next() ? rs.getInt(1) != 0 : null;
                } catch (SQLException e) {
                    // MySQL has no such variable
                    return null;
                }
            }
            if (!Boolean.TRUE.equals(inTransaction)) {
                return inTransaction == null ? null : DBCServerTransaction.NONE;
            }
            if (connection.getAutoCommit()) {
                holds.add(DBCServerTransaction.Hold.EXPLICIT);
            }
            if (innodbTrxReadable) {
                // An error does not end a MySQL transaction; the login lacks PROCESS, so it is not asked again
                long[] trx;
                try {
                    trx = readInnodbTrx(statement);
                } catch (SQLException e) {
                    innodbTrxReadable = false;
                    trx = null;
                }
                if (innodbTrxReadable) {
                    boolean manualCommit = !connection.getAutoCommit();
                    if (manualCommit && (trx == null || trx[0] == 0 && trx[1] == 0)) {
                        // Perhaps a copy from before the last statement: read a current one
                        try {
                            Thread.sleep(INNODB_TRX_REFRESH_MILLIS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return new DBCServerTransaction(DBCServerTransaction.Kind.HOLDING, holds);
                        }
                        trx = readInnodbTrx(statement);
                    }
                    boolean readsOnly = false;
                    if (trx != null) {
                        if (trx[0] > 0) {
                            holds.add(DBCServerTransaction.Hold.CHANGES);
                        }
                        // With no row lock, the read view and the tables' metadata locks
                        holds.add(DBCServerTransaction.Hold.LOCKS);
                        readsOnly = manualCommit && trx[0] == 0 && trx[1] == 0;
                    } else if (manualCommit && isInnodbOnly(dataSource)) {
                        return new DBCServerTransaction(DBCServerTransaction.Kind.HOLDING, holds, false, false, true);
                    }
                    return new DBCServerTransaction(DBCServerTransaction.Kind.HOLDING, holds, readsOnly);
                }
            }
        }
        if (!connection.getAutoCommit()) {
            // In manual commit only a table read or an explicit begin starts one; the statements tell which
            holds.add(DBCServerTransaction.Hold.LOCKS);
        }
        return new DBCServerTransaction(DBCServerTransaction.Kind.HOLDING, holds);
    }

    /**
     * Whether InnoDB is the only engine that can hold a change until the commit, from the engines read at the connect. False
     * for servers that only speak the protocol (TiDB, Doris, StarRocks, OceanBase): they have no performance schema engine,
     * and nothing is known of their INNODB_TRX. MariaDB's SEQUENCE engine has transactions but no table that can be changed.
     */
    private static boolean isInnodbOnly(@NotNull DBPDataSource dataSource) {
        return runsMySQLCode(dataSource) && ((MySQLDataSource) dataSource).getEngines().stream()
            .filter(MySQLEngine::isSupportsTransactions)
            .allMatch(engine -> INNODB_ENGINE.equalsIgnoreCase(engine.getName()) || SEQUENCE_ENGINE.equalsIgnoreCase(engine.getName()));
    }

    private static boolean runsMySQLCode(@NotNull DBPDataSource dataSource) {
        return dataSource instanceof MySQLDataSource mySQL && mySQL.getEngines() != null
            && mySQL.getEngine(PERFORMANCE_SCHEMA_ENGINE) != null;
    }

    /**
     * The statements that commit what was open, measured on MySQL 8.4 and MariaDB. Left out because they keep the transaction,
     * always or in one of their forms: CREATE and DROP TEMPORARY TABLE, UNLOCK TABLES, SET autocommit (the session's commit
     * mode tells), a comment that only some versions run ({@code /*!99999 … *}{@code /}), a block with one of them inside, a text
     * that may hold several statements. An ALTER, DROP or TRUNCATE without the word TEMPORARY commits for a temporary table too.
     */
    @NotNull
    @Override
    public SQLImplicitCommit getImplicitCommit(@NotNull DBPDataSource dataSource, @NotNull String statement) {
        Matcher matcher = COMMITTING_STATEMENT.matcher(statement);
        if (!matcher.matches() || !runsMySQLCode(dataSource)) {
            return SQLImplicitCommit.NONE;
        }
        return matcher.group("begins") != null ? SQLImplicitCommit.BEGINS : SQLImplicitCommit.ENDS; //$NON-NLS-1$
    }

    /**
     * The session's INNODB_TRX row: rows modified and InnoDB lock structures, or null when the view does not list it.
     */
    @Nullable
    private static long[] readInnodbTrx(@NotNull Statement statement) throws SQLException {
        try (ResultSet rs = statement.executeQuery(INNODB_TRX_QUERY)) {
            return rs.next() ? new long[]{rs.getLong(1), rs.getLong(2)} : null;
        }
    }

    /**
     * From the server status flags. {@code getAutoCommit()} of MySQL Connector/J is only the mode it was given last, so a
     * {@code SET autocommit} of a statement or a procedure shows nowhere else; MariaDB's driver reads the same flag for it.
     */
    @Nullable
    @Override
    public Boolean readReportedCommitMode(@NotNull Connection connection) {
        return readServerStatus(connection, SERVER_STATUS_AUTOCOMMIT);
    }

    /**
     * Asked only after a statement that changed the mode. It reads no table, so it starts no transaction. {@code SET
     * autocommit} to the mode that the session has already commits nothing on MySQL and MariaDB; of other servers behind the
     * same drivers that is not known, so there the driver follows only without an open transaction.
     */
    @Nullable
    @Override
    public CommitMode readCommitMode(@NotNull DBPDataSource dataSource, @NotNull Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.setQueryTimeout(TIMEOUT_SECONDS);
            try (ResultSet rs = statement.executeQuery("SELECT @@SESSION.autocommit")) { //$NON-NLS-1$
                if (!rs.next()) {
                    return null;
                }
                return new CommitMode(rs.getInt(1) != 0,
                    runsMySQLCode(dataSource) || Boolean.FALSE.equals(readServerStatus(connection, SERVER_STATUS_IN_TRANS)));
            }
        }
    }

    @Override
    public void enterManualCommit(@NotNull Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("SET autocommit = 0"); //$NON-NLS-1$
        }
    }

    // MySQL Connector/J: getSession().getServerSession().getStatusFlags(); MariaDB Connector/J: getContext().getServerStatus()
    @Nullable
    private static Boolean readServerStatus(@NotNull Connection connection, int flag) {
        try {
            Object status;
            if (connection.getClass().getName().startsWith(MARIADB_DRIVER_PACKAGE)) {
                Object context = connection.getClass().getMethod("getContext").invoke(connection); //$NON-NLS-1$
                status = context.getClass().getMethod("getServerStatus").invoke(context); //$NON-NLS-1$
            } else {
                Object session = connection.getClass().getMethod("getSession").invoke(connection); //$NON-NLS-1$
                Object serverSession = session.getClass().getMethod("getServerSession").invoke(session); //$NON-NLS-1$
                status = serverSession.getClass().getMethod("getStatusFlags").invoke(serverSession); //$NON-NLS-1$
            }
            return (((Number) status).intValue() & flag) != 0;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** MySQL resolves an unqualified stored-program variable before a same-named table column.
     *
     * @see <a href="https://docs.oracle.com/cd/E17952_01/mysql-8.4-en/local-variable-scope.html">Local variable resolution</a>
     */
    private static class DialectFeatures extends SQLDialectFeatures {
        private static final DialectFeatures INSTANCE = new DialectFeatures();

        @Override
        @NotNull
        public TrailingSelectIntoSupport getTrailingSelectIntoSupport() {
            return TrailingSelectIntoSupport.ANY;
        }

        @Override
        @NotNull
        public ProceduralVariableConflictPolicy getProceduralVariableConflictPolicy() {
            return ProceduralVariableConflictPolicy.PREFER_VARIABLE;
        }

        @Override
        @NotNull
        public Set<String> getTypeModifierKeywords() {
            Set<String> keywords = new HashSet<>(super.getTypeModifierKeywords());
            keywords.addAll(Set.of("SIGNED", "UNSIGNED", "ZEROFILL"));
            return Set.copyOf(keywords);
        }

        @Override
        @NotNull
        public Set<String> getSignatureModifierKeywords() {
            return Set.of("IN", "OUT", "INOUT");
        }

        /** A local variable belongs to its BEGIN/END block and may be shadowed in a nested block.
         *
         * @see <a href="https://docs.oracle.com/cd/E17952_01/mysql-8.4-en/declare-local-variable.html">Local variable DECLARE</a>
         */
        @Override
        @NotNull
        public LocalVariableVisibility getLocalVariableVisibility(@NotNull LocalVariableKind kind) {
            return LocalVariableVisibility.LEXICAL;
        }

        @Override
        @NotNull
        public EnumSet<ProjectionAliasVisibilityScope> getProjectionAliasVisibilityScope() {
            return EnumSet.of(
                ProjectionAliasVisibilityScope.GROUP_BY,
                ProjectionAliasVisibilityScope.HAVING,
                ProjectionAliasVisibilityScope.ORDER_BY
            );
        }
    }

    @NotNull
    @Override
    public DBDBinaryFormatter getNativeBinaryFormatter() {
        return BINARY_FORMATTER;
    }

    @NotNull
    @Override
    public SQLScriptVariableScope getScriptVariableScope() {
        return SQLScriptVariableScope.SESSION;
    }

    @Override
    @NotNull
    public SQLDialectFeatures getDialectFeatures() {
        return DialectFeatures.INSTANCE;
    }

    public static final String[] MYSQL_NON_TRANSACTIONAL_KEYWORDS = ArrayUtils.concatArrays(
        BasicSQLDialect.NON_TRANSACTIONAL_KEYWORDS,
        new String[]{
            "USE", "SHOW",
            "CREATE", "ALTER", "DROP",
            SQLConstants.KEYWORD_EXPLAIN, "DESCRIBE", "DESC"}
    );

    private static final String[] ADVANCED_KEYWORDS = {
        "AUTO_INCREMENT",
        "DATABASES",
        "COLUMNS",
        "ALGORITHM",
        "REPAIR",
        "ENGINE",
        "MANUAL",
        "STRAIGHT_JOIN"
    };

    public static final String[][] MYSQL_QUOTE_STRINGS = {
        {"`", "`"},
        {"\"", "\""},
    };

    private static final String[] MYSQL_EXTRA_FUNCTIONS = {
        "ADDDATE",
        "ADDTIME",
        "ANY_VALUE",
        "CAST",
        "COALESCE",
        "COLLATION",
        "COMPRESS",
        "DATE_ADD",
        "DATE_SUB",
        "DATEDIFF",
        "EXTRACT",
        "FIRST_VALUE",
        "FORMAT",
        "FOUND_ROWS",
        "FROM_BASE64",
        "GET_FORMAT",
        "GROUP_CONCAT",
        "HOUR",
        "DAY",
        "IFNULL",
        "ISNULL",
        "LAG",
        "LAST_VALUE",
        "LEAD",
        "LEAST",
        "LENGTH",
        "MAKEDATE",
        "MAKETIME",
        "MINUTE",
        "MONTH",
        "NULLIF",
        "RANDOM_BYTES",
        "REPLACE",
        "REGEXP_LIKE",
        "REGEXP_INSTR",
        "REGEXP_REPLACE",
        "REGEXP_SUBSTR",
        "SESSION_USER",
        "SPACE",
        "SUBSTR",
        "SUBTIME",
        "TIMEDIFF",
        "TO_BASE64",
        "TO_SECONDS",
        "UUID",
        "UUID_TO_BIN",
        "WEEKOFYEAR",
        "YEAR"
    };

    private static final String[] MYSQL_GEOMETRY_FUNCTIONS = {
        "ST_ASWKT",
        "ST_GEOMCOLLFROMTEXT",
        "ST_GEOMETRYCOLLECTIONFROMTEXT",
        "ST_GEOMFROMTEXT",
        "ST_LINEFROMTEXT",
        "ST_MLINEFROMTEXT",
        "ST_MPOINTFROMTEXT",
        "ST_MPOLYFROMTEXT",
        "ST_POINTFROMTEXT",
        "ST_POLYFROMTEXT"
    };

    private static final String[] JSON_FUNCTIONS = {
        "JSON_ARRAY",
        "JSON_ARRAYAGG",
        "JSON_ARRAY_APPEND",
        "JSON_ARRAY_INSERT",
        "JSON_CONTAINS",
        "JSON_CONTAINS_PATH",
        "JSON_DEPTH",
        "JSON_EXTRACT",
        "JSON_INSERT",
        "JSON_KEYS",
        "JSON_LENGTH",
        "JSON_MERGE",
        "JSON_MERGE_PATCH",
        "JSON_MERGE_PRESERVE",
        "JSON_OBJECT",
        "JSON_OBJECTAGG",
        "JSON_QUOTE",
        "JSON_REMOVE",
        "JSON_REPLACE",
        "JSON_SEARCH",
        "JSON_SET",
        "JSON_TABLE",
        "JSON_TYPE",
        "JSON_UNQUOTE",
        "JSON_VALID",
        "JSON_VALUE"
    };

    private static final Pattern ONE_OR_MORE_DIGITS_PATTERN = Pattern.compile("[0-9]+");

    private static final String[] EXEC_KEYWORDS =  { "CALL" };
    private int lowerCaseTableNames;
    private int maxDecimalScale = 30;

    public MySQLDialect() {
        super("MySQL", "mysql");
    }

    public MySQLDialect(String name, String id) {
        super(name, id);
    }

    public void initBaseDriverSettings(JDBCSession session, JDBCDataSource dataSource, JDBCDatabaseMetaData metaData) {
        super.initDriverSettings(session, dataSource, metaData);

        addTableQueryKeywords(SQLConstants.KEYWORD_EXPLAIN, "DESCRIBE", "DESC");
        addFunctions(List.of("SLEEP"));

        addSQLKeywords(Arrays.asList(ADVANCED_KEYWORDS));
        removeSQLKeyword("SOURCE");

        // CHAR is data type, not function
        removeSQLKeyword("CHAR");

        addDataTypes(List.of("CHAR"));
        addFunctions(Arrays.asList(MYSQL_EXTRA_FUNCTIONS));
        addFunctions(Arrays.asList(JSON_FUNCTIONS));
        cachedDialectSkipTokenPredicates = makeDialectSkipTokenPredicates(dataSource);
    }

    @Override
    public void initDriverSettings(JDBCSession session, JDBCDataSource dataSource, JDBCDatabaseMetaData metaData) {
        initBaseDriverSettings(session, dataSource, metaData);

        addDataTypes(Arrays.asList("GEOMETRY", "POINT"));
        addFunctions(Arrays.asList(MYSQL_GEOMETRY_FUNCTIONS));
    }

    @Override
    public void afterDataSourceInitialization(@NotNull DBPDataSource dataSource) {
        this.lowerCaseTableNames = ((MySQLDataSource) dataSource).getLowerCaseTableNames();
        this.setSupportsUnquotedMixedCase(lowerCaseTableNames != 2);
        // MariaDB takes 38 digits after the decimal point since 10.2, MySQL 30
        boolean longScale = dataSource instanceof MySQLDataSource mySQL && mySQL.isMariaDBServer() && mySQL.isServerVersionAtLeast(10, 2);
        this.maxDecimalScale = longScale ? 38 : 30;
        setObjectNamePlain(dataSource.getClass() == MySQLDataSource.class);
    }

    @Nullable
    @Override
    public String[][] getIdentifierQuoteStrings() {
        return MYSQL_QUOTE_STRINGS;
    }

    /**
     * A name in double quotes is one only with the sql_mode ANSI_QUOTES, which each session can change.
     */
    @Override
    public boolean isQuotedNameText(@NotNull String quotedName) {
        return quotedName.startsWith("\"");
    }

    @NotNull
    @Override
    public DBPIdentifierCase storesQuotedCase() {
        return DBPIdentifierCase.MIXED;
    }

    @NotNull
    @Override
    public String[] getExecuteKeywords() {
        return EXEC_KEYWORDS;
    }

    @Override
    public int getSchemaUsage() {
        return SQLDialect.USAGE_ALL;
    }

    @Override
    public char getStringEscapeCharacter() {
        return '\\';
    }

    @Override
    public boolean isBackslashPlainInBackticks() {
        return true;
    }

    @Nullable
    @Override
    public String getScriptDelimiterRedefiner() {
        return "DELIMITER";
    }

    @Override
    public String[][] getBlockBoundStrings() {
        // BEGIN ... END exists only in the body of a stored program, while BEGIN alone also starts a transaction
        // (BEGIN; BEGIN WORK;): the bodies are kept whole by makeDialectSkipTokenPredicatesImpl instead
        return null;
    }

    /**
     * Keeps the {@code BEGIN … END} body of a stored program (procedure, function, trigger, event) in one statement, so that
     * it runs without {@code DELIMITER} lines, as the DDL text shows it and as the server takes it. Only statements that start
     * with a stored program header count; elsewhere {@code BEGIN} is a transaction and {@code IF(…)}, {@code REPEAT(…)} are
     * functions, and nothing changes.
     * In the body, {@code BEGIN} and {@code CASE} (statement or expression) open a block and {@code END} closes the innermost
     * one. {@code IF}, {@code LOOP}, {@code WHILE}, {@code REPEAT} and MariaDB's {@code FOR} open nothing, since the same
     * words are functions or clauses ({@code IF(…)}, {@code IF EXISTS}); their {@code END IF}, {@code END LOOP} … close the
     * enclosing block with {@code END} and reopen it with the next word. {@code END CASE} closes the {@code CASE} block. The
     * statement ends at the delimiter after the last {@code END}; a script with {@code DELIMITER} works as before.
     * MariaDB also runs these statements outside of a stored program, a block only as {@code BEGIN NOT ATOMIC}. No other
     * statement of MariaDB or MySQL starts with one of the words, and the script parser reads such a one to its {@code END}
     * itself ({@link SQLParserActionKind#COMPOUND_STATEMENT}). MySQL refuses it whole.
     */
    @NotNull
    @Override
    protected TokenPredicateSet makeDialectSkipTokenPredicatesImpl(@NotNull JDBCDataSource dataSource, @NotNull TokenPredicateFactory tt) {
        // Any one token: the '=' of DEFINER and the parts of the user (CURRENT_USER, 'name', `name`@`host`, CURRENT_USER())
        TokenPredicateNode any = new SQLTokenEntry(null, null, false);
        TokenPredicateNode definer = tt.optional(tt.sequence("DEFINER", any, tt.alternative(any, tt.sequence(any, any, any))));
        // CREATE [OR REPLACE] [DEFINER = user] [AGGREGATE] PROCEDURE|FUNCTION|TRIGGER|EVENT, ALTER [DEFINER = user] EVENT
        TokenPredicateNode storedProgram = tt.alternative(
            tt.sequence("CREATE", tt.optional("OR", "REPLACE"), definer, tt.optional("AGGREGATE"),
                tt.alternative("PROCEDURE", "FUNCTION", "TRIGGER", "EVENT")),
            tt.sequence("ALTER", definer, "EVENT")
        );
        return TokenPredicateSet.of(
            new TokenPredicatesCondition(SQLParserActionKind.BEGIN_BLOCK, storedProgram, tt.token("BEGIN")),
            new TokenPredicatesCondition(SQLParserActionKind.BEGIN_BLOCK, storedProgram, tt.sequence(tt.not("END"), "CASE")),
            new TokenPredicatesCondition(SQLParserActionKind.END_BLOCK, storedProgram, tt.token("END")),
            new TokenPredicatesCondition(SQLParserActionKind.BEGIN_BLOCK, storedProgram,
                tt.sequence("END", tt.alternative("IF", "LOOP", "WHILE", "REPEAT", "FOR"))),
            new TokenPredicatesCondition(SQLParserActionKind.COMPOUND_STATEMENT,
                tt.alternative(tt.sequence("BEGIN", "NOT", "ATOMIC"), "IF", "CASE", "LOOP", "WHILE", "REPEAT", "FOR"), tt.sequence())
        );
    }

    @Override
    public boolean useCaseInsensitiveNameLookup() {
        return lowerCaseTableNames != 0;
    }

    @Override
    public boolean mustBeQuoted(@NotNull String str, boolean forceCaseSensitive) {
        Matcher matcher = ONE_OR_MORE_DIGITS_PATTERN.matcher(str);
        if (matcher.lookingAt()) { // we should quote numeric names and names starts with number
            return true;
        }
        return super.mustBeQuoted(str, forceCaseSensitive);
    }

    @NotNull
    @Override
    public String escapeString(@NotNull String string) {
        // In a literal the server keeps \_ and \% as they are and reads a backslash before any other character as an escape
        return super.escapeString(string).replaceAll("\\\\(?![_%])", "\\\\\\\\");
    }

    @NotNull
    @Override
    public String unEscapeString(@Nullable String string) {
        return CommonUtils.notEmpty(string).replace("''", "'").replace("``", "`").replace("\\\\", "\\");
    }

    @NotNull
    @Override
    public MultiValueInsertMode getDefaultMultiValueInsertMode() {
        return MultiValueInsertMode.GROUP_ROWS;
    }

    @Override
    public boolean supportsAliasInSelect() {
        return true;
    }

    @Override
    public boolean supportsTableDropCascade() {
        return true;
    }

    @Override
    public boolean supportsCommentQuery() {
        return true;
    }

    @Override
    public String[] getSingleLineComments() {
        return new String[] { "-- ", "--\t", "#" };
    }

    /**
     * MySQL and MariaDB run the content of {@code /*!} comments (with or without a version number), MariaDB also of
     * {@code /*M!} comments. MariaDB uses this dialect too, so a MySQL connection declares the MariaDB form as well: MySQL
     * keeps it a comment, and the read-only check then only refuses a statement the server would not run.
     */
    @NotNull
    @Override
    public String[] getExecutableCommentPrefixes() {
        return new String[] { "/*!", "/*M!" };
    }

    @Override
    public String getTestSQL() {
        return "SELECT 1";
    }

    @Override
    public boolean isTableChangeUnderViewAllowed() {
        return true;
    }

    @NotNull
    public String[] getNonTransactionKeywords() {
        return MYSQL_NON_TRANSACTIONAL_KEYWORDS;
    }

    @Override
    public boolean isAmbiguousCountBroken() {
        return true;
    }

    @Override
    protected boolean useBracketsForExec(DBSProcedure procedure) {
        // Use brackets for CallableStatement. Support for procedures only
        return procedure.getProcedureType() == DBSProcedureType.PROCEDURE;
    }

    /**
     * Ends a procedure's {@code { CALL … }} with the statement delimiter, as a function's {@code SELECT f(…);} already
     * is: Generate SQL ▸ CALL joins the calls of the selected routines into one text, and a query window running it as a
     * script would otherwise send the calls up to the next delimiter as one statement, which the server (1064) or the
     * driver refuses. The query window leaves the delimiter out of the statement it sends, so the call itself is the same.
     */
    @Override
    public void generateStoredProcedureCall(
        StringBuilder sql,
        DBSProcedure proc,
        Collection<? extends DBSProcedureParameter> parameters,
        boolean castParams
    ) {
        super.generateStoredProcedureCall(sql, proc, parameters, castParams);
        if (useBracketsForExec(proc)) {
            // The escape is the last thing written: its closing brace, then a blank line
            sql.insert(sql.lastIndexOf("}") + 1, SQLConstants.DEFAULT_STATEMENT_DELIMITER);
        }
    }

    @Override
    public boolean supportsUuid() {
        return false;
    }

    @NotNull
    @Override
    public String escapeScriptValue(DBSTypedObject attribute, @NotNull Object value, @NotNull String strValue) {
        if (attribute.getTypeName().equalsIgnoreCase(MySQLConstants.TYPE_JSON)) {
            return '\'' + escapeString(strValue) + '\'';
        }
        return super.escapeScriptValue(attribute, value, strValue);
    }

    @Override
    public boolean validIdentifierStart(char c) {
        return c == '_' || SQLUtils.isLatinLetter(c);
    }

    @NotNull
    @Override
    public String getTypeCastClause(
        @NotNull DBSTypedObject attribute,
        @NotNull String expression,
        boolean isInCondition,
        boolean exprIsAttrRef
    ) {
        if (isInCondition && attribute.getTypeName().equalsIgnoreCase(MySQLConstants.TYPE_JSON)) {
            return "CAST(" + expression + " AS JSON)";
        } else {
            return super.getTypeCastClause(attribute, expression, isInCondition, exprIsAttrRef);
        }
    }

    /**
     * The server compares a FLOAT as a double, and 0.1 as one is another number than the 0.1 of a FLOAT. The literal gets the
     * digits of the stored number (a parameter: {@code MySQLNumberValueHandler}). The type is that of the result the value comes
     * from: the column may have been read before the last ALTER TABLE.
     */
    @NotNull
    @Override
    public String getRowKeyOperand(@NotNull DBSAttributeBase attribute, @NotNull String expression, @NotNull Object value) {
        DBSTypedObject type = attribute instanceof DBDAttributeBinding binding && binding.getMetaAttribute() != null
            ? binding.getMetaAttribute() : attribute;
        int scale = CommonUtils.toInt(type.getScale());
        if (type.getTypeID() == Types.REAL && (scale == 0 || scale == DECIMALS_NOT_FIXED)
            && value instanceof Number number && !expression.contains("?")
        ) {
            double stored = number.floatValue();
            if (stored != number.doubleValue() || value instanceof Float) {
                return String.valueOf(stored);
            }
        }
        return super.getRowKeyOperand(attribute, expression, value);
    }

    @NotNull
    @Override
    public String getSchemaExistQuery(@NotNull String schemaName) {
        return "SHOW DATABASES WHERE `Database` = " + getQuotedString(schemaName);
    }

    @NotNull
    @Override
    public String getCreateSchemaQuery(@NotNull String schemaName) {
        return "CREATE DATABASE " + schemaName;
    }

    @Nullable
    @Override
    public String getAutoIncrementKeyword() {
        return "AUTO_INCREMENT";
    }

    @Override
    public boolean supportsCreateIfExists() {
        return true;
    }

    @NotNull
    @Override
    public String getTimestampDataType() {
        return "TIMESTAMP";
    }

    @NotNull
    @Override
    public String getBigIntegerType() {
        return "BIGINT";
    }

    @NotNull
    @Override
    public String getClobDataType() {
        return "TEXT";
    }

    @NotNull
    @Override
    public String getBlobDataType() {
        return "BLOB";
    }

    @NotNull
    @Override
    public String getUuidDataType() {
        return "CHAR(36)";
    }

    @NotNull
    @Override
    public String getBooleanDataType() {
        return "TINYINT(1)";
    }

    @NotNull
    @Override
    public String getAlterColumnOperation() {
        return "MODIFY";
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
        return false;
    }

    /**
     * The digits of the fraction of a second for a column of a query result, and for a new column also the types the drivers don't
     * name as the server takes them. A column of a table has all this in its own full name.
     */
    @Nullable
    @Override
    public String getTypeNameWithDigits(@NotNull DBSTypedObject typedObject, boolean newColumn) {
        if (!(typedObject instanceof DBCAttributeMetaData)) {
            return null;
        }
        int lengthBeforeFraction = getLengthBeforeFraction(typedObject);
        if (lengthBeforeFraction == 0) {
            return newColumn ? getNewColumnTypeName(typedObject) : null;
        }
        int digits = CommonUtils.toInt(typedObject.getScale());
        if (digits <= 0) {
            // Connector/J says the scale of a DECIMAL only, but its length counts the digits. MariaDB's driver gives a MySQL server's
            // length in bytes (76 for a DATETIME without digits), so a length that doesn't fit says nothing.
            digits = CommonUtils.toInt(typedObject.getPrecision()) - lengthBeforeFraction;
            if (digits > MAX_FRACTION_DIGITS) {
                return null;
            }
        }
        return digits <= 0 ? null : typedObject.getTypeName() + "(" + Math.min(digits, MAX_FRACTION_DIGITS) + ")";
    }

    @Nullable
    private static String getNewColumnTypeName(@NotNull DBSTypedObject queryColumn) {
        String typeName = queryColumn.getTypeName().toUpperCase(Locale.ENGLISH);
        return switch (typeName) {
            // The drivers give a length, which the server refuses for these
            case "TINYTEXT", "MEDIUMTEXT", TYPE_NAME_LONGTEXT -> typeName;
            // Not in the type lists of all drivers, or as another kind of value: they became TIMESTAMP and VARCHAR(100)
            case "YEAR", TYPE_NAME_JSON -> typeName;
            // DECIMAL UNSIGNED alone is DECIMAL(10,0)
            case "DECIMAL UNSIGNED" -> CommonUtils.toInt(queryColumn.getPrecision()) <= 0 ? null :
                TYPE_NAME_DECIMAL + "(" + queryColumn.getPrecision() + "," + CommonUtils.toInt(queryColumn.getScale()) + ") UNSIGNED";
            default -> MySQLUtils.isSpatialDataType(typeName) ? typeName : null;
        };
    }

    /**
     * 0 for a type that has no fraction of a second.
     */
    private static int getLengthBeforeFraction(@NotNull DBSTypedObject typedObject) {
        return switch (typedObject.getTypeName().toUpperCase(Locale.ENGLISH)) {
            case "DATETIME", "TIMESTAMP" -> DATETIME_LENGTH_BEFORE_FRACTION;
            case "TIME" -> TIME_LENGTH_BEFORE_FRACTION;
            default -> 0;
        };
    }

    /**
     * Between MySQL, MariaDB, TiDB and OceanBase, which write their types the same way. The search by name would leave out what
     * follows the name (UNSIGNED, the values of an ENUM) and add lengths.
     */
    @Nullable
    private String getFamilyTypeName(@NotNull DBSTypedObject source) {
        DBSTypedObject queryColumn = source instanceof DBCAttributeMetaData ? source :
            source instanceof DBDAttributeBinding binding && binding.getEntityAttribute() == null ? binding.getMetaAttribute() : null;
        if (queryColumn == null) {
            return source.getFullTypeName();
        }
        String typeName = getTypeNameWithDigits(queryColumn, true);
        if (typeName != null) {
            return typeName;
        }
        // The search by name cuts texts to the length in the type list of the driver: 255 with Connector/J
        long length = queryColumn.getMaxLength();
        return length <= 0 ? null : switch (queryColumn.getTypeName().toUpperCase(Locale.ENGLISH)) {
            case "CHAR", TYPE_NAME_VARCHAR -> length > MAX_VARCHAR_CHARACTERS ? TYPE_NAME_LONGTEXT :
                queryColumn.getTypeName() + "(" + length + ")";
            case "TEXT" -> queryColumn.getTypeName() + "(" + length + ")";
            default -> null;
        };
    }

    @Nullable
    @Override
    public String getUnlimitedDecimalType() {
        // The most digits the type has: 35 before the decimal point and 30 after it
        return TYPE_NAME_DECIMAL + "(65,30)";
    }

    @NotNull
    @Override
    public DecimalLimits getDecimalLimits() {
        return new DecimalLimits(65, maxDecimalScale, 30);
    }

    @Nullable
    @Override
    public String convertExternalDataType(
        @NotNull SQLDialect sourceDialect,
        @NotNull DBSTypedObject sourceTypedObject,
        @Nullable DBPDataTypeProvider targetTypeProvider
    ) {
        String converted = super.convertExternalDataType(sourceDialect, sourceTypedObject, targetTypeProvider);
        if (converted != null) {
            return converted;
        }
        String typeName = SQLUtils.stripColumnTypeModifiers(CommonUtils.notEmpty(sourceTypedObject.getTypeName())).toLowerCase(Locale.ENGLISH);
        if (sourceDialect instanceof MySQLDialect && !MARIADB_TYPES.contains(typeName)) {
            return getFamilyTypeName(sourceTypedObject);
        }
        int typeID = sourceTypedObject.getTypeID();
        switch (typeName) {
            case MySQLConstants.TYPE_UUID:
            case "uniqueidentifier":
                // MariaDB 10.7+ has UUID, MySQL stores the text form
                return hasLocalDataType(targetTypeProvider, MySQLConstants.TYPE_UUID) ? TYPE_NAME_UUID : TYPE_NAME_UUID_TEXT;
            case MySQLConstants.TYPE_JSON:
            case "jsonb":
                // MariaDB JSON is LONGTEXT and is not in its type list
                return hasLocalDataType(targetTypeProvider, MySQLConstants.TYPE_JSON) ? TYPE_NAME_JSON : TYPE_NAME_LONGTEXT;
            case "clob":
            case "nclob":
            case "xml":
            case "xmltype":
            case "sys.xmltype":
                return TYPE_NAME_LONGTEXT;
            case "blob":
                // Oracle reports the LOB locator length (4000) as the BLOB length
                return TYPE_NAME_LONGBLOB;
        }
        String moneyModifiers = DBStructUtils.getMoneyModifiers(sourceTypedObject);
        if (moneyModifiers != null) {
            return TYPE_NAME_DECIMAL + moneyModifiers;
        }
        Integer textLength = DBStructUtils.getForeignTextLength(sourceTypedObject, targetTypeProvider);
        if (textLength != null) {
            return textLength > 0 && textLength <= MAX_VARCHAR_CHARACTERS ? TYPE_NAME_VARCHAR + "(" + textLength + ")" : TYPE_NAME_LONGTEXT;
        }
        if (typeID == Types.CLOB || typeID == Types.NCLOB) {
            return TYPE_NAME_LONGTEXT;
        }
        if (typeID == Types.BLOB) {
            return TYPE_NAME_LONGBLOB;
        }
        if (DBStructUtils.isTimestamp(sourceTypedObject)) {
            // MySQL TIMESTAMP covers 1970..2038 only. The offset of a zoned value is not kept (MySQL has no such type).
            return TYPE_NAME_DATETIME_MICROS;
        }
        if (typeID == Types.TIME) {
            // TIME without a precision rounds to seconds
            return TYPE_NAME_TIME_MICROS;
        }
        if (typeID == Types.TINYINT) {
            // SQL Server tinyint is unsigned (0..255), MySQL TINYINT is signed
            return TYPE_NAME_SMALLINT;
        }
        long maxLength = sourceTypedObject.getMaxLength();
        DBPDataKind dataKind = sourceTypedObject.getDataKind();
        if (dataKind == DBPDataKind.STRING && (maxLength <= 0 || maxLength > MAX_VARCHAR_CHARACTERS ||
            SQLITE_DIALECT_ID.equals(sourceDialect.getDialectId()) && !isLengthFittingRow(sourceTypedObject))
        ) {
            // PostgreSQL text, SQL Server nvarchar(max)/ntext: TEXT would cut values longer than 64 KB
            return TYPE_NAME_LONGTEXT;
        }
        if (dataKind == DBPDataKind.BINARY && (maxLength <= 0 || maxLength > MAX_VARBINARY_LENGTH)) {
            // PostgreSQL bytea, SQL Server varbinary(max): BINARY/VARBINARY without a length is BINARY(1) or invalid
            return TYPE_NAME_LONGBLOB;
        }
        if (dataKind == DBPDataKind.BINARY && maxLength > MAX_KEY_LENGTH && !areBinariesFittingRow(sourceTypedObject)) {
            return TYPE_NAME_LONGBLOB;
        }
        if (dataKind == DBPDataKind.BINARY && (typeID != Types.BINARY || maxLength > MAX_BINARY_LENGTH)) {
            // Of any length up to the maximum (Oracle RAW, H2 BINARY VARYING): BINARY would add zeros. Also SQL Server
            // binary(300) and hierarchyid, which are too long for BINARY
            return TYPE_NAME_VARBINARY + "(" + maxLength + ")";
        }
        return null;
    }

    /**
     * Whether the column can keep its length in a row of the new table. When all columns together can't, only those of keys and
     * indexes keep it, which can't be made on a LONGTEXT. SQLite only: its lengths cost nothing there, so they are often
     * generous. A table of a server that is too wide here is still refused by the server. A character counts the most bytes any
     * character set takes, not the target's: the type then depends on the source alone, and a copied table compares as equal.
     */
    private static boolean isLengthFittingRow(@NotNull DBSTypedObject sourceColumn) {
        DBSTypedObject column = sourceColumn instanceof DBDAttributeBinding binding ? binding.getEntityAttribute() : sourceColumn;
        if (!(column instanceof DBSEntityAttribute attribute)) {
            return true;
        }
        DBSEntity table = attribute.getParentObject();
        DBRProgressMonitor monitor = new VoidProgressMonitor();
        try {
            // Read already, with this column
            Collection<? extends DBSEntityAttribute> columns = CommonUtils.safeCollection(table.getAttributes(monitor));
            if (getRowLength(columns, null) <= MAX_ROW_LENGTH) {
                return true;
            }
            Set<DBSEntityAttribute> keyColumns = DBStructUtils.getKeyColumns(monitor, table);
            return keyColumns.contains(attribute) && getRowLength(columns, keyColumns) <= MAX_ROW_LENGTH;
        } catch (DBException e) {
            log.debug("Can't read the columns and keys of " + table.getName(), e);
            return false;
        }
    }

    /**
     * Whether the binary columns of the new table can all keep their lengths: the server refuses a longer row (1118).
     */
    private static boolean areBinariesFittingRow(@NotNull DBSTypedObject sourceColumn) {
        DBSTypedObject column = sourceColumn instanceof DBDAttributeBinding binding ? binding.getEntityAttribute() : sourceColumn;
        if (!(column instanceof DBSEntityAttribute attribute)) {
            return sourceColumn.getMaxLength() + OTHER_COLUMN_BYTES <= MAX_ROW_LENGTH;
        }
        long rowLength = 0;
        try {
            for (DBSEntityAttribute other : CommonUtils.safeCollection(attribute.getParentObject().getAttributes(new VoidProgressMonitor()))) {
                long length = other.getDataKind() == DBPDataKind.BINARY ? other.getMaxLength() : 0;
                rowLength += OTHER_COLUMN_BYTES + (length > 0 && length <= MAX_VARBINARY_LENGTH ? length : 0);
            }
        } catch (DBException e) {
            log.debug("Can't read the columns of " + attribute.getParentObject().getName(), e);
            return false;
        }
        return rowLength <= MAX_ROW_LENGTH;
    }

    private static long getRowLength(
        @NotNull Collection<? extends DBSEntityAttribute> columns,
        @Nullable Set<DBSEntityAttribute> columnsWithLength
    ) {
        long rowLength = 0;
        for (DBSEntityAttribute column : columns) {
            rowLength += OTHER_COLUMN_BYTES;
            long length = column.getDataKind() == DBPDataKind.STRING ? column.getMaxLength() : 0;
            if (length > 0 && length <= MAX_VARCHAR_CHARACTERS && (columnsWithLength == null || columnsWithLength.contains(column))) {
                rowLength += length * MAX_CHARACTER_BYTES;
            }
        }
        return rowLength;
    }

    private static boolean hasLocalDataType(@Nullable DBPDataTypeProvider typeProvider, @NotNull String typeName) {
        return typeProvider != null && typeProvider.getLocalDataType(typeName) != null;
    }

    @Nullable
    @Override
    public String getColumnCharsetModifier(@NotNull ColumnCharset charset) {
        if (charset == ColumnCharset.ASCII) {
            return "CHARACTER SET latin1";
        }
        return null;
    }

    @NotNull
    @Override
    public Set<SQLJoinKind> getJoinKinds() {
        return EnumSet.complementOf(EnumSet.of(SQLJoinKind.FULL));
    }
}
