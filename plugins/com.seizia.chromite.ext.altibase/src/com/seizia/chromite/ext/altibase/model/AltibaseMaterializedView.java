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
package com.seizia.chromite.ext.altibase.model;

import com.seizia.chromite.ext.generic.model.GenericStructContainer;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import org.jkiss.code.NotNull;

import java.util.Arrays;

/**
 * Materialized view of an Altibase-family server.
 *
 * 설계: Altibase의 구체화된 뷰는 읽기 전용이다(7.3 매뉴얼 CREATE MATERIALIZED VIEW). 가져오기, Generate SQL, 결과 그리드 편집이 데이터 기능을
 * 물으므로 여기서 답한다.
 *
 * 변경 이력:
 * - 2026-12-26 Chromite: {@link #getSupportedFeatures}가 넣기·바꾸기·지우기를 뺌
 *   (작업 761, docs/chromite/materialized-view-data-changes.md)
 */
public class AltibaseMaterializedView extends AltibaseViewAbs {

    public AltibaseMaterializedView(JDBCSession session, GenericStructContainer container, String tableName, String tableType, 
            JDBCResultSet dbResult) {
        super(session, container, tableName, tableType, dbResult);
    }

    /**
     * The view's features without changed rows: the server refuses INSERT, UPDATE and DELETE. TRUNCATE TABLE is accepted.
     */
    @NotNull
    @Override
    public String[] getSupportedFeatures() {
        return Arrays.stream(super.getSupportedFeatures())
            .filter(feature -> !FEATURE_DATA_INSERT.equals(feature)
                && !FEATURE_DATA_UPDATE.equals(feature)
                && !FEATURE_DATA_DELETE.equals(feature))
            .toArray(String[]::new);
    }
}
