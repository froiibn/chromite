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
package com.seizia.chromite.ui.swing.internal;

import org.eclipse.osgi.util.NLS;

/**
 * Swing 스키마 비교(Schema Compare 문서 탭)의 화면 문구.
 *
 * 설계: 기능별 묶음 규칙(docs/chromite/swing-l10n.md)에 따라 스키마 비교만의 {@link NLS} 묶음을 둔다. 영어가 기본
 * ({@code CompareMessages.properties}), 한국어는 {@code CompareMessages_ko.properties}이고 OS 언어를 따른다. 키 접두사는 {@code compare_}다.
 * {0} 자리표시자가 있는 값은 {@link NLS#bind}로만 쓰므로 작은따옴표를 두 번 쓴다(''). 스크립트 안의 주석은 모델 묶음
 * ({@code com.seizia.chromite.tools.compare.schema.SchemaCompareMessages})에 있다.
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성 (docs/chromite/schema-compare.md)
 * - 2026-12-06 스키마 비교의 고유 키 항목과 자동 생성 차이 이름 (docs/chromite/schema-compare.md "자동 생성과 UNIQUE")
 * - 2026-12-20 설명 차이 이름 {@code compare_property_description} (작업 607, docs/chromite/schema-compare.md "설명")
 * - 2026-12-27 데이터 비교의 화면 문구 {@code compare_data_*} (작업 833, docs/chromite/data-compare.md)
 * - 2026-12-27 정렬 규칙 차이 이름 {@code compare_property_collation} (작업 881, docs/chromite/schema-compare.md "열의 문자 집합과 정렬 규칙")
 * - 2026-12-28 스키마 비교에서 연결의 설정 때문에 빠진 것 {@code compare_summary_filtered}, {@code compare_summary_only_tables}
 *   (작업 1073, docs/chromite/schema-compare.md "읽지 못한 것과 없는 것")
 * - 2026-12-29 {@code compare_property_unread} (작업 1083, docs/chromite/unread-table-parts.md)
 * - 2026-12-29 {@code compare_kind_check} (작업 1154, docs/chromite/schema-compare.md "CHECK 제약 조건")
 * - 2027-01-02 {@code compare_kind_row_security}, {@code compare_kind_policy} (작업 1399, docs/chromite/schema-compare.md "PostgreSQL의 행 보안")
 */
public class CompareMessages extends NLS {
    private static final String BUNDLE_NAME = "com.seizia.chromite.ui.swing.internal.CompareMessages"; //$NON-NLS-1$

    public static String compare_title;
    public static String compare_tooltip;
    public static String compare_command;
    public static String compare_command_tip;
    public static String compare_label_source;
    public static String compare_label_target;
    public static String compare_label_database;
    public static String compare_label_schema;
    public static String compare_choose_connection;
    public static String compare_choose_database;
    public static String compare_choose_schema;
    public static String compare_none;
    public static String compare_swap;
    public static String compare_swap_tip;
    public static String compare_button;
    public static String compare_generate;
    public static String compare_generate_tip;
    public static String compare_progress_read;
    public static String compare_progress_compare;
    public static String compare_progress_script;
    public static String compare_choose_both;
    public static String compare_same;
    public static String compare_hint;
    public static String compare_group_only_source;
    public static String compare_group_only_target;
    public static String compare_group_different;
    public static String compare_summary;
    public static String compare_summary_not_compared;
    public static String compare_summary_filtered;
    public static String compare_summary_only_tables;
    public static String compare_checks_not_compared;
    public static String compare_policies_not_compared;
    public static String compare_side_source;
    public static String compare_side_target;
    public static String compare_side_both;
    public static String compare_no_differences;
    public static String compare_nothing_checked;
    public static String compare_kind_table;
    public static String compare_kind_view;
    public static String compare_kind_routine;
    public static String compare_kind_sequence;
    public static String compare_kind_column;
    public static String compare_kind_primary_key;
    public static String compare_kind_unique_key;
    public static String compare_kind_foreign_key;
    public static String compare_kind_check;
    public static String compare_kind_index;
    public static String compare_kind_trigger;
    public static String compare_kind_row_security;
    public static String compare_kind_policy;
    public static String compare_only_source;
    public static String compare_only_target;
    public static String compare_property_type;
    public static String compare_property_collation;
    public static String compare_property_nullable;
    public static String compare_property_default;
    public static String compare_property_auto_generated;
    public static String compare_property_expression;
    public static String compare_property_check;
    public static String compare_property_condition;
    public static String compare_property_options;
    public static String compare_property_columns;
    public static String compare_property_unique;
    public static String compare_property_reference;
    public static String compare_property_delete_rule;
    public static String compare_property_update_rule;
    public static String compare_property_visibility;
    public static String compare_property_attributes;
    public static String compare_property_definition;
    public static String compare_property_increment;
    public static String compare_property_min_value;
    public static String compare_property_max_value;
    public static String compare_property_description;
    public static String compare_property_unread;
    public static String compare_difference;
    public static String compare_empty_value;
    public static String compare_drop_tip;
    public static String compare_ddl_source;
    public static String compare_ddl_source_mapped;
    public static String compare_ddl_target;
    public static String compare_ddl_absent;
    public static String compare_ddl_loading;
    public static String compare_failed;
    public static String compare_script_failed;
    public static String compare_read_failed;
    public static String compare_missing;

    // Data Compare (DataComparePanel)
    public static String compare_data_title;
    public static String compare_data_tooltip;
    public static String compare_data_command;
    public static String compare_data_command_tip;
    public static String compare_label_table;
    public static String compare_choose_table;
    public static String compare_all_tables;
    public static String compare_several_tables;
    public static String compare_progress_tables;
    public static String compare_data_hint;
    public static String compare_data_choose_both;
    public static String compare_data_stop;
    public static String compare_data_connecting;
    public static String compare_data_reading;
    public static String compare_data_reading_table;
    public static String compare_data_stopping;
    public static String compare_data_stopped;
    public static String compare_data_group_not_compared;
    public static String compare_data_group_first;
    public static String compare_data_tables_different;
    public static String compare_data_tables_not_compared;
    public static String compare_data_tables_only_source;
    public static String compare_data_tables_only_target;
    public static String compare_data_tables_identical;
    public static String compare_data_table_identical;
    public static String compare_data_table_skipped;
    public static String compare_data_no_tables;
    public static String compare_data_no_differences;
    public static String compare_data_summary;
    public static String compare_data_summary_not_compared;
    public static String compare_data_skipped;
    public static String compare_data_unknown;
    public static String compare_data_not_read;
    public static String compare_data_source;
    public static String compare_data_target;
    public static String compare_data_script;
    public static String compare_data_script_empty;
    public static String compare_data_script_left_out;
    public static String compare_data_script_changed;
    public static String compare_data_script_not_exact;
    public static String compare_data_delete_tip;

    static {
        NLS.initializeMessages(BUNDLE_NAME, CompareMessages.class);
    }

    private CompareMessages() {
    }
}
