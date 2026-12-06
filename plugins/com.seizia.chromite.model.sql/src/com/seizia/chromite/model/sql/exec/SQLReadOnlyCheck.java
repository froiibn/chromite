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

import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.sql.SQLSyntaxManager;
import com.seizia.chromite.model.sql.messages.ModelSQLMessages;
import com.seizia.chromite.model.sql.parser.SQLScriptParser;
import com.seizia.chromite.model.sql.semantics.SQLObjectOperationRecognizer;
import org.jkiss.code.NotNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * 읽기 전용 연결에서 데이터나 개체를 바꾸는 문장인지의 판단. 쿼리 창(F5)·Query Library 예약 실행(ui.swing {@code SqlExecutionSafety.checkReadOnly})과
 * SQL 스크립트 작업({@link SQLScriptProcessor}), 쿼리를 다시 읽는 데이터 컨테이너({@code SQLQueryDataContainer.readData}: 원본이 쿼리인
 * 내보내기와 그 저장된 작업)가 같은 판단을 쓴다.
 *
 * 설계:
 * <ul>
 *     <li>판단은 앱 변경 213에서 쿼리 창에 둔 것 그대로다: {@link SQLQuery#isMutatingStatement()}, {@link SQLQuery#isTruncate()}, DROP
 *     ({@link #isDrop}), LSM 파서가 객체 작업으로 읽는 문장({@link SQLObjectOperationRecognizer#recognizeAll}), GRANT·REVOKE·DENY. 그 밖의 문장
 *     (프로시저 호출, 블록 등)은 서버로 보낸다: 불린 프로시저가 하는 일은 읽기 전용 설정이 막을 수 없다(사용자 결정 2026-12-02).</li>
 *     <li>ui.swing에 있던 판단을 모델로 옮겼다(앱 변경 234). SQL 스크립트 작업(data.transfer {@code scriptExecute})은 모델의
 *     {@link SQLScriptProcessor}로 문장을 보내므로 ui.swing의 검사를 부를 수 없었고, 그래서 읽기 전용 연결에서도 문장을 그대로 보냈다.
 *     한 곳에 두어 쿼리 창과 작업의 판단이 갈라지지 않게 한다. 거절 글({@link #getRefusedMessage})도 하나다.</li>
 *     <li>SQL Server처럼 배치 구분자({@code GO})가 있는 방언은 쿼리 창의 실행 요소가 배치 단위로 합쳐져 있어({@link SQLScriptBatches})
 *     파서가 한 문장만 읽는다. 그래서 그런 방언은 요소를 다시 문장으로 나눠 판단한다({@link #getStatements}).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-05 최초 작성: ui.swing {@code SqlExecutionSafety}의 읽기 전용 판단(쓰는 문장, DROP, GRANT·REVOKE·DENY, 배치 다시 나누기)을
 *   옮김. SQL 스크립트 작업도 같은 판단으로 문장마다 거절한다(앱 변경 234, docs/chromite/swing-sql-exec-safety.md "SQL 스크립트 작업의 읽기 전용 연결")
 * - 2026-12-06 원본이 쿼리인 내보내기({@code SQLQueryDataContainer.readData})도 같은 판단과 글로 거절한다(앱 변경 266,
 *   docs/chromite/swing-sql-exec-safety.md "쿼리 원본 내보내기의 읽기 전용 연결"). 판단은 바뀌지 않았다
 */
public final class SQLReadOnlyCheck {

    // The first words of a statement that grants or takes away permissions: no parser of the product reads REVOKE or DENY
    private static final String[] PERMISSION_WORDS = {"GRANT", "REVOKE", "DENY"}; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    /**
     * A statement and its offset in the text the elements were split from.
     */
    public record Statement(@NotNull SQLQuery query, int offset) {
    }

    private SQLReadOnlyCheck() {
    }

    /**
     * The text that refuses statements changing data or objects on a read-only connection, for the query window, its
     * scheduled runs, SQL script tasks and query-source exports alike (the messages package of this bundle is not exported).
     */
    @NotNull
    public static String getRefusedMessage() {
        return ModelSQLMessages.model_sql_exec_read_only_refused;
    }

    /**
     * The syntax manager the checks need, initialized with the connection's dialect and settings.
     */
    @NotNull
    public static SQLSyntaxManager createSyntaxManager(@NotNull DBPDataSource dataSource) {
        SQLSyntaxManager syntaxManager = new SQLSyntaxManager();
        syntaxManager.init(dataSource.getSQLDialect(), dataSource.getContainer().getPreferenceStore());
        return syntaxManager;
    }

    /**
     * Whether one of the statements of the elements changes data or database objects ({@link #isWriting}). Batches are
     * split into their statements first ({@link #getStatements}).
     */
    public static boolean hasWritingStatement(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLSyntaxManager syntaxManager,
        @NotNull List<? extends SQLScriptElement> elements
    ) {
        for (Statement statement : getStatements(dataSource, syntaxManager, elements)) {
            if (isWriting(dataSource, syntaxManager, statement.query())) {
                return true;
            }
        }
        return false;
    }

    /**
     * A statement that changes data or database objects, as the SWT editor refused it on a read-only connection
     * ({@code SQLEditor.processQueries}): {@link SQLQuery#isMutatingStatement()} (INSERT, UPDATE, DELETE, MERGE, CREATE,
     * ALTER, DROP, SELECT … INTO, a data-changing WITH) or an object operation the LSM parser recognizes
     * ({@link SQLObjectOperationRecognizer#recognizeAll}: DDL JSQLParser cannot read, such as {@code ALTER PROCEDURE}),
     * TRUNCATE, DROP ({@link #isDrop}), and GRANT, REVOKE and DENY ({@link #isPermissionStatement}). Statements none of
     * these classify (procedure calls, blocks, statements of other kinds) go to the server, which then decides by the
     * driver's read-only setting: what a called procedure does cannot be seen here.
     */
    public static boolean isWriting(@NotNull DBPDataSource dataSource, @NotNull SQLSyntaxManager syntaxManager, @NotNull SQLQuery query) {
        return query.isMutatingStatement() || query.isTruncate() || isDrop(dataSource, syntaxManager, query) || isPermissionStatement(dataSource, query)
            || !SQLObjectOperationRecognizer.recognizeAll(dataSource, dataSource.getSQLDialect(), syntaxManager, query).isEmpty();
    }

    /**
     * A DROP of any object. JSQLParser ({@link SQLQuery#isDropDangerous()}) cannot read a DROP whose object kind is one
     * of its keywords (DATABASE, USER, TABLESPACE, PROCEDURE, TRIGGER, ...); the LSM parser reads those, as the SWT
     * editor did ({@link SQLObjectOperationRecognizer}). The LSM parser runs only when JSQLParser failed: a statement
     * it read is not a DROP unless it said so, and long scripts are mostly such statements.
     */
    public static boolean isDrop(@NotNull DBPDataSource dataSource, @NotNull SQLSyntaxManager syntaxManager, @NotNull SQLQuery query) {
        return query.isDropDangerous()
            || query.getParseError() != null && SQLObjectOperationRecognizer.isDropStatement(dataSource.getSQLDialect(), syntaxManager, query.getText());
    }

    /**
     * GRANT, REVOKE or DENY (SQL Server), read from the first word of the statement after the dialect's statement prefix and
     * leading comments. They change the database's permissions, but neither parser classifies them as a change: JSQLParser 5.3
     * has a {@code Grant} statement that {@link SQLQuery#isMutatingStatement()} does not count, and no REVOKE or DENY; the LSM
     * grammar has none of them.
     */
    private static boolean isPermissionStatement(@NotNull DBPDataSource dataSource, @NotNull SQLQuery query) {
        String text = query.getText();
        return startsWithPermissionWord(text, dataSource.getSQLDialect().getStatementPrefixLength(text));
    }

    /**
     * Whether the text from {@code from} on starts, after spaces and comments, with GRANT, REVOKE or DENY as a whole word
     * (any case; a letter, digit or underscore right after it makes it another word).
     */
    private static boolean startsWithPermissionWord(@NotNull String text, int from) {
        int start = skipSpaceAndComments(text, from);
        for (String word : PERMISSION_WORDS) {
            int end = start + word.length();
            if (text.regionMatches(true, start, word, 0, word.length()) && (end == text.length() || !isWordChar(text.charAt(end)))) {
                return true;
            }
        }
        return false;
    }

    /**
     * The offset of the first character from {@code from} on that is not a space, part of a {@code --} line comment or of a
     * closed block comment. One pass with no backtracking, so a long run of spaces or comments costs linear time. An
     * unclosed block comment is not skipped (the text then does not start with a word).
     */
    private static int skipSpaceAndComments(@NotNull String text, int from) {
        int i = from;
        int length = text.length();
        while (i < length) {
            char c = text.charAt(i);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f' || c == '\u000B') {
                i++;
            } else if (c == '-' && i + 1 < length && text.charAt(i + 1) == '-') {
                int lineEnd = text.indexOf('\n', i + 2);
                i = lineEnd < 0 ? length : lineEnd + 1;
            } else if (c == '/' && i + 1 < length && text.charAt(i + 1) == '*') {
                int commentEnd = text.indexOf("*/", i + 2); //$NON-NLS-1$
                if (commentEnd < 0) {
                    return i;
                }
                i = commentEnd + 2;
            } else {
                return i;
            }
        }
        return i;
    }

    private static boolean isWordChar(char c) {
        return c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '_';
    }

    /**
     * The single statements of the elements. Batches of dialects with batch delimiters ({@link SQLScriptBatches}) are
     * split again, because the SQL parser recognizes one statement only. A repeated batch ({@code GO 2}) is the same
     * element several times and is checked once.
     */
    @NotNull
    public static List<Statement> getStatements(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLSyntaxManager syntaxManager,
        @NotNull List<? extends SQLScriptElement> elements
    ) {
        boolean batches = syntaxManager.getBatchDelimiters().length > 0;
        Set<SQLQuery> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Statement> statements = new ArrayList<>();
        for (SQLScriptElement element : elements) {
            if (!(element instanceof SQLQuery query) || !seen.add(query)) {
                continue;
            }
            if (!batches) {
                statements.add(new Statement(query, query.getOffset()));
                continue;
            }
            String batchText = query.getText();
            for (SQLScriptElement part : SQLScriptParser.extractScriptQueries(
                SQLScriptBatches.createParserContext(dataSource, batchText), 0, batchText.length(), true, false, false)) {
                if (part instanceof SQLQuery statement) {
                    statements.add(new Statement(statement, query.getOffset() + statement.getOffset()));
                }
            }
        }
        return statements;
    }
}
