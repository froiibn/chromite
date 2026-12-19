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
 * Formats binary data to hex with preceding 0x
 *
 * 설계: 글자를 바이트로 읽는 것은 {@link BinaryFormatterHex#toBytes}다. 그것이 앞의 {@code 0x}·{@code 0X}를 받으므로 따로 떼지 않는다.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: {@code 0x}·{@code 0X}를 떼던 {@code toBytes}를 지움. 상위 형식이 같은 앞붙이를 받게 되었다
 *   (결함 490, docs/chromite/swing-grid-column-filters.md)
 */
public class BinaryFormatterHexNative extends BinaryFormatterHex {

    public static final BinaryFormatterHexNative INSTANCE = new BinaryFormatterHexNative();

    private static final String HEX_PREFIX = "0x";

    @NotNull
    @Override
    public String getId()
    {
        return "hex_native";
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
        return HEX_PREFIX + super.toString(bytes, offset, length);
    }

}
