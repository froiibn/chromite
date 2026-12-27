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
 * Texts of the server alerts' notices ({@code SwingServerAlertsService}). The options are in {@link SettingsMessages}.
 *
 * 설계: 다른 작업과 같은 파일을 고치지 않도록 이 클래스에 따로 둔다
 * (영어 {@code ServerAlertMessages.properties}, 한국어 {@code ServerAlertMessages_ko.properties}).
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 816, docs/chromite/server-alerts.md)
 * - 2026-12-27 오래 열린 트랜잭션({@code transaction_*})과 알림의 이름({@code kind_*}) (작업 816)
 * - 2026-12-27 세션 한도({@code limit_*}). 두 알림이 쓰는 단추 이름을 {@code show_processes}로 바꿈 (작업 816)
 * - 2026-12-28 디스크 공간({@code disk_*}). 권한 알림의 문구에서 세션이라는 말을 뺌 (작업 816)
 */
public class ServerAlertMessages extends NLS {
    private static final String BUNDLE_NAME = "com.seizia.chromite.ui.swing.internal.ServerAlertMessages"; //$NON-NLS-1$

    public static String blocked_title;
    public static String blocked_message;
    public static String blocked_more;
    public static String blocked_show_locks;
    public static String blocked_show_window;
    public static String blocker_session;
    public static String blocker_session_login;
    public static String blocker_window;
    public static String blocker_own_session;
    public static String over_title;
    public static String over_message;
    public static String transaction_title;
    public static String transaction_message;
    public static String transaction_more;
    public static String limit_title;
    public static String limit_message;
    public static String show_processes;
    public static String disk_title;
    public static String disk_volume;
    public static String disk_tablespace;
    public static String disk_more;
    public static String disk_show_usage;
    public static String kind_blocked_sessions;
    public static String kind_long_transactions;
    public static String kind_session_limit;
    public static String kind_disk_space;
    public static String state_title;
    public static String right_message;
    public static String right_copy;
    public static String paused_message;
    public static String failing_message;
    public static String failing_no_answer;

    static {
        NLS.initializeMessages(BUNDLE_NAME, ServerAlertMessages.class);
    }

    private ServerAlertMessages() {
    }
}
