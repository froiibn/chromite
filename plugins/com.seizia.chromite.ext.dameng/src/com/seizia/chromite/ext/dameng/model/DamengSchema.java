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

package com.seizia.chromite.ext.dameng.model;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.model.GenericDataSource;
import com.seizia.chromite.ext.generic.model.GenericSchema;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPNamedObject2;
import com.seizia.chromite.model.DBPObjectStatisticsCollector;
import com.seizia.chromite.model.DBPQualifiedObject;
import com.seizia.chromite.model.DBPSaveableObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;

import java.sql.SQLException;

/**
 * 설계: 새 스키마의 이름은 탐색기의 New Schema… 이름 대화상자가 넣는다({@link DBPNamedObject2}). 이름은 이 클래스의 필드이고
 * {@link GenericSchema}의 이름 필드는 쓰지 않는다({@link #getName}이 이 필드를 돌려줌). 관리자는 이름 바꾸기를 하지 않는다.
 * 저장 상태도 이 클래스의 필드다({@link GenericSchema}는 늘 저장됨으로 답함). {@link DBPSaveableObject}라서 만들기 명령이
 * 문장을 실행한 뒤 저장됨으로 바꾸고, 탐색기가 새 스키마에 Delete를 준다. 실패한 만들기는 명령이 반영하지 않아 그대로다.
 *
 * 변경 이력:
 * - 2026-12-21 {@link DBPNamedObject2}: 이름만 받는 New Schema…를 되살림(작업 681,
 *   docs/chromite/swing-create-objects.md "이름을 받지 못하는 종류")
 * - 2026-12-21 {@link DBPSaveableObject}: 만든 스키마가 폴더를 새로 고칠 때까지 저장되지 않은 객체로 남아 Delete가 없던 것을 고침
 *   (결함 682, docs/chromite/swing-create-objects.md "만든 뒤의 저장 상태")
 *
 * @author Shengkai Bai
 */
public class DamengSchema extends GenericSchema implements DBPNamedObject2, DBPQualifiedObject, DBPObjectStatisticsCollector, DBPSaveableObject {

    @NotNull
    private String schemaName;

    private boolean persisted;

    private boolean hasStatistics;

    public DamengSchema(GenericDataSource dataSource, String schemaName, boolean persisted) {
        super(dataSource, null, schemaName);
        this.schemaName = schemaName;
        this.persisted = persisted;
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 1)
    public String getName() {
        return schemaName;
    }

    @Override
    public void setName(@NotNull String schemaName) {
        this.schemaName = schemaName;
    }

    @Override
    public boolean isStatisticsCollected() {
        return hasStatistics;
    }

    @Override
    public void collectObjectStatistics(@NotNull DBRProgressMonitor monitor, boolean totalSizeOnly, boolean forceRefresh) throws DBException {
        if (hasStatistics || forceRefresh) {
            return;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load table status")) {
            JDBCPreparedStatement dbStat = session.prepareStatement(
                    "SELECT TABLE_NAME,TABLE_USED_PAGES(OWNER,TABLE_NAME) * PAGE AS DISK_SIZE " +
                            "FROM ALL_TABLES " +
                            "WHERE owner = ?"
            );
            dbStat.setString(1, getName());
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                while (dbResult.next()) {
                    String tableName = dbResult.getString(1);
                    DamengTable table = (DamengTable) getTable(monitor, tableName);
                    if (table != null) {
                        table.fetchStatistics(dbResult);
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBCException("Error reading schema relation statistics", e);
        } finally {
            this.hasStatistics = true;
        }
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        return DBUtils.getFullQualifiedName(getDataSource(), this);
    }

    @Override
    public boolean isPersisted() {
        return persisted;
    }

    @Override
    public void setPersisted(boolean persisted) {
        this.persisted = persisted;
    }
}
