/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.model.sql;

import com.seizia.chromite.model.sql.parser.SQLSemanticProcessor;
import org.jkiss.code.NotNull;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Category of a query type
 *
 * 설계: 질의의 종류는 첫 문장의 것이라, 읽기({@link #SQL})로 세는 것은 글 전체가 읽기뿐임이 증명될 때만이다. 이 분류로 {@code @ai} 명령의
 * 실행 확인 규칙을 고른다.
 *
 * 변경 이력:
 * - 2026-12-26 Chromite: 읽기뿐임이 증명되지 않은 SELECT(뒤에 다른 문장이 있는 배치, WITH 안의 INSERT, INTO)는 {@link #UNKNOWN}
 *   (작업 724, docs/chromite/swing-sql-exec-safety.md "읽기만 하는 글의 증명")
 *
 * @see SQLQueryType
 */
public enum SQLQueryCategory {
    SQL,
    DML,
    DDL,
    TCL,
    UNKNOWN;

    @NotNull
    public static Set<SQLQueryCategory> categorizeScript(@NotNull List<SQLScriptElement> scriptElements) {
        Set<SQLQueryCategory> categories = new HashSet<>();
        for (SQLScriptElement element : scriptElements) {
            if (element instanceof SQLQuery sqlQuery) {
                SQLQueryCategory category = sqlQuery.getType().getCategory();
                if (category == SQL
                    && !SQLSemanticProcessor.isSelectQuery(SQLUtils.getDialectFromDataSource(sqlQuery.getDataSource()), sqlQuery.getText())) {
                    category = UNKNOWN;
                }
                categories.add(category);
            }
        }
        return categories;
    }
}
