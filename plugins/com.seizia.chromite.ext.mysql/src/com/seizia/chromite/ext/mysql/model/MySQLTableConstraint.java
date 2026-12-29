/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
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
package com.seizia.chromite.ext.mysql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mysql.MySQLConstants;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.IPropertyValueValidator;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntityAttributeRef;
import com.seizia.chromite.model.struct.DBSEntityConstraint;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.DBSEntityReferrer;
import com.seizia.chromite.model.struct.rdb.DBSTableColumn;

import java.util.ArrayList;
import java.util.List;

/**
 * GenericPrimaryKey
 *
 * 변경 이력:
 * - 2026-12-29 Chromite: CHECK가 켜져 있는지, 테이블의 것인지를 읽음({@link #getCheckState}): Schema Compare가 꺼진 CHECK를 켜거나
 *   ALTER TABLE로 바꿀 수 없는 열의 CHECK를 바꾸려 하지 않게 함 (작업 1154, docs/chromite/schema-compare.md "CHECK 제약 조건")
 * - 2026-12-29 Chromite: 열에 붙은 CHECK인지 알려 줌({@link #isInColumn}): Schema Compare가 열을 고치는 문장으로 바꾼다 (작업 1154, 같은 문서의
 *   "MariaDB의 열에 붙은 CHECK")
 */
public class MySQLTableConstraint extends MySQLTableConstraintBase {
    private final List<MySQLTableConstraintColumn> columns = new ArrayList<>();
    private String checkClause;
    @Nullable
    private String checkState;
    private boolean inColumn;

    public MySQLTableConstraint(MySQLTable table, String name, String remarks, DBSEntityConstraintType constraintType, boolean persisted) {
        super(table, name, remarks, constraintType, persisted);
    }

    public MySQLTableConstraint(MySQLTable table, String name, String description, DBSEntityConstraintType constraintType, boolean persisted, JDBCResultSet resultSet) {
        super(table, name, description, constraintType, persisted, resultSet);
        this.checkClause = JDBCUtils.safeGetString(resultSet, MySQLConstants.COL_CHECK_CLAUSE);
        if (constraintType == DBSEntityConstraintType.CHECK) {
            boolean mariaDB = table.getDataSource().isMariaDBServer();
            this.checkState = readCheckState(resultSet, mariaDB);
            this.inColumn = mariaDB && "Column".equalsIgnoreCase(JDBCUtils.safeGetString(resultSet, "LEVEL"));
        }
    }

    // Copy constructor
    protected MySQLTableConstraint(DBRProgressMonitor monitor, MySQLTable table, DBSEntityConstraint source) throws DBException {
        super(table, source, false);
        if (source instanceof DBSEntityReferrer) {
            List<? extends DBSEntityAttributeRef> columns = ((DBSEntityReferrer) source).getAttributeReferences(monitor);
            if (columns != null) {
                this.columns.clear();
                for (DBSEntityAttributeRef col : columns) {
                    if (col.getAttribute() != null) {
                        MySQLTableColumn ownCol = table.getAttribute(monitor, col.getAttribute().getName());
                        this.columns.add(new MySQLTableConstraintColumn(this, ownCol, col.getAttribute().getOrdinalPosition()));
                    }
                }
            }
        }
    }

    @Nullable
    @Override
    public List<MySQLTableConstraintColumn> getAttributeReferences(@Nullable DBRProgressMonitor monitor) {
        return columns;
    }

    @Override
    public void addAttributeReference(DBSTableColumn column) throws DBException {
        this.columns.add(new MySQLTableConstraintColumn(this, (MySQLTableColumn) column, columns.size()));
    }

    public void setAttributeReferences(List<MySQLTableConstraintColumn> columns) {
        this.columns.clear();
        this.columns.addAll(columns);
    }

    public void setCheckClause(String clause) {
        this.checkClause = clause;
    }

    @Property(viewable = true, editable = true, order = 4, visibleIf = MySQLCheckConstraintsValueValidator.class)
    public String getCheckClause() {
        return checkClause;
    }

    /**
     * What follows the condition of a CHECK in its declaration, empty for nothing. Null when the server doesn't say it (MariaDB
     * before 10.5.10), and for one in the definition of a column (MariaDB), which ALTER TABLE changes with the column only.
     */
    @Nullable
    @Property(hidden = true)
    public String getCheckState() {
        return checkState;
    }

    /**
     * Whether a CHECK is in the definition of a column (MariaDB). Its name is that of the column, or the one that the column had
     * before {@code RENAME COLUMN}.
     */
    @Property(hidden = true)
    public boolean isInColumn() {
        return inColumn;
    }

    @Nullable
    private static String readCheckState(@NotNull JDBCResultSet resultSet, boolean mariaDB) {
        if (mariaDB) {
            return "Table".equalsIgnoreCase(JDBCUtils.safeGetString(resultSet, "LEVEL")) ? "" : null;
        }
        String enforced = JDBCUtils.safeGetString(resultSet, "ENFORCED");
        return "YES".equalsIgnoreCase(enforced) ? "" : "NO".equalsIgnoreCase(enforced) ? "NOT ENFORCED" : null;
    }

    public void addColumn(MySQLTableConstraintColumn column) {
        this.columns.add(column);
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
    public MySQLDataSource getDataSource() {
        return getTable().getDataSource();
    }

    public static class MySQLCheckConstraintsValueValidator implements IPropertyValueValidator<MySQLTableConstraint, Object> {

        @Override
        public boolean isValidValue(@NotNull MySQLTableConstraint object, @Nullable Object value) throws IllegalArgumentException {
            return object.getDataSource().supportsCheckConstraints();
        }
    }

}
