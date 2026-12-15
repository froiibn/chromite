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
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.StringUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Reads the servers of a pgAdmin 4 server export file ({@code servers.json}, Tools > Import/Export Servers or
 * {@code setup.py dump-servers}).
 *
 * 설계:
 * <ul>
 *     <li>SWT {@code PgAdminImportConfigurationService}(삭제된 {@code ui.config.migration}, {@code 263b8ddb45})의 읽기 규칙을 옮겼다:
 *     {@code Servers}의 각 서버에서 {@code Name}, {@code Host}(없으면 {@code host}), {@code Port}, {@code MaintenanceDB},
 *     {@code Username}, {@code ConnectionParameters}. 호스트가 없는 서버(서비스 이름만 쓰는 서버 등)는 SWT처럼 건너뛴다.
 *     드라이버는 늘 PostgreSQL 드라이버다.</li>
 *     <li>{@code ConnectionParameters}(sslmode, sslcert, connect_timeout …)는 SWT처럼 이름을 camelCase로 바꿔 드라이버 속성에 넣고,
 *     값 앞의 {@code <STORAGE_DIR>}는 사용자 홈 폴더로 바꾼다(SWT와 같다). 이름이 password인 값은 {@link ForeignConnectionImport}가
 *     넣지 않는다(드라이버 속성은 연결 설정 파일에 평문으로 저장된다).</li>
 *     <li>pgAdmin은 이 파일에 비밀번호를 쓰지 않는다. 연결할 때 묻는다. {@code pgadmin4.db}(pgAdmin 설정 DB)는 SWT처럼 읽지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 405, docs/chromite/connection-transfer.md "pgAdmin")
 */
public final class PgAdminConnectionReader implements ForeignConnectionReader {

    /**
     * The driver of every pgAdmin server.
     */
    public static final String POSTGRESQL_DRIVER = "postgresql:postgres-jdbc"; //$NON-NLS-1$

    private static final String STORAGE_DIR = "<STORAGE_DIR>"; //$NON-NLS-1$

    @NotNull
    @Override
    public List<ForeignConnection> read(@NotNull Path file) throws DBException {
        String text;
        try {
            text = Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new DBException("Cannot read " + file, e);
        }
        JsonElement root;
        try {
            root = JsonParser.parseString(text);
        } catch (JsonParseException e) {
            throw new DBException("The pgAdmin server file cannot be parsed", e);
        }
        JsonElement servers = root.isJsonObject() ? root.getAsJsonObject().get("Servers") : null; //$NON-NLS-1$
        if (servers == null || !servers.isJsonObject()) {
            throw new DBException("The file has no pgAdmin server list");
        }
        List<ForeignConnection> result = new ArrayList<>();
        for (Map.Entry<String, JsonElement> entry : servers.getAsJsonObject().entrySet()) {
            if (entry.getValue().isJsonObject()) {
                ForeignConnection connection = readServer(entry.getValue().getAsJsonObject());
                if (connection != null) {
                    result.add(connection);
                }
            }
        }
        return result;
    }

    @Nullable
    private static ForeignConnection readServer(@NotNull JsonObject server) {
        String host = StringUtils.firstNonEmpty(getString(server, "Host"), getString(server, "host")); //$NON-NLS-1$ //$NON-NLS-2$
        if (CommonUtils.isEmpty(host)) {
            return null;
        }
        String name = getString(server, "Name"); //$NON-NLS-1$
        ForeignConnection connection = new ForeignConnection(CommonUtils.isEmpty(name) ? host : name);
        connection.setDriverId(POSTGRESQL_DRIVER);
        connection.setHost(host);
        connection.setPort(getString(server, "Port")); //$NON-NLS-1$
        connection.setDatabase(getString(server, "MaintenanceDB")); //$NON-NLS-1$
        connection.setUser(getString(server, "Username")); //$NON-NLS-1$
        JsonElement parameters = server.get("ConnectionParameters"); //$NON-NLS-1$
        if (parameters != null && parameters.isJsonObject()) {
            for (Map.Entry<String, JsonElement> parameter : parameters.getAsJsonObject().entrySet()) {
                String parameterName = parameter.getKey();
                if (CommonUtils.isEmpty(parameterName) || !parameter.getValue().isJsonPrimitive()) {
                    continue;
                }
                String value = ForeignConnectionImport.resolveHomePath(parameter.getValue().getAsString(), STORAGE_DIR);
                if (!CommonUtils.isEmpty(value)) {
                    connection.setProperty(CommonUtils.notEmpty(StringUtils.underscoreToCamelCase(parameterName)), value);
                }
            }
        }
        return connection;
    }

    @Nullable
    private static String getString(@NotNull JsonObject object, @NotNull String name) {
        JsonElement element = object.get(name);
        if (element == null || !element.isJsonPrimitive()) {
            return null;
        }
        return CommonUtils.nullIfEmpty(element.getAsString().trim());
    }
}
