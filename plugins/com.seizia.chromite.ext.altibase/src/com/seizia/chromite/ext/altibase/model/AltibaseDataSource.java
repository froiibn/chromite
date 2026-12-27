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
package com.seizia.chromite.ext.altibase.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.altibase.AltibaseConstants;
import com.seizia.chromite.ext.altibase.extension.AltibaseServerExtension;
import com.seizia.chromite.ext.altibase.extension.AltibaseServerExtensionRegistry;
import com.seizia.chromite.ext.altibase.extension.AltibaseServerExtensionState;
import com.seizia.chromite.ext.altibase.model.plan.AltibaseActualPlanProvider;
import com.seizia.chromite.ext.altibase.model.plan.AltibaseQueryPlanner;
import com.seizia.chromite.ext.altibase.model.session.AltibaseServerSessionManager;
import com.seizia.chromite.ext.generic.model.GenericDataSource;
import com.seizia.chromite.ext.generic.model.GenericSchema;
import com.seizia.chromite.ext.generic.model.GenericStructContainer;
import com.seizia.chromite.ext.generic.model.GenericSynonym;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPObjectStatisticsCollector;
import com.seizia.chromite.model.DBPObjectWithContributedProperties;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.admin.sessions.DBAServerSessionManager;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.exec.output.DBCOutputWriter;
import com.seizia.chromite.model.exec.output.DBCServerOutputReader;
import com.seizia.chromite.model.exec.plan.DBCQueryPlanner;
import com.seizia.chromite.model.impl.jdbc.JDBCExecutionContext;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectLookupCache;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCStructLookupCache;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLState;
import com.seizia.chromite.model.sql.exec.SQLActualPlanProvider;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.CommonUtils;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Altibase data source.
 *
 * 설계: 서버 출력(PRINT/PRINTLN)은 드라이버의 메시지 콜백이 데이터 원본의 버퍼({@code AltibaseOutputReader})에 모으고,
 * SQL 편집기가 문장마다 {@code readServerOutput}으로 읽어 비운다. 설정이 꺼져 있으면 콜백을 등록하지 않는다(읽는 쪽도 읽지 않아
 * 등록하면 버퍼가 연결이 열려 있는 동안 계속 커진다). 콜백은 세션마다 등록되므로, 세션을 연 뒤 설정이 바뀌면 쿼리 창이 다음 문장 전에
 * 부르는 {@code syncServerOutput}이 그 세션의 콜백을 등록하거나 지운다(드라이버의 {@code registerMessageCallback(null)}은 콜백을 지우고
 * 서버에 메시지를 보내지 말라고 알린다, {@code javap}로 확인).
 *
 * 변경 이력:
 * - 2026-11-07 서버 출력 설정이 꺼져 있으면 콜백을 등록하지 않고, 비어 있으면 빈 줄을 쓰지 않음
 *   (docs/chromite/swing-server-output.md)
 * - 2026-11-08 설정을 바꾸면 열린 세션에도 다음 문장부터 적용({@code syncServerOutput}, docs/chromite/swing-server-output.md)
 * - 2026-11-08 실제 계획 어댑터({@link AltibaseActualPlanProvider}, docs/chromite/swing-sql-editor-plus.md "실제 계획 토글을 Altibase·Oracle로")
 * - 2026-11-12 {@link #discoverErrorType}: 서버가 세션을 닫은 오류 4163(SQLState 08004)을 연결 끊김으로. 실행 중인 문장의 첫 오류라
 *   자동 복구도, 끊긴 세션 처리도 없었다(앱 변경 #75, docs/chromite/connection-lifecycle.md "끊긴 세션의 오류 분류")
 * - 2026-11-14 서버 출력 콜백 인터페이스를 클래스 이름(`<패키지>.jdbc.driver.AltibaseMessageCallback`)으로 찾지 않고 연결의
 *   {@code registerMessageCallback} 매개변수에서 얻음. 이름이 다른 Altibase 계열 드라이버(ShardSphere,
 *   {@code shardsphere.jdbc.driver.shardsphereMessageCallback})는 클래스를 찾지 못해 {@link #initializeContextState}가 예외를 던지고
 *   연결이 실패한다(서버 출력 기본값이 켜짐, 코드로 확인, 앱 변경 #113, docs/chromite/drivers.md "ShardSphere")
 * - 2026-11-14 {@link #getReplications}: 복제 카탈로그 표가 없는 서버(ShardSphere)는 복제가 없는 것이므로 "표 없음"(42S02, 0x31031) 하나만
 *   빈 목록으로 읽는다. Object Explorer의 Replications 폴더가 오류로 끝났다(앱 변경 #113)
 * - 2026-11-15 {@link #getDbName}: 드라이버 매개변수 query-get-active-db 대신 {@link AltibaseConstants#QUERY_GET_DB_NAME}. 그 매개변수는
 *   일반(generic) 실행 문맥이 기본 스키마 이름을 읽는 질의라 이제 로그인 사용자를 읽는다(앱 변경 #116, docs/chromite/altibase.md
 *   "세션의 기본 스키마")
 * - 2026-11-17 {@link #getReplication}: 이름으로 찾을 때도 {@link #getReplications}처럼 복제 카탈로그가 없는 서버(ShardSphere)는 "복제
 *   없음"으로 답한다. Object Explorer 밖에서 이름을 찾는 {@link #getChild}가 표 없음 오류를 냈다. {@link #hasDbmsMetadataSubprogram}:
 *   연결한 서버의 DBMS_METADATA에 있는 서브프로그램을 연결마다 한 번 읽는다(메타 모델은 연결 사이에 공유되므로 여기에 둔다,
 *   앱 변경 #139, docs/chromite/altibase.md "ShardSphere에서 다른 문장")
 * - 2026-11-17 서버 확장({@link AltibaseServerExtension}): 연결이 쓸 수 있게 된 뒤 {@link #initialize}에서 한 번 감지해 이 인스턴스에 두고
 *   (메타 모델은 연결 사이에 공유되므로), 새로 고침에서 다시 감지한다. {@link #getAdapter}는 감지된 확장에 먼저 묻고,
 *   {@link #getExtensionObjects}는 System Info 아래 트리 자리에 확장의 객체를 낸다. 확장이 없으면 질의를 하나도 더 하지 않는다
 *   (앱 변경 #139, docs/chromite/altibase.md "서버 확장", docs/chromite/shardsphere.md)
 * - 2026-11-17 감지한 확장의 방언 기여(문법 낱말, 함수, 문장 접두어)를 이 데이터 원본의 방언 객체에 넘김
 *   ({@link AltibaseSQLDialect#applyServerExtensions}, 앱 변경 #139 작업 6a)
 * - 2026-11-17 복제 문장을 연결의 복제 카탈로그({@link #getReplicationCatalog()})에서 받음: 기본은 Altibase 카탈로그(문장은 전과 같음),
 *   감지된 서버 확장이 다른 카탈로그를 주면 그것(앱 변경 #139 작업 4·5, docs/chromite/altibase.md "복제 카탈로그")
 * - 2026-11-17 {@link #getServerInfo}: System Info > 서버 정보 폴더(버전, 시작, 아카이브 로그, 백업, {@link AltibaseServerInfoItem})
 *   (앱 변경 #139 작업 8, docs/chromite/altibase.md "개요 차트와 서버 정보")
 * - 2026-11-17 {@link #getExtensionProperties}: 감지된 확장이 이 연결의 객체에 더하는 읽기 전용 속성(속성 보기). 작업 목록은 연결의
 *   {@code SYS_JOBS_}에 소유자·종류·실패 횟수 열이 있을 때만 그 열과 소유자 이름을 읽는다({@link JobCache}, 앱 변경 #139 수정 5·6,
 *   docs/chromite/altibase.md "작업", "기존 객체의 추가 속성")
 * - 2026-11-21 {@link JobCache}를 열어 작업 관리자가 새 작업의 행을 같은 질의로 읽음(앱 변경 #154, docs/chromite/altibase.md "작업 만들기·바꾸기·삭제")
 * - 2026-11-21 {@link #getSchemaExtensionObjects}: 감지된 확장이 스키마마다 내는 트리 객체(스키마 아래 트리 자리, 앱 변경 #153,
 *   docs/chromite/altibase.md "서버 확장")
 * - 2026-11-22 {@link #getSchemaExtensionChildren}: 감지된 확장이 스키마의 개체 목록에 더하는 객체, 스키마를 새로 고친 알림
 *   ({@link #schemaRefreshed})(앱 변경 #163, docs/chromite/altibase.md "서버 확장")
 * - 2026-12-21 DBMS 출력 콜백을 등록하지 못한 오류를 메시지만이 아니라 예외와 함께 로그에 남김: 리플렉션 호출의 오류는 메시지가 없어
 *   로그에 "null"만 남았다
 *   (결함 632, docs/chromite/model-fixes.md "Altibase 계열의 빈 계획 글과 들여쓰기")
 * - 2026-12-27 {@link #discoverErrorType}: 고유 키 위반을 오류 번호로 앎 (작업 915,
 *   docs/chromite/swing-data-transfer.md "고유 키를 어기는 행만 건너뛰기")
 */
public class AltibaseDataSource extends GenericDataSource implements DBPObjectStatisticsCollector {

    private static final Log log = Log.getLog(AltibaseDataSource.class);

    final TablespaceCache tablespaceCache = new TablespaceCache();
    final UserCache userCache = new UserCache();
    final RoleCache roleCache = new RoleCache();
    final ReplicationCache replCache;
    final JobCache jobCache;
    final DbLinkCache dbLinkCache;
    final MemoryModuleCache memoryModuleCache;
    
    private boolean hasStatistics;

    private GenericSchema publicSchema;
    private boolean isPasswordExpireWarningShown;
    private AltibaseOutputReader outputReader;

    private String dbName;

    private int lobCacheThreshold;

    // The subprograms of this server's DBMS_METADATA, read on first use (null: not read yet)
    @Nullable
    private volatile Set<String> dbmsMetadataSubprograms;

    // The server extensions that apply to this connection's server, detected in initialize. Null until then: the
    // superclass constructor opens the connection and asks getAdapter before field initializers of this class run.
    @Nullable
    private volatile List<AltibaseServerExtensionState> serverExtensions;

    public AltibaseDataSource(DBRProgressMonitor monitor, DBPDataSourceContainer container, AltibaseMetaModel metaModel)
            throws DBException {
        super(monitor, container, metaModel, new AltibaseSQLDialect());

        replCache = new ReplicationCache(this);
        jobCache = new JobCache();
        dbLinkCache = new DbLinkCache();
        memoryModuleCache = new MemoryModuleCache();
    }

    @Override
    public void initialize(@NotNull DBRProgressMonitor monitor) throws DBException {
        super.initialize(monitor);
        loadLobThreshold(monitor);

        // PublicSchema is for global objects such as public synonym.
        publicSchema = new GenericSchema(this, null, AltibaseConstants.USER_PUBLIC);
        publicSchema.setVirtual(true);

        serverExtensions = detectServerExtensions(monitor);
        // This data source's own dialect object: the words and the statement prefix do not reach other connections
        if (getSQLDialect() instanceof AltibaseSQLDialect dialect) {
            dialect.applyServerExtensions(serverExtensions);
        }
    }

    /**
     * Asks every installed server extension whether it applies to this server. Without an installed extension no session
     * is opened; a failing extension is "not present" and never fails the connect.
     */
    @NotNull
    private List<AltibaseServerExtensionState> detectServerExtensions(@NotNull DBRProgressMonitor monitor) {
        List<AltibaseServerExtension> extensions = AltibaseServerExtensionRegistry.getInstance().getExtensions();
        if (extensions.isEmpty()) {
            return List.of();
        }
        List<AltibaseServerExtensionState> detected = new ArrayList<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Detect server extensions")) {
            for (AltibaseServerExtension extension : extensions) {
                try {
                    AltibaseServerExtensionState state = extension.detect(session, this);
                    if (state != null) {
                        detected.add(state);
                    }
                } catch (RuntimeException | LinkageError e) {
                    log.debug("Server extension " + extension.getClass().getName() + " failed to detect its server", e);
                }
            }
        } catch (DBException | RuntimeException e) {
            log.debug("Can't open a session to detect server extensions", e);
        }
        return List.copyOf(detected);
    }

    /**
     * Objects of the detected server extensions, shown under System Info (tree host {@code serverExtension} in
     * {@code plugin.xml}). Read from this connection's detection, no query.
     */
    @NotNull
    public Collection<DBSObject> getExtensionObjects() {
        List<AltibaseServerExtensionState> extensions = serverExtensions;
        List<DBSObject> objects = new ArrayList<>();
        if (extensions != null) {
            for (AltibaseServerExtensionState extension : extensions) {
                objects.addAll(extension.getTreeObjects());
            }
        }
        return objects;
    }

    /**
     * Objects of the detected server extensions under one schema (tree host {@code schemaExtension} in {@code plugin.xml}).
     * Without a detected extension: empty, no query.
     */
    @NotNull
    public Collection<DBSObject> getSchemaExtensionObjects(@NotNull AltibaseSchema schema) {
        List<AltibaseServerExtensionState> extensions = serverExtensions;
        List<DBSObject> objects = new ArrayList<>();
        if (extensions != null) {
            for (AltibaseServerExtensionState extension : extensions) {
                objects.addAll(extension.getSchemaTreeObjects(schema));
            }
        }
        return objects;
    }

    /**
     * Objects of the detected server extensions that the schema's object list adds to its tables and synonyms
     * ({@link AltibaseServerExtensionState#getSchemaObjects}). Without a detected extension: empty, no query.
     */
    @NotNull
    public List<DBSObject> getSchemaExtensionChildren(
        @NotNull DBRProgressMonitor monitor,
        @NotNull AltibaseSchema schema
    ) throws DBException {
        List<AltibaseServerExtensionState> extensions = serverExtensions;
        if (extensions == null || extensions.isEmpty()) {
            return List.of();
        }
        List<DBSObject> objects = new ArrayList<>();
        for (AltibaseServerExtensionState extension : extensions) {
            objects.addAll(extension.getSchemaObjects(monitor, schema));
        }
        return objects;
    }

    /**
     * Tells the detected server extensions that a schema was refreshed ({@link AltibaseServerExtensionState#schemaRefreshed}).
     */
    void schemaRefreshed(@NotNull AltibaseSchema schema) {
        List<AltibaseServerExtensionState> extensions = serverExtensions;
        if (extensions != null) {
            for (AltibaseServerExtensionState extension : extensions) {
                extension.schemaRefreshed(schema);
            }
        }
    }

    /**
     * The read-only properties the detected server extensions add to an object of this connection, in extension order
     * (the property view of the object). Without a detected extension: empty, no query.
     */
    @NotNull
    public List<DBPObjectWithContributedProperties.ContributedProperty> getExtensionProperties(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSObject object
    ) throws DBException {
        List<AltibaseServerExtensionState> extensions = serverExtensions;
        if (extensions == null || extensions.isEmpty()) {
            return List.of();
        }
        List<DBPObjectWithContributedProperties.ContributedProperty> properties = new ArrayList<>();
        for (AltibaseServerExtensionState extension : extensions) {
            properties.addAll(extension.getObjectProperties(monitor, object));
        }
        return properties;
    }

    @Override
    protected void initializeContextState(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCExecutionContext context,
        @Nullable JDBCExecutionContext initFrom
    ) throws DBException {

        super.initializeContextState(monitor, context, initFrom);

        // Enable DBMS output
        if (outputReader == null) {
            outputReader = new AltibaseOutputReader();
        }

        outputReader.enableServerOutput(
            monitor,
            context,
            outputReader.isServerOutputEnabled());
    }

    @NotNull
    public AltibaseMetaModel getMetaModel() {
        return (AltibaseMetaModel) super.getMetaModel();
    }

    @Override
    public boolean isOmitCatalog() {
        return true;
    }

    /**
     * Get database name.
     */
    public String getDbName(JDBCSession session) throws DBException {
        if (dbName == null) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(AltibaseConstants.QUERY_GET_DB_NAME)) {
                try (JDBCResultSet resultSet = dbStat.executeQuery()) {
                    resultSet.next();
                    dbName = JDBCUtils.safeGetStringTrimmed(resultSet, 1);
                }
            } catch (SQLException e) {
                throw new DBDatabaseException(e, this);
            }
        }

        return dbName;
    }

    /**
     * Whether the server's DBMS_METADATA package has the subprogram. The package differs between the servers of this
     * family (ShardSphere 5.1 has no GET_DEPENDENT_DDL and no SET_TRANSFORM_PARAM), so callers ask before they call.
     * Read once per connection; if it cannot be read, the answer is false and it is read again next time.
     */
    public boolean hasDbmsMetadataSubprogram(@NotNull JDBCSession session, @NotNull String subprogram) {
        Set<String> names = dbmsMetadataSubprograms;
        if (names == null) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(AltibaseConstants.QUERY_DBMS_METADATA_SUBPROGRAMS);
                 JDBCResultSet dbResult = dbStat.executeQuery()) {
                names = new HashSet<>();
                while (dbResult.next()) {
                    names.add(dbResult.getString(1));
                }
                dbmsMetadataSubprograms = names;
            } catch (SQLException e) {
                log.warn("Can't read the subprograms of DBMS_METADATA", e);
                return false;
            }
        }
        return names.contains(subprogram);
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        super.refreshObject(monitor);

        this.tablespaceCache.clearCache();
        this.userCache.clearCache();
        this.roleCache.clearCache();
        this.replCache.clearCache();
        this.jobCache.clearCache();
        this.dbLinkCache.clearCache();
        this.dbmsMetadataSubprograms = null;
        // Detected again by initialize below
        this.serverExtensions = null;

        hasStatistics = false;

        this.initialize(monitor);

        return this;
    }

    @Nullable
    @Override
    public DBSObject getChild(@NotNull DBRProgressMonitor monitor, @NotNull String childName) throws DBException {
        DBSObject child = super.getChild(monitor, childName);

        // If it's unable to find the target object in schema, then need to find it from non-schema objects
        if (child == null) {
            child = this.getReplication(monitor, childName);
        }

        return child;
    }

    @Nullable
    @Override
    public <T> T getAdapter(@NotNull Class<T> adapter) {
        List<AltibaseServerExtensionState> extensions = serverExtensions;
        if (extensions != null) {
            for (AltibaseServerExtensionState extension : extensions) {
                T extensionAdapter = extension.getAdapter(adapter);
                if (extensionAdapter != null) {
                    return extensionAdapter;
                }
            }
        }
        if (adapter == DBCServerOutputReader.class) {
            return adapter.cast(outputReader);
        } else if (adapter == DBCQueryPlanner.class) {
            return adapter.cast(new AltibaseQueryPlanner(this));
        } else if (adapter == SQLActualPlanProvider.class) {
            return adapter.cast(new AltibaseActualPlanProvider(this));
        } else if (adapter == DBAServerSessionManager.class) {
            return adapter.cast(new AltibaseServerSessionManager(this));
        }

        return super.getAdapter(adapter);
    }

    @NotNull
    @Override
    public ErrorType discoverErrorType(@NotNull Throwable error) {
        if (JDBCUtils.matchesSQLException(error, e -> e.getErrorCode() == AltibaseConstants.EC_SESSION_CLOSED)) {
            // The session is gone: the driver reports 08S01 (communication link failure) only from the next statement on
            return ErrorType.CONNECTION_LOST;
        }
        if (JDBCUtils.matchesSQLException(error, e -> e.getErrorCode() == AltibaseConstants.EC_UNIQUE_VIOLATION)) {
            return ErrorType.UNIQUE_KEY_VIOLATION;
        }
        return super.discoverErrorType(error);
    }

    @Override
    protected Connection openConnection(
            @NotNull DBRProgressMonitor monitor, 
            @Nullable JDBCExecutionContext context, 
            @NotNull String purpose) throws DBCException {
        try {
            Connection connection = super.openConnection(monitor, context, purpose);
            try {
                for (SQLWarning warninig = connection.getWarnings();
                    warninig != null && !isPasswordExpireWarningShown;
                    warninig = warninig.getNextWarning()
                ) {
                    if (checkForPasswordWillExpireWarning(warninig)) {
                        isPasswordExpireWarningShown = true;
                    }
                }
            } catch (SQLException e) {
                log.debug("Can't get connection warnings", e);
            }
            return connection;
        } catch (DBCException e) {
            throw e;
        }
    }

    private boolean checkForPasswordWillExpireWarning(@NotNull SQLWarning warning) {
        if ((warning != null) && (warning.getErrorCode() == AltibaseConstants.EC_PASSWORD_WILL_EXPIRE)) {
            DBWorkbench.getPlatformUI().showWarningMessageBox(
                    AltibaseConstants.SQL_WARNING_TITILE,
                    warning.getMessage() + 
                    AltibaseConstants.NEW_LINE + 
                    AltibaseConstants.PASSWORD_WILL_EXPIRE_WARN_DESCRIPTION);

            return true;
        }
        return false;
    }

    @NotNull
    @Override
    public AltibaseDataSource getDataSource() {
        return this;
    }

    @Override
    public boolean splitProceduresAndFunctions() {
        return true;
    }

    @NotNull
    @Override
    public Class<? extends DBSObject> getPrimaryChildType(@Nullable DBRProgressMonitor monitor) throws DBException {
        return AltibaseSchema.class;
    }

    /*
     * Altibase metadata does not provide information about the target synonym's original object type.
     */
    public DBSObject findSynonymTargetObject(DBRProgressMonitor monitor, @Nullable String refSchemaName, @NotNull String refObjName)
            throws DBException {
        DBSObject refObj = null;
        AltibaseSchema refSchema = (AltibaseSchema) this.getSchema(refSchemaName);

        if (refSchema != null) {
            // No object type from database metadata, so need to find it one by one.
            if (refObj == null) {
                refObj = refSchema.getTable(monitor, refObjName);
            } 
            if (refObj == null) {
                refObj = refSchema.getSequence(monitor, refObjName);
            }
            if (refObj == null) {
                refObj = refSchema.getSynonym(monitor, refObjName);
            }
            if (refObj == null) {
                refObj = refSchema.getProcedureByName(monitor, refObjName);
            }
            if (refObj == null) {
                refObj = refSchema.getPackage(monitor, refObjName);
            }
            if (refObj == null) {
                refObj = refSchema.getIndex(monitor, refObjName);
            }
            if (refObj == null) {
                refObj = refSchema.getTableTrigger(monitor, refObjName);
            }
        } else {
            /*
             *  Though Public synonym does not have its own schema, but SYSTEM_.SYS_SYONYMS_.OBJECT_OWNER_NAME returns 
             *  the object creator as owner like Oracle.
             *  So, first look for it in the owner's private schema, and if it is not found, then try to find it at public schema.
             *  If found, judge it as a public schema.
             */
            if (refObj == null) {
                refObj = publicSchema.getSynonym(monitor, refObjName);
                if (refObj != null) {
                    ((AltibaseSynonym) refObj).setPublicSynonym();
                }
            }
        }

        return refObj;
    }

    /**
     * Returns public synonym as a collection.
     */
    public Collection<? extends GenericSynonym> getPublicSynonyms(DBRProgressMonitor monitor) throws DBException {
        return publicSchema.getSynonyms(monitor);
    }

    ///////////////////////////////////////////////
    // Tablespace

    /**
     * Get tablespace colection
     */
    @Association
    public Collection<AltibaseTablespace> getTablespaces(DBRProgressMonitor monitor) throws DBException {
        return tablespaceCache.getAllObjects(monitor, this);
    }

    /**
     * Get tablespace cache
     */
    public TablespaceCache getTablespaceCache() {
        return tablespaceCache;
    }

    static class TablespaceCache extends JDBCObjectCache<AltibaseDataSource, AltibaseTablespace> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(
                @NotNull JDBCSession session, @NotNull AltibaseDataSource owner) throws SQLException {
            return session.prepareStatement("SELECT * FROM V$TABLESPACES ORDER BY NAME ASC");
        }

        @Override
        protected AltibaseTablespace fetchObject(
                @NotNull JDBCSession session, 
                @NotNull AltibaseDataSource owner, 
                @NotNull JDBCResultSet resultSet) throws SQLException, DBException {
            return new AltibaseTablespace(owner, resultSet);
        }
    }

    /**
     * Get User cache
     */
    static class UserCache extends JDBCObjectCache<AltibaseDataSource, AltibaseUser> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, 
                @NotNull AltibaseDataSource owner) throws SQLException {
            return session.prepareStatement(
                "SELECT u.*, tbs1.name AS default_tbs_name, tbs2.name AS temp_tbs_name "
                + "FROM SYSTEM_.SYS_USERS_ u, V$TABLESPACES tbs1, V$TABLESPACES tbs2 "
                + "WHERE u.user_type = 'U' AND u.DEFAULT_TBS_ID = tbs1.id AND u.TEMP_TBS_ID = tbs2.id "
                + "ORDER BY user_name");
        }

        @Override
        protected AltibaseUser fetchObject(@NotNull JDBCSession session, @NotNull AltibaseDataSource owner, 
                @NotNull JDBCResultSet resultSet) throws SQLException, DBException {
            return new AltibaseUser(owner, resultSet);
        }
    }

    /**
     * Returns Altibase users. 
     */
    @Association
    public Collection<AltibaseUser> getUsers(DBRProgressMonitor monitor) throws DBException {
        return userCache.getAllObjects(monitor, this);
    }

    /**
     * Returns a specific Altibase user. 
     */
    @Association
    public AltibaseUser getUser(DBRProgressMonitor monitor, String name) throws DBException {
        return userCache.getObject(monitor, this, name);
    }

    /**
     * Altibase Roles
     */
    static class RoleCache extends JDBCObjectCache<AltibaseDataSource, AltibaseRole> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, 
                @NotNull AltibaseDataSource owner) throws SQLException {
            return session.prepareStatement(
                "SELECT * "
                + " FROM SYSTEM_.SYS_USERS_ u "
                + " WHERE u.user_type = 'R' AND u.user_name <> 'PUBLIC'"
                + " ORDER BY user_name");
        }

        @Override
        protected AltibaseRole fetchObject(@NotNull JDBCSession session, @NotNull AltibaseDataSource owner, 
                @NotNull JDBCResultSet resultSet) throws SQLException, DBException {
            return new AltibaseRole(owner, resultSet);
        }
    }

    /**
     * Returns Altibase roles 
     */
    @Association
    public Collection<AltibaseRole> getRoles(DBRProgressMonitor monitor) throws DBException {
        return roleCache.getAllObjects(monitor, this);
    }

    /**
     * Returns a specific Altibase role.
     */
    @Association
    public AltibaseRole getRole(DBRProgressMonitor monitor, String name) throws DBException {
        return roleCache.getObject(monitor, this, name);
    }

    /**
     * Returns Altibase grantee. 
     */
    public AltibaseGrantee getGrantee(DBRProgressMonitor monitor, String name) throws DBException {
        AltibaseUser user = userCache.getObject(monitor, this, name);
        if (user != null) {
            return user;
        }
        return roleCache.getObject(monitor, this, name);
    }


    ///////////////////////////////////////////////
    // Replications
    static class ReplicationCache extends JDBCStructLookupCache<GenericStructContainer, AltibaseReplication, AltibaseReplicationItem> {

        final AltibaseDataSource dataSource;

        protected ReplicationCache(AltibaseDataSource dataSource) {
            super("Replication");
            this.dataSource = dataSource;
            setListOrderComparator(DBUtils.<AltibaseReplication>nameComparatorIgnoreCase());
        }

        public AltibaseDataSource getDataSource() {
            return dataSource;
        }

        @NotNull
        @Override
        public JDBCStatement prepareLookupStatement(@NotNull JDBCSession session, @NotNull GenericStructContainer owner, 
                @Nullable AltibaseReplication object, @Nullable String objectName) throws SQLException {
            String replName = (object != null) ? object.getName() : objectName;
            final JDBCPreparedStatement dbStat = session.prepareStatement(
                    dataSource.getReplicationCatalog().getListQuery(CommonUtils.isNotEmpty(replName)));

            if (CommonUtils.isNotEmpty(replName)) {
                dbStat.setString(1, replName);
            }
            return dbStat;
        }

        @Nullable
        @Override
        protected AltibaseReplication fetchObject(@NotNull JDBCSession session, @NotNull GenericStructContainer owner, 
                @NotNull JDBCResultSet dbResult) throws SQLException, DBException {
            return new AltibaseReplication(owner, dbResult);
        }

        @Override
        protected JDBCStatement prepareChildrenStatement(@NotNull JDBCSession session, @NotNull GenericStructContainer owner, 
                @NotNull AltibaseReplication forTable) throws SQLException {
            // The catalog the replication was read from
            final JDBCPreparedStatement dbStat = session.prepareStatement(forTable.getReplicationCatalog().getItemsQuery());
            dbStat.setString(1, forTable.getName());
            return dbStat;
        }

        @Override
        protected AltibaseReplicationItem fetchChild(@NotNull JDBCSession session, @NotNull GenericStructContainer owner, 
                @NotNull AltibaseReplication replication, @NotNull JDBCResultSet dbResult) throws SQLException, DBException {
            return new AltibaseReplicationItem(replication, dbResult);
        }
    }

    /**
     * Get Replication Cache
     */

    public ReplicationCache getReplicationCache() {
        return replCache;
    }

    /**
     * The replication catalog of this connection's server: the one a detected server extension supplies, otherwise the
     * Altibase catalog. Read from this connection's detection, no query.
     */
    @NotNull
    public AltibaseReplicationCatalog getReplicationCatalog() {
        List<AltibaseServerExtensionState> extensions = serverExtensions;
        if (extensions != null) {
            for (AltibaseServerExtensionState extension : extensions) {
                AltibaseReplicationCatalog catalog = extension.getReplicationCatalog();
                if (catalog != null) {
                    return catalog;
                }
            }
        }
        return AltibaseDefaultReplicationCatalog.INSTANCE;
    }

    /**
     * Return all cached replications. A server without the tables of its replication catalog (SYSTEM_.SYS_REPLICATIONS_
     * is not there and no server extension supplies the server's own catalog) has no replications: that one error is an
     * empty list, every other error is reported.
     */
    @Association
    public Collection<AltibaseReplication> getReplications(DBRProgressMonitor monitor) throws DBException {
        try {
            return replCache.getAllObjects(monitor, this);
        } catch (DBException e) {
            if (isReplicationCatalogMissing(e)) {
                return Collections.emptyList();
            }
            throw e;
        }
    }

    /**
     * Return a specific cached replication, or null. Without the replication catalog (as in {@link #getReplications})
     * there is no replication of that name.
     */
    @Nullable
    @Association
    public AltibaseReplication getReplication(DBRProgressMonitor monitor, String name) throws DBException {
        try {
            return replCache.getObject(monitor, this, name);
        } catch (DBException e) {
            if (isReplicationCatalogMissing(e)) {
                return null;
            }
            throw e;
        }
    }

    /**
     * The replication catalog query failed with "table not found" (42S02, 0x31031): the server has no replication catalog.
     */
    private static boolean isReplicationCatalogMissing(@NotNull DBException e) {
        if (JDBCUtils.matchesSQLException(e, ex -> ex.getErrorCode() == AltibaseConstants.EC_TABLE_NOT_FOUND
            || SQLState.SQL_42S02.getCode().equals(ex.getSQLState()))) {
            log.debug("No replication catalog on this server: " + e.getMessage());
            return true;
        }
        return false;
    }

    ///////////////////////////////////////////////
    // Jobs
    

    public JobCache getJobCache() {
        return jobCache;
    }

    /**
     * The jobs. Whether the connection's SYS_JOBS_ has the owner, type and fail count columns (ShardSphere 5.1.9 has
     * them, Altibase 7.3 has not) is read from the catalog once per connection, with the first list; then the owner's
     * name is joined in. A refresh of the connection clears it with the cache.
     */
    public static class JobCache extends JDBCObjectLookupCache<GenericStructContainer, AltibaseJob> {
        
        // The owner's name joined from SYS_USERS_
        static final String COLUMN_JOB_USER_NAME = "JOB_USER_NAME";

        private static final String QUERY_EXTENDED_COLUMNS = "SELECT COUNT(*) FROM SYSTEM_.SYS_COLUMNS_ C, SYSTEM_.SYS_TABLES_ T,"
            + " SYSTEM_.SYS_USERS_ U WHERE C.TABLE_ID = T.TABLE_ID AND T.USER_ID = U.USER_ID AND U.USER_NAME = 'SYSTEM_'"
            + " AND T.TABLE_NAME = 'SYS_JOBS_' AND C.COLUMN_NAME IN ('JOB_USER_ID', 'JOB_TYPE', 'FAIL_COUNT')";

        // Null until read on this connection
        @Nullable
        private volatile Boolean extendedColumns;

        @Override
        protected AltibaseJob fetchObject(@NotNull JDBCSession session, @NotNull GenericStructContainer owner,
                                          @NotNull JDBCResultSet dbResult) throws SQLException, DBException {
            return new AltibaseJob(owner, dbResult, Boolean.TRUE.equals(extendedColumns));
        }

        @Override
        public void clearCache() {
            extendedColumns = null;
            super.clearCache();
        }

        boolean hasExtendedColumns(@NotNull JDBCSession session) throws SQLException {
            Boolean result = extendedColumns;
            if (result == null) {
                try (JDBCPreparedStatement dbStat = session.prepareStatement(QUERY_EXTENDED_COLUMNS);
                     JDBCResultSet dbResult = dbStat.executeQuery()) {
                    result = dbResult.next() && dbResult.getInt(1) == 3;
                }
                extendedColumns = result;
            }
            return result;
        }

        @Override
        public JDBCStatement prepareLookupStatement(JDBCSession session, GenericStructContainer owner,
                AltibaseJob object, String objectName) throws SQLException {
            boolean isNullObject = object == null && objectName == null;
            final JDBCPreparedStatement dbStat = session.prepareStatement(
                    (hasExtendedColumns(session)
                        ? "SELECT s.*, u.user_name AS " + COLUMN_JOB_USER_NAME + " FROM system_.sys_jobs_ s"
                            + " LEFT OUTER JOIN system_.sys_users_ u ON u.user_id = s.job_user_id "
                        : "SELECT * FROM system_.sys_jobs_ s ")
                    + (isNullObject ? "" : "  WHERE s.job_name = ?")
                    + " ORDER BY job_name ASC");
            
            if (!isNullObject) {
                dbStat.setString(1, object != null ? object.getName() : objectName);
            }
            
            return dbStat;
        }
    }

    @Association
    public Collection<AltibaseJob> getJobs(@NotNull DBRProgressMonitor monitor) throws DBException {
        return jobCache.getAllObjects(monitor, this);
    }

    ///////////////////////////////////////////////
    // Modules

    @Association
    public Collection<AltibaseMemoryModule> getMemoryModules(DBRProgressMonitor monitor) throws DBException {
        return memoryModuleCache.getAllObjects(monitor, this);
    }

    public MemoryModuleCache getModuleCache() {
        return memoryModuleCache;
    }

    static class MemoryModuleCache extends JDBCObjectCache<GenericStructContainer, AltibaseMemoryModule> {

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, 
                @NotNull GenericStructContainer owner) throws SQLException {
            return session.prepareStatement("SELECT * FROM v$memstat ORDER BY max_total_size DESC");
        }

        @Override
        protected AltibaseMemoryModule fetchObject(@NotNull JDBCSession session, 
                @NotNull GenericStructContainer owner, @NotNull JDBCResultSet dbResult) throws SQLException, DBException {
            return new AltibaseMemoryModule(owner, dbResult);
        }
    }

    @Association
    public Collection<AltibaseMemoryModule> getModules(@NotNull DBRProgressMonitor monitor) throws DBException {
        return memoryModuleCache.getAllObjects(monitor, this);
    }

    ///////////////////////////////////////////////
    // Public DB Links
    
    public DbLinkCache getDbLinkCache() {
        return dbLinkCache;
    }
    
    static class DbLinkCache extends JDBCObjectLookupCache<GenericStructContainer, AltibaseDbLink> {

        @Override
        protected AltibaseDbLink fetchObject(@NotNull JDBCSession session, @NotNull GenericStructContainer owner,
                                             @NotNull JDBCResultSet dbResult) throws SQLException, DBException {
            return new AltibaseDbLink(owner, dbResult);
        }

        @Override
        public JDBCStatement prepareLookupStatement(JDBCSession session, GenericStructContainer owner,
                AltibaseDbLink object, String objectName) throws SQLException {
            boolean isNullObject = object == null && objectName == null;
            final JDBCPreparedStatement dbStat = session.prepareStatement(
                    "SELECT null as USER_NAME, l.* FROM system_.sys_database_links_ l"
                    + " WHERE user_mode = 0"
                    + (isNullObject ? "" : " AND l.link_name = ?")
                    + " ORDER BY link_name ASC");
            
            if (!isNullObject) {
                dbStat.setString(1, object != null ? object.getName() : objectName);
            }
            
            return dbStat;
        }
    }
    
    @Association
    public Collection<AltibaseDbLink> getPublicDbLinks(@NotNull DBRProgressMonitor monitor) throws DBException {
        return dbLinkCache.getAllObjects(monitor, this);
    }

    ///////////////////////////////////////////////
    // Statistics

    @Override
    public boolean isStatisticsCollected() {
        return hasStatistics;
    }

    void resetStatistics() {
        hasStatistics = false;
    }

    @Override
    public void collectObjectStatistics(@NotNull DBRProgressMonitor monitor, boolean totalSizeOnly, boolean forceRefresh) throws DBException {
        if (hasStatistics && !forceRefresh) {
            return;
        }

        try {
            for (AltibaseTablespace tbs : tablespaceCache.getAllObjects(monitor, AltibaseDataSource.this)) {
                AltibaseTablespace tablespace = tablespaceCache.getObject(monitor, AltibaseDataSource.this, tbs.getName());
                if (tablespace != null) {
                    tablespace.loadSizes(monitor);
                }
            }
        } catch (DBException e) {
            throw new DBDatabaseException("Can't read tablespace statistics", e, getDataSource());
        } finally {
            hasStatistics = true;
        }
    }

    ///////////////////////////////////////////////
    // Altibase Properties
    @NotNull
    public List<AltibaseProperty> getProperties(DBRProgressMonitor monitor)
            throws DBException {
        return loadPropertyList(monitor);
    }

    @NotNull
    private List<AltibaseProperty> loadPropertyList(@NotNull DBRProgressMonitor monitor) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load properties")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement("SELECT * FROM V$PROPERTY ORDER BY NAME ASC")) {
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    List<AltibaseProperty> propertyList = new ArrayList<>();
                    while (dbResult.next()) {
                        AltibaseProperty parameter = new AltibaseProperty(this, dbResult);
                        propertyList.add(parameter);
                    }
                    return propertyList;
                }
            }
        } catch (SQLException ex) {
            throw new DBException("Failed to load database properties", ex);
        }
    }
    
    /**
     * Server facts of the System Info > Server Information folder, read again each time the folder is read.
     */
    @NotNull
    public List<AltibaseServerInfoItem> getServerInfo(@NotNull DBRProgressMonitor monitor) throws DBException {
        return AltibaseServerInfoItem.read(monitor, this);
    }

    ///////////////////////////////////////////////
    // DBMS Procedure Output
    private class AltibaseOutputReader implements DBCServerOutputReader {

        private StringBuilder callBackMsg = new StringBuilder();
        // Whether each session has the PRINT callback, so that syncServerOutput only calls the driver when the setting changed
        private final Map<DBCExecutionContext, Boolean> callbackRegistered = Collections.synchronizedMap(new WeakHashMap<>());

        @Override
        public boolean isServerOutputEnabled() {
            return getContainer().getPreferenceStore().getBoolean(AltibaseConstants.PREF_DBMS_OUTPUT);
        }

        @Override
        public boolean isAsyncOutputReadSupported() {
            return false;
        }

        /**
         * Registers the PRINT callback on the session, or removes it ({@code null}): without a callback the driver drops PRINT
         * output and tells the server to stop sending it; with one it is kept in callBackMsg until it is read.
         */
        public void enableServerOutput(
                DBRProgressMonitor monitor,
                DBCExecutionContext context,
                boolean enable) throws DBCException {
            if (!enable) {
                // Output nobody reads any more: the buffer is per data source and the setting is per connection
                callBackMsg.setLength(0);
                if (!Boolean.TRUE.equals(callbackRegistered.get(context))) {
                    // A new session has no callback
                    callbackRegistered.put(context, false);
                    return;
                }
            }

            Connection conn = null;
            ClassLoader classLoader = null;
            Class<?> class4MsgCallback = null;
            Object instance4Callback = null;
            Method method2RegisterCallback = null;

            try (JDBCSession session = (JDBCSession) context.openSession(monitor, 
                    DBCExecutionPurpose.UTIL, (enable ? "Enable" : "Disable") + " DBMS output")) {

                conn = session.getOriginal();
                classLoader = conn.getClass().getClassLoader();
                if (classLoader == null) {
                    throw new SecurityException("Failed to load ClassLoader");
                }

                // The callback interface is the parameter of the connection's own registration method, not a class
                // name built from "Altibase": the package and class names differ between Altibase.jar, Altibasex_x.jar
                // and Altibase-derived drivers (shardsphere.jdbc.driver.shardsphereMessageCallback)
                method2RegisterCallback = findRegisterMessageCallback(conn.getClass());
                class4MsgCallback = method2RegisterCallback.getParameterTypes()[0];

                if (enable) {
                    instance4Callback = Proxy.newProxyInstance(classLoader,
                            new Class[] { class4MsgCallback },
                            new InvocationHandler() {
                                public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                                    if ("print".equals(method.getName())) {
                                        callBackMsg.append((String) args[0]);
                                    }

                                    return null;
                                }
                            });

                    if (instance4Callback == null) {
                        throw new InstantiationException("Failed to instantiate class: " + class4MsgCallback.getName());
                    }
                }

                method2RegisterCallback.invoke(conn, new Object[] { instance4Callback });
                callbackRegistered.put(context, enable);

            } catch (Exception e) {
                log.error("Failed to register DBMS output message callback method", e);
                throw new DBCException(e, context);
            }
        }

        /**
         * The driver connection's {@code registerMessageCallback(<callback interface>)} method.
         */
        @NotNull
        private static Method findRegisterMessageCallback(@NotNull Class<?> connectionClass) throws NoSuchMethodException {
            for (Method method : connectionClass.getMethods()) {
                if (AltibaseConstants.METHOD_NAME_4_REGISTER_MESSAGE_CALLBACK.equals(method.getName())
                    && method.getParameterCount() == 1
                    && method.getParameterTypes()[0].isInterface()) {
                    return method;
                }
            }
            throw new NoSuchMethodException(String.format(
                "Failed to get method: %s of class %s",
                AltibaseConstants.METHOD_NAME_4_REGISTER_MESSAGE_CALLBACK,
                connectionClass.getName()));
        }

        @Override
        public void syncServerOutput(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context) throws DBCException {
            boolean enable = isServerOutputEnabled();
            if (Boolean.TRUE.equals(callbackRegistered.get(context)) != enable) {
                enableServerOutput(monitor, context, enable);
            }
        }

        @Override
        public void readServerOutput(
                @NotNull DBRProgressMonitor monitor,
                @NotNull DBCExecutionContext context,
                @Nullable DBCExecutionResult executionResult,
                @Nullable DBCStatement statement,
                @NotNull DBCOutputWriter output) throws DBCException {
            // Read after every statement: nothing printed is no output, not an empty line
            if (callBackMsg != null && callBackMsg.length() > 0) {
                output.println(null, callBackMsg.toString());
                callBackMsg.delete(0, callBackMsg.length());
            }
        }
    }

    ///////////////////////////////////////////////
    // Server Property: LOB_CACHE_THRESHOLD
    private void loadLobThreshold(@NotNull DBRProgressMonitor monitor) {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load LOB Threshold")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                    "SELECT VALUE1 FROM V$PROPERTY WHERE NAME = 'LOB_CACHE_THRESHOLD'")) {
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        this.lobCacheThreshold = dbResult.getInt(1);
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Could not load LOB_CACHE_THRESHOLD, using default.", e);
            this.lobCacheThreshold = AltibaseConstants.PROP_LOB_CACHE_THRESHOLD_DEFAULT;
        }
    }

    /**
     * Returns the safe character length threshold for LOB value handler.
     *
     * LOB_CACHE_THRESHOLD is defined in bytes. Although Java String uses UTF-16 internally,
     * character data is often handled or stored in UTF-8 where a character may take up to
     * 3 bytes (or more). To avoid underestimation, the value is conservatively divided by 3
     * to approximate a safe character-based threshold.
     */
    public long getLobCacheThreshold4Char() {
        return (lobCacheThreshold / 3);
    }
}
