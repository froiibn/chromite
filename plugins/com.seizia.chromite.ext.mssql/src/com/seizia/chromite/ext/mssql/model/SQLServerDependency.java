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
package com.seizia.chromite.ext.mssql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.DBIcon;
import com.seizia.chromite.model.DBPImage;
import com.seizia.chromite.model.DBPImageProvider;
import com.seizia.chromite.model.DBPUniqueObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * An object that a SQL Server object depends on, or that depends on it, as {@code sys.sql_expression_dependencies}
 * records it (one row per object; column-level rows of the same object are one entry).
 *
 * 설계: Oracle의 {@code OracleDependency}·{@code OracleDependencyGroup}과 같은 모양이다. 테이블·뷰·프로시저·함수 아래 "종속성" 폴더에 두 묶음
 * (이 개체가 쓰는 개체 / 이 개체를 쓰는 개체)을 두고, 묶음을 펼치면 읽는다. 그래서 Object Details의 "종속성" 탭과 Object Explorer가 화면 코드 없이 보인다.
 * <ul>
 *     <li>읽는 곳은 그 개체의 DB의 {@code sys.sql_expression_dependencies}다(SSMS "View Dependencies"와 같은 카탈로그). 모듈(뷰·프로시저·함수·
 *     트리거)의 본문과 계산 열·CHECK 제약이 쓰는 이름이 들어 있다. 외래 키는 들어 있지 않다(테이블의 "참조" 탭이 보임).</li>
 *     <li>쓰는 개체 쪽: 스키마 없이 쓴 이름은 서버가 찾은 개체({@code referenced_id})의 스키마로 채운다. 다른 DB·서버의 개체와 이름만 있는 개체
 *     (만들기 전의 개체, 지연 이름 확인)도 그대로 보인다. 그 개체에는 링크가 없다.</li>
 *     <li>쓰는 쪽은 같은 DB의 개체만 보인다: 카탈로그가 쓰는 쪽 DB에 있기 때문이다(다른 DB의 모듈이 이 개체를 써도 여기 없음).</li>
 *     <li>형식 이름·아이콘·개체 찾기는 {@link SQLServerObjectType}을 쓴다. 그 열거형에 없는 형식(시퀀스 등)은 카탈로그의 형식 설명을 보이고 링크가 없다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 400 P16, docs/chromite/swing-explorer-productivity.md "Object Details")
 * - 2026-12-15 고유 이름을 빈 부분 없이 만듦(전에는 {@code null.null.이름}) (앱 변경 400 검토)
 */
public class SQLServerDependency implements DBSObject, DBPUniqueObject, DBPImageProvider {

    private final SQLServerDependencyGroup group;
    @Nullable
    private final String databaseName;
    @Nullable
    private final String schemaName;
    @NotNull
    private final String name;
    @Nullable
    private final SQLServerObjectType objectType;
    @Nullable
    private final String typeDescription;

    private SQLServerDependency(
        @NotNull SQLServerDependencyGroup group,
        @Nullable String databaseName,
        @Nullable String schemaName,
        @NotNull String name,
        @Nullable String typeCode,
        @Nullable String typeDescription
    ) {
        this.group = group;
        this.databaseName = databaseName;
        this.schemaName = schemaName;
        this.name = name;
        this.objectType = findType(typeCode);
        this.typeDescription = typeDescription;
    }

    @Nullable
    private static SQLServerObjectType findType(@Nullable String typeCode) {
        if (CommonUtils.isEmpty(typeCode)) {
            return null;
        }
        for (SQLServerObjectType type : SQLServerObjectType.values()) {
            if (type.isRealType() && type.getTypeID().equals(typeCode.trim())) {
                return type;
            }
        }
        return null;
    }

