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

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.xml.XMLException;
import org.jkiss.utils.xml.XMLUtils;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.DefaultHandler;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.ParserConfigurationException;

/**
 * Reads the servers of a SQL Server Management Studio registered servers file ({@code .regsrvr}, Registered Servers >
 * Tasks > Export).
 *
 * 설계:
 * <ul>
 *     <li>형식은 Microsoft가 공개한 SMO 소스(sqlmanagementobjects의 {@code RegisteredServers})와 그 시험 파일에서 가져왔다.
 *     그룹({@code ServerGroup})과 서버({@code RegisteredServer})가 저마다 문서 하나이고, {@code Parent}의 주소가 부모의
 *     별칭({@code alias})을 가리킨다. 주소 안의 이름은 바뀐 글자가 있어 이름은 늘 {@code Name}에서 읽는다. 요소는 접두어를 뺀
 *     이름으로 찾는다.</li>
 *     <li>저장소 바로 아래의 그룹(DatabaseEngineServerGroup 등)은 SSMS가 정한 것이라 그룹으로 옮기지 않는다. 최근 연결을 담는
 *     {@code MruSqlConnectionsGroup}은 사용자가 등록한 서버가 아니라 읽지 않는다.</li>
 *     <li>데이터베이스 엔진만 읽는다. Analysis Services 등은 JDBC로 연결하는 서버가 아니다.</li>
 *     <li>연결 문자열의 비밀번호는 값을 담지 않고 건너뛴다. 이 파일의 비밀번호는 저장한 Windows 사용자만 풀 수 있는 암호문이고, 손으로
 *     만든 파일에는 평문일 수 있다. 그래서 XML 오류도 원래 오류를 붙이지 않고 줄 번호만 알린다: XML 해석기의 문구에는 파일 내용의
 *     일부가 들어간다.</li>
 *     <li>암호화는 파일에 적힌 대로 옮긴다. 가져오기가 원본보다 느슨한 연결을 만들지 않도록 모르는 값과 없는 값은 드라이버 기본값
 *     (암호화하고 인증서를 확인)으로 둔다.</li>
 *     <li>{@code ext.mssql}이 이 번들에 의존해 그 상수를 쓸 수 없어 인증 방식과 속성 이름을 같은 값의 상수로 둔다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 944, docs/chromite/connection-transfer.md "SQL Server Management Studio")
 */
public final class SsmsConnectionReader implements ForeignConnectionReader {

    public static final String FILE_EXTENSION = "regsrvr"; //$NON-NLS-1$
    /**
     * The driver of every SQL Server connection.
     */
    static final String SQL_SERVER_DRIVER = "sqlserver:microsoft"; //$NON-NLS-1$

    // The authentication models, the "trust server certificate" setting of the connection and the driver properties:
    // SQLServerConstants and plugin.xml of the ext.mssql bundle, which depends on this bundle and so cannot be referenced
    // here; keep them equal
    static final String AUTH_WINDOWS = "sqlserver_windows"; //$NON-NLS-1$
    static final String PROP_TRUST_CERTIFICATE = "sslTrustServerCertificate"; //$NON-NLS-1$
    private static final String PROP_ENCRYPT = "encrypt"; //$NON-NLS-1$

