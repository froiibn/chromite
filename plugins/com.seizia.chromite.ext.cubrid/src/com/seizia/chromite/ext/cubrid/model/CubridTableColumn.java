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
import com.seizia.chromite.ext.cubrid.CubridConstants;
import com.seizia.chromite.ext.generic.model.GenericTableBase;
import com.seizia.chromite.ext.generic.model.GenericTableColumn;
import com.seizia.chromite.ext.generic.model.GenericUniqueKey;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;

import java.util.Arrays;
import java.util.Collection;

/**
 * CubridTableColumn
 *
 * 변경 이력:
 * - 2026-12-26 Chromite: the columns of the primary key get the key icon ({@link #isInUniqueKey} was always false, task 757,
 *   docs/chromite/column-key-icons.md).
 */
public class CubridTableColumn extends GenericTableColumn
{
    final static String [] customTypes = {"ENUM", "JSON"};
    public boolean isForeignKey;

    public CubridTableColumn(
            @NotNull GenericTableBase table,
            @Nullable String columnName,
            @Nullable String dataType,
            boolean autoIncrement,
            boolean isForeignKey,
            @Nullable JDBCResultSet dbResult)
            throws DBException {
        super(table);
        if (dbResult != null) {
            this.isForeignKey = isForeignKey;
            setName(columnName);
            setDataType(dataType);
            setPrecision(JDBCUtils.safeGetInteger(dbResult, "prec"));
            setMaxLength(getPrecision());
            setScale(JDBCUtils.safeGetInteger(dbResult, "scale"));
            setRequired(JDBCUtils.safeGetString(dbResult, "is_nullable").equals("NO"));
            setDescription(JDBCUtils.safeGetString(dbResult, CubridConstants.COMMENT));
            setDefaultValue(JDBCUtils.safeGetString(dbResult, "default_value"));
            setAutoIncrement(autoIncrement);
            setOrdinalPosition(JDBCUtils.safeGetInteger(dbResult, "ref_order"));
            setPersisted(true);
        }
    }

    @Override
    public void setName(@NotNull String name) {
        super.setName(name != null ? name.toLowerCase() : null);
    }

    @NotNull
    public boolean isForeignKey() {
        return isForeignKey;
    }

    public void setDataType(@NotNull String fullTypeName) throws DBException {
        String type =  Arrays.stream(customTypes).filter(item->fullTypeName.contains(item)).findFirst().orElse(null);
        if (type == null) {
            setFullTypeName(fullTypeName);
        } else {
            setTypeName(fullTypeName);
        }
    }

    @NotNull
    @Override
    @Property(viewable = true, editable = true, updatableExpr = "!object.foreignKey && object.cubridTable", order = 20, listProvider = ColumnTypeNameListProvider.class)
    public String getTypeName() {
        return super.getTypeName();
    }

    @Nullable
    @Override
    @Property(viewable = true, editable = true, updatableExpr = "!object.foreignKey && object.cubridTable", order = 40)
    public long getMaxLength() {
        if (getDataKind().equals(DBPDataKind.STRING)) {
            return super.getMaxLength();
        }
        return 0;
    }

    @NotNull
    @Override
    @Property(viewable = true, editable = true, updatableExpr = "!object.foreignKey && object.cubridTable", order = 50)
    public boolean isRequired() {
        return super.isRequired();
    }

    @Nullable
    @Override
    @Property(viewable = true, editable = true, updatableExpr = "!object.foreignKey && object.cubridTable", order = 70)
    public String getDefaultValue() {
        return super.getDefaultValue();
    }

    @Nullable
    @Override
    public boolean isInUniqueKey() {
        final Collection<GenericUniqueKey> keys = getTable().getContainer().getConstraintKeysCache().getCachedObjects(getTable());
        if (keys != null) {
            for (GenericUniqueKey key : keys) {
                if (key.getConstraintType() == DBSEntityConstraintType.PRIMARY_KEY && key.hasColumn(this)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Nullable
    @Override
    public boolean isAutoGenerated() {
        return false;
    }

    @Nullable
    @Override
    public int getRadix() {
        return 0;
    }

    @Nullable
    @Override
    @Property(viewable = true, editable = true, updatableExpr = "object.descriptionEditable", length = PropertyLength.MULTILINE, order = 100)
    public String getDescription() {
        return super.getDescription();
    }

    public boolean isCubridTable() {
        return getTable() instanceof CubridTable;
    }

    public boolean isDescriptionEditable() {
        return getTable().getDataSource().isServerVersionAtLeast(11, 0)
               || (isCubridTable() && !isForeignKey());
    }
}
