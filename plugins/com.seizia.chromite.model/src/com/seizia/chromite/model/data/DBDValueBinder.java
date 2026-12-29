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
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.struct.DBSAttributeBase;

/**
 * Provides possibility to override default SQL query binding
 *
 * 변경 이력:
 * - 2026-12-29 Chromite: {@link #makeNullBind}. NULL의 글이 값의 글과 다르면 NULL이 섞인 행마다 문장을 새로 준비한다 (작업 1259,
 *   docs/chromite/swing-data-transfer.md "sql_variant의 값")
 */
public interface DBDValueBinder extends DBDValueHandler {

    @NotNull
    String makeQueryBind(@NotNull DBSAttributeBase attribute, @NotNull Object value) throws DBCException;

    /**
     * The text of the parameter that a NULL is bound to.
     */
    @NotNull
    default String makeNullBind(@NotNull DBSAttributeBase attribute) {
        return "?";
    }

}
