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
package com.seizia.chromite.ext.sqlite.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.GenericSQLDialect;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataTypeProvider;
import com.seizia.chromite.model.DBPKeywordType;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDBinaryFormatter;
import com.seizia.chromite.model.exec.jdbc.JDBCDatabaseMetaData;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionRestore;
import com.seizia.chromite.model.gis.DBGeometry;
import com.seizia.chromite.model.impl.data.formatters.BinaryFormatterHexString;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.parser.SQLParserActionKind;
import com.seizia.chromite.model.sql.parser.tokens.SQLTokenType;
import com.seizia.chromite.model.sql.parser.tokens.predicates.TokenPredicateFactory;
import com.seizia.chromite.model.sql.parser.tokens.predicates.TokenPredicateNode;
import com.seizia.chromite.model.sql.parser.tokens.predicates.TokenPredicateSet;
import com.seizia.chromite.model.sql.parser.tokens.predicates.TokenPredicatesCondition;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.model.struct.DBStructUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * SQLite dialect.
 * <p>
 * 설계: {@link JDBCTransactionRestore}. 번들 드라이버(Xerial sqlite-jdbc)는 수동 커밋을 클라이언트에서 흉내 내어, 커밋·롤백 호출이
 * {@code commit;}/{@code rollback;} 뒤에 다음 트랜잭션의 {@code begin;}을 보낸다. 문장이 트랜잭션을 끝내면 그 {@code begin;}이 없어 엔진은
 * 자동 커밋이 되는데, 드라이버는 엔진의 자동 커밋 상태({@code sqlite3_get_autocommit})를 공개하지 않는다. 그래서 끝냈을 수 있는 문장 뒤에
 * {@code BEGIN}을 보내 본다: 엔진에 트랜잭션이 있으면 SQLite가 거절하고 아무것도 바뀌지 않으며, 없으면 그 {@code BEGIN}이 드라이버가 보내지
 * 못한 다음 트랜잭션의 시작이 된다. 무엇도 커밋하거나 롤백하지 않는다. 어느 문장이 끝냈을 수 있는지는 문맥이 보낸 텍스트를 문장으로 나눠
 * 읽고({@code SQLTransactionEnds}), 이 방언은 그때만 불린다.
 * <p>
 * 변경 이력:
 * - 2026-12-10 {@link #restoreTransaction} (앱 변경 315, docs/chromite/transactions.md "문장이 트랜잭션을 끝낸 뒤 드라이버의 BEGIN")
 * - 2026-12-15 텍스트 첫 낱말로 끝을 찾던 코드를 지웠다. 주석 뒤의 COMMIT을 놓쳤다. 문맥이 텍스트를 문장으로 나눠 읽는다 (앱 변경 352,
 *   docs/chromite/transactions.md "보낸 텍스트 안의 끝")
 * - 2026-12-26 {@link #isTransactionModifyingQuery}: 번들 드라이버에서 BEGIN은 바꾸는 문장이 아니다. 스마트 커밋이 수동 커밋으로 바꾸며
 *   드라이버가 먼저 {@code begin;}을 보내 친 BEGIN이 실패했다. {@link #isTransactionOpen}, {@link #keepManualCommit}: 실패한 전환이
 *   드라이버의 방식만 바꾸지 않게 함 (작업 748, docs/chromite/connection-lifecycle.md "SQLite의 BEGIN", docs/chromite/transactions.md
 *   "실패한 전환")
 * - 2026-12-27 {@link #makeTriggerBodyPredicates}: 트리거 본문의 ';'에서 문장을 나누지 않게 함. 나뉜 조각이 따로 실행되고 끝의 END가 COMMIT으로
 *   보내졌다 (작업 862, docs/chromite/swing-query-commands.md "SQLite 스크립트 나누기")
 * - 2026-12-28 {@link #convertExternalDataType}: 다른 DB의 글 열을 TEXT로 만듦. SQLite는 형식 이름의 글자로 값을 바꾸므로 원본의 이름을 그대로 쓴
 *   enum 열의 '007'이 7이 되었다 (작업 971, docs/chromite/sqlite-type-mapping.md)
 * - 2026-12-28 {@link #isObjectNamePlain}: 이름이 따옴표로 시작하고 끝나도 그것이 이름의 글자다. Cloudflare D1은 확인하지 못해 그대로다
 *   (작업 869, docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2026-12-28 {@link #getNativeBinaryFormatter}: SQL 글의 이진 값을 {@code x'0102'}로 씀. 물려받은 {@code 0x0102}는 SQLite에서 정수라
 *   내보낸 INSERT가 258을 저장했다 (작업 990, docs/chromite/swing-result-generate-sql.md "SQLite의 이진 값")
 * - 2026-12-28 {@link #getColumnTypeModifiers}: SQLite의 글보다 긴 길이는 쓰지 않음(MySQL LONGTEXT의 4294967295, 작업 1088,
 *   docs/chromite/swing-data-transfer.md "최대 형식 길이")
 * - 2026-12-29 {@link #convertExternalDataType}: 다른 DB에만 있는 형식(배열, uuid, inet, JSON 등)은 VARCHAR(100)이 아니라 TEXT, MySQL의 YEAR는
 *   DATE가 아니라 INTEGER, 기하는 GEOMETRY (작업 903, docs/chromite/sqlite-type-mapping.md)
 * - 2026-12-29 DECFLOAT은 NUMERIC(100000,0)이 아니라 NUMERIC (작업 914, docs/chromite/swing-data-transfer.md "정밀도 없는 수")
 * - 2026-12-29 {@link #getTypeNameWithDigits}: 테이블의 열이 아닌 쿼리 결과의 열은 형식 없는 새 열로 만듦. 첫 행의 형식으로 만들어 글 '007'이
 *   7로 저장되었다 (작업 1004, docs/chromite/sqlite-untyped-columns.md "쿼리 결과의 새 열")
 * - 2026-12-29 {@link #isSameColumnName}: ASCII 글자의 대소문자만 같게 봄 (작업 1282)
 */
public class SQLiteSQLDialect extends GenericSQLDialect implements JDBCTransactionRestore {

    private static final Log log = Log.getLog(SQLiteSQLDialect.class);

    // The bundled driver, which begins each transaction of manual commit itself; LibSQL and Cloudflare D1 drivers share this
    // dialect but not that behavior
    private static final String XERIAL_DRIVER_CLASS = "org.sqlite.JDBC";
    // What the driver sends to begin a transaction in its default transaction mode (DEFERRED)
    private static final String BEGIN_STATEMENT = "BEGIN";
    private static final String COMMIT_STATEMENT = "COMMIT";
    // SQLite's answer to a BEGIN inside a transaction; its error code is the general one
    private static final String TRANSACTION_OPEN_ERROR = "within a transaction";

    private static final String TYPE_DATE = "DATE";
    private static final String TYPE_TIME = "TIME";
    private static final String TYPE_TIMESTAMP = "TIMESTAMP";
    // Its columns are read and written as geometries (SQLiteGeometryValueHandler)
    private static final String TYPE_GEOMETRY = "GEOMETRY";
    private static final Set<String> TYPES_WITHOUT_LENGTH =
        Set.of(SQLiteAffinity.TEXT.name(), TYPE_DATE, TYPE_TIME, TYPE_TIMESTAMP, TYPE_GEOMETRY);
    // MySQL's driver calls it a date, but its values are numbers
    private static final String MYSQL_TYPE_YEAR = "YEAR";

    private static final String[][] SQLITE_QUOTE_STRINGS = {
        {"\"", "\""},
        {"[", "]"},
        {"'", "'"},
        {"`", "`"}
    };

    // A type name that needs no quotes, unlike the user-defined dbo.phone of SQL Server
    private static final Pattern PLAIN_TYPE_NAME = Pattern.compile("\\w+( \\w+)*");

    private volatile boolean driverBegins;

    public SQLiteSQLDialect() {
        super("SQLite", "sqlite");
        addKeywords(Set.of("STRICT"), DBPKeywordType.OTHER);
        cachedDialectSkipTokenPredicates = makeTriggerBodyPredicates();
    }

    /**
     * SQLite takes any name as a type and decides by its letters whether the column turns texts into numbers. So the name of
     * the source's type is kept only where it means the same here; what the column holds comes from the kind of the source's
     * column and from the values its handler gives.
     */
    @Nullable
    @Override
    public String convertExternalDataType(
        @NotNull SQLDialect sourceDialect,
        @NotNull DBSTypedObject sourceTypedObject,
        @Nullable DBPDataTypeProvider targetTypeProvider
    ) {
        String converted = super.convertExternalDataType(sourceDialect, sourceTypedObject, targetTypeProvider);
        if (converted != null || sourceDialect instanceof SQLiteSQLDialect) {
            return converted;
        }
        if (isReadAs(sourceTypedObject, DBGeometry.class)) {
            return TYPE_GEOMETRY;
        }
        int typeID = sourceTypedObject.getTypeID();
        return switch (sourceTypedObject.getDataKind()) {
            case STRING -> isTextTypeName(sourceTypedObject.getTypeName()) ? null : SQLiteAffinity.TEXT.name();
            case ROWID -> SQLiteAffinity.TEXT.name();
            // JSON, XML and CLOB: as a BLOB the text would be bytes to every function of SQLite
            case CONTENT -> typeID == Types.BLOB || typeID == Types.BINARY || typeID == Types.VARBINARY || typeID == Types.LONGVARBINARY
                ? null : SQLiteAffinity.TEXT.name();
            case DATETIME -> switch (typeID) {
                case Types.DATE -> MYSQL_TYPE_YEAR.equalsIgnoreCase(sourceTypedObject.getTypeName())
                    ? SQLiteAffinity.INTEGER.name() : TYPE_DATE;
                case Types.TIME, Types.TIME_WITH_TIMEZONE -> TYPE_TIME;
                default -> DBStructUtils.isTimestamp(sourceTypedObject) ? TYPE_TIMESTAMP
                    : isReadAs(sourceTypedObject, String.class) ? SQLiteAffinity.TEXT.name() : null;
            };
            case NUMERIC -> {
                boolean text = isReadAs(sourceTypedObject, String.class);
                if (text && CommonUtils.toInt(sourceTypedObject.getScale()) == 0) {
                    // Bit strings, whose leading zeros count, and amounts with their currency
                    yield SQLiteAffinity.TEXT.name();
                }
                if (typeID == Types.BIT && CommonUtils.toInt(sourceTypedObject.getPrecision()) > 1) {
                    // Only a column of integers refuses bits that are no integer of SQLite
                    yield SQLiteAffinity.INTEGER.name();
                }
                if (text) {
                    yield SQLiteAffinity.NUMERIC.name() + "(" + sourceTypedObject.getPrecision() + "," + sourceTypedObject.getScale() + ")";
                }
                // Without a precision the generic mapping takes REAL, which rounds large integers
                yield DBStructUtils.isDecimalWithoutPrecision(sourceTypedObject) ? SQLiteAffinity.NUMERIC.name() : null;
            }
            case BINARY -> isReadAs(sourceTypedObject, UUID.class) ? SQLiteAffinity.TEXT.name() : null;
            case BOOLEAN -> null;
            // Arrays, network addresses, ranges and others that only the source has: their texts, of any length
            default -> SQLiteAffinity.TEXT.name();
        };
    }

    /**
     * No length for texts and dates: SQLite has none, and that of the source can be another one (bytes of a UUID, characters of
     * a shown date). None for a number without a precision either: the generic rule would take the bytes of an Oracle NUMBER.
     * None longer than any text of SQLite.
     */
    @Nullable
    @Override
    public String getColumnTypeModifiers(
        @NotNull DBPDataSource dataSource,
        @NotNull DBSTypedObject column,
        @NotNull String typeName,
        @NotNull DBPDataKind dataKind
    ) {
        String name = typeName.toUpperCase(Locale.ENGLISH);
        boolean plain = TYPES_WITHOUT_LENGTH.contains(name)
            || SQLiteAffinity.NUMERIC.name().equals(name) && CommonUtils.toInt(column.getPrecision()) <= 0
            || dataKind == DBPDataKind.STRING && column.getMaxLength() > SQLiteDataSource.MAX_TEXT_LENGTH;
        return plain ? null
            : super.getColumnTypeModifiers(dataSource, column, typeName, dataKind);
    }

    /**
     * The type of a new column for a result column that is no column of a table. The driver names the type of the first row's
     * value, but the other rows can have any. Written without a type ({@link SQLiteTableColumn#isKeepingValues}), as CREATE TABLE
     * … AS SELECT does it for an expression.
     */
    @Nullable
    @Override
    public String getTypeNameWithDigits(@NotNull DBSTypedObject typedObject, boolean newColumn) {
        return newColumn ? SQLiteAffinity.ANY.name() : super.getTypeNameWithDigits(typedObject, false);
    }

    /**
     * Whether SQLite keeps texts as they are in a column of this type (https://www.sqlite.org/datatype3.html, 3.1).
     */
    private static boolean isTextTypeName(@NotNull String typeName) {
        String name = typeName.toUpperCase(Locale.ENGLISH);
        return PLAIN_TYPE_NAME.matcher(name).matches() && !name.contains("INT")
            && (name.contains("CHAR") || name.contains("CLOB") || name.contains("TEXT"));
    }

    private static boolean isReadAs(@NotNull DBSTypedObject type, @NotNull Class<?> valueType) {
        return type instanceof DBSObject object && object.getDataSource() != null
            && DBUtils.findValueHandler(object.getDataSource(), type).getValueObjectType(type) == valueType;
    }

    /**
     * The body of a trigger ({@code BEGIN …; …; END}) is one block of the CREATE TRIGGER statement, which ends at the
     * delimiter after its {@code END}. Only in that statement, not by {@link #getBlockBoundStrings}: {@code BEGIN} and
     * {@code END} are transaction commands everywhere else. By the grammar the body's {@code END} is the one after a ';',
     * which the {@code END} of a {@code CASE} and a column named end never are. The words match whatever type the scanner
     * gives them (made here, without a connection, so a script of a dialect not yet connected splits the same way).
     */
    @NotNull
    private static TokenPredicateSet makeTriggerBodyPredicates() {
        TokenPredicateFactory tt = new TokenPredicateFactory() {
            @Nullable
            @Override
            protected SQLTokenType classifyToken(@NotNull String tokenString) {
                return null;
            }
        };
        TokenPredicateNode trigger = tt.sequence("CREATE", tt.optional(tt.alternative("TEMP", "TEMPORARY")), "TRIGGER");
        return TokenPredicateSet.of(
            new TokenPredicatesCondition(SQLParserActionKind.BEGIN_BLOCK, trigger, tt.sequence(tt.not("."), "BEGIN")),
            new TokenPredicatesCondition(SQLParserActionKind.END_BLOCK, trigger, tt.sequence(";", "END"))
        );
    }

    @NotNull
    @Override
    public DBDBinaryFormatter getNativeBinaryFormatter() {
        return BinaryFormatterHexString.INSTANCE;
    }

    @NotNull
    @Override
    public String escapeScriptValue(DBSTypedObject attribute, @NotNull Object value, @NotNull String strValue) {
        if (CommonUtils.isNaN(value) || CommonUtils.isInfinite(value)) {
            // SQLite doesn't have special literals for IEEE special values
            return "'" + value + "'";
        }
        return super.escapeScriptValue(attribute, value, strValue);
    }

    public void initDriverSettings(JDBCSession session, JDBCDataSource dataSource, JDBCDatabaseMetaData metaData) {
        super.initDriverSettings(session, dataSource, metaData);
        driverBegins = isXerialDriver(dataSource);
        setObjectNamePlain(dataSource.getClass() == SQLiteDataSource.class);
    }

    static boolean isXerialDriver(@NotNull DBPDataSource dataSource) {
        return XERIAL_DRIVER_CLASS.equals(dataSource.getContainer().getDriver().getDriverClassName());
    }

    /**
     * Not for a BEGIN with the bundled driver: smart commit would switch to manual commit, whose own transaction the BEGIN
     * can't begin again. In auto-commit it begins the user's transaction, and it changes nothing by itself.
     */
    @Override
    public boolean isTransactionModifyingQuery(String queryString) {
        return super.isTransactionModifyingQuery(queryString)
            && !(driverBegins && Boolean.TRUE.equals(QMUtils.getTransactionControl(queryString)));
    }

    @Override
    protected void loadFunctions(JDBCSession session, JDBCDatabaseMetaData metaData, Set<String> allFunctions) throws DBException, SQLException {
        allFunctions.addAll(List.of(
            "AVG",
            "COUNT",
            "MAX",
            "MIN",
            "SUM",
            "GROUP",
            "SUBSTR",
            "TRIM",
            "LTRIM",
            "RTRIM",
            "LENGTH",
            "REPLACE",
            "UPPER",
            "LOWER",
            "INSTR",
            "COALESCE",
            "IFNULL",
            "IIF",
            "NULLIF",
            "SQlite",
            "DATE",
            "TIME",
            "DATETIME",
            "JULIANDAY",
            "STRFTIME",
            "ABS",
            "RANDOM",
            "ROUND"
        ));
        super.loadFunctions(session, metaData, allFunctions);
    }

    @Override
    public boolean supportsAliasInSelect() {
        return true;
    }

    public String[][] getIdentifierQuoteStrings() {
        return SQLITE_QUOTE_STRINGS;
    }

    @Override
    public boolean supportsAlterTableStatement() {
        return false;
    }

    @NotNull
    @Override
    public MultiValueInsertMode getDefaultMultiValueInsertMode()
    {
        return MultiValueInsertMode.GROUP_ROWS;
    }

    @Override
    public boolean supportsInsertAllDefaultValuesStatement() {
        return true;
    }

    @Override
    public boolean supportsIndexCreateAndDrop() {
        return true;
    }

    @Override
    public String[][] getBlockBoundStrings() {
        return null;
    }

    /**
     * A part of a trigger's body must not run by itself: its END commits the open transaction.
     */
    @Override
    public boolean isStatementKeptAtBlankLines() {
        return true;
    }

    /**
     * The context asks only after a statement that may have ended the transaction (a failed one too: SQLite rolls the
     * transaction back at some errors, a full disk, an I/O error, ON CONFLICT ROLLBACK, RAISE(ROLLBACK)). Every other
     * statement leaves the transaction as it was, and asking after it would cost a statement each time (a data load runs
     * one per row). The BEGIN is the driver's default one: a connection set to another transaction mode gets that mode back
     * at its next commit or rollback.
     */
    @Nullable
    @Override
    public End restoreTransaction(
        @NotNull DBPDataSource dataSource,
        @NotNull Connection connection,
        boolean committed
    ) {
        if (!isXerialDriver(dataSource)) {
            return null;
        }
        try {
            if (connection.getAutoCommit()) {
                return null;
            }
            try (Statement statement = connection.createStatement()) {
                statement.execute(BEGIN_STATEMENT);
            }
        } catch (SQLException e) {
            // "cannot start a transaction within a transaction": the transaction is there, nothing changed
            return null;
        }
        return committed ? End.COMMITTED : End.ROLLED_BACK;
    }

    /**
     * The driver does not tell whether a transaction is open, so a BEGIN asks. When none was, the transaction it began is
     * empty and ends at once with a COMMIT, not a ROLLBACK: a statement another thread sent in between is saved, as
     * auto-commit would have.
     */
    @Override
    public boolean isTransactionOpen(@NotNull DBPDataSource dataSource, @NotNull Connection connection) throws SQLException {
        if (!isXerialDriver(dataSource)) {
            return false;
        }
        try (Statement statement = connection.createStatement()) {
            statement.execute(BEGIN_STATEMENT);
            statement.execute(COMMIT_STATEMENT);
            return false;
        } catch (SQLException e) {
            if (CommonUtils.notEmpty(e.getMessage()).contains(TRANSACTION_OPEN_ERROR)) {
                return true;
            }
            throw e;
        }
    }

    @Override
    public void keepManualCommit(@NotNull DBPDataSource dataSource, @NotNull Connection connection) {
        if (!isXerialDriver(dataSource)) {
            return;
        }
        try {
            if (connection.getAutoCommit()) {
                connection.setAutoCommit(false);
            }
        } catch (SQLException e) {
            // The driver is in manual commit now; its BEGIN failed because the transaction is still open
            log.debug("Kept manual commit after a failed switch: " + e.getMessage());
        }
    }

    /**
     * SQLite folds the case of the letters A to Z only.
     */
    @Override
    public boolean isSameColumnName(@NotNull String first, @NotNull String second) {
        return foldCase(first).equals(foldCase(second));
    }

    @NotNull
    private static String foldCase(@NotNull String name) {
        StringBuilder text = new StringBuilder(name);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                text.setCharAt(i, Character.toLowerCase(c));
            }
        }
        return text.toString();
    }
}
