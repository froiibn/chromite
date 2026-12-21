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

package com.seizia.chromite.ext.gbase8s.model;

import com.seizia.chromite.ext.generic.model.*;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;

/**
 * @author Chao Tian
 *
 * 설계: 루틴 목록이 읽은 {@code sysprocedures.procid}를 둔다. 같은 이름의 루틴은 특정 이름이 없으면 이름으로 가를 수 없어, 원본과
 * DROP이 그 루틴의 행을 procid로 읽는다({@code GBase8sMetaModel}). 목록에서 읽지 않은 루틴(새로 만든 것)은 0이다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: procid를 둠. 같은 이름의 루틴이 목록에서 하나로 합쳐지고 원본이 이름으로 읽혔다 (결함 661,
 *   docs/chromite/model-fixes.md "다른 서버의 일반 모델 루틴 읽기")
 */
public class GBase8sProcedure extends GenericProcedure {

    private final long procId;

    public GBase8sProcedure(GenericStructContainer container, String procedureName, String specificName,
            String description, DBSProcedureType procedureType, GenericFunctionResultType functionResultType) {
        this(container, procedureName, specificName, description, procedureType, functionResultType, 0);
    }

    public GBase8sProcedure(GenericStructContainer container, String procedureName, String specificName,
            String description, DBSProcedureType procedureType, GenericFunctionResultType functionResultType,
            long procId) {
        super(container, procedureName, specificName, description, procedureType, functionResultType);
        this.procId = procId;
    }

    /**
     * The routine's {@code sysprocedures.procid}, 0 where the routine was not read from the catalog.
     */
    public long getProcId() {
        return procId;
    }

    @Property(hidden = true, order = 3, labelProvider = GenericCatalog.CatalogNameTermProvider.class)
    @Override
    public GenericCatalog getCatalog() {
        return getContainer().getCatalog();
    }

    @Property(hidden = true, order = 5)
    @Override
    public GenericPackage getPackage() {
        return getContainer() instanceof GenericPackage ? (GenericPackage) getContainer() : null;
    }
}
