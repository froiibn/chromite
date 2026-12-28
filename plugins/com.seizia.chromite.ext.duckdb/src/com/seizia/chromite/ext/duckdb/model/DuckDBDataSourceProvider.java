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
package com.seizia.chromite.ext.duckdb.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.GenericDataSourceProvider;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.preferences.DBPPropertyDescriptor;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;

/**
 * 설계: MotherDuck은 DuckDB의 드라이버를 쓰고 드라이버의 ID로만 구별된다.
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 복사한 MotherDuck 드라이버의 설정 목록도 서버에 연결하지 않고 읽음
 *   (작업 954, docs/chromite/driver-copies.md)
 */
public class DuckDBDataSourceProvider extends GenericDataSourceProvider<DuckDBDataSource> {
    public DuckDBDataSourceProvider() {
        super(DuckDBDataSource.class);
    }

    @NotNull
    @Override
    public DBPPropertyDescriptor[] getConnectionProperties(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDriver driver,
        @Nullable DBPDataSourceContainer dataSourceContainer,
        @NotNull DBPConnectionConfiguration connectionInfo
    ) throws DBException {
        if (driver.matchesId(DuckDBConstants.DRIVER_MOTHER_DUCK_ID)) {
            // The driver lists its settings by opening a real connection, which for MotherDuck means logging in
            // without the token. Read the same DuckDB settings from an in-memory database instead.
            DBPConnectionConfiguration localInfo = new DBPConnectionConfiguration();
            localInfo.setUrl(DuckDBConstants.IN_MEMORY_URL);
            return super.getConnectionProperties(monitor, driver, null, localInfo);
        }
        return super.getConnectionProperties(monitor, driver, dataSourceContainer, connectionInfo);
    }
}
