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
package com.seizia.chromite.tools.transfer.stream.exporter;

import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPNamedObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDContentStorage;
import com.seizia.chromite.model.data.DBDOffsetEndOfDayValue;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.tools.transfer.DTUtils;
import com.seizia.chromite.tools.transfer.internal.DTMessages;
import com.seizia.chromite.tools.transfer.stream.IStreamDataExporterSite;
import com.seizia.chromite.utils.ContentUtils;
import org.jkiss.utils.Base64;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.xml.XMLUtils;

import java.io.*;
import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.Locale;

/**
 * DbUnit Dataset Exporter
 * 
 * DbUnit is a framework for populating a database with test data before
 * running an integration test. This export uses the format used by FlatXmlDataSet/ReplacementDataSet
 * described at http://dbunit.sourceforge.net/components.html
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: java.util.Date에 없는 시각을 화면의 형식이 아니라 다른 시각과 같은 형식으로 씀
 *   (작업 983, docs/chromite/missing-times.md)
 * - 2026-12-28 Chromite: 소수 초의 앞자리 0을 씀. 10:20:30.05가 10:20:30.50000000이 되었다 (작업 974, docs/chromite/date-input.md)
 * - 2026-12-28 Chromite: 소수를 열의 소수 자릿수로 반올림하지 않고 값 그대로 씀. 자릿수를 모르는 열에서 1.2345가 1.2가 되었고, 소수인 가상 열은
 *   내보내기를 실패하게 했다 (작업 1050, docs/chromite/swing-data-transfer.md "DbUnit 내보내기의 소수")
 * - 2026-12-29 Chromite: 시간대가 있는 시각을 시간대 없이 씀. DbUnit이 "10:20:30 +0900"을 읽지 못했다
 *   (작업 1086, docs/chromite/swing-data-transfer.md "DbUnit 내보내기의 시간대가 있는 시각")
 * - 2026-12-29 Chromite: 날짜와 오프셋이 있는 시각을 화면의 형식이 아니라 DbUnit이 읽는 글로 모든 자리까지 씀. 밀리초에서 잘렸다
 *   (작업 1314, 같은 문서 "DbUnit 내보내기의 오프셋이 있는 날짜와 시각")
 * - 2026-12-30 Chromite: 기원전과 9999년 뒤의 날짜를 거절함. 기원전 44년이 서기 44년이 되었다
 *   (작업 1337, 같은 문서 "DbUnit 내보내기가 거절하는 날짜")
 * - 2026-12-30 Chromite: 순간에 오프셋을 씀: 다른 시간대의 컴퓨터에서 다른 순간으로 읽혔다
 *   (작업 1362, docs/chromite/exact-times.md "파일로 내보내는 순간")
 */
public class DataExporterDbUnit extends StreamExporterAbstract {

    private static final String PROP_UPPER_CASE_TABLE_NAME = "upperCaseTableName";
    private static final String PROP_NULL_VALUE_STRING = "nullValueString";
    private static final String PROP_UPPER_CASE_COLUMN_NAMES = "upperCaseColumnNames";
    private static final String PROP_INCLUDE_NULL_VALUES = "includeNullValues";

    // The only form of an offset that DbUnit reads: a space, the sign and four digits
    private static final DateTimeFormatter ZONED_TIMESTAMP = new DateTimeFormatterBuilder()
        .appendPattern("uuuu-MM-dd HH:mm:ss")
        .appendFraction(ChronoField.NANO_OF_SECOND, 3, 9, true)
        .appendLiteral(' ')
        .appendOffset("+HHMM", "+0000")
        .toFormatter(Locale.ROOT);


    private DBDAttributeBinding[] columns;
    private String tableName;
    private boolean upperCaseTableName;
    private boolean upperCaseColumnNames;
    private boolean includeNullValues;
    private long rowNumber;

