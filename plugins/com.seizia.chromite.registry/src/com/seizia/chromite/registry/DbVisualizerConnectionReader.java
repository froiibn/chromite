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
import org.jkiss.utils.xml.XMLException;
import org.jkiss.utils.xml.XMLUtils;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the database connections of a DbVisualizer configuration file ({@code dbvis.xml} of {@code ~/.dbvis/config70} or
 * {@code config233}).
 *
 * 설계:
 * <ul>
 *     <li>SWT {@code DbvisConfigurationCreatorv7}·{@code DbvisConfigurationCreatorv233}(삭제된 {@code ui.config.migration},
 *     {@code 263b8ddb45})의 읽기 규칙을 한 클래스로 옮겼다: {@code Databases/Database}의 {@code Alias}, {@code Url}, {@code Driver},
 *     {@code Userid}, {@code Type}, {@code UrlVariables/Driver/UrlVariable}(Server, Port, Database). 7.x 형식의 {@code Drivers/Driver}
 *     (이름 → {@code DefaultClass})는 드라이버 클래스 단서로 쓴다. 두 형식은 같은 요소 이름을 쓰므로 버전을 나누지 않는다.</li>
 *     <li>드라이버 단서: DbVisualizer의 DB 종류({@code Type}, 23.3 형식), 없으면 드라이버 이름(SWT의 이름 바꾸기 표를 거친다),
 *     드라이버 클래스, URL. 종류 "generic"은 단서로 쓰지 않는다(Generic 공급자의 아무 드라이버나 고르게 된다). SWT가 쓰던
 *     {@code databaseinfo/user/driverTypes}의 드라이버 이름 파일은 읽지 않는다: 같은 일을 종류와 URL이 한다.</li>
 *     <li>SSH 터널: 연결의 {@code SshServers/SshServer}에서 켜진 것의 {@code id}를 같은 폴더 {@code sshservers.xml}에서 찾는다(SWT와 같은
 *     파일). SWT는 앞 연결의 SSH 설정이 다음 연결에 남았다(변수를 연결마다 비우지 않음). 여기서는 연결마다 찾는다.</li>
 *     <li>비밀번호({@code Password})는 DbVisualizer가 암호화한 값이라 읽지 않는다(SWT도 읽지 않았다). SSH 터널은 "비밀번호 저장"을 끄고 만든다(연결할 때 묻는다.
 *     SWT는 비밀번호 없이 켜서 묻지도 않고 인증이 실패했다).</li>
 *     <li>별칭이 없는 연결은 건너뛴다(SWT). URL과 서버가 모두 비면 SWT 23.3 형식처럼 서버를 localhost로 둔다. SWT는 드라이버 이름이
 *     없는 연결도 건너뛰었지만, 종류나 URL로 드라이버를 고를 수 있고 못 고르면 미리 보기에 "알 수 없는 종류"로 보이므로 건너뛰지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 405, docs/chromite/connection-transfer.md "DbVisualizer")
 */
public final class DbVisualizerConnectionReader implements ForeignConnectionReader {

    public static final String CONFIG_FILE = "dbvis.xml"; //$NON-NLS-1$
    public static final String SSH_SERVERS_FILE = "sshservers.xml"; //$NON-NLS-1$

    private static final String GENERIC_TYPE = "generic"; //$NON-NLS-1$
    private static final String DEFAULT_HOST = "localhost"; //$NON-NLS-1$

    /**
     * DbVisualizer driver names that differ from the Chromite driver name (SWT {@code DbvisConfigurationCreatorv233}).
     */
    private static final Map<String, String> DRIVER_NAMES = Map.of(
        "H2 2.x Embedded", "H2 Embedded V.2", //$NON-NLS-1$ //$NON-NLS-2$
        "Oracle 9i", "Oracle", //$NON-NLS-1$ //$NON-NLS-2$
        "Db2 LUW", "Db2 for LUW" //$NON-NLS-1$ //$NON-NLS-2$
    );

    @NotNull
    @Override
    public List<ForeignConnection> read(@NotNull Path file) throws DBException {
        Element root = parse(file).getDocumentElement();
        Element databases = XMLUtils.getChildElement(root, "Databases"); //$NON-NLS-1$
        if (databases == null) {
            throw new DBException("The file has no DbVisualizer database list");
        }
        Map<String, String> driverClasses = new HashMap<>();
        Element drivers = XMLUtils.getChildElement(root, "Drivers"); //$NON-NLS-1$
        if (drivers != null) {
            for (Element driver : XMLUtils.getChildElementList(drivers, "Driver")) { //$NON-NLS-1$
                String name = XMLUtils.getChildElementBody(driver, "Name"); //$NON-NLS-1$
                String driverClass = XMLUtils.getChildElementBody(driver, "DefaultClass"); //$NON-NLS-1$
                if (!CommonUtils.isEmpty(name) && !CommonUtils.isEmpty(driverClass)) {
                    driverClasses.put(name.trim(), driverClass.trim());
                }
            }
        }
        Map<String, Element> sshServers = readSshServers(file);

        List<ForeignConnection> result = new ArrayList<>();
        for (Element database : XMLUtils.getChildElementList(databases, "Database")) { //$NON-NLS-1$
            ForeignConnection connection = readConnection(database, driverClasses, sshServers);
            if (connection != null) {
                result.add(connection);
            }
        }
        return result;
    }