    /**
     * Reads the objects the owner depends on ({@code dependents} false) or the objects that depend on it (true).
     */
    @NotNull
    static List<SQLServerDependency> readDependencies(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLServerDependencyGroup group,
        boolean dependents
    ) throws DBException {
        SQLServerObject owner = group.getOwner();
        SQLServerDatabase database = owner.getDatabase();
        if (database == null) {
            return List.of();
        }
        String dependencies = SQLServerUtils.getSystemTableName(database, "sql_expression_dependencies");
        String objects = SQLServerUtils.getSystemTableName(database, "objects");
        String schemas = SQLServerUtils.getSystemTableName(database, "schemas");
        // referencing_class 1: an object or a column (DDL triggers, class 12, have no row in sys.objects)
        String sql = dependents
            ? "SELECT DISTINCT NULL AS database_name, s.name AS schema_name, o.name AS object_name, o.type AS type_code, o.type_desc\n" +
                "FROM " + dependencies + " d\n" +
                "JOIN " + objects + " o ON o.object_id = d.referencing_id\n" +
                "JOIN " + schemas + " s ON s.schema_id = o.schema_id\n" +
                "WHERE d.referenced_id = ? AND d.referencing_class = 1\n" +
                "ORDER BY 2, 3"
            : "SELECT DISTINCT d.referenced_database_name AS database_name, COALESCE(d.referenced_schema_name, s.name) AS schema_name,\n" +
                "    d.referenced_entity_name AS object_name, o.type AS type_code, COALESCE(o.type_desc, d.referenced_class_desc) AS type_desc\n" +
                "FROM " + dependencies + " d\n" +
                "LEFT JOIN " + objects + " o ON o.object_id = d.referenced_id\n" +
                "LEFT JOIN " + schemas + " s ON s.schema_id = o.schema_id\n" +
                "WHERE d.referencing_id = ? AND d.referencing_class = 1\n" +
                "ORDER BY 1, 2, 3";
        List<SQLServerDependency> result = new ArrayList<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, owner, "Load object dependencies")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(sql)) {
                dbStat.setLong(1, owner.getObjectId());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        String objectName = JDBCUtils.safeGetString(dbResult, "object_name");
                        if (CommonUtils.isEmpty(objectName)) {
                            continue;
                        }
                        result.add(new SQLServerDependency(
                            group,
                            JDBCUtils.safeGetString(dbResult, "database_name"),
                            JDBCUtils.safeGetString(dbResult, "schema_name"),
                            objectName,
                            JDBCUtils.safeGetStringTrimmed(dbResult, "type_code"),
                            JDBCUtils.safeGetString(dbResult, "type_desc")));
                    }
                }
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
        }
        return result;
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 1)
    public String getName() {
        return name;
    }

    @Nullable
    @Property(viewable = true, order = 2)
    public String getObjectType() {
        return objectType != null ? objectType.getTypeName() : typeDescription;
    }

    @Nullable
    @Property(viewable = true, order = 3)
    public String getSchemaName() {
        return schemaName;
    }

    /**
     * The database of an object in another database (three-part name), empty for this database.
     */
    @Nullable
    @Property(viewable = true, order = 4)
    public String getDatabaseName() {
        return databaseName;
    }

    /**
     * The object in this database, or null for an object of another database or one the model cannot find.
     */
    @Nullable
    @Property(viewable = true, order = 5)
    public DBSObject getObject(DBRProgressMonitor monitor) throws DBException {
        if (objectType == null || objectType.getTypeClass() == null || !CommonUtils.isEmpty(databaseName) || CommonUtils.isEmpty(schemaName)) {
            return null;
        }
        SQLServerDatabase database = group.getOwner().getDatabase();
        if (database == null) {
            return null;
        }
        return objectType.findObject(monitor, database.getSchema(monitor, schemaName), name);
    }

    @Nullable
    @Override
    public String getDescription() {
        return null;
    }

    @Override
    public boolean isPersisted() {
        return true;
    }

    @NotNull
    @Override
    public DBSObject getParentObject() {
        return group;
    }

    @NotNull
    @Override
    public SQLServerDataSource getDataSource() {
        return group.getDataSource();
    }

    /**
     * The name as the catalog row gives it: database, schema and name, without the parts it has not (an object of this
     * database has no database, a name-only reference that the server did not resolve has no schema). The tree keys its
     * node by it, so entries of the same name in two databases stay apart.
     */
    @NotNull
    @Override
    public String getUniqueName() {
        StringBuilder uniqueName = new StringBuilder();
        for (String part : new String[]{databaseName, schemaName}) {
            if (!CommonUtils.isEmpty(part)) {
                uniqueName.append(part).append('.');
            }
        }
        return uniqueName.append(name).toString();
    }

    @Nullable
    @Override
    public DBPImage getObjectImage() {
        return objectType != null && objectType.getImage() != null ? objectType.getImage() : DBIcon.TREE_REFERENCE;
    }
}
