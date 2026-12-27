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

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.tools.transfer.stream.IStreamDataExporter;
import com.seizia.chromite.tools.transfer.stream.IStreamDataExporterSite;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Abstract Exporter
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: java.util.Date에 없는 시각을 날짜로 알아보고 ISO 글로 쓰는 메서드를 둠. 내보내기 여럿이 날짜를
 *   {@code instanceof Date}로 가린다(작업 983, docs/chromite/missing-times.md)
 */
public abstract class StreamExporterAbstract implements IStreamDataExporter {

    private static final DateTimeFormatter ISO_WALL_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS");

    private IStreamDataExporterSite site;
    private DBDDisplayFormat exportFormat;

    public IStreamDataExporterSite getSite()
    {
        return site;
    }

    protected PrintWriter getWriter() {
        return site.getWriter();
    }

    protected OutputStream getOutputStream() {
        return site.getOutputStream();
    }

    @Override
    public void init(IStreamDataExporterSite site) throws DBException
    {
        this.site = site;
    }

    @Override
    public void dispose() throws IOException
    {
        // do nothing
    }

    protected String getValueDisplayString(
        DBDAttributeBinding column,
        Object value)
    {
        final DBDValueHandler valueHandler = column.getValueHandler();
        return valueHandler.getValueDisplayString(column, value, getValueExportFormat(column));
    }

    protected DBDDisplayFormat getValueExportFormat(DBDAttributeBinding column) {
        if (this.exportFormat == null) {
            this.exportFormat = getSite().getExportFormat();
        }
        return this.exportFormat;
    }

    /**
     * Whether a value is a date or a time that java.util.Date does not have, in a column where the other values are such dates.
     */
    protected static boolean isMissingTime(@Nullable Object value) {
        return value instanceof LocalDateTime dateTime && !DateTimeDataFormatter.isInJavaCalendar(dateTime)
            || value instanceof LocalDate date && !DateTimeDataFormatter.isInJavaCalendar(date);
    }

    /**
     * The ISO text of a value that {@link #isMissingTime} is true for. Without the "Z" of the other times: the time zone has no
     * such time, so it is no instant.
     */
    @NotNull
    protected static String formatMissingTime(@NotNull Object value) {
        return value instanceof LocalDateTime dateTime ? ISO_WALL_TIME.format(dateTime) : value.toString();
    }

}