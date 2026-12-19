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
package com.seizia.chromite.model.data;

import org.jkiss.code.NotNull;

/**
 * Binary content presentation
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: {@link #toBytes}는 형식에 맞지 않는 글자를 {@link IllegalArgumentException}으로 거부한다고 적음. 짐작한 바이트를
 *   돌려주지 않게 16진수 형식이 그렇게 바뀌었다(결함 492, docs/chromite/swing-grid-column-filters.md "이진 값")
 */
public interface DBDBinaryFormatter {

    @NotNull
    String getId();

    @NotNull
    String getTitle();

    @NotNull
    String toString(@NotNull byte[] bytes, int offset, int length);

    /**
     * The bytes a text of this format stands for.
     *
     * @throws IllegalArgumentException the text is not of this format (a formatter that can tell)
     */
    @NotNull
    byte[] toBytes(@NotNull String string);

}
