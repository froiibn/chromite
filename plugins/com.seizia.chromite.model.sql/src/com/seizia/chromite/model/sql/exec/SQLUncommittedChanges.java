/*
 * Chromite - Database Workbench
 * Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.model.sql.exec;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPKeywordType;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCServerTransaction;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.DBCStatementType;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.exec.DBCTransactionProbe;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.qm.QMTransactionState;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLImplicitCommit;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLQueryType;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.sql.SQLSyntaxManager;
import com.seizia.chromite.model.sql.exec.SQLReadOnlyCheck.CodeToken;
import com.seizia.chromite.model.sql.exec.SQLReadOnlyCheck.Statement;
import com.seizia.chromite.model.sql.parser.SQLSemanticProcessor;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.ArrayUtils;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Whether a run that nobody can be asked to commit loses its changes when its own session closes: before it is sent
 * ({@link #isLossCertain}) and after it ran ({@link #check}). And whether a stopped statement may have changed something that
 * is committed already ({@link #mayHaveBeenDone}).
 *
 * 설계(docs/chromite/swing-query-library.md "예약 실행"):
 * <ul>
 *     <li>보내기 전에는 틀림없이 잃는 것만 거절하고 나머지는 보내서 서버의 답으로 정한다. 읽기로 증명된 글만 보내면 스스로 커밋하는 글과
 *     {@code DECLARE}·{@code EXEC}·{@code SHOW}처럼 바꾸는 것이 없는 글까지 거절하기 때문이다.</li>
 *     <li>틀림없다는 것은 읽기 전용 판단({@link SQLReadOnlyCheck#isWriting})이 쓰기라 하고, 파서도 트랜잭션에 남는 변경으로 읽었고
 *     ({@link SQLQuery#isMutatingStatement()}, TRUNCATE), 그 뒤에 커밋이 없을 때다. 읽기 전용 판단만으로는 부족하다: BACKUP, KILL,
 *     {@code nextval}처럼 커밋과 관계없는 것도 쓰기로 본다.</li>
 *     <li>커밋은 방언의 커밋 낱말({@link SQLDialect#getTransactionCommitKeywords})과 쿼리 관리자의 분류({@link QMUtils#getTransactionControl},
 *     PostgreSQL·SQLite의 END)로 찾는다. T-SQL은 문장 사이에 구분자가 없어도 되고 COMMIT이 예약어라서 배치 안 어디에 있든 센다. 조건 안의
 *     커밋도 센다: 실제로 커밋했는지는 끝에서 서버가 답한다.</li>
 *     <li>블록 안의 문장(MariaDB의 {@code IF … END IF}, {@code BEGIN NOT ATOMIC … END})은 돌지 않을 수 있다. 그래서 안의 변경은 "틀림없이
 *     잃는다"의 근거가 아니고, 안의 커밋은 앞의 변경을 저장했을 수도 있으나 저장했다는 증거는 아니다.</li>
 *     <li>글에서 커밋이 보이지 않아도 커밋할 수 있는 문장이 있다: 프로시저 호출, 동적 SQL, PL/SQL 블록, {@code FLUSH}, 그리고 방언이 아는
 *     {@code START TRANSACTION}·{@code LOCK TABLES}({@link SQLDialect#getImplicitCommit}). 그 뒤에서만 앞의 변경을 "틀림없이 잃는다"고 하지 않고, 보낸 뒤
 *     서버의 답으로 정한다.</li>
 *     <li>DDL이 스스로 커밋하는 서버(호출자가 드라이버에 물음)에서 DDL은 자기와 앞의 변경을 저장한다.</li>
 *     <li>끝에서는 쿼리 관리자가 합친 상태가 아니라 서버의 답({@link DBCTransactionProbe})을 직접 본다. 합친 상태는 묻지 못한 것(질의가 없는 DB,
 *     권한 없음)을 문장의 첫 낱말로 채워, 함수를 부르는 SELECT 뒤에는 "모름", CALL 뒤에는 늘 "변경"이 된다. 서버가 모르면 글에서 해롭지 않음이
 *     보일 때만 잃은 것이 없다고 하고, 그 밖은 "모름"으로 답해 저장된 것으로 알리지 않는다.</li>
 *     <li>SQL Server의 답은 임시 테이블의 기록도 변경으로 센다({@code sp_who2}가 만드는 것 등). 임시 테이블은 세션과 함께 없어질 것이라
 *     잃은 것이 아니므로, 변경이 있다고 답하면 임시 개체 밖의 변경이 있는지 한 번 더 묻는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성(결함 725)
 * - 2026-12-27 {@link #mayHaveBeenDone}: 멈춘 문장에도 "해롭지 않음이 글에서 보이는지"의 같은 판단을 씀 (작업 894,
 *   docs/chromite/transactions.md "드라이버가 만든 취소")
 * - 2026-12-27 {@link #mayChange}: 자기 트랜잭션 상태를 따로 아는 Chromite Agent가 그 판단만 씀 (작업 907, docs/chromite/ai-agent.md
 *   "답 없이 끝난 문장")
 * - 2026-12-29 MariaDB 블록 안의 커밋과 변경을 돌지 않을 수도 있는 것으로 봄 (작업 978, docs/chromite/swing-query-library.md "예약 실행")
 * - 2026-12-29 {@link #mayCommitUnseen}: START TRANSACTION, 프로시저 호출, PL/SQL 블록 뒤에서는 앞의 변경을 틀림없이 잃는다고 하지 않음. 저장될
 *   예약 쿼리가 실행되지 않았다 (작업 1166, docs/chromite/swing-query-library.md "예약 실행")
 */
