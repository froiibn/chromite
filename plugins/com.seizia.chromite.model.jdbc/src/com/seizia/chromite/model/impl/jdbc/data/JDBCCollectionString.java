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
package com.seizia.chromite.model.impl.jdbc.data;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDValueCloneable;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.model.struct.DBSTypedObjectEx;
import org.jkiss.utils.CommonUtils;

import java.sql.Array;
import java.util.regex.Pattern;

/**
 * Collection made from string.
 * Original string representation provided by driver.
 *
 * 설계: the text comes from a driver that gives its arrays as text, or is typed, pasted or imported. The elements are cut at
 * every comma, which is right for numbers but not for texts: {@code [a,b]} is one element or two. Nobody can tell from the
 * text, so {@link #checkCertain} lets it be stored only where one reading is possible. The check is made when it is stored,
 * not when the collection is made, because a text that is only read and shown needs no elements. A collection whose elements were set
 * one by one (the value editor) is stored as it is.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: overrides the text in a display format ({@link JDBCCollection#makeArrayString}), which now
 *   takes one (defect 457, docs/chromite/swing-value-editors.md).
 * - 2026-12-29 Chromite: a text whose elements are not certain ({@code {a,b}}, {@code ["a","b"]}, {@code [a,b]} of a text
 *   array) stops with an error. It was stored as other elements. A copy keeps the text (작업 1260,
 *   docs/chromite/array-text.md).
 */
public class JDBCCollectionString extends JDBCCollection {

    private static final Log log = Log.getLog(JDBCCollectionString.class);

    private static final int MAX_ERROR_TEXT_LENGTH = 60;

    private static final Pattern NOT_PLAIN = Pattern.compile("['\"\\\\{}\\[\\]]");
    // Names of types whose elements have no comma. A driver may not list its types, or not under this name
    private static final Pattern NUMBER_TYPE_NAME = Pattern.compile(
        "U?(?:TINY|SMALL|MEDIUM|BIG|HUGE|LARGE)?INT(?:EGER)?\\d*|DEC(?:IMAL)?|NUMERIC|NUMBER|REAL|FLOAT\\d*|DOUBLE(?: PRECISION)?|BOOL(?:EAN)?",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern DATE_TYPE_NAME = Pattern.compile(
        "(?:DATE|TIME|DATETIME|TIMESTAMP)(?: (?:WITH|WITHOUT)(?: LOCAL)? TIME ZONE)?", Pattern.CASE_INSENSITIVE);
    // Year, month and day, or hours, minutes and seconds. "Jan 2, 2026" and "10:11:12,5" are not whole between the commas
    private static final Pattern WHOLE_DATE = Pattern.compile("\\D*\\d+\\D+\\d+\\D+\\d.*", Pattern.DOTALL);

    private final DBSTypedObject column;
    private final String value;

    JDBCCollectionString(
        @NotNull DBRProgressMonitor monitor,
        DBSDataType type,
        DBDValueHandler valueHandler,
        @NotNull DBSTypedObject column,
        String value
    ) {
        this(monitor, type, valueHandler, column, value, value == null ? null : new Object[] { value });
    }

    /**
     * @param column the array column, or its type. Its elements may be of another type than those of the collection, which
     *               are texts
     */
    JDBCCollectionString(
        @NotNull DBRProgressMonitor monitor,
        DBSDataType type,
        DBDValueHandler valueHandler,
        @NotNull DBSTypedObject column,
        String value,
        Object[] contents
    ) {
        super(monitor, type, valueHandler, contents);
        this.column = column;
        this.value = value;
    }

    @NotNull
    @Override
    public DBDValueCloneable cloneValue(@NotNull DBRProgressMonitor monitor) {
        if (isModified()) {
            return super.cloneValue(monitor);
        }
        return new JDBCCollectionString(monitor, getComponentType(), getComponentValueHandler(), column, value, (Object[]) getRawValue());
    }

    @NotNull
    public String makeArrayString(@NotNull DBDDisplayFormat format, char ... brackets) {
        if (isModified()) {
            return super.makeArrayString(format, brackets);
        }
        return value;
    }

    @Override
    public Array getArrayValue() throws DBCException {
        // Also an array inside a structure, which no array handler binds
        checkCertain();
        return super.getArrayValue();
    }

    /**
     * @throws DBCException the text can be read in more than one way
     */
    public void checkCertain() throws DBCException {
        if (!isCertain()) {
            throw new DBCException("The array was not stored: the text " + CommonUtils.truncateString(value, MAX_ERROR_TEXT_LENGTH)
                + " doesn't tell for certain where each element begins and ends."
                + " Accepted are [1,2] for numbers, booleans and dates, and [a] for one text without quotes, brackets and commas.");
        }
    }

    /**
     * Whether the elements are known: the text can be read in one way only, or they were set one by one.
     */
    public boolean isCertain() {
        if (isModified() || isNull()) {
            return true;
        }
        boolean list = value.startsWith("[") && value.endsWith("]") && value.length() > 1;
        String elements = list ? value.substring(1, value.length() - 1) : value;
        if (elements.isEmpty()) {
            return true;
        }
        if (NOT_PLAIN.matcher(elements).find()) {
            return false;
        }
        String[] items = elements.split(",", -1);
        for (String item : items) {
            if (list && item.isBlank() || item.trim().equalsIgnoreCase(SQLConstants.NULL_VALUE)) {
                return false;
            }
        }
        if (items.length == 1) {
            return true;
        }
        if (!list) {
            return false;
        }
        switch (getElementKind()) {
            case NUMERIC, BOOLEAN:
                return true;
            case DATETIME:
                for (String item : items) {
                    if (!WHOLE_DATE.matcher(item).matches()) {
                        return false;
                    }
                }
                return true;
            default:
                return false;
        }
    }

    /**
     * The kind of the array column's elements, {@code UNKNOWN} when neither the driver nor the name of the type tells it.
     */
    @NotNull
    private DBPDataKind getElementKind() {
        try {
            DBSDataType arrayType = column instanceof DBSTypedObjectEx typed ? typed.getDataType() : null;
            DBSDataType elementType = arrayType == null ? null : arrayType.getComponentType(new VoidProgressMonitor());
            if (elementType != null) {
                return elementType.getDataKind();
            }
        } catch (DBException e) {
            log.debug("Error getting array component type", e);
        }
        String elementTypeName = getElementTypeName(column.getTypeName());
        if (elementTypeName == null) {
            return DBPDataKind.UNKNOWN;
        }
        DBSDataType stringType = getComponentType();
        DBSDataType elementType = stringType == null ? null : DBUtils.getLocalDataType(stringType.getDataSource(), elementTypeName);
        if (elementType != null) {
            return elementType.getDataKind();
        }
        return NUMBER_TYPE_NAME.matcher(elementTypeName).matches() ? DBPDataKind.NUMERIC
            : DATE_TYPE_NAME.matcher(elementTypeName).matches() ? DBPDataKind.DATETIME : DBPDataKind.UNKNOWN;
    }

}
