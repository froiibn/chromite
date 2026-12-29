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
package com.seizia.chromite.model.connection;

import com.seizia.chromite.model.runtime.DBRShellCommandLine;
import org.jkiss.code.NotNull;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.BitSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A connection URL without its passwords, for logs, errors and questions. The rest stays, so that a mistake in it can be found.
 *
 * 설계: 드라이버마다 URL을 다르게 나누고, 틀린 URL도 보여야 하므로 한 드라이버의 문법으로 읽지 않는다. 비밀번호가 놓이는 자리는 셋이다: 주소 앞의
 * 로그인(user:password@host), 매개 변수(password=x), CUBRID의 다섯째 칸. 비밀번호 안에 구분 글자가 그대로 들어 있어 끝이 분명하지 않으면 더
 * 넓게 가린다. 변수로 들어온 비밀은 글만 보아서는 알 수 없으므로, 연결을 알면 {@link DataSourceVariableResolver#maskUrl}을 쓴다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1192, 1200, docs/chromite/connection-lifecycle.md "URL의 비밀번호 가리기")
 */
public final class ConnectionUrlMask {

    private static final String MASK = DBRShellCommandLine.MASK;
    private static final String H2_PREFIX = "jdbc:h2:"; //$NON-NLS-1$
    private static final String SCHEME_END = "://"; //$NON-NLS-1$

    // Encryption keys of SQLite builds with encryption; as a word they are no secret elsewhere
    private static final Set<String> KEY_NAMES = Set.of("key", "hexkey"); //$NON-NLS-1$ //$NON-NLS-2$
    private static final Pattern AUTH_KEY = Pattern.compile(".*auth[_.\\-]?key"); //$NON-NLS-1$

    // host, host:port, [IPv6]:port, server\instance:port and lists of them: a colon in it is no user's.
    // Possessive, so that a long list needs no stack
    private static final String HOST = "(?:\\[[^\\]]*+]|[^:,@\\[\\]]*+)(?::\\d*+)?+"; //$NON-NLS-1$
    private static final Pattern HOSTS = Pattern.compile(HOST + "(?:," + HOST + ")*+"); //$NON-NLS-1$ //$NON-NLS-2$
    private static final Pattern ORACLE_LOGIN = Pattern.compile("(?i)jdbc:oracle:\\w+:[^@/]*/"); //$NON-NLS-1$
    // jdbc:cubrid:host:port:database:user:password:
    private static final Pattern CUBRID_LOGIN = Pattern.compile(
        "(?i)(jdbc:cubrid[\\w-]*:(?:[^:]*:){4})((?!:(?:\\?|\\z)).+?)(?=(?::(?:\\?.*)?)?\\z)"); //$NON-NLS-1$
    private static final Pattern JDBC_PREFIX = Pattern.compile("(?i)jdbc:(?:sybase:Tds|[^:]*):"); //$NON-NLS-1$

    // user=me@server: this @ ends no login
    private static final Pattern USER_PARAMETER = Pattern.compile(
        "(?i)[?&;:,(]\\s*(?:user(?:[ _]?(?:name|id))?|uid|principal|email)\\s*=[^@&;]*@[\\w.\\-]*(?=[&;,)]|\\z)"); //$NON-NLS-1$
    private static final Pattern FIRST_PARAMETER = Pattern.compile("[?;:][\\w.$%\\- ]+="); //$NON-NLS-1$
    // A name with the character before it, which tells where the value ends; or a name in quotes (JSON)
    private static final Pattern PARAMETER = Pattern.compile(
        "(^|[^\\w.$%\\\\\\-])([\\w.$%\\\\\\-]+)\\s*=\\s*|([\"'])([\\w.\\-]+)\\3\\s*[:=]\\s*(?=[\"'])"); //$NON-NLS-1$
    private static final Pattern LIST_VALUE_END = Pattern.compile(",\\s*[\\w.$%\\-]+\\s*=|\\)(?=[(),/?\\]]|\\z)"); //$NON-NLS-1$
    private static final Pattern WORD_VALUE_END = Pattern.compile("\\s+[\\w.$%\\-]+\\s*="); //$NON-NLS-1$

    private ConnectionUrlMask() {
    }

    @NotNull
    public static String mask(@NotNull String url) {
        return url.regionMatches(true, 0, H2_PREFIX, 0, H2_PREFIX.length()) ? maskH2(url) : maskText(url);
    }

    /**
     * Both kinds are looked for in the whole text: the end of one may lie in the other when it is not clear.
     */
    @NotNull
    private static String maskText(@NotNull String text) {
        BitSet secrets = new BitSet(text.length());
        findLogin(text, secrets);
        findParameters(text, secrets);
        StringBuilder result = new StringBuilder();
        int copied = 0;
        for (int start = secrets.nextSetBit(0); start >= 0; start = secrets.nextSetBit(copied)) {
            result.append(text, copied, start).append(MASK);
            copied = secrets.nextClearBit(start);
        }
        return result.append(text.substring(copied)).toString();
    }

    private static void findLogin(@NotNull String url, @NotNull BitSet secrets) {
        Matcher cubrid = CUBRID_LOGIN.matcher(url);
        if (cubrid.lookingAt()) {
            secrets.set(cubrid.end(1), cubrid.end());
            return;
        }
        // As long as the URL
        String address = USER_PARAMETER.matcher(url).replaceAll(user -> Matcher.quoteReplacement(user.group().replace('@', '_')));
        int at = address.lastIndexOf('@');
        if (at < 0) {
            return;
        }
        Matcher oracle = ORACLE_LOGIN.matcher(address);
        if (oracle.lookingAt()) {
            hide(secrets, oracle.end(), at);
            return;
        }
        int scheme = address.indexOf(SCHEME_END);
        if (scheme < 0) {
            Matcher prefix = JDBC_PREFIX.matcher(address);
            int start = prefix.lookingAt() ? prefix.end() : 0;
            int colon = address.indexOf(':', start);
            // The colon of a Windows path is no login
            boolean path = colon >= 0 && colon + 1 < address.length()
                && "/\\".indexOf(address.charAt(colon + 1)) >= 0; //$NON-NLS-1$
            if (colon >= 0 && !path && hasLogin(address, start)) {
                hide(secrets, colon + 1, at);
            }
            return;
        }
        // Another URL may be the value of a parameter
        for (; scheme >= 0; scheme = address.indexOf(SCHEME_END, scheme + 1)) {
            int start = scheme + SCHEME_END.length();
            int colon = address.indexOf(':', start);
            if (colon >= 0 && hasLogin(address, start)) {
                hide(secrets, colon + 1, at);
                return;
            }
        }
    }

    /**
     * Whether an @ of this URL ends a login. It does before the first parameter. After it only when the
     * address is no host: then a password with a separator stands there.
     */
    private static boolean hasLogin(@NotNull String url, int start) {
        Matcher parameter = FIRST_PARAMETER.matcher(url);
        int end = parameter.find(start) ? parameter.start() : url.length();
        int at = url.indexOf('@', start);
        if (at >= 0 && at < end) {
            return true;
        }
        int addressEnd = start;
        while (addressEnd < url.length() && "/?;".indexOf(url.charAt(addressEnd)) < 0) { //$NON-NLS-1$
            addressEnd++;
        }
        return at >= 0 && !HOSTS.matcher(url.substring(start, addressEnd)).matches();
    }

    private static void hide(@NotNull BitSet secrets, int start, int end) {
        if (start < end) {
            secrets.set(start, end);
        }
    }

    private static void findParameters(@NotNull String url, @NotNull BitSet secrets) {
        Matcher parameter = PARAMETER.matcher(url);
        for (int from = 0; from <= url.length() && parameter.find(from); ) {
            from = parameter.end();
            boolean quotedName = parameter.group(4) != null;
            char before = quotedName || parameter.group(1).isEmpty() ? ' ' : parameter.group(1).charAt(0);
            if (isSecret(quotedName ? parameter.group(4) : parameter.group(2), before == '?' || before == '&')) {
                int end = quotedName ? getQuotedEnd(url, from) : getValueEnd(url, from, before);
                hide(secrets, from, end);
                from = end;
            }
        }
    }

    private static int getValueEnd(@NotNull String url, int start, char before) {
        if (start < url.length() && "{\"'".indexOf(url.charAt(start)) >= 0) { //$NON-NLS-1$
            start = getQuotedEnd(url, start);
        }
        switch (before) {
            case '?', '&':
                return getEnd(url, start, '&');
            case ',', '(', '[', '{':
                return getEnd(url, start, LIST_VALUE_END);
            case ' ':
                return Math.min(getEnd(url, start, ';'), getEnd(url, start, WORD_VALUE_END));
            default:
                return getEnd(url, start, ';');
        }
    }

    private static int getEnd(@NotNull String url, int start, char separator) {
        int end = url.indexOf(separator, start);
        return end < 0 ? url.length() : end;
    }

    private static int getEnd(@NotNull String url, int start, @NotNull Pattern separator) {
        Matcher end = separator.matcher(url);
        return end.find(start) ? end.start() : url.length();
    }

    /**
     * The end of a value in quotes or braces. The closing character is a part of the value when it is doubled or stands after
     * a backslash. A value that is not closed goes on to the end.
     */
    private static int getQuotedEnd(@NotNull String url, int start) {
        char close = url.charAt(start) == '{' ? '}' : url.charAt(start);
        for (int i = start + 1; i < url.length(); i++) {
            char c = url.charAt(i);
            boolean doubled = c == close && i + 1 < url.length() && url.charAt(i + 1) == close;
            if (doubled || c == '\\' && close != '}') {
                i++;
            } else if (c == close) {
                return i + 1;
            }
        }
        return url.length();
    }

    /**
     * The settings of H2. It takes a separator after a backslash as a character of the value.
     */
    @NotNull
    private static String maskH2(@NotNull String url) {
        int start = getEnd(url, 0, ';');
        StringBuilder result = new StringBuilder(maskText(url.substring(0, start)));
        while (start < url.length()) {
            int end = start + 1;
            while (end < url.length() && url.charAt(end) != ';') {
                end += url.charAt(end) == '\\' ? 2 : 1;
            }
            end = Math.min(end, url.length());
            String setting = url.substring(start + 1, end);
            int value = setting.indexOf('=') + 1;
            boolean secret = value > 0 && isSecret(setting.substring(0, value - 1).replace("\\", ""), false); //$NON-NLS-1$ //$NON-NLS-2$
            result.append(';').append(secret && value < setting.length() ? setting.substring(0, value) + MASK : maskText(setting));
            start = end;
        }
        return result.toString();
    }

    private static boolean isSecret(@NotNull String name, boolean query) {
        String plainName = name;
        try {
            // Drivers decode the names too
            plainName = URLDecoder.decode(name, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            // Not encoded
        }
        plainName = plainName.trim().toLowerCase(Locale.ENGLISH);
        return DataSourceVariableResolver.isSecretVariable(plainName) || AUTH_KEY.matcher(plainName).matches()
            || query && KEY_NAMES.contains(plainName);
    }
}
