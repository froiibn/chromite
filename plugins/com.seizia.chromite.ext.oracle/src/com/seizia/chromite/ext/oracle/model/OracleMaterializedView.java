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
package com.seizia.chromite.ext.oracle.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.oracle.model.source.OracleSourceObject;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.meta.LazyProperty;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyGroup;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectLazy;
import com.seizia.chromite.model.struct.DBSObjectState;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.Date;
import java.util.Map;

/**
 * Oracle materialized view
 *
 * 설계(Chromite): DDL 글({@link #getObjectDefinitionText})은 {@code DBMS_METADATA}로 읽어 {@code query}에 둔다. 읽지 못하면 {@code query}를
 * 그대로 둔 채 오류를 올리고, 다음 읽기가 서버에서 다시 읽는다. 오류 글을 정의로 두면 새로 고치기 전까지 DDL 탭·Generate SQL이 그 글을
 * 구체화된 뷰의 정의처럼 썼고, 다른 연결이 다시 만든 뒤에도 남았다. 서버에서 읽은 글은 DDL 생성기가 새로 읽기
 * ({@link DBPScriptObject#OPTION_REFRESH})를 청하면 버리고 다시 읽는다(뷰와 같음). 새 구체화된 뷰의 틀과 편집기가 넣은 글은 버리지 않는다.
 *
 * 변경 이력:
 * - 2026-12-20 읽지 못한 DDL 자리에 오류 글을 담은 블록 주석({@code Error generating materialized view DDL: …})을 두지 않고 오류만 올림
 *   (결함 537, docs/chromite/table-ddl-read-errors.md "Oracle 개체의 정의")
 * - 2026-12-20 새로 읽기 옵션이면 서버에서 읽은 글을 다시 읽음. 다른 세션이 다시 만든 구체화된 뷰의 DDL 탭·Generate SQL이 새로 고칠 때까지
 *   옛 글이었다 (결함 549, docs/chromite/table-ddl-read-errors.md "새로 읽기")
 * - 2026-12-26 {@link #refreshObject}가 읽어 둔 기본 키의 열도 버림 (작업 757, docs/chromite/column-key-icons.md)
 * - 2026-12-30 질의의 줄바꿈을 {@code ALL_MVIEWS}의 것으로 되돌림(뷰와 같음, {@link OracleUtils#restoreLineBreaks}) (작업 1357,
 *   docs/chromite/swing-sql-editor-plus.md "줄바꿈")
 */
public class OracleMaterializedView extends OracleTableBase implements OracleSourceObject, DBSObjectLazy<OracleDataSource>
{
    public static class AdditionalInfo extends TableAdditionalInfo {
        private volatile boolean loaded = false;

        private boolean mviewValid;
        private Object container;
        private boolean updatable;
        private boolean rewriteEnabled;
        private boolean valid;
        private String rewriteCapability;
        private String refreshMode;
        private String refreshMethod;
        private String buildMode;
        private String fastRefreshable;
        private String lastRefreshType;
        private Date lastRefreshDate;
        private String staleness;

        @Property(viewable = false, order = 14)
        public boolean isUpdatable()
        {
            return updatable;
        }

        @Property(viewable = false, order = 15)
        public boolean isRewriteEnabled()
        {
            return rewriteEnabled;
        }

        @Property(viewable = false, order = 16)
        public String getRewriteCapability()
        {
            return rewriteCapability;
        }

        @Property(viewable = false, order = 17)
        public String getRefreshMode()
        {
            return refreshMode;
        }

        @Property(viewable = false, order = 18)
        public String getRefreshMethod()
        {
            return refreshMethod;
        }

        @Property(viewable = false, order = 19)
        public String getBuildMode()
        {
            return buildMode;
        }

        @Property(viewable = false, order = 20)
        public String getFastRefreshable()
        {
            return fastRefreshable;
        }

        @Property(viewable = false, order = 21)
        public String getLastRefreshType()
        {
            return lastRefreshType;
        }

