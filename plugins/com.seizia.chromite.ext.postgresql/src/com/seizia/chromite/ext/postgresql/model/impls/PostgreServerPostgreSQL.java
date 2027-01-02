/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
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
package com.seizia.chromite.ext.postgresql.model.impls;

import org.jkiss.code.NotNull;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.ext.postgresql.model.PostgreSetting;

/**
 * PostgreServerPostgreSQL
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: {@link #supportsSerialSequenceCatalog} 켬. PostgreSQL 카탈로그에서 확인했다(TimescaleDB, Google Cloud SQL도 이
 *   형식이다)(결함 567, docs/chromite/postgresql-schema-ddl.md)
 * - 2027-01-02 Chromite: {@link #supportsUnlimitedNumeric} 켬 (작업 1405, docs/chromite/swing-data-transfer.md "정밀도 없는 수")
 * - 2027-01-02 Chromite: {@link #supportsBaseColumnsInResults} 켬 (작업 1027, docs/chromite/swing-grid-editing.md "PostgreSQL이 알려 주는 열")
 */
public class PostgreServerPostgreSQL extends PostgreServerExtensionBase {
    public static final String TYPE_ID = "postgresql";

    public PostgreServerPostgreSQL(PostgreDataSource dataSource) {
        super(dataSource);
    }

    @Override
    public boolean supportsEntityMetadataInResults() {
        return true;
    }

    @Override
    public boolean supportsBaseColumnsInResults() {
        return true;
    }

    @Override
    public boolean supportsSerialSequenceCatalog() {
        return true;
    }

    @NotNull
    @Override
    public String getServerTypeName() {
        return "PostgreSQL";
    }

    @Override
    public boolean supportsPGConstraintExpressionColumn() {
        return dataSource.isServerVersionAtLeast(8, 0);
    }

    @Override
    public boolean supportsHasOidsColumn() {
        return !dataSource.isServerVersionAtLeast(12, 0);
    }

    @Override
    public boolean supportsRowLevelSecurity() {
        return dataSource.isServerVersionAtLeast(10, 0);
    }

    @Override
    public boolean supportsDatabaseSize() {
        return true;
    }

    @Override
    public boolean supportsBackslashStringEscape() {
        final PostgreSetting setting = dataSource.getSetting(PostgreConstants.OPTION_STANDARD_CONFORMING_STRINGS);
        return setting != null && "off".equals(setting.getValue());
    }

    @Override
    public boolean supportsDisablingAllTriggers() {
        return true;
    }

    @Override
    public boolean supportsGeneratedColumns() {
        return dataSource.isServerVersionAtLeast(12, 0);
    }

    @Override
    public boolean supportsKeyAndIndexRename() {
        return dataSource.isServerVersionAtLeast(9, 2);
    }

    @Override
    public boolean supportsAlterUserChangePassword() {
        return true;
    }

    @Override
    public boolean supportsCopyFromStdIn() {
        return true;
    }

    @Override
    public boolean supportsJobs() {
        return true;
    }

    @Override
    public boolean supportsEventTriggers() {
        return dataSource.isServerVersionAtLeast(9, 3);
    }

    @Override
    public boolean supportsAlterStorageStrategy() {
        return true;
    }

    @Override
    public boolean supportsStorageModifier() {
        return dataSource.isServerVersionAtLeast(16, 0);
    }

    @Override
    public boolean supportsUnlimitedNumeric() {
        return true;
    }
}