    @Override
    public void init(IStreamDataExporterSite site) throws DBException
    {
        super.init(site);
        upperCaseTableName = CommonUtils.getBoolean(site.getProperties().get(PROP_UPPER_CASE_TABLE_NAME), true);
        upperCaseColumnNames = CommonUtils.getBoolean(site.getProperties().get(PROP_UPPER_CASE_COLUMN_NAMES), true);
        includeNullValues = CommonUtils.getBoolean(site.getProperties().get(PROP_INCLUDE_NULL_VALUES), true);
        rowNumber = 0;
    }

    @Override
    public void dispose() {
        tableName = null;
        columns = null;
    }

    private String getTableName()
    {
        DBPNamedObject sourceObject = getSite().getSource();
        String result = sourceObject.getName();
        result = CommonUtils.escapeIdentifier(result);
        if (upperCaseTableName) {
            result = result.toUpperCase();
        }
        return result;
    }

    @Override
    public void exportHeader(DBCSession session) throws DBException, IOException
    {
        PrintWriter out = getWriter();
        columns = getSite().getAttributes();
        tableName = getTableName();
        String outputEncoding = getSite().getOutputEncoding();
        out.append("<?xml version=\"1.0\" encoding=\"").append(outputEncoding).append("\"?>").append(CommonUtils.getLineSeparator());
        out.append("<dataset>").append(CommonUtils.getLineSeparator());
    }

    @Override
    public void exportRow(DBCSession session, DBCResultSet resultSet, Object[] row) throws DBException, IOException
    {
        rowNumber++;
        PrintWriter out = getWriter();
        out.write("    <" + tableName);
        for (int i = 0; i < row.length; i++) {
            if (DBUtils.isNullValue(row[i]) && !includeNullValues) {
                continue;
            }
            DBDAttributeBinding column = columns[i];
            checkYear(column, row[i]);
            String columnName = escapeXmlElementName(column.getName());
            if (columnName != null && upperCaseColumnNames) {
                columnName = columnName.toUpperCase();
            }
            out.write(" " + columnName + "=\"");
            OffsetDateTime instant = getInstant(column, row[i]);
            // In the zone of this computer, whatever the settings show: DbUnit reads the text into a java.sql.Timestamp
            Object columnValue = instant == null ? row[i]
                : DateTimeDataFormatter.toOffsetDateTime(DateTimeDataFormatter.toTimestamp(instant));
            if (DBUtils.isNullValue(columnValue)) {
                writeTextCell("" + getSite().getProperties().get(PROP_NULL_VALUE_STRING));
            } else if (columnValue instanceof BigDecimal number) {
                out.write(number.toPlainString());
            } else if (columnValue instanceof Double number && Double.isFinite(number)
                || columnValue instanceof Float real && Float.isFinite(real)
            ) {
                out.write(new BigDecimal(columnValue.toString()).toPlainString());
            } else if (columnValue instanceof Boolean) {
                out.write(columnValue.toString());
            } else if (columnValue instanceof Number) {
                out.write(columnValue.toString());
            } else if (columnValue instanceof Timestamp) {
                // The form that DbUnit reads
                out.write(columnValue.toString());
            } else if (columnValue instanceof Time) {
                // Without a fraction: DbUnit reads a TIME with Time.valueOf, which refuses one
                try {
                    out.write(String.format(Locale.ROOT, "%1$tH:%1$tM:%1$tS", columnValue));
                } catch (Exception e) {
                    out.write(columnValue.toString());
                }
            } else if (columnValue instanceof OffsetTime time) {
                out.write(toLocalTime(time));
            } else if (columnValue instanceof DBDOffsetEndOfDayValue endOfDay) {
                out.write(toLocalTime(OffsetTime.of(LocalTime.MIDNIGHT, endOfDay.getOffset())));
            } else if (columnValue instanceof Date) {
                try {
                    out.write(String.format(Locale.ROOT, "%1$tY-%1$tm-%1$td", columnValue));
                } catch (Exception e) {
                    out.write(columnValue.toString());
                }
            } else if (isMissingTime(columnValue)) {
                out.write(DateTimeDataFormatter.toText(columnValue));
            } else if (columnValue instanceof LocalDateTime dateTime) {
                out.write(Timestamp.valueOf(dateTime).toString());
            } else if (columnValue instanceof OffsetDateTime dateTime) {
                writeTextCell(toZonedText(dateTime));
            } else if (columnValue instanceof ZonedDateTime dateTime) {
                writeTextCell(toZonedText(dateTime.toOffsetDateTime()));
            } else if (columnValue instanceof DBDContent) {
                // Content
                // Inline textual content and handle binaries in some special way
                DBDContent content = (DBDContent) columnValue;
                try {
                    DBDContentStorage cs = content.getContents(session.getProgressMonitor());
                    if (cs != null) {
                        if (ContentUtils.isTextContent(content)) {
                            try (Reader reader = cs.getContentReader()) {
                                writeCellValue(reader);
                            }
                        } else {
                            try (final InputStream stream = cs.getContentStream()) {
                                Base64.encode(stream, cs.getContentLength(), getSite().getWriter());
                            }
                        }
                    }
                }
                finally {
                    DTUtils.closeContents(resultSet, content);
                }
            } else {
                writeTextCell(super.getValueDisplayString(column, columnValue));
            }
            out.write("\"");
        }
        out.write("/>" + CommonUtils.getLineSeparator());
    }

