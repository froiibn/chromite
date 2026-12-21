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
package com.seizia.chromite.ext.altibase.model.session;

import com.seizia.chromite.model.admin.sessions.AbstractServerSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.util.Objects;

/**
 * Session
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 세션 SQL의 짧은 글(7자)을 두 반쪽 문자(UTF-16 서로게이트 쌍) 사이에서 자르지 않음(결함 658, docs/chromite/model-fixes.md "다른 번들의 글 자르기와 두 반쪽 문자")
 */
public class AltibaseServerSession extends AbstractServerSession {

    public static final String CAT_SESSION = "Session";
    public static final String CAT_SQL = "SQL";
    public static final String CAT_WAIT = "Wait";
    public static final String CAT_TIMEOUT = "Timeout";

    private String sessionId;
    private String txId;
    private String stmtId;
    private String userName;
    private String sql;
    private String lockTarget;
    private String lockStatus;
    private String lockType;
    private String loginTime;
    private String loginIdleSince;
    private String autoCommit;
    private String sysdba;

    private String clientAppInfo;
    private String commName;
    private String clientType;
    private String clientProtocolVersion;
    private String clientPid;

    private String queryTimeLimit;
    private String ddlTimeLimit;
    private String fetchTimeLimit;
    private String utransTimeLimit;
    private String idleTimeLimit;

    private String nlsTerritory;
    private String timezone;


    public AltibaseServerSession(ResultSet dbResult) {
        this.sessionId          = JDBCUtils.safeGetString(dbResult, "session_id");
        this.txId               = JDBCUtils.safeGetString(dbResult, "tx_id");
        this.stmtId             = JDBCUtils.safeGetString(dbResult, "stmt_id");
        this.userName           = JDBCUtils.safeGetString(dbResult, "user_name");
        this.sql                = JDBCUtils.safeGetString(dbResult, "sql");
        this.lockTarget         = JDBCUtils.safeGetString(dbResult, "lock_target");
        this.lockStatus         = JDBCUtils.safeGetString(dbResult, "lock_status");
        this.lockType           = JDBCUtils.safeGetString(dbResult, "lock_type");
        this.loginTime          = JDBCUtils.safeGetString(dbResult, "login_time");
        this.loginIdleSince     = JDBCUtils.safeGetString(dbResult, "idle_since");
        this.autoCommit         = JDBCUtils.safeGetString(dbResult, "autocommit");
        this.sysdba             = JDBCUtils.safeGetString(dbResult, "sysda");

        this.queryTimeLimit     = JDBCUtils.safeGetString(dbResult, "QUERY_TIME_LIMIT");
        this.ddlTimeLimit       = JDBCUtils.safeGetString(dbResult, "DDL_TIME_LIMIT");
        this.fetchTimeLimit     = JDBCUtils.safeGetString(dbResult, "FETCH_TIME_LIMIT");
        this.utransTimeLimit    = JDBCUtils.safeGetString(dbResult, "UTRANS_TIME_LIMIT");
        this.idleTimeLimit      = JDBCUtils.safeGetString(dbResult, "IDLE_TIME_LIMIT");

        this.clientAppInfo      = JDBCUtils.safeGetString(dbResult, "client_app_info");
        this.commName           = JDBCUtils.safeGetString(dbResult, "comm_name");
        this.clientType         = JDBCUtils.safeGetString(dbResult, "client_type");
        this.clientProtocolVersion = JDBCUtils.safeGetString(dbResult, "client_protocol_version");
        this.clientPid          = JDBCUtils.safeGetString(dbResult, "client_pid");

        this.nlsTerritory       = JDBCUtils.safeGetString(dbResult, "NLS_TERRITORY");
        this.timezone           = JDBCUtils.safeGetString(dbResult, "TIME_ZONE");
    }

    @Property(category = CAT_SESSION, viewable = true, order = 1)
    public String getSessionId() {
        return sessionId;
    }

    @Property(category = CAT_SESSION, viewable = true, order = 2)
    public String getUserName() {
        return userName;
    }

