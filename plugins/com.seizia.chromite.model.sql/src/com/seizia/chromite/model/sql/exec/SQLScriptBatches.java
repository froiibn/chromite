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

import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.Document;
import org.eclipse.jface.text.rules.FastPartitioner;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.impl.sql.BasicSQLDialect;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.sql.SQLBatchDelimiterElement;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLPartitionScanner;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.sql.SQLSyntaxManager;
import com.seizia.chromite.model.sql.messages.ModelSQLMessages;
import com.seizia.chromite.model.sql.parser.SQLParserContext;
import com.seizia.chromite.model.sql.parser.SQLParserPartitions;
import com.seizia.chromite.model.sql.parser.SQLRuleManager;
import com.seizia.chromite.model.sql.parser.SQLScriptParser;
import com.seizia.chromite.model.sql.parser.tokens.SQLTokenType;
import com.seizia.chromite.model.text.parser.TPRuleBasedScanner;
import com.seizia.chromite.model.text.parser.TPToken;
import com.seizia.chromite.model.text.parser.TPTokenDefault;
import com.seizia.chromite.runtime.DBWorkbench;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Splits editor text into the elements that {@link SQLQueryExecuteJob} executes, sending each batch
 * ({@code GO}-separated part of the script) to the server as one query for dialects with batch delimiters.
 *
 * 설계: SSMS처럼 SQL Server 스크립트는 {@code GO} 사이의 문장들을 한 번에 서버로 보내야 같은 배치 안에서 {@code DECLARE}한 변수를
 * 이어서 쓸 수 있다. 엔진({@link SQLQueryExecuteJob})은 {@link SQLQuery} 하나를 JDBC 실행 한 번으로 보내므로,
 * 파서가 문장 단위로 나눈 결과를 배치 단위로 다시 묶어 원문 범위 그대로의 {@link SQLQuery} 하나로 만든다.
 * SQL Server를 이름으로 검사하지 않고 방언의 배치 구분자({@link SQLDialect#getBatchDelimiters()}, 구문 관리자가 설정
 * {@code SCRIPT_IGNORE_NATIVE_DELIMITER}까지 반영한 값)가 있는지로 판단해 같은 구분자를 쓰는 방언(Sybase 등)도 같은 경로를 쓴다.
 * UI와 무관하고 단위 테스트할 수 있도록 Swing 번들이 아니라 실행 엔진 옆(model.sql)에 두었다.
 * 파서 문맥은 SWT 편집기({@code SQLEditorBase})와 같은 방식으로 만든다(연결의 설정 저장소, 연결별 규칙, 문서 분할기).
 *
 * 변경 이력:
 * - 2026-11-06 C단계: 최초 작성 (docs/chromite/swing-frontend.md "구현 현황 — C단계")
 * - 2026-11-06 F단계: {@link #createParserContext}를 공개해 Swing 편집기의 자동완성이 실행과 같은 파서 문맥을 쓰게 함
 *   (docs/chromite/swing-frontend.md "구현 현황 — F단계")
 * - 2026-12-26 연결되지 않은 연결의 글도 그 드라이버의 방언으로 나눔({@link #extractQueries(DBPDataSourceContainer, String)}): Query Library의
 *   매개변수 찾기가 실행과 같은 파서를 씀 (앱 변경 728, docs/chromite/swing-query-library.md "찾기")
 * - 2026-12-28 SQL 스크립트 작업의 나누기({@link #extractTaskQueries}): 파서의 문장마다 보내고 {@code GO n}을 되풀이함. 작업은 보는 사람 없이 돌아
 *   "첫 오류에서 멈춤"과 거절이 문장마다여야 하므로 쿼리 창처럼 모든 배치를 묶지 않는다
 *   (작업 963, docs/chromite/swing-database-tasks.md "SQL Server 스크립트의 배치")
 * - 2026-12-28 {@link #checkStatementsFound}: 글이 있는데 문장이 없는 스크립트는 오류. 보는 사람이 없는 작업이 아무것도 실행하지 않고 성공으로 끝날 수
 *   있었다 (작업 978, docs/chromite/swing-database-tasks.md "문장을 찾지 못한 스크립트")
 * - 2026-12-28 변수를 선언한 배치는 작업도 통째로 보냄({@link WholeBatch}): 변수는 배치 안에서만 살아, 다음 문장이 "Must declare the scalar
 *   variable"로 실패했다. 다른 배치는 그대로 문장마다 (작업 970, docs/chromite/swing-database-tasks.md "변수를 선언한 배치")
 */
public final class SQLScriptBatches {

    /**
     * {@code GO 3}: the batch is executed three times, as in SSMS / sqlcmd.
     */
    private static final Pattern REPEAT_COUNT_PATTERN = Pattern.compile("^\\S+\\s+(\\d+)\\s*$");
    private static final String KEYWORD_DECLARE = "DECLARE"; //$NON-NLS-1$
    // Most batches have no such word: they are not read
    private static final Pattern DECLARE_PATTERN = Pattern.compile(KEYWORD_DECLARE, Pattern.CASE_INSENSITIVE);
    private static final Log log = Log.getLog(SQLScriptBatches.class);

    private SQLScriptBatches() {
    }

    /**
     * Parses {@code [offset, offset + length)} of {@code text} with the dialect and settings of the data source
     * and returns the elements to execute: one {@link SQLQuery} per batch for dialects with batch delimiters,
     * one per statement otherwise. Control commands ({@code @set} etc.) are kept as separate elements.
     * Offsets of the returned elements refer to {@code text}.
     */
    @NotNull
    public static List<SQLScriptElement> extractQueries(@NotNull DBPDataSource dataSource, @NotNull String text, int offset, int length) {
        return extractQueries(createParserContext(dataSource, text), offset, length);
    }

    /**
     * Same as {@link #extractQueries(DBPDataSource, String, int, int)} for a whole text and a connection that may not be
     * connected (its driver's dialect is used), or null (a plain SQL dialect). Nothing connects.
     */
    @NotNull
    public static List<SQLScriptElement> extractQueries(@Nullable DBPDataSourceContainer container, @NotNull String text) {
        DBPDataSource dataSource = container == null ? null : container.getDataSource();
        if (dataSource != null) {
            return extractQueries(dataSource, text, 0, text.length());
        }
        SQLDialect dialect = BasicSQLDialect.INSTANCE;
        if (container != null) {
            try {
                dialect = container.getScriptDialect().createInstance();
            } catch (DBException e) {
                log.debug("Can't create the SQL dialect of '" + container.getName() + "'", e); //$NON-NLS-1$ //$NON-NLS-2$
            }
        }
        return extractQueries(createParserContext(container, null, dialect, text), 0, text.length());
    }

    /**
     * Same as {@link #extractQueries(DBPDataSource, String, int, int)} for an existing parser context.
     */
    @NotNull
    public static List<SQLScriptElement> extractQueries(@NotNull SQLParserContext context, int offset, int length) {
        if (context.getSyntaxManager().getBatchDelimiters().length == 0) {
            return SQLScriptParser.extractScriptQueries(context, offset, length, true, false, true);
        }
        List<SQLScriptElement> elements = SQLScriptParser.extractScriptQueries(context, offset, length, true, false, true, true);
        return groupBatches(context, elements);
    }

    /**
     * A batch that a task sends whole although it sends the others statement by statement: the server goes on after most
     * errors in it, which the task has to say.
     */
    static final class WholeBatch extends SQLQuery {

        private WholeBatch(@NotNull SQLQuery batch) {
            super(batch.getDataSource(), batch.getText(), batch);
        }
    }

    /**
     * What an SQL script task sends, one element after the other: the statements, so that an error stops the ones after it
     * and each is checked on its own. Only a batch that declares a variable is one element ({@link WholeBatch}), as the
     * variable ends with what is sent. {@code GO n} repeats the elements of its batch.
     */
    @NotNull
    public static List<SQLScriptElement> extractTaskQueries(@NotNull DBPDataSource dataSource, @NotNull String text) {
        SQLParserContext context = createParserContext(dataSource, text);
        if (context.getSyntaxManager().getBatchDelimiters().length == 0) {
            return extractQueries(context, 0, text.length());
        }
        List<SQLScriptElement> result = new ArrayList<>();
        int batchStart = 0;
        for (SQLScriptElement element : SQLScriptParser.extractScriptQueries(context, 0, text.length(), true, false, true, true)) {
            if (element instanceof SQLBatchDelimiterElement delimiter) {
                joinDeclaringBatch(context, result, batchStart);
                List<SQLScriptElement> batch = List.copyOf(result.subList(batchStart, result.size()));
                for (int i = getRepeatCount(delimiter); i > 1; i--) {
                    result.addAll(batch);
                }
                batchStart = result.size();
            } else if (element instanceof SQLQuery) {
                result.add(element);
            } else {
                // Control command: runs once, between the batches before and after it
                joinDeclaringBatch(context, result, batchStart);
                result.add(element);
                batchStart = result.size();
            }
        }
        joinDeclaringBatch(context, result, batchStart);
        return result;
    }

    /**
     * Joins the queries from {@code batchStart} on if one of them declares a variable. Not with a procedure, a function or a
     * trigger: its definition has to be the first statement of what is sent, and the variables in it are its own.
     */
    private static void joinDeclaringBatch(@NotNull SQLParserContext context, @NotNull List<SQLScriptElement> elements, int batchStart) {
        List<SQLScriptElement> batch = elements.subList(batchStart, elements.size());
        if (batch.isEmpty()) {
            return;
        }
        SQLQuery whole = mergeQueries(context, batch.stream().map(SQLQuery.class::cast).toList());
        if (declaresVariable(context, whole.getText())
            && !SQLScriptParser.hasModuleDefinition(context, whole.getOffset(), whole.getOffset() + whole.getLength())) {
            batch.clear();
            elements.add(new WholeBatch(whole));
        }
    }

    // DECLARE @name, but not DECLARE name CURSOR: such a cursor stays open for the next batch
    private static boolean declaresVariable(@NotNull SQLParserContext context, @NotNull String text) {
        DBPDataSource dataSource = context.getDataSource();
        if (dataSource == null || !DECLARE_PATTERN.matcher(text).find()) {
            return false;
        }
        List<SQLReadOnlyCheck.CodeToken> tokens = SQLReadOnlyCheck.getCodeTokens(dataSource, context.getSyntaxManager(), text);
        for (int i = 1; i < tokens.size(); i++) {
            SQLReadOnlyCheck.CodeToken word = tokens.get(i - 1);
            SQLReadOnlyCheck.CodeToken name = tokens.get(i);
            if (word.name() && !word.quoted() && word.text().equalsIgnoreCase(KEYWORD_DECLARE)
                && name.name() && !name.quoted() && name.text().startsWith("@")) { //$NON-NLS-1$
                return true;
            }
        }
        return false;
    }

    /**
     * Refuses a script that gave no element to run although it has more than spaces, comments and delimiters.
     */
    public static void checkStatementsFound(
        @NotNull DBPDataSource dataSource,
        @NotNull String text,
        @NotNull List<SQLScriptElement> elements
    ) throws DBException {
        if (!elements.isEmpty()) {
            return;
        }
        SQLParserContext context = createParserContext(dataSource, text);
        TPRuleBasedScanner scanner = context.getScanner();
        scanner.setRange(context.getDocument(), 0, text.length());
        for (TPToken token = scanner.nextToken(); !token.isEOF(); token = scanner.nextToken()) {
            Object type = token instanceof TPTokenDefault defaultToken ? defaultToken.getData() : null;
            if (!token.isWhitespace() && type != SQLTokenType.T_COMMENT && type != SQLTokenType.T_DELIMITER
                && type != SQLTokenType.T_SET_DELIMITER) {
                throw new DBException(ModelSQLMessages.model_sql_exec_no_statement);
            }
        }
    }

    /**
     * Merges the queries between batch delimiters into one query each. The delimiters themselves are dropped
     * (the engine only executes queries and control commands); a delimiter with a repeat count ({@code GO 2})
     * repeats its batch. Empty batches (leading or consecutive delimiters) produce nothing.
     *
     * @param elements elements extracted with {@code includeBatchDelimiterElements = true}
     */
    @NotNull
    public static List<SQLScriptElement> groupBatches(@NotNull SQLParserContext context, @NotNull List<SQLScriptElement> elements) {
        List<SQLScriptElement> result = new ArrayList<>();
        List<SQLQuery> batch = new ArrayList<>();
        for (SQLScriptElement element : elements) {
            if (element instanceof SQLBatchDelimiterElement delimiter) {
                addBatch(context, batch, getRepeatCount(delimiter), result);
            } else if (element instanceof SQLQuery query) {
                batch.add(query);
            } else {
                // Control command: runs on its own, between the batches before and after it
                addBatch(context, batch, 1, result);
                result.add(element);
            }
        }
        addBatch(context, batch, 1, result);
        return result;
    }

    private static void addBatch(
        @NotNull SQLParserContext context,
        @NotNull List<SQLQuery> batch,
        int repeatCount,
        @NotNull List<SQLScriptElement> result
    ) {
        if (batch.isEmpty()) {
            return;
        }
        SQLQuery query = mergeQueries(context, batch);
        for (int i = 0; i < repeatCount; i++) {
            result.add(query);
        }
        batch.clear();
    }

    @NotNull
    private static SQLQuery mergeQueries(@NotNull SQLParserContext context, @NotNull List<SQLQuery> queries) {
        if (queries.size() == 1) {
            return queries.getFirst();
        }
        // The original text from the first statement to the end of the last one, with the delimiters and
        // comments between the statements, exactly as SSMS sends it
        int start = queries.getFirst().getOffset();
        SQLQuery last = queries.getLast();
        int end = last.getOffset() + last.getLength();
        String text;
        try {
            text = context.getDocument().get(start, end - start);
        } catch (BadLocationException e) {
            throw new IllegalStateException("Batch range " + start + ".." + end + " is outside of the script", e);
        }
        SQLQuery query = new SQLQuery(context.getDataSource(), text, start, end - start);
        query.setParameters(SQLScriptParser.parseParametersAndVariables(context, start, end - start));
        return query;
    }

    private static int getRepeatCount(@NotNull SQLBatchDelimiterElement delimiter) {
        Matcher matcher = REPEAT_COUNT_PATTERN.matcher(delimiter.getText().trim());
        if (matcher.matches()) {
            try {
                return Math.max(1, Integer.parseInt(matcher.group(1)));
            } catch (NumberFormatException e) {
                // Too large: run once rather than fail
                return 1;
            }
        }
        return 1;
    }

    /**
     * Parser context like the one of the SWT SQL editor (SQLEditorBase): syntax and rules of the data source's
     * dialect and connection settings, and the SQL partitioner that the parser uses to skip comments and strings.
     * Also used by the Swing editor's code completion, which needs the partitions (comments, strings) and the
     * statement at the caret.
     */
    @NotNull
    public static SQLParserContext createParserContext(@NotNull DBPDataSource dataSource, @NotNull String text) {
        return createParserContext(dataSource.getContainer(), dataSource, dataSource.getSQLDialect(), text);
    }

    @NotNull
    private static SQLParserContext createParserContext(
        @Nullable DBPDataSourceContainer container,
        @Nullable DBPDataSource dataSource,
        @NotNull SQLDialect dialect,
        @NotNull String text
    ) {
        DBPPreferenceStore preferences = container != null ? container.getPreferenceStore() : DBWorkbench.getPlatform().getPreferenceStore();
        SQLSyntaxManager syntaxManager = new SQLSyntaxManager();
        syntaxManager.init(dialect, preferences);
        SQLRuleManager ruleManager = new SQLRuleManager(syntaxManager);
        ruleManager.loadRules(container, false);

        Document document = new Document(text);
        FastPartitioner partitioner = new FastPartitioner(
            new SQLPartitionScanner(dataSource, dialect, ruleManager),
            SQLParserPartitions.SQL_CONTENT_TYPES
        );
        partitioner.connect(document);
        document.setDocumentPartitioner(SQLParserPartitions.SQL_PARTITIONING, partitioner);

        // The one with the connection finds the dialect without a data source
        SQLParserContext context = dataSource != null ? new SQLParserContext(dataSource, syntaxManager, ruleManager, document)
            : new SQLParserContext(container, syntaxManager, ruleManager, document);
        context.setPreferenceStore(preferences);
        return context;
    }
}
