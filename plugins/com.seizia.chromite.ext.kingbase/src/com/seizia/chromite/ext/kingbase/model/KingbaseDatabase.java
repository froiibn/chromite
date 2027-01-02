/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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

package com.seizia.chromite.ext.kingbase.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.postgresql.model.*;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;

/**
 * 설계: PostgreSQL의 데이터베이스에 Kingbase의 언어 목록과 호환 모드를 더한다. 새로 고침은 PostgreSQL의 답(서버에 없으면 null)을 그대로 준다.
 * <p>
 * 변경 이력:
 * - 2027-01-02 {@link #refreshObject}가 서버에서 지운 데이터베이스에 null을 줌. 부모의 답을 버리고 자신을 줘서 노드가 남을 수 있었다
 *   (작업 1432, docs/chromite/navigator-refresh-dropped-object.md "PostgreSQL의 데이터베이스")
 */
public class KingbaseDatabase extends PostgreDatabase {

    private String characterType;

    private String databaseCompatibleMode;
    
    final LanguageCache languageCache = new LanguageCache();

    protected KingbaseDatabase(DBRProgressMonitor monitor, 
            KingbaseDataSource dataSource, 
            String name, 
            PostgreRole owner, 
            String templateName, 
            PostgreTablespace tablespace, 
            PostgreCharset encoding) throws DBException {
        super(monitor, dataSource, name, owner, templateName, tablespace, encoding);
    }

    protected KingbaseDatabase(DBRProgressMonitor monitor, 
            KingbaseDataSource dataSource, 
            String databaseName) throws DBException {
        super(monitor, dataSource, databaseName);
        readDatabaseInfo(monitor);
        checkInstanceConnection(monitor);
        
    }

    protected KingbaseDatabase(DBRProgressMonitor monitor, 
            KingbaseDataSource dataSource, 
            ResultSet dbResult) throws DBException {
        super(monitor, dataSource, dbResult);
        init(dbResult);
     
    }

    @NotNull
    @Override
    public KingbaseDataSource getDataSource() {
        return (KingbaseDataSource) dataSource;
    }

    @Override
    @Property(viewable = true, order = 1)
    public long getObjectId() {
        return super.getObjectId();
    }

    @Property(viewable = true, order = 6)
    public String getCharacterType() {
        return this.characterType;
    }

    @Property(viewable = true, order = 7)
    public String getDatabaseCompatibleMode() {
        return this.databaseCompatibleMode;
    }


    private void init(ResultSet dbResult) {
        this.databaseCompatibleMode = JDBCUtils.safeGetString(dbResult, "datcompatibility");
        this.characterType = JDBCUtils.safeGetString(dbResult, "datctype");
    }

    public void setDatabaseCompatibleMode(String databaseCompatibleMode) {
        this.databaseCompatibleMode = databaseCompatibleMode;
    }

    public void readDatabaseInfo(DBRProgressMonitor monitor) throws DBCException {
        try (JDBCSession session = getMetaContext().openSession(monitor, DBCExecutionPurpose.META, "Load database info")) {
            try (JDBCPreparedStatement dbStat = session
                .prepareStatement("SELECT db.oid,db.* FROM sys_catalog.sys_database db WHERE datname=?")) {
                dbStat.setString(1, super.getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.nextRow()) {
                        init(dbResult);
                    }
                }
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
        }
    }
    
    public Collection<PostgreLanguage> getLanguages(DBRProgressMonitor monitor) throws DBException {
        checkInstanceConnection(monitor);
        return languageCache.getAllObjects(monitor, this);
    }
    
    @Nullable
    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        DBSObject refreshed = super.refreshObject(monitor);
        languageCache.clearCache();
        return refreshed;
    }
    
    public static class LanguageCache extends PostgreDatabaseJDBCObjectCache<PostgreLanguage> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, 
               @NotNull PostgreDatabase owner) throws SQLException {
            return session.prepareStatement(
                "SELECT l.oid,l.* FROM sys_catalog.sys_language l " +
                    "\nORDER BY l.oid"
            );
        }

        @Override
        protected PostgreLanguage fetchObject(
            @NotNull JDBCSession session,
            @NotNull PostgreDatabase owner,
            @NotNull JDBCResultSet dbResult
        ) throws SQLException {
            return new PostgreLanguage(owner, dbResult);
        }
    }

    @Override
    public KingbaseSchema createSchemaImpl(@NotNull PostgreDatabase owner, @NotNull String name,
        @NotNull JDBCResultSet resultSet) throws SQLException {
        return new KingbaseSchema(owner, name, resultSet);
    }

    @Override
    public KingbaseSchema createSchemaImpl(@NotNull PostgreDatabase owner, 
            @NotNull String name, 
            @Nullable PostgreRole postgreRole) {
        return new KingbaseSchema(owner, name, postgreRole);
    }
    
    
}
