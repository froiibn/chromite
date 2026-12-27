/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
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
package com.seizia.chromite.model.sql.messages;

import org.eclipse.osgi.util.NLS;

/**
 * Messages of the SQL model.
 *
 * 변경 이력:
 * - 2026-11-12 Chromite: 실행 중 연결이 끊긴 쿼리의 문구(model_sql_exec_lost_*) 추가 (앱 변경 #86, docs/chromite/transactions.md "연결이 끊긴 쿼리")
 * - 2026-12-05 읽기 전용 연결의 거절 글(model_sql_exec_read_only_refused)을 ui.swing의 editor_sql_read_only_refused에서 옮김.
 *   쿼리 창과 SQL 스크립트 작업이 같은 글을 쓴다 (앱 변경 234, docs/chromite/swing-sql-exec-safety.md "SQL 스크립트 작업의 읽기 전용 연결")
 * - 2026-12-12 세션을 읽기·쓰기로 바꾸는 시작 쿼리의 거절 글(model_sql_exec_read_only_switch_refused) 추가. 바꾸는 문장의 거절 글은 그런
 *   문장에 맞지 않는다 (앱 변경 317, docs/chromite/swing-sql-exec-safety.md "읽기·쓰기로 바꾸는 시작 쿼리")
 * - 2026-12-26 되돌리기 스크립트의 거절 이유와 머리글(model_sql_undo_*) 추가 (docs/chromite/undo-script.md)
 * - 2026-12-26 키의 형식, ON UPDATE 동작, 트리거와 키의 글을 더하고, 바뀔 행의 표를 보이지 못하는 이유(model_sql_affected_rows_session)를 추가
 * - 2026-12-26 세션이 결과가 나온 DB·스키마에 없을 때 다시 읽기를 거절하는 글(model_sql_exec_result_place_refused) 추가
 *   (작업 741, docs/chromite/swing-sql-editor-plus.md "결과가 나온 DB에서만 다시 읽기")
 * - 2026-12-27 데이터 비교의 거절 이유, 비교하지 않은 열, 알림(model_sql_data_compare_*) 추가 (작업 833, docs/chromite/data-compare.md)
 * - 2026-12-27 저장된 작업의 쿼리에 값이 없는 매개변수가 있을 때의 글(model_sql_exec_parameter_no_value) 추가
 *   (작업 895, docs/chromite/swing-database-tasks.md "값이 없는 매개변수")
 * - 2026-12-27 포함한 파일에서 난 오류의 자리(model_sql_exec_included_place) 추가 (작업 928, docs/chromite/swing-query-commands.md "@include")
 * - 2026-12-28 글이 있는 스크립트에서 문장을 찾지 못했을 때의 글(model_sql_exec_no_statement) 추가
 *   (작업 978, docs/chromite/swing-database-tasks.md "문장을 찾지 못한 스크립트")
 */
public class ModelSQLMessages extends NLS {
    static final String BUNDLE_NAME = "com.seizia.chromite.model.sql.messages.ModelSQLResources"; //$NON-NLS-1$

    public static String model_sql_semantic_symbolClass_UNKNOWN;
    public static String model_sql_semantic_symbolClass_QUOTED;
    public static String model_sql_semantic_symbolClass_RESERVED;
    public static String model_sql_semantic_symbolClass_STRING;
    public static String model_sql_semantic_symbolClass_CATALOG;
    public static String model_sql_semantic_symbolClass_SCHEMA;
    public static String model_sql_semantic_symbolClass_TABLE;
    public static String model_sql_semantic_symbolClass_OBJECT;
    public static String model_sql_semantic_symbolClass_TYPE;
    public static String model_sql_semantic_symbolClass_FUNCTION;
    public static String model_sql_semantic_symbolClass_TABLE_ALIAS;
    public static String model_sql_semantic_symbolClass_COLUMN;
    public static String model_sql_semantic_symbolClass_COLUMN_DERIVED;
    public static String model_sql_semantic_symbolClass_COMPOSITE_FIELD;
    public static String model_sql_semantic_symbolClass_SQL_BATCH_VARIABLE;
    public static String model_sql_semantic_symbolClass_CHROMITE_VARIABLE;
    public static String model_sql_semantic_symbolClass_CHROMITE_PARAMETER;
    public static String model_sql_semantic_symbolClass_CHROMITE_COMMAND;
    public static String model_sql_semantic_symbolClass_ERROR;

