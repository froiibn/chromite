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
package com.seizia.chromite.model.ai.agent;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Finds the credentials written in SQL statements and replaces them ({@link AISecretMask#maskStatements}).
 *
 * 설계: 낱말 {@code password}가 아니라 그 낱말이 비밀번호를 들여오는 자리만 가린다. 이름이 {@code password}인 열을 만들거나 읽는 문장은 그대로여야
 * 하기 때문이다. 자리는 문장의 종류(계정·자격 증명·링크·백업)와 앞뒤 낱말로 정한다. 쿼리 창의 토크나이저는 방언과 연결된 데이터 소스가 필요한데, 감사
 * 기록과 쿼리 기록에는 연결되지 않은 연결의 문장도, 작업의 명령처럼 SQL이 아닌 글도 온다. 그래서 여러 DB의 따옴표를 모두 아는 작은 스캐너를 따로 둔다.
 * {@code \'}처럼 DB마다 달리 읽는 글은 두 가지로 읽어 둘 다 가린다. 값의 끝이 분명하지 않으면 그 문장의 나머지를 자른다. 다만 문장의 시작에서 온 것이
 * 아니면(영어 글 "how to create user") 자르지 않고 따옴표 값만 가린다: 쿼리 결과의 글을 망가뜨리지 않기 위해서다. 문자열과 주석 안의 SQL(동적 SQL,
 * 함수 본문, 주석으로 막은 문장)도 같은 방법으로 읽는다. 정규식 대신 글을 앞에서 뒤로 한 번 읽어 긴 글에서도 느려지지 않는다
 * (docs/chromite/ai-agent.md "문장에 적힌 비밀번호 가리기").
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (결함 811)
 */
final class StatementSecrets {

    static final String MASK = "***"; //$NON-NLS-1$

    // SQL in a string in a string: EXEC('EXEC(''...'')')
    private static final int MAX_DEPTH = 4;
    // A shorter value is not looked for in an error text: it would hit other words
    private static final int MIN_SECRET_IN_ERROR = 3;

    private static final List<String> HINTS = List.of(
        "identified", "passw", "passphrase", "pwd", "secret", "token", "credential", "key", "sp_", "conn", "openrowset", "crypt"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$

    private static final List<String> SECRET_ENDINGS = List.of(
        "password", "passwd", "passphrase", "pwd", "secret", "token", "credentials", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$
        "apikey", "accesskey", "secretkey", "privatekey", "accountkey", "authkey", "sharedkey", "keysource"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$

    // CREATE/ALTER ... <kind>: what holds a credential, and the words that may stand before it
    private static final Set<String> KINDS = Set.of(
        "USER", "LOGIN", "ROLE", "ACCOUNT", "CREDENTIAL", "LINK", "SUBSCRIPTION", "SERVER", "MAPPING", "SECRET", "KEY", "CERTIFICATE", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$
        "STAGE", "CONNECTION", "SOURCE", "INTEGRATION", "CATALOG", "WRAPPER", "DICTIONARY"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$
    private static final Set<String> ACCOUNT_KINDS = Set.of("USER", "LOGIN", "ROLE", "ACCOUNT", "LINK", "CREDENTIAL"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
    private static final Set<String> KIND_PREFIXES = Set.of(
        "OR", "REPLACE", "ALTER", "IF", "NOT", "EXISTS", "PUBLIC", "SHARED", "DATABASE", "SCOPED", "EXTERNAL", "APPLICATION", "SERVICE", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$
        "MASTER", "TEMPORARY", "TEMP", "PERSISTENT", "FOREIGN", "SYMMETRIC", "ASYMMETRIC", "DATA", "SECURITY", "NOTIFICATION", "API", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$
        "STORAGE"); //$NON-NLS-1$

    // Another statement starts here, also without a separator before it (T-SQL)
    private static final Set<String> STARTERS = Set.of(
        "SELECT", "INSERT", "UPDATE", "DELETE", "MERGE", "DECLARE", "PRINT", "TRUNCATE", "USE", "EXEC", "EXECUTE", "CREATE", "ALTER"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$
    // A statement may start after these words
    private static final Set<String> BLOCK_WORDS = Set.of(
        "BEGIN", "THEN", "ELSE", "AS", "IS", "END", "LOOP", "DO", "GO", "EXPLAIN"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$
    // Statements in which IDENTIFIED BY takes a password without quotes ("identified by" is also English)
    private static final Set<String> IDENTIFYING = Set.of(
        "CREATE", "ALTER", "GRANT", "SET", "ADMINISTER", "CLONE", "IDENTIFIED"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$

    // Words after PASSWORD or in the place of its value that are not a password
    private static final Set<String> NOT_VALUES = Set.of(
        "NULL", "EXPIRE", "EXPIRED", "RANDOM", "DISABLE", "ENABLE", "DEFAULT", "HISTORY", "REUSE", "REQUIRE", "NEVER", "LOCK", "UNLOCK", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$
        "WITH", "FOR", "IDENTIFIED", "POLICY", "LIFETIME", "ACCOUNT", "AND", "OR", "ON", "OPTIONS", "SERVER", "RENAME", "GO"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$
    // Words that may follow a password written without quotes; anything else may be the rest of it
    private static final Set<String> FOLLOWERS = Set.of(
        "DEFAULT", "TEMPORARY", "QUOTA", "PROFILE", "ACCOUNT", "PASSWORD", "CONTAINER", "REPLACE", "ENABLE", "WITH", "AND", "USING", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$
        "AUTHENTICATED", "CONNECT", "FORCE", "KEEP", "BACKUP", "SET", "NO", "NOT", "VALID", "SALT", "TO", "END", "LOCAL", "COLLATION", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$ //$NON-NLS-14$
        "TABLESPACE", "LIMIT", "HASHED", "MUST_CHANGE", "GO", "IN", "EXPIRE", "DISCARD", "RETAIN", "TIMEOUT", "TABLESPACES"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$

    // Procedures and functions whose arguments (counted from 1) are credentials
    private static final Map<String, Set<Integer>> PROCEDURES = Map.of(
        "SP_ADDLOGIN", Set.of(2), //$NON-NLS-1$
        "SP_PASSWORD", Set.of(1, 2), //$NON-NLS-1$
        "SP_ADDLINKEDSRVLOGIN", Set.of(5), //$NON-NLS-1$
        "SP_ADDAPPROLE", Set.of(2), //$NON-NLS-1$
        "SP_APPROLEPASSWORD", Set.of(2), //$NON-NLS-1$
        "SP_SETAPPROLE", Set.of(2), //$NON-NLS-1$
        "SP_CHANGE_USERS_LOGIN", Set.of(4), //$NON-NLS-1$
        "SP_CHANGEDISTRIBUTOR_PASSWORD", Set.of(1), //$NON-NLS-1$
        "SP_CHANGEREPLICATIONSERVERPASSWORDS", Set.of(3)); //$NON-NLS-1$
    private static final Map<String, Set<Integer>> FUNCTIONS = Map.of(
        "PASSWORD", Set.of(1), //$NON-NLS-1$
        "OLD_PASSWORD", Set.of(1), //$NON-NLS-1$
        "PWDENCRYPT", Set.of(1), //$NON-NLS-1$
        "PWDCOMPARE", Set.of(1), //$NON-NLS-1$
        "ENCRYPTBYPASSPHRASE", Set.of(1), //$NON-NLS-1$
        "DECRYPTBYPASSPHRASE", Set.of(1), //$NON-NLS-1$
        "PGP_SYM_ENCRYPT", Set.of(2), //$NON-NLS-1$
        "PGP_SYM_DECRYPT", Set.of(2), //$NON-NLS-1$
        "CREATE_CREDENTIAL", Set.of(3)); //$NON-NLS-1$

    private enum Kind {
        WORD,
        /** A quoted name, or a string in double quotes: MySQL. */
        NAME,
        STRING,
        SYMBOL,
        /** A semicolon or a GO line. */
        END
    }

    /**
     * @param start      first character, the prefix of a string (N, E, q) included
     * @param valueStart first character inside the quotes
     * @param valueEnd   end of the text inside the quotes
     * @param end        end of the token
     * @param escapes    a backslash escapes the next character of the string
     * @param depth      parentheses open around the token
     * @param lineStart  the first token of its line
     */
    private record Token(
        @NotNull Kind kind, @NotNull String upper, int start, int valueStart, int valueEnd, int end, boolean escapes, int depth, boolean lineStart
    ) {
        boolean isClosed() {
            return valueEnd < end || kind == Kind.WORD || kind == Kind.SYMBOL || kind == Kind.END;
        }
    }

    private record Edit(int start, int end, @NotNull String text) {
    }

    /**
     * The credential part of a statement the scan is in.
     *
     * @param account a password can stand here without quotes
     * @param strict  the statement started here, so what is not understood is cut; false for words that may be prose
     * @param query   a SELECT inside belongs to the statement (COPY)
     */
    private record Context(boolean account, boolean strict, boolean query, int depth) {
    }

    /**
     * One reading of one text.
     */
    private static final class Scan {
        private final StatementSecrets owner;
        private final String text;
        private final boolean backslash;
        private final int nesting;
        // The text can be a part of a statement (a selection, a line of a commented-out one): it may start with the credential
        private final boolean fragment;
        private final List<Token> tokens = new ArrayList<>();
        private final List<Edit> edits = new ArrayList<>();
        // For each token the index of the token that ends its statement
        private int[] statementEnds;
        @Nullable
        private Context context;
        // The text ended where a credential should follow: the rest of dynamic SQL is put together outside the string
        private boolean open;

        private Scan(@NotNull StatementSecrets owner, @NotNull String text, boolean backslash, int nesting, boolean fragment) {
            this.owner = owner;
            this.text = text;
            this.backslash = backslash;
            this.nesting = nesting;
            this.fragment = fragment;
        }

        @NotNull
        private String run() {
            tokenize();
            statementEnds = new int[tokens.size() + 1];
            statementEnds[tokens.size()] = tokens.size();
            for (int i = tokens.size() - 1; i >= 0; i--) {
                statementEnds[i] = tokens.get(i).kind == Kind.END ? i : statementEnds[i + 1];
            }
            // Word that started the statement, and whether the statement changes rows (SET password = ... of an UPDATE)
            String first = ""; //$NON-NLS-1$
            boolean changesRows = false;
            int i = 0;
            while (i < tokens.size()) {
                Token token = tokens.get(i);
                if (token.kind == Kind.END) {
                    context = null;
                    first = ""; //$NON-NLS-1$
                    changesRows = false;
                    i++;
                    continue;
                }
                if (token.kind == Kind.SYMBOL) {
                    i++;
                    continue;
                }
                if (token.kind == Kind.STRING || token.kind == Kind.NAME) {
                    i = readQuoted(i);
                    continue;
                }
                String word = token.upper;
                boolean starts = isStatementStart(i);
                if (first.isEmpty() || starts && !word.equals("IDENTIFIED") && (STARTERS.contains(word) || IDENTIFYING.contains(word))) { //$NON-NLS-1$
                    first = word;
                }
                if (context != null && STARTERS.contains(word) && (!context.query || token.depth <= context.depth)) {
                    context = null;
                }
                switch (word) {
                    case "UPDATE", "INSERT", "MERGE" -> changesRows = true; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    case "CREATE", "ALTER" -> { //$NON-NLS-1$ //$NON-NLS-2$
                        int kind = findKind(i + 1);
                        if (kind > 0) {
                            context = new Context(ACCOUNT_KINDS.contains(tokens.get(kind).upper), starts, false, token.depth);
                            i = kind + 1;
                            continue;
                        }
                    }
                    case "BACKUP", "RESTORE", "COPY", "UNLOAD" -> { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                        if (context == null && starts) {
                            context = new Context(false, true, true, token.depth);
                        }
                    }
                    case "CHANGE", "START" -> { //$NON-NLS-1$ //$NON-NLS-2$
                        if (isWord(i + 1, "MASTER", "REPLICATION", "SLAVE", "REPLICA", "GROUP_REPLICATION")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
                            context = new Context(false, true, false, token.depth);
                        }
                    }
                    case "SET" -> { //$NON-NLS-1$
                        if (!changesRows && isWord(i + 1, "PASSWORD")) { //$NON-NLS-1$
                            i = readSetPassword(i + 2, starts || context != null);
                            continue;
                        }
                    }
                    case "IDENTIFIED" -> { //$NON-NLS-1$
                        i = readIdentified(i + 1, IDENTIFYING.contains(first), context != null && context.account && context.strict);
                        continue;
                    }
                    case "OPENROWSET" -> { //$NON-NLS-1$
                        i = readOpenRowset(i + 1);
                        continue;
                    }
                    case "CONN", "CONNECT" -> { //$NON-NLS-1$ //$NON-NLS-2$
                        if (i == 0 || tokens.get(i - 1).kind == Kind.END || first.equals(word) && token.lineStart) {
                            i = readConnect(i + 1);
                            continue;
                        }
                    }
                    default -> {
                    }
                }
                Set<Integer> positions = PROCEDURES.get(word);
                if (positions != null) {
                    i = readArguments(i + 1, positions, true);
                    continue;
                }
                positions = FUNCTIONS.get(word);
                if (positions != null && isSymbol(i + 1, "(")) { //$NON-NLS-1$
                    i = readArguments(i + 2, positions, false);
                    continue;
                }
                i = isSecretName(word) ? readOption(i) : i + 1;
            }
            return applyEdits();
        }

        ////////////////////////////////////////////////////////// clauses

        /**
         * CREATE [OR REPLACE] [PUBLIC] DATABASE LINK: the index of the word that names the kind, or -1 for another statement.
         */
        private int findKind(int index) {
            for (int i = index; i < tokens.size() && i < index + 8; i++) {
                Token token = tokens.get(i);
                if (token.kind != Kind.WORD) {
                    return -1;
                }
                if (KINDS.contains(token.upper)) {
                    return i;
                }
                if (!KIND_PREFIXES.contains(token.upper)) {
                    return -1;
                }
            }
            return -1;
        }

        /**
         * A statement can start at the token: nothing or a separator is before it, a new line, a word like BEGIN, or something
         * that is not a word (prose has a word before "create user").
         */
        private boolean isStatementStart(int index) {
            if (index == 0 || tokens.get(index).lineStart) {
                return true;
            }
            Token before = tokens.get(index - 1);
            return before.kind == Kind.SYMBOL
                ? before.upper.equals(")") //$NON-NLS-1$
                : before.kind != Kind.WORD || BLOCK_WORDS.contains(before.upper) || Character.isDigit(before.upper.charAt(0));
        }

        // SET PASSWORD [FOR user] = value | TO value | value
        private int readSetPassword(int index, boolean strict) {
            int i = index;
            if (isWord(i, "FOR")) { //$NON-NLS-1$
                int end = Math.min(statementEnds[i], i + 12);
                while (i < end && !isSymbol(i, "=") && !isWord(i, "TO")) { //$NON-NLS-1$ //$NON-NLS-2$
                    i++;
                }
            }
            if (isSymbol(i, "=") || isWord(i, "TO")) { //$NON-NLS-1$ //$NON-NLS-2$
                i++;
            }
            return readReplaced(readValue(i, strict, strict), strict);
        }

        // IDENTIFIED BY value [REPLACE old], IDENTIFIED WITH plugin BY|AS|USING value [, plugin BY value]
        private int readIdentified(int index, boolean bare, boolean account) {
            int i = index;
            if (isWord(i, "WITH", "VIA")) { //$NON-NLS-1$ //$NON-NLS-2$
                i += 2;
                if (!isWord(i, "BY", "AS", "USING")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    return Math.min(i, tokens.size());
                }
            }
            if (isWord(i, "BY", "AS", "USING")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                boolean by = isWord(i, "BY"); //$NON-NLS-1$
                i++;
                if (isWord(i, "PASSWORD", "VALUES") && !isSymbol(i + 1, "(")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    i++;
                }
                i = readReplaced(readValue(i, bare && by, bare), bare);
                while ((isWord(i, "OR", "AND") || isSymbol(i, ",")) && isWord(i + 2, "BY", "USING", "AS")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
                    i = readValue(i + 3, false, bare);
                }
                return i;
            }
            if (i < tokens.size() && tokens.get(i).kind == Kind.STRING) {
                return readValue(i, false, bare);
            }
            if (account && i < statementEnds[i] && !isWord(i, "EXTERNALLY", "GLOBALLY")) { //$NON-NLS-1$ //$NON-NLS-2$
                return cutStatement(i, tokens.get(i).start);
            }
            return i;
        }

        // ALTER USER ... IDENTIFIED BY new REPLACE old
        private int readReplaced(int index, boolean bare) {
            return isWord(index, "REPLACE") ? readValue(index + 1, bare, bare) : index; //$NON-NLS-1$
        }

        // OPENROWSET('provider', 'server'; 'user'; 'password', ...)
        private int readOpenRowset(int index) {
            int separators = 0;
            int end = Math.min(tokens.size(), index + 9);
            for (int i = index; i < end; i++) {
                Token token = tokens.get(i);
                if (token.kind == Kind.END && ++separators == 2) {
                    return readValue(i + 1, false, false);
                }
                if (token.kind != Kind.END && token.kind != Kind.STRING && !token.upper.equals("(") && !token.upper.equals(",")) { //$NON-NLS-1$ //$NON-NLS-2$
                    break;
                }
            }
            return index;
        }

        // The commands of SQL*Plus (CONNECT user/password@db) and DB2 (CONNECT TO db USER u USING password)
        private int readConnect(int index) {
            int end = statementEnds[Math.min(index, tokens.size())];
            for (int i = index; i < end && !(i > index && tokens.get(i).lineStart); i++) {
                if (isWord(i, "USING")) { //$NON-NLS-1$
                    return readValue(i + 1, true, true);
                }
                if (isSymbol(i, "/") && i > index && i + 1 < end && tokens.get(i).end == tokens.get(i + 1).start) { //$NON-NLS-1$
                    int stop = i + 1;
                    while (stop < end && !tokens.get(stop).lineStart && !(isSymbol(stop, "@") || tokens.get(stop).upper.startsWith("@"))) { //$NON-NLS-1$ //$NON-NLS-2$
                        stop++;
                    }
                    addSecret(tokens.get(i + 1).start, tokens.get(stop - 1).end, MASK);
                    return stop;
                }
            }
            return index;
        }

        /**
         * The arguments of a login procedure ({@code EXEC sp_addlogin 'u', 'p'}, also by name) or of a function (inside its
         * parentheses): masks the ones at the positions and the ones with a secret name.
         */
        private int readArguments(int index, @NotNull Set<Integer> positions, boolean procedure) {
            int i = index;
            if (procedure && isSymbol(i, "]")) { //$NON-NLS-1$
                i++;
            }
            int depth = i < tokens.size() ? tokens.get(i).depth : 0;
            int position = 1;
            boolean argumentStart = true;
            while (i < tokens.size() && tokens.get(i).kind != Kind.END && tokens.get(i).depth >= depth) {
                Token token = tokens.get(i);
                if (procedure && token.kind == Kind.WORD && STARTERS.contains(token.upper)) {
                    return i;
                }
                if (token.depth == depth && isSymbol(i, ",")) { //$NON-NLS-1$
                    position++;
                    argumentStart = true;
                    i++;
                    continue;
                }
                boolean named = argumentStart && token.kind == Kind.WORD && (isSymbol(i + 1, "=") || isSymbol(i + 1, "=>")); //$NON-NLS-1$ //$NON-NLS-2$
                boolean secret = named
                    ? isSecretName(token.upper) || token.upper.equals("@NEW") || token.upper.equals("@OLD") //$NON-NLS-1$ //$NON-NLS-2$
                    : argumentStart && positions.contains(position);
                if (named) {
                    i += 2;
                }
                if (secret) {
                    boolean strict = procedure || i < tokens.size() && tokens.get(i).kind == Kind.STRING;
                    i = Math.max(readValue(i, procedure, strict), named ? i : i + 1);
                } else if (i < tokens.size() && (tokens.get(i).kind == Kind.STRING || tokens.get(i).kind == Kind.NAME)) {
                    i = readQuoted(i);
                } else if (!named) {
                    i++;
                }
                argumentStart = false;
            }
            return i;
        }

        /**
         * A name that ends in a secret word: PASSWORD 'x', PASSWORD = 'x', @password = 'x', v_password VARCHAR2(10) := 'x'.
         * The same words name columns, so = counts only in a credential statement or after a variable, and a value without an
         * operator only there or in a list of options.
         */
        private int readOption(int index) {
            Token name = tokens.get(index);
            int i = index + 1;
            boolean variable = name.upper.startsWith("@"); //$NON-NLS-1$
            boolean strict = context != null && context.strict;
            boolean bare = strict && context.account;
            boolean start = fragment && (index == 0 || index == 1 && isWord(0, "WITH")); //$NON-NLS-1$
            boolean byPassword = isWord(index - 1, "BY") && isWord(index - 2, "ENCRYPTION", "DECRYPTION"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            if (i >= tokens.size()) {
                open = context != null && name.upper.equals("PASSWORD"); //$NON-NLS-1$
                return i;
            }
            Token next = tokens.get(i);
            if (next.kind == Kind.STRING) {
                return context != null || name.depth > 0 || start || byPassword ? readValue(i, false, strict || byPassword) : i;
            }
            if (isSymbol(i, ":=") || isSymbol(i, "=>")) { //$NON-NLS-1$ //$NON-NLS-2$
                return readValue(i + 1, false, false);
            }
            if (isSymbol(i, "=")) { //$NON-NLS-1$
                if (context != null || byPassword || start) {
                    return readValue(i + 1, strict, strict || byPassword);
                }
                return variable ? readValue(i + 1, false, false) : i;
            }
            if (name.kind == Kind.WORD && next.kind == Kind.WORD && !bare) {
                // The declaration of a variable: a type, its length, then the value
                int type = isWord(i, "AS") ? i + 2 : i + 1; //$NON-NLS-1$
                if (isSymbol(type, "(")) { //$NON-NLS-1$
                    int end = Math.min(tokens.size(), type + 6);
                    while (type < end && !isSymbol(type, ")")) { //$NON-NLS-1$
                        type++;
                    }
                    type++;
                }
                return isSymbol(type, ":=") || variable && isSymbol(type, "=") ? readValue(type + 1, false, false) : i; //$NON-NLS-1$ //$NON-NLS-2$
            }
            if (!bare || !name.upper.equals("PASSWORD")) { //$NON-NLS-1$
                return i;
            }
            if (next.kind == Kind.WORD && NOT_VALUES.contains(next.upper) || next.kind == Kind.END || isSymbol(i, ",") || isSymbol(i, ")")) { //$NON-NLS-1$ //$NON-NLS-2$
                return i;
            }
            return readValue(i, true, true);
        }

        /**
         * Masks the value that starts at the token.
         *
         * @param bare   the value can be written without quotes
         * @param strict cut the rest of the statement when the value or its end is not understood
         * @return the token to go on with
         */
        private int readValue(int index, boolean bare, boolean strict) {
            int i = index;
            while (isSymbol(i, "(")) { //$NON-NLS-1$
                i++;
            }
            if (i >= tokens.size()) {
                open = true;
                return tokens.size();
            }
            Token value = tokens.get(i);
            if (value.kind == Kind.END) {
                return i;
            }
            boolean quoted = true;
            if (text.startsWith(MASK, value.start)) {
                // Masked by an earlier reading, or a statement written with the mask of another one
                owner.placeholder = true;
                i = skipTo(i, value.start + MASK.length());
            } else if (value.kind == Kind.STRING || value.kind == Kind.NAME && (bare || text.charAt(value.start) == '"')) {
                i = maskQuoted(i);
            } else if (value.kind == Kind.WORD && value.upper.startsWith("0X")) { //$NON-NLS-1$
                addSecret(value.start, value.end, MASK);
                i++;
            } else if (value.kind == Kind.WORD && isSymbol(i + 1, "(")) { //$NON-NLS-1$
                // PASSWORD('x'), CONVERT(varbinary(256), 'x')
                int depth = value.depth;
                i += 2;
                while (i < tokens.size() && tokens.get(i).kind != Kind.END && tokens.get(i).depth > depth) {
                    i = tokens.get(i).kind == Kind.STRING || tokens.get(i).kind == Kind.NAME ? maskQuoted(i) : i + 1;
                }
                return isSymbol(i, ")") ? i + 1 : i; //$NON-NLS-1$
            } else if (value.kind == Kind.WORD && isSymbol(i + 1, "=")) { //$NON-NLS-1$
                // CREDENTIALS = (AWS_KEY_ID = 'x' AWS_SECRET_KEY = 'x')
                return i;
            } else if (value.kind == Kind.WORD) {
                if (!bare || value.upper.startsWith("@") || NOT_VALUES.contains(value.upper)) { //$NON-NLS-1$
                    return i;
                }
                int end = value.end;
                while (end < text.length() && !Character.isWhitespace(text.charAt(end)) && ";,)'\"".indexOf(text.charAt(end)) < 0) { //$NON-NLS-1$
                    end++;
                }
                addSecret(value.start, end, MASK);
                i = skipTo(i, end);
                quoted = false;
            } else if (value.kind == Kind.SYMBOL && ("?$&<{".contains(value.upper) || //$NON-NLS-1$
                value.upper.equals(":") && i + 1 < tokens.size() && tokens.get(i + 1).start == value.end)) { //$NON-NLS-1$
                // A parameter or a placeholder such as <password>
                return i + 1;
            } else {
                return strict ? cutStatement(i, value.start) : i;
            }
            return strict && !isValueEnd(i, quoted) ? cutStatement(i, tokens.get(i - 1).end) : i;
        }

        // What follows a value can't be the rest of it: a quote inside a password ends the string too early
        private boolean isValueEnd(int index, boolean quoted) {
            int end = statementEnds[Math.min(index, tokens.size())];
            if (end == tokens.size() && end > index && !tokens.get(end - 1).isClosed()) {
                return false;
            }
            if (index >= end) {
                return true;
            }
            Token next = tokens.get(index);
            return switch (next.kind) {
                case WORD -> quoted
                    ? next.start > tokens.get(index - 1).end
                    : FOLLOWERS.contains(next.upper) || STARTERS.contains(next.upper) || next.upper.startsWith("PASSWORD_"); //$NON-NLS-1$
                case SYMBOL -> ",)(|+=*".contains(next.upper) || next.upper.equals("||"); //$NON-NLS-1$ //$NON-NLS-2$
                default -> next.start > tokens.get(index - 1).end;
            };
        }

        // The value and the strings that continue it: 'a' 'b', 'a' || 'b', 'a' + 'b'
        private int maskQuoted(int index) {
            int i = index;
            while (true) {
                Token token = tokens.get(i);
                if (token.valueEnd > token.valueStart) {
                    String quote = token.kind == Kind.NAME ? text.substring(token.start, token.valueStart) : "'"; //$NON-NLS-1$
                    String prefix = token.kind == Kind.STRING && "Nn".indexOf(text.charAt(token.start)) >= 0 ? "N" : ""; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    if (text.substring(token.valueStart, token.valueEnd).equals(MASK)) {
                        owner.placeholder = true;
                    } else {
                        owner.addSecretText(text.substring(token.valueStart, token.valueEnd));
                        edits.add(new Edit(token.start, token.end, prefix + quote + MASK + (quote.equals("[") ? "]" : quote))); //$NON-NLS-1$ //$NON-NLS-2$
                    }
                }
                int next = i + 1;
                if (isSymbol(next, "||") || isSymbol(next, "+")) { //$NON-NLS-1$ //$NON-NLS-2$
                    next++;
                }
                if (next >= tokens.size() || tokens.get(next).kind != Kind.STRING || token.kind != Kind.STRING
                    || next == i + 1 && tokens.get(next).start == token.end) {
                    return i + 1;
                }
                i = next;
            }
        }

        private int skipTo(int index, int position) {
            int i = index;
            while (i < tokens.size() && tokens.get(i).start < position) {
                i++;
            }
            return i;
        }

        /**
         * Replaces the rest of the statement.
         *
         * @param index the first token that is cut
         * @param from  where the cut starts, at that token or right after the one before it
         * @return the token that ends the statement
         */
        private int cutStatement(int index, int from) {
            int endToken = statementEnds[index];
            int end = endToken > index ? tokens.get(endToken - 1).end : from;
            if (end > from) {
                if (text.startsWith(MASK, from)) {
                    owner.placeholder = true;
                }
                String cut = text.substring(from, end);
                if (!cut.strip().equals(MASK)) {
                    owner.addSecretText(cut);
                    for (String part : cut.split("[\\s'\"]+")) { //$NON-NLS-1$
                        owner.addSecretText(part);
                    }
                    Edit last = edits.isEmpty() ? null : edits.getLast();
                    if (last != null && last.end == from && last.text.equals(MASK)) {
                        // The value before the cut is masked already: one mask for both
                        edits.set(edits.size() - 1, new Edit(last.start, end, MASK));
                    } else {
                        edits.add(new Edit(from, end, MASK));
                    }
                }
            }
            return endToken;
        }

        private void addSecret(int start, int end, @NotNull String mask) {
            String value = text.substring(start, end);
            if (value.equals(MASK)) {
                owner.placeholder = true;
            } else {
                owner.addSecretText(value);
                edits.add(new Edit(start, end, mask));
            }
        }

        ////////////////////////////////////////////////////////// text in quotes

        /**
         * A string or a quoted name that is not a credential itself: the name of one ({@code 'password'='x'},
         * {@code "password" 'x'}), a connection string, or SQL.
         */
        private int readQuoted(int index) {
            Token token = tokens.get(index);
            String value = text.substring(token.valueStart, token.valueEnd);
            if (isSecretName(value)) {
                if (token.kind == Kind.NAME) {
                    return readOption(index);
                }
                if (isSymbol(index + 1, "=") && index + 2 < tokens.size() && tokens.get(index + 2).kind != Kind.WORD) { //$NON-NLS-1$
                    return readValue(index + 2, false, false);
                }
                return index + 1;
            }
            if (token.kind == Kind.NAME && PROCEDURES.containsKey(value.toUpperCase(Locale.ROOT))) {
                return readArguments(index + 1, PROCEDURES.get(value.toUpperCase(Locale.ROOT)), true);
            }
            boolean opened = readNested(
                token.valueStart, token.valueEnd, token.kind == Kind.STRING && isApostrophe(token), token.escapes, false);
            if (!opened || index + 1 >= tokens.size()) {
                open |= opened;
                return index + 1;
            }
            // The string ends where the credential should be: it is put together, or a quote ended the string too early
            if (isSymbol(index + 1, "||") || isSymbol(index + 1, "+")) { //$NON-NLS-1$ //$NON-NLS-2$
                return index + 2 < tokens.size() && tokens.get(index + 2).kind == Kind.STRING ? maskQuoted(index + 2) : index + 2;
            }
            Token next = tokens.get(index + 1);
            if (next.start == token.end && next.kind != Kind.END && !(next.kind == Kind.SYMBOL && ",):".contains(next.upper))) { //$NON-NLS-1$
                return cutStatement(index + 1, token.end);
            }
            return index + 1;
        }

        private boolean isApostrophe(@NotNull Token token) {
            return text.charAt(token.valueStart - 1) == '\'';
        }

        /**
         * Masks what stands inside a string or a comment.
         *
         * @return whether it ends where a credential should follow
         */
        private boolean readNested(int start, int end, boolean apostrophes, boolean escapes, boolean comment) {
            String value = text.substring(start, end);
            if (nesting >= MAX_DEPTH || !hasHint(value)) {
                return false;
            }
            String plain = apostrophes ? value.replace("''", "'") : value; //$NON-NLS-1$ //$NON-NLS-2$
            if (escapes) {
                plain = plain.replace("\\'", "'"); //$NON-NLS-1$ //$NON-NLS-2$
            }
            Scan nested = new Scan(owner, plain, backslash, nesting + 1, comment);
            String masked = AISecretMask.maskConnectionString(nested.run());
            if (!masked.equals(plain)) {
                edits.add(new Edit(start, end, apostrophes ? masked.replace("'", "''") : masked)); //$NON-NLS-1$ //$NON-NLS-2$
            }
            return nested.open;
        }

        @NotNull
        private String applyEdits() {
            if (edits.isEmpty()) {
                return text;
            }
            // The comments are read with the tokens, the values after them
            edits.sort((a, b) -> Integer.compare(a.start, b.start));
            StringBuilder result = new StringBuilder(text.length());
            int copied = 0;
            for (Edit edit : edits) {
                if (edit.start < copied) {
                    continue;
                }
                result.append(text, copied, edit.start).append(edit.text);
                copied = edit.end;
            }
            return result.append(text, copied, text.length()).toString();
        }

        ////////////////////////////////////////////////////////// tokens

        private boolean isWord(int index, @NotNull String... words) {
            if (index < 0 || index >= tokens.size() || tokens.get(index).kind != Kind.WORD) {
                return false;
            }
            for (String word : words) {
                if (tokens.get(index).upper.equals(word)) {
                    return true;
                }
            }
            return false;
        }

        private boolean isSymbol(int index, @NotNull String symbol) {
            return index >= 0 && index < tokens.size() && tokens.get(index).kind == Kind.SYMBOL && tokens.get(index).upper.equals(symbol);
        }

        private void tokenize() {
            int length = text.length();
            int depth = 0;
            boolean lineStart = true;
            int i = 0;
            while (i < length) {
                char c = text.charAt(i);
                if (c == '\n' || c == '\r') {
                    lineStart = true;
                    i++;
                    continue;
                }
                if (Character.isWhitespace(c)) {
                    i++;
                    continue;
                }
                int comment = findCommentEnd(i);
                if (comment > i) {
                    boolean closed = c == '/' && comment >= i + 4 && text.startsWith("*/", comment - 2); //$NON-NLS-1$
                    readNested(i + (c == '#' ? 1 : 2), closed ? comment - 2 : comment, false, false, true);
                    i = comment;
                    continue;
                }
                Token token = readToken(i, depth, lineStart);
                if (token.kind == Kind.SYMBOL && token.upper.equals("(")) { //$NON-NLS-1$
                    depth++;
                } else if (token.kind == Kind.SYMBOL && token.upper.equals(")") && depth > 0) { //$NON-NLS-1$
                    depth--;
                    token = new Token(token.kind, token.upper, token.start, token.valueStart, token.valueEnd, token.end, false, depth, lineStart);
                } else if (token.kind == Kind.END) {
                    depth = 0;
                }
                tokens.add(token);
                lineStart = false;
                i = token.end;
            }
        }

        // The end of a comment that starts here, or -1. # is one in MySQL only: #name is a temporary table of SQL Server
        private int findCommentEnd(int start) {
            if (text.startsWith("/*", start)) { //$NON-NLS-1$
                int end = text.indexOf("*/", start + 2); //$NON-NLS-1$
                return end < 0 ? text.length() : end + 2;
            }
            boolean hash = text.charAt(start) == '#' && (start == 0 || Character.isWhitespace(text.charAt(start - 1)))
                && start + 1 < text.length() && Character.isWhitespace(text.charAt(start + 1));
            if (!hash && !text.startsWith("--", start)) { //$NON-NLS-1$
                return -1;
            }
            int end = start + (hash ? 1 : 2);
            while (end < text.length() && text.charAt(end) != '\n' && text.charAt(end) != '\r') {
                end++;
            }
            return end;
        }

        @NotNull
        private Token readToken(int start, int depth, boolean lineStart) {
            char c = text.charAt(start);
            if (c == '\'') {
                return readString(start, start, backslash, depth, lineStart);
            }
            if (c == '"' || c == '`') {
                return readClosed(Kind.NAME, start, start + 1, c, backslash && c == '"', depth, lineStart);
            }
            if (c == '[' && start + 1 < text.length() && isWordPart(text.charAt(start + 1)) && !Character.isDigit(text.charAt(start + 1))) {
                return readClosed(Kind.NAME, start, start + 1, ']', false, depth, lineStart);
            }
            if (c == '$') {
                int tagEnd = start + 1;
                while (tagEnd < text.length() && (Character.isLetterOrDigit(text.charAt(tagEnd)) || text.charAt(tagEnd) == '_')) {
                    tagEnd++;
                }
                if (tagEnd < text.length() && text.charAt(tagEnd) == '$' && !Character.isDigit(text.charAt(start + 1))) {
                    String tag = text.substring(start, tagEnd + 1);
                    int close = text.indexOf(tag, tagEnd + 1);
                    int valueEnd = close < 0 ? text.length() : close;
                    return new Token(Kind.STRING, "", start, tagEnd + 1, valueEnd, close < 0 ? valueEnd : close + tag.length(), false, depth, lineStart); //$NON-NLS-1$
                }
            }
            if (isWordPart(c)) {
                int end = start + 1;
                while (end < text.length() && isWordPart(text.charAt(end))) {
                    end++;
                }
                String word = text.substring(start, end).toUpperCase(Locale.ROOT);
                if (end < text.length() && text.charAt(end) == '\'') {
                    switch (word) {
                        case "N", "B", "X", "R" -> { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                            return readString(start, end, backslash, depth, lineStart);
                        }
                        case "E" -> { //$NON-NLS-1$
                            return readString(start, end, true, depth, lineStart);
                        }
                        case "Q", "NQ" -> { //$NON-NLS-1$ //$NON-NLS-2$
                            return readOracleString(start, end, depth, lineStart);
                        }
                        default -> {
                            if (word.startsWith("_UTF") || word.startsWith("_LATIN") || word.equals("_BINARY")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                                return readString(start, end, backslash, depth, lineStart);
                            }
                        }
                    }
                } else if (word.equals("U") && text.startsWith("&'", end)) { //$NON-NLS-1$ //$NON-NLS-2$
                    return readString(start, end + 1, backslash, depth, lineStart);
                }
                return new Token(isBatchEnd(word, end, lineStart) ? Kind.END : Kind.WORD, word, start, start, end, end, false, depth, lineStart);
            }
            int end = start + 1;
            if (text.startsWith(":=", start) || text.startsWith("=>", start) || text.startsWith("||", start)) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                end++;
            }
            return new Token(c == ';' ? Kind.END : Kind.SYMBOL, text.substring(start, end), start, start, end, end, false, depth, lineStart);
        }

        // A line with GO, or GO and a count
        private boolean isBatchEnd(@NotNull String word, int end, boolean lineStart) {
            if (!lineStart || !word.equals("GO")) { //$NON-NLS-1$
                return false;
            }
            int i = end;
            while (i < text.length() && text.charAt(i) != '\n' && text.charAt(i) != '\r') {
                if (!Character.isWhitespace(text.charAt(i)) && !Character.isDigit(text.charAt(i))) {
                    return false;
                }
                i++;
            }
            return true;
        }

        private static boolean isWordPart(char c) {
            return Character.isLetterOrDigit(c) || c == '_' || c == '@' || c == '#' || c == '$';
        }

        @NotNull
        private Token readString(int start, int quote, boolean escapes, int depth, boolean lineStart) {
            return readClosed(Kind.STRING, start, quote + 1, '\'', escapes, depth, lineStart);
        }

        // q'[...]'
        @NotNull
        private Token readOracleString(int start, int quote, int depth, boolean lineStart) {
            if (quote + 1 >= text.length()) {
                return readString(start, quote, false, depth, lineStart);
            }
            int pair = "[{(<".indexOf(text.charAt(quote + 1)); //$NON-NLS-1$
            char closing = pair < 0 ? text.charAt(quote + 1) : "]})>".charAt(pair); //$NON-NLS-1$
            int close = text.indexOf(closing + "'", quote + 2); //$NON-NLS-1$
            int valueEnd = close < 0 ? text.length() : close;
            return new Token(Kind.STRING, "", start, Math.min(quote + 2, valueEnd), valueEnd, close < 0 ? valueEnd : close + 2, false, depth, lineStart); //$NON-NLS-1$
        }

        // Up to the closing quote, where a doubled one belongs to the text; without one up to the end
        @NotNull
        private Token readClosed(@NotNull Kind kind, int start, int valueStart, char quote, boolean escapes, int depth, boolean lineStart) {
            int i = valueStart;
            while (i < text.length()) {
                char c = text.charAt(i);
                if (escapes && c == '\\') {
                    i += 2;
                } else if (c != quote) {
                    i++;
                } else if (i + 1 < text.length() && text.charAt(i + 1) == quote) {
                    i += 2;
                } else {
                    return new Token(kind, "", start, valueStart, i, i + 1, escapes, depth, lineStart); //$NON-NLS-1$
                }
            }
            return new Token(kind, "", start, valueStart, text.length(), text.length(), escapes, depth, lineStart); //$NON-NLS-1$
        }
    }

    private final Set<String> secrets = new LinkedHashSet<>();
    private boolean placeholder;
    private final String masked;

    StatementSecrets(@NotNull String text) {
        String result = text;
        if (hasHint(text)) {
            // \' is a quote inside the string in MySQL and the end of the string elsewhere: each reading masks what it finds
            result = new Scan(this, text, false, 0, true).run();
            if (text.indexOf('\\') >= 0) {
                boolean found = placeholder;
                boolean changed = !result.equals(text);
                result = new Scan(this, result, true, 0, true).run();
                // The second reading also meets the masks of the first one
                placeholder = found || placeholder && !changed;
            }
        }
        masked = result;
    }

    /**
     * The text with the credentials replaced; the same text when there are none.
     */
    @NotNull
    String getMasked() {
        return masked;
    }

    /**
     * Whether the mask itself stands in the place of a credential.
     */
    boolean hasPlaceholder() {
        return placeholder;
    }

    /**
     * Masks the credentials of this text where another one, the server's error, repeats them.
     */
    @NotNull
    String maskIn(@NotNull String other) {
        String result = other;
        for (String secret : secrets) {
            result = result.replace(secret, MASK);
        }
        return result;
    }

    private void addSecretText(@NotNull String secret) {
        String value = secret.strip();
        if (value.length() >= MIN_SECRET_IN_ERROR && !MASK.contains(value)) {
            secrets.add(value);
        }
    }

    private static boolean hasHint(@NotNull String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        for (String hint : HINTS) {
            if (lower.contains(hint)) {
                return true;
            }
        }
        return false;
    }

    // password, sslpassword, @rmtpassword, api_key; not password_required, access_key_id
    static boolean isSecretName(@NotNull String text) {
        String name = text.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "").replace(".", ""); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
        if (name.length() > 64 || name.indexOf(' ') >= 0) {
            return false;
        }
        for (String ending : SECRET_ENDINGS) {
            if (name.endsWith(ending)) {
                return true;
            }
        }
        return false;
    }
}
