/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.ext.generic.GenericConstants;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaModel;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaObject;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.connection.DataSourceVariableResolver;
import com.seizia.chromite.model.data.DBDValueHandlerProvider;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.exec.jdbc.JDBCDatabaseMetaData;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.exec.plan.DBCQueryPlanner;
import com.seizia.chromite.model.impl.jdbc.*;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCBasicDataTypeCache;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCDataType;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.meta.ForTest;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectFilter;
import com.seizia.chromite.model.struct.DBSStructureAssistant;
import com.seizia.chromite.model.struct.cache.SimpleObjectCache;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.time.ExtendedDateFormat;

import java.sql.*;
import java.text.Format;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Properties;

/**
 * GenericDataSource
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 서버에 알리는 앱 이름(드라이버가 알린 길이, 없으면 48자)을 두 반쪽 문자(UTF-16 서로게이트 쌍) 사이에서
 *   자르지 않음(결함 658, docs/chromite/model-fixes.md "다른 번들의 글 자르기와 두 반쪽 문자")
 * - 2026-12-26 Chromite: 카탈로그·스키마·테이블 목록을 한 묶음({@link Structure})으로 두고 새로 고침이 다 읽은 뒤 한 번에 바꿈. 전에는 먼저 비워서
 *   그동안 모델을 읽는 다른 스레드가 NullPointerException을 만나거나 빈 목록을 받았다 (작업 749, docs/chromite/generic-refresh.md)
 * - 2026-12-29 Chromite: 저장한 URL과 다르다는 경고에서 비밀번호를 가림 (작업 1200, docs/chromite/connection-lifecycle.md
 *   "URL의 비밀번호 가리기")
 * - 2027-01-02 Chromite: 서버에서 지운 스키마를 목록에서 뺌({@link #removeSchema}) (작업 1084,
 *   docs/chromite/navigator-refresh-dropped-object.md "스키마와 데이터베이스")
 */
public class GenericDataSource extends JDBCDataSource implements DBPTermProvider, GenericStructContainer {
    private static final Log log = Log.getLog(GenericDataSource.class);

    private final TableTypeCache tableTypeCache;
    private final JDBCBasicDataTypeCache<GenericStructContainer, ? extends JDBCDataType> dataTypeCache;
    /**
     * Replaced as a whole, never cleared: other threads read the model while {@link #refreshObject} reads the server.
     * A method that reads it more than once takes it into a variable first.
     */
    private volatile Structure structure = Structure.NOT_READ;
    private final GenericMetaModel metaModel;
    protected boolean catalogsFiltered;

    private String queryGetActiveDB;
    private String querySetActiveDB;
    private String selectedEntityType;
    private boolean selectedEntityFromAPI;
    private boolean omitSingleCatalog;
    private String allObjectsPattern;
    private boolean supportsStructCache;
    private DBCQueryPlanner queryPlanner;
    private Format nativeFormatTimestamp, nativeFormatTime, nativeFormatDate;

    public GenericDataSource(@NotNull DBRProgressMonitor monitor, @NotNull DBPDataSourceContainer container, @NotNull GenericMetaModel metaModel, @NotNull SQLDialect dialect)
        throws DBException {
        super(monitor, container, dialect, false);
        this.metaModel = metaModel;
        final DBPDriver driver = container.getDriver();
        this.dataTypeCache = metaModel.createDataTypeCache(this);
        this.tableTypeCache = new TableTypeCache();
        this.queryGetActiveDB = CommonUtils.toString(driver.getDriverParameter(GenericConstants.PARAM_QUERY_GET_ACTIVE_DB));
        this.querySetActiveDB = CommonUtils.toString(driver.getDriverParameter(GenericConstants.PARAM_QUERY_SET_ACTIVE_DB));
        this.selectedEntityType = CommonUtils.toString(driver.getDriverParameter(GenericConstants.PARAM_ACTIVE_ENTITY_TYPE));
        this.omitSingleCatalog = CommonUtils.getBoolean(driver.getDriverParameter(GenericConstants.PARAM_OMIT_SINGLE_CATALOG), false);
        if (CommonUtils.isEmpty(this.selectedEntityType)) {
            this.selectedEntityType = null;
        }
        this.allObjectsPattern = CommonUtils.toString(driver.getDriverParameter(GenericConstants.PARAM_ALL_OBJECTS_PATTERN));
        if (CommonUtils.isEmpty(this.allObjectsPattern)) {
            this.allObjectsPattern = "%";
        } else if ("null".equalsIgnoreCase(this.allObjectsPattern)) {
            this.allObjectsPattern = null;
        }

        // Init native formats
        nativeFormatTimestamp = makeNativeFormat(GenericConstants.PARAM_NATIVE_FORMAT_TIMESTAMP);
        nativeFormatTime = makeNativeFormat(GenericConstants.PARAM_NATIVE_FORMAT_TIME);
        nativeFormatDate = makeNativeFormat(GenericConstants.PARAM_NATIVE_FORMAT_DATE);

        final Object supportsStructCacheParam = getContainer().getDriver().getDriverParameter(GenericConstants.PARAM_SUPPORTS_STRUCT_CACHE);
        if (supportsStructCacheParam != null) {
            this.supportsStructCache = CommonUtils.toBoolean(supportsStructCacheParam);
        }

        if (dialect instanceof JDBCSQLDialect) {
            final Object supportsSubqueries = getContainer().getDriver().getDriverParameter(GenericConstants.PARAM_SUPPORTS_SUBQUERIES);
            if (supportsSubqueries != null) {
                ((JDBCSQLDialect) dialect).setSupportsSubqueries(CommonUtils.toBoolean(supportsSubqueries));
            }
        }

        initializeRemoteInstance(monitor);
    }

