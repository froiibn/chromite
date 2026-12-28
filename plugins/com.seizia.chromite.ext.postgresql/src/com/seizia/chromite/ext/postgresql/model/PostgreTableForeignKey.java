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
package com.seizia.chromite.ext.postgresql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPNamedObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.IPropertyValueListProvider;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSEntityConstraint;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.DBSEntityReferrer;
import com.seizia.chromite.model.struct.rdb.DBSForeignKeyModifyRule;
import com.seizia.chromite.model.struct.rdb.DBSTableForeignKeyEditable;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * PostgreTableForeignKey
 * <p>
 * 설계: 참조하는 테이블을 찾지 못해도 외래 키를 빼지 않고 참조 테이블과 열이 없는 채로 둔다. 빠진 키는 서버에 없는 키와 가릴 수 없어, Schema Compare가 대상의 같은
 * 키를 "대상에만 있음"으로 보이고 지우는 문장을 썼다. SQL Server의 외래 키와 같다.
 * <p>
 * 변경 이력:
 * - 2026-12-29 Chromite: 목록을 읽은 뒤에 만든 참조 테이블을 서버에서 읽고, 그래도 없으면 키를 둠 (작업 1146,
 *   docs/chromite/schema-compare.md "다른 스키마의 테이블을 가리키는 외래 키")
 * - 2026-12-29 Chromite: 키의 열을 다른 순서로 가리켜도 참조 키를 찾음. 키가 없어 결과 표에 따라갈 링크와 값 고르기가 없었다 (작업 1172,
 *   docs/chromite/generic-keys.md "외래 키의 참조 열")
 */
public class PostgreTableForeignKey extends PostgreTableConstraintBase<PostgreTableForeignKeyColumn> implements DBSTableForeignKeyEditable
{
    private static final Log log = Log.getLog(PostgreTableForeignKey.class);

    public enum MatchType implements DBPNamedObject {
        f("FULL"),
        p("PARTIAL"),
        s("SIMPLE"),
        u("UNKNOWN");

        private final String title;

        MatchType(String title) {
            this.title = title;
        }

        @NotNull
        @Override
        public String getName() {
            return title;
        }
    }

    private MatchType matchType;
    private DBSForeignKeyModifyRule updateRule;
    private DBSForeignKeyModifyRule deleteRule;
    private DBSEntityConstraint refConstraint;
    @Nullable
    private PostgreTableBase refTable;
    private List<PostgreTableForeignKeyColumn> columns = new ArrayList<>();

/*
    public PostgreTableForeignKey(DBRProgressMonitor monitor, PostgreTable table, PostgreTableForeignKey source) {
        super(monitor, table, source);
    }
*/

    public PostgreTableForeignKey(
        @NotNull PostgreTableBase table,
        @NotNull String name,
        @NotNull JDBCResultSet resultSet) throws DBException
    {
        super(table, name, DBSEntityConstraintType.FOREIGN_KEY, resultSet);
        try {
            this.matchType = MatchType.valueOf(JDBCUtils.safeGetString(resultSet, "confmatchtype"));
        } catch (Throwable e) {
            log.debug("Error reading FK match type: " + e.getMessage());
        }
        this.updateRule = getRuleFromAction(JDBCUtils.safeGetString(resultSet, "confupdtype"));
        this.deleteRule = getRuleFromAction(JDBCUtils.safeGetString(resultSet, "confdeltype"));

        final DBRProgressMonitor monitor = resultSet.getSession().getProgressMonitor();
        final long refSchemaId = JDBCUtils.safeGetLong(resultSet, "refnamespace");
        final long refTableId = JDBCUtils.safeGetLong(resultSet, "confrelid");
        refTable = table.getDatabase().findTable(
            monitor,
            refSchemaId,
            refTableId,
            JDBCUtils.safeGetString(resultSet, "reftabrelname"));
        if (refTable == null) {
            log.warn("Reference table " + refTableId + " of foreign key '" + name + "' not found");
        }
    }

    public PostgreTableForeignKey(
        @NotNull PostgreTableBase table,
        @Nullable DBSEntityConstraint refConstraint,
        @NotNull DBSForeignKeyModifyRule deleteRule,
        @NotNull DBSForeignKeyModifyRule updateRule)
    {
        super(table, null, DBSEntityConstraintType.FOREIGN_KEY);
        this.refConstraint = refConstraint;
        this.refTable = refConstraint == null ? null : (PostgreTableBase) refConstraint.getParentObject();
        this.matchType = MatchType.s;
        this.updateRule = updateRule;
        this.deleteRule = deleteRule;
    }

    @NotNull
    private DBSForeignKeyModifyRule getRuleFromAction(String action) {
        switch (action) {
            case "a": return DBSForeignKeyModifyRule.NO_ACTION;
            case "r": return DBSForeignKeyModifyRule.RESTRICT;
            case "c": return DBSForeignKeyModifyRule.CASCADE;
            case "n": return DBSForeignKeyModifyRule.SET_NULL;
            case "d": return DBSForeignKeyModifyRule.SET_DEFAULT;
            default:
                log.warn("Unsupported constraint action: " + action);
                return DBSForeignKeyModifyRule.NO_ACTION;
        }
    }

