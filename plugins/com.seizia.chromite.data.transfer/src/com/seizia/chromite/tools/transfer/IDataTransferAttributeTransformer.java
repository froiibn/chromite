/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.tools.transfer;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.exec.DBCSession;

import java.util.Map;

/**
 * Attribute transformer for data transfer.
 * Transformer may have a state. It is instantiated for each entity attribute.
 * <p>
 * 설계: 행 전체는 다른 열을 읽는 변환기에게만 준다({@link #isRowRead}). 복사하지 않는 큰 값까지 모든 복사가 읽지 않게 하기 위해서다.
 * <p>
 * 변경 이력:
 * - 2027-01-02 Chromite: {@link #isRowRead} 추가 (작업 1456, docs/chromite/swing-data-transfer.md "식이 읽는 원본 행")
 */
public interface IDataTransferAttributeTransformer {

    /**
     * Whether the transformer reads other columns than its own, which are then read from the source even if they are not copied.
     */
    default boolean isRowRead() {
        return false;
    }

    /**
     * @param dataRow   the values of the source row by the position of {@code dataAttributes}, before any transformer. Only if
     *                  {@link #isRowRead}
     * @param attrValue the value of {@code attribute}, made ready for the target
     */
    Object transformAttribute(
        @NotNull DBCSession session,
        @NotNull DBDAttributeBinding[] dataAttributes,
        @NotNull Object[] dataRow,
        @NotNull DBDAttributeBinding attribute,
        @Nullable Object attrValue,
        @NotNull Map<String, Object> options)
        throws DBException;

}
