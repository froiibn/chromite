/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.ext.oracle.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.oracle.internal.OracleMessages;
import com.seizia.chromite.model.DBPRefreshableObject;
import com.seizia.chromite.model.DBPSaveableObject;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.access.DBAUser;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.*;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectLazy;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * OracleUser
 *
 * 설계(Chromite): 사용자 DDL({@link #getObjectDefinitionText})은 {@code DBMS_METADATA}의 {@code CREATE USER}와 종류별 권한이다.
 * {@code CREATE USER}를 받지 못하면 그것 없이 권한만 쓰지 않고 오류를 올린다. 권한 한 종류를 읽지 못하면 그 자리에 한 줄 주석을 쓰고
 * 나머지를 이어 쓴다(테이블 DDL의 읽지 못한 부분과 같은 규칙). 테이블스페이스 할당량의 PL/SQL 블록은 자기 {@code END;}로 끝낸다:
 * 메타 세션에 {@code SQLTERMINATOR}가 켜져 있으면(테이블 DDL을 읽은 뒤) {@code DBMS_METADATA}가 그 뒤에 {@code /} 줄을 붙이는데, 그 줄을 두면
 * 글 끝의 구분자와 이어져 {@code /;}(ORA-00900)가 되고, 같은 사용자의 DDL이 세션이 앞서 읽은 것에 따라 달라진다.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 사용자 DDL이 서버의 DDL을 이을 때 방언을 넘김({@link OracleUtils#addDDLLine}): 글 끝의 {@code ;}를 한 규칙으로
 *   (결함 519, docs/chromite/table-ddl-read-errors.md "끝의 구분자")
 * - 2026-12-20 Chromite: {@code CREATE USER}가 없으면 오류, 읽지 못한 권한은 말없이 빠지지 않고 한 줄 주석 (결함 544,
 *   docs/chromite/table-ddl-read-errors.md "Oracle 원본과 의존 DDL")
 * - 2026-12-20 Chromite: 할당량 블록 끝의 {@code /} 줄을 뺌. 사용자 DDL이 {@code /;}로 끝났다 (결함 546,
 *   docs/chromite/table-ddl-read-errors.md "Oracle 사용자 DDL의 끝")
 * - 2026-12-30 Chromite: 주석으로 쓰는 DROP 문은 이름의 줄마다 주석 기호를 붙임 (작업 1324,
 *   docs/chromite/script-comments.md)
 */
public class OracleUser extends OracleGrantee implements DBAUser, DBSObjectLazy<OracleDataSource>, DBPSaveableObject, DBPRefreshableObject,
    DBPScriptObject {
    private static final Log log = Log.getLog(OracleUser.class);
    // A "/" line at the end of the text: the SQL*Plus terminator of a PL/SQL block
    private static final Pattern BLOCK_TERMINATOR_LINE = Pattern.compile("\\s*\\n\\s*/$");

    private long id;
    private String name;
    private String externalName;
    private String status;
    private boolean isLocked;
    private Timestamp createDate;
    private Timestamp lockDate;
    private Timestamp expiryDate;
    private Object defaultTablespace;
    private Object tempTablespace;
    private Object profile;
    private String consumerGroup;
    protected transient String password;
    protected transient String confirmPassword;
    private boolean persisted;

    public OracleUser(OracleDataSource dataSource) {
        super(dataSource);
    }

    public OracleUser(OracleDataSource dataSource, ResultSet resultSet) {
        super(dataSource);
        if (resultSet != null) {
            this.id = JDBCUtils.safeGetLong(resultSet, "USER_ID");
            this.name = JDBCUtils.safeGetString(resultSet, "USERNAME");
            this.externalName = JDBCUtils.safeGetString(resultSet, "EXTERNAL_NAME");
            this.status = JDBCUtils.safeGetString(resultSet, "ACCOUNT_STATUS");
            this.isLocked = status != null && status.contains("LOCKED");

            this.createDate = JDBCUtils.safeGetTimestamp(resultSet, "CREATED");
            this.lockDate = JDBCUtils.safeGetTimestamp(resultSet, "LOCK_DATE");
            this.expiryDate = JDBCUtils.safeGetTimestamp(resultSet, "EXPIRY_DATE");
            this.defaultTablespace = JDBCUtils.safeGetString(resultSet, "DEFAULT_TABLESPACE");
            this.tempTablespace = JDBCUtils.safeGetString(resultSet, "TEMPORARY_TABLESPACE");

            this.profile = JDBCUtils.safeGetString(resultSet, "PROFILE");
            this.consumerGroup = JDBCUtils.safeGetString(resultSet, "INITIAL_RSRC_CONSUMER_GROUP");
            this.persisted = true;
        } else {
            this.persisted = false;
        }
    }

    @Property(order = 1)
    public long getId() {
        return id;
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 2)
    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    @Property(order = 3, visibleIf = OracleUserPropertyValidator.class)
    public String getExternalName() {
        return externalName;
    }

    @Property(viewable = true, order = 4, visibleIf = OracleUserPropertyValidator.class)
    public String getStatus() {
        return status;
    }

    @Property(viewable = true, order = 5)
    public Timestamp getCreateDate() {
        return createDate;
    }

    @Property(order = 6, visibleIf = OracleUserPropertyValidator.class)
    public Timestamp getLockDate() {
        return lockDate;
    }

    @Property(order = 7, visibleIf = OracleUserPropertyValidator.class)
    public Timestamp getExpiryDate() {
        return expiryDate;
    }

    @Property(order = 8, visibleIf = OracleUserPropertyValidator.class)
    @LazyProperty(cacheValidator = OracleTablespace.TablespaceReferenceValidator.class)
    public Object getDefaultTablespace(DBRProgressMonitor monitor) throws DBException {
        return OracleTablespace.resolveTablespaceReference(monitor, this, "defaultTablespace");
    }

    @Property(order = 9, visibleIf = OracleUserPropertyValidator.class)
    @LazyProperty(cacheValidator = OracleTablespace.TablespaceReferenceValidator.class)
    public Object getTempTablespace(DBRProgressMonitor monitor) throws DBException {
        return OracleTablespace.resolveTablespaceReference(monitor, this, "tempTablespace");
    }

    @Nullable
    @Override
    public Object getLazyReference(Object propertyId) {
        if ("defaultTablespace".equals(propertyId)) {
            return defaultTablespace;
        } else if ("tempTablespace".equals(propertyId)) {
            return tempTablespace;
        } else if ("profile".equals(propertyId)) {
            return profile;
        } else {
            return null;
        }
    }

    @Property(order = 10, visibleIf = OracleUserPropertyValidator.class)
    @LazyProperty(cacheValidator = ProfileReferenceValidator.class)
    public Object getProfile(DBRProgressMonitor monitor) throws DBException {
        return OracleUtils.resolveLazyReference(monitor, getDataSource(), getDataSource().profileCache, this, "profile");
    }

    @Property(order = 11, visibleIf = OracleUserPropertyValidator.class)
    public String getConsumerGroup() {
        return consumerGroup;
    }

    /**
     * Passwords are never read from database. It is used to create/alter schema/user
     *
     * @return password or null
     */
    @Property(visibleIf = OracleUserModifyValueValidator.class, editable = true, updatable = true, order = 12, password = true)
    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    @Property(visibleIf = OracleUserModifyValueValidator.class, editable = true, updatable = true, order = 13, password = true)
    public String getConfirmPassword() {
        return confirmPassword;
    }

    public void setConfirmPassword(String confirmPassword) {
        this.confirmPassword = confirmPassword;
    }

    @Property(visibleIf = OracleUserLockedValueValidator.class, editable = true, updatable = true, order = 14)
    public boolean isLocked() {
        return isLocked;
    }

    public void setLocked(boolean locked) {
        isLocked = locked;
    }

    @Property(visibleIf = OracleUserPropertyHiddenValidator.class, order = 15, info = true)
    public String getInfoLabel() {
        return OracleMessages.edit_oracle_user_disabled_fields_info_label;
    }

    @Override
    @Association
    public Collection<OraclePrivRole> getRolePrivs(DBRProgressMonitor monitor) throws DBException {
        return rolePrivCache.getAllObjects(monitor, this);
    }

    @Nullable
    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        return super.refreshObject(monitor);
    }

    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        StringBuilder sql = new StringBuilder();
        sql.append(SQLUtils.toCommentLines(getDataSource(), "DROP USER " + DBUtils.getQuotedIdentifier(this) + ";")).append("\n\n");

        try (JDBCSession session = DBUtils.openMetaSession(
            monitor,
            this,
            "Load definition for USER '" + this.name + "'"
        )) {
            String userDDL = OracleUtils.fetchDDL(session, "USER", this.getName());
            if (CommonUtils.isEmpty(userDDL)) {
                throw new DBException("User " + DBUtils.getQuotedIdentifier(this) + " definition not found");
            }
            SQLDialect sqlDialect = getDataSource().getSQLDialect();
            OracleUtils.addDDLLine(sql, userDDL, sqlDialect);

            if (getDataSource().isAtLeastV10()) {
                addGrantedDDL(sql, session, sqlDialect, OracleUtils.DBMSMetaGrantedObjectType.SYSTEM_GRANT, true);
                addGrantedDDL(sql, session, sqlDialect, OracleUtils.DBMSMetaGrantedObjectType.ROLE_GRANT, true);
                addGrantedDDL(sql, session, sqlDialect, OracleUtils.DBMSMetaGrantedObjectType.OBJECT_GRANT, true);
                // PL/SQL-block
                addGrantedDDL(sql, session, sqlDialect, OracleUtils.DBMSMetaGrantedObjectType.TABLESPACE_QUOTA, false);

                appendDefaultRolesDDL(monitor, sql);
            }
        } catch (SQLException e) {
            throw new DBException("Failed of getting Oracle user definition", e);
        }

        return sql.toString();
    }

    /**
     * Appends the user's grants of one type: one statement per line, or one block (the tablespace quotas). Grants that can't
     * be read are a one-line comment in their place, added as a line of its own: the statement-per-line form would put the
     * delimiter into the comment.
     */
    private void addGrantedDDL(
        @NotNull StringBuilder sql,
        @NotNull JDBCSession session,
        @NotNull SQLDialect dialect,
        @NotNull OracleUtils.DBMSMetaGrantedObjectType type,
        boolean statementPerLine
    ) {
        String ddl;
        try {
            ddl = OracleUtils.invokeDBMSMetadataGetGrantedDDL(session, this, type);
        } catch (DBException e) {
            log.debug("Can't read " + type.getPart() + " of user " + getName(), e);
            OracleUtils.addDDLLine(sql, OracleUtils.makeReadErrorComment(getDataSource(), type.getPart(), e), dialect);
            return;
        }
        if (statementPerLine) {
            SQLUtils.addMultiStatementDDL(dialect, sql, ddl);
        } else {
            // The block ends with its END;. The SQL*Plus "/" line DBMS_METADATA adds after it when the meta session has
            // SQLTERMINATOR on (a table's DDL turns it on, OracleUtils.getDDL) is left out: the delimiter written after the
            // text made it "/;" (ORA-00900), and the DDL differed with what the session had read before
            OracleUtils.addDDLLine(sql, BLOCK_TERMINATOR_LINE.matcher(ddl).replaceFirst(""), dialect);
        }
    }

    public static class ProfileReferenceValidator implements IPropertyCacheValidator<OracleUser> {
        @Override
        public boolean isPropertyCached(@NotNull OracleUser object, @NotNull Object propertyId) {
            return
                object.getLazyReference(propertyId) instanceof OracleUserProfile ||
                    object.getLazyReference(propertyId) == null ||
                    object.getDataSource().profileCache.isFullyCached();
        }
    }

    @Override
    public boolean isPersisted() {
        return persisted;
    }

    @Override
    public void setPersisted(boolean persisted) {
        this.persisted = persisted;
    }

    public static class OracleUserModifyValueValidator implements IPropertyValueValidator<OracleUser, Object> {
        @Override
        public boolean isValidValue(@NotNull OracleUser object, @Nullable Object value) throws IllegalArgumentException {
            return object.getDataSource().supportsUserEdit();
        }
    }

    public static class OracleUserLockedValueValidator implements IPropertyValueValidator<OracleUser, Object> {
        @Override
        public boolean isValidValue(@NotNull OracleUser object, @Nullable Object value) throws IllegalArgumentException {
            return object.getDataSource().supportsUserEdit() && CommonUtils.toBoolean(object.getDataSource().getContainer().getConnectionConfiguration()
                .getProviderProperty(OracleConstants.PROP_ALWAYS_USE_DBA_VIEWS));
        }
    }

    public static class OracleUserPropertyValidator implements IPropertyValueValidator<OracleUser, Object> {
        @Override
        public boolean isValidValue(@NotNull OracleUser object, @Nullable Object value) throws IllegalArgumentException {
            return CommonUtils.toBoolean(object.getDataSource().getContainer().getConnectionConfiguration()
                .getProviderProperty(OracleConstants.PROP_ALWAYS_USE_DBA_VIEWS));
        }
    }

    public static class OracleUserPropertyHiddenValidator implements IPropertyValueValidator<OracleUser, Object> {
        @Override
        public boolean isValidValue(@NotNull OracleUser object, @Nullable Object value) throws IllegalArgumentException {
            return !CommonUtils.toBoolean(object.getDataSource().getContainer().getConnectionConfiguration()
                .getProviderProperty(OracleConstants.PROP_ALWAYS_USE_DBA_VIEWS));
        }
    }

    private void appendDefaultRolesDDL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull StringBuilder sql
    ) throws DBException {
        Collection<OraclePrivRole> rolePrivs = getRolePrivs(monitor);
        List<String> defaultRoles = new ArrayList<>();

        for (OraclePrivRole rolePriv : rolePrivs) {
            if (rolePriv.isDefaultRole()) {
                Object role = rolePriv.getRole(monitor);
                if (role instanceof OracleRole oracleRole) {
                    defaultRoles.add(oracleRole.getName());
                }
            }
        }

        if (defaultRoles.isEmpty()) {
            return;
        }

        sql.append("\nALTER USER ")
            .append(DBUtils.getQuotedIdentifier(getDataSource(), getName()))
            .append(" DEFAULT ROLE ");

        for (int i = 0; i < defaultRoles.size(); i++) {
            if (i > 0) {
                sql.append(", ");
            }
            sql.append(DBUtils.getQuotedIdentifier(getDataSource(), defaultRoles.get(i)));
        }

        sql.append(";\n");
    }

}