    @Override
    public void exportFooter(DBRProgressMonitor monitor) {
        getWriter().write("</dataset>\n");
    }

    /**
     * DbUnit reads dates with valueOf of java.sql, which has no form for a year BC or one of five digits: 44 BC would be read
     * as AD 44.
     */
    private void checkYear(@NotNull DBDAttributeBinding column, @Nullable Object value) throws DBCException {
        if (!(value instanceof Time) && (DateTimeDataFormatter.isBC(value) || DateTimeDataFormatter.isAfterYear9999(value))) {
            throw new DBCException(NLS.bind(DTMessages.data_exporter_dbunit_no_year, rowNumber, column.getName()));
        }
    }

    /**
     * The time in the zone of this computer, as DbUnit's own export has it: DbUnit reads and writes a TIME as java.sql.Time,
     * which has no zone, and the driver takes that of the computer. Timestamps are written the same way.
     */
    @NotNull
    private static String toLocalTime(@NotNull OffsetTime time) {
        // The day for which java.sql.Time has its offset
        return String.format(
            Locale.ROOT, "%1$tH:%1$tM:%1$tS", time.atDate(LocalDate.EPOCH).atZoneSameInstant(ZoneId.systemDefault()));
    }

    /**
     * The time with its own offset and all digits, whatever the display format is.
     */
    @NotNull
    private static String toZonedText(@NotNull OffsetDateTime time) {
        // DbUnit has no form for an offset with seconds: the same instant with whole minutes
        int minutes = time.getOffset().getTotalSeconds() / 60;
        return ZONED_TIMESTAMP.format(time.withOffsetSameInstant(ZoneOffset.ofTotalSeconds(minutes * 60)));
    }

    private void writeTextCell(@Nullable String value) throws IOException {
        if (value != null) {
            writeCellValue(new StringReader(value));
        }
    }

    private void writeCellValue(Reader reader) throws IOException
    {
        PrintWriter out = getWriter();
        // Copy reader
        char buffer[] = new char[2000];
        for (;;) {
            int count = reader.read(buffer);
            if (count <= 0) {
                break;
            }
            for (int i = 0; i < count; i++) {
                String escaped = XMLUtils.encodeXMLChar(buffer[i]);
                if (escaped != null) {
                    out.write(escaped);
                } else {
                    out.write(buffer[i]);
                }
            }
        }
    }

    private String escapeXmlElementName(String name) {
        return name.replaceAll("[^\\p{Alpha}\\p{Digit}]+","_");
    }
}
