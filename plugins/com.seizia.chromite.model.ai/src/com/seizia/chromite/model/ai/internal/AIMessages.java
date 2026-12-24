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
package com.seizia.chromite.model.ai.internal;

import org.eclipse.osgi.util.NLS;

/**
 * Texts of the AI model bundle.
 *
 * 변경 이력:
 * - 2026-12-15 {@code ai_execute_confirm_transaction_message}: {@code @ai}가 만든 스크립트에 COMMIT·ROLLBACK이 있을 때의 확인 문구
 *   (앱 변경 397, docs/chromite/swing-sql-exec-safety.md "@ai 명령의 확인 규칙")
 * - 2026-12-19 동기화 틀과 함께 지운 AISyncUnit의 이름 문구(ai_sync_unit_name) 삭제(작업 507, docs/chromite/datadam-removal.md)
 * - 2026-12-24 {@code ai_command_no_provider}, {@code ai_command_provider_not_set_up}: {@code @ai}가 쓸 제공자가 없을 때의 오류 (작업 702)
 * - 2026-12-25 {@code ai_copilot_*}: GitHub Copilot 제공자의 진행 표시와 오류 (작업 36, docs/chromite/copilot-provider.md)
 */
public class AIMessages extends NLS {
    static final String BUNDLE_NAME = "com.seizia.chromite.model.ai.internal.AIMessages"; //$NON-NLS-1$

    public static String ai_scope_current_schema;
    public static String ai_scope_current_database;
    public static String ai_scope_current_datasource;
    public static String ai_scope_custom;

    public static String ai_execute_query_title;
    public static String ai_execute_query_confirm_sql_message;
    public static String ai_execute_query_confirm_dml_message;
    public static String ai_execute_query_confirm_ddl_message;
    public static String ai_execute_query_confirm_other_message;
    public static String ai_execute_query_auto_commit_disabled_title;
    public static String ai_execute_query_auto_commit_disabled_message;
    public static String ai_execute_command_confirm_sql_message;
    public static String ai_execute_command_confirm_dml_message;
    public static String ai_execute_command_confirm_ddl_message;
    public static String ai_execute_command_confirm_other_message;
    public static String ai_execute_confirm_transaction_message;
    public static String ai_empty_engine_response;
    public static String ai_warning_chat_history_truncated;
    public static String ai_warning_chat_history_truncated_linked;
    public static String ai_warning_chat_history_truncated_admin;
    public static String ai_command_not_connected;
    public static String ai_command_empty_prompt;
    public static String ai_command_no_provider;
    public static String ai_command_provider_not_set_up;
    public static String ai_command_confirm_usage_title;
    public static String ai_command_confirm_usage_message;
    public static String ai_command_services_restricted;
    public static String ai_command_generate_sql;
    public static String ai_command_process_generated_sql;
    public static String ai_command_empty_response;

    public static String ai_copilot_unsupported_system;
    public static String ai_copilot_runtime_missing;
    public static String ai_copilot_downloading;
    public static String ai_copilot_unpacking;
    public static String ai_copilot_download_failed;
    public static String ai_copilot_download_cut;
    public static String ai_copilot_download_damaged;
    public static String ai_copilot_host_not_found;
    public static String ai_copilot_start_failed;
    public static String ai_copilot_runtime_ended;
    public static String ai_copilot_no_answer;
    public static String ai_copilot_no_connection;
    public static String ai_copilot_token_missing;
    public static String ai_copilot_token_rejected;
    public static String ai_copilot_no_access;
    public static String ai_copilot_limit_reached;
    public static String ai_copilot_request_failed;
    public static String ai_copilot_foreign_tool;

    public static String ai_error_request_timed_out;
    public static String ai_error_request_timed_out_linked;
    public static String ai_error_request_timed_out_admin;

    public static String ai_settings_save_error_title;

    static {
        // initialize resource bundle
        NLS.initializeMessages(BUNDLE_NAME, AIMessages.class);
    }

    private AIMessages() {
    }
}
