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
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLQueryType;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.sql.parser.SQLParserContext;
import com.seizia.chromite.model.sql.parser.SQLScriptParser;
import com.seizia.chromite.model.sql.parser.tokens.SQLTokenType;
import com.seizia.chromite.model.text.parser.TPRuleBasedScanner;
import com.seizia.chromite.model.text.parser.TPToken;
import com.seizia.chromite.model.text.parser.TPTokenDefault;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Which statements of a text that ran on a session may have ended the session's transaction.
 * <p>
 * 설계(docs/chromite/transactions.md "보낸 텍스트 안의 끝"): 트랜잭션을 물어볼 수 없는 DB에서 앱의 기록은 문장이 트랜잭션을 끝냈는지를
 * 보낸 텍스트로만 안다. 쿼리 창은 자기 문장의 분류({@link SQLQuery#getType()})로 알지만, 스크립트 작업과 Chromite Agent가 보낸 텍스트는
 * 그 분류를 지나지 않는다. 그래서 문맥의 실행 끝({@code JDBCExecutionContext.statementExecuteEnded})이 어느 경로의 텍스트든 여기서 읽는다.
 * 텍스트는 쿼리 창과 같은 분리기({@link SQLScriptParser})로 문장으로 나누고, 각 문장의 첫 낱말은 방언의 토크나이저로 읽어 주석과 문자열을
 * 건너뛴다. 끝일 수 있는 낱말(COMMIT, 그 동의어 END, ROLLBACK)로 시작하는 문장이 하나라도 있으면 "끝냈을 수 있다"이고, 텍스트가 그 문장
 * 하나뿐이고 쿼리 창의 분류도 COMMIT이나 ROLLBACK일 때만 "확실히 끝냈다"이다. 여러 문장 중 어디까지 실행됐는지, 프로시저 안에서 무엇이
 * 끝났는지는 텍스트로 알 수 없으므로 확실하지 않다.
 * <p>
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 352, docs/chromite/transactions.md "보낸 텍스트 안의 끝")
 */
public final class SQLTransactionEnds {

    /**
     * What a text that ran may have done to the session's transaction.
     *
     * @param mayEnd        a statement of the text begins with COMMIT, END or ROLLBACK (ROLLBACK TO SAVEPOINT included)
     * @param onlyCommits   every such statement begins with COMMIT or END
     * @param certainCommit for a text of one statement that the query window classifies as COMMIT ({@code true}) or
     *                      ROLLBACK ({@code false}); null for any other text
     */
    public record Reading(boolean mayEnd, boolean onlyCommits, @Nullable Boolean certainCommit) {
    }

    public static final Reading NONE = new Reading(false, false, null);

    // COMMIT and its synonym END (SQLite, PostgreSQL)
    private static final Set<String> COMMIT_WORDS = Set.of(SQLConstants.KEYWORD_COMMIT, SQLConstants.BLOCK_END);
    private static final List<String> END_WORDS = List.of(SQLConstants.KEYWORD_COMMIT, SQLConstants.BLOCK_END,
        SQLConstants.KEYWORD_ROLLBACK);

    private SQLTransactionEnds() {
    }

    /**
     * Reads the text the driver was given. A text in which none of the words stands at all is not split: this runs after
     * every statement (a data load runs one per row).
     */
    @NotNull
    public static Reading read(@NotNull DBPDataSource dataSource, @NotNull String text) {
        if (!containsEndWord(text)) {
            return NONE;
        }
        int statements = 0;
        boolean mayEnd = false;
        boolean onlyCommits = true;
        String ending = null;
        for (SQLScriptElement element : SQLScriptParser.parseScript(dataSource, text)) {
            String statement = element.getText();
            String word = firstWord(dataSource, statement);
            if (word == null) {
                // Only comments
                continue;
            }
            statements++;
            if (COMMIT_WORDS.contains(word)) {
                mayEnd = true;
                ending = statement;
            } else if (SQLConstants.KEYWORD_ROLLBACK.equals(word)) {
                mayEnd = true;
                onlyCommits = false;
                ending = statement;
            }
        }
        if (!mayEnd) {
            return NONE;
        }
        Boolean certainCommit = null;
        if (statements == 1) {
            SQLQueryType type = new SQLQuery(dataSource, ending).getType();
            if (type == SQLQueryType.COMMIT) {
                certainCommit = Boolean.TRUE;
            } else if (type == SQLQueryType.ROLLBACK) {
                certainCommit = Boolean.FALSE;
            }
        }
        return new Reading(true, onlyCommits, certainCommit);
    }

    // Whether one of the words stands in the text as a word of its own (in a comment or a string too): without one, no
    // statement can begin with it
    private static boolean containsEndWord(@NotNull String text) {
        for (String word : END_WORDS) {
            int length = word.length();
            for (int i = 0; i + length <= text.length(); i++) {
                if (text.regionMatches(true, i, word, 0, length)
                    && (i == 0 || !isWordChar(text.charAt(i - 1)))
                    && (i + length == text.length() || !isWordChar(text.charAt(i + length)))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    // The statement's first word in upper case as the dialect's tokenizer reads it (comments and whitespace skipped), or
    // null when the statement has none
    @Nullable
    private static String firstWord(@NotNull DBPDataSource dataSource, @NotNull String statement) {
        SQLParserContext context = SQLScriptBatches.createParserContext(dataSource, statement);
        TPRuleBasedScanner scanner = context.getScanner();
        scanner.setRange(context.getDocument(), 0, statement.length());
        for (TPToken token = scanner.nextToken(); !token.isEOF(); token = scanner.nextToken()) {
            if (token.isWhitespace()) {
                continue;
            }
            if (token instanceof TPTokenDefault typed && typed.getData() == SQLTokenType.T_COMMENT) {
                continue;
            }
            int start = scanner.getTokenOffset();
            int end = start;
            while (end < statement.length() && Character.isLetter(statement.charAt(end))) {
                end++;
            }
            return statement.substring(start, end).toUpperCase(Locale.ENGLISH);
        }
        return null;
    }
}
