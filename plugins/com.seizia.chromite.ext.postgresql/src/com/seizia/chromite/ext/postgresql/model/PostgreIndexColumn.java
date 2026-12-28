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
package com.seizia.chromite.ext.postgresql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.impl.struct.AbstractTableIndexColumn;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;

/**
 * A column of an index: a key column, or an included one ({@code INCLUDE}, PostgreSQL 11), which {@code pg_index.indkey} lists
 * after the keys.
 * <p>
 * 변경 이력:
 * - 2026-12-28 Chromite: says whether the column is included ({@link #isIncluded}). Schema Compare made it a key column in another
 *   database type (작업 1053, docs/chromite/schema-compare.md "인덱스의 포함 열")
 */
public class PostgreIndexColumn extends AbstractTableIndexColumn
{
    private PostgreIndex index;
    private PostgreAttribute tableColumn;
    private String expression;
    private int ordinalPosition;
    private boolean ascending;
    private long opClass;
    private boolean nullable;
    private boolean included;

    /**
     * A key column.
     */
    public PostgreIndexColumn(
            PostgreIndex index,
            PostgreAttribute tableColumn,
            String expression,
            int ordinalPosition,
            boolean ascending,
            long opClass,
            boolean nullable)
    {
        this(index, tableColumn, expression, ordinalPosition, ascending, opClass, nullable, false);
    }

    PostgreIndexColumn(
            PostgreIndex index,
            PostgreAttribute tableColumn,
            String expression,
            int ordinalPosition,
            boolean ascending,
            long opClass,
            boolean nullable,
            boolean included)
    {
        this.index = index;
        this.tableColumn = tableColumn;
        this.expression = expression;
        this.ordinalPosition = ordinalPosition;
        this.ascending = ascending;
        this.opClass = opClass;
        this.nullable = nullable;
        this.included = included;
    }

    public PostgreIndexColumn(DBRProgressMonitor monitor, PostgreIndex index, PostgreIndexColumn srcColumn) throws DBException {
        this.index = index;
        PostgreAttribute srcTableColumn = srcColumn.getTableColumn();
        this.tableColumn = srcTableColumn == null ? null : index.getTable().getAttribute(monitor, srcTableColumn.getName());
        this.expression = srcColumn.expression;
        this.ordinalPosition = srcColumn.ordinalPosition;
        this.ascending = srcColumn.ascending;
        this.opClass = srcColumn.opClass;
        this.nullable = srcColumn.nullable;
        this.included = srcColumn.included;
    }

    @NotNull
    @Override
    public PostgreIndex getIndex()
    {
        return index;
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 1)
    public String getName()
    {
        return tableColumn == null ? expression : tableColumn.getName();
    }

    @Nullable
    @Override
    @Property(viewable = true, order = 1)
    public PostgreAttribute getTableColumn()
    {
        return tableColumn;
    }

    @Override
    @Property(viewable = false, order = 2)
    public int getOrdinalPosition()
    {
        return ordinalPosition;
    }

    @Override
    @Property(viewable = true, order = 3)
    public boolean isAscending()
    {
        return ascending;
    }

    @Property(viewable = true, order = 4)
    public boolean isNullable()
    {
        return nullable;
    }

    /**
     * Whether the column is stored with the index and is no key of it. Schema Compare reads it by this name.
     */
    @Property(hidden = true)
    public boolean isIncluded() {
        return included;
    }

    @Property(viewable = true, order = 6)
    public PostgreOperatorClass getOperatorClass(DBRProgressMonitor monitor) throws DBException {
        if (opClass <= 0) {
            return null;
        }
        PostgreAccessMethod accessMethod = index.getAccessMethod(monitor);
        if (accessMethod == null) {
            return null;
        }
        return accessMethod.getOperatorClass(monitor, opClass);
    }



    @Nullable
    @Override
    public String getDescription()
    {
        return tableColumn == null ? null : tableColumn.getDescription();
    }

    @Override
    public PostgreIndex getParentObject()
    {
        return index;
    }

    @NotNull
    @Override
    public PostgreDataSource getDataSource()
    {
        return index.getDataSource();
    }

    @Override
    public String toString() {
        return tableColumn == null ? "NULL" : tableColumn.toString();
    }
}
