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
package com.seizia.chromite.model.impl.jdbc.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDComposite;
import com.seizia.chromite.model.data.DBDValueCloneable;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCStructImpl;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCComplexValueHandler;
import com.seizia.chromite.model.impl.struct.AbstractAttribute;
import com.seizia.chromite.model.impl.struct.AbstractStructDataType;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.struct.*;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.*;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.StringJoiner;

/**
 * abstract struct implementation.
 *
 * 설계: subclasses fill the attributes and their values; this class shows, clones and binds them the same way for all.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: removed a commented-out method (defect 441).
 * - 2026-12-19 Chromite: the text of a value ({@link #getStringRepresentation}, what the generic structure handler shows in
 *   the grid) shows a NULL nested structure or collection as null like any NULL attribute; a NULL nested structure showed
 *   its empty attributes, [null, null], at every depth (defect 434, docs/chromite/swing-value-editors.md).
 * - 2026-12-29 Chromite: {@link #getStructValue} fails instead of sending a LOB that was read as NULL
 *   (작업 1224, docs/chromite/oracle-new-types.md "객체 안의 LOB").
 */
public abstract class JDBCComposite implements DBDComposite, DBDValueCloneable {

    private static final Log log = Log.getLog(JDBCComposite.class);

    @Nullable
    private final Struct rawStruct;

    protected DBSDataType type;
    protected DBSEntityAttribute[] attributes;
    protected Object[] values;
    protected boolean modified;

    public JDBCComposite(@Nullable Struct rawStruct) {
        this.rawStruct = rawStruct;
    }

    protected JDBCComposite(@NotNull DBRProgressMonitor monitor, @NotNull JDBCComposite struct) throws DBCException {
        this(struct.rawStruct);
        this.type = struct.type;
        this.attributes = Arrays.copyOf(struct.attributes, struct.attributes.length);
        this.values = new Object[struct.values.length];
        for (int i = 0; i < struct.values.length; i++) {
            Object value = struct.values[i];
            if (value instanceof DBDValueCloneable) {
                value = ((DBDValueCloneable)value).cloneValue(monitor);
            }
            this.values[i] = value;
        }
    }

    @Override
    public boolean isNull() {
        if (!ArrayUtils.isEmpty(values)) {
            for (Object value : values) {
                if (!DBUtils.isNullValue(value)) {
                    return false;
                }
            }
        }
        return rawStruct == null;
    }

    @Override
    public boolean isModified() {
        return modified;
    }

    @Override
    public void release()
    {
        for (Object value : values) {
            DBUtils.releaseValue(value);
        }
    }

    @NotNull
    public String getTypeName()
    {
        return type.getTypeName();
    }

    public String getStringRepresentation()
    {
        if (values != null) {
            // A NULL value object (a nested structure or collection without a value) is shown as a NULL attribute is: its
            // own text was its empty attributes ([null, null]); a nested structure applies this again at its depth
            StringJoiner text = new StringJoiner(", ", "[", "]");
            for (Object value : values) {
                text.add(DBUtils.isNullValue(value) ? "null" : String.valueOf(value)); //$NON-NLS-1$
            }
            return text.toString();
        }
        return CommonUtils.toString(getRawValue());
    }

    @NotNull
    public Object[] getValues() {
        return values;
    }

    /**
     * The structure as the driver gave it, null for a value that was made here.
     */
    @Nullable
    public Struct getFetchedStruct() {
        return rawStruct;
    }

    public Struct getStructValue() throws DBCException {
        if (rawStruct != null) {
            return rawStruct;
        }
        Object[] attrs = new Object[values.length];
        for (int i = 0; i < values.length; i++) {
            attrs[i] = JDBCComplexValueHandler.getDriverValue(values[i]);
        }
        final DBSDataType dataType = getDataType();
        try (DBCSession session = DBUtils.openUtilSession(new VoidProgressMonitor(), dataType, "Create JDBC struct")) {
            if (session instanceof Connection) {
                return ((Connection) session).createStruct(dataType.getTypeName(), attrs);
            } else {
                return new JDBCStructImpl(dataType.getTypeName(), attrs, getStringRepresentation());
            }
        } catch (Throwable e) {
            throw new DBCException("Error creating struct", e);
        }
    }

    @NotNull
    @Override
    public DBSDataType getDataType() {
        return type;
    }

    @Nullable
    @Override
    public Struct getRawValue() {
        if (rawStruct != null) {
            return rawStruct;
        }
        try {
            return getStructValue();
        } catch (Throwable e) {
            log.error(e);
            return null;
        }
    }

    @NotNull
    @Override
    public DBSAttributeBase[] getAttributes()
    {
        return attributes;
    }

    @Nullable
    @Override
    public Object getAttributeValue(@NotNull DBSAttributeBase attribute) {
        int position = attribute.getOrdinalPosition();
        if (position >= values.length) {
            log.trace("Index for attribute '" + attribute.getName() + "' is out of range (" + position + ">=" + values.length + ")");
            return null;
        }
        return values[position];
    }

    @Nullable
    public Object getAttributeValue(@NotNull String attrName) throws DBCException {
        DBSEntityAttribute attribute = DBUtils.findObject(attributes, attrName);
        return attribute == null ? null : getAttributeValue(attribute);
    }

