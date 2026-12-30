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
package com.seizia.chromite.tools.transfer.stream.importer;

import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBFetchProgress;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDDataReceiver;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.impl.local.LocalStatement;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.tools.transfer.IDataTransferConsumer;
import com.seizia.chromite.tools.transfer.database.DatabaseTransferConsumer;
import com.seizia.chromite.tools.transfer.database.DatabaseTransferUtils;
import com.seizia.chromite.tools.transfer.internal.DTMessages;
import com.seizia.chromite.tools.transfer.stream.*;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.Pair;
import org.jkiss.utils.csv.CSVParser;
import org.jkiss.utils.csv.CSVReader;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * CSV importer
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 고른 인코딩의 글이 아닌 파일은 오류로 끝남({@link ImportFileReader}). 읽지 못한 바이트가 U+FFFD로 저장되었다
 *   (작업 1078, docs/chromite/swing-data-transfer.md "가져올 파일의 인코딩")
 * - 2026-12-28 Chromite: 이스케이프 문자가 있을 때 끝나지 않는 따옴표의 오류가 그 설정을 가리킴 (작업 1069,
 *   docs/chromite/swing-data-transfer.md "CSV의 역슬래시")
 * - 2026-12-28 Chromite: 이진 열로 가는 글에 16진수 표시도 설정도 없으면 대상을 만들거나 비우기 전에 거절함({@link #checkImport})
 *   (작업 1007, docs/chromite/swing-data-transfer.md "가져온 이진 값")
 * - 2026-12-29 Chromite: 머리글이 있어야 하는데 줄이 하나도 없는 파일을 알고({@link StreamEntityMapping#isHeaderMissing}), 읽은 행 수를 돌려줌
 *   (작업 1305, docs/chromite/swing-data-transfer.md "내용이 없는 파일")
 * - 2026-12-30 Chromite: 파일을 끝까지 읽었음을 넣는 쪽에 알림({@link DatabaseTransferConsumer#sourceRead}). 행이 없는 파일도 대상을 비운다
 *   (작업 1311, docs/chromite/swing-data-transfer.md "행이 없는 원본과 비우기")
 */
public class DataImporterCSV extends StreamImporterAbstract {
    private static final Log log = Log.getLog(DataImporterCSV.class);

    private static final String PROP_ENCODING = "encoding";
    private static final String PROP_HEADER = "header";
    private static final String PROP_DELIMITER = "delimiter";
    private static final String PROP_QUOTE_CHAR = "quoteChar";
    private static final String PROP_NULL_STRING = "nullString";
    private static final String PROP_EMPTY_STRING_NULL = "emptyStringNull";
    private static final String PROP_ESCAPE_CHAR = "escapeChar";
    private static final String PROP_STRICT_QUOTES = "strictQuotes";
    private static final String PROP_TRIM_WHITESPACES = "trimWhitespaces";
    private static final String PROP_BINARY_VALUES = "binaryValues";

    public enum HeaderPosition {
        none,
        top,
    }

    public DataImporterCSV() {
    }

    @NotNull
    @Override
    public List<StreamDataImporterColumnInfo> readColumnsInfo(StreamEntityMapping entityMapping, @NotNull InputStream inputStream) throws DBException {
        List<StreamDataImporterColumnInfo> columnsInfo = new ArrayList<>();
        Map<String, Object> processorProperties = getSite().getProcessorProperties();
        HeaderPosition headerPosition = getHeaderPosition(processorProperties);

        final String encoding = CommonUtils.toString(processorProperties.get(PROP_ENCODING), GeneralUtils.UTF8_ENCODING);
        final int columnSamplesCount = Math.max(CommonUtils.toInt(processorProperties.get(PROP_COLUMN_TYPE_SAMPLES), 100), 0);
        final int columnMinimalLength = Math.max(CommonUtils.toInt(processorProperties.get(PROP_COLUMN_TYPE_LENGTH), 1), 1);
        final boolean columnIsByteLength = CommonUtils.getBoolean(processorProperties.get(PROP_COLUMN_IS_BYTE_LENGTH), false);

        try (Reader reader = openFileReader(inputStream, entityMapping, processorProperties)) {
            try (CSVReader csvReader = openCSVReader(reader, processorProperties)) {
                String[] header = getNextLine(csvReader);
                entityMapping.setHeaderMissing(header == null && headerPosition != HeaderPosition.none);
                if (header == null) {
                    return columnsInfo;
                }

                for (int i = 0; i < header.length; i++) {
                    String column = null;
                    if (headerPosition == HeaderPosition.top) {
                        column = DBUtils.getUnQuotedIdentifier(entityMapping.getDataSource(), header[i]);
                    }
                    if (CommonUtils.isEmptyTrimmed(column)) {
                        column = "Column" + (i + 1);
                    }
                    StreamDataImporterColumnInfo columnInfo = new StreamDataImporterColumnInfo(
                        entityMapping,
                        i,
                        column,
                        STRING_DATA_TYPE,
                        columnMinimalLength,
                        DBPDataKind.UNKNOWN);
                    columnInfo.setMappingMetadataPresent(headerPosition != HeaderPosition.none);
                    columnsInfo.add(columnInfo);
                }

                for (int sample = 0; sample < columnSamplesCount; sample++) {
                    String[] line;

                    if (sample == 0 && headerPosition == HeaderPosition.none) {
                        // Include first line (header that does not exist) for sampling
                        line = header;
                    } else {
                        line = getNextLine(csvReader);
                        if (line == null) {
                            break;
                        }
                    }

                    for (int i = 0; i < Math.min(line.length, header.length); i++) {
                        Pair<DBPDataKind, String> dataType = DatabaseTransferUtils.getDataType(line[i]);
                        StreamDataImporterColumnInfo columnInfo = columnsInfo.get(i);

                        switch (dataType.getFirst()) {
                            case STRING:
                                columnInfo.updateMaxLength(
                                    entityMapping.getDataSource(),
                                    columnIsByteLength ? line[i].getBytes(encoding).length : line[i].length());
                                /* fall-through */
                            case NUMERIC:
                            case BOOLEAN:
                                columnInfo.updateType(dataType.getFirst(), dataType.getSecond());
                                break;
                            default:
                                break;
                        }
                    }
                }

                for (StreamDataImporterColumnInfo columnInfo : columnsInfo) {
                    if (columnInfo.getDataKind() == DBPDataKind.UNKNOWN) {
                        log.debug("Cannot guess data type for column '" + columnInfo.getName() + "', defaulting to VARCHAR");
                        columnInfo.updateType(DBPDataKind.STRING, "VARCHAR");
                    }
                }
            }
        } catch (ImportFileReader.FormatException e) {
            throw new DBException(e.getMessage(), e);
        } catch (IOException e) {
            throw new DBException("IO error reading CSV", e);
        }

        return columnsInfo;
    }

    private HeaderPosition getHeaderPosition(Map<String, Object> processorProperties) {
        return CommonUtils.valueOf(HeaderPosition.class, CommonUtils.toString(processorProperties.get(PROP_HEADER)), HeaderPosition.top);
    }

    private CSVReader openCSVReader(Reader reader, Map<String, Object> processorProperties) {
        String delimiter = StreamTransferUtils.getDelimiterString(processorProperties, PROP_DELIMITER);
        String quoteChar = CommonUtils.toString(processorProperties.get(PROP_QUOTE_CHAR));
        if (CommonUtils.isEmpty(quoteChar)) {
            quoteChar = String.valueOf(CSVParser.NULL_CHARACTER);
        }
        String escapeChar = CommonUtils.toString(processorProperties.get(PROP_ESCAPE_CHAR));
        if (CommonUtils.isEmpty(escapeChar)) {
            escapeChar = String.valueOf(CSVParser.NULL_CHARACTER);
        }
        boolean strictQuotes = CommonUtils.toBoolean(processorProperties.get(PROP_STRICT_QUOTES));
        return new CSVReader(reader, delimiter, quoteChar, escapeChar, 0, strictQuotes);
    }

    @NotNull
    private static Reader openFileReader(
        @NotNull InputStream inputStream,
        @NotNull StreamEntityMapping entityMapping,
        @NotNull Map<String, Object> processorProperties
    ) throws IOException {
        String encoding = CommonUtils.toString(processorProperties.get(PROP_ENCODING), GeneralUtils.UTF8_ENCODING);
        return new ImportFileReader(inputStream, entityMapping.getInputFile(), encoding);
    }

    /**
     * With an escape character, a quoted value that ends in it has no end: its closing quote is taken for a part of the value.
     */
    @Nullable
    private static String[] readRecord(@NotNull CSVReader csvReader) throws IOException {
        try {
            return csvReader.readNext();
        } catch (ImportFileReader.FormatException e) {
            throw e;
        } catch (IOException e) {
            String escape = csvReader.getParser().getEscape();
            if (!csvReader.getParser().isPending() || escape.equals(String.valueOf(CSVParser.NULL_CHARACTER))) {
                throw e;
            }
            throw new ImportFileReader.FormatException(NLS.bind(DTMessages.stream_import_unterminated_quote, e.getMessage(), escape));
        }
    }

    private String[] getNextLine(CSVReader csvReader) throws IOException {
        while (true) {
            String[] line = readRecord(csvReader);
            if (line == null) {
                return null;
            }
            if (line.length == 0) {
                continue;
            }
            return line;
        }
    }

    /**
     * A text for a binary column that does not say what bytes it means needs the setting "Binary values". The file is read for
     * this only if there is such a column and no setting.
     */
    @Override
    public void checkImport(
        @NotNull DBRProgressMonitor monitor,
        @NotNull InputStream inputStream,
        @NotNull IDataTransferConsumer<?, ?> consumer
    ) throws DBException {
        StreamEntityMapping entityMapping = getSite().getSourceObject();
        Map<String, Object> properties = getSite().getProcessorProperties();
        if (!(consumer instanceof DatabaseTransferConsumer target)
            || BinaryTextFormat.fromId(CommonUtils.toString(properties.get(PROP_BINARY_VALUES))) != null
        ) {
            return;
        }
        Map<Integer, DatabaseTransferConsumer.BinaryColumn> columns = new LinkedHashMap<>();
        for (int i = 0; i < entityMapping.getStreamColumns().size(); i++) {
            DatabaseTransferConsumer.BinaryColumn column = target.findBinaryColumn(monitor, entityMapping.getStreamColumns().get(i));
            if (column != null) {
                columns.put(i, column);
            }
        }
        if (columns.isEmpty()) {
            return;
        }
        boolean trimWhitespaces = CommonUtils.getBoolean(properties.get(PROP_TRIM_WHITESPACES), false);
        String nullValueMark = CommonUtils.toString(properties.get(PROP_NULL_STRING));
        try (Reader reader = openFileReader(inputStream, entityMapping, properties)) {
            try (CSVReader csvReader = openCSVReader(reader, properties)) {
                // The header is row 0
                long row = getHeaderPosition(properties) == HeaderPosition.none ? 1 : 0;
                for (String[] line = getNextLine(csvReader); line != null && !monitor.isCanceled(); line = getNextLine(csvReader), row++) {
                    for (Map.Entry<Integer, DatabaseTransferConsumer.BinaryColumn> column : columns.entrySet()) {
                        String text = row == 0 || column.getKey() >= line.length ? null : line[column.getKey()];
                        if (text != null && trimWhitespaces) {
                            text = text.trim();
                        }
                        if (!CommonUtils.isEmpty(text) && !text.equals(nullValueMark) && BinaryTextFormat.getMarkedDigits(text) == null) {
                            throw BinaryTextFormat.getUnmarkedError(row, column.getValue().name(), column.getValue().type(), text);
                        }
                    }
                }
            }
        } catch (IOException e) {
            throw new DBException(e instanceof ImportFileReader.FormatException ? e.getMessage() : "IO error reading CSV: " + e.getMessage(), e);
        }
    }

    @Override
    public long runImport(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSource streamDataSource,
        @NotNull InputStream inputStream,
        @NotNull IDataTransferConsumer<?, ?> consumer
    ) throws DBException {
        IStreamDataImporterSite site = getSite();
        StreamEntityMapping entityMapping = site.getSourceObject();
        Map<String, Object> properties = site.getProcessorProperties();
        HeaderPosition headerPosition = getHeaderPosition(properties);
        boolean emptyStringNull = CommonUtils.getBoolean(properties.get(PROP_EMPTY_STRING_NULL), false);
        boolean trimWhitespaces = CommonUtils.getBoolean(properties.get(PROP_TRIM_WHITESPACES), false);
        String nullValueMark = CommonUtils.toString(properties.get(PROP_NULL_STRING));
        long lineNum = 0;

        DBCExecutionContext context = streamDataSource.getDefaultInstance().getDefaultContext(monitor, false);
        try (DBCSession producerSession = context.openSession(monitor, DBCExecutionPurpose.UTIL, "Transfer stream data")) {
            try (LocalStatement localStatement = new LocalStatement(producerSession, "SELECT * FROM Stream")) {
                try (StreamTransferResultSet resultSet = new StreamTransferResultSet(producerSession, localStatement, entityMapping)) {
                    DBDDataReceiver.startFetchWorkflow(consumer, producerSession, resultSet, -1, -1);

                    applyTransformHints(resultSet, consumer, properties, PROP_TIMESTAMP_FORMAT, PROP_TIMESTAMP_ZONE);
                    if (consumer instanceof DatabaseTransferConsumer target) {
                        target.setBinaryTextFormat(BinaryTextFormat.fromId(CommonUtils.toString(properties.get(PROP_BINARY_VALUES))));
                    }

                    try (Reader reader = openFileReader(inputStream, entityMapping, properties)) {
                        try (CSVReader csvReader = openCSVReader(reader, properties)) {

                            long maxRows = site.getSettings().getMaxRows();
                            int targetAttrSize = entityMapping.getStreamColumns().size();
                            boolean headerRead = false;
                            while (true) {
                                if (monitor.isCanceled()) {
                                    break;
                                }
                                String[] line = readRecord(csvReader);
                                if (line == null) {
                                    if (csvReader.getParser().isPending()) {
                                        throw new IOException("Un-terminated quote sequence was detected");
                                    }
                                    break;
                                }
                                if (line.length == 0) {
                                    continue;
                                }
                                if (headerPosition != HeaderPosition.none && !headerRead) {
                                    // First line is a header
                                    headerRead = true;
                                    continue;
                                }
                                if (maxRows > 0 && lineNum >= maxRows) {
                                    break;
                                }

                                if (line.length < targetAttrSize) {
                                    // Stream row may be shorter than header
                                    String[] newLine = new String[targetAttrSize];
                                    System.arraycopy(line, 0, newLine, 0, line.length);
                                    for (int i = line.length; i < targetAttrSize; i++) {
                                        newLine[i] = null;
                                    }
                                    line = newLine;
                                }
                                if (trimWhitespaces) {
                                    for (int i = 0; i < line.length; i++) {
                                        if (line[i] != null) {
                                            line[i] = line[i].trim();
                                        }
                                    }
                                }
                                if (emptyStringNull) {
                                    for (int i = 0; i < line.length; i++) {
                                        if ("".equals(line[i])) {
                                            line[i] = null;
                                        }
                                    }
                                }
                                if (!CommonUtils.isEmpty(nullValueMark)) {
                                    for (int i = 0; i < line.length; i++) {
                                        if (nullValueMark.equals(line[i])) {
                                            line[i] = null;
                                        }
                                    }
                                }

                                resultSet.setStreamRow(line);
                                consumer.fetchRow(producerSession, resultSet);
                                lineNum++;

                                if (DBFetchProgress.monitorFetchProgress(lineNum)) {
                                    monitor.subTask(Long.toUnsignedString(lineNum) + " rows processed");
                                }
                            }
                        }
                        if (consumer instanceof DatabaseTransferConsumer target) {
                            target.sourceRead();
                        }
                    } catch (IOException e) {
                        String message = e instanceof ImportFileReader.FormatException
                            ? e.getMessage()
                            : "IO error reading CSV: " + e.getMessage();
                        throw consumer instanceof DatabaseTransferConsumer target
                            ? target.stopLoad(message, e)
                            : new DBException(message, e);
                    }
                }
            }
        }
        return lineNum;
    }

}