        @Property(viewable = false, order = 22)
        public Date getLastRefreshDate()
        {
            return lastRefreshDate;
        }

        @Property(viewable = false, order = 23)
        public String getStaleness()
        {
            return staleness;
        }

    }

    private final AdditionalInfo additionalInfo = new AdditionalInfo();
    protected String query;
    // The text was read from the server (DBMS_METADATA): a refresh reads it again
    private boolean queryRead;
    private OracleDDLFormat currentDDLFormat;

    public OracleMaterializedView(OracleSchema schema, String name)
    {
        super(schema, name, false);
    }

    public OracleMaterializedView(
        OracleSchema schema,
        ResultSet dbResult)
    {
        super(schema, dbResult);
    }

    @Property(viewable = true, order = 10)
    @LazyProperty(cacheValidator = OracleTablespace.TablespaceReferenceValidator.class)
    public Object getContainer(DBRProgressMonitor monitor) throws DBException
    {
        return getAdditionalInfo(monitor).container;
    }

    @PropertyGroup()
    @LazyProperty(cacheValidator = AdditionalInfoValidator.class)
    public AdditionalInfo getAdditionalInfo(DBRProgressMonitor monitor) throws DBCException {
        synchronized (additionalInfo) {
            if (!additionalInfo.loaded && monitor != null) {
                loadAdditionalInfo(monitor);
            }
            return additionalInfo;
        }
    }

    @Override
    public OracleSourceType getSourceType()
    {
        return OracleSourceType.MATERIALIZED_VIEW;
    }

    @NotNull
    @Override
    @Property(hidden = true, editable = true, updatable = true, order = -1)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException
    {
        // A refresh (the DDL generator asks for one) reads the server's current text: another session may have re-created
        // or dropped the materialized view since it was read
        if (queryRead && CommonUtils.getOption(options, DBPScriptObject.OPTION_REFRESH)) {
            query = null;
            queryRead = false;
        }
        if (query == null) {
            currentDDLFormat = OracleDDLFormat.getCurrentFormat(getDataSource());
        }
        OracleDDLFormat newFormat = OracleDDLFormat.FULL;
        boolean isFormatInOptions = !CommonUtils.isEmpty(options) && options.containsKey(OracleConstants.PREF_KEY_DDL_FORMAT);
        if (isFormatInOptions) {
            newFormat = (OracleDDLFormat) options.get(OracleConstants.PREF_KEY_DDL_FORMAT);
        }
        if (query == null || currentDDLFormat != newFormat && isPersisted()) {
            String ddl;
            if (query == null || !isFormatInOptions) {
                ddl = OracleUtils.getDDL(monitor, getTableTypeName(), this, currentDDLFormat, options);
            } else {
                ddl = OracleUtils.getDDL(monitor, getTableTypeName(), this, newFormat, options);
                currentDDLFormat = newFormat;
            }
            query = OracleUtils.restoreLineBreaks(monitor, this, ddl, "MVIEWS", "MVIEW_NAME", "QUERY");
            queryRead = true;
        }
        return query;
    }

    public void setObjectDefinitionText(String source)
    {
        this.query = source;
        this.queryRead = false;
    }

    public String getMViewText() {
        return query;
    }

    public void setCurrentDDLFormat(OracleDDLFormat currentDDLFormat) {
        this.currentDDLFormat = currentDDLFormat;
    }