    @Override
    public void setAttributeValue(@NotNull DBSAttributeBase attribute, @Nullable Object value) throws DBCException {
        if (!CommonUtils.equalObjects(values[attribute.getOrdinalPosition()], value)) {
            this.values[attribute.getOrdinalPosition()] = value;
            this.modified = true;
        }
    }

    @Override
    public String toString() {
        return getStringRepresentation();
    }

    protected class StructType extends AbstractStructDataType<DBPDataSource> implements DBSEntity {
        public StructType(@NotNull DBPDataSource dataSource) {
            super(dataSource);
        }

        @NotNull
        @Override
        public String getTypeName() {
            return "Object";
        }

        @Override
        public int getTypeID() {
            return Types.STRUCT;
        }

        @NotNull
        @Override
        public DBPDataKind getDataKind() {
            return DBPDataKind.STRUCT;
        }

        @NotNull
        @Override
        public DBSEntityType getEntityType() {
            return DBSEntityType.TYPE;
        }

        @Nullable
        @Override
        public List<? extends DBSEntityAttribute> getAttributes(@NotNull DBRProgressMonitor monitor) {
            return Arrays.asList(attributes);
        }
    }

    protected static class StructAttribute extends AbstractAttribute implements DBSEntityAttribute {
        final DBSDataType type;
        DBPDataKind dataKind;
        public StructAttribute(DBSDataType type, int index, Object value) throws DBException {
            this("Attr" + index, type, index, value);
        }

        public StructAttribute(String name, DBSDataType type, int index, Object value) throws DBException {
            this.type = type;
            if (value instanceof CharSequence) {
                dataKind = DBPDataKind.STRING;
                setValueType(Types.VARCHAR);
            } else if (value instanceof Number) {
                dataKind = DBPDataKind.NUMERIC;
                setValueType(Types.NUMERIC);
            } else if (value instanceof Boolean) {
                dataKind = DBPDataKind.BOOLEAN;
                setValueType(Types.BOOLEAN);
            } else if (value instanceof Date) {
                dataKind = DBPDataKind.DATETIME;
                setValueType(Types.TIMESTAMP);
            } else if (value instanceof byte[]) {
                dataKind = DBPDataKind.BINARY;
                setValueType(Types.BINARY);
            } else if (value instanceof JDBCComposite) {
                dataKind = DBPDataKind.STRUCT;
                setValueType(Types.STRUCT);
            } else if (value instanceof JDBCCollection) {
                dataKind = DBPDataKind.ARRAY;
                setValueType(Types.ARRAY);
            } else {
                dataKind = DBPDataKind.OBJECT;
                setValueType(Types.OTHER);
            }
            setName(name);
            setOrdinalPosition(index);
            setTypeName(dataKind.name());
        }

        public StructAttribute(DBSDataType type, ResultSetMetaData metaData, int index) throws SQLException
        {
            super(
                metaData.getColumnName(index + 1),
                metaData.getColumnTypeName(index + 1),
                metaData.getColumnType(index + 1),
                index,
                metaData.getColumnDisplaySize(index + 1),
                metaData.getScale(index + 1),
                metaData.getPrecision(index + 1),
                metaData.isNullable(index + 1) == ResultSetMetaData.columnNoNulls,
                metaData.isAutoIncrement(index + 1));
            this.type = type;
            dataKind = JDBCUtils.resolveDataKind(type.getDataSource(), getTypeName(), getTypeID());
        }

        @NotNull
        @Override
        public DBPDataKind getDataKind()
        {
            return dataKind;
        }

        @Override
        public boolean equals(Object obj) {
            if (!(obj instanceof StructAttribute attr)) {
                return false;
            }
            return CommonUtils.equalObjects(name, attr.name) &&
                valueType == attr.valueType &&
                maxLength == attr.maxLength &&
                scale == attr.scale &&
                precision == attr.precision &&
                CommonUtils.equalObjects(typeName, attr.typeName) &&
                ordinalPosition == attr.ordinalPosition;
        }

        @Override
        public int hashCode() {
            return (int) ((name == null ? 0 : name.hashCode()) +
                valueType + maxLength + scale + precision +
                (typeName == null ? 0 : typeName.hashCode()) +
                ordinalPosition);
        }

        @Nullable
        @Override
        public String getDefaultValue() {
            return null;
        }

        @NotNull
        @Override
        public DBSEntity getParentObject() {
            return (StructType) type;
        }

        @NotNull
        @Override
        public DBPDataSource getDataSource() {
            return type.getDataSource();
        }
    }

    protected class ArrayType extends StructType {
        public ArrayType(@NotNull DBPDataSource dataSource) {
            super(dataSource);
        }

        @NotNull
        @Override
        public String getTypeName() {
            return "Array";
        }

        @Override
        public int getTypeID() {
            return Types.ARRAY;
        }

        @NotNull
        @Override
        public DBPDataKind getDataKind() {
            return DBPDataKind.ARRAY;
        }
    }

    protected class SimpleType extends StructType {
        private final int typeId;

        public SimpleType(@NotNull DBPDataSource dataSource, @Nullable Object value) {
            super(dataSource);
            this.typeId = JDBCUtils.getTypeIdFromValue(value);
        }

        @NotNull
        @Override
        public String getTypeName() {
            return JDBCUtils.getTypeNameByTypeId(typeId);
        }

        @Override
        public int getTypeID() {
            return typeId;
        }

        @NotNull
        @Override
        public DBPDataKind getDataKind() {
            return JDBCUtils.getDataKindByTypeID(typeId, null);
        }
    }

}
