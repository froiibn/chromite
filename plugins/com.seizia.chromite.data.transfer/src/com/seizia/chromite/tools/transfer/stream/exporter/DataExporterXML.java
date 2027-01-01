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

import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDContentStorage;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.tools.transfer.DTUtils;
import com.seizia.chromite.tools.transfer.stream.IStreamDataExporterSite;
import com.seizia.chromite.utils.ContentUtils;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.xml.XMLUtils;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.Reader;

/**
 * XML Exporter
 *
 * 변경 이력:
 * - 2026-12-29 Chromite: 시각의 소수 초를 모든 자리로 씀 (작업 1184, docs/chromite/exact-times.md "CSV와 XML")
 * - 2026-12-30 Chromite: 숫자를 화면의 글이 아니라 모든 자리로 씀 (작업 1376, docs/chromite/swing-data-transfer.md "XML의 숫자")
 */
public class DataExporterXML extends StreamExporterAbstract {

    private static final String PROP_INCLUDE_DOCTYPE_DECLARATION = "includeDoctype";
    private static final String PROP_FORMAT_NUMBERS = "formatNumbers";

    private DBDAttributeBinding[] columns;
    private String tableName;
    private boolean includeDoctype;
    private boolean formatNumbers;

    @Override
    public void init(IStreamDataExporterSite site) throws DBException
    {
        super.init(site);
        includeDoctype = CommonUtils.getBoolean(site.getProperties().get(PROP_INCLUDE_DOCTYPE_DECLARATION), false);
        formatNumbers = CommonUtils.getBoolean(site.getProperties().get(PROP_FORMAT_NUMBERS), false);
    }

    @Override
    protected DBDDisplayFormat getValueExportFormat(DBDAttributeBinding column) {
        // The text of the grid leaves out digits, and a program can't read its separators
        return column.getDataKind() == DBPDataKind.NUMERIC && !formatNumbers ? DBDDisplayFormat.NATIVE : super.getValueExportFormat(column);
    }

    @Override
    public void exportHeader(DBCSession session) throws DBException, IOException
    {
        columns = getSite().getAttributes();
        printHeader();
    }

    private void printHeader()
    {
        PrintWriter out = getWriter();
        out.write("<?xml version=\"1.0\" encoding=\"" + getSite().getOutputEncoding() + "\"?>\n");
        tableName = escapeXmlElementName(getSite().getSource().getName());
        if (includeDoctype) {
            out.write("<!DOCTYPE " + tableName + " [\n");
            out.write("  <!ELEMENT " + tableName + " (DATA_RECORD*)>\n");
            out.write("  <!ELEMENT DATA_RECORD (");
            int columnsSize = columns.length;
            for (int i = 0; i < columnsSize; i++) {
                String colName = columns[i].getLabel();
                if (CommonUtils.isEmpty(colName)) {
                    colName = columns[i].getName();
                }
                out.write(escapeXmlElementName(colName) + "?");
                if (i < columnsSize - 1) {
                    out.write(",");
                }
            }
            out.write(")+>\n");
            for (int i = 0; i < columnsSize; i++) {
                out.write("  <!ELEMENT " + escapeXmlElementName(columns[i].getName()) + " (#PCDATA)>\n");
            }
            out.write("]>\n");
        }
        out.write("<" + tableName + ">\n");
    }

    @Override
    public void exportRow(DBCSession session, DBCResultSet resultSet, Object[] row) throws DBException, IOException
    {
        PrintWriter out = getWriter();
        out.write("  <DATA_RECORD>\n");
        for (int i = 0; i < row.length; i++) {
            DBDAttributeBinding column = columns[i];
            String columnName = escapeXmlElementName(column.getName());
            out.write("    <" + columnName + ">");
            if (DBUtils.isNullValue(row[i])) {
                writeTextCell(null);
            } else if (row[i] instanceof DBDContent) {
                // Content
                // Inline textual content and handle binaries in some special way
                DBDContent content = (DBDContent)row[i];
                try {
                    DBDContentStorage cs = content.getContents(session.getProgressMonitor());
                    if (cs != null) {
                        if (ContentUtils.isTextContent(content)) {
                            try (Reader reader = cs.getContentReader()) {
                                writeCellValue(reader);
                            }
                        } else {
                            getSite().writeBinaryData(cs);
                        }
                    }
                }
                finally {
                    DTUtils.closeContents(resultSet, content);
                }
            } else {
                writeTextCell(getFileDisplayString(column, row[i]));
            }
            out.write("</" + columnName + ">\n");
        }
        out.write("  </DATA_RECORD>\n");
    }

    @Override
    public void exportFooter(DBRProgressMonitor monitor) {
        getWriter().write("</" + tableName + ">\n");
    }

    private void writeTextCell(@Nullable String value)
    {
        if (value != null) {
            String escapedValue = XMLUtils.escapeXml(value);
            if (escapedValue != null) {
                getWriter().write(escapedValue);
            } else {
                getWriter().write(value);
            }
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
            for (int i = 0; i < count; i++) {
                String escaped = XMLUtils.encodeXMLChar(buffer[i]);
                if (escaped != null) {
                    getWriter().write(escaped);
                } else {
                    getWriter().write(buffer[i]);
                }
            }
        }
    }

    private String escapeXmlElementName(String name) {
        String escapedName = name.replaceAll("[^\\p{Alpha}\\p{Digit}]+", "_");
        char firstCharacter = escapedName.charAt(0);
        if (Character.isAlphabetic(firstCharacter) || firstCharacter == '_') {
            return escapedName;
        }

        return "_" + escapedName;
    }
}
