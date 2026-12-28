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
package com.seizia.chromite.ext.denodo;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.denodo.model.DenodoDataSource;
import com.seizia.chromite.ext.denodo.model.DenodoMetaModel;
import com.seizia.chromite.ext.generic.GenericDataSourceProvider;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.utils.CommonUtils;

/**
 * 변경 이력:
 * - 2026-12-29 Chromite: 만든 URL을 디버그 로그에 적던 줄을 지움 (작업 1200, docs/chromite/connection-lifecycle.md "URL의 비밀번호 가리기")
 */
public class DenodoDataSourceProvider extends GenericDataSourceProvider<DenodoDataSource> {

    public DenodoDataSourceProvider() {
        super(DenodoDataSource.class);
    }

    @Override
    public long getFeatures()
    {
        return FEATURE_SCHEMAS;
    }

    @NotNull
    @Override
    public String getConnectionURL(@NotNull DBPDriver driver, @NotNull DBPConnectionConfiguration connectionInfo) {
        StringBuilder url = new StringBuilder();

        url.append("jdbc:denodo://");

        url.append(connectionInfo.getHostName());
        if (!CommonUtils.isEmpty(connectionInfo.getHostPort())) {
            url.append(":").append(connectionInfo.getHostPort());
        }

        url.append("/");

        url.append(connectionInfo.getDatabaseName());

        return url.toString();
    }

    @NotNull
    @Override
    public DenodoDataSource openDataSource(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container)
        throws DBException
    {
        return new DenodoDataSource(monitor, container, new DenodoMetaModel());
    }

}
