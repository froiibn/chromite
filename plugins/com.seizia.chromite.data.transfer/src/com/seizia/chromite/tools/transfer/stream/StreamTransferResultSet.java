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
import com.seizia.chromite.model.impl.data.InstantReader;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.impl.data.formatters.DateTimePattern;
import com.seizia.chromite.model.impl.local.LocalResultSetColumn;
import com.seizia.chromite.model.impl.local.LocalResultSetMeta;
import org.jkiss.utils.CommonUtils;

import java.sql.Timestamp;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalQueries;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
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
 * - 2026-12-28 순간을 담는 열의 시각은 파일에 적힌 그대로 넘김({@link #setWallTimeColumn}): 시간대는 소비자가 정한다 (작업 977,
 *   docs/chromite/date-input.md "순간을 담는 열")
 * - 2026-12-28 가져오기 설정의 시간대를 파일에 적힌 시각의 시간대로 읽음. 앱의 시간대에서 그 시간대로, 거꾸로 옮겼다 (작업 977, 같은 문서
 *   "파일의 시간대")
 * - 2026-12-30 MySQL·MariaDB TIMESTAMP에 넣을 시각은 파일의 오프셋과 함께 넘김({@link #setOffsetColumn}) (작업 1359,
 *   docs/chromite/swing-data-transfer.md "MySQL과 MariaDB의 TIMESTAMP")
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
    // Of the times without an offset in the file, null if not told
    private ZoneId fileZone;
    private final Set<StreamDataImporterColumnInfo> wallTimeColumns = new HashSet<>();
    private final Set<StreamDataImporterColumnInfo> offsetColumns = new HashSet<>();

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
        if (value != null && (dateTimeFormat != null || fileZone != null)
            && attr.getDataKind() == DBPDataKind.DATETIME && !(value instanceof Date)
        ) {
            // Convert string to timestamp
            String strValue = CommonUtils.toString(value);
            if (CommonUtils.isEmptyTrimmed(strValue)) {
                return null;
            }
            boolean wallTime = wallTimeColumns.contains(attr);
            if (dateTimeFormat != null) {
                try {
                    TemporalAccessor ta = dateTimeFormat.parse(strValue, temporal -> temporal);
                    Object zonedTime = toZonedTime(ta, offsetColumns.contains(attr));
                    return zonedTime != null ? zonedTime : toLocalTimestamp(ta, strValue, wallTime);
                } catch (Exception e) {
                    if (dateTimeFormat.isConfusable(strValue)) {
                        return new DateTimeCustomValueHandler.RefusedText(strValue);
                    }
                    // Can't parse. Ignore format then
                    log.debug("Error parsing datetime string: " + e.getMessage());
                }
            }
            if (fileZone != null && !wallTime && strValue.indexOf(':') >= 0) {
                // The server would read the time as one without a zone. A date alone stays the same day
                LocalDateTime dateTime = InstantReader.readWallTime(strValue);
                if (dateTime != null) {
                    return toFileInstant(dateTime, strValue);
                }
            }
        }

        return value;
    }

    @Override
    public Object getAttributeValue(String name) throws DBCException {
        return null;
    }

    @Nullable
    private static Object toZonedTime(@NotNull TemporalAccessor ta, boolean keepOffset) {
        // ZonedDateTime.from() throws when no zone was parsed, so check first to avoid an exception for every value
        if (ta.query(TemporalQueries.zone()) == null) {
            return null;
        }
        try {
            OffsetDateTime time = ZonedDateTime.from(ta).toOffsetDateTime();
            return keepOffset ? time : DateTimeDataFormatter.toTimestamp(time);
        } catch (DateTimeException | IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * @param wallTime whether the consumer needs the time as it is in the file
     * @return a Timestamp, a LocalDateTime for a time that java.util.Date does not have, or the text to refuse
     */
    @NotNull
    private Object toLocalTimestamp(@NotNull TemporalAccessor ta, @NotNull String text, boolean wallTime) {
        if (!ta.isSupported(ChronoField.NANO_OF_SECOND)) {
            log.debug("No time present in datetime string, defaulting to the start of the day");
            // In every zone the same day: moved to another zone it could become the day before
            LocalDateTime start = LocalDate.from(ta).atStartOfDay();
            return wallTime ? start : toTimestamp(start);
        }
        LocalDateTime localDT = LocalDateTime.from(ta);
        if (fileZone != null && !wallTime) {
            return toFileInstant(localDT, text);
        }
        // We use java.sql.Timestamp.valueOf because classic date/time conversion turns "pre-historic" Gregorian
        // dates into incorrect SQL timestamps (in Julian calendar). E.g. 0001-01-01->0001-01-03
        return wallTime ? localDT : toTimestamp(localDT);
    }

    /**
     * The instant of a time without an offset in the zone of the file, as a time with an offset gets it.
     *
     * @return the text to refuse if the zone skips this time
     */
    @NotNull
    private Object toFileInstant(@NotNull LocalDateTime dateTime, @NotNull String text) {
        OffsetDateTime instant = InstantReader.toInstant(dateTime, fileZone);
        return instant == null ? new DateTimeCustomValueHandler.RefusedText(text) : DateTimeDataFormatter.toTimestamp(instant);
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

    /**
     * Gives the times without an offset of a column as LocalDateTime: a Timestamp is an instant already.
     */
    public void setWallTimeColumn(@NotNull StreamDataImporterColumnInfo column) {
        wallTimeColumns.add(column);
    }

    /**
     * Gives the times of a column that have an offset in the file with it: the consumer needs the zone of its session for them.
     */
    public void setOffsetColumn(@NotNull StreamDataImporterColumnInfo column) {
        offsetColumns.add(column);
    }

    /**
     * @param fileZone the zone of the times without an offset in the file
     */
    public void setDateTimeFormat(@Nullable DateTimePattern dateTimeFormat, @Nullable ZoneId fileZone) {
        this.dateTimeFormat = dateTimeFormat;
        this.fileZone = fileZone;
    }
}
