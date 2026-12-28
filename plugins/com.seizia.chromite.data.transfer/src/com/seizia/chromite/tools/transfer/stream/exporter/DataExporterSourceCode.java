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

import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDContentStorage;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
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
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.Date;
import java.util.Map;

/**
 * 변경 이력:
 * - 2026-12-28 Chromite: java.util.Date에 없는 시각도 ISO 형식으로 씀 (작업 983, docs/chromite/missing-times.md)
 * - 2026-12-28 Chromite: LocalTime(PostgreSQL time)도 소수 초의 모든 자리를 ISO 형식으로 씀 (작업 1009, docs/chromite/exact-times.md)
 * - 2026-12-28 Chromite: 오프셋이 있는 시각도 소수 초의 모든 자리를 씀 (작업 1025, docs/chromite/exact-times.md)
 */
public class DataExporterSourceCode extends StreamExporterAbstract implements IDocumentDataExporter {

    private static final String PROP_FORMAT_DATE_ISO = "formatDateISOPHP";
    private static final String PROP_LANGUAGE = "language";
    private static final String PROP_QUOTE_CHAR = "quoteChar";
    private static final String PROP_ROW_DELIMITER = "rowDelimiter";

    private static final String ROW_DELIMITER_DEFAULT = "default";
    private static final String DEF_QUOTE_CHAR = "\"";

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
        String tableName = getSite().getSource().getName();
        PrintWriter out = getWriter();
        out.write("<?php" + rowDelimiter);
        out.write("$" + tableName + " = ");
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
            out.write("\t\t" + quoteChar + JSONUtils.escapeJsonString(columnName) + quoteChar + " => ");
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
                            getSite().writeBinaryData(cs);
                        }
                    }
                } finally {
                    DTUtils.closeContents(resultSet, content);
                }
            } else {
                if (cellValue instanceof Number || cellValue instanceof Boolean) {
                    out.write(cellValue.toString());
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
            getWriter().write(quoteChar + JSONUtils.escapeJsonString(value) + quoteChar);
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
            getWriter().write(JSONUtils.escapeJsonString(new String(buffer, 0, count)));
        }
    }
}
