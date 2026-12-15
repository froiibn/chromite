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
import org.w3c.dom.NodeList;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the data sources of DataGrip (and the other JetBrains IDEs): {@code dataSources.xml} with its
 * {@code dataSources.local.xml}, from a project's {@code .idea} folder or the IDE's {@code options} folder.
 *
 * 설계:
 * <ul>
 *     <li>SWT {@code DataGripDataSourceConfigXmlServiceImpl}(삭제된 {@code ui.config.migration}, {@code 263b8ddb45})의 읽기 규칙을
 *     옮겼다: {@code data-source}의 {@code uuid}로 두 파일을 합치고, 이름({@code name}), {@code jdbc-url}, {@code user-name},
 *     드라이버 단서({@code database-info}의 {@code dbms}, 없으면 {@code driver-ref}, {@code jdbc-driver}), {@code com.intellij}로
 *     시작하지 않는 {@code property}(드라이버 속성)를 읽는다. 호스트·포트·DB는 SWT처럼 URL에서 뽑는다({@link ForeignConnectionImport}).</li>
 *     <li>사용자가 고른 파일이 두 파일 중 하나면 같은 폴더의 다른 하나도 읽는다(공용 설정 먼저, 로컬 설정이 덮음). 다른 이름의 파일은
 *     그 파일만 읽고, XML 문서가 아니면 SWT의 "붙여 넣은 설정"처럼 그 안의 {@code <data-source>} 조각들을 읽는다(DataGrip에서 복사한
 *     데이터 소스를 저장한 파일).</li>
 *     <li>SSH 터널은 {@code ssh-properties}의 {@code ssh-config-id}가 가리키는 IDE의 {@code sshConfigs.xml}에 있다. 고른 파일과 같은
 *     폴더에 그 파일이 있을 때만 읽는다(IDE {@code options} 폴더의 전역 데이터 소스). SWT는 이 PC의 JetBrains 설정 폴더를 모두
 *     뒤졌지만, 사용자가 고르지 않은 다른 도구의 설정을 읽지 않으려고 하지 않는다. 찾지 못한 SSH 터널은 만들지 않는다
 *     (SWT는 호스트 없는 터널을 만들었다).</li>
 *     <li>비밀번호는 DataGrip이 파일에 두지 않는다(OS 키체인이나 KeePass). 읽지 않는다. SSH 터널은 "비밀번호 저장"을 끄고 만든다
 *     (연결할 때 묻는다. SWT는 비밀번호 없이 켜서 묻지도 않고 인증이 실패했다). 키 파일 경로 앞의 {@code $USER_HOME$}는 홈 폴더로 바꾼다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 405, docs/chromite/connection-transfer.md "DataGrip")
 */
public final class DataGripConnectionReader implements ForeignConnectionReader {

    public static final String DATA_SOURCES_FILE = "dataSources.xml"; //$NON-NLS-1$
    public static final String DATA_SOURCES_LOCAL_FILE = "dataSources.local.xml"; //$NON-NLS-1$
    public static final String SSH_CONFIGS_FILE = "sshConfigs.xml"; //$NON-NLS-1$

    private static final String TAG_DATA_SOURCE = "data-source"; //$NON-NLS-1$
    private static final String TAG_PROPERTY = "property"; //$NON-NLS-1$
    private static final String TAG_SSH_CONFIG = "sshConfig"; //$NON-NLS-1$
    private static final String INTELLIJ_PROPERTY_PREFIX = "com.intellij"; //$NON-NLS-1$
    private static final String USER_HOME_MACRO = "$USER_HOME$"; //$NON-NLS-1$
    private static final String AUTH_OPEN_SSH = "OPEN_SSH"; //$NON-NLS-1$
    private static final Pattern DATA_SOURCE_FRAGMENT = Pattern.compile("(?is)<data-source\\b.*?</data-source>"); //$NON-NLS-1$

