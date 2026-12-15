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

import com.seizia.chromite.model.impl.net.SSLHandlerTrustStoreImpl;
import com.seizia.chromite.model.net.DBWHandlerConfiguration;
import com.seizia.chromite.registry.network.NetworkHandlerDescriptor;
import com.seizia.chromite.registry.network.NetworkHandlerRegistry;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.xml.XMLException;
import org.jkiss.utils.xml.XMLUtils;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the connections of MySQL Workbench ({@code connections.xml} of its settings folder).
 *
 * 설계:
 * <ul>
 *     <li>SWT {@code SqlWorkbenchImportConfigurationService}(삭제된 {@code ui.config.migration}의 {@code sqlworkbench} 패키지,
 *     {@code 263b8ddb45}. 이름과 달리 MySQL Workbench를 읽었다)의 읽기 규칙을 옮겼다: 루트의 첫 자식 목록의 각 연결에서
 *     {@code key} 속성으로 값을 찾는다. 연결의 {@code name}, {@code parameterValues}의 {@code hostName}, {@code port},
 *     {@code userName}, SSH({@code sshHost}의 "호스트:포트", {@code sshUserName}, {@code sshKeyFile}), SSL({@code useSSL},
 *     {@code sslCA}, {@code sslCert}, {@code sslKey}, {@code sslCipher}). {@code parameterValues}가 없는 연결은 SWT처럼 파일 오류다.
 *     SWT가 읽지 않던 기본 스키마({@code schema})는 연결의 DB로 넣는다. 이름이 없는 연결은 건너뛴다.</li>
 *     <li>드라이버는 늘 MySQL 드라이버다(SWT와 같다).</li>
 *     <li>SSH 터널은 {@link ForeignConnectionImport#createSshTunnel}로 만든다("비밀번호 저장" 꺼짐, 키 파일이 있으면 키 인증).
 *     SWT는 "비밀번호 저장"을 켜 연결할 때 묻지 않았다.</li>
 *     <li>SSL은 SWT처럼 MySQL 공급자의 SSL 처리기({@code mysql_ssl})로 넣는다. {@code useSSL}은 켜고 끄는 값이 아니라 단계다
 *     (0 No, 1 If available(기본값), 2 Require, 3 Require and Verify CA, 4 Require and Verify Identity). 0이면 처리기를 넣지 않고,
 *     없거나 1이면 "SSL 필요"와 "서버 인증서 확인"을 끄고, 2는 "SSL 필요"만, 3과 4는 둘 다 켠다. 이 처리기에는 호스트 이름 확인이
 *     따로 없어 4는 3으로 들어온다. 도구에 없는 값은 가장 엄격한 단계로 읽는다. 가져오기가 원본보다 느슨한 연결을 만들지 않기 위해서다
 *     (SWT는 처리기를 켜기만 해 확인하지 않는 연결이 되었다). 두 값은 거짓이어도 적는다: SSL 패널은 없는 "서버 인증서 확인"을 켠 것으로,
 *     데이터 소스는 끈 것으로 읽는다. 인증서 경로와 암호 목록도 그 처리기의 속성 이름(공급자 {@code plugin.xml}에 정의된 것)으로만 넣는다.
 *     처리기가 설치되어 있지 않으면 넣지 않는다. {@code ext.mysql}이 이 번들에 의존해 그 상수를 쓸 수 없어 처리기 ID와 속성 이름을
 *     같은 값의 상수로 둔다.</li>
 *     <li>SWT는 나머지 {@code parameterValues}(SQL_MODE, OPT_ENABLE_CLEARTEXT_PLUGIN …)를 드라이버 속성으로 넣었지만 MySQL Workbench의
 *     이름이라 MySQL JDBC 드라이버의 속성이 아니다. 넣지 않는다. Kerberos 인증 방식도 옮기지 않는다(다른 도구의 연결에 인증 방식을 둘 곳이 없다).</li>
 *     <li>비밀번호({@code password}, {@code sshPassword})는 읽지 않는다. MySQL Workbench는 비밀번호를 이 파일이 아니라 자기 보관소에 둔다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 409, docs/chromite/connection-transfer.md "MySQL Workbench")
 * - 2026-12-15 {@code useSSL} 단계를 "SSL 필요"·"서버 인증서 확인"으로 옮김, 0이면 처리기를 넣지 않음 (앱 변경 409 검토)
 */
public final class MySqlWorkbenchConnectionReader implements ForeignConnectionReader {

    public static final String CONFIG_FILE = "connections.xml"; //$NON-NLS-1$
    /**
     * The driver of every MySQL Workbench connection.
     */
    public static final String MYSQL_DRIVER = "mysql:mysql8"; //$NON-NLS-1$

    private static final String ATTR_KEY = "key"; //$NON-NLS-1$
    // The MySQL SSL handler and its cipher, "require SSL" and "verify server certificate" properties: MySQLConstants of the
    // ext.mysql bundle, which depends on this bundle and so cannot be referenced here; keep them equal
    private static final String MYSQL_SSL_HANDLER = "mysql_ssl"; //$NON-NLS-1$
    private static final String SSL_PROP_CIPHER_SUITES = "ssl.cipher.suites"; //$NON-NLS-1$
    private static final String SSL_PROP_REQUIRE = "ssl.require"; //$NON-NLS-1$
    private static final String SSL_PROP_VERIFY_SERVER = "ssl.verify.server"; //$NON-NLS-1$
    // MySQL Workbench's "Use SSL" levels (its useSSL parameter: 0 No, 1 If available (default), 2 Require,
    // 3 Require and Verify CA, 4 Require and Verify Identity)
    private static final int SSL_NO = 0;
    private static final int SSL_IF_AVAILABLE = 1;
    private static final int SSL_REQUIRE = 2;
    private static final int SSL_VERIFY_CA = 3;
    private static final int SSL_VERIFY_IDENTITY = 4;
    private static final Pattern SSH_HOST_PORT = Pattern.compile("^([a-zA-Z0-9.-]+):(\\d+)$"); //$NON-NLS-1$

