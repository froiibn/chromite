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
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.oracle.model.source.OracleSourceObject;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPRefreshableObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectState;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;

/**
 * Java class
 *
 * 설계(Chromite): 새로 고침은 스키마의 Java 캐시({@link OracleSchema.JavaCache})가 자기 행을 다시 읽어 이 객체에 복사한다.
 * 서버에 없으면 null을 주어 노드가 빠진다. 지우고 다시 만든 클래스의 속성도 복사되도록 행에서 읽는 필드는 final이 아니다
 * (캐시의 복사는 final 필드를 건너뛴다).
 *
 * 원본 글({@link #getObjectDefinitionText})은 이 클래스를 만든 {@code JAVA SOURCE}의 글이다. 그 이름은 {@code ALL_JAVA_CLASSES.SOURCE}다
 * (클래스 이름과 다를 수 있다: {@code CREATE JAVA SOURCE NAMED "Src" AS public class C}). 원본 보기에 줄이 없으면 카탈로그로 가른다: 클래스가
 * 있고 그 {@code SOURCE}라는 {@code JAVA SOURCE}가 없으면 클래스 파일에서 올린 클래스라 원본이 정말 없다(그 답을 둔다). 클래스가 없거나
 * 원본이 있는데 줄을 읽지 못했으면 오류를 올리고 아무것도 두지 않아, 다음 읽기가 서버에서 다시 읽는다.
 *
 * 변경 이력:
 * - 2026-12-20 새로 고침이 캐시로 자기 행을 다시 읽음, 지워졌으면 null (결함 515, docs/chromite/navigator-refresh-dropped-object.md)
 * - 2026-12-20 원본을 {@code SOURCE} 열의 이름으로 읽음(클래스 이름으로 찾아 이름이 다른 원본을 "없음"으로 보였다). 원본 줄이 없을 때
 *   "원본 없음" 주석을 늘 원본으로 두지 않고 카탈로그로 가름: 지운 클래스·원본도 새로 고치기 전까지 그 주석이었고 다시 만든 뒤에도 남았다
 *   (결함 537, docs/chromite/table-ddl-read-errors.md "Oracle 개체의 정의")
 * - 2026-12-30 Chromite: 원본이 없다는 주석은 이름에 줄바꿈이 있어도 한 줄 (작업 1324,
 *   docs/chromite/script-comments.md)
 */
public class OracleJavaClass extends OracleSchemaObject implements OracleSourceObject, DBPRefreshableObject {

    private boolean isInner;
    private boolean isAbstract;
    private boolean isFinal;
    private boolean isStatic;
    private boolean isDebug;
    private String sourceName;
    private String superClass;

    private String sourceCode;

    public enum Accessibility {
        PUBLIC,
        PRIVATE,
        PROTECTED
    }

    private boolean isInterface;
    private Accessibility accessibility;

    protected OracleJavaClass(OracleSchema schema, ResultSet dbResult)
    {
        super(schema, JDBCUtils.safeGetString(dbResult, "NAME"), true);
        this.isInterface = "INTERFACE".equals(JDBCUtils.safeGetString(dbResult, "KIND"));
        this.accessibility = CommonUtils.valueOf(Accessibility.class, JDBCUtils.safeGetString(dbResult, "ACCESSIBILITY"));

        this.isInner = JDBCUtils.safeGetBoolean(dbResult, "IS_INNER", OracleConstants.YES);
        this.isAbstract = JDBCUtils.safeGetBoolean(dbResult, "IS_ABSTRACT", OracleConstants.YES);
        this.isFinal = JDBCUtils.safeGetBoolean(dbResult, "IS_FINAL", OracleConstants.YES);
        this.isStatic = JDBCUtils.safeGetBoolean(dbResult, "IS_STATIC", OracleConstants.YES);
        this.isDebug = JDBCUtils.safeGetBoolean(dbResult, "IS_DEBUG", OracleConstants.YES);
        this.sourceName = JDBCUtils.safeGetString(dbResult, "SOURCE");
        this.superClass = JDBCUtils.safeGetString(dbResult, "SUPER");
    }

