/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
package com.seizia.chromite.model.impl.data;

import com.seizia.chromite.model.data.DBDCollection;

import java.util.AbstractList;

/**
 * AbstractDatabaseList
 *
 * 설계: NULL 컬렉션(값 없음)과 빈 컬렉션은 다른 값이다. {@link AbstractList}의 같음은 항목만 비교해 둘을 같다고 보므로
 * {@link #equals}와 {@link #hashCode}에서 NULL을 따로 다룬다.
 *
 * 변경 이력:
 * - 2026-12-17 NULL과 빈 컬렉션을 같지 않게: 같다고 보아 구조체 속성의 빈 컬렉션이 NULL로 바뀌어 저장되고
 *   (JDBCComposite.setAttributeValue), NULL 칸을 빈 컬렉션으로 바꾼 편집이 "바뀐 것 없음"이 되었다 (결함 432, docs/chromite/swing-value-editors.md)
 *
 * @author Serge Rider
 */
public abstract class AbstractDatabaseList extends AbstractList<Object> implements DBDCollection {

    @Override
    public Object get(int index) {
        return getItem(index);
    }

    @Override
    public int size() {
        return getItemCount();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o instanceof DBDCollection other && (isNull() || other.isNull())) {
            return isNull() && other.isNull();
        }
        return super.equals(o);
    }

    @Override
    public int hashCode() {
        // An empty list hashes to 1
        return isNull() ? 0 : super.hashCode();
    }
}