    // Query execution confirmations (com.seizia.chromite.model.sql.exec.SQLQueryExecuteHandler)
    public static String model_sql_exec_confirm_title;
    public static String model_sql_exec_confirm_message;
    public static String model_sql_exec_many_results_title;
    public static String model_sql_exec_many_results_message;

    // A lost connection during a query (com.seizia.chromite.model.sql.exec.SQLQueryRecovery)
    public static String model_sql_exec_lost_not_run_again;
    public static String model_sql_exec_lost_outcome_unknown;
    public static String model_sql_exec_lost_part_may_have_run;
    public static String model_sql_exec_lost_ran_again;
    public static String model_sql_exec_lost_transaction;
    public static String model_sql_exec_lost_transaction_unknown;

    // A statement refused on a read-only connection (com.seizia.chromite.model.sql.exec.SQLReadOnlyCheck)
    public static String model_sql_exec_read_only_refused;
    public static String model_sql_exec_read_only_switch_refused;
    public static String model_sql_exec_result_place_refused;
    // The place of an error in an included file: the file, the line (com.seizia.chromite.model.sql.exec.SQLScriptProcessor)
    public static String model_sql_exec_included_place;
    public static String model_sql_exec_no_statement;
    // A saved task whose query has a parameter without a value (com.seizia.chromite.model.sql.SQLScriptContext)
    public static String model_sql_exec_parameter_no_value;

    // The rows an UPDATE or DELETE will hit (com.seizia.chromite.model.sql.exec.SQLAffectedRowsPreview)
    public static String model_sql_affected_rows_session;

    // An undo script for an UPDATE, a DELETE or a save of the result grid (com.seizia.chromite.model.sql.exec.SQLUndoScript, SQLUndoRowChanges)
    public static String model_sql_undo_refused_database;
    public static String model_sql_undo_refused_table;
    public static String model_sql_undo_refused_session;
    public static String model_sql_undo_refused_set;
    public static String model_sql_undo_refused_no_key;
    public static String model_sql_undo_refused_key_type;
    public static String model_sql_undo_refused_key_changed;
    public static String model_sql_undo_refused_columns;
    public static String model_sql_undo_refused_other_values;
    public static String model_sql_undo_refused_rows;
    public static String model_sql_undo_refused_size;
    public static String model_sql_undo_refused_identity;
    public static String model_sql_undo_refused_trigger;
    public static String model_sql_undo_refused_row_security;
    public static String model_sql_undo_refused_cascade;
    public static String model_sql_undo_refused_cascade_update;
    public static String model_sql_undo_refused_changed;
    public static String model_sql_undo_refused_unreadable;
    public static String model_sql_undo_refused_open_transaction;
    public static String model_sql_undo_refused_next_transaction;
    public static String model_sql_undo_refused_shared_transaction;
    public static String model_sql_undo_refused_server_auto_commit;
    public static String model_sql_undo_refused_session_settings;
    public static String model_sql_undo_refused_engine;
    public static String model_sql_undo_refused_no_transactions;
    public static String model_sql_undo_refused_conflict;
    public static String model_sql_undo_refused_tables;
    public static String model_sql_undo_refused_child_rows;
    public static String model_sql_undo_refused_unsaved_tables;
    public static String model_sql_undo_refused_grid_key;
    public static String model_sql_undo_refused_same_row;
    public static String model_sql_undo_refused_trigger_key;
    public static String model_sql_undo_header_title;
    public static String model_sql_undo_header_connection;
    public static String model_sql_undo_header_rows;
    public static String model_sql_undo_header_child_deleted;
    public static String model_sql_undo_header_child_changed;
    public static String model_sql_undo_header_unsaved;
    public static String model_sql_undo_header_hidden;
    public static String model_sql_undo_other_rows;
    public static String model_sql_undo_header_statement;
    public static String model_sql_undo_header_limits;
    public static String model_sql_undo_header_triggers;
    public static String model_sql_undo_header_trigger_key;
    public static String model_sql_undo_header_order;
    public static String model_sql_undo_header_unique;
    public static String model_sql_undo_header_grid;
    public static String model_sql_undo_header_added;
    public static String model_sql_undo_header_gone;
    public static String model_sql_undo_header_stale;
    public static String model_sql_undo_header_missing;
    public static String model_sql_undo_header_count;
    public static String model_sql_undo_header_no_count;

