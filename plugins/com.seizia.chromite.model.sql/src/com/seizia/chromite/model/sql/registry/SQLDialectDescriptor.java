/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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

package com.seizia.chromite.model.sql.registry;

import org.eclipse.core.runtime.IConfigurationElement;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPImage;
import com.seizia.chromite.model.data.DBDInsertReplaceMethod;
import com.seizia.chromite.model.impl.AbstractContextDescriptor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLDialectInsertReplaceMethod;
import com.seizia.chromite.model.sql.SQLDialectMetadata;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.util.*;

/**
 * SQLDialectDescriptor
 *
 * 설계: 방언 확장의 {@code property} 중 이름이 정해진 것(키워드 목록, {@code insertMethods})은 필드로 읽고, 나머지는
 * {@link #getProperty}로 묻는다. 그 나머지 속성은 부모 방언의 값을 물려받는다(하위 방언이 부모 방언 클래스를 확장하듯):
 * MySQL 방언의 {@code mergeStatement=false}가 하위 방언 TiDB에도 맞는다.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: {@link #getProperty}가 자기 값이 없으면 부모 방언의 값을 돌려줌. 생성기 확장점의 조건이 방언의
 *   {@code mergeStatement} 속성으로 MERGE 생성기를 가린다(결함 498, docs/chromite/swing-explorer-object-actions.md)
 */
public class SQLDialectDescriptor extends AbstractContextDescriptor implements SQLDialectMetadata {

    public static final String EXTENSION_ID = "com.seizia.chromite.sqlDialect"; //$NON-NLS-1$

    private static final Log log = Log.getLog(SQLDialectDescriptor.class);

    private final String id;
    private final String label;
    private final String description;
    private final ObjectType implClass;
    private final DBPImage icon;
    private final boolean isAbstract;
    private final boolean isHidden;
    private SQLDialectDescriptor parentDialect;
    private List<SQLDialectDescriptor> subDialects = null;

    private Map<String, Object> properties;

    private List<String> keywords;
    private List<String> ddlKeywords;
    private List<String> dmlKeywords;
    private List<String> execKeywords;
    private List<String> txnKeywords;
    private List<String> types;
    private List<String> functions;

    private List<String> insertMethodNames;
    private DBDInsertReplaceMethod[] insertReplaceMethods;
    private List<SQLDialectInsertReplaceMethod> insertMethodDescriptors;

    SQLDialectDescriptor(IConfigurationElement config) {
        super(config);
        this.id = config.getAttribute("id");
        this.label = config.getAttribute("label");
        this.description = config.getAttribute("description");
        this.implClass = new ObjectType(config.getAttribute("class"));
        this.icon = iconToImage(config.getAttribute("icon"));

        this.isAbstract = CommonUtils.getBoolean(config.getAttribute("abstract"));
        this.isHidden = CommonUtils.getBoolean(config.getAttribute("hidden"));

        for (IConfigurationElement propElement : config.getChildren("property")) {
            String propName = propElement.getAttribute("name");
            String propValue = propElement.getAttribute("value");
            if (propName == null || CommonUtils.isEmpty(propValue)) {
                continue;
            }
            switch (propName) {
                case "keywords" -> this.keywords = loadList(propValue);
                case "ddlKeywords" -> this.ddlKeywords = loadList(propValue);
                case "dmlKeywords" -> this.dmlKeywords = loadList(propValue);
                case "execKeywords" -> this.execKeywords = loadList(propValue);
                case "txnKeywords" -> this.txnKeywords = loadList(propValue);
                case "types" -> this.types = loadList(propValue);
                case "functions" -> this.functions = loadList(propValue);
                case "insertMethods" -> insertMethodNames = loadList(propValue);
                default -> {
                    if (properties == null) {
                        properties = new LinkedHashMap<>();
                    }
                    this.properties.put(propName, propValue);
                }
            }
        }
    }

    private List<String> loadList(String str) {
        List<String> list = Arrays.asList(str.split(","));
        for (int i = 0; i < list.size(); i++) {
            list.set(i, list.get(i).toUpperCase(Locale.ENGLISH));
        }
        return list;
    }

