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

import org.jkiss.code.NotNull;

/**
 * A constraint or an index whose description the database takes in a statement of its own.
 *
 * 설계: 스키마 비교는 제약 조건과 인덱스를 지우고 다시 만드는데, 설명은 지운 것과 함께 없어진다. 다시 만든 것은 아직 모델에 없어서 속성을 고치는 길로는
 * 쓸 수 없다. 그래서 지운 개체에 문장을 묻는다: 테이블은 그대로이고 이름만 다를 수 있다. 문장의 꼴은 드라이버만 안다.
 *
 * 변경 이력:
 * - 2027-01-02 처음 씀 (작업 1484, docs/chromite/schema-compare.md "다시 만드는 개체의 설명")
 */
public interface DBSDescriptionStatement extends DBSObject {

    /**
     * The statement that describes an object of the same kind that has no description yet.
     *
     * @param name its name, on this object's table or in the schema of it
     */
    @NotNull
    String getDescriptionStatement(@NotNull String name, @NotNull String description);
}
