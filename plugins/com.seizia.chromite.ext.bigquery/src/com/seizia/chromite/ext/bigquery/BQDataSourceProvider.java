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
package com.seizia.chromite.ext.bigquery;

import org.jkiss.code.DynamicCall;
import org.jkiss.code.NotNull;
import com.seizia.chromite.ext.bigquery.model.BQDataSource;
import com.seizia.chromite.ext.generic.GenericDataSourceProvider;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPDriver;
import org.jkiss.utils.CommonUtils;

/**
 * BigQuery data source provider: builds the JDBC URL of the host fields (endpoint and port only; the project and the
 * credentials go as driver properties, {@code BQDataSource.getInternalConnectionProperties}).
 *
 * 설계: URL에 Google Partner Network 귀속 값({@code PartnerToken})을 넣지 않는다. upstream 값은 DBeaver Corp의 파트너 계정을
 * 가리키고 Chromite에는 자기 파트너 계정이 없기 때문이다(다른 파트너 값으로 바꾸지도 않는다).
 *
 * 변경 이력:
 * - 2026-12-19 {@code ;PartnerToken="<제품>/v<버전>(GPN:DBeaver;Environment)"} 접미사와 드라이버 매개변수
 *   {@code supports-partner-attribution}을 지움(사용자 결정, 작업 497). 칸 방식으로 저장된 연결은 연결할 때
 *   {@code GenericDataSource.getConnectionURL}이 URL을 다시 만들므로 새 URL을 쓴다.
 */
public class BQDataSourceProvider extends GenericDataSourceProvider<BQDataSource> {

    @DynamicCall
    public BQDataSourceProvider() {
        super(BQDataSource.class);
    }

    protected BQDataSourceProvider(@NotNull Class<? extends BQDataSource> dsClass) {
        super(dsClass);
    }

    @NotNull
    @Override
    public String getConnectionURL(@NotNull DBPDriver driver, @NotNull DBPConnectionConfiguration connectionInfo) {
        //jdbc:bigquery://https://www.googleapis.com/bigquery/v2:443;ProjectId={server};OAuthType=0;OAuthServiceAcctEmail={user};OAuthPvtKeyPath={host};
        StringBuilder url = new StringBuilder();
        url.append("jdbc:bigquery://").append(connectionInfo.getHostName());
        if (!CommonUtils.isEmpty(connectionInfo.getHostPort())) {
            url.append(":").append(connectionInfo.getHostPort());
        }
        return url.toString();
    }
}
