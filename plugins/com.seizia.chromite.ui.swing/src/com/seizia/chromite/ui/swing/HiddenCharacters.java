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

import java.util.Set;

/**
 * Characters that nobody sees but that change how a text looks: marks that turn the direction of the text after them,
 * characters without a width, control characters.
 *
 * 설계: 사용자는 보이는 글을 보고 허용한다. 방향을 바꾸는 문자는 글자의 차례를 다르게 보이게 하고, 폭이 없는 문자는 다른 두 이름을 같아 보이게 한다.
 * 글자 자체(아랍어, 히브리어 등)는 숨은 것이 아니다. 폭 없는 이음 문자(U+200C, U+200D)와 이형 선택자도 그것이 필요한 문자(아랍 문자, 인도계 문자,
 * 이모지) 옆에서는 평범한 글이라 세지 않는다.
 * 무엇이 숨은 문자인지는 유니코드의 분류(Cc, Cf, Zl, Zp)로 정한다. 분류로 알 수 없는 것(보이는 Cf, 빈칸으로 그려지는 한글 채움 문자)만 적는다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1148, docs/chromite/ai-agent.md "숨은 문자")
 */
final class HiddenCharacters {

    // Shown as nothing or as a blank, but not of a category of control characters: combining grapheme joiner, Hangul and Khmer fillers
    private static final Set<Integer> BLANK = Set.of(0x034F, 0x115F, 0x1160, 0x17B4, 0x17B5, 0x3164, 0xFFA0);
    // The scripts whose ordinary text has joiners
    private static final Set<Character.UnicodeScript> JOINING_SCRIPTS = Set.of(
        Character.UnicodeScript.ARABIC, Character.UnicodeScript.SYRIAC, Character.UnicodeScript.MONGOLIAN,
        Character.UnicodeScript.DEVANAGARI, Character.UnicodeScript.BENGALI, Character.UnicodeScript.GURMUKHI,
        Character.UnicodeScript.GUJARATI, Character.UnicodeScript.ORIYA, Character.UnicodeScript.TAMIL,
        Character.UnicodeScript.TELUGU, Character.UnicodeScript.KANNADA, Character.UnicodeScript.MALAYALAM,
        Character.UnicodeScript.SINHALA, Character.UnicodeScript.KHMER, Character.UnicodeScript.MYANMAR);
    private static final int ZERO_WIDTH_NON_JOINER = 0x200C;
    private static final int ZERO_WIDTH_JOINER = 0x200D;
    // Makes the emoji of a digit: 1, a variation selector, this
    private static final String KEYCAP = "\u20E3"; //$NON-NLS-1$

    /**
     * @param line      the line of the first hidden character, from 1
     * @param character its place in the line, from 1
     * @param codePoint the character
     * @param count     the number of hidden characters in the text
     */
    record Found(int line, int character, int codePoint, int count) {
        /**
         * The name of the character that people look up: U+202E.
         */
        @NotNull
        String codePointName() {
            return String.format("U+%04X", codePoint); //$NON-NLS-1$
        }
    }

    private HiddenCharacters() {
    }

    /**
     * @param text a text with {@code \n} line breaks
     */
    @Nullable
    static Found find(@NotNull String text) {
        int line = 1;
        int character = 0;
        Found first = null;
        int count = 0;
        for (int i = 0, c; i < text.length(); i += Character.charCount(c)) {
            c = text.codePointAt(i);
            character++;
            if (c == '\n') {
                line++;
                character = 0;
            } else if (isHidden(text, i, c)) {
                count++;
                if (first == null) {
                    first = new Found(line, character, c, 1);
                }
            }
        }
        return first == null ? null : new Found(first.line, first.character, first.codePoint, count);
    }

    /**
     * The text with its hidden characters as escapes of Java and JSON ({@code \u202e}).
     */
    @NotNull
    static String escape(@NotNull String text) {
        StringBuilder escaped = null;
        for (int i = 0, c; i < text.length(); i += Character.charCount(c)) {
            c = text.codePointAt(i);
            boolean hidden = isHidden(text, i, c);
            if (hidden && escaped == null) {
                escaped = new StringBuilder(text.length() + 16).append(text, 0, i);
            }
            if (hidden) {
                for (char part : Character.toChars(c)) {
                    escaped.append(String.format("\\u%04x", (int) part)); //$NON-NLS-1$
                }
            } else if (escaped != null) {
                escaped.appendCodePoint(c);
            }
        }
        return escaped == null ? text : escaped.toString();
    }

    private static boolean isHidden(@NotNull String text, int index, int c) {
        if (c < 0x7F) {
            return c < ' ' && c != '\t' && c != '\n' && c != '\r';
        }
        if (c == ZERO_WIDTH_NON_JOINER || c == ZERO_WIDTH_JOINER) {
            return index == 0 || !takesJoiner(text.codePointBefore(index));
        }
        if (isVariationSelector(c)) {
            return index == 0 || !takesJoiner(text.codePointBefore(index)) && !Character.isIdeographic(text.codePointBefore(index))
                && !text.startsWith(KEYCAP, index + Character.charCount(c));
        }
        return switch (Character.getType(c)) {
            // The signs of Arabic and Kaithi numbers and verses are format characters that are seen
            case Character.FORMAT -> !isSeenSign(c);
            case Character.CONTROL, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> true;
            default -> BLANK.contains(c);
        };
    }

    private static boolean isVariationSelector(int c) {
        return c >= 0xFE00 && c <= 0xFE0F || c >= 0xE0100 && c <= 0xE01EF || c >= 0x180B && c <= 0x180F && c != 0x180E;
    }

    private static boolean takesJoiner(int before) {
        return Character.isEmoji(before) && before > 0x7F || before == 0xFE0F
            || JOINING_SCRIPTS.contains(Character.UnicodeScript.of(before));
    }

    private static boolean isSeenSign(int c) {
        return c >= 0x0600 && c <= 0x0605 || c == 0x06DD || c == 0x0890 || c == 0x0891 || c == 0x08E2 || c == 0x110BD || c == 0x110CD;
    }
}
