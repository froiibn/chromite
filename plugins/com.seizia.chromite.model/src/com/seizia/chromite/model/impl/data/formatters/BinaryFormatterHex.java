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
 * 보여 사용자가 그렇게 치기 때문이다. {@code x}는 16진수 숫자가 아니므로 숫자의 일부로 읽힐 수 없다. 결과 표의 칸 편집기, 값 패널, 열 필터 팝업이
 * 모두 이 읽기를 쓴다(16진수 이진 표시 형식의 {@code JDBCContentBytes}). 하위 형식({@link BinaryFormatterHexNative} 등)은 자기 앞뒤 글자를
 * 떼고 이 읽기를 부른다.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: {@code 0x}·{@code 0X} 앞붙이를 받음. 전에는 {@code x}를 숫자로 읽어 {@code 0x07D1}이 다른 바이트가 되었다
 *   (결함 490, docs/chromite/swing-grid-column-filters.md)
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
     */
    @NotNull
    @Override
    public byte[] toBytes(@NotNull String string)
    {
        if (string.regionMatches(true, 0, HEX_PREFIX, 0, HEX_PREFIX.length())) {
            string = string.substring(HEX_PREFIX.length());
        }
        int length = string.length();
        if (length > 0 && length % 2 != 0) {
            length--;
        }
        byte bytes[] = new byte[length / 2];
        for (int i = 0; i < length; i += 2) {
            bytes[i / 2] = (byte) ((Character.digit(string.charAt(i), 16) << 4)
                + Character.digit(string.charAt(i + 1), 16));
        }
        return bytes;
    }

}
