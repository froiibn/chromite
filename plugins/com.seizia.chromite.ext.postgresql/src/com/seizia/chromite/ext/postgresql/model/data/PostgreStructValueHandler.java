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
package com.seizia.chromite.ext.postgresql.model.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.ext.postgresql.PostgreValueParser;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.ext.postgresql.model.PostgreDataType;
import com.seizia.chromite.ext.postgresql.model.PostgreDataTypeAttribute;
import com.seizia.chromite.ext.postgresql.model.PostgreDatabase;
import com.seizia.chromite.ext.postgresql.model.PostgreSchemaMyTemp;
import com.seizia.chromite.ext.postgresql.model.PostgreTableColumn;
import com.seizia.chromite.ext.postgresql.model.PostgreTypeType;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDComposite;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionSource;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.exec.SessionSavepoints;
import com.seizia.chromite.model.exec.SessionStatementGuard;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCStructImpl;
import com.seizia.chromite.model.impl.jdbc.data.JDBCComposite;
import com.seizia.chromite.model.impl.jdbc.data.JDBCCompositeDynamic;
import com.seizia.chromite.model.impl.jdbc.data.JDBCCompositeStatic;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCStructValueHandler;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCColumnMetaData;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCTransactionSavepoint;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLQueryType;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Struct;
import java.sql.Types;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.WeakHashMap;
import javax.sql.rowset.RowSetMetaDataImpl;

/**
 * PostgreStructValueHandler
 *
 * 설계: a composite has one text form, written by {@link #getValueDisplayString} in the NATIVE format: each attribute
 * through its own value handler, quoted and escaped as the server writes composite fields. Generate SQL, Copy As SQL
 * and the parameter of a saved row all use it, so a saved row holds what the generated SQL would write. The grid text (UI)
 * and the edit text (EDIT) are quoted the same way, each attribute in the text {@link PostgreArrayValueHandler#getElementText}
 * gives: in the grid the text it is edited with, in the edit text the server's text, which is read back to the same
 * attribute values when one attribute is changed.
 * Composite text is split into attributes by the server's record rules ({@link PostgreValueParser#parseRecordFields}),
 * which keep every character of a member, CR included.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: a saved composite is bound as that text; it was bound as CSV text of the attribute values'
 *   {@code toString}, which wrote arrays unquoted (a text array failed, malformed array literal) and numerics as
 *   doubles. A backslash in a quoted attribute is doubled; it was lost. Numerics are read exactly by
 *   {@link PostgreValueParser}, also in anonymous records (defect 434, docs/chromite/swing-value-editors.md).
 * - 2026-12-19 Chromite: the grid text writes dates and times in the display format and quotes members as the SQL text
 *   does; it had the SQL text of each member unquoted ('2020-05-17', a comma in a text member read as a separator)
 *   (defect 457, docs/chromite/swing-value-editors.md).
 * - 2026-12-19 Chromite: the edit text (value panel, F2, a nested composite in the array and structure dialog) quotes
 *   members and writes dates and times in the server's form; it had each member's SQL text unquoted, so a text member
 *   with a comma, quote, parenthesis or backslash was split or lost its characters when the text was read back, and
 *   dates and times were in SQL quotes. It also quotes a member with a line break, which ended the text when it was
 *   read back (defect 459, docs/chromite/swing-value-editors.md).
 * - 2026-12-19 Chromite: composite text (read values, anonymous records, the edit text) is split by
 *   {@link PostgreValueParser#parseRecordFields}; it was read as a CSV line, which turned CR LF and a lone CR in a
 *   member into LF, so saving after changing another member changed that member too (defect 465,
 *   docs/chromite/swing-value-editors.md).
 * - 2026-12-26 Chromite: the attribute names of an anonymous record are read inside a savepoint also in auto-commit when the
 *   user began a transaction there: a query that can't be wrapped (a function that returns a record, two columns of the same
 *   name) aborted it. Once for each record column of a read, not for each value (task 759, docs/chromite/transactions.md).
 * - 2026-12-27 Chromite: the attribute names of an anonymous record are not read in an open transaction on a server without
 *   savepoints: the savepoint itself aborted it (task 764, docs/chromite/transactions.md).
 * - 2026-12-27 Chromite: the lookup keeps the connection while its savepoint is set: a statement that the user ran in the
 *   same session meanwhile was undone with a failed lookup (task 799, docs/chromite/transactions.md).
 * - 2026-12-28 Chromite: a composite of another kind (as a ClickHouse tuple) is refused. No parameter was set for it, so a batch
 *   stored the value of the row before (task 947, docs/chromite/swing-data-transfer.md "읽지 못한 값이 앞 행의 값이 되던 것").
 * - 2026-12-29 Chromite: a member with white space is quoted in every format, as the server's text has it: {@code (5,"b c")}
 *   (task 1199, docs/chromite/swing-data-transfer.md "글자 열에 넣는 배열과 복합 값").
 * - 2026-12-29 Chromite: 서버의 이름은 따옴표로 싸인 것처럼 보여도 다시 쌈. 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 */
