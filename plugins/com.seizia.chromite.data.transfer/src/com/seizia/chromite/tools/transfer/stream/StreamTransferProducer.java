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

package com.seizia.chromite.tools.transfer.stream;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBRuntimeException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBIcon;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPImage;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.exec.DBCStatistics;
import com.seizia.chromite.model.fs.DBFUtils;
import com.seizia.chromite.model.meta.DBSerializable;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.DBRRunnableContext;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.task.DBTTask;
import com.seizia.chromite.tools.transfer.DTConstants;
import com.seizia.chromite.tools.transfer.IDataTransferConsumer;
import com.seizia.chromite.tools.transfer.IDataTransferProcessor;
import com.seizia.chromite.tools.transfer.IDataTransferProducer;
import com.seizia.chromite.tools.transfer.registry.DataTransferNodeDescriptor;
import com.seizia.chromite.tools.transfer.registry.DataTransferProcessorDescriptor;
import com.seizia.chromite.tools.transfer.registry.DataTransferRegistry;
import com.seizia.chromite.tools.transfer.serialize.DTObjectSerializer;
import com.seizia.chromite.tools.transfer.serialize.SerializerContext;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Data container transfer producer
 *
 * 변경 이력:
 * - 2026-12-29 Chromite: 파일에서 읽은 행 수를 셈({@link #getStatistics}). 행이 없는 파일을 가져온 작업의 결과에 아무 말이 없었다
 *   (작업 1305, docs/chromite/swing-data-transfer.md "내용이 없는 파일")
 */
@DBSerializable("streamTransferProducer")
public class StreamTransferProducer implements IDataTransferProducer<StreamProducerSettings> {

    private static final Log log = Log.getLog(StreamTransferProducer.class);

    public static final String NODE_ID = "stream_producer";

    private final StreamEntityMapping entityMapping;
    private final DataTransferProcessorDescriptor defaultProcessor;
    private final DBCStatistics statistics = new DBCStatistics();

    public StreamTransferProducer() {
        this(null, null);
    }

    public StreamTransferProducer(@Nullable StreamEntityMapping entityMapping) {
        this(entityMapping, null);
    }

    public StreamTransferProducer(@Nullable StreamEntityMapping entityMapping, @Nullable DataTransferProcessorDescriptor defaultProcessor) {
        this.entityMapping = entityMapping;
        this.defaultProcessor = defaultProcessor;
    }

    public StreamEntityMapping getEntityMapping() {
        return entityMapping;
    }

    @Override
    public StreamEntityMapping getDatabaseObject()
    {
        return entityMapping;
    }

    @Nullable
    @Override
    public DBPProject getProject() {
        DBPDataSourceContainer dsContainer = getDataSourceContainer();
        return dsContainer == null ? null : dsContainer.getProject();
    }

    @Override
    public DBPDataSourceContainer getDataSourceContainer() {
        return entityMapping == null ? null : entityMapping.getDataSource().getContainer();
    }

    @Override
    public String getObjectName() {
        return entityMapping == null ? null : entityMapping.getName();
    }

    @Override
    public String getObjectFullName(@NotNull DBRProgressMonitor monitor) throws IOException {
        Path inputFile = getInputFile();
        return inputFile == null ? "N/A" : DBFUtils.convertPathToString(getInputFile());
    }

    @Override
    public DBPImage getObjectIcon() {
        if (defaultProcessor != null) {
            return defaultProcessor.getIcon();
        }
        return null;
    }

    @Override
    public String getObjectContainerName() {
        if (entityMapping == null) {
            return "";
        }
        Path inputFile = entityMapping.getInputFile();
        Path parent = inputFile.getParent();
        return parent == null ? inputFile.toAbsolutePath().toString() : parent.toAbsolutePath().toString();
    }

    @Override
    public DBPImage getObjectContainerIcon() {
        return DBIcon.TREE_FOLDER;
    }

    @Override
    public boolean isConfigurationComplete() {
        return entityMapping != null;
    }

    public Path getInputFile() {
        return entityMapping == null ? null : entityMapping.getInputFile();
    }

    /**
     * Checks the file before the target is created, changed or emptied.
     */
    public void checkTransfer(
        @NotNull DBRProgressMonitor monitor,
        @NotNull IDataTransferConsumer<?, ?> consumer,
        @Nullable IDataTransferProcessor processor,
        @NotNull StreamProducerSettings settings
    ) throws DBException {
        if (!(processor instanceof IStreamDataImporter importer)) {
            return;
        }
        importer.init(new StreamDataImporterSite(settings, entityMapping, settings.getProcessorProperties()));
        try (InputStream is = Files.newInputStream(entityMapping.getInputFile())) {
            importer.checkImport(monitor, is, consumer);
        } catch (IOException e) {
            throw new DBException("IO error", e);
        } finally {
            importer.dispose();
        }
    }

    @Override
    public void transferData(
        @NotNull DBRProgressMonitor monitor,
        @NotNull IDataTransferConsumer consumer,
        @Nullable IDataTransferProcessor processor,
        @NotNull StreamProducerSettings settings,
        @Nullable DBTTask task,
        long maxRows
    ) throws DBException {
        statistics.reset();
        // Initialize importer
        DBSObject databaseObject = consumer.getDatabaseObject();
        if (!(databaseObject instanceof DBSEntity)) {
            //throw new DBException("Wrong consumer object for stream producer: " + databaseObject);
        }
        if (processor == null) {
            throw new DBException("Stream data producer requires data processor");
        }

        settings.setMaxRows(maxRows);

        Map<String, Object> processorProperties = settings.getProcessorProperties();
        StreamDataImporterSite site = new StreamDataImporterSite(settings, entityMapping, processorProperties);
        IStreamDataImporter importer = (IStreamDataImporter) processor;
        importer.init(site);

        // Perform transfer
        try (InputStream is = Files.newInputStream(entityMapping.getInputFile())) {
            statistics.setRowsFetched(importer.runImport(monitor, entityMapping.getDataSource(), is, consumer));
        } catch (Exception e) {
            if (e instanceof DBException dbe) {
                throw dbe;
            }
            if (e instanceof DBRuntimeException && e.getCause() instanceof DBException dbe) {
                // The end of the load, which runs when the read closes (DBDDataReceiver.startFetchWorkflow)
                throw dbe;
            }
            throw new DBException("IO error", e);
        } finally {
            importer.dispose();
        }
    }

    @NotNull
    @Override
    public DBCStatistics getStatistics() {
        return statistics;
    }

    @Override
    public boolean equals(Object obj) {
        if (obj instanceof StreamTransferProducer) {
            return CommonUtils.equalObjects(entityMapping, ((StreamTransferProducer) obj).entityMapping);
        }
        return super.equals(obj);
    }

    @Override
    public void close() {
        if (entityMapping != null) {
            entityMapping.getDataSource().getDefaultInstance().shutdown(new VoidProgressMonitor());
        }
    }

    public static class ObjectSerializer implements DTObjectSerializer<DBTTask, StreamTransferProducer> {

        @Override
        public void serializeObject(@NotNull DBRRunnableContext runnableContext, @NotNull DBTTask context, @NotNull StreamTransferProducer object, @NotNull Map<String, Object> state) throws DBException {
            final StreamEntityMapping mapping = object.getEntityMapping();
            if (mapping == null) {
                throw new DBException("Task configuration incomplete: source file not specified");
            }
            state.put("file", DBFUtils.getUriFromPath(mapping.getInputFile()));
            state.put("name", mapping.getEntityName());
            state.put("child", mapping.isChild());
            if (object.defaultProcessor != null) {
                state.put("node", object.defaultProcessor.getNode().getId());
                state.put(DTConstants.PROP_PROCESSOR_TYPE, object.defaultProcessor.getId());
            }
        }

        @Override
        public StreamTransferProducer deserializeObject(
            @NotNull DBRRunnableContext runnableContext,
            @NotNull SerializerContext serializeContext,
            @NotNull DBTTask objectContext,
            @NotNull Map<String, Object> state
        ) throws DBException {
            String nodeId = CommonUtils.toString(state.get("node"));
            String processorId = CommonUtils.toString(state.get(DTConstants.PROP_PROCESSOR_TYPE));
            DataTransferProcessorDescriptor processor = null;
            if (!CommonUtils.isEmpty(nodeId) && !CommonUtils.isEmpty(processorId)) {
                DataTransferNodeDescriptor nodeDesc = DataTransferRegistry.getInstance().getNodeById(nodeId);
                if (nodeDesc == null) {
                    log.warn("Stream producer node " + nodeId + " not found");
                } else {
                    processor = nodeDesc.getProcessor(processorId);
                    if (processor == null) {
                        log.warn("Stream processor " + processorId + " not found");
                    }
                }
            }
            return new StreamTransferProducer(
                new StreamEntityMapping(
                    DBFUtils.resolvePathFromString(runnableContext, objectContext.getProject(), CommonUtils.toString(state.get("file"))),
                    CommonUtils.toString(state.get("name")),
                    CommonUtils.toBoolean(state.get("child"))
                ),
                processor
            );
        }
    }

}
