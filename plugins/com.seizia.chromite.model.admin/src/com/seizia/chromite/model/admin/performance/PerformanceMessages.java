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
    public static String perf_time_note;
    public static String perf_pg_hidden;
    public static String perf_my_lock_note;
    public static String perf_my_schema_off;
    public static String perf_my_digest_off;
    public static String perf_my_digests_full;
    public static String perf_my_instruments_off;
    public static String perf_ora_note;
    public static String perf_first_shown;
    public static String perf_grid_suggested;
    public static String perf_grid_duplicates;
    public static String perf_grid_unused;
    public static String perf_grid_scans;
    public static String perf_col_table;
    public static String perf_col_index;
    public static String perf_col_finding;
    public static String perf_col_keys;
    public static String perf_col_other_index;
    public static String perf_col_other_keys;
    public static String perf_col_included;
    public static String perf_col_filter;
    public static String perf_col_type;
    public static String perf_col_state;
    public static String perf_col_size;
    public static String perf_col_writes;
    public static String perf_col_equality;
    public static String perf_col_inequality;
    public static String perf_col_similar;
    public static String perf_col_similar_tip;
    public static String perf_col_uses;
    public static String perf_col_uses_tip;
    public static String perf_col_cost;
    public static String perf_col_cost_tip;
    public static String perf_col_impact;
    public static String perf_col_impact_tip;
    public static String perf_col_last_use;
    public static String perf_col_scans;
    public static String perf_col_scan_rows;
    public static String perf_col_index_scans;
    public static String perf_col_table_rows;
    public static String perf_col_filter_predicate;
    public static String perf_idx_read;
    public static String perf_idx_not_needed;
    public static String perf_idx_differs;
    public static String perf_idx_overlaps;
    public static String perf_idx_carried_key;
    public static String perf_idx_primary_key;
    public static String perf_idx_clustered_key;
    public static String perf_idx_none_duplicate;
    public static String perf_idx_none_unused;
    public static String perf_idx_unused_note;
    public static String perf_idx_left_out;
    public static String perf_idx_left_unique;
    public static String perf_idx_left_foreign_key;
    public static String perf_idx_left_disabled;
    public static String perf_idx_left_not_counted;
    public static String perf_idx_left_in_plan;
    public static String perf_idx_none_suggested;
    public static String perf_idx_similar_none;
    public static String perf_diff_type;
    public static String perf_diff_uniqueness;
    public static String perf_diff_filter;
    public static String perf_diff_included;
    public static String perf_diff_order;
    public static String perf_diff_collation;
    public static String perf_diff_operator_class;
    public static String perf_diff_prefix_length;
    public static String perf_diff_state;
    public static String perf_diff_storage;
    public static String perf_scan_none;
    public static String perf_scan_note;
    public static String perf_ms_suggested_note;
    public static String perf_ms_script_source;
    public static String perf_ms_script_similar;
    public static String perf_pg_counts_off;
    public static String perf_my_no_database;
    public static String perf_my_index_schema_off;
    public static String perf_my_index_off;
    public static String perf_my_index_left_out;
    public static String perf_my_scan_rows_tip;
    public static String perf_my_col_index_rows;
    public static String perf_my_col_index_rows_tip;
    public static String perf_ora_index_version;
    public static String perf_ora_index_off;
    public static String perf_ora_index_note;
    public static String perf_ora_scan_note;
    public static String perf_ora_scan_rows;

    static {
        NLS.initializeMessages(BUNDLE_NAME, PerformanceMessages.class);
    }

    private PerformanceMessages() {
    }
}