    // Constructor for tests
    @ForTest
    public GenericDataSource(@NotNull DBRProgressMonitor monitor, @NotNull GenericMetaModel metaModel, @NotNull DBPDataSourceContainer container, @NotNull SQLDialect dialect)
            throws DBException {
        super(monitor, container, dialect, false);
        this.metaModel = metaModel;
        this.dataTypeCache = metaModel.createDataTypeCache(this);
        this.tableTypeCache = new TableTypeCache();
    }

    @NotNull
    @Override
    public GenericDataSource getDataSource() {
        return this;
    }

    @Override
    protected String getConnectionURL(@NotNull DBPConnectionConfiguration connectionInfo) throws DBException {
        // Recreate URL from parameters
        // Driver settings and URL template may have change since connection creation
        String connectionURL = getContainer().getDriver().getConnectionURL(connectionInfo);
        if (!getContainer().getDriver().isSampleURLApplicable() && connectionInfo.getUrl() != null && !CommonUtils.equalObjects(connectionURL, connectionInfo.getUrl())) {
            DataSourceVariableResolver resolver = new DataSourceVariableResolver(getContainer(), connectionInfo);
            log.warn("Actual connection URL (" + resolver.maskUrlForLog(CommonUtils.notEmpty(connectionURL)) + ") differs from previously saved (" +
                resolver.maskUrlForLog(connectionInfo.getUrl()) + "). " +
                "Probably driver properties were changed. Please go to the connection '" + getContainer().getName() + "' editor.");
            connectionInfo.setUrl(connectionURL);
        }
        return connectionURL;
    }

    @Override
    protected Connection openConnection(@NotNull DBRProgressMonitor monitor, @Nullable JDBCExecutionContext context, @NotNull String purpose) throws DBCException {
        Connection jdbcConnection = super.openConnection(monitor, context, purpose);

        if (isPopulateClientAppName() && !getContainer().getPreferenceStore().getBoolean(ModelPreferences.META_CLIENT_NAME_DISABLE)) {
            populateClientAppName(context, purpose, jdbcConnection);
        }

        return jdbcConnection;
    }

    private void populateClientAppName(JDBCExecutionContext context, @NotNull String purpose, Connection jdbcConnection) {
        // Provide client info
        // "ApplicationName" property seems to be pretty standard
        boolean wasPopulated = false;
        try {
            final ResultSet ciList = jdbcConnection.getMetaData().getClientInfoProperties();
            if (ciList != null) {
                try {
                    while (ciList.next()) {
                        final String name = JDBCUtils.safeGetString(ciList, "NAME");
                        int maxLength = JDBCUtils.safeGetInt(ciList, "MAX_LEN");
                        if (JDBCConstants.APPLICATION_NAME_CLIENT_PROPERTY.equalsIgnoreCase(name)) {
                            String appName = DBUtils.getClientApplicationName(getContainer(), context, purpose);
                            if (maxLength <= 0) {
                                maxLength = 48;
                            }
                            jdbcConnection.setClientInfo(name, GeneralUtils.truncateText(appName, maxLength));
                            wasPopulated = true;
                            break;
                        }
                    }
                } finally {
                    ciList.close();
                }
            }
        } catch (Throwable e) {
            log.debug("Error reading and setting client application name: " + e.getMessage());
        }
        if (!wasPopulated) {
            String appName = DBUtils.getClientApplicationName(getContainer(), context, purpose);
            try {
                jdbcConnection.setClientInfo(JDBCConstants.APPLICATION_NAME_CLIENT_PROPERTY, appName);
            } catch (Throwable e) {
                log.debug("Error setting client application name: " + e.getMessage());
            }
        }
    }

