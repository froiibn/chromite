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
package com.seizia.chromite.ui.swing;

import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.ext.mssql.auth.SQLServerAuthModelADPassword;
import com.seizia.chromite.ext.mssql.auth.SQLServerAuthModelMFA;
import com.seizia.chromite.ext.mssql.auth.SQLServerAuthModelNTLM;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPErrorAssistant;
import com.seizia.chromite.model.connection.ConnectionUrlMask;
import com.seizia.chromite.model.connection.DBPAuthModelDescriptor;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPConnectionEventType;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.net.DBWHandlerConfiguration;
import com.seizia.chromite.model.net.DBWHandlerType;
import com.seizia.chromite.model.net.DBWNetworkProfile;
import com.seizia.chromite.model.net.DBWUtils;
import com.seizia.chromite.model.runtime.DBRQuestionRefusedException;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.registry.DataSourceDescriptor;
import com.seizia.chromite.registry.RegistryConstants;
import com.seizia.chromite.runtime.jobs.ConnectionTestJob;
import com.seizia.chromite.ui.swing.internal.ConnectionMessages;
import com.seizia.chromite.utils.DataSourceUtils;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * One test of the chosen servers: a connect to each of them, at most once, a few at the same time.
 *
 * 설계:
 * <ul>
 *     <li>서버마다 임시 사본을 {@link ConnectionTestJob}(연결 대화상자의 연결 테스트와 같은 작업)으로 한 번 연결하고 끊는다. 저장된 연결과 열린
 *     세션은 건드리지 않는다. 사본에서는 연결 이벤트의 명령, 초기화 SQL, 기본 데이터베이스·스키마를 뺀다: 많은 서버에서 한꺼번에 실행할
 *     것이 아니다.</li>
 *     <li>묻지 않는다. 연결하려면 물어야 하는 서버(비밀번호, 터널, 드라이버 내려받기, 브라우저 로그인)는 이유와 함께 테스트하지 않은 것으로
 *     둔다. 수백 개를 차례로 묻게 되기 때문이다. 연결 도중의 질문은 {@link UnattendedRuns}가 거절한다.</li>
 *     <li>서버가 계정을 잠그지 않게, 같은 호스트의 같은 계정은 하나씩 연결하고 비밀번호가 거절되면 나머지는 연결하지 않는다. 도메인 계정은
 *     호스트가 달라도 한 계정이다. 포트가 다른 서버도 한 호스트로 보지만, 이 PC의 주소는 사용자가 연 터널의 입구일 수 있어 포트까지 본다.</li>
 *     <li>SSH 터널도 같은 길(호스트와 사용자)이면 처음 열릴 때까지 하나씩 하고, 열리지 않으면 나머지는 연결하지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성(작업 1164, docs/chromite/connection-transfer.md "연결 테스트")
 */
final class ConnectionTestRun {

    private static final Log log = Log.getLog(ConnectionTestRun.class);

    private static final int MAX_PARALLEL = 4;

    private static final Pattern PORT = Pattern.compile(":\\d+$"); //$NON-NLS-1$
    private static final Pattern LOOPBACK = Pattern.compile("(localhost|127\\.[\\d.]+|\\[?::1]?)(:.*)?"); //$NON-NLS-1$
    // Auth models that sign in on a web page, and the values of the driver settings that do the same
    private static final Set<String> BROWSER_MODELS =
        Set.of(SQLServerAuthModelMFA.ID, "clickhouse_cloud_sso", "clickhouse_oidc"); //$NON-NLS-1$ //$NON-NLS-2$
    private static final List<String> BROWSER_VALUES = List.of("externalbrowser", "activedirectoryinteractive"); //$NON-NLS-1$ //$NON-NLS-2$
    // The account is of a domain, not of one server
    private static final Set<String> DOMAIN_MODELS = Set.of(SQLServerAuthModelNTLM.ID, SQLServerAuthModelADPassword.ID);

    enum State {
        WAITING, RUNNING, CONNECTED, FAILED, NOT_TESTED, STOPPED
    }

    /**
     * @param text what the list shows
     */
    record Result(@NotNull State state, @NotNull String text) {
    }

    private static final class Item {
        final DBPDataSourceContainer server;
        // Null: a file database or no account to refuse
        @Nullable
        final String account;
        @Nullable
        final String tunnel;

