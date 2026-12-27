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

import com.seizia.chromite.model.net.DBWHandlerConfiguration;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reads the sessions of a HeidiSQL settings file (Export settings file; the portable version keeps its settings in the same
 * format).
 *
 * 설계:
 * <ul>
 *     <li>형식과 값의 뜻은 HeidiSQL의 공개 소스에서 가져왔다({@code TAppSettings.ExportSettings}, {@code TConnectionParameters},
 *     {@code TNetType}). 한 줄이 "경로, 값의 형식, 값"이고 연결은 {@code Servers\폴더\이름\값이름} 아래에 있다. {@code Folder} 값이
 *     있는 경로는 연결이 아니라 폴더다.</li>
 *     <li>파일에는 프로그램 설정, 쿼리 기록, 비밀번호가 함께 있다. 쓰는 값({@link #KEYS})만 담고 나머지는 읽는 자리에서 버린다.
 *     HeidiSQL은 비밀번호를 누구나 풀 수 있는 방식으로 적어 두지만 원본 도구의 암호화는 풀지 않는다. 연결할 때 묻는다.</li>
 *     <li>HeidiSQL은 MySQL과 MariaDB를 나누지 않는다. 마지막에 연결한 서버의 버전({@code ServerVersionFull})에 MariaDB가 있으면
 *     MariaDB 드라이버, 아니면 MySQL 드라이버다.</li>
 *     <li>SSL은 HeidiSQL이 서버에 보내는 것과 같게 옮긴다. 모르는 확인 단계는 가장 엄격하게 읽는다: 가져오기가 원본보다 느슨한 연결을
 *     만들지 않기 위해서다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 944, docs/chromite/connection-transfer.md "HeidiSQL")
 */
public final class HeidiSqlConnectionReader implements ForeignConnectionReader {

    // const.inc of HeidiSQL
    private static final String DELIMITER = "<|||>"; //$NON-NLS-1$
    private static final String SESSIONS = "Servers"; //$NON-NLS-1$
    private static final String FILE_DELIMITER = "|"; //$NON-NLS-1$
    private static final String DATABASE_DELIMITER = ";"; //$NON-NLS-1$

    private static final String KEY_FOLDER = "Folder"; //$NON-NLS-1$
    private static final String KEY_HOST = "Host"; //$NON-NLS-1$
    private static final String KEY_PORT = "Port"; //$NON-NLS-1$
    private static final String KEY_USER = "User"; //$NON-NLS-1$
    private static final String KEY_DATABASES = "Databases"; //$NON-NLS-1$
    private static final String KEY_NET_TYPE = "NetType"; //$NON-NLS-1$
    private static final String KEY_WINDOWS_AUTH = "WindowsAuth"; //$NON-NLS-1$
    private static final String KEY_VERSION = "ServerVersionFull"; //$NON-NLS-1$
    private static final String KEY_SSH_ACTIVE = "SSHtunnelActive"; //$NON-NLS-1$
    private static final String KEY_SSH_HOST = "SSHtunnelHost"; //$NON-NLS-1$
    private static final String KEY_SSH_PORT = "SSHtunnelHostPort"; //$NON-NLS-1$
    private static final String KEY_SSH_USER = "SSHtunnelUser"; //$NON-NLS-1$
    private static final String KEY_SSH_KEY = "SSHtunnelPrivateKey"; //$NON-NLS-1$
    private static final String KEY_SSL_ACTIVE = "SSL_Active"; //$NON-NLS-1$
    private static final String KEY_SSL_KEY = "SSL_Key"; //$NON-NLS-1$
    private static final String KEY_SSL_CERT = "SSL_Cert"; //$NON-NLS-1$
    private static final String KEY_SSL_CA = "SSL_CA"; //$NON-NLS-1$
    private static final String KEY_SSL_CIPHER = "SSL_Cipher"; //$NON-NLS-1$
    private static final String KEY_SSL_VERIFICATION = "SSL_Verification"; //$NON-NLS-1$
    private static final Set<String> KEYS = Set.of(
        KEY_FOLDER, KEY_HOST, KEY_PORT, KEY_USER, KEY_DATABASES, KEY_NET_TYPE, KEY_WINDOWS_AUTH, KEY_VERSION,
        KEY_SSH_ACTIVE, KEY_SSH_HOST, KEY_SSH_PORT, KEY_SSH_USER, KEY_SSH_KEY,
        KEY_SSL_ACTIVE, KEY_SSL_KEY, KEY_SSL_CERT, KEY_SSL_CA, KEY_SSL_CIPHER, KEY_SSL_VERIFICATION);

    // TNetType of HeidiSQL: the file has the ordinal
    private static final int NET_MYSQL_PIPE = 1;
    private static final int NET_MYSQL_SSH = 2;
    private static final int NET_MSSQL_FIRST = 3;
    private static final int NET_MSSQL_TCPIP = 4;
    private static final int NET_MSSQL_LAST = 7;
    private static final int NET_PGSQL = 8;
    private static final int NET_PGSQL_SSH = 9;
    private static final int NET_SQLITE = 10;
    private static final int NET_INTERBASE = 12;
    private static final int NET_INTERBASE_LOCAL = 13;
    private static final int NET_FIREBIRD = 14;
    private static final int NET_FIREBIRD_LOCAL = 15;
    private static final int NET_MYSQL_RDS = 16;
    private static final int NET_SQLITE_ENCRYPTED = 17;
    private static final int NET_CLICKHOUSE = 18;
    private static final Set<Integer> NET_SSH_ALWAYS = Set.of(NET_MYSQL_SSH, NET_PGSQL_SSH, NET_MYSQL_RDS);

    // SSL_Verification: 0 none, 1 certificate authority, 2 (default) certificate authority and host name
    private static final int SSL_VERIFY_NONE = 0;
    private static final int SSL_VERIFY_CA = 1;
    private static final int SSL_VERIFY_FULL = 2;

    private static final String MARIADB_DRIVER = "mysql:mariaDB"; //$NON-NLS-1$

    @NotNull
    @Override
    public List<ForeignConnection> read(@NotNull Path file) throws DBException {
        String text;
        try {
            text = Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new DBException("Cannot read " + file, e);
        }
        boolean settingsFile = false;
        Map<List<String>, Map<String, String>> sessions = new LinkedHashMap<>();
        for (String line : (text.startsWith("\uFEFF") ? text.substring(1) : text).lines().toList()) { //$NON-NLS-1$
            int pathEnd = line.indexOf(DELIMITER);
            int typeEnd = pathEnd < 0 ? -1 : line.indexOf(DELIMITER, pathEnd + DELIMITER.length());
            if (typeEnd < 0) {
                continue;
            }
            settingsFile = true;
            List<String> path = Arrays.asList(line.substring(0, pathEnd).split("\\\\")); //$NON-NLS-1$
            if (path.size() > 2 && SESSIONS.equals(path.get(0)) && KEYS.contains(path.get(path.size() - 1))) {
                sessions.computeIfAbsent(path.subList(1, path.size() - 1), p -> new HashMap<>())
                    .put(path.get(path.size() - 1), line.substring(typeEnd + DELIMITER.length()).trim());
            }
        }
        if (!settingsFile) {
            throw new DBException("The file has no HeidiSQL settings");
        }
        List<ForeignConnection> result = new ArrayList<>();
        for (Map.Entry<List<String>, Map<String, String>> session : sessions.entrySet()) {
            Map<String, String> values = session.getValue();
            // HeidiSQL writes the host of every session, also an empty one
            if (!values.containsKey(KEY_FOLDER) && values.containsKey(KEY_HOST)) {
                result.add(readSession(session.getKey(), values));
            }
        }
        return result;
    }

    @NotNull
    private static ForeignConnection readSession(@NotNull List<String> path, @NotNull Map<String, String> values) {
        ForeignConnection connection = new ForeignConnection(path.get(path.size() - 1));
        connection.setFolderPath(ForeignConnectionImport.getFolderPath(path.subList(0, path.size() - 1)));
        connection.setHost(value(values, KEY_HOST));
        int port = CommonUtils.toInt(values.get(KEY_PORT));
        connection.setPort(port > 0 ? String.valueOf(port) : null);
        connection.setUser(value(values, KEY_USER));
        String databases = value(values, KEY_DATABASES);
        // Several names are the databases to show, not the one to open
        connection.setDatabase(databases == null || databases.contains(DATABASE_DELIMITER) ? null : databases);

        int netType = CommonUtils.toInt(values.get(KEY_NET_TYPE));
        if (netType >= NET_MSSQL_FIRST && netType <= NET_MSSQL_LAST) {
            readSqlServer(connection, values, netType);
        } else {
            switch (netType) {
                case NET_PGSQL, NET_PGSQL_SSH -> {
                    connection.setDriverId(PgAdminConnectionReader.POSTGRESQL_DRIVER);
                    addPostgreSsl(connection, values);
                }
                case NET_SQLITE, NET_SQLITE_ENCRYPTED -> readSqlite(connection);
                case NET_INTERBASE, NET_INTERBASE_LOCAL, NET_FIREBIRD, NET_FIREBIRD_LOCAL -> {
                    connection.setType(netType >= NET_FIREBIRD ? "Firebird" : "InterBase"); //$NON-NLS-1$ //$NON-NLS-2$
                    if (netType == NET_INTERBASE_LOCAL || netType == NET_FIREBIRD_LOCAL) {
                        connection.setHost("localhost"); //$NON-NLS-1$
                        connection.setPort(null);
                    }
                }
                case NET_CLICKHOUSE -> {
                    connection.setType("ClickHouse"); //$NON-NLS-1$
                    // The port of the MySQL protocol; the JDBC driver uses another one
                    connection.setPort(null);
                }
                default -> {
                    boolean mariaDb = CommonUtils.notEmpty(values.get(KEY_VERSION)).toLowerCase(Locale.ENGLISH).contains("mariadb"); //$NON-NLS-1$
                    connection.setDriverId(mariaDb ? MARIADB_DRIVER : MySqlWorkbenchConnectionReader.MYSQL_DRIVER);
                    if (netType == NET_MYSQL_PIPE) {
                        // The host is the name of a pipe of this computer
                        connection.setHost("localhost"); //$NON-NLS-1$
                        connection.setPort(null);
                    }
                    addMySqlSsl(connection, values);
                }
            }
        }
        addSshTunnel(connection, values, netType);
        return connection;
    }

    private static void readSqlServer(@NotNull ForeignConnection connection, @NotNull Map<String, String> values, int netType) {
        connection.setDriverId(SsmsConnectionReader.SQL_SERVER_DRIVER);
        String host = CommonUtils.notEmpty(connection.getHost());
        // HeidiSQL uses the port with TCP/IP only
        SsmsConnectionReader.setAddress(
            connection, netType == NET_MSSQL_TCPIP && connection.getPort() != null ? host + "," + connection.getPort() : host); //$NON-NLS-1$
        if (isOn(values, KEY_WINDOWS_AUTH)) {
            connection.setAuthModelId(SsmsConnectionReader.AUTH_WINDOWS);
            connection.setUser(null);
        }
        if (isOn(values, KEY_SSL_ACTIVE) && getVerification(values) == SSL_VERIFY_NONE) {
            connection.setProviderProperty(SsmsConnectionReader.PROP_TRUST_CERTIFICATE, Boolean.TRUE.toString());
        }
    }

    /**
     * The host is the database file, or several of which the first is the main one. The databases of an encrypted file are its
     * encryption settings.
     */
    private static void readSqlite(@NotNull ForeignConnection connection) {
        String files = CommonUtils.notEmpty(connection.getHost());
        int end = files.indexOf(FILE_DELIMITER);
        connection.setType("SQLite"); //$NON-NLS-1$
        connection.setDatabase(CommonUtils.nullIfEmpty((end < 0 ? files : files.substring(0, end)).trim()));
        connection.setHost(null);
        connection.setPort(null);
        connection.setUser(null);
    }

    private static void addMySqlSsl(@NotNull ForeignConnection connection, @NotNull Map<String, String> values) {
        if (!isSslActive(values)) {
            return;
        }
        // Without verification HeidiSQL uses SSL only if the server has it
        boolean verify = getVerification(values) != SSL_VERIFY_NONE;
        DBWHandlerConfiguration ssl = ForeignConnectionImport.createMySqlSsl(verify, verify,
            value(values, KEY_SSL_CA), value(values, KEY_SSL_CERT), value(values, KEY_SSL_KEY), value(values, KEY_SSL_CIPHER));
        if (ssl != null) {
            connection.getHandlers().add(ssl);
        }
    }

    private static void addPostgreSsl(@NotNull ForeignConnection connection, @NotNull Map<String, String> values) {
        if (!isSslActive(values)) {
            return;
        }
        connection.setProperty("sslmode", switch (getVerification(values)) { //$NON-NLS-1$
            case SSL_VERIFY_NONE -> "require"; //$NON-NLS-1$
            case SSL_VERIFY_CA -> "verify-ca"; //$NON-NLS-1$
            default -> "verify-full"; //$NON-NLS-1$
        });
        connection.setProperty("sslrootcert", value(values, KEY_SSL_CA)); //$NON-NLS-1$
        connection.setProperty("sslcert", value(values, KEY_SSL_CERT)); //$NON-NLS-1$
        connection.setProperty("sslkey", value(values, KEY_SSL_KEY)); //$NON-NLS-1$
    }

    private static void addSshTunnel(@NotNull ForeignConnection connection, @NotNull Map<String, String> values, int netType) {
        boolean always = NET_SSH_ALWAYS.contains(netType);
        // Sessions of older versions have no such value: their type says it
        boolean active = values.containsKey(KEY_SSH_ACTIVE) ? isOn(values, KEY_SSH_ACTIVE) : always;
        if (!active || !always && netType != NET_MSSQL_TCPIP) {
            return;
        }
        String host = value(values, KEY_SSH_HOST);
        if (host == null) {
            host = connection.getHost();
        }
        if (host == null) {
            return;
        }
        DBWHandlerConfiguration ssh = ForeignConnectionImport.createSshTunnel(
            host, value(values, KEY_SSH_PORT), value(values, KEY_SSH_USER), value(values, KEY_SSH_KEY), false);
        if (ssh != null) {
            connection.getHandlers().add(ssh);
        }
    }

    /**
     * Sessions of older versions have no such value: a private key turned SSL on.
     */
    private static boolean isSslActive(@NotNull Map<String, String> values) {
        return values.containsKey(KEY_SSL_ACTIVE) ? isOn(values, KEY_SSL_ACTIVE) : value(values, KEY_SSL_KEY) != null;
    }

    private static int getVerification(@NotNull Map<String, String> values) {
        return CommonUtils.toInt(values.get(KEY_SSL_VERIFICATION), SSL_VERIFY_FULL);
    }

    private static boolean isOn(@NotNull Map<String, String> values, @NotNull String key) {
        return CommonUtils.toInt(values.get(key)) != 0;
    }

    @Nullable
    private static String value(@NotNull Map<String, String> values, @NotNull String key) {
        return CommonUtils.nullIfEmpty(values.get(key));
    }
}
