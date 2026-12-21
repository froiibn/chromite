/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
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
package com.seizia.chromite.ext.mimer.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPNamedObject2;
import com.seizia.chromite.model.DBPSaveableObject;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.struct.DBSObject;

/**
 * A login authorization on a Mimer SQL user - a way to log in as that user other than by
 * password. Currently the only kind Mimer SQL supports is {@code OS_USER}: log in as the OS user
 * named here, no password needed. A user can have several authorizations, one row each. {@link
 * #getAuthorizationType} exists as a real column, not hardcoded display text, purely so a
 * future second authorization kind - Mimer SQL's own docs use the general term "authorization",
 * not "OS user", for this concept - needs no model change here, only a new value.
 * <p>
 * {@code INFORMATION_SCHEMA.EXT_IDENTS} has a separate row per {@code (IDENT_NAME, IDENT_LOGIN)}
 * pair, not one row per ident with a single login column - the same {@code IDENT_NAME} appears
 * once per OS-user authorization. {@link MimerDataSource.UserCache}'s own listing query accounts
 * for this to avoid showing a user with multiple authorizations as duplicate rows in the Users
 * folder.
 * <p>
 * 설계: 이름은 OS 사용자 이름이고 문장이 문자열 리터럴로 쓴다({@code ADD OS_USER '<이름>'}). 대소문자가 다르면 다른 OS 사용자일 수 있으므로
 * 이름 속성이 {@link MimerLiteralNameTransformer}를 선언해, 새 인증의 이름 대화상자가 입력한 그대로 둔다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 이름 속성에 {@link MimerLiteralNameTransformer}를 선언함. New Authorization…이 OS 사용자 이름을 대문자로
 *   바꾸던 것(결함 680, docs/chromite/swing-create-objects.md "식별자가 아닌 이름")
 *
 * @author Mimer Information Technology
 */
public class MimerUserAuthorization implements DBSObject, DBPNamedObject2, DBPSaveableObject {

    static final String TYPE_OS_USER = "OS_USER";

    private final MimerUser user;
    private String osUser;
    private String authorizationType;
    private boolean persisted;

    public MimerUserAuthorization(@NotNull MimerUser user, @NotNull JDBCResultSet dbResult) {
        this.user = user;
        this.osUser = JDBCUtils.safeGetString(dbResult, "IDENT_LOGIN");
        this.authorizationType = TYPE_OS_USER;
        this.persisted = true;
    }

    public MimerUserAuthorization(@NotNull MimerUser user, @NotNull String osUser) {
        this.user = user;
        this.osUser = osUser;
        this.authorizationType = TYPE_OS_USER;
        this.persisted = false;
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 1, valueTransformer = MimerLiteralNameTransformer.class)
    public String getName() {
        return osUser;
    }

    @Override
    public void setName(@NotNull String name) {
        this.osUser = name;
    }

    @NotNull
    @Property(viewable = true, order = 2)
    public String getAuthorizationType() {
        return authorizationType;
    }

    public void setAuthorizationType(@NotNull String authorizationType) {
        this.authorizationType = authorizationType;
    }

    @Nullable
    @Override
    public String getDescription() {
        return null;
    }

    @Override
    public boolean isPersisted() {
        return persisted;
    }

    @Override
    public void setPersisted(boolean persisted) {
        this.persisted = persisted;
    }

    @NotNull
    @Override
    public DBSObject getParentObject() {
        return user;
    }

    @NotNull
    @Override
    public MimerDataSource getDataSource() {
        return user.getDataSource();
    }

    @NotNull
    public MimerUser getUser() {
        return user;
    }

    /**
     * {@code ALTER IDENT "user" ADD OS_USER 'osUser'}.
     */
    @NotNull
    public String buildAddDDL() {
        String quotedUser = "\"" + user.getName().replace("\"", "\"\"") + "\"";
        return "ALTER IDENT " + quotedUser + " ADD " + authorizationType + " '" + osUser.replace("'", "''") + "'";
    }

    /**
     * {@code ALTER IDENT "user" DROP OS_USER 'osUser'}.
     */
    @NotNull
    public String buildDropDDL() {
        String quotedUser = "\"" + user.getName().replace("\"", "\"\"") + "\"";
        return "ALTER IDENT " + quotedUser + " DROP " + authorizationType + " '" + osUser.replace("'", "''") + "'";
    }
}
