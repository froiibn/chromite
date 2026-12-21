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
package com.seizia.chromite.ext.cubrid.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBDatabaseException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.cubrid.CubridConstants;
import com.seizia.chromite.ext.cubrid.model.meta.CubridMetaModel;
import com.seizia.chromite.ext.generic.model.GenericDataSource;
import com.seizia.chromite.ext.generic.model.GenericSchema;
import com.seizia.chromite.ext.generic.model.GenericTableBase;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.exec.output.DBCOutputWriter;
import com.seizia.chromite.model.exec.output.DBCServerOutputReader;
import com.seizia.chromite.model.impl.jdbc.JDBCExecutionContext;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSStructureAssistant;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.CommonUtils;

import java.sql.CallableStatement;
import java.sql.SQLException;
import java.util.*;
import java.util.regex.Pattern;

/**
 * CUBRID data source.
 *
 * 설계: 서버 출력(DBMS_OUTPUT, 11.4 이상)의 켜짐과 버퍼 크기는 세션마다 서버에 있다. 세션을 열 때 설정에 맞추고, 세션을 연 뒤 설정이
 * 바뀌면 쿼리 창이 다음 문장 전에 부르는 {@code syncServerOutput}이 그 세션에 {@code ENABLE(크기)}/{@code DISABLE}을 보낸다(Oracle과 같은 방식).
 * 연결 초기화({@link #initialize})는 서버 정보(샤드 여부, 서버 버전, 문자 집합, 콜레이션, 현재 사용자의 그룹)를 읽지 못하면
 * {@link DBDatabaseException}으로 멈추고 연결이 서버의 오류로 실패한다. 짐작한 값으로 열면 DBA 그룹, 다중 스키마, 샤드 힌트에 따라 고르는
 * 질의와 명령이 틀린 서버를 가정해서다. 샤드 여부와 버전은 스키마 목록 질의가 쓰므로 상위 초기화보다 먼저 읽는다.
 *
 * 변경 이력:
 * - 2026-11-08 설정을 바꾸면 열린 세션에도 다음 문장부터 적용({@code syncServerOutput}, docs/chromite/swing-server-output.md)
 * - 2026-12-22 서버 정보를 읽지 못하면 연결이 실패함. 경고만 남기고 빈 목록과 짐작한 값으로 열던 것을 고침(결함 690,
 *   docs/chromite/model-fixes.md "CUBRID 연결 정보 읽기 실패")
 */
public class CubridDataSource extends GenericDataSource
{
    private static final Log log = Log.getLog(CubridDataSource.class);

    private final CubridMetaModel metaModel;
    private final CubridPrivilageCache privilageCache;
    private final CubridServerCache serverCache;
    private boolean supportMultiSchema;
    private boolean supportDbmsOutputPlCsql = false;
    private boolean isEOLVersion;
    private ArrayList<CubridCharset> charsets = new ArrayList<>();
    private Map<String, CubridCollation> collations = new LinkedHashMap<>();
    private boolean isShard = false;
    private String shardType = "SHARD ID";
    private String shardVal = "0";
    private CubridOutputReader outputReader = null;
    private List<String> privilegeGroups = new ArrayList<>();

    public CubridDataSource(
            @NotNull DBRProgressMonitor monitor,
            @NotNull DBPDataSourceContainer container,
            @NotNull CubridMetaModel metaModel)
            throws DBException {
        super(monitor, container, metaModel, new CubridSQLDialect());
        this.metaModel = metaModel;
        this.privilageCache = new CubridPrivilageCache();
        this.serverCache = new CubridServerCache();
    }

    @Override
    public <T> T getAdapter(@NotNull Class<T> adapter) {
        if (adapter == DBSStructureAssistant.class) {
            return adapter.cast(new CubridStructureAssistant(this));
        } else if (adapter == DBCServerOutputReader.class) {
            return adapter.cast(outputReader);
        }
        return super.getAdapter(adapter);
    }

