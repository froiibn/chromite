/*
 * Chromite - Database Workbench
 * Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.ext.generic.model.meta.db2;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.model.GenericProcedure;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaModel;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;

/**
 * Meta model of the generic "Db2 for LUW (Old 8.x)" driver entry.
 *
 * 설계: Db2 LUW는 한 스키마에 같은 이름의 함수(인수 형식이 다른)와 프로시저(인수 수가 다른)를 둘 수 있고, 루틴마다 특정 이름이 있다(주지
 * 않으면 서버가 정한다). 그래서 겹쳐 쓴 이름을 알리고({@link #supportsOverloadedProcedureNames}) DROP은 특정 이름으로 루틴 하나를
 * 가리킨다({@code DROP SPECIFIC FUNCTION s.specific}, {@link #getProcedureDropTarget}). 그 밖의 읽기는 기본 메타 모델과 같다. Db2 LUW
 * 전용 번들(ext.db2)은 일반 모델을 쓰지 않아(ext.generic에 기대지 않음) 이 항목과 같은 ext.generic에 둔다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 새로 만듦. 이 항목이 기본 메타 모델을 써서 겹쳐 쓴 함수 하나를 지우는 글이 이름뿐이었다 (결함 661,
 *   docs/chromite/model-fixes.md "다른 서버의 일반 모델 루틴 읽기")
 */
public class Db2LuwLegacyMetaModel extends GenericMetaModel {

    /**
     * Functions of one name differ by their argument types and procedures by their number of arguments: a bare name is
     * refused while the name is overloaded.
     */
    @Override
    public boolean supportsOverloadedProcedureNames() {
        return true;
    }

    /**
     * Functions and procedures by their specific names ({@code DROP SPECIFIC PROCEDURE}): every routine has one.
     */
    @NotNull
    @Override
    public String getProcedureDropTarget(@NotNull DBRProgressMonitor monitor, @NotNull GenericProcedure procedure) throws DBException {
        return getSpecificProcedureDropTarget(monitor, procedure);
    }
}