    private void loadAdditionalInfo(DBRProgressMonitor monitor) throws DBCException
    {
        if (!isPersisted()) {
            additionalInfo.loaded = true;
            return;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load table status")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT * FROM " + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), getDataSource(), "MVIEWS") + " WHERE OWNER=? AND MVIEW_NAME=?")) {
                dbStat.setString(1, getSchema().getName());
                dbStat.setString(2, getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        additionalInfo.mviewValid = OracleConstants.RESULT_STATUS_VALID.equals(
                            JDBCUtils.safeGetString(dbResult, "COMPILE_STATE"));
                        additionalInfo.container = JDBCUtils.safeGetString(dbResult, "CONTAINER_NAME");
                        additionalInfo.updatable = JDBCUtils.safeGetBoolean(
                            dbResult, "UPDATABLE",
                            OracleConstants.RESULT_YES_VALUE);
                        additionalInfo.rewriteEnabled = JDBCUtils.safeGetBoolean(
                            dbResult, "REWRITE_ENABLED",
                            OracleConstants.RESULT_YES_VALUE);
                        additionalInfo.rewriteCapability = JDBCUtils.safeGetString(dbResult, "REWRITE_CAPABILITY");
                        additionalInfo.refreshMode = JDBCUtils.safeGetString(dbResult, "REFRESH_MODE");
                        additionalInfo.refreshMethod = JDBCUtils.safeGetString(dbResult, "REFRESH_METHOD");
                        additionalInfo.buildMode = JDBCUtils.safeGetString(dbResult, "BUILD_MODE");
                        additionalInfo.fastRefreshable = JDBCUtils.safeGetString(dbResult, "FAST_REFRESHABLE");
                        additionalInfo.lastRefreshType = JDBCUtils.safeGetString(dbResult, "LAST_REFRESH_TYPE");
                        additionalInfo.lastRefreshDate = JDBCUtils.safeGetTimestamp(dbResult, "LAST_REFRESH_DATE");
                        additionalInfo.staleness = JDBCUtils.safeGetString(dbResult, "STALENESS");
                    }
                    additionalInfo.loaded = true;
                }
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
        }
    }

    @Override
    public DBEPersistAction[] getCompileActions(DBRProgressMonitor monitor)
    {
        return new DBEPersistAction[] {
            new OracleObjectPersistAction(
                OracleObjectType.MATERIALIZED_VIEW,
                "Compile materialized view",
                "ALTER MATERIALIZED VIEW " + getFullyQualifiedName(DBPEvaluationContext.DDL) + " COMPILE"
            )};
    }

    @NotNull
    @Override
    public DBSObjectState getObjectState()
    {
        return valid ? DBSObjectState.NORMAL : DBSObjectState.INVALID;
    }

    @Override
    public void refreshObjectState(@NotNull DBRProgressMonitor monitor) throws DBCException
    {
        this.valid = OracleUtils.getObjectStatus(monitor, this, OracleObjectType.MATERIALIZED_VIEW);
    }

    @Nullable
    @Override
    public Object getLazyReference(Object propertyId)
    {
        return additionalInfo.container;
    }

    @Override
    public boolean isView() {
        return true;
    }

    @Nullable
    @Override
    public TableAdditionalInfo getAdditionalInfo() {
        return additionalInfo;
    }

    @Override
    @Association
    public Collection<OracleTableIndex> getIndexes(@NotNull DBRProgressMonitor monitor) throws DBException {
        return this.getContainer().getIndexCache().getObjects(monitor, getContainer(), this);
    }

    @Association
    public OracleTableIndex getIndex(DBRProgressMonitor monitor, String name) throws DBException {
        return this.getContainer().getIndexCache().getObject(monitor, getContainer(), this, name);
    }

    @Override
    protected String getTableTypeName() {
        return "MATERIALIZED_VIEW";
    }

    protected String queryTableComment(JDBCSession session) throws SQLException {
        return JDBCUtils.queryString(
            session,
            "SELECT COMMENTS FROM ALL_MVIEW_COMMENTS WHERE OWNER=? AND MVIEW_NAME=?",
            getSchema().getName(),
            getName());
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException
    {
        clearPrimaryKeyColumns();
        getContainer().getConstraintCache().clearObjectCache(this);
        getContainer().getIndexCache().clearObjectCache(this);

        return getContainer().getTableCache().refreshObject(monitor, getContainer(), this);
    }

}
