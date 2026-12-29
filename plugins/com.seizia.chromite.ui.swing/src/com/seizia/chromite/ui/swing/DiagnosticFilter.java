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
package com.seizia.chromite.ui.swing;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Removes secrets, connection details and SQL text from the text that goes into a diagnostic bundle ({@link DiagnosticBundle}).
 *
 * 설계: 로그는 표준 출력·오류를 그대로 받으므로(드라이버 출력, 여러 줄 오류 문구) 무엇이 들어 있을지 미리 알 수 없다. 그래서 두 겹으로 거른다.
 * <ul>
 *     <li>줄 고르기({@link #filterLog}): 로그 줄(시각으로 시작), 예외 머리 줄, 스택 프레임, {@code Caused by}·{@code ... n more},
 *     Eclipse 로그의 {@code !ENTRY}류 줄만 남긴다. 그 밖의 줄(여러 줄 문구의 이어지는 줄, 오류에 실린 SQL 문의 나머지 줄, 드라이버가 찍은 글)은
 *     통째로 빼고 "[n lines removed]" 한 줄로 남긴다.</li>
 *     <li>지우기({@link #clean}): 남긴 줄에서 (1) 이 작업 공간의 연결과 네트워크 프로필에서 모은 값(연결 이름, 호스트, 서버, 데이터베이스,
 *     사용자, URL, 비밀번호, 터널 호스트·사용자, 기본 카탈로그·스키마, 드라이버·인증 속성 값)과 OS 사용자 이름, 홈·작업 공간·설치 폴더,
 *     컴퓨터 이름을 글자 그대로(대소문자 무시) 지우고, (2) 모양으로 찾는다: URL과 JDBC URL, 이메일 꼴, {@code password=}·{@code user=} 같은
 *     자격 증명 값, {@code host=}·{@code database=} 같은 연결 값, SQL 문 꼴(SELECT, INSERT INTO, CREATE TABLE …)부터 줄 끝까지,
 *     따옴표 안(오류 문구의 개체 이름과 값), 파일 경로, IP 주소, 도메인 이름. 스택 프레임은 클래스·메서드 이름뿐이라 그대로 둔다.</li>
 * </ul>
 * 모양으로 찾는 것은 남는 정보보다 빼는 쪽을 택했다(영어 문구의 "select"도 그 뒤를 지운다). 지원에 필요한 것은 시각, 예외 종류,
 * 스택 프레임, 오류 코드이고 이것들은 남는다.
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 388, docs/chromite/support-tools.md)
 * - 2026-12-29 {@link #SQL}: Oracle 드라이버의 오류에 실린 문장은 첫 낱말을 가리지 않고 지움. 26.5.1까지의 로그에 남아 있다
 *   (작업 1317, docs/chromite/support-tools.md "오류에 실린 문장")
 */
final class DiagnosticFilter {

    static final String REMOVED = "[removed]"; //$NON-NLS-1$

    // Lines kept by filterLog
    private static final Pattern LOG_LINE = Pattern.compile("^(?:\\[[^\\]\\r\\n]{0,80}\\] )?\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}"); //$NON-NLS-1$
    private static final Pattern STACK_FRAME = Pattern.compile(
        "^\\s+at [\\w$.<>/-]+\\((?:[\\w$.-]+\\.java(?::\\d+)?|Unknown Source|Native Method)\\)\\s*$"); //$NON-NLS-1$
    private static final Pattern STRUCTURE = Pattern.compile(
        "^(?:\\s*\\.\\.\\. \\d+ (?:more|common frames omitted)\\s*$|\\s*Caused by: |\\s*Suppressed: |!(?:ENTRY|SUBENTRY|MESSAGE|STACK|SESSION)\\b)"); //$NON-NLS-1$
    private static final Pattern EXCEPTION_HEAD = Pattern.compile(
        "^[a-zA-Z_$][\\w$]*(?:\\.[a-zA-Z_$][\\w$]*)+(?:Exception|Error|Throwable)\\b"); //$NON-NLS-1$

    // Shapes removed by clean, in this order
    private static final Pattern URL = Pattern.compile(
        "(?i)\\b(?:jdbc:[^\\s\"'<>]+|file:[^\\s\"'<>]+|[a-z][a-z0-9+.-]*://[^\\s\"'<>]+)"); //$NON-NLS-1$
    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)*"); //$NON-NLS-1$
    private static final Pattern CREDENTIAL = Pattern.compile(
        "(?i)\\b((?:password|passwd|passphrase|pwd|secret|token|api[_-]?key|access[_-]?key|private[_-]?key|credentials?|authorization|"
            + "user(?:[_-]?name)?|uid|login|host(?:name)?|server|address|database|db|catalog|schema|instance|url)\\b[\"']?\\s*[=:]\\s*)"
            + "[^\\s,;&)}]+"); //$NON-NLS-1$
    private static final Pattern SQL = Pattern.compile(
        // First what Oracle's driver writes in front of the statement in its error, which may start with any word
        "(?i)\\b(?:sql\\s+=|select\\b|insert\\s+into\\b|update\\s+\\S+\\s+set\\b|delete\\s+from\\b|merge\\s+into\\b|truncate\\s+table\\b|upsert\\b|"
            + "(?:create|alter|drop)(?:\\s+or\\s+replace)?\\s+(?:table|view|index|unique|clustered|procedure|proc|function|trigger|sequence|"
            + "schema|database|user|role|login|package|type|synonym|materialized|temporary|temp|global|tablespace|event|session|system|extension)\\b|"
            + "with\\s+(?:recursive\\s+)?\\S+\\s+as\\s*\\(|exec(?:ute)?\\s+(?:immediate\\b|[\\w.\\[\\]\"]+)|call\\s+[\\w.\"]+\\s*\\(|"
            + "grant\\s+\\w|revoke\\s+\\w|set\\s+(?:search_path|schema|role|session|names|transaction|autocommit|current_schema)\\b|"
            + "use\\s+\\S+\\s*;|pragma\\s+\\w|explain\\s+\\w|values\\s*\\()"); //$NON-NLS-1$
    private static final Pattern QUOTED = Pattern.compile("'[^'\\r\\n]*'|\"[^\"\\r\\n]*\"|`[^`\\r\\n]*`"); //$NON-NLS-1$
    private static final Pattern PATH = Pattern.compile(
        "(?:\\b[A-Za-z]:[\\\\/]|\\\\\\\\)[^\\s\"'<>|]*|(?<![\\w.:/-])/(?:[^\\s/\"'<>]+/)+[^\\s\"'<>]*"); //$NON-NLS-1$
    private static final Pattern IP = Pattern.compile(
        // IPv6 needs "::" or a hex letter, so that times (12:34:56) are not taken for addresses
        "(?i)(?<![\\w.:])(?:\\d{1,3}(?:\\.\\d{1,3}){3}|(?=[0-9a-f:]*:[0-9a-f:]*:)(?=[0-9:]*(?:::|[a-f]))"
            + "[0-9a-f]{0,4}(?::[0-9a-f]{0,4}){2,7}(?:%\\w+)?)(?![\\w.:])"); //$NON-NLS-1$
    private static final Pattern DOMAIN = Pattern.compile(
        "(?i)(?<![\\w.@/-])((?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\\.)+(?:com|net|org|io|kr|jp|cn|de|uk|us|eu|co|biz|info|edu|gov|mil|"
            + "local|localdomain|lan|internal|corp|intra|cloud|dev|ai|me|xyz|site|online|tech))(?![\\w-]|\\.\\w)"); //$NON-NLS-1$
    // First labels of Java package and class names, which have the shape of a domain name
    private static final Set<String> JAVA_ROOTS = Set.of("java", "javax", "jdk", "sun", "com", "org", "net", "io", "jakarta", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$
        "kotlin", "scala", "groovy"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    // Values shorter than this are removed as whole words only, so that "sa" does not cut "Unsaved"
    private static final int MIN_INFIX_LENGTH = 4;

    // The known values, anywhere in the text; null when there are none
    @Nullable
    private final Pattern values;
    // The short known values, as whole words; null when there are none
    @Nullable
    private final Pattern shortValues;

    /**
     * @param knownValues the values to remove wherever they occur (connection details, secrets, local names)
     */
    DiagnosticFilter(@NotNull Collection<String> knownValues) {
        Set<String> unique = new LinkedHashSet<>();
        for (String value : knownValues) {
            if (value == null) {
                continue;
            }
            String trimmed = value.trim();
            // One character, plain numbers (ports, counts) and booleans carry no detail and would destroy the text
            if (trimmed.length() < 2 || trimmed.matches("\\d+") || trimmed.equalsIgnoreCase("true") || trimmed.equalsIgnoreCase("false")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                continue;
            }
            unique.add(trimmed);
            // A Windows path also appears with forward slashes (file URLs, Java properties)
            if (trimmed.indexOf('\\') >= 0) {
                unique.add(trimmed.replace('\\', '/'));
            }
        }
        List<String> sorted = new ArrayList<>(unique);
        // Longer values first: the alternation takes the first that matches, so a short value cannot split a longer one
        sorted.sort(Comparator.comparingInt(String::length).reversed());
        List<String> infix = new ArrayList<>();
        List<String> words = new ArrayList<>();
        for (String value : sorted) {
            (value.length() >= MIN_INFIX_LENGTH ? infix : words).add(Pattern.quote(value));
        }
        // One pattern each: a log has many lines and the workspace may have many connections
        this.values = infix.isEmpty() ? null
            : Pattern.compile("(?:" + String.join("|", infix) + ")", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        this.shortValues = words.isEmpty() ? null
            : Pattern.compile("(?<![\\p{L}\\p{N}_])(?:" + String.join("|", words) + ")(?![\\p{L}\\p{N}_])", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    /**
     * Copies a log, keeping only its structural lines, each cleaned ({@link #clean}).
     */
    void filterLog(@NotNull BufferedReader reader, @NotNull Writer writer) throws IOException {
        int removed = 0;
        String line;
        while ((line = reader.readLine()) != null) {
            if (STACK_FRAME.matcher(line).matches()) {
                removed = flushRemoved(writer, removed);
                // Class and method names only
                writer.write(line);
                writer.write('\n');
            } else if (LOG_LINE.matcher(line).find() || STRUCTURE.matcher(line).find() || EXCEPTION_HEAD.matcher(line).find()) {
                removed = flushRemoved(writer, removed);
                writer.write(clean(line));
                writer.write('\n');
            } else if (!line.isBlank()) {
                removed++;
            }
        }
        flushRemoved(writer, removed);
    }

    private static int flushRemoved(@NotNull Writer writer, int removed) throws IOException {
        if (removed > 0) {
            writer.write("[" + removed + (removed == 1 ? " line removed]\n" : " lines removed]\n")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }
        return 0;
    }

    /**
     * The text with the known values and the shapes of connection details, secrets, SQL text, paths and addresses removed.
     */
    @NotNull
    String clean(@Nullable String text) {
        if (text == null || text.isEmpty()) {
            return ""; //$NON-NLS-1$
        }
        String result = removeKnownValues(text);
        result = URL.matcher(result).replaceAll(REMOVED);
        result = EMAIL.matcher(result).replaceAll(REMOVED);
        result = CREDENTIAL.matcher(result).replaceAll(m -> Matcher.quoteReplacement(m.group(1) + REMOVED));
        Matcher sql = SQL.matcher(result);
        if (sql.find()) {
            result = result.substring(0, sql.start()) + REMOVED;
        }
        result = QUOTED.matcher(result).replaceAll(m -> Matcher.quoteReplacement(m.group().charAt(0) + REMOVED + m.group().charAt(0)));
        result = PATH.matcher(result).replaceAll(REMOVED);
        result = IP.matcher(result).replaceAll(REMOVED);
        result = DOMAIN.matcher(result).replaceAll(m -> {
            String first = m.group(1).substring(0, m.group(1).indexOf('.')).toLowerCase(Locale.ROOT);
            return JAVA_ROOTS.contains(first) ? Matcher.quoteReplacement(m.group()) : REMOVED;
        });
        return result;
    }

    /**
     * Whether the text is, as a whole, one of the known values (a setting value equal to a host or a database name).
     */
    boolean isKnownValue(@NotNull String text) {
        String trimmed = text.trim();
        return (values != null && values.matcher(trimmed).matches()) || (shortValues != null && shortValues.matcher(trimmed).matches());
    }

    @NotNull
    private String removeKnownValues(@NotNull String text) {
        String result = text;
        if (values != null) {
            result = values.matcher(result).replaceAll(REMOVED);
        }
        if (shortValues != null) {
            result = shortValues.matcher(result).replaceAll(REMOVED);
        }
        return result;
    }
}
