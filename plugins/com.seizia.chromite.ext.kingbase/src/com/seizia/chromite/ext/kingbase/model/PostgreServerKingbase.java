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

package com.seizia.chromite.ext.kingbase.model;

import org.jkiss.code.NotNull;
import com.seizia.chromite.ext.kingbase.KingbaseConstants;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.ext.postgresql.model.PostgreDatabase;
import com.seizia.chromite.ext.postgresql.model.impls.PostgreServerExtensionBase;

/**
 * Kingbase server type.
 *
 * 변경 이력:
 * - 2026-12-26 Chromite: {@link #supportsMaterializedViewDataChanges} 켬: 구체화된 뷰의 답을 전과 같이 둔다
 *   (작업 761, docs/chromite/materialized-view-data-changes.md)
 */
public class PostgreServerKingbase extends PostgreServerExtensionBase {

    private boolean supportJobs;

    protected PostgreServerKingbase(PostgreDataSource dataSource) {
        super(dataSource);
        this.supportJobs = false;
    }

    @NotNull
    @Override
    public String getServerTypeName() {
        return "Kingbase";
    }

    @Override
    public boolean supportsNativeClient() {
        return false;
    }

    public boolean isSupportJobs() {
        return supportJobs;
    }

    public void setSupportJobs(boolean supportJobs) {
        this.supportJobs = supportJobs;
    }

    @Override
    public boolean supportsExtensions() {
        return false;
    }

    /**
     * Kingbase documents DML on a materialized view made with NEVER REFRESH. The model does not read that option.
     */
    @Override
    public boolean supportsMaterializedViewDataChanges() {
        return true;
    }

    @Override
    public boolean supportsStoredProcedures() {
        return true;
    }

    @NotNull
    @Override
    public PostgreDatabase.SchemaCache createSchemaCache(@NotNull PostgreDatabase database) {
        return new KingbaseSchemaCache();
    }

    @Override
    public boolean isPGObject(@NotNull Object object) {
        String className = object.getClass().getName();
        return className.equals(KingbaseConstants.KB_OBJECT_CLASS)
            || className.equals(KingbaseConstants.KB_INTERVAL_CLASS);
    }
}
