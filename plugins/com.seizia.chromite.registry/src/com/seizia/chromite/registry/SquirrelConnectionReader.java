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

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the aliases of SQuirreL SQL ({@code SQLAliases23.xml} of {@code ~/.squirrel-sql}) with the drivers of
 * {@code SQLDrivers.xml} in the same folder.
 *
 * 설계:
 * <ul>
 *     <li>SWT {@code ConfigImportWizardPageSquirrel}(삭제된 {@code ui.config.migration}, {@code 263b8ddb45})의 읽기 규칙을 옮겼다:
 *     {@code Beans/Bean}(클래스 {@code SQLAlias})의 {@code name}, {@code url}, {@code userName}, {@code password},
 *     {@code driverIdentifier/string}과, 드라이버 파일 {@code Beans/Bean}(클래스 {@code SQLDriver})의 {@code identifier/string},
 *     {@code name}, {@code driverClassName}.</li>
 *     <li>SWT는 {@code ~/.squirrel-sql}에서 두 파일을 찾았다. 여기는 사용자가 별칭 파일을 고르고, 같은 폴더의 드라이버 파일이 있으면
 *     함께 읽는다(DataGrip·DbVisualizer와 같다). 드라이버의 이름은 종류 이름 단서, 클래스는 드라이버 클래스 단서다. SWT는 드라이버
 *     파일이 없거나 별칭의 드라이버가 그 파일에 없으면 가져오지 않았지만, 여기서는 별칭의 JDBC URL로 드라이버를 고르고 못 고르면
 *     "알 수 없는 종류"로 보이므로 건너뛰지 않는다. SWT가 새 드라이버를 만들려고 바꾸던 드라이버 URL 견본과 라이브러리 경로는
 *     쓰지 않는다(알 수 없는 종류는 URL 방식 연결과 Generic 드라이버가 된다).</li>
 *     <li>SQuirreL은 별칭의 비밀번호를 평문으로 둔다. 있으면 가져온다({@link ForeignConnection#setPassword}, 가져올 때 OS 보안 저장소로).</li>
 *     <li>이름이 없는 별칭은 건너뛴다(연결 이름이 없다).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 409, docs/chromite/connection-transfer.md "SQuirreL SQL")
 */
public final class SquirrelConnectionReader implements ForeignConnectionReader {

    public static final String HOME_FOLDER = ".squirrel-sql"; //$NON-NLS-1$
    public static final String DRIVERS_FILE = "SQLDrivers.xml"; //$NON-NLS-1$

    private static final String ROOT_ELEMENT = "Beans"; //$NON-NLS-1$
    private static final String TAG_BEAN = "Bean"; //$NON-NLS-1$
    private static final String ATTR_CLASS = "Class"; //$NON-NLS-1$
    private static final String ALIAS_CLASS = "net.sourceforge.squirrel_sql.client.gui.db.SQLAlias"; //$NON-NLS-1$
    private static final String DRIVER_CLASS = "net.sourceforge.squirrel_sql.fw.sql.SQLDriver"; //$NON-NLS-1$

    @NotNull
    @Override
    public List<ForeignConnection> read(@NotNull Path file) throws DBException {
        Element root = parse(file).getDocumentElement();
        if (!ROOT_ELEMENT.equals(root.getTagName())) {
            throw new DBException("The file has no SQuirreL alias list");
        }
        Map<String, Element> drivers = readDrivers(file);
        List<ForeignConnection> result = new ArrayList<>();
        for (Element alias : XMLUtils.getChildElementList(root, TAG_BEAN)) {
            if (!ALIAS_CLASS.equals(alias.getAttribute(ATTR_CLASS))) {
                continue;
            }
            String name = body(alias, "name"); //$NON-NLS-1$
            if (name == null) {
                continue;
            }
            ForeignConnection connection = new ForeignConnection(name);
            Element driver = drivers.get(CommonUtils.notEmpty(identifier(alias, "driverIdentifier"))); //$NON-NLS-1$
            if (driver != null) {
                connection.setType(body(driver, "name")); //$NON-NLS-1$
                connection.setDriverClass(body(driver, "driverClassName")); //$NON-NLS-1$
            }
            connection.setUrl(body(alias, "url")); //$NON-NLS-1$
            connection.setUser(body(alias, "userName")); //$NON-NLS-1$
            // SQuirreL keeps the alias password as plain text
            connection.setPassword(CommonUtils.nullIfEmpty(XMLUtils.getChildElementBody(alias, "password"))); //$NON-NLS-1$
            result.add(connection);
        }
        return result;
    }

    @NotNull
    private static Document parse(@NotNull Path file) throws DBException {
        try {
            return XMLUtils.parseDocument(file);
        } catch (XMLException e) {
            throw new DBException("The SQuirreL file " + file.getFileName() + " cannot be parsed", e);
        }
    }

    /**
     * The drivers of {@code SQLDrivers.xml} next to the alias file, by identifier; empty when there is no such file.
     */
    @NotNull
    private static Map<String, Element> readDrivers(@NotNull Path file) throws DBException {
        Map<String, Element> result = new HashMap<>();
        Path folder = file.toAbsolutePath().getParent();
        Path driversFile = folder == null ? null : folder.resolve(DRIVERS_FILE);
        if (driversFile == null || !Files.isRegularFile(driversFile)) {
            return result;
        }
        for (Element driver : XMLUtils.getChildElementList(parse(driversFile).getDocumentElement(), TAG_BEAN)) {
            String id = identifier(driver, "identifier"); //$NON-NLS-1$
            if (DRIVER_CLASS.equals(driver.getAttribute(ATTR_CLASS)) && id != null) {
                result.put(id, driver);
            }
        }
        return result;
    }

    /**
     * The value of an identifier element ({@code <identifier><string>-6</string></identifier>}), or null.
     */
    @Nullable
    private static String identifier(@NotNull Element bean, @NotNull String child) {
        Element identifier = XMLUtils.getChildElement(bean, child);
        return identifier == null ? null : body(identifier, "string"); //$NON-NLS-1$
    }

    @Nullable
    private static String body(@NotNull Element element, @NotNull String child) {
        String body = XMLUtils.getChildElementBody(element, child);
        return body == null ? null : CommonUtils.nullIfEmpty(body.trim());
    }
}
