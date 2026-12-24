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
package com.seizia.chromite.ext.mssql.model;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.DBPQualifiedObject;
import com.seizia.chromite.model.DBPRefreshableObject;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBPStatefulObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectState;
import com.seizia.chromite.model.struct.DBSObjectWithScript;
import com.seizia.chromite.model.struct.rdb.DBSTrigger;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * SQLServerTriggerBase
 *
 * 설계: 설명은 트리거의 확장 속성 {@code MS_Description}이다. 테이블·뷰 트리거는 스키마의, DB 트리거는 DB의 트리거 목록이 함께 읽는다
 * (트리거마다 따로 묻지 않는다). 주석을 쓰라는 DDL에는 정의 뒤의 배치로 설명 문장이 붙는다(CREATE TRIGGER는 배치의 유일한 문장이고 본문이
 * 배치 끝까지다). 수정(Modify)이 고치는 글은 서버가 기록한 정의 그대로다.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 설명을 읽어 Properties에 보이고({@link #getDescription}이 늘 null이었다), 주석을 쓰라는 DDL에 씀 (결함 580,
 *   docs/chromite/mssql-schema-ddl.md "설명")
 * - 2026-12-25 Chromite: 새로 읽기 옵션({@code OPTION_REFRESH}, DDL 생성기와 수정이 줌)이면 서버에서 읽은 정의를 다시 읽음(뷰와 같음, 편집기가 넣은
 *   글은 그대로). 한 번 읽은 트리거는 다른 세션이 지우거나 바꾼 뒤에도 옛 글이 DDL로 보였다 (결함 707, docs/chromite/schema-compare.md
 *   "읽을 수 없는 정의")
 */
public abstract class SQLServerTriggerBase<OWNER extends DBSObject> implements DBSTrigger, DBSObjectWithScript, DBPQualifiedObject, DBPRefreshableObject, SQLServerObject, DBPStatefulObject
{
    private OWNER container;
    private String name;
    private String type;
    private String body;
    // The body is the server's text, not one the editor put
    private boolean bodyRead;
    private long objectId;
    private String typeDescription;
    private String triggerTypeDescription;
    private Date createDate;
    private Date modifyDate;
    private boolean insteadOfTrigger;
    private volatile int disabled;
    private boolean isMsShipped;
    private boolean isNotForReplication;
    private String description;
    private volatile boolean persisted;

    public SQLServerTriggerBase(
        OWNER container,
        ResultSet dbResult)
    {
        this.container = container;

        this.name = JDBCUtils.safeGetString(dbResult, "name");
        this.type = JDBCUtils.safeGetString(dbResult, "type");
        this.objectId = JDBCUtils.safeGetLong(dbResult, "object_id");
        this.insteadOfTrigger = JDBCUtils.safeGetInt(dbResult, "is_instead_of_trigger") != 0;
        this.disabled = JDBCUtils.safeGetInt(dbResult, "is_disabled");
        this.typeDescription = JDBCUtils.safeGetString(dbResult, "type_desc");
        this.triggerTypeDescription = JDBCUtils.safeGetString(dbResult, "trigger_type");
        this.createDate = JDBCUtils.safeGetDate(dbResult, "create_date");
        this.modifyDate = JDBCUtils.safeGetDate(dbResult, "modify_date");
        this.isMsShipped = JDBCUtils.safeGetInt(dbResult, "is_ms_shipped") != 0;
        this.isNotForReplication = JDBCUtils.safeGetInt(dbResult, "is_not_for_replication") != 0;
        this.description = JDBCUtils.safeGetString(dbResult, "description");
        this.persisted = true;
    }

    public SQLServerTriggerBase(
        OWNER container,
        String name)
    {
        this.container = container;
        this.name = name;

        this.body = "";
        this.persisted = false;
    }

    public SQLServerTriggerBase(OWNER container, SQLServerTriggerBase source) {
        this.container = container;
        this.name = source.name;
        this.type = source.type;
        this.body = source.body;
        this.description = source.description;
        this.persisted = source.persisted;
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 1)
    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    @Override
    @Property(viewable = false, order = 10)
    public long getObjectId() {
        return objectId;
    }

    @Property(viewable = true, order = 11)
    public String getTypeDescription() {
        return typeDescription;
    }

    @Property(viewable = true, order = 12)
    public String getTriggerTypeDescription() {
        return triggerTypeDescription;
    }

    @Property(viewable = true, order = 13)
    public Date getCreateDate() {
        return createDate;
    }

    @Property(viewable = true, order = 14)
    public Date getModifyDate() {
        return modifyDate;
    }

    @Property(viewable = true, order = 15)
    public boolean isInsteadOfTrigger() {
        return insteadOfTrigger;
    }

    @Property(viewable = false, order = 16)
    public boolean isDisabled() {
        return disabled != 0;
    }

    @Property(viewable = true, order = 17)
    public boolean isMsShipped() {
        return isMsShipped;
    }

    @Property(viewable = true, order = 18)
    public boolean isNotForReplication() {
        return isNotForReplication;
    }

    public void setDisabled(boolean disabled) {
        this.disabled = 1;
    }
    
    public String getBody()
    {
        return body;
    }

    public void setBody(String body) {
        this.body = body;
        this.bodyRead = false;
    }

    @Override
    public OWNER getParentObject()
    {
        return container;
    }

    @Override
    @Property(viewable = true, length = PropertyLength.MULTILINE, order = 100)
    public String getDescription() {
        return description;
    }

    /**
     * The statement that adds the trigger's description ({@code SQLServerUtils.getLevelCommentStatement}): a DML trigger is
     * under its table or view, a database trigger is at level 0.
     */
    @NotNull
    protected abstract String getDescriptionStatement();

    @Override
    public boolean isPersisted() {
        return persisted;
    }

    @NotNull
    @Override
    public SQLServerDataSource getDataSource()
    {
        return (SQLServerDataSource) container.getDataSource();
    }

    @NotNull
    @Override
    @Property(hidden = true, editable = true, updatable = true, order = -1)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException
    {
        if (bodyRead && CommonUtils.getOption(options, DBPScriptObject.OPTION_REFRESH)) {
            body = null;
            bodyRead = false;
        }
        if (body == null && isPersisted()) {
            body = SQLServerUtils.extractSource(monitor, this);
            bodyRead = true;
        }
        if (isPersisted() && !CommonUtils.isEmpty(description) && CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS)) {
            // The description follows the DDL only in the returned text: the kept text is the source that Modify edits
            return SQLServerUtils.appendCommentBatch(getDataSource().getSQLDialect(), body, List.of(getDescriptionStatement()));
        }
        return body;
    }

    @NotNull
    @Override
    public DBSObjectState getObjectState() {
        if (disabled != 0) {
            return DBSObjectState.INVALID;
        }
        return DBSObjectState.NORMAL;
    }

    @Override
    public void refreshObjectState(@NotNull DBRProgressMonitor monitor) throws DBCException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Refresh triggers state")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement("SELECT is_disabled FROM sys.triggers WHERE object_id=?")) {
                dbStat.setLong(1, getObjectId());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        disabled = JDBCUtils.safeGetInt(dbResult, 1);
                    }
                }
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
        }

    }
    
    @Override
    public void setObjectDefinitionText(String sourceText) {
        this.body = sourceText;
        this.bodyRead = false;
    }

    @Override
    public String toString() {
        return getName();
    }
}
