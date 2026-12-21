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
package com.seizia.chromite.ext.cubrid.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.cubrid.CubridConstants;
import com.seizia.chromite.model.DBPNamedObject2;
import com.seizia.chromite.model.DBPSaveableObject;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.struct.DBSObject;

/**
 * CUBRID server (db_server, CREATE SERVER).
 *
 * 설계: {@link DBPSaveableObject}라서 만들기 명령이 문장을 실행한 뒤 새 서버를 저장됨으로 바꾸고, 탐색기가 Delete와 Rename을 준다.
 * 실패한 만들기는 명령이 반영하지 않아 저장되지 않은 채로 남는다.
 *
 * 변경 이력:
 * - 2026-12-21 {@link DBPSaveableObject}: 만든 서버가 폴더를 새로 고칠 때까지 저장되지 않은 객체로 남아 Delete·Rename이 없던 것을 고침
 *   (결함 682, docs/chromite/swing-create-objects.md "만든 뒤의 저장 상태")
 */
public class CubridServer implements DBSObject, DBPNamedObject2, DBPSaveableObject {
    private String name;
    private String host;
    private String port;
    private String dbName;
    private String userName;
    private String password;
    private String properties;
    private CubridUser owner;
    private String description;
    private CubridDataSource container;
    private boolean persisted;

    public CubridServer(@NotNull CubridDataSource container, @NotNull JDBCResultSet dbResult) {
        this.container = container;
        this.name = JDBCUtils.safeGetString(dbResult, "link_name");
        this.host = JDBCUtils.safeGetString(dbResult, "host");
        this.port = JDBCUtils.safeGetString(dbResult, "port");
        this.dbName = JDBCUtils.safeGetString(dbResult, "db_name");
        this.userName = JDBCUtils.safeGetString(dbResult, "user_name");
        this.properties = JDBCUtils.safeGetString(dbResult, "properties");
        this.owner = (CubridUser) container.getSchema(JDBCUtils.safeGetString(dbResult, "owner"));
        this.description = JDBCUtils.safeGetString(dbResult, CubridConstants.COMMENT);
        this.persisted = true;
    }

    public CubridServer(@NotNull CubridDataSource container, String name) {
        this.container = container;
        this.name = name;
        this.host = CubridConstants.DEFAULT_HOST;
        this.port = CubridConstants.DEFAULT_PORT;
        this.owner = (CubridUser) container.getSchema(getDataSource().getContainer().getConnectionConfiguration().getUserName().toUpperCase());
        this.persisted = false;
    }

    @NotNull
    @Property(viewable = true, editable = true, updatable = true, order = 1)
    public String getName() {
        return name;
    }

    public void setName(@NotNull String name) {
        this.name = name;
    }

    @NotNull
    @Property(viewable = true, order = 10)
    public CubridUser getOwner() {
        return owner;
    }

    @NotNull
    @Property(viewable = true, editable = true, updatable = true, order = 20)
    public String getHost() {
        return host;
    }

    public void setHost(@NotNull String host) {
        this.host = host;
    }

    @NotNull
    @Property(viewable = true, editable = true, updatable = true, order = 30)
    public String getPort() {
        return port;
    }

    public void setPort(@NotNull String port) {
        this.port = port;
    }

    @NotNull
    @Property(viewable = true, editable = true, updatable = true, order = 40)
    public String getDbName() {
        return dbName;
    }

    public void setDbName(@NotNull String dbName) {
        this.dbName = dbName;
    }

    @NotNull
    @Property(viewable = true, editable = true, updatable = true, order = 50)
    public String getUserName() {
        return userName;
    }

    public void setUserName(@NotNull String userName) {
        this.userName = userName;
    }

    @Nullable
    @Property(viewable = true, password = true, editable = true, updatable = true, order = 60)
    public String getPassword() {
        return password;
    }

    public void setPassword(@Nullable String password) {
        this.password = password;
    }

    @Nullable
    @Property(viewable = true, editable = true, updatable = true, order = 70)
    public String getProperties() {
        return properties;
    }

    public void setProperties(@Nullable String properties) {
        this.properties = properties;
    }

    @Nullable
    @Override
    @Property(viewable = true, editable = true, updatable = true, length = PropertyLength.MULTILINE, order = 80)
    public String getDescription() {
        return description;
    }

    public void setDescription(@Nullable String description) {
        this.description = description;
    }

    @NotNull
    @Override
    public boolean isPersisted() {
        return persisted;
    }

    @Override
    public void setPersisted(boolean persisted) {
        this.persisted = persisted;
    }

    @Override
    public DBSObject getParentObject() {
        return container;
    }

    @Override
    public CubridDataSource getDataSource() {
        return container;
    }

}
