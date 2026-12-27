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
package com.seizia.chromite.model.ai.tools;

import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.sql.SQLPartitionScanner;
import com.seizia.chromite.model.sql.SQLSyntaxManager;
import com.seizia.chromite.model.sql.exec.SQLReadOnlyCheck;
import com.seizia.chromite.model.sql.parser.SQLParserPartitions;
import com.seizia.chromite.model.sql.parser.SQLRuleManager;
import org.eclipse.jface.text.Document;
import org.eclipse.jface.text.rules.IToken;
import org.jkiss.code.NotNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Replaces the literal values in statements the server recorded, before a tool sends them to the AI provider or an MCP client.
 *
 * 설계: 서버가 모아 둔 문장(느린 쿼리, 세션의 마지막 문장, 교착 상태, 캐시된 계획)은 사용자가 Agent에게 준 글이 아니고, 값에는 고객 번호와 이름이 들어
 * 있다. 원인을 찾는 데는 문장의 모양이면 된다.
 * <ul>
 *     <li>어디가 문자열, 따옴표 이름, 주석인지는 쿼리 창과 같은 방언의 스캐너({@link SQLPartitionScanner})가 정한다. 여기는 그 사이의 숫자만 찾는다.
 *     정규식을 따로 두면 방언마다 다른 따옴표(q'[..]', $$..$$, E'..')에서 값이 남는다.</li>
 *     <li>문자열은 {@code '?'}, 숫자는 {@code ?}로 바꾼다. 문자 열을 숫자나 {@code N'..'}과 비교해 인덱스를 못 쓰는 것이 보여야 하기 때문이다.</li>
 *     <li>주석은 남기고 그 안도 같은 방법으로 읽는다. 힌트와 앱이 붙인 이름이 있고, 주석으로 막은 조건에도 값이 있다.</li>
 *     <li>끝나지 않은 문자열(서버나 도구가 자른 글)은 끝까지 값으로 본다.</li>
 * </ul>
 * 만들 때 규칙을 한 번 읽고 여러 문장에 쓴다. 한 스레드에서만 쓴다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 899, docs/chromite/ai-agent.md "서버가 모아 둔 문장의 값 가리기")
 */
final class StatementLiterals {

    static final String NOTE = "Values in the statements of this answer were replaced before it left Chromite: '?' stands for a text, ? for a number. " +
        "Do not guess them; if a value matters, ask the user";

    private static final String STRING = "'?'"; //$NON-NLS-1$
    private static final char NUMBER = '?';
    // A comment in a comment in a comment: what is deeper is replaced whole
    private static final int MAX_DEPTH = 3;

    @NotNull
    private final SQLPartitionScanner scanner;
    // "..." is a string there unless the session sets ANSI_QUOTES; the scanner always gives it as a quoted name
    private final boolean doubleQuotedStrings;
    // $1 is a parameter there; on SQL Server it is an amount of money
    private final boolean dollarParameters;
    // :1 is a parameter there
    private final boolean colonParameters;
    private boolean replaced;

    StatementLiterals(@NotNull DBPDataSource dataSource, @NotNull DbFamily family) {
        SQLSyntaxManager syntaxManager = SQLReadOnlyCheck.createSyntaxManager(dataSource);
        SQLRuleManager ruleManager = new SQLRuleManager(syntaxManager);
        ruleManager.loadRules(dataSource, true);
        scanner = new SQLPartitionScanner(dataSource, syntaxManager.getDialect(), ruleManager);
        doubleQuotedStrings = family == DbFamily.MYSQL || family == DbFamily.MARIADB;
        dollarParameters = family != DbFamily.SQLSERVER;
        colonParameters = family == DbFamily.ORACLE;
    }

    /**
     * Whether a value was replaced since this was made.
     */
    boolean isReplaced() {
        return replaced;
    }

    /**
     * The statement without its literal values.
     */
    @NotNull
    String replace(@NotNull String sql) {
        StringBuilder result = new StringBuilder(sql.length());
        replace(sql, 0, result);
        return result.toString();
    }

