/*
 * Chromite - Database Workbench
 * Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.ext.mysql.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mysql.MySQLConstants;
import com.seizia.chromite.ext.mysql.model.MySQLDataSource;
import com.seizia.chromite.model.data.DBDSessionZone;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.data.InstantReader;
import com.seizia.chromite.model.struct.DBSTypedObject;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * The time zone of a MySQL or MariaDB session.
 *
 * 설계: only the server knows the zone. {@code SYSTEM} names none, a name has the rules of the server's own tables, and a statement of
 * the user may have changed it. So the changes of its offset are asked with {@code FROM_UNIXTIME}, all of them before the first value:
 * no statement can run between the rows of a result that the driver is still receiving, and one for each value would be slow.
 *
 * 변경 이력:
 * - 2026-12-30 만듦 (작업 1359, docs/chromite/swing-data-transfer.md "MySQL과 MariaDB의 TIMESTAMP")
 */
public final class MySQLSessionZone implements DBDSessionZone {

    private static final Log log = Log.getLog(MySQLSessionZone.class);

    // The first second that a TIMESTAMP holds. MariaDB doesn't convert the one before
    private static final long FIRST = 1;
    // The seconds between two times whose offsets are compared. No zone changes its offset and back within a week
    private static final int[] STEPS = {7 * 24 * 60 * 60, 60 * 60, 60, 1};
    // Up to 2106, the end of a TIMESTAMP in MariaDB. FROM_UNIXTIME is NULL after the end of older servers
    private static final int WEEKS = 7100;
    private static final String DIGITS = "(" + IntStream.range(0, 10).mapToObj(i -> i == 0 ? "SELECT 0 AS d" : "SELECT " + i)
        .collect(Collectors.joining(" UNION ALL ")) + ")";
    private static final String NUMBERS = "(SELECT a.d + 10 * b.d + 100 * c.d + 1000 * e.d AS n FROM "
        + DIGITS + " a, " + DIGITS + " b, " + DIGITS + " c, " + DIGITS + " e)";
    // Times of a driver that converts none, in winter and in summer
    private static final String[] PROBES = {"2026-01-15 12:00:00", "2026-07-15 12:00:00"};

    private static final DateTimeFormatter TEXT_FORMAT = new DateTimeFormatterBuilder()
        .appendPattern("uuuu-MM-dd HH:mm:ss")
        .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
        .toFormatter();

    // The offsets in seconds by the second at which each begins
    private final TreeMap<Long, Integer> offsets = new TreeMap<>();
    private final boolean convertedByDriver;
    private final boolean textConvertedByDriver;
    private final boolean cutsFraction;
    private final boolean readsOffsets;

    private MySQLSessionZone(@NotNull JDBCSession session, @NotNull MySQLDataSource dataSource) throws SQLException {
        cutsFraction = dataSource.isMariaDB();
        readsOffsets = dataSource.supportsTimestampOffsets();
        boolean converted = false;
        boolean textConverted = false;
        try (JDBCPreparedStatement statement = session.prepareStatement(
                "SELECT TIMESTAMP('" + String.join("'), TIMESTAMP('", PROBES) + "')");
             JDBCResultSet result = statement.executeQuery()
        ) {
            result.next();
            for (int i = 0; i < PROBES.length; i++) {
                converted |= !Timestamp.valueOf(PROBES[i]).equals(result.getTimestamp(i + 1));
                textConverted |= !result.getString(i + 1).startsWith(PROBES[i]);
            }
        }
        convertedByDriver = converted;
        textConvertedByDriver = textConverted;
        readOffsets(session);
    }

    private void readOffsets(@NotNull JDBCSession session) throws SQLException {
        List<Long> starts = List.of(FIRST);
        int count = WEEKS;
        for (int i = 0; i < STEPS.length && !starts.isEmpty(); i++) {
            if (i > 0) {
                count = STEPS[i - 1] / STEPS[i];
            }
            String second = "(s.t + w.n * " + STEPS[i] + ")";
            String next = "(s.t + (w.n + 1) * " + STEPS[i] + ")";
            String start = starts.stream().map(t -> "SELECT " + t + " AS t").collect(Collectors.joining(" UNION ALL "));
            Map<Long, Integer> changes = new TreeMap<>();
            try (JDBCPreparedStatement statement = session.prepareStatement(
                    "SELECT " + second + ", " + next + ", " + getOffset(second) + ", " + getOffset(next)
                        + " FROM (" + start + ") s, " + NUMBERS + " w WHERE w.n < " + count
                        + " AND (" + second + " = " + FIRST + " OR " + getOffset(second) + " <> " + getOffset(next) + ")");
                 JDBCResultSet result = statement.executeQuery()
            ) {
                while (result.next()) {
                    long time = result.getLong(1);
                    if (time == FIRST) {
                        offsets.put(Long.MIN_VALUE, result.getInt(3));
                    }
                    if (result.getInt(3) != result.getInt(4) && !result.wasNull()) {
                        changes.put(i == STEPS.length - 1 ? result.getLong(2) : time, result.getInt(4));
                    }
                }
            }
            if (i == STEPS.length - 1) {
                offsets.putAll(changes);
            }
            starts = new ArrayList<>(changes.keySet());
        }
        if (offsets.isEmpty()) {
            throw new SQLException("The server did not tell the time zone of the session");
        }
    }

