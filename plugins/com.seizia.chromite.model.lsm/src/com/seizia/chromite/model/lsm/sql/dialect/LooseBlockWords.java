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
package com.seizia.chromite.model.lsm.sql.dialect;

import com.seizia.chromite.model.lsm.sql.impl.syntax.SQLStandardLexer;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.WritableToken;
import org.jkiss.code.NotNull;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Takes the blocks out of a body that cannot be read with them, so that its statements can be read one after another.
 * <p>
 * 설계: 문법은 블록에 읽지 못하는 곳이 하나라도 있으면 본문 전체를 버린다. 쓰고 있는 본문은 {@code IF}의 조건이 끝나지 않았거나 {@code BEGIN}과
 * {@code END}의 짝이 맞지 않을 때가 많다. 문장의 이름을 읽는 데는 블록의 짜임이 필요하지 않으므로, 그런 본문은 첫 {@code BEGIN}만 남기고 블록의 낱말을
 * 문장 사이의 표시로 바꾸어 다시 읽는다. 온전한 본문은 한 번만 읽는다.
 * <p>
 * {@code MERGE}의 {@code WHEN ... THEN}은 블록의 낱말이 아니므로 그대로 둔다.
 * <p>
 * 변경 이력:
 * - 2026-12-30 {@code MERGE}의 {@code WHEN ... THEN} (작업 1277, docs/chromite/swing-sql-completion.md "MERGE 문장")
 * - 2026-12-29 새로 만듦 (작업 1250, docs/chromite/swing-sql-completion.md "세미콜론 없이 이어진 문장")
 */
final class LooseBlockWords {

    private static final Set<Integer> TEXT_STARTS = Set.of(
        SQLStandardLexer.CREATE, SQLStandardLexer.ALTER, SQLStandardLexer.DECLARE, SQLStandardLexer.DO, SQLStandardLexer.BEGIN);

    private static final Set<Integer> BLOCK_WORDS = Set.of(
        SQLStandardLexer.BEGIN, SQLStandardLexer.IF, SQLStandardLexer.ELSIF, SQLStandardLexer.ELSEIF, SQLStandardLexer.WHILE,
        SQLStandardLexer.LOOP, SQLStandardLexer.FOR, SQLStandardLexer.REPEAT, SQLStandardLexer.UNTIL, SQLStandardLexer.EXCEPTION);

    // The words of a block that are also the words of a CASE expression
    private static final Set<Integer> CASE_WORDS = Set.of(
        SQLStandardLexer.CASE, SQLStandardLexer.WHEN, SQLStandardLexer.THEN, SQLStandardLexer.ELSE, SQLStandardLexer.END);

    // Outside brackets none of them stands in a CASE expression
    private static final Set<Integer> STATEMENT_STARTS = Set.of(
        SQLStandardLexer.SELECT, SQLStandardLexer.INSERT, SQLStandardLexer.UPDATE, SQLStandardLexer.DELETE, SQLStandardLexer.Semicolon);

    private final Map<WritableToken, Integer> markedTypes = new LinkedHashMap<>();

    /**
     * Marks the block words of the text. Marks nothing in a text without a block.
     */
    LooseBlockWords(@NotNull CommonTokenStream stream) {
        stream.fill();
        List<Token> tokens = stream.getTokens().stream().filter(token -> token.getChannel() == Token.DEFAULT_CHANNEL).toList();
        if (!TEXT_STARTS.contains(tokens.getFirst().getType())) {
            return;
        }
        int body = 0;
        while (body < tokens.size() && tokens.get(body).getType() != SQLStandardLexer.BEGIN) {
            body++;
        }
        int expressionEnd = body; // the last word of the CASE expression that is passed
        for (int i = body + 1; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            int type = token.getType();
            if (type == SQLStandardLexer.CASE && i > expressionEnd) {
                expressionEnd = Math.max(i - 1, findExpressionEnd(tokens, i));
            } else if (type == SQLStandardLexer.WHEN && i > expressionEnd) {
                expressionEnd = Math.max(i - 1, findBranchCondition(tokens, i));
            }
            // TRY and CATCH belong to the BEGIN or END before them
            boolean blockWord = BLOCK_WORDS.contains(type) || CASE_WORDS.contains(type) && i > expressionEnd ||
                (type == SQLStandardLexer.TRY || type == SQLStandardLexer.CATCH) &&
                    (i == body + 1 || tokens.get(i - 1).getType() == SQLStandardLexer.LooseControlWord);
            if (blockWord) {
                markedTypes.put((WritableToken) token, type);
                ((WritableToken) token).setType(SQLStandardLexer.LooseControlWord);
            }
        }
    }

    /**
     * The END of the CASE expression that starts at the index, or -1 for a CASE statement and for one that is still being typed.
     */
    private static int findExpressionEnd(@NotNull List<Token> tokens, int start) {
        int brackets = 0;
        int cases = 0;
        for (int i = start; i < tokens.size() && brackets >= 0; i++) {
            int type = tokens.get(i).getType();
            if (type == SQLStandardLexer.LeftParen) {
                brackets++;
            } else if (type == SQLStandardLexer.RightParen) {
                brackets--;
            } else if (type == SQLStandardLexer.CASE) {
                cases++;
            } else if (type == SQLStandardLexer.END && --cases == 0) {
                return i;
            } else if (BLOCK_WORDS.contains(type) || brackets == 0 && STATEMENT_STARTS.contains(type)) {
                return -1;
            }
        }
        return -1;
    }

    /**
     * The THEN of the WHEN of a MERGE that stands at the index, or -1 for another WHEN. A condition that is still being typed has no
     * THEN: its WHEN alone is kept then.
     */
    private static int findBranchCondition(@NotNull List<Token> tokens, int start) {
        int matched = start + 1;
        if (tokens.get(matched).getType() == SQLStandardLexer.NOT) {
            matched++;
        }
        if (tokens.get(matched).getType() != SQLStandardLexer.MATCHED) {
            return -1;
        }
        int brackets = 0;
        int cases = 0;
        for (int i = matched + 1; i < tokens.size() && brackets >= 0 && cases >= 0; i++) {
            int type = tokens.get(i).getType();
            if (type == SQLStandardLexer.LeftParen) {
                brackets++;
            } else if (type == SQLStandardLexer.RightParen) {
                brackets--;
            } else if (type == SQLStandardLexer.CASE) {
                cases++;
            } else if (type == SQLStandardLexer.END) {
                cases--;
            } else if (type == SQLStandardLexer.THEN && cases == 0) {
                return i;
            } else if (brackets == 0 && (STATEMENT_STARTS.contains(type) || type == SQLStandardLexer.WHEN && cases == 0)) {
                break;
            }
        }
        return start;
    }

    boolean isEmpty() {
        return markedTypes.isEmpty();
    }

    /**
     * Gives the words their own types back.
     */
    void unmark() {
        markedTypes.forEach(WritableToken::setType);
    }
}
