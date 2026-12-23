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

import java.util.function.UnaryOperator;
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
 */
public final class AISecretMask {

    private static final String MASK = "***"; //$NON-NLS-1$

    // A whole option name that ends in a secret word: password, sslpassword, api_key; not password_required, access_key_id
    private static final String SECRET_NAME =
        "(?<![\\w.\\-])[\\w.\\-]*(?:password|passwd|passphrase|pwd|secret|token|credentials?|" + //$NON-NLS-1$
            "(?:api|access|secret|private|account|auth|shared)[_\\-.]?key)(?![\\w.\\-])"; //$NON-NLS-1$

    // password 'x' (PostgreSQL OPTIONS, PASSWORD clauses). The driver writes OPTIONS without doubling a quote in the value, so
    // the value ends at a quote that an option list can go on or end after; without one, at the first single quote
    private static final Pattern OPTION = Pattern.compile(
        "(?is)(" + SECRET_NAME + "\"?\\s+)" + //$NON-NLS-1$ //$NON-NLS-2$
            "(?:'.*?'(?=\\s*(?:,?\\s*\"?\\w+\"?\\s+['\\d]|\\)\\s*(?:[;)]|\\R|$)|;|$))|'(?:[^']|'')*')"); //$NON-NLS-1$
    // 'hive.sql.dbcp.password'='x', "password" = "x", "password": "x"
    private static final Pattern QUOTED_NAME = Pattern.compile(
        "(?i)((['\"])" + SECRET_NAME + "\\2\\s*[=:]\\s*)(['\"])(?:\\\\.|\\3\\3|(?!\\3).)*\\3", Pattern.DOTALL); //$NON-NLS-1$ //$NON-NLS-2$
    private static final Pattern IDENTIFIED_BY = Pattern.compile(
        "(?i)(\\bIDENTIFIED\\s+BY\\s+(?:PASSWORD\\s+|VALUES\\s+)?)(?:'(?:[^']|'')*'|\"[^\"]*\"|[^\\s;'\"]+)"); //$NON-NLS-1$
    // The strings of a definition that hold a connection: MySQL/MariaDB CONNECTION, OPTION_LIST and COMMENT (Spider)
    private static final Pattern CONNECTION_STRING = Pattern.compile(
        "(?i)(\\b(?:CONNECTION|OPTION_LIST|COMMENT)[`\"]?\\s*=?\\s*')((?:[^'\\\\]|''|\\\\.)*)(?=')", Pattern.DOTALL); //$NON-NLS-1$

    // password=x, pwd={x}
    private static final Pattern ASSIGNMENT = Pattern.compile(
        "(?i)(" + SECRET_NAME + "\\s*=\\s*)(?:\"[^\"]*\"|'[^']*'|\\{[^}]*}|[^\\s&;,)'\"|]+)"); //$NON-NLS-1$ //$NON-NLS-2$
    // password "x" (Spider)
    private static final Pattern COMMENT_OPTION = Pattern.compile(
        "(?i)(" + SECRET_NAME + "\\s+)(?:\"[^\"]*\"|'[^']*')"); //$NON-NLS-1$ //$NON-NLS-2$
    // scheme://user:x@host; the password may hold an @
    private static final Pattern URL_USER = Pattern.compile("(://[^:/@\\s'\"]*:)[^\\s'\"]*@"); //$NON-NLS-1$
    // user:x@host without the scheme, as a driver's parser quotes a part of the URL
    private static final Pattern HOST_USER = Pattern.compile("(?<![\\w:/])([\\w.%+\\-]+:)[^\\s'\"/]+@"); //$NON-NLS-1$
    // jdbc:oracle:thin:user/x@host
    private static final Pattern ORACLE_USER = Pattern.compile("(?i)(\\boracle:\\w+:[^/\\s'\"@]*/)[^\\s'\"]*@"); //$NON-NLS-1$
    // jdbc:cubrid:host:port:database:user:x:
    private static final Pattern CUBRID_USER = Pattern.compile("(?i)(\\bcubrid:(?:[^:\\s]*:){4})[^:\\s]+(?=:)"); //$NON-NLS-1$

    private AISecretMask() {
    }

    /**
     * An object's definition (DDL) with the credentials of its options masked. Not for a routine, trigger or view, whose
     * definition is SQL the user wrote.
     */
    @NotNull
    public static String maskDefinition(@NotNull String ddl) {
        String text = replace(OPTION, ddl, "'" + MASK + "'"); //$NON-NLS-1$ //$NON-NLS-2$
        text = QUOTED_NAME.matcher(text).replaceAll("$1$3" + Matcher.quoteReplacement(MASK) + "$3"); //$NON-NLS-1$ //$NON-NLS-2$
        text = replace(IDENTIFIED_BY, text, "'" + MASK + "'"); //$NON-NLS-1$ //$NON-NLS-2$
        return replaceValue(CONNECTION_STRING, text, AISecretMask::maskComment);
    }

    /**
     * An object's comment with the credentials masked: MariaDB's Spider engine reads the remote server's from the table comment.
     */
    @NotNull
    public static String maskComment(@NotNull String comment) {
        return replace(COMMENT_OPTION, maskConnectionText(comment), "\"" + MASK + "\""); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * A text that may hold a connection URL or connection properties (an error, a database name typed with properties) with
     * the passwords in them masked.
     */
    @NotNull
    public static String maskConnectionText(@NotNull String text) {
        String result = replace(URL_USER, text, MASK + "@"); //$NON-NLS-1$
        result = replace(ORACLE_USER, result, MASK + "@"); //$NON-NLS-1$
        result = replace(HOST_USER, result, MASK + "@"); //$NON-NLS-1$
        result = replace(CUBRID_USER, result, MASK);
        result = QUOTED_NAME.matcher(result).replaceAll("$1$3" + Matcher.quoteReplacement(MASK) + "$3"); //$NON-NLS-1$ //$NON-NLS-2$
        return replace(ASSIGNMENT, result, MASK);
    }

    /**
     * {@link #maskConnectionText} for a value that may be missing.
     */
    @Nullable
    public static String maskNullable(@Nullable String text) {
        return text == null ? null : maskConnectionText(text);
    }

    // Keeps the pattern's first group, what precedes the credential
    @NotNull
    private static String replace(@NotNull Pattern pattern, @NotNull String text, @NotNull String mask) {
        return pattern.matcher(text).replaceAll("$1" + Matcher.quoteReplacement(mask)); //$NON-NLS-1$
    }

    @NotNull
    private static String replaceValue(@NotNull Pattern pattern, @NotNull String text, @NotNull UnaryOperator<String> mask) {
        return pattern.matcher(text).replaceAll(m -> Matcher.quoteReplacement(m.group(1) + mask.apply(m.group(2))));
    }
}
