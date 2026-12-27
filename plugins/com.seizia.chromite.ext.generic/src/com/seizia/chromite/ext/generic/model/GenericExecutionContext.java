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
package com.seizia.chromite.ext.generic.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.GenericConstants;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.connection.DBPConnectionBootstrap;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCExecutionContext;
import com.seizia.chromite.model.impl.jdbc.JDBCRemoteInstance;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.LocalCacheProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectFilter;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.List;

/**
 * GenericExecutionContext
 *
 * 설계: 드라이버의 기본 개체 바꾸기 문장({@code query-set-active-db})은 한 종류의 이름만 받는다. 드라이버가 그 종류를 스키마라고 정했으면
 * ({@code active-entity-type} = schema, {@link #isSchemaStatement}) 카탈로그 이름을 그 문장에 넣지 않는다. 카탈로그 아래에 스키마가 있는
 * 연결(일반 공급자의 PostgreSQL: 데이터베이스마다 카탈로그 하나)에서는 세션이 연결된 카탈로그({@link #getSessionCatalog})가 기본 카탈로그이고
 * 그 카탈로그의 스키마만 바꿀 수 있다. 다른 카탈로그로 옮기는 것은 다른 연결이라 이 문장으로 할 수 없으므로 거절한다.
 * 새로 여는 세션은 원본 세션의 스키마가 자기 스키마와 다를 때만 그 스키마로 옮기고(사용자가 고른 스키마만 따라감), 이미 그 스키마인
 * 세션에는 문장을 보내지 않는다. 그 문장(예: {@code SET search_path = "?"})은 스키마 하나로 세션의 나머지 경로까지 바꾸기 때문이다.
 * 원본의 이름은 원본이 말한 이름일 뿐이므로, 새 세션의 기록은 언제나 새 세션에서 읽은 값이다({@link #initDefaultsFrom}).
 * 드라이버의 API가 카탈로그와 스키마를 둘 다 말하고 연결에 카탈로그 목록이 있으면 둘을 함께 기록한다({@link #isCatalogAndSchemaNamed}). 스키마의
 * 이름만으로는 어느 카탈로그인지 알 수 없다. 하나만 말하는 드라이버의 동작은 그대로다. Generic을 쓰는 많은 DB를 시험할 수 없기 때문이다.
 *
 * 변경 이력:
 * - 2026-12-27 바꾸는 문장의 {@code ?}에 이름을 그대로 넣지 않음({@link #getChangeQuery}). {@code my-db} 같은 DB는 고를 수 없었고, 따옴표나
 *   {@code ;}가 든 이름은 문장을 바꿨다 (작업 804, docs/chromite/swing-sql-editor-session-ui.md "고른 이름을 보내는 문장")
 * - 2026-12-27 카탈로그와 스키마를 둘 다 말하는 드라이버에서 실행 뒤 DB 대신 스키마({@code dbo})를 보이고 다시 연결하면 DB를 잃던 것을 고침. API로 고른
 *   이름은 다시 읽고, 읽기가 실패한 세션(끊김)은 이름을 잃지 않고, 필터가 있으면 목록의 하나뿐인 이름을 기본값으로 여기지 않음 (작업 800, 같은 문서
 *   "카탈로그와 스키마를 둘 다 말하는 드라이버")
 * - 2026-12-27 새로 여는 세션이 원본의 이름을 그대로 두지 않음. 목록에 없는 DB(쿼리로 옮긴 곳, 필터, 지운 DB)는 문장 없이 이름만 옮겨 표시와
 *   다른 DB에서 실행했고, 서버가 거절해도 옛 이름이 남았다 (작업 795, docs/chromite/swing-sql-editor-session-ui.md "세션을 다시 열 때 옛 이름을 남기던 곳")
 * - 2026-12-21 Chromite: 스키마를 받는 문장에 카탈로그 이름을 넣지 않음. 일반 PostgreSQL 연결은 DB 고르기, 개체에서 연 쿼리 창,
 *   Schema Compare 글의 창, "기본값으로 설정"이 {@code SET search_path = "postgres"}처럼 데이터베이스 이름을 search_path로 썼고(결함 638,
 *   docs/chromite/model-fixes.md "일반 PostgreSQL 모델의 search_path"), 쿼리 창 DB 선택은 스키마 대신 데이터베이스를 보였다
 * - 2026-12-27 카탈로그를 바꾸는 동안 켠 자동 커밋을 세션이 없어진 뒤에도 되돌림({@link DBCTransactionManager#restoreAutoCommit})
 *   (작업 802, docs/chromite/transactions.md "연결이 끊긴 세션의 커밋 방식")
 */
