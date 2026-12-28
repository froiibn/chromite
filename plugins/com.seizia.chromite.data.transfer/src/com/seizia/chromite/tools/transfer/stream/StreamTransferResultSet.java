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
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.data.DBDValueMeta;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.impl.data.DateTimeCustomValueHandler;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.impl.data.formatters.DateTimePattern;
import com.seizia.chromite.model.impl.local.LocalResultSetColumn;
import com.seizia.chromite.model.impl.local.LocalResultSetMeta;
import org.jkiss.utils.CommonUtils;

import java.sql.Timestamp;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalQueries;
import java.util.Date;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Stream producer result set
 *
 * 변경 이력:
 * - 2026-12-27 날짜를 결과 표와 같은 형식 클래스로 읽음. 우리가 내보낸 CSV의 오프셋 초와 1582년 전 날짜가 다른 시각으로 들어갔다
 *   (작업 939, docs/chromite/offset-seconds.md)
 * - 2026-12-28 일이나 월이 먼저인 형식으로 읽지 못한 숫자 날짜는 서버에 보내지 않고 거절함. 서버가 일과 월을 바꿔 읽을 수 있다. 시각이 없는 날짜는
 *   시간대를 바꾸지 않음
 *   (작업 941, docs/chromite/date-input.md)
 * - 2026-12-28 java.util.Date에 없는 시각(서머타임이 건너뛴 02:30)을 LocalDateTime으로 넘김. 한 시간 뒤의 시각으로 들어갔다
 *   (작업 983, docs/chromite/missing-times.md)
 * - 2026-12-28 시간대가 있는 형식으로 읽은 시각의 소수 자리를 모두 넘김. 밀리초 아래가 버려졌다 (작업 974, docs/chromite/date-input.md)
 */
public class StreamTransferResultSet implements DBCResultSet {

    private static final Log log = Log.getLog(StreamTransferResultSet.class);

    private final DBCSession session;
    private final DBCStatement statement;
    private final StreamEntityMapping entityMapping;
    private final List<DBCAttributeMetaData> metaAttrs;
    // Stream row: values in source attributes order
    private Object[] streamRow;
    private final List<StreamDataImporterColumnInfo> attributeMappings;
    private DateTimePattern dateTimeFormat;
    private ZoneId dateTimeZoneId;

    public StreamTransferResultSet(@NotNull DBCSession session, @NotNull DBCStatement statement, @NotNull StreamEntityMapping entityMapping) {
        this.session = session;
        this.statement = statement;
        this.entityMapping = entityMapping;
        this.attributeMappings = this.entityMapping.getStreamColumns();
        this.metaAttrs = attributeMappings.stream()
            .map(c -> new LocalResultSetColumn(this, c.getOrdinalPosition(), c.getName(), c))
            .collect(Collectors.toList());
    }

    public List<StreamDataImporterColumnInfo> getAttributeMappings() {
        return attributeMappings;
    }

    public void setStreamRow(Object[] streamRow) {
        this.streamRow = streamRow;
    }

    @NotNull
    @Override
    public DBCSession getSession() {
        return session;
    }

    @NotNull
    @Override
    public DBCStatement getSourceStatement() {
        return statement;
    }

    @Override
    public Object getAttributeValue(int index) throws DBCException {
        StreamDataImporterColumnInfo attr = this.attributeMappings.get(index);

        Object value = streamRow[index];
        if (value != null && dateTimeFormat != null && attr.getDataKind() == DBPDataKind.DATETIME && !(value instanceof Date)) {
            // Convert string to timestamp
            String strValue = CommonUtils.toString(value);
            if (CommonUtils.isEmptyTrimmed(strValue)) {
                return null;
            }
            try {
                TemporalAccessor ta = dateTimeFormat.parse(strValue, temporal -> temporal);
                Timestamp zonedTimestamp = toZonedTimestamp(ta);
                value = zonedTimestamp != null ? zonedTimestamp : toLocalTimestamp(ta);
            } catch (Exception e) {
                if (dateTimeFormat.isConfusable(strValue)) {
                    return new DateTimeCustomValueHandler.RefusedText(strValue);
                }
                // Can't parse. Ignore format then
                log.debug("Error parsing datetime string: " + e.getMessage());
            }
        }

        return value;
    }

