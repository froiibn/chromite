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
package com.seizia.chromite.ext.mssql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPNamedObject2;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCTableIndex;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObjectWithScript;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;
import com.seizia.chromite.model.struct.rdb.DBSTableConstraint;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import com.seizia.chromite.model.struct.rdb.DBSTableIndexColumn;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * SQLServerTableIndex
 *
 * 변경 이력:
 * - 2026-11-09 Chromite: 인덱스 정의를 읽는 질의에 넣는 인덱스 이름을 이스케이프한 {@code N'…'} 문자열로(표 이름과 같게).
 *   이름에 {@code '}가 있으면 질의가 깨졌다 (docs/chromite/swing-table-designer.md "sp_rename의 옛 이름")
 * - 2026-11-12 Chromite: 인덱스 DDL의 키 열·포함 열·파일 그룹 이름을 {@code QUOTENAME}으로 감쌈(따옴표 없이 이어 붙여 {@code c'ol ASC}처럼 나왔다),
 *   열 목록은 {@code FOR XML PATH(''), TYPE}의 값으로 읽어 {@code &}·{@code <}가 XML 엔터티로 바뀌지 않게 함
 *   (docs/chromite/swing-table-designer.md "인덱스 DDL의 열 이름")
 * - 2026-12-20 Chromite: 설명(인덱스의 확장 속성 MS_Description)을 인덱스 목록과 함께 읽음({@link #getDescription}이 늘 비어 있었다). 주석을
 *   쓰라는 인덱스 DDL은 정의 뒤에 그 설명 문장({@link #getDescriptionStatement})을 씀 (결함 580, docs/chromite/mssql-schema-ddl.md "설명")
 * - 2026-12-20 Chromite: 인덱스 정의를 {@code sys.tables}가 아니라 {@code sys.objects}와 이어 읽음. 뷰의 인덱스는 정의가 비어 있었다
 *   (작업 593, docs/chromite/mssql-schema-ddl.md "인덱스된 뷰")
 * - 2026-12-20 Chromite: 파티션 구성표에 둔 인덱스도 정의를 읽음({@code sys.filegroups}와의 내부 조인을 뺌, 정의가 비어 있었다). 그 인덱스의
 *   {@code ON}은 구성표와 분할 열({@code sys.index_columns.partition_ordinal})이고, 서버가 덧붙인 분할 열(키 순서 0)은 키 열에 쓰지 않음
 *   (작업 597, docs/chromite/mssql-schema-ddl.md "파티션")
 */
public class SQLServerTableIndex extends JDBCTableIndex<SQLServerSchema, SQLServerTableBase>
    implements SQLServerObject, DBSTableConstraint, DBPNamedObject2, DBSObjectWithScript
{
    private boolean unique;
    private boolean primary;
    private String indexComment;
    private List<SQLServerTableIndexColumn> columns;
    private long objectId;
    private String ddl;
    private boolean isColumnStore;

    public SQLServerTableIndex(
        SQLServerTableBase table,
        boolean unique,
        boolean primary,
        String indexName,
        DBSIndexType indexType,
        String comment,
        boolean persisted)
    {
        super(table.getContainer(), table, indexName, indexType, persisted);
        this.unique = unique;
        this.primary = primary;
        this.indexComment = comment;
    }

    // Copy constructor
    SQLServerTableIndex(DBRProgressMonitor monitor, SQLServerTable table, DBSTableIndex source) throws DBException {
        super(table.getContainer(), table, source, false);
        this.unique = source.isUnique();
        this.primary = source.isPrimary();
        this.indexComment = source.getDescription();
        if (source instanceof SQLServerTableIndex) {
            //this.cardinality = ((SQLServerTableIndex)source).cardinality;
        }
        List<? extends DBSTableIndexColumn> columns = source.getAttributeReferences(monitor);
        if (columns != null) {
            this.columns = new ArrayList<>(columns.size());
            for (DBSTableIndexColumn sourceColumn : columns) {
                this.columns.add(new SQLServerTableIndexColumn(monitor, this, sourceColumn));
            }
        }
    }

    public SQLServerTableIndex(
        SQLServerTableBase parent,
        String indexName,
        DBSIndexType indexType,
        ResultSet dbResult,
        boolean isColumnStore
    ) {
        super(
            parent.getContainer(),
            parent,
            indexName,
            indexType,
            true);
        this.isColumnStore = isColumnStore;
        this.objectId = JDBCUtils.safeGetLong(dbResult, "index_id");
        this.unique = JDBCUtils.safeGetInt(dbResult, "is_unique") != 0;
        this.primary = JDBCUtils.safeGetInt(dbResult, "is_primary_key") != 0;
        this.indexComment = JDBCUtils.safeGetString(dbResult, "description");
    }

    @NotNull
    @Override
    public SQLServerDataSource getDataSource()
    {
        return getTable().getDataSource();
    }

    @Override
    @Property(viewable = false, order = 50)
    public long getObjectId() {
        return objectId;
    }

    @Override
    @Property(viewable = true, editable = true, updatable = true, order = 5)
    public boolean isUnique()
    {
        return unique;
    }

    public void setUnique(boolean unique) {
        this.unique = unique;
        ddl = null;
    }

    @Override
    @Property(viewable = false, order = 6)
    public boolean isPrimary() {
        return primary;
    }

    @Property(viewable = true, order = 7)
    public boolean isColumnStore() {
        return isColumnStore;
    }

    @Nullable
    @Override
    @Property(viewable = true, length = PropertyLength.MULTILINE, order = 100)
    public String getDescription()
    {
        return indexComment;
    }

    public void setDescription(String indexComment) {
        this.indexComment = indexComment;
    }

    @Nullable
    @Override
    public List<SQLServerTableIndexColumn> getAttributeReferences(@Nullable DBRProgressMonitor monitor)
    {
        return columns;
    }

    public SQLServerTableIndexColumn getColumn(String columnName)
    {
        return DBUtils.findObject(columns, columnName);
    }

    void setColumns(List<SQLServerTableIndexColumn> columns)
    {
        this.columns = columns;
    }

    public void addColumn(SQLServerTableIndexColumn column)
    {
        if (columns == null) {
            columns = new ArrayList<>();
        }
        columns.add(column);
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context)
    {
        return DBUtils.getFullQualifiedName(getDataSource(),
            getTable().getContainer(),
            this);
    }

    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        if (!isPersisted() || SQLServerUtils.isDriverBabelfish(getDataSource().getContainer().getDriver())) {
            return null;
        }
        if (ddl == null) {
            ddl = readIndexDefinition(monitor);
        }
        if (!CommonUtils.isEmpty(ddl) && !CommonUtils.isEmpty(indexComment)
            && CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS)) {
            // The kept definition is the one the index manager writes; the description follows only in the returned text
            return SQLServerUtils.appendCommentStatements(ddl, List.of(getDescriptionStatement()));
        }
        return ddl;
    }

    /**
     * The statement that adds the index's description: an index is at level 2 under its table or view.
     */
    @NotNull
    public String getDescriptionStatement() {
        SQLServerTableBase table = getTable();
        return SQLServerUtils.getLevelCommentStatement(getDatabase(), indexComment, false,
            "schema", table.getSchema().getName(), table.isView() ? "view" : "table", table.getName(), "index", getName());
    }

    // Index DDL gen script taken from MS technet
    // https://gallery.technet.microsoft.com/scriptcenter/SQL-Server-Generate-Index-fa790441
    private String readIndexDefinition(DBRProgressMonitor monitor) throws DBCException {
        String needToInsertUnique = unique ? "    'UNIQUE ' +\n" : "";
        String tableName = SQLUtils.escapeString(
            getDataSource(),
            getTable().getFullyQualifiedName(DBPEvaluationContext.DDL)
        );
        String indexName = DBUtils.getQuotedIdentifier(this);

        String sql =
            "SELECT ' CREATE ' + \n" +
                needToInsertUnique +
                "    I.type_desc COLLATE DATABASE_DEFAULT +' INDEX ' +   \n" +
                "    N'" + SQLUtils.escapeString(getDataSource(), indexName) + "' + ' ON '  +  \n" +
                "    N'" + tableName + "' + ' ( ' + \n" +
                "    KeyColumns + ' )  ' + \n" +
                "    ISNULL('\n\t INCLUDE ('+IncludedColumns+' ) ','') + \n" +
                "    ISNULL('\n\t WHERE  '+I.Filter_definition,'') + '\n\t WITH ( ' + \n" +
                "    CASE WHEN I.is_padded = 1 THEN ' PAD_INDEX = ON ' ELSE ' PAD_INDEX = OFF ' END + ','  + \n" +
                "    'FILLFACTOR = '+CONVERT(CHAR(5),CASE WHEN I.Fill_factor = 0 THEN 100 ELSE I.Fill_factor END) + ','  + \n" +
                "    -- default value \n" +
                "    'SORT_IN_TEMPDB = OFF '  + ','  + \n" +
                "    CASE WHEN I.ignore_dup_key = 1 THEN ' IGNORE_DUP_KEY = ON ' ELSE ' IGNORE_DUP_KEY = OFF ' END + ','  + \n" +
                "    CASE WHEN ST.no_recompute = 0 THEN ' STATISTICS_NORECOMPUTE = OFF ' ELSE ' STATISTICS_NORECOMPUTE = ON ' END + ','  + \n" +
//                "    -- default value  \n" +
//                "    ' DROP_EXISTING = ON '  + ','  + \n" +
                "    -- default value  \n" +
                "    ' ONLINE = OFF '  + ','  + \n" +
                "   CASE WHEN I.allow_row_locks = 1 THEN ' ALLOW_ROW_LOCKS = ON ' ELSE ' ALLOW_ROW_LOCKS = OFF ' END + ','  + \n" +
                "   CASE WHEN I.allow_page_locks = 1 THEN ' ALLOW_PAGE_LOCKS = ON ' ELSE ' ALLOW_PAGE_LOCKS = OFF ' END  + ' )" +
                "\n\t ON ' + \n" +
                // A partition scheme is followed by the index's partitioning column, as CREATE INDEX takes it
                "   QUOTENAME(DS.name) + ISNULL('(' + QUOTENAME(PC.name) + ')', '') + ' '  [CreateIndexScript] \n" +
                "FROM " + SQLServerUtils.getSystemTableName(getDatabase(), "indexes") + " I   \n" +
                // sys.objects, not sys.tables: an indexed view's indexes have a definition too
                " JOIN " + SQLServerUtils.getSystemTableName(getDatabase(), "objects") + " T ON T.Object_id = I.Object_id    \n" +
                " JOIN " + SQLServerUtils.getSystemTableName(getDatabase(), "sysindexes") + " SI ON I.Object_id = SI.id AND I.index_id = SI.indid   \n" +
                " JOIN (SELECT * FROM (  \n" +
                "    SELECT IC2.object_id , IC2.index_id ,  \n" +
                "        STUFF((SELECT ' , ' + QUOTENAME(C.name) + CASE WHEN MAX(CONVERT(INT,IC1.is_descending_key)) = 1 THEN ' DESC ' ELSE ' ASC ' END \n" +
                "    FROM " + SQLServerUtils.getSystemTableName(getDatabase(), "index_columns") + " IC1  \n" +
                "    JOIN " + SQLServerUtils.getSystemTableName(getDatabase(), "columns") + " C   \n" +
                "       ON C.object_id = IC1.object_id   \n" +
                "       AND C.column_id = IC1.column_id   \n" +
                "       AND IC1.is_included_column = 0  \n" +
                // The partitioning column the server adds to a partitioned index is listed with key ordinal 0: not a key column
                "       AND (IC1.key_ordinal > 0 OR IC1.partition_ordinal = 0)  \n" +
                "    WHERE IC1.object_id = IC2.object_id   \n" +
                "       AND IC1.index_id = IC2.index_id   \n" +
                "    GROUP BY IC1.object_id,C.name,index_id  \n" +
                "    ORDER BY MAX(IC1.key_ordinal)  \n" +
                "       FOR XML PATH(''), TYPE).value('.', 'NVARCHAR(MAX)'), 1, 2, '') KeyColumns   \n" +
                "    FROM " + SQLServerUtils.getSystemTableName(getDatabase(), "index_columns") + " IC2   \n" +
                "    --WHERE IC2.Object_id = object_id('Person.Address') --Comment for all tables  \n" +
                "    GROUP BY IC2.object_id ,IC2.index_id) tmp3 )tmp4   \n" +
                "  ON I.object_id = tmp4.object_id AND I.Index_id = tmp4.index_id  \n" +
                " JOIN " + SQLServerUtils.getSystemTableName(getDatabase(), "stats") + " ST ON ST.object_id = I.object_id AND ST.stats_id = I.index_id   \n" +
                " JOIN " + SQLServerUtils.getSystemTableName(getDatabase(), "data_spaces") + " DS ON I.data_space_id=DS.data_space_id   \n" +
                // The data space is a filegroup or a partition scheme (no sys.filegroups row): a scheme's partitioning column
                " LEFT JOIN " + SQLServerUtils.getSystemTableName(getDatabase(), "index_columns") + " PIC ON PIC.object_id = I.object_id AND PIC.index_id = I.index_id AND PIC.partition_ordinal = 1   \n" +
                " LEFT JOIN " + SQLServerUtils.getSystemTableName(getDatabase(), "columns") + " PC ON PC.object_id = PIC.object_id AND PC.column_id = PIC.column_id   \n" +
                " LEFT JOIN (SELECT * FROM (   \n" +
                "    SELECT IC2.object_id , IC2.index_id ,   \n" +
                "        STUFF((SELECT ' , ' + QUOTENAME(C.name)  \n" +
                "    FROM " + SQLServerUtils.getSystemTableName(getDatabase(), "index_columns") + " IC1   \n" +
                "    JOIN " + SQLServerUtils.getSystemTableName(getDatabase(), "columns") + " C    \n" +
                "       ON C.object_id = IC1.object_id    \n" +
                "       AND C.column_id = IC1.column_id    \n" +
                "       AND IC1.is_included_column = 1   \n" +
                "    WHERE IC1.object_id = IC2.object_id    \n" +
                "       AND IC1.index_id = IC2.index_id    \n" +
                "    GROUP BY IC1.object_id,C.name,index_id   \n" +
                "       FOR XML PATH(''), TYPE).value('.', 'NVARCHAR(MAX)'), 1, 2, '') IncludedColumns    \n" +
                "   FROM " + SQLServerUtils.getSystemTableName(getDatabase(), "index_columns") + " IC2    \n" +
                "   --WHERE IC2.Object_id = object_id('Person.Address') --Comment for all tables   \n" +
                "   GROUP BY IC2.object_id ,IC2.index_id) tmp1   \n" +
                "   WHERE IncludedColumns IS NOT NULL ) tmp2    \n" +
                "ON tmp2.object_id = I.object_id AND tmp2.index_id = I.index_id   \n" +
                "WHERE I.Object_id = " + getTable().getObjectId() + "\n" +
                "AND I.name = '" + SQLUtils.escapeString(getDataSource(), getName()) + "'";
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read SQL Server index definition")) {
            return JDBCUtils.queryString(session, sql);
        } catch (SQLException e) {
            throw new DBCException("Error reading index definition", e);
        }
    }

    public SQLServerDatabase getDatabase() {
        return getTable().getDatabase();
    }

    @Override
    public void setObjectDefinitionText(String source) {

    }
}