    @NotNull
    private static String getOffset(@NotNull String second) {
        return "(TIMESTAMPDIFF(SECOND, '1970-01-01 00:00:00', FROM_UNIXTIME" + second + ") - " + second + ")";
    }

    @Nullable
    @Override
    public LocalDateTime readTime(@NotNull DBCResultSet resultSet, int index, @NotNull Object value) {
        LocalDateTime textTime = value instanceof String text ? InstantReader.readWallTime(text) : null;
        if (value instanceof String && textTime == null) {
            return null;
        }
        if (resultSet instanceof JDBCResultSet dbResult) {
            try {
                // No driver converts this one
                LocalDateTime time = dbResult.getObject(index + 1, LocalDateTime.class);
                if (time != null) {
                    return time;
                }
            } catch (SQLException | RuntimeException e) {
                log.debug("Can't read the session time: " + e.getMessage());
            }
        }
        // A row that the grid has read before
        return switch (value) {
            case Timestamp timestamp -> convertedByDriver ? toSessionTime(timestamp.toInstant()) : timestamp.toLocalDateTime();
            case LocalDateTime time -> time;
            case String text -> textConvertedByDriver ? toSessionTime(textTime.atZone(ZoneId.systemDefault()).toInstant()) : textTime;
            default -> null;
        };
    }

    @Nullable
    @Override
    public String toServerText(@NotNull OffsetDateTime instant) {
        // The MariaDB driver cuts a longer fraction, Connector/J rounds it as the server does
        OffsetDateTime sent = cutsFraction ? instant.truncatedTo(ChronoUnit.MICROS) : instant;
        LocalDateTime wallTime = toSessionTime(sent.toInstant());
        if (sent.isEqual(toInstant(wallTime))) {
            return TEXT_FORMAT.format(wallTime);
        }
        return readsOffsets ? TEXT_FORMAT.format(sent.withOffsetSameInstant(ZoneOffset.UTC)) + "+00:00" : null;
    }

    @NotNull
    @Override
    public LocalDateTime toSessionTime(@NotNull Instant instant) {
        return LocalDateTime.ofEpochSecond(
            instant.getEpochSecond() + offsets.floorEntry(instant.getEpochSecond()).getValue(), instant.getNano(), ZoneOffset.UTC);
    }

    @NotNull
    @Override
    public OffsetDateTime toInstant(@NotNull LocalDateTime sessionTime) {
        long local = sessionTime.toEpochSecond(ZoneOffset.UTC);
        // The offsets around the time, the earlier one first
        long second = local - offsets.floorEntry(local - ZoneOffset.MAX.getTotalSeconds()).getValue();
        for (int offset : offsets.subMap(
            offsets.floorKey(local - ZoneOffset.MAX.getTotalSeconds()), true, local + ZoneOffset.MAX.getTotalSeconds(), true).values()
        ) {
            if (offsets.floorEntry(local - offset).getValue() == offset) {
                second = local - offset;
                break;
            }
        }
        return Instant.ofEpochSecond(second, sessionTime.getNano()).atZone(ZoneId.systemDefault()).toOffsetDateTime();
    }

    public static final class Reader implements DBDSessionZone.Reader {

        @Override
        public boolean isSessionTime(@NotNull DBSTypedObject type) {
            return MySQLConstants.TYPE_TIMESTAMP.equalsIgnoreCase(type.getTypeName());
        }

        @NotNull
        @Override
        public DBDSessionZone readZone(@NotNull DBCSession session) throws DBCException {
            try {
                return new MySQLSessionZone((JDBCSession) session, (MySQLDataSource) session.getDataSource());
            } catch (SQLException e) {
                throw new DBCException("Can't read the time zone of the session: " + e.getMessage(), e);
            }
        }
    }
}
