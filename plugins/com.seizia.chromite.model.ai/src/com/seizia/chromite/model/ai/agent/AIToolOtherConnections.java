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
package com.seizia.chromite.model.ai.agent;

import com.seizia.chromite.model.DBPDataSourceContainer;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;

import java.util.List;
import java.util.Map;

/**
 * Optional interface of a tool implementation: the connections a call works on besides the one of its {@code connection}
 * argument.
 *
 * 설계: 실행기는 {@code connection} 인수의 연결로 판정한다. 한 연결의 도구를 막아도 그 연결을 다른 인수로 대면(복사의 원본, 비교의 상대,
 * 라이브러리 쿼리에 적힌 대상) 지나가므로, 도구가 그 연결을 알려 실행기가 그 연결의 규칙과 회사 정책의 상한을 함께 보게 한다. 이 연결은 읽기만
 * 하므로 규칙은 읽기로 본다({@link AIToolPolicy#limitByOther}).
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (작업 739, docs/chromite/company-policy.md "도구 권한의 상한")
 * - 2026-12-29 사용자의 규칙도 봄: 막거나 묻게 한 연결을 다른 인수로 대면 묻지 않고 읽었다 (작업 1231,
 *   docs/chromite/ai-agent.md "둘째 연결의 규칙")
 */
public interface AIToolOtherConnections {

    @NotNull
    List<DBPDataSourceContainer> getOtherConnections(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments)
        throws DBException;
}