    @Property(category = CAT_SESSION, viewable = true, order = 3)
    public String getTxId() {
        return txId;
    }

    @Property(category = CAT_SESSION, viewable = true, order = 4)
    public String getStmtId() {
        return stmtId;
    }
    
    @Property(category = CAT_SQL, viewable = true, order = 4)
    public String getSql() {
        int effectiveLength = 10;
        String qry = (sql != null) ? sql.trim() : "";

        if (CommonUtils.isNotEmpty(qry)) {

            if (qry.length() > effectiveLength) {
                qry = qry.substring(0, GeneralUtils.characterEnd(qry, 7));
            }

            qry = qry.replaceAll("[\\n\\t]", " ");
            qry = qry.replaceAll("[ ]+",  " ");
        }

        return (qry.length() > 0 ? qry + "..." : "");
    }

    @Property(category = CAT_SESSION, viewable = true, order = 5)
    public String getCommName() {
        return commName;
    }

    @Property(category = CAT_SESSION, viewable = true, order = 6)
    public String getClientAppInfo() {
        return clientAppInfo;
    }

    @Property(category = CAT_SESSION, viewable = true, order = 7)
    public String getIsAutocommit() {
        return autoCommit;
    }

    @Property(category = CAT_SESSION, viewable = true, order = 8)
    public String getIsSysdba() {
        return sysdba;
    }

    @Property(category = CAT_SESSION, viewable = true, order = 10)
    public String getLoginTime() {
        return loginTime;
    }

    @Property(category = CAT_SESSION, viewable = true, order = 11)
    public String getIdleSince() {
        return loginIdleSince;
    }

    @Property(category = CAT_WAIT, viewable = true, order = 20)
    public String getLockTarget() {
        return lockTarget;
    }

    @Property(category = CAT_SESSION, viewable = true, order = 21)
    public String getLockStatus() {
        return lockStatus;
    }

    @Property(category = CAT_WAIT, viewable = true, order = 22)
    public String getLockType() {
        return lockType;
    }

    @Property(category = CAT_SESSION, viewable = true, order = 31)
    public String getClientType() {
        return clientType;
    }

    @Property(category = CAT_SESSION, viewable = true, order = 32)
    public String getClientProtocolVersion() {
        return clientProtocolVersion;
    }

    @Property(category = CAT_SESSION, viewable = true, order = 33)
    public String getClientPID() {
        return clientPid;
    }

    @Property(category = CAT_SESSION, viewable = true, order = 34)
    public String getNlsTerritory() {
        return nlsTerritory;
    }

    @Property(category = CAT_SESSION, viewable = true, order = 35)
    public String getTimeZone() {
        return timezone;
    }

    @Property(category = CAT_TIMEOUT, viewable = true, order = 36)
    public String getQueryTimeLimit() {
        return queryTimeLimit;
    }

    @Property(category = CAT_TIMEOUT, viewable = true, order = 40)
    public String getDdlTimeLimit() {
        return ddlTimeLimit;
    }

    @Property(category = CAT_TIMEOUT, viewable = true, order = 41)
    public String getFetchTimeLimit() {
        return fetchTimeLimit;
    }

    @Property(category = CAT_TIMEOUT, viewable = true, order = 42)
    public String getUtransTimeLimit() {
        return utransTimeLimit;
    }

    @Property(category = CAT_TIMEOUT, viewable = true, order = 43)
    public String getIdleTimeLimit() {
        return idleTimeLimit;
    }

    @Override
    public String getActiveQuery() {
        return sql;
    }

    @Override
    public Object getActiveQueryId() {
        return stmtId;
    }

    @Override
    public String toString() {
        return sessionId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) { 
            return true;
        }

        if (o == null || getClass() != o.getClass()) { 
            return false;
        }

        if (o instanceof AltibaseServerSession) {
            return sessionId == ((AltibaseServerSession) o).sessionId;
        }

        return false;
    }

    @Override
    public int hashCode() {
        return Objects.hash(sessionId);
    }
}
