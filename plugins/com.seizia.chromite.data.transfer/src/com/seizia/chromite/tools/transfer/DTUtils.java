/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.tools.transfer;

import org.eclipse.core.runtime.IAdaptable;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.data.*;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.impl.AbstractExecutionSource;
import com.seizia.chromite.model.preferences.DBPPropertyDescriptor;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.DBRRunnableContext;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLQueryContainer;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.sql.exec.SQLQueryRecovery;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.task.DBTTask;
import com.seizia.chromite.model.task.DBTTaskInfoCollector;
import com.seizia.chromite.tools.transfer.database.CopiedRowSecurity;
import com.seizia.chromite.tools.transfer.database.DatabaseTransferConsumer;
import com.seizia.chromite.tools.transfer.database.SavedTransferQuery;
import com.seizia.chromite.tools.transfer.internal.DTMessages;
import com.seizia.chromite.tools.transfer.registry.DataTransferProcessorDescriptor;
import com.seizia.chromite.tools.transfer.serialize.DTObjectSerializer;
import com.seizia.chromite.tools.transfer.serialize.SerializerContext;
import com.seizia.chromite.tools.transfer.serialize.SerializerRegistry;
import com.seizia.chromite.tools.transfer.stream.StreamTransferConsumer;
import org.jkiss.utils.CommonUtils;