        Item(@NotNull DBPDataSourceContainer server) {
            this.server = server;
            this.tunnel = getTunnelKey(server);
            this.account = getAccountKey(server, tunnel);
        }
    }

    private final Runnable onChange;
    private final List<Item> pending = new ArrayList<>();
    private final Map<DBPDataSourceContainer, Result> results = new HashMap<>();
    // Accounts and tunnels a test is using now
    private final Set<String> busy = new HashSet<>();
    private final Set<String> openedTunnels = new HashSet<>();
    // Refused accounts and tunnels that did not open, with the name of the server that showed it
    private final Map<String, String> failed = new HashMap<>();
    private int workers;
    private volatile boolean stopped;

    /**
     * @param onChange called in any thread after a result changed
     */
    ConnectionTestRun(@NotNull List<DBPDataSourceContainer> servers, @NotNull Runnable onChange) {
        this.onChange = onChange;
        for (DBPDataSourceContainer server : servers) {
            pending.add(new Item(server));
            results.put(server, new Result(State.WAITING, ConnectionMessages.test_servers_waiting));
        }
    }

    void start() {
        workers = Math.min(MAX_PARALLEL, pending.size());
        for (int i = 0; i < workers; i++) {
            Thread.ofVirtual().name("Connection test " + (i + 1)).start(this::work); //$NON-NLS-1$
        }
    }

    /**
     * No more servers are tested, and the connects under way are canceled.
     */
    synchronized void stop() {
        stopped = true;
        for (Item item : pending) {
            results.put(item.server, new Result(State.STOPPED, ConnectionMessages.test_servers_stopped));
        }
        pending.clear();
        notifyAll();
        onChange.run();
    }

    synchronized boolean isDone() {
        return workers == 0;
    }

    @Nullable
    synchronized Result getResult(@NotNull DBPDataSourceContainer server) {
        return results.get(server);
    }

    synchronized int count(@NotNull State state) {
        return (int) results.values().stream().filter(result -> result.state() == state).count();
    }

    private void work() {
        try {
            for (Item item = take(); item != null; item = take()) {
                Result result;
                try {
                    result = test(item);
                } catch (Throwable e) {
                    log.debug("Error testing a connection", e);
                    result = createFailed(e);
                }
                finish(item, result);
            }
        } finally {
            synchronized (this) {
                workers--;
            }
            onChange.run();
        }
    }

    /**
     * The next server whose account and tunnel no other test is using; null when none is left.
     */
    @Nullable
    private synchronized Item take() {
        while (!pending.isEmpty()) {
            for (int i = 0; i < pending.size(); i++) {
                Item item = pending.get(i);
                String reason = getFailedBefore(item);
                if (reason != null) {
                    pending.remove(i--);
                    results.put(item.server, createNotTested(reason));
                    onChange.run();
                } else if (!busy.contains(item.account) && (openedTunnels.contains(item.tunnel) || !busy.contains(item.tunnel))) {
                    pending.remove(i);
                    if (item.account != null) {
                        busy.add(item.account);
                    }
                    if (item.tunnel != null) {
                        busy.add(item.tunnel);
                    }
                    results.put(item.server, new Result(State.RUNNING, ConnectionMessages.test_servers_running));
                    onChange.run();
                    return item;
                }
            }
            if (!pending.isEmpty()) {
                try {
                    wait();
                } catch (InterruptedException e) {
                    return null;
                }
            }
        }
        return null;
    }

    @Nullable
    private String getFailedBefore(@NotNull Item item) {
        String refusedBy = failed.get(item.account);
        if (refusedBy != null) {
            return NLS.bind(ConnectionMessages.test_servers_refused_before, refusedBy);
        }
        String closedBy = failed.get(item.tunnel);
        return closedBy == null ? null : NLS.bind(ConnectionMessages.test_servers_tunnel_before, closedBy);
    }

    private synchronized void finish(@NotNull Item item, @NotNull Result result) {
        results.put(item.server, result);
        if (item.account != null) {
            busy.remove(item.account);
        }
        if (item.tunnel != null) {
            busy.remove(item.tunnel);
        }
        notifyAll();
        onChange.run();
    }

