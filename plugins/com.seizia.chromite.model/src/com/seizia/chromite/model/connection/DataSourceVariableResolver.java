/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.model.connection;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPDataSourceOrigin;
import com.seizia.chromite.model.net.DBWHandlerConfiguration;
import com.seizia.chromite.model.net.DBWUtils;
import com.seizia.chromite.model.runtime.DBRShellCommandLine;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.IVariableResolver;
import com.seizia.chromite.utils.GeneralUtils;
import com.seizia.chromite.utils.RuntimeUtils;
import com.seizia.chromite.utils.SystemVariablesResolver;
import org.jkiss.utils.BeanUtils;
import org.jkiss.utils.CommonUtils;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The variables of a connection.
 *
 * 변경 이력:
 * - 2026-12-29 비밀을 뜻하는 변수({@link #isSecretVariable}), 비밀 값({@link #getSecretValues}), 앱이 스스로 넣은 값({@link #getApprovedValue}):
 *   셸 명령의 승인에 쓴다(작업 1176, docs/chromite/shell-command-approval.md "변수")
 * - 2026-12-29 {@link #maskUrl}: 초기화 SQL과 SQLite 확장의 승인이 보이는 URL
 *   (작업 1192, docs/chromite/connection-lifecycle.md "초기화 SQL과 SQLite 확장 승인")
 * - 2026-12-29 {@link #maskUrl}이 {@link ConnectionUrlMask}로 URL에 적힌 비밀번호도 가림: 로그와 오류에도 쓴다
 *   (작업 1200, 같은 문서 "URL의 비밀번호 가리기")
 * - 2026-12-29 {@link #maskUrlForLog}: 로그와 오류의 URL을 가리다 난 오류가 연결을 실패시키지 않음 (작업 1200, 같은 문서 같은 절)
 */
public class DataSourceVariableResolver extends SystemVariablesResolver {
    private static final Log log = Log.getLog(DataSourceVariableResolver.class);

    private static final String APPROVED_NAME = "\0%s\0";
    private static final int MIN_AUTH_VALUE = 4;
    private static final String HIDDEN_URL = "[URL not shown]";
    // Stands for a secret until all of them are replaced; no URL has it
    private static final String SECRET_MARK = "\0";

    private final DBPDataSourceContainer dataSourceContainer;
    private final DBPConnectionConfiguration configuration;

    public DataSourceVariableResolver(
        @Nullable DBPDataSourceContainer dataSourceContainer, @Nullable DBPConnectionConfiguration configuration) {
        this.dataSourceContainer = dataSourceContainer;
        this.configuration = configuration;
    }

    public boolean isSecure() {
        return false; // see dbeaver/pro#1861
    }

    public DBPDataSourceContainer getDataSourceContainer() {
        return dataSourceContainer;
    }

    protected DBPConnectionConfiguration getConfiguration() {
        return configuration;
    }

    /**
     * Whether a variable stands for a secret: all of {@code auth.*}, and the names of passwords, tokens and keys.
     */
    public static boolean isSecretVariable(@NotNull String name) {
        String property = name.startsWith(DBPConnectionConfiguration.VARIABLE_PREFIX_PROPERTIES)
            ? name.substring(DBPConnectionConfiguration.VARIABLE_PREFIX_PROPERTIES.length()) : name;
        return name.startsWith(DBPConnectionConfiguration.VARIABLE_PREFIX_AUTH) || DBPCompanyPolicyReader.isSecretName(property);
    }

    /**
     * The date, the time and the local port that a tunnel picked, in the port and in the URL, are replaced by their names. The
     * name stands between characters that no argument of a program can have, so no setting can pretend to be one.
     */
    @NotNull
    @Override
    public String getApprovedValue(@NotNull String name, @NotNull String value) {
        switch (name) {
            case DBPConnectionConfiguration.VARIABLE_DATE:
            case DBPConnectionConfiguration.VARIABLE_TIME:
                // A driver property with this name comes before the clock (see get)
                boolean clock = dataSourceContainer != null && (configuration == null || configuration.getProperty(name) == null);
                return clock ? APPROVED_NAME.formatted(name) : value;
            case DBPConnectionConfiguration.VARIABLE_PORT:
            case DBPConnectionConfiguration.VARIABLE_URL:
                int tunnelPort = configuration == null ? 0 : configuration.getPickedTunnelPort();
                return tunnelPort == 0 ? value : value.replaceAll(
                    "(?<!\\d)" + tunnelPort + "(?!\\d)", APPROVED_NAME.formatted(DBPConnectionConfiguration.VARIABLE_PORT));
            default:
                return value;
        }
    }

    @NotNull
    @Override
    public Collection<String> getSecretValues() {
        if (configuration == null) {
            return List.of();
        }
        Set<String> values = new HashSet<>();
        values.add(configuration.getUserPassword());
        addSecrets(values, configuration.getProperties());
        addSecrets(values, configuration.getProviderProperties());
        configuration.getAuthProperties().forEach((name, value) -> {
            // Most of these are no secret by name (true, 1): only what can't be a part of many words is looked for
            if (value != null && (value.length() >= MIN_AUTH_VALUE || isSecretVariable(name))) {
                values.add(value);
            }
        });
        for (DBWHandlerConfiguration handler : configuration.getHandlers()) {
            values.add(handler.getPassword());
            values.addAll(handler.getSecureProperties().values());
        }
        values.removeIf(CommonUtils::isEmpty);
        return values;
    }

    /**
     * The URL of this connection without its secrets: those written in it ({@link ConnectionUrlMask}) and those that variables
     * brought into it. A text of the URL that only equals a password is no secret, and masking it would tell the password.
     *
     * An error goes to the caller: an approval that can't show what it approves must refuse. For a log see
     * {@link #maskUrlForLog}.
     */
    @NotNull
    public String maskUrl(@NotNull String url) {
        if (dataSourceContainer == null) {
            return ConnectionUrlMask.mask(url);
        }
        // The stored settings: those of an open connection have the values in the place of the variables
        DBPConnectionConfiguration stored = dataSourceContainer.getConnectionConfiguration();
        Map<String, String> used = new HashMap<>();
        IVariableResolver recorder = name -> {
            String value = get(name);
            if (value != null) {
                used.put(name, value);
            }
            return value;
        };
        for (String text : new String[]{
            stored.getUrl(), stored.getHostName(), stored.getHostPort(), stored.getServerName(), stored.getDatabaseName(), stored.getUserName()
        }) {
            GeneralUtils.replaceVariables(CommonUtils.notEmpty(text), recorder);
        }
        List<String> secrets = DBRShellCommandLine.getSecrets(getSecretValues(), this);
        Set<String> hidden = new HashSet<>();
        used.forEach((name, value) -> {
            if (isSecretVariable(name)) {
                hidden.add(value);
            } else {
                String resolved = GeneralUtils.replaceVariables(value, this);
                secrets.stream().filter(resolved::contains).forEach(hidden::add);
            }
        });
        String marked = url;
        for (String secret : DBRShellCommandLine.getSecrets(hidden, this)) {
            marked = marked.replace(secret, SECRET_MARK);
        }
        return ConnectionUrlMask.mask(marked.replace(SECRET_MARK, DBRShellCommandLine.MASK));
    }

    /**
     * {@link #maskUrl} for a log or the text of an error. It never fails: a line of the log must not decide whether a connection
     * succeeds. Without a masked URL it gives a fixed text.
     */
    @NotNull
    public String maskUrlForLog(@NotNull String url) {
        try {
            return maskUrl(url);
        } catch (RuntimeException e) {
            // The class only: the message may have a part of the URL
            log.debug("Can't mask a connection URL: " + e.getClass().getName());
            return HIDDEN_URL;
        }
    }

    private static void addSecrets(@NotNull Set<String> values, @NotNull Map<String, String> properties) {
        properties.forEach((name, value) -> {
            if (isSecretVariable(name)) {
                values.add(value);
            }
        });
    }

    @Override
    protected boolean isResolveSystemVariables() {
        return DBWorkbench.getPlatform().getApplication().isEnvironmentVariablesAccessible();
    }

    @Nullable
    @Override
    public String get(@NotNull String name) {
        if (configuration != null) {
            switch (name) {
                case DBPConnectionConfiguration.VARIABLE_HOST:
                    return configuration.getHostName();
                case DBPConnectionConfiguration.VARIABLE_HOST_TUNNEL:
                    return DBWUtils.getTargetTunnelHostName(dataSourceContainer, configuration);
                case DBPConnectionConfiguration.VARIABLE_PORT:
                    return configuration.getHostPort();
                case DBPConnectionConfiguration.VARIABLE_SERVER:
                    return configuration.getServerName();
                case DBPConnectionConfiguration.VARIABLE_DATABASE:
                    return configuration.getDatabaseName();
                case DBPConnectionConfiguration.VARIABLE_USER:
                    return configuration.getUserName();
                case DBPConnectionConfiguration.VARIABLE_URL:
                    return configuration.getUrl();
                case DBPConnectionConfiguration.VARIABLE_CONN_TYPE:
                case DBPConnectionConfiguration.VARIABLE_CONN_TYPE_LEGACY:
                    return configuration.getConnectionType().getId();
            }
            // isSecure() is always false here due to dbeaver/pro#1861
            if (DBPConnectionConfiguration.VARIABLE_PASSWORD.equals(name) && isSecure()) {
                return configuration.getUserPassword();
            }
            if (name.startsWith(DBPConnectionConfiguration.VARIABLE_PREFIX_PROPERTIES)) {
                return configuration.getProperty(
                    name.substring(DBPConnectionConfiguration.VARIABLE_PREFIX_PROPERTIES.length()));
            }
            if (name.startsWith(DBPConnectionConfiguration.VARIABLE_PREFIX_AUTH)) {
                return configuration.getAuthProperty(
                    name.substring(DBPConnectionConfiguration.VARIABLE_PREFIX_AUTH.length()));
            }
            String propValue = configuration.getProperty(name);
            if (propValue != null) {
                return propValue;
            }
        }
        if (dataSourceContainer != null) {
            switch (name) {
                case DBPConnectionConfiguration.VARIABLE_DATASOURCE:
                    return dataSourceContainer.getName();
                case DBPConnectionConfiguration.VAR_PROJECT_PATH:
                    return dataSourceContainer.getProject().getAbsolutePath().toAbsolutePath().toString();
                case DBPConnectionConfiguration.VAR_PROJECT_NAME:
                    return dataSourceContainer.getProject().getName();
                case DBPConnectionConfiguration.VARIABLE_DATE:
                    return RuntimeUtils.getCurrentDate();
                case DBPConnectionConfiguration.VARIABLE_TIME:
                    return RuntimeUtils.getCurrentTime();
            }

            if (name.startsWith(DBPConnectionConfiguration.VARIABLE_PREFIX_ORIGIN)) {
                String originProperty = name.substring(DBPConnectionConfiguration.VARIABLE_PREFIX_ORIGIN.length());
                DBPDataSourceOrigin origin = dataSourceContainer.getOrigin();
                try {
                    Object value = BeanUtils.readObjectProperty(origin, originProperty);
                    if (value != null) {
                        return value.toString();
                    }
                } catch (Exception e) {
                    log.debug("Invalid datasource origin property '" + originProperty + "': " + e.getMessage(), e);
                }
            }
            if (name.startsWith(DBPConnectionConfiguration.VARIABLE_PREFIX_TAG)) {
                return dataSourceContainer.getTagValue(
                    name.substring(DBPConnectionConfiguration.VARIABLE_PREFIX_TAG.length()));
            }

        }

        return super.get(name);
    }
}
