/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.ext.postgresql.internal;

import org.eclipse.osgi.util.NLS;

/**
 * Texts of the PostgreSQL driver.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: {@link #error_definition_not_found}, the error of a definition that is no longer on the server (defect 503,
 *   docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-20 Chromite: {@link #schema_ddl_object_triggers}, the heading of a table's triggers in the schema DDL (defect 521,
 *   docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-20 Chromite: {@link #schema_ddl_object_rules}, the heading of a table's or view's rules in the schema DDL (defect 525,
 *   docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-20 Chromite: {@link #schema_ddl_object_policies}, the heading of a table's policies in the schema DDL (defect 526,
 *   docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-29 Chromite: {@link #restore_errors_reported}, {@link #restore_errors_clean}, the error of a restore that ended with exit
 *   code 1 (task 1297, docs/chromite/swing-backup-restore.md).
 */
public class PostgreSQLMessages extends NLS {
    static final String BUNDLE_NAME = "com.seizia.chromite.ext.postgresql.internal.PostgreSQLMessages"; //$NON-NLS-1$

    public static String pseudo_column_oid_description;
    public static String global_variable_current_date_description;
    public static String global_variable_current_time_description;
    public static String global_variable_current_timestamp_description;
    public static String global_variable_localtime_description;
    public static String global_variable_localtimestamp_description;
    public static String global_variable_current_catalog_description;
    public static String global_variable_current_schema_description;
    public static String global_variable_session_user_description;
    public static String global_variable_system_user_description;
    public static String global_variable_user_description;
    public static String error_multi_database_mode_disabled_description;
    public static String error_definition_not_found;
    public static String schema_ddl_object_triggers;
    public static String schema_ddl_object_rules;
    public static String schema_ddl_object_policies;
    public static String restore_errors_reported;
    public static String restore_errors_clean;

    static {
        // initialize resource bundle
        NLS.initializeMessages(BUNDLE_NAME, PostgreSQLMessages.class);
    }

    private PostgreSQLMessages() {
    }

}