    /**
     * Disable by default. Some drivers fail to connect when client app name is specified
     * Enable for all derived classes.
     */
    protected boolean isPopulateClientAppName() {
        return getClass() != GenericDataSource.class;
    }

    @NotNull
    @Override
    protected JDBCExecutionContext createExecutionContext(@NotNull JDBCRemoteInstance instance, @NotNull String type) throws DBCException {
        return new GenericExecutionContext(instance, type);
    }

    protected void initializeContextState(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCExecutionContext context,
        @Nullable JDBCExecutionContext initFrom
    ) throws DBException {
        super.initializeContextState(monitor, context, initFrom);
        if (initFrom != null) {
            GenericExecutionContext metaContext = (GenericExecutionContext) initFrom;
            ((GenericExecutionContext) context).initDefaultsFrom(monitor, metaContext);
        } else {
            ((GenericExecutionContext)context).refreshDefaults(monitor, true);
        }
    }

    public String getAllObjectsPattern() {
        return allObjectsPattern;
    }

    @NotNull
    public GenericMetaModel getMetaModel() {
        return metaModel;
    }

    @Nullable
    public GenericMetaObject getMetaObject(String id) {
        return metaModel.getMetaObject(id);
    }

    @NotNull
    @Override
    protected DBPDataSourceInfo createDataSourceInfo(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCDatabaseMetaData metaData
    ) {
        return new GenericDataSourceInfo(container.getDriver(), metaData);
    }

    @Override
    public void shutdown(@NotNull DBRProgressMonitor monitor) {
        String queryShutdown = CommonUtils.toString(getContainer().getDriver().getDriverParameter(GenericConstants.PARAM_QUERY_SHUTDOWN));
        if (!CommonUtils.isEmpty(queryShutdown)) {
            for (JDBCRemoteInstance instance : getAvailableInstances()) {
                for (JDBCExecutionContext context : instance.getAllContexts()) {
                    try (JDBCSession session = context.openSession(monitor, DBCExecutionPurpose.UTIL, "Shutdown database")) {
                        JDBCUtils.executeStatement(session, queryShutdown);
                    } catch (Throwable e) {
                        log.error("Error shutting down database", e);
                    }
                }
            }
        }

        super.shutdown(monitor);
        String paramShutdown = CommonUtils.toString(getContainer().getDriver().getDriverParameter(GenericConstants.PARAM_SHUTDOWN_URL_PARAM));
        if (!CommonUtils.isEmpty(paramShutdown)) {
            monitor.subTask("Shutdown embedded database");
            try {
                Properties shutdownProps = new Properties();
                DBPConnectionConfiguration connectionInfo = getContainer().getActualConnectionConfiguration();
                if (!CommonUtils.isEmpty(connectionInfo.getUserName())) {
                    shutdownProps.put(DBConstants.DATA_SOURCE_PROPERTY_USER, connectionInfo.getUserName());
                }
                if (!CommonUtils.isEmpty(connectionInfo.getUserPassword())) {
                    shutdownProps.put(DBConstants.DATA_SOURCE_PROPERTY_PASSWORD, connectionInfo.getUserPassword());
                }

                final Driver driver = getDriverInstance(new VoidProgressMonitor()); // Use void monitor - driver already loaded
                if (driver != null) {
                    try (var con = driver.connect(
                        getContainer().getActualConnectionConfiguration().getUrl() + paramShutdown,
                        shutdownProps.isEmpty() ? null : shutdownProps)
                    ) {
                        // just close it
                    }
                }
            } catch (Exception e) {
                log.debug("Shutdown finished: :" + e.getMessage());
            }
            monitor.worked(1);
        }
    }

    boolean supportsStructCache() {
        return supportsStructCache;
    }

    @Association
    public Collection<GenericTableType> getTableTypes(DBRProgressMonitor monitor)
        throws DBException {
        return tableTypeCache.getAllObjects(monitor, this);
    }

    public List<GenericCatalog> getCatalogs() {
        return structure.catalogs();
    }

    @Nullable
    public GenericCatalog getCatalog(String name) {
        return DBUtils.findObject(getCatalogs(), name);
    }

    public final Collection<GenericCatalog> getCatalogList() {
//        if (getDataSource().isMergeEntities()) {
//            return null;
//        }
        return getCatalogs();
    }

