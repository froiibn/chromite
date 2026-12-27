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
import org.jkiss.dbeaver.DBException;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Tells about transactions of other sessions that stay open for longer than the connection type allows.
 *
 * 설계(언제 알리는가):
 * <ul>
 *     <li>트랜잭션마다 한 번만 알린다. 차단된 세션과 달리 닫은 뒤 다시 알리지 않는다: 오래 도는 배치 작업은 잘못된 것이 아니다.</li>
 *     <li>연결 하나에 알림 창 하나다. 새로 시간을 넘긴 트랜잭션을 말하고 나머지는 수로 적는다. 말한 트랜잭션이 끝나면 떠 있는 알림을 아직 열려 있는
 *     것으로 바꾸고, 하나도 없으면 말없이 닫는다.</li>
 *     <li>이 Chromite의 세션은 뺀다. 자기 트랜잭션은 유휴 트랜잭션 알림({@code IdleTransactionMonitor})이 커밋하거나 롤백할지 묻는다. RAC에서는
 *     세션 번호만으로 자기 세션을 알 수 없어 빼지 않는다.</li>
 *     <li>같은 서버의 연결이 여럿이면 먼저 확인한 쪽만 알린다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 816, docs/chromite/server-alerts.md)
 */
final class LongTransactionsCheck extends ServerAlertCheck {

    private static final long INTERVAL_MILLIS = 60_000;

    // The checks that told about something, to not tell the same twice. Guarded by itself, also the change of what they told
    private static final Set<LongTransactionsCheck> TELLING = new HashSet<>();

    private final LongTransactionsReader reader;

    // Guarded by TELLING. The keys of the transactions this check told about that are still open
    private Set<String> told = Set.of();
    // Guarded by this. The transaction of the shown notice; null when none is shown
    @Nullable
    private String shown;
    private int alertNumber;

    private LongTransactionsCheck(
        @NotNull DBPDataSourceContainer container,
        @NotNull DBPDataSource dataSource,
        @NotNull LongTransactionsReader reader
    ) {
        super(container, dataSource);
        this.reader = reader;
    }

    /**
     * @return null when the alert is not offered for this database
     */
    @Nullable
    static LongTransactionsCheck create(@NotNull DBPDataSourceContainer container, @NotNull DBPDataSource dataSource) {
        LongTransactionsReader reader = LongTransactionsReader.create(dataSource);
        return reader == null ? null : new LongTransactionsCheck(container, dataSource, reader);
    }

    @NotNull
    @Override
    ServerAlertKind getKind() {
        return ServerAlertKind.LONG_TRANSACTIONS;
    }

    @Override
    boolean isEnabled(@NotNull DBPConnectionType type) {
        return type.isAlertLongTransactions();
    }

    @Override
    long getIntervalMillis() {
        return INTERVAL_MILLIS;
    }

    @Nullable
    @Override
    String findMissingRight(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile) throws DBException, SQLException {
        return reader.findMissingRight(session, profile);
    }

    @Override
    void run(@NotNull JDBCSession session, @NotNull ServerAdminProfile profile, @NotNull DBPConnectionType type)
        throws DBException, SQLException {
        List<LongTransactionsReader.Transaction> open = reader.read(session, profile, type.getLongTransactionsMinutes() * 60);
        if (!isMultiInstance(profile)) {
            open.removeIf(transaction -> findOwnSession(transaction.session()) != null);
        }
        update(open);
    }

    private synchronized void update(@NotNull List<LongTransactionsReader.Transaction> open) {
        List<LongTransactionsReader.Transaction> fresh = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        // Two connections to one server can be checked at the same time
        synchronized (TELLING) {
            open.removeIf(transaction -> isToldByOther(transaction.key()));
            for (LongTransactionsReader.Transaction transaction : open) {
                keys.add(transaction.key());
                if (!told.contains(transaction.key())) {
                    fresh.add(transaction);
                }
            }
            told = keys;
            if (keys.isEmpty()) {
                TELLING.remove(this);
            } else {
                TELLING.add(this);
            }
        }
        if (!fresh.isEmpty()) {
            show(fresh.getFirst(), open.size() - 1);
        } else if (shown != null && !keys.contains(shown)) {
            if (open.isEmpty()) {
                close();
            } else {
                show(open.getFirst(), open.size() - 1);
            }
        }
    }

    private boolean isToldByOther(@NotNull String key) {
        for (LongTransactionsCheck other : TELLING) {
            if (other != this && other.isSameServer(this) && other.told.contains(key)) {
                return true;
            }
        }
        return false;
    }

    private void show(@NotNull LongTransactionsReader.Transaction transaction, int others) {
        UIServiceServerAlerts ui = DBWorkbench.findService(UIServiceServerAlerts.class);
        if (ui == null) {
            return;
        }
        shown = transaction.key();
        int number = ++alertNumber;
        ui.showLongTransaction(new LongTransactionAlert(
            container,
            transaction.session(),
            transaction.login(),
            System.currentTimeMillis() - transaction.ageMillis(),
            others,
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
            ui.closeLongTransaction(container);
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
