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
package com.seizia.chromite.ext.mysql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The expression of a generated column as MySQL's information_schema.COLUMNS.GENERATION_EXPRESSION gives it, made into
 * text that can be run again.
 *
 * 설계: MySQL 8은 식의 바이트를 그대로 두고 두 가지로 바꿔 보인다. 백슬래시와 작은따옴표 앞에 백슬래시를 하나 더 붙이고({@code _utf8mb4\'x\'}), 바이트마다
 * 한 글자로 읽는다({@code 가}가 세 글자가 됨). 둘을 되돌리면 서버가 저장한 바이트가 된다. SHOW CREATE TABLE은 읽기 쉬운 글을 주지만 utf8이 아닌 열에서는
 * 글자를 물음표로 바꿔 적어({@code _euckr'??'}) 쓰지 않는다. MariaDB는 식을 그대로 주므로 이 클래스를 거치지 않는다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 845, docs/chromite/mysql-generated-columns.md)
 */
final class MySQLGenerationExpression {

    private static final Pattern ESCAPE = Pattern.compile("\\\\(.)", Pattern.DOTALL); //$NON-NLS-1$
    // Possessive: a greedy group recurses once for every escape and ends in a StackOverflowError
    private static final Pattern LITERAL = Pattern.compile("(_\\w+)'([^'\\\\]*+(?:\\\\.[^'\\\\]*+)*+)'", Pattern.DOTALL); //$NON-NLS-1$

    private MySQLGenerationExpression() {
    }

    /**
     * @return null if the text cannot be written so that the server reads the same bytes
     */
    @Nullable
    static String restore(@NotNull String text) {
        // The servers that give the text as it is have a plain quote where the first literal starts
        int quote = text.indexOf('\'');
        boolean escaped = quote < 0 || quote > 0 && text.charAt(quote - 1) == '\\';
        String expression = escaped ? unescape(text) : text;
        if (expression.chars().allMatch(c -> c < 0x80) || expression.chars().anyMatch(c -> c > 0xFF)) {
            return expression;
        }
        String decoded = decode(expression);
        if (decoded != null || !escaped || quote < 0) {
            // Names are always UTF-8, so what cannot be decoded without a literal is already the text itself
            return decoded != null ? decoded : expression;
        }
        // A literal in another character set, such as '가' in an euckr table, whose bytes cannot be sent as text. The server
        // escapes by bytes, so a second byte that is a backslash (gbk X'815C') comes back too
        StringBuilder result = new StringBuilder();
        Matcher literal = LITERAL.matcher(expression);
        while (literal.find()) {
            String replacement = literal.group();
            if (decode(literal.group(2)) == null) {
                replacement = literal.group(1) + " X'" //$NON-NLS-1$
                    + HexFormat.of().withUpperCase().formatHex(unescape(literal.group(2)).getBytes(StandardCharsets.ISO_8859_1)) + "'"; //$NON-NLS-1$
            }
            literal.appendReplacement(result, Matcher.quoteReplacement(replacement));
        }
        literal.appendTail(result);
        return decode(result.toString());
    }

    /**
     * The text whose UTF-8 bytes are the characters of the given one, or null if they are not UTF-8.
     */
    @Nullable
    private static String decode(@NotNull String bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.getBytes(StandardCharsets.ISO_8859_1))).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    @NotNull
    private static String unescape(@NotNull String text) {
        return ESCAPE.matcher(text).replaceAll(match -> Matcher.quoteReplacement(switch (match.group(1)) {
            case "0" -> "\0"; //$NON-NLS-1$ //$NON-NLS-2$
            case "n" -> "\n"; //$NON-NLS-1$ //$NON-NLS-2$
            case "r" -> "\r"; //$NON-NLS-1$ //$NON-NLS-2$
            case "Z" -> "\u001A"; //$NON-NLS-1$ //$NON-NLS-2$
            default -> match.group(1);
        }));
    }
}
