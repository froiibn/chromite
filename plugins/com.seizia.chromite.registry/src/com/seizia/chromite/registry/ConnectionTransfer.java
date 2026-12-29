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
package com.seizia.chromite.registry;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonWriter;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPDataSourceConfigurationStorage;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPDataSourceFolder;
import com.seizia.chromite.model.app.DBPDataSourceRegistry;
import com.seizia.chromite.model.connection.ConnectionUrlMask;
import com.seizia.chromite.model.connection.DBPAuthModelDescriptor;
import com.seizia.chromite.model.connection.DBPCompanyPolicy;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPConnectionEventType;
import com.seizia.chromite.model.connection.DBPConnectionType;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.connection.DBPDriverConfigurationType;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.impl.auth.AuthModelDatabaseShellCommand;
import com.seizia.chromite.model.impl.auth.AuthModelDatabaseShellCommandCredentials;
import com.seizia.chromite.model.impl.net.SSLHandlerTrustStoreImpl;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.net.DBWHandlerConfiguration;
import com.seizia.chromite.model.net.DBWNetworkProfile;
import com.seizia.chromite.model.net.DBWUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.secret.DBSSecretController;
import com.seizia.chromite.registry.driver.DriverDescriptor;
import com.seizia.chromite.registry.internal.RegistryMessages;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.WholeFileWriter;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Exports connections (with their credentials when asked) to a passphrase-encrypted file and imports them back.
 *
 * 설계:
 * <ul>
 *     <li>새 PC로 옮기는 경로다. 저장된 비밀번호를 OS 보안 저장소로 옮길 계획(사용자 결정 2026-11-07 "A로 한다")에서는 작업 공간을
 *     복사해도 비밀번호가 따라가지 않으므로, 사용자가 정한 암호로 암호화한 파일에 비밀번호를 담아 옮긴다.</li>
 *     <li>연결 설정은 레지스트리의 직렬화기를 그대로 쓴다({@link DataSourceRegistry#saveConfigurationToManager}에 메모리 버퍼
 *     {@link DataSourceConfigurationManagerBuffer}를 넘김). 버퍼는 "secure" 관리자라서 직렬화기가 자격 증명을 파일 대신 JSON 안에 평문으로
 *     쓴다(CloudBeaver의 {@code DataSourceRegistryRM}과 같은 길). 그래서 연결 설정의 모든 항목이 저장 파일과 같은 형식으로 담긴다.</li>
 *     <li>자격 증명은 {@code credentials-config.json}을 읽지 않고 연결 객체에서 다시 채운다({@link SecureCredentials}: 사용자, 저장한
 *     비밀번호, 인증 모델 속성; 네트워크 처리기(SSH, 프록시, SSL)는 사용자, 저장한 비밀번호, 보안 속성). 프로젝트가 비밀 저장소를 쓰면
 *     먼저 비밀 컨트롤러에서 읽는다. 저장 위치가 OS 보안 저장소로 바뀌어도 연결 객체가 같은 값을 주므로 이 기능은 그대로 동작한다.</li>
 *     <li>가져오기는 파일 내용을 따로 만든 임시 레지스트리에 같은 직렬화기로 읽고({@link DataSourceSerializerModern#parseDataSources}),
 *     고른 연결만 복사해 실제 레지스트리의 보통 경로({@link DataSourceRegistry#addDataSource})로 더한다. 그래서 자격 증명은 그때
 *     쓰는 저장소에 저장된다. 실제 레지스트리에 바로 읽어 들이지 않는 것은 그 경로가 파일에 없는 네트워크·인증 프로필을 지우고
 *     같은 ID의 연결을 그 자리에서 바꾸기 때문이다.</li>
 *     <li>드라이버는 ID로만 참조한다(드라이버 정의와 jar는 담지 않는다). 없는 드라이버는 미리 보기에서 알리고, 연결은 저장 파일을
 *     읽을 때와 같이 "없는 드라이버"로 들어온다.</li>
 *     <li>연결된 연결은 바꾸지 않는다(세션과 트랜잭션을 건드리지 않기 위해). "바꾸기"를 고른 연결이 연결 중이면 건너뛰고 결과에 적는다.</li>
 *     <li>고른 것과 들어갈 자리({@link Placement})는 가져오기 파일의 상태로 두고 고를 때마다 다시 정한다. 파일의 JSON은 가져올 때 만드는 사본만
 *     고친다. 그래서 미리 보기에서 자리를 몇 번이든 바꿀 수 있고, 미리 보기와 가져오기가 같은 계산을 쓴다. 자리를 정하지 않은 파일(설정 가져오기,
 *     되돌리기)은 모든 연결을 파일의 그룹 그대로 가져온다.</li>
 *     <li>미리 보기에서 정한 계정({@link ImportFile#setAccount})은 파일의 사용자 이름과 비밀번호를 함께 갈아 끼운다. 하나만 바꾸면 새 사용자 이름이 남의
 *     비밀번호로 로그인을 시도한다. 가져올 때 만드는 연결에만 쓰고, 파일의 JSON에는 쓰지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/connection-transfer.md)
 * - 2026-11-08 다른 도구의 연결({@link ForeignConnectionImport})도 같은 미리 보기·충돌·가져오기를 쓰게 함: 파일을 읽은 뒤의 단계를
 *   {@link #readConfiguration}으로 나눔, 알 수 없는 종류의 연결과 그 대기 드라이버(가져올 때만 등록) (docs/chromite/connection-transfer.md
 *   "다른 도구에서 가져오기")
 * - 2026-11-08 설정 내보내기·가져오기가 쓰도록 파일 내용(바이트)으로 내보내기·읽기({@link #exportConnectionsData}, {@link #readData}),
 *   결과에 가져온·바꾼 연결 ID(가져오기를 되돌릴 때 씀) (docs/chromite/settings-transfer.md)
 * - 2026-12-26 회사 정책의 연결은 내보내지 않고, 가져온 연결로 바꾸지 않음 (작업 740, docs/chromite/company-policy.md)
 * - 2026-12-28 파일에 URL이 없는 연결은 호스트·포트·데이터베이스로 만듦 (작업 945)
 * - 2026-12-28 새로 만드는 그룹에 파일의 설명을 넣음. 이미 있는 그룹은 그대로 둔다 (작업 950)
 * - 2026-12-29 그룹 안으로 가져오기: 파일의 그룹이 그 그룹의 하위 그룹이 된다 (작업 1159)
 * - 2026-12-29 연결을 골라 가져오기, 들어갈 자리와 파일의 그룹 쓰는 방법({@link #setPlacement}), 파일 안에서 겹치는 이름, 고른 연결의
 *   네트워크 프로필만. 한 기존 연결을 두 연결이 바꾸면 앞의 것을 덮어쓰던 것을 고침 (작업 1162)
 * - 2026-12-29 가져온 연결을 끝에 한 번 저장({@link DataSourceRegistry#saveTogether}) (작업 1173)
 * - 2026-12-29 연결이 실행하는 명령과 초기화 SQL({@link ImportEntry#getCommands}, {@link ImportEntry#getInitQueries}): 저장 파일을 읽을 때와 같은
 *   규칙으로 읽는다 (작업 1174, docs/chromite/connection-transfer.md "연결할 때 실행하는 것")
 * - 2026-12-29 가져오기는 고른 연결을 모두 가져오거나 하나도 가져오지 않음: 등록하기 전에 모두 살피고, 거부하면 드라이버와 연결 유형도 남기지 않음.
 *   손상된 연결의 ID는 가져온 연결에 주지 않음 (작업 1203, docs/chromite/connection-files.md)
 * - 2026-12-29 가져올 연결의 계정({@link ImportFile#setAccount}), 파일의 사용자 이름과 인증 방식, 연결이 쓰는 이 PC의 파일
 *   ({@link ImportEntry#getFiles}) (작업 1163, docs/chromite/connection-transfer.md "계정", "이 PC의 파일")
 * - 2026-12-29 연결이 쓰는 전역 네트워크 프로필도 내보냄. 같은 이름의 프로필이 있으면 설정을 비교하고({@link NetworkProfileImport}), 없는 프로필을
 *   결과에 적음. 비밀번호를 뺀 파일에 처리기 속성에 있는 비밀도 넣지 않음 (작업 1266, docs/chromite/connection-transfer.md "네트워크 프로필")
 * - 2026-12-29 기존 연결에서 바뀌는 것({@link ImportEntry#getChanges}). 고르지 않은 연결도 같은 이름의 기존 연결을 찾는다 (작업 1164, docs/chromite/connection-transfer.md "기존 연결과 비교")
 * - 2026-12-29 새 드라이버를 저장하지 못하면 메모리에도 남기지 않음: 다시 가져올 때 이미 있는 것으로 보여 저장되지 않았다 (작업 1261)
 * - 2026-12-29 내보내기가 실패해도 있던 파일이 남음({@link WholeFileWriter}): 먼저 비우고 썼다
 *   (작업 1267, docs/chromite/settings-files.md "내보낸 파일")
 */
public final class ConnectionTransfer {

    private static final Log log = Log.getLog(ConnectionTransfer.class);

    private static final String PAYLOAD_CREATED = "created"; //$NON-NLS-1$
    private static final String PAYLOAD_SECRETS = "secrets"; //$NON-NLS-1$
    private static final String PAYLOAD_CONFIGURATION = "configuration"; //$NON-NLS-1$

    // Sections of the data source configuration (DataSourceSerializerModern)
    static final String CFG_FOLDERS = "folders"; //$NON-NLS-1$
    static final String CFG_CONNECTIONS = "connections"; //$NON-NLS-1$
    static final String CFG_CONFIGURATION = "configuration"; //$NON-NLS-1$
    static final String CFG_CREDENTIALS = "credentials"; //$NON-NLS-1$
    static final String CFG_NETWORK_PROFILES = "network-profiles"; //$NON-NLS-1$
    static final String CFG_CONNECTION_TYPES = "connection-types"; //$NON-NLS-1$
    static final String CFG_CONFIG_PROFILE = "config-profile"; //$NON-NLS-1$
    static final String CFG_CONFIG_PROFILE_SOURCE = "config-profile-source"; //$NON-NLS-1$
    /**
     * Sections that are not part of the chosen connections: project-wide auth profiles and saved filters, and custom driver
     * definitions (drivers travel by ID only; their library paths are local).
     */
    private static final List<String> CFG_DROPPED_SECTIONS = List.of("auth-profiles", "saved-filters", "drivers"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    // Properties that name a file: the driver's own, the Oracle network folder (OracleConstants) and the wallet, the SSL handlers'
    // (the last three are PostgreConstants). Those bundles depend on this one, so they cannot be referenced here
    private static final List<String> FILE_PROPERTIES = List.of(
        "sslrootcert", "sslcert", "sslkey", "trustStore"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    private static final List<String> FILE_PROVIDER_PROPERTIES = List.of(DBConstants.INTERNAL_PROP_PREFIX + "tns-path@"); //$NON-NLS-1$
    private static final List<String> FILE_AUTH_PROPERTIES = List.of("oracle.wallet.dir"); //$NON-NLS-1$
    private static final List<String> FILE_SSL_PROPERTIES = List.of(
        SSLHandlerTrustStoreImpl.PROP_SSL_CA_CERT, SSLHandlerTrustStoreImpl.PROP_SSL_CLIENT_CERT,
        SSLHandlerTrustStoreImpl.PROP_SSL_CLIENT_KEY, SSLHandlerTrustStoreImpl.PROP_SSL_KEYSTORE,
        "rootCert", "clientCert", "clientKey"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    // An SQLite, H2 or HSQLDB database that is no file here: ":memory:", "mem:x", "tcp://host/x"; "C:\x" is a file
    private static final Pattern NO_FILE_DATABASE = Pattern.compile("(?i):.*|[a-z]{2,}:.*"); //$NON-NLS-1$
    // user:password@host, ?user=x, jdbc:oracle:thin:user/password@host
    private static final Pattern URL_LOGIN = Pattern.compile(
        "(?i)//[^/?;]*@|[?&;,]\\s*(user|user ?name|uid|password|pwd)\\s*=|^jdbc:oracle:\\w+:[^@]+@"); //$NON-NLS-1$

    /**
     * What to do with an imported connection that matches an existing one.
     */
    public enum ConflictAction {
        SKIP,
        REPLACE,
        COPY
    }

    /**
     * How an imported connection matches an existing one.
     */
    public enum ConflictKind {
        NONE,
        /**
         * An existing connection has the same ID.
         */
        SAME_ID,
        /**
         * An existing connection in the same folder has the same name.
         */
        SAME_NAME
    }

    /**
     * What becomes of the folders of the file.
     */
    public enum FolderMode {
        /**
         * The connections keep their folders.
         */
        KEEP,
        /**
         * The paths start at the deepest folder that has everything chosen in it; the folders above it are left out.
         */
        FROM_CHOSEN,
        /**
         * The connections go directly into the target folder.
         */
        NONE
    }

    /**
     * What of a file is imported, and where to.
     *
     * @param connectionIds    the chosen connections; when several get the same name in a folder, the first one keeps it
     * @param emptyFolderPaths the chosen folders that have nothing in them, by their path in the file
     * @param targetPath       the folder that takes them (the import creates it when it does not exist), null for the top level
     */
    public record Placement(
        @NotNull SequencedSet<String> connectionIds,
        @NotNull Set<String> emptyFolderPaths,
        @Nullable String targetPath,
        @NotNull FolderMode folderMode
    ) {
    }

    private record ComparedWith(@NotNull String existingId, @NotNull String name, @Nullable Account account) {
    }

    private record NameInFolder(@Nullable String folderPath, @NotNull String name) {
    }

    /**
     * Not a record: its text must not show the account.
     */
    static final class Account {
        @NotNull
        private final String userName;
        @NotNull
        private final char[] password;

        private Account(@NotNull String userName, @NotNull char[] password) {
            this.userName = userName;
            this.password = password;
        }

        @NotNull
        String getUserName() {
            return userName;
        }

        boolean hasNoPassword() {
            return password.length == 0;
        }

        @NotNull
        String createPassword() {
            return new String(password);
        }
    }

    /**
     * One connection of an import file, for the preview.
     */
    public static final class ImportEntry {
        @NotNull
        private final String id;
        @NotNull
        private final String name;
        @NotNull
        private final String address;
        @NotNull
        private final String driverName;
        private final boolean driverMissing;
        @Nullable
        private final DBPDriver driver;
        @Nullable
        private final String sourceFolderPath;
        @Nullable
        private final String userName;
        private final boolean hasOwnPassword;
        private final boolean hasHandlerPassword;
        @NotNull
        private final DBPAuthModelDescriptor authModel;
        private final boolean loginInUrl;
        private final boolean tunnel;
        @NotNull
        private final List<String> files;
        @Nullable
        private final String unrecognizedType;
        @NotNull
        private final Map<String, String> commands;
        @NotNull
        private final List<String> initQueries;
        private boolean chosen = true;
        /**
         * Null: the account of the file.
         */
        @Nullable
        private Account account;
        @Nullable
        private String folderPath;
        @NotNull
        private String targetName;
        @NotNull
        private ConflictKind conflict = ConflictKind.NONE;
        @Nullable
        private DBPDataSourceContainer existing;
        /**
         * Null: there is no existing connection, or it can't be compared.
         */
        @Nullable
        private List<ConnectionComparison.Change> changes;
        @Nullable
        private ComparedWith comparedWith;
        private boolean passwordRemoved;

        private ImportEntry(
            @NotNull String id,
            @NotNull String name,
            @NotNull String driverName,
            @Nullable DBPDriver driver,
            @Nullable String folderPath,
            @Nullable String unrecognizedType,
            @NotNull JsonObject cfgJson,
            @NotNull List<JsonObject> handlersJson,
            boolean tunnel
        ) {
            this.id = id;
            this.name = name;
            this.address = ConnectionTransfer.getAddress(cfgJson);
            this.driverName = driverName;
            this.driverMissing = driver == null;
            this.driver = driver;
            this.sourceFolderPath = folderPath;
            this.folderPath = folderPath;
            this.targetName = name;
            this.userName = ConnectionTransfer.getUserName(cfgJson);
            this.hasOwnPassword = hasCredentialPassword(cfgJson);
            this.hasHandlerPassword = ConnectionTransfer.hasHandlerPassword(cfgJson);
            this.authModel = ConnectionTransfer.getAuthModel(cfgJson, driver);
            this.loginInUrl = ConnectionTransfer.isLoginInUrl(cfgJson);
            this.tunnel = tunnel;
            this.files = ConnectionTransfer.getFiles(cfgJson, handlersJson, driver);
            this.unrecognizedType = unrecognizedType;
            this.commands = ConnectionTransfer.getCommands(cfgJson);
            this.initQueries = ConnectionTransfer.getInitQueries(cfgJson);
        }

        @NotNull
        public String getId() {
            return id;
        }

        @NotNull
        public String getName() {
            return name;
        }

        /**
         * The name the connection gets: another one than in the file when a chosen connection before it has the same name in
         * the same folder.
         */
        @NotNull
        public String getTargetName() {
            return targetName;
        }

        /**
         * "host:port", or the URL when the connection is configured by URL.
         */
        @NotNull
        public String getAddress() {
            return address;
        }

        @NotNull
        public String getDriverName() {
            return driverName;
        }

        /**
         * The driver is not installed here (the connection is imported with a missing driver).
         */
        public boolean isDriverMissing() {
            return driverMissing;
        }

        /**
         * The driver, or null when it is not installed here.
         */
        @Nullable
        public DBPDriver getDriver() {
            return driver;
        }

        /**
         * Path of the folder the connection has in the file ("a/b"), or null at the top level.
         */
        @Nullable
        public String getSourceFolderPath() {
            return sourceFolderPath;
        }

        /**
         * Path of the folder the connection goes into ("a/b"), or null at the top level.
         */
        @Nullable
        public String getFolderPath() {
            return folderPath;
        }

        /**
         * A password is saved for the imported connection (the one of the account set for it, else the one of the file) or for
         * one of its network handlers.
         */
        public boolean hasPassword() {
            return hasHandlerPassword || (account == null ? hasOwnPassword : account.password.length > 0);
        }

        /**
         * The user name in the file, which an account set for the connection replaces.
         */
        @Nullable
        public String getUserName() {
            return userName;
        }

        /**
         * The user name of the account set for the connection ({@link ImportFile#setAccount}), empty when it is asked when
         * connecting; null while the account of the file stays.
         */
        @Nullable
        public String getAccountUserName() {
            return account == null ? null : account.userName;
        }

        @NotNull
        public DBPAuthModelDescriptor getAuthModel() {
            return authModel;
        }

        /**
         * The URL names a user or password. Drivers take these instead of the connection's account.
         */
        public boolean isLoginInUrl() {
            return loginInUrl;
        }

        /**
         * The connection goes through an SSH tunnel, which has an account of its own.
         */
        public boolean hasTunnel() {
            return tunnel;
        }

        /**
         * Files and folders of this computer that the connection uses (keys, certificates, a database file), as they are in
         * the file. They were not looked at: a path may lead to another computer.
         */
        @NotNull
        public List<String> getFiles() {
            return files;
        }

        /**
         * The database type of another tool's connection that no installed driver matched (the connection gets a Generic
         * driver that must be configured), or null.
         */
        @Nullable
        public String getUnrecognizedType() {
            return unrecognizedType;
        }

        /**
         * The commands the connection runs on this computer, by the title of the time they run at: as they are in the file,
         * with their variables. Not those that are switched off.
         */
        @NotNull
        public Map<String, String> getCommands() {
            return commands;
        }

        /**
         * The SQL that every connect runs in the database.
         */
        @NotNull
        public List<String> getInitQueries() {
            return initQueries;
        }

        /**
         * A connection that is not chosen has no place, so only {@link ConflictKind#SAME_ID} is told for it.
         */
        @NotNull
        public ConflictKind getConflict() {
            return conflict;
        }

        /**
         * The existing connection this one conflicts with.
         */
        @Nullable
        public DBPDataSourceContainer getExisting() {
            return existing;
        }

        /**
         * What replacing the existing connection would change in it, without its folder; empty if they are the same, null
         * if there is none or it can't be compared.
         */
        @Nullable
        public List<ConnectionComparison.Change> getChanges() {
            return changes;
        }

        /**
         * The existing connection has a saved password and replacing it leaves none: the file has no passwords.
         */
        public boolean isPasswordRemoved() {
            return passwordRemoved;
        }

        /**
         * The existing connection is connected (or connecting): replacing it is not possible.
         */
        public boolean isExistingConnected() {
            return existing != null && (existing.isConnected() || existing.isConnecting());
        }

        /**
         * The company policy gives the existing connection: replacing it is not possible.
         */
        public boolean isExistingOfPolicy() {
            return existing != null && DBPCompanyPolicy.isPolicyConnection(existing);
        }
    }

    /**
     * A decrypted import file.
     */
    public static final class ImportFile {
        private final boolean secrets;
        @NotNull
        private final JsonObject configuration;
        @NotNull
        private final List<ImportEntry> entries;
        /**
         * Drivers for unrecognized types (by driver ID), registered only when a connection using them is imported.
         */
        @NotNull
        private final Map<String, DriverDescriptor> pendingDrivers;
        @NotNull
        private final DataSourceRegistry<?> target;
        /**
         * The connections of the target, as an export makes them; null if they can't be read.
         */
        @Nullable
        private final JsonObject existingConfiguration;
        /**
         * The name here of each network profile of the file.
         */
        @NotNull
        private final Map<String, String> profileNames;
        /**
         * Every account that was set, also one that another one has replaced: their passwords are cleared together.
         */
        @NotNull
        private final List<Account> accounts = new ArrayList<>();
        /**
         * Null: everything goes where the file has it.
         */
        @Nullable
        private Placement placement;
        /**
         * The start of the file's folder paths that the placement leaves out.
         */
        @NotNull
        private String leftOutPath = ""; //$NON-NLS-1$
        /**
         * The folder of the file that each folder to create comes from, by its new path.
         */
        @NotNull
        private Map<String, String> folderSources = Map.of();
        /**
         * New paths of the chosen folders that have no connection in the file.
         */
        @NotNull
        private Set<String> emptyFolders = Set.of();

        private ImportFile(
            boolean secrets,
            @NotNull JsonObject configuration,
            @NotNull List<ImportEntry> entries,
            @NotNull Map<String, DriverDescriptor> pendingDrivers,
            @NotNull DataSourceRegistry<?> target,
            @Nullable JsonObject existingConfiguration,
            @NotNull Map<String, String> profileNames
        ) {
            this.secrets = secrets;
            this.configuration = configuration;
            this.entries = entries;
            this.pendingDrivers = pendingDrivers;
            this.target = target;
            this.existingConfiguration = existingConfiguration;
            this.profileNames = profileNames;
        }

        /**
         * The file was exported with passwords.
         */
        public boolean hasSecrets() {
            return secrets;
        }

        @NotNull
        public List<ImportEntry> getEntries() {
            return entries;
        }

        /**
         * Sets the account that connections get in place of the user name and password of the file, and of an account set
         * before. What is empty is asked when connecting.
         *
         * @param password kept until {@link #clearAccounts}
         */
        public void setAccount(@NotNull Collection<ImportEntry> connections, @NotNull String userName, @NotNull char[] password) {
            Account account = new Account(userName, password);
            accounts.add(account);
            connections.forEach(entry -> entry.account = account);
            updateChanges(this);
        }

        /**
         * Clears the passwords of the accounts. After it the file can't be imported with them any more.
         */
        public void clearAccounts() {
            accounts.forEach(account -> Arrays.fill(account.password, '\0'));
            accounts.clear();
            entries.forEach(entry -> entry.account = null);
        }

        /**
         * Paths of all folders of the file, the empty ones and the upper ones too.
         */
        @NotNull
        public Set<String> getFolderPaths() {
            Set<String> paths = new LinkedHashSet<>();
            JsonObject foldersJson = getObject(configuration, CFG_FOLDERS);
            if (foldersJson != null) {
                foldersJson.keySet().forEach(path -> addWithParents(path, paths));
            }
            entries.forEach(entry -> addWithParents(entry.sourceFolderPath, paths));
            return paths;
        }
    }

    /**
     * What an import did.
     */
    public static final class ImportResult {
        private int added;
        private int replaced;
        private int copied;
        private int skipped;
        private final List<String> skippedConnected = new ArrayList<>();
        private final List<String> missingDrivers = new ArrayList<>();
        private final List<String> unrecognizedDrivers = new ArrayList<>();
        private final List<String> renamedProfiles = new ArrayList<>();
        private final List<String> missingProfiles = new ArrayList<>();
        private final List<String> unreadProfiles = new ArrayList<>();
        private final List<String> importedIds = new ArrayList<>();
        private final List<String> replacedIds = new ArrayList<>();

        public int getAdded() {
            return added;
        }

        public int getReplaced() {
            return replaced;
        }

        public int getCopied() {
            return copied;
        }

        /**
         * Conflicts skipped by choice (connected ones are in {@link #getSkippedConnected()}).
         */
        public int getSkipped() {
            return skipped;
        }

        /**
         * Names of connections that were to be replaced but are connected, so they were left as they are.
         */
        @NotNull
        public List<String> getSkippedConnected() {
            return skippedConnected;
        }

        /**
         * Names of imported connections whose driver is not installed here.
         */
        @NotNull
        public List<String> getMissingDrivers() {
            return missingDrivers;
        }

        /**
         * Names of imported connections of an unrecognized type: their Generic driver must be configured before connecting.
         */
        @NotNull
        public List<String> getUnrecognizedDrivers() {
            return unrecognizedDrivers;
        }

        /**
         * New names of network profiles that were added beside an existing one with the same name and other settings.
         */
        @NotNull
        public List<String> getRenamedProfiles() {
            return renamedProfiles;
        }

        /**
         * Names of network profiles that imported connections use and that are neither in the file nor here.
         */
        @NotNull
        public List<String> getMissingProfiles() {
            return missingProfiles;
        }

        /**
         * Like {@link #getMissingProfiles()}, but the global profiles here could not be read, so they may be there.
         */
        @NotNull
        public List<String> getUnreadProfiles() {
            return unreadProfiles;
        }

        /**
         * IDs of the connections the import added (new ones and copies); a settings import removes them when it is undone.
         */
        @NotNull
        public List<String> getImportedIds() {
            return importedIds;
        }

        /**
         * IDs of the existing connections the import replaced (they keep their ID).
         */
        @NotNull
        public List<String> getReplacedIds() {
            return replacedIds;
        }
    }

    private ConnectionTransfer() {
    }

    //////////////////////////////////////////////////////////
    // Export

    /**
     * Writes the connections to a file.
     *
     * @param folders    chosen folders (kept in the file even when empty); the folders of the connections are added
     * @param passphrase encrypts the file and includes the credentials; null writes a plain file without any secret
     * @return the number of exported connections
     */
    public static int exportConnections(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceRegistry registry,
        @NotNull Collection<? extends DBPDataSourceContainer> connections,
        @NotNull Collection<? extends DBPDataSourceFolder> folders,
        @Nullable char[] passphrase,
        @NotNull Path file
    ) throws DBException {
        int[] count = new int[1];
        byte[] fileBytes = exportConnectionsData(monitor, registry, connections, folders, passphrase, count);
        try {
            WholeFileWriter.write(file, fileBytes);
        } catch (IOException e) {
            throw new DBException("Cannot write " + file, e);
        }
        return count[0];
    }

    /**
     * The content of a connection file, for a file kept inside another one (a settings file, a settings backup).
     *
     * @param count gets the number of exported connections (first element), when not null
     */
    @NotNull
    public static byte[] exportConnectionsData(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceRegistry registry,
        @NotNull Collection<? extends DBPDataSourceContainer> connections,
        @NotNull Collection<? extends DBPDataSourceFolder> folders,
        @Nullable char[] passphrase,
        @Nullable int[] count
    ) throws DBException {
        DataSourceRegistry<?> sourceRegistry = getRegistry(registry);
        boolean secrets = passphrase != null;
        List<DataSourceDescriptor> descriptors = getExportable(sourceRegistry, connections);
        JsonObject configuration = createConfiguration(monitor, sourceRegistry, descriptors, folders, secrets);

        JsonObject payload = new JsonObject();
        payload.addProperty(PAYLOAD_CREATED, Instant.now().toString());
        payload.addProperty(PAYLOAD_SECRETS, secrets);
        payload.add(PAYLOAD_CONFIGURATION, configuration);
        byte[] payloadBytes = payload.toString().getBytes(StandardCharsets.UTF_8);
        try {
            byte[] fileBytes = ConnectionTransferFile.write(payloadBytes, passphrase);
            if (count != null) {
                count[0] = descriptors.size();
            }
            return fileBytes;
        } finally {
            Arrays.fill(payloadBytes, (byte) 0);
        }
    }

    /**
     * Names of the network profiles that the connections use and an export leaves out, because they are not there or could
     * not be read.
     */
    @NotNull
    public static List<String> getMissingProfiles(
        @NotNull DataSourceRegistry<?> registry,
        @NotNull Collection<? extends DBPDataSourceContainer> connections
    ) {
        return getProfileNames(getExportable(registry, connections)).stream()
            .filter(name -> registry.getNetworkProfiles().getProfile(null, name) == null).toList();
    }

    /**
     * The network profiles of the connections, without those of external sources.
     */
    @NotNull
    private static Set<String> getProfileNames(@NotNull List<DataSourceDescriptor> descriptors) {
        Set<String> names = new LinkedHashSet<>();
        for (DataSourceDescriptor descriptor : descriptors) {
            DBPConnectionConfiguration connectionInfo = descriptor.getConnectionConfiguration();
            if (CommonUtils.isEmpty(connectionInfo.getConfigProfileSource()) && !CommonUtils.isEmpty(connectionInfo.getConfigProfileName())) {
                names.add(connectionInfo.getConfigProfileName());
            }
        }
        return names;
    }

    @NotNull
    private static List<DataSourceDescriptor> getExportable(
        @NotNull DataSourceRegistry<?> registry,
        @NotNull Collection<? extends DBPDataSourceContainer> connections
    ) {
        List<DataSourceDescriptor> descriptors = new ArrayList<>();
        for (DBPDataSourceContainer container : connections) {
            DataSourceDescriptor descriptor = registry.getDataSource(container.getId());
            // The connections of the company policy stay on the computers that have it
            if (descriptor != null && !descriptor.isDetached() && !DBPCompanyPolicy.isPolicyConnection(descriptor)) {
                descriptors.add(descriptor);
            }
        }
        return descriptors;
    }

    /**
     * The connections in the registry's file format, with their credentials or without any secret.
     */
    @NotNull
    private static JsonObject createConfiguration(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DataSourceRegistry<?> registry,
        @NotNull List<DataSourceDescriptor> descriptors,
        @NotNull Collection<? extends DBPDataSourceFolder> folders,
        boolean secrets
    ) throws DBException {
        if (secrets) {
            // Secrets kept outside the configuration (secret storage) are read before they are copied
            for (DataSourceDescriptor descriptor : descriptors) {
                descriptor.resolveSecretsIfNeeded();
            }
        }
        Set<String> ids = new HashSet<>();
        for (DataSourceDescriptor descriptor : descriptors) {
            ids.add(descriptor.getId());
        }

        DataSourceConfigurationManagerBuffer buffer = new DataSourceConfigurationManagerBuffer();
        registry.saveConfigurationToManager(monitor, buffer, container -> ids.contains(container.getId()));
        registry.checkForErrors();
        byte[] data = buffer.getData();
        if (data == null) {
            throw new DBException("Connection configuration was not serialized");
        }
        JsonObject configuration;
        try {
            configuration = JsonParser.parseString(new String(data, StandardCharsets.UTF_8)).getAsJsonObject();
        } finally {
            Arrays.fill(data, (byte) 0);
            buffer.setData(null);
        }

        prepareConfiguration(registry, configuration, descriptors, folders, secrets);
        return configuration;
    }

    /**
     * Keeps only what belongs to the chosen connections and puts in (or takes out) their credentials.
     */
    private static void prepareConfiguration(
        @NotNull DataSourceRegistry<?> registry,
        @NotNull JsonObject configuration,
        @NotNull List<DataSourceDescriptor> descriptors,
        @NotNull Collection<? extends DBPDataSourceFolder> folders,
        boolean secrets
    ) throws DBException {
        for (String section : CFG_DROPPED_SECTIONS) {
            configuration.remove(section);
        }

        // Folders: the chosen ones and the folders of the connections, with their parents
        Set<String> folderPaths = new HashSet<>();
        for (DBPDataSourceFolder folder : folders) {
            addFolderPaths(folder, folderPaths);
        }
        Set<String> customTypes = new HashSet<>();
        for (DataSourceDescriptor descriptor : descriptors) {
            addFolderPaths(descriptor.getFolder(), folderPaths);
            DBPConnectionType connectionType = descriptor.getConnectionConfiguration().getOwnConnectionType();
            if (connectionType != null && !connectionType.isPredefined()) {
                customTypes.add(connectionType.getId());
            }
        }
        retainKeys(getObject(configuration, CFG_FOLDERS), folderPaths::contains);
        retainKeys(getObject(configuration, CFG_CONNECTION_TYPES), customTypes::contains);

        // Network profiles referenced by the connections (profiles from external sources are not in the file)
        Set<String> profileNames = getProfileNames(descriptors);
        addGlobalProfiles(registry, configuration, profileNames);
        JsonObject profilesJson = getObject(configuration, CFG_NETWORK_PROFILES);
        if (profilesJson != null) {
            for (String key : new ArrayList<>(profilesJson.keySet())) {
                JsonObject profileJson = getObject(profilesJson, key);
                String name = profileJson == null ? null : getString(profileJson, RegistryConstants.ATTR_NAME);
                if (!profileNames.contains(key) && (name == null || !profileNames.contains(name))) {
                    profilesJson.remove(key);
                    continue;
                }
                DBWNetworkProfile profile = registry.getNetworkProfiles().getProfile(null, name != null ? name : key);
                if (secrets && profile != null) {
                    if (profile.isGlobal()) {
                        if (!DBWorkbench.isMultiuserOrDistributed()) {
                            // A login that could not be read before is an error here: the file would lack it
                            profile.resolveSecrets(DBSSecretController.getGlobalSecretController());
                        }
                    } else if (registry.getProject().isUseSecretStorage()) {
                        profile.resolveSecrets(DBSSecretController.getProjectSecretController(registry.getProject()));
                    }
                    putHandlerCredentials(getObject(profileJson, RegistryConstants.TAG_HANDLERS), profile.getConfigurations());
                } else {
                    stripHandlerSecrets(getObject(profileJson, RegistryConstants.TAG_HANDLERS));
                }
            }
        }

        // Connection credentials
        JsonObject connectionsJson = getObject(configuration, CFG_CONNECTIONS);
        if (connectionsJson == null) {
            throw new DBException("Connection configuration has no connections");
        }
        for (DataSourceDescriptor descriptor : descriptors) {
            JsonObject connectionJson = getObject(connectionsJson, descriptor.getId());
            JsonObject cfgJson = connectionJson == null ? null : getObject(connectionJson, CFG_CONFIGURATION);
            if (cfgJson == null) {
                continue;
            }
            if (secrets) {
                putCredentials(cfgJson, new SecureCredentials(descriptor));
                putHandlerCredentials(getObject(cfgJson, RegistryConstants.TAG_HANDLERS), descriptor.getConnectionConfiguration().getHandlers());
            } else {
                // No password is saved, so connecting asks for it
                connectionJson.remove(RegistryConstants.ATTR_SAVE_PASSWORD);
                // The lock password hash is derived from a secret
                connectionJson.remove(RegistryConstants.ATTR_LOCK_PASSWORD);
                cfgJson.remove(RegistryConstants.TAG_AUTH_PROPERTIES);
                stripCredentials(cfgJson);
                stripHandlerSecrets(getObject(cfgJson, RegistryConstants.TAG_HANDLERS));
            }
        }
    }

    /**
     * Adds the global network profiles to those of the project, whose configuration has only its own.
     */
    private static void addGlobalProfiles(
        @NotNull DataSourceRegistry<?> registry,
        @NotNull JsonObject configuration,
        @NotNull Set<String> names
    ) throws DBException {
        List<DBWNetworkProfile> profiles = names.stream().map(name -> registry.getNetworkProfiles().getProfile(null, name))
            .filter(profile -> profile != null && profile.isGlobal()).toList();
        if (profiles.isEmpty()) {
            return;
        }
        StringWriter writer = new StringWriter();
        try (JsonWriter jsonWriter = new JsonWriter(writer)) {
            jsonWriter.beginObject();
            DataSourceParser.saveNetworkProfiles(
                new DataSourceParser.ContextParameters(null, new DataSourceConfigurationManagerBuffer(), new LinkedHashMap<>()),
                jsonWriter, profiles);
            jsonWriter.endObject();
        } catch (IOException e) {
            throw new DBException("Network profiles were not serialized", e);
        }
        JsonObject globalJson = Objects.requireNonNull(
            getObject(JsonParser.parseString(writer.toString()).getAsJsonObject(), CFG_NETWORK_PROFILES));
        JsonObject profilesJson = getObject(configuration, CFG_NETWORK_PROFILES);
        if (profilesJson == null) {
            configuration.add(CFG_NETWORK_PROFILES, globalJson);
        } else {
            globalJson.entrySet().forEach(profile -> profilesJson.add(profile.getKey(), profile.getValue()));
        }
    }

    private static void addFolderPaths(@Nullable DBPDataSourceFolder folder, @NotNull Set<String> paths) {
        for (DBPDataSourceFolder f = folder; f != null; f = f.getParent()) {
            paths.add(f.getFolderPath());
        }
    }

    private static void putHandlerCredentials(@Nullable JsonObject handlersJson, @NotNull Collection<DBWHandlerConfiguration> handlers) {
        if (handlersJson == null) {
            return;
        }
        for (DBWHandlerConfiguration handler : handlers) {
            JsonObject handlerJson = getObject(handlersJson, CommonUtils.notEmpty(handler.getId()));
            if (handlerJson != null) {
                SecureCredentials credentials = new SecureCredentials(handler);
                credentials.setProperties(handler.getSecureProperties());
                putCredentials(handlerJson, credentials);
            }
        }
    }

    /**
     * Sets the "credentials" object as the serializer writes it for a secure configuration manager.
     */
    private static void putCredentials(@NotNull JsonObject target, @NotNull SecureCredentials credentials) {
        Map<String, String> values = new LinkedHashMap<>();
        DataSourceParser.saveCredentialsToMap(values, credentials);
        if (values.isEmpty()) {
            target.remove(CFG_CREDENTIALS);
            return;
        }
        JsonObject credentialsJson = new JsonObject();
        for (Map.Entry<String, String> value : values.entrySet()) {
            credentialsJson.addProperty(value.getKey(), value.getValue());
        }
        target.add(CFG_CREDENTIALS, credentialsJson);
    }

    private static void stripHandlerSecrets(@Nullable JsonObject handlersJson) {
        if (handlersJson == null) {
            return;
        }
        for (String key : handlersJson.keySet()) {
            JsonObject handlerJson = getObject(handlersJson, key);
            if (handlerJson != null) {
                handlerJson.remove(RegistryConstants.ATTR_SAVE_PASSWORD);
                stripCredentials(handlerJson);
                JsonObject propertiesJson = getObject(handlerJson, RegistryConstants.TAG_PROPERTIES);
                if (propertiesJson != null) {
                    // Older settings have secrets there, and they still work
                    DataSourcesFileImport.removeSecrets(propertiesJson);
                }
            }
        }
    }

    /**
     * Keeps only the user name of a "credentials" object (no password, no secure property).
     */
    private static void stripCredentials(@NotNull JsonObject target) {
        JsonObject credentialsJson = getObject(target, CFG_CREDENTIALS);
        if (credentialsJson == null) {
            return;
        }
        String user = getString(credentialsJson, RegistryConstants.ATTR_USER);
        target.remove(CFG_CREDENTIALS);
        if (!CommonUtils.isEmpty(user)) {
            JsonObject userOnly = new JsonObject();
            userOnly.addProperty(RegistryConstants.ATTR_USER, user);
            target.add(CFG_CREDENTIALS, userOnly);
        }
    }

    //////////////////////////////////////////////////////////
    // Import

    /**
     * True if the file needs a passphrase.
     */
    public static boolean isEncrypted(@NotNull Path file) throws DBException {
        return ConnectionTransferFile.isEncrypted(readBytes(file));
    }

    /**
     * True if the content of a connection file needs a passphrase.
     */
    public static boolean isEncrypted(@NotNull byte[] data) throws DBException {
        return ConnectionTransferFile.isEncrypted(data);
    }

    /**
     * Decrypts and reads a file; conflicts are checked against the target registry. Nothing is changed.
     */
    @NotNull
    public static ImportFile readFile(
        @NotNull Path file,
        @Nullable char[] passphrase,
        @NotNull DBPDataSourceRegistry target
    ) throws DBException {
        return readData(readBytes(file), passphrase, target);
    }

    /**
     * Like {@link #readFile}, for the content of a connection file kept inside another one.
     */
    @NotNull
    public static ImportFile readData(
        @NotNull byte[] data,
        @Nullable char[] passphrase,
        @NotNull DBPDataSourceRegistry target
    ) throws DBException {
        byte[] payloadBytes = ConnectionTransferFile.read(data, passphrase);
        JsonObject payload;
        try {
            JsonElement element = JsonParser.parseString(new String(payloadBytes, StandardCharsets.UTF_8));
            payload = element.isJsonObject() ? element.getAsJsonObject() : null;
        } catch (JsonParseException e) {
            throw invalidContent(e);
        } finally {
            Arrays.fill(payloadBytes, (byte) 0);
        }
        JsonObject configuration = payload == null ? null : getObject(payload, PAYLOAD_CONFIGURATION);
        if (configuration == null) {
            throw invalidContent(null);
        }
        boolean secrets = payload.has(PAYLOAD_SECRETS) && payload.get(PAYLOAD_SECRETS).isJsonPrimitive()
            && payload.get(PAYLOAD_SECRETS).getAsBoolean();
        return readConfiguration(configuration, secrets, Map.of(), Map.of(), getRegistry(target));
    }

    /**
     * Builds the preview of a configuration in the registry's file format; conflicts are checked against the target registry.
     *
     * @param pendingDrivers    drivers not registered yet (by driver ID); their connections are not shown as "driver missing"
     * @param unrecognizedTypes source database type of the connections (by ID) that got a driver for an unrecognized type
     */
    @NotNull
    static ImportFile readConfiguration(
        @NotNull JsonObject configuration,
        boolean secrets,
        @NotNull Map<String, DriverDescriptor> pendingDrivers,
        @NotNull Map<String, String> unrecognizedTypes,
        @NotNull DataSourceRegistry<?> target
    ) throws DBException {
        JsonObject connectionsJson = getObject(configuration, CFG_CONNECTIONS);
        if (connectionsJson == null) {
            throw invalidContent(null);
        }
        DataSourceProviderRegistry providers = DataSourceProviderRegistry.getInstance();
        List<ImportEntry> entries = new ArrayList<>();
        for (String id : connectionsJson.keySet()) {
            // One that is no object is shown too: importing it tells that it is damaged
            JsonObject connectionJson = Objects.requireNonNullElseGet(getObject(connectionsJson, id), JsonObject::new);
            JsonObject cfgJson = Objects.requireNonNullElseGet(getObject(connectionJson, CFG_CONFIGURATION), JsonObject::new);
            String providerId = CommonUtils.notEmpty(getString(connectionJson, RegistryConstants.ATTR_PROVIDER));
            String driverId = CommonUtils.notEmpty(getString(connectionJson, RegistryConstants.ATTR_DRIVER));
            DataSourceProviderDescriptor provider = providerId.isEmpty() ? null : providers.getDataSourceProvider(providerId);
            DBPDriver driver = provider == null || driverId.isEmpty() ? null : provider.getOriginalDriver(driverId);
            DriverDescriptor pending = pendingDrivers.get(driverId);
            if (driver == null && pending != null && pending.getProviderDescriptor() == provider) {
                driver = pending;
            }
            boolean driverMissing = driver == null || driver.isTemporary();
            Map<String, JsonObject> handlersJson = getEnabledHandlers(configuration, cfgJson);
            ImportEntry entry = new ImportEntry(
                id,
                connectionJson.isEmpty() ? DamagedConnection.toLine(id) : CommonUtils.notEmpty(getString(connectionJson, RegistryConstants.ATTR_NAME)),
                driverMissing ? driverId : driver.getName(),
                driverMissing ? null : driver,
                CommonUtils.nullIfEmpty(getString(connectionJson, RegistryConstants.ATTR_FOLDER)),
                unrecognizedTypes.get(id),
                cfgJson,
                List.copyOf(handlersJson.values()),
                handlersJson.containsKey(DBWUtils.SSH_TUNNEL));
            entries.add(entry);
        }
        ImportFile importFile = new ImportFile(secrets, configuration, entries, pendingDrivers, target,
            createExistingConfiguration(target, secrets), getProfileNames(target, configuration, secrets));
        updateConflicts(target, importFile);
        return importFile;
    }

    /**
     * The names that the network profiles of the file will get, for the comparison with the existing connections.
     */
    @NotNull
    private static Map<String, String> getProfileNames(
        @NotNull DataSourceRegistry<?> registry,
        @NotNull JsonObject configuration,
        boolean secrets
    ) {
        try {
            return new NetworkProfileImport(registry, configuration, secrets).getNames();
        } catch (RuntimeException e) {
            // A damaged one: only the import of a connection that uses it is refused
            log.debug("The network profiles of the file can't be read", e); //$NON-NLS-1$
            return Map.of();
        }
    }

    /**
     * Sets what is imported and where to, in place of an earlier placement: the folder, the name and the conflict of every
     * connection are worked out again. Nothing is changed in the registry.
     */
    public static void setPlacement(@NotNull ImportFile importFile, @NotNull Placement placement) {
        Map<String, ImportEntry> entriesById = new HashMap<>();
        for (ImportEntry entry : importFile.entries) {
            entry.chosen = false;
            entry.folderPath = null;
            entry.targetName = entry.name;
            entriesById.put(entry.id, entry);
        }
        List<ImportEntry> chosen = new ArrayList<>();
        for (String id : placement.connectionIds()) {
            ImportEntry entry = entriesById.get(id);
            if (entry != null) {
                entry.chosen = true;
                chosen.add(entry);
            }
        }

        importFile.placement = placement;
        importFile.folderSources = new HashMap<>();
        importFile.emptyFolders = new LinkedHashSet<>();
        String prefix = placement.targetPath() == null ? "" : placement.targetPath() + "/"; //$NON-NLS-1$ //$NON-NLS-2$
        importFile.leftOutPath = getLeftOutPath(chosen, placement);
        int start = importFile.leftOutPath.length();
        for (ImportEntry entry : chosen) {
            if (entry.sourceFolderPath == null || placement.folderMode() == FolderMode.NONE) {
                entry.folderPath = placement.targetPath();
            } else {
                entry.folderPath = prefix + entry.sourceFolderPath.substring(start);
                addFolderSources(importFile, entry.sourceFolderPath, start, prefix);
            }
        }
        if (placement.folderMode() != FolderMode.NONE) {
            for (String folderPath : placement.emptyFolderPaths()) {
                importFile.emptyFolders.add(prefix + folderPath.substring(start));
                addFolderSources(importFile, folderPath, start, prefix);
            }
        }
        setTargetNames(chosen);
        updateConflicts(importFile.target, importFile);
    }

    /**
     * What is left out at the start of every folder path, with the slash at its end. One text for all paths, so different
     * folders of the file never become one.
     */
    @NotNull
    private static String getLeftOutPath(@NotNull List<ImportEntry> chosen, @NotNull Placement placement) {
        if (placement.folderMode() != FolderMode.FROM_CHOSEN) {
            return ""; //$NON-NLS-1$
        }
        Set<String> folderPaths = new HashSet<>(placement.emptyFolderPaths());
        for (ImportEntry entry : chosen) {
            if (entry.sourceFolderPath != null) {
                folderPaths.add(entry.sourceFolderPath);
            }
        }
        // The folders on the way to every one of them; the longest path is the deepest
        Set<String> commonPaths = null;
        for (String folderPath : folderPaths) {
            Set<String> paths = new HashSet<>();
            addWithParents(folderPath, paths);
            if (commonPaths == null) {
                commonPaths = paths;
            } else {
                commonPaths.retainAll(paths);
            }
        }
        String common = commonPaths == null ? null : commonPaths.stream().max(Comparator.comparingInt(String::length)).orElse(null);
        return common == null ? "" : common.substring(0, common.lastIndexOf('/') + 1); //$NON-NLS-1$
    }

    /**
     * Remembers which folder of the file each folder to create comes from (for its description).
     */
    private static void addFolderSources(@NotNull ImportFile importFile, @NotNull String folderPath, int start, @NotNull String prefix) {
        for (String path = folderPath; path != null && path.length() > start; path = getParentPath(path)) {
            importFile.folderSources.put(prefix + path.substring(start), path);
        }
    }

    /**
     * Connections with the same name in the same folder: the first one keeps it, the next ones are named like copies. The
     * names in the registry don't matter here: they are conflicts, which the user decides.
     */
    private static void setTargetNames(@NotNull List<ImportEntry> entries) {
        Set<NameInFolder> names = new HashSet<>();
        entries.forEach(entry -> names.add(new NameInFolder(entry.folderPath, entry.name)));
        Set<NameInFolder> usedNames = new HashSet<>();
        for (ImportEntry entry : entries) {
            if (!usedNames.add(new NameInFolder(entry.folderPath, entry.name))) {
                entry.targetName = getUniqueName(entry.name, name -> names.contains(new NameInFolder(entry.folderPath, name)));
                names.add(new NameInFolder(entry.folderPath, entry.targetName));
            }
        }
    }

    /**
     * Writes the placement into a configuration that has only the connections to import: their folders and names, and the folders
     * they and the chosen empty folders need.
     */
    private static void applyPlacement(@NotNull ImportFile importFile, @NotNull JsonObject configuration) {
        JsonObject connectionsJson = Objects.requireNonNull(getObject(configuration, CFG_CONNECTIONS));
        Set<String> folderPaths = new LinkedHashSet<>();
        for (ImportEntry entry : importFile.entries) {
            JsonObject connectionJson = getObject(connectionsJson, entry.id);
            if (connectionJson == null) {
                continue;
            }
            connectionJson.addProperty(RegistryConstants.ATTR_NAME, entry.targetName);
            if (entry.folderPath == null) {
                connectionJson.remove(RegistryConstants.ATTR_FOLDER);
            } else {
                connectionJson.addProperty(RegistryConstants.ATTR_FOLDER, entry.folderPath);
                addWithParents(entry.folderPath, folderPaths);
            }
        }
        importFile.emptyFolders.forEach(folderPath -> addWithParents(folderPath, folderPaths));

        JsonObject foldersJson = getObject(configuration, CFG_FOLDERS);
        JsonObject placedJson = new JsonObject();
        for (String folderPath : folderPaths) {
            String source = importFile.folderSources.get(folderPath);
            JsonObject folderJson = foldersJson == null || source == null ? null : getObject(foldersJson, source);
            placedJson.add(folderPath, folderJson == null ? new JsonObject() : folderJson);
        }
        configuration.add(CFG_FOLDERS, placedJson);
    }

    @Nullable
    private static String getParentPath(@NotNull String folderPath) {
        int separator = folderPath.lastIndexOf('/');
        return separator < 0 ? null : folderPath.substring(0, separator);
    }

    private static void addWithParents(@Nullable String folderPath, @NotNull Set<String> paths) {
        for (String path = folderPath; path != null; path = getParentPath(path)) {
            paths.add(path);
        }
    }

    /**
     * Refuses an import that would be done by halves, before anything is changed: all chosen connections are imported or none.
     */
    public static void checkImport(
        @NotNull DBPDataSourceRegistry target,
        @NotNull ImportFile importFile,
        @NotNull Map<String, ConflictAction> actions
    ) throws DBException {
        DataSourceRegistry<?> registry = getRegistry(target);
        registry.checkCanSave();
        updateConflicts(registry, importFile);
        JsonObject connectionsJson = getObject(importFile.configuration, CFG_CONNECTIONS);
        List<String> names = new ArrayList<>();
        for (ImportEntry entry : importFile.entries) {
            boolean skipped = !entry.chosen || entry.conflict != ConflictKind.NONE
                && actions.getOrDefault(entry.id, ConflictAction.SKIP) == ConflictAction.SKIP;
            if (!skipped && connectionsJson != null && DamagedConnection.isDamaged(
                DataSourceSerializerModern.CONFIG_GSON.fromJson(connectionsJson.get(entry.id), Object.class))) {
                names.add(DamagedConnection.toName(entry.name, entry.id));
            }
        }
        if (!names.isEmpty()) {
            throw new DBException(NLS.bind(RegistryMessages.connections_import_damaged, DataSourceRegistry.joinNames(names)));
        }
    }

    /**
     * Imports the connections of a file, or the chosen ones ({@link #setPlacement}). Connections without a conflict are always
     * imported; for a conflict the action comes from {@code actions} (by entry ID; missing means skip). Conflicts are checked
     * again here, so a connection added or connected since the preview is handled safely.
     */
    @NotNull
    public static ImportResult importConnections(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceRegistry target,
        @NotNull ImportFile importFile,
        @NotNull Map<String, ConflictAction> actions
    ) throws DBException {
        checkImport(target, importFile, actions);
        DataSourceRegistry<?> registry = getRegistry(target);
        ImportResult result = new ImportResult();

        Map<String, ConflictAction> plan = new LinkedHashMap<>();
        for (ImportEntry entry : importFile.entries) {
            if (!entry.chosen) {
                continue;
            }
            if (entry.conflict == ConflictKind.NONE) {
                plan.put(entry.id, null);
                continue;
            }
            ConflictAction action = actions.getOrDefault(entry.id, ConflictAction.SKIP);
            if (action == ConflictAction.SKIP || action == ConflictAction.REPLACE && entry.isExistingOfPolicy()) {
                result.skipped++;
            } else if (action == ConflictAction.REPLACE && entry.isExistingConnected()) {
                // Replacing would change a connection in use; its sessions are not touched
                result.skippedConnected.add(entry.name);
            } else {
                plan.put(entry.id, action);
            }
        }
        if (plan.isEmpty()) {
            return result;
        }

        monitor.beginTask("Import connections", plan.size());
        JsonObject configuration = importFile.configuration.deepCopy();
        JsonObject connectionsJson = Objects.requireNonNull(getObject(configuration, CFG_CONNECTIONS));
        retainKeys(connectionsJson, plan::containsKey);
        if (importFile.placement != null) {
            applyPlacement(importFile, configuration);
        }
        NetworkProfileImport profiles;
        try {
            profiles = new NetworkProfileImport(registry, configuration, importFile.secrets);
        } catch (RuntimeException e) {
            throw invalidContent(e);
        }
        profiles.apply(configuration);
        result.renamedProfiles.addAll(profiles.getRenamed());
        result.missingProfiles.addAll(profiles.getMissing());
        result.unreadProfiles.addAll(profiles.getUnread());
        Set<String> usedTypes = new HashSet<>();
        for (String id : connectionsJson.keySet()) {
            JsonObject cfgJson = getObject(Objects.requireNonNull(getObject(connectionsJson, id)), CFG_CONFIGURATION);
            String type = cfgJson == null ? null : getString(cfgJson, RegistryConstants.ATTR_TYPE);
            if (type != null) {
                usedTypes.add(type);
            }
        }
        retainKeys(getObject(configuration, CFG_CONNECTION_TYPES), usedTypes::contains);
        Map<String, Set<String>> newDrivers = getNewDrivers(connectionsJson);
        boolean driversAdded = registerPendingDrivers(importFile, connectionsJson);
        Set<String> newConnectionTypes = new HashSet<>();
        JsonObject typesJson = getObject(configuration, CFG_CONNECTION_TYPES);
        if (typesJson != null) {
            for (String typeId : typesJson.keySet()) {
                if (DataSourceProviderRegistry.getInstance().getConnectionType(typeId, null) == null) {
                    newConnectionTypes.add(typeId);
                }
            }
        }

        // Parse into a separate registry of the same project: the serializer creates the descriptors, folders,
        // profiles and connection types exactly as when it reads the project's own configuration
        byte[] data = configuration.toString().getBytes(StandardCharsets.UTF_8);
        TransferConfigurationManager manager = new TransferConfigurationManager(data);
        DataSourceRegistry<DataSourceDescriptor> scratch = new DataSourceRegistry<>(
            registry.getProject(), manager, registry.getPreferenceStore());
        DataSourceParseResults parseResults = new DataSourceParseResults();
        try {
            new DataSourceSerializerModern<>(scratch).parseDataSources(manager.storage, manager, parseResults, null);
        } catch (DBException | IOException | RuntimeException e) {
            removeNew(newDrivers, newConnectionTypes);
            throw invalidContent(e);
        } finally {
            Arrays.fill(data, (byte) 0);
            manager.setData(null);
        }
        if (driversAdded) {
            try {
                DataSourceProviderRegistry.getInstance().saveDrivers();
            } catch (DBException e) {
                removeNew(newDrivers, newConnectionTypes);
                throw e;
            }
        }

        try (DataSourceRegistry<?>.CombinedSave ignored = registry.saveTogether()) {
            // Network profiles first, so the connections that use them are saved together with them
            scratch.getNetworkProfiles().getProfiles().forEach(registry.getNetworkProfiles()::addOrUpdateProfile);
            profiles.fillLogins();
            // Folders of the file (chosen at export, possibly empty)
            JsonObject foldersJson = getObject(configuration, CFG_FOLDERS);
            if (foldersJson != null) {
                // Read before any folder is created: creating a nested folder creates its parents too
                Set<String> existingPaths = new HashSet<>();
                for (DBPDataSourceFolder folder : registry.getAllFolders()) {
                    existingPaths.add(folder.getFolderPath());
                }
                for (String folderPath : foldersJson.keySet()) {
                    DataSourceFolder folder = registry.findFolderByPath(folderPath, true, null);
                    JsonObject folderJson = getObject(foldersJson, folderPath);
                    if (folderJson != null && !existingPaths.contains(folderPath)) {
                        folder.setDescription(getString(folderJson, RegistryConstants.ATTR_DESCRIPTION));
                    }
                }
            }

            // Names that the connections of this import get: a copy takes another one
            Set<NameInFolder> newNames = new HashSet<>();
            for (ImportEntry entry : importFile.entries) {
                if (plan.containsKey(entry.id)) {
                    newNames.add(new NameInFolder(entry.folderPath, entry.targetName));
                }
            }
            // Two entries can replace one existing connection: one has its ID, the other its name. The one with the ID goes
            // first and replaces it, the other one is added
            List<DBPDataSourceContainer> ordered = new ArrayList<>(parseResults.addedDataSources);
            ordered.sort(Comparator.comparing(parsed -> {
                ImportEntry entry = findEntry(importFile, parsed.getId());
                return entry == null || entry.conflict != ConflictKind.SAME_ID;
            }));
            for (DBPDataSourceContainer parsed : ordered) {
                if (!(parsed instanceof DataSourceDescriptor source) || !plan.containsKey(source.getId())) {
                    continue;
                }
                ConflictAction action = plan.get(source.getId());
                ImportEntry entry = findEntry(importFile, source.getId());
                monitor.subTask(source.getName());
                // Cross-registry copy: the default storage and the folder of the target registry
                DataSourceDescriptor copy = new DataSourceDescriptor(source, registry, true);
                createMissingUrl(copy);
                if (entry != null && entry.account != null) {
                    // Both together: the password of the file must not be tried with the new user name
                    boolean savePassword = entry.account.password.length > 0;
                    copy.getConnectionConfiguration().setUserName(entry.account.userName);
                    copy.getConnectionConfiguration().setUserPassword(savePassword ? new String(entry.account.password) : null);
                    copy.setSavePassword(savePassword);
                }
                if (action == ConflictAction.REPLACE && entry != null && entry.existing != null
                    && !result.replacedIds.contains(entry.existing.getId())) {
                    // Keep the existing ID so that scripts bound to the connection still find it
                    String existingId = entry.existing.getId();
                    registry.removeDataSource(entry.existing);
                    copy.setId(existingId);
                    registry.addDataSource(copy);
                    result.replaced++;
                    result.replacedIds.add(existingId);
                } else if (action == ConflictAction.COPY) {
                    copy.setId(DataSourceDescriptor.generateNewId(copy.getDriver()));
                    if (entry != null) {
                        newNames.remove(new NameInFolder(entry.folderPath, entry.targetName));
                        copy.setName(getUniqueName(registry, entry, newNames));
                        newNames.add(new NameInFolder(entry.folderPath, copy.getName()));
                    }
                    registry.addDataSource(copy);
                    result.copied++;
                    result.importedIds.add(copy.getId());
                } else {
                    if (registry.isUnread(copy.getId())) {
                        copy.setId(DataSourceDescriptor.generateNewId(copy.getDriver()));
                    }
                    if (action == ConflictAction.REPLACE && entry != null
                        && findByName(registry, copy.getName(), entry.folderPath) != null) {
                        copy.setName(getUniqueName(registry, entry, newNames));
                    }
                    registry.addDataSource(copy);
                    result.added++;
                    result.importedIds.add(copy.getId());
                }
                if (copy.getDriver().isTemporary()) {
                    result.missingDrivers.add(copy.getName());
                }
                if (entry != null && entry.unrecognizedType != null) {
                    result.unrecognizedDrivers.add(copy.getName());
                }
                monitor.worked(1);
            }
            if (!newConnectionTypes.isEmpty()) {
                DataSourceProviderRegistry.getInstance().saveConnectionTypes();
            }
        } finally {
            for (DBPDataSourceContainer parsed : parseResults.addedDataSources) {
                parsed.dispose();
            }
            monitor.done();
        }
        registry.flushConfig();
        return result;
    }

    /**
     * Makes the URL from the host, port and database when the file has none, as the connection dialog does when it saves.
     */
    private static void createMissingUrl(@NotNull DataSourceDescriptor dataSource) {
        DBPConnectionConfiguration configuration = dataSource.getConnectionConfiguration();
        if (!CommonUtils.isEmpty(configuration.getUrl())
            || CommonUtils.isEmpty(configuration.getHostName()) && CommonUtils.isEmpty(configuration.getServerName())
            && CommonUtils.isEmpty(configuration.getDatabaseName())) {
            return;
        }
        try {
            configuration.setUrl(dataSource.getDriver().getConnectionURL(configuration));
        } catch (DBException e) {
            // Made again when connecting, which shows the error
            log.debug("No URL for the imported connection " + dataSource.getId(), e); //$NON-NLS-1$
        }
    }

    /**
     * The drivers of these connections that are not registered, by provider.
     */
    @NotNull
    private static Map<String, Set<String>> getNewDrivers(@NotNull JsonObject connectionsJson) {
        Map<String, Set<String>> result = new HashMap<>();
        for (String id : connectionsJson.keySet()) {
            JsonObject connectionJson = Objects.requireNonNull(getObject(connectionsJson, id));
            String providerId = CommonUtils.notEmpty(getString(connectionJson, RegistryConstants.ATTR_PROVIDER));
            String driverId = CommonUtils.notEmpty(getString(connectionJson, RegistryConstants.ATTR_DRIVER));
            DataSourceProviderDescriptor provider = DataSourceProviderRegistry.getInstance().getDataSourceProvider(providerId);
            if (provider != null && provider.getOriginalDriver(driverId) == null) {
                result.computeIfAbsent(providerId, key -> new HashSet<>()).add(driverId);
            }
        }
        return result;
    }

    /**
     * Takes back the drivers and connection types that reading the connections of a refused import registered.
     */
    private static void removeNew(@NotNull Map<String, Set<String>> drivers, @NotNull Set<String> connectionTypes) {
        DataSourceProviderRegistry providers = DataSourceProviderRegistry.getInstance();
        drivers.forEach((providerId, driverIds) -> {
            DataSourceProviderDescriptor provider = Objects.requireNonNull(providers.getDataSourceProvider(providerId));
            for (String driverId : driverIds) {
                if (provider.getOriginalDriver(driverId) instanceof DriverDescriptor driver) {
                    provider.removeDriver(driver);
                }
            }
        });
        for (String typeId : connectionTypes) {
            DBPConnectionType type = providers.getConnectionType(typeId, null);
            if (type != null) {
                providers.removeConnectionType(type);
            }
        }
    }

    /**
     * Registers the pending drivers that the connections to import use; drivers of skipped connections are not created.
     *
     * @return whether there was one, which has to be saved then
     */
    private static boolean registerPendingDrivers(@NotNull ImportFile importFile, @NotNull JsonObject connectionsJson) {
        boolean added = false;
        for (String id : connectionsJson.keySet()) {
            JsonObject connectionJson = Objects.requireNonNull(getObject(connectionsJson, id));
            DriverDescriptor pending = importFile.pendingDrivers.get(CommonUtils.notEmpty(getString(connectionJson, RegistryConstants.ATTR_DRIVER)));
            if (pending == null
                || !pending.getProviderDescriptor().getId().equals(getString(connectionJson, RegistryConstants.ATTR_PROVIDER))
                || pending.getProviderDescriptor().getOriginalDriver(pending.getId()) != null) {
                continue;
            }
            pending.getProviderDescriptor().addDriver(pending);
            added = true;
        }
        return added;
    }

    private static void updateConflicts(@NotNull DataSourceRegistry<?> registry, @NotNull ImportFile importFile) {
        // Looked up once: the preview checks again on every change, with hundreds of connections on both sides
        Map<NameInFolder, DBPDataSourceContainer> containersByName = new HashMap<>();
        for (DBPDataSourceContainer container : registry.getDataSources()) {
            containersByName.putIfAbsent(new NameInFolder(getFolderPath(container), container.getName()), container);
        }
        for (ImportEntry entry : importFile.entries) {
            DBPDataSourceContainer byId = registry.getDataSource(entry.id);
            if (byId != null) {
                entry.conflict = ConflictKind.SAME_ID;
                entry.existing = byId;
                continue;
            }
            DBPDataSourceContainer byName = !entry.chosen && !hasPlace(importFile, entry) ? null
                : containersByName.get(new NameInFolder(getPlace(importFile, entry), entry.targetName));
            entry.conflict = byName == null ? ConflictKind.NONE : ConflictKind.SAME_NAME;
            entry.existing = byName;
        }
        updateChanges(importFile);
    }

    /**
     * Whether a connection that is not chosen would keep the places of the others when it was.
     */
    private static boolean hasPlace(@NotNull ImportFile importFile, @NotNull ImportEntry entry) {
        return CommonUtils.notEmpty(entry.sourceFolderPath).startsWith(importFile.leftOutPath);
    }

    /**
     * The folder of a connection; for one that is not chosen, the folder it would get.
     */
    @Nullable
    private static String getPlace(@NotNull ImportFile importFile, @NotNull ImportEntry entry) {
        Placement placement = importFile.placement;
        if (entry.chosen || placement == null) {
            return entry.folderPath;
        }
        if (entry.sourceFolderPath == null || placement.folderMode() == FolderMode.NONE) {
            return placement.targetPath();
        }
        String path = entry.sourceFolderPath.substring(importFile.leftOutPath.length());
        return placement.targetPath() == null ? path : placement.targetPath() + "/" + path; //$NON-NLS-1$
    }

    /**
     * The existing connections for {@link ConnectionComparison}, with their credentials only if the file has some too.
     */
    @Nullable
    private static JsonObject createExistingConfiguration(@NotNull DataSourceRegistry<?> registry, boolean secrets) {
        List<DataSourceDescriptor> descriptors = getExportable(registry, registry.getDataSources());
        if (descriptors.isEmpty()) {
            return null;
        }
        try {
            for (DataSourceDescriptor descriptor : descriptors) {
                descriptor.resolveSecretsIfNeeded();
            }
            return createConfiguration(new VoidProgressMonitor(), registry, descriptors, List.of(), secrets);
        } catch (DBException e) {
            log.warn("The connections of the file can't be compared with the existing ones", e); //$NON-NLS-1$
            return null;
        }
    }

    private static void updateChanges(@NotNull ImportFile importFile) {
        for (ImportEntry entry : importFile.entries) {
            if (entry.existing == null || entry.isExistingOfPolicy() || importFile.existingConfiguration == null) {
                entry.changes = null;
                entry.comparedWith = null;
                entry.passwordRemoved = false;
                continue;
            }
            ComparedWith comparedWith = new ComparedWith(entry.existing.getId(), entry.targetName, entry.account);
            if (!comparedWith.equals(entry.comparedWith)) {
                entry.comparedWith = comparedWith;
                DBPConnectionConfiguration existingInfo = entry.existing.getConnectionConfiguration();
                String existingPassword = importFile.secrets || !entry.existing.isSavePassword() ? null
                    : CommonUtils.nullIfEmpty(existingInfo.getUserPassword());
                entry.changes = ConnectionComparison.compare(importFile.existingConfiguration, entry.existing.getId(),
                    importFile.configuration, entry.id, entry.targetName, importFile.profileNames, entry.account,
                    existingPassword);
                boolean handlerPassword = existingInfo.getHandlers().stream()
                    .anyMatch(handler -> handler.isSavePassword() && !CommonUtils.isEmpty(handler.getPassword()));
                entry.passwordRemoved = existingPassword != null && (entry.account == null || entry.account.hasNoPassword())
                    || !importFile.secrets && handlerPassword;
            }
        }
    }

    @Nullable
    private static DBPDataSourceContainer findByName(
        @NotNull DataSourceRegistry<?> registry,
        @NotNull String name,
        @Nullable String folderPath
    ) {
        for (DBPDataSourceContainer container : registry.getDataSources()) {
            if (name.equals(container.getName()) && Objects.equals(folderPath, getFolderPath(container))) {
                return container;
            }
        }
        return null;
    }

    @Nullable
    private static String getFolderPath(@NotNull DBPDataSourceContainer container) {
        DBPDataSourceFolder folder = container.getFolder();
        return folder == null ? null : folder.getFolderPath();
    }

    /**
     * A name for a copy: neither used in the folder nor given to another connection of the import.
     */
    @NotNull
    private static String getUniqueName(
        @NotNull DataSourceRegistry<?> registry,
        @NotNull ImportEntry entry,
        @NotNull Set<NameInFolder> newNames
    ) {
        return getUniqueName(entry.name, name -> newNames.contains(new NameInFolder(entry.folderPath, name))
            || findByName(registry, name, entry.folderPath) != null);
    }

    /**
     * "Name (2)", "Name (3)", … : the first one not used.
     */
    @NotNull
    private static String getUniqueName(@NotNull String name, @NotNull Predicate<String> used) {
        for (int i = 2; ; i++) {
            String candidate = name + " (" + i + ")"; //$NON-NLS-1$ //$NON-NLS-2$
            if (!used.test(candidate)) {
                return candidate;
            }
        }
    }

    @Nullable
    private static ImportEntry findEntry(@NotNull ImportFile importFile, @NotNull String id) {
        for (ImportEntry entry : importFile.entries) {
            if (entry.id.equals(id)) {
                return entry;
            }
        }
        return null;
    }

    @NotNull
    private static String getAddress(@NotNull JsonObject cfgJson) {
        String host = getString(cfgJson, RegistryConstants.ATTR_HOST);
        if (CommonUtils.isEmpty(host)) {
            String url = getString(cfgJson, RegistryConstants.ATTR_URL);
            return ConnectionUrlMask.mask(
                CommonUtils.notEmpty(CommonUtils.isEmpty(url) ? getString(cfgJson, RegistryConstants.ATTR_DATABASE) : url));
        }
        String port = getString(cfgJson, RegistryConstants.ATTR_PORT);
        return CommonUtils.isEmpty(port) ? host : host + ":" + port; //$NON-NLS-1$
    }

    private static boolean hasHandlerPassword(@NotNull JsonObject cfgJson) {
        JsonObject handlersJson = getObject(cfgJson, RegistryConstants.TAG_HANDLERS);
        if (handlersJson != null) {
            for (String key : handlersJson.keySet()) {
                JsonObject handlerJson = getObject(handlersJson, key);
                if (handlerJson != null && hasCredentialPassword(handlerJson)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasCredentialPassword(@NotNull JsonObject target) {
        JsonObject credentialsJson = getObject(target, CFG_CREDENTIALS);
        return credentialsJson != null && !CommonUtils.isEmpty(getString(credentialsJson, RegistryConstants.ATTR_PASSWORD));
    }

    /**
     * Read as {@link DataSourceSerializerModern} reads it.
     */
    @Nullable
    static String getUserName(@NotNull JsonObject cfgJson) {
        String userName = getString(cfgJson, RegistryConstants.ATTR_USER);
        JsonObject credentialsJson = getObject(cfgJson, CFG_CREDENTIALS);
        return CommonUtils.nullIfEmpty(CommonUtils.isEmpty(userName) && credentialsJson != null
            ? getString(credentialsJson, RegistryConstants.ATTR_USER) : userName);
    }

    /**
     * The auth model the connection will use, also for settings of a time before there were auth models.
     */
    @NotNull
    private static DBPAuthModelDescriptor getAuthModel(@NotNull JsonObject cfgJson, @Nullable DBPDriver driver) {
        DBPConnectionConfiguration configuration = new DBPConnectionConfiguration();
        String authModelId = getString(cfgJson, RegistryConstants.ATTR_AUTH_MODEL);
        if (authModelId != null) {
            configuration.setAuthModelId(authModelId);
        }
        configuration.setProperties(JSONUtils.deserializeStringMap(toMap(cfgJson), RegistryConstants.TAG_PROPERTIES));
        configuration.setProviderProperties(JSONUtils.deserializeStringMap(toMap(cfgJson), RegistryConstants.TAG_PROVIDER_PROPERTIES));
        return driver == null ? configuration.getAuthModelDescriptor()
            : driver.getDataSourceProvider().detectConnectionAuthModel(driver, configuration);
    }

    private static boolean isLoginInUrl(@NotNull JsonObject cfgJson) {
        String url = getString(cfgJson, RegistryConstants.ATTR_URL);
        // Else the URL is made again from the host and port
        return url != null && DBPDriverConfigurationType.URL.name().equals(getString(cfgJson, RegistryConstants.ATTR_CONFIGURATION_TYPE))
            && URL_LOGIN.matcher(url).find();
    }

    /**
     * The network handlers that the connection uses: its own ones and those of its network profile in the file, by their ID.
     */
    @NotNull
    private static Map<String, JsonObject> getEnabledHandlers(@NotNull JsonObject configuration, @NotNull JsonObject cfgJson) {
        Map<String, JsonObject> handlers = new LinkedHashMap<>();
        String profileName = getString(cfgJson, CFG_CONFIG_PROFILE);
        JsonObject profilesJson = getObject(configuration, CFG_NETWORK_PROFILES);
        JsonObject profileJson = profileName == null || profilesJson == null
            || !CommonUtils.isEmpty(getString(cfgJson, CFG_CONFIG_PROFILE_SOURCE)) ? null : getObject(profilesJson, profileName);
        for (JsonObject ownerJson : profileJson == null ? List.of(cfgJson) : List.of(cfgJson, profileJson)) {
            JsonObject handlersJson = getObject(ownerJson, RegistryConstants.TAG_HANDLERS);
            if (handlersJson == null) {
                continue;
            }
            for (String id : handlersJson.keySet()) {
                JsonObject handlerJson = getObject(handlersJson, id);
                if (handlerJson != null && JSONUtils.getBoolean(toMap(handlerJson), RegistryConstants.ATTR_ENABLED)) {
                    handlers.put(id, handlerJson);
                }
            }
        }
        return handlers;
    }

    @NotNull
    private static List<String> getFiles(
        @NotNull JsonObject cfgJson,
        @NotNull List<JsonObject> handlersJson,
        @Nullable DBPDriver driver
    ) {
        Set<String> files = new LinkedHashSet<>();
        String database = getString(cfgJson, RegistryConstants.ATTR_DATABASE);
        String sampleUrl = driver == null || !driver.isEmbedded() ? null : driver.getSampleURL();
        if (!CommonUtils.isEmpty(database) && !NO_FILE_DATABASE.matcher(database).matches() && sampleUrl != null
            && (sampleUrl.contains("{" + DBConstants.PROP_FILE + "}") || sampleUrl.contains("{" + DBConstants.PROP_FOLDER + "}"))) {
            // Without the settings after it: H2 ";MODE=x", SQLite "?mode=ro"
            files.add(database.split("[;?]", 2)[0]); //$NON-NLS-1$
        }
        addFiles(files, getObject(cfgJson, RegistryConstants.TAG_PROPERTIES), FILE_PROPERTIES);
        addFiles(files, getObject(cfgJson, RegistryConstants.TAG_PROVIDER_PROPERTIES), FILE_PROVIDER_PROPERTIES);
        addFiles(files, getObject(cfgJson, RegistryConstants.TAG_AUTH_PROPERTIES), FILE_AUTH_PROPERTIES);
        addFiles(files, getObject(cfgJson, CFG_CREDENTIALS), FILE_AUTH_PROPERTIES);
        for (JsonObject handlerJson : handlersJson) {
            JsonObject propertiesJson = getObject(handlerJson, RegistryConstants.TAG_PROPERTIES);
            if (propertiesJson == null) {
                continue;
            }
            addFiles(files, propertiesJson, FILE_SSL_PROPERTIES);
            // The key of the tunnel and of each jump server, unless it logs in in another way now
            for (String name : propertiesJson.keySet()) {
                if (name.equals(ForeignConnectionImport.SSH_PROP_KEY_PATH) || name.endsWith("." + ForeignConnectionImport.SSH_PROP_KEY_PATH)) { //$NON-NLS-1$
                    String prefix = name.substring(0, name.length() - ForeignConnectionImport.SSH_PROP_KEY_PATH.length());
                    if (ForeignConnectionImport.SSH_AUTH_PUBLIC_KEY.equals(getString(propertiesJson, prefix + ForeignConnectionImport.SSH_PROP_AUTH_TYPE))) {
                        addFiles(files, propertiesJson, List.of(name));
                    }
                }
            }
        }
        return List.copyOf(files);
    }

    private static void addFiles(@NotNull Set<String> files, @Nullable JsonObject propertiesJson, @NotNull List<String> names) {
        for (String name : names) {
            String file = propertiesJson == null ? null : getString(propertiesJson, name);
            if (!CommonUtils.isEmptyTrimmed(file)) {
                files.add(file);
            }
        }
    }

    /**
     * Read as {@link DataSourceSerializerModern} reads them, so that nothing runs that is not told.
     */
    @NotNull
    private static Map<String, String> getCommands(@NotNull JsonObject cfgJson) {
        Map<String, String> commands = new LinkedHashMap<>();
        if (AuthModelDatabaseShellCommand.ID.equals(getString(cfgJson, RegistryConstants.ATTR_AUTH_MODEL))) {
            JsonObject authJson = getObject(cfgJson,
                cfgJson.has(RegistryConstants.TAG_AUTH_PROPERTIES) ? RegistryConstants.TAG_AUTH_PROPERTIES : CFG_CREDENTIALS);
            String command = authJson == null ? null
                : JSONUtils.getString(toMap(authJson), AuthModelDatabaseShellCommandCredentials.PROP_COMMAND);
            if (!CommonUtils.isEmptyTrimmed(command)) {
                commands.put(ModelMessages.model_shell_command_event_password, command);
            }
        }
        JsonObject eventsJson = getObject(cfgJson, RegistryConstants.TAG_EVENTS);
        if (eventsJson == null) {
            return commands;
        }
        // One command for an event: the last one, also when it is switched off
        Map<DBPConnectionEventType, String> events = new EnumMap<>(DBPConnectionEventType.class);
        for (String name : eventsJson.keySet()) {
            JsonObject eventJson = getObject(eventsJson, name);
            if (eventJson != null) {
                Map<String, Object> event = toMap(eventJson);
                events.put(
                    CommonUtils.valueOf(DBPConnectionEventType.class, name, DBPConnectionEventType.BEFORE_CONNECT),
                    JSONUtils.getBoolean(event, RegistryConstants.ATTR_ENABLED)
                        ? CommonUtils.notEmpty(JSONUtils.getString(event, RegistryConstants.ATTR_COMMAND)) : ""); //$NON-NLS-1$
            }
        }
        events.forEach((event, command) -> {
            if (!command.isBlank()) {
                commands.put(event.getTitle(), command);
            }
        });
        return commands;
    }

    @NotNull
    private static List<String> getInitQueries(@NotNull JsonObject cfgJson) {
        JsonObject bootstrapJson = getObject(cfgJson, RegistryConstants.TAG_BOOTSTRAP);
        return bootstrapJson == null ? List.of() : JSONUtils.deserializeStringList(toMap(bootstrapJson), RegistryConstants.TAG_QUERY).stream()
            .filter(query -> !query.isBlank())
            .toList();
    }

    @NotNull
    private static Map<String, Object> toMap(@NotNull JsonObject object) {
        return JSONUtils.GSON.fromJson(object, JSONUtils.MAP_TYPE_TOKEN);
    }

    //////////////////////////////////////////////////////////
    // Helpers

    @NotNull
    static DataSourceRegistry<?> getRegistry(@NotNull DBPDataSourceRegistry registry) throws DBException {
        if (registry instanceof DataSourceRegistry<?> dataSourceRegistry) {
            return dataSourceRegistry;
        }
        throw new DBException("Unsupported connection registry: " + registry.getClass().getName());
    }

    @NotNull
    private static byte[] readBytes(@NotNull Path file) throws DBException {
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new DBException("Cannot read " + file, e);
        }
    }

    @NotNull
    private static ConnectionTransferException invalidContent(@Nullable Throwable cause) {
        return new ConnectionTransferException(ConnectionTransferException.Reason.INVALID_CONTENT,
            "The connection file has no valid connection list", cause);
    }

    private static void retainKeys(@Nullable JsonObject object, @NotNull Predicate<String> keep) {
        if (object == null) {
            return;
        }
        for (String key : new ArrayList<>(object.keySet())) {
            if (!keep.test(key)) {
                object.remove(key);
            }
        }
    }

    @Nullable
    static JsonObject getObject(@NotNull JsonObject object, @NotNull String name) {
        JsonElement element = object.get(name);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    @Nullable
    static String getString(@NotNull JsonObject object, @NotNull String name) {
        JsonElement element = object.get(name);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : null;
    }

    /**
     * Configuration manager of the import's separate registry: the file's configuration as its one default storage.
     * A secure manager, so the serializer reads the credentials from the configuration itself. {@link ForeignConnectionImport}
     * also serializes other tools' connections into it (secure: the credentials are written into the configuration).
     */
    static final class TransferConfigurationManager extends DataSourceConfigurationManagerBuffer {
        private final DBPDataSourceConfigurationStorage storage = new DBPDataSourceConfigurationStorage() {
            @NotNull
            @Override
            public String getStorageId() {
                return "connection-transfer"; //$NON-NLS-1$
            }

            @Override
            public boolean isValid() {
                return true;
            }

            @Override
            public boolean isDefault() {
                return true;
            }

            @Override
            public boolean isVirtual() {
                return false;
            }

            @Nullable
            @Override
            public String getStorageSubId() {
                return null;
            }
        };

        TransferConfigurationManager(@Nullable byte[] data) {
            setData(data);
        }

        @Override
        public boolean isReadOnly() {
            return true;
        }

        @Override
        public List<DBPDataSourceConfigurationStorage> getConfigurationStorages() {
            return List.of(storage);
        }
    }
}
