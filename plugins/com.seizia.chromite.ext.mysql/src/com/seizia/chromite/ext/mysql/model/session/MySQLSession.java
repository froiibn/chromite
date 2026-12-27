/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.ext.mysql.model.session;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.admin.sessions.AbstractServerSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.IPropertyValueValidator;
import com.seizia.chromite.model.meta.Property;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.util.Map;
import java.util.Objects;

/**
 * A session of MySQL or MariaDB.
 *
 * 설계: 성능 열은 {@code sys.processlist}에서 온다. 서버가 세지 않은 값은 NULL이고(MariaDB는 {@code events_statements_current}가 기본으로 꺼져 있다,
 * 백그라운드 스레드) 0이 아니라 빈 값으로 둔다. {@code full_scan}은 그때도 뷰가 NO를 주므로 같은 문장의 값이 없으면 비운다.
 *
 * 변경 이력:
 * - 2026-12-27 세지 않은 성능 값을 0과 NO로 보이지 않음 (작업 943, docs/chromite/swing-admin-tools.md)
 */
public class MySQLSession extends AbstractServerSession {

    static final String CAT_PERFORMANCE = "Performance";

    private final long pid;
    private String user;
    private String host;
    private final String db;
    private String command;
    private long time;
    private String state;
    private String info;

    private String statementLatency;
    private String lockLatency;
    private Long rowsExamined;
    private Long rowsSent;
    private Long rowsAffected;
    private Long tmpTables;
    private Long tmpDiskTables;
    private String fullScan;
    private String lastStatement;
    private String lastStatementLatency;
    private String currentMemory;
    private String trxLatency;
    private String trxState;
    private String trxAutocommit;
    private Long progress;
    private String source;
    private String programName;

    private boolean readPerformanceStats;

    public MySQLSession(ResultSet dbResult, Map<String, Object> options) {
        this.pid = JDBCUtils.safeGetLong(dbResult, "id");
        this.user = JDBCUtils.safeGetString(dbResult, "user");
        this.host = JDBCUtils.safeGetString(dbResult, "host");
        this.db = JDBCUtils.safeGetString(dbResult, "db");
        this.command = JDBCUtils.safeGetString(dbResult, "command");
        this.time = JDBCUtils.safeGetLong(dbResult, "time");
        this.state = JDBCUtils.safeGetString(dbResult, "state");
        this.info = JDBCUtils.safeGetString(dbResult, "info");
        this.readPerformanceStats = CommonUtils.getOption(options, MySQLSessionManager.OPTION_SHOW_PERFORMANCE);
        if (readPerformanceStats) {
            this.statementLatency = JDBCUtils.safeGetString(dbResult, "statement_latency");
            this.lockLatency = JDBCUtils.safeGetString(dbResult, "lock_latency");
            this.rowsExamined = JDBCUtils.safeGetLongNullable(dbResult, "rows_examined");
            this.rowsSent = JDBCUtils.safeGetLongNullable(dbResult, "rows_sent");
            this.rowsAffected = JDBCUtils.safeGetLongNullable(dbResult, "rows_affected");
            this.tmpTables = JDBCUtils.safeGetLongNullable(dbResult, "tmp_tables");
            this.tmpDiskTables = JDBCUtils.safeGetLongNullable(dbResult, "tmp_disk_tables");
            // The view turns "not recorded" into NO
            this.fullScan = rowsExamined == null ? null : JDBCUtils.safeGetString(dbResult, "full_scan");
            this.lastStatement = JDBCUtils.safeGetString(dbResult, "last_statement");
            this.lastStatementLatency = JDBCUtils.safeGetString(dbResult, "last_statement_latency");
            this.currentMemory = JDBCUtils.safeGetString(dbResult, "current_memory");
            this.trxLatency = JDBCUtils.safeGetString(dbResult, "trx_latency");
            this.trxState = JDBCUtils.safeGetString(dbResult, "trx_state");
            this.trxAutocommit = JDBCUtils.safeGetString(dbResult, "trx_autocommit");
            this.progress = JDBCUtils.safeGetLongNullable(dbResult, "progress");
            this.source = JDBCUtils.safeGetString(dbResult, "source");
            this.programName = JDBCUtils.safeGetString(dbResult, "program_name");
        }
    }

    @Property(viewable = true, order = 1)
    public long getPid()
    {
        return pid;
    }

    @Property(viewable = true, order = 2)
    public String getUser()
    {
        return user;
    }

