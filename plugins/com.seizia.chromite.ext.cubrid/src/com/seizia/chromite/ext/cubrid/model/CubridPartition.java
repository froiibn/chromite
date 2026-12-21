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
package com.seizia.chromite.ext.cubrid.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.model.GenericSchema;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSTablePartition;

import java.util.Map;

/**
 * CUBRID table partition.
 *
 * 설계: 파티션은 테이블 클래스를 물려받지만 스키마의 테이블 캐시에는 없다(파티션 클래스를 빼고 읽음). 새로 고침은 테이블의 파티션 목록을
 * 다시 읽는다({@link CubridTable#refreshPartition}). 서버에 없는 파티션은 null이 되어 노드가 빠진다.
 * 분할 값은 분할 열이 숫자면 그대로, 아니면 따옴표를 붙여 쓴다(테이블 DDL의 {@code VALUES}). 그래서 열을 읽지 못하면 파티션을 만들지 않고
 * 오류로 멈춘다. 숫자가 아닌 열로 보면 숫자 값을 글로 쓴 틀린 DDL이 나온다. 분할 식이 열 이름이 아니면(함수 식 등) 숫자 열이 아닌 것으로 본다.
 *
 * 변경 이력:
 * - 2026-12-20 {@link #refreshObject}: 테이블 캐시 대신 테이블의 파티션 목록으로 새로 고침(있는 파티션의 노드도 빠지던 것, 결함 518,
 *   docs/chromite/navigator-refresh-dropped-object.md)
 * - 2026-12-22 분할 열을 읽지 못하면 숫자가 아닌 열로 보던 것을 오류로 올림. 생성자가 {@link DBException}을 던져 파티션 목록 읽기가
 *   멈춘다 (결함 689, docs/chromite/model-fixes.md "CUBRID 읽기 실패의 나머지 넷")
 */
public class CubridPartition extends CubridTable implements DBSTablePartition {

    private CubridTable parentTable;
    private String partitionName;
    private String expression;
    private Object[] expressionValues;
    private String comment;
    private boolean isNumeric;

    public CubridPartition(
            @NotNull DBRProgressMonitor monitor,
            @NotNull CubridTable table,
            @NotNull String className,
            @NotNull String type,
            @NotNull JDBCResultSet dbResult) throws DBException {
        super(table.getContainer(), className, type, dbResult);
        this.parentTable = table;
        this.partitionName = JDBCUtils.safeGetString(dbResult, "partition_name");
        this.expression = JDBCUtils.safeGetString(dbResult, "partition_expr").replace("[", "").replace("]", "");
        this.comment = JDBCUtils.safeGetString(dbResult, "comment");
        this.expressionValues = getExpressionValues(dbResult, type);
        this.isNumeric = isNumericColumn(monitor);
    }

    public String getPartitionName() {
        return partitionName;
    }

    @Override 
    public CubridTable getParentTable() {
        return parentTable;
    }

    @Nullable
    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        return parentTable.refreshPartition(monitor, this);
    }

    @Override 
    public boolean isSubPartition(){
        return false;
    }

    @Override 
    public DBSTablePartition getPartitionParent(){
        return null;
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 1)
    public String getName() {
        return super.getName();
    }

    @Override
    @Property(viewable = true, order = 2)
    public GenericSchema getSchema() {
        return super.getSchema();
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 3)
    public String getTableType() {
        return super.getTableType();
    }

    @NotNull
    @Property(viewable = true, order = 5)
    public String getExpression() {
        return expression;
    }

    @NotNull
    @Property(viewable = true, order = 6)
    public String getExpressionValues() {
        StringBuilder valueBuilder = new StringBuilder();
        if (expressionValues != null) {
            for (int i = 0; i < expressionValues.length; i++) {
                if (i > 0) {
                    valueBuilder.append(", ");
                }
                Object v = expressionValues[i];
                if (isNumeric) {
                    valueBuilder.append(v);
                } else if (v != null) {
                    String strVal = String.valueOf(v);
                    if ("MAXVALUE".equalsIgnoreCase(strVal)) {
                        valueBuilder.append(strVal);
                    } else {
                        valueBuilder.append(SQLUtils.quoteString(getDataSource(), strVal));
                    }
                }
            }
        }
        return valueBuilder.toString();
    }

    @Nullable
    @Override
    @Property(viewable = true, length = PropertyLength.MULTILINE, order = 100)
    public String getDescription() {
        return comment;
    }

    //Hidden Properties
    @Override
    @Property(hidden = true)
    public boolean isPartitioned() {
        return super.isPartitioned();
    }

    @Override
    @Property(hidden = true)
    public CubridCollation getCollation() {
        return super.getCollation();
    }

    @Override
    @Property(hidden = true)
    public boolean isReuseOID() {
        return super.isReuseOID();
    }

    @Override
    @Property(hidden = true)
    public Integer getAutoIncrement() {
        return super.getAutoIncrement();
    }

    @Override
    @Property(hidden = true) 
    public CubridCharset getCharset() {
        return super.getCharset();
    }

    @NotNull
    @Override
    @Property(hidden = true, editable = true, updatable = true, order = -1)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        return getDataSource().getMetaModel().getTableDDL(monitor, getParentTable(), options);
    }

    private boolean isNumericColumn(@NotNull DBRProgressMonitor monitor) throws DBException {
        CubridTableColumn column = (CubridTableColumn) getParentTable().getAttribute(monitor, getExpression());
        return column != null && column.getDataKind() == DBPDataKind.NUMERIC;
    }

    private Object[] getExpressionValues(JDBCResultSet dbResult, String type) {
        Object valuesObj = JDBCUtils.safeGetObject(dbResult, "partition_values");
        if (valuesObj instanceof Object[]) {
            Object[] valuesArray = (Object[]) valuesObj;
            if ("RANGE".equals(type) && valuesArray.length > 1) {
                return new Object[] { valuesArray[1] == null ? "MAXVALUE" : valuesArray[1] };
            } else {
                return valuesArray;
            }
        }
        return null;
    }
}