    public final Collection<GenericSchema> getSchemaList() {
        if (getDataSource().isMergeEntities()) {
            return null;
        }
        return getSchemas();
    }

    @Association
    public List<GenericSchema> getSchemas() {
        SimpleObjectCache<GenericStructContainer, GenericSchema> schemas = structure.schemas();
        return schemas == null ? null : schemas.getCachedObjects();
    }

    public GenericSchema getSchema(String name) {
        SimpleObjectCache<GenericStructContainer, GenericSchema> schemas = structure.schemas();
        return schemas == null ? null : schemas.getCachedObject(name);
    }

    /**
     * Takes a schema the server no longer has out of the list.
     *
     * @return false if it is the only one: a connection without schemas has its tables itself ({@link Structure})
     */
    boolean removeSchema(@NotNull GenericSchema schema) {
        SimpleObjectCache<GenericStructContainer, GenericSchema> schemas = structure.schemas();
        if (schemas == null) {
            return true;
        }
        if (schemas.getCachedObjects().stream().allMatch(other -> other == schema)) {
            return false;
        }
        schemas.removeObject(schema, false);
        return true;
    }

    public SimpleObjectCache getSchemaCache() {
        return structure.schemas();
    }

    @NotNull
    @Override
    public GenericStructContainer getObject() {
        return this;
    }

    @Override
    public GenericCatalog getCatalog() {
        return null;
    }

    @Override
    public GenericSchema getSchema() {
        return null;
    }

    @NotNull
    @Override
    public TableCache getTableCache() {
        return structure.container().getTableCache();
    }

    @NotNull
    @Override
    public IndexCache getIndexCache() {
        return structure.container().getIndexCache();
    }

    @NotNull
    @Override
    public ConstraintKeysCache getConstraintKeysCache() {
        return structure.container().getConstraintKeysCache();
    }

    @NotNull
    @Override
    public ForeignKeysCache getForeignKeysCache() {
        return structure.container().getForeignKeysCache();
    }

    @NotNull
    @Override
    public TableTriggerCache getTableTriggerCache() {
        return structure.container().getTableTriggerCache();
    }

    @NotNull
    @Override
    public GenericObjectContainer.GenericSequenceCache getSequenceCache() {
        return structure.container().getSequenceCache();
    }

    @NotNull
    @Override
    public GenericObjectContainer.GenericSynonymCache getSynonymCache() {
        return structure.container().getSynonymCache();
    }

    @Override
    public List<? extends GenericView> getViews(@NotNull DBRProgressMonitor monitor) throws DBException {
        GenericObjectContainer container = structure.container();
        return container == null ? null : container.getViews(monitor);
    }

    @Override
    public List<? extends GenericTable> getPhysicalTables(@NotNull DBRProgressMonitor monitor) throws DBException {
        GenericObjectContainer container = structure.container();
        return container == null ? null : container.getPhysicalTables(monitor);
    }

    @Override
    public List<? extends GenericTableBase> getTables(@NotNull DBRProgressMonitor monitor)
        throws DBException {
        GenericObjectContainer container = structure.container();
        return container == null ? null : container.getTables(monitor);
    }

    @Override
    public GenericTableBase getTable(@NotNull DBRProgressMonitor monitor, @NotNull String name)
        throws DBException {
        GenericObjectContainer container = structure.container();
        return container == null ? null : container.getTable(monitor, name);
    }

    @Override
    public Collection<GenericPackage> getPackages(@NotNull DBRProgressMonitor monitor)
        throws DBException {
        GenericObjectContainer container = structure.container();
        return container == null ? null : container.getPackages(monitor);
    }

    @Override
    public Collection<GenericTableIndex> getIndexes(@NotNull DBRProgressMonitor monitor)
        throws DBException {
        GenericObjectContainer container = structure.container();
        return container == null ? null : container.getIndexes(monitor);
    }

    @Override
    public Collection<? extends GenericProcedure> getProcedures(@NotNull DBRProgressMonitor monitor)
        throws DBException {
        GenericObjectContainer container = structure.container();
        return container == null ? null : container.getProcedures(monitor);
    }

    @Override
    public Collection<? extends GenericProcedure> getProceduresOnly(@NotNull DBRProgressMonitor monitor) throws DBException {
        GenericObjectContainer container = structure.container();
        return container == null ? null : container.getProceduresOnly(monitor);
    }

    @Override
    public GenericProcedure getProcedure(@NotNull DBRProgressMonitor monitor, @NotNull String uniqueName) throws DBException {
        GenericObjectContainer container = structure.container();
        return container == null ? null : container.getProcedure(monitor, uniqueName);
    }

