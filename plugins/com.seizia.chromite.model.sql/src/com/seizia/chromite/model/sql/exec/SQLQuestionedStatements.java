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
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.sql.SQLSyntaxManager;
import com.seizia.chromite.model.sql.exec.SQLReadOnlyCheck.CodeToken;
import org.jkiss.code.NotNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The statements the question before a run looks at: the statements of the run, and the DELETE, UPDATE, TRUNCATE and DROP
 * that the server runs from inside them.
 *
 * 설계: 질문은 파서가 읽은 문장만 보므로, 블록 안의 문장과 구분자 없이 이어 쓴 T-SQL의 다음 문장은 묻지 않고 실행되었다. 그런 문장을
 * 잘라 내어 혼자 쓴 문장과 같은 판단에 넘긴다. 읽기 전용 판단({@link SQLReadOnlyCheck})과 나눈 까닭은 답이 반대쪽으로 틀려도 되기 때문이다:
 * 읽기 전용은 모르면 거절하지만, 질문은 모르면 묻지 않는다(전과 같음). 그래서 이것은 도움이지 보호가 아니다.
 * <ul>
 *     <li>T-SQL: 괄호 밖의 예약된 낱말이 문장의 머리다. 머리에서 다음 머리까지가 한 문장이다. 같은 낱말이 문장의 머리가 아닌 자리
 *     ({@link #isHead})는 뺀다.</li>
 *     <li>PL/SQL 익명 블록과 PostgreSQL의 {@code DO}: {@link SQLReadOnlyCheck#getBlockStatements}가 자른 문장이다.</li>
 *     <li>정의(CREATE·ALTER PROCEDURE, FUNCTION, TRIGGER)는 실행해도 행이 바뀌지 않으므로 그 본문은 보지 않는다.</li>
 *     <li>세션에만 있는 개체({@code #t}, {@code @t})만 바꾸는 문장은 여기서 자르지 않는다. 혼자 쓴 문장은 임시 테이블({@code #t})만 지우거나 비우는
 *     것({@link #losesOnlyTemporaryTables})을 묻지 않고, 나머지는 전처럼 묻는다(사용자 결정 2026-12-28).</li>
 *     <li>동적 SQL의 문자열, 부르는 프로시저, MERGE의 동작은 보지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 987, docs/chromite/swing-sql-exec-safety.md "블록 안의 문장과 이어 쓴 T-SQL 문장")
 * - 2026-12-28 T-SQL의 수 바로 뒤에 붙여 쓴 문장({@code SELECT 1eDELETE FROM t})도 찾음 (작업 1129,
 *   docs/chromite/swing-sql-exec-safety.md "수에 붙여 쓴 문장")
 * - 2026-12-28 {@link #losesOnlyTemporaryTables}: 세션의 임시 표만 지우거나 비우는 문장은 묻지 않음 (작업 987의 뒤,
 *   docs/chromite/swing-sql-exec-safety.md "임시 표만 지우거나 비우는 문장")
 * - 2027-01-02 다른 문장 뒤의 {@code DROP TABLE IF EXISTS t}를 IF에서 자르지 않음. 질문에 이름이 나온다 (작업 1386, 같은 문서
 *   "블록 안의 문장과 이어 쓴 T-SQL 문장")
 */
public final class SQLQuestionedStatements {

    private static final String DELETE = "DELETE"; //$NON-NLS-1$
    private static final String UPDATE = "UPDATE"; //$NON-NLS-1$
    private static final String TRUNCATE = "TRUNCATE"; //$NON-NLS-1$
    private static final String DROP = "DROP"; //$NON-NLS-1$
    private static final String WITH = "WITH"; //$NON-NLS-1$

    private static final List<String> QUESTIONED_WORDS = List.of(DELETE, UPDATE, TRUNCATE, DROP);

    // T-SQL reserves these words, so outside a name each of them starts a statement or a part of a block, where the statement
    // before it ends. SET and the words in isHead have places of their own
    private static final Set<String> HEADS = Set.of(
        DELETE, UPDATE, TRUNCATE, DROP, "INSERT", "MERGE", "SELECT", "CREATE", "ALTER", "SET", "GRANT", "REVOKE", "DENY", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$
        "BACKUP", "RESTORE", "RECONFIGURE", "SHUTDOWN", "KILL", "CHECKPOINT", "DBCC", "WRITETEXT", "UPDATETEXT", "BULK", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$
        "EXEC", "EXECUTE", "IF", "ELSE", "WHILE", "BEGIN", "END", "BREAK", "CONTINUE", "RETURN", "GOTO", "WAITFOR", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$
        "DECLARE", "PRINT", "RAISERROR", "COMMIT", "ROLLBACK", "SAVE", "USE", "OPEN", "CLOSE", "DEALLOCATE", "REVERT"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$

    private static final Set<String> PERMISSION_HEADS = Set.of("GRANT", "REVOKE", "DENY"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    // End the list of permissions: GRANT SELECT, DELETE ON …
    private static final Set<String> PERMISSION_LIST_END = Set.of("ON", "TO", "FROM"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    private static final Set<String> DEFINED_ROUTINES = Set.of("PROCEDURE", "PROC", "FUNCTION", "TRIGGER"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    // ALTER … DROP COLUMN c, DROP MEMBER m: a clause of the ALTER, not a DROP statement
    private static final Set<String> ALTER_DROP_CLAUSES = Set.of(
        "COLUMN", "CONSTRAINT", "MEMBER", "PERIOD", "CREDENTIAL", "NOT", "PERSISTED", "ROWGUIDCOL", "MASKED", "SPARSE", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$
        "HIDDEN", "ENCRYPTION", "FILE", "FILTER", "BLOCK", "ATTRIBUTE", "SAFETY", "VALUE"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$
    // Follow DELETE where it names an event or an action (AFTER DELETE WITH …), not a table
    private static final Set<String> NOT_DELETED = Set.of("WITH", "ADD", "ALTER", "DROP", "ON", "TO", "AS", "WHEN", "OUTPUT", "OPTION"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$
    // May stand between a table and the next one of a FROM list where an alias could
    private static final Set<String> NOT_ALIASES = Set.of(
        "FROM", "WHERE", "SET", "OUTPUT", "OPTION", WITH, "ON", "JOIN", "INNER", "LEFT", "RIGHT", "FULL", "CROSS", "OUTER", "APPLY", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$ //$NON-NLS-14$
        "PIVOT", "UNPIVOT", "TABLESAMPLE"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    private static final String PLPGSQL = "plpgsql"; //$NON-NLS-1$

    /**
     * A statement to judge.
     *
     * @param query  the statement
     * @param offset where it starts in the text the elements were split from
     * @param text   the statement as it stands there
     * @param inner  whether it was cut out of a statement of the run
     */
    public record Candidate(@NotNull SQLQuery query, int offset, @NotNull String text, boolean inner) {
        /**
         * Where the first word of the statement is: the same for a statement of the run and for the one cut out at its start.
         */
        public int getHeadOffset() {
            return offset + SQLReadOnlyCheck.skipSpaceAndComments(text, 0);
        }
    }

    private final DBPDataSource dataSource;
    private final SQLSyntaxManager syntaxManager;
    private final List<Candidate> candidates = new ArrayList<>();

    private SQLQuestionedStatements(@NotNull DBPDataSource dataSource, @NotNull SQLSyntaxManager syntaxManager) {
        this.dataSource = dataSource;
        this.syntaxManager = syntaxManager;
    }

    /**
     * The statements of the elements ({@link SQLReadOnlyCheck#getStatements}), and after each the statements inside it that
     * begin with DELETE, UPDATE, TRUNCATE or DROP, or with a WITH before one of the first two. A text that can't be read gives
     * no inner statements.
     */
    @NotNull
    public static List<Candidate> getCandidates(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLSyntaxManager syntaxManager,
        @NotNull List<? extends SQLScriptElement> elements
    ) {
        SQLQuestionedStatements reader = new SQLQuestionedStatements(dataSource, syntaxManager);
        // GO 5 is the same element five times
        Set<SQLScriptElement> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (SQLScriptElement element : elements) {
            if (seen.add(element)) {
                reader.addElement(element);
            }
        }
        return reader.candidates;
    }

    /**
     * Whether a T-SQL statement drops local temporary tables ({@code #t}) or takes rows out of one, and touches no table other
     * sessions see ({@code ##t}, {@code DROP TABLE #t, t}): the session made them, and they end with it. Other statements after
     * it in the same text are candidates of their own.
     */
    public static boolean losesOnlyTemporaryTables(@NotNull SQLDialect dialect, @NotNull String text) {
        if (!SQLReadOnlyCheck.isTransactSql(dialect)) {
            return false;
        }
        int start = SQLReadOnlyCheck.skipSpaceAndComments(text, dialect.getStatementPrefixLength(text));
        String word = SQLReadOnlyCheck.nextWord(text, start);
        if (word.equals(WITH)) {
            start = SQLReadOnlyCheck.getCteStatementStart(text, SQLReadOnlyCheck.wordEnd(text, start), null);
            word = start < 0 ? "" : SQLReadOnlyCheck.nextWord(text, start); //$NON-NLS-1$
        }
        return switch (word) {
            case TRUNCATE, DROP -> SQLReadOnlyCheck.writesOnlySessionLocal(text, start, 0, SQLReadOnlyCheck.getRedefinedNames(text));
            case DELETE -> {
                String statement = text.substring(SQLReadOnlyCheck.skipSpaceAndComments(text, start));
                int table = changedTableStart(statement);
                // Not a table variable (@t)
                yield table >= 0 && SQLReadOnlyCheck.charAt(statement, table) != '@'
                    && SQLReadOnlyCheck.sessionLocalNameEnd(statement, table, SQLReadOnlyCheck.getRedefinedNames(text)) >= 0;
            }
            default -> false;
        };
    }

    private void addElement(@NotNull SQLScriptElement element) {
        SQLDialect dialect = syntaxManager.getDialect();
        boolean transactSql = SQLReadOnlyCheck.isTransactSql(dialect);
        boolean definition = false;
        // The parts of a statement with an open block follow it
        int readEnd = -1;
        for (SQLReadOnlyCheck.Statement statement : SQLReadOnlyCheck.getStatements(dataSource, syntaxManager, List.of(element))) {
            String text = statement.query().getText();
            candidates.add(new Candidate(statement.query(), statement.offset(), text, false));
            if (definition || statement.offset() < readEnd) {
                continue;
            }
            readEnd = statement.offset() + text.length();
            int start = SQLReadOnlyCheck.skipSpaceAndComments(text, dialect.getStatementPrefixLength(text));
            if (transactSql) {
                // The rest of the batch belongs to the definition, also after a semicolon
                definition = startsDefinition(text, start);
            }
            // Nearly every statement of a long script ends here
            if (definition || !hasQuestionedWord(text, start)) {
                continue;
            }
            if (transactSql) {
                candidates.addAll(readTransactSql(text, start, statement.offset()));
            } else if (SQLReadOnlyCheck.nextWord(text, start).equals("DO")) { //$NON-NLS-1$
                addDoBlock(text, statement.offset());
            } else {
                addBlockStatements(SQLReadOnlyCheck.getBlockStatements(dataSource, syntaxManager, text), text, statement.offset());
            }
        }
    }

    /**
     * Whether one of {@link #QUESTIONED_WORDS} starts at a word start from {@code from} on, wherever it stands, or after a
     * character that may end a number ({@link SQLReadOnlyCheck#numberEnd}).
     */
    private static boolean hasQuestionedWord(@NotNull String text, int from) {
        for (int i = from; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c != 'D' && c != 'd' && c != 'U' && c != 'u' && c != 'T' && c != 't'
                || i > 0 && Character.isLetter(text.charAt(i - 1)) && "abcdefxABCDEFX".indexOf(text.charAt(i - 1)) < 0) { //$NON-NLS-1$
                continue;
            }
            for (String word : QUESTIONED_WORDS) {
                if (text.regionMatches(true, i, word, 0, word.length())) {
                    return true;
                }
            }
        }
        return false;
    }

    // CREATE [OR ALTER] or ALTER of a routine whose word starts at start
    private static boolean startsDefinition(@NotNull String text, int start) {
        String word = SQLReadOnlyCheck.nextWord(text, start);
        if (!word.equals("CREATE") && !word.equals("ALTER")) { //$NON-NLS-1$ //$NON-NLS-2$
            return false;
        }
        int i = SQLReadOnlyCheck.wordEnd(text, start);
        i = SQLReadOnlyCheck.afterOptionalWord(text, i, "OR"); //$NON-NLS-1$
        i = SQLReadOnlyCheck.afterOptionalWord(text, i, "ALTER"); //$NON-NLS-1$
        return DEFINED_ROUTINES.contains(SQLReadOnlyCheck.nextWord(text, i));
    }

    /**
     * The statements of a T-SQL text, which needs no separator between them: in blocks, after a condition, after another
     * statement. The first one is given too when others follow it, as no parser reads it then; empty for a text with
     * parentheses or a CASE that don't close.
     */
    @NotNull
    private List<Candidate> readTransactSql(@NotNull String text, int first, int offset) {
        List<Candidate> found = new ArrayList<>();
        Set<String> redefined = null;
        // The statement being read, -1 when it is none of the wanted
        int start = -1;
        // The DELETE, UPDATE or other statement after the list of a WITH: a part of the statement that starts with the WITH
        int afterWith = -1;
        boolean setExpected = false;
        boolean permissions = false;
        boolean alter = false;
        int alterClause = -1;
        int depth = 0;
        int cases = 0;
        String previous = ""; //$NON-NLS-1$
        int i = first;
        int length = text.length();
        while (true) {
            i = SQLReadOnlyCheck.skipSpaceAndComments(text, i);
            boolean ends = i >= length;
            char c = ends ? 0 : text.charAt(i);
            int end = i + 1;
            String word = ""; //$NON-NLS-1$
            if (c == '\'' || c == '"' || c == '`' || c == '[') {
                end = SQLReadOnlyCheck.quotedEnd(text, i);
            } else if (!ends && SQLReadOnlyCheck.isNumberStart(text, i)) {
                end = SQLReadOnlyCheck.numberEnd(text, i);
            } else if (!ends && SQLReadOnlyCheck.isWordStart(c)) {
                end = SQLReadOnlyCheck.wordEnd(text, i);
                if (depth == 0 && !SQLReadOnlyCheck.isNamePart(text, i, end)) {
                    word = text.substring(i, end).toUpperCase(Locale.ENGLISH);
                }
            } else if (c == '(') {
                depth++;
            } else if (c == ')' && --depth < 0) {
                return List.of();
            }
            boolean head = false;
            boolean wanted = false;
            if (c == ';' && depth == 0) {
                permissions = false;
                alter = false;
            } else if (permissions) {
                permissions = !PERMISSION_LIST_END.contains(word);
            } else if (word.equals("CASE")) { //$NON-NLS-1$
                cases++;
            } else if (cases > 0) {
                cases -= word.equals("END") ? 1 : 0; //$NON-NLS-1$
            } else if (word.equals("SET") && setExpected) { //$NON-NLS-1$
                setExpected = false;
            } else if (i == afterWith) {
                setExpected = word.equals(UPDATE);
            } else if (word.equals(WITH) && startsCteList(text, end)) {
                head = true;
                afterWith = SQLReadOnlyCheck.getCteStatementStart(text, end, null);
                String main = afterWith < 0 ? "" : SQLReadOnlyCheck.nextWord(text, afterWith); //$NON-NLS-1$
                wanted = main.equals(DELETE) || main.equals(UPDATE);
            } else if (HEADS.contains(word) && isHead(text, word, previous, end)
                && !(alter && word.equals(DROP) && (i == alterClause || isAlterDropClause(text, end)))
                && (alter || !isDropIfExists(text, word, end))) {
                if (startsDefinition(text, i)) {
                    ends = true;
                }
                head = true;
                wanted = isWanted(text, word, end);
                setExpected = wanted && word.equals(UPDATE);
                permissions = PERMISSION_HEADS.contains(word);
                alter = word.equals("ALTER"); //$NON-NLS-1$
                int altered = alter ? SQLReadOnlyCheck.qualifiedNameEnd(text, SQLReadOnlyCheck.afterOptionalWord(text, end, "TABLE")) : -1; //$NON-NLS-1$
                // ALTER TABLE t DROP c: what stands right after the name is its clause
                alterClause = altered < 0 ? -1 : SQLReadOnlyCheck.skipSpaceAndComments(text, altered);
            }
            if (start >= 0 && (ends || head || c == ';' && depth == 0) && (start > first || i < length)) {
                redefined = redefined == null ? SQLReadOnlyCheck.getRedefinedNames(text) : redefined;
                String statement = text.substring(start, i).stripTrailing();
                if (!SQLReadOnlyCheck.writesOnlySessionLocal(text, start, 0, redefined) && !changesSessionLocalByAlias(statement, redefined)) {
                    found.add(new Candidate(new SQLQuery(dataSource, statement), offset + start, statement, true));
                }
            }
            if (ends) {
                return depth == 0 && cases == 0 ? found : List.of();
            }
            if (head || c == ';' && depth == 0) {
                start = wanted ? i : -1;
            }
            if (depth == 0) {
                previous = word;
            }
            i = end;
        }
    }

    /**
     * Whether the reserved word ending at {@code end} starts a statement or a part of a block. It does not as a function
     * ({@code IF UPDATE(col)}), after FOR ({@code FOR UPDATE}), as the action of a MERGE or of a foreign key
     * ({@code ON DELETE CASCADE}, but not in {@code SET NOCOUNT ON DELETE FROM t}), as a join hint, and in
     * {@code ALTER COLUMN}.
     */
    private static boolean isHead(@NotNull String text, @NotNull String word, @NotNull String previous, int end) {
        int next = SQLReadOnlyCheck.skipSpaceAndComments(text, end);
        String nextWord = SQLReadOnlyCheck.nextWord(text, end);
        return switch (word) {
            case DELETE, UPDATE -> SQLReadOnlyCheck.charAt(text, next) != '(' && !previous.equals("FOR") //$NON-NLS-1$
                && !(previous.equals("THEN") && SQLReadOnlyCheck.isMergeAction(text, word, end)) //$NON-NLS-1$
                && !(previous.equals("ON") && (nextWord.equals("CASCADE") || nextWord.equals("SET") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                || nextWord.equals("NO") && SQLReadOnlyCheck.nextWord(text, SQLReadOnlyCheck.wordEnd(text, next)).equals("ACTION"))); //$NON-NLS-1$ //$NON-NLS-2$
            case "SELECT" -> !previous.equals("FOR"); //$NON-NLS-1$ //$NON-NLS-2$
            case "MERGE" -> SQLReadOnlyCheck.isMergeStatement(text, end); //$NON-NLS-1$
            case "ALTER" -> !nextWord.equals("COLUMN"); //$NON-NLS-1$ //$NON-NLS-2$
            default -> true;
        };
    }

    // Not the table hint WITH (NOLOCK)
    private static boolean startsCteList(@NotNull String text, int end) {
        int nameEnd = SQLReadOnlyCheck.qualifiedNameEnd(text, end);
        return nameEnd >= 0 && SQLReadOnlyCheck.isFollowedByCteBody(text, nameEnd);
    }

    // Whether what follows makes the head a statement that can lose data: an event of an audit or a policy names no table
    private static boolean isWanted(@NotNull String text, @NotNull String word, int end) {
        String nextWord = SQLReadOnlyCheck.nextWord(text, end);
        return switch (word) {
            case DELETE -> !NOT_DELETED.contains(nextWord) && SQLReadOnlyCheck.qualifiedNameEnd(text, end) >= 0;
            case UPDATE -> !nextWord.equals("STATISTICS") && SQLReadOnlyCheck.qualifiedNameEnd(text, end) >= 0; //$NON-NLS-1$
            case TRUNCATE -> nextWord.equals("TABLE"); //$NON-NLS-1$
            case DROP -> !nextWord.isEmpty();
            default -> false;
        };
    }

    /**
     * Whether the word is the IF of {@code DROP TABLE IF EXISTS t}. The EXISTS of a condition has a query in parentheses.
     */
    private static boolean isDropIfExists(@NotNull String text, @NotNull String word, int end) {
        if (!word.equals("IF") || !SQLReadOnlyCheck.nextWord(text, end).equals("EXISTS")) { //$NON-NLS-1$ //$NON-NLS-2$
            return false;
        }
        int existsEnd = SQLReadOnlyCheck.wordEnd(text, SQLReadOnlyCheck.skipSpaceAndComments(text, end));
        return SQLReadOnlyCheck.charAt(text, SQLReadOnlyCheck.skipSpaceAndComments(text, existsEnd)) != '(';
    }

    private static boolean isAlterDropClause(@NotNull String text, int end) {
        String nextWord = SQLReadOnlyCheck.nextWord(text, end);
        return nextWord.isEmpty() || ALTER_DROP_CLAUSES.contains(nextWord);
    }

    /**
     * Whether a T-SQL DELETE or UPDATE names its target by the alias of an object of the session
     * ({@code UPDATE a SET … FROM #t a}). In {@code DELETE t FROM t JOIN #x …} the target is the table itself.
     */
    private static boolean changesSessionLocalByAlias(@NotNull String statement, @NotNull Set<String> redefined) {
        int table = changedTableStart(statement);
        return table >= 0 && SQLReadOnlyCheck.sessionLocalNameEnd(statement, table, redefined) >= 0;
    }

    /**
     * Where the name of the table starts that a T-SQL DELETE or UPDATE changes: in the FROM list when its target is an alias
     * from there, otherwise the target. -1 for another statement or without a name.
     */
    private static int changedTableStart(@NotNull String statement) {
        int end = SQLReadOnlyCheck.wordEnd(statement, 0);
        String word = statement.substring(0, end).toUpperCase(Locale.ENGLISH);
        if (!word.equals(DELETE) && !word.equals(UPDATE)) {
            return -1;
        }
        int target = SQLReadOnlyCheck.skipSpaceAndComments(statement,
            SQLReadOnlyCheck.afterOptionalWord(statement, SQLReadOnlyCheck.afterTop(statement, end), "FROM")); //$NON-NLS-1$
        int targetEnd = SQLReadOnlyCheck.qualifiedNameEnd(statement, target);
        if (targetEnd < 0) {
            return -1;
        }
        String alias = unquote(statement.substring(target, targetEnd));
        boolean tableList = false;
        int depth = 0;
        int i = targetEnd;
        while ((i = SQLReadOnlyCheck.skipSpaceAndComments(statement, i)) < statement.length()) {
            char c = statement.charAt(i);
            boolean table = tableList && c == ',' && depth == 0;
            int next = i + 1;
            if (c == '\'' || c == '"' || c == '`' || c == '[') {
                next = SQLReadOnlyCheck.quotedEnd(statement, i);
            } else if (SQLReadOnlyCheck.isWordStart(c)) {
                next = SQLReadOnlyCheck.wordEnd(statement, i);
                String name = statement.substring(i, next).toUpperCase(Locale.ENGLISH);
                table = depth == 0 && (name.equals("FROM") || name.equals("JOIN")) && !SQLReadOnlyCheck.isNamePart(statement, i, next); //$NON-NLS-1$ //$NON-NLS-2$
                tableList |= table;
            } else if (c == '(' || c == ')') {
                depth += c == '(' ? 1 : -1;
            }
            i = next;
            int nameEnd = table ? SQLReadOnlyCheck.qualifiedNameEnd(statement, i) : -1;
            if (nameEnd < 0) {
                continue;
            }
            int aliasStart = SQLReadOnlyCheck.skipSpaceAndComments(statement, SQLReadOnlyCheck.afterOptionalWord(statement, nameEnd, "AS")); //$NON-NLS-1$
            int aliasEnd = SQLReadOnlyCheck.qualifiedNameEnd(statement, aliasStart);
            if (aliasEnd >= 0 && !NOT_ALIASES.contains(SQLReadOnlyCheck.nextWord(statement, aliasStart))
                && unquote(statement.substring(aliasStart, aliasEnd)).equalsIgnoreCase(alias)) {
                return SQLReadOnlyCheck.skipSpaceAndComments(statement, i);
            }
            i = nameEnd;
        }
        return target;
    }

    @NotNull
    private static String unquote(@NotNull String name) {
        return name.length() > 1 && (name.charAt(0) == '[' || name.charAt(0) == '"') ? name.substring(1, name.length() - 1) : name;
    }

    /**
     * PostgreSQL {@code DO [LANGUAGE plpgsql] 'body'}: the statements of the body, which is dollar-quoted or a plain string.
     * The body of another language and an {@code E'…'} string are not read.
     */
    private void addDoBlock(@NotNull String text, int offset) {
        List<CodeToken> tokens = SQLReadOnlyCheck.getCodeTokens(dataSource, syntaxManager, text);
        int bodyStart = -1;
        int bodyEnd = -1;
        for (int k = 1; k < tokens.size(); k++) {
            CodeToken token = tokens.get(k);
            if (!token.name() && token.text().equals(";")) { //$NON-NLS-1$
                break;
            }
            if (token.name() && !token.quoted() && token.text().equalsIgnoreCase("LANGUAGE") && k + 1 < tokens.size()) { //$NON-NLS-1$
                k++;
                CodeToken language = tokens.get(k);
                if (!text.substring(language.start(), language.end()).replaceAll("^['\"]|['\"]$", "").equalsIgnoreCase(PLPGSQL)) { //$NON-NLS-1$ //$NON-NLS-2$
                    return;
                }
            } else if (!token.name() && token.text().equals(SQLReadOnlyCheck.STRING_TOKEN_TEXT)
                && (bodyStart < 0 || token.start() == bodyEnd)) {
                // A string goes on after a doubled quote as the next token
                bodyStart = bodyStart < 0 ? token.start() : bodyStart;
                bodyEnd = token.end();
            } else {
                return;
            }
        }
        if (bodyStart < 0) {
            return;
        }
        String quoted = text.substring(bodyStart, bodyEnd);
        int quote = quoted.startsWith("$") ? quoted.indexOf('$', 1) + 1 : 1; //$NON-NLS-1$
        if (quoted.length() < quote * 2 || !quoted.endsWith(quoted.substring(0, quote))) {
            return;
        }
        String written = quoted.substring(quote, quoted.length() - quote);
        // A doubled quote is one: the space keeps every place as it was
        String read = quoted.startsWith("$") ? written : written.replace("''", "' "); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        addBlockStatements(SQLReadOnlyCheck.getDoBlockStatements(dataSource, syntaxManager, read), written, offset + bodyStart + quote);
    }

    /**
     * @param written the text the statements were cut from, as it stands in the script
     */
    private void addBlockStatements(@NotNull List<SQLReadOnlyCheck.BlockStatement> statements, @NotNull String written, int offset) {
        for (SQLReadOnlyCheck.BlockStatement statement : statements) {
            String text = statement.text();
            int end = SQLReadOnlyCheck.wordEnd(text, 0);
            String word = text.substring(0, end).toUpperCase(Locale.ENGLISH);
            int next = SQLReadOnlyCheck.skipSpaceAndComments(text, end);
            // PostgreSQL doesn't reserve these words, so one may be a variable: update = 1, delete[1] := 2
            if ((QUESTIONED_WORDS.contains(word) || word.equals(WITH)) && SQLReadOnlyCheck.charAt(text, next) != '['
                && (SQLReadOnlyCheck.charAt(text, next) == '(' || SQLReadOnlyCheck.qualifiedNameEnd(text, next) >= 0)) {
                candidates.add(new Candidate(new SQLQuery(dataSource, text), offset + statement.start(),
                    written.substring(statement.start(), statement.end()).stripTrailing(), true));
            }
        }
    }
}
