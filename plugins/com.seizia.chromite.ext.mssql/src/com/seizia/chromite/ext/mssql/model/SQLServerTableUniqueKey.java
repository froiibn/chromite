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
import com.seizia.chromite.model.impl.jdbc.struct.JDBCTableConstraint;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSDescriptionStatement;
import com.seizia.chromite.model.struct.DBSEntityAttributeRef;
import com.seizia.chromite.model.struct.DBSEntityConstraint;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;
import com.seizia.chromite.model.struct.rdb.DBSTableColumn;
import com.seizia.chromite.model.struct.rdb.DBSTableConstraintColumn;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * SQLServerTableUniqueKey
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 설명(확장 속성 MS_Description)을 키 목록과 함께 읽어 Properties에 보임. 테이블 DDL이 주석을 쓰라고 하면
 *   {@code SQLServerBaseTableManager}가 그 설명을 쓴다 (결함 580, docs/chromite/mssql-schema-ddl.md "설명")
 * - 2026-12-20 Chromite: 키의 인덱스가 클러스터형인지 Properties에 보임({@link #isClustered}). DDL은 기본과 다른 키에 그것을 쓴다
 *   (결함 600, docs/chromite/mssql-schema-ddl.md "키의 클러스터형")
 * - 2026-12-20 Chromite: 저장된 키를 바꾸는 새 키(그 키의 인덱스를 듦)에 더한 열이 인덱스에서의 방향을 가짐({@link #addAttributeReference}).
 *   테이블 디자이너가 열을 바꾸며 다시 만든 키의 내림차순 열이 오름차순으로 만들어졌다 (결함 609, docs/chromite/mssql-schema-ddl.md "키의 클러스터형")
 * - 2026-12-20 Chromite: 키의 인덱스를 모델 훅 {@link #getKeyIndex}로도 알림. 스키마 비교가 키의 클러스터형을 비교하고 키를 이 드라이버의 선언으로
 *   쓴다 (결함 613, docs/chromite/schema-compare.md "키의 클러스터형")
 * - 2026-12-27 Chromite: 여러 행에 맞을 수 있는지는 키의 인덱스가 답함({@link #canMatchSeveralRows}). 인덱스를 꺼도 키의 카탈로그
 *   ({@code sys.key_constraints.is_enforced})는 켜진 채다 (작업 828, docs/chromite/swing-grid-editing.md "키가 한 행을 가리키지 않을 때")
 * - 2026-12-28 Chromite: {@code NOT ENFORCED} 키(Fabric, Synapse)도 그렇다고 답함. 그 값은 인덱스가 아니라 키의 카탈로그에 있다
 *   (작업 849, 같은 문서)
 * - 2027-01-02 Chromite: 다시 만든 것에 설명을 쓰는 문장을 내놓음({@link #getDescriptionStatement}). 스키마 비교가 씀 (작업 1484,
 *   docs/chromite/schema-compare.md "다시 만드는 개체의 설명")
 */
public class SQLServerTableUniqueKey extends JDBCTableConstraint<SQLServerTableBase, DBSTableConstraintColumn>
    implements DBSDescriptionStatement {
    private final SQLServerTableIndex index;
    private final boolean enforced;
    private final List<SQLServerTableUniqueKeyColumn> columns = new ArrayList<>();

    public SQLServerTableUniqueKey(SQLServerTableBase table, String name, String remarks, DBSEntityConstraintType constraintType, SQLServerTableIndex index, boolean enforced, boolean persisted) {
        super(table, name, remarks, constraintType, persisted);
        this.index = index;
        this.enforced = enforced;
    }

    // Copy constructor
    protected SQLServerTableUniqueKey(DBRProgressMonitor monitor, SQLServerTableBase table, DBSEntityConstraint source) throws DBException {
        super(table, source, false);
        this.index = table.getIndex(monitor, source.getName());
        this.enforced = true;
    }

    @Property(viewable = true, order = 10)
    public SQLServerTableIndex getIndex() {
        return index;
    }

    /**
     * The key's index: its clustering, column directions and data space are what the key's declaration writes.
     */
    @Nullable
    @Override
    public SQLServerTableIndex getKeyIndex() {
        return index;
    }

    @Override
    public boolean canMatchSeveralRows(@NotNull DBRProgressMonitor monitor) {
        return !enforced || index != null && index.canMatchSeveralRows(monitor);
    }

    /**
     * Whether the key's index is clustered, as the key's declaration says it ({@code CLUSTERED} or {@code NONCLUSTERED}).
     * None for a key without its index: a new key is clustered or not as the server decides when it is created. A key that
     * replaces a saved key shows that key's clustering, which its declaration keeps.
     */
    @Nullable
    @Property(viewable = true, order = 11)
    public Boolean isClustered() {
        return index == null ? null : DBSIndexType.CLUSTERED.equals(index.getIndexType());
    }

    /**
     * The description (the MS_Description extended property), read with the list of keys.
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

    @Nullable
    @Override
    public List<DBSTableConstraintColumn> getAttributeReferences(@Nullable DBRProgressMonitor monitor) {
        if (!CommonUtils.isEmpty(columns)) {
            return new ArrayList<>(columns);
        }
        if (index == null) {
            return null;
        }
        List<SQLServerTableIndexColumn> indexAttrs = index.getAttributeReferences(monitor);
        return indexAttrs == null ? null : new ArrayList<>(indexAttrs);
    }

    /**
     * Adds a column of a new key. A key that replaces a saved key (it holds that key's index) keeps the column's direction in
     * the index, as the declaration writes it ({@code DESC}); a column that was not in it, and every column of a key without an
     * index, is ascending.
     */
    @Override
    public void addAttributeReference(DBSTableColumn column) throws DBException {
        boolean ascending = true;
        List<SQLServerTableIndexColumn> indexColumns = index == null ? null : index.getAttributeReferences(null);
        if (indexColumns != null) {
            for (SQLServerTableIndexColumn indexColumn : indexColumns) {
                if (indexColumn.getTableColumn() == column) {
                    ascending = indexColumn.isAscending();
                    break;
                }
            }
        }
        this.columns.add(new SQLServerTableUniqueKeyColumn(this, (SQLServerTableColumn) column, columns.size(), ascending));
    }

    public void setAttributeReferences(List<DBSTableConstraintColumn> columns) {
        this.columns.clear();
        for (DBSEntityAttributeRef ar : columns) {
            this.columns.add((SQLServerTableUniqueKeyColumn)ar);
        }
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        return DBUtils.getFullQualifiedName(getDataSource(),
            getTable().getDatabase(),
            getTable().getSchema(),
            getTable(),
            this);
    }

    @NotNull
    @Override
    public SQLServerDataSource getDataSource() {
        return getTable().getDataSource();
    }

    public void addColumn(SQLServerTableUniqueKeyColumn column) {
        this.columns.add(column);
    }


}
