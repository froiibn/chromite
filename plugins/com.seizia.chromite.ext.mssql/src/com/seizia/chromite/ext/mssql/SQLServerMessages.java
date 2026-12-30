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
package com.seizia.chromite.ext.mssql;

import org.eclipse.osgi.util.NLS;

/**
 * 변경 이력:
 * - 2026-12-25 Chromite: {@code authentication_windows_unsupported}: Windows가 아닌 곳의 Windows 인증(결함 698)
 * - 2026-12-11 Chromite: {@code source_unavailable}: 서버가 정의를 주지 않는 개체(암호화된 모듈)의 정의 자리에 두는 주석
 *   (앱 변경 322, docs/chromite/schema-compare.md "읽을 수 없는 정의")
 * - 2026-12-15 Chromite: {@code dependencies_*}: "종속성" 폴더의 두 묶음 이름과 설명 (앱 변경 400 P16, {@code SQLServerDependencyGroup})
 * - 2026-12-25 Chromite: {@code source_encrypted}, {@code source_no_permission}, {@code source_not_sql}: 그 까닭을 카탈로그로 알 때의 주석.
 *   {@code source_unavailable}은 알 수 없을 때만 쓴다 (결함 707, 같은 문서)
 * - 2026-12-29 Chromite: {@code column_character_not_held}: 열의 코드 페이지에 없는 글자의 거절 (작업 1242,
 *   docs/chromite/swing-data-transfer.md "SQL Server varchar 열의 글자")
 * - 2026-12-30 Chromite: {@code column_default_unread} (작업 1368, docs/chromite/schema-compare.md "SQL Server의 숨은 기본값과 식")
 */
public class SQLServerMessages extends NLS {
    static final String BUNDLE_NAME = "com.seizia.chromite.ext.mssql.SQLServerMessages"; //$NON-NLS-1$

    public static String authentication_sql_server_title;
    public static String authentication_sql_server_description;
    public static String authentication_windows_title;
    public static String authentication_windows_description;
    public static String authentication_windows_unsupported;
    public static String authentication_ad_password_title;
    public static String authentication_ad_password_description;
    public static String authentication_ad_msi_title;
    public static String authentication_ad_msi_description;
    public static String authentication_ad_interactive_title;
    public static String authentication_ad_interactive_description;
    public static String authentication_ad_integrated_title;
    public static String authentication_ad_integrated_description;
    public static String authentication_other_title;
    public static String authentication_other_description;

    public static String password_expired_prompt;
    public static String password_change_error_message;

    public static String index_type_Heap;
    public static String index_type_NonClustered;
    public static String index_type_Default;
    public static String index_type_XML;
    public static String index_type_Spatial;

    // Chromite: database file properties (docs/chromite/mssql-storage.md)
    public static String storage_growth_none;
    public static String storage_size_unlimited;
    public static String column_default_restore;
    public static String column_default_unread;
    public static String column_encryption_left_out;
    public static String column_filestream_left_out;
    public static String column_xml_schema_missing;
    public static String column_xml_schema_unread;
    public static String table_history_unread;
    public static String index_bucket_count_unread;

    // Chromite: a definition the server does not give (docs/chromite/schema-compare.md "읽을 수 없는 정의")
    public static String source_unavailable;
    public static String source_encrypted;
    public static String source_no_permission;
    public static String source_not_sql;

    // Chromite: the two groups of the Dependencies folder (SQLServerDependencyGroup)
    public static String dependencies_dependency_name;
    public static String dependencies_dependency_description;
    public static String dependencies_dependent_name;
    public static String dependencies_dependent_description;

    public static String column_character_not_held;

    static {
        // initialize resource bundle
        NLS.initializeMessages(BUNDLE_NAME, SQLServerMessages.class);
    }

    private SQLServerMessages() {
    }
}