    @NotNull
    public String getCurrentUser() {
        return CommonUtils.notEmpty(getContainer().getActualConnectionConfiguration().getUserName()).toUpperCase();
    }

    public boolean isDBAGroup() {
        return CubridConstants.DBA.equalsIgnoreCase(getCurrentUser())
                || privilegeGroups.contains(CubridConstants.DBA);
    }

    @NotNull
    @Override
    public CubridDataSource getDataSource() {
        return this;
    }

    @NotNull
    public List<GenericSchema> getCubridUsers(@NotNull DBRProgressMonitor monitor) throws DBException {
        return this.getSchemas();
    }

    @NotNull
    public List<CubridPrivilage> getCubridPrivilages(@NotNull DBRProgressMonitor monitor) throws DBException {
        return privilageCache.getAllObjects(monitor, this);
    }

    public CubridServerCache getServerCache() {
        return serverCache;
    }

    @Nullable
    public List<CubridServer> getCubridServers(@NotNull DBRProgressMonitor monitor) throws DBException {
        return serverCache.getAllObjects(monitor, this);
    }

    @NotNull
    public CubridServer getCubridServer(@NotNull DBRProgressMonitor monitor, @Nullable String name) throws DBException {
        return serverCache.getObject(monitor, this, name);
    }

    @NotNull
    public boolean supportsServer() {
        return getSupportMultiSchema();
    }

    @NotNull
    public CubridPrivilageCache getCubridPrivilageCache() {
        return privilageCache;
    }

    @Nullable
    @Override
    public GenericTableBase findTable(
            @NotNull DBRProgressMonitor monitor,
            @Nullable String catalogName,
            @Nullable String schemaName,
            @NotNull String tableName)
            throws DBException {
        if (schemaName != null) {
            return this.getSchema(schemaName).getTable(monitor, tableName);
        } else {
            String[] schemas = tableName.split("\\.");
            if (schemas.length > 1) {
                return this.getSchema(schemas[0].toUpperCase()).getTable(monitor, schemas[1]);
            } else {
                for (GenericSchema schema : this.getCubridUsers(monitor)) {
                    GenericTableBase table = schema.getTable(monitor, tableName);
                    if (table != null) {
                        return table;
                    }
                }
            }
        }
        return null;
    }

    @NotNull
    public CubridMetaModel getMetaModel() {
        return metaModel;
    }

    @NotNull
    public Collection<CubridCharset> getCharsets() {
        return charsets;
    }

    @NotNull
    public CubridCollation getCollation(String name) {
        CubridCollation collation = collations.get(name);
        if (collation == null) {
            String charsetName = name.split("_")[0];
            CubridCharset charset = getCharset(charsetName);
            collation = new CubridCollation(charset, name);
            collations.put(name, collation);
            charset.addCollation(collation);
        }
        return collation;
    }

    @NotNull
    @Override
    public Collection<? extends DBSDataType> getDataTypes(@NotNull DBRProgressMonitor monitor) throws DBException {
        Map<String, DBSDataType> types = new HashMap<>();
        for (DBSDataType dataType : super.getDataTypes(monitor)) {
            types.put(dataType.getName(), dataType);
        }
        return types.values();
    }

    @Nullable
    public CubridCharset getCharset(@NotNull String name) {
        for (CubridCharset charset : charsets) {
            if (charset.getName().equals(name)) {
                return charset;
            }
        }
        CubridCharset fallback = new CubridCharset(this, name);
        charsets.add(fallback);
        return fallback;
    }

    @NotNull
    public ArrayList<String> getCollations() {
        ArrayList<String> collationList = new ArrayList<String>(collations.keySet());
        return collationList;
    }

