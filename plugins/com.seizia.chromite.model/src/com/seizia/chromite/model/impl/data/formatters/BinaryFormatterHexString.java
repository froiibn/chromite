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

/**
 * Hex formatter.
 * Formats binary data to hex with preceding x'0123456789ABCDEF'
 *
 * 설계: 글자를 바이트로 읽을 때 {@code x'…'}·{@code X'…'}의 앞뒤를 둘 다 있을 때만 떼고 안의 숫자를 {@link BinaryFormatterHex#toBytes}로
 * 읽는다. 앞이나 뒤만 있는 글자는 떼지 않아 상위 읽기가 아닌 글자로 거부한다. 지금 이 형식의 읽기를 부르는 곳은 없다(DB2·Firebird·HANA
 * 방언의 {@code getNativeBinaryFormatter}는 SQL 글자를 만들 때 {@code toString}만 쓰고, 결과 표의 글자 읽기는 이진 표시 형식(텍스트 / 16진수 /
 * Base64)을 쓴다). 형식의 두 방향이 서로 맞도록 고쳐 둔다.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: {@code toBytes}가 끝 위치를 앞붙이 길이만큼 더 잘라 {@code x'0102'}이 {@code 01}이 되던 것을 고침, 대문자
 *   {@code X'}도 받음(결함 492, docs/chromite/swing-grid-column-filters.md)
 */
public class BinaryFormatterHexString extends BinaryFormatterHex {

    public static final BinaryFormatterHexString INSTANCE = new BinaryFormatterHexString();

    private static final String HEX_PREFIX = "x'";
    private static final String HEX_POSTFIX = "'";

    @NotNull
    @Override
    public String getId()
    {
        return "hex_string";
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
        return HEX_PREFIX + super.toString(bytes, offset, length) + HEX_POSTFIX;
    }

    @NotNull
    @Override
    public byte[] toBytes(@NotNull String string)
    {
        if (string.length() >= HEX_PREFIX.length() + HEX_POSTFIX.length()
            && string.regionMatches(true, 0, HEX_PREFIX, 0, HEX_PREFIX.length()) && string.endsWith(HEX_POSTFIX)) {
            string = string.substring(HEX_PREFIX.length(), string.length() - HEX_POSTFIX.length());
        }
        return super.toBytes(string);
    }

}