    @Nullable
    @Override
    @Property(viewable = true, specific = true, order = 50)
    public PostgreTableBase getAssociatedEntity() {
        return refTable;
    }

    @Nullable
    @Override
    @Property(id = "reference", viewable = true, specific = true, order = 51)
    public DBSEntityConstraint getReferencedConstraint() {
        return refConstraint;
    }

    @Override
    public void setReferencedConstraint(@Nullable DBSEntityConstraint refConstraint) {
        this.refConstraint = refConstraint;
        this.refTable = refConstraint == null ? null : (PostgreTableBase) refConstraint.getParentObject();
    }

    @Property(viewable = true, specific = true, order = 54)
    public MatchType getMatchType() {
        return matchType;
    }

    @NotNull
    @Override
    @Property(viewable = true, specific = true, updatable = true, editable = true, listProvider = PostgreConstraintModifyRuleListProvider.class, order = 55)
    public DBSForeignKeyModifyRule getDeleteRule() {
        return deleteRule;
    }

    @Override
    public void setDeleteRule(@NotNull DBSForeignKeyModifyRule deleteRule) {
        this.deleteRule = deleteRule;
    }

    @NotNull
    @Override
    @Property(viewable = true, specific = true, updatable = true, editable = true, listProvider = PostgreConstraintModifyRuleListProvider.class, order = 56)
    public DBSForeignKeyModifyRule getUpdateRule() {
        return updateRule;
    }

    @Override
    public void setUpdateRule(@NotNull DBSForeignKeyModifyRule updateRule) {
        this.updateRule = updateRule;
    }

    @Nullable
    @Override
    public List<PostgreTableForeignKeyColumn> getAttributeReferences(@Nullable DBRProgressMonitor monitor) throws DBException {
        return columns;
    }

    @Override
    public void setAttributeReferences(List<PostgreTableForeignKeyColumn> columns) throws DBException {
        this.columns = columns;
    }

    void cacheAttributes(DBRProgressMonitor monitor, List<? extends PostgreTableConstraintColumn> children, boolean secondPass) {
        if (!secondPass) {
            return;
        }
        columns.clear();
        columns.addAll((Collection<? extends PostgreTableForeignKeyColumn>) children);

        final List<PostgreAttribute> lst = new ArrayList<>(children.size());
        if (refTable == null) {
            return;
        }
        for (PostgreTableConstraintColumn c : children) {
            lst.add(((PostgreTableForeignKeyColumn)c).getReferencedColumn());
        }
        try {
            refConstraint = DBUtils.findEntityConstraint(monitor, refTable, lst);
            if (refConstraint == null) {
                refConstraint = findReorderedKey(monitor, refTable, lst);
            }
        } catch (DBException e) {
            log.error("Error finding reference constraint", e);
        }
        if (refConstraint == null) {
            log.warn("Can't find reference constraint for foreign key '" + getFullyQualifiedName(DBPEvaluationContext.DDL) + "'");
        }
    }

    /**
     * The key or unique index of exactly these columns in another order, which PostgreSQL lets a foreign key refer to.
     */
    @Nullable
    private static DBSEntityConstraint findReorderedKey(
        @NotNull DBRProgressMonitor monitor,
        @NotNull PostgreTableBase table,
        @NotNull List<PostgreAttribute> columns
    ) throws DBException {
        List<DBSEntityConstraint> keys = new ArrayList<>(CommonUtils.safeCollection(table.getConstraints(monitor)));
        keys.removeIf(key -> !key.getConstraintType().isUnique());
        for (DBSTableIndex index : CommonUtils.safeCollection(table.getIndexes(monitor))) {
            if (index.isUnique()) {
                keys.add(index);
            }
        }
        List<String> names = columns.stream().map(DBSEntityAttribute::getName).sorted().toList();
        for (DBSEntityConstraint key : keys) {
            if (key instanceof DBSEntityReferrer referrer
                && DBUtils.getEntityAttributes(monitor, referrer).stream().map(DBSEntityAttribute::getName).sorted().toList().equals(names)) {
                return key;
            }
        }
        return null;
    }

    public void addColumn(PostgreTableForeignKeyColumn column) {
        this.columns.add(column);
    }

    public static class PostgreConstraintModifyRuleListProvider implements IPropertyValueListProvider<PostgreTableForeignKey> {

        @Override
        public boolean allowCustomValue()
        {
            return false;
        }

        @Nullable
        @Override
        public Object[] getPossibleValues(PostgreTableForeignKey foreignKey)
        {
            return new DBSForeignKeyModifyRule[] {
                DBSForeignKeyModifyRule.NO_ACTION,
                DBSForeignKeyModifyRule.CASCADE,
                DBSForeignKeyModifyRule.RESTRICT,
                DBSForeignKeyModifyRule.SET_NULL,
                DBSForeignKeyModifyRule.SET_DEFAULT };
        }
    }
}
