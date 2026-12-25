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
 * 지원 도구(Help 메뉴의 진단 정보 묶기, 기록 지우기, 설정 초기화)의 화면 문구.
 *
 * 설계: 기능별 묶음 규칙(docs/chromite/swing-l10n.md)에 따라 이 기능만의 {@link NLS} 묶음을 둔다. 영어가 기본, 한국어는
 * {@code SupportMessages_ko.properties}이고 OS 언어를 따른다. 키 접두사는 {@code support_}다.
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 388, docs/chromite/support-tools.md)
 * - 2026-12-26 기록 지우기의 되돌리기 스크립트 (docs/chromite/undo-script.md)
 */
public class SupportMessages extends NLS {
    private static final String BUNDLE_NAME = "com.seizia.chromite.ui.swing.internal.SupportMessages"; //$NON-NLS-1$

    public static String support_menu_diagnostics;
    public static String support_menu_clear_history;
    public static String support_menu_reset;

    public static String support_diag_title;
    public static String support_diag_contents;
    public static String support_diag_left_out;
    public static String support_diag_save;
    public static String support_diag_save_title;
    public static String support_diag_file_filter;
    public static String support_diag_overwrite;
    public static String support_diag_progress;
    public static String support_diag_done;
    public static String support_diag_open_folder;
    public static String support_diag_failed;
    public static String support_entry_contents;
    public static String support_entry_system;
    public static String support_entry_bundles;
    public static String support_entry_drivers;
    public static String support_entry_settings;
    public static String support_entry_log;

    public static String support_clear_title;
    public static String support_clear_choose;
    public static String support_clear_queries;
    public static String support_clear_files;
    public static String support_clear_connections;
    public static String support_clear_undo_scripts;
    public static String support_clear_button;
    public static String support_clear_done;

    public static String support_reset_title;
    public static String support_reset_confirm;
    public static String support_reset_button;
    public static String support_reset_scheduled;
    public static String support_reset_pending;
    public static String support_reset_undo;
    public static String support_reset_done;
    public static String support_reset_failed;
    public static String support_reset_partly;

    public static String support_close;

    static {
        NLS.initializeMessages(BUNDLE_NAME, SupportMessages.class);
    }

    private SupportMessages() {
    }
}