    @Override
    public String getId() {
        return id;
    }

    @Override
    public String getLabel() {
        return label;
    }

    @Override
    public String getDescription() {
        return description;
    }

    @Override
    public DBPImage getIcon() {
        return icon;
    }

    @Override
    public boolean isAbstract() {
        return isAbstract;
    }

    @Override
    public boolean isHidden() {
        return isHidden;
    }

    @Override
    @NotNull
    public SQLDialect createInstance() throws DBException {
        return implClass.createInstance(SQLDialect.class);
    }

    @Override
    @NotNull
    public List<String> getReservedWords() {
        return CommonUtils.safeList(keywords);
    }

    @Override
    @NotNull
    public List<String> getDataTypes() {
        return CommonUtils.safeList(types);
    }

    @Override
    @NotNull
    public List<String> getFunctions() {
        return CommonUtils.safeList(functions);
    }

    @Override
    @NotNull
    public List<String> getDDLKeywords() {
        return CommonUtils.safeList(ddlKeywords);
    }

    @NotNull
    @Override
    public List<String> getDMLKeywords() {
        return CommonUtils.safeList(dmlKeywords);
    }

    @NotNull
    @Override
    public List<String> getExecuteKeywords() {
        return CommonUtils.safeList(execKeywords);
    }

    @Override
    @NotNull
    public List<String> getTransactionKeywords() {
        return CommonUtils.safeList(txnKeywords);
    }

    @Override
    @NotNull
    public String getScriptDelimiter() {
        return ";";
    }

    /**
     * A property of the dialect's extension that has no field of its own, else the parent dialect's.
     */
    @Override
    public Object getProperty(String name) {
        Object value = properties == null ? null : properties.get(name);
        if (value == null && parentDialect != null) {
            return parentDialect.getProperty(name);
        }
        return value;
    }

    @Nullable
    @Override
    public SQLDialectMetadata getParentDialect() {
        return parentDialect;
    }

    void setParentDialect(SQLDialectDescriptor parentDialect) {
        this.parentDialect = parentDialect;

        List<SQLDialectDescriptor> psd = parentDialect.subDialects;
        if (psd == null) {
            psd = new ArrayList<>();
            parentDialect.subDialects = psd;
        }
        psd.add(this);
    }

    @NotNull
    @Override
    public List<SQLDialectMetadata> getSubDialects(boolean addNested) {
        if (subDialects == null) {
            return Collections.emptyList();
        }
        List<SQLDialectMetadata> subs = new ArrayList<>();
        for (SQLDialectDescriptor sd : subDialects) {
            if (sd.isHidden) {
                subs.addAll(sd.getSubDialects(false));
            } else {
                subs.add(sd);
            }
        }
        return subs;
    }

    @Override
    public DBDInsertReplaceMethod[] getSupportedInsertReplaceMethods() {
        getSupportedInsertReplaceMethodsDescriptors();
        if (!ArrayUtils.isEmpty(insertReplaceMethods)) {
            return insertReplaceMethods;
        }
        return new DBDInsertReplaceMethod[0];
    }

    public List<SQLDialectInsertReplaceMethod> getSupportedInsertReplaceMethodsDescriptors() {
        if (insertReplaceMethods == null && !CommonUtils.isEmpty(insertMethodNames)) {
            try {
                insertMethodDescriptors = new ArrayList<>();
                List<DBDInsertReplaceMethod> methodsList = new ArrayList<>();
                for (String insertMethodId : insertMethodNames) {
                    SQLDialectInsertReplaceMethod method = DBWorkbench.getPlatform().getSQLDialectRegistry().getInsertReplaceMethod(insertMethodId);
                    insertMethodDescriptors.add(method);
                    methodsList.add(method.createInsertMethod());
                }
                insertReplaceMethods = methodsList.toArray(new DBDInsertReplaceMethod[0]);
            } catch (DBException e) {
                log.debug("Can't get SQL insert replace methods");
            }
        }

        return insertMethodDescriptors != null ? new ArrayList<>(insertMethodDescriptors) : new ArrayList<>();
    }

    @Override
    public String toString() {
        return label + " (" + id + ")";
    }
}
