/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.tools.transfer.internal;

import org.eclipse.osgi.util.NLS;

/**
 * 변경 이력:
 * - 2026-11-07 SWT 프런트엔드 삭제로 쓰는 곳이 없어진 문구 삭제(docs/chromite/swt-removal.md)
 * - 2026-11-07 "프로세스 실행" 단계의 셸 명령 승인 문구(data_transfer_shell_command_*) 추가(docs/chromite/shell-command-approval.md)
 * - 2026-11-08 SQL 스크립트 작업의 열린 트랜잭션 질문 문구(sql_script_task_txn_*) 추가(docs/chromite/swing-database-tasks.md)
 * - 2026-11-08 데이터 넣기 트랜잭션의 질문·롤백 알림 문구(database_transfer_consumer_txn_before, _rolled_back*, _rollback_failed) 추가
 *   (docs/chromite/swing-data-transfer.md "취소·실패 때 넣기 트랜잭션")
 * - 2026-11-12 결과를 모르는 행으로 넣기를 멈출 때의 문구(database_transfer_consumer_in_doubt*)와 넣기 트랜잭션이 끝나 멈출 때의 문구
 *   (database_transfer_consumer_txn_ended, 전에는 영어로만 된 예외 문구), 원본 읽기가 행을 넘긴 뒤 실패했을 때의 문구
 *   (database_transfer_producer_read_failed) 추가 (docs/chromite/swing-data-transfer.md "연결이 끊긴 넣기")
 * - 2026-12-06 SQL 스크립트 작업의 실행 결과에 붙는 무시한 오류 수(sql_script_task_errors_ignored) 추가 (docs/chromite/swing-database-tasks.md)
 * - 2026-12-11 sql_script_task_errors_ignored 영어 문구를 수가 먼저 오는 "{0} error(s) ignored"로 바꿈: 결과 글 맨 앞에 와도 기본 너비의
 *   마지막 결과 칸에서 수가 잘리지 않게(앱 변경 318, docs/chromite/swing-database-tasks.md "건너뛴 오류")
 * - 2026-12-21 XLSX 내보내기가 32,767자로 자른 칸을 알리는 문구(data_exporter_xlsx_cells_cut*) 추가(결함 659,
 *   docs/chromite/swing-data-transfer.md "엑셀 칸 한도")
 * - 2026-12-21 알림의 자른 칸을 종류별로 적는 문구(data_exporter_xlsx_cells_cut_data, _header, _sql) 추가. 머리글 칸과 SQL 시트 칸도
 *   자르게 되었기 때문(결함 663, docs/chromite/swing-data-transfer.md "엑셀 칸 한도")
 * - 2026-12-26 SQL 스크립트 작업이 자기 세션에서 돌면서 지난 실행의 트랜잭션 질문(sql_script_task_txn_kept)과 거절 문구
 *   (sql_script_task_not_run, _single_session) 추가 (작업 742, docs/chromite/swing-database-tasks.md "스크립트가 도는 세션과 DB")
 * - 2026-12-27 실패한 내보내기가 사용자의 문장을 함께 되돌렸을 때의 문구(database_transfer_producer_user_work_undone) 추가
 *   (작업 769, docs/chromite/transactions.md "앱이 통째로 롤백해도 되는 트랜잭션")
 * - 2026-12-27 대상 테이블을 만들다 취소했을 때의 문구(database_transfer_consumer_target_canceled) 추가
 *   (작업 837, docs/chromite/swing-table-designer.md "저장을 취소할 때")
 * - 2026-12-27 건너뛴 중복 행의 수(database_transfer_consumer_duplicates_skipped) 추가
 *   (작업 915, docs/chromite/swing-data-transfer.md "고유 키를 어기는 행만 건너뛰기")
 * - 2026-12-27 INSERT 변형이 넣지 않은 행의 수(database_transfer_consumer_left_out, _partial) 추가
 *   (작업 919, docs/chromite/swing-data-transfer.md "INSERT 변형이 넣지 않은 행")
 * - 2026-12-29 넣은 번호보다 뒤처진 카운터(database_transfer_consumer_counter_behind) 추가
 *   (작업 1275, docs/chromite/swing-data-transfer.md "번호를 매기는 카운터")
 * - 2026-12-28 오류라 NULL로 쓴 칸의 수(stream_transfer_consumer_error_cells) 추가
 *   (작업 1026, docs/chromite/swing-saved-filters-virtual-columns.md "식의 결과")
 * - 2026-12-28 가져올 파일의 인코딩 오류(stream_import_*), 원본을 읽지 못한 작업, 오류 뒤 테이블에 남은 행의 문구 추가
 *   (작업 1078, docs/chromite/swing-data-transfer.md "가져올 파일의 인코딩")
 * - 2026-12-28 대상 테이블을 만들다 오류로 멈췄을 때의 문구(database_transfer_consumer_target_failed)와 빈 채로 남은 테이블
 *   (data_transfer_task_handler_empty_tables_left) 추가 (작업 1128, 같은 문서 "대상 테이블을 만들다 취소하면")
 * - 2026-12-28 XLSX의 SQL 시트에 적는 정보의 이름(data_exporter_xlsx_info_*) 추가
 *   (로드맵 8, docs/chromite/swing-data-transfer.md "읽기 좋은 Excel 파일")
 * - 2026-12-29 세션이 어느 DB에도 있지 않을 때 거절 문구에 넣는 글(sql_script_task_no_database) 추가
 *   (작업 1219, docs/chromite/swing-database-tasks.md "스크립트가 도는 세션과 DB")
 * - 2026-12-29 작업에도 연결에도 DB나 스키마가 없을 때의 거절 문구(sql_script_task_choose_database, sql_script_task_choose_schema) 추가 (작업 1237, 같은 절)
 * - 2026-12-29 저장된 쿼리를 다른 DB에서 읽지 않은 까닭(database_transfer_producer_other_place, _choose_database, _choose_schema) 추가
 *   (작업 1241, docs/chromite/swing-data-transfer.md "저장된 쿼리가 읽는 DB")
 * - 2026-12-29 결과 표가 읽지 않은 값의 수(stream_transfer_consumer_unread_cells) 추가
 *   (작업 1190, docs/chromite/swing-data-transfer.md "읽지 않은 값")
 * - 2026-12-29 글자 열에 넣지 못하는 이진 값의 오류(database_transfer_consumer_bytes_not_text) 추가 (작업 1013)
 * - 2026-12-29 첫 행의 값으로 정한 형식에 맞지 않는 값의 오류(database_transfer_consumer_first_row_type) 추가 (작업 1004)
 * - 2026-12-29 결과에 없는 원본 열의 오류(database_transfer_consumer_columns_missing) 추가 (작업 1229)
 * - 2026-12-29 앱이 고른 형식이 담지 못하는 수의 오류(database_transfer_consumer_number_not_held) 추가 (작업 914)
 * - 2026-12-29 모든 열을 건너뛴 테이블의 거절 문구(database_transfer_consumer_no_columns) 추가
 *   (작업 1269, docs/chromite/swing-data-transfer.md "모든 열을 건너뛴 테이블")
 * - 2026-12-29 두 열이 대상의 한 열로 가는 옮기기의 거절 문구(database_transfer_consumer_same_column) 추가
 *   (작업 979, docs/chromite/generic-keys.md "이름이 따옴표째인 열")
 * - 2026-12-30 글자 열에 넣지 않는 형식의 오류(database_transfer_consumer_type_not_text) 추가 (작업 1328)
 * - 2026-12-30 DbUnit이 읽지 못하는 해의 오류(data_exporter_dbunit_no_year) 추가 (작업 1337)
 * - 2026-12-30 세션의 시간대에 두 번 있는 시각의 거절 문구(database_transfer_consumer_repeated_time) 추가 (작업 1359)
 * - 2026-12-30 SRID를 적어 열보다 길어진 기하의 거절 문구(database_transfer_consumer_geometry_too_long) 추가 (작업 1355)
 * - 2027-01-02 복사하는 테이블의 행 보안(data_transfer_row_security_*) 추가
 *   (작업 1399, docs/chromite/swing-data-transfer.md "행 보안이 있는 테이블의 복사")
 * - 2027-01-02 새 기하 열이 담지 못하는 기하의 거절 문구(database_transfer_consumer_geometry_not_held) 추가 (작업 1355)
 * - 2027-01-02 값을 받지 못하는 새 열의 거절 문구(database_transfer_consumer_column_without_values) 추가 (작업 1395)
 * - 2027-01-02 식에 쓴 이름의 거절 문구(data_transfer_expression_*) 추가 (작업 1456)
 */
