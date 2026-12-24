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
package com.seizia.chromite.model.ai.engine.copilot;

import com.microsoft.copilot.ConnectionState;
import com.microsoft.copilot.CopilotClient;
import com.microsoft.copilot.generated.rpc.NetworkAuthenticateBasicRequest;
import com.microsoft.copilot.generated.rpc.NetworkAuthenticateBasicResult;
import com.microsoft.copilot.generated.rpc.NetworkScope;
import com.microsoft.copilot.rpc.ClientGitHubOptions;
import com.microsoft.copilot.rpc.ClientInfo;
import com.microsoft.copilot.rpc.ClientObservabilityOptions;
import com.microsoft.copilot.rpc.CopilotClientMode;
import com.microsoft.copilot.rpc.CopilotClientOptions;
import com.microsoft.copilot.rpc.NetworkConfig;
import com.microsoft.copilot.rpc.RuntimeConnection;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.ai.internal.AIMessages;
import com.seizia.chromite.model.connection.DBPAuthInfo;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.net.GlobalProxyAuthenticator;
import com.seizia.chromite.utils.GeneralUtils;
import com.seizia.chromite.utils.RuntimeUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;

/**
 * The GitHub Copilot runtime of this process: one child process, started with the first request and stopped with the application.
 *
 * 설계:
 * <ul>
 *     <li>SDK는 실행 파일을 앱 안에서 돌리는 방식도 주지만, 실행 파일이 죽을 때 앱이 함께 죽지 않도록 자식 프로세스로만 띄운다. 표준 입출력으로
 *     말하므로 포트를 열지 않고, 앱이 갑자기 죽으면 입력이 닫혀 자식도 끝난다.</li>
 *     <li>대화가 여럿이어도 프로세스는 하나다. 토큰은 프로세스가 아니라 세션과 모델 목록 요청에 표준 입력으로 넘긴다. 명령줄과 환경 변수에는
 *     토큰이 없고, 사용자가 토큰을 바꿔도 프로세스를 다시 띄우지 않는다.</li>
 *     <li>{@link CopilotClientMode#EMPTY}: 내장 도구, 지시 파일, 설정 찾기를 모두 끈 상태에서 시작한다. 그래도 홈 폴더의
 *     {@code mcp-config.json}은 읽으므로, 홈·작업·임시 폴더를 시작할 때마다 새로 만든 빈 폴더({@code ChromiteData/copilot/run/<pid>})로 준다.
 *     끝나면 지운다. 앱이 죽어 남은 폴더는 다음 시작 때 지운다(대화 글이 들어 있다).</li>
 *     <li>환경 변수는 고른 것만 넘긴다({@link #createEnvironment}). 사용자의 {@code GH_TOKEN}, {@code COPILOT_*}, 홈 폴더가 넘어가지 않는다.
 *     텔레메트리와 "이 PC에 로그인된 사용자"는 끈다.</li>
 *     <li>프록시: 앱에 설정한 프록시가 있으면 실행 파일의 모든 요청에 쓰고, 없으면 실행 파일이 시스템 설정을 따른다.</li>
 *     <li>SDK는 {@code java.util.logging}에 실행 파일의 출력과 스택을 적는다. 토큰이나 대화가 로그에 남지 않도록 끈다. 로거를 필드로 잡아 두지
 *     않으면 가비지 컬렉션 뒤에 설정이 풀린다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-25 최초 작성 (작업 36, docs/chromite/copilot-provider.md "프로세스")
 */
public final class CopilotRuntime {

    private static final Log log = Log.getLog(CopilotRuntime.class);

    private static final Logger SDK_LOG = Logger.getLogger("com.microsoft.copilot"); //$NON-NLS-1$

    private static final int START_TIMEOUT_SECONDS = 60;
    private static final int STOP_TIMEOUT_SECONDS = 3;

    private static final CopilotRuntime INSTANCE = new CopilotRuntime();

    static {
        SDK_LOG.setLevel(Level.OFF);
    }

    @Nullable
    private CopilotClient client;
    @Nullable
    private Path runFolder;

    private CopilotRuntime() {
    }

    @NotNull
    static CopilotRuntime getInstance() {
        return INSTANCE;
    }

    /**
     * Ends the child process if it runs. Called when the application ends.
     */
    public static void shutdown() {
        INSTANCE.stop();
    }

    /**
     * The connection to the running runtime; starts it if it does not run or has crashed.
     */
    @NotNull
    synchronized CopilotClient getClient(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (client != null && isAlive(client)) {
            return client;
        }
        stop();
        CopilotRuntimeInstaller installer = CopilotRuntimeInstaller.getInstance();
        if (installer == null) {
            throw new DBException(AIMessages.ai_copilot_unsupported_system);
        }
        Path executable = installer.getExecutable();
        if (executable == null) {
            throw new DBException(AIMessages.ai_copilot_runtime_missing);
        }
        try {
            Path folder = createRunFolder();
            runFolder = folder;
            client = new CopilotClient(createOptions(executable, folder));
        } catch (IOException e) {
            throw new DBException(AIMessages.ai_copilot_start_failed, e);
        }
        try {
            CopilotErrors.await(monitor, client.start(), START_TIMEOUT_SECONDS, null);
        } catch (DBException e) {
            stop();
            throw e;
        }
        return client;
    }

    /**
     * Whether the runtime of the connection still answers. False soon after its process ended.
     */
    static boolean isAlive(@NotNull CopilotClient client) {
        return client.getState() == ConnectionState.CONNECTED;
    }