public class GenericExecutionContext extends JDBCExecutionContext implements DBCExecutionContextDefaults<GenericCatalog, GenericSchema> {
    private static final Log log = Log.getLog(GenericExecutionContext.class);

    private String selectedEntityName;
    // Which of the two the driver's API gave the name for (GenericConstants.ENTITY_TYPE_*); null when the name is not from it
    @Nullable
    private String apiEntityType;
    // The session's catalog where selectedEntityName is a schema: read where the driver's statement changes the schema
    // (isSchemaStatement), or given by the driver's API together with the schema
    @Nullable
    private String sessionCatalogName;
    // The session has told its default object at least once: a read that fails later says nothing about the driver
    private boolean sessionAnswered;

    /**
     * What came of asking the session for its default object.
     */
    private enum Answer {
        /** The driver's API named an object, or the driver's query ran (also when it found none) */
        KNOWN,
        /** The driver does not tell */
        UNKNOWN,
        /** The read failed: the session is lost, its transaction is aborted, or the driver throws where it does not tell */
        FAILED
    }

    public GenericExecutionContext(@NotNull JDBCRemoteInstance instance, @NotNull String purpose) {
        super(instance, purpose);
    }

    @NotNull
    @Override
    public GenericDataSource getDataSource() {
        return (GenericDataSource) super.getDataSource();
    }

    @Nullable
    @Override
    public DBCExecutionContextDefaults<?,?> getContextDefaults() {
        return this;
    }

