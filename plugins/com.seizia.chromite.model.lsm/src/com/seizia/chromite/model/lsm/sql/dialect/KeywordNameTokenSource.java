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
import org.antlr.v4.runtime.CharStream;
import org.antlr.v4.runtime.Lexer;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.TokenFactory;
import org.antlr.v4.runtime.TokenSource;
import org.antlr.v4.runtime.WritableToken;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Set;

/**
 * Gives the parser the words that end or start a statement as identifiers where they are names: {@code END} and
 * {@code INSERT} of a column ({@code SELECT start, end FROM t}, {@code t.end}) and the privileges of a {@code GRANT}.
 * <p>
 * 설계: 문법은 {@code ;} 없이 이어진 문장을 {@code END}, {@code INSERT}, {@code SELECT} 같은 낱말에서 끊는다. 이 낱말은 이름이기도 한데 문법은
 * 앞뒤를 보고 고르지 못한다. 미리 읽는 동안에는 술어를 계산하지 않아, 끝까지 읽어 보고 나서 고르기 때문이다. 그래서 파서에 주기 전에
 * 앞뒤 토큰으로 정한다. 어휘 분석기는 스크립트를 문장으로 나누는 데도 쓰므로 고치지 않고 파서 쪽에만 끼운다.
 * <p>
 * 이름인지 알 수 없으면 키워드로 둔다.
 * <p>
 * 변경 이력:
 * - 2026-12-29 새로 만듦 (작업 1250, docs/chromite/swing-sql-completion.md "세미콜론 없이 이어진 문장")
 */
class KeywordNameTokenSource implements TokenSource {

    // A block does not go on with these, so an END before them is a name or the end of a CASE
    private static final Set<Integer> AFTER_NAME = Set.of(
        SQLStandardLexer.Comma, SQLStandardLexer.RightParen, SQLStandardLexer.Period, SQLStandardLexer.FROM, SQLStandardLexer.AS,
        SQLStandardLexer.EqualsOperator, SQLStandardLexer.NotEqualsOperator, SQLStandardLexer.LessThanOperator,
        SQLStandardLexer.LessThanOrEqualsOperator, SQLStandardLexer.GreaterThanOperator, SQLStandardLexer.GreaterThanOrEqualsOperator,
        SQLStandardLexer.PlusSign, SQLStandardLexer.MinusSign, SQLStandardLexer.Asterisk, SQLStandardLexer.Solidus,
        SQLStandardLexer.ConcatenationOperator, SQLStandardLexer.IS, SQLStandardLexer.IN, SQLStandardLexer.LIKE,
        SQLStandardLexer.BETWEEN, SQLStandardLexer.AND, SQLStandardLexer.OR, SQLStandardLexer.ASC, SQLStandardLexer.DESC
    );

    // An operand or a name follows these. Only on the same line: a statement can be unfinished before the END of its block
    private static final Set<Integer> BEFORE_NAME = Set.of(
        SQLStandardLexer.Comma, SQLStandardLexer.LeftParen, SQLStandardLexer.AS, SQLStandardLexer.SELECT, SQLStandardLexer.BY,
        SQLStandardLexer.WHERE, SQLStandardLexer.ON, SQLStandardLexer.AND, SQLStandardLexer.OR, SQLStandardLexer.NOT,
        SQLStandardLexer.SET, SQLStandardLexer.EqualsOperator, SQLStandardLexer.NotEqualsOperator,
        SQLStandardLexer.LessThanOperator, SQLStandardLexer.LessThanOrEqualsOperator, SQLStandardLexer.GreaterThanOperator,
        SQLStandardLexer.GreaterThanOrEqualsOperator, SQLStandardLexer.PlusSign, SQLStandardLexer.MinusSign,
        SQLStandardLexer.Asterisk, SQLStandardLexer.Solidus, SQLStandardLexer.ConcatenationOperator
    );

    // What follows the END of a block: the kind of the block, or the rest of the block around it
    private static final Set<Integer> AFTER_BLOCK_END = Set.of(
        Token.EOF, SQLStandardLexer.Semicolon, SQLStandardLexer.IF, SQLStandardLexer.CASE, SQLStandardLexer.LOOP,
        SQLStandardLexer.WHILE, SQLStandardLexer.FOR, SQLStandardLexer.REPEAT, SQLStandardLexer.TRY, SQLStandardLexer.CATCH,
        SQLStandardLexer.ELSE, SQLStandardLexer.ELSIF, SQLStandardLexer.ELSEIF, SQLStandardLexer.END
    );