    @Property(viewable = true, order = 3)
    public String getHost()
    {
        return host;
    }

    @Property(viewable = true, order = 4)
    public String getDb()
    {
        return db;
    }

    @Property(viewable = true, order = 5)
    public String getCommand()
    {
        return command;
    }

    @Property(viewable = true, order = 6)
    public long getTime()
    {
        return time;
    }

    @Property(viewable = true, order = 7)
    public String getState()
    {
        return state;
    }

    @Override
    @Property(viewable = true, order = 8)
    public String getActiveQuery()
    {
        return info;
    }

    @Override
    public String getSessionId() {
        return String.valueOf(pid);
    }

    @Property(category = CAT_PERFORMANCE, visibleIf = PerformanceReadingValueValidator.class, order = 9)
    public String getStatementLatency() {
        return statementLatency;
    }

    @Property(category = CAT_PERFORMANCE, visibleIf = PerformanceReadingValueValidator.class, order = 10)
    public String getLockLatency() {
        return lockLatency;
    }

    @Property(category = CAT_PERFORMANCE, visibleIf = PerformanceReadingValueValidator.class, order = 11)
    @Nullable
    public Long getRowsExamined() {
        return rowsExamined;
    }

    @Property(category = CAT_PERFORMANCE, visibleIf = PerformanceReadingValueValidator.class, order = 12)
    @Nullable
    public Long getRowsSent() {
        return rowsSent;
    }

    @Property(category = CAT_PERFORMANCE, visibleIf = PerformanceReadingValueValidator.class, order = 13)
    @Nullable
    public Long getRowsAffected() {
        return rowsAffected;
    }

    @Property(category = CAT_PERFORMANCE, visibleIf = PerformanceReadingValueValidator.class, order = 14)
    @Nullable
    public Long getTmpTables() {
        return tmpTables;
    }

    @Property(category = CAT_PERFORMANCE, visibleIf = PerformanceReadingValueValidator.class, order = 15)
    @Nullable
    public Long getTmpDiskTables() {
        return tmpDiskTables;
    }

    @Property(category = CAT_PERFORMANCE, visibleIf = PerformanceReadingValueValidator.class, order = 16)
    public String getFullScan() {
        return fullScan;
    }

    @Property(category = CAT_PERFORMANCE, visibleIf = PerformanceReadingValueValidator.class, order = 17)
    public String getLastStatement() {
        return lastStatement;
    }

    @Property(category = CAT_PERFORMANCE, visibleIf = PerformanceReadingValueValidator.class, order = 18)
    public String getLastStatementLatency() {
        return lastStatementLatency;
    }

    @Property(category = CAT_PERFORMANCE, visibleIf = PerformanceReadingValueValidator.class, order = 19)
    public String getCurrentMemory() {
        return currentMemory;
    }

    @Property(category = CAT_PERFORMANCE, visibleIf = PerformanceReadingValueValidator.class, order = 20)
    public String getTrxLatency() {
        return trxLatency;
    }

    @Property(category = CAT_PERFORMANCE, visibleIf = PerformanceReadingValueValidator.class, order = 21)
    public String getTrxState() {
        return trxState;
    }

    @Property(category = CAT_PERFORMANCE, visibleIf = PerformanceReadingValueValidator.class, order = 22)
    public String getTrxAutocommit() {
        return trxAutocommit;
    }

    @Property(category = CAT_PERFORMANCE, visibleIf = PerformanceReadingValueValidator.class, order = 23)
    @Nullable
    public Long getProgress() {
        return progress;
    }

    @Property(category = CAT_PERFORMANCE, visibleIf = PerformanceReadingValueValidator.class, order = 24)
    public String getSource() {
        return source;
    }

    @Property(category = CAT_PERFORMANCE, visibleIf = PerformanceReadingValueValidator.class, order = 25)
    public String getProgramName() {
        return programName;
    }

    private boolean isReadPerformanceStats() {
        return readPerformanceStats;
    }

    @Override
    public String toString()
    {
        return pid + "@" + db;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        MySQLSession that = (MySQLSession) o;
        return pid == that.pid && Objects.equals(db, that.db);
    }

    @Override
    public int hashCode() {
        return Objects.hash(pid, db);
    }

    public static class PerformanceReadingValueValidator implements IPropertyValueValidator<MySQLSession, Object> {
        @Override
        public boolean isValidValue(@NotNull MySQLSession session, @Nullable Object value) throws IllegalArgumentException {
            return session.isReadPerformanceStats();
        }
    }
}
