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
package com.seizia.chromite.ext.oracle.internal;

import org.eclipse.core.runtime.preferences.AbstractPreferenceInitializer;
import com.seizia.chromite.ext.oracle.model.OracleConstants;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.PrefUtils;

/**
 * Oracle 설정의 기본값.
 *
 * 변경 이력:
 * - 2026-12-20 설정 {@code oracle.read.all.synonyms}(동의어 대상에 Java 클래스 표시)의 기본값을 지움. 설정을 없앴다. 이미 저장된 값은
 *   읽지 않고 남는다 (task 594, docs/chromite/oracle-schema-ddl.md "동의어 목록 질의")
 */
public class OraclePreferencesInitializer extends AbstractPreferenceInitializer {

    public OraclePreferencesInitializer()
    {
    }

    @Override
    public void initializeDefaultPreferences()
    {
        // Init default preferences
        DBPPreferenceStore store = DBWorkbench.getPlatform().getPreferenceStore();

        // Common
        PrefUtils.setDefaultPreferenceValue(store, OracleConstants.PREF_SUPPORT_ROWID, true);
        PrefUtils.setDefaultPreferenceValue(store, OracleConstants.PREF_DBMS_OUTPUT, true);
        PrefUtils.setDefaultPreferenceValue(store, OracleConstants.PREF_DISABLE_SCRIPT_ESCAPE_PROCESSING, true);

        // Metadata optimization
        PrefUtils.setDefaultPreferenceValue(store, OracleConstants.PROP_USE_META_OPTIMIZER, true);
        PrefUtils.setDefaultPreferenceValue(store, OracleConstants.PROP_METADATA_USE_ALTERNATIVE_TABLE_QUERY, true);
        PrefUtils.setDefaultPreferenceValue(store, OracleConstants.PROP_METADATA_READ_COLUMN_COMMENTS, false);
    }

} 