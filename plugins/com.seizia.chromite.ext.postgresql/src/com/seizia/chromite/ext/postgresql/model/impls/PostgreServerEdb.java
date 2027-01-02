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
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.ext.postgresql.model.PostgreDatabase;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;

/**
 * PostgreServerPostgreSQL
 *
 * 변경 이력:
 * - 2027-01-02 Chromite: {@link #supportsUnlimitedNumeric} 켬. PostgreSQL에서 나온 서버다. 서버로는 확인하지 못했다 (작업 1405,
 *   docs/chromite/swing-data-transfer.md "정밀도 없는 수")
 */
public class PostgreServerEdb extends PostgreServerExtensionBase {

    public static final String TYPE_ID = "edb";
    public static final String EDB_OBJECT_CLASS = "com.edb.util.PGobject";

    private Boolean isNspParentColumnExists;

    public PostgreServerEdb(PostgreDataSource dataSource) {
        super(dataSource);
    }

    @Override
    public boolean supportsEntityMetadataInResults() {
        return true;
    }

    @Override
    public boolean supportsCopyFromStdIn() {
        return true;
    }

    @NotNull
    @Override
    public String getServerTypeName() {
        return "EnterpriseDB";
    }

    @Override
    public boolean supportsEventTriggers() {
        return dataSource.isServerVersionAtLeast(9, 3);
    }

    @Override
    public boolean supportsPGConstraintExpressionColumn() {
        return dataSource.isServerVersionAtLeast(8, 0);
    }

    @Override
    public boolean supportsRowLevelSecurity() {
        return dataSource.isServerVersionAtLeast(10, 0);
    }

    @NotNull
    @Override
    public PostgreDatabase.SchemaCache createSchemaCache(@NotNull PostgreDatabase database) {
        return new EDBSchemaCache();
    }

    private class EDBSchemaCache extends PostgreDatabase.SchemaCache {

        @Override
        protected boolean addExtraCondition(@NotNull JDBCSession session, @NotNull StringBuilder query) {
            // First we need to check column existing
            if (isNspParentColumnExists == null) {
                isNspParentColumnExists = PostgreUtils.isMetaObjectExists(session, "pg_namespace", "nspparent");
            }
            if (isNspParentColumnExists) {
                // To avoid packages and other non-schema objects (with parents)
                query.append("WHERE n.nspparent = 0 ");
                return true;
            }
            return false;
        }
    }

    @Override
    public boolean isPGObject(@NotNull Object object) {
        String className = object.getClass().getName();
        return EDB_OBJECT_CLASS.equals(className);
    }

    @Override
    public boolean supportsUnlimitedNumeric() {
        return true;
    }
}

