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
package com.seizia.chromite.ext.mssql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.impl.struct.AbstractTableConstraint;
import com.seizia.chromite.model.impl.struct.AbstractTableConstraintColumn;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.struct.rdb.DBSTableConstraintColumn;
import com.seizia.chromite.model.struct.rdb.DBSTableIndexOrdering;

/**
 * SQLServerTableUniqueKeyColumn: a column of a key that is not saved yet (a saved key's columns are its index's columns), and
 * the base of the foreign key columns, which are always ascending.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 방향({@link #isAscending})을 가짐. 저장된 키를 바꾸는 새 키는 옛 인덱스의 방향을 받아 그 선언이 {@code DESC}를 쓴다
 *   (결함 609, docs/chromite/mssql-schema-ddl.md "키의 클러스터형")
 */
public class SQLServerTableUniqueKeyColumn extends AbstractTableConstraintColumn implements DBSTableIndexOrdering
{
    private AbstractTableConstraint<SQLServerTableBase, ? extends DBSTableConstraintColumn> constraint;
    private SQLServerTableColumn tableColumn;
    private int ordinalPosition;
    private final boolean ascending;

    public SQLServerTableUniqueKeyColumn(AbstractTableConstraint<SQLServerTableBase, ? extends DBSTableConstraintColumn> constraint, SQLServerTableColumn tableColumn, int ordinalPosition)
    {
        this(constraint, tableColumn, ordinalPosition, true);
    }

    public SQLServerTableUniqueKeyColumn(AbstractTableConstraint<SQLServerTableBase, ? extends DBSTableConstraintColumn> constraint, SQLServerTableColumn tableColumn, int ordinalPosition, boolean ascending)
    {
        this.constraint = constraint;
        this.tableColumn = tableColumn;
        this.ordinalPosition = ordinalPosition;
        this.ascending = ascending;
    }

    @Property(viewable = true, order = 1)
    @NotNull
    @Override
    public String getName()
    {
        return tableColumn.getName();
    }

    @Nullable
    @Override
    @Property(viewable = true, order = 1)
    public SQLServerTableColumn getAttribute()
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
    public boolean isAscending()
    {
        return ascending;
    }

    @Nullable
    @Override
    public String getDescription()
    {
        return tableColumn.getDescription();
    }

    @Override
    public AbstractTableConstraint<SQLServerTableBase, ? extends DBSTableConstraintColumn> getParentObject()
    {
        return constraint;
    }

    @NotNull
    @Override
    public SQLServerDataSource getDataSource()
    {
        return constraint.getTable().getDataSource();
    }

}
