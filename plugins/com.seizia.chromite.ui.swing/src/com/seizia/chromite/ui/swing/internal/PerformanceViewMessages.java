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
 * Activity Monitor의 Performance 탭의 화면 문구.
 *
 * 설계: 기능별 묶음 규칙(docs/chromite/swing-l10n.md)에 따라 이 기능만의 {@link NLS} 묶음을 둔다. 키 접두사는 {@code perfview_}다. 목록 제목과 열,
 * 확인하지 못한 이유는 모델 번들의 {@code PerformanceMessages}가 맡는다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 898, docs/chromite/performance-report.md)
 */
public class PerformanceViewMessages extends NLS {
    private static final String BUNDLE_NAME = "com.seizia.chromite.ui.swing.internal.PerformanceViewMessages"; //$NON-NLS-1$

    public static String perfview_command;
    public static String perfview_command_tip;
    public static String perfview_tab;
    public static String perfview_source_label;
    public static String perfview_source_tip;
    public static String perfview_database_label;
    public static String perfview_database_tip;
    public static String perfview_order_label;
    public static String perfview_order_tip;
    public static String perfview_open;
    public static String perfview_stop;
    public static String perfview_reading;
    public static String perfview_not_supported;
    public static String perfview_shared_transaction;

    static {
        NLS.initializeMessages(BUNDLE_NAME, PerformanceViewMessages.class);
    }

    private PerformanceViewMessages() {
    }
}
