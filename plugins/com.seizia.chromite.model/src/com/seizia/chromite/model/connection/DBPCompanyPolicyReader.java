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

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.seizia.chromite.model.DBPDataSourcePermission;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.utils.RuntimeUtils;
import org.eclipse.core.runtime.IConfigurationElement;
import org.eclipse.core.runtime.Platform;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.io.IOException;
import java.io.StringReader;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Reads the company policy file ({@link DBPCompanyPolicy}).
 *
 * 설계: 모르는 키, 형식이 다른 값, 두 번 있는 키는 모두 오류다. 넘어가면 잘못 쓴 {@code readOnly}가 없는 보호를 있는 것처럼 보이게 한다. 객체로
 * 한꺼번에 읽는 방식은 이런 것을 조용히 버리므로 값을 하나씩 읽는다. 그래야 관리자에게 틀린 자리의 줄과 칸도 알려 줄 수 있다.
 * 버전은 나머지보다 먼저 읽는다: 새 버전의 파일은 "모르는 키"가 아니라 "새 버전"이라고 말해야 한다.
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (작업 738, docs/chromite/company-policy.md)
 * - 2026-12-26 Chromite Agent와 MCP 서버의 제한. 없는 도구와 제공자의 ID도 오류다 (작업 739, docs/chromite/company-policy.md)
 * - 2026-12-26 회사가 주는 연결. 비밀번호가 될 수 있는 키와 주소는 오류이고, 오류의 글에 그 값을 넣지 않는다: 정책 파일은 누구나 읽는다
 *   (작업 740, docs/chromite/company-policy.md "회사가 주는 연결")
 * - 2027-01-02 업데이트가 오는 폴더({@link #readUpdates}): 나머지와 따로 읽음 (작업 1444, docs/chromite/company-policy.md "updates")
 */
final class DBPCompanyPolicyReader {

    private static final int VERSION = 1;

    private static final String KEY_VERSION = "version"; //$NON-NLS-1$
    private static final String KEY_NAME = "name"; //$NON-NLS-1$
    private static final String KEY_TYPES = "connectionTypes"; //$NON-NLS-1$
    private static final String KEY_RULES = "connectionRules"; //$NON-NLS-1$
    private static final String KEY_CONNECTIONS = "connections"; //$NON-NLS-1$
    private static final String KEY_ID = "id"; //$NON-NLS-1$
    private static final String KEY_COLOR = "color"; //$NON-NLS-1$
    private static final String KEY_COLOR_DARK = "colorDark"; //$NON-NLS-1$
    private static final String KEY_AUTOCOMMIT = "autocommit"; //$NON-NLS-1$
    private static final String KEY_CONFIRM_EXECUTE = "confirmExecute"; //$NON-NLS-1$
    private static final String KEY_CONFIRM_DATA_CHANGE = "confirmDataChange"; //$NON-NLS-1$
    private static final String KEY_TYPE_NAME = "typeNameBeforeWrites"; //$NON-NLS-1$
    private static final String KEY_WRITE_HOURS = "writeHours"; //$NON-NLS-1$
    private static final String KEY_NEW_READ_ONLY = "newConnectionsReadOnly"; //$NON-NLS-1$
    private static final String KEY_RESTRICTIONS = "restrictions"; //$NON-NLS-1$
    private static final String KEY_MATCH = "match"; //$NON-NLS-1$
    private static final String KEY_HOST = "host"; //$NON-NLS-1$
    private static final String KEY_PORT = "port"; //$NON-NLS-1$
    private static final String KEY_DATABASE = "database"; //$NON-NLS-1$
    private static final String KEY_DRIVER = "driver"; //$NON-NLS-1$
    private static final String KEY_TYPE = "type"; //$NON-NLS-1$
    private static final String KEY_READ_ONLY = "readOnly"; //$NON-NLS-1$
    private static final String KEY_URL = "url"; //$NON-NLS-1$
    private static final String KEY_USER = "user"; //$NON-NLS-1$
    private static final String KEY_AUTH_MODEL = "authModel"; //$NON-NLS-1$
    private static final String KEY_FOLDER = "folder"; //$NON-NLS-1$
    private static final String KEY_AGENT = "agent"; //$NON-NLS-1$
    private static final String KEY_ENABLED = "enabled"; //$NON-NLS-1$
    private static final String KEY_MCP_SERVER = "mcpServer"; //$NON-NLS-1$
    private static final String KEY_PROVIDERS = "providers"; //$NON-NLS-1$
    private static final String KEY_HOSTS = "hosts"; //$NON-NLS-1$
    private static final String KEY_TOOLS = "tools"; //$NON-NLS-1$
    private static final String KEY_AGENT_TOOLS = "agentTools"; //$NON-NLS-1$
    private static final String KEY_UPDATES = "updates"; //$NON-NLS-1$

    // The classes of the agent's tools (AIToolAccess); the tools and the providers are extensions of the bundles above this one
    private static final Set<String> TOOL_CLASSES = Set.of("@READ", "@WRITE", "@DANGEROUS"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    private static final String TOOL_POINT = "com.seizia.chromite.ai.function"; //$NON-NLS-1$
    private static final String TOOL_ELEMENT = "function"; //$NON-NLS-1$
    private static final String PROVIDER_POINT = "com.seizia.chromite.ai.engine"; //$NON-NLS-1$
    private static final String PROVIDER_ELEMENT = "completionEngine"; //$NON-NLS-1$

    // The policy is read before the registry of the drivers is there: the drivers are taken from its extensions
    private static final String DRIVER_POINT = "com.seizia.chromite.dataSourceProvider"; //$NON-NLS-1$
    private static final String GENERIC_PROVIDER = "generic"; //$NON-NLS-1$
    private static final String AUTH_POINT = "com.seizia.chromite.dataSourceAuth"; //$NON-NLS-1$
    private static final String AUTH_ELEMENT = "authModel"; //$NON-NLS-1$

    // The ID of a connection also names its settings elsewhere (tasks, script headers, the agent's rules)
    private static final Pattern CONNECTION_ID = Pattern.compile("[A-Za-z0-9._-]+"); //$NON-NLS-1$
    private static final String CONNECTION_ID_PREFIX = "company-policy-"; //$NON-NLS-1$
    // Groups divided by '/', none of them blank. Possessive: a group matches in one way only, and a long path needs no deep stack
    private static final Pattern FOLDER = Pattern.compile("\\s*+[^/\\\\\\s][^/\\\\]*+(?:/\\s*+[^/\\\\\\s][^/\\\\]*+)*+"); //$NON-NLS-1$

    // password, trustStorePassword, accessToken, client_secret; not passwordCharacterEncoding, sslkey (a file)
    private static final Pattern SECRET_NAME = Pattern.compile(
        "pass|.*(password|passwd|pwd|passphrase|secret|token|credentials?|(secret|api|access|private|pvt|account|shared)key)\\d*"); //$NON-NLS-1$
    private static final Pattern PARAMETER = Pattern.compile("([\\w.$-]+)\\s*="); //$NON-NLS-1$
    // user:password@host; host:1433/db?user=a@b is a port. IPv6 addresses are taken out before
    private static final Pattern URL_LOGIN = Pattern.compile("(//|,)[^/?#,;@:]*:(?!\\d+([/?#;,]|$))[^@]+@"); //$NON-NLS-1$
    private static final Pattern IPV6 = Pattern.compile("\\[[^\\]]*]"); //$NON-NLS-1$
    // jdbc:oracle:thin:user/password@host; /@alias has none
    private static final Pattern ORACLE_LOGIN = Pattern.compile("(?i)jdbc:oracle:\\w+:[^/@]*/[^@/]+@.*"); //$NON-NLS-1$

    // A share or a drive, no variable and no device path. The server takes no ':' and '@': nobody writes a login there
    private static final Pattern WINDOWS_FOLDER = Pattern.compile("([A-Za-z]:\\\\|\\\\\\\\(?![.?]+\\\\)[^\\\\:@%]+\\\\[^\\\\%])[^%]*"); //$NON-NLS-1$
    private static final Pattern MAC_FOLDER = Pattern.compile("/(?!/).*"); //$NON-NLS-1$
    private static final Pattern PATH_LOGIN = Pattern.compile(":[^/\\\\]*@"); //$NON-NLS-1$

    private static final Pattern HOURS = Pattern.compile("([01]\\d|2[0-3]):[0-5]\\d-([01]\\d|2[0-3]):[0-5]\\d"); //$NON-NLS-1$
    private static final String COLOR_PART = "(\\d{1,2}|1\\d\\d|2[0-4]\\d|25[0-5])"; //$NON-NLS-1$
    private static final Pattern COLOR = Pattern.compile(COLOR_PART + "," + COLOR_PART + "," + COLOR_PART); //$NON-NLS-1$
    // JsonReader tells its position only in its text
    private static final Pattern POSITION = Pattern.compile("line (\\d+) column (\\d+)"); //$NON-NLS-1$

    private static final class PolicyException extends Exception {
        PolicyException(@NotNull String message) {
            super(message);
        }
    }

    private interface Fields {
        /**
         * Reads the value of the key.
         *
         * @return false when there is no such key
         */
        boolean read(@NotNull String key) throws IOException, PolicyException;
    }

    private final JsonReader json;

    private DBPCompanyPolicyReader(@NotNull String text) {
        this.json = new JsonReader(new StringReader(text));
        this.json.setStrictness(Strictness.STRICT);
    }

    /**
     * @return null when there is no such file; a policy with an error when it is there and can't be used
     */
    @Nullable
    static DBPCompanyPolicy read(@NotNull Path file) {
        String error;
        // Not known until the file tells it
        DBPCompanyPolicy.UpdateOptions updates = null;
        try {
            byte[] bytes = Files.readAllBytes(file);
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            if (text.startsWith("\uFEFF")) { //$NON-NLS-1$
                text = text.substring(1);
            }
            int version = new DBPCompanyPolicyReader(text).readVersion();
            try {
                updates = new DBPCompanyPolicyReader(text).readUpdates();
            } catch (PolicyException e) {
                if (version == VERSION) {
                    throw e;
                }
            }
            if (version != VERSION) {
                throw new PolicyException(NLS.bind(ModelMessages.company_policy_error_version, version, VERSION));
            }
            return new DBPCompanyPolicyReader(text).readPolicy(file, updates);
        } catch (PolicyException e) {
            error = e.getMessage();
        } catch (NoSuchFileException e) {
            return null;
        } catch (CharacterCodingException e) {
            error = ModelMessages.company_policy_error_encoding;
        } catch (IOException | RuntimeException e) {
            error = Files.isDirectory(file) ? ModelMessages.company_policy_error_folder
                : e instanceof AccessDeniedException ? ModelMessages.company_policy_error_access : e.toString();
        }
        return new DBPCompanyPolicy(file, null, error, List.of(), List.of(), List.of(), DBPCompanyPolicy.AgentOptions.NONE, updates);
    }

    /**
     * Goes through the whole text, so that a file that is not JSON is told as that.
     */
    private int readVersion() throws PolicyException {
        int[] version = {0};
        parse(() -> readObject(KEY_VERSION, key -> {
            if (KEY_VERSION.equals(key)) {
                version[0] = readInt(KEY_VERSION, Integer.MAX_VALUE);
            } else {
                json.skipValue();
            }
            return true;
        }));
        if (version[0] == 0) {
            throw new PolicyException(NLS.bind(ModelMessages.company_policy_error_missing, KEY_VERSION));
        }
        return version[0];
    }

    /**
     * Where new versions come from. Read apart from the rest: a mistake elsewhere in the file must not send the PC to the update site.
     */
    @NotNull
    private DBPCompanyPolicy.UpdateOptions readUpdates() throws PolicyException {
        Path[] folder = {null};
        parse(() -> readObject(KEY_VERSION, key -> {
            if (!KEY_UPDATES.equals(key)) {
                json.skipValue();
                return true;
            }
            readObject(key, option -> {
                if (!KEY_FOLDER.equals(option)) {
                    return false;
                }
                folder[0] = readFolder(option);
                return true;
            });
            if (folder[0] == null) {
                throw fail(ModelMessages.company_policy_error_missing, KEY_FOLDER);
            }
            return true;
        }));
        return new DBPCompanyPolicy.UpdateOptions(folder[0]);
    }

    /**
     * The full path of a folder on this system. Whether it is there is not looked at: a share can take long to answer. The
     * error does not repeat the text, which can hold a password.
     */
    @NotNull
    private Path readFolder(@NotNull String key) throws IOException, PolicyException {
        String text = readText(key);
        boolean windows = RuntimeUtils.isWindows();
        String path = windows ? text.replace('/', '\\') : text;
        try {
            if ((windows ? WINDOWS_FOLDER : MAC_FOLDER).matcher(path).matches() && !PATH_LOGIN.matcher(path).find()) {
                return Path.of(path).normalize();
            }
        } catch (InvalidPathException e) {
            // (refused below)
        }
        throw fail(ModelMessages.company_policy_error_update_folder, key);
    }

    @NotNull
    private DBPCompanyPolicy readPolicy(@NotNull Path file, @NotNull DBPCompanyPolicy.UpdateOptions updates) throws PolicyException {
        String[] name = {null};
        List<DBPCompanyPolicy.TypeOptions> types = new ArrayList<>();
        List<DBPCompanyPolicyRule> rules = new ArrayList<>();
        List<DBPCompanyPolicy.ConnectionOptions> connections = new ArrayList<>();
        // The types may come after the rules and the connections in the file: the position is kept until all are known
        List<String[]> usedTypes = new ArrayList<>();
        DBPCompanyPolicy.AgentOptions[] agent = {DBPCompanyPolicy.AgentOptions.NONE};
        parse(() -> readObject(KEY_VERSION, key -> {
            switch (key) {
                case KEY_VERSION, KEY_UPDATES -> json.skipValue();
                case KEY_NAME -> name[0] = readText(key);
                case KEY_TYPES -> readArray(key, () -> {
                    DBPCompanyPolicy.TypeOptions type = readType();
                    if (types.stream().anyMatch(other -> other.id().equals(type.id()))) {
                        throw fail(ModelMessages.company_policy_error_duplicate, type.id());
                    }
                    types.add(type);
                });
                case KEY_RULES -> readArray(key, () -> rules.add(readRule(usedTypes)));
                case KEY_CONNECTIONS -> {
                    Map<String, String> drivers = getDrivers();
                    Set<String> authModels = getExtensionIds(AUTH_POINT, AUTH_ELEMENT);
                    readArray(key, () -> {
                        DBPCompanyPolicy.ConnectionOptions connection = readConnection(drivers, authModels, usedTypes);
                        if (connections.stream().anyMatch(other -> other.id().equals(connection.id()))) {
                            throw fail(ModelMessages.company_policy_error_duplicate, connection.id().substring(CONNECTION_ID_PREFIX.length()));
                        }
                        connections.add(connection);
                    });
                }
                case KEY_AGENT -> agent[0] = readAgent();
                default -> {
                    return false;
                }
            }
            return true;
        }));
        for (String[] usedType : usedTypes) {
            if (!isBuiltIn(usedType[0]) && types.stream().noneMatch(type -> type.id().equals(usedType[0]))) {
                throw new PolicyException(usedType[1]);
            }
        }
        return new DBPCompanyPolicy(file, name[0], null, types, rules, connections, agent[0], updates);
    }

    @NotNull
    private DBPCompanyPolicy.AgentOptions readAgent() throws IOException, PolicyException {
        boolean[] flags = new boolean[2];
        List<Set<String>> providers = new ArrayList<>();
        List<List<Pattern>> hosts = new ArrayList<>();
        Map<String, DBPCompanyPolicy.ToolLimit> tools = new HashMap<>();
        readObject(KEY_AGENT, key -> {
            switch (key) {
                case KEY_ENABLED -> flags[0] = readFlag(key, false);
                case KEY_MCP_SERVER -> flags[1] = readFlag(key, false);
                case KEY_PROVIDERS -> {
                    Set<String> known = getExtensionIds(PROVIDER_POINT, PROVIDER_ELEMENT);
                    Set<String> ids = new HashSet<>();
                    readArray(key, () -> {
                        String id = readText(key);
                        if (!known.contains(id)) {
                            throw fail(ModelMessages.company_policy_error_value, key,
                                known.stream().map(value -> "\"" + value + "\"").collect(Collectors.joining(", "))); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                        }
                        ids.add(id);
                    });
                    providers.add(ids);
                }
                case KEY_HOSTS -> {
                    List<Pattern> patterns = new ArrayList<>();
                    readArray(key, () -> patterns.add(DBPCompanyPolicyRule.pattern(DBPCompanyPolicyRule.normalizeHost(readText(key)))));
                    hosts.add(patterns);
                }
                case KEY_TOOLS -> tools.putAll(readTools(key));
                default -> {
                    return false;
                }
            }
            return true;
        });
        return new DBPCompanyPolicy.AgentOptions(flags[0], flags[1],
            providers.isEmpty() ? null : providers.getFirst(), hosts.isEmpty() ? null : hosts.getFirst(), tools);
    }

    // Also a tool this version does not have: its limit would look like one and limit nothing
    @NotNull
    private Map<String, DBPCompanyPolicy.ToolLimit> readTools(@NotNull String key) throws IOException, PolicyException {
        Set<String> known = getExtensionIds(TOOL_POINT, TOOL_ELEMENT);
        Map<String, DBPCompanyPolicy.ToolLimit> tools = new HashMap<>();
        readObject(key, tool -> {
            if (!TOOL_CLASSES.contains(tool) && !known.contains(tool)) {
                return false;
            }
            String text = readText(tool);
            DBPCompanyPolicy.ToolLimit limit = Arrays.stream(DBPCompanyPolicy.ToolLimit.values())
                .filter(value -> value.name().equals(text)).findFirst().orElse(null);
            if (limit == null) {
                throw fail(ModelMessages.company_policy_error_value, tool, Arrays.stream(DBPCompanyPolicy.ToolLimit.values())
                    .map(value -> "\"" + value.name() + "\"").collect(Collectors.joining(", "))); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            }
            tools.put(tool, limit);
            return true;
        });
        return tools;
    }

    @NotNull
    private static Set<String> getExtensionIds(@NotNull String point, @NotNull String element) {
        return Arrays.stream(Platform.getExtensionRegistry().getConfigurationElementsFor(point))
            .filter(extension -> element.equals(extension.getName()))
            .map(extension -> extension.getAttribute("id")) //$NON-NLS-1$
            .collect(Collectors.toCollection(TreeSet::new));
    }

    @NotNull
    private DBPCompanyPolicy.TypeOptions readType() throws IOException, PolicyException {
        String[] texts = new String[4];
        boolean[] flags = new boolean[5];
        DBPWriteHours[] hours = {null};
        Set<DBPDataSourcePermission> restrictions = EnumSet.noneOf(DBPDataSourcePermission.class);
        Map<String, DBPCompanyPolicy.ToolLimit> agentTools = new HashMap<>();
        readObject(KEY_TYPES, key -> {
            switch (key) {
                case KEY_ID -> texts[0] = readText(key);
                case KEY_NAME -> texts[1] = readText(key);
                case KEY_COLOR -> texts[2] = readColor(key);
                case KEY_COLOR_DARK -> texts[3] = readColor(key);
                case KEY_AUTOCOMMIT -> flags[0] = readFlag(key, false);
                case KEY_CONFIRM_EXECUTE -> flags[1] = readFlag(key, true);
                case KEY_CONFIRM_DATA_CHANGE -> flags[2] = readFlag(key, true);
                case KEY_TYPE_NAME -> flags[3] = readFlag(key, true);
                case KEY_NEW_READ_ONLY -> flags[4] = readFlag(key, true);
                case KEY_WRITE_HOURS -> hours[0] = readHours(key);
                case KEY_RESTRICTIONS -> readArray(key, () -> restrictions.add(readPermission(key)));
                case KEY_AGENT_TOOLS -> agentTools.putAll(readTools(key));
                default -> {
                    return false;
                }
            }
            return true;
        });
        require(texts[0], KEY_ID);
        if (isBuiltIn(texts[0])) {
            // Their name and colour are the user's; also a company's own type given a built-in ID by mistake
            for (int i = 1; i < texts.length; i++) {
                if (texts[i] != null) {
                    throw fail(ModelMessages.company_policy_error_key, i == 1 ? KEY_NAME : i == 2 ? KEY_COLOR : KEY_COLOR_DARK);
                }
            }
        } else {
            // Also a misspelt built-in ID
            require(texts[1], KEY_NAME);
            require(texts[2], KEY_COLOR);
        }
        return new DBPCompanyPolicy.TypeOptions(
            texts[0], texts[1], texts[2], texts[3], flags[0], flags[1], flags[2], flags[3], hours[0], flags[4], restrictions, agentTools);
    }

    @NotNull
    private DBPCompanyPolicyRule readRule(@NotNull List<String[]> usedTypes) throws IOException, PolicyException {
        Pattern[] patterns = new Pattern[3];
        Integer[] port = {null};
        String[] type = {null};
        boolean[] flags = new boolean[2];
        Map<String, DBPCompanyPolicy.ToolLimit> agentTools = new HashMap<>();
        readObject(KEY_RULES, key -> {
            switch (key) {
                case KEY_MATCH -> {
                    flags[0] = true;
                    readObject(key, matchKey -> {
                        switch (matchKey) {
                            case KEY_HOST -> patterns[0] = DBPCompanyPolicyRule.pattern(DBPCompanyPolicyRule.normalizeHost(readText(matchKey)));
                            case KEY_PORT -> port[0] = readInt(matchKey, 65535);
                            case KEY_DATABASE -> patterns[1] = DBPCompanyPolicyRule.pattern(
                                DBPCompanyPolicyRule.normalizeDatabase(readText(matchKey)));
                            case KEY_DRIVER -> patterns[2] = DBPCompanyPolicyRule.pattern(readText(matchKey).trim());
                            default -> {
                                return false;
                            }
                        }
                        return true;
                    });
                    if (port[0] == null && Arrays.stream(patterns).allMatch(pattern -> pattern == null)) {
                        throw fail(ModelMessages.company_policy_error_missing, String.join("\" / \"", KEY_HOST, KEY_PORT, KEY_DATABASE, KEY_DRIVER)); //$NON-NLS-1$
                    }
                }
                case KEY_TYPE -> type[0] = readUsedType(usedTypes);
                case KEY_READ_ONLY -> flags[1] = readFlag(key, true);
                case KEY_AGENT_TOOLS -> agentTools.putAll(readTools(key));
                default -> {
                    return false;
                }
            }
            return true;
        });
        require(flags[0] ? KEY_MATCH : null, KEY_MATCH);
        require(flags[1] ? KEY_READ_ONLY : agentTools.isEmpty() ? type[0] : KEY_AGENT_TOOLS,
            String.join("\" / \"", KEY_TYPE, KEY_READ_ONLY, KEY_AGENT_TOOLS)); //$NON-NLS-1$
        return new DBPCompanyPolicyRule(patterns[0], port[0], patterns[1], patterns[2], type[0], flags[1], agentTools);
    }

    @NotNull
    private String readUsedType(@NotNull List<String[]> usedTypes) throws IOException, PolicyException {
        String type = readText(KEY_TYPE);
        usedTypes.add(new String[]{type, fail(ModelMessages.company_policy_error_type, type).getMessage()});
        return type;
    }

    @NotNull
    private DBPCompanyPolicy.ConnectionOptions readConnection(
        @NotNull Map<String, String> drivers,
        @NotNull Set<String> authModels,
        @NotNull List<String[]> usedTypes
    ) throws IOException, PolicyException {
        Map<String, String> texts = new HashMap<>();
        Integer[] port = {null};
        boolean[] readOnly = {false};
        readObject(KEY_CONNECTIONS, key -> {
            switch (key) {
                case KEY_ID -> {
                    String id = readText(key);
                    if (!CONNECTION_ID.matcher(id).matches()) {
                        throw fail(ModelMessages.company_policy_error_value, key, "A-Z a-z 0-9 . _ -"); //$NON-NLS-1$
                    }
                    texts.put(key, id);
                }
                case KEY_DRIVER -> {
                    String driver = readText(key);
                    if (!drivers.containsKey(driver)) {
                        throw fail(ModelMessages.company_policy_error_driver, driver);
                    }
                    texts.put(key, driver);
                }
                case KEY_AUTH_MODEL -> {
                    String authModel = readText(key);
                    if (!authModels.contains(authModel)) {
                        throw fail(ModelMessages.company_policy_error_value, key,
                            authModels.stream().map(value -> "\"" + value + "\"").collect(Collectors.joining(", "))); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    }
                    texts.put(key, authModel);
                }
                case KEY_FOLDER -> {
                    String folder = readText(key);
                    if (!FOLDER.matcher(folder).matches()) {
                        throw fail(ModelMessages.company_policy_error_value, key, "\"text/text\""); //$NON-NLS-1$
                    }
                    texts.put(key, folder);
                }
                case KEY_NAME, KEY_USER -> texts.put(key, readText(key).trim());
                case KEY_HOST, KEY_DATABASE, KEY_URL -> {
                    String address = readText(key).trim();
                    // The server name becomes a part of the URL
                    if (hasSecret(KEY_HOST.equals(key) ? "//" + address : address)) { //$NON-NLS-1$
                        throw fail(ModelMessages.company_policy_error_secret, key);
                    }
                    texts.put(key, address);
                }
                case KEY_PORT -> port[0] = readInt(key, 65535);
                case KEY_TYPE -> texts.put(key, readUsedType(usedTypes));
                case KEY_READ_ONLY -> readOnly[0] = readFlag(key, true);
                default -> {
                    if (isSecretName(key)) {
                        throw fail(ModelMessages.company_policy_error_secret, key);
                    }
                    return false;
                }
            }
            return true;
        });
        require(texts.get(KEY_ID), KEY_ID);
        require(texts.get(KEY_NAME), KEY_NAME);
        require(texts.get(KEY_DRIVER), KEY_DRIVER);
        String url = texts.get(KEY_URL);
        String host = texts.get(KEY_HOST);
        String database = texts.get(KEY_DATABASE);
        if (url == null) {
            require(host != null ? host : database, String.join("\" / \"", KEY_HOST, KEY_DATABASE, KEY_URL)); //$NON-NLS-1$
        } else if (host != null || port[0] != null || database != null) {
            // The URL is the whole address: another host beside it would be shown and not used
            throw fail(ModelMessages.company_policy_error_key, host != null ? KEY_HOST : port[0] != null ? KEY_PORT : KEY_DATABASE);
        }
        return new DBPCompanyPolicy.ConnectionOptions(
            CONNECTION_ID_PREFIX + texts.get(KEY_ID), texts.get(KEY_NAME), drivers.get(texts.get(KEY_DRIVER)), texts.get(KEY_DRIVER),
            host, port[0], database, url, texts.get(KEY_USER), texts.get(KEY_AUTH_MODEL), texts.get(KEY_TYPE), readOnly[0], texts.get(KEY_FOLDER));
    }

    static boolean isSecretName(@NotNull String name) {
        return SECRET_NAME.matcher(name.toLowerCase(Locale.ENGLISH).replaceAll("[^a-z0-9]", "")).matches(); //$NON-NLS-1$ //$NON-NLS-2$
    }

    private static boolean hasSecret(@NotNull String address) {
        String decoded;
        try {
            // Drivers decode the names of the parameters too
            decoded = URLDecoder.decode(address.replace("+", "%2B"), StandardCharsets.UTF_8); //$NON-NLS-1$ //$NON-NLS-2$
        } catch (IllegalArgumentException e) {
            decoded = address;
        }
        return PARAMETER.matcher(decoded).results().anyMatch(parameter -> isSecretName(parameter.group(1)))
            || URL_LOGIN.matcher(IPV6.matcher(address).replaceAll("host")).find() //$NON-NLS-1$
            || ORACLE_LOGIN.matcher(address).matches();
    }

    /**
     * The drivers of this Chromite with their providers. A driver the generic provider has too is that of its own provider,
     * which replaces the generic one.
     */
    @NotNull
    private static Map<String, String> getDrivers() {
        Map<String, String> drivers = new HashMap<>();
        for (IConfigurationElement provider : Platform.getExtensionRegistry().getConfigurationElementsFor(DRIVER_POINT)) {
            String providerId = provider.getAttribute("id"); //$NON-NLS-1$
            for (IConfigurationElement list : provider.getChildren("drivers")) { //$NON-NLS-1$
                for (IConfigurationElement driver : list.getChildren("driver")) { //$NON-NLS-1$
                    drivers.merge(driver.getAttribute("id"), providerId, (one, other) -> GENERIC_PROVIDER.equals(one) ? other : one); //$NON-NLS-1$
                }
            }
        }
        return drivers;
    }

    private static boolean isBuiltIn(@NotNull String typeId) {
        return Arrays.stream(DBPConnectionType.SYSTEM_TYPES).anyMatch(type -> type.getId().equals(typeId));
    }

    private void require(@Nullable String value, @NotNull String key) throws PolicyException {
        if (value == null) {
            throw fail(ModelMessages.company_policy_error_missing, key);
        }
    }

    //////////////////////////////////////////////////////////
    // Values. The reader has the next value before it is taken: the position of an error is the value's

    private interface Step {
        void run() throws IOException, PolicyException;
    }

    private void parse(@NotNull Step step) throws PolicyException {
        try {
            if (json.peek() != JsonToken.BEGIN_OBJECT) {
                throw fail(ModelMessages.company_policy_error_json);
            }
            step.run();
            // A second value after the first one
            json.peek();
        } catch (IOException | IllegalStateException e) {
            throw fail(ModelMessages.company_policy_error_json);
        }
    }

    private void readObject(@NotNull String key, @NotNull Fields fields) throws IOException, PolicyException {
        expect(JsonToken.BEGIN_OBJECT, key, "{ }"); //$NON-NLS-1$
        json.beginObject();
        Set<String> keys = new HashSet<>();
        while (json.hasNext()) {
            String name = json.nextName();
            if (!keys.add(name)) {
                throw fail(ModelMessages.company_policy_error_duplicate, name);
            }
            if (!fields.read(name)) {
                throw fail(ModelMessages.company_policy_error_key, name);
            }
        }
        json.endObject();
    }

    private void readArray(@NotNull String key, @NotNull Step item) throws IOException, PolicyException {
        expect(JsonToken.BEGIN_ARRAY, key, "[ ]"); //$NON-NLS-1$
        json.beginArray();
        while (json.hasNext()) {
            item.run();
        }
        json.endArray();
    }

    // Only the value that makes the connection safer: the other one would look like a rule and be none
    private boolean readFlag(@NotNull String key, boolean value) throws IOException, PolicyException {
        String expected = String.valueOf(value);
        expect(JsonToken.BOOLEAN, key, expected);
        if (json.nextBoolean() != value) {
            throw fail(ModelMessages.company_policy_error_value, key, expected);
        }
        return true;
    }

    private int readInt(@NotNull String key, int max) throws IOException, PolicyException {
        String expected = max == Integer.MAX_VALUE ? "1" : "1-" + max; //$NON-NLS-1$
        expect(JsonToken.NUMBER, key, expected);
        String text = json.nextString();
        if (!text.matches("[1-9]\\d{0,8}") || Integer.parseInt(text) > max) { //$NON-NLS-1$
            throw fail(ModelMessages.company_policy_error_value, key, expected);
        }
        return Integer.parseInt(text);
    }

    @NotNull
    private String readText(@NotNull String key) throws IOException, PolicyException {
        expect(JsonToken.STRING, key, "\"text\""); //$NON-NLS-1$
        String text = json.nextString();
        if (text.isBlank()) {
            throw fail(ModelMessages.company_policy_error_value, key, "\"text\""); //$NON-NLS-1$
        }
        return text;
    }

    @NotNull
    private String readColor(@NotNull String key) throws IOException, PolicyException {
        String text = readText(key).replace(" ", ""); //$NON-NLS-1$
        if (!COLOR.matcher(text).matches()) {
            throw fail(ModelMessages.company_policy_error_value, key, "\"0-255,0-255,0-255\""); //$NON-NLS-1$
        }
        return text;
    }

    @NotNull
    private DBPWriteHours readHours(@NotNull String key) throws IOException, PolicyException {
        String text = readText(key);
        DBPWriteHours hours = HOURS.matcher(text).matches() ? DBPWriteHours.parse(text) : null;
        if (hours == null) {
            throw fail(ModelMessages.company_policy_error_value, key, "\"22:00-06:00\""); //$NON-NLS-1$
        }
        return hours;
    }

    @NotNull
    private DBPDataSourcePermission readPermission(@NotNull String key) throws IOException, PolicyException {
        String text = readText(key);
        for (DBPDataSourcePermission permission : DBPDataSourcePermission.values()) {
            if (permission.getId().equals(text)) {
                return permission;
            }
        }
        throw fail(ModelMessages.company_policy_error_value, key, Arrays.stream(DBPDataSourcePermission.values())
            .map(permission -> "\"" + permission.getId() + "\"").collect(Collectors.joining(", "))); //$NON-NLS-1$
    }

    private void expect(@NotNull JsonToken token, @NotNull String key, @NotNull String expected) throws IOException, PolicyException {
        if (json.peek() != token) {
            throw fail(ModelMessages.company_policy_error_value, key, expected);
        }
    }

    @NotNull
    private PolicyException fail(@NotNull String message, @NotNull Object... values) {
        String text = NLS.bind(message, values);
        Matcher position = POSITION.matcher(json.toString());
        return new PolicyException(position.find()
            ? NLS.bind(ModelMessages.company_policy_error_position, new Object[]{text, position.group(1), position.group(2)}) : text);
    }
}