public final class SQLUncommittedChanges {

    private static final Log log = Log.getLog(SQLUncommittedChanges.class);

    // MySQL and H2: SET AUTOCOMMIT, also @@session.autocommit
    private static final String AUTOCOMMIT = "AUTOCOMMIT"; //$NON-NLS-1$

    // 1 when the transaction logged changes outside tempdb, or keeps the lock of a change on a tempdb object that is neither
    // temporary nor the server's own. NOLOCK: the catalog rows of other sessions' new temporary tables must not block this
    private static final String SQL_SERVER_LASTING_CHANGES =
        "SELECT CASE WHEN EXISTS (SELECT 1 FROM sys.dm_tran_database_transactions d" //$NON-NLS-1$
            + " JOIN sys.dm_tran_current_transaction c ON d.transaction_id = c.transaction_id" //$NON-NLS-1$
            + " WHERE d.database_id <> 2 AND d.database_transaction_log_record_count > 0)" //$NON-NLS-1$
            + " OR EXISTS (SELECT 1 FROM sys.dm_tran_locks l" //$NON-NLS-1$
            + " JOIN tempdb.sys.objects o WITH (NOLOCK) ON o.object_id = l.resource_associated_entity_id" //$NON-NLS-1$
            + " WHERE l.request_session_id = @@SPID AND l.resource_database_id = 2 AND l.resource_type = 'OBJECT'" //$NON-NLS-1$
            + " AND l.request_mode NOT IN ('S', 'IS', 'Sch-S') AND o.is_ms_shipped = 0 AND o.name NOT LIKE '#%')" //$NON-NLS-1$
            + " THEN 1 ELSE 0 END"; //$NON-NLS-1$

    /**
     * What a finished run left in its session.
     */
    public enum Result {
        /** Nothing that closing the session loses. */
        NONE,
        /** Changes that are not committed, or a transaction an error aborted. */
        LOST,
        /** The database can't tell and the statements don't show it. */
        UNKNOWN
    }

    private SQLUncommittedChanges() {
    }

