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
package com.seizia.chromite.ext.oracle.sql;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.sql.parser.rules.SQLSlashLineRule;
import com.seizia.chromite.model.sql.parser.tokens.SQLTokenType;
import com.seizia.chromite.model.text.parser.*;

/**
* Oracle dialect rules
*
* 변경 이력:
* - 2026-11-11 Chromite: SQL*Plus 명령 줄과 {@code /}만 있는 줄({@link OracleSqlPlusRule}) (앱 변경 #46, docs/chromite/oracle-sqlplus-commands.md)
* - 2026-11-12 Chromite: {@code /}만 있는 줄은 Altibase와 함께 쓰는 {@link SQLSlashLineRule}로 (앱 변경 #80)
* - 2026-12-27 Chromite: {@code nq'[..]'}도 문자열로 읽음. 그 안의 따옴표 뒤 {@code ;}에서 문장이 나뉘었다 (작업 877, docs/chromite/model-fixes.md
*   "SQL 포맷터와 방언의 문자열")
*/
public class OracleDialectRules implements TPRuleProvider {

    @NotNull
    @Override
    public TPRule[] extendRules(@Nullable DBPDataSourceContainer dataSource, @NotNull RulePosition position) {
        if (position == RulePosition.INITIAL || position == RulePosition.PARTITION) {
            return new TPRule[]{ new QStringRule() };
        }
        if (position == RulePosition.CONTROL) {
            return new TPRule[]{ new SQLSlashLineRule(), new OracleSqlPlusRule() };
        }
        return new TPRule[0];
    }

    private static class QStringRule implements TPPredicateRule {

        private final TPToken stringToken;
        private int quoteStartChar = -1;

        QStringRule() {
            stringToken = new TPTokenDefault(SQLTokenType.T_STRING);
        }

        private TPToken doEvaluate(TPCharacterScanner scanner, boolean resume) {
            int c = resume ? 'q' : scanner.read();
            boolean national = !resume && (c == 'N' || c == 'n');
            if (national) {
                c = scanner.read();
            }
            if (c == 'Q' || c == 'q') {
                c = resume ? '\'' : scanner.read();
                if (c == '\'') {
                    boolean quoteCharRead = false;
                    boolean quoteCharNeedsToBeUnread = false;
                    if (resume && quoteStartChar != -1) {
                        quoteCharRead = true;
                    }
                    if (!quoteCharRead) {
                        quoteStartChar = scanner.read();
                        quoteCharNeedsToBeUnread = true;
                    }

                    if (!Character.isLetterOrDigit(quoteStartChar)) {
                        // Probably a Q-string
                        char quoteEndChar = getQuoteEndChar((char) quoteStartChar);

                        if (tryReadQString(scanner, quoteEndChar)) {
                            return stringToken;
                        }
                        if (quoteCharNeedsToBeUnread) {
                            scanner.unread();
                        }
                    } else {
                        quoteStartChar = -1;
                        scanner.unread();
                    }
                }
                if (!resume) {
                    scanner.unread();
                }
            }
            if (!resume) {
                scanner.unread();
            }
            if (national) {
                scanner.unread();
            }
            return TPTokenAbstract.UNDEFINED;
        }

        private boolean tryReadQString(TPCharacterScanner scanner, char quoteEndChar) {
            int charsRead = 0;
            int prevChar = -1, currChar = -1;
            boolean isEndOfLiteral, isEndOfText;
            do {
                prevChar = currChar;
                currChar = scanner.read();
                charsRead++;
                isEndOfLiteral = prevChar == quoteEndChar && currChar == '\'';
                isEndOfText = currChar == TPCharacterScanner.EOF;
            } while (!isEndOfLiteral && !isEndOfText);

            if (isEndOfText) {
                for (int i = 0; i < charsRead; i++) {
                    scanner.unread();
                }
            }
            return isEndOfLiteral;
        }

        private static char getQuoteEndChar(char startChar) {
            switch (startChar) {
                case '<': return '>';
                case '(': return ')';
                case '[': return ']';
                case '{': return '}';
                default: return startChar;
            }
        }

        @Override
        public TPToken getSuccessToken() {
            return stringToken;
        }

        @Override
        public TPToken evaluate(TPCharacterScanner scanner) {
            return doEvaluate(scanner, false);
        }

        @Override
        public TPToken evaluate(TPCharacterScanner scanner, boolean resume) {
            return doEvaluate(scanner, resume);
        }
    }

}