    public void loadPrivilege(@NotNull DBRProgressMonitor monitor) throws DBException {
        privilegeGroups = new ArrayList<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, container, "Load privilege Group")) {
            String query = wrapShardQuery("select db_user.name, user_group.name from db_user, table(groups) as groups_tb(user_group) where db_user.name = ?");
            try (JDBCPreparedStatement dbStat = session.prepareStatement(query)) {
                String currentUser = getCurrentUser();
                dbStat.setString(1, currentUser);
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        String groups = JDBCUtils.safeGetString(dbResult, "user_group.name");
                        privilegeGroups.add(groups);
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, this);
        }
    }

    public void loadCharsets(@NotNull DBRProgressMonitor monitor) throws DBException {
        charsets = new ArrayList<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, container, "Load charsets")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(wrapShardQuery("select * from db_charset"))) {
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        CubridCharset charset = new CubridCharset(this, dbResult);
                        charsets.add(charset);
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, this);
        }
        charsets.sort(DBUtils.<CubridCharset>nameComparator());
    }

    public void loadCollations(@NotNull DBRProgressMonitor monitor) throws DBException {
        collations = new LinkedHashMap<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, container, "Load collations")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(wrapShardQuery("show collation"))) {
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        String charsetName = JDBCUtils.safeGetString(dbResult, "charset");
                        CubridCharset charset = getCharset(charsetName);
                        if (charset != null) {
                            CubridCollation collation = new CubridCollation(charset, dbResult);
                            collations.put(collation.getName(), collation);
                            charset.addCollation(collation);
                        } else {
                            log.warn("Charset '" + charsetName + "' not found for collation");
                        }
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, this);
        }
    }

    @Override
    public void initialize(@NotNull DBRProgressMonitor monitor) throws DBException {
        // Read before super.initialize: the schema list it reads needs the shard flag and the version, and
        // JDBCDataSource.initialize only logs what CubridSQLDialect.initDriverSettings throws
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read CUBRID server settings")) {
            ((CubridSQLDialect) getSQLDialect()).readServerSettings(session, this);
        }
        super.initialize(monitor);
        if (!isEOLVersion()) {
            loadCharsets(monitor);
            loadCollations(monitor);
            loadPrivilege(monitor);
        } else {
            DBWorkbench.getPlatformUI().showMessageBox(
                "Connected CUBRID Info",
                "The connected CUBRID is an EOL version. Limited features are available.",
                false);
        }
        try {
            setTracking(monitor);
        } catch (Exception e) {
            log.warn("Can't set tracking", e);
        }
    }

    @NotNull
    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        super.refreshObject(monitor);
        serverCache.clearCache();
        privilageCache.clearCache();
        return this;
    }

    @Override
    protected void initializeContextState(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCExecutionContext context,
        @Nullable JDBCExecutionContext initFrom
    ) throws DBException {
        super.initializeContextState(monitor, context, initFrom);

        if (outputReader == null && checkSupportDbmsOutput(monitor, context)) {
            outputReader = new CubridOutputReader();
        }

        if (outputReader != null) {
            outputReader.enableDbmsOutput(monitor, context);
        }
    }

    public boolean getSupportMultiSchema() {
        return this.supportMultiSchema;
    }

    public void setSupportMultiSchema(@NotNull boolean supportMultiSchema) {
        this.supportMultiSchema = supportMultiSchema;
    }

    @NotNull
    public boolean isEOLVersion() {
        return isEOLVersion;
    }

    public void setEOLVersion(@NotNull boolean isEOLVersion) {
        this.isEOLVersion = isEOLVersion;
    }

    public boolean isShard() {
        return isShard;
    }

    public void setShard(boolean isShard) {
        this.isShard = isShard;
    }

    public void setShardType(String shardType) {
        this.shardType = shardType;
    }

    public void setShardVal(String shardVal) {
        this.shardVal = shardVal;
    }

    public String wrapShardQuery(String sql) {
        if (!isShard || hasShardHint(sql)) {
            return sql;
        }
        return getShardHint() + sql;
    }

    public StringBuilder wrapShardQuery(StringBuilder sql) {
        if (!isShard || hasShardHint(sql.toString())) {
            return sql;
        }
        return sql.insert(0, getShardHint());
    }

    public boolean hasShardHint(String sql) {
        Pattern idPattern = Pattern.compile(CubridConstants.REGEX_PATTERN_SHARD_ID, Pattern.CASE_INSENSITIVE | Pattern.MULTILINE);
        Pattern valPattern = Pattern.compile(CubridConstants.REGEX_PATTERN_SHARD_VAL, Pattern.CASE_INSENSITIVE | Pattern.MULTILINE);
        return idPattern.matcher(sql).find() || valPattern.matcher(sql).find();
    }
    private String getShardHint() {
        String hintKey = "SHARD ID".equalsIgnoreCase(shardType) ? "SHARD_ID" : "SHARD_VAL";
        return String.format("/*+ %s(%s) */ ", hintKey, shardVal);
    }

    public CubridShard getCubridShard() {
        return new CubridShard(this, shardType, shardVal);
    }

    public List<CubridShard> getCubridShards() {
        return Collections.singletonList(new CubridShard(this, shardType, shardVal));
    }

    @NotNull
    @Override
    public boolean splitProceduresAndFunctions() {
        return true;
    }

    @Nullable
    @Override
    public GenericSchema getSchema(String name) {
        return super.getSchema(name == null ? null : name.toUpperCase(Locale.ENGLISH));
    }

    private void setTracking(@NotNull DBRProgressMonitor monitor) throws DBException {
        DBPPreferenceStore store = DBWorkbench.getPlatform().getPreferenceStore();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, container, "set trace")) {
            try (JDBCStatement st = session.createStatement()) {
                if (store.getBoolean(CubridConstants.STATISTIC_TRACE))
                    st.execute(wrapShardQuery("SET TRACE ON"));
                if (!CommonUtils.isEmpty(store.getString(CubridConstants.STATISTIC)))
                    st.execute(wrapShardQuery("set @collect_exec_stats = 1"));
            }
        } catch (SQLException e) {
            throw new DBException("Can't set trace", e);
        }
    }

    public class CubridServerCache extends JDBCObjectCache<CubridDataSource, CubridServer> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(
                @NotNull JDBCSession session,
                @NotNull CubridDataSource container)
                throws SQLException {
            String sql = wrapShardQuery("select * from db_server");
            final JDBCPreparedStatement dbStat = session.prepareStatement(sql);
            return dbStat;
        }

        @Nullable
        @Override
        protected CubridServer fetchObject(
                @NotNull JDBCSession session,
                @NotNull CubridDataSource container,
                @NotNull JDBCResultSet dbResult)
                throws SQLException, DBException {
            return new CubridServer(container, dbResult);
        }
    }

    public class CubridPrivilageCache extends JDBCObjectCache<CubridDataSource, CubridPrivilage> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(
                @NotNull JDBCSession session,
                @NotNull CubridDataSource container)
                throws SQLException {
            String sql = wrapShardQuery("select * from db_user");
            final JDBCPreparedStatement dbStat = session.prepareStatement(sql);
            return dbStat;
        }

        @Nullable
        @Override
        protected CubridPrivilage fetchObject(
                @NotNull JDBCSession session,
                @NotNull CubridDataSource container,
                @NotNull JDBCResultSet dbResult)
                throws SQLException, DBException {
            String name = JDBCUtils.safeGetString(dbResult, "name");
            return new CubridPrivilage(container, name, dbResult);
        }
    }

    public boolean isSupportEnableDbms() {
        return getContainer().getPreferenceStore().getBoolean(CubridConstants.PREF_DBMS_OUTPUT);
    }

    public boolean isSupportDbmsOutputPlCsql() {
        return supportDbmsOutputPlCsql;
    }

    private boolean checkSupportDbmsOutput(
            @NotNull DBRProgressMonitor monitor,
            @NotNull DBCExecutionContext context)
            throws DBException {

        try (JDBCSession session =
                (JDBCSession)
                        context.openSession(
                                monitor, DBCExecutionPurpose.UTIL, "Read Database Version")) {
            readDatabaseServerVersion(session, session.getMetaData());
        } catch (SQLException e) {
            throw new DBException("Check Support DBMSOutput failed", e);
        }

        supportDbmsOutputPlCsql = isServerVersionAtLeast(11, 4);

        return supportDbmsOutputPlCsql;
    }

    private class CubridOutputReader implements DBCServerOutputReader {
        // The buffer size each session's DBMS_OUTPUT was enabled with (0: off), so that syncServerOutput only calls the
        // server when the setting changed
        private final Map<DBCExecutionContext, Integer> enabledBufferSize = Collections.synchronizedMap(new WeakHashMap<>());

        @Override
        public boolean isServerOutputEnabled() {
            return getContainer().getPreferenceStore().getBoolean(CubridConstants.PREF_DBMS_OUTPUT);
        }

        @Override
        public boolean isAsyncOutputReadSupported() {
            return false;
        }

        /**
         * The buffer size the setting asks for, 0 when the output is off.
         */
        private int getSettingBufferSize() {
            if (!isServerOutputEnabled()) {
                return 0;
            }
            return getContainer()
                    .getPreferenceStore()
                    .getInt(CubridConstants.PREF_DBMS_OUTPUT_BUFFER_SIZE);
        }

        /**
         * Enables DBMS_OUTPUT on a new session when the setting is on. A new session's output is off.
         */
        public void enableDbmsOutput(DBRProgressMonitor monitor, DBCExecutionContext context)
                throws DBCException {
            int bufferSize = getSettingBufferSize();
            if (bufferSize == 0) {
                enabledBufferSize.put(context, 0);
                return;
            }
            applyDbmsOutput(monitor, context, bufferSize);
        }

        /**
         * {@code ENABLE(bufferSize)}, or {@code DISABLE} (which also drops the unread lines) when the size is 0.
         */
        private void applyDbmsOutput(DBRProgressMonitor monitor, DBCExecutionContext context, int bufferSize)
                throws DBCException {
            try (JDBCSession session =
                    (JDBCSession)
                            context.openSession(
                                    monitor, DBCExecutionPurpose.UTIL, (bufferSize > 0 ? "Enable" : "Disable") + " DBMS output")) {
                try (CallableStatement cstmt = session.getOriginal().prepareCall(
                        bufferSize > 0 ? "CALL dbms_output.enable(?)" : "CALL dbms_output.disable()")) {
                    if (bufferSize > 0) {
                        cstmt.setInt(1, bufferSize);
                    }
                    cstmt.execute();
                }
            } catch (SQLException e) {
                throw new DBCException(e, context);
            }
            enabledBufferSize.put(context, bufferSize);
        }

        @Override
        public void syncServerOutput(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context) throws DBCException {
            int bufferSize = getSettingBufferSize();
            Integer enabled = enabledBufferSize.get(context);
            if (enabled == null || enabled != bufferSize) {
                applyDbmsOutput(monitor, context, bufferSize);
            }
        }

        @Override
        public void readServerOutput(
                @NotNull DBRProgressMonitor monitor,
                @NotNull DBCExecutionContext context,
                @Nullable DBCExecutionResult executionResult,
                @Nullable DBCStatement statement,
                @NotNull DBCOutputWriter output)
                throws DBCException {
            try (JDBCSession session =
                    (JDBCSession)
                            context.openSession(
                                    monitor, DBCExecutionPurpose.UTIL, "Read DBMS output")) {
                try (CallableStatement cstmt =
                        session.getOriginal().prepareCall("CALL dbms_output.get_line(?,?)")) {
                    cstmt.registerOutParameter(1, java.sql.Types.VARCHAR);
                    cstmt.registerOutParameter(2, java.sql.Types.INTEGER);

                    String line;
                    int status = 0;
                    while (status == 0) {
                        cstmt.execute();
                        status = cstmt.getInt(2);
                        if (status == 0) {
                            line = cstmt.getString(1);
                            output.println(null, line);
                        }
                    }

                } catch (SQLException e) {
                    throw new DBCException(e, context);
                }
            }
        }
    }
}