    private static final Set<String> PERMISSION_STATEMENTS = Set.of("GRANT", "REVOKE", "DENY");

    private final Lexer lexer;
    private final Deque<Token> readAhead = new ArrayDeque<>();
    @Nullable
    private Token previous;
    private int openCases;
    private int openParentheses;
    private boolean inPrivileges;

    KeywordNameTokenSource(@NotNull Lexer lexer) {
        this.lexer = lexer;
    }

    @Override
    public Token nextToken() {
        Token token = this.readAhead.isEmpty() ? this.lexer.nextToken() : this.readAhead.poll();
        if (token.getChannel() != Token.DEFAULT_CHANNEL) {
            return token;
        }
        boolean afterPeriod = this.previous != null && this.previous.getType() == SQLStandardLexer.Period
            && this.previous.getStopIndex() + 1 == token.getStartIndex();
        switch (token.getType()) {
            case SQLStandardLexer.INSERT -> {
                if (afterPeriod || isPrivilege()) {
                    makeName(token);
                }
            }
            case SQLStandardLexer.SELECT, SQLStandardLexer.UPDATE, SQLStandardLexer.DELETE -> {
                if (isPrivilege()) {
                    makeName(token);
                }
            }
            case SQLStandardLexer.ON -> this.inPrivileges = false;
            case SQLStandardLexer.Identifier -> {
                if (!afterPeriod && PERMISSION_STATEMENTS.contains(token.getText().toUpperCase(Locale.ROOT))) {
                    this.inPrivileges = true;
                }
            }
            case SQLStandardLexer.END -> {
                if (afterPeriod) {
                    makeName(token);
                } else if (this.openCases > 0) {
                    this.openCases--;
                } else if (isName(token)) {
                    makeName(token);
                }
            }
            case SQLStandardLexer.CASE -> {
                if (!afterPeriod && (this.previous == null || this.previous.getType() != SQLStandardLexer.END)) {
                    this.openCases++;
                }
            }
            case SQLStandardLexer.LeftParen -> this.openParentheses++;
            case SQLStandardLexer.RightParen -> this.openParentheses = Math.max(0, this.openParentheses - 1);
            case SQLStandardLexer.Semicolon -> {
                this.openCases = 0;
                this.openParentheses = 0;
                this.inPrivileges = false;
            }
            default -> {
            }
        }
        this.previous = token;
        return token;
    }

    /**
     * Whether the word is one of the privileges of a GRANT, and not the start of the next statement.
     */
    private boolean isPrivilege() {
        if (!this.inPrivileges) {
            return false;
        }
        int next = peek().getType();
        return next == SQLStandardLexer.Comma || next == SQLStandardLexer.ON || next == SQLStandardLexer.LeftParen;
    }

    private boolean isName(@NotNull Token end) {
        Token next = peek();
        if (AFTER_NAME.contains(next.getType())) {
            return true;
        }
        if (this.previous == null) {
            return false;
        }
        if (this.previous.getLine() == end.getLine() && BEFORE_NAME.contains(this.previous.getType())) {
            return true;
        }
        // A column of a definition on a line of its own: "end date"
        return this.openParentheses > 0 && next.getLine() == end.getLine() && !AFTER_BLOCK_END.contains(next.getType());
    }

    /**
     * The next token the parser will see.
     */
    @NotNull
    private Token peek() {
        for (Token token : this.readAhead) {
            if (token.getChannel() == Token.DEFAULT_CHANNEL) {
                return token;
            }
        }
        Token token;
        do {
            token = this.lexer.nextToken();
            this.readAhead.add(token);
        } while (token.getChannel() != Token.DEFAULT_CHANNEL);
        return token;
    }

    private static void makeName(@NotNull Token token) {
        ((WritableToken) token).setType(SQLStandardLexer.Identifier);
    }

    @Override
    public int getLine() {
        return this.lexer.getLine();
    }

    @Override
    public int getCharPositionInLine() {
        return this.lexer.getCharPositionInLine();
    }

    @Override
    public CharStream getInputStream() {
        return this.lexer.getInputStream();
    }

    @Override
    public String getSourceName() {
        return this.lexer.getSourceName();
    }

    @Override
    public void setTokenFactory(@NotNull TokenFactory<?> factory) {
        this.lexer.setTokenFactory(factory);
    }

    @Override
    public TokenFactory<?> getTokenFactory() {
        return this.lexer.getTokenFactory();
    }
}