    /**
     * Whether the elements, run in manual-commit mode, certainly leave a change uncommitted: a statement that changes data
     * or objects outside of any block, with nothing after it that may commit.
     *
     * @param ddlCommits the database commits a DDL statement at once, with the changes before it
     */
    public static boolean isLossCertain(
        @NotNull DBPDataSource dataSource,
        @NotNull List<? extends SQLScriptElement> elements,
        boolean ddlCommits
    ) {
        SQLSyntaxManager syntaxManager = SQLReadOnlyCheck.createSyntaxManager(dataSource);
        for (SQLScriptElement element : elements.reversed()) {
            if (!(element instanceof SQLQuery query)) {
                continue;
            }
            int committed = getCommitEnd(dataSource, syntaxManager, query);
            String rest = query.getText().substring(Math.max(committed, 0));
            if (!rest.isBlank()) {
                SQLQuery last = committed < 0 ? query : new SQLQuery(dataSource, rest);
                for (Statement statement : SQLReadOnlyCheck.getStatements(dataSource, syntaxManager, List.of(last)).reversed()) {
                    if (statement.inner() && isCommit(dataSource, syntaxManager, statement.query())
                        || mayCommitUnseen(dataSource, syntaxManager, statement.query())) {
                        return false;
                    }
                    if (!SQLReadOnlyCheck.isWriting(dataSource, syntaxManager, statement.query())) {
                        continue;
                    }
                    if (ddlCommits && isDdl(statement.query())) {
                        return false;
                    }
                    if (!statement.inner() && (statement.query().isMutatingStatement() || statement.query().isTruncate())) {
                        return true;
                    }
                }
            }
            if (committed >= 0) {
                return false;
            }
        }
        return false;
    }

    /**
     * Whether a statement that ended with this error may have been done and its changes committed: its answer never came, the
     * session is in auto-commit mode with no transaction that is known to be open, and the text does not show that it changes
     * nothing. The database is not asked.
     */
    public static boolean mayHaveBeenDone(@NotNull DBCExecutionContext context, @NotNull SQLQuery query, @NotNull Throwable error) {
        DBPDataSource dataSource = context.getDataSource();
        if (!DBExecUtils.isStatementAnswerLost(dataSource, error)) {
            return false;
        }
        QMTransactionState state = QMUtils.getTransactionState(context);
        if (state.isTransactionMode() || state.isOpen() && !state.isUnknown()) {
            return false;
        }
        return mayChange(dataSource, query);
    }

    /**
     * Whether the text (a batch: any statement of it) does not show that it changes nothing.
     */
    public static boolean mayChange(@NotNull DBPDataSource dataSource, @NotNull SQLQuery query) {
        SQLSyntaxManager syntaxManager = SQLReadOnlyCheck.createSyntaxManager(dataSource);
        return SQLReadOnlyCheck.getStatements(dataSource, syntaxManager, List.of(query)).stream()
            .anyMatch(statement -> !isHarmless(dataSource, syntaxManager, statement.query()));
    }

    /**
     * What the elements left uncommitted in the context after they ran without an error. Asks the database.
     *
     * @param ddlCommits as for {@link #isLossCertain}
     */
    @NotNull
    public static Result check(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        @NotNull List<? extends SQLScriptElement> elements,
        boolean ddlCommits
    ) throws DBCException {
        DBCServerTransaction server = context instanceof DBCTransactionProbe probe ? probe.probeTransaction() : null;
        DBCServerTransaction.Kind kind = server == null ? DBCServerTransaction.Kind.FAILED : server.kind();
        if (kind == DBCServerTransaction.Kind.NONE || kind == DBCServerTransaction.Kind.EMPTY
            || server != null && (server.readsOnly() || server.noChanges())) {
            return Result.NONE;
        }
        DBPDataSource dataSource = context.getDataSource();
        SQLSyntaxManager syntaxManager = SQLReadOnlyCheck.createSyntaxManager(dataSource);
        List<Statement> statements = SQLReadOnlyCheck.getStatements(dataSource, syntaxManager, elements);
        boolean transactSql = SQLReadOnlyCheck.isTransactSql(dataSource.getSQLDialect());
        Set<DBCServerTransaction.Hold> holds = server == null ? Set.of() : server.holds();
        if (holds.contains(DBCServerTransaction.Hold.ABORTED)) {
            return Result.LOST;
        }
        if (holds.contains(DBCServerTransaction.Hold.CHANGES)) {
            return transactSql && !hasLastingChanges(monitor, context) ? Result.NONE : Result.LOST;
        }
        if (transactSql && (holds.contains(DBCServerTransaction.Hold.LOCKS) || holds.contains(DBCServerTransaction.Hold.SNAPSHOT))) {
            // Read together with the changes; the other databases name their locks also when they can't read the changes
            return Result.NONE;
        }
        DBCTransactionManager transactions = DBUtils.getTransactionManager(context);
        if (kind == DBCServerTransaction.Kind.FAILED && (transactions == null || transactions.isAutoCommit())
            && QMUtils.getTransactionState(context).getStatus() == QMTransactionState.Status.NONE) {
            // Auto-commit without a BEGIN
            return Result.NONE;
        }
        return isHarmless(dataSource, syntaxManager, statements, ddlCommits) ? Result.NONE : Result.UNKNOWN;
    }

