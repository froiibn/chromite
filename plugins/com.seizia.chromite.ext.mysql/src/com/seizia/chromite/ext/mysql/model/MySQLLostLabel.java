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

import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A value of an ENUM or SET type that the character set of the column can't hold. MySQL and MariaDB store "?" for its characters
 * in any sql_mode, without an error, and rows with different values may end up with the same one.
 * <p>
 * 설계: 문자 집합마다 담는 문자가 다르고 Java의 문자 집합과도 달라 서버에 바꿔 보게 한다. 형식의 글 전체를 한 번에 물으므로 값이 많아도 질문은 하나다.
 * 글의 나머지는 ASCII라 바뀌지 않는다.
 *
 * 변경 이력:
 * - 2027-01-02 처음 만듦 (작업 890, docs/chromite/mysql-narrowed-columns.md "ENUM과 SET의 값과 문자 집합")
 *
 * @param value   the value as the type has it
 * @param stored  what the server would store for it
 * @param charset the character set of the column
 */
public record MySQLLostLabel(@NotNull String value, @NotNull String stored, @NotNull String charset) {

    // The character set of the connection: what the app can send, it holds
    private static final String CHARSET_ALL = "utf8mb4"; //$NON-NLS-1$
    // The one without all of ASCII: it has letters for the brackets
    private static final String CHARSET_PART_OF_ASCII = "swe7"; //$NON-NLS-1$

    private static final Pattern LABELED = Pattern.compile("^\\s*(?:enum|set)\\s*\\(", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    private static final Pattern LITERAL = Pattern.compile("'(?:[^'\\\\]|\\\\.|'')*+'", Pattern.DOTALL); //$NON-NLS-1$
    private static final Pattern NAMED_CHARSET = Pattern.compile(
        "\\b(?:character\\s+set|char\\s+set|charset)\\s+(\\w+)|\\bcollate\\s+(\\w+)", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$

    /**
     * Whether the type has values that a character set can lose: an ENUM or SET, of which each value is a text in the definition.
     */
    public static boolean isLabeled(@NotNull String type) {
        return LABELED.matcher(type).find();
    }

    public static boolean isAscii(@NotNull String type) {
        return StandardCharsets.US_ASCII.newEncoder().canEncode(type);
    }

    /**
     * The character set that the text of the type names after the values.
     */
    @Nullable
    public static String getNamedCharset(@NotNull String type) {
        Matcher named = NAMED_CHARSET.matcher(LITERAL.matcher(type).replaceAll("")); //$NON-NLS-1$
        if (!named.find()) {
            return null;
        }
        // The name of a collation starts with its character set
        return named.group(1) != null ? named.group(1) : named.group(2).split("_")[0]; //$NON-NLS-1$
    }

    /**
     * Asks the server for the first value that the character set can't hold. It is asked only if one can be lost.
     *
     * @param type the whole type, with its values
     * @return null if none is lost
     */
    @Nullable
    public static MySQLLostLabel find(@NotNull JDBCSession session, @NotNull String type, @NotNull String charset) throws SQLException {
        if (!CommonUtils.isJavaIdentifier(charset) || !canLose(type, charset)) {
            return null;
        }
        String stored = JDBCUtils.queryString(
            session, "SELECT CONVERT(CONVERT(? USING " + charset + ") USING " + CHARSET_ALL + ")", type); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        if (stored == null || stored.equals(type)) {
            return null;
        }
        List<String> values = MySQLTableColumn.parseEnumValues(type);
        List<String> storedValues = MySQLTableColumn.parseEnumValues(stored);
        for (int i = 0; i < values.size() && i < storedValues.size(); i++) {
            if (!values.get(i).equals(storedValues.get(i))) {
                return new MySQLLostLabel(values.get(i), storedValues.get(i), charset);
            }
        }
        return null;
    }

    /**
     * False for the types of most columns, for which no question is sent.
     */
    public static boolean canLose(@NotNull String type, @NotNull String charset) {
        return !charset.equalsIgnoreCase(CHARSET_ALL) && (!isAscii(type) || charset.equalsIgnoreCase(CHARSET_PART_OF_ASCII));
    }
}