    @NotNull
    private static Document parse(@NotNull Path file) throws DBException {
        try {
            return XMLUtils.parseDocument(file);
        } catch (XMLException e) {
            throw new DBException("The DbVisualizer file " + file.getFileName() + " cannot be parsed", e);
        }
    }

    /**
     * The SSH servers of {@code sshservers.xml} next to the configuration file, by ID.
     */
    @NotNull
    private static Map<String, Element> readSshServers(@NotNull Path file) throws DBException {
        Map<String, Element> result = new HashMap<>();
        Path folder = file.toAbsolutePath().getParent();
        Path sshFile = folder == null ? null : folder.resolve(SSH_SERVERS_FILE);
        if (sshFile == null || !Files.isRegularFile(sshFile)) {
            return result;
        }
        Element servers = XMLUtils.getChildElement(parse(sshFile).getDocumentElement(), "SshServers"); //$NON-NLS-1$
        if (servers != null) {
            for (Element server : XMLUtils.getChildElementList(servers, "SshServer")) { //$NON-NLS-1$
                result.put(server.getAttribute("id"), server); //$NON-NLS-1$
            }
        }
        return result;
    }

    @Nullable
    private static ForeignConnection readConnection(
        @NotNull Element database,
        @NotNull Map<String, String> driverClasses,
        @NotNull Map<String, Element> sshServers
    ) {
        String alias = body(database, "Alias"); //$NON-NLS-1$
        if (alias == null) {
            return null;
        }
        String url = body(database, "Url"); //$NON-NLS-1$
        String driverName = body(database, "Driver"); //$NON-NLS-1$
        String type = body(database, "Type"); //$NON-NLS-1$
        String host = null;
        String port = null;
        String databaseName = null;
        Element urlVariables = XMLUtils.getChildElement(XMLUtils.getChildElement(database, "UrlVariables"), "Driver"); //$NON-NLS-1$ //$NON-NLS-2$
        if (urlVariables != null) {
            for (Element variable : XMLUtils.getChildElementList(urlVariables, "UrlVariable")) { //$NON-NLS-1$
                String value = CommonUtils.nullIfEmpty(CommonUtils.notEmpty(XMLUtils.getElementBody(variable)).trim());
                switch (variable.getAttribute("UrlVariableName")) { //$NON-NLS-1$
                    case "Server" -> host = value; //$NON-NLS-1$
                    case "Port" -> port = value; //$NON-NLS-1$
                    case "Database" -> databaseName = value; //$NON-NLS-1$
                    default -> {
                    }
                }
            }
        }
        if (url == null && host == null) {
            host = DEFAULT_HOST;
        }

        ForeignConnection connection = new ForeignConnection(alias);
        String chromiteDriverName = driverName == null ? null : DRIVER_NAMES.getOrDefault(driverName, driverName);
        connection.setType(type != null && !GENERIC_TYPE.equalsIgnoreCase(type) ? type : chromiteDriverName);
        if (driverName != null) {
            connection.setDriverClass(driverClasses.get(driverName));
        }
        connection.setUrl(url);
        connection.setHost(host);
        connection.setPort(port);
        connection.setDatabase(databaseName);
        connection.setUser(body(database, "Userid")); //$NON-NLS-1$

        Element sshServer = findEnabledSshServer(database, sshServers);
        String sshHost = sshServer == null ? null : body(sshServer, "SshHost"); //$NON-NLS-1$
        if (sshHost != null) {
            DBWHandlerConfiguration ssh = ForeignConnectionImport.createSshTunnel(
                sshHost,
                body(sshServer, "SshPort"), //$NON-NLS-1$
                body(sshServer, "SshUserid"), //$NON-NLS-1$
                "PUBLIC_KEY".equals(body(sshServer, "AuthenticationType")) //$NON-NLS-1$ //$NON-NLS-2$
                    ? body(sshServer, "SshPrivateKeyFile") : null, //$NON-NLS-1$
                false);
            if (ssh != null) {
                connection.getHandlers().add(ssh);
            }
        }
        return connection;
    }

    @Nullable
    private static Element findEnabledSshServer(@NotNull Element database, @NotNull Map<String, Element> sshServers) {
        Element servers = XMLUtils.getChildElement(database, "SshServers"); //$NON-NLS-1$
        if (servers == null) {
            return null;
        }
        for (Element server : XMLUtils.getChildElementList(servers, "SshServer")) { //$NON-NLS-1$
            if ("true".equals(body(server, "Enabled"))) { //$NON-NLS-1$ //$NON-NLS-2$
                return sshServers.get(server.getAttribute("id")); //$NON-NLS-1$
            }
        }
        return null;
    }

    @Nullable
    private static String body(@NotNull Element element, @NotNull String child) {
        String body = XMLUtils.getChildElementBody(element, child);
        return body == null ? null : CommonUtils.nullIfEmpty(body.trim());
    }
}
