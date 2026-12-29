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
package com.seizia.chromite.registry;

import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.access.*;
import com.seizia.chromite.model.app.DBPDataSourceRegistry;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.app.DBPWorkspace;
import com.seizia.chromite.model.auth.SMObjectType;
import com.seizia.chromite.model.connection.*;
import com.seizia.chromite.model.data.DBDDataFormatterProfile;
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.impl.SimpleExclusiveLock;
import com.seizia.chromite.model.impl.auth.AuthModelDatabaseNative;
import com.seizia.chromite.model.impl.data.DefaultValueHandler;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.navigator.DBNBrowseSettings;
import com.seizia.chromite.model.net.*;
import com.seizia.chromite.model.preferences.DBPPropertySource;
import com.seizia.chromite.model.rm.RMProjectType;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProcessDescriptor;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.DBRQuestionRefusedException;
import com.seizia.chromite.model.runtime.DBRShellCommand;
import com.seizia.chromite.model.runtime.DBRShellCommandLine;
import com.seizia.chromite.model.secret.*;
import com.seizia.chromite.model.sql.SQLDialectMetadata;
import com.seizia.chromite.model.struct.DBSInstance;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectFilter;
import com.seizia.chromite.model.struct.DBSObjectState;
import com.seizia.chromite.model.virtual.DBVModel;
import com.seizia.chromite.registry.driver.DriverDescriptor;
import com.seizia.chromite.registry.formatter.DataFormatterProfile;
import com.seizia.chromite.registry.internal.RegistryMessages;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.IVariableResolver;
import com.seizia.chromite.runtime.properties.ObjectPropertyDescriptor;
import com.seizia.chromite.runtime.properties.PropertyCollector;
import com.seizia.chromite.runtime.ui.UIServiceShellCommands;
import com.seizia.chromite.utils.DataSourceUtils;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.awt.EventQueue;
import java.io.StringReader;
import java.lang.ref.WeakReference;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.SQLException;
import java.text.DateFormat;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * DataSourceDescriptor
 *
 * 변경 이력:
 * - 2026-11-07 연결 이벤트 셸 명령: 승인 서비스가 없으면 승인 없이 실행하던 것을 {@link UIServiceShellCommands#validate}로
 *   바꿔 실행하지 않게 함(fail closed), 승인을 연결 범위로 기억 (docs/chromite/shell-command-approval.md)
 * - 2026-11-16 Properties의 Address를 공급자의 {@code getConnectionAddress}로: Oracle TNS 연결은 저장된 호스트(예전 대화상자의 자리 값
 *   localhost) 대신 네트워크 별칭 (앱 변경 #135, docs/chromite/swing-conn-advanced.md "Oracle TNS 연결")
 * - 2026-12-02 {@link #hasModifyPermission}: 읽기 전용 연결은 데이터 가져오기 권한도 없음. 가져오기(데이터 가져오기, 데이터베이스 복사, 저장된
 *   가져오기 작업)가 그 권한만 보아 SQL Server처럼 드라이버가 읽기 전용을 막지 않는 연결에 행을 쓰고 커밋했다(앱 변경 213, 사용자 결정,
 *   docs/chromite/swing-sql-exec-safety.md "읽기 전용 연결의 변경 문 거절")
 * - 2026-12-15 {@link #setConnectCredentials}: 연결 대화상자에서 입력했지만 저장하지 않은 로그인을 다음 연결 한 번에 넘김. 연결이 묻지 않고
 *   실행용 사본({@code resolvedConnectionInfo})에만 쓰고, 그 연결이 끝나면 버림. 입력한 비밀번호를 연결이 다시 묻던 것(앱 변경 404,
 *   docs/chromite/swing-frontend.md "저장하지 않은 비밀번호로 연결")
 * - 2026-12-16 SSH 터널 질문: "비밀번호 저장"이 켜져 있어도 저장된 값이 비면 묻는다(처리기의 {@code getRequiredCredentials}에 맡김).
 *   전에는 묻지 않고 빈 비밀번호로 연결하다 실패했다. 네트워크 프로필의 처리기를 물을 때는 저장을 내놓지 않는다: 저장하면 프로필 처리기
 *   사본이 연결 자신의 SSH 설정을 덮어썼고, 연결할 때는 프로필 처리기가 그 자리를 다시 차지해 다음 연결도 물었다(결함 436,
 *   docs/chromite/swing-conn-advanced.md "SSH 터널 비밀번호를 물을 때")
 * - 2026-12-19 {@link #askForPassword}: "비밀번호 저장"을 고르면 입력한 것만 저장된 설정에 쓴다. 변수를 푼 실행용 사본(처리기 전체,
 *   보이는 그대로 둔 사용자 이름)을 저장해 {@code ${var}}가 값으로 바뀌었다. 터널의 점프 서버도 연결 순서대로 묻고(전에는 묻지 않음),
 *   질문에 묻는 서버(사용자@호스트:포트)를 보인다(결함 440, docs/chromite/swing-conn-advanced.md "SSH 터널 비밀번호를 물을 때")
 * - 2026-12-19 점프 서버도 자기 "비밀번호 저장" 표시를 따른다: 늘 저장된 것으로 보던 것을 점프 서버 설정의 표시로 묻고(없으면 저장됨),
 *   질문의 저장 선택도 그 표시에 쓴다(결함 450, docs/chromite/swing-conn-advanced.md "SSH 터널 비밀번호를 물을 때")
 * - 2026-12-26 {@link #connect}: 이 연결을 여는 중이거나 끊는 중이면 포기하지 않고 끝나기를 기다려 그 결과를 받음. 같은 시각의 예약
 *   실행들이 하나만 돌고 나머지는 "연결 안 됨"으로 실패했다. 진행 중 표시도 플래그 대신 {@link ConnectionChange} 하나로 두어 두 스레드가
 *   함께 연결을 시작하지 못함(결함 726, docs/chromite/connection-lifecycle.md "함께 온 연결 요청")
 * - 2026-12-26 {@link #getStartDefaults}: 연결할 때 주 세션이 있던 DB·스키마를 기억. 그 뒤 주 세션이 옮겨져도 SQL 스크립트 작업이 연결의 기본 DB를
 *   앎 (작업 742, docs/chromite/swing-database-tasks.md "스크립트가 도는 세션과 DB")
 * - 2026-12-26 회사 정책: {@link #isConnectionReadOnly}, {@link #hasModifyPermission}, {@link #isDefaultAutoCommit}이 정책을 겹친 값을
 *   돌려준다. 저장·복사·비교는 사용자의 값({@link #isOwnConnectionReadOnly})으로 한다. 열린 연결은 연결할 때의 판정도 지킨다: 연결된 채로 호스트만
 *   고쳐 규칙에서 빠져나가지 못하게 (작업 738, docs/chromite/company-policy.md)
 * - 2026-12-29 연결 이벤트 명령의 변수를 승인받기 전에 한 번만 풀고, 승인된 그 인수를 실행함
 *   (작업 1176, docs/chromite/shell-command-approval.md "변수")
 * - 2026-12-29 {@link #persistConfiguration}: 저장 오류의 제목과 글을 번역되는 글로 바꿈 (작업 1207, docs/chromite/settings-files.md)
 * - 2026-12-29 {@link #askForPassword}: 여러 연결의 테스트에서 질문이 거절되면 그 연결을 끝냄
 *   (작업 1164, docs/chromite/connection-transfer.md "연결 테스트")
 * - 2026-12-29 {@link #findNetworkProfile}: 네트워크 프로필이 없거나 읽지 못했으면 프로필의 터널, 프록시, SSL 없이 연결하지 않고 끝냄
 *   (작업 1245, docs/chromite/swing-conn-advanced.md "네트워크 프로필")
 * - 2026-12-29 {@link UnansweredLogin}: 묻지 못하는 실행이 저장되지 않은 비밀번호 없이 로그인하다 서버가 거절하면, 같은 설정으로는 다시 로그인하지 않음.
 *   예약할 때마다 거절된 로그인이 쌓였다. 처음부터 막지 않는 것은 비밀번호 없이 들어가는 서버가 있기 때문이다 (작업 1252,
 *   docs/chromite/task-scheduling.md "저장되지 않은 비밀번호")
 * - 2026-12-29 파일이 밖에서 바뀌어 저장하지 않은 오류는 레지스트리가 물으므로 보이지 않음 (작업 1218, docs/chromite/connection-files.md "밖에서 바뀐 파일")
 */
public class DataSourceDescriptor
    implements
    DBPDataSourceContainer,
    DBPImageProvider,
    DBPAdaptable,
    DBPStatefulObject,
    DBPRefreshableObject,
    DBSSecretObject {

    private static final Log log = Log.getLog(DataSourceDescriptor.class);

    public static final String CATEGORY_CONNECTIONS = "Connections";
    public static final String CATEGORY_SERVER = "Server";
    public static final String CATEGORY_DRIVER = "Driver";
    public static final String CATEGORY_DRIVER_FILES = "Driver Files";

    // Secret key prefix
    public static final String DATASOURCE_KEY_PREFIX = "/datasources/";

    private static final String CONNECT_CANCELED = "Connection has been canceled";
    // How often a waiting connect looks at its own cancel
    private static final long CONNECT_WAIT_CHECK_MS = 50;

    @NotNull
    private final DBPDataSourceRegistry registry;
    @NotNull
    private final DBPDataSourceConfigurationStorage storage;
    @NotNull
    private DBPDataSourceOrigin origin;

    @NotNull
    private DBPDriver driver;
    @NotNull
    private final DBPDriver originalDriver;
    @Nullable
    private DBPDriverSubstitutionDescriptor driverSubstitution;
    @NotNull
    private DBPConnectionConfiguration connectionInfo;
    // Copy of connection info with resolved params (cache)
    private DBPConnectionConfiguration resolvedConnectionInfo;
    // What the company policy forced when this connection was opened; counts while it is open
    @NotNull
    private volatile DBPCompanyPolicy.Verdict connectedPolicyVerdict = DBPCompanyPolicy.Verdict.NONE;

    @NotNull
    private String id;
    private String name;
    private String description;
    // Password is saved in configuration
    private boolean savePassword;
    // Password is shared.
    // It will be saved in local configuration even if project uses secured storage
    private boolean sharedCredentials;
    // store original flag state to detect changes
    private transient boolean originalShareCredentials;
    @Nullable
    private transient List<DBSSecretValue> availableSharedCredentials;
    @Nullable
    private transient DBSSecretValue selectedSharedCredentials;
    // Keep revocation state until the connection is closed and its cached credentials can be safely cleared.
    transient boolean sharedCredentialsRevoked;

    private boolean connectionReadOnly;
    private boolean forceUseSingleConnection;
    private List<DBPDataSourcePermission> connectionModifyRestrictions;
    private final Map<String, FilterMapping> filterMap = new HashMap<>();
    private DBDDataFormatterProfile formatterProfile;
    @Nullable
    private DBPNativeClientLocation clientHome;
    @Nullable
    private String lockPasswordHash;
    @Nullable
    private DataSourceFolder folder;

    @NotNull
    private final DataSourcePreferenceStore preferenceStore;
    @NotNull
    private final Map<String, String> tags;
    @NotNull
    private final Map<String, Object> extensions;
    @Nullable
    private DBPDataSource dataSource;
    @Nullable
    private String lastConnectionError;

    private boolean temporary;
    private boolean hidden;

    @NotNull
    private final DataSourceNavigatorSettings navigatorSettings;
    @NotNull
    private DBVModel virtualModel;
    private final boolean manageable;

    private boolean accessCheckRequired = true;

    private volatile boolean connectFailed = false;
    private volatile Date connectTime = null;
    @Nullable
    private volatile DBCCachedContextDefaults startDefaults;
    private volatile boolean disposed = false;
    private final Object connectionChangeLock = new Object();
    // Set under the lock above
    @Nullable
    private volatile ConnectionChange connectionChange;
    // Monitor of the connect that opened the connection (isOpenedByAnother)
    @Nullable
    private volatile WeakReference<DBRProgressMonitor> connectMonitor;

    private transient DBWNetworkHandler proxyHandler;
    private transient DBWTunnel tunnelHandler;
    /**
     * The login typed for the next connect only (a connection dialog whose password is not saved): taken by
     * {@link #connect0} into {@link #resolvedConnectionInfo} instead of the prompt, dropped when that connect ends.
     * Not copied by the copy constructor or {@link #copyFrom}, not compared, not serialized, no getter.
     */
    @Nullable
    private transient volatile DBPAuthInfo connectCredentials;

    // The login of the running connect without a password that is not saved
    @Nullable
    private transient volatile UnansweredLogin unansweredLogin;
    // The last one that was refused; forgotten after a successful connect and never saved
    @Nullable
    private transient volatile UnansweredLogin refusedLogin;

    // secrets resolved from secret controller
    private volatile boolean secretsResolved = false;
    // secrets resolved from secret controller and contains db creds (we may not have db creds in the case when we store only ssh)
    private volatile boolean secretsContainsDatabaseCreds = false;

    private transient final List<DBRProcessDescriptor> childProcesses = new ArrayList<>();
    private transient final List<DBPDataSourceTask> users = new ArrayList<>();
    private transient String clientApplicationName;

    private transient final DBPExclusiveResource exclusiveLock = new SimpleExclusiveLock();

    public DataSourceDescriptor(
        @NotNull DBPDataSourceRegistry registry,
        @NotNull String id,
        @NotNull DBPDriver driver,
        @NotNull DBPConnectionConfiguration connectionInfo) {
        this(registry, ((DataSourceRegistry<?>) registry).getDefaultStorage(), DataSourceOriginLocal.INSTANCE, id, driver, connectionInfo);
    }

    public DataSourceDescriptor(
        @NotNull DBPDataSourceRegistry registry,
        @NotNull DBPDataSourceConfigurationStorage storage,
        @NotNull DBPDataSourceOrigin origin,
        @NotNull String id,
        @NotNull DBPDriver driver,
        @NotNull DBPConnectionConfiguration connectionInfo
    ) {
        this(registry, storage, origin, id, driver, driver, connectionInfo);
    }

    public DataSourceDescriptor(
        @NotNull DBPDataSourceRegistry registry,
        @NotNull DBPDataSourceConfigurationStorage storage,
        @NotNull DBPDataSourceOrigin origin,
        @NotNull String id,
        @NotNull DBPDriver originalDriver,
        @NotNull DBPDriver substitutedDriver,
        @NotNull DBPConnectionConfiguration connectionInfo
    ) {
        this.registry = registry;
        this.storage = storage;
        this.origin = origin;
        this.manageable = storage.isDefault();
        this.id = id;
        this.originalDriver = originalDriver;
        this.driver = substitutedDriver;
        this.connectionInfo = connectionInfo;
        connectionInfo.setPolicyVerdict(this::getPolicyVerdict);
        this.tags = new LinkedHashMap<>();
        this.extensions = new LinkedHashMap<>();
        this.preferenceStore = new DataSourcePreferenceStore(registry.getPreferenceStore(), this);
        this.virtualModel = new DBVModel(this);
        this.navigatorSettings = new DataSourceNavigatorSettings(DataSourceNavigatorSettings.getDefaultSettings());
        this.forceUseSingleConnection = driver.isSingleConnection();
    }

    // Copy constructor
    public DataSourceDescriptor(@NotNull DataSourceDescriptor source, @NotNull DBPDataSourceRegistry registry) {
        this(source, registry, true);
    }

    /**
     * Copies datasource configuration
     *
     * @param setDefaultStorage sets storage to default (in order to allow connection copy-paste with following save in default configuration)
     */
    public DataSourceDescriptor(@NotNull DataSourceDescriptor source, @NotNull DBPDataSourceRegistry registry, boolean setDefaultStorage) {
        this.registry = registry;
        this.storage = setDefaultStorage ? ((DataSourceRegistry<?>) registry).getDefaultStorage() : source.storage;
        this.origin = source.origin;
        this.manageable = setDefaultStorage && ((DataSourceRegistry<?>) registry).getDefaultStorage().isDefault();
        this.accessCheckRequired = manageable;
        this.id = source.id;
        this.name = source.name;
        this.description = source.description;
        this.savePassword = source.savePassword;
        this.sharedCredentials = source.sharedCredentials;
        this.sharedCredentialsRevoked = source.sharedCredentialsRevoked;
        this.originalShareCredentials = this.sharedCredentials;
        this.navigatorSettings = new DataSourceNavigatorSettings(source.navigatorSettings);
        if (navigatorSettings.isUserSettings()) {
            navigatorSettings.setOriginalSettings(source.getOriginalNavigatorSettings());
        }
        this.connectionReadOnly = source.connectionReadOnly;
        this.forceUseSingleConnection = source.forceUseSingleConnection;
        this.driver = source.driver;
        this.originalDriver = source.originalDriver;
        this.driverSubstitution = source.driverSubstitution;
        this.clientHome = source.clientHome;

        this.connectionModifyRestrictions = source.connectionModifyRestrictions == null ? null : new ArrayList<>(source.connectionModifyRestrictions);

        this.connectionInfo = new DBPConnectionConfiguration(source.connectionInfo);
        this.connectionInfo.setPolicyVerdict(this::getPolicyVerdict);
        if (sharedCredentialsRevoked) {
            clearRevokedSharedCredentials();
        }
        for (Map.Entry<String, FilterMapping> fe : source.filterMap.entrySet()) {
            this.filterMap.put(fe.getKey(), new FilterMapping(fe.getValue()));
        }
        this.lockPasswordHash = source.lockPasswordHash;
        if (source.getRegistry() == registry) {
            this.folder = source.folder;
        } else if (source.folder != null) {
            // Cross-registry copy
            this.folder = (DataSourceFolder) registry.getFolder(source.folder.getFolderPath());
        }

        this.tags = new LinkedHashMap<>(source.tags);
        this.extensions = new LinkedHashMap<>(source.extensions);
        this.preferenceStore = new DataSourcePreferenceStore(this);
        this.preferenceStore.setProperties(source.preferenceStore.getProperties());
        this.preferenceStore.setDefaultProperties(source.preferenceStore.getDefaultProperties());

        if (source.formatterProfile == null || source.formatterProfile.getProfileName().equals(source.getId())) {
            this.formatterProfile = null;
        } else {
            this.formatterProfile = new DataFormatterProfile(source.formatterProfile.getProfileName(), preferenceStore);
        }

        this.virtualModel = new DBVModel(this, source.virtualModel);
    }


    public boolean isDisposed() {
        return disposed;
    }

    public void dispose() {
        if (disposed) {
            log.warn("Dispose of already disposed data source");
            return;
        }
        synchronized (users) {
            users.clear();
        }
        this.virtualModel.dispose();
        disposed = true;
    }

    @NotNull
    @Override
    @Property(name = "ID", viewable = false, order = 0)
    public String getId() {
        return id;
    }

    public void setId(@NotNull String id) {
        this.id = id;
    }

    @NotNull
    @Override
    public DBPDriver getDriver() {
        return driver;
    }

    @Nullable
    @Override
    public DBPDriverSubstitutionDescriptor getDriverSubstitution() {
        return driverSubstitution;
    }

    @Override
    public void setDriverSubstitution(@Nullable DBPDriverSubstitutionDescriptor driverSubstitution) {
        this.driverSubstitution = driverSubstitution;
    }

    @NotNull
    public DBPDriver getOriginalDriver() {
        return originalDriver;
    }

    @NotNull
    @Override
    public DBPDataSourceConfigurationStorage getConfigurationStorage() {
        return storage;
    }

    @Property(viewable = true, order = 3)
    @NotNull
    @Override
    public DBPDataSourceOrigin getOrigin() {
        if (origin instanceof DataSourceOriginLazy dsoLazy) {
            DBPDataSourceOrigin realOrigin;
            try {
                realOrigin = dsoLazy.resolveRealOrigin();
            } catch (DBException e) {
                log.debug("Error reading datasource origin", e);
                realOrigin = null;
            }
            if (realOrigin != null) {
                this.origin = realOrigin;
            } else {
                // Do not replace source origin config.
                // Possibly different product/config and origin is not available for now.
                return DataSourceOriginLocal.INSTANCE;
            }
        }
        return origin;
    }

    @NotNull
    DBPDataSourceOrigin getOriginSource() {
        return origin;
    }

    public void setDriver(@NotNull DriverDescriptor driver) {
        this.driver = driver;
        this.forceUseSingleConnection = driver.isSingleConnection();
    }

    @NotNull
    @Override
    public DBPConnectionConfiguration getConnectionConfiguration() {
        return connectionInfo;
    }

    public void setConnectionInfo(@NotNull DBPConnectionConfiguration connectionInfo) {
        this.connectionInfo = connectionInfo;
        connectionInfo.setPolicyVerdict(this::getPolicyVerdict);
    }

    @NotNull
    private DBPCompanyPolicy.Verdict getPolicyVerdict() {
        DBPCompanyPolicy.Verdict verdict = DBPCompanyPolicy.getCurrent().judge(this, driver, connectionInfo);
        return dataSource == null ? verdict : connectedPolicyVerdict.and(verdict);
    }

    @NotNull
    @Override
    public DBPConnectionConfiguration getActualConnectionConfiguration() {
        return this.resolvedConnectionInfo != null ? this.resolvedConnectionInfo : this.connectionInfo;
    }

    @NotNull
    @Override
    public DataSourceNavigatorSettings getNavigatorSettings() {
        return navigatorSettings;
    }

    @NotNull
    public DataSourceNavigatorSettings getOriginalNavigatorSettings() {
        return (DataSourceNavigatorSettings) navigatorSettings.getOriginalSettings();
    }

    public void setNavigatorSettings(@NotNull DBNBrowseSettings copyFrom) {
        getOriginalNavigatorSettings().copyFrom(copyFrom);
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 1)
    public String getName() {
        return name;
    }

    public void setName(@NotNull String name) {
        this.name = name;
    }

    @Nullable
    @Override
    @Property(viewable = true, length = PropertyLength.MULTILINE, order = 2)
    public String getDescription() {
        return description;
    }

    public boolean isSavePassword() {
        return savePassword;
    }

    @Override
    public void setSavePassword(boolean savePassword) {
        this.savePassword = savePassword;
    }

    /**
     * Hands the login the user typed but chose not to save to the next {@link #connect}, which uses it instead of asking
     * when the password is not saved, and drops it when it ends (whatever the outcome). The caller clears it with
     * {@code null} when that connect does not run.
     */
    public void setConnectCredentials(@Nullable DBPAuthInfo credentials) {
        this.connectCredentials = credentials;
    }

    public boolean isCredentialsSaved() throws DBException {
        if (!getProject().isUseSecretStorage()) {
            return savePassword;
        }
        resolveSecretsIfNeeded();

        if (isSharedCredentials() && !isSharedCredentialsSelected()) {
            return false;
        }

        if (secretsResolved && secretsContainsDatabaseCreds) {
            return true;
        }
        if (savePassword) {
            // Check actual credentials
            // They may be ready if we are in test connection mode
            DBAAuthCredentials authCreds = getConnectionConfiguration().getAuthModel().loadCredentials(this, getConnectionConfiguration());
            return authCreds.isComplete();
        }
        return false;
    }

    @Override
    public boolean isSharedCredentials() {
        return sharedCredentials;
    }

    //ignore changed store type
    public void forceSetSharedCredentials(boolean sharedCredentials) {
        if (sharedCredentials) {
            sharedCredentialsRevoked = false;
        }
        this.sharedCredentials = sharedCredentials;
        this.originalShareCredentials = sharedCredentials;
    }

    @Override
    public void setSharedCredentials(boolean sharedCredentials) {
        if (sharedCredentials) {
            sharedCredentialsRevoked = false;
        } else if (this.sharedCredentials) {
            sharedCredentialsRevoked = true;
            if (!isConnected()) {
                clearRevokedSharedCredentials();
            }
        }
        this.sharedCredentials = sharedCredentials;
    }

    @Override
    public boolean isConnectionReadOnly() {
        return connectionReadOnly || getPolicyVerdict().readOnly();
    }

    /**
     * Whether the user made the connection read-only: what files, exports and the connection dialog keep.
     */
    public boolean isOwnConnectionReadOnly() {
        return connectionReadOnly;
    }

    @Override
    public void setConnectionReadOnly(boolean connectionReadOnly) {
        this.connectionReadOnly = connectionReadOnly;
    }

    @Override
    public boolean hasModifyPermission(@NotNull DBPDataSourcePermission permission) {
        // Importing writes rows like editing data does; the drivers' read-only flag alone does not stop it (SQL Server)
        if ((permission == DBPDataSourcePermission.PERMISSION_EDIT_DATA ||
            permission == DBPDataSourcePermission.PERMISSION_EDIT_METADATA ||
            permission == DBPDataSourcePermission.PERMISSION_IMPORT_DATA) && isConnectionReadOnly()) {
            return false;
        }
        // The connection's own restrictions replace the type's, but not those of the company policy
        if (getConnectionConfiguration().getConnectionType().isRestrictedByPolicy(permission)) {
            return false;
        }
        if (CommonUtils.isEmpty(connectionModifyRestrictions)) {
            return getConnectionConfiguration().getConnectionType().hasModifyPermission(permission);
        } else {
            return !connectionModifyRestrictions.contains(permission);
        }
    }

    @NotNull
    @Override
    public List<DBPDataSourcePermission> getModifyPermission() {
        if (CommonUtils.isEmpty(this.connectionModifyRestrictions)) {
            return Collections.emptyList();
        } else {
            return new ArrayList<>(this.connectionModifyRestrictions);
        }
    }

    @Override
    public void setModifyPermissions(@Nullable Collection<DBPDataSourcePermission> permissions) {
        if (CommonUtils.isEmpty(permissions)) {
            this.connectionModifyRestrictions = null;
        } else {
            this.connectionModifyRestrictions = new ArrayList<>(permissions);
        }
    }

    @Override
    public boolean isDefaultAutoCommit() {
        if (getConnectionConfiguration().getConnectionType().isAutocommitOffByPolicy()) {
            return false;
        }
        Boolean bootstrapAutoCommit = connectionInfo.getBootstrap().getDefaultAutoCommit();
        if (bootstrapAutoCommit != null) {
            return bootstrapAutoCommit;
        } else {
            return getConnectionConfiguration().getConnectionType().isAutocommit();
        }
    }

    public void resetAllSecrets() {
        this.secretsResolved = false;
        this.secretsContainsDatabaseCreds = false;
        this.availableSharedCredentials = null;
        this.selectedSharedCredentials = null;
        // we need to reset username and password for connection that are not connected to database
        // in some cases, when connection is established, username is needed (e.g. retrieving current user info in Cubrid)
        if ((sharedCredentials || sharedCredentialsRevoked) && !isConnected()) {
            // For shared credentials reset cache also
            if (sharedCredentialsRevoked) {
                clearRevokedSharedCredentials();
            } else {
                connectionInfo.setUserName(null);
                connectionInfo.setUserPassword(null);
            }
        }
    }

    private void clearRevokedSharedCredentials() {
        connectionInfo.setUserName(null);
        connectionInfo.setUserPassword(null);
        connectionInfo.setAuthProperties(null);
        savePassword = false;
        sharedCredentialsRevoked = false;
    }

    @Nullable
    @Override
    public DBPTransactionIsolation getActiveTransactionsIsolation() {
        if (dataSource != null && dataSource.hasDefaultInstance()) {
            DBSInstance defaultInstance = dataSource.getDefaultInstance();
            DBCTransactionManager txnManager = DBUtils.getTransactionManager(DBUtils.getDefaultContext(defaultInstance, false));
            if (txnManager != null) {
                try {
                    return txnManager.getTransactionIsolation();
                } catch (DBCException e) {
                    log.debug("Can't determine isolation level", e);
                    return null;
                }
            }
        }
        return null;
    }

    @Override
    public Integer getDefaultTransactionsIsolation() {
        return connectionInfo.getBootstrap().getDefaultTransactionIsolation();
    }

    @Override
    public boolean isExtraMetadataReadEnabled() {
        return !preferenceStore.getBoolean(ModelPreferences.META_DISABLE_EXTRA_READ);
    }

    public Collection<FilterMapping> getObjectFilters() {
        return filterMap.values();
    }

    @Nullable
    @Override
    public DBSObjectFilter getObjectFilter(Class<?> type, @Nullable DBSObject parentObject, boolean firstMatch) {
        FilterMapping filterMapping = getFilterMapping(type, parentObject, firstMatch);
        if (filterMapping != null) {
            return filterMapping.getFilter(parentObject, firstMatch);
        }
        return null;
    }

    @Nullable
    private FilterMapping getFilterMapping(@NotNull Class<?> type, @Nullable DBSObject parentObject, boolean firstMatch) {
        if (filterMap.isEmpty()) {
            return null;
        }
        // Test all interfaces
        for (Class<?> testType : type.getInterfaces()) {
            FilterMapping filterMapping = getTypeFilterMapping(parentObject, firstMatch, testType);
            if (filterMapping != null) {
                return filterMapping;
            }
        }
        // Test all super classes
        for (Class<?> testType = type; testType != null; testType = testType.getSuperclass()) {
            FilterMapping filterMapping = getTypeFilterMapping(parentObject, firstMatch, testType);
            if (filterMapping != null) {
                return filterMapping;
            }
        }

        return null;
    }

    private FilterMapping getTypeFilterMapping(@Nullable DBSObject parentObject, boolean firstMatch, Class<?> testType) {
        FilterMapping filterMapping = filterMap.get(testType.getName());
        DBSObjectFilter filter;
        if (filterMapping == null) {
            // Try to find using interfaces and superclasses
            for (Class<?> it : testType.getInterfaces()) {
                filterMapping = filterMap.get(it.getName());
                if (filterMapping != null) {
                    filter = filterMapping.getFilter(parentObject, firstMatch);
                    if (filter != null && (firstMatch || filter.isEnabled())) return filterMapping;
                }
            }
        }
        if (filterMapping != null) {
            filter = filterMapping.getFilter(parentObject, firstMatch);
            if (filter != null && (firstMatch || filter.isEnabled())) {
                return filterMapping;
            }
        }
        return null;
    }

    @Override
    public void setObjectFilter(@NotNull Class<?> type, @Nullable DBSObject parentObject, @Nullable DBSObjectFilter filter) {
        FilterMapping filterMapping = getFilterMapping(type, parentObject, true);
        if (filterMapping != null) {
            // Update filter
            if (parentObject == null) {
                filterMapping.globalFilter = filter;
            } else {
                filterMapping.customFilters.put(FilterMapping.getFilterContainerUniqueID(parentObject), filter);
            }
        } else {
            setObjectFilter(type.getName(), toObjectID(parentObject), filter);
        }
    }

    @Nullable
    protected String toObjectID(@Nullable DBSObject parentObject) {
        return parentObject == null ? null : FilterMapping.getFilterContainerUniqueID(parentObject);
    }

    @Nullable
    @Override
    public String getClientApplicationName() {
        return this.clientApplicationName;
    }

    @Override
    public void setClientApplicationName(@NotNull String applicationName) {
        this.clientApplicationName = applicationName;
    }

    protected void clearFilters() {
        filterMap.clear();
    }

    protected void setObjectFilter(@NotNull String typeName, @Nullable String objectID, @Nullable DBSObjectFilter filter) {
        FilterMapping filterMapping = filterMap.get(typeName);
        if (filterMapping == null) {
            filterMapping = new FilterMapping(typeName);
            filterMap.put(typeName, filterMapping);
        }
        if (objectID == null) {
            filterMapping.globalFilter = filter;
        } else {
            filterMapping.customFilters.put(objectID, filter);
        }
    }

    @Override
    @NotNull
    public DBVModel getVirtualModel() {
        return virtualModel;
    }

    public boolean hasSharedVirtualModel() {
        return !CommonUtils.equalObjects(virtualModel.getId(), getId());
    }

    public void setVirtualModel(@NotNull DBVModel virtualModel) {
        this.virtualModel.dispose();

        if (virtualModel.getId().equals(getId())) {
            // DS-specific model
            this.virtualModel = virtualModel;
            this.virtualModel.setDataSourceContainer(this);
        } else {
            // Shared model
            this.virtualModel = new DBVModel(this, virtualModel);
            this.virtualModel.setId(virtualModel.getId());
        }
    }

    @Nullable
    @Override
    public DBPNativeClientLocation getClientHome() {
        if (clientHome == null && !CommonUtils.isEmpty(connectionInfo.getClientHomeId())) {
            this.clientHome = DBUtils.findObject(driver.getNativeClientLocations(), connectionInfo.getClientHomeId());
        }
        return clientHome;
    }

    @NotNull
    @Override
    public DBWNetworkHandler[] getActiveNetworkHandlers() {
        if (proxyHandler == null && tunnelHandler == null) {
            return new DBWNetworkHandler[0];
        }
        return proxyHandler == null ?
            new DBWNetworkHandler[]{tunnelHandler} :
            tunnelHandler == null ?
                new DBWNetworkHandler[]{proxyHandler} :
                new DBWNetworkHandler[]{proxyHandler, tunnelHandler};
    }

    @NotNull
    DBPDataSourceConfigurationStorage getStorage() {
        return storage;
    }

    public boolean isDetached() {
        return hidden || temporary;
    }

    public boolean isManageable() {
        return manageable;
    }

    @Override
    public boolean isAccessCheckRequired() {
        return isManageable() && accessCheckRequired;
    }

    public void setAccessCheckRequired(boolean accessCheckRequired) {
        this.accessCheckRequired = accessCheckRequired;
    }

    @Override
    public boolean isProvided() {
        return !storage.isDefault();
    }

    @Override
    public boolean isExternallyProvided() {
        return getOrigin().isDynamic();
    }

    @Override
    public boolean isTemporary() {
        return temporary;
    }

    @Override
    public void setTemporary(boolean temporary) {
        this.temporary = temporary;
    }

    @Override
    public boolean isHidden() {
        return hidden;
    }

    public void setHidden(boolean hidden) {
        this.hidden = hidden;
    }

    @Override
    public DBSObject getParentObject() {
        return null;
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor)
        throws DBException {
        if (dataSource instanceof DBPRefreshableObject refreshableObject) {
            dataSource = (DBPDataSource) refreshableObject.refreshObject(monitor);
        } else {
            this.reconnect(monitor, false);
        }

        getRegistry().notifyDataSourceListeners(new DBPEvent(
            DBPEvent.Action.OBJECT_UPDATE,
            DataSourceDescriptor.this));

        return this;
    }

    @Override
    public void setDescription(@Nullable String description) {
        this.description = description;
    }

    @Nullable
    public Date getConnectTime() {
        return connectTime;
    }

    /**
     * The database and schema the main session was in when the connection opened: the connection's default ones, also after
     * the main session moved (a USE, "Set as default"). Null while not connected or when the session has none.
     */
    @Nullable
    public DBCCachedContextDefaults getStartDefaults() {
        return startDefaults;
    }

    @NotNull
    @Override
    public SQLDialectMetadata getScriptDialect() {
        return driver.getScriptDialect();
    }

    public boolean isLocked() {
        return !CommonUtils.isEmpty(lockPasswordHash);
    }

    @Nullable
    public String getLockPasswordHash() {
        return lockPasswordHash;
    }

    void setLockPasswordHash(@Nullable String lockPasswordHash) {
        this.lockPasswordHash = lockPasswordHash;
    }

    @Nullable
    @Override
    public DBPDataSource getDataSource() {
        return dataSource;
    }

    @Nullable
    @Override
    public DataSourceFolder getFolder() {
        return folder;
    }

    @Override
    public void setFolder(@Nullable DBPDataSourceFolder folder) {
        this.folder = (DataSourceFolder) folder;
    }

    @Override
    public boolean isPersisted() {
        return true;
    }

    @NotNull
    @Override
    public DBPDataSourceRegistry getRegistry() {
        return registry;
    }

    @NotNull
    @Override
    public DBPProject getProject() {
        return registry.getProject();
    }

    @Override
    public boolean persistConfiguration(boolean forcePersistSecrets) {
        try {
            registry.updateDataSource(this, forcePersistSecrets);
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(RegistryMessages.connections_title, RegistryMessages.connections_not_saved, e);
            return false;
        }

        Throwable lastError = registry.getLastError();
        if (lastError != null) {
            if (!DataSourceRegistry.isAsked(lastError)) {
                DBWorkbench.getPlatformUI().showError(RegistryMessages.connections_title,
                    lastError instanceof DataSourceRegistry.ConnectionsNotSavedException ? null : RegistryMessages.connections_not_saved,
                    lastError);
            }
            return false;
        }

        return true;
    }

    boolean persistSecretIfNeeded(boolean force, boolean isNewDataSource) throws DBException {
        if (isDetached()) {
            // Do not save secrets for hidden or temporary datasources
            return false;
        }

        if (shouldRemoveExistsSecrets()) {
            DBSSecretController secretController = DBSSecretController.getProjectSecretController(getProject());
            secretController.deleteObjectSecrets(this);
            this.originalShareCredentials = isSharedCredentials();
        }
        // Save only if secrets were already resolved or it is a new connection
        if ((secretsResolved || force) && getProject().isUseSecretStorage()) {
            DBSSecretController secretController = DBSSecretController.getProjectSecretController(getProject());
            persistSecrets(secretController, isNewDataSource);
        }
        return true;
    }

    void removeSecretIfNeeded() throws DBException {
        // Delete secrets (on connection delete)
        if (getProject().isUseSecretStorage()) {
            DBSSecretController secretController = DBSSecretController.getProjectSecretController(getProject());
            secretController.deleteObjectSecrets(this);
        }
    }

    @Override
    public void persistSecrets(@NotNull DBSSecretController secretController) throws DBException {
        persistSecrets(secretController, false);
    }

    //TODO move secret management logic to separate service
    void persistSecrets(DBSSecretController secretController, boolean isNewDataSource) throws DBException {
        if (!CommonUtils.isBitSet(
            secretController.getSupportedFeatures(),
            isSharedCredentials() ? DBSSecretController.FEATURE_SHARED_SECRETS_EDIT : DBSSecretController.FEATURE_PRIVATE_SECRETS_EDIT)
        ) {
            // Secret edit disabled
            log.debug("Secret save is disabled in secret controller. Auth settings won't be saved.");
            return;
        }

        var secret = saveToSecret();
        if (!isSharedCredentials()) {
            // Do not persist empty secrets for new datasources
            // If secret controller is external then it may take quite a time + may cause errors because of missing secret
            if (!isNewDataSource || secret != null) {
                secretController.setPrivateSecretValue(this, new DBSSecretValue(getSecretValueId(), "", secret));
            }
            secretsResolved = true;
        } else {
            if (selectedSharedCredentials != null) {
                String subjectId = DataSourceUtils.getSubjectFromSecret(selectedSharedCredentials);
                var selectedSharedCredentialsCopy = selectedSharedCredentials;
                selectedSharedCredentialsCopy.setValue(secret);
                try {
                    secretController.setSubjectSecretValue(subjectId, this,
                        new DBSSecretValue(subjectId, getSecretValueId(), "", secret));
                    //the list of available secrets has changed, force update
                    resetAllSecrets();
                    // to resave current secret without additional click in UI
                    setSelectedSharedCredentials(selectedSharedCredentialsCopy);
                } catch (DBException e) {
                    throw new DBException("Cannot set team '" + subjectId + "' credentials: " + e.getMessage(), e);
                }
            }
        }
    }

    /**
     * this method always forcibly updates available secrets and should always return actual secrets,
     * to get secrets using cache use {@link #listSharedCredentialFromCache}
     */
    @NotNull
    public synchronized List<DBSSecretValue> listSharedCredentials() throws DBException {
        if (!isSharedCredentials()) {
            return List.of();
        }
        resetAllSecrets();
        resolveSecretsIfNeeded();
        if (availableSharedCredentials == null) {
            this.availableSharedCredentials = List.of();
        }
        return availableSharedCredentials;
    }

    /**
     * returns secrets from the cache or reads them if they do not exist, may contain outdated secrets
     */
    private synchronized List<DBSSecretValue> listSharedCredentialFromCache() throws DBException {
        if (availableSharedCredentials != null) {
            return availableSharedCredentials;
        }
        return listSharedCredentials();
    }

    @Nullable
    public DBSSecretValue getSelectedSharedCredentials() {
        return selectedSharedCredentials;
    }

    @Override
    public synchronized void setSelectedSharedCredentials(@NotNull DBSSecretValue secretValue) {
        this.selectedSharedCredentials = secretValue;
        loadFromSecret(this.selectedSharedCredentials.getValue());
    }

    @Override
    public synchronized boolean isSharedCredentialsSelected() {
        return selectedSharedCredentials != null;
    }

    private boolean shouldRemoveExistsSecrets() {
        return isSharedCredentials() != originalShareCredentials;
    }

    @Override
    public void resolveSecrets(@NotNull DBSSecretController secretController) throws DBException {
        if (!isSharedCredentials()) {
            // try to load private user credentials
            String secretValue = secretController.getPrivateSecretValue(getSecretValueId());
            loadFromSecret(secretValue);
            if (secretValue == null && !DBWorkbench.isDistributed()) {
                // Backward compatibility
                loadFromLegacySecret(secretController);
            }
        } else {
            this.availableSharedCredentials = secretController.discoverCurrentUserSecrets(this);
            if (this.availableSharedCredentials.size() == 1) {
                setSelectedSharedCredentials(availableSharedCredentials.getFirst());
            }
        }

        secretsResolved = true;
    }

    @Override
    public boolean isConnected() {
        return dataSource != null && connectionChange == null;
    }

    @Override
    public boolean isConnecting() {
        return connectionChange != null;
    }

    @Nullable
    @Override
    public String getConnectionError() {
        return lastConnectionError;
    }

    /**
     * One connect or disconnect of this connection while it runs, and its outcome for the connects that wait for it.
     */
    private static final class ConnectionChange {
        private final Thread thread = Thread.currentThread();
        private final boolean connect;
        private final DBRProgressMonitor monitor;
        private final CountDownLatch finished = new CountDownLatch(1);
        // Written before the latch opens
        private boolean succeeded;
        @Nullable
        private Throwable error;

        private ConnectionChange(boolean connect, @NotNull DBRProgressMonitor monitor) {
            this.connect = connect;
            this.monitor = monitor;
        }

        /**
         * Whether it ended for a reason of its own caller (canceled, or not allowed to ask the user), which says nothing
         * about a connect of another caller.
         */
        private boolean isEndedByCaller() {
            return monitor.isCanceled() || CommonUtils.hasCause(error, DBRQuestionRefusedException.class);
        }

        private void await(@NotNull DBRProgressMonitor waiting) throws DBException {
            try {
                while (!finished.await(CONNECT_WAIT_CHECK_MS, TimeUnit.MILLISECONDS)) {
                    if (waiting.isCanceled()) {
                        throw new DBException(CONNECT_CANCELED);
                    }
                }
            } catch (InterruptedException e) {
                if (!waiting.isCanceled()) {
                    Thread.currentThread().interrupt();
                }
                throw new DBException(CONNECT_CANCELED, e);
            }
        }
    }

    /**
     * @return null when a connect or disconnect is in progress
     */
    @Nullable
    private ConnectionChange beginConnectionChange(boolean connect, @NotNull DBRProgressMonitor monitor) {
        synchronized (connectionChangeLock) {
            if (connectionChange != null) {
                return null;
            }
            ConnectionChange change = new ConnectionChange(connect, monitor);
            connectionChange = change;
            return change;
        }
    }

    private void endConnectionChange(@NotNull ConnectionChange change) {
        connectionChange = null;
        change.finished.countDown();
    }

    /**
     * Waits while another thread connects or disconnects this connection. There is only one connect at a time: a caller
     * that comes during it gets its result, and connects itself when that connect ended for a reason of its own caller
     * or a disconnect ended. Never waits in the thread of the change itself (a nested call) nor in the event dispatch
     * thread (the connect may need it for a question): the result is false there.
     */
    @Override
    public boolean connect(@NotNull DBRProgressMonitor monitor, boolean initialize, boolean reflect) throws DBException {
        boolean detachedProcess = DBWorkbench.getPlatform().getApplication().isDetachedProcess();
        boolean succeeded = false;
        ConnectionChange change;
        while (true) {
            ConnectionChange running;
            synchronized (connectionChangeLock) {
                running = connectionChange;
                if (running == null) {
                    if (isConnected()) {
                        log.debug("Already connected");
                        connectCredentials = null;
                        return true;
                    }
                    change = beginConnectionChange(true, monitor);
                    break;
                }
            }
            if (running.thread == Thread.currentThread() || EventQueue.isDispatchThread()) {
                log.debug("Can't connect - connect/disconnect is in progress");
                return false;
            }
            running.await(monitor);
            if (running.connect && !running.succeeded && !running.isEndedByCaller()) {
                if (running.error == null) {
                    // The user canceled the question for the login
                    return false;
                }
                if (running.error instanceof DBException e) {
                    throw e;
                }
                throw new DBException("Internal error connecting to " + getName(), running.error);
            }
        }
        try {
            getDriver().validateFilesPresence(monitor, this);

            this.dataSource = openConnectionDetached(monitor, detachedProcess);
            succeeded = this.dataSource != null;
            if (!succeeded) {
                if (!detachedProcess) {
                    updateDataSourceObject(succeeded, DBPEvent.Action.BEFORE_CONNECT);
                }

                try {
                    // Open local connection
                    succeeded = connect0(monitor, initialize, reflect);
                } finally {
                    if (!detachedProcess) {
                        updateDataSourceObject(succeeded, DBPEvent.Action.AFTER_CONNECT);
                    }
                }
            }

            if (succeeded) {
                connectMonitor = new WeakReference<>(monitor);
            }
            return succeeded;
        } catch (Throwable e) {
            change.error = e;
            throw e;
        } finally {
            // The typed login was for this connect only: a later connect without it asks again
            connectCredentials = null;
            change.succeeded = succeeded;
            endConnectionChange(change);

            if (!detachedProcess) {
                updateDataSourceObject(succeeded, DBPEvent.Action.OBJECT_UPDATE);
            }
        }
    }

    @Override
    public boolean isOpenedByAnother(@NotNull DBRProgressMonitor monitor) {
        WeakReference<DBRProgressMonitor> opener = connectMonitor;
        return opener == null || opener.get() != monitor;
    }

    @Nullable
    protected DBPDataSource openConnectionDetached(@NotNull DBRProgressMonitor monitor, boolean detachedProcess) throws DBException {
        return null;
    }

    private boolean connect0(DBRProgressMonitor monitor, boolean initialize, boolean reflect) throws DBException {
        log.debug("Connect with '" + getName() + "' (" + getId() + ")");

        resolveSecretsIfNeeded();

        String forceSecretId = getPreferenceStore().getString(DBPConnectionConfiguration.PROP_SECRET_SUBJECT_ID);
        if (isSharedCredentials() && (!isSharedCredentialsSelected() || CommonUtils.isNotEmpty(forceSecretId))) {
            var sharedCreds = listSharedCredentialFromCache();
            if (CommonUtils.isNotEmpty(forceSecretId)) {
                DBSSecretValue found = null;
                for (DBSSecretValue secret : sharedCreds) {
                    if (forceSecretId.equals(secret.getSubjectId())) {
                        log.debug("Shared credentials forced by preference - use: " + secret.getDisplayName());
                        found = secret;
                        break;
                    }
                }
                if (found == null) {
                    throw new DBException("Shared credentials with subject ID '" + forceSecretId + "' not found");
                }
                setSelectedSharedCredentials(found);
            } else if (!CommonUtils.isEmpty(sharedCreds)) {
                log.debug("Shared credentials not selected - use first one: " + sharedCreds.getFirst().getDisplayName());
                setSelectedSharedCredentials(sharedCreds.getFirst());
                monitor.subTask("Use first available shared credentials");
            } else {
                log.debug("Shared credentials not found - attempt to connect as is");
            }
        }

        resolvedConnectionInfo = new DBPConnectionConfiguration(connectionInfo);
        connectedPolicyVerdict = DBPCompanyPolicy.getCurrent().judge(this, driver, connectionInfo);
        // Update auth properties if possible
        lastConnectionError = null;
        unansweredLogin = null;
        try {
            // Before anything runs or is sent
            DBWNetworkProfile networkProfile = findNetworkProfile();
            processEvents(monitor, DBPConnectionEventType.BEFORE_CONNECT);

            // 1. Get credentials from origin
            boolean authProvidedFromOrigin = false;
            DBPDataSourceOrigin dsOrigin = getOrigin();
            if (dsOrigin instanceof DBACredentialsProvider cp) {
                String originID = dsOrigin.getType() +
                    (dsOrigin.getSubType() == null ? "" : ("/" + dsOrigin.getSubType()));
                monitor.beginTask("Read auth parameters from " + originID, 1);
                try {
                    authProvidedFromOrigin = cp.provideAuthParameters(monitor, this, resolvedConnectionInfo);
                    if (authProvidedFromOrigin) {
                        log.debug("Auth parameters were provided by origin " + originID);
                    }
                } finally {
                    monitor.done();
                }
            }
            resolvePropertiesFromProfile(networkProfile);

            // 2. Get credentials from global provider
            if (!authProvidedFromOrigin) {
                boolean authProvidedFromCredProvider = true;
                DBACredentialsProvider authProvider = registry.getAuthCredentialsProvider();
                if (authProvider != null) {
                    authProvidedFromCredProvider = authProvider.provideAuthParameters(monitor, this, resolvedConnectionInfo);
                } else {
                    // 3. Use legacy password provider
                    if (!isSavePassword() && !getDriver().isAnonymousAccess()) {
                        DBPAuthInfo typedCredentials = connectCredentials;
                        if (typedCredentials != null) {
                            // Typed for this connect: kept where a password typed into the prompt goes (the runtime
                            // copy, never saved), so it lives until disconnect like that one
                            if (typedCredentials.getUserName() != null) {
                                resolvedConnectionInfo.setUserName(typedCredentials.getUserName());
                            }
                            resolvedConnectionInfo.setUserPassword(typedCredentials.getUserPassword());
                        } else {
                            // Ask for password
                            authProvidedFromCredProvider = askForPassword(this, null, DBWTunnel.AuthCredentials.CREDENTIALS);
                        }
                    }
                }
                if (!authProvidedFromCredProvider) {
                    // Auth parameters were canceled
                    return false;
                }
            }

            patchConnectionProperties(monitor, resolvedConnectionInfo);

            // Handle tunnelHandler
            // Open tunnelHandler and replace connection info with new one
            this.proxyHandler = null;
            this.tunnelHandler = null;
            DBWHandlerConfiguration tunnelConfiguration = null, proxyConfiguration = null;
            for (DBWHandlerConfiguration handler : resolvedConnectionInfo.getHandlers()) {
                if (handler.isEnabled()) {
                    // Set driver explicitly.
                    // Handler config may have null driver if it was copied from profile config.
                    handler.setDataSource(this);

                    if (handler.getType() == DBWHandlerType.TUNNEL) {
                        tunnelConfiguration = handler;
                    } else if (handler.getType() == DBWHandlerType.PROXY) {
                        proxyConfiguration = handler;
                    }
                }
            }

            String target = getActualConnectionConfiguration().getUrl();
            if (CommonUtils.isEmpty(target)) {
                target = getName();
            }
            monitor.beginTask("Connect to " + target, tunnelConfiguration != null ? 3 : 2);

            // Use ds exclusive lock to initialize network handlers
            Object dsLock = exclusiveLock.acquireExclusiveLock();
            try {
                // Setup proxy handler
                if (proxyConfiguration != null) {
                    monitor.subTask("Initialize proxy");
                    proxyHandler = proxyConfiguration.createHandler(DBWNetworkHandler.class);
                    proxyHandler.initializeHandler(monitor, proxyConfiguration, resolvedConnectionInfo);
                }

                if (tunnelConfiguration != null) {
                    monitor.subTask("Initialize tunnel");
                    resolvedConnectionInfo = initTunnelHandler(monitor, tunnelConfiguration, resolvedConnectionInfo);
                    if (resolvedConnectionInfo == null) {
                        return false;
                    }
                    monitor.worked(1);
                }

                monitor.subTask("Connect to data source");

                openDataSource(monitor, initialize);

                if (monitor.isCanceled()) {
                    // A driver may return successfully after ignoring interruption during initialization.
                    // Throw so the connection failure path releases the partially initialized data source.
                    throw new DBException(CONNECT_CANCELED);
                }

                if (dataSource != null) {
                    DBPDataSourceInfo info = dataSource.getInfo();
                    log.debug(
                        "Connected to a datasource: id='%s', databaseProductName='%s', databaseProductVersion='%s', driverName='%s', driverVersion='%s'."
                        .formatted(
                            id,
                            info.getDatabaseProductName(),
                            info.getDatabaseProductVersion(),
                            info.getDriverName(),
                            info.getDriverVersion())
                    );
                } else {
                    log.debug("Connected to datasource with id=" + id);
                }

                this.connectFailed = false;
                this.refusedLogin = null;
            } finally {
                exclusiveLock.releaseExclusiveLock(dsLock);
            }

            processEvents(monitor, DBPConnectionEventType.AFTER_CONNECT);

            return true;
        } catch (Throwable e) {
            terminateChildProcesses();
            handleConnectError(e);
            lastConnectionError = e.getMessage();
            //log.debug("Connection failed (" + getId() + ")", e);
            if (dataSource != null) {
                try {
                    dataSource.shutdown(monitor);
                } catch (Exception e1) {
                    log.debug("Error closing failed connection", e1);
                } finally {
                    dataSource = null;
                }
            }

            closeTunnelHandler(monitor);
            if (isSharedCredentials()) {
                this.resetAllSecrets();
            }
            proxyHandler = null;
            // Failed
            if (!CommonUtils.hasCause(e, DBCDriverLicenseException.class)) {
                connectFailed = true;
            }
            String missingPassword = getMissingPassword(e);
            if (missingPassword != null) {
                // The reason is also the innermost cause, which is what the script tasks report. As a refused question it lets
                // a connect of the user that waited for this one ask for the password itself
                DBException failure = new DBException(missingPassword, new DBRQuestionRefusedException(missingPassword));
                failure.addSuppressed(e);
                throw failure;
            }
            if (e instanceof DBException) {
                throw (DBException) e;
            } else {
                throw new DBException("Internal error connecting to " + getName(), e);
            }
        } finally {
            monitor.done();
        }
    }

    @Nullable
    protected DBPConnectionConfiguration initTunnelHandler(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBWHandlerConfiguration tunnelConfiguration,
        @NotNull DBPConnectionConfiguration connectionInfo
    ) throws DBException {
        // SSH tunneling can be disabled in multi-user apps
        DBPWorkspace workspace = getProject().getWorkspace();
        if (!workspace.supportsRealmFeature(DBAPermissionRealm.FEATURE_SSH_TUNNELING)) {
            throw new DBException(
                "SSH tunneling is required for this connection, but it is currently disabled. Please contact your administrator.");
        }

        tunnelHandler = tunnelConfiguration.createHandler(DBWTunnel.class);
        try {
            // Jump servers are connected before the tunnel's own server, so their credentials are asked first, in that order
            if (!askForJumpServerPasswords(this, tunnelHandler, tunnelConfiguration)) {
                tunnelHandler = null;
                return null;
            }
            // Asked also when "Save password" is on: the handler knows whether the saved value is there
            // (an empty saved password is asked, not sent)
            DBWTunnel.AuthCredentials rc = tunnelHandler.getRequiredCredentials(tunnelConfiguration);
            if (rc != DBWTunnel.AuthCredentials.NONE) {
                if (!askForPassword(this, tunnelConfiguration, rc)) {
                    tunnelHandler = null;
                    return null;
                }
            }
            // We need to resolve jump server differently due to it being a part of ssh configuration
            DBExecUtils.startContextInitiation(this);
            try {
                DBPDataSourceProvider dataSourceProvider = driver.getDataSourceProvider();
                if (dataSourceProvider instanceof DBWHandlerConfigurator) {
                    ((DBWHandlerConfigurator) dataSourceProvider).activateHandler(tunnelHandler, connectionInfo, tunnelConfiguration);
                }
                return tunnelHandler.initializeHandler(monitor, tunnelConfiguration, connectionInfo);
            } finally {
                DBExecUtils.finishContextInitiation(this);
            }
        } catch (Exception e) {
            throw new DBCException("Error initializing tunnel", e);
        }
    }

    protected void closeTunnelHandler(@NotNull DBRProgressMonitor monitor) {
        if (tunnelHandler != null) {
            try {
                tunnelHandler.closeTunnel(monitor);
            } catch (Throwable e) {
                log.error("Error closing tunnel", e);
            } finally {
                tunnelHandler = null;
            }
        }
    }

    protected void handleConnectError(@NotNull Throwable e) {

    }


    protected void patchConnectionProperties(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPConnectionConfiguration resolvedConnectionInfo
    ) throws DBException {

    }

    private void terminateChildProcesses() {
        synchronized (childProcesses) {
            for (Iterator<DBRProcessDescriptor> iter = childProcesses.iterator(); iter.hasNext(); ) {
                DBRProcessDescriptor process = iter.next();
                if (process.isRunning() && process.getCommand().isTerminateAtDisconnect()) {
                    process.terminate();
                }
                iter.remove();
            }
        }
    }

    /**
     * The network profile this connection uses. Without it the login would go out past the profile's tunnel, proxy or SSL
     * settings, so a connection whose profile is not there does not open.
     *
     * @return null if the connection uses no profile
     */
    @Nullable
    private DBWNetworkProfile findNetworkProfile() throws DBException {
        String profileName = connectionInfo.getConfigProfileName();
        if (CommonUtils.isEmpty(profileName)) {
            return null;
        }
        DBWNetworkProfile profile = DBWUtils.getNetworkProfile(this);
        if (profile == null) {
            Throwable readError = registry.getNetworkProfiles().getReadError();
            if (readError != null) {
                DBException error = new DBException(NLS.bind(RegistryMessages.connection_network_profile_unread, profileName));
                // Not the cause: a scheduled run shows only the last cause, which does not name the profile
                error.addSuppressed(readError);
                throw error;
            }
            throw new DBException(NLS.bind(RegistryMessages.connection_network_profile_missing, profileName));
        }
        return profile;
    }

    private void resolvePropertiesFromProfile(@Nullable DBWNetworkProfile profile) throws DBException {
        DBSSecretController secretController = getProject().isUseSecretStorage() ?
            DBSSecretController.getProjectSecretController(getProject()) : null;
        // Update config from profile
        if (profile != null) {
            if (secretController != null) {
                profile.resolveSecrets(secretController);
            } else if (profile.isGlobal() && !DBWorkbench.isMultiuserOrDistributed()) {
                // Global profile secrets are stored in global secret controller for desktop apps
                profile.resolveSecrets(DBSSecretController.getGlobalSecretController());
            }
            for (DBWHandlerConfiguration handlerCfg : profile.getConfigurations()) {
                if (handlerCfg.isEnabled()) {
                    resolvedConnectionInfo.updateHandler(new DBWHandlerConfiguration(handlerCfg));
                }
            }
        }
        // Process variables
        if (preferenceStore.getBoolean(ModelPreferences.CONNECT_USE_ENV_VARS)) {
            IVariableResolver variableResolver = new DataSourceVariableResolver(
                this, this.resolvedConnectionInfo);
            this.resolvedConnectionInfo.resolveDynamicVariables(variableResolver);
        }

    }

    protected void resolveSecretsIfNeeded() throws DBException {
        if (secretsResolved || !getProject().isUseSecretStorage()) {
            return;
        }
        if (registry.getDataSource(getId()) == null) {
            // Datasource not saved yet - secrets are unavailable
            return;
        }
        var secretController = DBSSecretController.getProjectSecretController(getProject());
        resolveSecrets(secretController);
    }

    public void openDataSource(DBRProgressMonitor monitor, boolean initialize) throws DBException {
        final DBPDataSourceProvider provider = driver.getDataSourceProvider();
        final DBPDataSourceProviderSynchronizable providerSynchronizable = GeneralUtils.adapt(provider, DBPDataSourceProviderSynchronizable.class);

        if (providerSynchronizable != null && providerSynchronizable.isSynchronizationEnabled(this)) {
            try {
                monitor.beginTask("Synchronize local data source", 1);
                providerSynchronizable.syncLocalDataSource(monitor, this);
                monitor.worked(1);
            } catch (DBException e) {
                DBWorkbench.getPlatformUI().showError(
                    RegistryMessages.dialog_data_source_synchronization_fail_title,
                    NLS.bind(RegistryMessages.dialog_data_source_synchronization_fail_local_message, getName()),
                    e
                );
                throw e;
            } finally {
                monitor.done();
            }
        }

        this.dataSource = provider.openDataSource(monitor, this);
        this.connectTime = new Date();
        monitor.worked(1);

        if (initialize) {
            monitor.subTask("Initialize data source");
            // Disable manual commit for init stage (because it may produce errors and modify transaction scope)
            boolean revertMetaToManualCommit = false;
            try (DBCSession session = DBUtils.openMetaSession(monitor, this, "Read server information")) {
                DBCTransactionManager txnManager = DBUtils.getTransactionManager(session.getExecutionContext());
                if (txnManager != null && !txnManager.isAutoCommit()) {
                    try {
                        txnManager.setAutoCommit(monitor, true);
                        revertMetaToManualCommit = true;
                    } catch (Throwable e) {
                        log.debug("Cannot set auto-commit flag: " + e.getMessage());
                    }
                }

                try {
                    dataSource.initialize(monitor);
                    dataSource.getSQLDialect().afterDataSourceInitialization(dataSource);
                } catch (Throwable e) {
                    log.error("Error initializing datasource", e);
                    throw e;
                }
                if (revertMetaToManualCommit) {
                    txnManager.setAutoCommit(monitor, false);
                }
            }
            DBCExecutionContext mainContext = DBUtils.getDefaultContext(dataSource, false);
            DBCExecutionContextDefaults<?, ?> defaults = mainContext == null ? null : mainContext.getContextDefaults();
            this.startDefaults = defaults == null ? null : defaults.getCachedDefault();
        }
    }

    private void processEvents(DBRProgressMonitor monitor, DBPConnectionEventType eventType) throws DBException {
        DBPConnectionConfiguration info = getActualConnectionConfiguration();
        DBRShellCommand command = info.getEvent(eventType);
        if (command != null && command.isEnabled()) {
            final DBRShellCommandLine resolvedCommand = new DBRShellCommandLine(command, getVariablesResolver(true));
            UIServiceShellCommands.validate(
                resolvedCommand, UIServiceShellCommands.getConnectionScope(this), createApprovalContext(eventType));
            final DBRProcessDescriptor processDescriptor = new DBRProcessDescriptor(resolvedCommand);

            monitor.subTask("Execute process " + processDescriptor.getName());
            DBWorkbench.getPlatformUI().executeProcess(processDescriptor);

            {
                // Run output grab job
                new AbstractJob(processDescriptor.getName() + ": output reader") {
                    @NotNull
                    @Override
                    protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                        try {
                            String output = processDescriptor.dumpErrors();
                            log.debug("Process error output:\n" + output);
                        } catch (Exception e) {
                            log.debug(e);
                        }
                        return Status.OK_STATUS;
                    }
                }.schedule();
            }

            if (command.isWaitProcessFinish()) {
                int resultCode;
                if (command.getWaitProcessTimeoutMs() >= 0) {
                    resultCode = processDescriptor.waitFor(command.getWaitProcessTimeoutMs());
                } else {
                    resultCode = processDescriptor.waitFor();
                }
                log.debug(processDescriptor.getName() + " result code: " + resultCode);
            }
            addChildProcess(processDescriptor);
        }

        for (DataSourceHandlerDescriptor handlerDesc : DataSourceProviderRegistry.getInstance().getDataSourceHandlers()) {
            switch (eventType) {
                case BEFORE_CONNECT -> handlerDesc.getInstance().beforeConnect(monitor, this);
                case AFTER_DISCONNECT -> handlerDesc.getInstance().beforeDisconnect(monitor, this);
            }
        }
    }

    @NotNull
    private Map<String, String> createApprovalContext(@NotNull DBPConnectionEventType eventType) {
        Map<String, String> context = new LinkedHashMap<>();
        context.put(RegistryMessages.connection_add_shell_cmd_context_project, getProject().getName());
        context.put(RegistryMessages.connection_add_shell_cmd_context_data_source, getName());
        context.put(RegistryMessages.connection_add_shell_cmd_context_event_type, eventType.getTitle());
        return context;
    }

    @Override
    public boolean disconnect(@NotNull final DBRProgressMonitor monitor) {
        return disconnect(monitor, true);
    }

    private boolean disconnect(final DBRProgressMonitor monitor, boolean reflect) {
        if (dataSource == null) {
            log.error("Datasource is not connected");
            return true;
        }
        ConnectionChange change = beginConnectionChange(false, monitor);
        if (change == null) {
            log.error("Connect/disconnect is in progress");
            return false;
        }

        try {
            releaseDataSourceUsers(monitor);
        } catch (Throwable e) {
            endConnectionChange(change);
            throw e;
        }
        try {
            monitor.beginTask("Disconnect from '" + getName() + "'", 5 + dataSource.getAvailableInstances().size());

            processEvents(monitor, DBPConnectionEventType.BEFORE_DISCONNECT);

            monitor.worked(1);

            final var provider = driver.getDataSourceProvider();
            final var providerSynchronizable = GeneralUtils.adapt(provider, DBPDataSourceProviderSynchronizable.class);

            if (providerSynchronizable != null && providerSynchronizable.isSynchronizationEnabled(this)) {
                if (!providerSynchronizable.isLocalDataSourceSynchronized(monitor, this)) {
                    try {
                        monitor.beginTask("Synchronize remote data source", 1);
                        providerSynchronizable.syncRemoteDataSource(monitor, this);
                        monitor.worked(1);
                    } catch (DBException e) {
                        DBWorkbench.getPlatformUI().showError(
                            RegistryMessages.dialog_data_source_synchronization_fail_title,
                            NLS.bind(RegistryMessages.dialog_data_source_synchronization_fail_remote_message, dataSource.getName()),
                            e
                        );
                        throw e;
                    } finally {
                        monitor.done();
                    }
                }
            }

            // Close datasource
            monitor.subTask("Close connection");
            if (dataSource != null) {
                dataSource.shutdown(monitor);
            }
            closeConnectionDetached();
            monitor.worked(1);

            // Close tunnelHandler
            if (tunnelHandler != null) {
                monitor.subTask("Close tunnel");
                closeTunnelHandler(monitor);
            }
            monitor.worked(1);

            proxyHandler = null;

            processEvents(monitor, DBPConnectionEventType.AFTER_DISCONNECT);

            monitor.worked(1);

            monitor.done();

            return true;
        } catch (Exception e) {
            log.error("Error during datasource disconnect", e);
            return false;
        } finally {
            // Terminate child processes
            terminateChildProcesses();

            this.dataSource = null;
            this.resolvedConnectionInfo = null;
            // Reset resolved secrets
            resetAllSecrets();

            this.connectTime = null;
            this.startDefaults = null;

            if (reflect) {
                // Reflect UI
                updateDataSourceObject(false, DBPEvent.Action.OBJECT_UPDATE);
            }

            endConnectionChange(change);
            log.debug("Disconnected (" + getId() + ")");
        }
    }

    protected boolean closeConnectionDetached() {
        return false;
    }

    private void releaseDataSourceUsers(DBRProgressMonitor monitor) {
        List<DBPDataSourceTask> usersStamp;
        synchronized (users) {
            usersStamp = new ArrayList<>(users);
        }

        int jobCount = 0;
        // Save all unsaved data
        for (DBPDataSourceTask user : usersStamp) {
            if (user instanceof Job) {
                jobCount++;
            }
            if (user instanceof DBPDataSourceAcquirer) {
                ((DBPDataSourceAcquirer) user).beforeDisconnect();
            }
        }
        if (jobCount > 0) {
            monitor.beginTask("Waiting for all active tasks to finish", jobCount);
            // Stop all jobs
            for (DBPDataSourceTask user : usersStamp) {
                if (user instanceof Job job) {
                    monitor.subTask("Stop '" + job.getName() + "'");
                    if (job.getState() == Job.RUNNING) {
                        job.cancel();
                        try {
                            // Wait for 3 seconds
                            for (int i = 0; i < 30; i++) {
                                Thread.sleep(100);
                                if (job.getState() != Job.RUNNING) {
                                    break;
                                }
                            }
                        } catch (InterruptedException e) {
                            // its ok, do nothing
                        }
                    }
                    monitor.worked(1);
                }
            }
            monitor.done();
        }
    }

    @Override
    public boolean reconnect(@NotNull final DBRProgressMonitor monitor)
        throws DBException {
        return reconnect(monitor, true);
    }

    public boolean reconnect(final DBRProgressMonitor monitor, boolean reflect)
        throws DBException {
        if (isConnecting()) {
            log.debug("Can't reconnect - connect/disconnect is in progress");
            return false;
        }
        if (isConnected() && !disconnect(monitor, reflect)) {
            return false;
        }
        return connect(monitor, true, reflect);
    }

    @Override
    public Collection<DBPDataSourceTask> getTasks() {
        synchronized (users) {
            return new ArrayList<>(users);
        }
    }

    @Override
    public void acquire(@NotNull DBPDataSourceTask user) {
        synchronized (users) {
            if (users.contains(user)) {
                log.debug("Datasource user '" + user + "' already registered in datasource '" + getName() + "'");
            } else {
                users.add(user);
            }
        }
    }

    @Override
    public void release(@NotNull DBPDataSourceTask user) {
        synchronized (users) {
            if (!users.remove(user)) {
                if (!isDisposed()) {
                    log.debug("Datasource user '" + user + "' is not registered in datasource '" + getName() + "'");
                }
            }
        }
    }

    @Override
    public void fireEvent(@NotNull DBPEvent event) {
        registry.notifyDataSourceListeners(event);
    }

    @NotNull
    @Override
    public Map<String, String> getTags() {
        return new LinkedHashMap<>(tags);
    }

    public void setTags(Map<String, String> tags) {
        this.tags.clear();
        this.tags.putAll(tags);
    }

    @Nullable
    @Override
    public String getTagValue(@NotNull String tagName) {
        return tags.get(tagName);
    }

    @Override
    public void setTagValue(@NotNull String tagName, @Nullable String tagValue) {
        tags.put(tagName, tagValue);
    }

    @Nullable
    @Override
    public <T> T getExtension(@NotNull String name) {
        return (T) extensions.get(name);
    }

    @Override
    public void setExtension(@NotNull String name, @Nullable Object value) {
        if (value == null) {
            this.extensions.remove(name);
        } else {
            this.extensions.put(name, value);
        }
    }

    @NotNull
    public Map<String, Object> getExtensions() {
        return extensions;
    }

    public void setExtensions(Map<String, Object> extensions) {
        this.extensions.clear();
        this.extensions.putAll(extensions);
    }

    @NotNull
    @Override
    public DBDDataFormatterProfile getDataFormatterProfile() {
        if (this.formatterProfile == null) {
            this.formatterProfile = new DataFormatterProfile(getId(), preferenceStore);
        }
        return this.formatterProfile;
    }

    @Override
    public boolean isUseNativeDateTimeFormat() {
        return getPreferenceStore().getBoolean(ModelPreferences.RESULT_NATIVE_DATETIME_FORMAT);
    }

    @Override
    public boolean isUseNativeNumericFormat() {
        return getPreferenceStore().getBoolean(ModelPreferences.RESULT_NATIVE_NUMERIC_FORMAT);
    }

    @Override
    public boolean isUseScientificNumericFormat() {
        return getPreferenceStore().getBoolean(ModelPreferences.RESULT_SCIENTIFIC_NUMERIC_FORMAT);
    }

    @NotNull
    @Override
    public DBDValueHandler getDefaultValueHandler() {
        if (dataSource instanceof DBDFormatSettings) {
            return ((DBDFormatSettings) dataSource).getDefaultValueHandler();
        }
        return DefaultValueHandler.INSTANCE;
    }

    @NotNull
    @Override
    public DataSourcePreferenceStore getPreferenceStore() {
        return preferenceStore;
    }

    @Override
    public void resetPassword() {
        connectionInfo.setUserPassword(null);
        ObjectPropertyDescriptor.extractAnnotations(
                null,
                ObjectPropertyDescriptor.getObjectClass(connectionInfo.getAuthModel().createCredentials()),
                (o, p) -> true,
                null
            ).stream()
            .filter(ObjectPropertyDescriptor::isPassword)
            .forEach(passwordProperty -> connectionInfo.setAuthProperty(passwordProperty.getKeyName(), null));
    }

    @Nullable
    @Override
    public <T> T getAdapter(@NotNull Class<T> adapter) {
        if (DBPDataSourceContainer.class.isAssignableFrom(adapter)) {
            return adapter.cast(this);
        } else if (adapter == DBPPropertySource.class) {
            PropertyCollector coll = new PropertyCollector(this, true);
            coll.collectProperties();
            if (dataSource != null) {
                int conIndex = 0;
                for (DBSInstance instance : dataSource.getAvailableInstances()) {
                    for (DBCExecutionContext context : instance.getAllContexts()) {
                        conIndex++;
                        coll.addProperty(CATEGORY_CONNECTIONS, "context-" + context.getContextId(), String.valueOf(conIndex), context.getContextName());
                    }
                }
            }
            if (driver.getDefaultDriverLoader().getClassLoader() instanceof URLClassLoader urlClassLoader) {
                final URL[] urls = urlClassLoader.getURLs();
                for (int urlIndex = 0; urlIndex < urls.length; urlIndex++) {
                    Object path = urls[urlIndex];
                    try {
                        path = Paths.get(((URL) path).toURI());
                    } catch (Exception ignored) {
                    }
                    coll.addProperty(CATEGORY_DRIVER_FILES, "driver-file-" + urlIndex, String.valueOf(urlIndex), path);
                }
            }
            return adapter.cast(coll);
        }
        return null;
    }

    @Override
    @NotNull
    public DBPImage getObjectImage() {
        return driver.getPlainIcon();
    }

    @NotNull
    @Override
    public DBSObjectState getObjectState() {
        if (isConnected()) {
            return DBSObjectState.ACTIVE;
        } else if (connectFailed) {
            return DBSObjectState.INVALID;
        } else {
            return DBSObjectState.NORMAL;
        }
    }

    @Override
    public void refreshObjectState(@NotNull DBRProgressMonitor monitor) {
        // just do nothing
    }

    public static String generateNewId(DBPDriver driver) {
        long rnd = new Random().nextLong();
        if (rnd < 0) rnd = -rnd;
        return driver.getId() + "-" + Long.toHexString(System.currentTimeMillis()) + "-" + Long.toHexString(rnd);
    }

    @Property(viewable = true, order = 20, category = CATEGORY_DRIVER)
    public String getPropertyDriverType() {
        return driver.getName();
    }

    @Property(order = 30, category = CATEGORY_SERVER)
    public String getPropertyAddress() {
        // The provider's address, as every other place shows it (an Oracle TNS connection: its network alias)
        return CommonUtils.notEmpty(driver.getDataSourceProvider().getConnectionAddress(connectionInfo));
    }

    @Property(order = 31, category = CATEGORY_SERVER)
    public String getPropertyDatabase() {
        return connectionInfo.getDatabaseName();
    }

    @Property(order = 32, category = CATEGORY_SERVER)
    public String getPropertyURL() {
        return connectionInfo.getUrl();
    }

    @Nullable
    @Property(order = 33, category = CATEGORY_SERVER)
    public String getPropertyServerName() {
        if (dataSource != null) {
            String serverName = dataSource.getInfo().getDatabaseProductName();
            String serverVersion = dataSource.getInfo().getDatabaseProductVersion();
            if (serverName != null) {
                return serverName + (serverVersion == null ? "" : " [" + serverVersion + "]");
            }
        }
        return null;
    }

    @Nullable
    @Property(order = 34, category = CATEGORY_SERVER)
    public Map<String, Object> getPropertyServerDetails() {
        if (dataSource != null) {
            return dataSource.getInfo().getDatabaseProductDetails();
        }
        return null;
    }

    @Nullable
    @Property(order = 21, category = CATEGORY_DRIVER)
    public String getPropertyDriver() {
        if (dataSource != null) {
            String driverName = dataSource.getInfo().getDriverName();
            String driverVersion = dataSource.getInfo().getDriverVersion();
            if (driverName != null) {
                return driverName + (driverVersion == null ? "" : " [" + driverVersion + "]");
            }
        }
        return null;
    }

    @Nullable
    @Property(order = 8)
    public String getPropertyConnectTime() {
        if (connectTime != null) {
            return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(connectTime);
        }
        return null;
    }

    @Property(order = 9)
    public String getPropertyConnectType() {
        return connectionInfo.getConnectionType().getName();
    }

    private void addChildProcess(DBRProcessDescriptor process) {
        synchronized (childProcesses) {
            childProcesses.add(process);
        }
    }

    public void copyFrom(DataSourceDescriptor descriptor) {
        this.origin = descriptor.origin;
        this.filterMap.clear();
        for (FilterMapping mapping : descriptor.getObjectFilters()) {
            this.filterMap.put(mapping.typeName, new FilterMapping(mapping));
        }
        this.virtualModel.copyFrom(descriptor.getVirtualModel());

        this.description = descriptor.description;
        this.tags.putAll(descriptor.tags);
        this.extensions.putAll(descriptor.extensions);
        this.savePassword = descriptor.savePassword;
        this.connectionReadOnly = descriptor.connectionReadOnly;
        this.forceUseSingleConnection = descriptor.forceUseSingleConnection;

        setNavigatorSettings(descriptor.navigatorSettings);
    }

    @Override
    public String toString() {
        return name + " [" + driver + "]";
    }

    public boolean equalSettings(Object obj) {
        if (!(obj instanceof DataSourceDescriptor source)) {
            return false;
        }
        return isLooselyEqualTo(source) && equalConfiguration(source) && equalNavigation(source) &&
            equalInternalConfiguration(source);
    }

    public boolean isLooselyEqualTo(DataSourceDescriptor source) {
        return CommonUtils.equalOrEmptyStrings(this.name, source.name) &&
            CommonUtils.equalOrEmptyStrings(this.description, source.description);
    }

    public boolean equalInternalConfiguration(DataSourceDescriptor source) {
        return CommonUtils.equalObjects(this.extensions, source.extensions);
    }

    public boolean equalConfiguration(DataSourceDescriptor source) {
        return
            CommonUtils.equalObjects(this.savePassword, source.savePassword) &&
                CommonUtils.equalObjects(this.sharedCredentials, source.sharedCredentials) &&
                CommonUtils.equalObjects(this.connectionReadOnly, source.connectionReadOnly) &&
                CommonUtils.equalObjects(this.forceUseSingleConnection, source.forceUseSingleConnection) &&
                CommonUtils.equalObjects(this.navigatorSettings, source.navigatorSettings) &&
                CommonUtils.equalObjects(this.driver, source.driver) &&
                CommonUtils.equalObjects(this.originalDriver, source.originalDriver) &&
                CommonUtils.equalObjects(this.driverSubstitution, source.driverSubstitution) &&
                CommonUtils.equalObjects(this.connectionInfo, source.connectionInfo) &&
                CommonUtils.equalObjects(this.filterMap, source.filterMap) &&
                CommonUtils.equalObjects(this.formatterProfile, source.formatterProfile) &&
                CommonUtils.equalObjects(this.clientHome, source.clientHome) &&
                CommonUtils.equalObjects(this.lockPasswordHash, source.lockPasswordHash) &&
                CommonUtils.equalObjects(this.preferenceStore, source.preferenceStore) &&
                CommonUtils.equalsContents(this.connectionModifyRestrictions, source.connectionModifyRestrictions);
    }

    public boolean equalNavigation(DataSourceDescriptor source) {
        return CommonUtils.equalObjects(this.folder, source.folder);
    }

    @NotNull
    @Override
    public String getProjectId() {
        return getProject().getId();
    }

    @NotNull
    @Override
    public String getSecretObjectId() {
        return getId();
    }

    @NotNull
    public String getSecretValueId() {
        return RMProjectType.getPlainProjectId(getProject()) + DATASOURCE_KEY_PREFIX + getId();
    }

    @NotNull
    @Override
    public String getSecretObjectType() {
        return SMObjectType.datasource.name();
    }

    public static class ContextInfo implements DBPObject {
        private final DBCExecutionContext context;

        public ContextInfo(DBCExecutionContext context) {
            this.context = context;
        }

        @Property(viewable = true, order = 1)
        public String getName() {
            return context.getContextName();
        }

        @Override
        public String toString() {
            return getName();
        }
    }

    @NotNull
    @Override
    public IVariableResolver getVariablesResolver(boolean actualConfig) {
        DBPConnectionConfiguration configuration = actualConfig ? getActualConnectionConfiguration() : getConnectionConfiguration();
        return new DataSourceVariableResolver(this, configuration);
    }

    @NotNull
    @Override
    public DBPDataSourceContainer createCopy(DBPDataSourceRegistry forRegistry) {
        DataSourceDescriptor copy = new DataSourceDescriptor(this, forRegistry, true);
        copy.setId(DataSourceDescriptor.generateNewId(copy.getDriver()));
        return copy;
    }

    @NotNull
    @Override
    public DBPExclusiveResource getExclusiveLock() {
        return exclusiveLock;
    }

    @Override
    public boolean isForceUseSingleConnection() {
        return this.forceUseSingleConnection;
    }

    @Override
    public void setForceUseSingleConnection(boolean value) {
        this.forceUseSingleConnection = value;
    }

    @Nullable
    @Override
    public String getRequiredExternalAuth() {
        var dsOrigin = getOrigin();
        if (dsOrigin instanceof DBPDataSourceOriginExternal externalOrigin) {
            return externalOrigin.getSubType();
        }

        var reqAuthProvider = getConnectionConfiguration().getAuthModelDescriptor().getRequiredAuthProviderId();
        if (!CommonUtils.isEmpty(reqAuthProvider)) {
            return reqAuthProvider;
        }
        if (getConnectionConfiguration().getAuthModel() instanceof DBAAuthModelExternal<?> authModelExternal) {
            return authModelExternal.getRequiredExternalAuth(getConnectionConfiguration());
        }
        return CommonUtils.isEmpty(reqAuthProvider) ? null : reqAuthProvider;
    }

    public static boolean askForPassword(
        @NotNull DataSourceDescriptor dataSourceContainer,
        @Nullable DBWHandlerConfiguration networkHandler,
        @NotNull DBWTunnel.AuthCredentials authType
    ) {
        return askForPassword(dataSourceContainer, networkHandler, "", authType);
    }

    /**
     * Asks for the database login ({@code networkHandler} is {@code null}) or for the credentials of one server of a
     * network handler: its own server ({@code hostPrefix} is empty) or the jump server stored under {@code hostPrefix}.
     * The answer goes into the runtime copy of the settings; "Save password" also writes it into the stored settings.
     */
    private static boolean askForPassword(
        @NotNull DataSourceDescriptor dataSourceContainer,
        @Nullable DBWHandlerConfiguration networkHandler,
        @NotNull String hostPrefix,
        @NotNull DBWTunnel.AuthCredentials authType
    ) {
        DBPConnectionConfiguration actualConfig = dataSourceContainer.getActualConnectionConfiguration();
        DBPConnectionConfiguration connConfig = dataSourceContainer.getConnectionConfiguration();

        if (networkHandler == null) {
            DBAAuthModel<?> authModel = actualConfig.getAuthModel();
            if (!authModel.isCredentialsPromptRequired()) {
                return true;
            }
            if (authModel.getClass() != AuthModelDatabaseNative.class) {
                boolean savedPasswordState = dataSourceContainer.isSavePassword();
                DBPConnectionConfiguration savedConnectionInfo = new DBPConnectionConfiguration(connConfig);
                if (!DBWorkbench.getPlatformUI().promptAuthModelCredentials(dataSourceContainer)) {
                    dataSourceContainer.setSavePassword(savedPasswordState);
                    return false;
                }
                DBPConnectionConfiguration promptConnectionInfo = new DBPConnectionConfiguration(connConfig);
                if (actualConfig != connConfig || !dataSourceContainer.isSavePassword()) {
                    dataSourceContainer.resolvedConnectionInfo = promptConnectionInfo;
                }
                if (dataSourceContainer.isSavePassword()) {
                    try {
                        dataSourceContainer.getRegistry().updateDataSource(dataSourceContainer);
                    } catch (DBException e) {
                        DBWorkbench.getPlatformUI().showError("Error saving datasource", null, e);
                    }
                } else {
                    dataSourceContainer.setConnectionInfo(savedConnectionInfo);
                    dataSourceContainer.setSavePassword(savedPasswordState);
                }
                return true;
            }
        }

        final String prompt = networkHandler != null ?
            NLS.bind(RegistryMessages.dialog_connection_auth_title_for_handler, networkHandler.getTitle()) :
            "'" + dataSourceContainer.getName() + RegistryMessages.dialog_connection_auth_title; //$NON-NLS-1$
        final String user = networkHandler != null ? getHandlerUserName(networkHandler, hostPrefix) : actualConfig.getUserName();
        final String password = networkHandler != null ? getHandlerPassword(networkHandler, hostPrefix) : actualConfig.getUserPassword();
        // A tunnel may pass through jump servers before its own server: the prompt names the server it asks for
        final String host = networkHandler != null ? networkHandler.getStringProperty(hostPrefix + DBWHandlerConfiguration.PROP_HOST) : null;
        final String description = CommonUtils.isEmpty(host) ? null : (CommonUtils.isEmpty(user) ? "" : user + "@") + host + ":" + //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            CommonUtils.notEmpty(networkHandler.getStringProperty(hostPrefix + DBWHandlerConfiguration.PROP_PORT));
        // A handler of the connection's network profile is shared by every connection on that profile and replaces
        // the connection's own handler at each connect (resolvePropertiesFromProfile). Saving the answer into the
        // connection's own handler overwrote the connection's SSH settings and was never read, so it is not offered:
        // the answer is used for this connect only, and the profile keeps its own password (Network Profiles)
        final boolean canSavePassword = !dataSourceContainer.isTemporary() &&
            (networkHandler == null || !isNetworkProfileHandler(dataSourceContainer, networkHandler));

        DBPAuthInfo authInfo;
        try {
            authInfo = askCredentials(dataSourceContainer, authType, prompt, description, user, password, canSavePassword);
        } catch (DBRQuestionRefusedException e) {
            if (dataSourceContainer.isTemporary()) {
                // A test of many connections asks nothing: this one ends here, without a login
                throw e;
            }
            if (CommonUtils.isEmpty(password)) {
                dataSourceContainer.goOnWithoutPassword(networkHandler == null ? null : authType, e);
            }
            authInfo = new DBPAuthInfo(user, password, false);
        } catch (Exception e) {
            log.debug(e);
            authInfo = new DBPAuthInfo(user, password, false);
        }
        if (authInfo == null) {
            return false;
        }

        if (networkHandler != null) {
            setHandlerCredentials(networkHandler, hostPrefix, authInfo.getUserName(), authInfo.getUserPassword());
            setHandlerSavePassword(networkHandler, hostPrefix, authInfo.isSavePassword());
            actualConfig.updateHandler(networkHandler);
        } else {
            if (authType == DBWTunnel.AuthCredentials.CREDENTIALS) {
                actualConfig.setUserName(authInfo.getUserName());
            }
            actualConfig.setUserPassword(authInfo.getUserPassword());
            dataSourceContainer.setSavePassword(authInfo.isSavePassword());
        }
        if (authInfo.isSavePassword()) {
            if (connConfig != actualConfig) {
                // Only what the user entered goes into the stored settings. The runtime copy has its variables resolved
                // (resolvePropertiesFromProfile): saving it, or a user name the user left as shown, wrote a ${var} as
                // its value. A changed user name is what the user typed
                final String typedUser = CommonUtils.equalObjects(authInfo.getUserName(), user) ? null : authInfo.getUserName();
                if (networkHandler != null) {
                    final DBWHandlerConfiguration storedHandler = connConfig.getHandler(networkHandler.getId());
                    if (storedHandler != null) {
                        setHandlerCredentials(storedHandler, hostPrefix, typedUser, authInfo.getUserPassword());
                        setHandlerSavePassword(storedHandler, hostPrefix, true);
                    }
                } else {
                    if (authType == DBWTunnel.AuthCredentials.CREDENTIALS && typedUser != null) {
                        connConfig.setUserName(typedUser);
                    }
                    connConfig.setUserPassword(authInfo.getUserPassword());
                }
            }
            try {
                // Update connection properties
                dataSourceContainer.getRegistry().updateDataSource(dataSourceContainer);
            } catch (DBException e) {
                DBWorkbench.getPlatformUI().showError("Error saving datasource", null, e);
            }
        }

        return true;
    }

    /**
     * A login without a password that is not saved, in a run that can't ask for it. Some servers let it in (an empty password,
     * PostgreSQL trust), so it is tried until the server refuses it once.
     */
    private static final class UnansweredLogin {
        // Resolved: a changed network profile counts as other settings
        private final DBPConnectionConfiguration settings;
        private boolean database;
        private boolean tunnel;
        @Nullable
        private String refusal;

        private UnansweredLogin(@NotNull DBPConnectionConfiguration settings) {
            this.settings = settings;
        }
    }

    /**
     * Returns if the login may be tried without the password.
     *
     * @param tunnelCredentials what the tunnel needs, or null for the database login
     * @throws DBRQuestionRefusedException the one given: this login was refused before, or can't succeed
     */
    private void goOnWithoutPassword(@Nullable DBWTunnel.AuthCredentials tunnelCredentials, @NotNull DBRQuestionRefusedException e) {
        UnansweredLogin login = unansweredLogin;
        if (login == null) {
            login = new UnansweredLogin(new DBPConnectionConfiguration(getActualConnectionConfiguration()));
            UnansweredLogin refused = refusedLogin;
            if (refused != null && refused.settings.equals(login.settings)) {
                unansweredLogin = refused;
                throw e;
            }
            unansweredLogin = login;
        }
        if (tunnelCredentials == null) {
            login.database = true;
        } else if (tunnelCredentials == DBWTunnel.AuthCredentials.PASSWORD) {
            // The passphrase of an encrypted key
            login.refusal = getMissingTunnelPassword();
            throw e;
        } else {
            login.tunnel = true;
        }
    }

    /**
     * What to tell when the connect failed because of a password that is not saved, or null. A refused login is remembered;
     * any other failure (network, timeout) says nothing about the password.
     */
    @Nullable
    private String getMissingPassword(@NotNull Throwable error) {
        UnansweredLogin login = unansweredLogin;
        if (login == null) {
            return null;
        }
        if (login.refusal == null) {
            if (login.tunnel && isTunnelLoginRefused(error)) {
                login.refusal = getMissingTunnelPassword();
            } else if (login.database && (DBExecUtils.isLoginRefused(error) || isPasswordRequested(error))) {
                login.refusal = NLS.bind(RegistryMessages.connect_password_missing, getName());
            } else {
                return null;
            }
            refusedLogin = login;
        }
        return login.refusal;
    }

    /**
     * The PostgreSQL driver hangs up when the server asks for a password and there is none, and reports it as a rejected
     * connection. MySQL servers use that state too, but with an error code (too many connections).
     */
    private static boolean isPasswordRequested(@NotNull Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && "08004".equals(sql.getSQLState()) && sql.getErrorCode() == 0) { //$NON-NLS-1$
                return true;
            }
        }
        return false;
    }

    @NotNull
    private String getMissingTunnelPassword() {
        return NLS.bind(RegistryMessages.connect_tunnel_password_missing, getName());
    }

    /**
     * SSHJ also reports a connection lost during the login with this exception, but with the loss as its cause. Its classes are
     * not visible here. JSch asks before it sends a login, and the refused question ends the connect.
     */
    private static boolean isTunnelLoginRefused(@NotNull Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        return cause.getClass().getSimpleName().equals("UserAuthException"); //$NON-NLS-1$
    }

    /**
     * Whether the connect uses the network profile's configuration of this handler instead of the connection's own
     * (the same rule as {@link #resolvePropertiesFromProfile}: the profile's handler is enabled).
     */
    private static boolean isNetworkProfileHandler(
        @NotNull DataSourceDescriptor dataSourceContainer,
        @NotNull DBWHandlerConfiguration handler
    ) {
        DBWNetworkProfile profile = DBWUtils.getNetworkProfile(dataSourceContainer);
        if (profile == null) {
            return false;
        }
        DBWHandlerConfiguration profileHandler = profile.getConfiguration(handler.getHandlerDescriptor());
        return profileHandler != null && profileHandler.isEnabled();
    }

    /**
     * Asks for the credentials of the tunnel's jump servers that need them, in the order they are connected.
     * The tunnel decides whether a jump server needs them as it does for its own server: it is given the jump server's
     * settings in the place of its own ({@link #getJumpServerConfiguration}).
     */
    private static boolean askForJumpServerPasswords(
        @NotNull DataSourceDescriptor dataSourceContainer,
        @NotNull DBWTunnel tunnel,
        @NotNull DBWHandlerConfiguration configuration
    ) throws DBException {
        // The same list as SSHUtils.loadHostConfigurations: up to the count, ending at the first one not enabled
        final int count = configuration.getIntProperty(DataSourceUtils.PROP_JUMP_SERVER + ".count", Integer.MAX_VALUE); //$NON-NLS-1$
        for (int i = 0; i < count; i++) {
            final String prefix = DataSourceUtils.getJumpServerSettingsPrefix(i);
            if (!configuration.getBooleanProperty(prefix + RegistryConstants.ATTR_ENABLED)) {
                break;
            }
            DBWTunnel.AuthCredentials rc = tunnel.getRequiredCredentials(getJumpServerConfiguration(configuration, prefix));
            if (rc != DBWTunnel.AuthCredentials.NONE && !askForPassword(dataSourceContainer, configuration, prefix, rc)) {
                return false;
            }
        }
        return true;
    }

    /**
     * A jump server's settings in the place of the handler's own server. A jump server is stored under its prefix
     * (SSHUtils.saveHostConfigurations): its user name, password and "Save password" flag in properties of its own.
     */
    @NotNull
    private static DBWHandlerConfiguration getJumpServerConfiguration(
        @NotNull DBWHandlerConfiguration configuration,
        @NotNull String prefix
    ) {
        DBWHandlerConfiguration jumpServer = new DBWHandlerConfiguration(configuration);
        Map<String, Object> properties = new LinkedHashMap<>();
        for (Map.Entry<String, Object> property : configuration.getProperties().entrySet()) {
            if (property.getKey().startsWith(prefix)) {
                properties.put(property.getKey().substring(prefix.length()), property.getValue());
            }
        }
        jumpServer.setProperties(properties);
        Map<String, String> secureProperties = new LinkedHashMap<>();
        for (Map.Entry<String, String> property : configuration.getSecureProperties().entrySet()) {
            if (property.getKey().startsWith(prefix)) {
                secureProperties.put(property.getKey().substring(prefix.length()), property.getValue());
            }
        }
        jumpServer.setSecureProperties(secureProperties);
        jumpServer.setUserName(getHandlerUserName(configuration, prefix));
        jumpServer.setPassword(getHandlerPassword(configuration, prefix));
        // A jump server saved before it had a flag always kept its password: a missing flag means saved
        // (the same rule as SSHUtils.loadHostConfigurations)
        jumpServer.setSavePassword(configuration.getBooleanProperty(prefix + RegistryConstants.ATTR_SAVE_PASSWORD, true));
        return jumpServer;
    }

    /**
     * Writes the "Save password" flag of the handler's own server or of a jump server.
     */
    private static void setHandlerSavePassword(@NotNull DBWHandlerConfiguration handler, @NotNull String hostPrefix, boolean savePassword) {
        if (hostPrefix.isEmpty()) {
            handler.setSavePassword(savePassword);
        } else {
            handler.setProperty(hostPrefix + RegistryConstants.ATTR_SAVE_PASSWORD, savePassword);
        }
    }

    @Nullable
    private static String getHandlerUserName(@NotNull DBWHandlerConfiguration handler, @NotNull String hostPrefix) {
        return hostPrefix.isEmpty() ? handler.getUserName() : handler.getStringProperty(hostPrefix + RegistryConstants.ATTR_NAME);
    }

    @Nullable
    private static String getHandlerPassword(@NotNull DBWHandlerConfiguration handler, @NotNull String hostPrefix) {
        return hostPrefix.isEmpty() ? handler.getPassword() : handler.getSecureProperty(hostPrefix + RegistryConstants.ATTR_PASSWORD);
    }

    /**
     * Writes the credentials of the handler's own server or of a jump server; a {@code null} user name leaves it as it is.
     */
    private static void setHandlerCredentials(
        @NotNull DBWHandlerConfiguration handler,
        @NotNull String hostPrefix,
        @Nullable String userName,
        @Nullable String password
    ) {
        if (hostPrefix.isEmpty()) {
            if (userName != null) {
                handler.setUserName(userName);
            }
            handler.setPassword(password);
        } else {
            if (userName != null) {
                handler.setProperty(hostPrefix + RegistryConstants.ATTR_NAME, userName);
            }
            handler.setSecureProperty(hostPrefix + RegistryConstants.ATTR_PASSWORD, password);
        }
    }

    private static DBPAuthInfo askCredentials(
        @NotNull DataSourceDescriptor dataSourceContainer,
        @NotNull DBWTunnel.AuthCredentials authType,
        String prompt,
        @Nullable String description,
        String user,
        String password,
        boolean canSavePassword)
    {
        DBPAuthInfo authInfo;
        authInfo = DBWorkbench.getPlatformUI().promptUserCredentials(
            prompt,
            description,
            RegistryMessages.dialog_connection_auth_username,
            user,
            authType == DBWTunnel.AuthCredentials.PASSWORD
                ? RegistryMessages.dialog_connection_auth_passphrase
                : RegistryMessages.dialog_connection_auth_password,
            password,
            false,
            canSavePassword
        );
        return authInfo;
    }

    private void updateDataSourceObject(boolean succeeded, DBPEvent.Action action) {
        getRegistry().notifyDataSourceListeners(new DBPEvent(
            action,
            this,
            succeeded));
    }

    /**
     * Saves datasource secret credentials to secret value (json)
     */
    @Nullable
    //TODO move out?
    public String saveToSecret() {
        Map<String, Object> props = new LinkedHashMap<>();

        // Do not convert cached credentials awaiting revocation into a private secret.
        if (isSavePassword() && !sharedCredentialsRevoked) {
            // Primary props
            if (!CommonUtils.isEmpty(connectionInfo.getUserName())) {
                props.put(RegistryConstants.ATTR_USER, connectionInfo.getUserName());
            }
            if (!CommonUtils.isEmpty(connectionInfo.getUserPassword())) {
                props.put(RegistryConstants.ATTR_PASSWORD, connectionInfo.getUserPassword());
            }
            // Additional auth props
            if (!CommonUtils.isEmpty(connectionInfo.getAuthProperties())) {
                props.put(RegistryConstants.TAG_PROPERTIES, connectionInfo.getAuthProperties());
            }
            if (props.isEmpty()) {
                props.put(RegistryConstants.ATTR_EMPTY_DATABASE_CREDENTIALS, true);
            }
            this.secretsContainsDatabaseCreds = true;
        } else {
            this.secretsContainsDatabaseCreds = false;
        }

        //do not store handlers in secret for shared connections
        if (!isSharedCredentials()) {
            // Handlers. If config profile is set then props are saved there
            DBWNetworkProfile activeProfile = CommonUtils.isEmpty(connectionInfo.getConfigProfileName())
                ? null
                : this.getRegistry().getNetworkProfiles().getProfile(
                    connectionInfo.getConfigProfileSource(),
                    connectionInfo.getConfigProfileName()
                );

            List<Map<String, Object>> handlersConfigs = new ArrayList<>();
            for (DBWHandlerConfiguration hc : connectionInfo.getHandlers()) {
                DBWHandlerConfiguration profileConfig = activeProfile == null ?
                    null :
                    activeProfile.getConfiguration(hc.getHandlerDescriptor());
                if (profileConfig == null || !profileConfig.isEnabled()) {
                    Map<String, Object> handlerProps = hc.saveToSecret();
                    if (!handlerProps.isEmpty()) {
                        handlerProps.put(RegistryConstants.ATTR_ID, hc.getId());
                        handlersConfigs.add(handlerProps);
                    }
                }
            }
            if (!handlersConfigs.isEmpty()) {
                props.put(RegistryConstants.TAG_HANDLERS, handlersConfigs);
            }
        }
        if (props.isEmpty()) {
            return null;
        }

        // Info fields (we don't use them anyhow)
        // Add them only if we have real props
        // Add them first (just to make secret easy-to-read during debugging)
        Map<String, Object> propsFull = new LinkedHashMap<>();
        propsFull.put("datasource-name", getName());
        propsFull.put("datasource-driver", getDriver().getFullId());
        propsFull.putAll(props);

        return DBInfoUtils.SECRET_GSON.toJson(propsFull);
    }

    public void loadFromSecret(@Nullable String secretValue) {
        if (secretValue == null) {
            if (DBWorkbench.isDistributed()) {
                // In distributed mode we reset saved password in case of null secret
                connectionInfo.getHandlers().forEach(handler -> {
                    if (connectionInfo.getConfigProfileName() == null) {
                        handler.setSavePassword(false);
                    }
                });
                savePassword = false;
            }
            return;
        }

        Map<String, Object> props;
        try {
            props = JSONUtils.parseMap(DBInfoUtils.SECRET_GSON, new StringReader(secretValue));
        } catch (Exception e) {
            log.error("Error parsing secret value", e);
            return;
        }

        // Primary props
        var dbUserName = JSONUtils.getString(props, RegistryConstants.ATTR_USER);
        var dbPassword = JSONUtils.getString(props, RegistryConstants.ATTR_PASSWORD);
        var dbAuthProperties = JSONUtils.deserializeStringMapOrNull(props, RegistryConstants.TAG_PROPERTIES);
        connectionInfo.setUserName(dbUserName);
        connectionInfo.setUserPassword(dbPassword);
        // Additional auth props
        if (!CommonUtils.isEmpty(dbAuthProperties)) {
            for (Map.Entry<String, String> ap : dbAuthProperties.entrySet()) {
                connectionInfo.setAuthProperty(ap.getKey(), ap.getValue());
            }
        }

        boolean emptyDatabaseCredsSaved = CommonUtils.toBoolean(props.getOrDefault(RegistryConstants.ATTR_EMPTY_DATABASE_CREDENTIALS, false));
        this.secretsContainsDatabaseCreds = props.containsKey(RegistryConstants.ATTR_USER)
            || props.containsKey(RegistryConstants.ATTR_PASSWORD)
            || props.containsKey(RegistryConstants.TAG_PROPERTIES)
            || emptyDatabaseCredsSaved;

        if (DBWorkbench.isDistributed()) {
            // In distributed mode we detect saved password dynamically
            this.savePassword = secretsContainsDatabaseCreds;
        }


        // Handlers
        List<Map<String, Object>> handlerList = JSONUtils.getObjectList(props, RegistryConstants.TAG_HANDLERS);
        Set<String> handlersFromSecret = new HashSet<>(); // secrets do not store all handler configs
        if (!CommonUtils.isEmpty(handlerList)) {
            for (Map<String, Object> handlerMap : handlerList) {
                String handlerId = JSONUtils.getString(handlerMap, RegistryConstants.ATTR_ID);
                if (handlerId == null) {
                    log.warn("Network handler ID is missing in the configuration");
                    continue;
                }
                DBWHandlerConfiguration hc = connectionInfo.getHandler(handlerId);
                if (hc == null) {
                    log.warn("Handler '" + handlerId + "' not found in datasource '" + getId() + "'. Secret configuration will be lost.");
                    continue;
                }
                handlersFromSecret.add(handlerId);
                var hcUsername = JSONUtils.getString(handlerMap, RegistryConstants.ATTR_USER);
                var hcPassword = JSONUtils.getString(handlerMap, RegistryConstants.ATTR_PASSWORD);
                var hcProperties = JSONUtils.deserializeStringMap(handlerMap, RegistryConstants.TAG_PROPERTIES);
                hc.setUserName(hcUsername);
                hc.setPassword(hcPassword);
                hc.setSecureProperties(hcProperties);
                hc.setSavePassword(
                    CommonUtils.isNotEmpty(hcUsername) || CommonUtils.isNotEmpty(hcPassword) || !CommonUtils.isEmpty(hcProperties)
                );
            }
        }
        //private secret contains handlers config, shared - not
        if (!isSharedCredentials()) {
            connectionInfo.getHandlers().forEach(
                handler -> {
                    // password can be stored in config profile, so we don't reset it if config profile is set
                    if (connectionInfo.getConfigProfileName() == null && !handlersFromSecret.contains(handler.getId())) {
                        handler.setSavePassword(false);
                    }
                }
            );
        }
    }

    private void loadFromLegacySecret(DBSSecretController secretController) {
        if (!(secretController instanceof DBSSecretBrowser sBrowser)) {
            return;
        }

        // Datasource props
        String keyPrefix = "datasources/" + getId();
        Path itemPath = Path.of(keyPrefix);
        try {
            for (DBSSecret secret : sBrowser.listSecrets(itemPath.toString())) {
                String secretId = secret.getId();
                String secretValue = secretController.getPrivateSecretValue(secretId);
                switch (secret.getName()) {
                    case RegistryConstants.ATTR_USER -> connectionInfo.setUserName(secretValue);
                    case RegistryConstants.ATTR_PASSWORD -> connectionInfo.setUserPassword(secretValue);
                    default -> connectionInfo.setAuthProperty(secretId, secretValue);
                }
            }
            // Handlers
            for (DBWHandlerConfiguration hc : connectionInfo.getHandlers()) {
                itemPath = Path.of(keyPrefix + "/network/" + hc.getId());
                for (DBSSecret secret : sBrowser.listSecrets(itemPath.toString())) {
                    String secretId = secret.getId();
                    switch (secret.getName()) {
                        case RegistryConstants.ATTR_USER -> hc.setUserName(
                            secretController.getPrivateSecretValue(secretId));
                        case RegistryConstants.ATTR_PASSWORD -> hc.setPassword(
                            secretController.getPrivateSecretValue(secretId));
                        default -> hc.setProperty(
                            secretId,
                            secretController.getPrivateSecretValue(secretId));
                    }
                }
            }
        } catch (DBException e) {
            log.error("Error reading datasource '" + getId() + "' legacy secrets", e);
        }
    }
}
