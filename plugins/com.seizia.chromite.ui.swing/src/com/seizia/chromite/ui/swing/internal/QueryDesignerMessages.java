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
 * 쿼리 디자이너 문서 탭의 화면 문구.
 *
 * 설계: 기능별 묶음 규칙(docs/chromite/swing-l10n.md)에 따라 따로 둔다. 영어가 기본, 한국어는 {@code QueryDesignerMessages_ko.properties}이고 키
 * 접두사는 {@code qd_}다. 확대·배치 문구는 ER 다이어그램의 것({@link ErdMessages})을 쓴다. SQL 낱말(INNER JOIN)은 옮기지 않는다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (docs/chromite/query-designer.md)
 * - 2026-12-29 쿼리 창의 문장 열기와 적용 (docs/chromite/query-designer.md "쿼리 창의 문장")
 */
public class QueryDesignerMessages extends NLS {
    private static final String BUNDLE_NAME = "com.seizia.chromite.ui.swing.internal.QueryDesignerMessages"; //$NON-NLS-1$

    public static String qd_title;
    public static String qd_tab_title;
    public static String qd_tab_tooltip;
    public static String qd_load_failed;
    public static String qd_too_many_tables;
    public static String qd_drop_tables_only;
    public static String qd_drop_other_connection;
    public static String qd_drop_other_database;
    public static String qd_join;
    public static String qd_join_kept;
    public static String qd_join_all_rows;
    public static String qd_join_lost_rows;
    public static String qd_join_remove;
    public static String qd_line_not_comparable;
    public static String qd_line_different_kinds;
    public static String qd_add_again;
    public static String qd_remove;
    public static String qd_problem_no_table;
    public static String qd_problem_not_joined;
    public static String qd_problem_mixed_kinds;
    public static String qd_problem_kind_not_supported;
    public static String qd_problem_no_column;
    public static String qd_problem_sort_not_selected;
    public static String qd_problem_condition;
    public static String qd_row_limit_unknown;
    public static String qd_column;
    public static String qd_label;
    public static String qd_output;
    public static String qd_sort;
    public static String qd_sort_position;
    public static String qd_sort_ascending;
    public static String qd_sort_descending;
    public static String qd_group;
    public static String qd_end_value;
    public static String qd_apply;
    public static String qd_apply_tip;
    public static String qd_refused;
    public static String qd_column_of_several_tables;
    public static String qd_apply_closed;
    public static String qd_apply_other_connection;
    public static String qd_apply_other_database;
    public static String qd_apply_running;
    public static String qd_apply_read_only;
    public static String qd_apply_changed;

    static {
        // initialize resource bundle
        NLS.initializeMessages(BUNDLE_NAME, QueryDesignerMessages.class);
    }

    private QueryDesignerMessages() {
    }
}