public class PostgreStructValueHandler extends JDBCStructValueHandler {
    private static final Log log = Log.getLog(PostgreStructValueHandler.class);
    public static final PostgreStructValueHandler INSTANCE = new PostgreStructValueHandler();
    private static final String RECORD_QUERY_ALIAS = "chromite_record_query";
    private final Set<DBSTypedObject> unresolvedColumns = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private final Map<JDBCColumnMetaData, String[]> dynamicAttributeNames = Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<JDBCColumnMetaData, RowSetMetaDataImpl> recordAttributeMetadata = Collections.synchronizedMap(new WeakHashMap<>());

    @Override
    protected void bindParameter(
        @NotNull JDBCSession session,
        @NotNull JDBCPreparedStatement statement,
        @NotNull DBSTypedObject paramType,
        int paramIndex,
        @Nullable Object value)
        throws DBCException, SQLException
    {
        if (value == null) {
            statement.setNull(paramIndex, Types.STRUCT);
        } else if (value instanceof DBDComposite struct) {
            if (struct.isNull()) {
                statement.setNull(paramIndex, Types.STRUCT);
            } else if (struct instanceof JDBCComposite) {
                // The composite's text as Generate SQL writes it: each attribute in its own type's form
                statement.setObject(paramIndex, PostgreArrayValueHandler.getServerText(paramType, this, struct), Types.OTHER);
            } else {
                throw DBValueFormatting.getNotBoundError(value, paramType);
            }
        } else {
            throw new DBCException("Struct parameter type '" + value.getClass().getName() + "' not supported");
        }
    }

    @Override
    public Object getValueFromObject(
        @NotNull DBCSession session,
        @NotNull DBSTypedObject type,
        @Nullable Object object,
        boolean copy,
        boolean validateValue
    ) throws DBCException {
        if (PostgreConstants.TYPE_RECORD.equals(type.getTypeName())) {
            // Anonymous records have no registered attributes to resolve through pg_type.
            return convertToDynamicStruct(session, type, object, copy);
        }
        if (type instanceof JDBCColumnMetaData && unresolvedColumns.contains(type)) {
            return convertToDynamicStruct(session, type, object, copy);
        }
        PostgreDataSource dataSource = (PostgreDataSource) session.getDataSource();
        PostgreDataType structType = PostgreUtils.findDataType(session, dataSource, type);
        if (structType == null) {
            if (type instanceof JDBCColumnMetaData) {
                // A temporary row type is invisible to the metadata connection. Retry for new result sets,
                // but do not repeat the failed lookup for every row of this result set.
                unresolvedColumns.add(type);
            }
            if (!(type instanceof JDBCColumnMetaData)) {
                log.debug("Can't resolve struct type '" + type.getTypeName() + "'");
            }
            return type instanceof JDBCColumnMetaData || PostgreConstants.TYPE_RECORD.equals(type.getTypeName())
                ? convertToDynamicStruct(session, type, object, copy) : object;
        }
        if (structType.getTypeType() == PostgreTypeType.d) {
            // Domains are just wrappers around underlying type.
            structType = structType.getBaseType(session.getProgressMonitor());
        }
        if (structType == null || structType.getTypeID() != Types.STRUCT) {
            // The resolved table attribute may be a fallback type for a temporary row type.
            return type instanceof JDBCColumnMetaData || PostgreConstants.TYPE_RECORD.equals(type.getTypeName())
                ? convertToDynamicStruct(session, type, object, copy) : object;
        }
        try {
            if (object == null) {
                return new JDBCCompositeStatic(session, structType, null);
            } else if (object instanceof JDBCCompositeStatic jdbcCompositeStatic) {
                return copy ? jdbcCompositeStatic.cloneValue(session.getProgressMonitor()) : object;
            } else {
                Object value;
                boolean isPgObject = PostgreUtils.isPgObject(dataSource, object);
                if (isPgObject) {
                    value = PostgreUtils.extractPGObjectValue(object, dataSource);
                } else {
                    value = object.toString();
                }
                return convertStringToStruct(session, structType, CommonUtils.toString(value));
            }
        } catch (DBException e) {
            throw new DBCException("Error converting string to composite type", e, session.getExecutionContext());
        }
    }

