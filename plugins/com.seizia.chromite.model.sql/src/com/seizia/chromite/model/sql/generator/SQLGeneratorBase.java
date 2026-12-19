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
package com.seizia.chromite.model.sql.generator;

import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Base of the generators that write a statement from a table's columns or from result rows.
 *
 * 설계: 값이 없는 열의 자리({@link #appendDefaultValue})는 사용자가 바꿀 자리표시자지만 그대로 실행해도 문장이 통해야 한다. 그래서 열의 기본값
 * 식을 쓰고, 없으면 그 종류의 보통 형식을 모든 데이터베이스가 받는 리터럴(논리 {@code false}, 숫자 {@code 0}, 문자 {@code ''})을, 그런
 * 리터럴이 없는 종류(날짜·시간, 이진, LOB, JSON, 객체 등)는 {@code NULL}을 쓴다. {@code ''}는 PostgreSQL·MySQL의 날짜, SQL Server의
 * 이진 값, PostgreSQL json이 거절하고, {@code ?}는 값이 아니라 매개변수 표시라 실행하면 매개변수를 묻는다. 종류의 리터럴이 그 형식의 값이
 * 아닌 형식(PostgreSQL enum의 {@code ''}, bit·varbit의 {@code 0})은 형식이 {@link SQLGeneratorKindLiteral}로 알려 주고 {@code NULL}을 쓴다.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: 날짜·시간, 이진, LOB 등의 자리표시자를 {@code ''}·{@code ?}에서 {@code NULL}로 바꿈
 *   (결함 469, docs/chromite/swing-explorer-object-actions.md "SQL 생성 틀이 실행되도록")
 * - 2026-12-19 Chromite: 종류의 리터럴을 받지 않는 형식({@link SQLGeneratorKindLiteral})은 {@code NULL}을 씀. PostgreSQL enum 열의
 *   {@code ''}와 bit·varbit 열의 {@code 0}으로 INSERT·UPDATE·DELETE 틀이 실행되지 않았다 (결함 475, 같은 문서)
 */
public abstract class SQLGeneratorBase<OBJECT> extends SQLGenerator<OBJECT> {

    protected abstract Collection<? extends DBSAttributeBase> getAllAttributes(DBRProgressMonitor monitor, OBJECT object) throws DBException;

    protected abstract Collection<? extends DBSAttributeBase> getKeyAttributes(DBRProgressMonitor monitor, OBJECT object) throws DBException;

    protected Collection<? extends DBSAttributeBase> getValueAttributes(DBRProgressMonitor monitor, OBJECT object, Collection<? extends DBSAttributeBase> keyAttributes) throws DBException {
        if (CommonUtils.isEmpty(keyAttributes)) {
            return getAllAttributes(monitor, object);
        }
        List<DBSAttributeBase> valueAttributes = new ArrayList<>(getAllAttributes(monitor, object));
        valueAttributes.removeIf(keyAttributes::contains);
        return valueAttributes;
    }

    /**
     * The placeholder value of a column that has no value here: its default expression, or a literal of its kind
     * (NULL where no literal of the kind is taken everywhere, or where the column's type takes no literal of its kind).
     */
    protected void appendDefaultValue(StringBuilder sql, DBSAttributeBase attr) {
        String defValue = null;
        if (attr instanceof DBSEntityAttribute) {
            defValue = ((DBSEntityAttribute) attr).getDefaultValue();
        }
        if (!CommonUtils.isEmpty(defValue)) {
            sql.append(defValue);
        } else if (DBUtils.getDataType(attr) instanceof SQLGeneratorKindLiteral type && !type.takesKindLiteral()) {
            sql.append(SQLConstants.NULL_VALUE);
        } else {
            switch (attr.getDataKind()) {
                case BOOLEAN:
                    sql.append("false");
                    break;
                case NUMERIC:
                    sql.append("0");
                    break;
                case STRING:
                    sql.append("''");
                    break;
                default:
                    sql.append(SQLConstants.NULL_VALUE);
                    break;
            }
        }
    }

}

