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
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDInstantValueHandler;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.tools.transfer.stream.IStreamDataExporter;
import com.seizia.chromite.tools.transfer.stream.IStreamDataExporterSite;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;

/**
 * Abstract Exporter
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: java.util.Date에 없는 시각을 날짜로 알아보고 ISO 글로 쓰는 메서드를 둠. 내보내기 여럿이 날짜를
 *   {@code instanceof Date}로 가린다(작업 983, docs/chromite/missing-times.md)
 * - 2026-12-28 Chromite: 이 시각의 밀리초보다 작은 자리도 쓰고, 화면 형식이 줄인 소수 초를 채우는 메서드를 둠
 *   (작업 1025, docs/chromite/exact-times.md)
 * - 2026-12-29 Chromite: 화면이 앞 2,000바이트만 보이는 이진 값을 전부 씀 (작업 1209, docs/chromite/swing-data-transfer.md "잘린 글")
 * - 2026-12-29 Chromite: CSV와 XML이 쓰는, 기본 화면 형식이 줄인 소수 초를 채운 글을 둠({@link #getFileDisplayString}) (작업 1184,
 *   docs/chromite/exact-times.md "CSV와 XML")
 * - 2026-12-30 Chromite: 값의 순간을 열의 처리기에 물음({@link #getInstant}) (작업 1362, docs/chromite/exact-times.md "파일로 내보내는 순간")
 */
public abstract class StreamExporterAbstract implements IStreamDataExporter {

    private static final DateTimeFormatter ISO_WALL_TIME = new DateTimeFormatterBuilder()
        .appendPattern("uuuu-MM-dd'T'HH:mm:ss")
        .appendFraction(ChronoField.NANO_OF_SECOND, 3, 9, true)
        .toFormatter();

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
        return DBValueFormatting.getWholeDisplayString(value, valueHandler.getValueDisplayString(column, value, getValueExportFormat(column)));
    }

    /**
     * The display text with all digits of the fractions, for a file that other programs read: its reader has nothing else to see
     * that digits are missing.
     */
    @NotNull
    protected String getFileDisplayString(@NotNull DBDAttributeBinding column, @Nullable Object value) {
        return DBValueFormatting.getExactDisplayString(column.getValueHandler(), column, value, getValueDisplayString(column, value));
    }

    protected DBDDisplayFormat getValueExportFormat(DBDAttributeBinding column) {
        if (this.exportFormat == null) {
            this.exportFormat = getSite().getExportFormat();
        }
        return this.exportFormat;
    }

    /**
     * The instant of a value that tells only a wall time, null if it is none or has its offset
     * ({@link DBDInstantValueHandler#getInstant}).
     */
    @Nullable
    protected static OffsetDateTime getInstant(@NotNull DBDAttributeBinding column, @Nullable Object value) {
        return value != null && column.getValueHandler() instanceof DBDInstantValueHandler handler ? handler.getInstant(column, value) : null;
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

    /**
     * The display text of a time that is no java.util.Date, with the digits of the fraction that the format leaves out. These
     * values are not written in the ISO form: files exported before have them in the display format.
     */
    @NotNull
    protected String getExactDisplayString(@NotNull DBDAttributeBinding column, @NotNull TemporalAccessor value) {
        return DBValueFormatting.addFraction(getValueDisplayString(column, value), value);
    }

}