    @NotNull
    @Override
    public List<ForeignConnection> read(@NotNull Path file) throws DBException {
        Document document;
        try {
            document = XMLUtils.parseDocument(file);
        } catch (XMLException e) {
            throw new DBException("The MySQL Workbench file " + file.getFileName() + " cannot be parsed", e);
        }
        Collection<Element> lists = XMLUtils.getChildElementList(document.getDocumentElement());
        if (lists.isEmpty()) {
            throw new DBException("The file has no MySQL Workbench connection list");
        }
        List<ForeignConnection> result = new ArrayList<>();
        for (Element element : XMLUtils.getChildElementList(lists.iterator().next())) {
            Element parameters = child(element, "parameterValues"); //$NON-NLS-1$
            if (parameters == null) {
                throw new DBException("The file has no MySQL Workbench connection list");
            }
            String name = value(element, "name"); //$NON-NLS-1$
            if (name == null) {
                continue;
            }
            ForeignConnection connection = new ForeignConnection(name);
            connection.setDriverId(MYSQL_DRIVER);
            connection.setHost(value(parameters, "hostName")); //$NON-NLS-1$
            connection.setPort(value(parameters, "port")); //$NON-NLS-1$
            connection.setDatabase(value(parameters, "schema")); //$NON-NLS-1$
            connection.setUser(value(parameters, "userName")); //$NON-NLS-1$
            addSshTunnel(parameters, connection);
            addSsl(parameters, connection);
            result.add(connection);
        }
        return result;
    }

    private static void addSshTunnel(@NotNull Element parameters, @NotNull ForeignConnection connection) {
        String sshHost = value(parameters, "sshHost"); //$NON-NLS-1$
        if (sshHost == null) {
            return;
        }
        String sshPort = null;
        Matcher matcher = SSH_HOST_PORT.matcher(sshHost);
        if (matcher.matches()) {
            sshHost = matcher.group(1);
            sshPort = matcher.group(2);
        }
        DBWHandlerConfiguration ssh = ForeignConnectionImport.createSshTunnel(
            sshHost, sshPort, value(parameters, "sshUserName"), value(parameters, "sshKeyFile"), false); //$NON-NLS-1$ //$NON-NLS-2$
        if (ssh != null) {
            connection.getHandlers().add(ssh);
        }
    }

    private static void addSsl(@NotNull Element parameters, @NotNull ForeignConnection connection) {
        NetworkHandlerDescriptor descriptor = NetworkHandlerRegistry.getInstance().getDescriptor(MYSQL_SSL_HANDLER);
        if (descriptor == null) {
            return;
        }
        int level = sslLevel(value(parameters, "useSSL")); //$NON-NLS-1$
        if (level == SSL_NO) {
            return;
        }
        DBWHandlerConfiguration ssl = new DBWHandlerConfiguration(descriptor, null);
        ssl.setEnabled(true);
        // Written even when false: the SSL panel reads a missing "verify" as on while the data source reads it as off
        ssl.setProperty(SSL_PROP_REQUIRE, String.valueOf(level >= SSL_REQUIRE));
        ssl.setProperty(SSL_PROP_VERIFY_SERVER, String.valueOf(level >= SSL_VERIFY_CA));
        setProperty(ssl, SSLHandlerTrustStoreImpl.PROP_SSL_CA_CERT, value(parameters, "sslCA")); //$NON-NLS-1$
        setProperty(ssl, SSLHandlerTrustStoreImpl.PROP_SSL_CLIENT_CERT, value(parameters, "sslCert")); //$NON-NLS-1$
        setProperty(ssl, SSLHandlerTrustStoreImpl.PROP_SSL_CLIENT_KEY, value(parameters, "sslKey")); //$NON-NLS-1$
        setProperty(ssl, SSL_PROP_CIPHER_SUITES, value(parameters, "sslCipher")); //$NON-NLS-1$
        connection.getHandlers().add(ssl);
    }

    /**
     * MySQL Workbench's "Use SSL" level. A missing value is the tool's default (1). A value the tool does not offer is read
     * as the strictest level, so an import never makes a connection less strict than the file may have meant.
     */
    private static int sslLevel(@Nullable String useSsl) {
        if (useSsl == null) {
            return SSL_IF_AVAILABLE;
        }
        try {
            int level = Integer.parseInt(useSsl);
            return level >= SSL_NO && level <= SSL_VERIFY_IDENTITY ? level : SSL_VERIFY_IDENTITY;
        } catch (NumberFormatException e) {
            return SSL_VERIFY_IDENTITY;
        }
    }

    private static void setProperty(@NotNull DBWHandlerConfiguration handler, @NotNull String name, @Nullable String value) {
        if (value != null) {
            handler.setProperty(name, value);
        }
    }

    /**
     * The child element whose {@code key} attribute has that name ({@code <value type="string" key="hostName">}).
     */
    @Nullable
    private static Element child(@NotNull Element parent, @NotNull String key) {
        for (Element element : XMLUtils.getChildElementList(parent)) {
            if (key.equals(element.getAttribute(ATTR_KEY))) {
                return element;
            }
        }
        return null;
    }

    @Nullable
    private static String value(@NotNull Element parent, @NotNull String key) {
        Element element = child(parent, key);
        return element == null ? null : CommonUtils.nullIfEmpty(CommonUtils.notEmpty(XMLUtils.getElementBody(element)).trim());
    }
}