import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Data transfer utils
 *
 * 변경 이력:
 * - 2026-11-12 Chromite: 쿼리의 메타데이터를 읽으려고 쿼리를 실행할 때({@link #getAttributes}), 연결이 끊기면 읽기만 하는 쿼리만 다시
 *   실행한다({@code SQLQueryRecovery.canReadAgain}, 앱 변경 #86, docs/chromite/transactions.md "연결이 끊긴 쿼리")
 * - 2026-12-26 Chromite: 그 실행이 실패해도 결과 창의 열린 트랜잭션이 중단되지 않게 저장점을 둠 (작업 759, docs/chromite/transactions.md "앱이 보낸 문장의 실패")
 * - 2026-12-28 Chromite: 전송의 결과에 적는, 옮기지 못한 것의 글({@link #describeLosses})에 오류라 NULL로 쓴 칸을 더함 (작업 1026, docs/chromite/swing-saved-filters-virtual-columns.md "식의 결과")
 * - 2026-12-29 Chromite: {@link #makeLeafAttributeBindings}가 드라이버가 테이블을 알리지 않는 열도 이을 수 있음 (작업 1169, docs/chromite/swing-data-transfer.md "SQL 내보내기가 빼는 열")
 * - 2026-12-29 Chromite: {@link #describeLosses}에 결과 표가 읽지 않은 값을 더함 (작업 1190, docs/chromite/swing-data-transfer.md "읽지 않은 값")
 * - 2026-12-29 Chromite: 그 글({@link #describeUnreadCells})을 표 메뉴의 CSV·Excel 내보내기도 씀 (작업 1197, docs/chromite/swing-data-transfer.md "읽지 않은 값")
 * - 2026-12-29 Chromite: {@link #getAttributes}는 첫 행의 값이 다른 형식이어도 테이블 열에 이음 (작업 1004, docs/chromite/sqlite-untyped-columns.md "쿼리 결과의 새 열")
 * - 2026-12-29 Chromite: {@link #getAttributes}는 저장된 쿼리의 열을 저장된 DB에서 읽음 (작업 1241, docs/chromite/swing-data-transfer.md "저장된 쿼리가 읽는 DB")
 * - 2026-12-29 Chromite: 서버의 이름은 따옴표로 싸인 것처럼 보여도 다시 쌈. 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2026-12-29 Chromite: {@link #describeLosses}에 넣은 번호에 뒤처진 카운터를 더함 (작업 1275, docs/chromite/swing-data-transfer.md "번호를 매기는 카운터")
 * - 2026-12-29 Chromite: {@link #describeLosses}에 저장한 작업이 옮기지 않은 원본 열을 더함 (작업 1256, docs/chromite/swing-data-transfer.md "저장한 작업이 모르는 열")
 * - 2026-12-30 Chromite: {@link #describeLosses}에 비우고 행을 넣지 않은 테이블을 더함 (작업 1311, docs/chromite/swing-data-transfer.md "행이 없는 원본과 비우기")
 * - 2027-01-02 Chromite: {@link #describeLosses}에 원본의 행 보안을 더함 (작업 1399, docs/chromite/swing-data-transfer.md "행 보안이 있는 테이블의 복사")
 */
public class DTUtils {

    private static final Log log = Log.getLog(DTUtils.class);
    private static final int MAX_SAMPLE_ROWS = 1000;

    public static void addSummary(StringBuilder summary, String option, Object value) {
        summary.append("\t").append(option).append(": ").append(value).append("\n");
    }

    public static void addSummary(StringBuilder summary, String option, boolean value) {
        summary.append("\t").append(option).append(": ").append(value ? "Yes" : "No").append("\n");
    }

    public static void addSummary(StringBuilder summary, DataTransferProcessorDescriptor processor, Map<?, ?> props) {
        summary.append(NLS.bind(DTMessages.data_transfer_summary_title, processor.getName())).append(":\n");
        for (DBPPropertyDescriptor prop : processor.getProperties()) {
            Object propValue = props.get(prop.getId());
            if (propValue == null) {
                propValue = prop.getDefaultValue();
            }
            if (propValue != null) {
                addSummary(summary, prop.getDisplayName(), propValue);
            }
        }
    }

    /**
     * Retrieves the name of a table or equivalent object with a default fallback.
     *
     * @param dataSource   the data source associated with the object.
     * @param source       the object to retrieve the table name from (e.g., {@link DBSEntity}, {@link SQLQueryContainer}).
     * @param useShortName whether to return the short (quoted) name or the full name of the table.
     * @return the table name, or a default value if it cannot be resolved.
     */
    @NotNull
    public static String getTableName(
        @NotNull DBPDataSource dataSource,
        @NotNull DBPNamedObject source,
        boolean useShortName
    ) {
        return getTableName(dataSource, source, useShortName,
            useShortName ?
                DBUtils.getQuotedIdentifier(dataSource, source) :
                DBUtils.getObjectFullName(source, DBPEvaluationContext.DML));
    }

    /**
     * Retrieves the name of a table or equivalent object based on the provided source.
     *
     * @param dataSource   the data source associated with the object.
     * @param source       the object to retrieve the table name from (e.g., {@link DBSEntity}, {@link SQLQueryContainer}).
     * @param useShortName whether to return the short (quoted) name or the full name of the table.
     * @param defaultValue the value to return if the table name cannot be determined.
     * @return the table name, or {@code defaultValue} if it cannot be resolved.
     */
    @NotNull
    public static String getTableName(
        @NotNull DBPDataSource dataSource,
        @NotNull DBPNamedObject source,
        boolean useShortName,
        @NotNull String defaultValue
    ) {
        if (source instanceof DBSEntity) {
            return useShortName ?
                DBUtils.getQuotedIdentifier((DBSObject) source) :
                DBUtils.getObjectFullName(source, DBPEvaluationContext.UI);
        } else {
            String tableName = null;
            if (source instanceof SQLQueryContainer queryContainer) {
                tableName = getTableNameFromQuery(dataSource, queryContainer, useShortName);
            } else if (source instanceof IAdaptable adaptable) {
                SQLQueryContainer queryContainer = adaptable.getAdapter(SQLQueryContainer.class);
                if (queryContainer != null) {
                    tableName = getTableNameFromQuery(dataSource, queryContainer, useShortName);
                }
            }
            if (tableName == null && source instanceof IAdaptable adaptable) {
                DBSDataContainer dataContainer = adaptable.getAdapter(DBSDataContainer.class);
                if (dataContainer instanceof DBSEntity) {
                    tableName = useShortName ?
                        DBUtils.getQuotedIdentifier(dataContainer) :
                        DBUtils.getObjectFullName(dataContainer, DBPEvaluationContext.UI);
                }
            }

            return tableName == null ? defaultValue : tableName;
        }
    }


    /**
     * Use this method for the export cases. E.g. if "table" used as a pattern
     * and you do not want to see all statement for query with JOINs etc. instead of clear table name.
     * Methods returns default value in this case.
     *
     * @param dataSource dataSource
     * @param queryContainer not nullable query container
     * @return table name founded in the query or {@code null}
     */
    @Nullable
    public static String getTableNameFromQueryContainer(DBPDataSource dataSource, @NotNull SQLQueryContainer queryContainer) {
        if (dataSource == null) {
            return null;
        }
        String nameFromQuery = DTUtils.getTableNameFromQuery(dataSource, queryContainer, true);
        if (CommonUtils.isEmpty(nameFromQuery)) {
            // Use default pattern name for this case, not the all statement
            return null;
        }
        return nameFromQuery;
    }

    public static String getTableNameFromQuery(DBPDataSource dataSource, SQLQueryContainer queryContainer, boolean shortName) {
        SQLScriptElement query = queryContainer.getQuery();
        if (query instanceof SQLQuery) {
            DBCEntityMetaData singleSource = ((SQLQuery) query).getEntityMetadata(true);
            if (singleSource != null) {
                SQLDialect dialect = dataSource.getSQLDialect();
                String entity = transformName(dialect, singleSource.getEntityName());
                if (shortName) {
                    return entity;
                }
                String schema = transformName(dialect, singleSource.getSchemaName());
                String catalog = transformName(dialect, singleSource.getCatalogName());
                String structSeparator = String.valueOf(dialect.getStructSeparator());
                StringBuilder nameBuilder = new StringBuilder();
                if (catalog != null) {
                    nameBuilder.append(catalog).append(structSeparator);
                }
                if (schema != null) {
                    nameBuilder.append(schema).append(structSeparator);
                }
                nameBuilder.append(entity);
                return nameBuilder.toString();
            }
        }
        return null;
    }

    /**
     * Return merged source entities names as one big target name for the export goals.
     *
     * @param queryContainer container which contains a query
     * @return string representation of entities names
     */
    @Nullable
    public static String getTargetContainersNameFromQuery(@NotNull SQLQueryContainer queryContainer) {
        SQLScriptElement query = queryContainer.getQuery();
        if (query instanceof SQLQuery) {
            List<String> selectEntitiesNames = ((SQLQuery) query).getAllSelectEntitiesNames();
            if (!CommonUtils.isEmpty(selectEntitiesNames)) {
                StringJoiner names = new StringJoiner("_");
                selectEntitiesNames.forEach(names::add);
                return names.toString();
            }
        }
        return null;
    }

    @Nullable
    private static String transformName(@NotNull SQLDialect dialect, @Nullable String name) {
        if (name == null) {
            return null;
        }
        if (dialect.isQuotedIdentifier(name)) {
            return name;
        }
        DBPIdentifierCase identifierCase = dialect.storesUnquotedCase();
        return identifierCase.transform(name);
    }

    public static void closeContents(@NotNull DBCResultSet resultSet, @NotNull DBDContent content) {
        if (ownsContents(resultSet)) {
            content.release();
        }
    }

    /**
     * The values of a local result set belong to whoever filled it (the result grid) and are used after the export.
     */
    public static boolean ownsContents(@NotNull DBCResultSet resultSet) {
        return resultSet.getFeature(DBCResultSet.FEATURE_NAME_LOCAL) == null;
    }

    @NotNull
    @SuppressWarnings("unchecked")
    public static <T extends DBSAttributeBase & DBSObject> List<T> getAttributes(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSDataContainer container,
        @NotNull Object controller
    ) throws DBException {
        final List<T> attributes = new ArrayList<>();
        if (container instanceof DBSEntity && !(container instanceof DBSDocumentContainer)) {
            for (DBSEntityAttribute attr : CommonUtils.safeList(((DBSEntity) container).getAttributes(monitor))) {
                if (DBUtils.isHiddenObject(attr)) {
                    continue;
                }
                attributes.add((T) attr);
            }
        } else {
            // Seems to be a dynamic query. Execute it to get metadata
            final DBCExecutionContext mainContext = container instanceof DBPContextProvider
                ? ((DBPContextProvider) container).getExecutionContext()
                : DBUtils.getDefaultContext(container, false);
            if (mainContext == null) {
                throw new DBCException("No execution context");
            }
            // A table of the same name in another database has other columns
            final DBCExecutionContext queryContext = container instanceof SavedTransferQuery query && !query.isMainSessionInPlace(monitor)
                ? query.openSession(monitor, "Read query meta data") : null;
            final DBCExecutionContext context = queryContext != null ? queryContext : mainContext;
            // Runs the query: after a lost connection only a query that only reads is run again
            boolean mayRepeat = SQLQueryRecovery.canReadAgain(container);
            try {
                DBExecUtils.tryExecuteRecover(monitor, context.getDataSource(), monitor1 -> {
                    final MetadataReceiver receiver = new MetadataReceiver(container);
                    try (DBCSession session = context.openSession(monitor1, DBCExecutionPurpose.META, "Read query meta data");
                         SessionStatementGuard guard = SessionStatementGuard.begin(session)) {
                        AbstractExecutionSource executionSource = new AbstractExecutionSource(
                            container,
                            session.getExecutionContext(),
                            controller
                        );
                        container.readData(executionSource, session, receiver, null, 0, 1, DBSDataContainer.FLAG_NONE, 1);
                        guard.succeeded();
                    } catch (DBException e) {
                        if (!mayRepeat) {
                            DBExecUtils.preventRecovery();
                        }
                        throw e;
                    }
                    if (receiver.attributes == null) {
                        throw new InvocationTargetException(new DBCException("Query does not contain any attributes"));
                    }
                    for (DBDAttributeBinding attr : receiver.attributes) {
                        if (DBUtils.isHiddenObject(attr)) {
                            continue;
                        }
                        attributes.add((T) attr);
                    }
                });
            } finally {
                if (queryContext != null) {
                    queryContext.close();
                }
            }
        }

        return attributes;
    }

    public static <OBJECT_CONTEXT, OBJECT_TYPE> Object deserializeObject(
        @NotNull DBRRunnableContext runnableContext,
        SerializerContext serializeContext,
        OBJECT_CONTEXT objectContext,
        @NotNull Map<String, Object> objectConfig
    ) throws DBCException {
        String typeID = CommonUtils.toString(objectConfig.get("type"));
        DTObjectSerializer<OBJECT_CONTEXT, OBJECT_TYPE> serializer = SerializerRegistry.getInstance().createSerializerByType(typeID);
        if (serializer == null) {
            return null;
        }
        Map<String, Object> location = JSONUtils.getObject(objectConfig, "location");
        try {
            return serializer.deserializeObject(runnableContext, serializeContext, objectContext, location);
        } catch (DBException e) {
            throw new RuntimeException(e);
        }
    }

    public static <OBJECT_CONTEXT, OBJECT_TYPE> Map<String, Object> serializeObject(
        DBRRunnableContext runnableContext,
        OBJECT_CONTEXT context,
        @NotNull OBJECT_TYPE object
    )  throws DBException {
        DTObjectSerializer<OBJECT_CONTEXT, OBJECT_TYPE> serializer = SerializerRegistry.getInstance().createSerializer(object);
        if (serializer == null) {
            return null;
        }
        Map<String, Object> state = new LinkedHashMap<>();

        Map<String, Object> location = new LinkedHashMap<>();
        serializer.serializeObject(runnableContext, context, object, location);
        state.put("type", SerializerRegistry.getInstance().getObjectType(object));
        state.put("location", location);

        return state;
    }

    public static void collectTaskInfo(
        DBTTask task,
        Map<String, Object> objectConfig,
        DBTTaskInfoCollector.TaskInformation information
    ) {

    }

    /**
     * Returns "bottom" level attributes out of resultset.
     * For regular resultsets it is the same as getAttributeBindings, for complex types it returns only leaf attributes.
     */
    @NotNull
    public static DBDAttributeBinding[] makeLeafAttributeBindings(@NotNull DBCSession session, @NotNull DBSDataContainer dataContainer, @NotNull DBCResultSet resultSet) throws DBCException {
        return makeLeafAttributeBindings(session, dataContainer, resultSet, false);
    }

    /**
     * @param unreportedColumns see {@link DBExecUtils#bindAttributes(DBCSession, DBSEntity, DBCResultSet, DBDAttributeBinding[], boolean, boolean)}
     */
    @NotNull
    public static DBDAttributeBinding[] makeLeafAttributeBindings(
        @NotNull DBCSession session,
        @NotNull DBSDataContainer dataContainer,
        @NotNull DBCResultSet resultSet,
        boolean unreportedColumns
    ) throws DBCException {
        return makeLeafAttributeBindings(session, dataContainer, resultSet, unreportedColumns, false);
    }

    @NotNull
    private static DBDAttributeBinding[] makeLeafAttributeBindings(
        @NotNull DBCSession session,
        @NotNull DBSDataContainer dataContainer,
        @NotNull DBCResultSet resultSet,
        boolean unreportedColumns,
        boolean valueTypedColumns
    ) throws DBCException {
        List<DBDAttributeBinding> metaColumns = new ArrayList<>();
        List<? extends DBCAttributeMetaData> attributes = resultSet.getMeta().getAttributes();
        boolean isDocumentAttribute = attributes.size() == 1 && attributes.get(0).getDataKind() == DBPDataKind.DOCUMENT;
        if (isDocumentAttribute) {
            bindDocumentAttribute(session, dataContainer, resultSet, attributes, metaColumns);
        }
        if (metaColumns.isEmpty()) {
            for (DBCAttributeMetaData attribute : attributes) {
                DBDAttributeBindingMeta columnBinding = DBUtils.getAttributeBinding(dataContainer, session, attribute);
                metaColumns.add(columnBinding);
            }
        }

        List<DBDAttributeBinding> result = new ArrayList<>(metaColumns.size());
        for (DBDAttributeBinding binding : metaColumns) {
            addLeafBindings(result, binding);
        }

        if (!isDocumentAttribute) {
            // For documents we do binding earlier
            try {
                DBExecUtils.bindAttributes(
                    session,
                    dataContainer instanceof DBSEntity entity ? entity : null,
                    resultSet,
                    metaColumns.toArray(new DBDAttributeBinding[0]),
                    unreportedColumns,
                    valueTypedColumns);
            } catch (Exception e) {
                log.debug("Error binding attributes", e);
            }
        }

        return DBUtils.injectAndFilterAttributeBindings(
            session.getDataSource(),
            dataContainer,
            result.toArray(new DBDAttributeBinding[0]),
            true);
    }

    private static void bindDocumentAttribute(
        @NotNull DBCSession session,
        @NotNull DBSDataContainer dataContainer,
        @NotNull DBCResultSet resultSet,
        List<? extends DBCAttributeMetaData> attributes,
        List<DBDAttributeBinding> metaColumns
    ) {
        DBCAttributeMetaData attributeMeta = attributes.get(0);
        DBDAttributeBindingMeta docBinding = DBUtils.getAttributeBinding(dataContainer, session, attributeMeta);
        try {
            List<Object[]> sampleRows = Collections.emptyList();
            if (resultSet instanceof DBCResultSetSampleProvider rssp) {
                session.getProgressMonitor().subTask("Read sample rows");
                sampleRows = rssp.getSampleRows(session, MAX_SAMPLE_ROWS);
            }
            session.getProgressMonitor().subTask("Discover attribute structure");
            docBinding.lateBinding(session, sampleRows);
        } catch (Exception e) {
            log.error("Document attribute '" + docBinding.getName() + "' binding error", e);
        }
        List<DBDAttributeBinding> nested = docBinding.getNestedBindings();
        if (!CommonUtils.isEmpty(nested)) {
            metaColumns.addAll(nested);
        } else {
            // No nested bindings. Try to get entity attributes
            try {
                DBSEntity docEntity = DBUtils.getEntityFromMetaData(session.getProgressMonitor(), session.getExecutionContext(), attributeMeta.getEntityMetaData());
                if (docEntity != null) {
                    Collection<? extends DBSEntityAttribute> entityAttrs = docEntity.getAttributes(session.getProgressMonitor());
                    if (!CommonUtils.isEmpty(entityAttrs)) {
                        for (DBSEntityAttribute ea : entityAttrs) {
                            metaColumns.add(new DBDAttributeBindingType(docBinding, ea, metaColumns.size()));
                        }
                    }
                }
            } catch (Exception e) {
                log.debug("Error getting attributes from document entity", e);
            }
        }
    }

    private static void addLeafBindings(List<DBDAttributeBinding> result, DBDAttributeBinding binding) {
        List<DBDAttributeBinding> nestedBindings = binding.getNestedBindings();
        if (CommonUtils.isEmpty(nestedBindings)) {
            result.add(binding);
        } else {
            for (DBDAttributeBinding nested : nestedBindings) {
                addLeafBindings(result, nested);
            }
        }
    }

    public static Path findProjectFile(@NotNull DBPProject project, @NotNull String filePath) {
        Path file = project.getAbsolutePath().resolve(filePath);
        if (Files.exists(file) && Files.isRegularFile(file)) {
            return file;
        }
        return null;
    }

    /**
     * What a transfer that succeeded did not carry over, for its result: source columns that a saved task doesn't know
     * ({@link DatabaseTransferConsumer#describeColumnsNotMapped}), rows left out ({@link DatabaseTransferConsumer#describeRowsLeftOut}),
     * cells written as NULL because of an error, and cells whose values the result grid had not read. Also what the target
     * didn't follow: counters behind the numbers written ({@link DatabaseTransferConsumer#describeCountersBehind}), and the
     * tables that were emptied and got no rows ({@link DatabaseTransferConsumer#describeEmptied}). And what the row security of
     * the source means for the copy ({@link CopiedRowSecurity}).
     *
     * @return null when there is nothing to say
     */
    @Nullable
    public static String describeLosses(@NotNull List<DataTransferPipe> pipes) {
        Map<String, Long> errorCells = new LinkedHashMap<>();
        Map<String, Long> unreadCells = new LinkedHashMap<>();
        for (DataTransferPipe pipe : pipes) {
            if (pipe.getConsumer() instanceof StreamTransferConsumer consumer) {
                String source = pipes.size() > 1 && pipe.getProducer() != null ? pipe.getProducer().getObjectName() + "." : "";
                consumer.getErrorCells().forEach((column, cells) -> errorCells.merge(source + column, cells, Long::sum));
                consumer.getUnreadCells().forEach((column, cells) -> unreadCells.merge(source + column, cells, Long::sum));
            }
        }
        StringJoiner losses = new StringJoiner(", ");
        losses.setEmptyValue("");
        for (String loss : new String[]{
            DatabaseTransferConsumer.describeColumnsNotMapped(pipes),
            DatabaseTransferConsumer.describeRowsLeftOut(pipes),
            describeErrorCells(errorCells),
            describeUnreadCells(unreadCells)
        }) {
            if (loss != null) {
                losses.add(loss);
            }
        }
        String emptied = DatabaseTransferConsumer.describeEmptied(pipes);
        if (emptied != null) {
            losses.add(emptied);
        }
        CopiedRowSecurity.describe(pipes.stream().flatMap(pipe -> pipe.getRowSecurity().stream()).toList()).forEach(losses::add);
        List<String> lines = new ArrayList<>(DatabaseTransferConsumer.describeCountersBehind(pipes));
        if (losses.length() > 0) {
            lines.addFirst(losses.toString());
        }
        return lines.isEmpty() ? null : String.join(" \n", lines); //$NON-NLS-1$
    }

    /**
     * @param errorCells the numbers of the cells by column name
     * @return null when there are none
     */
    @Nullable
    public static String describeErrorCells(@NotNull Map<String, Long> errorCells) {
        return describeCells(DTMessages.stream_transfer_consumer_error_cells, errorCells);
    }

    /**
     * @param unreadCells the numbers of the cells by column name
     * @return null when there are none
     */
    @Nullable
    public static String describeUnreadCells(@NotNull Map<String, Long> unreadCells) {
        return describeCells(DTMessages.stream_transfer_consumer_unread_cells, unreadCells);
    }

    @Nullable
    private static String describeCells(@NotNull String message, @NotNull Map<String, Long> cellsByColumn) {
        if (cellsByColumn.isEmpty()) {
            return null;
        }
        StringJoiner columns = new StringJoiner(", ");
        cellsByColumn.forEach((column, cells) -> columns.add(column + " (" + cells + ")"));
        return NLS.bind(message, columns);
    }

    private static class MetadataReceiver implements DBDDataReceiver {
        private final DBSDataContainer container;
        private DBDAttributeBinding[] attributes;

        public MetadataReceiver(DBSDataContainer container) {
            this.container = container;
        }

        @Override
        public void fetchStart(@NotNull DBCSession session, @NotNull DBCResultSet resultSet, long offset, long maxRows) throws DBCException {
            attributes = makeLeafAttributeBindings(session, container, resultSet, false, true);
        }

        @Override
        public void fetchRow(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) {
        }

        @Override
        public void fetchEnd(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) {
        }

        @Override
        public void close() {
        }
    }
}