    @NotNull
    @Override
    public List<ForeignConnection> read(@NotNull Path file) throws DBException {
        Map<String, DataSource> dataSources = new LinkedHashMap<>();
        Path folder = file.toAbsolutePath().getParent();
        String fileName = file.getFileName().toString();
        boolean pair = DATA_SOURCES_FILE.equalsIgnoreCase(fileName) || DATA_SOURCES_LOCAL_FILE.equalsIgnoreCase(fileName);
        if (pair && folder != null) {
            // The shared file first: the local one adds the user name, the database type and the SSH reference
            Path shared = folder.resolve(DATA_SOURCES_FILE);
            Path local = folder.resolve(DATA_SOURCES_LOCAL_FILE);
            if (Files.isRegularFile(shared)) {
                readDataSources(parse(shared, false), dataSources);
            }
            if (Files.isRegularFile(local)) {
                readDataSources(parse(local, false), dataSources);
            }
        } else {
            readDataSources(parse(file, true), dataSources);
        }
        Map<String, Element> sshConfigs = new HashMap<>();
        Path sshFile = folder == null ? null : folder.resolve(SSH_CONFIGS_FILE);
        if (sshFile != null && Files.isRegularFile(sshFile)) {
            NodeList list = parse(sshFile, false).getElementsByTagName(TAG_SSH_CONFIG);
            for (int i = 0; i < list.getLength(); i++) {
                Element sshConfig = (Element) list.item(i);
                sshConfigs.put(sshConfig.getAttribute("id"), sshConfig); //$NON-NLS-1$
            }
        }

        List<ForeignConnection> result = new ArrayList<>();
        for (DataSource dataSource : dataSources.values()) {
            result.add(dataSource.toConnection(sshConfigs));
        }
        return result;
    }

    /**
     * The XML document of the file; with {@code fragments}, a file of copied {@code <data-source>} elements is read too.
     */
    @NotNull
    private static Document parse(@NotNull Path file, boolean fragments) throws DBException {
        try {
            return XMLUtils.parseDocument(file);
        } catch (XMLException e) {
            if (fragments) {
                String text;
                try {
                    text = Files.readString(file, StandardCharsets.UTF_8);
                } catch (IOException | RuntimeException readError) {
                    throw new DBException("The DataGrip data source file cannot be parsed", e);
                }
                StringBuilder wrapped = new StringBuilder("<root>"); //$NON-NLS-1$
                Matcher matcher = DATA_SOURCE_FRAGMENT.matcher(text);
                boolean found = false;
                while (matcher.find()) {
                    wrapped.append(matcher.group()).append('\n');
                    found = true;
                }
                if (found) {
                    try {
                        return XMLUtils.parseDocument(new StringReader(wrapped.append("</root>").toString())); //$NON-NLS-1$
                    } catch (XMLException ignored) {
                        // The parse error of the file itself below says more
                    }
                }
            }
            throw new DBException("The DataGrip data source file " + file.getFileName() + " cannot be parsed", e);
        }
    }

    private static void readDataSources(@NotNull Document document, @NotNull Map<String, DataSource> dataSources) {
        NodeList list = document.getElementsByTagName(TAG_DATA_SOURCE);
        for (int i = 0; i < list.getLength(); i++) {
            Element element = (Element) list.item(i);
            String uuid = element.getAttribute("uuid"); //$NON-NLS-1$
            // Without a uuid the two files cannot be matched: keep such an element on its own
            String key = uuid.isEmpty() ? "#" + dataSources.size() : uuid; //$NON-NLS-1$
            DataSource dataSource = dataSources.computeIfAbsent(key, k -> new DataSource());
            dataSource.read(element);
        }
    }

    /**
     * One data source, merged from the shared and the local file.
     */
    private static final class DataSource {
        private final Map<String, String> values = new HashMap<>();
        private final Map<String, String> properties = new LinkedHashMap<>();

