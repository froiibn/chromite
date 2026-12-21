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

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBDatabaseException;
import com.seizia.chromite.model.DBPNamedObject2;
import com.seizia.chromite.model.DBPSaveableObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.IPropertyValueTransformer;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.struct.DBSObject;

/**
 * CUBRID user (db_user).
 *
 * 설계: 새 사용자의 이름은 탐색기의 New User… 이름 대화상자가 넣는다({@link DBPNamedObject2}). CUBRID 서버는 사용자 이름을 늘
 * 대문자로 저장한다(따옴표가 있어도, 엔진의 au_make_user). 그래서 이름 속성이 {@link UserNameTransformer}를 선언해 입력한 이름을
 * 대문자로 넣고, 새 객체의 이름이 서버가 만든 사용자와 같다(지운 SWT 사용자 편집기도 관리자의 {@code NAME} 값을 대문자로 썼다).
 * 따옴표 없는 이름의 대소문자 규칙(CUBRID JDBC 드라이버는 소문자라고 알림)은 사용자 이름에 맞지 않는다.
 * {@link DBPSaveableObject}라서 만들기 명령이 문장을 실행한 뒤 새 사용자를 저장됨으로 바꾸고, 탐색기가 Delete를 준다. 실패한
 * 만들기는 명령이 반영하지 않아 저장되지 않은 채로 남는다.
 * 읽은 사용자의 그룹을 읽지 못하면 생성자가 {@link DBDatabaseException}으로 멈춘다. 그룹이 빈 사용자를 보이면 틀린 정보라서, 사용자
 * 목록 질의가 실패할 때와 같은 예외를 캐시가 넘기고 탐색기가 오류 대화상자로 서버의 오류를 보인다.
 *
 * 변경 이력:
 * - 2026-12-21 {@link DBPNamedObject2}, 이름 속성의 {@link UserNameTransformer}: 이름만 받는 New User…를 되살림(작업 681,
 *   docs/chromite/swing-create-objects.md "이름을 받지 못하는 종류")
 * - 2026-12-21 {@link DBPSaveableObject}: 만든 사용자가 폴더를 새로 고칠 때까지 저장되지 않은 객체로 남아 Delete가 없던 것을 고침
 *   (결함 682, docs/chromite/swing-create-objects.md "만든 뒤의 저장 상태")
 * - 2026-12-21 그룹 읽기 실패를 던짐: 만들기만 하고 던지지 않아 그룹이 없는 사용자로 보이던 것을 고침(결함 684,
 *   docs/chromite/model-fixes.md "CUBRID 사용자 그룹 읽기 실패")
 */
public class CubridPrivilage implements DBSObject, DBPNamedObject2, DBPSaveableObject
{
    private String name;
    private String description;
    private boolean persisted = false;
    private CubridDataSource container;
    private List<String> groups = new ArrayList<>();

    public CubridPrivilage(@NotNull CubridDataSource container, @NotNull String name, @Nullable JDBCResultSet dbResult)
        throws DBException {
        this.container = container;
        this.name = name;
        if (dbResult != null) {
            persisted = true;
            description = JDBCUtils.safeGetString(dbResult, "comment");
            String sql = "select t.groups.name from db_user join table(groups) as t(groups) where name = ?";
            sql = container.wrapShardQuery(sql);
            try (JDBCPreparedStatement dbStat = dbResult.getSession().prepareStatement(sql)) {
                dbStat.setString(1, name);
                try (JDBCResultSet result = dbStat.executeQuery()) {
                    while (result.next()) {
                        groups.add(JDBCUtils.safeGetString(result, "groups.name"));
                    }

                }
            } catch (SQLException e) {
                throw new DBDatabaseException(e, container);
            }
        }
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 1, valueTransformer = UserNameTransformer.class)
    public String getName() {
        return name;
    }

    @Override
    public void setName(@NotNull String name) {
        this.name = name;
    }


    @Override
    public boolean isPersisted() {
        return persisted;
    }

    @Override
    public void setPersisted(boolean persisted) {
        this.persisted = persisted;
    }

    @Nullable
    public List<String> getRoles() {
        return groups;
    }

    @Nullable
    @Property(viewable = true, order = 2)
    public String getGroups() {
        return String.join(", ", groups);
    }


    @Nullable
    @Override
    @Property(viewable = true, order = 3)
    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    @Override
    public CubridDataSource getParentObject() {
        return this.getDataSource();
    }

    @Override
    public CubridDataSource getDataSource() {
        return this.container;
    }

    /**
     * The value transformer of a user name: CUBRID stores user names in upper case, quoted or not, so a typed name is
     * stored in upper case (without the quotes it may have been typed with).
     */
    public static class UserNameTransformer implements IPropertyValueTransformer<DBSObject, String> {
        @Nullable
        @Override
        public String transform(@NotNull DBSObject object, @Nullable String value) {
            if (value == null) {
                return null;
            }
            String name = DBUtils.isQuotedIdentifier(object.getDataSource(), value)
                ? DBUtils.getUnQuotedIdentifier(object.getDataSource(), value)
                : value;
            return name.toUpperCase(Locale.ENGLISH);
        }
    }

}