public class DTMessages extends NLS {
    static final String BUNDLE_NAME = "com.seizia.chromite.tools.transfer.internal.DTMessages"; //$NON-NLS-1$

    public static String data_transfer_wizard_job_container_name;
    public static String data_transfer_wizard_job_task_export;
    public static String data_transfer_wizard_job_task_export_table_data;
    public static String data_transfer_wizard_job_task_retrieve;
    public static String data_transfer_wizard_output_checkbox_compress;
    public static String data_transfer_wizard_output_checkbox_new_connection;
    public static String data_transfer_wizard_output_checkbox_select_row_count;
    public static String data_transfer_wizard_output_checkbox_fetched_rows_only;
    public static String data_transfer_wizard_output_checkbox_selected_columns_only;
    public static String data_transfer_wizard_output_checkbox_selected_rows_only;
    public static String data_transfer_wizard_output_label_copy_to_clipboard;
    public static String data_transfer_wizard_output_label_use_single_file;
    public static String data_transfer_wizard_output_label_directory;
    public static String data_transfer_wizard_output_label_encoding;
    public static String data_transfer_wizard_output_label_timestamp_pattern;
    public static String data_transfer_wizard_output_label_extract_type;
    public static String data_transfer_wizard_output_label_file_name_pattern;
    public static String data_transfer_wizard_output_label_insert_bom;
    public static String data_transfer_wizard_settings_label_binaries;
    public static String data_transfer_wizard_settings_label_encoding;
    public static String data_transfer_wizard_settings_label_formatting;

