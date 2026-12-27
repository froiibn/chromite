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
 * By what the statements that cost most are chosen.
 *
 * 설계: 화면의 표 머리글 정렬은 이미 읽은 행만 다시 세운다. 합계가 작아 읽히지 않은 문장은 평균이 길어도 나오지 않으므로 서버가 고르는 기준을 따로 둔다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 898, docs/chromite/performance-report.md)
 */
public enum StatementOrder {
    TOTAL_TIME(PerformanceMessages.perf_order_total),
    AVERAGE_TIME(PerformanceMessages.perf_order_average),
    CPU_TIME(PerformanceMessages.perf_order_cpu),
    READS(PerformanceMessages.perf_order_reads),
    RUNS(PerformanceMessages.perf_order_runs);

    private final String label;

    StatementOrder(@NotNull String label) {
        this.label = label;
    }

    @Override
    public String toString() {
        return label;
    }
}