    @Override
    public Collection<GenericProcedure> getProcedures(@NotNull DBRProgressMonitor monitor, @NotNull String name)
        throws DBException {
        GenericObjectContainer container = structure.container();
        return container == null ? null : container.getProcedures(monitor, name);
    }

    @Override
    public Collection<? extends GenericProcedure> getFunctionsOnly(@NotNull DBRProgressMonitor monitor) throws DBException {
        GenericObjectContainer container = structure.container();
        return container == null ? null : container.getFunctionsOnly(monitor);
    }

    @Override
    public Collection<? extends GenericSequence> getSequences(@NotNull DBRProgressMonitor monitor) throws DBException {
        GenericObjectContainer container = structure.container();
        return container == null ? null : container.getSequences(monitor);
    }

    @Override
    public Collection<? extends GenericSynonym> getSynonyms(@NotNull DBRProgressMonitor monitor) throws DBException {
        GenericObjectContainer container = structure.container();
        return container == null ? null : container.getSynonyms(monitor);
    }

    @Override
    public Collection<? extends GenericTrigger<?>> getTriggers(@NotNull DBRProgressMonitor monitor) throws DBException {
        GenericObjectContainer container = structure.container();
        return container == null ? null : container.getTriggers(monitor);
    }

    @Override
    public Collection<? extends GenericTrigger<?>> getTableTriggers(@NotNull DBRProgressMonitor monitor) throws DBException {
        GenericObjectContainer container = structure.container();
        return container == null ? null : container.getTableTriggers(monitor);
    }

    @Override
    public void initialize(@NotNull DBRProgressMonitor monitor) throws DBException {
        super.initialize(monitor);
        boolean omitCatalog = isOmitCatalog();
        List<GenericCatalog> catalogs = null;
        SimpleObjectCache<GenericStructContainer, GenericSchema> schemas = null;
        GenericObjectContainer structureContainer = null;
        boolean omitTypeCache = CommonUtils.toBoolean(getContainer().getDriver().getDriverParameter(GenericConstants.PARAM_OMIT_TYPE_CACHE));
        if (!omitTypeCache) {
            // Cache data types
            try {
                dataTypeCache.getAllObjects(monitor, this);
            } catch (Exception e) {
                log.debug("Can't fetch database data types: " + e.getMessage());
            }
            if (CommonUtils.isEmpty(dataTypeCache.getCachedObjects())) {
                // Use basic data types
                dataTypeCache.fillStandardTypes(this);
            }
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read generic metadata")) {
            // Read metadata
            JDBCDatabaseMetaData metaData = session.getMetaData();
            if (!omitCatalog) {
                // Read catalogs
                monitor.subTask("Extract catalogs");
                monitor.worked(1);
                final GenericMetaObject catalogObject = getMetaObject(GenericConstants.OBJECT_CATALOG);
                final DBSObjectFilter catalogFilters = getContainer().getObjectFilter(GenericCatalog.class, null, false);
                final List<String> catalogNames = getCatalogsNames(monitor, metaData, catalogObject, catalogFilters);
                if (!catalogNames.isEmpty() || catalogsFiltered) {
                    catalogs = new ArrayList<>();
                    for (String catalogName : catalogNames) {
                        GenericCatalog catalog = metaModel.createCatalogImpl(this, catalogName);
                        catalogs.add(catalog);
                    }
                }
            }
            if (CommonUtils.isEmpty(catalogs) && !catalogsFiltered) {
                // Catalogs not supported - try to read root schemas
                monitor.subTask("Extract schemas");
                monitor.worked(1);

                try {
                    List<GenericSchema> tmpSchemas = metaModel.loadSchemas(session, this, null);
                    if (tmpSchemas != null) {
                        schemas = new SimpleObjectCache<>();
                        schemas.setCaseSensitive(getSQLDialect().storesUnquotedCase() != DBPIdentifierCase.MIXED);
                        schemas.setCache(tmpSchemas);
                    }
                } catch (Throwable e) {
                    if (metaModel.isSchemasOptional()) {
                        log.warn("Can't read schema list", e);
                    } else {
                        if (e instanceof DBException) {
                            throw (DBException) e;
                        }
                        throw new DBDatabaseException("Error reading schema list", e, this);
                    }
                }

                if (isMergeEntities() || (schemas == null || schemas.isEmpty())) {
                    structureContainer = new GenericDataSourceObjectContainer(this);
                }
            }
        } catch (Throwable ex) {
            if (ex instanceof DBException) {
                throw (DBException) ex;
            }
            throw new DBDatabaseException("Error reading metadata", ex, this);
        }
        if (!monitor.isCanceled() || this.structure == Structure.NOT_READ) {
            // A cancelled read stops in the middle of a list
            this.structure = new Structure(catalogs, schemas, structureContainer);
        }
    }