    /**
     * SqlClient's {@code Authentication} values (without spaces, lower case) that have an authentication model of their own.
     */
    private static final Map<String, String> AUTH_MODELS = Map.of(
        "activedirectorypassword", "sqlserver_ad_password", //$NON-NLS-1$ //$NON-NLS-2$
        "activedirectoryintegrated", "sqlserver_ad_integrated", //$NON-NLS-1$ //$NON-NLS-2$
        "activedirectoryinteractive", "sqlserver_mfa", //$NON-NLS-1$ //$NON-NLS-2$
        "activedirectorymanagedidentity", "sqlserver_msi", //$NON-NLS-1$ //$NON-NLS-2$
        "activedirectorymsi", "sqlserver_msi" //$NON-NLS-1$ //$NON-NLS-2$
    );
    /**
     * SqlClient's {@code Encrypt} values and what the JDBC driver calls them.
     */
    private static final Map<String, String> ENCRYPT_VALUES = Map.of(
        "true", "true", //$NON-NLS-1$ //$NON-NLS-2$
        "yes", "true", //$NON-NLS-1$ //$NON-NLS-2$
        "mandatory", "true", //$NON-NLS-1$ //$NON-NLS-2$
        "strict", "strict", //$NON-NLS-1$ //$NON-NLS-2$
        "false", "false", //$NON-NLS-1$ //$NON-NLS-2$
        "no", "false", //$NON-NLS-1$ //$NON-NLS-2$
        "optional", "false" //$NON-NLS-1$ //$NON-NLS-2$
    );
    private static final Set<String> PASSWORD_KEYS = Set.of("password", "pwd"); //$NON-NLS-1$ //$NON-NLS-2$
    private static final Set<String> PROTOCOLS = Set.of("tcp", "np", "lpc", "admin"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    private static final Set<String> LOCAL_NAMES = Set.of(".", "(local)"); //$NON-NLS-1$ //$NON-NLS-2$

    private static final String STORE_URI = "/RegisteredServersStore"; //$NON-NLS-1$
    private static final String RECENT_GROUP_URI = STORE_URI + "/ServerGroup/MruSqlConnectionsGroup"; //$NON-NLS-1$
    private static final String DATABASE_ENGINE = "DatabaseEngine"; //$NON-NLS-1$

    @NotNull
    @Override
    public List<ForeignConnection> read(@NotNull Path file) throws DBException {
        Map<String, Element> groups = new HashMap<>();
        List<Element> servers = new ArrayList<>();
        NodeList elements = parse(file).getElementsByTagName("*"); //$NON-NLS-1$
        for (int i = 0; i < elements.getLength(); i++) {
            Element element = (Element) elements.item(i);
            String name = localName(element);
            if ("RegisteredServer".equals(name)) { //$NON-NLS-1$
                servers.add(element);
            } else if ("ServerGroup".equals(name)) { //$NON-NLS-1$
                String uri = alias(element);
                if (uri != null) {
                    groups.put(uri, element);
                }
            }
        }
        if (groups.isEmpty() && servers.isEmpty()) {
            throw new DBException("The file has no SSMS registered servers");
        }
        List<ForeignConnection> result = new ArrayList<>();
        for (Element server : servers) {
            ForeignConnection connection = readServer(server, groups);
            if (connection != null) {
                result.add(connection);
            }
        }
        return result;
    }

    @NotNull
    private static Document parse(@NotNull Path file) throws DBException {
        try (InputStream stream = Files.newInputStream(file)) {
            DocumentBuilder builder = XMLUtils.newSecureDocumentBuilderFactory().newDocumentBuilder();
            // The default handler prints the message to the standard error stream
            builder.setErrorHandler(new DefaultHandler());
            return builder.parse(stream);
        } catch (IOException e) {
            throw new DBException("Cannot read " + file, e);
        } catch (SAXParseException e) {
            throw new DBException("The registered servers file cannot be parsed (line " + e.getLineNumber() + ")");
        } catch (SAXException e) {
            throw new DBException("The registered servers file cannot be parsed");
        } catch (XMLException | ParserConfigurationException e) {
            throw new DBException("Cannot create an XML parser", e);
        }
    }

    @Nullable
    private static ForeignConnection readServer(@NotNull Element server, @NotNull Map<String, Element> groups) {
        String serverType = text(server, "ServerType"); //$NON-NLS-1$
        String parentUri = parentUri(server);
        if (serverType != null && !DATABASE_ENGINE.equals(serverType) || parentUri != null && parentUri.startsWith(RECENT_GROUP_URI)) {
            return null;
        }
        String connectionString = text(server, "ConnectionStringWithEncryptedPassword"); //$NON-NLS-1$
        Map<String, String> settings = parseConnectionString(CommonUtils.notEmpty(connectionString));
        String address = getFirst(settings, "datasource", "server", "address", "addr", "networkaddress"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
        if (address == null) {
            address = text(server, "ServerName"); //$NON-NLS-1$
        }
        if (address == null) {
            return null;
        }
        String name = text(server, "Name"); //$NON-NLS-1$
        ForeignConnection connection = new ForeignConnection(name == null ? address : name);
        connection.setDriverId(SQL_SERVER_DRIVER);
        connection.setFolderPath(getFolderPath(parentUri, groups));
        setAddress(connection, address);
        connection.setDatabase(getFirst(settings, "initialcatalog", "database")); //$NON-NLS-1$ //$NON-NLS-2$
        // A server of a Central Management Server has no connection string; it is always used with the Windows login
        if (connectionString == null || isTrue(getFirst(settings, "integratedsecurity", "trustedconnection"))) { //$NON-NLS-1$ //$NON-NLS-2$
            connection.setAuthModelId(AUTH_WINDOWS);
        } else {
            connection.setUser(getFirst(settings, "userid", "uid", "user")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            connection.setAuthModelId(AUTH_MODELS.get(normalize(CommonUtils.notEmpty(settings.get("authentication"))))); //$NON-NLS-1$
        }
        connection.setProperty(PROP_ENCRYPT, ENCRYPT_VALUES.get(normalize(CommonUtils.notEmpty(settings.get("encrypt"))))); //$NON-NLS-1$
        connection.setProperty("hostNameInCertificate", settings.get("hostnameincertificate")); //$NON-NLS-1$ //$NON-NLS-2$
        if (isTrue(settings.get("trustservercertificate"))) { //$NON-NLS-1$
            connection.setProviderProperty(PROP_TRUST_CERTIFICATE, Boolean.TRUE.toString());
        }
        if ("readonly".equals(normalize(CommonUtils.notEmpty(settings.get("applicationintent"))))) { //$NON-NLS-1$ //$NON-NLS-2$
            connection.setProperty("applicationIntent", "ReadOnly"); //$NON-NLS-1$ //$NON-NLS-2$
        }
        if (isTrue(settings.get("multisubnetfailover"))) { //$NON-NLS-1$
            connection.setProperty("multiSubnetFailover", Boolean.TRUE.toString()); //$NON-NLS-1$
        }
        return connection;
    }

    /**
     * Host and port of a SqlClient server address: {@code [protocol:]host[\instance][,port]}, or a named pipe. With a port the
     * instance name is not used, as in SqlClient: the driver would ask the server for the port of the instance instead.
     */
    static void setAddress(@NotNull ForeignConnection connection, @NotNull String source) {
        String address = source.trim();
        int colon = address.indexOf(':');
        if (colon > 0 && PROTOCOLS.contains(address.substring(0, colon).toLowerCase(Locale.ENGLISH))) {
            address = address.substring(colon + 1).trim();
        }
        if (address.startsWith("\\\\")) { //$NON-NLS-1$
            int end = address.indexOf('\\', 2);
            address = end < 0 ? address.substring(2) : address.substring(2, end);
        }
        String port = null;
        int comma = address.lastIndexOf(',');
        if (comma >= 0) {
            port = CommonUtils.nullIfEmpty(address.substring(comma + 1).trim());
            address = address.substring(0, comma).trim();
        }
        int slash = address.indexOf('\\');
        String host = slash < 0 ? address : address.substring(0, slash).trim();
        String instance = slash < 0 ? "" : address.substring(slash + 1).trim();
        if (LOCAL_NAMES.contains(host.toLowerCase(Locale.ENGLISH))) {
            host = "localhost"; //$NON-NLS-1$
        }
        connection.setHost(instance.isEmpty() || port != null ? host : host + "\\" + instance); //$NON-NLS-1$
        connection.setPort(port);
    }

    /**
     * The settings of an ADO.NET connection string: {@code key=value;…}, a value may be in single or double quotes (a doubled
     * quote is the quote itself), {@code ==} in a key is an equals sign. Keys are lower case without spaces (SqlClient takes both
     * "trust server certificate" and "TrustServerCertificate"), the last value of a key counts. Passwords are left out.
     */
    @NotNull
    private static Map<String, String> parseConnectionString(@NotNull String text) {
        Map<String, String> settings = new HashMap<>();
        int length = text.length();
        int pos = 0;
        while (pos < length) {
            StringBuilder key = new StringBuilder();
            while (pos < length && text.charAt(pos) != ';') {
                if (text.charAt(pos) == '=') {
                    if (pos + 1 >= length || text.charAt(pos + 1) != '=') {
                        break;
                    }
                    pos++;
                }
                key.append(text.charAt(pos++));
            }
            if (pos >= length || text.charAt(pos++) == ';') {
                continue;
            }
            while (pos < length && Character.isWhitespace(text.charAt(pos))) {
                pos++;
            }
            StringBuilder value = new StringBuilder();
            char quote = pos < length ? text.charAt(pos) : ';';
            boolean quoted = quote == '"' || quote == '\'';
            if (quoted) {
                pos++;
                while (pos < length) {
                    if (text.charAt(pos) == quote) {
                        if (pos + 1 >= length || text.charAt(pos + 1) != quote) {
                            break;
                        }
                        pos++;
                    }
                    value.append(text.charAt(pos++));
                }
            }
            while (pos < length && text.charAt(pos) != ';') {
                if (!quoted) {
                    value.append(text.charAt(pos));
                }
                pos++;
            }
            pos++;
            String name = normalize(key.toString());
            if (!PASSWORD_KEYS.contains(name)) {
                settings.put(name, quoted ? value.toString() : value.toString().trim());
            }
        }
        return settings;
    }

    @Nullable
    private static String getFirst(@NotNull Map<String, String> settings, @NotNull String... names) {
        for (String name : names) {
            String value = settings.get(name);
            if (!CommonUtils.isEmpty(value)) {
                return value;
            }
        }
        return null;
    }

    private static boolean isTrue(@Nullable String value) {
        String text = normalize(CommonUtils.notEmpty(value));
        return "true".equals(text) || "yes".equals(text) || "sspi".equals(text); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /**
     * Lower case, without spaces and underscores ("Trusted_Connection").
     */
    @NotNull
    private static String normalize(@NotNull String text) {
        return text.replace(" ", "").replace("_", "").toLowerCase(Locale.ENGLISH); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    }

    /**
     * The user's groups around the server, without the built-in group directly under the store.
     */
    @Nullable
    private static String getFolderPath(@Nullable String parentUri, @NotNull Map<String, Element> groups) {
        LinkedList<String> names = new LinkedList<>();
        Set<String> visited = new HashSet<>();
        String uri = parentUri;
        while (uri != null && visited.add(uri)) {
            Element group = groups.get(uri);
            String groupParent = group == null ? null : parentUri(group);
            String name = group == null ? null : text(group, "Name"); //$NON-NLS-1$
            if (name == null || STORE_URI.equals(groupParent)) {
                break;
            }
            names.addFirst(name);
            uri = groupParent;
        }
        return ForeignConnectionImport.getFolderPath(names);
    }

    /**
     * The address other elements refer to this one by: the alias of its document.
     */
    @Nullable
    private static String alias(@NotNull Element element) {
        for (Node node = element.getParentNode(); node instanceof Element parent; node = parent.getParentNode()) {
            if ("document".equals(localName(parent))) { //$NON-NLS-1$
                Element alias = descendant(parent, "alias"); //$NON-NLS-1$
                return alias == null ? null : CommonUtils.nullIfEmpty(alias.getTextContent().trim());
            }
        }
        return null;
    }

    @Nullable
    private static String parentUri(@NotNull Element element) {
        Element parent = child(element, "Parent"); //$NON-NLS-1$
        Element uri = parent == null ? null : descendant(parent, "Uri"); //$NON-NLS-1$
        return uri == null ? null : CommonUtils.nullIfEmpty(uri.getTextContent().trim());
    }

    @Nullable
    private static String text(@NotNull Element parent, @NotNull String name) {
        Element element = child(parent, name);
        return element == null ? null : CommonUtils.nullIfEmpty(element.getTextContent().trim());
    }

    @Nullable
    private static Element child(@NotNull Element parent, @NotNull String name) {
        for (Element element : XMLUtils.getChildElementList(parent)) {
            if (name.equals(localName(element))) {
                return element;
            }
        }
        return null;
    }

    @Nullable
    private static Element descendant(@NotNull Element parent, @NotNull String name) {
        NodeList elements = parent.getElementsByTagName("*"); //$NON-NLS-1$
        for (int i = 0; i < elements.getLength(); i++) {
            Element element = (Element) elements.item(i);
            if (name.equals(localName(element))) {
                return element;
            }
        }
        return null;
    }

    @NotNull
    private static String localName(@NotNull Element element) {
        String name = element.getTagName();
        return name.substring(name.indexOf(':') + 1);
    }
}
