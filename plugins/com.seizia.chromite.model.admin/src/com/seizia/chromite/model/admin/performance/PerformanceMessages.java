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

import org.eclipse.osgi.util.NLS;

/**
 * 성능 보고의 모델 문구: 목록 제목, 열 머리글, 확인하지 못한 이유.
 *
 * 설계: 목록은 DB별 방언이 만들므로 모델 번들에 둔다(복제 상태의 {@code ReplicationMessages}와 같은 방식). 키 접두사는 {@code perf_}다. 서버가 쓰는 이름
 * (권한, 설정, 뷰)은 번역하지 않는다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 898, docs/chromite/performance-report.md)
 */
public class PerformanceMessages extends NLS {
    private static final String BUNDLE_NAME = "com.seizia.chromite.model.admin.performance.PerformanceMessages"; //$NON-NLS-1$

    public static String perf_grid_summary;
    public static String perf_grid_statements;
    public static String perf_check_blocked;
    public static String perf_col_check;
    public static String perf_col_result;
    public static String perf_col_since;
    public static String perf_col_details;
    public static String perf_result_found;
    public static String perf_result_listed;
    public static String perf_result_none;
    public static String perf_result_not_checked;
    public static String perf_since_now;
    public static String perf_since_unknown;
    public static String perf_description;
    public static String perf_statements_none;
    public static String perf_no_text;
    public static String perf_col_statement;
    public static String perf_col_database;
    public static String perf_col_schema;
    public static String perf_col_runs;
    public static String perf_col_total;
    public static String perf_col_average;
    public static String perf_col_cpu;
    public static String perf_col_wait;
    public static String perf_col_wait_tip;
    public static String perf_col_lock_wait;
    public static String perf_col_page_reads;
    public static String perf_col_page_reads_tip;
    public static String perf_col_rows_read;
    public static String perf_col_rows;
    public static String perf_col_last_run;
    public static String perf_order_total;
    public static String perf_order_average;
    public static String perf_order_cpu;
    public static String perf_order_reads;
    public static String perf_order_runs;
    public static String perf_source_plan_cache;
    public static String perf_source_query_store;
    public static String perf_missing_right;
    public static String perf_timed_out;
    public static String perf_error;
    public static String perf_canceled;
    public static String perf_locks_not_supported;
    public static String perf_ms_plan_cache_note;
    public static String perf_ms_no_plan_cache;
    public static String perf_ms_no_database;
    public static String perf_ms_query_store_off;
    public static String perf_ms_query_store_state;
    public static String perf_ms_query_store_capture;
    public static String perf_pg_not_installed;
    public static String perf_pg_not_loaded;
    public static String perf_pg_track_none;
    public static String perf_pg_dealloc;
    public static String perf_pg_time_note;
    public static String perf_pg_hidden;
    public static String perf_my_schema_off;
    public static String perf_my_digest_off;
    public static String perf_my_digests_full;
    public static String perf_ora_note;

    static {
        NLS.initializeMessages(BUNDLE_NAME, PerformanceMessages.class);
    }

    private PerformanceMessages() {
    }
}