    public List<String> getCatalogsNames(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCDatabaseMetaData metaData,
        GenericMetaObject catalogObject,
        @Nullable DBSObjectFilter catalogFilters
    ) throws DBException {
        final List<String> catalogNames = new ArrayList<>();
        try {
            try (JDBCResultSet dbResult = metaData.getCatalogs()) {
                int totalCatalogs = 0;
                while (dbResult.next()) {
                    String catalogName = GenericUtils.safeGetString(catalogObject, dbResult, JDBCConstants.TABLE_CAT);
                    if (CommonUtils.isEmpty(catalogName)) {
                        // Some drivers uses TABLE_QUALIFIER instead of catalog
                        catalogName = GenericUtils.safeGetStringTrimmed(catalogObject, dbResult, JDBCConstants.TABLE_QUALIFIER);
                        if (CommonUtils.isEmpty(catalogName)) {
                            continue;
                        }
                    }
                    totalCatalogs++;
                    if (catalogFilters == null || catalogFilters.matches(catalogName)) {
                        catalogNames.add(catalogName);
                        monitor.subTask("Extract catalogs - " + catalogName);
                    } else {
                        catalogsFiltered = true;
                    }
                    if (monitor.isCanceled()) {
                        break;
                    }
                }
                if (totalCatalogs == 1 && omitSingleCatalog) {
                    // Just one catalog. Looks like DB2 or PostgreSQL
                    // Let's just skip it and use only schemas
                    // It's ok to use "%" instead of catalog name anyway
                    catalogNames.clear();
                }
            }
        } catch (UnsupportedOperationException | SQLFeatureNotSupportedException e) {
            // Just skip it
            log.debug("Catalog list not supported: " + e.getMessage());
        } catch (Throwable e) {
            if (metaModel.isCatalogsOptional()) {
                // Error reading catalogs - just warn about it
                log.warn("Can't read catalog list", e);
            } else {
                throw new DBException("Error reading catalog list", e);
            }
        }
        return catalogNames;
    }

    public boolean isOmitCatalog() {
        return CommonUtils.getBoolean(getContainer().getDriver().getDriverParameter(GenericConstants.PARAM_OMIT_CATALOG), false);
    }

    public boolean isOmitSchema() {
        return CommonUtils.getBoolean(getContainer().getDriver().getDriverParameter(GenericConstants.PARAM_OMIT_SCHEMA), false);
    }

    public boolean isOmitSingleSchema() {
        return CommonUtils.getBoolean(getContainer().getDriver().getDriverParameter(GenericConstants.PARAM_OMIT_SINGLE_SCHEMA), false);
    }

    public boolean isSchemaFiltersEnabled() {
        return CommonUtils.getBoolean(getContainer().getDriver().getDriverParameter(GenericConstants.PARAM_SCHEMA_FILTER_ENABLED), true);
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor)
        throws DBException {
        super.refreshObject(monitor);

        this.tableTypeCache.clearCache();

        // Replaces the structure when the new one is read; if that fails, the old one stays
        this.initialize(monitor);

        return this;
    }

    @Nullable
    @Override
    public DBCQueryTransformer createQueryTransformer(@NotNull DBCQueryTransformType type) {
        if (metaModel instanceof DBCQueryTransformProvider qtp) {
            DBCQueryTransformer transformer = qtp.createQueryTransformer(type);
            if (transformer != null) {
                return transformer;
            }
        }
        return super.createQueryTransformer(type);
    }

    /**
     * Find table in a parent container by container name or in default container.
     *
     * @param monitor for schemas and tables searching
     * @param catalogName nullable catalog name for search (can be a parent or a grandparent)
     * @param schemaName nullable schema name for search
     * @param tableName not null table name for search
     * @return generic table base object by name from parent by parent's name
     * @throws DBException for schema or table incorrect searching
     */
    @Nullable
    public GenericTableBase findTable(
        @NotNull DBRProgressMonitor monitor,
        @Nullable String catalogName,
        @Nullable String schemaName,
        @NotNull String tableName
    ) throws DBException {
        Structure structure = this.structure;
        GenericObjectContainer container = null;
        if (!CommonUtils.isEmpty(catalogName) && !CommonUtils.isEmpty(structure.catalogs())) {
            container = getCatalog(catalogName);
            if (container == null) {
                log.error("Catalog " + catalogName + " not found");
                return null;
            }
        }
        if (!CommonUtils.isEmpty(schemaName)) {
            if (container != null) {
                container = ((GenericCatalog) container).getSchema(monitor, schemaName);
            } else if (structure.hasSchemas()) {
                container = this.getSchema(schemaName);
            } else {
                container = structure.container();
            }
            if (container == null) {
                log.debug("Schema '" + schemaName + "' not found");
                return null;
            }
        }
        if (container == null) {
            container = structure.container();
        }
        if (container == null) {
            return null;
        }
        return container.getTable(monitor, tableName);
    }

