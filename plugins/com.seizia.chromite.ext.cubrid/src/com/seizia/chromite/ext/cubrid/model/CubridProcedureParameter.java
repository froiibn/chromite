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
package com.seizia.chromite.ext.cubrid.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.generic.model.GenericProcedureParameter;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.model.struct.rdb.DBSProcedureParameter;
import com.seizia.chromite.model.struct.rdb.DBSProcedureParameterKind;

/**
 * A parameter of a CUBRID routine as the navigator tree shows it (a row of {@code db_stored_procedure_args}).
 *
 * 설계: 트리의 행은 같은 매개변수를 루틴 공통 목록의 형식({@link GenericProcedureParameter})으로도 만들어 든다. 루틴은 그 객체를 공통 목록
 * ({@link CubridProcedure#getParameters})에 넣어 한 번의 읽기가 두 목록을 채우고, 이 행의 형식({@link #getParameterType})도 그 객체다.
 * 이 클래스는 {@link DBSTypedObject}가 아니어서 자기를 형식으로 돌려줄 수 없다. 트리의 속성은 이 클래스의 것(이름, 형식, 종류, 설명) 그대로다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 루틴 공통 목록의 매개변수를 함께 만들고 그것을 형식으로 돌려줌. 형식을 물으면 {@code ClassCastException}이 났다
 *   (탐색기 트리가 매개변수 행 옆에 형식을 쓸 때) (결함 627, docs/chromite/model-fixes.md "CUBRID 루틴의 공통 매개변수 목록")
 */
public class CubridProcedureParameter implements DBSProcedureParameter {
    private String argName;
    private String dataType;
    private String mode;
    private String comment;
    private CubridProcedure procedure;
    private final GenericProcedureParameter routineParameter;

    /**
     * @param ordinalPosition the row's position in the read, from 1
     * @param valueType       the JDBC type of the data type ({@link java.sql.Types#OTHER} when the driver does not know it)
     */
    public CubridProcedureParameter(
            @NotNull CubridProcedure procedure,
            @NotNull String argName,
            @NotNull String dataType,
            @NotNull String mode,
            @Nullable String comment,
            int ordinalPosition,
            int valueType) {
        this.procedure = procedure;
        this.argName = argName;
        this.dataType = dataType;
        this.mode = mode;
        this.comment = comment;
        this.routineParameter = new GenericProcedureParameter(
            procedure, argName, dataType, valueType, ordinalPosition, 0, null, null, false, comment, getParameterKind());
    }

    /**
     * The same parameter in the routine's list ({@link CubridProcedure#getParameters}).
     */
    @NotNull
    GenericProcedureParameter getRoutineParameter() {
        return routineParameter;
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 1)
    public String getName() {
        return argName;
    }

    @NotNull
    @Property(viewable = true, order = 3)
    public String getDataType() {
        return dataType;
    }

    @Nullable
    @Override
    @Property(viewable = true, order = 5)
    public String getDescription() {
        return comment;
    }

    @NotNull
    @Override
    public DBSTypedObject getParameterType() {
        return routineParameter;
    }

    @NotNull
    @Override
    public CubridProcedure getParentObject() {
        return procedure;
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 4)
    public DBSProcedureParameterKind getParameterKind() {
        switch (mode) {
            case "IN":
                return DBSProcedureParameterKind.IN;
            case "INOUT":
                return DBSProcedureParameterKind.INOUT;
            case "OUT":
                return DBSProcedureParameterKind.OUT;
            default:
                return DBSProcedureParameterKind.UNKNOWN;
        }
    }

    @Nullable
    @Override
    public DBPDataSource getDataSource() {
        return procedure.getDataSource();
    }

    @NotNull
    @Override
    public boolean isPersisted() {
        return true;
    }
}
