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

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads the connections of a Navicat connection export file ({@code .ncx}, File > Export Connections).
 *
 * 설계:
 * <ul>
 *     <li>SWT {@code ConfigImportWizardPageNavicatConnections}(삭제된 {@code ui.config.migration}, {@code 263b8ddb45})의 읽기 규칙을
 *     옮겼다: 루트의 각 연결 요소의 속성 {@code ConnectionName}(없으면 건너뜀), {@code Host}, {@code Port}, {@code Database},
 *     {@code UserName}.</li>
 *     <li>드라이버: SWT는 마법사에서 사용자가 드라이버 하나를 골라 모든 연결에 썼다. 여기는 새 화면을 두지 않고 연결의 DB 종류
 *     속성({@code ConnType}, 예: MYSQL, POSTGRESQL, SQLSERVER)을 종류 이름 단서로 넘긴다. 못 찾으면 다른 도구와 같은 "알 수 없는 종류"
 *     길로 간다.</li>
 *     <li>비밀번호({@code Password}와 SSH·HTTP 터널 비밀번호)는 Navicat이 암호화한 값이라 읽지 않는다. SWT는 Navicat의 고정 키
 *     암호화를 풀었지만 원본 도구의 암호화는 풀지 않는다. 연결할 때 묻는다.</li>
 *     <li>Windows의 Navicat은 연결을 레지스트리에 둔다. 사용자가 고른 내보내기 파일만 읽고 레지스트리는 읽지 않는다
 *     (SWT도 내보내기 파일만 읽었다).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 409, docs/chromite/connection-transfer.md "Navicat")
 */
public final class NavicatConnectionReader implements ForeignConnectionReader {

    public static final String FILE_EXTENSION = "ncx"; //$NON-NLS-1$

    private static final String ROOT_ELEMENT = "Connections"; //$NON-NLS-1$

    @NotNull
    @Override
    public List<ForeignConnection> read(@NotNull Path file) throws DBException {
        Document document;
        try {
            document = XMLUtils.parseDocument(file);
        } catch (XMLException e) {
            throw new DBException("The Navicat connection file " + file.getFileName() + " cannot be parsed", e);
        }
        Element root = document.getDocumentElement();
        if (!ROOT_ELEMENT.equals(root.getTagName())) {
            throw new DBException("The file has no Navicat connection list");
        }
        List<ForeignConnection> result = new ArrayList<>();
        for (Element element : XMLUtils.getChildElementList(root)) {
            String name = attribute(element, "ConnectionName"); //$NON-NLS-1$
            if (name == null) {
                continue;
            }
            ForeignConnection connection = new ForeignConnection(name);
            connection.setType(attribute(element, "ConnType")); //$NON-NLS-1$
            connection.setHost(attribute(element, "Host")); //$NON-NLS-1$
            connection.setPort(attribute(element, "Port")); //$NON-NLS-1$
            connection.setDatabase(attribute(element, "Database")); //$NON-NLS-1$
            connection.setUser(attribute(element, "UserName")); //$NON-NLS-1$
            result.add(connection);
        }
        return result;
    }

    @Nullable
    private static String attribute(@NotNull Element element, @NotNull String name) {
        return CommonUtils.nullIfEmpty(element.getAttribute(name).trim());
    }
}