    @Override
    public Object getAttributeValue(String name) throws DBCException {
        return null;
    }

    @Nullable
    private static Timestamp toZonedTimestamp(@NotNull TemporalAccessor ta) {
        // ZonedDateTime.from() throws when no zone was parsed, so check first to avoid an exception for every value
        if (ta.query(TemporalQueries.zone()) == null) {
            return null;
        }
        try {
            return DateTimeDataFormatter.toTimestamp(ZonedDateTime.from(ta).toOffsetDateTime());
        } catch (DateTimeException | IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * @return a Timestamp, or a LocalDateTime for a time that java.util.Date does not have
     */
    @NotNull
    private Object toLocalTimestamp(@NotNull TemporalAccessor ta) {
        if (!ta.isSupported(ChronoField.NANO_OF_SECOND)) {
            log.debug("No time present in datetime string, defaulting to the start of the day");
            // In every zone the same day: moved to another zone it could become the day before
            return toTimestamp(LocalDate.from(ta).atStartOfDay());
        }
        LocalDateTime localDT = LocalDateTime.from(ta);
        if (dateTimeZoneId != null) {
            // Shift LocalDateTime to specified zone
            // https://stackoverflow.com/questions/42280454/changing-localdatetime-based-on-time-difference-in-current-time-zone-vs-eastern
            localDT = localDT
                .atZone(ZoneId.systemDefault())
                .withZoneSameInstant(dateTimeZoneId)
                .toLocalDateTime();
        }
        // We use java.sql.Timestamp.valueOf because classic date/time conversion turns "pre-historic" Gregorian
        // dates into incorrect SQL timestamps (in Julian calendar). E.g. 0001-01-01->0001-01-03
        return toTimestamp(localDT);
    }

    @NotNull
    private static Object toTimestamp(@NotNull LocalDateTime dateTime) {
        return DateTimeDataFormatter.isInJavaCalendar(dateTime) ? Timestamp.valueOf(dateTime) : dateTime;
    }

    @Override
    public DBDValueMeta getAttributeValueMeta(int index) throws DBCException {
        return null;
    }

    @Override
    public DBDValueMeta getRowMeta() throws DBCException {
        return null;
    }

    @Override
    public boolean nextRow() throws DBCException {
        return false;
    }

    @Override
    public boolean moveTo(int position) throws DBCException {
        return false;
    }

    @NotNull
    @Override
    public DBCResultSetMetaData getMeta() throws DBCException {
        return new LocalResultSetMeta(metaAttrs);
    }

    @Override
    public String getResultSetName() throws DBCException {
        return null;
    }

    @Override
    public Object getFeature(String name) {
        return null;
    }

    @Override
    public void close() {

    }

    public void setDateTimeFormat(DateTimePattern dateTimeFormat, ZoneId dateTimeZoneId) {
        this.dateTimeFormat = dateTimeFormat;
        this.dateTimeZoneId = dateTimeZoneId;
        if (this.dateTimeFormat != null && this.dateTimeZoneId != null) {
            // Set zone to the format.
            // FIXME: it looks like a good idea but in fact iti s not. We can't convert ZonedDateTime into
            // FIXME: proper SQL timestamp for pre-historic (pre-Gregorian) dates.
            // FIXME: so we will shift LocalDateTime in getAttributeValue instead
            // FIXME: https://stackoverflow.com/questions/23975205/why-does-converting-java-dates-before-1582-to-localdate-with-instant-give-a-diff
            //this.dateTimeFormat = this.dateTimeFormat.withZone(dateTimeZoneId);
        }
    }
}
