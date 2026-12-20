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
package com.seizia.chromite.ext.mssql.model.generic;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.generic.model.GenericDataType;
import com.seizia.chromite.ext.generic.model.GenericStructContainer;
import com.seizia.chromite.model.DBPDataKind;

import java.sql.Types;

/**
 * A data type of the driver's type list (JDBC getTypeInfo) in the generic SQL Server model.
 *
 * 설계: JDBC 형식 번호의 데이터 종류(model.jdbc {@code JDBCUtils.getDataKindByTypeID})에 NCHAR(-15)가 없어 {@code nchar}가 알 수 없음(UNKNOWN)이
 * 된다. 열 DDL의 길이({@code SQLServerDialectBase.getColumnTypeModifiers})는 형식 목록의 이 형식이 가진 데이터 종류로 정해지므로, 이 모델의
 * 형식과 데이터 소스({@link SQLServerGenericDataSource#resolveDataKind}, 열·매개변수·결과 열)가 같은 규칙({@link #getDataKind(DBPDataKind, int)})으로
 * NCHAR를 문자열로 본다. 전용 드라이버의 {@code nchar}도 문자열이다. model.jdbc는 모든 드라이버가 쓰므로 고치지 않았다.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 새로 만듦. 일반 모델의 테이블 DDL이 {@code nchar(n)}을 {@code nchar}(한 글자)로 썼다(결함 556,
 *   docs/chromite/model-fixes.md "일반 SQL Server 모델의 nchar 길이")
 */
public class SQLServerGenericDataType extends GenericDataType {

    public SQLServerGenericDataType(
        GenericStructContainer owner,
        int valueType,
        String name,
        @Nullable String remarks,
        boolean unsigned,
        boolean searchable,
        int precision,
        int minScale,
        int maxScale
    ) {
        super(owner, valueType, name, remarks, unsigned, searchable, precision, minScale, maxScale);
    }

    @NotNull
    @Override
    public DBPDataKind getDataKind() {
        return getDataKind(super.getDataKind(), getTypeID());
    }

    /**
     * The data kind of a SQL Server type: the JDBC kind, except NCHAR, which is a string of n characters (nchar(n), an alias
     * type on it).
     */
    @NotNull
    static DBPDataKind getDataKind(@NotNull DBPDataKind jdbcKind, int typeID) {
        return jdbcKind == DBPDataKind.UNKNOWN && typeID == Types.NCHAR ? DBPDataKind.STRING : jdbcKind;
    }
}
