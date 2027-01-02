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
package com.seizia.chromite.tools.compare.schema;

import org.eclipse.osgi.util.NLS;

/**
 * Comments that the schema compare script carries (manual steps and the header).
 *
 * 설계: 스크립트 주석은 사용자가 쿼리 창에서 읽는 글이므로 NLS 묶음에 둔다. 영어가 기본({@code SchemaCompareMessages.properties}),
 * 한국어는 {@code SchemaCompareMessages_ko.properties}이고 OS 언어를 따른다. {0} 자리표시자가 있는 값은 {@link NLS#bind}로만 쓰므로
 * 작은따옴표를 두 번 쓴다('').
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성 (docs/chromite/schema-compare.md)
 * - 2026-12-06 {@code script_auto_generated_not_set}: 드라이버가 자동 생성을 스크립트로 쓰지 못하는 열(예: 이미 있는 열의 SQL Server
 *   IDENTITY)을 알리는 주석
 * - 2026-12-20 {@code script_type_not_found}, {@code script_type_not_found_table}: 원본의 사용자 정의 형식이 대상에 없어 열이나 테이블을
 *   스크립트에서 뺐다는 주석 (결함 548, docs/chromite/schema-compare.md "사용자 정의 형식")
 * - 2026-12-20 {@code script_type_not_found_object}: 시퀀스·루틴이 쓰는 사용자 정의 형식이 대상에 없어 그 객체를 스크립트에서 뺐다는 주석
 *   (결함 570, docs/chromite/schema-compare.md "사용자 정의 형식")
 * - 2026-12-20 {@code script_cannot_change_sequence_type}: 시퀀스의 형식을 그 자리에서 바꿀 수 없어 스크립트가 그대로 둔다는 주석
 *   (결함 573, docs/chromite/schema-compare.md "시퀀스 형식")
 * - 2026-12-20 {@code script_view_recreated_table}, {@code script_view_recreated_columns}: 바뀐 뷰를 그 자리에서 바꾸지 못해 지우고 다시
 *   만들 때 대상이 그 뷰에 둔 것을 잃는다는 주석 (결함 601, docs/chromite/schema-compare.md "뷰 바꾸기")
 * - 2026-12-20 {@code script_view_indexes_recreated}, {@code script_view_index_needs_clustered}: 뷰의 클러스터형 인덱스를 지우면 다른 인덱스도
 *   지워져 다시 만든다는 주석과, 클러스터형 인덱스가 없어 인덱스를 만들지 않는다는 주석 (작업 606, docs/chromite/schema-compare.md "뷰의 인덱스")
 * - 2026-12-20 {@code script_cannot_change_description}, {@code script_description_not_set}: 드라이버가 설명을 바꾸지 못한다는 주석과, 다시 만드는
 *   객체에 스크립트가 설명을 넣지 않는다는 주석 (작업 607, docs/chromite/schema-compare.md "설명")
 * - 2026-12-20 {@code script_foreign_key_not_remade}: 스크립트가 외래 키가 기대는 키·테이블·열을 아주 지워 그 외래 키도 지우고 다시
 *   만들지 않는다는 주석 (결함 616, docs/chromite/schema-compare.md "참조되는 키의 외래 키")
 * - 2026-12-27 {@code script_collation_*}, {@code script_cannot_change_collation}, {@code script_charset_*}: 열의 정렬 규칙과 문자 집합이
 *   원본과 달라지거나 바뀔 때의 주석 (작업 881, docs/chromite/schema-compare.md "열의 문자 집합과 정렬 규칙")
 * - 2026-12-28 {@code error_*}: 비교를 멈추는 오류. {@code script_foreign_key_filtered}: 필터가 가린 테이블을 참조하는 외래 키를 만들지 않는다는
 *   주석 (작업 1073, docs/chromite/schema-compare.md "읽지 못한 것과 없는 것")
 * - 2026-12-28 {@code script_on_update_not_copied} (작업 1140, 같은 문서)
 * - 2026-12-29 {@code script_descriptions_not_copied} (작업 1145, 같은 문서)
 * - 2026-12-29 {@code script_invisible_not_copied} (작업 1145, 같은 문서)
 * - 2026-12-29 {@code script_foreign_key_unread}, {@code script_foreign_key_held} (작업 1146, 같은 문서)
 * - 2026-12-29 {@code script_check_not_copied} (작업 1154, 같은 문서)
 * - 2026-12-29 {@code script_checks_unread} (작업 1154, 같은 문서)
 * - 2026-12-29 {@code script_check_name_taken}, {@code script_check_dropped_first} (작업 1154, 같은 문서)
 * - 2026-12-29 {@code script_check_backslash} (작업 1307, 같은 문서)
 * - 2026-12-29 {@code script_table_*unread}, {@code script_object_held}, {@code script_object_unread}, {@code script_description_unread}
 *   (작업 1083, docs/chromite/unread-table-parts.md)
 * - 2026-12-29 {@code script_routine_unread} (작업 1187, docs/chromite/postgresql-unlisted-types.md)
 * - 2026-12-29 {@code script_history_*} (작업 1212, docs/chromite/mssql-schema-ddl.md "시스템 버전 관리 테이블")
 * - 2026-12-30 {@code script_default_hidden}, {@code script_expression_unread} (작업 1368, docs/chromite/schema-compare.md
 *   "SQL Server의 숨은 기본값과 식")
 * - 2027-01-02 {@code script_row_security_not_copied}, {@code script_polic*} (작업 1399, 같은 문서 "PostgreSQL의 행 보안")
 * - 2027-01-02 {@code script_security_policies_*} (작업 1400, 같은 문서 "SQL Server와 Oracle의 보안 정책")
 * - 2027-01-02 {@code script_own_description_lost}: 다시 만드는 객체가 대상에서 제 설명을 잃는다는 주석 (작업 1484, 같은 문서
 *   "다시 만드는 개체의 설명")
 */
