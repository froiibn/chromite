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
package com.seizia.chromite.registry.internal;

import org.eclipse.osgi.util.NLS;

/**
 * 변경 이력:
 * - 2026-11-06 드라이버 오프라인 모드 안내 문구(driver_offline_*) 추가, 한국어 번역 파일(_ko) 신설
 * - 2026-11-07 SWT 프런트엔드 삭제로 쓰는 곳이 없어진 문구 삭제(docs/chromite/swt-removal.md)
 * - 2026-11-07 오프라인 드라이버 설치 묶음 문구(driver_bundle_*) 추가(docs/chromite/driver-offline-bundle.md)
 * - 2026-12-02 읽기 전용 연결에서 데이터베이스를 바꾸는 작업을 거절하는 문구(task_read_only_refused) 추가
 *   (docs/chromite/swing-sql-exec-safety.md "읽기 전용 연결의 작업 거절")
 * - 2026-12-19 동기화 틀과 함께 지운 DataSourceSyncUnit의 이름 문구(data_source_sync_unit_name) 삭제(작업 507, docs/chromite/datadam-removal.md)
 * - 2026-12-25 사용자가 추가해야 하는 드라이버 파일이 없을 때의 문구(driver_file_missing, driver_file_to_add) 추가(작업 714, docs/chromite/drivers.md)
 * - 2026-12-29 밖에서도 바뀐 작업의 저장을 거절하는 문구(tasks_changed_outside) 추가(작업 1286, docs/chromite/settings-files.md)
 */
public class RegistryMessages extends NLS {
    public static final String BUNDLE_NAME = "com.seizia.chromite.registry.internal.RegistryMessages"; //$NON-NLS-1$

    public static String dialog_connection_auth_title;
    public static String dialog_connection_auth_title_for_handler;

    public static String dialog_connection_auth_username;
    public static String dialog_connection_auth_password;
    public static String dialog_connection_auth_passphrase;

    public static String dialog_data_source_synchronization_fail_title;
    public static String dialog_data_source_synchronization_fail_local_message;
    public static String dialog_data_source_synchronization_fail_remote_message;

    public static String navigator_settings_preset_simple_view_name;
    public static String navigator_settings_preset_simple_view_description;
    public static String navigator_settings_preset_advanced_view_name;
    public static String navigator_settings_preset_advanced_view_description;
    public static String navigator_settings_preset_custom_view_name;
    public static String navigator_settings_preset_custom_view_description;
    public static String project_description_comment;

    public static String project_open_cannot_read_credentials_title;
    public static String project_open_cannot_read_credentials_message;
    public static String project_open_cannot_read_credentials_button_text;
    public static String project_open_cannot_read_configuration_title;
    public static String project_open_cannot_read_configuration_message;

    public static String connection_add_shell_cmd_context_project;
    public static String connection_add_shell_cmd_context_data_source;
    public static String connection_add_shell_cmd_context_event_type;

    public static String driver_offline_files_missing;
    public static String driver_offline_download_blocked;
    public static String driver_files_not_downloaded;
    public static String driver_file_missing;
    public static String driver_file_to_add;

    public static String driver_bundle_invalid;
    public static String driver_bundle_invalid_zip;
    public static String driver_bundle_invalid_manifest;
    public static String driver_bundle_invalid_version;
    public static String driver_bundle_invalid_files;
    public static String driver_bundle_unsafe_entry;
    public static String driver_bundle_too_large;
    public static String driver_bundle_checksum_mismatch;
    public static String driver_bundle_target_unsafe;
    public static String driver_bundle_task_create;
    public static String driver_bundle_task_resolve;
    public static String driver_bundle_task_download;
    public static String driver_bundle_task_write;
    public static String driver_bundle_task_verify;
    public static String driver_bundle_task_compare;
    public static String driver_bundle_task_install;
    public static String driver_bundle_resolve_failed;
    public static String driver_bundle_download_failed;
    public static String driver_bundle_skipped_file;
    public static String driver_bundle_outside_folder;
    public static String driver_bundle_write_failed;
    public static String driver_bundle_install_failed;

    public static String task_read_only_refused;

    public static String connection_types_title;
    public static String connection_types_not_saved;
    public static String connection_types_not_saved_unread;
    public static String drivers_title;
    public static String drivers_not_saved_unread;
    public static String network_profiles_title;
    public static String network_profiles_not_saved;
    public static String network_profiles_not_saved_unread;
    public static String connection_network_profile_unread;
    public static String connection_network_profile_missing;
    public static String tasks_title;
    public static String tasks_not_saved;
    public static String tasks_not_saved_unread;
    public static String tasks_changed_outside;
    public static String tasks_damaged;
    public static String settings_unread_schedules;
    public static String connections_title;
    public static String connections_damaged;
    public static String connections_unread;
    public static String connections_not_saved;
    public static String connections_not_saved_unread;
    public static String connections_not_saved_changed;
    public static String connections_changed;
    public static String connections_changed_reload;
    public static String connections_changed_later;
    public static String connections_changed_open;
    public static String connections_changed_unread;
    public static String connections_not_saved_missing;
    public static String connections_missing;
    public static String connections_missing_one;
    public static String connections_missing_profiles;
    public static String connections_missing_keep;
    public static String connections_missing_remove;
    public static String connections_logins_unread;
    public static String connections_import_damaged;
    public static String connect_password_missing;
    public static String connect_tunnel_password_missing;

    static {
        // initialize resource bundle
        NLS.initializeMessages(BUNDLE_NAME, RegistryMessages.class);
    }

    private RegistryMessages() {
        // prevents instantiation
    }
}
