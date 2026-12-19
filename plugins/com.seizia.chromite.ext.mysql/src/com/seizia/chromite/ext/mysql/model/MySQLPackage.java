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
package com.seizia.chromite.ext.mysql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.model.struct.rdb.DBSPackage;
import com.seizia.chromite.model.struct.rdb.DBSProcedureContainer;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * A MariaDB package ({@code CREATE PACKAGE} / {@code CREATE PACKAGE BODY}).
 *
 * 설계: 패키지의 정의 글({@link #getObjectDefinitionText})은 명세와 본문을 함께 담은, 그대로 실행되는 스크립트다. DDL 보기·CREATE 대상·
 * 복사의 DDL은 이 글 하나로 만들어진다(DDL 생성기는 {@code DBPScriptObjectExt}의 둘째 글을 {@code ;}로 이어 붙이는데, 패키지 본문은
 * 그렇게 이으면 실행되지 않는다). 서버가 주는 글({@code SHOW CREATE PACKAGE [BODY]})은 만들 때의 {@code sql_mode}에서만 맞는 문법이라
 * (Oracle 모드는 PL/SQL 문법과 {@code ANSI_QUOTES}), mysqldump처럼 그 모드로 바꿨다가 돌려놓는 문장 사이에 둔다. 문장의
 * {@code sql_mode}만 바꾸는 {@code SET STATEMENT … FOR}는 쓸 수 없다: 서버가 문장을 바꾸기 전 모드로 구문 분석한다(1064).
 * 저장해 둔 모드는 돌려놓을 때 비운다({@link #SQL_MODE_SAVE}·{@link #SQL_MODE_RESTORE}): 가운데 문장이 실패해 스크립트가 멈춘 세션에서
 * 다시 실행해도 처음 모드로 돌아간다. 본문에 {@code ;}가 있어 {@code DELIMITER $$} 줄 사이에 둔다(쿼리 창과 mysql 클라이언트가 처리).
 * 이름은 데이터베이스를 붙여 쓴다({@link #qualifyCreateStatement}, 프로시저의 {@code MySQLProcedure#getDeclaration}과 같음).
 * 패키지 안의 프로시저·함수는 MariaDB 카탈로그에 없다({@code information_schema.ROUTINES}·{@code mysql.proc}에는 {@code PACKAGE}와
 * {@code PACKAGE BODY} 행만 있음), 그래서 탐색기에 패키지 아래 노드가 없다.
 * DDL 생성기와 Modify가 새로 읽기({@link #OPTION_REFRESH})를 청하면 명세와 본문을 서버에서 다시 읽는다({@link MySQLTrigger}와 같음).
 *
 * 변경 이력:
 * - 2026-12-15 정의 글을 명세와 본문, {@code sql_mode}, {@code DELIMITER}를 갖춘 스크립트로({@code DBPScriptObjectExt}를 뺌), 본문이 없는
 *   패키지도 읽음, 객체 관리자용 {@link #getDeclarationSource}·{@link #getBodySource} (앱 변경 396,
 *   docs/chromite/swing-source-editor.md "MariaDB 패키지")
 * - 2026-12-20 {@link #refreshObject}: 패키지 캐시로 자기 행을 다시 읽음, 서버에 없으면 null(지운 패키지의 노드가 남던 것, 결함 518,
 *   docs/chromite/navigator-refresh-dropped-object.md)
 * - 2026-12-20 새로 읽기 옵션이면 명세와 본문을 서버에서 다시 읽음(결함 538, docs/chromite/table-ddl-read-errors.md "새로 읽기")
 */
public class MySQLPackage
    implements DBPScriptObject, DBSObjectContainer, DBPRefreshableObject, DBSProcedureContainer, DBSPackage, DBPQualifiedObject
{
    /**
     * Saves the session's {@code sql_mode} unless a script stopped before restoring it, so that a run after a failed one
     * still returns to the first mode.
     */
    public static final String SQL_MODE_SAVE = "SET @chromite_sql_mode = IFNULL(@chromite_sql_mode, @@sql_mode)"; //$NON-NLS-1$
    /**
     * Restores the {@code sql_mode} saved by {@link #SQL_MODE_SAVE} and forgets it.
     */
    public static final String SQL_MODE_RESTORE = "SET sql_mode = @chromite_sql_mode, @chromite_sql_mode = NULL"; //$NON-NLS-1$

    private static final String BLOCK_DELIMITER = "$$"; //$NON-NLS-1$
    private static final String SQL_MODE_ANSI_QUOTES = "ANSI_QUOTES"; //$NON-NLS-1$
    private static final String COL_SQL_MODE = "sql_mode"; //$NON-NLS-1$
    // ER_SP_DOES_NOT_EXIST: a package without a body
    private static final int ER_SP_DOES_NOT_EXIST = 1305;

    /**
     * A {@code CREATE PACKAGE [BODY]} statement with the database before the name, and the {@code sql_mode} it was
     * created in: the statement is valid in that mode only.
     */
    public record Source(@NotNull String createStatement, @NotNull String sqlMode) {
    }

    private MySQLCatalog catalog;
    private String name;
    private String description;
    private boolean persisted;
    private final ProceduresCache proceduresCache = new ProceduresCache();
    private Source declaration;
    private Source body;
    private boolean bodyRead;

    public MySQLPackage(
        MySQLCatalog catalog,
        ResultSet dbResult)
    {
        this.catalog = catalog;
        this.name = JDBCUtils.safeGetString(dbResult, "name");
        this.description = JDBCUtils.safeGetString(dbResult, "comment");
        this.persisted = true;
    }

    public MySQLPackage(MySQLCatalog catalog, String name)
    {
        this.catalog = catalog;
        this.name = name;
        this.persisted = false;
    }

    @Override
    public DBPDataSource getDataSource() {
        return catalog.getDataSource();
    }

    @Override
    public DBSObject getParentObject() {
        return catalog;
    }

    @Override
    public boolean isPersisted() {
        return persisted;
    }

    @NotNull
    @Property(viewable = true, order = 1)
    @Override
    public String getName() {
        return name;
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        return DBUtils.getFullQualifiedName(getDataSource(),
            getCatalog(),
            this);
    }

    @Property(viewable = true, order = 100)
    @Override
    public String getDescription() {
        return description;
    }

    public MySQLCatalog getCatalog() {
        return catalog;
    }

    /**
     * The package as a script that runs as written: the specification and the body (if any) between {@code DELIMITER $$}
     * lines, in the {@code sql_mode} they were created in, the session's mode restored at the end. The object manager's
     * Modify script is made of the same parts ({@code MySQLPackageManager}).
     */
    @NotNull
    @Override
    @Property(hidden = true, editable = true, updatable = true, order = -1)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException
    {
        // A refresh (the DDL generator and Modify ask for one) reads the server's current specification and body, as MySQLTrigger
        if (persisted && CommonUtils.getOption(options, OPTION_REFRESH)) {
            declaration = null;
            body = null;
            bodyRead = false;
        }
        List<Source> units = new ArrayList<>();
        units.add(getDeclarationSource(monitor));
        Source bodySource = getBodySource(monitor);
        if (bodySource != null) {
            units.add(bodySource);
        }
        String redefiner = getDataSource().getSQLDialect().getScriptDelimiterRedefiner();
        StringBuilder sql = new StringBuilder();
        sql.append(SQL_MODE_SAVE).append(";\n");
        String mode = null;
        for (Source unit : units) {
            if (!unit.sqlMode().equals(mode)) {
                if (mode != null) {
                    sql.append(redefiner).append(" ;\n");
                }
                mode = unit.sqlMode();
                sql.append(getSqlModeStatement(getDataSource(), mode)).append(";\n");
                sql.append(redefiner).append(' ').append(BLOCK_DELIMITER).append('\n');
            }
            sql.append(unit.createStatement()).append(BLOCK_DELIMITER).append('\n');
        }
        sql.append(redefiner).append(" ;\n");
        sql.append(SQL_MODE_RESTORE).append(";\n");
        return sql.toString();
    }

    /**
     * {@code SET sql_mode = '<mode>'}.
     */
    @NotNull
    public static String getSqlModeStatement(@NotNull DBPDataSource dataSource, @NotNull String sqlMode) {
        return "SET sql_mode = " + SQLUtils.quoteString(dataSource, sqlMode); //$NON-NLS-1$
    }

    /**
     * The package specification ({@code SHOW CREATE PACKAGE}).
     */
    @NotNull
    public Source getDeclarationSource(@NotNull DBRProgressMonitor monitor) throws DBException
    {
        if (declaration == null) {
            declaration = readSource(monitor, false);
            if (declaration == null) {
                throw new DBCException("Package '" + getName() + "' not found");
            }
        }
        return declaration;
    }

    /**
     * The package body ({@code SHOW CREATE PACKAGE BODY}), or null for a package that has none.
     */
    @Nullable
    public Source getBodySource(@NotNull DBRProgressMonitor monitor) throws DBException
    {
        if (!bodyRead) {
            body = readSource(monitor, true);
            bodyRead = true;
        }
        return body;
    }

    @Association
    public Collection<MySQLProcedure> getProcedures(DBRProgressMonitor monitor) throws DBException
    {
        return proceduresCache.getAllObjects(monitor, this);
    }

    @Override
    public MySQLProcedure getProcedure(DBRProgressMonitor monitor, String uniqueName) throws DBException {
        return proceduresCache.getObject(monitor, this, uniqueName);
    }

    @Override
    public Collection<? extends DBSObject> getChildren(@NotNull DBRProgressMonitor monitor) throws DBException
    {
        return proceduresCache.getAllObjects(monitor, this);
    }

    @Override
    public DBSObject getChild(@NotNull DBRProgressMonitor monitor, @NotNull String childName) throws DBException
    {
        return proceduresCache.getObject(monitor, this, childName);
    }

    @NotNull
    @Override
    public Class<? extends DBSObject> getPrimaryChildType(@Nullable DBRProgressMonitor monitor) throws DBException
    {
        return MySQLProcedure.class;
    }

    @Override
    public void cacheStructure(@NotNull DBRProgressMonitor monitor, int scope) throws DBException
    {
        proceduresCache.getAllObjects(monitor, this);
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException
    {
        this.proceduresCache.clearCache();
        this.declaration = null;
        this.body = null;
        this.bodyRead = false;
        return catalog.getPackageCache().refreshObject(monitor, catalog, this);
    }

    /**
     * Reads the specification or the body, null when the server has none.
     */
    @Nullable
    private Source readSource(@NotNull DBRProgressMonitor monitor, boolean isBody) throws DBCException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read package declaration")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement("SHOW CREATE PACKAGE" + (isBody ? " BODY" : "") + " " + getFullyQualifiedName(DBPEvaluationContext.DML))) {
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (!dbResult.next()) {
                        return null;
                    }
                    String text = JDBCUtils.safeGetString(dbResult, (isBody ? "Create Package Body" : "Create Package"));
                    String sqlMode = CommonUtils.notEmpty(JDBCUtils.safeGetString(dbResult, COL_SQL_MODE));
                    return text == null ? null : new Source(qualifyCreateStatement(text.strip(), isBody, sqlMode), sqlMode);
                }
            } catch (SQLException e) {
                if (isBody && e.getErrorCode() == ER_SP_DOES_NOT_EXIST) {
                    return null;
                }
                throw new DBCException(e, session.getExecutionContext());
            }
        }
    }

    /**
     * Puts the database before the name in the server's {@code CREATE [DEFINER=…] PACKAGE [BODY] name}, quoted as the
     * statement quotes it (double quotes in an {@code ANSI_QUOTES} mode). A statement of another form stays as it is.
     */
    @NotNull
    private String qualifyCreateStatement(@NotNull String createStatement, boolean isBody, @NotNull String sqlMode) {
        String quote = ("," + sqlMode + ",").contains("," + SQL_MODE_ANSI_QUOTES + ",") ? "\"" : "`"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        String keyword = isBody ? " PACKAGE BODY " : " PACKAGE "; //$NON-NLS-1$ //$NON-NLS-2$
        String quotedName = quote + name.replace(quote, quote + quote) + quote;
        int pos = createStatement.indexOf(keyword + quotedName);
        if (pos < 0) {
            return createStatement;
        }
        String quotedDatabase = quote + catalog.getName().replace(quote, quote + quote) + quote;
        int namePos = pos + keyword.length();
        return createStatement.substring(0, namePos) + quotedDatabase + "." + createStatement.substring(namePos); //$NON-NLS-1$
    }

    static class ProceduresCache extends JDBCObjectCache<MySQLPackage, MySQLProcedure> {

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull MySQLPackage owner)
            throws SQLException
        {
            JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT P.*,CASE WHEN A.DATA_TYPE IS NULL THEN 'PROCEDURE' ELSE 'FUNCTION' END as PROCEDURE_TYPE FROM ALL_PROCEDURES P\n" +
                "LEFT OUTER JOIN ALL_ARGUMENTS A ON A.OWNER=P.OWNER AND A.PACKAGE_NAME=P.OBJECT_NAME AND A.OBJECT_NAME=P.PROCEDURE_NAME AND A.ARGUMENT_NAME IS NULL AND A.DATA_LEVEL=0\n" +
                "WHERE P.OWNER=? AND P.OBJECT_NAME=?\n" +
                "ORDER BY P.PROCEDURE_NAME");
            dbStat.setString(1, owner.getCatalog().getName());
            dbStat.setString(2, owner.getName());
            return dbStat;
        }

        @Override
        protected MySQLProcedure fetchObject(@NotNull JDBCSession session, @NotNull MySQLPackage owner, @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            return new MySQLProcedure(owner.getCatalog(), dbResult);
        }

    }

}
