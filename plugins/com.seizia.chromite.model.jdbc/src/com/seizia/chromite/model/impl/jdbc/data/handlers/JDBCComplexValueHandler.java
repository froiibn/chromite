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
package com.seizia.chromite.model.impl.jdbc.data.handlers;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.data.DBDComplexValue;
import com.seizia.chromite.model.data.DBDContentCached;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDValue;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.data.JDBCContentBytes;
import com.seizia.chromite.model.impl.jdbc.data.JDBCContentLOB;
import com.seizia.chromite.model.struct.DBSTypedObject;

import java.sql.SQLException;

/**
 * Complex value handler.
 * Handle complex types.
 *
 * 설계: the elements of an array or structure shown as one text follow one rule for every database
 * ({@link #getElementFormat}): in the display text (UI) an element has the text its value is edited with, not the display
 * text of a value standing alone, whose number grouping and locale separators read as the separator between elements.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: {@link #getElementFormat} and {@link #getElementDisplayString}. Elements were shown in the
 *   display text of a single value ({100,000} for a PostgreSQL numeric[] element 100000) or in their SQL text
 *   ('2020-05-17' in a PostgreSQL composite, TIMESTAMP '…' in an Oracle collection) (defect 457,
 *   docs/chromite/swing-value-editors.md).
 * - 2026-12-29 Chromite: {@link #getDriverValue}: a LOB in an object that was already read was sent as NULL
 *   (작업 1224, docs/chromite/oracle-new-types.md "객체 안의 LOB").
 * - 2026-12-29 Chromite: binary attributes of a structure are the dialect's literal as in an array. An Oracle RAW, or a BLOB
 *   that was read, was shown and written to files as its characters (작업 1225, docs/chromite/oracle-new-types.md
 *   "객체 안의 이진 값").
 *
 * @author Serge Rider
 */
public abstract class JDBCComplexValueHandler extends JDBCAbstractValueHandler {

    private static final Log log = Log.getLog(JDBCComplexValueHandler.class);

    public static final String PROP_CATEGORY_COMPLEX = "Complex";

    // Characters that make a date or time element's text read as more than one element or as a string
    private static final String ELEMENT_DELIMITERS = ",'{}[]()"; //$NON-NLS-1$

    /**
     * The format of an element's text (an array element, a structure attribute) inside the text of its array or structure
     * shown in {@code format}.
     * <p>
     * The display text (UI) is made for a value standing alone: a number has the locale's grouping and decimal separators,
     * which inside an array or structure read as the separator between elements ({@code {100,000}}), and loses trailing
     * zeros ({@code 1.50} as {@code 1.5}). An element is written with the text its value is edited with (EDIT), which the
     * value panel and the array and structure dialog show for it: a number as plain digits with its scale, a date or time
     * in the display format, no SQL literal syntax. A nested array or structure keeps the format, so its own elements
     * follow this rule again. The edit text (EDIT) and the SQL text (NATIVE) keep their format.
     */
    @NotNull
    public static DBDDisplayFormat getElementFormat(@NotNull DBDDisplayFormat format, @Nullable Object element) {
        return format == DBDDisplayFormat.UI && !(element instanceof DBDComplexValue) ? DBDDisplayFormat.EDIT : format;
    }

    /**
     * An element of an array or an attribute of a structure as the driver takes it.
     *
     * @throws DBCException a LOB whose contents were read: the driver's LOB was given back then, and the driver takes no text
     *     or bytes in its place
     */
    @Nullable
    public static Object getDriverValue(@Nullable Object element) throws DBCException {
        if (!(element instanceof DBDValue value)) {
            return element;
        }
        Object rawValue = value.getRawValue();
        if (rawValue == null && value instanceof JDBCContentLOB && !value.isNull()) {
            throw new DBCException("A CLOB or BLOB inside an object or a collection can't be sent to the database");
        }
        return rawValue;
    }

    /**
     * The text of a non-NULL element in the display text (UI) of a generic array or structure, which, unlike a
     * PostgreSQL array or composite, has no text form of its database: the element's text in its
     * {@link #getElementFormat format}, quoted where it could be read as more than one element or as NULL. A number, a
     * boolean and a nested array or structure (inside its own brackets) are written as they are, a date or time too unless
     * its display format has a comma, quote or bracket; other text is quoted, its quotes doubled ({@code 'a,b'},
     * {@code 'O''Brien'}). Bytes in memory are the dialect's binary literal: those that can't be shown as characters would be
     * lost in a file.
     */
    @NotNull
    public static String getElementDisplayString(
        @NotNull DBDValueHandler handler,
        @NotNull DBSTypedObject type,
        @NotNull Object element,
        @NotNull DBDDisplayFormat format
    ) {
        if (element instanceof JDBCContentBytes || element instanceof JDBCContentLOB lob
            && lob.getLoadedContents() instanceof DBDContentCached cached && cached.getCachedValue() instanceof byte[]
        ) {
            return handler.getValueDisplayString(type, element, DBDDisplayFormat.NATIVE);
        }
        String text = handler.getValueDisplayString(type, element, getElementFormat(format, element));
        if (element instanceof DBDComplexValue) {
            return text;
        }
        switch (type.getDataKind()) {
            case NUMERIC, BOOLEAN -> {
                return text;
            }
            case DATETIME -> {
                if (text.chars().noneMatch(c -> ELEMENT_DELIMITERS.indexOf(c) >= 0)) {
                    return text;
                }
            }
            default -> {
                // Quoted below
            }
        }
        return '\'' + text.replace("'", "''") + '\''; //$NON-NLS-1$ //$NON-NLS-2$
    }

    @Override
    protected Object fetchColumnValue(
        @NotNull DBCSession session,
        @NotNull JDBCResultSet resultSet,
        @NotNull DBSTypedObject type,
        int index
    ) throws DBCException, SQLException {
        Object value = resultSet.getObject(index);
        return getValueFromObject(session, type, value, false, false);
    }

    @Override
    protected void bindParameter(
        @NotNull JDBCSession session,
        @NotNull JDBCPreparedStatement statement,
        @NotNull DBSTypedObject paramType,
        int paramIndex,
        @Nullable Object value
    ) throws DBCException, SQLException {
        throw new DBCException("Unsupported value type: " + value);
    }

}