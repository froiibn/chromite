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
package com.seizia.chromite.ext.oracle.model;

import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCColumnMetaData;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCResultSetMetaDataImpl;
import com.seizia.chromite.model.meta.Property;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;

/**
 * A column of a query result.
 *
 * 설계: 드라이버는 NUMBER의 자릿수를 모를 때 null이 아니라 수로 말한다. 정밀도 없는 NUMBER 열과 집계는 (0, -127), 식은 (0, 0), FLOAT(p)는
 * (이진 자릿수 p, -127)이다. 새 열이 이것을 자릿수로 여겨 NUMBER(38,0)이 되면서 소수를 말없이 잃었다. 테이블의 열처럼 null로 바꾸면
 * 어느 DB로 옮기든 정밀도 없는 수가 된다. 형식 이름은 드라이버가 말한 대로 둔다(INTERVALDS): 값을 읽고 보이는 방법이 이름으로 정해진다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1150, docs/chromite/swing-data-transfer.md "Oracle 쿼리 결과의 형식")
 * - 2027-01-02 {@link #getMaxLength}: BLOB 같은 큰 값은 길이가 없음. 드라이버가 말하는 4000은 값의 한도가 아닌데 H2의 새 열이
 *   BINARY LARGE OBJECT(4000)이 되어 더 긴 값을 거절했다 (작업 1477, 같은 문서 "Oracle의 큰 값과 길이")
 */
class OracleColumnMetaData extends JDBCColumnMetaData {

    static final String TYPE_INTERVAL_DAY_SECOND = "INTERVALDS"; //$NON-NLS-1$
    static final String TYPE_INTERVAL_YEAR_MONTH = "INTERVALYM"; //$NON-NLS-1$
    // The scale of a number whose decimals are not fixed
    private static final int SCALE_FLOATING = -127;

    OracleColumnMetaData(@NotNull JDBCResultSetMetaDataImpl resultSetMeta, int ordinalPosition) throws SQLException {
        super(resultSetMeta, ordinalPosition);
    }

    @Property(viewable = true, category = PROP_CATEGORY_COLUMN, order = 20)
    @Override
    public long getMaxLength() {
        return getDataKind() == DBPDataKind.CONTENT ? OracleTableColumn.CONTENT_MAX_LENGTH : super.getMaxLength();
    }

    @Nullable
    @Property(viewable = true, category = PROP_CATEGORY_COLUMN, order = 21)
    @Override
    public Integer getPrecision() {
        return isNumberWithoutDigits() ? null : super.getPrecision();
    }

    @Nullable
    @Property(viewable = true, category = PROP_CATEGORY_COLUMN, order = 22)
    @Override
    public Integer getScale() {
        return isNumberWithoutDigits() ? null : super.getScale();
    }

    private boolean isNumberWithoutDigits() {
        int scale = CommonUtils.toInt(super.getScale());
        return OracleConstants.TYPE_NUMBER.equals(getTypeName()) &&
            (scale == SCALE_FLOATING || scale == 0 && CommonUtils.toInt(super.getPrecision()) == 0);
    }

    /**
     * The declaration of a type that has its digits inside the name, null for another type.
     */
    @Nullable
    String getTypeWithDigits() {
        String typeName = switch (getTypeName()) {
            case TYPE_INTERVAL_DAY_SECOND -> OracleConstants.TYPE_INTERVAL_DAY_SECOND;
            case TYPE_INTERVAL_YEAR_MONTH -> OracleConstants.TYPE_INTERVAL_YEAR_MONTH;
            default -> getTypeName();
        };
        return OracleTableColumn.getTypeWithDigits(typeName, getPrecision(), getScale());
    }
}