    // Comparison of the rows of two tables (com.seizia.chromite.model.sql.exec.SQLDataCompare)
    public static String model_sql_data_compare_source;
    public static String model_sql_data_compare_target;
    public static String model_sql_data_compare_refused_database;
    public static String model_sql_data_compare_refused_types;
    public static String model_sql_data_compare_refused_table;
    public static String model_sql_data_compare_refused_session;
    public static String model_sql_data_compare_refused_trigger;
    public static String model_sql_data_compare_refused_row_security;
    public static String model_sql_data_compare_refused_same;
    public static String model_sql_data_compare_refused_single_connection;
    public static String model_sql_data_compare_refused_no_key;
    public static String model_sql_data_compare_refused_key_type;
    public static String model_sql_data_compare_refused_key_masked;
    public static String model_sql_data_compare_refused_key_mask_unknown;
    public static String model_sql_data_compare_refused_key_value;
    public static String model_sql_data_compare_refused_order;
    public static String model_sql_data_compare_refused_changed;
    public static String model_sql_data_compare_refused_columns;
    public static String model_sql_data_compare_column_only_source;
    public static String model_sql_data_compare_column_only_target;
    public static String model_sql_data_compare_column_generated;
    public static String model_sql_data_compare_column_type;
    public static String model_sql_data_compare_column_masked;
    public static String model_sql_data_compare_column_mask_unknown;
    public static String model_sql_data_compare_column_unreadable;
    public static String model_sql_data_compare_note_locking;
    public static String model_sql_data_compare_note_policy;
    public static String model_sql_data_compare_script_title;
    public static String model_sql_data_compare_script_table;
    public static String model_sql_data_compare_script_rows;
    public static String model_sql_data_compare_script_changed;
    public static String model_sql_data_compare_script_not_exact;
    public static String model_sql_data_compare_script_columns;
    public static String model_sql_data_compare_script_later;
    public static String model_sql_data_compare_script_triggers;
    public static String model_sql_data_compare_script_children;
    public static String model_sql_data_compare_script_order;
    public static String model_sql_data_compare_script_circle;
    public static String model_sql_data_compare_script_left_out;
    public static String model_sql_data_compare_script_unique;
    public static String model_sql_data_compare_script_progress;
    public static String model_sql_data_compare_script_refused_rows;
    public static String model_sql_data_compare_script_refused_size;
    public static String model_sql_data_compare_script_refused_keys;
    public static String model_sql_data_compare_script_refused_conflict;
    public static String model_sql_data_compare_script_refused_required;
    public static String model_sql_data_compare_script_refused_identity;
    public static String model_sql_data_compare_script_refused_changed;
    public static String model_sql_data_compare_script_refused_unreadable;

    static {
        // initialize resource bundle
        NLS.initializeMessages(BUNDLE_NAME, ModelSQLMessages.class);
    }

    private ModelSQLMessages() {
    }

}