public class SchemaCompareMessages extends NLS {
    private static final String BUNDLE_NAME = "com.seizia.chromite.tools.compare.schema.SchemaCompareMessages"; //$NON-NLS-1$

    public static String script_header_source;
    public static String script_header_target;
    public static String script_header_review;
    public static String script_cannot_drop;
    public static String script_cannot_create;
    public static String script_cannot_change_type;
    public static String script_cannot_change_column;
    public static String script_computed_column_follows;
    public static String script_generated_column_kept;
    public static String script_ordinary_column;
    public static String script_stored_column_added;
    public static String script_cannot_change_table;
    public static String script_cannot_change_options;
    public static String script_index_options;
    public static String script_heap_options;
    public static String script_options_left_out;
    public static String script_index_condition;
    public static String script_unique_index_condition;
    public static String script_index_included_columns;
    public static String script_unique_index_keys;
    public static String script_key_not_indexable;
    public static String script_key_not_indexable_kept;
    public static String script_primary_key_not_indexable;
    public static String script_column_indexes_remade;
    public static String script_column_change_refused;
    public static String script_column_index_kept;
    public static String script_column_index_unfit;
    public static String script_column_values_shortened;
    public static String script_column_values_bytes;
    public static String script_column_values_bits;
    public static String script_table_definition_differs;
    public static String script_table_name_internal;
    public static String script_cannot_change_key;
    public static String script_cannot_change_sequence;
    public static String script_cannot_change_sequence_type;
    public static String script_other_database;
    public static String script_no_definition;
    public static String script_check_backslash;
    public static String script_check_not_copied;
    public static String script_checks_unread;
    public static String script_check_name_taken;
    public static String script_check_dropped_first;
    public static String script_default_not_copied;
    public static String script_default_hidden;
    public static String script_expression_unread;
    public static String script_invisible_not_copied;
    public static String script_encryption_key_missing;
    public static String script_encryption_not_copied;
    public static String script_mask_not_copied;
    public static String script_mask_kept;
    public static String script_attribute_not_copied;
    public static String script_column_not_added;
    public static String script_on_update_not_copied;
    public static String script_auto_generated_not_set;
    public static String script_auto_increment_no_key;
    public static String script_column_computed;
    public static String script_column_server_written;
    public static String script_identity_narrowed;
    public static String script_key_column_null;
    public static String script_type_not_found;
    public static String script_type_not_found_table;
    public static String script_type_not_found_object;
    public static String script_collation_not_found;
    public static String script_collation_not_found_default;
    public static String script_collation_target_default;
    public static String script_cannot_change_collation;
    public static String script_charset_widened;
    public static String script_charset_narrowed;
    public static String script_view_recreated_table;
    public static String script_view_recreated_columns;
    public static String script_view_indexes_recreated;
    public static String script_view_index_needs_clustered;
    public static String script_cannot_change_description;
    public static String script_description_not_set;
    public static String script_own_description_lost;
    public static String script_descriptions_not_copied;
    public static String script_foreign_key_not_remade;
    public static String script_foreign_key_rule_lost;
    public static String script_foreign_key_filtered;
    public static String script_foreign_key_unread;
    public static String script_routine_unread;
    public static String script_foreign_key_held;
    public static String script_table_unread;
    public static String script_table_not_created_unread;
    public static String script_table_created_unread;
    public static String script_object_held;
    public static String script_object_held_in_memory;
    public static String script_memory_table;
    public static String script_memory_table_schema_only;
    public static String script_foreign_key_in_memory;
    public static String script_row_security_not_copied;
    public static String script_policies_unread;
    public static String script_policy_role_missing;
    public static String script_policy_held;
    public static String script_security_policies_not_written;
    public static String script_security_policies_extra;
    public static String script_security_policies_differ;
    public static String script_security_policies_unread;
    public static String script_object_unread;
    public static String script_description_unread;
    public static String script_history_table;
    public static String script_history_table_schema;
    public static String script_history_table_name;
    public static String script_history_indexes;
    public static String error_not_connected;
    public static String error_container_missing;
    public static String error_container_filtered;
    public static String error_container_not_read;
    public static String error_being_refreshed;

    static {
        NLS.initializeMessages(BUNDLE_NAME, SchemaCompareMessages.class);
    }

    private SchemaCompareMessages() {
    }
}
