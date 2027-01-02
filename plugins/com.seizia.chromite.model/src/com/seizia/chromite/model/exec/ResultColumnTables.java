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
package com.seizia.chromite.model.exec;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.MissingObjectReadMonitor;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.parser.SQLResultColumnOrigins;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import org.jkiss.utils.CommonUtils;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * Finds the table column that each column of a query's result is, where that is proven.
 *
 * 설계: 증명은 쿼리 글이 한다({@link SQLResultColumnOrigins}). 드라이버가 준 테이블 이름은 두 가지에만 쓴다.
 * <ul>
 *     <li>글이 말하는 테이블을 확인하는 데: 이름 앞에 스키마가 없으면 실제로 읽은 스키마는 드라이버가 안다(PostgreSQL {@code search_path}, 같은
 *     이름의 임시 테이블). 다른 테이블이면 잇지 않는다. 뷰는 예외다: SQLite는 뷰의 열에 뷰가 읽는 테이블의 이름을 준다.</li>
 *     <li>조인에서 {@code *}의 열이 FROM의 어느 테이블 것인지 고르는 데. FROM에 테이블이 아닌 것이나 뷰가 있으면 그 안의 테이블일 수
 *     있어 고르지 않는다.</li>
 * </ul>
 * 조인에서 테이블 이름 없이 쓴 열은 그 이름을 가진 것이 FROM에 하나뿐이면 그것의 열이다({@link #findNamedSource}). 하나로 정해지지 않으면
 * {@code *}처럼 고른다(USING의 열).
 * 한 테이블이 FROM에 두 번 나오면(자기 조인) 한쪽의 열만 잇는다. 키는 한쪽 행의 것이라 다른 쪽 열을 고치면 화면과 다른 행이 바뀐다.
 * 드라이버가 테이블의 열까지 알려 주면({@link DBCAttributeMetaData#getBaseColumnName}, PostgreSQL) 열은 그것이 증명하고, 글은 행만 증명한다:
 * 테이블을 한 번만 읽는 쿼리에서 한 결과 행에 있는 그 테이블의 열은 모두 한 행의 것이다({@link SQLResultColumnOrigins#isReadOnce}).
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성. 전에는 드라이버의 테이블 이름과 결과 열의 이름만 맞으면 이었다 (작업 1021,
 *   docs/chromite/swing-grid-editing.md "결과 열이 어느 테이블의 열인지")
 * - 2026-12-28 다른 연결이 목록을 읽은 뒤에 만든 테이블은 그 이름 하나를 서버에서 읽음({@link MissingObjectReadMonitor}). 전에는 다시 연결할
 *   때까지 결과를 편집할 수 없었다 (작업 1011, 같은 문서 "다른 연결이 만든 테이블의 결과")
 * - 2027-01-02 드라이버가 알려 주는 테이블의 열도 이음: PostgreSQL에서 하위 쿼리와 CTE를 지난 열 (작업 1027, 같은 문서 "PostgreSQL이 알려 주는 열")
 */
final class ResultColumnTables {

    /**
     * @param columnName name of the column in the table
     */
    record TableColumn(@NotNull DBSEntity table, @NotNull String columnName) {
    }

    private record SourceTable(int source, @NotNull DBSEntity table) {
    }

    private final DBRProgressMonitor monitor;
    // Also reads tables that the lists of the model don't have yet
    private final DBRProgressMonitor readingMonitor;
    private final DBCExecutionContext context;
    private final SQLResultColumnOrigins origins;
    private final List<SQLResultColumnOrigins.Source> sources;
    private final DBSEntity[] tables;
    private final Map<List<Object>, DBSEntity> foundTables = new HashMap<>();

    private ResultColumnTables(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        @NotNull SQLResultColumnOrigins origins
    ) throws DBException {
        this.monitor = monitor;
        this.readingMonitor = monitor.isForceCacheUsage() ? monitor : new MissingObjectReadMonitor(monitor);
        this.context = context;
        this.origins = origins;
        this.sources = origins.getSources();
        this.tables = new DBSEntity[sources.size()];
        for (int i = 0; i < tables.length; i++) {
            // A name without quotes is first read as the server reads it: next to T a table "t" can exist
            DBSEntity table = findTable(sources.get(i), origins::getServerName, true);
            tables[i] = table != null ? table : findTable(sources.get(i), origins::getPlainName, false);
        }
    }

    /**
     * @param query   the query whose text describes the result
     * @param columns all columns of the result
     * @return the table column of each result column, null where it is not proven
     */
    @NotNull
    static TableColumn[] find(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        @NotNull SQLQuery query,
        @NotNull List<? extends DBCAttributeMetaData> columns
    ) throws DBException {
        SQLResultColumnOrigins origins = SQLResultColumnOrigins.read(context.getDataSource(), query);
        if (origins == null) {
            return new TableColumn[columns.size()];
        }
        ResultColumnTables tables = new ResultColumnTables(monitor, context, origins);
        TableColumn[] result = tables.find(columns);
        tables.addBaseColumns(columns, result);
        return result;
    }

    @NotNull
    private TableColumn[] find(@NotNull List<? extends DBCAttributeMetaData> columns) throws DBException {
        TableColumn[] result = new TableColumn[columns.size()];
        SourceTable[] found = new SourceTable[result.length];
        int[] columnCounts = new int[tables.length];
        for (int i = 0; i < result.length; i++) {
            DBCAttributeMetaData column = columns.get(i);
            DBCEntityMetaData reported = column.getEntityMetaData();
            SQLResultColumnOrigins.Origin origin = origins.getOrigin(i, result.length, column.getName(), column.getLabel());
            if (origin == null) {
                continue;
            }
            if (origin.source() != SQLResultColumnOrigins.UNKNOWN_SOURCE) {
                found[i] = reported == null ? getUnreportedTable(origin) : getTable(origin.source(), reported);
            } else if (reported != null) {
                int source = findNamedSource(origin);
                found[i] = source < 0 ? findSource(reported) : getTable(source, reported);
                if (source < 0 && found[i] == null) {
                    // A column of one of the tables, not known of which: the others would look like the only table
                    return new TableColumn[result.length];
                }
            }
            if (found[i] != null) {
                result[i] = new TableColumn(found[i].table, origin.column() == null ? column.getName() : origin.column());
                columnCounts[found[i].source]++;
            }
        }
        for (int i = 0; i < result.length; i++) {
            for (int k = 0; k < result.length && result[i] != null; k++) {
                if (found[k] != null && found[k].table == found[i].table && isRowSource(found[k].source, found[i].source, columnCounts)) {
                    result[i] = null;
                }
            }
        }
        return result;
    }

    /**
     * Adds the table columns that the driver names and the text doesn't prove, except those whose table can give two rows
     * to a row of the result. Next to columns that the text proves only those of their table: a result with the columns of
     * two tables is not edited at all.
     */
    private void addBaseColumns(@NotNull List<? extends DBCAttributeMetaData> columns, @NotNull TableColumn[] result) throws DBException {
        List<DBSEntity> proven = Arrays.stream(result).filter(Objects::nonNull).map(TableColumn::table).toList();
        for (int i = 0; i < result.length; i++) {
            String columnName = columns.get(i).getBaseColumnName();
            DBCEntityMetaData reported = columns.get(i).getEntityMetaData();
            if (result[i] == null && columnName != null && reported != null && origins.isReadOnce(reported.getEntityName())) {
                DBSEntity table = findTable(reported.getCatalogName(), reported.getSchemaName(), reported.getEntityName(), true);
                if (table != null && (proven.isEmpty() || proven.contains(table))) {
                    result[i] = new TableColumn(table, columnName);
                }
            }
        }
    }

    /**
     * For a table that is in the FROM twice: whether its rows are edited as those of the first source and not of the
     * second. The source that gives more columns is taken, else the one that comes first.
     */
    private static boolean isRowSource(int source, int other, @NotNull int[] columnCounts) {
        return source != other && (columnCounts[source] > columnCounts[other] || columnCounts[source] == columnCounts[other] && source < other);
    }

    /**
     * The table of a column for which the driver names none: many drivers never do.
     */
    @Nullable
    private SourceTable getUnreportedTable(@NotNull SQLResultColumnOrigins.Origin origin) {
        // Grouped rows are bound only with the word of the driver: ROLLUP makes rows that are not in the table
        return tables[origin.source()] == null || origin.isValueWord() || origins.isGrouped() || origin.column() == null && tables.length > 1
            ? null : new SourceTable(origin.source(), tables[origin.source()]);
    }

    /**
     * The table of a source, null when the driver names another one for its column.
     */
    @Nullable
    private SourceTable getTable(int source, @NotNull DBCEntityMetaData reported) throws DBException {
        DBSEntity table = tables[source];
        if (isNamed(reported, sources.get(source).getNamePart(0)) && hasContainer(reported)) {
            DBSEntity reportedTable = findTable(reported.getCatalogName(), reported.getSchemaName(), reported.getEntityName(), true);
            if (reportedTable != null || !isIn(table, reported)) {
                table = reportedTable;
            }
        } else if (table != null && !DBUtils.isView(table) && !isNamed(reported, sources.get(source).getNamePart(0))
            && !isNamed(reported, sources.get(source).alias())) {
            table = null;
        }
        return table == null ? null : new SourceTable(source, table);
    }

    /**
     * The only source that has a column of the name written without a table, or -1 when it is not exactly one or the
     * columns of a source are not known. Names are compared without their case: two that differ only in it count as two.
     */
    private int findNamedSource(@NotNull SQLResultColumnOrigins.Origin origin) throws DBException {
        if (origin.column() == null || origin.isHidden()) {
            return -1;
        }
        int found = -1;
        for (int i = 0; i < tables.length; i++) {
            Collection<String> names;
            if (tables[i] != null) {
                names = CommonUtils.safeCollection(tables[i].getAttributes(monitor)).stream().map(DBSEntityAttribute::getName).toList();
            } else {
                names = sources.get(i).columnNames();
            }
            if (names == null) {
                return -1;
            }
            if (names.stream().anyMatch(origin.column()::equalsIgnoreCase)) {
                if (found >= 0) {
                    return -1;
                }
                found = i;
            }
        }
        return found;
    }

    /**
     * The only source that the table named by the driver can be.
     */
    @Nullable
    private SourceTable findSource(@NotNull DBCEntityMetaData reported) throws DBException {
        SourceTable found = null;
        for (int i = 0; i < tables.length; i++) {
            if (tables[i] == null || DBUtils.isView(tables[i])) {
                return null;
            }
            SourceTable table = getTable(i, reported);
            if (table != null) {
                if (found != null) {
                    return null;
                }
                found = table;
            }
        }
        return found;
    }

    private boolean isNamed(@NotNull DBCEntityMetaData reported, @Nullable String name) {
        return name != null && origins.getPlainName(name).equalsIgnoreCase(reported.getEntityName());
    }

    private static boolean hasContainer(@NotNull DBCEntityMetaData table) {
        return !CommonUtils.isEmpty(table.getCatalogName()) || !CommonUtils.isEmpty(table.getSchemaName());
    }

    /**
     * Whether the table is in the schema that the driver names, or in the catalog when it names no schema.
     */
    private static boolean isIn(@Nullable DBSEntity table, @NotNull DBCEntityMetaData reported) {
        String container = CommonUtils.isEmpty(reported.getSchemaName()) ? reported.getCatalogName() : reported.getSchemaName();
        for (DBSObject parent = table == null ? null : table.getParentObject(); parent != null; parent = parent.getParentObject()) {
            if (parent.getName().equalsIgnoreCase(container)) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private DBSEntity findTable(
        @NotNull SQLResultColumnOrigins.Source source,
        @NotNull UnaryOperator<String> reader,
        boolean serverNames
    ) throws DBException {
        String[] names = new String[3];
        for (int i = 0; i < names.length; i++) {
            String part = source.getNamePart(i);
            names[i] = part == null ? null : reader.apply(part);
        }
        if (names[0] == null) {
            return null;
        }
        DBSEntity table = findTable(names[2], names[1], names[0], serverNames);
        // The name before the table is its database where there are no schemas (MySQL)
        return table == null && names[2] == null && names[1] != null ? findTable(names[1], null, names[0], serverNames) : table;
    }

    /**
     * @param serverNames whether the names are as the server has them: only then a table that is not in the lists of the model
     *                    is read. The server is not asked for names that are only tried
     */
    @Nullable
    private DBSEntity findTable(
        @Nullable String catalogName,
        @Nullable String schemaName,
        @NotNull String tableName,
        boolean serverNames
    ) throws DBException {
        List<Object> key = Arrays.asList(catalogName, schemaName, tableName, serverNames);
        if (!foundTables.containsKey(key)) {
            DBSObjectContainer container = DBUtils.getAdapter(DBSObjectContainer.class, context.getDataSource());
            DBSEntity table = null;
            if (container != null) {
                TableName name = new TableName(catalogName, schemaName, tableName);
                table = DBUtils.getEntityFromMetaData(serverNames ? readingMonitor : monitor, context, container, name, false);
                if (table == null) {
                    table = DBUtils.getEntityFromMetaData(monitor, context, container, name, true);
                }
            }
            foundTables.put(key, table);
        }
        return foundTables.get(key);
    }

    private record TableName(@Nullable String getCatalogName, @Nullable String getSchemaName, @NotNull String getEntityName)
        implements DBCEntityMetaData {

        @NotNull
        @Override
        public List<? extends DBCAttributeMetaData> getAttributes() {
            return List.of();
        }
    }
}
