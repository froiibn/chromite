/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.ext.mysql;

import org.eclipse.osgi.util.NLS;

/**
 * 변경 이력:
 * - 2026-11-07 SWT 프런트엔드 삭제로 쓰는 곳이 없어진 문구 삭제(docs/chromite/swt-removal.md)
 * - 2026-11-12 SSL 서버 인증서 확인에 CA 인증서가 없을 때의 안내(앱 변경 #81)
 * - 2026-12-28 좁아진 열에 들어가지 않는 값의 안내(작업 1071)
 * - 2026-12-29 {@code column_check_*}: MariaDB 열의 CHECK를 읽지 못해 열을 바꾸지 않음(작업 1149)
 * - 2026-12-30 {@link #columns_hidden}: 권한이 없어 가려진 열(작업 1370)
 * - 2027-01-02 {@link #column_label_lost}: 문자 집합이 담지 못하는 ENUM과 SET의 값(작업 890)
 */
public class MySQLMessages extends NLS {
    private static final String BUNDLE_NAME = "com.seizia.chromite.ext.mysql.MySQLMessages";

    public static String column_check_no_column;
    public static String column_check_unread;
    public static String column_label_lost;
    public static String columns_hidden;
    public static String exception_direct_database_rename;
    public static String narrowed_column_character;
    public static String narrowed_column_comment;
    public static String narrowed_column_label;
    public static String narrowed_column_null;
    public static String narrowed_column_out_of_range;
    public static String narrowed_column_progress;
    public static String narrowed_column_refused;
    public static String narrowed_column_refused_any_mode;
    public static String narrowed_column_too_long;
    public static String ssl_verify_without_ca;

    static {
        NLS.initializeMessages(BUNDLE_NAME, MySQLMessages.class);
    }

    private MySQLMessages() {
    }

}