    private void replace(@NotNull String text, int depth, @NotNull StringBuilder result) {
        // The scanner is shared with the comments inside, so the parts are collected before any is read
        List<Part> parts = new ArrayList<>();
        scanner.setRange(new Document(text), 0, text.length());
        for (IToken token = scanner.nextToken(); !token.isEOF(); token = scanner.nextToken()) {
            if (token.getData() instanceof String type) {
                int offset = scanner.getTokenOffset();
                parts.add(new Part(type, offset, offset + scanner.getTokenLength()));
            }
        }
        int code = 0;
        int stringEnd = -1;
        for (Part part : parts) {
            boolean comment = part.type().equals(SQLParserPartitions.CONTENT_TYPE_SQL_COMMENT)
                || part.type().equals(SQLParserPartitions.CONTENT_TYPE_SQL_MULTILINE_COMMENT);
            boolean quoted = part.type().equals(SQLParserPartitions.CONTENT_TYPE_SQL_QUOTED);
            if (!comment && !quoted && !part.type().equals(SQLParserPartitions.CONTENT_TYPE_SQL_STRING)) {
                continue;
            }
            replaceNumbers(text, code, part.start(), result);
            code = part.end();
            if (comment) {
                replaceComment(text.substring(part.start(), part.end()), depth, result);
            } else if (quoted && !(doubleQuotedStrings && text.charAt(part.start()) == '"')) {
                result.append(text, part.start(), part.end());
            } else {
                // 'it''s' is two parts
                if (stringEnd != part.start()) {
                    result.append(STRING);
                }
                stringEnd = part.end();
                replaced = true;
            }
        }
        replaceNumbers(text, code, text.length(), result);
    }

    private record Part(@NotNull String type, int start, int end) {
    }

    private void replaceComment(@NotNull String comment, int depth, @NotNull StringBuilder result) {
        int start = 0;
        while (start < comment.length() && "-/*#+!".indexOf(comment.charAt(start)) >= 0) { //$NON-NLS-1$
            start++;
        }
        int end = comment.length() - start >= 2 && comment.endsWith("*/") ? comment.length() - 2 : comment.length(); //$NON-NLS-1$
        result.append(comment, 0, start);
        if (depth < MAX_DEPTH) {
            replace(comment.substring(start, end), depth + 1, result);
        } else if (start < end) {
            result.append(NUMBER);
            replaced = true;
        }
        result.append(comment, end, comment.length());
    }

    // Code between strings, names and comments: every number that is not a part of a word
    private void replaceNumbers(@NotNull String text, int from, int to, @NotNull StringBuilder result) {
        int i = from;
        while (i < to) {
            char c = text.charAt(i);
            int end = i + 1;
            if (isWordStart(c)) {
                while (end < to && isWordPart(text.charAt(end))) {
                    end++;
                }
                result.append(text, i, end);
            } else if (isDigit(c) || c == '.' && end < to && isDigit(text.charAt(end))) {
                end = findNumberEnd(text, i, to);
                if (colonParameters && i > from && text.charAt(i - 1) == ':') {
                    result.append(text, i, end);
                } else {
                    result.append(NUMBER);
                    replaced = true;
                }
            } else {
                result.append(c);
            }
            i = end;
        }
    }

    // 12, 1.5e-3, 0x1F, 10L
    private static int findNumberEnd(@NotNull String text, int start, int to) {
        boolean hexadecimal = text.startsWith("0x", start) || text.startsWith("0X", start); //$NON-NLS-1$ //$NON-NLS-2$
        int end = start + 1;
        while (end < to) {
            char c = text.charAt(end);
            char previous = text.charAt(end - 1);
            boolean exponentSign = (c == '-' || c == '+') && !hexadecimal && (previous == 'e' || previous == 'E')
                && end + 1 < to && isDigit(text.charAt(end + 1));
            boolean fraction = c == '.' && end + 1 < to && isDigit(text.charAt(end + 1));
            if (!exponentSign && !fraction && !Character.isLetterOrDigit(c) && c != '_') {
                break;
            }
            end++;
        }
        return end;
    }

    private boolean isWordStart(char c) {
        return Character.isLetter(c) || c == '_' || c == '@' || c == '#' || c == '$' && dollarParameters;
    }

    private static boolean isWordPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '@' || c == '#' || c == '$';
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }
}
