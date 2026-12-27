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
package com.seizia.chromite.model.connection;

/**
 * DBPDriverConstants
 */
public class DBPDriverConstants {
    public static final String PARAM_SUPPORTS_TRANSACTIONS = "supports-transactions";
    public static final String PARAM_SUPPORTS_READ_ONLY_MODE = "supports-read-only-mode";
    public static final String PARAM_SUPPORTS_CATALOG_SELECTION = "supports-catalog-selection";
    public static final String PARAM_SUPPORTS_SCHEMA_SELECTION = "supports-schema-selection";
    /** False when the database accepts a primary key without keeping its values unique: a key can match several rows. */
    public static final String PARAM_PRIMARY_KEYS_ENFORCED = "primary-keys-enforced";
}
