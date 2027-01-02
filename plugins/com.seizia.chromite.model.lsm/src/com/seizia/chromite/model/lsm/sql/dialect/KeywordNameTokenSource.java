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
import java.util.Map;
import java.util.Set;

/**
 * Gives the parser the words that end or start a statement as identifiers where they are names: {@code END} and
 * {@code INSERT} of a column ({@code SELECT start, end FROM t}, {@code t.end}) and the privileges of a {@code GRANT}.
 * And the other way round: the words of a {@code MERGE} statement that the lexer reads as names ({@code MERGE},
 * {@code MATCHED}, {@code OUTPUT}) as keywords there. The {@code ON} of {@code ON CONFLICT} and the one of
 * {@code ON DUPLICATE KEY} get tokens of their own, and so do the {@code RETURNING} of a statement that changes rows and
 * the bracket of {@code VALUES ()}. Some words in the heading of a T-SQL trigger have tokens of their own as well, and so has the
 * {@code CROSS} or {@code OUTER} before {@code APPLY} and the {@code WITH} a subquery starts with.
 * The parser does not see the colon of {@code :new.a} in an Oracle trigger, so that it reads the row like the one of other databases.
 * <p>
 * 설계: 문법은 {@code ;} 없이 이어진 문장을 {@code END}, {@code INSERT}, {@code SELECT} 같은 낱말에서 끊는다. 이 낱말은 이름이기도 한데 문법은
 * 앞뒤를 보고 고르지 못한다. 미리 읽는 동안에는 술어를 계산하지 않아, 끝까지 읽어 보고 나서 고르기 때문이다. 그래서 파서에 주기 전에
 * 앞뒤 토큰으로 정한다. 어휘 분석기는 스크립트를 문장으로 나누는 데도 쓰므로 고치지 않고 파서 쪽에만 끼운다.
 * <p>
 * 이름인지 알 수 없으면 키워드로 둔다. {@code MERGE}는 반대로, 문장의 시작이 확실하지 않으면 어휘 분석기가 읽은 대로 이름으로 둔다. 이 낱말이
 * 이름인 문장은 전과 같이 읽혀야 하고, 조인 힌트({@code INNER MERGE JOIN})로도 쓰이기 때문이다.
 * <p>
 * 변경 이력:
 * - 2027-01-02 서브쿼리를 여는 {@code WITH} (작업 1446, docs/chromite/swing-sql-completion.md "서브쿼리의 이름")
 * - 2027-01-02 {@code CROSS APPLY}와 {@code OUTER APPLY} (작업 1426, docs/chromite/swing-sql-completion.md "CROSS APPLY와 OUTER APPLY")
 * - 2027-01-02 T-SQL 트리거의 머리 (작업 1417, docs/chromite/swing-sql-completion.md "T-SQL 트리거의 머리")
 * - 2026-12-30 첫 값이 비어 있는 {@code VALUES}의 괄호 (작업 1363, docs/chromite/swing-sql-completion.md "비어 있는 값과 열 목록")
 * - 2026-12-30 Oracle 트리거의 {@code :new}와 {@code :old} (작업 1363, docs/chromite/swing-sql-completion.md "트리거의 NEW와 OLD")
 * - 2026-12-30 {@code INSERT}, {@code UPDATE}, {@code DELETE}의 {@code RETURNING} (작업 1364, docs/chromite/swing-sql-completion.md
 *   "RETURNING과 괄호로 묶은 INSERT의 쿼리")
 * - 2026-12-30 {@code INSERT}의 {@code ON CONFLICT}와 {@code ON DUPLICATE KEY} (작업 1348, docs/chromite/swing-sql-completion.md
 *   "이미 있는 행을 만난 INSERT")
 * - 2026-12-30 {@code MERGE} 문장의 낱말 (작업 1277, docs/chromite/swing-sql-completion.md "MERGE 문장")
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

    private static final String MERGE_WORD = "MERGE";
    private static final String MATCHED_WORD = "MATCHED";
    private static final Set<String> MERGE_TAIL_WORDS = Set.of("OUTPUT", "RETURNING", "OPTION", "LOG");

    // A statement starts after these, whatever it goes on with. A semicolon is not one of them: a declaration can follow it
    private static final Set<Integer> BEFORE_STATEMENT = Set.of(
        SQLStandardLexer.BEGIN, SQLStandardLexer.THEN, SQLStandardLexer.ELSE, SQLStandardLexer.LOOP, SQLStandardLexer.DO
    );

    // What a MERGE goes on with: its table, or a word before the table
    private static final Set<Integer> AFTER_MERGE = Set.of(
        SQLStandardLexer.INTO, SQLStandardLexer.TOP, SQLStandardLexer.ONLY, SQLStandardLexer.Identifier,
        SQLStandardLexer.DelimitedIdentifier, SQLStandardLexer.Quotted, SQLStandardLexer.BatchVariableName
    );

    // A table called merge can have an alias and then the USING of a join or of a DELETE
    private static final Set<Integer> BEFORE_TABLE = Set.of(
        SQLStandardLexer.FROM, SQLStandardLexer.JOIN, SQLStandardLexer.STRAIGHT_JOIN, SQLStandardLexer.LATERAL,
        SQLStandardLexer.INTO, SQLStandardLexer.UPDATE, SQLStandardLexer.DELETE, SQLStandardLexer.INSERT, SQLStandardLexer.TABLE,
        SQLStandardLexer.USING, SQLStandardLexer.ONLY
    );

    // None of them stands between MERGE and its USING outside brackets
    private static final Set<Integer> NOT_BEFORE_USING = Set.of(
        Token.EOF, SQLStandardLexer.Semicolon, SQLStandardLexer.RightParen, SQLStandardLexer.Comma, SQLStandardLexer.SELECT,
        SQLStandardLexer.FROM, SQLStandardLexer.WHERE, SQLStandardLexer.SET, SQLStandardLexer.JOIN, SQLStandardLexer.UPDATE,
        SQLStandardLexer.DELETE, SQLStandardLexer.INSERT, SQLStandardLexer.BEGIN, SQLStandardLexer.END
    );

    // The table, its alias and its hints. Keeps a word that is a name from reading on to the end of the text
    private static final int MAX_WORDS_BEFORE_USING = 60;

    // The word behind the ON of an INSERT and what can follow it. A joined table can also have the name conflict
    private static final Map<String, Set<Integer>> CONFLICT_WORDS = Map.of(
        "CONFLICT", Set.of(SQLStandardLexer.LeftParen, SQLStandardLexer.DO, SQLStandardLexer.ON),
        "DUPLICATE", Set.of(SQLStandardLexer.KEY)
    );

    // An INSERT statement, not the event of a trigger or a privilege
    private static final Set<Integer> NOT_AFTER_INSERT = Set.of(
        Token.EOF, SQLStandardLexer.ON, SQLStandardLexer.OR, SQLStandardLexer.Comma, SQLStandardLexer.AS, SQLStandardLexer.Semicolon
    );

    private static final String RETURNING_WORD = "RETURNING";

    // What the list of a RETURNING starts with, or what stands behind it before its first value is written
    private static final Set<Integer> AFTER_RETURNING = Set.of(
        Token.EOF, SQLStandardLexer.Semicolon, SQLStandardLexer.Comma, SQLStandardLexer.Identifier,
        SQLStandardLexer.DelimitedIdentifier, SQLStandardLexer.Quotted, SQLStandardLexer.BatchVariableName,
        SQLStandardLexer.Asterisk, SQLStandardLexer.LeftParen,
        SQLStandardLexer.UnsignedInteger, SQLStandardLexer.CASE, SQLStandardLexer.CAST, SQLStandardLexer.COALESCE,
        SQLStandardLexer.COUNT, SQLStandardLexer.NULL
    );

    private static final String APPLY_WORD = "APPLY";

    // The table, function or subquery behind APPLY, or what comes next before it is written
    private static final Set<Integer> AFTER_APPLY = Set.of(
        Token.EOF, SQLStandardLexer.Semicolon, SQLStandardLexer.LeftParen, SQLStandardLexer.Identifier,
        SQLStandardLexer.DelimitedIdentifier, SQLStandardLexer.Quotted, SQLStandardLexer.BatchVariableName,
        SQLStandardLexer.WHERE, SQLStandardLexer.GROUP, SQLStandardLexer.ORDER, SQLStandardLexer.RightParen
    );

    // What a trigger calls the row before and after the change, or the names that REFERENCING gives them
    private static final Set<Integer> TRIGGER_ROWS = Set.of(
        SQLStandardLexer.NEW, SQLStandardLexer.OLD, SQLStandardLexer.Identifier, SQLStandardLexer.DelimitedIdentifier
    );

    // Behind the bracket of a row whose first value is not written yet
    private static final Set<Integer> AFTER_UNFINISHED_ROW = Set.of(SQLStandardLexer.RightParen, SQLStandardLexer.Comma);

    private static final Set<Integer> BETWEEN_ROWS = Set.of(SQLStandardLexer.RightParen, SQLStandardLexer.Comma);

    private final Lexer lexer;
    private final boolean batchTriggers; // the dialect is T-SQL
    private final Deque<Token> readAhead = new ArrayDeque<>();
    @Nullable
    private Token previous;
    private int openCases;
    private int openParentheses;
    private boolean inPrivileges;
    private boolean inMerge;
    private int mergeParentheses; // open before the MERGE
    private boolean afterWhen; // WHEN or WHEN NOT of a MERGE
    private boolean afterMatched;
    private boolean inInsert;
    private boolean inChange; // INSERT, UPDATE or DELETE
    private boolean inTrigger;
    private boolean inBatchTriggerHead; // between TRIGGER and the body
    private int valuesParentheses = -1; // open before the VALUES whose rows are being read, -1 outside of them
    private boolean inDuplicate; // behind the ON DUPLICATE KEY of an INSERT

    KeywordNameTokenSource(@NotNull Lexer lexer, boolean batchTriggers) {
        this.lexer = lexer;
        this.batchTriggers = batchTriggers;
    }

    @Override
    public Token nextToken() {
        Token token = this.readAhead.isEmpty() ? this.lexer.nextToken() : this.readAhead.poll();
        if (token.getChannel() != Token.DEFAULT_CHANNEL) {
            return token;
        }
        boolean afterPeriod = this.previous != null && this.previous.getType() == SQLStandardLexer.Period
            && this.previous.getStopIndex() + 1 == token.getStartIndex();
        if (this.inBatchTriggerHead) {
            readBatchTriggerHead(token);
        }
        switch (token.getType()) {
            case SQLStandardLexer.INSERT -> {
                if (afterPeriod || isPrivilege()) {
                    makeName(token);
                } else {
                    this.inInsert = !NOT_AFTER_INSERT.contains(peek().getType());
                    this.inDuplicate = false;
                    this.inChange = this.openParentheses == 0;
                }
            }
            case SQLStandardLexer.SELECT -> {
                if (isPrivilege()) {
                    makeName(token);
                }
            }
            case SQLStandardLexer.UPDATE, SQLStandardLexer.DELETE -> {
                if (isPrivilege()) {
                    makeName(token);
                } else if (this.openParentheses == 0) {
                    this.inChange = true;
                }
            }
            case SQLStandardLexer.ON -> {
                this.inPrivileges = false;
                if (this.inInsert) {
                    readConflict(token);
                }
            }
            case SQLStandardLexer.VALUES -> {
                // VALUES(c) is a function there
                if (this.inDuplicate && peek().getType() == SQLStandardLexer.LeftParen) {
                    makeName(token);
                }
            }
            case SQLStandardLexer.Identifier, SQLStandardLexer.OPTION -> {
                if (!afterPeriod) {
                    readWord(token);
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
            case SQLStandardLexer.CROSS, SQLStandardLexer.OUTER -> {
                if (!afterPeriod && isApply()) {
                    ((WritableToken) token).setType(SQLStandardLexer.APPLY_JOIN);
                }
            }
            case SQLStandardLexer.WITH -> {
                if (this.previous != null && this.previous.getType() == SQLStandardLexer.LeftParen) {
                    ((WritableToken) token).setType(SQLStandardLexer.SUBQUERY_WITH);
                }
            }
            case SQLStandardLexer.TRIGGER -> {
                this.inTrigger = true;
                this.inBatchTriggerHead = this.batchTriggers && this.previous != null
                    && (this.previous.getType() == SQLStandardLexer.CREATE || this.previous.getType() == SQLStandardLexer.ALTER);
            }
            case SQLStandardLexer.Colon -> {
                if (this.inTrigger && isTriggerRow(token)) {
                    ((WritableToken) token).setChannel(Token.HIDDEN_CHANNEL);
                    return token;
                }
            }
            case SQLStandardLexer.LeftParen -> {
                if (this.openParentheses == this.valuesParentheses && AFTER_UNFINISHED_ROW.contains(peek().getType())) {
                    ((WritableToken) token).setType(SQLStandardLexer.UNFINISHED_ROW);
                }
                this.openParentheses++;
            }
            case SQLStandardLexer.RightParen -> this.openParentheses = Math.max(0, this.openParentheses - 1);
            case SQLStandardLexer.Semicolon -> {
                this.openCases = 0;
                this.openParentheses = 0;
                this.inPrivileges = false;
                this.inMerge = false;
                this.inInsert = false;
                this.inDuplicate = false;
                this.inChange = false;
            }
            default -> {
            }
        }
        this.afterWhen = this.inMerge && this.openCases == 0 && (token.getType() == SQLStandardLexer.WHEN
            || this.afterWhen && token.getType() == SQLStandardLexer.NOT);
        // Not the VALUES (…) of a MERGE and the function VALUES(column) of MySQL
        if (token.getType() == SQLStandardLexer.VALUES && !this.inMerge && !this.inDuplicate) {
            this.valuesParentheses = this.openParentheses;
        } else if (this.openParentheses < this.valuesParentheses
            || this.openParentheses == this.valuesParentheses && !BETWEEN_ROWS.contains(token.getType())) {
            this.valuesParentheses = -1;
        }
        this.previous = token;
        return token;
    }

    /**
     * The grammar has no T-SQL heading without these tokens: there FOR stands before a table or EACH ROW, and a comma starts the body.
     */
    private void readBatchTriggerHead(@NotNull Token token) {
        int before = this.previous.getType();
        switch (token.getType()) {
            case SQLStandardLexer.FOR -> {
                if (before != SQLStandardLexer.TRIGGER_OPTION && peek().getType() != SQLStandardLexer.EACH) {
                    ((WritableToken) token).setType(SQLStandardLexer.TRIGGER_FOR);
                }
            }
            case SQLStandardLexer.Comma -> ((WritableToken) token).setType(SQLStandardLexer.TRIGGER_COMMA);
            case SQLStandardLexer.WITH -> ((WritableToken) token).setType(SQLStandardLexer.TRIGGER_OPTION);
            case SQLStandardLexer.NOT -> {
                if (peek().getType() == SQLStandardLexer.FOR) {
                    ((WritableToken) token).setType(SQLStandardLexer.TRIGGER_OPTION);
                }
            }
            // WITH EXECUTE AS caller
            case SQLStandardLexer.AS ->
                this.inBatchTriggerHead = before == SQLStandardLexer.EXECUTE || before == SQLStandardLexer.EXEC;
            case SQLStandardLexer.BEGIN, SQLStandardLexer.Semicolon -> this.inBatchTriggerHead = false;
            default -> {
            }
        }
    }

    /**
     * Whether the CROSS or OUTER that is read now joins with APPLY. It stands behind a table and before the next one, so it is
     * no table or alias of a database without APPLY.
     */
    private boolean isApply() {
        Token word = peek();
        return word.getType() == SQLStandardLexer.Identifier && word.getText().equalsIgnoreCase(APPLY_WORD)
            && this.previous != null && !BEFORE_NAME.contains(this.previous.getType()) && !BEFORE_TABLE.contains(this.previous.getType())
            && AFTER_APPLY.contains(peek(1).getType());
    }

    private void readConflict(@NotNull Token on) {
        Token word = peek();
        Set<Integer> following = word.getType() == SQLStandardLexer.Identifier
            ? CONFLICT_WORDS.get(word.getText().toUpperCase(Locale.ROOT)) : null;
        if (following != null) {
            int next = peek(1).getType();
            if (next == Token.EOF || next == SQLStandardLexer.Semicolon || following.contains(next)) {
                boolean duplicate = following.contains(SQLStandardLexer.KEY);
                ((WritableToken) on).setType(duplicate ? SQLStandardLexer.INSERT_DUPLICATE : SQLStandardLexer.INSERT_CONFLICT);
                this.inInsert = false;
                this.inDuplicate = duplicate;
            }
        }
    }

    private void readWord(@NotNull Token token) {
        String word = token.getText().toUpperCase(Locale.ROOT);
        if (PERMISSION_STATEMENTS.contains(word)) {
            this.inPrivileges = true;
        } else if (word.equals(MERGE_WORD) && isMergeStatement()) {
            ((WritableToken) token).setType(SQLStandardLexer.MERGE);
            this.inMerge = true;
            this.mergeParentheses = this.openParentheses;
            this.afterMatched = false;
        } else if (word.equals(MATCHED_WORD) && this.afterWhen) {
            ((WritableToken) token).setType(SQLStandardLexer.MATCHED);
            this.afterMatched = true;
        } else if (this.inMerge && this.afterMatched && MERGE_TAIL_WORDS.contains(word) && this.openCases == 0
            && this.openParentheses == this.mergeParentheses && !BEFORE_NAME.contains(this.previous.getType())) {
            ((WritableToken) token).setType(SQLStandardLexer.MERGE_TAIL);
        } else if (this.inChange && !this.inMerge && word.equals(RETURNING_WORD) && this.openCases == 0 && this.openParentheses == 0
            && !BEFORE_NAME.contains(this.previous.getType()) && !BEFORE_TABLE.contains(this.previous.getType())
            && AFTER_RETURNING.contains(peek().getType())) {
            ((WritableToken) token).setType(SQLStandardLexer.RETURNING);
        }
    }

    /**
     * Whether a MERGE statement starts with the word that is read now.
     */
    private boolean isMergeStatement() {
        int next = peek().getType();
        if (this.previous == null) {
            return next == Token.EOF || AFTER_MERGE.contains(next);
        }
        int before = this.previous.getType();
        if (!AFTER_MERGE.contains(next) || BEFORE_NAME.contains(before) || BEFORE_TABLE.contains(before)) {
            return false;
        }
        if (this.openCases == 0 && BEFORE_STATEMENT.contains(before) || before == SQLStandardLexer.Semicolon && next == SQLStandardLexer.INTO) {
            return true;
        }
        return isUsingAhead();
    }

    private boolean isUsingAhead() {
        int brackets = 0;
        for (int i = 0; i < MAX_WORDS_BEFORE_USING; i++) {
            int type = peek(i).getType();
            if (type == SQLStandardLexer.LeftParen) {
                brackets++;
            } else if (type == SQLStandardLexer.RightParen && brackets > 0) {
                brackets--;
            } else if (brackets == 0 && type == SQLStandardLexer.USING) {
                return true;
            } else if (type == Token.EOF || brackets == 0 && NOT_BEFORE_USING.contains(type)) {
                return false;
            }
        }
        return false;
    }

    /**
     * Whether the colon belongs to the {@code :new.a} of an Oracle trigger.
     */
    private boolean isTriggerRow(@NotNull Token colon) {
        Token name = peek();
        Token period = peek(1);
        return TRIGGER_ROWS.contains(name.getType()) && period.getType() == SQLStandardLexer.Period
            && colon.getStopIndex() + 1 == name.getStartIndex() && name.getStopIndex() + 1 == period.getStartIndex();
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
        return peek(0);
    }

    /**
     * The token the parser will see after the given number of others.
     */
    @NotNull
    private Token peek(int offset) {
        int skipped = 0;
        for (Token token : this.readAhead) {
            if (token.getChannel() == Token.DEFAULT_CHANNEL && skipped++ == offset) {
                return token;
            }
        }
        while (true) {
            Token token = this.lexer.nextToken();
            this.readAhead.add(token);
            if (token.getChannel() == Token.DEFAULT_CHANNEL && skipped++ == offset) {
                return token;
            }
        }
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