    private synchronized void stop() {
        CopilotClient current = client;
        client = null;
        if (current != null) {
            try {
                // A runtime that crashed can't answer the request to stop
                (isAlive(current) ? current.stop() : current.forceStop()).get(STOP_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                current.forceStop();
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                log.debug("Copilot runtime did not stop by itself, ending it");
                try {
                    current.forceStop().get(STOP_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                } catch (Exception ex) {
                    log.debug("Copilot runtime not ended: " + ex.getClass().getSimpleName());
                }
            }
        }
        if (runFolder != null) {
            CopilotRuntimeInstaller.deleteFolder(runFolder);
            runFolder = null;
        }
    }

    /**
     * A new empty folder for this process; deletes the folders that ended processes left.
     */
    @NotNull
    private static Path createRunFolder() throws IOException {
        Path root = CopilotRuntimeInstaller.getDataFolder().resolve("run"); //$NON-NLS-1$
        Files.createDirectories(root);
        long ownPid = ProcessHandle.current().pid();
        try (Stream<Path> folders = Files.list(root)) {
            for (Path folder : folders.toList()) {
                long pid = CommonUtils.toLong(folder.getFileName().toString());
                if (pid == ownPid || ProcessHandle.of(pid).isEmpty()) {
                    CopilotRuntimeInstaller.deleteFolder(folder);
                }
            }
        }
        Path folder = root.resolve(String.valueOf(ownPid));
        if (Files.exists(folder)) {
            // Leftover configuration files would be read by the runtime
            throw new IOException("Folder can't be emptied: " + folder);
        }
        for (String name : List.of("home", "work", "tmp", "user")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            Files.createDirectories(folder.resolve(name));
        }
        return folder;
    }

    @NotNull
    private static CopilotClientOptions createOptions(@NotNull Path executable, @NotNull Path folder) {
        RuntimeConnection connection = RuntimeConnection.forSpawnedStdio(executable.toString())
            .setEnvironment(createEnvironment(folder))
            .setWorkingDirectory(folder.resolve("work").toString()) //$NON-NLS-1$
            .setBaseDirectory(folder.resolve("home").toString()); //$NON-NLS-1$
        return new CopilotClientOptions()
            .setMode(CopilotClientMode.EMPTY)
            .setRuntime(connection)
            .setGitHub(new ClientGitHubOptions().setUseLoggedInUser(false))
            .setClientInfo(new ClientInfo()
                .setApplicationName(GeneralUtils.getProductName())
                .setApplicationVersion(GeneralUtils.getProductVersion().toString()))
            .setObservability(new ClientObservabilityOptions().setLogLevel("none")) //$NON-NLS-1$
            .setNetwork(new NetworkConfig()
                .setScope(NetworkScope.RUNTIME)
                .setResolveProxy(request -> CompletableFuture.completedFuture(getProxy()))
                .setAuthenticateBasic(request -> CompletableFuture.completedFuture(getProxyCredentials(request))));
    }

    /**
     * The whole environment of the child process: what the system needs, folders of its own instead of the user's, and
     * telemetry off.
     */
    @NotNull
    private static Map<String, String> createEnvironment(@NotNull Path folder) {
        Map<String, String> environment = new LinkedHashMap<>();
        for (String name : List.of("SystemRoot", "SystemDrive", "windir", "ComSpec", "PROCESSOR_ARCHITECTURE", "NUMBER_OF_PROCESSORS", "LANG")) {
            String value = System.getenv(name);
            if (value != null) {
                environment.put(name, value);
            }
        }
        String user = folder.resolve("user").toString(); //$NON-NLS-1$
        String temp = folder.resolve("tmp").toString(); //$NON-NLS-1$
        if (RuntimeUtils.isWindows()) {
            environment.put("USERPROFILE", user); //$NON-NLS-1$
            environment.put("APPDATA", user); //$NON-NLS-1$
            environment.put("LOCALAPPDATA", user); //$NON-NLS-1$
            environment.put("TEMP", temp); //$NON-NLS-1$
            environment.put("TMP", temp); //$NON-NLS-1$
        } else {
            environment.put("PATH", "/usr/bin:/bin"); //$NON-NLS-1$ //$NON-NLS-2$
            environment.put("HOME", user); //$NON-NLS-1$
            environment.put("TMPDIR", temp); //$NON-NLS-1$
        }
        environment.put("COPILOT_TELEMETRY_DISABLED", "true"); //$NON-NLS-1$ //$NON-NLS-2$
        return environment;
    }

    /**
     * The proxy of the application's settings as the runtime takes it, or null to follow the system's settings.
     */
    @Nullable
    private static String getProxy() {
        DBPPreferenceStore preferences = DBWorkbench.getPlatform().getPreferenceStore();
        String host = preferences.getString(ModelPreferences.UI_PROXY_HOST);
        int port = preferences.getInt(ModelPreferences.UI_PROXY_PORT);
        return CommonUtils.isEmptyTrimmed(host) || port <= 0 ? null : "PROXY " + host.trim() + ":" + port; //$NON-NLS-1$ //$NON-NLS-2$
    }

    @Nullable
    private static NetworkAuthenticateBasicResult getProxyCredentials(@NotNull NetworkAuthenticateBasicRequest request) {
        if (getProxy() == null || Boolean.TRUE.equals(request.previousRejected())) {
            return null;
        }
        try {
            DBPAuthInfo credentials = GlobalProxyAuthenticator.readCredentials();
            return credentials == null || CommonUtils.isEmpty(credentials.getUserName())
                ? null
                : new NetworkAuthenticateBasicResult(credentials.getUserName(), CommonUtils.notEmpty(credentials.getUserPassword()));
        } catch (DBException e) {
            log.debug("Proxy credentials not read", e);
            return null;
        }
    }
}
