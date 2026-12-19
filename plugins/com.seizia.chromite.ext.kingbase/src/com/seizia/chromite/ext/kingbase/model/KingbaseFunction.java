/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.postgresql.model.PostgreSchema;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;

import java.sql.ResultSet;

/**
 * KingbaseES function.
 *
 * 설계: functions are listed from the schema's KingbaseES function cache, so they are refreshed through it
 * ({@link #refreshObject}); see {@link KingbaseProcedure}.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: refreshed through the schema's KingbaseES function cache (defect 518,
 *   docs/chromite/navigator-refresh-dropped-object.md).
 */
public class KingbaseFunction extends KingbaseProcedure {

    public KingbaseFunction(DBRProgressMonitor monitor, PostgreSchema schema, ResultSet dbResult) {
        super(monitor, schema, dbResult);
    }

    public KingbaseFunction(PostgreSchema schema) {
        super(schema);
    }

    @Nullable
    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (getContainer() instanceof KingbaseSchema schema) {
            return schema.getKingbaseFunctionsCache().refreshObject(monitor, schema, this);
        }
        return super.refreshObject(monitor);
    }
}
