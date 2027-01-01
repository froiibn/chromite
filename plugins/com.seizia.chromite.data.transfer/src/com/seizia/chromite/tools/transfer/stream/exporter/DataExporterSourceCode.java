/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDContentStorage;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.tools.transfer.DTUtils;
import com.seizia.chromite.tools.transfer.stream.IDocumentDataExporter;
import com.seizia.chromite.tools.transfer.stream.IStreamDataExporterSite;
import com.seizia.chromite.tools.transfer.stream.StreamTransferUtils;
import com.seizia.chromite.utils.ContentUtils;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.Reader;
import java.io.Writer;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.Date;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 설계: 글, 열 이름, 이진 값은 모두 {@link #getStringLiteral}로 PHP의 문자열이 된다. PHP의 이스케이프는 JSON과 다르다: 작은따옴표 안에서는
 * {@code \\}와 {@code \'}뿐이고, 큰따옴표 안에서는 {@code $이름}이 변수로 바뀐다.
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: java.util.Date에 없는 시각도 ISO 형식으로 씀 (작업 983, docs/chromite/missing-times.md)
 * - 2026-12-28 Chromite: LocalTime(PostgreSQL time)도 소수 초의 모든 자리를 ISO 형식으로 씀 (작업 1009, docs/chromite/exact-times.md)
 * - 2026-12-28 Chromite: 오프셋이 있는 시각도 소수 초의 모든 자리를 씀 (작업 1025, docs/chromite/exact-times.md)
 * - 2026-12-29 Chromite: 이진 값을 따옴표로 싸고, 문자열을 JSON이 아니라 PHP의 규칙으로 쓰고, 변수 이름에 쓸 수 없는 글자를 {@code _}로 바꿈.
 *   이진 값이 있거나 쿼리를 내보낸({@code $SELECT * FROM t = array(}) 파일은 PHP가 읽지 못했고, 글의 {@code /} 앞에는 역슬래시가 남았다 (작업 1181, docs/chromite/swing-data-transfer.md "PHP 내보내기의 문자열")
 * - 2026-12-30 Chromite: Oracle의 WITH LOCAL TIME ZONE을 값의 순간으로 씀. 1908년 전의 서울 시각이 32분 달랐다
 *   (작업 1362, docs/chromite/exact-times.md "파일로 내보내는 순간")
 * - 2026-12-30 Chromite: NaN과 무한대를 PHP의 상수로 씀. Java의 이름은 PHP가 모른다 (작업 1366, docs/chromite/swing-data-transfer.md "JSON과 PHP의 NaN과 무한대")
 */
public class DataExporterSourceCode extends StreamExporterAbstract implements IDocumentDataExporter {

    private static final String PROP_FORMAT_DATE_ISO = "formatDateISOPHP";
    private static final String PROP_LANGUAGE = "language";
    private static final String PROP_QUOTE_CHAR = "quoteChar";
    private static final String PROP_ROW_DELIMITER = "rowDelimiter";

    private static final String ROW_DELIMITER_DEFAULT = "default";
    private static final String DEF_QUOTE_CHAR = "\"";
    // The constants of PHP for these numbers
    private static final String PHP_NAN = "NAN";
    private static final String PHP_INFINITY = "INF";
    private static final Pattern NOT_IN_VARIABLE_NAME = Pattern.compile("[^a-zA-Z0-9_\\x{80}-\\x{10FFFF}]+");

    private DBDAttributeBinding[] columns;
    private int rowNum = 0;

    private boolean formatDateISO = true;
    private ProgramLanguages language;
    private String rowDelimiter;
    private char quoteChar = '"';

    enum ProgramLanguages {
        PHP_VERSION_LESS_5_and_4 ("PHP < 5.4"), PHP_VERSION_AT_LEAST_5_AND_4("PHP 5.4+");
        private final String value;
        ProgramLanguages(String v) {
            value = v;
        }
        public String value() {
            return value;
        }
        public static ProgramLanguages fromValue(String v) {
            for (ProgramLanguages s : ProgramLanguages.values()) {
                if (s.value.equals(v)) {
                    return s;
                }
            }
            return PHP_VERSION_LESS_5_and_4;
        }
    }

    @Override
    public void init(IStreamDataExporterSite site) throws DBException
    {
        super.init(site);
        Map<String, Object> properties = site.getProperties();
        formatDateISO = CommonUtils.getBoolean(site.getProperties().get(PROP_FORMAT_DATE_ISO), true);
        language = ProgramLanguages.fromValue(CommonUtils.toString(properties.get(PROP_LANGUAGE)));
        this.rowDelimiter = StreamTransferUtils.getDelimiterString(properties, PROP_ROW_DELIMITER);
        if (ROW_DELIMITER_DEFAULT.equalsIgnoreCase(this.rowDelimiter.trim())) {
            this.rowDelimiter = GeneralUtils.getDefaultLineSeparator();
        }
        Object quoteProp = properties.get(PROP_QUOTE_CHAR);
        if (!quoteProp.equals(DEF_QUOTE_CHAR)) {
            quoteChar = '\'';
        }
    }

    @Override
    public void exportHeader(DBCSession session) throws DBException, IOException {
        columns = getSite().getAttributes();
        // The name of a query is its text
        String variableName = NOT_IN_VARIABLE_NAME.matcher(getSite().getSource().getName()).replaceAll("_");
        if (Character.isDigit(variableName.charAt(0))) {
            variableName = "_" + variableName;
        }
        PrintWriter out = getWriter();
        out.write("<?php" + rowDelimiter);
        out.write("$" + variableName + " = ");
        if(language == ProgramLanguages.PHP_VERSION_LESS_5_and_4) {
            out.write("array(" + rowDelimiter);
        } else {
            out.write("[" + rowDelimiter);
        }
        rowNum = 0;
    }

    @Override
    public void exportRow(DBCSession session, DBCResultSet resultSet, Object[] row) throws DBException, IOException {
        PrintWriter out = getWriter();
        if (rowNum > 0) {
            out.write("," + rowDelimiter);
        }
        rowNum++;
        if(language == ProgramLanguages.PHP_VERSION_LESS_5_and_4) {
            out.write("\tarray(" + rowDelimiter);
        } else {
            out.write("\t[" + rowDelimiter);
        }
        for (int i = 0; i < columns.length; i++) {
            DBDAttributeBinding column = columns[i];
            String columnName = column.getLabel();
            if (CommonUtils.isEmpty(columnName)) {
                columnName = column.getName();
            }
            out.write("\t\t" + getStringLiteral(columnName) + " => ");
            Object cellValue = row[i];
            if (DBUtils.isNullValue(cellValue)) {
                writeTextCell(null);
            } else if (cellValue instanceof DBDContent) {
                // Content
                // Inline textual content and handle binaries in some special way
                DBDContent content = (DBDContent) cellValue;
                try {
                    DBDContentStorage cs = content.getContents(session.getProgressMonitor());
                    if (cs != null) {
                        if (ContentUtils.isTextContent(content)) {
                            try (Reader in = cs.getContentReader()) {
                                out.write(quoteChar);
                                writeCellValue(in);
                                out.write(quoteChar);
                            }
                        } else {
                            writeBinaryCell(cs);
                        }
                    }
                } finally {
                    DTUtils.closeContents(resultSet, content);
                }
            } else {
                if (CommonUtils.isNaN(cellValue)) {
                    out.write(PHP_NAN);
                } else if (CommonUtils.isInfinite(cellValue)) {
                    out.write(((Number) cellValue).doubleValue() > 0 ? PHP_INFINITY : "-" + PHP_INFINITY);
                } else if (cellValue instanceof Number || cellValue instanceof Boolean) {
                    out.write(cellValue.toString());
                } else if (formatDateISO && getInstant(column, cellValue) instanceof OffsetDateTime instant) {
                    writeTextCell(JSONUtils.formatDate(DateTimeDataFormatter.toTimestamp(instant)));
                } else if (cellValue instanceof Date && formatDateISO) {
                    writeTextCell(JSONUtils.formatDate((Date) cellValue));
                } else if (cellValue instanceof LocalTime time && formatDateISO) {
                    writeTextCell(DateTimeFormatter.ISO_LOCAL_TIME.format(time));
                } else if (formatDateISO && isMissingTime(cellValue)) {
                    writeTextCell(formatMissingTime(cellValue));
                } else if (formatDateISO && cellValue instanceof TemporalAccessor time) {
                    writeTextCell(getExactDisplayString(column, time));
                } else {
                    writeTextCell(super.getValueDisplayString(column, cellValue));
                }
            }
            if (i < columns.length - 1) {
                out.write(",");
            }
            out.write(rowDelimiter);
        }
        if(language == ProgramLanguages.PHP_VERSION_LESS_5_and_4) {
            out.write("\t)");
        } else {
            out.write("\t]");
        }

    }

    @Override
    public void exportFooter(DBRProgressMonitor monitor) throws DBException, IOException {
        PrintWriter out = getWriter();
        if(language == ProgramLanguages.PHP_VERSION_LESS_5_and_4) {
            out.write(rowDelimiter + ");");
        } else {
            out.write(rowDelimiter + "];");
        }
        out.write(rowDelimiter + "?>");
    }

    private void writeTextCell(@Nullable String value)
    {
        if (value != null) {
            getWriter().write(getStringLiteral(value));
        } else {
            getWriter().write("null");
        }
    }

    private void writeCellValue(Reader reader) throws IOException
    {
        // Copy reader
        char buffer[] = new char[2000];
        for (;;) {
            int count = reader.read(buffer);
            if (count <= 0) {
                break;
            }
            getWriter().write(escapeString(new String(buffer, 0, count)));
        }
    }

    private void writeBinaryCell(@NotNull DBDContentStorage cs) throws IOException {
        PrintWriter out = getWriter();
        out.write(quoteChar);
        getSite().writeBinaryText(cs, new Writer() {
            @Override
            public void write(@NotNull char[] text, int offset, int length) {
                out.write(escapeString(new String(text, offset, length)));
            }

            @Override
            public void flush() {
                // The export flushes its writer
            }

            @Override
            public void close() {
                // The export's writer stays open
            }
        }, false);
        out.write(quoteChar);
    }

    @NotNull
    private String getStringLiteral(@NotNull String value) {
        return quoteChar + escapeString(value) + quoteChar;
    }

    @NotNull
    private String escapeString(@NotNull String value) {
        StringBuilder result = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == quoteChar || c == '\\') {
                result.append('\\').append(c);
            } else if (quoteChar != '"') {
                result.append(c);
            } else {
                switch (c) {
                    case '$' -> result.append("\\$");
                    case '\n' -> result.append("\\n");
                    case '\r' -> result.append("\\r");
                    case '\t' -> result.append("\\t");
                    default -> {
                        if (c < ' ') {
                            result.append(String.format("\\x%02x", (int) c));
                        } else {
                            result.append(c);
                        }
                    }
                }
            }
        }
        return result.toString();
    }
}