    @NotNull
    private Answer determineSelectedEntity(@NotNull DBRProgressMonitor monitor) {
        GenericDataSource dataSource = this.getDataSource();
        Answer answer;

        // Get selected entity (catalog or schema)
        selectedEntityName = null;
        apiEntityType = null;
        sessionCatalogName = null;
        try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.META, "Determine default catalog/schema")) {
            if (CommonUtils.isEmpty(dataSource.getQueryGetActiveDB())) {
                answer = readEntityFromAPI(session);
            } else {
                if (isSchemaStatement() && !dataSource.isOmitCatalog()) {
                    // The database the connection opened: the catalog whose schemas the statement changes (no round trip on PgJDBC)
                    try {
                        sessionCatalogName = session.getCatalog();
                    } catch (Throwable e) {
                        log.debug("Can't read the session's catalog", e);
                    }
                }
                try {
                    try (JDBCPreparedStatement dbStat = session.prepareStatement(dataSource.getQueryGetActiveDB())) {
                        try (JDBCResultSet resultSet = dbStat.executeQuery()) {
                            resultSet.next();
                            selectedEntityName = JDBCUtils.safeGetStringTrimmed(resultSet, 1);
                            if (!CommonUtils.isEmpty(selectedEntityName)) {
                                // [PostgreSQL]
                                int divPos = selectedEntityName.lastIndexOf(',');
                                if (divPos != -1) {
                                    selectedEntityName = selectedEntityName.substring(divPos + 1);
                                }
                            }
                            answer = Answer.KNOWN;
                        }
                    }
                } catch (SQLException e) {
                    log.debug(e);
                    selectedEntityName = null;
                    answer = Answer.FAILED;
                }
            }
        }

        if (answer == Answer.KNOWN) {
            sessionAnswered = true;
        }
        if (CommonUtils.isEmpty(selectedEntityName) && !(answer == Answer.FAILED && sessionAnswered)) {
            // If we have only one catalog then it is our selected entity: right in practice when the list shows everything,
            // and names are looked up in it for the drivers that tell nothing. Not when a filter may hide the session's own.
            // Not where the statement takes a schema: the session has no current schema (PostgreSQL: none of the search path
            // exists), and a catalog would go into that statement
            if (dataSource.hasCatalogs() && dataSource.getCatalogs().size() == 1 && !isSchemaStatement()
                && !isListFiltered(GenericCatalog.class)
            ) {
                dataSource.setSelectedEntityType(GenericConstants.ENTITY_TYPE_CATALOG);
                selectedEntityName = dataSource.getCatalogs().getFirst().getName();
            } else if (dataSource.hasSchemas() && dataSource.getSchemas().size() == 1 && !isListFiltered(GenericSchema.class)) {
                dataSource.setSelectedEntityType(GenericConstants.ENTITY_TYPE_SCHEMA);
                selectedEntityName = dataSource.getSchemas().getFirst().getName();
            }
        }
        return answer;
    }

    /**
     * Records what the driver's API names. The most concrete one is the selected entity (the schema if it names both), and
     * the catalog is then recorded beside it. The record is not touched when the driver names nothing.
     */
    @NotNull
    private Answer readEntityFromAPI(@NotNull JDBCSession session) {
        String catalogName;
        String schemaName;
        boolean failed = false;
        try {
            catalogName = session.getCatalog();
        } catch (Throwable e) {
            catalogName = null; // Seems to be not supported
            if (!(e instanceof SQLFeatureNotSupportedException)) {
                log.debug(e);
                failed = e instanceof SQLException;
            }
        }
        try {
            schemaName = session.getSchema();
        } catch (Throwable e) {
            schemaName = null; // Seems to be not supported
            if (!(e instanceof SQLFeatureNotSupportedException)) {
                log.debug(e);
                failed |= e instanceof SQLException;
            }
        }
        boolean hasCatalog = CommonUtils.isNotEmpty(catalogName);
        boolean hasSchema = CommonUtils.isNotEmpty(schemaName);
        if (!hasCatalog && !hasSchema) {
            return failed ? Answer.FAILED : Answer.UNKNOWN;
        }
        selectedEntityName = hasSchema ? schemaName : catalogName;
        apiEntityType = hasSchema ? GenericConstants.ENTITY_TYPE_SCHEMA : GenericConstants.ENTITY_TYPE_CATALOG;
        sessionCatalogName = hasSchema && hasCatalog ? catalogName : null;
        GenericDataSource dataSource = getDataSource();
        dataSource.setSelectedEntityType(apiEntityType);
        dataSource.setSelectedEntityFromAPI(true);
        return Answer.KNOWN;
    }

    /**
     * The driver's API named both, and the connection lists catalogs: both are shown and both are given to a reopened session.
     */
    private boolean isCatalogAndSchemaNamed() {
        return GenericConstants.ENTITY_TYPE_SCHEMA.equals(apiEntityType)
            && !CommonUtils.isEmpty(sessionCatalogName)
            && getDataSource().hasCatalogs();
    }

    /**
     * The catalog the driver's API named last, null if it named none.
     */
    @Nullable
    private String getAPICatalogName() {
        return GenericConstants.ENTITY_TYPE_CATALOG.equals(apiEntityType) ? selectedEntityName : sessionCatalogName;
    }

    @Nullable
    private String getAPISchemaName() {
        return GenericConstants.ENTITY_TYPE_SCHEMA.equals(apiEntityType) ? selectedEntityName : null;
    }

    private boolean isListFiltered(@NotNull Class<? extends DBSObject> type) {
        DBSObjectFilter filter = getDataSource().getContainer().getObjectFilter(type, null, false);
        return filter != null && !filter.isNotApplicable();
    }

    /**
     * Gives this session the default object of another session of the connection (a session opened again by
     * Invalidate/Reconnect or after it was lost, or a new query window session), by the name that session holds: the object
     * may not be in the list (a filter, dropped since), and the list must not be read here, because Invalidate/Reconnect
     * runs this under the instance's exclusive lock. The record always is what this session says: read first, and again
     * after the change, because a driver may ignore the call and a server may accept a name that does not exist.
     */
    public void initDefaultsFrom(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericExecutionContext context
    ) throws DBCException {
        // Taken first: a session is reopened from itself
        String entityName = context.selectedEntityName;
        String entityType = context.apiEntityType;
        String catalogName = context.isCatalogAndSchemaNamed() ? context.sessionCatalogName : null;
        determineSelectedEntity(monitor);
        if (catalogName != null) {
            takeCatalogAndSchema(monitor, catalogName, entityName);
            return;
        }
        if (CommonUtils.isEmpty(entityName)
            || entityName.equals(selectedEntityName) && CommonUtils.equalObjects(entityType, apiEntityType)
        ) {
            return;
        }
        GenericDataSource dataSource = getDataSource();
        // The kind the driver gave with the name: the data source's selected entity type changes while it runs
        boolean isCatalog = !isSchemaStatement()
            && (entityType == null ? dataSource.hasCatalogs() : GenericConstants.ENTITY_TYPE_CATALOG.equals(entityType));
        if (!isSchemaStatement() && !canChangeSelectedEntity(isCatalog)) {
            return;
        }
        try {
            if (isCatalog) {
                setDefaultCatalog(monitor, entityName);
            } else {
                setDefaultSchema(monitor, entityName, false);
            }
            if (dataSource.isSelectedEntityFromAPI()) {
                try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.META, "Determine default catalog/schema")) {
                    if (entityName.equals(isCatalog ? session.getCatalog() : session.getSchema())) {
                        return;
                    }
                }
            }
        } catch (DBCException | SQLException e) {
            log.warn("Can't set default " + (isCatalog ? "catalog" : "schema") + " '" + entityName + "': " + e.getMessage());
        }
        String acceptedName = selectedEntityName;
        if (determineSelectedEntity(monitor) != Answer.KNOWN && !dataSource.isSelectedEntityFromAPI()) {
            // The driver's statement ran and the session can't be asked
            selectedEntityName = acceptedName;
        }
    }

    /**
     * Gives this session the catalog and then the schema: a change of the catalog brings another schema with it.
     */
    private void takeCatalogAndSchema(@NotNull DBRProgressMonitor monitor, @NotNull String catalogName, @NotNull String schemaName) {
        if (catalogName.equals(getAPICatalogName()) && schemaName.equals(getAPISchemaName())) {
            return;
        }
        try {
            if (!catalogName.equals(getAPICatalogName()) && canChangeSelectedEntity(true)) {
                setDefaultCatalog(monitor, catalogName);
            }
            // Only in its own catalog: a schema of the same name in another one is another place
            if (catalogName.equals(getAPICatalogName()) && !schemaName.equals(getAPISchemaName()) && canChangeSchemaOfCatalog()) {
                setDefaultSchema(monitor, schemaName, false);
            }
        } catch (DBCException e) {
            log.warn("Can't set default schema '" + schemaName + "' of catalog '" + catalogName + "': " + e.getMessage());
        }
        // Also when one was refused: the session may be in the catalog with the schema that came with it
        determineSelectedEntity(monitor);
    }

    private boolean canChangeSchemaOfCatalog() {
        GenericDataSource dataSource = getDataSource();
        return !dataSource.getContainer().getDriver().isInternalDriver()
            && (!(dataSource.getInfo() instanceof GenericDataSourceInfo info) || info.supportsSchemaSelection());
    }

    /**
     * A name of this kind can be given to the session, when it is the only name recorded. A schema only where the connection
     * has no catalogs: a schema's name does not say which catalog it is in.
     */
    private boolean canChangeSelectedEntity(boolean isCatalog) {
        GenericDataSource dataSource = getDataSource();
        if (dataSource.isSelectedEntityFromAPI() && dataSource.getContainer().getDriver().isInternalDriver()) {
            // FIXME: Do not call setCatalog/Schema on legacy ODBC driver
            return false;
        }
        return isCatalog
            ? dataSource.hasCatalogs() && supportsCatalogChange()
            : !dataSource.hasCatalogs() && supportsSchemaChange();
    }

    @Nullable
    @Override
    public GenericCatalog getDefaultCatalog() {
        if (isCatalogAndSchemaNamed()) {
            return getSessionCatalog();
        }
        if (GenericConstants.ENTITY_TYPE_CATALOG.equals(getDataSource().getSelectedEntityType())
            && getDefaultObject() instanceof GenericCatalog catalog
        ) {
            return catalog;
        }
        if (isSchemaStatement()) {
            GenericCatalog sessionCatalog = getSessionCatalog();
            if (sessionCatalog != null) {
                return sessionCatalog;
            }
        }
        return getDataSource().getDefaultCatalog();
    }

    /**
     * The driver changes the default object with its own statement ({@code query-set-active-db}), and that statement takes a
     * schema name (the driver's {@code active-entity-type}). Read from the driver: the data source's selected entity type
     * changes while it runs.
     */
    private boolean isSchemaStatement() {
        GenericDataSource dataSource = getDataSource();
        return !dataSource.isSelectedEntityFromAPI()
            && !CommonUtils.isEmpty(dataSource.getQuerySetActiveDB())
            && GenericConstants.ENTITY_TYPE_SCHEMA.equals(
                CommonUtils.toString(dataSource.getContainer().getDriver().getDriverParameter(GenericConstants.PARAM_ACTIVE_ENTITY_TYPE)));
    }

    /**
     * The catalog the session is connected to, from the list in memory: the one the driver named
     * ({@link #determineSelectedEntity}), else the only catalog if no filter is set. Null when the connection lists no
     * catalogs, or not the one the driver named (hidden by a filter).
     */
    @Nullable
    private GenericCatalog getSessionCatalog() {
        GenericDataSource dataSource = getDataSource();
        if (!dataSource.hasCatalogs()) {
            return null;
        }
        if (!CommonUtils.isEmpty(sessionCatalogName)) {
            return dataSource.getCatalog(sessionCatalogName);
        }
        List<GenericCatalog> catalogs = dataSource.getCatalogs();
        return catalogs.size() == 1 && !isListFiltered(GenericCatalog.class) ? catalogs.getFirst() : null;
    }

    /**
     * The recorded schema in the session's catalog, if the schemas of that catalog are read already.
     */
    @Nullable
    private GenericSchema getSessionCatalogSchema() {
        GenericCatalog catalog = getSessionCatalog();
        if (catalog != null) {
            try {
                return catalog.getSchema(new LocalCacheProgressMonitor(new VoidProgressMonitor()), selectedEntityName);
            } catch (DBException e) {
                log.debug("Error reading schema in the session's catalog: " + e.getMessage());
            }
        }
        return null;
    }

    @Nullable
    @Override
    public GenericSchema getDefaultSchema() {
        if (isCatalogAndSchemaNamed()) {
            return getSessionCatalogSchema();
        }
        if (GenericConstants.ENTITY_TYPE_SCHEMA.equals(getDataSource().getSelectedEntityType())
            && getDefaultObject() instanceof GenericSchema schema
        ) {
            return schema;
        }
        return getDataSource().getDefaultSchema();
    }

    @Override
    public boolean supportsCatalogChange() {
        GenericDataSource dataSource = getDataSource();
        if (isSchemaStatement()) {
            // The statement takes a schema name: it can't change the catalog (a PostgreSQL database is another connection)
            return false;
        }
        if (!(dataSource.getInfo() instanceof GenericDataSourceInfo info)) {
            if (dataSource.isSelectedEntityFromAPI()) {
                return !dataSource.getContainer().getDriver().isInternalDriver();
            } else {
                return CommonUtils.isNotEmpty(dataSource.getQuerySetActiveDB());
            }
        }
        if (dataSource.isSelectedEntityFromAPI() || !CommonUtils.isEmpty(dataSource.getQuerySetActiveDB())) {
            if (CommonUtils.isEmpty(dataSource.getSelectedEntityType())) {
                return dataSource.hasCatalogs() && info.supportsCatalogSelection();
            }
            if (dataSource.hasCatalogs()) {
                return (GenericConstants.ENTITY_TYPE_CATALOG.equals(dataSource.getSelectedEntityType()) || !dataSource.hasSchemas()) && info.supportsCatalogSelection();
            }
        }
        return false;
    }

    @Override
    public boolean supportsSchemaChange() {
        GenericDataSource dataSource = getDataSource();
        if (!(dataSource.getInfo() instanceof GenericDataSourceInfo info)) {
            if (dataSource.isSelectedEntityFromAPI()) {
                return !dataSource.getContainer().getDriver().isInternalDriver();
            } else {
                return CommonUtils.isNotEmpty(dataSource.getQuerySetActiveDB());
            }
        }
        if (isSchemaStatement() && dataSource.hasCatalogs() && !dataSource.hasSchemas()) {
            // The schemas are in the catalogs: those of the session's catalog
            return getSessionCatalog() != null && info.supportsSchemaSelection();
        }
        if (dataSource.isSelectedEntityFromAPI() || !CommonUtils.isEmpty(dataSource.getQuerySetActiveDB())) {
            if (CommonUtils.isEmpty(dataSource.getSelectedEntityType())) {
                return !dataSource.hasCatalogs() && dataSource.hasSchemas() && info.supportsSchemaSelection();
            }
            if (dataSource.hasSchemas()) {
                return (GenericConstants.ENTITY_TYPE_SCHEMA.equals(dataSource.getSelectedEntityType()) || !dataSource.hasCatalogs()) && info.supportsSchemaSelection();
            }
        }
        return false;
    }

    @Override
    public void setDefaultCatalog(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericCatalog catalog,
        @Nullable GenericSchema schema
    ) throws DBCException {
        if (isSchemaStatement()) {
            // The statement takes a schema name: never a catalog's. The session's catalog stays; its schema may change
            GenericCatalog sessionCatalog = getSessionCatalog();
            if (sessionCatalog == null || !sessionCatalog.getName().equals(catalog.getName())) {
                throw new DBCException("Database '" + catalog.getName() + "' can't be made the default of this connection: "
                    + "it changes the schema of the database it is connected to only");
            }
            setDefaultSchema(monitor, schema);
            return;
        }
        GenericCatalog oldSelectedCatalog = getDefaultCatalog();

        if (!setDefaultCatalog(monitor, catalog.getName())) {
            return;
        }

        if (oldSelectedCatalog != null) {
            DBUtils.fireObjectSelect(oldSelectedCatalog, false, this);
        }
        DBUtils.fireObjectSelect(catalog, true, this);
    }

    /**
     * Sent through the driver's API, the name is read back, because a driver may ignore the call: the record then is what the
     * session says, and the caller compares it ({@link DBCExecutionContextDefaults#getCachedDefault}). A driver that names no
     * catalog leaves the accepted name.
     *
     * @return false if the session is not in the catalog
     */
    private boolean setDefaultCatalog(@NotNull DBRProgressMonitor monitor, @NotNull String catalogName) throws DBCException {
        GenericDataSource dataSource = getDataSource();
        DBCTransactionManager txnManager = null;
        boolean autoCommit = true;
        boolean needToSetAutocommit = false;
        try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.UTIL, "Set active catalog")) {
            if (dataSource.isSelectedEntityFromAPI()) {
                if (dataSource.getContainer().getDriver().isInternalDriver()) {
                    log.debug("Catalog change is disabled for legacy drivers");
                    return false;
                }
                session.setCatalog(catalogName);
                if (readEntityFromAPI(session) == Answer.KNOWN && getAPICatalogName() != null) {
                    return catalogName.equals(getAPICatalogName());
                }
            } else {
                if (CommonUtils.isEmpty(dataSource.getQuerySetActiveDB())) {
                    throw new DBCException("Active catalog can't be changed for this kind of datasource!");
                }
                txnManager = DBUtils.getTransactionManager(this);
                needToSetAutocommit = txnManager != null && isSupportsTransactions() && !dataSource.supportsCatalogChangeInTransaction();
                if (needToSetAutocommit) {
                    autoCommit = txnManager.isAutoCommit();
                    if (!autoCommit) {
                        txnManager.setAutoCommit(monitor, true);
                    }
                }
                try (JDBCPreparedStatement dbStat = session.prepareStatement(getChangeQuery(catalogName, false))) {
                    dbStat.execute();
                }
            }
        } catch (SQLException e) {
            throw new DBCException(e, this);
        } finally {
            if (needToSetAutocommit && !autoCommit) {
                txnManager.restoreAutoCommit(monitor, false);
            }
        }
        selectedEntityName = catalogName;
        apiEntityType = dataSource.isSelectedEntityFromAPI() ? GenericConstants.ENTITY_TYPE_CATALOG : null;
        sessionCatalogName = null;
        dataSource.setSelectedEntityType(GenericConstants.ENTITY_TYPE_CATALOG);
        return true;
    }

    @Override
    public void setDefaultSchema(@NotNull DBRProgressMonitor monitor, @Nullable GenericSchema schema) throws DBCException {
        if (schema == null) {
            log.debug("Null current schema");
            return;

        }
        if (isSchemaStatement() && schema.getCatalog() != null) {
            GenericCatalog sessionCatalog = getSessionCatalog();
            if (sessionCatalog == null || !sessionCatalog.getName().equals(schema.getCatalog().getName())) {
                throw new DBCException("Schema '" + schema.getName() + "' of database '" + schema.getCatalog().getName()
                    + "' can't be made the default of this connection: it is connected to another database");
            }
        }
        if (isSchemaStatement() && schema.getName().equals(selectedEntityName)) {
            // Already the session's schema (a window that gets its place again): the statement would only replace the rest of
            // the session's search path
            return;
        }
        GenericSchema oldSelectedSchema = getDefaultSchema();

        if (!setDefaultSchema(monitor, schema.getName(), false)) {
            return;
        }

        if (oldSelectedSchema != null) {
            DBUtils.fireObjectSelect(oldSelectedSchema, false, this);
        }
        DBUtils.fireObjectSelect(schema, true, this);
    }

    /**
     * Read back as in {@link #setDefaultCatalog(DBRProgressMonitor, String)}.
     *
     * @param isTyped the name is from the connection settings and not from the server ({@link #getChangeQuery})
     * @return false if the session is not in the schema
     */
    private boolean setDefaultSchema(
        @NotNull DBRProgressMonitor monitor,
        @NotNull String schemaName,
        boolean isTyped
    ) throws DBCException {
        GenericDataSource dataSource = getDataSource();
        try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.UTIL, TASK_TITLE_SET_SCHEMA)) {
            if (dataSource.isSelectedEntityFromAPI()) {
                session.setSchema(schemaName);
                if (readEntityFromAPI(session) == Answer.KNOWN && getAPISchemaName() != null) {
                    return schemaName.equals(getAPISchemaName());
                }
            } else {
                if (CommonUtils.isEmpty(dataSource.getQuerySetActiveDB())) {
                    throw new DBCException("Active schema can't be changed for this kind of datasource!");
                }
                try (JDBCPreparedStatement dbStat = session.prepareStatement(getChangeQuery(schemaName, isTyped))) {
                    dbStat.execute();
                }
            }
        } catch (SQLException e) {
            throw new DBCException(e, this);
        }
        selectedEntityName = schemaName;
        apiEntityType = dataSource.isSelectedEntityFromAPI() ? GenericConstants.ENTITY_TYPE_SCHEMA : null;
        dataSource.setSelectedEntityType(GenericConstants.ENTITY_TYPE_SCHEMA);
        return true;
    }

    /**
     * The driver's statement ({@code query-set-active-db}) with the name in place of its {@code ?}. Where the statement has the
     * quotes itself, the name only must not end them; elsewhere it is quoted as in every other statement of the connection.
     * <p>
     * A name typed in the connection settings is sent as typed: it is an identifier as in a script, so the server folds its
     * case and the user quotes it where that is needed. It is sent before the dialect has asked the driver for the quotes.
     */
    @NotNull
    private String getChangeQuery(@NotNull String name, boolean isTyped) {
        String query = getDataSource().getQuerySetActiveDB();
        int position = query.indexOf('?');
        if (position < 0) {
            return query;
        }
        char closingQuote = getClosingQuote(query, position);
        String text;
        if (closingQuote != 0) {
            text = name.replace(String.valueOf(closingQuote), String.valueOf(closingQuote) + closingQuote);
        } else {
            text = isTyped ? name : GenericUtils.getObjectIdentifier(getDataSource(), name, false);
        }
        return query.substring(0, position) + text + query.substring(position + 1);
    }

    /**
     * The character that ends the quotes the position is in, 0 if it is not in quotes.
     */
    private static char getClosingQuote(@NotNull String query, int position) {
        char closingQuote = 0;
        for (int i = 0; i < position; i++) {
            char c = query.charAt(i);
            if (closingQuote != 0) {
                if (c == closingQuote) {
                    closingQuote = 0;
                }
            } else if (c == '"' || c == '`' || c == '\'') {
                closingQuote = c;
            } else if (c == '[') {
                closingQuote = ']';
            }
        }
        return closingQuote;
    }

    @Override
    public boolean refreshDefaults(@NotNull DBRProgressMonitor monitor, boolean useBootstrapSettings) throws DBException {
        if (useBootstrapSettings) {
            DBPConnectionBootstrap bootstrap = getBootstrapSettings();
            if (!CommonUtils.isEmpty(bootstrap.getDefaultSchemaName()) && this.supportsSchemaChange()) {
                setDefaultSchema(monitor, bootstrap.getDefaultSchemaName(), true);
            }
        }

        String oldEntityName = selectedEntityName;
        String oldEntityType = apiEntityType;
        String oldCatalogName = sessionCatalogName;
        DBSObject oldDefaultObject = getDefaultObject();

        Answer answer;
        try {
            answer = determineSelectedEntity(monitor);
        } catch (Throwable e) {
            log.debug("Error detecting active object", e);
            answer = Answer.FAILED;
        }
        if (answer == Answer.FAILED && sessionAnswered) {
            // A lost session: the one opened in its place gets these names, and is asked itself (initDefaultsFrom). Not for a
            // driver that never answered: a USE in a script may have changed the name it accepted
            selectedEntityName = oldEntityName;
            apiEntityType = oldEntityType;
            sessionCatalogName = oldCatalogName;
            return false;
        }

        if (!CommonUtils.equalObjects(oldEntityName, selectedEntityName)
            || !CommonUtils.equalObjects(oldCatalogName, sessionCatalogName)
        ) {
            final DBSObject newDefaultObject = getDefaultObject();
            if (newDefaultObject != null) {
                DBUtils.fireObjectSelectionChange(oldDefaultObject, newDefaultObject, this);
                return true;
            }
        }
        return false;
    }

    @Nullable
    public GenericObjectContainer getDefaultObject() {
        if (!CommonUtils.isEmpty(selectedEntityName)) {
            GenericDataSource dataSource = getDataSource();
            if (isCatalogAndSchemaNamed()) {
                GenericSchema schema = getSessionCatalogSchema();
                return schema != null ? schema : getSessionCatalog();
            }
            if (dataSource.hasCatalogs() && GenericConstants.ENTITY_TYPE_CATALOG.equals(dataSource.getSelectedEntityType())) {
                return dataSource.getCatalog(selectedEntityName);
            } else if (GenericConstants.ENTITY_TYPE_SCHEMA.equals(dataSource.getSelectedEntityType())) {
                if (dataSource.hasSchemas()) {
                    return dataSource.getSchema(selectedEntityName);
                } else if (dataSource.hasCatalogs()) {
                    GenericSchema schema = getSessionCatalogSchema();
                    if (schema != null) {
                        return schema;
                    }
                }
            }
            if (dataSource.hasCatalogs()) {
                if (dataSource.getSelectedEntityType() == null || dataSource.getSelectedEntityType().equals(GenericConstants.ENTITY_TYPE_CATALOG)) {
                    return dataSource.getCatalog(selectedEntityName);
                }
            } else if (dataSource.hasSchemas()) {
                // Some drivers (eg. Clickhouse) provide both default catalog and schema (the same value)
                // So when reading schema do not check entity type
                /*if (selectedEntityType == null || selectedEntityType.equals(GenericConstants.ENTITY_TYPE_SCHEMA)) */{
                    return dataSource.getSchema(selectedEntityName);
                }
            }
        }
        return null;
    }

    @Nullable
    public String getDefaultCatalogCached() {
        if (isCatalogAndSchemaNamed()) {
            return sessionCatalogName;
        }
        if (isSchemaStatement()) {
            // The name is the schema's; the catalog is the session's
            GenericCatalog catalog = getSessionCatalog();
            return catalog != null ? catalog.getName() : null;
        }
        if (!CommonUtils.isEmpty(selectedEntityName)) {
            GenericDataSource dataSource = getDataSource();
            if (dataSource.hasCatalogs()) {
                if (dataSource.getSelectedEntityType() == null ||
                    dataSource.getSelectedEntityType().equals(GenericConstants.ENTITY_TYPE_CATALOG) ||
                    !dataSource.hasSchemas()) {
                    return selectedEntityName;
                }
            }
        }
        return null;
    }

    @Nullable
    public String getDefaultSchemaCached() {
        if (isCatalogAndSchemaNamed()) {
            return selectedEntityName;
        }
        if (isSchemaStatement() && getDataSource().hasCatalogs() && !getDataSource().hasSchemas()) {
            return CommonUtils.isEmpty(selectedEntityName) ? null : selectedEntityName;
        }
        if (!CommonUtils.isEmpty(selectedEntityName)) {
            GenericDataSource dataSource = getDataSource();
            if (!dataSource.hasCatalogs() && dataSource.hasSchemas()) {
                if (dataSource.getSelectedEntityType() == null ||
                    dataSource.getSelectedEntityType().equals(GenericConstants.ENTITY_TYPE_SCHEMA) ||
                    !dataSource.hasCatalogs()) {
                    return selectedEntityName;
                }
            }
        }
        return null;
    }

    @NotNull
    @Override
    public DBCCachedContextDefaults getCachedDefault() {
        return new DBCCachedContextDefaults(getDefaultCatalogCached(), getDefaultSchemaCached());
    }
}