    @Nullable
    @Override
    public Collection<? extends DBSObject> getChildren(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        Structure structure = this.structure;
        if (!CommonUtils.isEmpty(structure.catalogs())) {
            return structure.catalogs();
        } else if (structure.hasSchemas()) {
            return structure.schemas().getCachedObjects();
        } else if (structure.container() != null) {
            return structure.container().getTables(monitor);
        } else {
            return null;
        }
    }

    @Override
    public DBSObject getChild(@NotNull DBRProgressMonitor monitor, @NotNull String childName) throws DBException {
        Structure structure = this.structure;
        if (!CommonUtils.isEmpty(structure.catalogs())) {
            return getCatalog(childName);
        } else if (structure.hasSchemas()) {
            return getSchema(childName);
        } else if (structure.container() != null) {
            return structure.container().getChild(monitor, childName);
        } else {
            return null;
        }
    }

    @NotNull
    @Override
    public Class<? extends DBSObject> getPrimaryChildType(@Nullable DBRProgressMonitor monitor) throws DBException {
        Structure structure = this.structure;
        if (!CommonUtils.isEmpty(structure.catalogs())) {
            return GenericCatalog.class;
        } else if (structure.hasSchemas()) {
            return GenericSchema.class;
        } else {
            return GenericTable.class;
        }
    }

    @Override
    public void cacheStructure(@NotNull DBRProgressMonitor monitor, int scope) throws DBException {
        // Do not try to cache all catalogs and schemas - it is too
        /*if (!CommonUtils.isEmpty(catalogs)) {
            for (GenericCatalog catalog : catalogs) catalog.cacheStructure(monitor, scope);
        } else if (schemas != null && !schemas.isEmpty()) {
            for (GenericSchema schema : schemas.getCachedObjects()) schema.cacheStructure(monitor, scope);
        } else */
        GenericObjectContainer container = structure.container();
        if (container != null) {
            container.cacheStructure(monitor, scope);
        }
    }

    private boolean isChild(DBSObject object) throws DBException {
        if (object instanceof GenericCatalog) {
            return CommonUtils.safeCollection(getCatalogs()).contains(object);
        } else if (object instanceof GenericSchema) {
            return CommonUtils.safeCollection(getSchemas()).contains(object);
        }
        return false;
    }

    boolean hasCatalogs() {
        return !CommonUtils.isEmpty(getCatalogs());
    }

    boolean hasSchemas() {
        return structure.hasSchemas();
    }

    String getQueryGetActiveDB() {
        return queryGetActiveDB;
    }

    String getQuerySetActiveDB() {
        return querySetActiveDB;
    }

    String getSelectedEntityType() {
        return selectedEntityType;
    }

    void setSelectedEntityType(String selectedEntityType) {
        this.selectedEntityType = selectedEntityType;
    }

    boolean isSelectedEntityFromAPI() {
        return selectedEntityFromAPI;
    }

    void setSelectedEntityFromAPI(boolean selectedEntityFromAPI) {
        this.selectedEntityFromAPI = selectedEntityFromAPI;
    }

    public boolean isMergeEntities() {
        return getContainer().getNavigatorSettings().isMergeEntities();
    }

    @Override
    public <T> T getAdapter(@NotNull Class<T> adapter) {
        if (adapter == DBSStructureAssistant.class) {
            return adapter.cast(new GenericStructureAssistant(this));
        } else if (adapter == DBCQueryPlanner.class) {
            if (queryPlanner == null) {
                queryPlanner = metaModel.getQueryPlanner(this);
            }
            return adapter.cast(queryPlanner);
        } else if (adapter == DBDValueHandlerProvider.class) {
            if (metaModel instanceof DBDValueHandlerProvider) {
                return adapter.cast(metaModel);
            }
        }
        return super.getAdapter(adapter);
    }

