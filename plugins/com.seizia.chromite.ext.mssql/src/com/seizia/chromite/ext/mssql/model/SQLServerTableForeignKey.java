/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.ext.mssql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCTableForeignKey;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSDescriptionStatement;
import com.seizia.chromite.model.struct.DBSEntityAttributeRef;
import com.seizia.chromite.model.struct.DBSEntityConstraint;
import com.seizia.chromite.model.struct.rdb.DBSForeignKeyModifyRule;
import com.seizia.chromite.model.struct.rdb.DBSTableForeignKeyColumn;

import java.util.ArrayList;
import java.util.List;

/**
 * GenericForeignKey
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 설명(확장 속성 MS_Description)을 외래 키 목록과 함께 읽어 Properties에 보임. 테이블 DDL과 외래 키만 쓰는 DDL이
 *   주석을 쓰라고 하면 그 설명을 쓴다 (결함 580, docs/chromite/mssql-schema-ddl.md "설명")
 * - 2027-01-02 Chromite: 다시 만든 것에 설명을 쓰는 문장을 내놓음({@link #getDescriptionStatement}). 스키마 비교가 씀 (작업 1484,
 *   docs/chromite/schema-compare.md "다시 만드는 개체의 설명")
 */
public class SQLServerTableForeignKey extends JDBCTableForeignKey<SQLServerTableBase, SQLServerTableForeignKeyColumn, DBSEntityConstraint>
    implements DBSDescriptionStatement {
    private List<SQLServerTableForeignKeyColumn> columns;

    public SQLServerTableForeignKey(
        SQLServerTableBase table,
        String name,
        String remarks,
        DBSEntityConstraint referencedKey,
        DBSForeignKeyModifyRule deleteRule,
        DBSForeignKeyModifyRule updateRule,
        boolean persisted
    ) {
        super(table, name, remarks, referencedKey, deleteRule, updateRule, persisted);
    }

    // Copy constructor
    public SQLServerTableForeignKey(DBRProgressMonitor monitor, SQLServerTableBase table, SQLServerTableForeignKey source) throws DBException {
        super(
            monitor,
            table,
            source,
            false);
        List<? extends DBSEntityAttributeRef> columns = source.getAttributeReferences(monitor);
        if (columns != null) {
            this.columns = new ArrayList<>(columns.size());
            for (DBSEntityAttributeRef srcCol : columns) {
                if (srcCol instanceof DBSTableForeignKeyColumn) {
                    DBSTableForeignKeyColumn fkCol = (DBSTableForeignKeyColumn) srcCol;
                    this.columns.add(new SQLServerTableForeignKeyColumn(
                        this,
                        table.getAttribute(monitor, fkCol.getName()),
                        this.columns.size(),
                        table.getAttribute(monitor, fkCol.getReferencedColumn().getName())));
                }
            }
        }
    }

    @Nullable
    @Override
    public List<SQLServerTableForeignKeyColumn> getAttributeReferences(@Nullable DBRProgressMonitor monitor) {
        return columns;
    }

    /**
     * The description (the MS_Description extended property), read with the list of foreign keys.
     */
    @Nullable
    @Override
    @Property(viewable = true, length = PropertyLength.MULTILINE, order = 100)
    public String getDescription() {
        return super.getDescription();
    }

    @NotNull
    @Override
    public String getDescriptionStatement(@NotNull String name, @NotNull String description) {
        SQLServerTableBase table = getParentObject();
        return SQLServerUtils.getLevelCommentStatement(table.getDatabase(), description, false,
            "schema", table.getSchema().getName(), "table", table.getName(), "constraint", name);
    }

    public void addColumn(SQLServerTableForeignKeyColumn column) {
        if (columns == null) {
            columns = new ArrayList<>();
        }
        columns.add(column);
    }

    public void setAttributeReferences(List<SQLServerTableForeignKeyColumn> columns) {
        this.columns = columns;
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        return DBUtils.getFullQualifiedName(getDataSource(),
            getTable().getContainer(),
            getTable(),
            this);
    }

    @NotNull
    @Override
    public SQLServerDataSource getDataSource() {
        return getTable().getDataSource();
    }
}