        void read(@NotNull Element element) {
            put("name", element.getAttribute("name")); //$NON-NLS-1$ //$NON-NLS-2$
            put("uuid", element.getAttribute("uuid")); //$NON-NLS-1$ //$NON-NLS-2$
            for (String tag : new String[]{"driver-ref", "jdbc-driver", "jdbc-url", "user-name"}) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                Element child = XMLUtils.getChildElement(element, tag);
                if (child != null) {
                    put(tag, XMLUtils.getElementBody(child));
                }
            }
            Element databaseInfo = XMLUtils.getChildElement(element, "database-info"); //$NON-NLS-1$
            if (databaseInfo != null) {
                put("dbms", databaseInfo.getAttribute("dbms")); //$NON-NLS-1$ //$NON-NLS-2$
            }
            Element ssh = XMLUtils.getChildElement(element, "ssh-properties"); //$NON-NLS-1$
            if (ssh != null) {
                put("ssh-enabled", XMLUtils.getChildElementBody(ssh, "enabled")); //$NON-NLS-1$ //$NON-NLS-2$
                put("ssh-config-id", XMLUtils.getChildElementBody(ssh, "ssh-config-id")); //$NON-NLS-1$ //$NON-NLS-2$
            }
            NodeList list = element.getElementsByTagName(TAG_PROPERTY);
            for (int i = 0; i < list.getLength(); i++) {
                Element property = (Element) list.item(i);
                String name = property.getAttribute("name"); //$NON-NLS-1$
                if (!name.isEmpty() && !name.startsWith(INTELLIJ_PROPERTY_PREFIX)) {
                    properties.put(name, property.getAttribute("value")); //$NON-NLS-1$
                }
            }
        }

        private void put(@NotNull String key, @Nullable String value) {
            if (!CommonUtils.isEmptyTrimmed(value)) {
                values.put(key, value.trim());
            }
        }

        @NotNull
        ForeignConnection toConnection(@NotNull Map<String, Element> sshConfigs) {
            String url = values.get("jdbc-url"); //$NON-NLS-1$
            String name = values.get("name"); //$NON-NLS-1$
            if (name == null) {
                name = CommonUtils.notEmpty(url != null ? url : values.get("uuid")); //$NON-NLS-1$
            }
            ForeignConnection connection = new ForeignConnection(name);
            String type = values.get("dbms"); //$NON-NLS-1$
            connection.setType(type != null ? type : values.get("driver-ref")); //$NON-NLS-1$
            connection.setDriverClass(values.get("jdbc-driver")); //$NON-NLS-1$
            connection.setUrl(url);
            connection.setUser(values.get("user-name")); //$NON-NLS-1$
            for (Map.Entry<String, String> property : properties.entrySet()) {
                connection.setProperty(property.getKey(), property.getValue());
            }
            Element sshConfig = "false".equalsIgnoreCase(values.get("ssh-enabled")) //$NON-NLS-1$ //$NON-NLS-2$
                ? null : sshConfigs.get(values.get("ssh-config-id")); //$NON-NLS-1$
            String sshHost = sshConfig == null ? null : CommonUtils.nullIfEmpty(sshConfig.getAttribute("host")); //$NON-NLS-1$
            if (sshHost != null) {
                DBWHandlerConfiguration ssh = ForeignConnectionImport.createSshTunnel(
                    sshHost,
                    sshConfig.getAttribute("port"), //$NON-NLS-1$
                    sshConfig.getAttribute("username"), //$NON-NLS-1$
                    ForeignConnectionImport.resolveHomePath(
                        CommonUtils.nullIfEmpty(sshConfig.getAttribute("keyPath")), USER_HOME_MACRO), //$NON-NLS-1$
                    AUTH_OPEN_SSH.equals(sshConfig.getAttribute("authType"))); //$NON-NLS-1$
                if (ssh != null) {
                    connection.getHandlers().add(ssh);
                }
            }
            return connection;
        }
    }
}