    public static String database_consumer_settings_option_use_transactions;
    public static String database_consumer_settings_option_commit_after;
    public static String database_consumer_settings_option_use_multi_insert;
    public static String database_consumer_settings_option_multi_insert_batch;
    public static String database_consumer_settings_option_skip_bind_values;
    public static String database_consumer_settings_option_disable_batches;
    public static String database_consumer_settings_option_ignore_duplicate_rows;
    public static String database_consumer_settings_option_on_duplicate_key_method_label;
    public static String database_consumer_settings_option_transfer_auto_generated_columns;
    public static String database_consumer_settings_option_disable_referential_integrity;
    public static String database_consumer_settings_option_use_bulk_load;
    public static String database_consumer_settings_option_truncate_before_load;
    public static String database_consumer_settings_option_enable_qm_logging;

    public static String data_transfer_settings_title_find_producer;
    public static String data_transfer_settings_message_find_data_producer;
    public static String data_transfer_settings_title_find_consumer;
    public static String data_transfer_settings_message_find_data_consumer;
    public static String database_consumer_settings_title_init_connection;
    public static String database_consumer_settings_message_error_connecting;
    public static String database_mapping_container_title_attributes_read_failed;
    public static String database_mapping_container_message_get_attributes_from;
    public static String database_transfer_consumer_task_error_occurred_during_data_load;
    public static String database_transfer_consumer_task_error_occurred_during_batch_insert;
    public static String stream_transfer_consumer_title_attributes_read_failed;
    public static String stream_transfer_consumer_message_cannot_get_attributes_from;
    public static String stream_transfer_consumer_title_configuration_load_failed;
    public static String stream_transfer_consumer_message_cannot_load_configuration;
    public static String stream_transfer_consumer_cannot_write_file;
    public static String stream_transfer_consumer_cannot_write_folder;
    public static String stream_transfer_consumer_access_denied;
    public static String stream_transfer_consumer_file_appeared;
    public static String stream_transfer_consumer_is_folder;
    public static String stream_transfer_consumer_no_space;
    public static String stream_transfer_consumer_cannot_read_value;
    public static String stream_transfer_consumer_no_result_set;
    public static String stream_transfer_consumer_error_cells;
    public static String stream_transfer_consumer_unread_cells;
    public static String stream_import_bytes_not_in_encoding;
    public static String stream_import_other_byte_order_mark;
    public static String stream_import_unknown_encoding;
    public static String stream_import_unterminated_quote;

    public static String data_transfer_task_handler_source_not_read;
    public static String data_transfer_task_handler_columns_gone;
    public static String data_transfer_task_handler_source_not_found;
    public static String data_transfer_task_handler_empty_tables_left;
    public static String data_transfer_task_handler_unexpected_error_title;
    public static String data_transfer_task_handler_unexpected_error_message;
    public static String data_transfer_task_handler_resoring_referential_integrity_unexpected_error_title;
    public static String data_transfer_task_handler_resoring_referential_integrity_unexpected_error_message;

    public static String data_transfer_blob_file_conflict_title;
    public static String data_transfer_file_conflict_ask_title;
    public static String data_transfer_file_conflict_ask_message;
    public static String data_transfer_file_conflict_ask;
    public static String data_transfer_file_conflict_cancel;
    public static String data_transfer_file_conflict_override;
    public static String data_transfer_file_conflict_fix_name;
    public static String data_transfer_file_conflict_append;
    public static String data_transfer_file_conflict_behavior_setting;
    public static String data_transfer_blob_file_conflict_behavior_setting;
    public static String data_transfer_file_conflict_behavior_apply_to_all;
    public static String data_transfer_file_conflict_behavior_apply_to_all_for_current_object;