    /**
     * Whether the SQL Server transaction of the context changed anything but temporary tables; true when that can't be read.
     */
    private static boolean hasLastingChanges(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context) {
        try (DBCSession session = context.openSession(monitor, DBCExecutionPurpose.UTIL, "Read the changes outside temporary tables");
             DBCStatement statement = session.prepareStatement(DBCStatementType.QUERY, SQL_SERVER_LASTING_CHANGES, false, false, false)) {
            if (statement.executeStatement()) {
                try (DBCResultSet resultSet = statement.openResultSet()) {
                    return resultSet == null || !resultSet.nextRow()
                        || !(resultSet.getAttributeValue(0) instanceof Number changes) || changes.intValue() != 0;
                }
            }
        } catch (DBException e) {
            log.debug("Can't read the changes outside temporary tables", e);
        }
        return true;
    }

    /**
     * Whether the statements after the last commit show that they leave no change.
     */
    private static boolean isHarmless(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLSyntaxManager syntaxManager,
        @NotNull List<Statement> statements,
        boolean ddlCommits
    ) {
        // In manual commit a COMMIT ends only the inner one of the two transactions a T-SQL BEGIN TRAN makes
        boolean nested = SQLReadOnlyCheck.isTransactSql(dataSource.getSQLDialect())
            && statements.stream().anyMatch(statement -> Boolean.TRUE.equals(QMUtils.getTransactionControl(statement.query().getText())));
        for (Statement statement : statements.reversed()) {
            if (!nested && !statement.inner() && (isCommit(dataSource, syntaxManager, statement.query())
                || dataSource.getSQLDialect().getImplicitCommit(dataSource, statement.query().getText()) != SQLImplicitCommit.NONE)) {
                return true;
            }
            if (!(ddlCommits && isDdl(statement.query())) && !isHarmless(dataSource, syntaxManager, statement.query())) {
                return false;
            }
        }
        return true;
    }

    // For the statements of a list with those inside a block after it (SQLReadOnlyCheck.getStatements)
    private static boolean isHarmless(@NotNull DBPDataSource dataSource, @NotNull SQLSyntaxManager syntaxManager, @NotNull SQLQuery query) {
        if (query.isCompound()) {
            return true;
        }
        if (SQLReadOnlyCheck.isWriting(dataSource, syntaxManager, query)) {
            return false;
        }
        SQLDialect dialect = dataSource.getSQLDialect();
        String text = query.getText();
        List<CodeToken> tokens = SQLReadOnlyCheck.getCodeTokens(dataSource, syntaxManager, text);
        if (SQLReadOnlyCheck.isTransactSql(dialect)) {
            // Only a procedure or dynamic SQL can write unseen; a batch may call one by its name alone
            return tokens.stream().noneMatch(token -> isOneOf(token, dialect.getExecuteKeywords()))
                && (tokens.isEmpty() || !tokens.getFirst().name()
                    || !tokens.getFirst().quoted() && dialect.getKeywordType(tokens.getFirst().text()) == DBPKeywordType.KEYWORD);
        }
        if (dialect.isTransactionModifyingQuery(text) && QMUtils.getTransactionControl(text) == null
            && !SQLSemanticProcessor.isSelectQuery(dialect, text)) {
            return false;
        }
        return !dataSource.getInfo().supportsStoredCode() || !callsUnknownFunction(dialect, tokens);
    }

