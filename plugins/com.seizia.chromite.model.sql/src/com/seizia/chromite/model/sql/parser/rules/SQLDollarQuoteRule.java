/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
package com.seizia.chromite.model.sql.parser.rules;

import com.seizia.chromite.model.sql.parser.tokens.SQLBlockToggleToken;
import com.seizia.chromite.model.sql.parser.tokens.SQLTokenType;
import com.seizia.chromite.model.text.parser.*;

/**
 * See <a href="https://www.postgresql.org/docs/current/sql-syntax-lexical.html#SQL-SYNTAX-DOLLAR-QUOTING">documentation</a>
 *
 * 설계: 따옴표를 코드 블록으로 읽을 때(문자열로 다 먹지 않을 때) 여는 꼬리표는 블록 토글 토큰이고 본문의 토큰은 다른 규칙이 읽는다. 그래도 본문은
 * 서버에게 문자열이라 그 안의 주석·문자열·낱말은 닫는 꼬리표를 감추지 못한다. 그래서 여는 꼬리표에서 같은 꼬리표를 찾아 스캐너에 본문 끝으로
 * 알리고({@link TPRuleBasedScanner#enterQuotedBody}), 스캔이 그 끝에 닿으면 거기 있는 꼬리표를 닫는 토글로 돌려준다. 닫는 꼬리표가 없으면 맨 바깥에서는
 * 전처럼 토글만 돌려주고(쓰는 중인 본문), 다른 본문 안에서는 그 본문의 글자로 둔다.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 코드 블록 본문의 끝을 스캐너에 알림. 본문 안 {@code --} 주석이 같은 줄의 닫는 꼬리표를 먹어 뒤 문장이 한 문장으로
 *   합쳐졌다(결함 522, docs/chromite/swing-query-commands.md "PostgreSQL 스크립트 나누기")
 */
public class SQLDollarQuoteRule implements TPPredicateRule {

    private final boolean partitionRule;
    private final boolean allowNamedQuotes;
    private final boolean fullyConsumeNamed;
    private final boolean fullyConsumeUnnamed;
    private final TPToken stringToken;
    private final TPToken delimiterToken;

    /**
     * Dollar quoting rule constructor
     * @param partitionRule       whether this rule is a partition rule or not
     * @param allowNamedQuotes    whether this rule supports named quotes ({@code $named$}) or not
     * @param fullyConsumeNamed   whether this rule should stop after consuming named quote
     *                            or continue until matching the closing one, treating everything between as a string
     * @param fullyConsumeUnnamed same as {@code fullyConsumeNamed}, but for unnamed quotes
     */
    public SQLDollarQuoteRule(boolean partitionRule, boolean allowNamedQuotes, boolean fullyConsumeNamed, boolean fullyConsumeUnnamed) {
        this.partitionRule = partitionRule;
        this.allowNamedQuotes = allowNamedQuotes;
        this.fullyConsumeNamed = fullyConsumeNamed || partitionRule;
        this.fullyConsumeUnnamed = fullyConsumeUnnamed || partitionRule;

        this.stringToken = new TPTokenDefault(SQLTokenType.T_STRING);
        this.delimiterToken = new SQLBlockToggleToken();
    }

    @Override
    public TPToken getSuccessToken() {
        return stringToken;
    }

    @Override
    public TPToken evaluate(TPCharacterScanner scanner) {
        return evaluate(scanner, false);
    }

    @Override
    public TPToken evaluate(TPCharacterScanner scanner, boolean resume) {
        String start = this.tryReadDollarQuote(scanner);
        if (start != null) {
            if ((start.length() == 2 && this.fullyConsumeUnnamed) || (start.length() > 2 && this.fullyConsumeNamed)) {
                int c = scanner.read();
                int captured = 1;
                while (c != TPCharacterScanner.EOF) {
                    if (c == '$') {
                        scanner.unread();
                        captured--;
                        String end = this.tryReadDollarQuote(scanner);
                        if (end != null) {
                            if (end.equals(start)) {
                                return this.stringToken;
                            } else {
                                // unread ending quote in case it is the real ending
                                scanner.unread();
                                captured += end.length() - 1;
                            }
                        } else {
                            scanner.read();
                            captured++;
                        }
                    }
                    c = scanner.read();
                    captured++;
                }
                unread(scanner, captured + start.length());
            } else {
                if (!this.partitionRule) {
                    if (scanner instanceof TPRuleBasedScanner ruleScanner && !ruleScanner.isQuotedBodyEnd()) {
                        // An opening tag: the body ends at the same tag, wherever it is
                        int bodyLength = findBodyLength(scanner, start);
                        if (bodyLength >= 0) {
                            ruleScanner.enterQuotedBody(bodyLength);
                        } else if (ruleScanner.isInQuotedBody()) {
                            // A tag in a body that is not closed before the body ends is text of that body: a toggle here
                            // would leave a block open past the body's own closing tag
                            unread(scanner, start.length());
                            return TPTokenAbstract.UNDEFINED;
                        }
                    }
                    return this.delimiterToken;
                }
            }
        }

        return TPTokenAbstract.UNDEFINED;
    }

    /**
     * The number of characters from the scanner's position to the next {@code tag}, or -1 if there is none. The scanner
     * stays where it was.
     */
    private int findBodyLength(TPCharacterScanner scanner, String tag) {
        int length = 0;
        for (; ; ) {
            int c = scanner.read();
            if (c == TPCharacterScanner.EOF) {
                unread(scanner, length + 1);
                return -1;
            }
            if (c == '$') {
                scanner.unread();
                String quote = this.tryReadDollarQuote(scanner);
                if (quote != null) {
                    unread(scanner, quote.length());
                    if (quote.equals(tag)) {
                        unread(scanner, length);
                        return length;
                    }
                }
                // Not the tag: its last '$' may start the tag, so go on after this '$' only
                scanner.read();
            }
            length++;
        }
    }

    private String tryReadDollarQuote(TPCharacterScanner scanner) {
        int totalRead = 0;
        int c = scanner.read();
        totalRead++;

        if (c == '$') {
            if (this.allowNamedQuotes) {
                StringBuilder qname = new StringBuilder();
                do {
                    qname.append((char) c);
                    c = scanner.read();
                    totalRead++;
                    if (c == '$') {
                        qname.append((char) c);
                        return qname.toString();
                    }
                } while (c != TPCharacterScanner.EOF && (Character.isLetterOrDigit(c) || c == '_'));
            } else {
                c = scanner.read();
                totalRead++;
                if (c == '$') {
                    return  "$$";
                }
            }
        }

        unread(scanner, totalRead);
        return null;
    }

    private static void unread(TPCharacterScanner scanner, int totalRead) {
        while (totalRead-- > 0) {
            scanner.unread();
        }
    }

}
