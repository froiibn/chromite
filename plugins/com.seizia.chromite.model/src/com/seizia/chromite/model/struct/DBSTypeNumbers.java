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
package com.seizia.chromite.model.struct;

import com.seizia.chromite.model.impl.struct.TypeNumberProbe;
import org.jkiss.code.NotNull;

/**
 * A column with cells of their own for the length, the precision and the scale of its type.
 *
 * 설계: 형식마다 받는 숫자가 다르고, 받지 않는 숫자는 문장에 들어가지 않아 적어도 말없이 없어진다. 그래서 받지 않는 칸은 편집할 수 없다
 * ({@code @Property}의 {@code editableExpr}, {@code updatableExpr}). 어떤 형식이 무엇을 받는지는 이름 목록이 아니라 제품의 방언이 쓰는 글로 정한다
 * ({@link TypeNumberProbe}).
 *
 * 변경 이력:
 * - 2027-01-02 처음 씀 (작업 1474, docs/chromite/swing-table-designer.md "형식이 받지 않는 숫자")
 */
public interface DBSTypeNumbers extends DBSObject, DBSTypedObject {

    /**
     * Whether the type is written with the length. Also true if it isn't known.
     */
    default boolean isLengthTaken() {
        return TypeNumberProbe.isLengthTaken(this);
    }

    /**
     * Whether the type is written with the precision. Also true if it isn't known.
     */
    default boolean isPrecisionTaken() {
        return TypeNumberProbe.isPrecisionTaken(this);
    }

    /**
     * Whether the type is written with the scale. Also true if it isn't known.
     */
    default boolean isScaleTaken() {
        return TypeNumberProbe.isScaleTaken(this);
    }

    /**
     * Brings back what {@link #clearUnusedNumbers} cleared, before the user's next change: the new type may take it.
     */
    void restoreUnusedNumbers();

    /**
     * Clears the numbers that the type doesn't take, after the user's change. A saved column of its first type keeps those that the
     * catalog gives for it, such as the 10 digits of an int.
     *
     * @param previousType the name of the type before the change
     */
    void clearUnusedNumbers(@NotNull String previousType);
}