    @NotNull
    private Result test(@NotNull Item item) {
        DataSourceDescriptor copy = createCopy(item.server);
        try {
            String reason = getReasonNotToTest(copy);
            if (reason != null) {
                return createNotTested(reason);
            }
            ConnectionTestJob job = new ConnectionTestJob(copy, session -> {
                // Connecting is the test
            });
            UnattendedRuns.begin(job, UnattendedRuns.Run.forConnectionTest(item.server.getName()));
            job.schedule();
            try {
                while (!job.join(100, null)) {
                    if (stopped) {
                        job.cancel();
                    }
                }
            } catch (InterruptedException e) {
                job.cancel();
                stopped = true;
            }
            return getResult(item, job);
        } finally {
            if (copy.isConnected()) {
                copy.disconnect(new VoidProgressMonitor());
            }
            copy.dispose();
        }
    }

    @NotNull
    private Result getResult(@NotNull Item item, @NotNull ConnectionTestJob job) {
        Throwable error = job.getConnectError();
        if (error == null) {
            if (job.getConnectStatus() == null || !job.getConnectStatus().isOK()) {
                return new Result(State.STOPPED, ConnectionMessages.test_servers_stopped);
            }
            setTunnelOpened(item);
            return new Result(State.CONNECTED, NLS.bind(ConnectionMessages.test_servers_connected, job.getConnectTime()));
        }
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof DBRQuestionRefusedException refused) {
                return createNotTested(CommonUtils.notEmpty(refused.getMessage()));
            }
        }
        if (CommonUtils.hasCause(error, SQLException.class)) {
            // The driver was reached, so the tunnel is open
            setTunnelOpened(item);
            if (item.account != null && isLoginRefused(error)) {
                setFailed(item.account, item);
            }
        } else if (item.tunnel != null) {
            setFailed(item.tunnel, item);
        }
        return createFailed(error);
    }

    private synchronized void setTunnelOpened(@NotNull Item item) {
        if (item.tunnel != null) {
            openedTunnels.add(item.tunnel);
        }
    }

    private synchronized void setFailed(@NotNull String key, @NotNull Item item) {
        failed.putIfAbsent(key, item.server.getName());
    }

    @NotNull
    private static Result createNotTested(@NotNull String reason) {
        return new Result(State.NOT_TESTED, HiddenCharacters.escape(NLS.bind(ConnectionMessages.test_servers_not_tested, reason)));
    }

    @NotNull
    private static Result createFailed(@NotNull Throwable error) {
        String text = ErrorText.summary(error);
        // Some drivers repeat the URL
        int url = text.indexOf("jdbc:"); //$NON-NLS-1$
        if (url >= 0) {
            text = text.substring(0, url) + ConnectionUrlMask.mask(text.substring(url));
        }
        return new Result(State.FAILED, HiddenCharacters.escape(NLS.bind(ConnectionMessages.test_servers_failed, text)));
    }

    private static boolean isLoginRefused(@NotNull Throwable error) {
        if (DBExecUtils.discoverErrorType(null, error) == DBPErrorAssistant.ErrorType.AUTHENTICATION_FAILED) {
            return true;
        }
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            // Class 28: invalid authorization specification
            if (cause instanceof SQLException sql && sql.getSQLState() != null && sql.getSQLState().startsWith("28")) { //$NON-NLS-1$
                return true;
            }
        }
        return false;
    }

    @NotNull
    private static DataSourceDescriptor createCopy(@NotNull DBPDataSourceContainer server) {
        DataSourceDescriptor copy = (DataSourceDescriptor) server.getRegistry().createDataSource(server);
        copy.setTemporary(true);
        copy.getPreferenceStore().setValue(
            ModelPreferences.META_SEPARATE_CONNECTION, ModelPreferences.SeparateConnectionBehavior.NEVER.name());
        DBPConnectionConfiguration configuration = copy.getConnectionConfiguration();
        for (DBPConnectionEventType event : configuration.getDeclaredEvents()) {
            configuration.setEvent(event, null);
        }
        configuration.getBootstrap().reset();
        configuration.setRuntimeAttribute(DBPConnectionConfiguration.ATTRIBUTE_TEST_CONNECTION_SOURCE, server);
        return copy;
    }

    /**
     * What is known without connecting; every other question of the connect is refused when it comes.
     */
    @Nullable
    private static String getReasonNotToTest(@NotNull DataSourceDescriptor copy) {
        DBPConnectionConfiguration configuration = copy.getConnectionConfiguration();
        DBPAuthModelDescriptor model = ConnectionAuthModels.detect(copy.getDriver(), configuration);
        if (BROWSER_MODELS.contains(model.getId()) || hasBrowserValue(configuration)) {
            return ConnectionMessages.test_servers_browser;
        }
        DBPDriver driver = copy.getDriver();
        if (driver.isAnonymousAccess() || driver.isEmbedded()
            || ConnectionAuthModels.getFields(model).passwordLabel() == null || !model.getInstance().isCredentialsPromptRequired()) {
            return null;
        }
        return copy.isSavePassword() ? null : ConnectionMessages.test_servers_no_password;
    }

    private static boolean hasBrowserValue(@NotNull DBPConnectionConfiguration configuration) {
        String url = CommonUtils.notEmpty(configuration.getUrl()).toLowerCase(Locale.ENGLISH);
        if (BROWSER_VALUES.stream().anyMatch(url::contains)) {
            return true;
        }
        List<Object> values = new ArrayList<>(configuration.getProperties().values());
        values.addAll(configuration.getProviderProperties().values());
        values.addAll(configuration.getAuthProperties().values());
        return values.stream().anyMatch(value -> BROWSER_VALUES.contains(CommonUtils.toString(value).toLowerCase(Locale.ENGLISH)));
    }

    @Nullable
    private static String getAccountKey(@NotNull DBPDataSourceContainer server, @Nullable String tunnel) {
        DBPConnectionConfiguration configuration = server.getConnectionConfiguration();
        if (server.getDriver().isEmbedded()) {
            return null;
        }
        String user = CommonUtils.notEmpty(configuration.getUserName()).trim().toLowerCase(Locale.ENGLISH);
        boolean domainModel = DOMAIN_MODELS.contains(ConnectionAuthModels.detect(server.getDriver(), configuration).getId());
        if (domainModel || user.indexOf('\\') >= 0 || user.indexOf('@') >= 0) {
            return "account " + user; //$NON-NLS-1$
        }
        String address = QueryStatusLine.describeAddress(server);
        if (address == null) {
            address = CommonUtils.notEmpty(configuration.getUrl());
        }
        address = address.trim().toLowerCase(Locale.ENGLISH);
        if (!LOOPBACK.matcher(address).matches()) {
            address = PORT.matcher(address).replaceFirst(""); //$NON-NLS-1$
        }
        // Behind a tunnel the same address can be another host
        return "account " + user + '\n' + address + '\n' + CommonUtils.notEmpty(tunnel); //$NON-NLS-1$
    }

    /**
     * The servers a tunnel goes through, with their users.
     */
    @Nullable
    private static String getTunnelKey(@NotNull DBPDataSourceContainer server) {
        List<DBWHandlerConfiguration> handlers = new ArrayList<>(server.getConnectionConfiguration().getHandlers());
        DBWNetworkProfile profile = DBWUtils.getNetworkProfile(server);
        if (profile != null) {
            // The profile's handler replaces the connection's own
            handlers.addAll(profile.getConfigurations());
        }
        DBWHandlerConfiguration tunnel = null;
        for (DBWHandlerConfiguration handler : handlers) {
            if (handler.isEnabled() && handler.getType() == DBWHandlerType.TUNNEL) {
                tunnel = handler;
            }
        }
        if (tunnel == null) {
            return null;
        }
        StringBuilder key = new StringBuilder("tunnel"); //$NON-NLS-1$
        int count = tunnel.getIntProperty(DataSourceUtils.PROP_JUMP_SERVER + ".count", Integer.MAX_VALUE); //$NON-NLS-1$
        for (int i = 0; i < count; i++) {
            String prefix = DataSourceUtils.getJumpServerSettingsPrefix(i);
            if (!tunnel.getBooleanProperty(prefix + RegistryConstants.ATTR_ENABLED)) {
                break;
            }
            key.append('\n').append(tunnel.getStringProperty(prefix + RegistryConstants.ATTR_NAME))
                .append('@').append(tunnel.getStringProperty(prefix + DBWHandlerConfiguration.PROP_HOST));
        }
        return key.append('\n').append(tunnel.getUserName()).append('@')
            .append(tunnel.getStringProperty(DBWHandlerConfiguration.PROP_HOST)).toString().toLowerCase(Locale.ENGLISH);
    }
}