    private static boolean callsUnknownFunction(@NotNull SQLDialect dialect, @NotNull List<CodeToken> tokens) {
        boolean mysql = dialect.getExecutableCommentPrefixes().length > 0;
        for (int i = 0; i < tokens.size() - 1; i++) {
            CodeToken token = tokens.get(i);
            if (!token.name() || !"(".equals(tokens.get(i + 1).text())) { //$NON-NLS-1$
                continue;
            }
            String word = token.text().toUpperCase(Locale.ENGLISH);
            if (token.quoted() || i > 0 && ".".equals(tokens.get(i - 1).text()) //$NON-NLS-1$
                || !SQLAffectedRowsQuery.isKeywordBeforeParenthesis(word) && !SQLAffectedRowsQuery.isBuiltInFunction(dialect, word, mysql)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the statement may commit although it is no COMMIT: one that the dialect knows, or one that is neither a query
     * nor a plain change and does not show that it is harmless, such as a call or a block, whose code is not known, or a
     * change of the commit mode. DDL is not among them: the driver tells whether that commits.
     */
    private static boolean mayCommitUnseen(@NotNull DBPDataSource dataSource, @NotNull SQLSyntaxManager syntaxManager, @NotNull SQLQuery query) {
        return dataSource.getSQLDialect().getImplicitCommit(dataSource, query.getText()) != SQLImplicitCommit.NONE
            || query.getType() == SQLQueryType.UNKNOWN && !query.isMutatingStatement() && !query.isTruncate()
            && (!isHarmless(dataSource, syntaxManager, query)
            || SQLReadOnlyCheck.getCodeTokens(dataSource, syntaxManager, query.getText()).stream()
                .anyMatch(token -> token.text().toUpperCase(Locale.ENGLISH).endsWith(AUTOCOMMIT)));
    }

    private static boolean isDdl(@NotNull SQLQuery query) {
        return query.getType() == SQLQueryType.DDL || query.isTruncate();
    }

    /**
     * The end of the last commit in the element, or -1. A T-SQL batch is one element of many statements.
     */
    private static int getCommitEnd(@NotNull DBPDataSource dataSource, @NotNull SQLSyntaxManager syntaxManager, @NotNull SQLQuery query) {
        SQLDialect dialect = dataSource.getSQLDialect();
        if (!SQLReadOnlyCheck.isTransactSql(dialect)) {
            return isCommit(dataSource, syntaxManager, query) ? query.getText().length() : -1;
        }
        for (CodeToken token : SQLReadOnlyCheck.getCodeTokens(dataSource, syntaxManager, query.getText()).reversed()) {
            if (isOneOf(token, dialect.getTransactionCommitKeywords())) {
                return token.end();
            }
        }
        return -1;
    }

    /**
     * Whether the statement commits the session's transaction. COMMIT PREPARED and its kin, which commit another one, count
     * as writing.
     */
    private static boolean isCommit(@NotNull DBPDataSource dataSource, @NotNull SQLSyntaxManager syntaxManager, @NotNull SQLQuery query) {
        SQLDialect dialect = dataSource.getSQLDialect();
        List<CodeToken> tokens = SQLReadOnlyCheck.getCodeTokens(dataSource, syntaxManager, query.getText());
        if (tokens.isEmpty()) {
            return false;
        }
        // A lone END of a T-SQL batch ends a block
        boolean commit = isOneOf(tokens.getFirst(), dialect.getTransactionCommitKeywords())
            || !SQLReadOnlyCheck.isTransactSql(dialect) && Boolean.FALSE.equals(QMUtils.getTransactionControl(query.getText()))
            && !isOneOf(tokens.getFirst(), dialect.getTransactionRollbackKeywords());
        return commit && !SQLReadOnlyCheck.isWriting(dataSource, syntaxManager, query);
    }

    private static boolean isOneOf(@NotNull CodeToken token, @Nullable String[] keywords) {
        return token.name() && !token.quoted() && !ArrayUtils.isEmpty(keywords)
            && ArrayUtils.contains(keywords, token.text().toUpperCase(Locale.ENGLISH));
    }
}
