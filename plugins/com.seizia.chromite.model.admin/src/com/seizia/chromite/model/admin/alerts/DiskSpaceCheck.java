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
package com.seizia.chromite.model.admin.alerts;

import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.admin.ServerAdminProfile;
import com.seizia.chromite.model.connection.DBPConnectionType;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Tells when a volume or tablespace of a server runs out of space: past it, the server can no longer write.
 *
 * 설계(언제 알리는가): 볼륨이나 테이블스페이스마다 {@link SessionLimitCheck}처럼 비율에 이를 때 한 번이고, 비율보다 {@link #MARGIN_PERCENT}포인트 아래로
 * 내려가야 끝난 것으로 본다. 알림은 {@link LongTransactionsCheck}처럼 연결마다 하나로, 새로 비율에 이른 곳 가운데 가장 찬 곳을 말하고 나머지는 수로 적는다.
 * 디스크는 세션보다 천천히 차므로 더 드물게 읽는다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 816, docs/chromite/server-alerts.md)
 */
final class DiskSpaceCheck extends ServerAlertCheck {

    private static final long INTERVAL_MILLIS = 300_000;
    private static final int MARGIN_PERCENT = 5;

    // The checks that told about something, to not tell the same twice. Guarded by itself, also the change of what they told
    private static final Set<DiskSpaceCheck> TELLING = new HashSet<>();

    private final DiskSpaceReader reader;

    // Guarded by TELLING. The places this check told about that are still full
    private Set<String> told = Set.of();
    // Guarded by this. The place of the shown notice; null when none is shown
    @Nullable
    private String shown;
    private int alertNumber;

    private DiskSpaceCheck(
        @NotNull DBPDataSourceContainer container,
        @NotNull DBPDataSource dataSource,
        @NotNull DiskSpaceReader reader
    ) {
        super(container, dataSource);
        this.reader = reader;
    }

    /**
     * @return null when the alert is not offered for this database
     */
    @Nullable
    static DiskSpaceCheck create(@NotNull DBPDataSourceContainer container, @NotNull DBPDataSource dataSource) {
        DiskSpaceReader reader = DiskSpaceReader.create(dataSource);
        return reader == null ? null : new DiskSpaceCheck(container, dataSource, reader);
    }

    @NotNull
    @Override
    ServerAlertKind getKind() {
        return ServerAlertKind.DISK_SPACE;
    }

    @Override
    boolean isEnabled(@NotNull DBPConnectionType type) {
        return type.isAlertDiskSpace();
    }

    @Override
    long getIntervalMillis() {
        return INTERVAL_MILLIS;
    }

    @Nullable
    @Override
    String findMissingRight(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile) throws SQLException {
        return reader.findMissingRight(session);
    }

    @Override
    void run(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile, @NotNull DBPConnectionType type) throws SQLException {
        update(reader.read(session), type.getDiskSpacePercent());
    }

    /**
     * @param places the fullest first
     */
    private synchronized void update(@NotNull List<DiskSpaceReader.Place> places, int percent) {
        List<DiskSpaceReader.Place> full = new ArrayList<>();
        List<DiskSpaceReader.Place> fresh = new ArrayList<>();
        Set<String> names = new HashSet<>();
        // Two connections to one server can be checked at the same time
        synchronized (TELLING) {
            for (DiskSpaceReader.Place place : places) {
                boolean known = told.contains(place.name());
                if (!place.isAtLeast(known ? percent - MARGIN_PERCENT : percent) || isToldByOther(place.name())) {
                    continue;
                }
                full.add(place);
                names.add(place.name());
                if (!known) {
                    fresh.add(place);
                }
            }
            told = names;
            if (names.isEmpty()) {
                TELLING.remove(this);
            } else {
                TELLING.add(this);
            }
        }
        if (!fresh.isEmpty()) {
            show(fresh.getFirst(), full.size() - 1);
        } else if (shown != null && !names.contains(shown)) {
            if (full.isEmpty()) {
                close();
            } else {
                show(full.getFirst(), full.size() - 1);
            }
        }
    }

    private boolean isToldByOther(@NotNull String name) {
        for (DiskSpaceCheck other : TELLING) {
            if (other != this && other.isSameServer(this) && other.told.contains(name)) {
                return true;
            }
        }
        return false;
    }

    private void show(@NotNull DiskSpaceReader.Place place, int others) {
        UIServiceServerAlerts ui = DBWorkbench.findService(UIServiceServerAlerts.class);
        if (ui == null) {
            return;
        }
        shown = place.name();
        int number = ++alertNumber;
        ui.showDiskSpace(new DiskSpaceAlert(
            container,
            place.name(),
            place.tablespace(),
            place.free(),
            place.size(),
            others,
            System.currentTimeMillis(),
            () -> closed(number)));
    }

    private synchronized void closed(int number) {
        if (number == alertNumber) {
            shown = null;
        }
    }

    private void close() {
        shown = null;
        alertNumber++;
        UIServiceServerAlerts ui = DBWorkbench.findService(UIServiceServerAlerts.class);
        if (ui != null) {
            ui.closeDiskSpace(container);
        }
    }

    @Override
    synchronized void stop() {
        synchronized (TELLING) {
            told = Set.of();
            TELLING.remove(this);
        }
        if (shown != null) {
            close();
        }
    }
}