    @Nullable
    private Object convertToDynamicStruct(
        @NotNull DBCSession session,
        @NotNull DBSTypedObject type,
        @Nullable Object object,
        boolean copy
    ) throws DBCException {
        boolean anonymousRecord = PostgreConstants.TYPE_RECORD.equals(type.getTypeName());
        if (!anonymousRecord
            && (!(type instanceof JDBCColumnMetaData column)
                || column.getTypeID() != Types.STRUCT
                || !(session instanceof JDBCSession))) {
            return object;
        }
        if (object == null) {
            return null;
        }
        if (object instanceof JDBCComposite composite) {
            return copy ? composite.cloneValue(session.getProgressMonitor()) : composite;
        }
        try {
            if (object instanceof Struct struct) {
                int attributeCount = struct.getAttributes().length;
                String[] names = anonymousRecord ? null : getDynamicAttributeNames(session, type, attributeCount);
                ResultSetMetaData metaData = anonymousRecord ? getRecordMetadata(session, type, attributeCount) : null;
                return !anonymousRecord && names == null ? object : new PostgreDynamicComposite(session, struct, names, metaData);
            }
            PostgreDataSource dataSource = (PostgreDataSource) session.getDataSource();
            Object value = object instanceof String ? object : PostgreUtils.extractPGObjectValue(object, dataSource);
            if (!(value instanceof String string) || !string.startsWith("(") || !string.endsWith(")")) {
                return object;
            }
            String[] attributes = PostgreValueParser.parseRecordFields(string.substring(1, string.length() - 1));
            String[] names = anonymousRecord ? null : getDynamicAttributeNames(session, type, attributes.length);
            ResultSetMetaData metaData = anonymousRecord ? getRecordMetadata(session, type, attributes.length) : null;
            if (!anonymousRecord && names == null) {
                return object;
            }
            Struct struct = new JDBCStructImpl(type.getTypeName(), attributes, string);
            return new PostgreDynamicComposite(session, struct, names, metaData);
        } catch (DBCException | SQLException e) {
            // Preserve the original value if a row cannot be parsed without its database type.
            return object;
        }
    }

    @Nullable
    private String[] getDynamicAttributeNames(@NotNull DBCSession session, @NotNull DBSTypedObject type, int attributeCount) {
        if (!(type instanceof JDBCColumnMetaData column) || !(session instanceof JDBCSession jdbcSession)) {
            return null;
        }
        String[] names = dynamicAttributeNames.get(column);
        if (names == null) {
            names = loadTemporaryTypeAttributeNames(jdbcSession, type.getTypeName(), column.getCatalogName());
            dynamicAttributeNames.put(column, names);
        }
        return names.length > 0 && names.length == attributeCount ? names : null;
    }

    @Nullable
    private ResultSetMetaData getRecordMetadata(@NotNull DBCSession session, @NotNull DBSTypedObject type, int attributeCount) {
        if (!(type instanceof JDBCColumnMetaData column) || !(session instanceof JDBCSession jdbcSession)) {
            return null;
        }
        RowSetMetaDataImpl metaData = recordAttributeMetadata.get(column);
        if (metaData == null) {
            metaData = describeAnonymousRecordAttributes(jdbcSession, column);
            recordAttributeMetadata.put(column, metaData);
        }
        try {
            return metaData.getColumnCount() == attributeCount ? metaData : null;
        } catch (SQLException e) {
            return null;
        }
    }

    /**
     * Whether a failed lookup would abort a transaction: in manual commit there always is one, that of the read.
     */
    private static boolean isTransactionOpen(@NotNull JDBCSession session) {
        try {
            return !session.getAutoCommit() || QMUtils.isAutoCommitTransactionOpen(session.getExecutionContext());
        } catch (SQLException | DBCException e) {
            return true;
        }
    }

