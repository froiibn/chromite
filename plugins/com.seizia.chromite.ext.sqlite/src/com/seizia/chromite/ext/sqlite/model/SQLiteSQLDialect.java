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
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPKeywordType;
import com.seizia.chromite.model.exec.jdbc.JDBCDatabaseMetaData;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionRestore;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.sql.parser.SQLParserActionKind;
import com.seizia.chromite.model.sql.parser.tokens.SQLTokenType;
import com.seizia.chromite.model.sql.parser.tokens.predicates.TokenPredicateFactory;
import com.seizia.chromite.model.sql.parser.tokens.predicates.TokenPredicateNode;
import com.seizia.chromite.model.sql.parser.tokens.predicates.TokenPredicateSet;
import com.seizia.chromite.model.sql.parser.tokens.predicates.TokenPredicatesCondition;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.utils.CommonUtils;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Set;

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
 * - 2026-12-28 {@link #isObjectNamePlain}: 이름이 따옴표로 시작하고 끝나도 그것이 이름의 글자다. Cloudflare D1은 확인하지 못해 그대로다
 *   (작업 869, docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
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

    private static final String[][] SQLITE_QUOTE_STRINGS = {
        {"\"", "\""},
        {"[", "]"},
        {"'", "'"},
        {"`", "`"}
    };

    private volatile boolean driverBegins;

    public SQLiteSQLDialect() {
        super("SQLite", "sqlite");
        addKeywords(Set.of("STRICT"), DBPKeywordType.OTHER);
        cachedDialectSkipTokenPredicates = makeTriggerBodyPredicates();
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

    private static boolean isXerialDriver(@NotNull DBPDataSource dataSource) {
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
}