    public static String data_transfer_expression_ambiguous_column;
    public static String data_transfer_expression_unknown_column;
    public static String data_transfer_summary_title;

    public static String pref_data_transfer_name_case_default;
    public static String pref_data_transfer_name_case_upper;
    public static String pref_data_transfer_name_case_lower;
    public static String pref_data_transfer_replacing_combo_do_not;
    public static String pref_data_transfer_replacing_combo_underscores;
    public static String pref_data_transfer_replacing_combo_camel_case;
    public static String data_transfer_shell_command_context_task;
    public static String data_transfer_shell_command_event_finished;
    public static String sql_script_task_txn_title;
    public static String sql_script_task_txn_before;
    public static String sql_script_task_txn_kept;
    public static String sql_script_task_txn_after;
    public static String sql_script_task_txn_commit;
    public static String sql_script_task_txn_rollback;
    public static String sql_script_task_txn_cancel;
    public static String sql_script_task_txn_keep;
    public static String sql_script_task_txn_error;
    public static String sql_script_task_txn_not_ended;
    public static String sql_script_task_errors_ignored;
    public static String sql_script_task_not_run;
    public static String sql_script_task_single_session;
    public static String sql_script_task_no_database;
    public static String sql_script_task_choose_database;
    public static String sql_script_task_choose_schema;

    public static String database_transfer_consumer_duplicates_skipped;
    public static String database_transfer_consumer_emptied;
    public static String data_transfer_row_security_lost;
    public static String data_transfer_row_security_hides;
    public static String data_transfer_row_security_unknown;
    public static String database_transfer_consumer_left_out;
    public static String database_transfer_consumer_left_out_partial;
    public static String database_transfer_consumer_columns_not_mapped;
    public static String database_transfer_consumer_counter_behind;
    public static String database_transfer_consumer_txn_before;
    public static String database_transfer_consumer_rolled_back_title;
    public static String database_transfer_consumer_rolled_back;
    public static String database_transfer_consumer_rolled_back_all;
    public static String database_transfer_consumer_rolled_back_truncate;
    public static String database_transfer_consumer_rolled_back_rows;
    public static String database_transfer_consumer_rollback_failed;
    public static String database_transfer_consumer_in_doubt;
    public static String database_transfer_consumer_target_canceled;
    public static String database_transfer_consumer_target_failed;
    public static String database_transfer_consumer_in_doubt_lost;
    public static String database_transfer_consumer_in_doubt_canceled_title;
    public static String database_transfer_consumer_in_doubt_batch;
    public static String database_transfer_consumer_in_doubt_no_answer;
    public static String database_transfer_consumer_in_doubt_truncate;
    public static String database_transfer_consumer_txn_ended;
    public static String database_transfer_producer_read_failed;
    public static String database_transfer_producer_bulk_read_failed;
    public static String database_transfer_consumer_rows_kept;
    public static String database_transfer_consumer_no_columns;
    public static String database_transfer_consumer_same_column;
    public static String database_transfer_consumer_same_name;
    public static String database_transfer_consumer_no_rows_kept;
    public static String database_transfer_consumer_truncate_kept;
    public static String database_transfer_consumer_binary_text_refused;
    public static String database_transfer_consumer_binary_text_unmarked;
    public static String database_transfer_consumer_bytes_not_text;
    public static String database_transfer_consumer_type_not_text;
    public static String database_transfer_consumer_columns_missing;
    public static String database_transfer_consumer_first_row_type;
    public static String database_transfer_consumer_number_not_held;
    public static String database_transfer_consumer_number_changed;
    public static String database_transfer_consumer_whole_number;
    public static String database_transfer_consumer_repeated_time;
    public static String database_transfer_consumer_geometry_too_long;
    public static String database_transfer_consumer_geometry_not_held;
    public static String database_transfer_producer_user_work_undone;
    public static String database_transfer_producer_other_place;
    public static String database_transfer_producer_choose_database;
    public static String database_transfer_producer_choose_schema;

    public static String data_exporter_dbunit_no_year;
    public static String data_exporter_xlsx_cells_cut_title;
    public static String data_exporter_xlsx_cells_cut;
    public static String data_exporter_xlsx_cells_cut_data;
    public static String data_exporter_xlsx_cells_cut_header;
    public static String data_exporter_xlsx_cells_cut_sql;
    public static String data_exporter_xlsx_info_time;
    public static String data_exporter_xlsx_info_connection;
    public static String data_exporter_xlsx_info_rows;
    public static String database_transfer_consumer_column_without_values;

    static {
        // initialize resource bundle
        NLS.initializeMessages(BUNDLE_NAME, DTMessages.class);
    }

    private DTMessages() {
    }
}
