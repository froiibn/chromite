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
package com.seizia.chromite.ext.h2.data;

import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.sql.SQLConstants;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Splits the text of an array into the texts of its elements.
 *
 * 설계: H2에는 배열의 글이 없다. 그래서 칸이 배열을 보이는 글({@code JDBCCollection.makeArrayString}: {@code {1,NULL,'it''s'}})을 그대로 다시 읽는다.
 * 대괄호와 큰따옴표({@code ["a", b]})도 읽는다. 전부터 요소를 나누던 글이다. 두 가지로 읽힐 수 있는 글은 짐작하지 않고 거절한다: 따옴표 없는 글 안의 따옴표와 괄호,
 * 빈 요소, 큰따옴표 안의 역슬래시(JSON과 PostgreSQL에서는 이스케이프다).
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1244, docs/chromite/swing-value-editors.md "H2 배열의 글")
 */
final class H2ArrayTextReader {

    // The only text with quotes that JDBCCollection doesn't quote itself
    private static final Pattern BINARY_LITERAL = Pattern.compile("[xX]'[0-9a-fA-F]*'");

    private final String text;
    private int position;

    private H2ArrayTextReader(@NotNull String text) {
        this.text = text;
    }

    /**
     * @return the elements: a text, null, or a list for an array inside
     */
    @NotNull
    static List<Object> read(@NotNull String text) throws DBCException {
        H2ArrayTextReader reader = new H2ArrayTextReader(text);
        reader.skipSpaces();
        if (!reader.isAtOpeningBracket()) {
            throw reader.error("'{' expected");
        }
        List<Object> elements = reader.readArray();
        reader.skipSpaces();
        if (reader.position < text.length()) {
            throw reader.error("unexpected text after the array");
        }
        return elements;
    }

    @NotNull
    private List<Object> readArray() throws DBCException {
        char closing = text.charAt(position++) == '{' ? '}' : ']';
        List<Object> elements = new ArrayList<>();
        skipSpaces();
        if (position < text.length() && text.charAt(position) == closing) {
            position++;
            return elements;
        }
        while (true) {
            elements.add(readElement());
            skipSpaces();
            char next = position < text.length() ? text.charAt(position) : 0;
            if (next != ',' && next != closing) {
                throw error("',' or '" + closing + "' expected");
            }
            position++;
            if (next == closing) {
                return elements;
            }
        }
    }

    @Nullable
    private Object readElement() throws DBCException {
        skipSpaces();
        if (position < text.length()) {
            if (isAtOpeningBracket()) {
                return readArray();
            }
            char c = text.charAt(position);
            if (c == '\'' || c == '"') {
                return readQuoted(c);
            }
        }
        int start = position;
        while (position < text.length() && ",{}[]".indexOf(text.charAt(position)) < 0) {
            position++;
        }
        String element = text.substring(start, position).trim();
        if (element.isEmpty()) {
            throw error("an element expected, '' for an empty text");
        }
        if ((element.indexOf('\'') >= 0 || element.indexOf('"') >= 0) && !BINARY_LITERAL.matcher(element).matches()) {
            position = start;
            throw error("a text with quotes must be in single quotes, its own doubled");
        }
        return element.equalsIgnoreCase(SQLConstants.NULL_VALUE) ? null : element;
    }

    @NotNull
    private String readQuoted(char quote) throws DBCException {
        StringBuilder element = new StringBuilder();
        int start = position++;
        while (position < text.length()) {
            char c = text.charAt(position++);
            if (c == quote) {
                if (position >= text.length() || text.charAt(position) != quote) {
                    return element.toString();
                }
                position++;
            } else if (c == '\\' && quote == '"') {
                throw error("a text with a backslash must be in single quotes");
            }
            element.append(c);
        }
        position = start;
        throw error("the quote is not closed");
    }

    private boolean isAtOpeningBracket() {
        return position < text.length() && (text.charAt(position) == '{' || text.charAt(position) == '[');
    }

    private void skipSpaces() {
        while (position < text.length() && Character.isWhitespace(text.charAt(position))) {
            position++;
        }
    }

    @NotNull
    private DBCException error(@NotNull String message) {
        return new DBCException("Can't read the array at character " + (position + 1) + ": " + message + ". Example: {1,NULL} or {'a','it''s'}");
    }
}
