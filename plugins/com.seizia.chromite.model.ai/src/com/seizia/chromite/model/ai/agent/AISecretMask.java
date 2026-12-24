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

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Masks the credentials that object definitions, comments and connection errors carry, before an agent tool returns them.
 *
 * 설계: 외부 표·외부 서버의 옵션, 표의 {@code CONNECTION}·주석, 연결 URL은 다른 서버의 비밀번호를 담을 수 있는데, 도구 결과는 AI 제공자로 간다.
 * 화면의 DDL 탭은 그대로여야 하므로 모델이나 DDL 생성기가 아니라 도구가 결과를 만들 때 이 클래스로 가린다. 글만 보고 찾는 까닭은 도구가 DB 종류를
 * 모르고, 정의 글이 서버({@code SHOW CREATE TABLE})나 드라이버에서 이미 만들어져 오기 때문이다. 비밀번호가 놓이는 자리만 고른다: 열 이름이
 * {@code password}인 표의 기본값이나 CHECK 조건은 비밀번호가 아니라 정의다. 값의 끝이 분명하지 않으면 더 넓게 가린다. 쿼리 문장, 루틴·트리거·뷰의
 * 본문, 쿼리 결과에는 쓰지 않는다: 사용자가 쓴 글과 데이터이고, 가린 본문을 다시 실행하면 개체가 망가진다
 * (docs/chromite/ai-agent.md "저장된 비밀번호 가리기").
 *
 * 변경 이력:
 * - 2026-12-24 최초 작성 (작업 703)
 * - 2026-12-25 겹쳐 쓴 따옴표와 역슬래시로 적은 따옴표를 값의 일부로 읽음, 닫히지 않은 값은 글 끝까지 가림 (결함 706): 비밀번호 안의 따옴표 뒤가
 *   남던 문제. 글자를 담는 반복은 되돌아가지 않는 수량자({@code *+})로 쓴다: 긴 글에서 느려지거나 스택이 넘치지 않는다
 * - 2026-12-25 앞의 이름이나 값이 {@code token '}처럼 끝나도 그 뒤의 진짜 비밀번호를 가림 (결함 713): 외부 서버의 DDL에 TYPE과 VERSION의 글이
 *   생겨 그런 자리가 늘었다
 */
public final class AISecretMask {

    private static final String MASK = "***"; //$NON-NLS-1$

    private static final String SECRET_WORD =
        "(?:password|passwd|passphrase|pwd|secret|token|credentials?|" + //$NON-NLS-1$
            "(?:api|access|secret|private|account|auth|shared)[_\\-.]?key)"; //$NON-NLS-1$
    // A whole option name that ends in a secret word: password, sslpassword, api_key; not password_required, access_key_id
    private static final String SECRET_NAME = "(?<![\\w.\\-])[\\w.\\-]*" + SECRET_WORD + "(?![\\w.\\-])"; //$NON-NLS-1$ //$NON-NLS-2$

    // The rest of a text after an opening quote that is not closed. Before a space or a separator the quote is taken as a closing
    // one: 'the password ', 'jdbc:x?password='
    private static final String UNCLOSED = "(?=[^\\s,;)])[\\s\\S]*+\\z"; //$NON-NLS-1$

    // PostgreSQL's option list goes on or ends
    private static final String LIST_GOES_ON = "\\s*(?:,\\s*(?:\\w+|\"(?:[^\"]|\"\")*+\")\\s+'|\\)\\s*(?:;|\\R|\\z))"; //$NON-NLS-1$

    // A string literal. '' is a quote in the value. \' is one too (MySQL, ClickHouse), but where PostgreSQL's option list goes on
    // after it, \ is the value's last character. In \'' the quotes are a doubled one, unless the next clause of ClickHouse
    // (USER 'u' without a comma) follows
    private static final String LITERAL_REST =
        "(?:(?:[^'\\\\]|''|\\\\\\\\|" + //$NON-NLS-1$
            "\\\\'(?!" + LIST_GOES_ON + ")(?!'(?!\\s+\\w+\\s+'(?!'|" + LIST_GOES_ON + ")))|\\\\)*+'|" + UNCLOSED + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    private static final String LITERAL = "'" + LITERAL_REST; //$NON-NLS-1$

    // password 'x' (PostgreSQL OPTIONS, PASSWORD clauses). A name or a value before it may end like one (TYPE 'my token '): then
    // the quote that seems to end the value follows a secret name itself and starts the real one
    private static final Pattern OPTION = Pattern.compile("(?i)(" + SECRET_NAME + "\"?\\s+)" + LITERAL + //$NON-NLS-1$ //$NON-NLS-2$
        "(?:(?<=" + SECRET_WORD + "\"?\\s{1,9}')" + LITERAL_REST + ")*+"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    // 'hive.sql.dbcp.password'='x', "password" = "x", "password": "x"
    private static final Pattern QUOTED_NAME = Pattern.compile(
        "(?i)((['\"])" + SECRET_NAME + "\\2\\s*[=:]\\s*)(['\"])(?:(?:\\\\.|\\3\\3|(?!\\3).)*+\\3|" + UNCLOSED + ")", Pattern.DOTALL); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    private static final Pattern IDENTIFIED_BY = Pattern.compile(
        "(?i)(\\bIDENTIFIED\\s+BY\\s+(?:PASSWORD\\s+|VALUES\\s+)?)" + //$NON-NLS-1$
            "(?:" + LITERAL + "|\"(?:(?:[^\"]|\"\")*+\"|" + UNCLOSED + ")|[^\\s;'\"]+)"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    // The strings of a definition that hold a connection: MySQL/MariaDB CONNECTION, OPTION_LIST and COMMENT (Spider)
    private static final Pattern CONNECTION_STRING = Pattern.compile(
        "(?i)(\\b(CONNECTION|OPTION_LIST|COMMENT)[`\"]?\\s*+(?:=\\s*+)?')((?:[^'\\\\]|''|\\\\.)*+)", Pattern.DOTALL); //$NON-NLS-1$

    // password "x" (Spider)
    private static final Pattern COMMENT_OPTION = Pattern.compile(
        "(?i)(" + SECRET_NAME + "\\s+)(?:\"(?:(?:[^\"\\\\]|\"\"|\\\\.)*+\"|" + UNCLOSED + //$NON-NLS-1$ //$NON-NLS-2$
            ")|'(?:(?:[^'\\\\]|''|\\\\.)*+'|" + UNCLOSED + "))", Pattern.DOTALL); //$NON-NLS-1$ //$NON-NLS-2$
    // user:x@host without the scheme, as a driver's parser quotes a part of the URL
    private static final Pattern HOST_USER = Pattern.compile(
        "(?<![\\w.%+\\-])(?:(?<![:/])[\\w.%+\\-]++|\\w*+[.%+\\-][\\w.%+\\-]++):(?=[^@])"); //$NON-NLS-1$
    // jdbc:cubrid:host:port:database:user:x:
    private static final Pattern CUBRID_USER = Pattern.compile("(?i)(\\bcubrid:(?:[^:\\s]*:){4})[^:\\s]+(?=:)"); //$NON-NLS-1$

    /**
     * Where a text with a connection comes from: it decides whether a quote in it can belong to a password.
     */
    private enum Source {
        /**
         * An error or a setting: a quote ends the value, as messages quote URLs, except '' and \' inside it (SQL in the message).
         */
        MESSAGE("(?:''|\\\\')(?=" + Source.VALUE + ")(?<![:=/]['\\\\]'(?=@))"), //$NON-NLS-1$ //$NON-NLS-2$
        /**
         * An object's comment, prose or Spider's options: quotes belong to the value when it goes on after them, but '' alone
         * is an empty name (u:''@'h').
         */
        COMMENT("['\"]++(?=" + Source.VALUE + ")(?<![:=/]['\"]{1,2}(?=@))"), //$NON-NLS-1$ //$NON-NLS-2$
        /**
         * The whole connection string of a table: nothing quotes a part of it.
         */
        CONNECTION("['\"]"); //$NON-NLS-1$

        private static final String VALUE = "[^\\s&;,)'\"|]"; //$NON-NLS-1$

        // scheme://user:x@host; the password may hold an @
        private final Pattern urlUser;
        // jdbc:oracle:thin:user/x@host
        private final Pattern oracleUser;
        // What can stand between the user and the host's @, with and without a /
        private final Pattern urlPassword;
        private final Pattern hostPassword;
        // password=x, pwd={x}, password='x'
        private final Pattern assignment;

        Source(@NotNull String innerQuote) {
            String user = "(?:[^:/@\\s'\"]|" + innerQuote + ")*+"; //$NON-NLS-1$ //$NON-NLS-2$
            urlUser = Pattern.compile("://" + user + ":"); //$NON-NLS-1$ //$NON-NLS-2$
            oracleUser = Pattern.compile("(?i)\\boracle:\\w+:(?:[^:/@\\s'\"]|" + innerQuote + ")*+/"); //$NON-NLS-1$ //$NON-NLS-2$
            urlPassword = Pattern.compile("(?:" + innerQuote + "|[^\\s'\"])*+"); //$NON-NLS-1$ //$NON-NLS-2$
            hostPassword = Pattern.compile("(?:" + innerQuote + "|[^\\s'\"/])*+"); //$NON-NLS-1$ //$NON-NLS-2$
            assignment = Pattern.compile(
                "(?i)(" + SECRET_NAME + "\\s*=\\s*)(?:" + quoted('"') + "|" + quoted('\'') + "|\\{(?:[^}]|}})*+(?:}|\\z)|" + //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                    "(?!['\"])(?:" + innerQuote + "|\\\\['\"](?=" + VALUE + ")|\\\\(?!['\"])|[^\\s&;,)'\"|\\\\])++)", Pattern.DOTALL); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }

        // The value in quotes, or in doubled ones when the whole text stands in a string literal
        @NotNull
        private static String quoted(char quote) {
            return ("Q(?:Q(?=" + VALUE + ")(?:[^Q]|Q(?!Q))*+QQ|(?:[^Q\\\\]|QQ|\\\\.)*+Q|" + UNCLOSED + ")") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                .replace('Q', quote);
        }
    }

    private AISecretMask() {
    }

    /**
     * An object's definition (DDL) with the credentials of its options masked. Not for a routine, trigger or view, whose
     * definition is SQL the user wrote.
     */
    @NotNull
    public static String maskDefinition(@NotNull String ddl) {
        // The strings first: what stands in them is written with their quoting
        String text = CONNECTION_STRING.matcher(ddl).replaceAll(m -> Matcher.quoteReplacement(m.group(1) + maskLiteralText(m.group(3),
            "COMMENT".equalsIgnoreCase(m.group(2)) ? Source.COMMENT : Source.CONNECTION))); //$NON-NLS-1$
        text = replace(OPTION, text, "'" + MASK + "'"); //$NON-NLS-1$ //$NON-NLS-2$
        text = QUOTED_NAME.matcher(text).replaceAll("$1$3" + Matcher.quoteReplacement(MASK) + "$3"); //$NON-NLS-1$ //$NON-NLS-2$
        return replace(IDENTIFIED_BY, text, "'" + MASK + "'"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * An object's comment with the credentials masked: MariaDB's Spider engine reads the remote server's from the table comment.
     */
    @NotNull
    public static String maskComment(@NotNull String comment) {
        return maskString(comment, Source.COMMENT);
    }

    /**
     * A text that may hold a connection URL or connection properties (an error, a database name typed with properties) with
     * the passwords in them masked.
     */
    @NotNull
    public static String maskConnectionText(@NotNull String text) {
        return maskConnection(text, Source.MESSAGE);
    }

    /**
     * {@link #maskConnectionText} for a value that may be missing.
     */
    @Nullable
    public static String maskNullable(@Nullable String text) {
        return text == null ? null : maskConnectionText(text);
    }

    @NotNull
    private static String maskString(@NotNull String text, @NotNull Source source) {
        return replace(COMMENT_OPTION, maskConnection(text, source), "\"" + MASK + "\""); //$NON-NLS-1$ //$NON-NLS-2$
    }

    @NotNull
    private static String maskConnection(@NotNull String text, @NotNull Source source) {
        String result = replaceUser(source.urlUser, source.urlPassword, text);
        result = replaceUser(source.oracleUser, source.urlPassword, result);
        result = replaceUser(HOST_USER, source.hostPassword, result);
        result = replace(CUBRID_USER, result, MASK);
        result = QUOTED_NAME.matcher(result).replaceAll("$1$3" + Matcher.quoteReplacement(MASK) + "$3"); //$NON-NLS-1$ //$NON-NLS-2$
        return replace(source.assignment, result, MASK);
    }

    /**
     * Masks a string that stands in a definition as the inside of a literal. The quotes and backslashes of the literal are
     * taken off first: a quote of the password must not look like the end of the value. Without a credential the text stays as
     * it was written.
     */
    @NotNull
    private static String maskLiteralText(@NotNull String literal, @NotNull Source source) {
        StringBuilder plain = new StringBuilder(literal.length());
        for (int i = 0; i < literal.length(); i++) {
            char c = literal.charAt(i);
            if (i + 1 < literal.length()) {
                char next = literal.charAt(i + 1);
                if (c == '\'' && next == '\'' || c == '\\' && (next == '\\' || next == '\'' || next == '"')) {
                    c = next;
                    i++;
                }
            }
            plain.append(c);
        }
        String masked = maskString(plain.toString(), source);
        return masked.contentEquals(plain) ? literal : masked.replace("\\", "\\\\").replace("'", "''"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    }

    // Masks from the end of the user pattern to the last @ the password pattern reaches. Where it found no @, the users before
    // that place are not looked at again, so a long text is read once
    @NotNull
    private static String replaceUser(@NotNull Pattern user, @NotNull Pattern password, @NotNull String text) {
        StringBuilder result = new StringBuilder();
        Matcher userMatcher = user.matcher(text);
        Matcher passwordMatcher = password.matcher(text).useTransparentBounds(true);
        int copied = 0;
        int searchFrom = 0;
        int readTo = 0;
        while (searchFrom < text.length() && userMatcher.find(searchFrom)) {
            int start = userMatcher.end();
            searchFrom = userMatcher.start() + 1;
            if (start < readTo) {
                continue;
            }
            passwordMatcher.region(start, text.length());
            readTo = passwordMatcher.lookingAt() ? passwordMatcher.end() : start;
            int at = readTo - 1;
            while (at >= start && text.charAt(at) != '@') {
                at--;
            }
            if (at >= start) {
                result.append(text, copied, start).append(MASK);
                copied = at;
                searchFrom = at + 1;
                readTo = 0;
            }
        }
        return result.append(text, copied, text.length()).toString();
    }

    // Keeps the pattern's first group, what precedes the credential
    @NotNull
    private static String replace(@NotNull Pattern pattern, @NotNull String text, @NotNull String mask) {
        return pattern.matcher(text).replaceAll("$1" + Matcher.quoteReplacement(mask)); //$NON-NLS-1$
    }
}