    @Override
    public String getObjectTypeTerm(String path, String objectType, boolean multiple) {
        String term = null;
        if (GenericConstants.TERM_CATALOG.equals(objectType)) {
            term = getInfo().getCatalogTerm();
        } else if (GenericConstants.TERM_SCHEMA.equals(objectType)) {
            term = getInfo().getSchemaTerm();
        } else if (GenericConstants.TERM_PROCEDURE.equals(objectType)) {
            term = getInfo().getProcedureTerm();
        }
        if (term != null && multiple) {
            term += "s";
        }
        return term;
    }

    @Nullable
    @Override
    public ErrorPosition[] getErrorPosition(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context, @NotNull String query, @NotNull Throwable error) {
        ErrorPosition position = metaModel.getErrorPosition(error);
        return position == null ? null : new ErrorPosition[]{position};
    }

    protected JDBCBasicDataTypeCache<GenericStructContainer, ? extends JDBCDataType> getDataTypeCache() {
        return dataTypeCache;
    }

    /**
     * Controls navigator folder visibility without affecting data type metadata.
     */
    public boolean isDataTypesVisible() {
        return true;
    }

    @NotNull
    public Collection<? extends DBSDataType> getDataTypes(@NotNull DBRProgressMonitor monitor) throws DBException {
        return dataTypeCache.getAllObjects(monitor, this);
    }

    @NotNull
    @Override
    public Collection<? extends DBSDataType> getLocalDataTypes() {
        return dataTypeCache.getCachedObjects();
    }

    @Nullable
    @Override
    public DBSDataType getLocalDataType(@Nullable String typeName) {
        return dataTypeCache.getCachedObject(typeName);
    }

    @Nullable
    @Override
    public DBSDataType getLocalDataType(int typeID) {
        return dataTypeCache.getCachedObject(typeID);
    }

    @NotNull
    public DBPDataKind resolveDataKind(@NotNull String typeName, int valueType) {
        DBSDataType dataType = getLocalDataType(typeName);
        if (dataType != null) {
            return super.resolveDataKind(dataType.getTypeName(), dataType.getTypeID());
        }
        return super.resolveDataKind(typeName, valueType);
    }

    public boolean splitProceduresAndFunctions() {
        return CommonUtils.getBoolean(
            getContainer().getDriver().getDriverParameter(GenericConstants.PARAM_SPLIT_PROCEDURES_AND_FUNCTIONS),
            false);
    }

    // Native formats

    public Format getNativeFormatTimestamp() {
        return nativeFormatTimestamp;
    }

    public Format getNativeFormatTime() {
        return nativeFormatTime;
    }

    public Format getNativeFormatDate() {
        return nativeFormatDate;
    }

    private Format makeNativeFormat(String paramName) {
        Object param = getContainer().getDriver().getDriverParameter(paramName);
        if (param == null) {
            return null;
        }
        try {
            return new ExtendedDateFormat(CommonUtils.toString(param));
        } catch (Exception e) {
            log.error(e);
            return null;
        }
    }

    GenericCatalog getDefaultCatalog() {
        return null;
    }

    GenericSchema getDefaultSchema() {
        for (GenericSchema schema : CommonUtils.safeCollection(getSchemas())) {
            if (schema.isVirtual()) {
                return schema;
            }
        }
        return null;
    }

    public boolean supportsCatalogChangeInTransaction() {
        return true;
    }

    /**
     * What one read of the server found: catalogs, or else the root schemas, or else (or with merged entities) the container
     * of the objects without a schema.
     */
    private record Structure(
        @Nullable List<GenericCatalog> catalogs,
        @Nullable SimpleObjectCache<GenericStructContainer, GenericSchema> schemas,
        @Nullable GenericObjectContainer container
    ) {
        private static final Structure NOT_READ = new Structure(null, null, null);

        boolean hasSchemas() {
            return schemas != null && !schemas.isEmpty();
        }
    }

    private class TableTypeCache extends JDBCObjectCache<GenericDataSource, GenericTableType> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull GenericDataSource owner) throws SQLException {
            return session.getMetaData().getTableTypes().getSourceStatement();
        }

        @Override
        protected void detectCaseSensitivity(DBSObject object) {
            this.setCaseSensitive(true);
        }

        @Override
        protected GenericTableType fetchObject(
            @NotNull JDBCSession session,
            @NotNull GenericDataSource owner,
            @NotNull JDBCResultSet resultSet
        ) {
            return new GenericTableType(
                GenericDataSource.this,
                GenericUtils.safeGetString(
                    getMetaObject(GenericConstants.OBJECT_TABLE_TYPE),
                    resultSet,
                    JDBCConstants.TABLE_TYPE));
        }
    }

}
