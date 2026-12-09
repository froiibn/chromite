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
import com.seizia.chromite.ext.generic.model.GenericSQLDialect;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPKeywordType;
import com.seizia.chromite.model.exec.jdbc.JDBCDatabaseMetaData;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionRestore;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.utils.CommonUtils;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * SQLite dialect.
 * <p>
 * 설계: {@link JDBCTransactionRestore}. 번들 드라이버(Xerial sqlite-jdbc)는 수동 커밋을 클라이언트에서 흉내 내어, 커밋·롤백 호출이
 * {@code commit;}/{@code rollback;} 뒤에 다음 트랜잭션의 {@code begin;}을 보낸다. 문장이 트랜잭션을 끝내면 그 {@code begin;}이 없어 엔진은
 * 자동 커밋이 되는데, 드라이버는 엔진의 자동 커밋 상태({@code sqlite3_get_autocommit})를 공개하지 않는다. 그래서 끝냈을 수 있는 문장 뒤에
 * {@code BEGIN}을 보내 본다: 엔진에 트랜잭션이 있으면 SQLite가 거절하고 아무것도 바뀌지 않으며, 없으면 그 {@code BEGIN}이 드라이버가 보내지
 * 못한 다음 트랜잭션의 시작이 된다. 무엇도 커밋하거나 롤백하지 않는다.
 * <p>
 * 변경 이력:
 * - 2026-12-10 {@link #restoreTransaction} (앱 변경 315, docs/chromite/transactions.md "문장이 트랜잭션을 끝낸 뒤 드라이버의 BEGIN")
 */
public class SQLiteSQLDialect extends GenericSQLDialect implements JDBCTransactionRestore {

    // The bundled driver, which begins each transaction of manual commit itself; LibSQL and Cloudflare D1 drivers share this
    // dialect but not that behavior
    private static final String XERIAL_DRIVER_CLASS = "org.sqlite.JDBC";
    // What the driver sends to begin a transaction in its default transaction mode (DEFERRED)
    private static final String BEGIN_STATEMENT = "BEGIN";
    // The first words of the statements that end the transaction: COMMIT and its synonym END, ROLLBACK (ROLLBACK TO keeps
    // the transaction, which the BEGIN then finds)
    private static final Set<String> COMMIT_KEYWORDS = Set.of(SQLConstants.KEYWORD_COMMIT, "END");

    private static final String[][] SQLITE_QUOTE_STRINGS = {
        {"\"", "\""},
        {"[", "]"},
        {"'", "'"},
        {"`", "`"}
    };

    public SQLiteSQLDialect() {
        super("SQLite", "sqlite");
        addKeywords(Set.of("STRICT"), DBPKeywordType.OTHER);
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
     * Asks only after a statement that may have ended the transaction: a COMMIT, END or ROLLBACK, a failed statement
     * (SQLite rolls the transaction back at some errors: a full disk, an I/O error, ON CONFLICT ROLLBACK,
     * RAISE(ROLLBACK)), and a statement whose text is not known. Every other statement leaves the transaction as it was, and
     * asking after it would cost a statement each time (a data load runs one per row). The BEGIN is the driver's default
     * one: a connection set to another transaction mode gets that mode back at its next commit or rollback.
     */
    @Nullable
    @Override
    public End restoreTransaction(
        @NotNull DBPDataSource dataSource,
        @NotNull Connection connection,
        @Nullable String query,
        @Nullable Throwable error
    ) {
        if (!XERIAL_DRIVER_CLASS.equals(dataSource.getContainer().getDriver().getDriverClassName())) {
            return null;
        }
        String keyword = query == null ? null : firstWord(query);
        boolean commit = keyword != null && COMMIT_KEYWORDS.contains(keyword);
        if (query != null && error == null && !commit && !SQLConstants.KEYWORD_ROLLBACK.equals(keyword)) {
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
        return commit && error == null ? End.COMMITTED : End.ROLLED_BACK;
    }

    // The statement's first word in upper case ("COMMIT;" and "END" alone included)
    @NotNull
    private String firstWord(@NotNull String query) {
        String word = SQLUtils.getFirstKeyword(this, query).trim();
        int end = 0;
        while (end < word.length() && Character.isLetter(word.charAt(end))) {
            end++;
        }
        return word.substring(0, end).toUpperCase(Locale.ENGLISH);
    }
}
