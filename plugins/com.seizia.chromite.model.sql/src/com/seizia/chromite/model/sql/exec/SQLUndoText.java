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

import org.jkiss.code.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

/**
 * Writes texts as string literals of an undo script ({@link SQLUndoScript}).
 *
 * 설계:
 * <ul>
 *     <li>리터럴 안에는 줄바꿈과 제어 문자를 두지 않고 문자 함수나 이스케이프로 쓴다. 그래서 문자열 안의 {@code GO}, {@code /}, {@code @set}이
 *     줄 처음에 오지 못하고, 스크립트의 문장 하나는 늘 한 줄이다.</li>
 *     <li>앱의 쿼리 창은 <code>${이름}</code>을 문자열 안에서도 변수로 바꾸므로 {@code $} 뒤에서 리터럴을 나눈다.</li>
 *     <li>역슬래시는 작은따옴표 앞과 리터럴의 끝에서만 문제가 된다(역슬래시를 이스케이프로 읽는 토큰화). 그 자리의 것만 문자 함수로 쓴다.</li>
 *     <li>보이지 않는 문자(서식 문자, 특수 공백)도 문자 함수로 쓴다. 편집기나 사람이 모르고 지울 수 있다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (docs/chromite/undo-script.md)
 */
final class SQLUndoText {

    private SQLUndoText() {
    }

    /**
     * Whether the text can have come from the server as it is there: no character that stands for one the driver could not
     * decode, no half of a surrogate pair, no NUL (some servers end a text there).
     */
    static boolean isReadable(@NotNull String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == 0 || c == '\uFFFD') {
                return false;
            }
            if (Character.isHighSurrogate(c)) {
                if (i + 1 == text.length() || !Character.isLowSurrogate(text.charAt(i + 1))) {
                    return false;
                }
                i++;
            } else if (Character.isLowSurrogate(c)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether the character can be seen and stands for itself in a file, an editor and a statement.
     */
    static boolean isVisible(int codePoint) {
        if (codePoint < 0x7F) {
            return codePoint >= ' ';
        }
        return switch (Character.getType(codePoint)) {
            case Character.CONTROL, Character.FORMAT, Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED,
                Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR, Character.SPACE_SEPARATOR -> false;
            default -> true;
        };
    }

    static boolean isAscii(@NotNull String text) {
        return text.chars().allMatch(c -> c < 0x80);
    }

    /**
     * Whether the text can stand between quotes as it is, only its quotes doubled.
     */
    static boolean isPlain(@NotNull String text) {
        return text.indexOf('\\') < 0 && !text.contains("${") && text.codePoints().allMatch(SQLUndoText::isVisible);
    }

    @NotNull
    static String quote(@NotNull String text) {
        return "'" + text.replace("'", "''") + "'";
    }

    /**
     * The text as an expression of literals and character functions.
     *
     * @param prefix    before the opening quote ({@code N})
     * @param operator  joins the parts
     * @param asciiOnly the literals may hold ASCII only
     * @param character writes one character (a code point) that can't stand in a literal
     */
    @NotNull
    static String concatenate(
        @NotNull String text,
        @NotNull String prefix,
        @NotNull String operator,
        boolean asciiOnly,
        @NotNull IntFunction<String> character
    ) {
        List<String> parts = new ArrayList<>();
        StringBuilder literal = new StringBuilder();
        for (int i = 0; i < text.length(); ) {
            int c = text.codePointAt(i);
            int next = i + Character.charCount(c);
            boolean special = !isVisible(c) || asciiOnly && c >= 0x80
                || c == '\\' && (next == text.length() || text.charAt(next) == '\'' || !isVisible(text.codePointAt(next)));
            if (special) {
                addLiteral(parts, prefix, literal);
                parts.add(character.apply(c));
            } else {
                literal.appendCodePoint(c);
                if (c == '$' && next < text.length() && text.charAt(next) == '{') {
                    addLiteral(parts, prefix, literal);
                }
            }
            i = next;
        }
        addLiteral(parts, prefix, literal);
        if (parts.isEmpty()) {
            return prefix + "''";
        }
        return String.join(operator, parts);
    }

    private static void addLiteral(@NotNull List<String> parts, @NotNull String prefix, @NotNull StringBuilder literal) {
        if (!literal.isEmpty()) {
            parts.add(prefix + quote(literal.toString()));
            literal.setLength(0);
        }
    }

    /**
     * The text for a line comment: one line that ends nowhere, holds no variable of the query window and no invisible
     * characters.
     */
    @NotNull
    static String toCommentText(@NotNull String line) {
        StringBuilder result = new StringBuilder(line.length());
        line.codePoints().forEach(c -> result.appendCodePoint(isVisible(c) ? c : ' '));
        return result.toString().replace("${", "$ {");
    }
}