    @NotNull
    private static RowSetMetaDataImpl describeAnonymousRecordAttributes(@NotNull JDBCSession session, @NotNull JDBCColumnMetaData column) {
        RowSetMetaDataImpl snapshot = new RowSetMetaDataImpl();
        DBCExecutionSource source = column.getSource();
        if (source == null || !(source.getSourceDescriptor() instanceof SQLQuery query)
            || query.getType() != SQLQueryType.SELECT || !CommonUtils.isEmpty(query.getParameters())
            || !SessionSavepoints.isSupported(session.getDataSource()) && isTransactionOpen(session)) {
            return snapshot;
        }
        String sql = query.getText().stripTrailing();
        if (sql.endsWith(";")) {
            sql = sql.substring(0, sql.length() - 1);
        }
        String alias = DBUtils.getQuotedIdentifier(session.getDataSource(), RECORD_QUERY_ALIAS);
        String columnName = session.getDataSource().getSQLDialect().getQuotedObjectName(column.getLabel());
        String metadataQuery = "SELECT (" + alias + "." + columnName + ").* FROM (" + sql + ") " + alias;
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(session.getExecutionContext());
        try (SessionStatementGuard guard = SessionStatementGuard.beginInAutoCommit(session);
             DBCTransactionManager.ConnectionHold hold = txnManager == null || session.getAutoCommit() ? null : txnManager.holdConnection(session);
             JDBCTransactionSavepoint savepoint = new JDBCTransactionSavepoint(session)) {
            try (JDBCPreparedStatement statement = session.prepareStatement(metadataQuery)) {
                // pgjdbc describes this SELECT without executing it or fetching any rows.
                ResultSetMetaData metaData = statement.getMetaData();
                guard.succeeded();
                if (metaData == null) {
                    return snapshot;
                }
                int count = metaData.getColumnCount();
                snapshot.setColumnCount(count);
                for (int i = 1; i <= count; i++) {
                    snapshot.setColumnName(i, metaData.getColumnName(i));
                    snapshot.setColumnTypeName(i, metaData.getColumnTypeName(i));
                    snapshot.setColumnType(i, metaData.getColumnType(i));
                    snapshot.setColumnDisplaySize(i, Math.max(0, metaData.getColumnDisplaySize(i)));
                    snapshot.setPrecision(i, Math.max(0, metaData.getPrecision(i)));
                    snapshot.setScale(i, Math.max(0, metaData.getScale(i)));
                    snapshot.setNullable(i, metaData.isNullable(i));
                }
                return snapshot;
            } catch (SQLException e) {
                try {
                    savepoint.rollback();
                } catch (SQLException rollbackError) {
                    log.error("Can't restore transaction after record metadata lookup", rollbackError);
                }
                // Some SELECTs cannot be wrapped; retain the synthetic names for their records.
                return new RowSetMetaDataImpl();
            }
        } catch (SQLException | DBCException e) {
            // Skip the lookup if a savepoint cannot be created in a manual transaction, or the user stopped the read.
            return new RowSetMetaDataImpl();
        }
    }

    @NotNull
    private static String[] loadTemporaryTypeAttributeNames(
        @NotNull JDBCSession session,
        @NotNull String typeName,
        @Nullable String catalogName
    ) {
        String[] identifiers = SQLUtils.splitFullIdentifier(
            typeName, ".", session.getDataSource().getSQLDialect().getIdentifierQuoteStrings(), false);
        String name = identifiers.length == 0 ? typeName : identifiers[identifiers.length - 1];
        PostgreDataSource dataSource = (PostgreDataSource) session.getDataSource();
        PostgreDatabase database = dataSource.getDatabase(catalogName);
        if (database == null && session.getExecutionContext().getOwnerInstance() instanceof PostgreDatabase owner) {
            database = owner;
        }
        if (database == null) {
            return new String[0];
        }
        try {
            PostgreSchemaMyTemp schema = new PostgreSchemaMyTemp(session, database);
            if (identifiers.length > 1
                && !schema.getName().equals(identifiers[identifiers.length - 2])
                && !PostgreConstants.TEMP_SCHEMA_NAME.equals(identifiers[identifiers.length - 2])) {
                return new String[0];
            }
            List<PostgreTableColumn> attributes = schema.readTableColumns(session, name);
            return attributes.stream().map(PostgreTableColumn::getName).toArray(String[]::new);
        } catch (SQLException | DBException e) {
            // Leave the original value intact when the temporary row type is not accessible.
        }
        return new String[0];
    }

    private static final class PostgreDynamicComposite extends JDBCCompositeDynamic {
        private final String rowString;

        private PostgreDynamicComposite(
            @NotNull DBCSession session,
            @NotNull Struct struct,
            @Nullable String[] names,
            @Nullable ResultSetMetaData metaData
        )
                throws DBCException {
            super(session, struct, metaData, names);
            rowString = struct.toString();
            if (metaData != null) {
                for (int i = 0; i < values.length; i++) {
                    if (values[i] instanceof String string && !attributes[i].getDataKind().isComplex()) {
                        try {
                            values[i] = PostgreValueParser.convertStringToValue(session, attributes[i], string);
                        } catch (DBCException | RuntimeException e) {
                            // Preserve a member's textual value if its type cannot be converted.
                        }
                    }
                }
            }
        }

