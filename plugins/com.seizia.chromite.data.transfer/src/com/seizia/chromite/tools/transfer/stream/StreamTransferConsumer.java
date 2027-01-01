/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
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
package com.seizia.chromite.tools.transfer.stream;

import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.data.*;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.fs.DBFUtils;
import com.seizia.chromite.model.impl.data.DBDValueError;
import com.seizia.chromite.model.impl.data.formatters.WallTimeFormatterProfile;
import com.seizia.chromite.model.meta.DBSerializable;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.DBRRunnableContext;
import com.seizia.chromite.model.sql.SQLQueryContainer;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSDataContainer;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.model.struct.rdb.DBSSchema;
import com.seizia.chromite.model.task.DBTTask;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.IVariableResolver;
import com.seizia.chromite.runtime.ui.DBPPlatformUI.UserChoiceResponse;
import com.seizia.chromite.tools.transfer.*;
import com.seizia.chromite.tools.transfer.internal.DTActivator;
import com.seizia.chromite.tools.transfer.internal.DTMessages;
import com.seizia.chromite.tools.transfer.registry.DataTransferEventProcessorDescriptor;
import com.seizia.chromite.tools.transfer.registry.DataTransferRegistry;
import com.seizia.chromite.tools.transfer.serialize.DTObjectSerializer;
import com.seizia.chromite.tools.transfer.serialize.SerializerContext;
import com.seizia.chromite.tools.transfer.stream.StreamConsumerSettings.BlobFileConflictBehavior;
import com.seizia.chromite.tools.transfer.stream.StreamConsumerSettings.ConsumerRuntimeParameters;
import com.seizia.chromite.tools.transfer.stream.StreamConsumerSettings.DataFileConflictBehavior;
import com.seizia.chromite.utils.ContentUtils;
import com.seizia.chromite.utils.GeneralUtils;
import com.seizia.chromite.utils.RuntimeUtils;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.Base64;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.IOUtils;
import org.jkiss.utils.io.ByteOrderMark;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.SQLException;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Stream transfer consumer
 *
 * 설계(Chromite): 파일은 {@link ExportFile}로 쓴다. 끝까지 쓴 내보내기만 그 이름의 파일을 만들거나 바꾸고, 쓰기·닫기·머리글·바닥글·값 읽기의
 * 오류는 모두 까닭과 함께 {@link DBException}으로 나간다. 다 되지 않은 파일이 다 된 보고서로 보이면 안 되기 때문이다. 하나의 파일에 여러
 * 원본을 쓸 때는 마지막 원본까지 끝나야 파일이 생긴다({@link ConsumerRuntimeParameters#singleFiles}).
 *
 * 변경 이력(Chromite):
 * - 2026-11-12 "파일이 이미 있음" 질문을 취소하거나(손 실행) 예약 실행이 물을 수 없을 때, 있던 파일을 이 내보내기의 출력 목록에서 뺌:
 *   출력 목록에 먼저 넣고 질문해서, 실패한 내보내기 정리(2026-12-27에 지운 처리기)가 쓰지도 않은 기존 파일을 지웠다
 *   (앱 변경 #104, docs/chromite/task-scheduling.md "확인")
 * - 2026-12-21 LOB 인코딩 BINARY로 내보내는 이진 LOB을 한 디코더로 읽음: 1000바이트씩 따로 글로 바꿔 두 읽기에 걸친 여러 바이트 글자가
 *   U+FFFD 두 개가 되었다(결함 660, docs/chromite/model-fixes.md "이진 LOB 내보내기의 글자 경계")
 * - 2026-12-21 이진 데이터를 LOB 인코딩의 글로 바꾸는 부분을 writeBinaryText로 나눔: TXT 내보내기가 같은 글을 길이만 세는 Writer에 써서
 *   열 너비를 잼(결함 673, docs/chromite/model-fixes.md "TXT 내보내기의 이진 LOB 열 너비와 LOB 글의 역슬래시")
 * - 2026-12-27 다 쓴 뒤에만 파일을 바꿔치기하고 모든 오류를 까닭과 함께 냄. 전에는 디스크가 찬 XLSX, 쓰기가 한 번 실패한 CSV, 읽을 수 없는
 *   값(NULL로 씀), 결과 집합이 없는 문장이 성공으로 끝났고, 실패한 덮어쓰기가 있던 파일을 없앴다. 저장된 작업은 폴더에 쓸 수 없으면 대체
 *   폴더에 쓰지 않고 실패함. 같은 내보내기의 다른 원본이 쓰는 이름은 쓰지 않음 (작업 892,
 *   docs/chromite/swing-data-transfer.md "실패한 내보내기는 다 된 것처럼 보이지 않음")
 * - 2026-12-28 형식에 넘기지 않은 LOB 값(파일로 뺀 값, 내보내지 않는 열, 실패한 행)을 놓음. 임시 파일이 남았다. 두 열이 같은 값이면 둘째 열은
 *   사본을 씀: 첫 열을 쓰고 놓아서 둘째가 NULL이나 빈 칸이 되었다 (작업 1016, docs/chromite/model-fixes.md "내보내기가 LOB 값을 놓는 때")
 * - 2026-12-28 JSON과 소스 코드 형식에 가상 열을 한 번만 넣음: 한 객체에 같은 키가 두 번 있었다 (작업 1023,
 *   docs/chromite/swing-saved-filters-virtual-columns.md "가상 열")
 * - 2026-12-28 계산하지 못한 가상 열의 칸을 NULL로 쓰고 열마다 셈({@link #getErrorCells}). 오류 글이 값으로 파일에 쓰였다
 *   (작업 1026, docs/chromite/swing-saved-filters-virtual-columns.md "식의 결과")
 * - 2026-12-28 원본에 준 이름을 파일 이름의 {@code ${table}}과 시트 이름에 씀 (로드맵 8,
 *   docs/chromite/swing-data-transfer.md "여러 결과 내보내기")
 * - 2026-12-29 테이블 열을 쓰는 형식에는 드라이버가 테이블을 알리지 않는 열도 테이블 열에 이음 (작업 1169,
 *   docs/chromite/swing-data-transfer.md "SQL 내보내기가 빼는 열")
 * - 2026-12-29 가져온 행에서 표가 읽지 않은 값을 열마다 셈({@link #getUnreadCells}). SQL 형식이 화면의 글을 값으로 썼다 (작업 1190,
 *   docs/chromite/swing-data-transfer.md "읽지 않은 값")
 * - 2026-12-29 배열과 구조체 안의 LOB를 읽음({@link #readNestedContents}). {@code '[CLOB]'}이 값으로 쓰였다 (작업 1224,
 *   docs/chromite/oracle-new-types.md)
 * - 2026-12-29 따로 저장하는 LOB 파일도 다 쓴 것만 남김({@link #saveContentToFile}): 값을 읽다가 실패하거나 취소하면 덮어쓰려던 옛 파일이
 *   없어지고 잘린 파일이 남았다 (작업 1318, docs/chromite/swing-data-transfer.md "실패한 내보내기는 다 된 것처럼 보이지 않음")
 * - 2027-01-02 시간대 없는 시각을 옵션의 시간대로 옮기지 않고 열에 있는 그대로 씀({@link WallTimeFormatterProfile}) (작업 1373,
 *   docs/chromite/exact-times.md "파일에 쓰는 시간대 없는 시각")
 */
@DBSerializable(StreamTransferConsumer.NODE_ID)
public class StreamTransferConsumer implements IDataTransferConsumer<StreamConsumerSettings, IStreamDataExporter> {

    private static final Log log = Log.getLog(StreamTransferConsumer.class);

    private static final String LOB_DIRECTORY_NAME = "files"; //$NON-NLS-1$
    private static final String PROP_FORMAT = "format"; //$NON-NLS-1$

    public static final String NODE_ID = "streamTransferConsumer";

    public static final String VARIABLE_DATASOURCE = "datasource";
    public static final String VARIABLE_CATALOG = "catalog";
    public static final String VARIABLE_SCHEMA = "schema";
    public static final String VARIABLE_TABLE = "table";
    public static final String VARIABLE_TIMESTAMP = "timestamp";
    public static final String VARIABLE_INDEX = "index";
    public static final String VARIABLE_DATE = "date";
    public static final String VARIABLE_PROJECT = "project";
    public static final String VARIABLE_CONN_TYPE = "connectionType";
    public static final String VARIABLE_SCRIPT_FILE = "scriptFilename";
    public static final String VARIABLE_YEAR = "year";
    public static final String VARIABLE_MONTH = "month";
    public static final String VARIABLE_DAY = "day";
    public static final String VARIABLE_HOUR = "hour";
    public static final String VARIABLE_MINUTE = "minute";

    public static final String[][] VARIABLES = {
        {VARIABLE_DATASOURCE, "source database datasource"},
        {VARIABLE_CATALOG, "source database catalog"},
        {VARIABLE_SCHEMA, "source database schema"},
        {VARIABLE_TABLE, "source database table"},
        {VARIABLE_INDEX, "index of current file (if split is used)"},
        {VARIABLE_PROJECT, "source database project"},
        {VARIABLE_CONN_TYPE, "source database connection type"},
        {VARIABLE_SCRIPT_FILE, "source script filename"},
        {VARIABLE_TIMESTAMP, "current timestamp"},
        {VARIABLE_DATE, "current date"},
        {VARIABLE_YEAR, "current year"},
        {VARIABLE_MONTH, "current month"},
        {VARIABLE_DAY, "current day"},
        {VARIABLE_HOUR, "current hour"},
        {VARIABLE_MINUTE, "current minute"},
    };

    public static final int OUT_FILE_BUFFER_SIZE = 100000;

    private IStreamDataExporter processor;
    private StreamConsumerSettings settings;
    private ConsumerRuntimeParameters runtimeParameters;
    private DBSDataContainer dataContainer;
    @Nullable
    private DBPProject project;

    private OutputStream outputStream;
    private ZipOutputStream zipStream;
    private PrintWriter writer;
    private int multiFileNumber;
    private long bytesWritten = 0;

    private DBDAttributeBinding[] columnMetas;
    private DBDAttributeBinding[] columnBindings;
    private Path lobDirectory;
    private long lobCount;
    private Path outputFile;
    // The folder the files go to: the chosen one, or the fallback one
    @Nullable
    private Path outputDirectory;
    // What a new name got behind the pattern's; the next parts of a split file keep it
    @Nullable
    private String fileNameSuffix;
    // While an exporter reads the content it will add to
    @Nullable
    private Path importedFile;
    private StreamExportSite exportSite;
    private Map<String, Object> processorProperties;
    private StringWriter outputBuffer;
    private boolean initialized = false;
    private boolean firstRow = true;
    private long fetchedRows;
    // By column name, in the order they were met
    private final Map<String, Long> errorCells = new LinkedHashMap<>();
    private final Map<String, Long> unreadCells = new LinkedHashMap<>();
    private TransferParameters parameters;

    private final List<Path> outputFiles = new ArrayList<>();
    // Written, but not under their names yet
    private final Map<Path, ExportFile> pendingFiles = new LinkedHashMap<>();
    private StatOutputStream statStream;
    
    public StreamTransferConsumer() {
    }

    protected long getBytesWritten() {
        return statStream == null ? 0 : statStream.getBytesWritten();
    }

    @Override
    public void fetchStart(@NotNull DBCSession session, @NotNull DBCResultSet resultSet, long offset, long maxRows) throws DBCException {
        if (!initialized) {
            // Can be invoked multiple times in case of per-segment transfer
            initExporter(session);
        }

        // Prepare columns
        columnMetas = DBUtils.getAttributeBindings(session, dataContainer, resultSet.getMeta());
        if (processor instanceof IDocumentDataExporter) {
            // These have the virtual columns already
            columnBindings = dataContainer instanceof DBDAttributeFilter filter ? filter.filterAttributeBindings(columnMetas) : columnMetas;
        } else {
            columnBindings = DTUtils.makeLeafAttributeBindings(session, dataContainer, resultSet, processor.usesTableColumns());
        }

        final StreamMappingContainer mapping = settings.getDataMapping(dataContainer);
        if (mapping != null && mapping.isComplete()) {
            // That's a dirty way of doing things ...
            columnBindings = Arrays.stream(columnBindings)
                .filter(attr -> {
                    final StreamMappingAttribute attribute = mapping.getAttribute(attr);
                    return attribute == null || attribute.getMappingType() == StreamMappingType.export;
                })
                .toArray(DBDAttributeBinding[]::new);
        }

        if (!initialized) {
            /*// For multi-streams export header only once
            if (!settings.isUseSingleFile() || parameters.orderNumber == 0) */{
                exportHeaderInFile(session);
            }
        }

        initialized = true;
    }

    @Override
    public void fetchRow(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) throws DBCException {
        fetchedRows++;
        Object[] targetRow = new Object[columnBindings.length];
        List<DBDContent> contents = new ArrayList<>();
        boolean exported = false;
        try {
            if (statStream != null) {
                // The writer hides write errors: stop at the first one, not after the last row
                checkWritten();
            }
            // Check for file split
            if (settings.isSplitOutFiles() && !parameters.isBinary && !firstRow) {
                writer.flush();
                if (bytesWritten >= settings.getMaxOutFileSize()) {
                    // First add footer for the previous file
                    exportFooterInFile(session.getProgressMonitor());
                    // Make new file with the header
                    createNewOutFile(session.getProgressMonitor());
                    exportHeaderInFile(session);
                }
            }

            // Get values
            Object[] srcRow = fetchRow(session, resultSet, columnMetas, contents);
            for (int i = 0; i < columnBindings.length; i++) {
                DBDAttributeBinding column = columnBindings[i];
                Object value = DBUtils.getAttributeValue(column, columnMetas, srcRow);
                if (value instanceof DBDValueError error) {
                    // Not an error of the export: a virtual column can't be left out of a table's export
                    if (processor.isColumnWritten(column) && errorCells.merge(column.getLabel(), 1L, Long::sum) == 1) {
                        log.warn("Values of column '" + column.getLabel() + "' are written as NULL: " + error.getErrorTitle());
                    }
                    value = null;
                }
                if (value instanceof UnreadValue unread) {
                    if (processor.isColumnWritten(column)) {
                        unreadCells.merge(column.getLabel(), 1L, Long::sum);
                    }
                    if (!processor.writesUnreadValues()) {
                        value = unread.text();
                    }
                }
                if ((value instanceof DBDCollection || value instanceof DBDComposite) && !DBUtils.isNullValue(value)
                    && processor.isColumnWritten(column) && DTUtils.ownsContents(resultSet)
                ) {
                    try {
                        readNestedContents(session.getProgressMonitor(), value, contents);
                    } catch (Exception e) {
                        throw createReadError(session, column, e);
                    }
                }
                if (value instanceof DBDContent content) {
                    // It can also be a part of a structure
                    contents.add(content);
                    // Check for binary type export
                    if (!ContentUtils.isTextContent(content)) {
                        switch (settings.getLobExtractType()) {
                            case SKIP:
                                // Set it it null
                                value = null;
                                break;
                            case INLINE:
                                // Just pass content to exporter
                                break;
                            case FILES:
                                if (!settings.isOutputClipboard()) {
                                    // Save content to file and pass file reference to exporter
                                    value = saveContentToFile(session.getProgressMonitor(), content);
                                }
                                break;
                        }
                    }
                    if (value == content && ArrayUtils.containsRef(targetRow, content) && DTUtils.ownsContents(resultSet)
                        && content instanceof DBDValueCloneable cloneable
                    ) {
                        // A virtual column can have the value of another column. The exporter releases each value it has written
                        value = cloneable.cloneValue(session.getProgressMonitor());
                        contents.add((DBDContent) value);
                    }
                }
                targetRow[i] = value;
            }
            // Export row
            processor.exportRow(session, resultSet, targetRow);
            exported = true;
            firstRow = false;
        } catch (DBCException e) {
            throw e;
        } catch (IOException e) {
            if (statStream != null) {
                checkWritten();
            }
            throw new DBCException("IO error", e);
        } catch (Throwable e) {
            throw new DBCException("Error while exporting table row", e);
        } finally {
            for (DBDContent content : contents) {
                // The exporter releases what it got, maybe later (it can write several rows at once)
                if (!exported || !ArrayUtils.containsRef(targetRow, content)) {
                    DTUtils.closeContents(resultSet, content);
                }
            }
        }
    }

    /**
     * The cells written as NULL because their values are errors, by column name.
     */
    @NotNull
    public Map<String, Long> getErrorCells() {
        return Collections.unmodifiableMap(errorCells);
    }

    /**
     * The cells whose values the result grid had not read ({@link UnreadValue}), by column name.
     */
    @NotNull
    public Map<String, Long> getUnreadCells() {
        return Collections.unmodifiableMap(unreadCells);
    }

    private void checkWritten() throws DBCException {
        try {
            statStream.checkFailure();
        } catch (IOException e) {
            throw createFetchError(e);
        }
    }

    @NotNull
    private DBCException createFetchError(@NotNull IOException e) {
        DBException error = createWriteError(e);
        return new DBCException(error.getMessage(), error.getCause());
    }

    @NotNull
    private DBException createWriteError(@NotNull IOException e) {
        return ExportFile.createError(DTMessages.stream_transfer_consumer_cannot_write_file,
            outputFile == null ? getObjectName() : outputFile, e);
    }

    private void exportHeaderInFile(@NotNull DBCSession session) throws DBCException {
        try {
            processor.exportHeader(session);
        } catch (DBCException e) {
            throw e;
        } catch (DBException e) {
            throw new DBCException("Error while exporting table header", e);
        } catch (IOException e) {
            throw new DBCException("IO error", e);
        }
    }

    private void exportFooterInFile(@NotNull DBRProgressMonitor monitor) throws DBException, IOException {
        if (processor != null) {
            processor.exportFooter(monitor);
        }
    }

    @Override
    public void fetchEnd(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) throws DBCException {
    }

    @Override
    public void close() {
    }
    
    private boolean resolveOverwriteBlobFileConflict(@NotNull String fileName) {
        BlobFileConflictBehavior behavior = runtimeParameters.blobFileConflictBehavior;
    
        if (behavior == BlobFileConflictBehavior.ASK) {
            List<String> forAllLabels = settings.isUseSingleFile()
                ? List.of(DTMessages.data_transfer_file_conflict_behavior_apply_to_all)
                : List.of(
                    DTMessages.data_transfer_file_conflict_behavior_apply_to_all,
                    DTMessages.data_transfer_file_conflict_behavior_apply_to_all_for_current_object
                );
            UserChoiceResponse response = DBWorkbench.getPlatformUI().showUserChoice(
                DTMessages.data_transfer_blob_file_conflict_title, NLS.bind(DTMessages.data_transfer_file_conflict_ask_message, fileName),
                List.of(
                    BlobFileConflictBehavior.PATCHNAME.title,
                    BlobFileConflictBehavior.OVERWRITE.title,
                    DTMessages.data_transfer_file_conflict_cancel
                ),
                forAllLabels, runtimeParameters.blobFileConflictPreviousChoice, 1
            );
            if (response.choiceIndex < 0) {
                throw new RuntimeException("Blob file name conflict behavior is not specified while " + fileName + " already exists");
            }
            if (response.choiceIndex > 1) {
                throw new RuntimeException("User cancel during existing file resolution for blob " + fileName);
            }
            behavior = new BlobFileConflictBehavior[] {
                BlobFileConflictBehavior.PATCHNAME,
                BlobFileConflictBehavior.OVERWRITE
            }[response.choiceIndex];
            
            runtimeParameters.blobFileConflictPreviousChoice = response.choiceIndex;
            if (response.forAllChoiceIndex != null) {
                runtimeParameters.blobFileConflictBehavior = behavior;
                runtimeParameters.dontDropBlobFileConflictBehavior = response.forAllChoiceIndex == 0;
            }
        }
        
        return behavior == BlobFileConflictBehavior.OVERWRITE;
    }

    private Path saveContentToFile(DBRProgressMonitor monitor, DBDContent content)
        throws IOException, DBException {
        DBDContentStorage contents = content.getContents(monitor);
        if (DBUtils.isNullValue(contents)) {
            return null;
        }
        if (lobDirectory == null) {
            lobDirectory = outputFile.resolveSibling(LOB_DIRECTORY_NAME);
            if (!Files.exists(lobDirectory)) {
                Files.createDirectory(lobDirectory);
            }
        }
        lobCount++;
        Boolean extractImages = (Boolean) processorProperties.get(StreamConsumerSettings.PROP_EXTRACT_IMAGES);
        String fileExt = (extractImages != null && extractImages) ? ".jpg" : ".data";
        Path lobFile = makeLobFileName(null, fileExt);
        if (Files.isRegularFile(lobFile)) {
            if (!resolveOverwriteBlobFileConflict(lobFile.getFileName().toString())) {
                lobFile = makeLobFileName("-" + System.currentTimeMillis(), fileExt);
            }
        }
        
        try (InputStream cs = contents.getContentStream()) {
            if (Files.exists(lobFile)) {
                // Only for an old file: syncing a file for every row would make the export slow
                try (ExportFile file = ExportFile.open(lobFile, false)) {
                    try (OutputStream out = file.openStream(false)) {
                        cs.transferTo(out);
                    }
                    if (!monitor.isCanceled()) {
                        file.commit();
                    }
                }
            } else {
                writeNewLobFile(monitor, cs, lobFile);
            }
        }

        return lobFile;
    }

    /**
     * Writes a file that does not exist yet. Nothing stays of one that was not written to its end: it would look complete.
     */
    private static void writeNewLobFile(@NotNull DBRProgressMonitor monitor, @NotNull InputStream content, @NotNull Path lobFile)
        throws IOException {
        OutputStream out = Files.newOutputStream(lobFile, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        boolean complete = false;
        try {
            try (out) {
                content.transferTo(out);
            }
            complete = !monitor.isCanceled();
        } finally {
            if (!complete) {
                try {
                    Files.delete(lobFile);
                } catch (IOException e) {
                    log.warn("Can't delete " + lobFile + ", which holds a part of a value", e);
                }
            }
        }
    }

    private Path makeLobFileName(String suffix, String fileExt) {
        String name = outputFile.getFileName().toString() + "-" + lobCount;
        if (CommonUtils.isNotEmpty(suffix)) {
            name += suffix;
        }
        return lobDirectory.resolve(name + fileExt); //$NON-NLS-1$ //$NON-NLS-2$
    }

    private void initExporter(DBCSession session) throws DBCException {
        if (session instanceof DBDFormatSettingsExt formatSettings) {
            DBDDataFormatterProfile profile = settings.getFormatterProfile();
            formatSettings.setDataFormatterProfile(new WallTimeFormatterProfile(profile == null ? session.getDataFormatterProfile() : profile));
        }
        try {
            exportSite = new StreamExportSite();

            // Open output streams
            outputFile = isFileOutput() ? makeOutputFile(session.getProgressMonitor()) : null;

            if (isClipboardOutput()) {
                this.outputBuffer = new StringWriter(2048);
                this.writer = new PrintWriter(this.outputBuffer, true);
            } else {
                openOutputStreams(session.getProgressMonitor());
            }
        } catch (IOException e) {
            throw createFetchError(e);
        }

        try {
            // init exporter
            processor.init(exportSite);
        } catch (DBException e) {
            throw new DBCException("Can't initialize data exporter", e);
        }
    }

    /**
     * A binary format has no text for the clipboard: it is always written to a file.
     */
    private boolean isClipboardOutput() {
        return settings.isOutputClipboard() && !parameters.isBinary;
    }

    private boolean isFileOutput() {
        return parameters.exportToStream == null && !isClipboardOutput();
    }

    private void closeExporter() throws IOException {
        try {
            if (processor != null) {
                IStreamDataExporter exporter = processor;
                processor = null;
                try {
                    if (exportSite != null) {
                        exportSite.flush();
                    }
                } finally {
                    // It may write (a workbook) and holds temporary files
                    exporter.dispose();
                }
            }
        } finally {
            closeOutputStreams();
        }
    }
    
    private DataFileConflictBehavior prepareDataFileConflictBehavior(String fileName) {
        DataFileConflictBehavior behavior = runtimeParameters.dataFileConflictBehavior;
        
        if (behavior == DataFileConflictBehavior.ASK) {
            List<String> forAllLabels = settings.isUseSingleFile()
                ? List.of()
                : List.of(DTMessages.data_transfer_file_conflict_behavior_apply_to_all);
            UserChoiceResponse response = DBWorkbench.getPlatformUI().showUserChoice(
                DTMessages.data_transfer_file_conflict_ask_title, NLS.bind(DTMessages.data_transfer_file_conflict_ask_message, fileName),
                Arrays.asList(
                    processor instanceof IAppendableDataExporter ? DataFileConflictBehavior.APPEND.title : null,
                    DataFileConflictBehavior.PATCHNAME.title,
                    DataFileConflictBehavior.OVERWRITE.title,
                    DTMessages.data_transfer_file_conflict_cancel
                ),
                forAllLabels, runtimeParameters.dataFileConflictPreviousChoice, 2
            );
            if (response.choiceIndex > 2) {
                throw new RuntimeException("User cancel during existing file resolution for data " + fileName);
            }
            if (response.choiceIndex < 0) {
                throw new RuntimeException("Data file name conflict behavior is not specified while " + fileName + " already exists");
            }
            behavior = new DataFileConflictBehavior[] {
                DataFileConflictBehavior.APPEND,
                DataFileConflictBehavior.PATCHNAME,
                DataFileConflictBehavior.OVERWRITE
            }[response.choiceIndex];
            
            runtimeParameters.dataFileConflictPreviousChoice = response.choiceIndex;
            if (response.forAllChoiceIndex != null || settings.isUseSingleFile()) {
                runtimeParameters.dataFileConflictBehavior = behavior;
            }
        }

        if (behavior == DataFileConflictBehavior.APPEND
            && (!(processor instanceof IAppendableDataExporter) || settings.isCompressResults())
        ) {
            // if we still want to append but the file is non-appendable (a ZIP file never is), so it should be patchnamed
            behavior = DataFileConflictBehavior.PATCHNAME;
        }
        
        return behavior;
    }

    /**
     * Lets the exporter read the content it will add to.
     *
     * @return whether the new rows go behind that content; the exporter writes the old content again otherwise
     */
    private boolean importContent(@NotNull Path content) throws IOException {
        if (!(processor instanceof IAppendableDataExporter exporter)) {
            return true;
        }
        importedFile = content;
        try {
            exporter.importData(exportSite);
        } catch (DBException e) {
            throw new IOException(e.getMessage(), e);
        } finally {
            importedFile = null;
        }
        return !exporter.shouldTruncateOutputFileBeforeExport();
    }
    
    private void openOutputStreams(DBRProgressMonitor monitor) throws IOException {
        OutputStream stream;
        if (parameters.exportToStream != null) {
            stream = parameters.exportToStream;
        } else {
            // All consequent sources in a session should be appended to the first file
            Map<Path, ExportFile> files = settings.isUseSingleFile() ? runtimeParameters.singleFiles : pendingFiles;
            ExportFile file = files.get(outputFile);
            boolean append = false;
            if (file != null) {
                append = importContent(file.getContent());
            } else {
                boolean taken = !runtimeParameters.takeFile(outputFile);
                if (taken || Files.exists(outputFile) && !Files.isDirectory(outputFile)) {
                    DataFileConflictBehavior behavior = prepareDataFileConflictBehavior(outputFile.getFileName().toString());
                    if (taken && (behavior != DataFileConflictBehavior.APPEND || !runtimeParameters.takeCompleteFile(outputFile))) {
                        // Overwriting is meant for the file of an earlier export, not for that of another source of this one
                        behavior = DataFileConflictBehavior.PATCHNAME;
                    }
                    switch (behavior) {
                        case APPEND -> append = importContent(outputFile);
                        case PATCHNAME -> outputFile = makeNewOutputFile(monitor);
                        case OVERWRITE -> {
                            // The old file stays until the new one is complete
                        }
                        default -> throw new RuntimeException("Unexpected data file conflict behavior");
                    }
                }
                file = ExportFile.open(outputFile, append);
                files.put(outputFile, file);
                if (settings.isUseSingleFile() && settings.isCompressResults()) {
                    file.setZipEntryName(getOutputFileName());
                }
            }
            log.debug("Export to the file \"" + outputFile + "\"");
            stream = file.openStream(append);
        }

        this.outputStream = new BufferedOutputStream(stream, OUT_FILE_BUFFER_SIZE);
        this.outputStream = this.statStream = new StatOutputStream(outputStream);

        if (settings.isCompressResults() && !settings.isUseSingleFile()) {
            log.debug("\tUse ZIP compression");
            this.zipStream = new ZipOutputStream(this.outputStream);
            this.zipStream.putNextEntry(new ZipEntry(getOutputFileName()));
            this.outputStream = zipStream;
        }

        // If we need to split files - use stream wrapper to calculate file size
        if (settings.isSplitOutFiles()) {
            this.outputStream = new OutputStreamStatProxy(this.outputStream);
        }

        // Check for BOM and write it to the stream
        if (!parameters.isBinary && settings.isOutputEncodingBOM()) {
            log.debug("\tInsert BOM into output stream");
            try {
                final ByteOrderMark bom = ByteOrderMark.fromCharset(settings.getOutputEncoding());
                outputStream.write(bom.getBytes());
                outputStream.flush();
            } catch (IllegalArgumentException e) {
                log.debug("Error writing byte order mask", e);
            }
        }

        if (!parameters.isBinary) {
            this.writer = new PrintWriter(new OutputStreamWriter(this.outputStream, settings.getOutputEncoding()), true);
        }
    }

    private void closeOutputStreams() throws IOException {
        if (outputStream == null) {
            return;
        }
        log.debug("\tClose output stream");
        try {
            if (this.writer != null) {
                this.writer.flush();
            }
            if (zipStream != null) {
                zipStream.closeEntry();
                zipStream.finish();
            }
            outputStream.flush();
        } finally {
            zipStream = null;
            OutputStream stream = outputStream;
            outputStream = null;
            stream.close();
        }
        // An error the writer hid
        statStream.checkFailure();
    }

    private void createNewOutFile(DBRProgressMonitor monitor) throws DBCException {
        try {
            closeOutputStreams();

            bytesWritten = 0;
            multiFileNumber++;
            outputFile = makeOutputFile(monitor);

            openOutputStreams(monitor);
        } catch (IOException e) {
            throw createFetchError(e);
        }
    }

    @Override
    public void initTransfer(
        @NotNull DBSObject sourceObject,
        @Nullable StreamConsumerSettings settings,
        @NotNull TransferParameters parameters,
        @Nullable IStreamDataExporter processor,
        @Nullable Map<String, Object> processorProperties,
        @Nullable DBPProject project
    ) {
        this.dataContainer = (DBSDataContainer) sourceObject;
        this.parameters = parameters;
        this.processor = processor;
        this.settings = settings;
        this.processorProperties = processorProperties;
        this.project = project;
        this.initialized = false;
        this.firstRow = true;
        this.fetchedRows = 0;
        this.multiFileNumber = 0;
        this.bytesWritten = 0;
        this.outputDirectory = null;
        this.fileNameSuffix = null;
        this.statStream = null;
        this.outputFiles.clear();
        
        if (runtimeParameters == null) {
            runtimeParameters = settings.prepareRuntimeParameters();
        } else {
            runtimeParameters.initForConsumer();
        }
    }
    
    @Override
    public void setRuntimeParameters(Object runtimeParameters) {
        if (runtimeParameters instanceof ConsumerRuntimeParameters crp) {
            this.runtimeParameters = crp;
        } else {
            throw new IllegalStateException("Unsupported stream transfer consumer runtime parameters " + runtimeParameters);
        }
    }

    @Override
    public void startTransfer(DBRProgressMonitor monitor) throws DBException {
        if (!isFileOutput()) {
            return;
        }
        // Before the query runs: a report that can't be written must not take its hours first
        Path file;
        try {
            file = makeOutputFile(monitor);
        } catch (IOException e) {
            throw ExportFile.createError(DTMessages.stream_transfer_consumer_cannot_write_folder, getOutputFolder(), e);
        }
        DataFileConflictBehavior behavior = runtimeParameters.dataFileConflictBehavior;
        if (behavior == DataFileConflictBehavior.OVERWRITE || behavior == DataFileConflictBehavior.APPEND) {
            try {
                ExportFile.open(file, behavior == DataFileConflictBehavior.APPEND).discard();
            } catch (IOException e) {
                throw ExportFile.createError(file, e);
            }
        }
    }

    /**
     * Puts the written files under their names.
     */
    private void commitOutput(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (monitor.isCanceled()) {
            throw new DBInterruptedException("Data transfer was canceled");
        }
        Map<Path, ExportFile> files = settings.isUseSingleFile() ? runtimeParameters.singleFiles : pendingFiles;
        for (Map.Entry<Path, ExportFile> file : files.entrySet()) {
            try {
                file.getValue().commit();
            } catch (IOException e) {
                throw ExportFile.createError(file.getKey(), e);
            }
            runtimeParameters.completeFile(file.getKey());
            outputFiles.add(file.getKey());
        }
        files.clear();
    }

    /**
     * Leaves no trace of the files that were not finished; a file they were to replace is as it was. For a single file of
     * several sources too.
     *
     * @param error the error of the export, which gets what could not be undone
     */
    public void discardOutput(@NotNull Throwable error) {
        for (Map<Path, ExportFile> files : List.of(pendingFiles, runtimeParameters.singleFiles)) {
            for (Map.Entry<Path, ExportFile> file : files.entrySet()) {
                try {
                    file.getValue().discard();
                } catch (Exception e) {
                    log.warn("Can't undo the failed export to " + file.getKey(), e);
                    error.addSuppressed(e);
                }
            }
            files.clear();
        }
    }

    @Override
    public void finishTransfer(
        @NotNull DBRProgressMonitor monitor,
        @Nullable Throwable error,
        @Nullable DBTTask task,
        boolean last
    ) throws DBException {
        if (error != null) {
            try {
                closeExporter();
            } catch (Exception e) {
                log.debug("Error closing data exporter after failed transfer", e);
                if (e != error) {
                    error.addSuppressed(e);
                }
            }
            discardOutput(error);
            return;
        }

        if (!last) {
            // The caller finishes the transfer with the error if one is thrown here
            if (!initialized) {
                throw new DBException(DTMessages.stream_transfer_consumer_no_result_set);
            }
            try {
                exportFooterInFile(monitor);
                closeExporter();
            } catch (IOException e) {
                throw createWriteError(e);
            }
            if (!settings.isUseSingleFile()) {
                commitOutput(monitor);
            }
            return;
        }

        if (settings.isUseSingleFile()) {
            try {
                commitOutput(monitor);
            } catch (DBException e) {
                discardOutput(e);
                throw e;
            }
        }

        if (isClipboardOutput()) {
            if (outputBuffer != null) {
                String strContents = outputBuffer.toString();
                DBWorkbench.getPlatformUI().copyTextToClipboard(strContents, parameters.isHTML);
                outputBuffer = null;
            }
        }

        DBException failure = null;
        final DataTransferRegistry registry = DataTransferRegistry.getInstance();
        for (Map.Entry<String, Map<String, Object>> entry : settings.getEventProcessors().entrySet()) {
            final DataTransferEventProcessorDescriptor descriptor = registry.getEventProcessorById(entry.getKey());
            if (descriptor == null) {
                log.debug("Can't find event processor '" + entry.getKey() + "'");
                continue;
            }
            try {
                final IDataTransferEventProcessor<StreamTransferConsumer> processor = descriptor.create();

                // Batch processors run once from the task handler.
                if (processor instanceof IDataTransferBatchEventProcessor<?>) {
                    continue;
                }
                processor.processEvent(monitor, IDataTransferEventProcessor.Event.FINISH, this, task, entry.getValue());
            } catch (DBException e) {
                DBWorkbench.getPlatformUI().showError(
                    "Transfer event processor",
                    "Error executing data transfer event processor '" + descriptor.getLabel() + "'",
                    e
                );
                log.error("Error executing event processor '" + descriptor.getLabel() + "'", e);
                if (failure == null) {
                    failure = e;
                } else {
                    failure.addSuppressed(e);
                }
            }
        }

        if (failure != null) {
            throw failure;
        }
    }

    @Override
    public Object getTargetObject() {
        return null;
    }

    @Nullable
    @Override
    public Object getTargetObjectContainer() {
        return null;
    }

    @Override
    public String getObjectName() {
        return settings.isOutputClipboard() ? "Clipboard" : getOutputFileName();
    }

    @Override
    public String getObjectFullName(@NotNull DBRProgressMonitor monitor) throws IOException {
        if (settings.isOutputClipboard()) {
            return getObjectName();
        }
        return DBFUtils.convertPathToString(makeOutputFile(monitor));
    }

    @Override
    public DBPImage getObjectIcon() {
        return null;
    }

    @Override
    public String getObjectContainerName() {
        return settings.isOutputClipboard() ? "Clipboard" : getOutputFolder();
    }

    @Override
    public DBPImage getObjectContainerIcon() {
        return settings.isOutputClipboard() ? DBIcon.TYPE_TEXT : DBIcon.TREE_FOLDER;
    }

    @Override
    public boolean isConfigurationComplete() {
        return true;
    }

    public boolean isBeforeFirstRow() {
        return firstRow;
    }

    @NotNull
    public String getOutputFolder() {
        return translatePattern(settings.getOutputFolder());
    }

    @NotNull
    public List<Path> getOutputFiles() {
        return outputFiles;
    }

    @NotNull
    public String getOutputFileName() {
        return getOutputFileName(null);
    }
    
    @NotNull
    private String getPatternFileName() {
        return CommonUtils.notNull(
            runtimeParameters.outputFileNameToReuse,
            translatePattern(settings.getOutputFilePattern()).trim()
        );
    }

    @NotNull
    private String getOutputFileName(@Nullable String suffix) {
        Object extension = processorProperties == null ? null : processorProperties.get(StreamConsumerSettings.PROP_FILE_EXTENSION);
        String fileName = getPatternFileName();
        // Can't rememeber why did we need this. It breaks file names in case of multiple tables export (#6911)
        // if (parameters.orderNumber > 0 && !settings.isUseSingleFile()) {
        //    fileName += "_" + String.valueOf(parameters.orderNumber + 1);
        //}
        if (CommonUtils.isNotEmpty(suffix)) {
            fileName += suffix;
        }

        if (multiFileNumber > 0) {
            fileName += "_" + (multiFileNumber + 1);
        }
        if (extension != null) {
            return fileName + "." + extension;
        } else {
            return fileName;
        }
    }

    @NotNull
    public Path makeOutputFile(@NotNull DBRProgressMonitor monitor) throws IOException {
        return makeOutputFile(monitor, fileNameSuffix);
    }

    /**
     * Makes a name that no file and no source of this transfer has.
     */
    @NotNull
    private Path makeNewOutputFile(@NotNull DBRProgressMonitor monitor) throws IOException {
        long time = System.currentTimeMillis();
        String suffix;
        Path file;
        do {
            suffix = "-" + time++;
            file = makeOutputFile(monitor, suffix);
        } while (Files.exists(file) || !runtimeParameters.takeFile(file));
        if (settings.isUseSingleFile()) {
            runtimeParameters.outputFileNameToReuse = getPatternFileName() + suffix;
        } else {
            fileNameSuffix = suffix;
        }
        return file;
    }
    
    @NotNull
    private Path makeOutputFile(@NotNull DBRProgressMonitor monitor, @Nullable String suffix) throws IOException {
        if (outputDirectory != null) {
            return makeOutputFile(suffix, outputDirectory);
        }
        Path directory = resolveOutputFolder(monitor, getOutputFolder());
        Path file = makeOutputFile(suffix, directory);
        if (!Files.exists(file)) {
            try {
                ExportFile.checkFolder(directory);
            } catch (IOException e) {
                if (!runtimeParameters.fallbackFolderAllowed) {
                    throw e;
                }
                log.warn("Can't write to the output folder " + directory + ", the fallback folder is used", e);
                directory = resolveOutputFolder(monitor, getFallbackOutputFolder());
                file = makeOutputFile(suffix, directory);
            }
        }
        outputDirectory = directory;
        return file;
    }

    @NotNull
    private Path makeOutputFile(@Nullable String suffix, @NotNull Path directory) {
        String fileName = getOutputFileName(suffix);
        if (settings.isCompressResults()) {
            fileName += ".zip";
        }
        return directory.resolve(fileName);
    }

    @NotNull
    private Path resolveOutputFolder(@NotNull DBRProgressMonitor monitor, @NotNull String outputFolder) throws IOException {
        Path dir;
        try {
            dir = DBFUtils.resolvePathFromString(monitor, getProject(), outputFolder);
        } catch (Exception e) {
            log.error("Error resolving output folder", e);
            throw new IOException(e.getMessage(), e);
        }
        if (!Files.exists(dir)) {
            try {
                Files.createDirectories(dir);
            } catch (IOException e) {
                log.error("Error creating output folder", e);
                throw new IOException(e.getMessage(), e);
            }
        }
        return dir;
    }

    @Nullable
    private String getTargetName() {
        StreamMappingContainer mapping = settings.getDataMapping(dataContainer);
        return mapping == null ? null : mapping.getTargetName();
    }

    @NotNull
    public String translatePattern(@NotNull String pattern) {
        return GeneralUtils.replaceVariables(pattern, getVariablesResolver());
    }

    /**
     * The variables of the output settings: file name, folder, command after the transfer.
     */
    @NotNull
    public IVariableResolver getVariablesResolver() {
        final Date ts;
        if (parameters.startTimestamp != null) {
            // Use saved timestamp (#7352)
            ts = parameters.startTimestamp;
        } else {
            ts = new Date();
        }

        return name -> {
            switch (name) {
                case VARIABLE_DATASOURCE: {
                    if (settings.isUseSingleFile()) {
                        return "";
                    }
                    return stripObjectName(dataContainer.getDataSource().getContainer().getName());
                }
                case VARIABLE_CATALOG: {
                    if (settings.isUseSingleFile()) {
                        return "";
                    }
                    DBSCatalog catalog = DBUtils.getParentOfType(DBSCatalog.class, dataContainer);
                    return catalog == null ? "" : stripObjectName(catalog.getName());
                }
                case VARIABLE_SCHEMA: {
                    if (settings.isUseSingleFile()) {
                        return "";
                    }
                    DBSSchema schema = DBUtils.getParentOfType(DBSSchema.class, dataContainer);
                    if (schema != null) {
                        return stripObjectName(schema.getName());
                    }
                    // Try catalog (#7506)
                    DBSCatalog catalog = DBUtils.getParentOfType(DBSCatalog.class, dataContainer);
                    return catalog == null ? "" : stripObjectName(catalog.getName());
                }
                case VARIABLE_TABLE: {
                    if (settings.isUseSingleFile()) {
                        return DTConstants.DEFAULT_TABLE_NAME_EXPORT;
                    }
                    if (dataContainer == null) {
                        return null;
                    }
                    String tableName = getTargetName();
                    if (tableName != null) {
                        return stripObjectName(tableName);
                    }
                    if (dataContainer instanceof SQLQueryContainer) {
                        tableName = DTUtils.getTableNameFromQueryContainer(dataContainer.getDataSource(), (SQLQueryContainer) dataContainer);
                        if (CommonUtils.isEmpty(tableName)) {
                            tableName = DTUtils.getTargetContainersNameFromQuery((SQLQueryContainer) dataContainer);
                        }
                    } else {
                        tableName = DTUtils.getTableName(dataContainer.getDataSource(), dataContainer, true);
                    }
                    if (CommonUtils.isEmpty(tableName)) {
                        if (parameters.orderNumber > 0) {
                            tableName = DTConstants.DEFAULT_TABLE_NAME_EXPORT + "_" + parameters.orderNumber;
                        } else {
                            tableName = DTConstants.DEFAULT_TABLE_NAME_EXPORT;
                        }
                    }
                    return stripObjectName(tableName);
                }
                case VARIABLE_TIMESTAMP:
                    try {
                        SimpleDateFormat sdf = new SimpleDateFormat(settings.getOutputTimestampPattern());
                        return sdf.format(ts);
                    } catch (Exception e) {
                        log.error(e);
                        return "BAD_TIMESTAMP";
                    }
                case VARIABLE_DATE:
                    return RuntimeUtils.getCurrentDate();
                case VARIABLE_YEAR:
                    return new SimpleDateFormat("yyyy").format(ts);
                case VARIABLE_MONTH:
                    return new SimpleDateFormat("MM").format(ts);
                case VARIABLE_DAY:
                    return new SimpleDateFormat("dd").format(ts);
                case VARIABLE_HOUR:
                    return new SimpleDateFormat("HH").format(ts);
                case VARIABLE_MINUTE:
                    return new SimpleDateFormat("mm").format(ts);
                case VARIABLE_INDEX:
                    return String.valueOf(parameters.orderNumber + 1);
                case VARIABLE_PROJECT: {
                    if (dataContainer == null) {
                        return null;
                    }
                    DBPProject project = DBUtils.getObjectOwnerProject(dataContainer);
                    return project == null ? "" : project.getName();
                }
                case VARIABLE_SCRIPT_FILE: {
                    final SQLQueryContainer container = DBUtils.getAdapter(SQLQueryContainer.class, dataContainer);
                    if (container != null) {
                        final Path file = container.getScriptContext().getSourceFile();
                        if (file != null) {
                            String filename = file.getFileName().toString();
                            if (filename.indexOf('.') >= 0) {
                                filename = filename.substring(0, filename.lastIndexOf('.'));
                            }
                            return filename;
                        }
                    }
                    break;
                }
                case VARIABLE_CONN_TYPE:
                    if (dataContainer == null) {
                        return null;
                    }
                    return dataContainer.getDataSource().getContainer().getConnectionConfiguration().getConnectionType().getId();
            }
            final SQLQueryContainer container = DBUtils.getAdapter(SQLQueryContainer.class, dataContainer);
            if (container != null) {
                return CommonUtils.toString(container.getQueryParameters().get(name));
            }
            return null;
        };
    }

    private static String stripObjectName(String name) {
        StringBuilder result = new StringBuilder();
        boolean lastUnd = false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                result.append(c);
                lastUnd = false;
            } else if (c == '_' || !lastUnd) {
                result.append('_');
                lastUnd = true;
            }
            if (result.length() >= 64) {
                break;
            }
        }
        return result.toString();
    }

    @Override
    public DBSObject getDatabaseObject() {
        return null;
    }

    @Override
    public DBPDataSourceContainer getDataSourceContainer() {
        return null;
    }

    @Nullable
    @Override
    public DBPProject getProject() {
        return project;
    }

    @NotNull
    private Object[] fetchRow(
        @NotNull DBCSession session,
        @NotNull DBCResultSet resultSet,
        @NotNull DBDAttributeBinding[] attributes,
        @NotNull List<DBDContent> contents
    ) throws DBCException {
        int columnCount = attributes.length; // Column count without virtual columns

        Object[] row = new Object[columnCount];
        for (int i = 0 ; i < columnCount; i++) {
            DBDAttributeBinding attribute = attributes[i];
            DBSAttributeBase metaAttr = attribute.getMetaAttribute();
            if (metaAttr == null) {
                continue;
            }
            try {
                row[i] = attribute.getValueHandler().fetchValueObject(session, resultSet, metaAttr, attribute.getOrdinalPosition());
            } catch (Exception e) {
                throw createReadError(session, metaAttr, e);
            }
            if (row[i] instanceof DBDContent content) {
                contents.add(content);
            }
        }
        return row;
    }

    /**
     * Puts the text or the bytes of the LOBs in an array or a structure in their place: the display text, which the formats
     * write, has only their kind ({@code [CLOB]}).
     *
     * @param contents receives the LOBs, to release them
     */
    private void readNestedContents(
        @NotNull DBRProgressMonitor monitor,
        @NotNull Object value,
        @NotNull List<DBDContent> contents
    ) throws DBCException {
        if (value instanceof DBDCollection collection) {
            for (int i = 0; i < collection.getItemCount(); i++) {
                Object item = collection.getItem(i);
                if (DBUtils.isNullValue(item)) {
                    continue;
                }
                if (item instanceof DBDContent content && !(content instanceof DBDContentCached)) {
                    collection.setItem(i, readNestedContent(monitor, content, contents));
                } else {
                    readNestedContents(monitor, item, contents);
                }
            }
        } else if (value instanceof DBDComposite composite) {
            for (DBSAttributeBase attribute : composite.getAttributes()) {
                Object item = composite.getAttributeValue(attribute);
                if (DBUtils.isNullValue(item)) {
                    continue;
                }
                if (item instanceof DBDContent content && !(content instanceof DBDContentCached)) {
                    composite.setAttributeValue(attribute, readNestedContent(monitor, content, contents));
                } else {
                    readNestedContents(monitor, item, contents);
                }
            }
        }
    }

    @Nullable
    private Object readNestedContent(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBDContent content,
        @NotNull List<DBDContent> contents
    ) throws DBCException {
        contents.add(content);
        if (ContentUtils.isTextContent(content)) {
            return ContentUtils.getContentStringValue(monitor, content);
        }
        return settings.getLobExtractType() == StreamConsumerSettings.LobExtractType.SKIP ? null
            : ContentUtils.getContentBinaryValue(monitor, content);
    }

    /**
     * A value that can't be read fails the export: a NULL in its place would be a wrong value nobody notices. A driver's
     * message may repeat the value, so the error says only the place and the kind of the error.
     */
    @NotNull
    private DBCException createReadError(@NotNull DBCSession session, @NotNull DBSAttributeBase attribute, @NotNull Exception e) {
        if (DBExecUtils.isExecutionCanceled(session.getDataSource(), e) || DBExecUtils.isConnectionLost(session.getDataSource(), e)) {
            return e instanceof DBCException dbcException ? dbcException : new DBCException(e.getMessage(), e);
        }
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String kind = root.getClass().getSimpleName();
        if (root instanceof SQLException sqlException && !CommonUtils.isEmpty(sqlException.getSQLState())) {
            kind += " " + sqlException.getSQLState();
        }
        return new DBCException(NLS.bind(DTMessages.stream_transfer_consumer_cannot_read_value,
            new Object[]{fetchedRows, attribute.getName(), kind}));
    }

    @NotNull
    public StreamConsumerSettings getSettings() {
        return settings;
    }

    @NotNull
    private static String getFallbackOutputFolder() {
        final DBPPreferenceStore prefs = DTActivator.getDefault().getPreferences();
        final String value = prefs.getString(DTConstants.PREF_FALLBACK_OUTPUT_DIRECTORY);

        if (CommonUtils.isEmpty(value)) {
            return DTConstants.DEFAULT_FALLBACK_OUTPUT_DIRECTORY;
        } else {
            return value;
        }
    }

    private class StreamExportSite implements IStreamDataExporterSite {
        @Override
        public DBPNamedObject getSource() {
            return dataContainer;
        }

        @Nullable
        @Override
        public String getTargetName() {
            return StreamTransferConsumer.this.getTargetName();
        }

        @Override
        public DBDDisplayFormat getExportFormat() {
            Object formatProp = processorProperties.get(PROP_FORMAT);
            if (formatProp != null) {
               return DBDDisplayFormat.valueOf(formatProp.toString().toUpperCase(Locale.ENGLISH));
            }
            return settings.getValueFormat();
        }

        @Override
        public Map<String, Object> getProperties() {
            return processorProperties;
        }

        @Override
        public DBDAttributeBinding[] getAttributes() {
            return columnBindings;
        }

        @Override
        public OutputStream getOutputStream() {
            return outputStream;
        }

        @Nullable
        @Override
        public Path getOutputFile() {
            return importedFile != null ? importedFile : outputFile;
        }

        @Override
        public PrintWriter getWriter() {
            return writer;
        }

        @Override
        public void flush() throws IOException {
            if (writer != null) {
                writer.flush();
            }
            if (outputStream != null) {
                outputStream.flush();
            }
        }

        @Override
        public void writeBinaryData(@NotNull DBDContentStorage cs) throws IOException {
            if (parameters.isBinary) {
                try (final InputStream stream = cs.getContentStream()) {
                    IOUtils.copyStream(stream, exportSite.getOutputStream());
                }
            } else {
                exportSite.flush();
                writeBinaryText(cs, writer);
            }
        }

        @Override
        public void writeBinaryText(@NotNull DBDContentStorage cs, @NotNull Writer textWriter, boolean escaped) throws IOException {
            try (final InputStream stream = cs.getContentStream()) {
                final DBPDataSource dataSource = dataContainer.getDataSource();
                switch (settings.getLobEncoding()) {
                    case BASE64: {
                        Base64.encode(stream, cs.getContentLength(), textWriter);
                        break;
                    }
                    case HEX: {
                        textWriter.write("0x"); //$NON-NLS-1$
                        byte[] buffer = new byte[5000];
                        for (; ; ) {
                            int count = stream.read(buffer);
                            if (count <= 0) {
                                break;
                            }
                            GeneralUtils.writeBytesAsHex(textWriter, buffer, 0, count);
                        }
                        break;
                    }
                    case NATIVE: {
                        if (dataSource != null) {
                            ByteArrayOutputStream buffer = new ByteArrayOutputStream((int) cs.getContentLength());
                            IOUtils.copyStream(stream, buffer);

                            final byte[] bytes = buffer.toByteArray();
                            final String binaryString = dataSource.getSQLDialect().getNativeBinaryFormatter().toString(bytes, 0, bytes.length);
                            textWriter.write(binaryString);
                        }
                        break;
                    }
                    case BINARY:
                    default: {
                        // One decoder over the whole stream: a character can straddle two reads, and decoding
                        // each read on its own turned both parts into U+FFFD
                        final Reader reader = new InputStreamReader(stream, cs.getCharset());
                        char[] readBuffer = new char[1000];
                        for (; ; ) {
                            int count = reader.read(readBuffer);
                            if (count <= 0) {
                                break;
                            }
                            String content = new String(readBuffer, 0, count);
                            textWriter.write(escaped ? JSONUtils.escapeJsonString(content) : content);
                        }
                    }
                    break;
                }
            }
        }

        @NotNull
        @Override
        public String getOutputEncoding() {
            return settings == null ? StandardCharsets.UTF_8.displayName() : settings.getOutputEncoding();
        }
    }

    private class OutputStreamStatProxy extends OutputStream {
        private final OutputStream out;
        OutputStreamStatProxy(OutputStream outputStream) {
            this.out = outputStream;
        }

        @Override
        public void write(int b) throws IOException {
            this.out.write(b);
            bytesWritten++;
        }

        @Override
        public void write(@NotNull byte[] b) throws IOException {
            this.out.write(b);
            bytesWritten += b.length;
        }

        @Override
        public void write(@NotNull byte[] b, int off, int len) throws IOException {
            this.out.write(b, off, len);
            bytesWritten += len;
        }

        @Override
        public void flush() throws IOException {
            out.flush();
        }

        @Override
        public void close() throws IOException {
            out.close();
        }

    }

    public static class ObjectSerializer implements DTObjectSerializer<DBTTask, StreamTransferConsumer> {

        @Override
        public void serializeObject(@NotNull DBRRunnableContext runnableContext, @NotNull DBTTask context, @NotNull StreamTransferConsumer object, @NotNull Map<String, Object> state) {
        }

        @Override
        public StreamTransferConsumer deserializeObject(@NotNull DBRRunnableContext runnableContext, @NotNull SerializerContext serializeContext, @NotNull DBTTask objectContext, @NotNull Map<String, Object> state) throws DBException {
            return new StreamTransferConsumer();
        }
    }

}
