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
package com.seizia.chromite.ext.cubrid.model.plan;

import java.sql.SQLException;
import java.sql.Statement;

import org.jkiss.code.NotNull;
import org.jkiss.utils.BeanUtils;

/**
 * Calls the CUBRID driver's {@code getQueryplan} on a statement (a driver method outside JDBC).
 *
 * 설계: 드라이버 호출이 실패하면 그 오류를 {@link SQLException}으로 올린다. 계획기({@link CubridPlanAnalyser})가 실행 계획 오류로 바꾸어
 * 계획 화면에 보인다. 빈 계획 글을 돌려주면 계획이 없는 질의처럼 보인다.
 *
 * 변경 이력:
 * - 2026-12-22 Chromite: 드라이버 호출 실패를 디버그 기록 뒤 빈 계획 글로 돌려주던 것을 {@link SQLException}으로 올림. 서버의 오류는 그대로,
 *   드라이버에 메서드가 없는 것 같은 다른 실패는 원인으로 담아 (결함 689, docs/chromite/model-fixes.md "CUBRID 읽기 실패의 나머지 넷")
 */
public class CubridStatementProxy {

    @NotNull
    public static String getQueryplan(@NotNull Statement statement, @NotNull String query)
            throws SQLException {
        try {
            return
                    (String)
                            BeanUtils.invokeObjectMethod(
                                    statement,
                                    "getQueryplan",
                                    new Class<?>[] {String.class},
                                    new String[] {query});
        } catch (SQLException e) {
            throw e;
        } catch (Throwable e) {
            throw new SQLException("Cannot read the query plan", e);
        }
    }
}
