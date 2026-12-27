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

package com.seizia.chromite.model.sql;

import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Database;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Commit;
import net.sf.jsqlparser.statement.CreateFunctionalStatement;
import net.sf.jsqlparser.statement.ParenthesedStatement;
import net.sf.jsqlparser.statement.RollbackStatement;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.alter.Alter;
import net.sf.jsqlparser.statement.alter.sequence.AlterSequence;
import net.sf.jsqlparser.statement.create.function.CreateFunction;
import net.sf.jsqlparser.statement.create.index.CreateIndex;
import net.sf.jsqlparser.statement.create.procedure.CreateProcedure;
import net.sf.jsqlparser.statement.create.schema.CreateSchema;
import net.sf.jsqlparser.statement.create.sequence.CreateSequence;
import net.sf.jsqlparser.statement.create.synonym.CreateSynonym;
import net.sf.jsqlparser.statement.create.table.CreateTable;
import net.sf.jsqlparser.statement.create.view.AlterView;
import net.sf.jsqlparser.statement.create.view.CreateView;
import net.sf.jsqlparser.statement.delete.Delete;
import net.sf.jsqlparser.statement.delete.ParenthesedDelete;
import net.sf.jsqlparser.statement.drop.Drop;
import net.sf.jsqlparser.statement.insert.Insert;
import net.sf.jsqlparser.statement.insert.ParenthesedInsert;
import net.sf.jsqlparser.statement.merge.Merge;
import net.sf.jsqlparser.statement.select.*;
import net.sf.jsqlparser.statement.truncate.Truncate;
import net.sf.jsqlparser.statement.update.ParenthesedUpdate;
import net.sf.jsqlparser.statement.update.Update;
import net.sf.jsqlparser.util.TablesNamesFinder;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCAttributeMetaData;
import com.seizia.chromite.model.exec.DBCEntityMetaData;
import com.seizia.chromite.model.impl.sql.BasicSQLDialect;
import com.seizia.chromite.model.sql.parser.SQLMissingWhereFinder;
import com.seizia.chromite.model.sql.parser.SQLSemanticProcessor;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * SQLQuery
 *
 * 변경 이력:
 * - 2026-11-07 {@link #isTruncate()}: 쿼리 창의 위험한 문 확인이 TRUNCATE도 묻도록 (docs/chromite/swing-sql-exec-safety.md)
 * - 2026-11-15 WITH 절의 쿼리 이름을 FROM에서 읽는 SELECT는 단일 원본 테이블이 없음. 결과 그리드가 그 이름을 기본 스키마의
 *   같은 이름 테이블에 묶어 편집이 그 테이블에 쓰던 결함(앱 변경 #121, docs/chromite/swing-frontend.md "결과 그리드의 테이블 묶기")
 * - 2026-11-17 문장 접두어({@link SQLDialect#getStatementPrefixLength}): 접두어가 있는 문장은 접두어를 뺀 본문으로 종류·변경 여부·위험 판단을
 *   정한다. 전에는 접두어 때문에 파싱이 실패해 UNKNOWN이 되어 WHERE 없는 DELETE·DROP·TRUNCATE도 실행 전 확인 없이 나갔다.
 *   본문의 파싱 결과는 판단에만 쓰고 {@link #getStatement()}·단일 원본 테이블·선택 항목은 비워 둔다: 다시 쓰는 코드(행 수, 필터, 페이지,
 *   결과 편집)가 접두어를 잃은 문장을 만들지 않게(앱 변경 #139, docs/chromite/swing-sql-exec-safety.md "문장 접두어")
 * - 2026-11-17 {@link #hasSubqueryForm()}: 접두어가 있는 SELECT를 방언의 하위 질의 형태로 감쌀 수 있는지. 다시 읽기(행 수, 필터, 정렬,
 *   다시 실행해 내보내기)가 이것으로 허용·차단을 정한다(앱 변경 #139 작업 6b, docs/chromite/shardsphere.md "접두어 문장 다시 읽기")
 * - 2026-12-26 {@link #isDeleteUpdateDangerous}가 WITH 안의 WHERE 없는 DELETE·UPDATE도 봄. 본문의 종류만 보아 PostgreSQL
 *   {@code WITH x AS (DELETE FROM t RETURNING id) SELECT …}가 확인 없이 모든 행을 지웠다 (작업 730, docs/chromite/swing-sql-exec-safety.md)
 * - 2026-12-26 {@link #getDeleteUpdateWithoutWhere}: 확인 질문이 주 문장(SELECT)이 아니라 WHERE 없는 문장의 종류를 적도록 (작업 733)
 * - 2026-12-27 {@link #getDeleteUpdateWithoutWhere}: 파서가 읽지 못하는 글은 토큰으로 봄({@link SQLMissingWhereFinder}). 조인한 T-SQL
 *   {@code DELETE FROM a FROM …} 등이 확인 없이 모든 짝의 행을 지웠다 (작업 775, docs/chromite/swing-sql-exec-safety.md)
 * - 2026-12-27 {@link #hasOpenBlock}: 스크립트가 끝날 때까지 블록이나 괄호가 닫히지 않은 문장 (작업 862,
 *   docs/chromite/swing-query-commands.md "SQLite 스크립트 나누기")
 */
public class SQLQuery implements SQLScriptElement {

    private static final Log log = Log.getLog(SQLQuery.class);

    private static final Pattern QUERY_TITLE_PATTERN = Pattern.compile("^\\s*(?:--|//|/\\*)\\s*(?:name|title)\\s*:\\s*(.+)$", Pattern.CASE_INSENSITIVE | Pattern.MULTILINE);

    @Nullable
    private final DBPDataSource dataSource;
    @NotNull
    private String originalText;
    private boolean originalRepresentsOneStatement;

    private Boolean isEndsWithDelimiter = null;
    @NotNull
    private String text;
    private boolean representsOneStatement;
    private int offset;
    private int length;
    private boolean hasVariableKeyword;
    private boolean hasOpenBlock;
    private Object data;
    private int resultsOffset = -1;
    private int resultsMaxRows = -1;
    @Nullable
    private List<SQLQueryParameter> parameters;

    private Throwable parseError;
    private boolean parsed = false;
    @NotNull
    private SQLQueryType type;
    private Statement statement;
    // The parsed statement the kind and the danger flags are read from: the statement, or the body of a prefixed one
    private Statement classifiedStatement;
    private int statementPrefixLength;
    private SQLObjectOperation objectOperation;
    private SingleTableMeta singleTableMeta, rawSingleTableMetadata;
    private List<SQLSelectItem> selectItems;
    private String queryTitle;
    private String extraErrorMessage;
    private final List<String> allSelectEntitiesNames = new ArrayList<>();

    public SQLQuery(@Nullable DBPDataSource dataSource, @NotNull String text) {
        this(dataSource, text, 0, text.length());
    }

    /**
     * Copy constructor.
     * Copies query state but sets a new query string that represents a boundary-preserving derivation of the source
     * query. The {@code preserveOriginal} parameter only controls which text and statement-cardinality state are
     * restored by {@link #reset()}.
     */
    public SQLQuery(@Nullable DBPDataSource dataSource, @NotNull String text, @NotNull SQLQuery sourceQuery) {
        this(dataSource, text, sourceQuery, true);
    }

    public SQLQuery(@Nullable DBPDataSource dataSource, @NotNull String text, @NotNull SQLQuery sourceQuery, boolean preserveOriginal) {
        this(dataSource, text, sourceQuery.offset, sourceQuery.length);
        if (preserveOriginal) {
            this.originalText = sourceQuery.originalText;
            this.originalRepresentsOneStatement = sourceQuery.originalRepresentsOneStatement;
        } else {
            this.originalRepresentsOneStatement = sourceQuery.representsOneStatement;
        }
        this.representsOneStatement = sourceQuery.representsOneStatement;
        this.parameters = sourceQuery.parameters;
        this.data = sourceQuery.data;
        this.isEndsWithDelimiter = sourceQuery.isEndsWithDelimiter;
        this.hasVariableKeyword = sourceQuery.hasVariableKeyword;
        this.hasOpenBlock = sourceQuery.hasOpenBlock;
    }

    public SQLQuery(@Nullable DBPDataSource dataSource, @NotNull String text, int offset, int length) {
        this.dataSource = dataSource;
        this.originalText = this.text = text;
        this.offset = offset;
        this.length = length;
        this.type = SQLQueryType.UNKNOWN;

        queryTitle = extractQueryTitle(text);
    }

    @Nullable
    private static String extractQueryTitle(@NotNull String text) {
        final Matcher matcher = QUERY_TITLE_PATTERN.matcher(text);
        if (matcher.find()) {
            return matcher.group(1).trim();
        }
        return null;
    }

    @Nullable
    @Override
    public DBPDataSource getDataSource() {
        return dataSource;
    }

    @NotNull
    public List<SQLScriptElement> getScriptElements() {
        return List.of(this);
    }

    private void parseQuery() {
        if (parsed) {
            return;
        }
        parsed = true;
        try {
            if (CommonUtils.isEmpty(text)) {
                this.statement = null;
                this.parseError = new DBException("Empty query");
                return;
            }
            SQLDialect dialect = dataSource == null ? null : dataSource.getSQLDialect();
            statementPrefixLength = dialect == null ? 0 : Math.max(0, Math.min(text.length(), dialect.getStatementPrefixLength(text)));
            statement = SQLSemanticProcessor.parseQuery(dialect, text.substring(statementPrefixLength));
            if (statement instanceof Select) {
                type = SQLQueryType.SELECT;
                if (statement instanceof PlainSelect plainSelect) {
                    // Detect single source table (no joins, no group by, no sub-selects)
                    FromItem fromItem = plainSelect.getFromItem();
                    if (fromItem instanceof Table fromTable && isPotentiallySingleSourceSelect(plainSelect)
                        && !isWithQueryName(plainSelect, fromTable)) {
                        boolean hasSubSelects = false;
                        boolean hasDirectSelects = false;
                        for (SelectItem<?> si : plainSelect.getSelectItems()) {
                            if (si.getExpression() instanceof ParenthesedSelect) {
                                hasSubSelects = true;
                            } else if (si.getExpression() instanceof Column) {
                                hasDirectSelects = true;
                            }
                        }
                        if (hasDirectSelects || !hasSubSelects) {
                            fillSingleSource(fromTable);
                        }
                    }
                    if (!CommonUtils.isEmpty(plainSelect.getJoins()) && fromItem instanceof Table) {
                        createTargetName(plainSelect, (Table) fromItem);
                    }
                    // Extract select items info
                    final List<SQLSelectItem> items = CommonUtils.safeList(plainSelect.getSelectItems()).stream()
                        .filter(this::isValidSelectItem)
                        .map(item -> new SQLSelectItem(this, item))
                        .collect(Collectors.toList());
                    if (!items.isEmpty()) {
                        selectItems = items;
                    }
                }
            } else if (statement instanceof Insert insert) {
                type = SQLQueryType.INSERT;
                fillSingleSource(insert.getTable());
            } else if (statement instanceof Update update) {
                type = SQLQueryType.UPDATE;
                Table table = update.getTable();
                if (table != null) {
                    fillSingleSource(table);
                }
            } else if (statement instanceof Delete delete) {
                type = SQLQueryType.DELETE;
                if (delete.getTable() != null) {
                    fillSingleSource(delete.getTable());
                } else {
                    List<Table> tables = delete.getTables();
                    if (tables != null && tables.size() == 1) {
                        fillSingleSource(tables.get(0));
                    }
                }
            } else if (statement instanceof Alter alter) {
                type = SQLQueryType.DDL;
                fillSingleSource(alter.getTable());
                setObjectOperation(SQLObjectOperation.Operation.ALTER, SQLObjectOperation.ObjectKind.TABLE, alter.getTable());
            } else if (statement instanceof CreateTable createTable) {
                type = SQLQueryType.DDL;
                fillSingleSource(createTable.getTable());
                setObjectOperation(SQLObjectOperation.Operation.CREATE, SQLObjectOperation.ObjectKind.TABLE, createTable.getTable());
            } else if (statement instanceof CreateView createView) {
                type = SQLQueryType.DDL;
                fillSingleSource(createView.getView());
                setObjectOperation(SQLObjectOperation.Operation.CREATE, SQLObjectOperation.ObjectKind.VIEW, createView.getView());
            } else if (statement instanceof CreateIndex createIndex) {
                type = SQLQueryType.DDL;
                setObjectOperation(
                    SQLObjectOperation.Operation.CREATE,
                    SQLObjectOperation.ObjectKind.INDEX,
                    getIndexNameParts(createIndex)
                );
            } else if (statement instanceof Drop drop) {
                type = SQLQueryType.DDL;
                SQLObjectOperation.ObjectKind objectKind = getDdlObjectKind(drop.getType());
                if (objectKind == SQLObjectOperation.ObjectKind.TABLE || objectKind == SQLObjectOperation.ObjectKind.VIEW) {
                    fillSingleSource(drop.getName());
                }
                setObjectOperation(SQLObjectOperation.Operation.DROP, objectKind, getNameParts(drop.getName()));
            } else if (statement instanceof CreateFunction createFunction) {
                type = SQLQueryType.DDL;
                setObjectOperation(
                    SQLObjectOperation.Operation.CREATE,
                    SQLObjectOperation.ObjectKind.FUNCTION,
                    getFunctionalNameParts(createFunction)
                );
            } else if (statement instanceof CreateProcedure createProcedure) {
                type = SQLQueryType.DDL;
                setObjectOperation(
                    SQLObjectOperation.Operation.CREATE,
                    SQLObjectOperation.ObjectKind.PROCEDURE,
                    getFunctionalNameParts(createProcedure)
                );
            } else if (statement instanceof CreateSequence createSequence) {
                type = SQLQueryType.DDL;
                var sequence = createSequence.getSequence();
                if (sequence != null) {
                    setObjectOperation(
                        SQLObjectOperation.Operation.CREATE,
                        SQLObjectOperation.ObjectKind.SEQUENCE,
                        getNameParts(sequence.getDatabase(), sequence.getSchemaName(), sequence.getName())
                    );
                }
            } else if (statement instanceof CreateSynonym createSynonym) {
                type = SQLQueryType.DDL;
                var synonym = createSynonym.getSynonym();
                if (synonym != null) {
                    setObjectOperation(
                        SQLObjectOperation.Operation.CREATE,
                        SQLObjectOperation.ObjectKind.SYNONYM,
                        getNameParts(synonym.getDatabase(), synonym.getSchemaName(), synonym.getName())
                    );
                }
            } else if (statement instanceof AlterView alterView) {
                type = SQLQueryType.DDL;
                fillSingleSource(alterView.getView());
                setObjectOperation(SQLObjectOperation.Operation.ALTER, SQLObjectOperation.ObjectKind.VIEW, alterView.getView());
            } else if (statement instanceof AlterSequence alterSequence) {
                type = SQLQueryType.DDL;
                var sequence = alterSequence.getSequence();
                if (sequence != null) {
                    setObjectOperation(
                        SQLObjectOperation.Operation.ALTER,
                        SQLObjectOperation.ObjectKind.SEQUENCE,
                        getNameParts(sequence.getDatabase(), sequence.getSchemaName(), sequence.getName())
                    );
                }
            } else if (statement instanceof CreateSchema createSchema) {
                type = SQLQueryType.DDL;
                setObjectOperation(
                    SQLObjectOperation.Operation.CREATE,
                    SQLObjectOperation.ObjectKind.SCHEMA,
                    getNameParts(createSchema.getSchemaName())
                );
            } else if (statement instanceof Merge) {
                type = SQLQueryType.MERGE;
            } else if (statement instanceof Commit) {
                type = SQLQueryType.COMMIT;
            } else if (statement instanceof RollbackStatement rollback) {
                // ROLLBACK TO [SAVEPOINT] name keeps the transaction open, so it must not be treated as a full rollback
                type = rollback.getSavepointName() == null ? SQLQueryType.ROLLBACK : SQLQueryType.UNKNOWN;
            } else {
                type = SQLQueryType.UNKNOWN;
            }
        } catch (Throwable e) {
            if (objectOperation == null) {
                this.type = SQLQueryType.UNKNOWN;
            } else {
                this.type = SQLQueryType.DDL;
            }
            this.parseError = e;
            //log.debug("Error parsing SQL query [" + query + "]:" + CommonUtils.getRootCause(e).getMessage());
        }
        classifiedStatement = statement;
        if (statementPrefixLength > 0) {
            keepPrefixedStatementForClassificationOnly();
        }
    }

    /**
     * A statement with a prefix ({@link SQLDialect#getStatementPrefixLength}) is classified by its body, but nothing that
     * rewrites or re-reads the statement may use the body: the rewritten text would lose the prefix and run elsewhere
     * (count, filter and paging wrappers, the result grid's table binding that generates UPDATE/DELETE, limits). So the
     * parsed statement, the single source table and the select items stay unset, as for a statement the parser could not
     * read, and only the kind, the object operation and the danger flags come from the body. The count, filter and order
     * rewrites wrap the whole text in the dialect's subquery form instead ({@link #hasSubqueryForm()}). A prefixed COMMIT or
     * ROLLBACK stays UNKNOWN: the query window ends the whole session's transaction after a COMMIT/ROLLBACK statement,
     * which must not follow one that the prefix limits to some nodes.
     */
    private void keepPrefixedStatementForClassificationOnly() {
        statement = null;
        singleTableMeta = null;
        rawSingleTableMetadata = null;
        selectItems = null;
        allSelectEntitiesNames.clear();
        if (type == SQLQueryType.COMMIT || type == SQLQueryType.ROLLBACK) {
            type = SQLQueryType.UNKNOWN;
        }
    }

    private boolean isValidSelectItem(@NotNull SelectItem<?> item) {
        // Workaround for JSQLParser not respecting the `#` comment in MySQL and treating them as valid values
        if (dataSource != null) {
            final Expression expr = item.getExpression();
            if (expr instanceof Column) {
                final String name = CommonUtils.trim(((Column) expr).getColumnName());
                if (CommonUtils.isNotEmpty(name)) {
                    for (String comment : dataSource.getSQLDialect().getSingleLineComments()) {
                        if (name.startsWith(comment)) {
                            return false;
                        }
                    }
                }
            }
        }

        return true;
    }

    private boolean isPotentiallySingleSourceSelect(PlainSelect plainSelect) {
        return CommonUtils.isEmpty(plainSelect.getJoins()) &&
            (plainSelect.getGroupBy() == null || CommonUtils.isEmpty(plainSelect.getGroupBy().getGroupByExpressionList())) &&
            CommonUtils.isEmpty(plainSelect.getIntoTables());
    }

    /**
     * Whether the FROM name is a query of the statement's WITH clause, not a table. The result grid looks the single
     * source up by name in the default schema, where a table with the same name would be edited instead (#121).
     * Names are compared ignoring case and quotes: a false match only leaves the result without a single source.
     */
    private static boolean isWithQueryName(@NotNull PlainSelect plainSelect, @NotNull Table fromTable) {
        if (fromTable.getSchemaName() != null || (fromTable.getDatabase() != null && fromTable.getDatabase().getDatabaseName() != null)) {
            return false;
        }
        String tableName = fromTable.getUnquotedName();
        for (WithItem<?> withItem : CommonUtils.safeList(plainSelect.getWithItemsList())) {
            if (tableName != null && tableName.equalsIgnoreCase(withItem.getUnquotedAliasName())) {
                return true;
            }
        }
        return false;
    }

    private void fillSingleSource(@Nullable Table fromItem) {
        if (fromItem != null) {
            fillSingleSource(fromItem.getDatabase(), fromItem.getSchemaName(), fromItem.getName());
        }
    }

    private void fillSingleSource(@Nullable Database database, @Nullable String schemaName, @Nullable String entityName) {
        if (entityName != null) {
            rawSingleTableMetadata = new SingleTableMeta(
                database == null ? null : database.getDatabaseName(),
                schemaName,
                entityName
            );
            singleTableMeta = createUnquotedTableMetaData(rawSingleTableMetadata);
        }
    }

    private void setObjectOperation(
        @NotNull SQLObjectOperation.Operation operation,
        @NotNull SQLObjectOperation.ObjectKind objectKind,
        @Nullable Table table
    ) {
        setObjectOperation(operation, objectKind, getNameParts(table));
    }

    private void setObjectOperation(
        @NotNull SQLObjectOperation.Operation operation,
        @NotNull SQLObjectOperation.ObjectKind objectKind,
        @NotNull List<String> nameParts
    ) {
        if (!nameParts.isEmpty()) {
            objectOperation = new SQLObjectOperation(operation, objectKind, nameParts);
        }
    }

    @NotNull
    private List<String> getIndexNameParts(@NotNull CreateIndex createIndex) {
        List<String> indexNameParts = createIndex.getIndex() == null ?
            List.of() : CommonUtils.safeList(createIndex.getIndex().getNameParts());
        if (indexNameParts.size() != 1) {
            return indexNameParts;
        }
        List<String> tableNameParts = getNameParts(createIndex.getTable());
        if (tableNameParts.size() <= 1) {
            return indexNameParts;
        }
        List<String> qualifiedIndexName = new ArrayList<>(tableNameParts.size());
        qualifiedIndexName.addAll(tableNameParts.subList(0, tableNameParts.size() - 1));
        qualifiedIndexName.add(indexNameParts.getFirst());
        return List.copyOf(qualifiedIndexName);
    }

    @NotNull
    private List<String> getFunctionalNameParts(@NotNull CreateFunctionalStatement statement) {
        List<String> declarationParts = statement.getFunctionDeclarationParts();
        return CommonUtils.isEmpty(declarationParts) ? List.of() : getNameParts(declarationParts.get(0));
    }

    @NotNull
    private List<String> getNameParts(@Nullable Table table) {
        if (table == null) {
            return List.of();
        }
        return getNameParts(table.getDatabase(), table.getSchemaName(), table.getName());
    }

    @NotNull
    private static List<String> getNameParts(
        @Nullable Database database,
        @Nullable String schemaName,
        @Nullable String entityName
    ) {
        List<String> result = new ArrayList<>(3);
        if (database != null && database.getDatabaseName() != null) {
            result.add(database.getDatabaseName());
        }
        if (schemaName != null) {
            result.add(schemaName);
        }
        if (entityName != null) {
            result.add(entityName);
        }
        return List.copyOf(result);
    }

    @NotNull
    private List<String> getNameParts(@Nullable String qualifiedName) {
        if (qualifiedName == null) {
            return List.of();
        }
        SQLDialect dialect = dataSource == null ? BasicSQLDialect.INSTANCE : dataSource.getSQLDialect();
        String[][] quoteStrings = dialect.getIdentifierQuoteStrings();
        if (quoteStrings == null) {
            quoteStrings = BasicSQLDialect.DEFAULT_IDENTIFIER_QUOTES;
        }
        return List.of(SQLUtils.splitFullIdentifier(
            qualifiedName,
            String.valueOf(dialect.getStructSeparator()),
            quoteStrings,
            true
        ));
    }

    @NotNull
    private static SQLObjectOperation.ObjectKind getDdlObjectKind(@Nullable String type) {
        if (type != null) {
            try {
                return SQLObjectOperation.ObjectKind.valueOf(type.toUpperCase(java.util.Locale.ENGLISH));
            } catch (IllegalArgumentException ignored) {
                // Vendor-specific kinds remain valid object operations.
            }
        }
        return SQLObjectOperation.ObjectKind.OTHER;
    }

    SingleTableMeta createTableMetaData(Table fromItem) {
        return createUnquotedTableMetaData(createOriginalSourceTableMetaData(fromItem));
    }

    @NotNull
    private SingleTableMeta createOriginalSourceTableMetaData(@NotNull Table fromItem) {
        Database database = fromItem.getDatabase();
        String catalogName = database == null ? null : database.getDatabaseName();
        String schemaName = fromItem.getSchemaName();
        String tableName = fromItem.getName();
        return new SingleTableMeta(catalogName, schemaName, tableName);
    }

    private SingleTableMeta createUnquotedTableMetaData(SingleTableMeta tableMeta) {
        return new SingleTableMeta(
            unquoteIdentifier(tableMeta.getCatalogName()),
            unquoteIdentifier(tableMeta.getSchemaName()),
            unquoteIdentifier(tableMeta.getEntityName()));
    }

    private String unquoteIdentifier(String name) {
        if (name == null) {
            return null;
        }
        SQLDialect dialect = dataSource == null ? BasicSQLDialect.INSTANCE : dataSource.getSQLDialect();
        return dialect.getUnquotedIdentifier(name);
    }

    /**
     * Plain select is a SELECT statement without INTO clause, without LIMIT or TOP modifiers
     *
     * @return true is this query is a plain select
     */
    public boolean isPlainSelect() {
        parseQuery();
        if (statement instanceof PlainSelect plainSelect) {
            return CommonUtils.isEmpty(plainSelect.getIntoTables()) &&
                plainSelect.getLimit() == null &&
                plainSelect.getTop() == null &&
                plainSelect.getForMode() == null;
        }
        return false;
    }

    public SQLSelectItem getSelectItem(String name) {
        if (selectItems == null) {
            return null;
        }
        for (SQLSelectItem item : selectItems) {
            if (item.getName().equals(name)) {
                return item;
            }
        }
        return null;
    }

    public int getSelectItemCount() {
        return selectItems == null ? 0 : selectItems.size();
    }

    public SQLSelectItem getSelectItem(int index) {
        return selectItems == null || selectItems.size() <= index ? null : selectItems.get(index);
    }

    public int getSelectItemAsteriskIndex() {
        if (selectItems != null) {
            for (int i = 0; i < selectItems.size(); i++) {
                SQLSelectItem item = selectItems.get(i);
                if (item.getName().contains("*")) {
                    return i;
                }
            }
        }
        return -1;
    }

    /**
     * Sometime we want to know all source containers names from the query if it is Select statement and it has JOINs.
     * For the data transfer target file name, as example.
     * Contains only entities names without schema/catalog identifiers.
     *
     * @param plainSelect plain Select class
     */
    private void createTargetName(@NotNull PlainSelect plainSelect, @NotNull Table fromItem) {
        String fromItemName = fromItem.getName();
        if (CommonUtils.isNotEmpty(fromItemName)) {
            allSelectEntitiesNames.add(fromItemName);
        }
        List<Join> joins = plainSelect.getJoins();
        for (Join join : joins) {
            FromItem rightItem = join.getRightItem();
            if (rightItem instanceof Table) {
                String name = ((Table) rightItem).getName();
                if (CommonUtils.isNotEmpty(name)) {
                    allSelectEntitiesNames.add(name);
                }
            }
        }
    }

    @NotNull
    public List<String> getAllSelectEntitiesNames() {
        return allSelectEntitiesNames;
    }

    /**
     * Returns the baseline query text that {@link #reset()} restores as the current text.
     */
    @NotNull
    public String getOriginalText() {
        return originalText;
    }

    /**
     * Sets the baseline query text that subsequent calls to {@link #reset()} restore, while preserving the baseline's
     * existing statement-cardinality state.
     * <p>
     * Use {@link #setOriginalText(String, boolean)} when the replacement establishes or changes whether the original
     * text is known to represent one logical statement.
     */
    public void setOriginalText(@NotNull String originalText) {
        setOriginalText(originalText, originalRepresentsOneStatement);
    }

    /**
     * Sets the baseline query text and statement-cardinality state that subsequent calls to {@link #reset()} restore.
     *
     * @param representsOneStatement {@code true} when the replacement is known to represent one logical statement;
     *     {@code false} when its statement cardinality is unknown
     */
    public void setOriginalText(@NotNull String originalText, boolean representsOneStatement) {
        this.originalText = originalText;
        this.originalRepresentsOneStatement = representsOneStatement;
    }

    @NotNull
    public String getText() {
        return text;
    }

    /**
     * Replaces the current query text while preserving its existing statement-cardinality state.
     * <p>
     * Use {@link #setText(String, boolean)} when the replacement establishes or changes whether the text is known to
     * represent one logical statement.
     */
    public void setText(@NotNull String text) {
        setText(text, representsOneStatement);
    }

    /**
     * Replaces the current query text and explicitly records its statement-cardinality state.
     *
     * @param representsOneStatement {@code true} when the replacement is known to represent one logical statement;
     *     {@code false} when its statement cardinality is unknown
     */
    public void setText(@NotNull String text, boolean representsOneStatement) {
        this.text = text;
        this.representsOneStatement = representsOneStatement;
        this.queryTitle = extractQueryTitle(text);
        resetParsedState();
    }

    public String getQueryTitle() {
        return queryTitle;
    }

    @Nullable
    public Statement getStatement() {
        parseQuery();
        return statement;
    }

    public Throwable getParseError() {
        return parseError;
    }

    @Nullable
    public List<SQLQueryParameter> getParameters() {
        return parameters;
    }

    public int getOffset() {
        return offset;
    }

    public void setOffset(int offset) {
        this.offset = offset;
    }

    public int getLength() {
        return length;
    }

    public void setLength(int length) {
        this.length = length;
    }

    public boolean hasVariableKeyword() {
        return this.hasVariableKeyword;
    }

    public void setHasVariableKeyword(boolean hasVariableKeyword) {
        this.hasVariableKeyword = hasVariableKeyword;
    }

    /**
     * Whether the script ended before a block or a bracket of the statement did: the statement may hold the ones after it.
     */
    public boolean hasOpenBlock() {
        return this.hasOpenBlock;
    }

    public void setHasOpenBlock(boolean hasOpenBlock) {
        this.hasOpenBlock = hasOpenBlock;
    }

    /**
     * User defined data object. May be used to identify statements.
     *
     * @return data or null
     */
    public Object getData() {
        return data;
    }

    public void setData(Object data) {
        this.data = data;
    }

    public Boolean isEndsWithDelimiter() {
        return this.isEndsWithDelimiter;
    }

    /**
     * Returns whether the current query text represents one logical execution statement.
     * <p>
     * A statement may be compound, such as a procedure, function, package, or anonymous block, and may contain
     * internal statement delimiters. Therefore, this property does not indicate that the text contains no delimiters.
     * <p>
     * A {@code true} value means that the query was extracted as one statement by the SQL script parser or was produced
     * by a transformation known to preserve one-statement cardinality. A {@code false} value means that one-statement
     * cardinality is not known; it does not necessarily mean that the text contains multiple statements.
     * <p>
     * Processing that requires individual statements may use the query directly when this method returns {@code true}.
     * Otherwise it must first apply statement separation according to the active SQL syntax settings.
     */
    public boolean representsOneStatement() {
        return representsOneStatement;
    }

    /**
     * Records whether the SQL script parser found a delimiter at the end of this query. Calling this method also marks
     * the query text and its original text as representing one logical statement, regardless of the supplied value.
     */
    public void setEndsWithDelimiter(boolean value) {
        this.isEndsWithDelimiter = value;
        this.representsOneStatement = true;
        this.originalRepresentsOneStatement = true;
    }

    @NotNull
    public SQLQueryType getType() {
        parseQuery();
        return type;
    }

    public DBCEntityMetaData getEntityMetadata(boolean raw) {
        parseQuery();
        return raw ? rawSingleTableMetadata : singleTableMeta;
    }

    @Nullable
    public SQLObjectOperation getObjectOperation() {
        parseQuery();
        return objectOperation;
    }

    public void setParameters(@Nullable List<SQLQueryParameter> parameters) {
        this.parameters = parameters;
    }

    /**
     * Restores the current query text and statement-cardinality state from the baseline configured through
     * {@link #setOriginalText(String)} or {@link #setOriginalText(String, boolean)}, and clears parsed state derived
     * from the replaced current text.
     */
    public void reset() {
        this.text = this.originalText;
        this.representsOneStatement = this.originalRepresentsOneStatement;
        this.queryTitle = extractQueryTitle(originalText);
        resetParsedState();
        if (this.parameters != null) {
            setParameters(this.parameters);
        }
    }

    @Override
    public String toString() {
        return text;
    }

    public String getExtraErrorMessage() {
        return extraErrorMessage;
    }

    public void addExtraErrorMessage(String extraErrorMessage) {
        if (CommonUtils.isEmpty(this.extraErrorMessage)) {
            this.extraErrorMessage = extraErrorMessage;
        } else {
            this.extraErrorMessage = this.extraErrorMessage + System.lineSeparator() + extraErrorMessage;
        }
    }

    /**
     * Overrides results offset/limit for this particular query
     */
    public void setResultSetLimit(int rowOffset, int maxRows) {
        this.resultsOffset = rowOffset;
        this.resultsMaxRows = maxRows;
    }

    public int getResultsOffset() {
        return resultsOffset;
    }

    public int getResultsMaxRows() {
        return resultsMaxRows;
    }

    /**
     * The length of the statement prefix the dialect found at the start of the text ({@link SQLDialect#getStatementPrefixLength}),
     * 0 if none. The kind and the danger flags describe the statement after the prefix; {@link #getStatement()} is null
     * for a prefixed statement, so that nothing rewrites it without its prefix.
     */
    public int getStatementPrefixLength() {
        parseQuery();
        return statementPrefixLength;
    }

    /**
     * Whether the rewrites that put the statement in a subquery (row count, filters, order, value lists) can read it: a
     * statement without a prefix as before, a prefixed one only when the dialect gives its subquery form
     * ({@link SQLDialect#getPrefixedStatementSubquery}).
     */
    public boolean hasSubqueryForm() {
        if (getStatementPrefixLength() == 0) {
            return true;
        }
        return dataSource != null && dataSource.getSQLDialect().getPrefixedStatementSubquery(text) != null;
    }

    /**
     * Whether the statement is a DELETE or UPDATE without WHERE, or has one in its WITH list (PostgreSQL runs it whatever
     * the main statement is).
     */
    public boolean isDeleteUpdateDangerous() {
        return getDeleteUpdateWithoutWhere() != null;
    }

    /**
     * The kind of the statement that makes {@link #isDeleteUpdateDangerous} true: DELETE or UPDATE, the main statement's
     * before one of its WITH list; null when there is none.
     */
    @Nullable
    public SQLQueryType getDeleteUpdateWithoutWhere() {
        parseQuery();
        if (parseError != null && !CommonUtils.isEmpty(text)) {
            return SQLMissingWhereFinder.find(dataSource == null ? null : dataSource.getSQLDialect(), text.substring(statementPrefixLength));
        }
        return findDeleteUpdateWithoutWhere(classifiedStatement);
    }

    @Nullable
    private static SQLQueryType findDeleteUpdateWithoutWhere(@Nullable Statement statement) {
        // The statement in the parentheses of a WITH item is in a wrapper, which has no WHERE of its own
        Statement body = switch (statement) {
            case ParenthesedDelete parenthesed -> parenthesed.getDelete();
            case ParenthesedUpdate parenthesed -> parenthesed.getUpdate();
            case ParenthesedInsert parenthesed -> parenthesed.getInsert();
            case null, default -> statement;
        };
        List<WithItem<?>> withItems = switch (body) {
            case Delete delete -> delete.getWithItemsList();
            case Update update -> update.getWithItemsList();
            case Insert insert -> insert.getWithItemsList();
            case Merge merge -> merge.getWithItemsList();
            case Select select -> select.getWithItemsList();
            case null, default -> null;
        };
        if (body instanceof Delete delete && delete.getWhere() == null) {
            return SQLQueryType.DELETE;
        }
        if (body instanceof Update update && update.getWhere() == null) {
            return SQLQueryType.UPDATE;
        }
        return withItems == null ? null : withItems.stream()
            .map(item -> findDeleteUpdateWithoutWhere(item.getParenthesedStatement()))
            .filter(Objects::nonNull)
            .findFirst()
            .orElse(null);
    }

    /**
     * TRUNCATE removes every row of the table, like DELETE without WHERE; MySQL, MariaDB and Oracle also commit it
     * implicitly, so it cannot be rolled back.
     */
    public boolean isTruncate() {
        parseQuery();
        return classifiedStatement instanceof Truncate;
    }

    public boolean isDropDangerous() {
        parseQuery();
        return objectOperation != null && objectOperation.operation() == SQLObjectOperation.Operation.DROP || classifiedStatement != null &&
            classifiedStatement instanceof Drop dropStatement &&
            dropStatement.getName() != null
            && dropStatement.getType() != null;
    }

    public boolean isModifying() {
        if (getType() == SQLQueryType.UNKNOWN) {
            return false;
        }
        if (classifiedStatement instanceof Select) {
            return isMutatingStatement() ||
                classifiedStatement instanceof PlainSelect plainSelect && plainSelect.getForMode() != null;
        }
        return true;
    }

    public boolean isMutatingStatement() {
        parseQuery();
        if (classifiedStatement instanceof Select) {
            SelectMutationVisitor visitor = new SelectMutationVisitor();
            try {
                visitor.getTables(classifiedStatement);
            } catch (Throwable e) {
                log.trace("Error while evaluating whether given query is mutating.", e);
            }
            return visitor.isMutating();
        }
        return objectOperation != null || classifiedStatement != null &&
            (classifiedStatement instanceof Drop || classifiedStatement instanceof Delete || classifiedStatement instanceof Update ||
            classifiedStatement instanceof Insert || classifiedStatement instanceof CreateTable || classifiedStatement instanceof CreateIndex ||
            classifiedStatement instanceof CreateView || classifiedStatement instanceof CreateFunction || classifiedStatement instanceof CreateProcedure ||
            classifiedStatement instanceof CreateSchema || classifiedStatement instanceof CreateSequence || classifiedStatement instanceof CreateSynonym ||
            classifiedStatement instanceof Alter || classifiedStatement instanceof AlterView || classifiedStatement instanceof AlterSequence ||
            classifiedStatement instanceof Merge);
    }

    private void resetParsedState() {
        parsed = false;
        parseError = null;
        type = SQLQueryType.UNKNOWN;
        statement = null;
        classifiedStatement = null;
        statementPrefixLength = 0;
        objectOperation = null;
        singleTableMeta = null;
        rawSingleTableMetadata = null;
        selectItems = null;
        allSelectEntitiesNames.clear();
    }

    private static class SelectMutationVisitor extends TablesNamesFinder<Void> {
        private boolean mutating = false;

        @Override
        @Nullable
        public <S> Void visit(@NotNull WithItem<?> withItem, @Nullable S context) {
            ParenthesedStatement statement = withItem.getParenthesedStatement();
            if (!(statement instanceof ParenthesedSelect)) {
                mutating = true;
                return null;
            }
            return super.visit(withItem, context);
        }

        @Override
        @Nullable
        public <S> Void visit(@NotNull PlainSelect plainSelect, @Nullable S context) {
            if (!CommonUtils.isEmpty(plainSelect.getIntoTables()) || plainSelect.getIntoTempTable() != null) {
                mutating = true;
            }
            visitSelectModifiers(plainSelect, context);
            if (plainSelect.getDistinct() != null && plainSelect.getDistinct().getOnSelectItems() != null) {
                for (var item : plainSelect.getDistinct().getOnSelectItems()) {
                    item.accept(this, context);
                }
            }
            if (plainSelect.getGroupBy() != null) {
                if (plainSelect.getGroupBy().getGroupByExpressionList() != null) {
                    plainSelect.getGroupBy().getGroupByExpressionList().accept(this, context);
                }
                if (plainSelect.getGroupBy().getGroupingSets() != null) {
                    for (var groupingSet : plainSelect.getGroupBy().getGroupingSets()) {
                        groupingSet.accept(this, context);
                    }
                }
            }
            if (plainSelect.getQualify() != null) {
                plainSelect.getQualify().accept(this, context);
            }
            if (plainSelect.getWindowDefinitions() != null) {
                for (var window : plainSelect.getWindowDefinitions()) {
                    if (window.getPartitionExpressionList() != null) {
                        window.getPartitionExpressionList().accept(this, context);
                    }
                    if (window.getOrderByElements() != null) {
                        for (var orderBy : window.getOrderByElements()) {
                            orderBy.getExpression().accept(this, context);
                        }
                    }
                }
            }
            return super.visit(plainSelect, context);
        }

        @Override
        @Nullable
        public <S> Void visit(@NotNull SetOperationList setOperationList, @Nullable S context) {
            visitSelectModifiers(setOperationList, context);
            return super.visit(setOperationList, context);
        }

        @Override
        @Nullable
        public <S> Void visit(@NotNull ParenthesedSelect parenthesedSelect, @Nullable S context) {
            visitSelectModifiers(parenthesedSelect, context);
            return super.visit(parenthesedSelect, context);
        }

        @Override
        @Nullable
        public <S> Void visit(@NotNull Delete delete, @Nullable S context) {
            mutating = true;
            return null;
        }

        @Override
        @Nullable
        public <S> Void visit(@NotNull Insert insert, @Nullable S context) {
            mutating = true;
            return null;
        }

        @Override
        @Nullable
        public <S> Void visit(@NotNull Update update, @Nullable S context) {
            mutating = true;
            return null;
        }

        private <S> void visitSelectModifiers(@NotNull Select select, @Nullable S context) {
            if (select.getOrderByElements() != null) {
                for (var orderBy : select.getOrderByElements()) {
                    orderBy.getExpression().accept(this, context);
                }
            }
            if (select.getLimit() != null) {
                if (select.getLimit().getOffset() != null) {
                    select.getLimit().getOffset().accept(this, context);
                }
                if (select.getLimit().getRowCount() != null) {
                    select.getLimit().getRowCount().accept(this, context);
                }
                if (select.getLimit().getByExpressions() != null) {
                    select.getLimit().getByExpressions().accept(this, context);
                }
            }
            if (select.getOffset() != null && select.getOffset().getOffset() != null) {
                select.getOffset().getOffset().accept(this, context);
            }
            if (select.getFetch() != null && select.getFetch().getExpression() != null) {
                select.getFetch().getExpression().accept(this, context);
            }
        }

        private boolean isMutating() {
            return mutating;
        }
    }

    private static class SingleTableMeta implements DBCEntityMetaData {

        private final String catalogName;
        private final String schemaName;
        private final String tableName;

        private SingleTableMeta(String catalogName, String schemaName, @NotNull String tableName) {
            this.catalogName = catalogName;
            this.schemaName = schemaName;
            this.tableName = tableName;
        }

        @Nullable
        @Override
        public String getCatalogName() {
            return catalogName;
        }

        @Nullable
        @Override
        public String getSchemaName() {
            return schemaName;
        }

        @NotNull
        @Override
        public String getEntityName() {
            return tableName;
        }

        @NotNull
        @Override
        public List<? extends DBCAttributeMetaData> getAttributes() {
            return Collections.emptyList();
        }

        @Override
        public String toString() {
            return DBUtils.getSimpleQualifiedName(catalogName, schemaName, tableName);
        }

        @Override
        public int hashCode() {
            return (catalogName == null ? 1 : catalogName.hashCode()) *
                (schemaName == null ? 2 : schemaName.hashCode()) *
                tableName.hashCode();
        }

        @Override
        public boolean equals(Object obj) {
            if (!(obj instanceof SingleTableMeta md2)) {
                return false;
            }
            return CommonUtils.equalObjects(catalogName, md2.catalogName) &&
                CommonUtils.equalObjects(schemaName, md2.schemaName) &&
                CommonUtils.equalObjects(tableName, md2.tableName);
        }
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof SQLQuery && text.equals(((SQLQuery) obj).text);
    }

}