    @Property(viewable = true, order = 2)
    public Accessibility getAccessibility()
    {
        return accessibility;
    }

    @Property(viewable = true, order = 3)
    public boolean isInterface()
    {
        return isInterface;
    }

    @Property(viewable = false, order = 10)
    public boolean isInner() {
        return isInner;
    }

    @Property(viewable = true, order = 11)
    public boolean isAbstract() {
        return isAbstract;
    }

    @Property(viewable = true, order = 12)
    public boolean isFinal() {
        return isFinal;
    }

    @Property(viewable = true, order = 13)
    public boolean isStatic() {
        return isStatic;
    }

    @Property(viewable = false, order = 14)
    public boolean isDebug() {
        return isDebug;
    }

    @Property(viewable = true, order = 15)
    public String getSuperClass() {
        return superClass;
    }

    @Override
    public OracleSourceType getSourceType() {
        return OracleSourceType.JAVA_SOURCE;
    }

    public String getSourceName() {
        return sourceName;
    }

    @Override
    public DBEPersistAction[] getCompileActions(DBRProgressMonitor monitor) {
        return new DBEPersistAction[] {
            new OracleObjectPersistAction(
                OracleObjectType.JAVA_CLASS,
                "Compile Java class",
                "ALTER JAVA CLASS " + getFullyQualifiedName(DBPEvaluationContext.DDL) + " COMPILE"
            )};
    }

    @NotNull
    @Override
    public DBSObjectState getObjectState() {
        return DBSObjectState.NORMAL;
    }

    @Override
    public void refreshObjectState(@NotNull DBRProgressMonitor monitor) throws DBCException {

    }

    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        if (sourceCode != null) {
            return sourceCode;
        }
        if (CommonUtils.isEmpty(sourceName)) {
            return "-- Source unavailable for " + CommonUtils.getSingleLineString(getName());
        }
        String source = OracleUtils.getSource(monitor, this, false, false);
        if (CommonUtils.isEmpty(source)) {
            checkNoSource(monitor);
            source = "-- No source code found for Java class " + CommonUtils.getSingleLineString(getName());
        }
        sourceCode = source;
        return sourceCode;
    }

    /**
     * Returns when the catalog says the class really has no source: it exists and no JAVA SOURCE has the name of its
     * SOURCE column (a class loaded from a class file). Throws when the class is gone, or its source exists and was not read.
     */
    private void checkNoSource(@NotNull DBRProgressMonitor monitor) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Check the source of Java class " + getName())) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT c.SOURCE, (SELECT COUNT(*) FROM " + OracleUtils.getAdminAllViewPrefix(monitor, getDataSource(), "OBJECTS") + " o " +
                    "WHERE o.OWNER = c.OWNER AND o.OBJECT_NAME = c.SOURCE AND o.OBJECT_TYPE = 'JAVA SOURCE') " +
                    "FROM " + OracleUtils.getAdminAllViewPrefix(monitor, getDataSource(), "JAVA_CLASSES") + " c WHERE c.OWNER = ? AND c.NAME = ?")) {
                dbStat.setString(1, getSchema().getName());
                dbStat.setString(2, getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (!dbResult.next()) {
                        throw new DBException("Java class " + getFullyQualifiedName(DBPEvaluationContext.DDL) + " not found");
                    }
                    if (dbResult.getInt(2) > 0) {
                        throw new DBException("Source " + dbResult.getString(1) + " of Java class " +
                            getFullyQualifiedName(DBPEvaluationContext.DDL) + " not found");
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, getDataSource());
        }
    }

    @Override
    public void setObjectDefinitionText(String source) {
        this.sourceCode = source;
    }

    @Nullable
    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        sourceCode = null;
        return getSchema().javaCache.refreshObject(monitor, getSchema(), this);
    }

}
