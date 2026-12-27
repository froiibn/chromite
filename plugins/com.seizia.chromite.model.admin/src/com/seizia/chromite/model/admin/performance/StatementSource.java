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
package com.seizia.chromite.model.admin.performance;

import org.jkiss.code.NotNull;

/**
 * Where SQL Server counts statements. The other servers have one place.
 *
 * 설계: 계획 캐시는 서버 전체를 보이지만 계획이 캐시에서 나가면 잊고, Query Store는 데이터베이스마다 있고 다시 시작해도 남지만 싼 문장을 빼기도 한다.
 * 답이 다르므로 화면이 늘 이름을 밝히고 고르게 한다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 898, docs/chromite/performance-report.md)
 */
public enum StatementSource {
    PLAN_CACHE(PerformanceMessages.perf_source_plan_cache),
    QUERY_STORE(PerformanceMessages.perf_source_query_store);

    private final String label;

    StatementSource(@NotNull String label) {
        this.label = label;
    }

    @Override
    public String toString() {
        return label;
    }
}
