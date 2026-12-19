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
package com.seizia.chromite.ext.clickhouse.model.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.clickhouse.ClickhouseConstants;
import com.seizia.chromite.ext.clickhouse.ClickhouseTypeParser;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDValue;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.impl.jdbc.data.JDBCComposite;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCStructValueHandler;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.utils.ArrayUtils;

import java.util.StringJoiner;

/**
 * ClickHouse Tuple value handler.
 *
 * 설계: a tuple is written as ClickHouse writes it ({@code (1,'a,b',[1,2])}), its elements as the elements of an array
 * ({@link ClickhouseArrayValueHandler#getCompositeMemberDisplayString}). That text is also a tuple literal of ClickHouse SQL,
 * except for a tuple of one element or none, whose SQL text (NATIVE) is the {@code tuple(..)} call: {@code (1)} is the number.
 * A tuple is not made of text: the drivers give a tuple as its elements' values, and how a driver binds a tuple made of
 * text can't be checked without a server (the same reason as for map text in {@link ClickhouseArrayValueHandler}).
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: a tuple was written as Java text in every format ({1:1234, 2:a,b}), which is no SQL
 *   (defect 474, docs/chromite/swing-value-editors.md).
 * - 2026-12-19 Chromite: tuple text is refused with a DBCException; the type parser read it as JSON and failed with an
 *   unchecked exception (JsonSyntaxException, ArrayIndexOutOfBoundsException) (defect 495, docs/chromite/swing-value-editors.md).
 */
public class ClickhouseStructValueHandler extends JDBCStructValueHandler {
    
    public static final ClickhouseStructValueHandler INSTANCE = new ClickhouseStructValueHandler();

    private static final Log log = Log.getLog(ClickhouseStructValueHandler.class);

    private static final String TUPLE_PREFIX = "(";
    private static final String TUPLE_FUNCTION_PREFIX = "tuple(";
    private static final String TUPLE_SUFFIX = ")";

    @Override
    public Object getValueFromObject(@NotNull DBCSession session, @NotNull DBSTypedObject type, @Nullable Object object, boolean copy, boolean validateValue) throws DBCException {
        if (object instanceof DBDValue) {
            return object;
        }

        final String typeName = type.getFullTypeName();

        if (object instanceof String && typeName.startsWith(ClickhouseConstants.DATA_TYPE_TUPLE)) {
            // A tuple is read from its elements' values (ClickhouseTypeParser.makeValue); a tuple made of text (a filter
            // value, an imported CSV field) would be bound in a way no server has been checked to take
            throw new DBCException("ClickHouse Tuple values can't be made from text");
        }
        if (typeName.startsWith("Tuple") || typeName.startsWith("Map")) {
            try {
                return ClickhouseTypeParser.makeValue(session, typeName, object);
            } catch (DBException e) {
                log.debug("Can't parse data type: " + typeName, e);
            }
        }

        return super.getValueFromObject(session, type, object, copy, validateValue);
    }

    @NotNull
    @Override
    public String getValueDisplayString(@NotNull DBSTypedObject column, Object value, @NotNull DBDDisplayFormat format) {
        if (value instanceof ClickhouseTupleValue tuple && !tuple.isNull()) {
            try {
                return getTupleDisplayString(tuple, format);
            } catch (DBCException e) {
                log.debug("Can't read tuple element", e);
            }
        }
        if (value instanceof JDBCComposite) {
            Object[] values = ((JDBCComposite) value).getValues();
            if (!ArrayUtils.isEmpty(values)) {
                return DBValueFormatting.getDefaultValueDisplayString(values, format);
            }
        }
        return super.getValueDisplayString(column, value, format);
    }

    @NotNull
    private static String getTupleDisplayString(@NotNull ClickhouseTupleValue tuple, @NotNull DBDDisplayFormat format) throws DBCException {
        final DBSAttributeBase[] attributes = tuple.getAttributes();
        final StringJoiner output = new StringJoiner(
            ClickhouseArrayValueHandler.ARRAY_DELIMITER,
            format == DBDDisplayFormat.NATIVE && attributes.length < 2 ? TUPLE_FUNCTION_PREFIX : TUPLE_PREFIX,
            TUPLE_SUFFIX
        );
        for (DBSAttributeBase attribute : attributes) {
            output.add(ClickhouseArrayValueHandler.getCompositeMemberDisplayString(tuple, attribute, format));
        }
        return output.toString();
    }
}
