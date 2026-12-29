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
package com.seizia.chromite.ext.h2.data;

import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.impl.data.DefaultValueHandler;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.locationtech.jts.geom.Geometry;

/**
 * The GEOMETRY elements of an H2 array.
 *
 * 설계: 배열의 글을 고치면 모든 요소가 글에서 다시 만들어진다. 그래서 요소의 글은 값 전부여야 한다. 기하 값의 글에 SRID, Z, M을 넣는다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1244, docs/chromite/swing-value-editors.md "H2 배열의 글")
 * - 2026-12-29 JSON 요소를 뺌: 열과 같은 처리기가 읽는다({@link H2JSONValueHandler}) (작업 909)
 * - 2026-12-29 글을 만드는 코드를 {@link H2GeometryValueHandler}로 옮김 (작업 1315)
 */
final class H2ElementValueHandler extends DefaultValueHandler {

    static final H2ElementValueHandler INSTANCE = new H2ElementValueHandler();

    @NotNull
    @Override
    public String getValueDisplayString(@NotNull DBSTypedObject column, @Nullable Object value, @NotNull DBDDisplayFormat format) {
        if (value instanceof Geometry geometry) {
            return H2GeometryValueHandler.getText(geometry);
        }
        return super.getValueDisplayString(column, value, format);
    }
}
