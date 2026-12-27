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
package com.seizia.chromite.model.struct;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.connection.DBPDriverConstants;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.utils.CommonUtils;

/**
 * Entity constraint
 *
 * 설계: 키가 정말 한 행을 가리키는지는 DB마다 다른 것(꺼진 제약, 유효하지 않은 인덱스, 콜레이션)이 정하므로 키가 스스로 답한다
 * ({@link #canMatchSeveralRows}). 저장 엔진은 드라이버를 모른 채 그런 키만 행 수를 센다. 키를 선언만 받고 지키지 않는 DB는 모든 키가 같은
 * 답이므로 번들마다 클래스를 두지 않고 드라이버의 매개변수({@link DBPDriverConstants#PARAM_PRIMARY_KEYS_ENFORCED})로 알린다.
 *
 * 변경 이력:
 * - 2026-12-27 Chromite: {@link #canMatchSeveralRows} (작업 828, docs/chromite/swing-grid-editing.md "키가 한 행을 가리키지 않을 때")
 * - 2026-12-28 Chromite: 기본 답을 드라이버의 매개변수에서 읽음 (작업 849, 같은 문서)
 */
public interface DBSEntityConstraint extends DBSEntityElement {

    @NotNull
    @Override
    DBSEntity getParentObject();

    @NotNull
    DBSEntityConstraintType getConstraintType();

    /**
     * Whether a condition on all columns of this primary key can match several rows: the database does not hold the key
     * (disabled, not validated, checked only at the commit). It is answered from the metadata read with the table, as old
     * as that is. By default the driver says it for all its keys.
     */
    default boolean canMatchSeveralRows(@NotNull DBRProgressMonitor monitor) throws DBException {
        DBPDataSource dataSource = getDataSource();
        return dataSource != null && !CommonUtils.getBoolean(
            dataSource.getContainer().getDriver().getDriverParameter(DBPDriverConstants.PARAM_PRIMARY_KEYS_ENFORCED), true);
    }

}