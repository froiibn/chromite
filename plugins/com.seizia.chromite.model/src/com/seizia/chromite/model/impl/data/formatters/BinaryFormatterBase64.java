/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.model.impl.data.formatters;

import org.jkiss.code.NotNull;
import com.seizia.chromite.model.data.DBDBinaryFormatter;
import org.jkiss.utils.Base64;

/**
 * Base64 formatter
 *
 * 설계: 글자를 바이트로 읽을 때 Base64(RFC 4648 기본 문자 {@code A-Z a-z 0-9 + /})가 아닌 글자는 {@link IllegalArgumentException}이다.
 * 16진수 형식처럼 잘못 친 글자를 건너뛰거나 짐작한 바이트를 저장하거나 조건에 쓰지 않기 위해서다. 결과 표의 열 필터 팝업, 칸 값 설정,
 * 저장한 필터 읽기, 데이터 가져오기가 이 읽기를 쓴다(Base64 이진 표시 형식의 {@code JDBCContentBytes}).
 * <ul>
 *     <li>공백·탭·줄바꿈은 건너뛴다. PostgreSQL {@code encode(…, 'base64')}가 76글자마다 줄을 바꾸고, PostgreSQL {@code decode}와
 *     SQL Server {@code xs:base64Binary}도 이런 글자를 건너뛰기 때문이다. 열 필터 팝업의 한 줄 칸은 붙여 넣은 줄바꿈을 공백으로 바꾼다.</li>
 *     <li>네 글자가 안 되는 끝 묶음은 {@code =}로 채워야 한다({@code AQI}가 아니라 {@code AQI=}). 이 형식이 보이는 글자는 늘 채워져 있고,
 *     PostgreSQL {@code decode}와 SQL Server {@code xs:base64Binary}도 채우지 않은 글자를 받지 않는다. 받으면 글자 하나를 빠뜨린 오타가
 *     다른 바이트가 된다({@code AQID}에서 하나 빠진 {@code AQI}가 {@code 0x0102}). 16진수 형식이 홀수 개의 숫자를 받지 않는 것과 같다.
 *     {@code =}는 끝에만 올 수 있다({@code AQ==AQ==}는 PostgreSQL이 {@code 0x0101}, SQL Server가 {@code 0x01}로 달리 읽는다).</li>
 *     <li>마지막 묶음의 글자가 하나뿐이거나 마지막 글자가 바이트 뒤에 0이 아닌 비트를 가지면({@code AR==}) 받지 않는다. 이 형식이 보이는
 *     글자로는 생기지 않는 글자이고, SQL Server {@code xs:base64Binary}도 받지 않는다(RFC 4648 3.5).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: Base64가 아닌 글자를 건너뛰고(오타 {@code AQ#D}가 빈 값), {@code =}로 채우지 않은 끝 묶음을 버리던({@code AQI}가
 *   빈 값) 읽기를 위 규칙으로 바꿈(결함 510, docs/chromite/swing-grid-column-filters.md "이진 값")
 */
public class BinaryFormatterBase64 implements DBDBinaryFormatter {

    private static final char PADDING = '=';

    @NotNull
    @Override
    public String getId()
    {
        return "base64";
    }

    @NotNull
    @Override
    public String getTitle()
    {
        return "Base64";
    }

    @NotNull
    @Override
    public String toString(@NotNull byte[] bytes, int offset, int length)
    {
        return Base64.encode(bytes, offset, length);
    }

    /**
     * The bytes of a Base64 text. Spaces, tabs and line breaks are skipped; a last group of fewer than four characters
     * must be padded with {@code =}.
     *
     * @throws IllegalArgumentException a character is not of the Base64 alphabet, the padding is missing, wrong or not at
     *                                  the end, the last group has one character, or the last character has bits after the
     *                                  last byte
     */
    @NotNull
    @Override
    public byte[] toBytes(@NotNull String string)
    {
        StringBuilder digits = new StringBuilder(string.length());
        int padding = 0;
        for (int i = 0; i < string.length(); i++) {
            char c = string.charAt(i);
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                continue;
            }
            if (c == PADDING) {
                padding++;
            } else if (!isBase64Digit(c)) {
                throw new IllegalArgumentException("Invalid Base64 character '" + c + "' at position " + (i + 1));
            } else if (padding > 0) {
                throw new IllegalArgumentException("Base64 character '" + c + "' after the padding at position " + (i + 1));
            } else {
                digits.append(c);
            }
        }
        int rest = digits.length() % 4;
        if (rest == 1) {
            throw new IllegalArgumentException("Incomplete Base64 text: one character after the last group of four");
        }
        if (rest != 0 && padding == 0) {
            throw new IllegalArgumentException("Missing Base64 padding '=' after the last " + rest + " characters");
        }
        if (padding > 0 && (rest == 0 || rest + padding != 4)) {
            throw new IllegalArgumentException("Wrong number of Base64 padding characters (" + padding + ")");
        }
        byte[] bytes = java.util.Base64.getDecoder().decode(digits.toString());
        // The last character of a partial group also carries bits after the last byte: only zero bits come from an encoder
        if (rest != 0 && !java.util.Base64.getEncoder().withoutPadding().encodeToString(bytes).contentEquals(digits)) {
            throw new IllegalArgumentException("Base64 character '" + digits.charAt(digits.length() - 1) + "' has bits after the last byte");
        }
        return bytes;
    }

    private static boolean isBase64Digit(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '+' || c == '/';
    }

}
