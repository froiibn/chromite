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
package com.seizia.chromite.model.connection;

import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DatabaseURL;
import com.seizia.chromite.model.net.DBWHandlerConfiguration;
import com.seizia.chromite.model.net.DBWHandlerType;
import com.seizia.chromite.model.net.DBWNetworkProfile;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A connection rule of the company policy ({@link DBPCompanyPolicy}): which connections it is for and what it forces on them.
 *
 * 설계: 연결이 가는 곳은 호스트 칸, 직접 쓴 JDBC URL, 드라이버 속성, SSH 터널의 원격 호스트 어디에나 적을 수 있고, 어느 것이 이기는지는
 * 드라이버마다 다르다. URL의 형식도 드라이버마다 달라 하나씩 흉내 내면 놓친 형식이 구멍이 된다. 그래서 이기는 하나를 고르지 않고 적힌 주소를 모두 모아 하나라도 맞으면 규칙이 걸리게 한다: 쓰이지 않는 칸 때문에 더
 * 걸리는 일은 있어도, 다른 칸에 적어 빠져나가는 일은 없다. DNS 별칭과 IP 주소는 이름을 풀지 않으므로 적힌 글자로만 맞춘다.
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (작업 738, docs/chromite/company-policy.md "연결 규칙이 맞는 것")
 * - 2026-12-26 드라이버의 기본 포트를 고쳐도 JDBC 드라이버는 원래 포트로 가므로 둘 다 모으고, 사용자가 등록한 드라이버는 어느 포트에나 맞게 함 (작업 753)
 * - 2026-12-26 드라이버 설정도 사용자의 것이므로 URL 틀로 만든 URL과 고친 기본 속성도 모으고, "임베디드"는 고치기 전의 값으로 봄. 클래스를 바꾼 드라이버는
 *   사용자가 등록한 것처럼 어느 포트에나 맞게 함 (작업 754)
 * - 2026-12-26 Chromite Agent 도구의 상한 (작업 739)
 * - 2026-12-27 {@code *}가 여럿인 글과 콜론이 많은 IPv6 주소가 긴 이름에서 몇 초씩 걸리지 않게 함. 맞는 것은 같다 (작업 740)
 * - 2026-12-28 드라이버를 적은 규칙이 그 드라이버를 복사한 드라이버에도 맞음: 복사하면 규칙을 피할 수 있었다 (작업 1131)
 *
 * @param host     pattern of {@link #pattern}, null for any
 * @param port     null for any
 * @param database pattern of {@link #pattern}, null for any
 * @param driver   pattern of {@link #pattern}, null for any
 * @param typeId   the forced connection type, null for none
 * @param agentTools limits of the tools of Chromite Agent
 */
record DBPCompanyPolicyRule(
    @Nullable Pattern host,
    @Nullable Integer port,
    @Nullable Pattern database,
    @Nullable Pattern driver,
    @Nullable String typeId,
    boolean readOnly,
    @NotNull Map<String, DBPCompanyPolicy.ToolLimit> agentTools
) {
    // host=, serverName=, PGHOST=, (HOST=...) in URLs and driver properties; names without case, blanks, '_', '-' and '.'
    private static final Set<String> HOST_KEYS = Set.of("host", "hostname", "hostaddr", "address", "server", "servername", //$NON-NLS-1$
        "failoverpartner", "alternateservers", "pghost", "pghostaddr"); //$NON-NLS-1$
    // The names of a port, with the names of the host it is sure to belong to when both are in one place. Under other names a
    // driver may not read the port at all
    private static final Map<String, Set<String>> PORT_KEYS = Map.of(
        "port", Set.of("host", "server", "servername"), //$NON-NLS-1$
        "portnumber", Set.of("server", "servername"), //$NON-NLS-1$
        "pgport", Set.of("pghost")); //$NON-NLS-1$
    // SQL Server, jTDS: the server is asked for the port of the instance, perhaps also when a port is named
    private static final Set<String> INSTANCE_KEYS = Set.of("instancename", "instance"); //$NON-NLS-1$
    private static final Set<String> DATABASE_KEYS = Set.of("database", "databasename", "dbname", "pgdbname", "servicename", "sid"); //$NON-NLS-1$

    // The hosts after "//" and after the '@' of a user info, up to the path. A password may hold any of these characters, so
    // what follows each '@' is read, not only the last. Oracle: @host:port:sid, @//host, @tcps://host, @tcps:host
    private static final Pattern HOST_LIST = Pattern.compile("(?://|@\\s*(?:\\w+:(?=//)|(?i:tcps?):)?(?://)?)([^/?#]*)"); //$NON-NLS-1$
    // The third part of host:port:sid is a database
    private static final Pattern IPV6_HOST = Pattern.compile("\\[([^\\[\\]:]*:[^\\[\\]:]*:[^\\[\\]]*)](?:\\s*:(.*))?"); //$NON-NLS-1$
    private static final Pattern HOST_PORT_SID = Pattern.compile("([^:]+:\\s*\\d+\\s*):([^:]+)"); //$NON-NLS-1$
    private static final Pattern PORT = Pattern.compile("[0-9]{1,5}"); //$NON-NLS-1$
    // ;user=name@company.com of SQL Server URLs: no host
    private static final Pattern USER_PAIR = Pattern.compile("(?i);\\s*(?:user|user ?name|user ?id|uid)\\s*=[^;]*"); //$NON-NLS-1$
    // The value may be a list: a comma ends it only before another name=. alternateservers=(host:port,host:port) of ShardSphere
    private static final Pattern KEY_VALUE = Pattern.compile(
        "(?:^|[;?&(,])\\s*([A-Za-z%][\\w .%-]*?)\\s*=\\s*(\\([^()=]*\\)|(?:(?!,\\s*[\\w.%-]+\\s*=)[^;&()])*)"); //$NON-NLS-1$
    // (HOST=...)(PORT=...) of one address, or (host=...,port=...)
    private static final Pattern BRACKET_GROUP = Pattern.compile("(?:\\([^()]*\\)\\s*)+"); //$NON-NLS-1$
    // In the template of the URL: the driver gets the port field
    private static final String PORT_PLACEHOLDER = "{" + DBConstants.PROP_PORT + "}"; //$NON-NLS-1$
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\w+)}"); //$NON-NLS-1$
    // The placeholders DatabaseURL fills in; a few drivers have more, which only their own code knows
    private static final Set<String> FIELD_PLACEHOLDERS = Set.of(DBConstants.PROP_HOST, DBConstants.PROP_PORT, DBConstants.PROP_SERVER,
        DBConstants.PROP_DATABASE, DBConstants.PROP_FOLDER, DBConstants.PROP_FILE, DBConstants.PROP_USER);
    private static final String ORACLE_PREFIX = "jdbc:oracle:"; //$NON-NLS-1$
    private static final String MYSQL_PREFIX = "jdbc:mysql:"; //$NON-NLS-1$
    // Driver properties of Oracle that hold what follows the '@' of an URL
    private static final Set<String> ORACLE_ADDRESS_KEYS = Set.of("database", "server"); //$NON-NLS-1$
    // jdbc:sqlite:C:/data/file.db
    private static final Pattern FILE_URL = Pattern.compile("jdbc:\\w+:(?!//)([^?;]+)"); //$NON-NLS-1$

    // jdbc:sybase:Tds:host:port
    private static final Pattern PLAIN_ADDRESS = Pattern.compile(":([^:/?;]+:\\d+)(?=[:/?;]|$)"); //$NON-NLS-1$

    // SSHConstants.PROP_REMOTE_HOST, PROP_REMOTE_PORT: the address the tunnel goes to instead of the connection's host
    private static final String TUNNEL_REMOTE_HOST = "remoteHost"; //$NON-NLS-1$
    private static final String TUNNEL_REMOTE_PORT = "remotePort"; //$NON-NLS-1$

    /**
     * @param port null when it is not known (the default is not known, or the driver asks the server for it): any port matches
     */
    private record Address(@NotNull String host, @Nullable Integer port) {
    }

    /**
     * Where a connection goes, by everything its configuration names.
     */
    record Target(@NotNull Set<Address> addresses, @NotNull Set<String> databases, @NotNull Set<String> drivers) {

        @NotNull
        static Target of(
            @NotNull DBPDataSourceContainer container,
            @NotNull DBPDriver driver,
            @NotNull DBPConnectionConfiguration configuration
        ) {
            return new Collector(container, driver, configuration).collect();
        }
    }

    /**
     * The pattern of a text in the policy: without case, {@code *} stands for any characters. What stands between two {@code *}
     * is taken where it comes first and stays there: a later place matches nothing more, and trying them all takes seconds for a
     * few {@code *} and a long host name.
     */
    @NotNull
    static Pattern pattern(@NotNull String text) {
        String[] parts = text.split("\\*", -1); //$NON-NLS-1$
        int last = parts.length - 1;
        StringBuilder regex = new StringBuilder(Pattern.quote(parts[0]));
        for (int i = 1; i < last; i++) {
            if (!parts[i].isEmpty()) {
                regex.append("(?>.*?").append(Pattern.quote(parts[i])).append(")"); //$NON-NLS-1$ //$NON-NLS-2$
            }
        }
        if (last > 0) {
            regex.append(".*").append(Pattern.quote(parts[last])); //$NON-NLS-1$
        }
        return Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL);
    }

    boolean matches(@NotNull Target target) {
        return (driver == null || target.drivers().stream().anyMatch(text -> driver.matcher(text).matches()))
            && (database == null || target.databases().stream().anyMatch(text -> database.matcher(text).matches()))
            && (host == null && port == null || target.addresses().stream().anyMatch(this::matches));
    }

    private boolean matches(@NotNull Address address) {
        return (host == null || host.matcher(address.host()).matches())
            && (port == null || address.port() == null || port.equals(address.port()));
    }

    /**
     * The form host names are compared in: no blanks, no brackets of an IPv6 address, no dot at the end.
     */
    @NotNull
    static String normalizeHost(@NotNull String host) {
        String text = host.trim();
        if (text.startsWith("[") && text.endsWith("]")) { //$NON-NLS-1$
            text = text.substring(1, text.length() - 1);
        }
        return text.endsWith(".") ? text.substring(0, text.length() - 1) : text; //$NON-NLS-1$
    }

    /**
     * The form database names are compared in; a database file is written with either slash.
     */
    @NotNull
    static String normalizeDatabase(@NotNull String database) {
        return database.trim().replace('\\', '/');
    }

    /**
     * Where the port of a host is named: with the host ({@code host:port}), separately but surely for this host, or perhaps
     * somewhere else.
     */
    private enum PortUse {
        WITH_HOST,
        SEPARATE,
        UNSURE
    }

    private static final class Collector {
        private final DBPDataSourceContainer container;
        private final DBPDriver driver;
        private final DBPConnectionConfiguration configuration;
        @Nullable
        private final DataSourceVariableResolver variables;
        private final Set<Address> addresses = new LinkedHashSet<>();
        private final Set<String> databases = new LinkedHashSet<>();
        // All hosts; those named without a port, with the port the driver takes then
        private final Set<String> hosts = new LinkedHashSet<>();
        private final Set<Address> withoutPort = new LinkedHashSet<>();
        // Ports named apart from a host (port=)
        private final Set<Integer> ports = new LinkedHashSet<>();
        // port=0 and the like: SQL Server takes its default port then
        private boolean unusablePort;
        private boolean namedInstance;
        private final boolean oracle;
        // Where the driver goes when no port is named; null in it when that is not known
        private final Set<Integer> defaultPorts = new LinkedHashSet<>();
        private final boolean hasDefaultPort;

        Collector(
            @NotNull DBPDataSourceContainer container,
            @NotNull DBPDriver driver,
            @NotNull DBPConnectionConfiguration configuration
        ) {
            this.container = container;
            this.driver = driver;
            this.configuration = configuration;
            this.oracle = startsWith(driver.getSampleURL(), ORACLE_PREFIX) || startsWith(configuration.getUrl(), ORACLE_PREFIX);
            Integer defaultPort = toPort(driver.getDefaultPort());
            Integer origDefaultPort = toPort(driver.getOrigDefaultPort());
            // An edited default port is only what the app offers: the JDBC driver keeps its own, which is not known for a driver
            // the user registered or gave another class
            if (origDefaultPort == null || !CommonUtils.equalObjects(driver.getDriverClassName(), driver.getOrigClassName())) {
                defaultPorts.add(null);
            } else {
                defaultPorts.add(origDefaultPort);
                if (defaultPort != null) {
                    defaultPorts.add(defaultPort);
                }
            }
            this.hasDefaultPort = defaultPort != null || origDefaultPort != null;
            DBPPreferenceStore store = container.getPreferenceStore();
            // As when connecting (DataSourceDescriptor.resolvePropertiesFromProfile)
            this.variables = store == null || !store.getBoolean(ModelPreferences.CONNECT_USE_ENV_VARS) ? null
                : new DataSourceVariableResolver(container, configuration) {
                    @Nullable
                    @Override
                    public String get(@NotNull String name) {
                        // The effective type is what is being asked
                        return DBPConnectionConfiguration.VARIABLE_CONN_TYPE.equals(name)
                            || DBPConnectionConfiguration.VARIABLE_CONN_TYPE_LEGACY.equals(name)
                            ? configuration.getOwnConnectionType().getId() : super.get(name);
                    }
                };
        }

        @NotNull
        Target collect() {
            String url = resolve(configuration.getUrl());
            String port = resolve(configuration.getHostPort());
            // The fields may be left over from before the URL was written. SQL Server gets no port when it is the default one
            boolean portUsed = configuration.getConfigurationType() == DBPDriverConfigurationType.MANUAL
                && CommonUtils.notEmpty(driver.getSampleURL()).contains(PORT_PLACEHOLDER)
                && !CommonUtils.equalObjects(toPort(port), toPort(driver.getDefaultPort()));
            addFields(resolve(configuration.getHostName()), port, resolve(configuration.getDatabaseName()), portUsed);
            addDatabase(resolve(configuration.getBootstrap().getDefaultCatalogName()));
            if (url != null) {
                addUrl(url);
            }
            addTemplateUrl();
            List<String[]> properties = new ArrayList<>();
            configuration.getProperties().forEach((name, value) -> addProperty(properties, name, value));
            driver.getConnectionProperties().forEach((name, value) -> {
                // Only what the user edited: Teiid ships "{host}" as it is
                if (!CommonUtils.equalObjects(value, driver.getDefaultConnectionProperties().get(name))) {
                    addProperty(properties, name, CommonUtils.toString(value));
                }
            });
            addKeyValues(properties, false);
            if (oracle) {
                for (String[] property : properties) {
                    if (ORACLE_ADDRESS_KEYS.contains(property[0].toLowerCase(Locale.ROOT))) {
                        addHostLists("@" + property[1]); //$NON-NLS-1$
                    }
                }
            }
            addTunnels(configuration.getHandlers());
            if (!CommonUtils.isEmpty(configuration.getConfigProfileName())) {
                DBWNetworkProfile profile = container.getRegistry().getNetworkProfiles().getProfile(
                    configuration.getConfigProfileSource(), configuration.getConfigProfileName());
                if (profile != null) {
                    addTunnels(profile.getConfigurations());
                }
            }
            combinePorts();
            return new Target(addresses, databases, getDriverIds());
        }

        /**
         * A copy the user made goes by the ID of its original too: else copying a driver would be a way around its rules.
         */
        @NotNull
        private Set<String> getDriverIds() {
            Set<String> ids = new HashSet<>(Set.of(driver.getId(), driver.getFullId()));
            String sourceId = driver.getSourceDriverId();
            if (!CommonUtils.isEmpty(sourceId)) {
                ids.add(sourceId);
                ids.add(driver.getProviderId() + ":" + sourceId); //$NON-NLS-1$
            }
            return ids;
        }

        private void addProperty(@NotNull List<String[]> properties, @NotNull String name, @Nullable String value) {
            String resolved = resolve(value);
            if (resolved != null) {
                properties.add(new String[]{name, resolved});
            }
        }

        /**
         * Some drivers build the URL anew from the template, which may have been edited after the connection was saved.
         * {@link DBPDriver#getConnectionURL} is not asked: for some drivers it loads the driver or sets system properties.
         */
        private void addTemplateUrl() {
            if (configuration.getConfigurationType() == DBPDriverConfigurationType.URL) {
                return;
            }
            String template = CommonUtils.notEmpty(driver.getSampleURL());
            Map<String, String> others = new HashMap<>();
            PLACEHOLDER.matcher(template).results().map(placeholder -> placeholder.group(1))
                .filter(name -> !FIELD_PLACEHOLDERS.contains(name))
                .forEach(name -> others.put(name, "")); //$NON-NLS-1$
            try {
                String url = resolve(DatabaseURL.generateUrlByTemplate(template, configuration, others));
                if (url != null) {
                    addUrl(url);
                }
            } catch (DBException e) {
                // A field is missing or it is no template: no URL can be built from it when connecting either
            }
        }

        @Nullable
        private String resolve(@Nullable String text) {
            return CommonUtils.isEmptyTrimmed(text) ? null : variables == null ? text : GeneralUtils.replaceVariables(text, variables);
        }

        private static boolean startsWith(@Nullable String url, @NotNull String prefix) {
            return url != null && url.regionMatches(true, 0, prefix, 0, prefix.length());
        }

        /**
         * The fields go into the URL as they are: a list or parameters typed into one work there as in an URL.
         *
         * @param portUsed whether the driver is sure to get the port with the host
         */
        private void addFields(@Nullable String host, @Nullable String port, @Nullable String database, boolean portUsed) {
            addDatabase(database);
            List<String[]> keyValues = new ArrayList<>();
            if (host != null) {
                keyValues.add(new String[]{"host", host}); //$NON-NLS-1$
            }
            if (port != null) {
                keyValues.add(new String[]{"port", port}); //$NON-NLS-1$
            }
            // SQL Server URLs name them this way: a port in the host field is ignored
            addKeyValues(keyValues, portUsed);
            // A file path is no address. The flag as shipped: the user can set it on a driver of servers
            if (!driver.isOrigEmbedded()) {
                addUrl("//" + CommonUtils.notEmpty(host) + (port == null ? "" : ":" + port) //$NON-NLS-1$
                    + (database == null ? "" : "/" + database)); //$NON-NLS-1$
            }
            if (oracle && database != null && (host == null || database.contains(":") || database.contains("/"))) { //$NON-NLS-1$
                // The network alias of a TNS connection may be an address
                addHostLists("@" + database); //$NON-NLS-1$
            }
        }

        private void addUrl(@NotNull String url) {
            if (startsWith(url, ORACLE_PREFIX)) {
                addHostLists(url);
            } else if (url.contains("//")) { //$NON-NLS-1$
                int query = url.indexOf('?');
                String text = query < 0 ? url : url.substring(0, query);
                // For MySQL ";user=" is a part of the password
                addHostLists(startsWith(url, MYSQL_PREFIX) ? text : USER_PAIR.matcher(text).replaceAll("")); //$NON-NLS-1$
            } else {
                Matcher matcher = FILE_URL.matcher(url);
                if (matcher.lookingAt()) {
                    addDatabase(matcher.group(1));
                }
                matcher = PLAIN_ADDRESS.matcher(url);
                if (!driver.isOrigEmbedded() && matcher.find()) {
                    addHosts(matcher.group(1));
                }
            }
            List<MatchResult> brackets = BRACKET_GROUP.matcher(url).results().toList();
            // By the brackets they are in, null for none
            Map<MatchResult, List<String[]>> groups = new LinkedHashMap<>();
            Matcher matcher = KEY_VALUE.matcher(url);
            while (matcher.find()) {
                int start = matcher.start(1);
                MatchResult group = brackets.stream().filter(b -> b.start() < start && start < b.end()).findFirst().orElse(null);
                groups.computeIfAbsent(group, b -> new ArrayList<>()).add(new String[]{decode(matcher.group(1)), matcher.group(2)});
            }
            groups.values().forEach(keyValues -> addKeyValues(keyValues, true));
        }

        private void addHostLists(@NotNull String text) {
            Matcher matcher = HOST_LIST.matcher(text);
            while (matcher.find()) {
                addHosts(matcher.group(1));
                if (text.startsWith("/", matcher.end())) { //$NON-NLS-1$
                    String path = text.substring(matcher.end() + 1);
                    // /service:server/instance?parameters
                    addDatabase(path.split(oracle ? "[?:/]" : "[?;]", 2)[0]); //$NON-NLS-1$
                }
            }
        }

        /**
         * @param samePlace whether a port named here is sure to belong to the only host named here
         */
        private void addKeyValues(@NotNull List<String[]> keyValues, boolean samePlace) {
            String hostWithPort = samePlace ? findHostWithPort(keyValues) : null;
            for (String[] keyValue : keyValues) {
                String key = normalizeKey(keyValue[0]);
                // {value}: the quotes of SQL Server URLs
                String value = keyValue[1].trim().replaceAll("^\\{(.*)}$", "$1"); //$NON-NLS-1$
                if (HOST_KEYS.contains(key)) {
                    for (String item : decode(value).split(",")) { //$NON-NLS-1$
                        String[] hostAndDatabase = cutFragment(item).replaceAll("[()]", "").split("/", 2); //$NON-NLS-1$
                        // Most drivers ignore a port written here
                        addHost(hostAndDatabase[0], key.equals(hostWithPort) ? PortUse.SEPARATE : PortUse.UNSURE);
                        addDatabase(hostAndDatabase.length > 1 ? hostAndDatabase[1] : null);
                    }
                } else if (PORT_KEYS.containsKey(key)) {
                    for (String port : decode(value).split(",")) { //$NON-NLS-1$
                        Integer number = toPort(cutFragment(port));
                        if (number != null) {
                            ports.add(number);
                        } else {
                            unusablePort = true;
                        }
                    }
                } else if (INSTANCE_KEYS.contains(key)) {
                    namedInstance |= !value.isEmpty();
                } else if (DATABASE_KEYS.contains(key)) {
                    addDatabase(value);
                }
            }
        }

        /**
         * The name of the host that a port named next to it belongs to; null when several hosts are named or no such port is.
         */
        @Nullable
        private static String findHostWithPort(@NotNull List<String[]> keyValues) {
            String host = null;
            Set<String> hostsOfPorts = new HashSet<>();
            for (String[] keyValue : keyValues) {
                String key = normalizeKey(keyValue[0]);
                if (PORT_KEYS.containsKey(key)) {
                    hostsOfPorts.addAll(PORT_KEYS.get(key));
                } else if (PORT_KEYS.values().stream().anyMatch(names -> names.contains(key))) {
                    if (host != null || decode(keyValue[1]).contains(",")) { //$NON-NLS-1$
                        return null;
                    }
                    host = key;
                }
            }
            return host != null && hostsOfPorts.contains(host) ? host : null;
        }

        @NotNull
        private static String normalizeKey(@NotNull String name) {
            return name.toLowerCase(Locale.ROOT).replaceAll("[\\s_.-]", ""); //$NON-NLS-1$
        }

        private void addTunnels(@NotNull List<DBWHandlerConfiguration> handlers) {
            for (DBWHandlerConfiguration handler : handlers) {
                if (handler.isEnabled() && handler.getType() == DBWHandlerType.TUNNEL) {
                    String host = resolve(CommonUtils.toString(handler.getProperty(TUNNEL_REMOTE_HOST), null));
                    if (host != null) {
                        String port = resolve(CommonUtils.toString(handler.getProperty(TUNNEL_REMOTE_PORT), null));
                        addFields(host, toPort(port) == null ? resolve(configuration.getHostPort()) : port, null, false);
                    }
                }
            }
        }

        /**
         * @param list the hosts of an URL: {@code user:password@host:port} and the like, separated by ',' (Oracle: also ';').
         *             The names inside {@code (host=...)} are read by {@link #addKeyValues}
         */
        private void addHosts(@NotNull String list) {
            for (String item : list.split("[,;]")) { //$NON-NLS-1$
                String host = item.substring(item.lastIndexOf('@') + 1);
                if (!host.contains("=")) { //$NON-NLS-1$
                    addHost(decode(host), PortUse.WITH_HOST);
                }
            }
        }

        /**
         * @param text {@code host}, {@code host:port}, {@code host\instance}, an IPv6 address; with a bracket of the
         *             list around it ({@code [host1:port,host2:port]} of MySQL)
         */
        private void addHost(@NotNull String text, @NotNull PortUse portUse) {
            String host;
            String portText = null;
            Matcher matcher = IPV6_HOST.matcher(text);
            if (matcher.find()) {
                host = matcher.group(1);
                portText = matcher.group(2);
            } else {
                host = text.replaceAll("[\\[\\]]", ""); //$NON-NLS-1$
                matcher = HOST_PORT_SID.matcher(host);
                if (matcher.matches()) {
                    host = matcher.group(1);
                    addDatabase(matcher.group(2));
                }
                int colon = host.lastIndexOf(':');
                if (colon >= 0 && host.indexOf(':') == colon) {
                    portText = host.substring(colon + 1);
                    host = host.substring(0, colon);
                } else if (colon >= 0) {
                    // An IPv6 address without brackets; what follows the last colon may be a port
                    String address = host.substring(0, colon);
                    if (address.indexOf(':') != address.lastIndexOf(':')) {
                        addHost("[" + address + "]" + host.substring(colon), portUse); //$NON-NLS-1$
                    }
                }
            }
            int instance = host.indexOf('\\');
            host = normalizeHost(instance < 0 ? host : host.substring(0, instance));
            if (host.isEmpty()) {
                return;
            }
            hosts.add(host);
            Integer port = toPort(portText == null ? null : portText.replace("]", "")); //$NON-NLS-1$
            if (port != null) {
                addresses.add(new Address(host, port));
            }
            if (portUse == PortUse.UNSURE || port == null && portUse == PortUse.WITH_HOST) {
                // The port of a named instance is known to the server only
                if (instance >= 0) {
                    withoutPort.add(new Address(host, null));
                } else {
                    addDefaultPorts(withoutPort, host);
                }
            }
        }

        /**
         * A host and its port may be named in different places, and drivers combine them differently: a host without a port
         * takes port=, the port of another host of the list, or the driver's default; port= may replace a port in the list.
         * A driver may also not read the port=, so a host without a port of its own keeps the default as well.
         */
        private void combinePorts() {
            if (hosts.isEmpty() && hasDefaultPort) {
                // Where the drivers of servers go when no host is named
                addHost(DBConstants.HOST_LOCALHOST, PortUse.WITH_HOST);
            }
            Set<Integer> listPorts = new LinkedHashSet<>();
            addresses.forEach(address -> listPorts.add(address.port()));
            addresses.addAll(withoutPort);
            for (Address address : withoutPort) {
                listPorts.forEach(port -> addresses.add(new Address(address.host(), port)));
            }
            for (String host : hosts) {
                ports.forEach(port -> addresses.add(new Address(host, port)));
                if (namedInstance) {
                    addresses.add(new Address(host, null));
                }
                if (unusablePort) {
                    addDefaultPorts(addresses, host);
                }
            }
        }

        private void addDefaultPorts(@NotNull Set<Address> target, @NotNull String host) {
            defaultPorts.forEach(port -> target.add(new Address(host, port)));
        }

        private void addDatabase(@Nullable String text) {
            if (!CommonUtils.isEmptyTrimmed(text)) {
                databases.add(normalizeDatabase(decode(text)));
                databases.add(normalizeDatabase(decode(cutFragment(text))));
            }
        }

        // MySQL ends an URL at '#', other drivers take it as a part of the name
        @NotNull
        private static String cutFragment(@NotNull String text) {
            int fragment = text.indexOf('#');
            return fragment < 0 ? text : text.substring(0, fragment);
        }

        @NotNull
        private static String decode(@NotNull String text) {
            if (text.indexOf('%') < 0) {
                return text;
            }
            try {
                return URLDecoder.decode(text.replace("+", "%2B"), StandardCharsets.UTF_8); //$NON-NLS-1$
            } catch (IllegalArgumentException e) {
                return text;
            }
        }

        @Nullable
        private static Integer toPort(@Nullable String text) {
            // Not CommonUtils.toInt: it logs what is no number, and this may be a part of a password
            Integer port = text != null && PORT.matcher(text.trim()).matches() ? Integer.valueOf(text.trim()) : null;
            return port == null || port < 1 || port > 65535 ? null : port;
        }
    }
}