        private PostgreDynamicComposite(@NotNull PostgreDynamicComposite source, @NotNull DBRProgressMonitor monitor)
                throws DBCException {
            super(source, monitor);
            rowString = source.rowString;
            modified = source.modified;
        }

        @NotNull
        @Override
        public PostgreDynamicComposite cloneValue(@NotNull DBRProgressMonitor monitor) throws DBCException {
            return new PostgreDynamicComposite(this, monitor);
        }

        @NotNull
        @Override
        public String getStringRepresentation() {
            return modified ? INSTANCE.getValueDisplayString(getDataType(), this, DBDDisplayFormat.NATIVE) : rowString;
        }
    }

    @NotNull
    @Override
    public synchronized String getValueDisplayString(
        @NotNull DBSTypedObject column,
        @Nullable Object value,
        @NotNull DBDDisplayFormat format
    ) {
        if (!DBUtils.isNullValue(value) && value instanceof JDBCComposite composite) {
            final StringJoiner output = new StringJoiner(",", "(", ")");

            for (DBSAttributeBase attribute : composite.getAttributes()) {
                final DBDValueHandler handler = DBUtils.findValueHandler(composite.getDataType().getDataSource(), attribute);
                final Object item = composite.getAttributeValue(attribute);
                final String member = getStructMemberDisplayString(attribute, handler, item, format);

                output.add(member);
            }

            return output.toString();
        }

        return super.getValueDisplayString(column, value, format);
    }

    @NotNull
    private static String getStructMemberDisplayString(
        @NotNull DBSTypedObject type,
        @NotNull DBDValueHandler handler,
        @Nullable Object value,
        @NotNull DBDDisplayFormat format) {
        if (DBUtils.isNullValue(value)) {
            return "";
        }

        // The grid text of a member is the text it is edited with, not its SQL text, which puts dates and times in quotes
        // ('2020-05-17'). The edit text is read back member by member: a date or time is in the server's form, which has
        // every fraction digit of a time
        final String string = PostgreArrayValueHandler.getElementText(type, handler, value, format);

        // Every text is quoted as the server quotes it, or a comma in a member reads as the separator between members
        if (isQuotingRequired(string)) {
            // Inside quotes a backslash escapes the next character: doubled as the server writes it, or it is lost
            return '"' + string.replace("\\", "\\\\").replace("\"", "\"\"") + '"';
        }

        return string;
    }

    /**
     * @see <a href="https://www.postgresql.org/docs/current/rowtypes.html#ROWTYPES-IO-SYNTAX">8.16.6. Composite Type Input and Output Syntax</a>
     */
    private static boolean isQuotingRequired(@NotNull String value) {
        if (value.isEmpty()) {
            return true;
        }

        for (int index = 0; index < value.length(); index++) {
            switch (value.charAt(index)) {
                case '(':
                case ')':
                case '"':
                case ',':
                case '\\':
                // White space needs no quotes to be read back, but a text column gets this text, and the server's has them
                case ' ':
                case '\t':
                case '\n':
                case '\u000B':
                case '\f':
                case '\r':
                    return true;
                default:
                    break;
            }
        }

        return false;
    }

    private JDBCCompositeStatic convertStringToStruct(@NotNull DBCSession session, @NotNull PostgreDataType compType, @NotNull String value) throws DBException {
        if (value.startsWith("(") && value.endsWith(")")) {
            value = value.substring(1, value.length() - 1);
        }
        final Collection<PostgreDataTypeAttribute> attributes = compType.getAttributes(session.getProgressMonitor());
        if (attributes == null) {
            throw new DBException("Composite type '" + compType.getTypeName() + "' has no attributes");
        }
        String[] parsedValues = PostgreValueParser.parseRecordFields(value);
        if (parsedValues.length != attributes.size()) {
            log.debug("Number of attributes (" + attributes.size() + ") doesn't match actual number of parsed strings (" + parsedValues.length + ")");
        }
        Object[] attrValues = new Object[attributes.size()];

        Iterator<PostgreDataTypeAttribute> attrIter = attributes.iterator();
        for (int i = 0; i < parsedValues.length && attrIter.hasNext(); i++) {
            final PostgreDataTypeAttribute itemAttr = attrIter.next();
            attrValues[i] = PostgreValueParser.convertStringToValue(session, itemAttr, parsedValues[i]);
        }

        Struct contents = new JDBCStructImpl(compType.getTypeName(), attrValues, value);
        return new JDBCCompositeStatic(session, compType, contents);
    }

}
