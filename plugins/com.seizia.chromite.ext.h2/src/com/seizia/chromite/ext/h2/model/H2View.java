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
package com.seizia.chromite.ext.h2.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.generic.model.GenericStructContainer;
import com.seizia.chromite.ext.generic.model.GenericView;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;

/**
 * H2 view.
 *
 * 설계: 모델은 Generic 뷰와 같다. 객체 관리자는 클래스로 고르므로({@code ObjectManagerRegistry}), H2 뷰의 Modify 글을 H2 관리자
 * ({@code H2ViewManager})가 만들게 하려고 따로 둔다. H2 뷰의 정의는 {@code CREATE} 문 전체라(1.x는 서버 글, 2.x는
 * {@link H2MetaModel#getViewDDL}이 만든 글) Generic 관리자처럼 그대로 실행하면 있는 뷰에서 "already exists"로 실패한다.
 *
 * 변경 이력:
 * - 2026-12-20 최초 작성: H2 뷰의 Modify를 H2 관리자가 맡게 함 (결함 542, docs/chromite/table-ddl-read-errors.md "H2 뷰")
 */
public class H2View extends GenericView {

    public H2View(
        @NotNull GenericStructContainer container,
        @Nullable String tableName,
        @Nullable String tableType,
        @Nullable JDBCResultSet dbResult
    ) {
        super(container, tableName, tableType, dbResult);
    }
}
