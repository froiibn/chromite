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
package com.seizia.chromite.tools.transfer.stream.exporter;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDContentStorage;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.tools.transfer.DTUtils;
import com.seizia.chromite.tools.transfer.stream.IAppendableDataExporter;
import com.seizia.chromite.tools.transfer.stream.IStreamDataExporterSite;
import com.seizia.chromite.tools.transfer.stream.StreamTransferUtils;
import com.seizia.chromite.utils.ContentUtils;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.IOUtils;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Date;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * CSV Exporter
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: java.util.Date에 없는 시각에 같은 열의 다른 시각처럼 따옴표를 붙이지 않음
 *   (작업 983, docs/chromite/missing-times.md)
 * - 2026-12-28 Chromite: 이진 값의 글을 따옴표로 묶고({@link #writeBinaryValue}), NULL인 LOB을 다른 NULL처럼 씀. 쉼표나 따옴표가 든 이진 값이
 *   있는 파일은 다시 읽을 수 없었고, NULL이 0x나 빈 글이 되었다 (작업 1007, docs/chromite/swing-data-transfer.md "내보낸 이진 값")
 * - 2026-12-29 Chromite: 시각의 소수 초를 모든 자리로 씀 (작업 1184, docs/chromite/exact-times.md "CSV와 XML")
 * - 2027-01-02 Chromite: 줄 바꿈을 대신하는 글을 한 번만 읽고({@link #readLineBreakText}) 그대로 씀. 정규식의 치환 글로도 읽혀 $1과
 *   역슬래시 하나는 오류였다 (작업 1457, docs/chromite/swing-data-transfer.md "CSV의 줄 바꿈을 대신하는 글")
 */
public class DataExporterCSV extends StreamExporterAbstract implements IAppendableDataExporter {

    public static final String PROCESSOR_ID = "stream.csv";

    public static final String PROP_DELIMITER = "delimiter";
    public static final String PROP_ROW_DELIMITER = "rowDelimiter";
    private static final String PROP_HEADER = "header";
    private static final String PROP_HEADER_FORMAT = "headerFormat";
    private static final String PROP_HEADER_CASE = "headerCase";
    private static final String PROP_HEADER_QUOTING = "headerQuoting";
    public static final String PROP_QUOTE_CHAR = "quoteChar";
    private static final String PROP_QUOTE_ALWAYS = "quoteAlways";
    public static final String PROP_QUOTE_NEVER = "quoteNever";
    public static final String PROP_ESCAPE_FORMULAS = "escapeFormulas";
    private static final String PROP_NULL_STRING = "nullString";
    private static final String PROP_FORMAT_NUMBERS = "formatNumbers";
    public static final String PROP_LINE_FEED_ESCAPE_STRING = "lineFeedEscapeString";
    private static final String PROP_FORMAT_ARRAY = "formatArray";
    private static final Pattern LINE_BREAK_REGEX = Pattern.compile("\\r\\n|\\n");
    private static final Pattern LINE_BREAK_TEXT_ESCAPE_REGEX = Pattern.compile("\\\\([\\\\tnr])");

    private static final String DEF_QUOTE_CHAR = "\"";
    private static final String DEFAULT_ARRAY_BRACKETS = "{ }";
    private static final char ESCAPE_CHAR = '\\';
    private boolean formatNumbers;

    enum HeaderPosition {
        none,
        top,
        bottom,
        both
    }

    enum HeaderFormat {
        label,
        description,
        both
    }

    private enum HeaderQuoting {
        ALWAYS,
        WHEN_NECESSARY,
        NEVER
    }

    private static final String ROW_DELIMITER_DEFAULT = "default";

    private String delimiter;
    private String quoteChar = "\"";
    private boolean useQuotes = true;
    private boolean escapeFormulas = true;
    private QuoteStrategy quoteStrategy = QuoteStrategy.DISABLED;
    private String rowDelimiter;
    private String nullString;
    private HeaderPosition headerPosition;
    private HeaderFormat headerFormat;
    private DBPIdentifierCase headerCase;
    private HeaderQuoting headerQuoting = HeaderQuoting.ALWAYS;
    private String lineFeedEscapeString;
    private DBDAttributeBinding[] columns;
    private DataExporterArrayFormat dataExporterArrayFormat;

    private final StringBuilder buffer = new StringBuilder();

    @Override
    public void init(IStreamDataExporterSite site) throws DBException
    {
        super.init(site);
        Map<String, Object> properties = site.getProperties();
        this.delimiter = StreamTransferUtils.getDelimiterString(properties, PROP_DELIMITER);
        this.rowDelimiter = StreamTransferUtils.getDelimiterString(properties, PROP_ROW_DELIMITER);
        if (ROW_DELIMITER_DEFAULT.equalsIgnoreCase(this.rowDelimiter.trim())) {
            this.rowDelimiter = GeneralUtils.getDefaultLineSeparator();
        }
        this.lineFeedEscapeString = readLineBreakText(CommonUtils.toString(properties.get(PROP_LINE_FEED_ESCAPE_STRING), ""));
        Object quoteProp = properties.get(PROP_QUOTE_CHAR);
        String quoteStr = quoteProp == null ? DEF_QUOTE_CHAR : quoteProp.toString();
        if (!CommonUtils.isEmpty(quoteStr)) {
            quoteChar = quoteStr;
        }
        if (CommonUtils.toBoolean(properties.get(PROP_QUOTE_NEVER))) {
            quoteChar = "";
        }

        Object nullStringProp = properties.get(PROP_NULL_STRING);
        nullString = nullStringProp == null ? null : nullStringProp.toString();
        useQuotes = CommonUtils.isNotEmpty(quoteChar);

        if (useQuotes && (quoteChar.equals(delimiter) || delimiter.startsWith(quoteChar))) {
            throw new DBException("Separator cant start with Quote. Separator: [%s] Quote [%s]".formatted(delimiter, quoteChar));
        }
        quoteStrategy = QuoteStrategy.fromValue(CommonUtils.toString(properties.get(PROP_QUOTE_ALWAYS)));
        escapeFormulas = CommonUtils.getBoolean(properties.get(PROP_ESCAPE_FORMULAS), true);

        if (headerPosition == null) {
            headerPosition = CommonUtils.valueOf(HeaderPosition.class, CommonUtils.toString(properties.get(PROP_HEADER)), HeaderPosition.top);
        }

        headerFormat = CommonUtils.valueOf(HeaderFormat.class, CommonUtils.toString(properties.get(PROP_HEADER_FORMAT)), HeaderFormat.label);
        headerQuoting = switch (CommonUtils.toString(properties.get(PROP_HEADER_QUOTING))) {
            case "when necessary" -> HeaderQuoting.WHEN_NECESSARY;
            case "never" -> HeaderQuoting.NEVER;
            default -> HeaderQuoting.ALWAYS;
        };
        formatNumbers = CommonUtils.toBoolean(getSite().getProperties().get(PROP_FORMAT_NUMBERS));
        headerCase = switch (CommonUtils.toString(properties.get(PROP_HEADER_CASE))) {
            case "as is" -> DBPIdentifierCase.MIXED;
            case "lower" -> DBPIdentifierCase.LOWER;
            default -> DBPIdentifierCase.UPPER;
        };
        String arrFormatProp = CommonUtils.toString(
            properties.get(PROP_FORMAT_ARRAY),
            DEFAULT_ARRAY_BRACKETS
        ).trim();
        if (arrFormatProp.isEmpty()) {
            arrFormatProp = DEFAULT_ARRAY_BRACKETS;
        }
        dataExporterArrayFormat = DataExporterArrayFormat.getArrayFormat(arrFormatProp);
    }

    @Override
    protected DBDDisplayFormat getValueExportFormat(DBDAttributeBinding column) {
        if ((column.getDataKind() == DBPDataKind.NUMERIC && !formatNumbers) || column.getDataKind() == DBPDataKind.ARRAY) {
            return DBDDisplayFormat.NATIVE;
        }
        return super.getValueExportFormat(column);
    }

    @Override
    public void exportHeader(DBCSession session) throws DBException, IOException
    {
        columns = getSite().getAttributes();
        if (headerPosition == HeaderPosition.top || headerPosition == HeaderPosition.both) {
            if (headerFormat != HeaderFormat.label) {
                DBSEntity srcEntity = DBUtils.getAdapter(DBSEntity.class, getSite().getSource());
                DBExecUtils.bindAttributes(session, srcEntity, null, columns, null);
            }
            printHeader();
        }
    }

    private void printHeader()
    {
        for (int i = 0, columnsSize = columns.length; i < columnsSize; i++) {
            DBDAttributeBinding column = columns[i];
            String colName = column.getName();
            if (headerFormat == HeaderFormat.description) {
                colName = column.getDescription();
                if (colName == null) {
                    colName = column.getLabel();
                }
            } else {
                String colLabel = column.getLabel();
                if (CommonUtils.equalObjects(colLabel, colName)) {
                    colName = column.getParentObject() == null ? column.getName() : DBUtils.getObjectFullName(column, DBPEvaluationContext.UI);
                } else if (!CommonUtils.isEmpty(colLabel)) {
                    // Label has higher priority
                    colName = colLabel;
                }
                if (headerFormat == HeaderFormat.both) {
                    String description = column.getDescription();
                    if (!CommonUtils.isEmpty(description)) {
                        colName += ":" + description;
                    }
                }
            }
            String header = sanitizeFormula(headerCase.transform(colName));
            switch (headerQuoting) {
                case ALWAYS -> writeCellValue(header, true);
                case WHEN_NECESSARY -> writeCellValue(header, false, false, true);
                case NEVER -> writeCellValue(header, false, false, false);
                default -> throw new IllegalStateException("Unexpected HeaderQuoting value: " + headerQuoting);
            }
            if (i < columnsSize - 1) {
                writeDelimiter();
            }
        }
        writeRowLimit();
    }

    @Override
    public void exportRow(DBCSession session, DBCResultSet resultSet, Object[] row) throws DBException, IOException
    {
        for (int i = 0; i < row.length && i < columns.length; i++) {
            DBDAttributeBinding column = columns[i];
            // Content
            // Inline textual content and handle binaries in some special way
            if (row[i] instanceof DBDContent content && !DBUtils.isNullValue(content)) {
                try {
                    DBDContentStorage cs = content.getContents(session.getProgressMonitor());
                    if (cs == null) {
                        writeCellValue(DBConstants.NULL_VALUE_LABEL, false);
                    } else if (ContentUtils.isTextContent(content)) {
                        try (Reader reader = cs.getContentReader()) {
                            writeCellValue(sanitizeFormula(IOUtils.readToString(reader)), false);
                        }
                    } else {
                        writeBinaryValue(cs);
                    }
                }
                finally {
                    DTUtils.closeContents(resultSet, content);
                }
            } else {
                String stringValue = getFileDisplayString(column, row[i]);
                boolean quote = false;
                if (column.getDataKind() == DBPDataKind.ARRAY) {
                    stringValue = editArrayPrefixAndSuffix(dataExporterArrayFormat, stringValue);
                }

                if (quoteStrategy == QuoteStrategy.DISABLED) {
                    if (!stringValue.isEmpty() && !(row[i] instanceof Number) && !isDate(row[i]) && Character.isDigit(stringValue.charAt(0))) {
                        // Quote string values which starts from number
                        quote = true;
                    }
                } else if (quoteStrategy == QuoteStrategy.STRINGS) {
                    if (!stringValue.isEmpty() && !(row[i] instanceof Number) && !isDate(row[i])) {
                        quote = true;
                    }
                } else if (quoteStrategy == QuoteStrategy.ALL_BUT_NUMBERS) {
                    if (!(row[i] instanceof Number)) {
                        quote = true;
                    }
                }

                if (DBUtils.isNullValue(row[i])) {
                    if (CommonUtils.isNotEmpty(nullString)) {
                        writeCellValue(nullString, quote);
                    } else if (quoteStrategy == QuoteStrategy.ALL_INCLUDING_NULLS) {
                        writeCellValue("", true);
                    }
                    if (row[i] instanceof DBDContent content) {
                        DTUtils.closeContents(resultSet, content);
                    }
                } else {
                    if (row[i] instanceof Number) {
                        writeCellValue(stringValue, quote);
                    } else {
                        writeCellValue(sanitizeFormula(stringValue), quote);
                    }
                }
            }
            if (i < row.length - 1) {
                writeDelimiter();
            }
        }
        writeRowLimit();
    }

    private static boolean isDate(@Nullable Object value) {
        return value instanceof Date || isMissingTime(value);
    }

    private String editArrayPrefixAndSuffix(DataExporterArrayFormat modifiedFormat, String stringValue) {
        if (stringValue == null || stringValue.isEmpty()) {
            return stringValue;
        }

        stringValue = stringValue.trim();

        DataExporterArrayFormat currentArrayFormat = DataExporterArrayFormat.getArrayFormatOnPrefix(stringValue.charAt(0));
        if (currentArrayFormat.equals(modifiedFormat)) {
            return stringValue;
        }

        boolean insideQuotes = false;
        StringBuilder modifiedBuilder = new StringBuilder();
        for (char c : stringValue.toCharArray()) {
            if (c == '"') {
                insideQuotes = !insideQuotes;
            }
            if (!insideQuotes) {
                if (c == currentArrayFormat.getPrefix()) {
                    modifiedBuilder.append(modifiedFormat.getPrefix());
                    continue;
                } else if (c == currentArrayFormat.getSuffix()) {
                    modifiedBuilder.append(modifiedFormat.getSuffix());
                    continue;
                }
            }
            modifiedBuilder.append(c);
        }
        return modifiedBuilder.toString();
    }

    @Override
    public void exportFooter(DBRProgressMonitor monitor) {
        if (headerPosition == HeaderPosition.bottom || headerPosition == HeaderPosition.both) {
            printHeader();
        }
    }

    @Override
    public void importData(@NotNull IStreamDataExporterSite site) {
        final Path file = site.getOutputFile();
        if (file == null || !Files.exists(file)) {
            return;
        }
        // FIXME: Sources may be different and thus may have a different set of attributes
        headerPosition = HeaderPosition.none;
    }

    @Override
    public boolean shouldTruncateOutputFileBeforeExport() {
        return false;
    }

    @NotNull
    private String sanitizeFormula(@NotNull String value) {
        if (!escapeFormulas || value.isEmpty()) {
            return value;
        }
        // see https://owasp.org/www-community/attacks/CSV_Injection
        boolean startsWithFormulaInitiator = switch (value.charAt(0)) {
            case '=', '+', '-', '@', '\t', '\r', '\n', '\uFF1D', '\uFF0B', '\uFF0D', '\uFF20' -> true;
            default -> false;
        };
        return startsWithFormulaInitiator ? "'" + value : value;
    }

    /**
     * Read once from left to right, so that a doubled backslash before an n gives the two characters and not a line break.
     * Every other backslash is an ordinary character.
     */
    @NotNull
    private static String readLineBreakText(@NotNull String option) {
        return LINE_BREAK_TEXT_ESCAPE_REGEX.matcher(option).replaceAll(escape -> switch (escape.group(1)) {
            case "t" -> "\t";
            case "n" -> "\n";
            case "r" -> "\r";
            default -> Matcher.quoteReplacement("\\");
        });
    }

    private void writeCellValue(@NotNull String value, boolean isQuote) {
        writeCellValue(value, isQuote, true, true);
    }

    private void writeCellValue(@NotNull String value, boolean isQuote, boolean useQuoteStrategy, boolean allowQuotes) {
        boolean isNeedQuote = isQuote;
        String preparedValue = value;
        if (CommonUtils.isNotEmpty(lineFeedEscapeString) && LINE_BREAK_REGEX.matcher(value).find()) {
            preparedValue = LINE_BREAK_REGEX.matcher(value).replaceAll(Matcher.quoteReplacement(lineFeedEscapeString));
            isNeedQuote = true;
        }

        // we decided to escape only one char quotes. Multichar quotes will NOT be escaped
        if (useQuotes && allowQuotes && quoteChar.length() == 1 && preparedValue.indexOf(quoteChar.charAt(0)) != -1) {
            // escape quotes with double quotes
            char singleQuoteChar = quoteChar.charAt(0);
            isNeedQuote = true;
            buffer.setLength(0);
            for (int i = 0; i < preparedValue.length(); i++) {
                char c = preparedValue.charAt(i);
                if (c == singleQuoteChar) {
                    buffer.append(singleQuoteChar);
                }
                buffer.append(c);
            }
            preparedValue = buffer.toString();
        }
        isNeedQuote = useQuotes && allowQuotes && (isNeedQuote || cellValueNeedsQuotation(preparedValue, useQuoteStrategy));

        PrintWriter out = getWriter();
        if (isNeedQuote) {
            out.write(quoteChar);
        }
        out.write(preparedValue);
        if (isNeedQuote) {
            out.write(quoteChar);
        }
    }

    /**
     * Writes binary data in the LOB encoding of the export. Always in quotes, as the text is written while it is read and
     * can have a delimiter or a quote anywhere. The BINARY encoding escapes a quote with a backslash; here it is doubled
     * instead, as in every other cell: with both, a reader that knows the backslash ends the cell at the second quote.
     */
    private void writeBinaryValue(@NotNull DBDContentStorage cs) throws IOException {
        PrintWriter out = getWriter();
        if (!useQuotes) {
            getSite().writeBinaryText(cs, out);
            return;
        }
        out.write(quoteChar);
        getSite().writeBinaryText(cs, new Writer() {
            private boolean escaped;

            @Override
            public void write(@NotNull char[] text, int offset, int length) {
                for (int i = offset; i < offset + length; i++) {
                    char c = text[i];
                    if (c == ESCAPE_CHAR && !escaped) {
                        escaped = true;
                        continue;
                    }
                    if (quoteChar.length() == 1 && c == quoteChar.charAt(0)) {
                        out.write(c);
                    } else if (escaped) {
                        out.write(ESCAPE_CHAR);
                    }
                    out.write(c);
                    escaped = false;
                }
            }

            @Override
            public void flush() {
                out.flush();
            }

            @Override
            public void close() {
                // The writer is the export's: it stays open
            }
        });
        out.write(quoteChar);
    }

    private boolean cellValueNeedsQuotation(@NotNull String line, boolean useQuoteStrategy) {
        if (useQuoteStrategy && (quoteStrategy == QuoteStrategy.ALL ||
            quoteStrategy == QuoteStrategy.ALL_INCLUDING_NULLS || line.isEmpty())) {
            return true;
        } else {
            return line.contains(delimiter)
                // only single char quotes are properly escaped written in quotes
                || (quoteChar.length() == 1 && line.contains(quoteChar))
                || line.indexOf('\n') != -1 || line.indexOf('\r') != -1;
        }
    }

    private void writeDelimiter()
    {
        getWriter().write(delimiter);
    }

    private void writeRowLimit()
    {
        getWriter().write(rowDelimiter);
    }

}
