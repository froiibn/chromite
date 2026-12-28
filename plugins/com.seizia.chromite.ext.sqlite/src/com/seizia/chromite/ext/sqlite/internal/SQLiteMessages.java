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
package com.seizia.chromite.ext.sqlite.internal;

import org.eclipse.osgi.util.NLS;

public class SQLiteMessages {
    static final String BUNDLE_NAME = "com.seizia.chromite.ext.sqlite.internal.SQLiteMessages"; //$NON-NLS-1$

    public static String pseudo_column_rowid_description;
    public static String column_drop_needs_version;
    public static String table_rebuild_referenced;
    public static String table_rebuild_key_not_found;
    public static String table_rebuild_unsupported;
    public static String table_definition_not_copied;
    public static String table_virtual_not_created;
    public static String table_shadow_not_created;
    public static String column_stored_not_added;

    static {
        // initialize resource bundle
        NLS.initializeMessages(BUNDLE_NAME, SQLiteMessages.class);
    }

    private SQLiteMessages() {
    }

}
