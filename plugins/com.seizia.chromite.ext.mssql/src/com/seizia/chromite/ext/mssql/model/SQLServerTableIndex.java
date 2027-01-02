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
package com.seizia.chromite.ext.mssql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPNamedObject2;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCTableIndex;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSDescriptionStatement;
import com.seizia.chromite.model.struct.DBSObjectWithScript;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;
import com.seizia.chromite.model.struct.rdb.DBSTableConstraint;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import com.seizia.chromite.model.struct.rdb.DBSTableIndexColumn;
import org.jkiss.utils.CommonUtils;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * SQLServerTableIndex
 *
 * 설계: 인덱스 정의({@link #readIndexDefinition})는 카탈로그에서 읽어 인덱스 종류마다 그 종류의 문장으로 쓴다. 행 저장 인덱스는 한 질의가 글을
 * 만들고, XML·공간·columnstore 인덱스는 문장의 모양이 달라(열의 방향이 없고, XML 인덱스는 {@code ON}이 없고, 공간 인덱스는 공간 분할을,
 * 보조 XML 인덱스는 기본 XML 인덱스를 쓴다) 그 종류의 카탈로그({@code sys.xml_indexes}, {@code sys.spatial_index_tessellations},
 * {@code sys.index_columns})를 읽어 글을 짓는다. 테이블 DDL·인덱스 DDL 탭·Schema Compare가 모두 이 정의를 쓴다.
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
 * - 2026-12-20 Chromite: XML(기본·보조)·공간·columnstore 인덱스의 정의를 그 종류의 문장으로 씀. 행 저장 인덱스의 질의는 {@code sys.stats}와
 *   {@code sysindexes}의 행과 키 열이 있어야 글을 만들어, XML·공간 인덱스는 정의가 없어 모델에서 {@code CREATE INDEX px ON t (doc)}로(1977로 실패),
 *   columnstore 인덱스는 필터·놓인 곳 없이 쓰였고, Schema Compare는 columnstore 인덱스를 행 저장 인덱스로 만들었다. 인덱스 종류 번호와 보조 XML
 *   인덱스의 기본 XML 인덱스 id를 목록과 함께 읽음({@link #isSecondaryXmlIndex}) (결함 611, docs/chromite/mssql-schema-ddl.md "XML·공간·columnstore 인덱스")
 * - 2026-12-20 Chromite: 보조 XML 인덱스가 모델 훅 {@link #getBaseIndex}로 기본 XML 인덱스를 알림. 스키마 비교가 이름 순으로 만들어 이름이 앞서는
 *   보조 XML 인덱스가 6333으로 실패했다 (결함 614, docs/chromite/schema-compare.md "인덱스의 순서")
 * - 2026-12-27 Chromite: 꺼진 인덱스는 여러 행에 맞을 수 있는 키라고 알림({@link #canMatchSeveralRows})
 *   (작업 828, docs/chromite/swing-grid-editing.md "키가 한 행을 가리키지 않을 때")
 * - 2026-12-28 Chromite: Babelfish인지를 드라이버가 아니라 서버의 답으로 (작업 954, docs/chromite/sqlserver-server-kind.md)
 * - 2026-12-28 Chromite: 필터된 인덱스의 조건을 숨은 속성으로 알려 줌({@link #getPredicateExpression}): 스키마 비교가 조건만 다른 인덱스를
 *   같다고 하고, 다른 종류의 DB에는 조건 없이 만들었다 (작업 1029, docs/chromite/schema-compare.md "인덱스의 조건")
 * - 2026-12-28 Chromite: 정의로 다시 만들면 잃는 것을 숨은 속성으로 알려 줌({@link #getRemakeObstacles}): 스키마 비교가 열을 바꾸는 동안 인덱스를
 *   지웠다가 정의로 다시 만든다 (작업 1040, docs/chromite/schema-compare.md "인덱스가 있는 열 바꾸기")
 * - 2026-12-29 Chromite: 정의에 압축, {@code OPTIMIZE_FOR_SEQUENTIAL_KEY}, {@code SUPPRESS_MESSAGES}, {@code STATISTICS_INCREMENTAL}과 꺼진 상태를 씀
 *   ({@link SQLServerIndexOptions}). 말없이 빠졌다 (작업 1064, docs/chromite/mssql-schema-ddl.md "인덱스와 키의 옵션")
 * - 2026-12-29 Chromite: 서버의 이름은 따옴표로 싸인 것처럼 보여도 다시 쌈. 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2026-12-29 Chromite: 메모리 최적화 테이블의 인덱스는 {@code ALTER TABLE … ADD INDEX}로 씀({@link #getTableElement}). 서버가 거절하는
 *   {@code CREATE INDEX}가 나왔고 해시 인덱스는 보통 인덱스가 되었다 (작업 1270, docs/chromite/mssql-schema-ddl.md "메모리 최적화 테이블")
 * - 2026-12-30 Chromite: 비활성 클러스터형 인덱스의 주석은 이름의 줄마다 주석 기호를 붙임 (작업 1324,
 *   docs/chromite/script-comments.md)
 * - 2027-01-02 Chromite: 다시 만든 것에 설명을 쓰는 문장을 내놓음({@link #getDescriptionStatement}). 스키마 비교가 씀 (작업 1484,
 *   docs/chromite/schema-compare.md "다시 만드는 개체의 설명")
 */
public class SQLServerTableIndex extends JDBCTableIndex<SQLServerSchema, SQLServerTableBase>
    implements SQLServerObject, DBSTableConstraint, DBPNamedObject2, DBSObjectWithScript, DBSDescriptionStatement
{
    private boolean unique;
    private boolean primary;
    private String indexComment;
    private List<SQLServerTableIndexColumn> columns;
    private long objectId;
    private String ddl;
    private boolean isColumnStore;
    private boolean disabled;
    private String filterDefinition;
    // sys.indexes.type: the kind of index, whose definition has the form of its kind (readIndexDefinition)
    private int serverIndexType;
    // sys.xml_indexes.using_xml_index_id: the primary XML index a secondary XML index is made on, 0 for other indexes
    private long usingXmlIndexId;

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
        this.serverIndexType = JDBCUtils.safeGetInt(dbResult, "type");
        this.usingXmlIndexId = JDBCUtils.safeGetLong(dbResult, "using_xml_index_id");
        this.unique = JDBCUtils.safeGetInt(dbResult, "is_unique") != 0;
        this.primary = JDBCUtils.safeGetInt(dbResult, "is_primary_key") != 0;
        this.disabled = JDBCUtils.safeGetInt(dbResult, "is_disabled") != 0;
        this.filterDefinition = JDBCUtils.safeGetString(dbResult, "filter_definition");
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

    /**
     * The condition of a filtered index, null for an index of all rows. Schema Compare reads it by this name.
     */
    @Nullable
    @Property(hidden = true)
    public String getPredicateExpression() {
        return filterDefinition;
    }

    /**
     * The options that differ from the server's defaults, and {@code DISABLE}. Null for a new index, and on Babelfish and
     * Synapse. Schema Compare reads it by this name.
     */
    @Nullable
    @Property(hidden = true)
    public List<String> getIndexOptions(@NotNull DBRProgressMonitor monitor) throws DBException {
        SQLServerIndexOptions options = getOptions(monitor);
        return options == null ? null : options.getAll();
    }

    /**
     * The options that {@code ALTER INDEX … SET} changes in place, each with the value it has. Schema Compare reads it by this
     * name.
     */
    @NotNull
    @Property(hidden = true)
    public List<String> getSettableOptions(@NotNull DBRProgressMonitor monitor) throws DBException {
        SQLServerIndexOptions options = getOptions(monitor);
        return options == null ? List.of() : options.getSettable();
    }

    /**
     * Whether it is a hash index of a memory-optimized table whose number of buckets the server doesn't tell. The server doesn't
     * make a hash index without one.
     */
    public boolean isBucketCountUnread(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (!DBSIndexType.HASHED.equals(getIndexType())) {
            return false;
        }
        SQLServerIndexOptions options = getOptions(monitor);
        return options == null || !options.hasBucketCount();
    }

    /**
     * {@code INDEX ix UNIQUE NONCLUSTERED HASH (a) WITH (BUCKET_COUNT = 1024)}, as {@code CREATE TABLE} and
     * {@code ALTER TABLE … ADD} take the index of a memory-optimized table, which can't be made with {@code CREATE INDEX}.
     */
    @NotNull
    public String getTableElement(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        StringBuilder element = new StringBuilder("INDEX ").append(DBUtils.getQuotedIdentifier(this));
        if (isColumnStore) {
            element.append(" CLUSTERED COLUMNSTORE");
        } else {
            element.append(unique ? " UNIQUE" : "").append(" NONCLUSTERED");
            element.append(DBSIndexType.HASHED.equals(getIndexType()) ? " HASH (" : " (");
            String separator = "";
            for (SQLServerTableIndexColumn column : CommonUtils.safeCollection(getAttributeReferences(monitor))) {
                if (column.getTableColumn() == null) {
                    throw new DBException("Can't read the columns of index " + getName());
                }
                element.append(separator).append(DBUtils.getQuotedIdentifier(column)).append(column.isAscending() ? "" : " DESC");
                separator = ", ";
            }
            if (separator.isEmpty()) {
                throw new DBException("Can't read the columns of index " + getName());
            }
            element.append(")");
        }
        SQLServerIndexOptions indexOptions = getOptions(monitor);
        List<String> texts = indexOptions == null ? List.of() : indexOptions.getDeclarationOptions(options);
        return element + (texts.isEmpty() ? "" : " WITH (" + String.join(", ", texts) + ")");
    }

    @Nullable
    private SQLServerIndexOptions getOptions(@NotNull DBRProgressMonitor monitor) throws DBException {
        return isPersisted() && objectId != 0 ? getTable().getIndexOptions(monitor, objectId) : null;
    }

    /**
     * Why the index is not the same after a {@code DROP INDEX} and its definition ({@link #getObjectDefinitionText}), as SQL
     * Server names it: it belongs to a constraint, is no ordinary nonclustered index, or has an option that the definition
     * lacks. Empty when it is the same. Schema Compare reads it by this name.
     */
    @NotNull
    @Property(hidden = true)
    public List<String> getRemakeObstacles(@NotNull DBRProgressMonitor monitor) throws DBException {
        Set<String> obstacles = new LinkedHashSet<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read SQL Server index options")) {
            // All columns: the options of later server versions are not there in an earlier one
            readObstacles(session, "SELECT * FROM " + getSystemTableName("indexes") + " WHERE object_id = ? AND index_id = ?", row -> {
                if (JDBCUtils.safeGetBoolean(row, "is_primary_key")) {
                    obstacles.add("PRIMARY KEY");
                } else if (JDBCUtils.safeGetBoolean(row, "is_unique_constraint")) {
                    obstacles.add("UNIQUE");
                } else if (serverIndexType != SQLServerSchema.IndexCache.INDEX_TYPE_NONCLUSTERED_ROWSTORE) {
                    obstacles.add(JDBCUtils.safeGetString(row, "type_desc"));
                }
                if (unique) {
                    // Its table can hold rows with the same key: the CREATE would fail after the DROP
                    addObstacle(obstacles, row, "is_disabled", "DISABLE");
                }
                addObstacle(obstacles, row, "is_hypothetical", "HYPOTHETICAL");
                addObstacle(obstacles, row, "auto_created", "AUTO_CREATED");
            });
            readObstacles(session, "SELECT * FROM " + getSystemTableName("stats") + " WHERE object_id = ? AND stats_id = ?",
                row -> addObstacle(obstacles, row, "has_persisted_sample", "PERSIST_SAMPLE_PERCENT = ON"));
            // Class 7: an index
            readObstacles(session, "SELECT name FROM " + getSystemTableName("extended_properties") + " WHERE class = 7 AND major_id = ? AND minor_id = ?",
                row -> obstacles.add("EXTENDED PROPERTY " + JDBCUtils.safeGetString(row, "name")));
            readObstacles(session, "SELECT * FROM " + getSystemTableName("fulltext_indexes") + " WHERE object_id = ? AND unique_index_id = ?",
                row -> obstacles.add("FULLTEXT INDEX"));
            readObstacles(session, "SELECT T.* FROM " + getSystemTableName("tables") + " T WHERE T.object_id = ? AND ? > 0",
                row -> addObstacle(obstacles, row, "is_memory_optimized", "MEMORY_OPTIMIZED = ON"));
        } catch (SQLException e) {
            throw new DBCException("Error reading index options", e);
        }
        return new ArrayList<>(obstacles);
    }

    private void readObstacles(@NotNull JDBCSession session, @NotNull String sql, @NotNull Consumer<ResultSet> reader) throws SQLException {
        try (JDBCPreparedStatement dbStat = prepareIndexStatement(session, sql); JDBCResultSet dbResult = dbStat.executeQuery()) {
            while (dbResult.next()) {
                reader.accept(dbResult);
            }
        }
    }

    private static void addObstacle(@NotNull Set<String> obstacles, @NotNull ResultSet row, @NotNull String column, @NotNull String obstacle) {
        if (JDBCUtils.safeGetBoolean(row, column)) {
            obstacles.add(obstacle);
        }
    }

    /**
     * A disabled index is not kept: rows with the same key can be added.
     */
    @Override
    public boolean canMatchSeveralRows(@NotNull DBRProgressMonitor monitor) {
        return disabled;
    }

    /**
     * Whether this is a secondary XML index: it is made on its table's primary XML index, which must be there first.
     */
    public boolean isSecondaryXmlIndex() {
        return usingXmlIndexId != 0;
    }

    /**
     * A secondary XML index's primary XML index (its table's index whose id is {@code using_xml_index_id}): it must be there
     * first, and dropping it drops the secondary ones. Null for other indexes.
     */
    @Nullable
    @Override
    public DBSTableIndex getBaseIndex(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (!isSecondaryXmlIndex()) {
            return null;
        }
        for (SQLServerTableIndex index : CommonUtils.safeCollection(getTable().getIndexes(monitor))) {
            if (index.getObjectId() == usingXmlIndexId) {
                return index;
            }
        }
        return null;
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
        if (!isPersisted() || getDataSource().isBabelfish()) {
            return null;
        }
        String definition;
        if (options.get(DBPScriptObject.OPTION_DDL_TARGET) != null) {
            // Not the text of this index's own server
            definition = readDefinition(monitor, options);
        } else {
            if (ddl == null) {
                ddl = readDefinition(monitor, options);
            }
            definition = ddl;
        }
        if (!CommonUtils.isEmpty(definition) && !CommonUtils.isEmpty(indexComment)
            && CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS)) {
            // The kept definition is the one the index manager writes; the description follows only in the returned text
            return SQLServerUtils.appendCommentStatements(definition, List.of(getDescriptionStatement()));
        }
        return definition;
    }

    /**
     * The statement that adds the index's description.
     */
    @NotNull
    public String getDescriptionStatement() {
        return getDescriptionStatement(getName(), indexComment);
    }

    /**
     * An index is at level 2 under its table or view.
     */
    @NotNull
    @Override
    public String getDescriptionStatement(@NotNull String name, @NotNull String description) {
        SQLServerTableBase table = getTable();
        return SQLServerUtils.getLevelCommentStatement(getDatabase(), description, false,
            "schema", table.getSchema().getName(), table.isView() ? "view" : "table", table.getName(), "index", name);
    }

    /**
     * The index's {@code CREATE} statement; a disabled one is disabled after it. A disabled clustered index is only a comment:
     * the server then refuses every other statement on its table.
     */
    @Nullable
    private String readDefinition(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        if (getTable() instanceof SQLServerTable table && table.getMemoryDurability() != null) {
            return "ALTER TABLE " + table.getFullyQualifiedName(DBPEvaluationContext.DDL) + " ADD " + getTableElement(monitor, options);
        }
        SQLServerIndexOptions indexOptions = getOptions(monitor);
        String definition = readIndexDefinition(monitor, indexOptions, options);
        if (CommonUtils.isEmpty(definition) || indexOptions == null || !indexOptions.isDisabled()) {
            return definition;
        }
        String disable = "ALTER INDEX " + DBUtils.getQuotedIdentifier(this)
            + " ON " + getTable().getFullyQualifiedName(DBPEvaluationContext.DDL) + " DISABLE";
        return definition + ";\n" + (DBSIndexType.CLUSTERED.equals(getIndexType()) ? SQLUtils.toCommentLines(getDataSource(), disable) : disable);
    }

    // Index DDL gen script taken from MS technet
    // https://gallery.technet.microsoft.com/scriptcenter/SQL-Server-Generate-Index-fa790441
    private String readIndexDefinition(
        @NotNull DBRProgressMonitor monitor,
        @Nullable SQLServerIndexOptions indexOptions,
        @NotNull Map<String, Object> options
    ) throws DBCException {
        List<String> definitionOptions = indexOptions == null ? List.of() : indexOptions.getDefinitionOptions(options);
        // These kinds have statements of their own and no sys.stats row: the rowstore query below reads nothing for them
        switch (serverIndexType) {
            case SQLServerSchema.IndexCache.INDEX_TYPE_XML:
                return readXmlIndexDefinition(monitor, definitionOptions);
            case SQLServerSchema.IndexCache.INDEX_TYPE_SPATIAL:
                return readSpatialIndexDefinition(monitor, definitionOptions);
            case SQLServerSchema.IndexCache.INDEX_TYPE_CLUSTERED_COLUMNSTORE:
            case SQLServerSchema.IndexCache.INDEX_TYPE_NONCLUSTERED_COLUMNSTORE:
                return readColumnstoreIndexDefinition(monitor, definitionOptions);
            default:
                break;
        }
        String needToInsertUnique = unique ? "    'UNIQUE ' +\n" : "";
        String tableName = SQLUtils.escapeString(
            getDataSource(),
            getTable().getFullyQualifiedName(DBPEvaluationContext.DDL)
        );
        String indexName = DBUtils.getQuotedIdentifier(this);
        String ignoreDuplicates = indexOptions == null ? "IGNORE_DUP_KEY = ON" : indexOptions.getIgnoreDuplicates(options);
        String otherOptions = definitionOptions.isEmpty() ? "" : ", " + String.join(" , ", definitionOptions) + " ";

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
                "    CASE WHEN I.ignore_dup_key = 1 THEN ' " + ignoreDuplicates + " ' ELSE ' IGNORE_DUP_KEY = OFF ' END + ','  + \n" +
                "    CASE WHEN ST.no_recompute = 0 THEN ' STATISTICS_NORECOMPUTE = OFF ' ELSE ' STATISTICS_NORECOMPUTE = ON ' END + ','  + \n" +
//                "    -- default value  \n" +
//                "    ' DROP_EXISTING = ON '  + ','  + \n" +
                "    -- default value  \n" +
                "    ' ONLINE = OFF '  + ','  + \n" +
                "   CASE WHEN I.allow_row_locks = 1 THEN ' ALLOW_ROW_LOCKS = ON ' ELSE ' ALLOW_ROW_LOCKS = OFF ' END + ','  + \n" +
                "   CASE WHEN I.allow_page_locks = 1 THEN ' ALLOW_PAGE_LOCKS = ON ' ELSE ' ALLOW_PAGE_LOCKS = OFF ' END  + '" + otherOptions + " )" +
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

    /**
     * {@code CREATE PRIMARY XML INDEX ix ON t ( [col] )}, or {@code CREATE XML INDEX ix ON t ( [col] ) USING XML INDEX primary
     * FOR VALUE|PATH|PROPERTY}, with the options the catalog keeps. An XML index has no column direction and no {@code ON}: it
     * is stored with its table. A selective XML index (its paths are another catalog) is not written: an error.
     */
    @Nullable
    private String readXmlIndexDefinition(@NotNull DBRProgressMonitor monitor, @NotNull List<String> definitionOptions) throws DBCException {
        String sql = "SELECT QUOTENAME(C.name) AS column_name, X.xml_index_type, X.secondary_type_desc, P.name AS primary_name, \n" +
            "    X.is_padded, X.fill_factor, X.allow_row_locks, X.allow_page_locks \n" +
            "FROM " + getSystemTableName("xml_indexes") + " X \n" +
            " JOIN " + getSystemTableName("index_columns") + " IC ON IC.object_id = X.object_id AND IC.index_id = X.index_id \n" +
            " JOIN " + getSystemTableName("columns") + " C ON C.object_id = IC.object_id AND C.column_id = IC.column_id \n" +
            " LEFT JOIN " + getSystemTableName("indexes") + " P ON P.object_id = X.object_id AND P.index_id = X.using_xml_index_id \n" +
            "WHERE X.object_id = ? AND X.index_id = ?";
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read SQL Server XML index definition");
             JDBCPreparedStatement dbStat = prepareIndexStatement(session, sql);
             JDBCResultSet dbResult = dbStat.executeQuery()) {
            if (!dbResult.next()) {
                return null;
            }
            // 0 primary, 1 secondary, 2 and 3 selective (primary and secondary)
            int xmlIndexType = dbResult.getInt("xml_index_type");
            if (xmlIndexType > 1) {
                throw new DBCException("A selective XML index definition is not written");
            }
            StringBuilder ddl = new StringBuilder(" CREATE ");
            if (xmlIndexType == 0) {
                ddl.append("PRIMARY ");
            }
            ddl.append("XML INDEX ").append(DBUtils.getQuotedIdentifier(this)).append(" ON ")
                .append(getTable().getFullyQualifiedName(DBPEvaluationContext.DDL))
                .append(" ( ").append(dbResult.getString("column_name")).append(" ) ");
            if (xmlIndexType == 1) {
                ddl.append("\n\t USING XML INDEX ").append(getDataSource().getSQLDialect().getQuotedObjectName(dbResult.getString("primary_name")))
                    .append(" FOR ").append(dbResult.getString("secondary_type_desc")).append(' ');
            }
            appendStoredOptions(ddl, dbResult, definitionOptions);
            return ddl.toString();
        } catch (SQLException e) {
            throw new DBCException("Error reading XML index definition", e);
        }
    }

    /**
     * {@code CREATE SPATIAL INDEX ix ON t ( [col] ) USING scheme WITH ( … ) ON [fg]}: the tessellation scheme with its bounding
     * box, grid levels and cells per object as the scheme takes them, and the options the catalog keeps. The index is placed
     * on its filegroup; on a partitioned table it is aligned with the table (a spatial index takes no partition scheme).
     */
    @Nullable
    private String readSpatialIndexDefinition(@NotNull DBRProgressMonitor monitor, @NotNull List<String> definitionOptions) throws DBCException {
        String sql = "SELECT QUOTENAME(C.name) AS column_name, T.tessellation_scheme, \n" +
            "    T.bounding_box_xmin, T.bounding_box_ymin, T.bounding_box_xmax, T.bounding_box_ymax, \n" +
            "    T.level_1_grid_desc, T.level_2_grid_desc, T.level_3_grid_desc, T.level_4_grid_desc, T.cells_per_object, \n" +
            // A spatial index takes a filegroup only: on a partition scheme it is aligned with its table
            "    S.is_padded, S.fill_factor, S.allow_row_locks, S.allow_page_locks, CASE WHEN DS.type = 'FG' THEN QUOTENAME(DS.name) END AS data_space \n" +
            "FROM " + getSystemTableName("spatial_indexes") + " S \n" +
            " JOIN " + getSystemTableName("spatial_index_tessellations") + " T ON T.object_id = S.object_id AND T.index_id = S.index_id \n" +
            " JOIN " + getSystemTableName("index_columns") + " IC ON IC.object_id = S.object_id AND IC.index_id = S.index_id \n" +
            " JOIN " + getSystemTableName("columns") + " C ON C.object_id = IC.object_id AND C.column_id = IC.column_id \n" +
            " JOIN " + getSystemTableName("data_spaces") + " DS ON DS.data_space_id = S.data_space_id \n" +
            "WHERE S.object_id = ? AND S.index_id = ?";
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read SQL Server spatial index definition");
             JDBCPreparedStatement dbStat = prepareIndexStatement(session, sql);
             JDBCResultSet dbResult = dbStat.executeQuery()) {
            if (!dbResult.next()) {
                return null;
            }
            String scheme = dbResult.getString("tessellation_scheme");
            StringBuilder ddl = new StringBuilder(" CREATE SPATIAL INDEX ").append(DBUtils.getQuotedIdentifier(this)).append(" ON ")
                .append(getTable().getFullyQualifiedName(DBPEvaluationContext.DDL))
                .append(" ( ").append(dbResult.getString("column_name")).append(" ) ")
                .append("\n\t USING ").append(scheme).append(' ');
            List<String> spatialOptions = new ArrayList<>();
            // GEOMETRY_GRID and GEOMETRY_AUTO_GRID have a bounding box, the geography schemes none
            if (dbResult.getObject("bounding_box_xmin") != null) {
                spatialOptions.add("BOUNDING_BOX = ( " + formatNumber(dbResult.getDouble("bounding_box_xmin")) + ", "
                    + formatNumber(dbResult.getDouble("bounding_box_ymin")) + ", " + formatNumber(dbResult.getDouble("bounding_box_xmax"))
                    + ", " + formatNumber(dbResult.getDouble("bounding_box_ymax")) + " )");
            }
            // The AUTO_GRID schemes choose their own levels and take no GRIDS
            if (dbResult.getString("level_1_grid_desc") != null && !scheme.endsWith("AUTO_GRID")) {
                spatialOptions.add("GRIDS = ( LEVEL_1 = " + dbResult.getString("level_1_grid_desc") + ", LEVEL_2 = "
                    + dbResult.getString("level_2_grid_desc") + ", LEVEL_3 = " + dbResult.getString("level_3_grid_desc") + ", LEVEL_4 = "
                    + dbResult.getString("level_4_grid_desc") + " )");
            }
            spatialOptions.add("CELLS_PER_OBJECT = " + dbResult.getInt("cells_per_object"));
            spatialOptions.addAll(definitionOptions);
            appendStoredOptions(ddl, dbResult, spatialOptions);
            String dataSpace = dbResult.getString("data_space");
            if (dataSpace != null) {
                ddl.append("\n\t ON ").append(dataSpace).append(' ');
            }
            return ddl.toString();
        } catch (SQLException e) {
            throw new DBCException("Error reading spatial index definition", e);
        }
    }

    /**
     * {@code CREATE CLUSTERED COLUMNSTORE INDEX ix ON t [ORDER ( … )]} or {@code CREATE NONCLUSTERED COLUMNSTORE INDEX ix ON t
     * ( [a] , [b] ) [WHERE …]}, with the compression delay and the filegroup or partition scheme. A columnstore index has no
     * key columns and no column direction: its columns are the catalog's included columns, a clustered one has them all.
     */
    @Nullable
    private String readColumnstoreIndexDefinition(@NotNull DBRProgressMonitor monitor, @NotNull List<String> definitionOptions) throws DBCException {
        boolean compressionDelay = getDataSource().isServerVersionAtLeast(SQLServerConstants.SQL_SERVER_2016_VERSION_MAJOR, 0);
        boolean columnOrder = getDataSource().isServerVersionAtLeast(SQLServerConstants.SQL_SERVER_2022_VERSION_MAJOR, 0);
        String sql = "SELECT I.type, I.filter_definition, " + (compressionDelay ? "I.compression_delay" : "NULL AS compression_delay") + ", \n" +
            // A partition scheme is followed by the index's partitioning column, as CREATE INDEX takes it
            "    QUOTENAME(DS.name) + ISNULL('(' + QUOTENAME(PC.name) + ')', '') AS data_space \n" +
            "FROM " + getSystemTableName("indexes") + " I \n" +
            " JOIN " + getSystemTableName("data_spaces") + " DS ON DS.data_space_id = I.data_space_id \n" +
            " LEFT JOIN " + getSystemTableName("index_columns") + " PIC ON PIC.object_id = I.object_id AND PIC.index_id = I.index_id AND PIC.partition_ordinal = 1 \n" +
            " LEFT JOIN " + getSystemTableName("columns") + " PC ON PC.object_id = PIC.object_id AND PC.column_id = PIC.column_id \n" +
            "WHERE I.object_id = ? AND I.index_id = ?";
        String columnsSql = "SELECT QUOTENAME(C.name) AS column_name, " + (columnOrder ? "IC.column_store_order_ordinal" : "0") + " AS order_ordinal \n" +
            "FROM " + getSystemTableName("index_columns") + " IC \n" +
            " JOIN " + getSystemTableName("columns") + " C ON C.object_id = IC.object_id AND C.column_id = IC.column_id \n" +
            "WHERE IC.object_id = ? AND IC.index_id = ? AND IC.is_included_column = 1 \n" +
            "ORDER BY IC.index_column_id";
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read SQL Server columnstore index definition")) {
            List<String> columns = new ArrayList<>();
            // The ORDER columns of an ordered columnstore index, by their position in the order
            Map<Integer, String> orderColumns = new TreeMap<>();
            try (JDBCPreparedStatement dbStat = prepareIndexStatement(session, columnsSql);
                 JDBCResultSet dbResult = dbStat.executeQuery()) {
                while (dbResult.next()) {
                    columns.add(dbResult.getString("column_name"));
                    int ordinal = dbResult.getInt("order_ordinal");
                    if (ordinal > 0) {
                        orderColumns.put(ordinal, dbResult.getString("column_name"));
                    }
                }
            }
            try (JDBCPreparedStatement dbStat = prepareIndexStatement(session, sql);
                 JDBCResultSet dbResult = dbStat.executeQuery()) {
                if (!dbResult.next()) {
                    return null;
                }
                boolean clustered = dbResult.getInt("type") == SQLServerSchema.IndexCache.INDEX_TYPE_CLUSTERED_COLUMNSTORE;
                StringBuilder ddl = new StringBuilder(" CREATE ").append(clustered ? "CLUSTERED" : "NONCLUSTERED")
                    .append(" COLUMNSTORE INDEX ").append(DBUtils.getQuotedIdentifier(this)).append(" ON ")
                    .append(getTable().getFullyQualifiedName(DBPEvaluationContext.DDL)).append(' ');
                // A clustered columnstore index has every column of its table and takes no column list
                if (!clustered) {
                    ddl.append("( ").append(String.join(" , ", columns)).append(" ) ");
                }
                if (!orderColumns.isEmpty()) {
                    ddl.append("\n\t ORDER ( ").append(String.join(" , ", orderColumns.values())).append(" ) ");
                }
                String filter = dbResult.getString("filter_definition");
                if (!CommonUtils.isEmpty(filter)) {
                    ddl.append("\n\t WHERE  ").append(filter);
                }
                List<String> storeOptions = new ArrayList<>();
                if (dbResult.getObject("compression_delay") != null) {
                    storeOptions.add("COMPRESSION_DELAY = " + dbResult.getInt("compression_delay"));
                }
                storeOptions.addAll(definitionOptions);
                if (!storeOptions.isEmpty()) {
                    ddl.append("\n\t WITH ( ").append(String.join(" , ", storeOptions)).append(" ) ");
                }
                ddl.append("\n\t ON ").append(dbResult.getString("data_space")).append(' ');
                return ddl.toString();
            }
        } catch (SQLException e) {
            throw new DBCException("Error reading columnstore index definition", e);
        }
    }

    /**
     * {@code WITH ( … )} of an XML or spatial index: the given options of its kind, then the options the catalog keeps for the
     * index (padding, fill factor when set, row and page locks), so that the index made from it has the same catalog values.
     */
    private static void appendStoredOptions(@NotNull StringBuilder ddl, @NotNull ResultSet dbResult, @NotNull List<String> kindOptions)
        throws SQLException {
        List<String> options = new ArrayList<>(kindOptions);
        options.add("PAD_INDEX = " + (dbResult.getBoolean("is_padded") ? "ON" : "OFF"));
        int fillFactor = dbResult.getInt("fill_factor");
        if (fillFactor != 0) {
            options.add("FILLFACTOR = " + fillFactor);
        }
        options.add("ALLOW_ROW_LOCKS = " + (dbResult.getBoolean("allow_row_locks") ? "ON" : "OFF"));
        options.add("ALLOW_PAGE_LOCKS = " + (dbResult.getBoolean("allow_page_locks") ? "ON" : "OFF"));
        ddl.append("\n\t WITH ( ").append(String.join(" , ", options)).append(" ) ");
    }

    /**
     * A number of the catalog as a literal of the statement: no exponent, no trailing zeros ({@code 500}, {@code -90.5}).
     */
    @NotNull
    private static String formatNumber(double value) {
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    /**
     * A statement of this index's catalog rows: its table's object id and its index id are the two parameters.
     */
    @NotNull
    private JDBCPreparedStatement prepareIndexStatement(@NotNull JDBCSession session, @NotNull String sql) throws SQLException {
        JDBCPreparedStatement dbStat = session.prepareStatement(sql);
        dbStat.setLong(1, getTable().getObjectId());
        dbStat.setLong(2, objectId);
        return dbStat;
    }

    @NotNull
    private String getSystemTableName(@NotNull String name) {
        return SQLServerUtils.getSystemTableName(getDatabase(), name);
    }

    public SQLServerDatabase getDatabase() {
        return getTable().getDatabase();
    }

    @Override
    public void setObjectDefinitionText(String source) {

    }
}
