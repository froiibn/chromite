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
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDDataFormatterProfile;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.runtime.DBRRunnableContext;
import com.seizia.chromite.model.struct.DBSDataContainer;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.tools.transfer.*;
import com.seizia.chromite.tools.transfer.internal.DTMessages;
import com.seizia.chromite.tools.transfer.processor.ExecuteCommandEventProcessor;
import com.seizia.chromite.tools.transfer.processor.ShowInExplorerEventProcessor;
import com.seizia.chromite.tools.transfer.registry.DataTransferEventProcessorDescriptor;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.StandardConstants;

import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Stream transfer settings
 *
 * 변경 이력:
 * - 2026-12-27 Chromite: "실패하면 파일 삭제" 처리기와 그 옵션(deleteFileInCaseOfFail)을 지움. 실패한 내보내기는 이제 파일을 남기지 않음
 *   ({@link ExportFile}). 저장된 설정에 남은 것은 읽을 때 뺌 (작업 892, docs/chromite/swing-data-transfer.md "실패한 내보내기는 다 된 것처럼
 *   보이지 않음")
 * - 2026-12-28 Chromite: 새 내보내기의 이진 값 인코딩을 16진수로 함: 글로 쓰면 글이 아닌 바이트를 잃는다. 값이 없는 저장된 작업은 전처럼 글
 *   (작업 1007, docs/chromite/swing-data-transfer.md "내보낸 이진 값")
 * - 2026-12-29 Chromite: 같은 쿼리가 둘이면 둘째부터 번호를 붙여 저장: 원본의 이름과 열이 하나로 합쳐졌다 (로드맵 8, 같은 문서 "여러 결과 내보내기")
 */
public class StreamConsumerSettings implements IDataTransferConsumerSettings {

    private static final Log log = Log.getLog(StreamConsumerSettings.class);

    public class ConsumerRuntimeParameters {
        public DataFileConflictBehavior dataFileConflictBehavior;
        public Integer dataFileConflictPreviousChoice = null;
        public BlobFileConflictBehavior blobFileConflictBehavior;
        public Integer blobFileConflictPreviousChoice = null;
        public boolean dontDropBlobFileConflictBehavior = false;
        public String outputFileNameToReuse = null;
        /**
         * Whether the files go to the fallback folder when the output folder can't be written to. Not for a saved task: nobody
         * looks for its file there.
         */
        public boolean fallbackFolderAllowed = true;
        /**
         * The files several sources are written to one after another. They get their names after the last source.
         */
        final Map<Path, ExportFile> singleFiles = new LinkedHashMap<>();
        // The files the sources of this transfer write, by name; true: complete. An unfinished one is not on the disk under
        // its name, so another source (another thread) can't see there that the name is taken
        private final Map<Path, Boolean> takenFiles = new HashMap<>();

        public ConsumerRuntimeParameters() {
            this.dataFileConflictBehavior = StreamConsumerSettings.this.dataFileConflictBehavior;
            this.blobFileConflictBehavior = StreamConsumerSettings.this.blobFileConflictBehavior;
        }

        /**
         * Takes a file name for a source.
         *
         * @return false if a source of this transfer has it
         */
        synchronized boolean takeFile(@NotNull Path file) {
            return takenFiles.putIfAbsent(getKey(file), false) == null;
        }

        /**
         * Takes the file of another source to add rows to it.
         *
         * @return false if the other source is still writing it
         */
        synchronized boolean takeCompleteFile(@NotNull Path file) {
            return takenFiles.replace(getKey(file), true, false);
        }

        synchronized void completeFile(@NotNull Path file) {
            takenFiles.put(getKey(file), true);
        }

        @NotNull
        private static Path getKey(@NotNull Path file) {
            return file.toAbsolutePath().normalize();
        }

        /**
         * Initialize non-persistent parameters for data transfer execution which is shared between consumers of the task
         */
        public void initForConsumer() {
            if (!this.dontDropBlobFileConflictBehavior) {
                this.blobFileConflictBehavior = StreamConsumerSettings.this.blobFileConflictBehavior;
            }
        }
    }

    public enum LobExtractType {
        SKIP,
        FILES,
        INLINE
    }

    public enum LobEncoding {
        BASE64,
        HEX,
        BINARY,
        NATIVE
    }
    
    public enum DataFileConflictBehavior {
        ASK(DTMessages.data_transfer_file_conflict_ask),
        APPEND(DTMessages.data_transfer_file_conflict_append),
        PATCHNAME(DTMessages.data_transfer_file_conflict_fix_name),
        OVERWRITE(DTMessages.data_transfer_file_conflict_override);
        
        public final String title; 
        
        DataFileConflictBehavior(String title) {
            this.title = title;
        }
    }
    
    public enum BlobFileConflictBehavior {
        ASK(DTMessages.data_transfer_file_conflict_ask),
        PATCHNAME(DTMessages.data_transfer_file_conflict_fix_name),
        OVERWRITE(DTMessages.data_transfer_file_conflict_override);
        
        public final String title; 
        
        BlobFileConflictBehavior(String title) {
            this.title = title;
        }
    }

    public static final String PROP_EXTRACT_IMAGES = "extractImages";
    public static final String PROP_FILE_EXTENSION = "extension";

    private static final String SETTING_VALUE_FORMAT = "valueFormat"; //$NON-NLS-1$
    private static final String DATA_FILE_CONFLICT_BEHAVIOR = "dataFileConflictBehavior"; //$NON-NLS-1$
    private static final String BLOB_FILE_CONFLICT_BEHAVIOR = "blobFileConflictBehavior"; //$NON-NLS-1$

    private LobExtractType lobExtractType = LobExtractType.INLINE;
    private LobEncoding lobEncoding = LobEncoding.HEX;

    private String outputFolder = System.getProperty(StandardConstants.ENV_USER_HOME);
    private String outputFilePattern = GeneralUtils.variablePattern(StreamTransferConsumer.VARIABLE_TABLE) + "_" + GeneralUtils.variablePattern(StreamTransferConsumer.VARIABLE_TIMESTAMP);
    private String outputEncoding = GeneralUtils.getDefaultFileEncoding();
    private boolean outputEncodingBOM = false;
    private String outputTimestampPattern = GeneralUtils.DEFAULT_TIMESTAMP_PATTERN;

    private DBDDataFormatterProfile formatterProfile;
    @NotNull
    private DBDDisplayFormat valueFormat = DBDDisplayFormat.UI;
    private DataFileConflictBehavior dataFileConflictBehavior = DataFileConflictBehavior.ASK;
    private BlobFileConflictBehavior blobFileConflictBehavior = BlobFileConflictBehavior.ASK;
    private boolean outputClipboard = false;
    private boolean useSingleFile = false;
    private boolean compressResults = false;
    private boolean splitOutFiles = false;
    private long maxOutFileSize = 10 * 1000 * 1000;
    // The same query can be exported twice. Two SQLQueryDataContainers of the same text are equal, and this map (like the
    // export wizard's) keeps both only because that class has no hashCode. One added there would merge them. An
    // IdentityHashMap would lose the order that getMappingKey counts in.
    private final Map<DBSDataContainer, StreamMappingContainer> dataMappings = new LinkedHashMap<>();
    private final Map<String, Map<String, Object>> eventProcessors = new HashMap<>();


    public void setDataFileConflictBehavior(@NotNull DataFileConflictBehavior dataFileConflictBehavior) {
        this.dataFileConflictBehavior = dataFileConflictBehavior;
    }
    
    @NotNull
    public DataFileConflictBehavior getDataFileConflictBehavior() {
        return dataFileConflictBehavior;
    }

    public void setBlobFileConflictBehavior(@NotNull BlobFileConflictBehavior blobFileConflictBehavior) {
        this.blobFileConflictBehavior = blobFileConflictBehavior;
    }
    
    @NotNull
    public BlobFileConflictBehavior getBlobFileConflictBehavior() {
        return blobFileConflictBehavior;
    }

    @Nullable
    @Override
    public ConsumerRuntimeParameters prepareRuntimeParameters() {
        return new ConsumerRuntimeParameters();
    }

    public LobExtractType getLobExtractType() {
        return lobExtractType;
    }

    public void setLobExtractType(LobExtractType lobExtractType) {
        this.lobExtractType = lobExtractType;
    }

    public LobEncoding getLobEncoding() {
        return lobEncoding;
    }

    public void setLobEncoding(LobEncoding lobEncoding) {
        this.lobEncoding = lobEncoding;
    }

    public String getOutputFolder() {
        return outputFolder;
    }

    public void setOutputFolder(String outputFolder) {
        this.outputFolder = outputFolder;
    }

    public String getOutputFilePattern() {
        return outputFilePattern;
    }

    public void setOutputFilePattern(String outputFilePattern) {
        this.outputFilePattern = outputFilePattern;
    }

    public String getOutputEncoding() {
        return outputEncoding;
    }

    public void setOutputEncoding(String outputEncoding) {
        this.outputEncoding = outputEncoding;
    }

    public boolean isOutputEncodingBOM() {
        return outputEncodingBOM;
    }

    public void setOutputEncodingBOM(boolean outputEncodingBOM) {
        this.outputEncodingBOM = outputEncodingBOM;
    }

    public String getOutputTimestampPattern() {
        return outputTimestampPattern;
    }

    public void setOutputTimestampPattern(String outputTimestampPattern) {
        this.outputTimestampPattern = outputTimestampPattern;
    }

    public boolean isOutputClipboard() {
        return outputClipboard;
    }

    public void setOutputClipboard(boolean outputClipboard) {
        this.outputClipboard = outputClipboard;
    }

    public boolean isUseSingleFile() {
        return useSingleFile;
    }

    public void setUseSingleFile(boolean useSingleFile) {
        this.useSingleFile = useSingleFile;
    }

    public boolean isCompressResults() {
        return compressResults;
    }

    public void setCompressResults(boolean compressResults) {
        this.compressResults = compressResults;
    }

    public boolean isSplitOutFiles() {
        return splitOutFiles;
    }

    public void setSplitOutFiles(boolean splitOutFiles) {
        this.splitOutFiles = splitOutFiles;
    }

    public long getMaxOutFileSize() {
        return maxOutFileSize;
    }

    public void setMaxOutFileSize(long maxOutFileSize) {
        this.maxOutFileSize = maxOutFileSize;
    }

    @NotNull
    public Map<DBSDataContainer, StreamMappingContainer> getDataMappings() {
        return dataMappings;
    }

    @Nullable
    public StreamMappingContainer getDataMapping(@NotNull DBSDataContainer container) {
        return dataMappings.get(container);
    }

    public void addDataMapping(@NotNull StreamMappingContainer container) {
        dataMappings.put(container.getSource(), container);
    }

    @NotNull
    public Map<String, Object> getEventProcessorSettings(@NotNull String id) {
        return eventProcessors.computeIfAbsent(id, x -> new HashMap<>());
    }

    @Override
    public void addEventProcessor(@NotNull DataTransferEventProcessorDescriptor descriptor) {
        eventProcessors.putIfAbsent(descriptor.getId(), new HashMap<>());
    }

    @Override
    public void removeEventProcessor(@NotNull DataTransferEventProcessorDescriptor descriptor) {
        eventProcessors.remove(descriptor.getId());
    }

    public boolean hasEventProcessor(@NotNull String id) {
        return eventProcessors.containsKey(id);
    }

    @NotNull
    public Map<String, Map<String, Object>> getEventProcessors() {
        return eventProcessors;
    }

    public DBDDataFormatterProfile getFormatterProfile() {
        return formatterProfile;
    }

    public void setFormatterProfile(DBDDataFormatterProfile formatterProfile) {
        this.formatterProfile = formatterProfile;
    }

    @Override
    public void loadSettings(
        @NotNull DBRRunnableContext runnableContext,
        @NotNull DataTransferSettings dataTransferSettings,
        @NotNull Map<String, Object> settings
    ) {
        lobExtractType = CommonUtils.valueOf(LobExtractType.class, CommonUtils.toString(settings.get("lobExtractType")), LobExtractType.INLINE);
        // A task saved without it was made when BINARY was the default
        lobEncoding = CommonUtils.valueOf(LobEncoding.class, CommonUtils.toString(settings.get("lobEncoding")), LobEncoding.BINARY);

        outputFolder = CommonUtils.toString(settings.get("outputFolder"), outputFolder);
        outputFilePattern = CommonUtils.toString(settings.get("outputFilePattern"), outputFilePattern);
        outputEncoding = CommonUtils.toString(settings.get("outputEncoding"), outputEncoding);
        outputTimestampPattern = CommonUtils.toString(settings.get("outputTimestampPattern"), outputTimestampPattern);
        outputEncodingBOM = CommonUtils.getBoolean(settings.get("outputEncodingBOM"), outputEncodingBOM);
        outputClipboard = CommonUtils.getBoolean(settings.get("outputClipboard"), outputClipboard);
        dataFileConflictBehavior = CommonUtils.valueOf(
            DataFileConflictBehavior.class,
            CommonUtils.toString(settings.get(DATA_FILE_CONFLICT_BEHAVIOR)),
            DataFileConflictBehavior.PATCHNAME
        );
        blobFileConflictBehavior = CommonUtils.valueOf(
            BlobFileConflictBehavior.class,
            CommonUtils.toString(settings.get(BLOB_FILE_CONFLICT_BEHAVIOR)),
            BlobFileConflictBehavior.PATCHNAME
        );

        compressResults = CommonUtils.getBoolean(settings.get("compressResults"), compressResults);
        splitOutFiles = CommonUtils.getBoolean(settings.get("splitOutFiles"), splitOutFiles);
        maxOutFileSize = CommonUtils.toLong(settings.get("maxOutFileSize"), maxOutFileSize);

        final boolean openFolderOnFinish = CommonUtils.getBoolean(settings.get("openFolderOnFinish"), false);
        final boolean executeProcessOnFinish = CommonUtils.getBoolean(settings.get("executeProcessOnFinish"), false);
        final String finishProcessCommand = CommonUtils.toString(settings.get("finishProcessCommand"));

        String formatterProfile = CommonUtils.toString(settings.get("formatterProfile"));
        if (!CommonUtils.isEmpty(formatterProfile)) {
            this.formatterProfile = DBWorkbench.getPlatform().getDataFormatterRegistry().getCustomProfile(formatterProfile);
        }
        valueFormat = DBDDisplayFormat.safeValueOf(CommonUtils.toString(settings.get(SETTING_VALUE_FORMAT)));

        final Map<String, Object> mappings = JSONUtils.getObjectOrNull(settings, "mappings");
        if (mappings != null && !mappings.isEmpty()) {
            try {
                runnableContext.run(true, true, monitor -> {
                    final Map<String, Integer> usedIds = new HashMap<>();
                    final List<DataTransferPipe> pipes = dataTransferSettings.getDataPipes();
                    for (DataTransferPipe pipe : pipes) {
                        final IDataTransferProducer<?> producer = pipe.getProducer();
                        if (producer != null) {
                            final DBSObject object = producer.getDatabaseObject();
                            if (object instanceof DBSDataContainer) {
                                final DBSDataContainer container = (DBSDataContainer) object;
                                final Map<String, Object> containerSettings = JSONUtils.getObjectOrNull(mappings, getMappingKey(container, usedIds));
                                if (containerSettings != null) {
                                    final StreamMappingContainer mappingContainer = new StreamMappingContainer(container);
                                    mappingContainer.loadSettings(monitor, containerSettings);
                                    addDataMapping(mappingContainer);
                                }
                            }
                        }
                    }
                });
            } catch (InvocationTargetException e) {
                DBWorkbench.getPlatformUI().showError(
                    DTMessages.stream_transfer_consumer_title_configuration_load_failed,
                    DTMessages.stream_transfer_consumer_message_cannot_load_configuration,
                    e
                );
            } catch (InterruptedException e) {
                log.debug("Canceled by user", e);
            }
        }

        final Map<String, Object> processors = JSONUtils.getObject(settings, "eventProcessors");
        for (String processor : processors.keySet()) {
            // Settings saved before 2026-12-27 may have this removed step: a failed export never leaves a file now
            if (!"failedExportFileCleaner".equals(processor)) {
                eventProcessors.put(processor, JSONUtils.getObject(processors, processor));
            }
        }

        if (openFolderOnFinish && !eventProcessors.containsKey(ShowInExplorerEventProcessor.ID)) {
            eventProcessors.put(ShowInExplorerEventProcessor.ID, new HashMap<>());
        }

        if (executeProcessOnFinish && !eventProcessors.containsKey(ExecuteCommandEventProcessor.ID)) {
            final Map<String, Object> config = new HashMap<>();
            config.put(ExecuteCommandEventProcessor.PROP_COMMAND, finishProcessCommand);
            config.put(ExecuteCommandEventProcessor.PROP_WORKING_DIRECTORY, null);
            eventProcessors.put(ExecuteCommandEventProcessor.ID, config);
        }

        useSingleFile = CommonUtils.getBoolean(settings.get("useSingleFile"), useSingleFile)
            && dataTransferSettings.getDataPipes().size() > 1
            && dataTransferSettings.getProcessor().isAppendable();
    }

    @Override
    public void saveSettings(@NotNull Map<String, Object> settings) {
        settings.put("lobExtractType", lobExtractType.name());
        settings.put("lobEncoding", lobEncoding.name());
        // settings.put("appendToFile", appendToFileEnd);
        settings.put(DATA_FILE_CONFLICT_BEHAVIOR, dataFileConflictBehavior.name());
        settings.put(BLOB_FILE_CONFLICT_BEHAVIOR, blobFileConflictBehavior.name());
        settings.put("outputFolder", outputFolder);
        settings.put("outputFilePattern", outputFilePattern);
        settings.put("outputEncoding", outputEncoding);
        settings.put("outputTimestampPattern", outputTimestampPattern);
        settings.put("outputEncodingBOM", outputEncodingBOM);
        settings.put("outputClipboard", outputClipboard);
        settings.put("useSingleFile", useSingleFile);

        settings.put("compressResults", compressResults);
        settings.put("splitOutFiles", splitOutFiles);
        settings.put("maxOutFileSize", maxOutFileSize);

        if (formatterProfile != null) {
            settings.put("formatterProfile", formatterProfile.getProfileName());
        } else {
            settings.put("formatterProfile", "");
        }
        settings.put(SETTING_VALUE_FORMAT, valueFormat.name());

        if (!dataMappings.isEmpty()) {
            final Map<String, Object> mappings = new LinkedHashMap<>();
            final Map<String, Integer> usedIds = new HashMap<>();
            for (StreamMappingContainer container : dataMappings.values()) {
                final Map<String, Object> containerSettings = new LinkedHashMap<>();
                container.saveSettings(containerSettings);
                mappings.put(getMappingKey(container.getSource(), usedIds), containerSettings);
            }
            settings.put("mappings", mappings);
        }

        if (!eventProcessors.isEmpty()) {
            settings.put("eventProcessors", eventProcessors);
        }
    }

    /**
     * The key of a source in the saved settings: its ID, with a number from the second source of the same one. The ID of a
     * query is its text, and an export can have the same query twice, each with a name of its own.
     */
    @NotNull
    private static String getMappingKey(@NotNull DBSDataContainer source, @NotNull Map<String, Integer> usedIds) {
        final String id = DBUtils.getObjectFullId(source);
        final int number = usedIds.merge(id, 1, Integer::sum);
        return number == 1 ? id : id + "#" + number;
    }

    @NotNull
    @Override
    public String getSettingsSummary() {
        StringBuilder summary = new StringBuilder();

        if (!outputClipboard) {
            DTUtils.addSummary(summary, DTMessages.data_transfer_wizard_output_label_use_single_file, useSingleFile);
            DTUtils.addSummary(summary, DTMessages.data_transfer_wizard_output_label_directory, outputFolder);
            DTUtils.addSummary(summary, DTMessages.data_transfer_wizard_output_label_file_name_pattern, outputFilePattern);
            DTUtils.addSummary(summary, DTMessages.data_transfer_file_conflict_behavior_setting, dataFileConflictBehavior.title);
            DTUtils.addSummary(summary, DTMessages.data_transfer_blob_file_conflict_behavior_setting, blobFileConflictBehavior.title);
            DTUtils.addSummary(summary, DTMessages.data_transfer_wizard_output_label_encoding, outputEncoding);
            DTUtils.addSummary(summary, DTMessages.data_transfer_wizard_output_label_timestamp_pattern, outputTimestampPattern);
            DTUtils.addSummary(summary, DTMessages.data_transfer_wizard_output_label_insert_bom, outputEncodingBOM);
        } else {
            DTUtils.addSummary(summary, DTMessages.data_transfer_wizard_output_label_copy_to_clipboard, outputClipboard);
        }

        DTUtils.addSummary(summary, DTMessages.data_transfer_wizard_output_checkbox_compress, compressResults);

        DTUtils.addSummary(summary, DTMessages.data_transfer_wizard_settings_label_binaries, lobExtractType);
        DTUtils.addSummary(summary, DTMessages.data_transfer_wizard_settings_label_encoding, lobEncoding);
        if (formatterProfile != null) {
            DTUtils.addSummary(summary, DTMessages.data_transfer_wizard_settings_label_formatting, formatterProfile.getProfileName());
        }

        return summary.toString();
    }

    @NotNull
    public DBDDisplayFormat getValueFormat() {
        return valueFormat;
    }

    public void setValueFormat(@NotNull DBDDisplayFormat valueFormat) {
        this.valueFormat = valueFormat;
    }
}
