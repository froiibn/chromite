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
import com.seizia.chromite.utils.GeneralUtils;

/**
 * Hex formatter
 *
 * 설계: 16진수 글자를 바이트로 읽을 때 앞의 {@code 0x}(대소문자 무관)는 있어도 없어도 같다. SQL Server·MySQL이 이진 값을 {@code 0x…}로
 * 보여 사용자가 그렇게 치기 때문이다. {@code x}는 16진수 숫자가 아니므로 숫자의 일부로 읽힐 수 없다. 결과 표의 열 필터 팝업, 저장한 필터 읽기,
 * 데이터 가져오기가 이 읽기를 쓴다(16진수 이진 표시 형식의 {@code JDBCContentBytes}). 하위 형식({@link BinaryFormatterHexNative} 등)은 자기
 * 앞뒤 글자를 떼고 이 읽기를 부른다.
 * 16진수 숫자가 아닌 글자(공백, 다른 문자의 숫자, 전각 글자 포함)나 홀수 개의 숫자는 {@link IllegalArgumentException}이다. 짐작한 바이트를
 * 저장하거나 조건에 쓰지 않기 위해서다. 홀수 개를 앞에 0을 붙여 읽지 않는 것은 글자를 이진 값으로 바꾸는 서버의 변환과 같다: SQL Server
 * {@code CONVERT(varbinary, '0x123', 1)}, PostgreSQL {@code decode('123', 'hex')}, MySQL {@code X'123'}은 모두 오류다(SQL 리터럴
 * {@code 0x123}만 SQL Server·MySQL에서 {@code 0x0123}이다).
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: {@code 0x}·{@code 0X} 앞붙이를 받음. 전에는 {@code x}를 숫자로 읽어 {@code 0x07D1}이 다른 바이트가 되었다
 *   (결함 490, docs/chromite/swing-grid-column-filters.md)
 * - 2026-12-19 Chromite: 16진수 숫자가 아닌 글자와 홀수 개의 숫자를 거부함. 전에는 아닌 글자를 -1로 읽어 다른 바이트({@code 0x12G4} →
 *   {@code 0x12F4})가 되고 마지막 숫자를 버렸다({@code 0x123} → {@code 0x12})(결함 492, docs/chromite/swing-grid-column-filters.md)
 */
public class BinaryFormatterHex implements DBDBinaryFormatter {

    public static final BinaryFormatterHex INSTANCE = new BinaryFormatterHex();

    private static final String HEX_PREFIX = "0x";

    @NotNull
    @Override
    public String getId()
    {
        return "hex";
    }

    @NotNull
    @Override
    public String getTitle()
    {
        return "Hex";
    }

    @NotNull
    @Override
    public String toString(@NotNull byte[] bytes, int offset, int length)
    {
        return new String(toHexChars(bytes, offset, length));
    }

    protected static char[] toHexChars(byte[] bytes, int offset, int length) {
        char[] chars = new char[length * 2];
        for (int i = 0; i < length; i++) {
            String hex = GeneralUtils.byteToHex[bytes[offset + i] & 0x0ff];
            chars[i * 2] = hex.charAt(0);
            chars[i * 2 + 1] = hex.charAt(1);
        }
        return chars;
    }

    /**
     * The bytes of hexadecimal digits, with or without a leading {@code 0x} or {@code 0X}.
     *
     * @throws IllegalArgumentException a character is not an ASCII hexadecimal digit, or the number of digits is odd
     */
    @NotNull
    @Override
    public byte[] toBytes(@NotNull String string)
    {
        int start = string.regionMatches(true, 0, HEX_PREFIX, 0, HEX_PREFIX.length()) ? HEX_PREFIX.length() : 0;
        for (int i = start; i < string.length(); i++) {
            if (hexDigit(string.charAt(i)) < 0) {
                throw new IllegalArgumentException("Invalid hexadecimal digit '" + string.charAt(i) + "' at position " + (i + 1));
            }
        }
        int length = string.length() - start;
        if (length % 2 != 0) {
            throw new IllegalArgumentException("Odd number of hexadecimal digits (" + length + ")");
        }
        byte[] bytes = new byte[length / 2];
        for (int i = 0; i < bytes.length; i++) {
            int index = start + i * 2;
            bytes[i] = (byte) ((hexDigit(string.charAt(index)) << 4) + hexDigit(string.charAt(index + 1)));
        }
        return bytes;
    }

    /**
     * The value of an ASCII hexadecimal digit, or -1. {@link Character#digit} also takes the digits of other scripts and
     * full-width letters (U+FF21 is 10).
     */
    private static int hexDigit(char c) {
        return c < 128 ? Character.digit(c, 16) : -1;
    }

}
