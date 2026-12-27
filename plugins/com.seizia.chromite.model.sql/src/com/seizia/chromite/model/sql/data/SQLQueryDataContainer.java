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
package com.seizia.chromite.model.sql.data;

import org.eclipse.jface.text.Document;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.data.DBDDataFilter;
import com.seizia.chromite.model.data.DBDDataReceiver;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.*;
import com.seizia.chromite.model.sql.exec.SQLReadOnlyCheck;
import com.seizia.chromite.model.sql.messages.ModelSQLMessages;
import com.seizia.chromite.model.sql.parser.SQLParserContext;
import com.seizia.chromite.model.sql.parser.SQLRuleManager;
import com.seizia.chromite.model.sql.parser.SQLScriptParser;
import com.seizia.chromite.model.sql.transformers.SQLQueryTransformerCount;
import com.seizia.chromite.model.struct.DBSDataContainer;
import com.seizia.chromite.model.struct.DBSObject;
import org.jkiss.utils.CommonUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Data container for single SQL query.
 * Doesn't support multiple resulsets.
 *
 * 설계(Chromite): 매개변수 값을 SQL 글자로 넣지 않고 JDBC로 바인딩한 쿼리(Swing Query Library)는 {@link #setParameterBinder}로
 * 바인딩 방법을 받는다. 다시 읽을 때(필터, 서버 정렬, 다음 페이지, 내보내기) 필터를 넣은 최종 글자에서 매개변수를 다시 찾으므로,
 * 바인딩 방법은 {@code :name} 글자를 받아 그때 {@code ?}로 바꾸고 값을 이름으로 바인딩한다. 필터·정렬이 쿼리를 감싸거나 ORDER BY를
 * 바꿔도 {@code ?}의 순서가 어긋나지 않는다. 바인딩 방법이 없으면 예전처럼 스크립트 문맥이 값을 글자로 채운다.
 *
 * 행 수({@link #countData})는 컨테이너가 {@code FEATURE_DATA_COUNT}를 내세우면서도 늘 -1을 돌려주던 것을 고쳐, 필터 조건을 넣은 쿼리를
 * 모델의 COUNT 변환기로 바꾸고 {@link #readData}로 읽는다(매개변수 처리가 행 읽기와 같게).
 *
 * 여러 문장을 한 번에 보낸 쿼리(SQL Server {@code GO} 배치, 선택한 여러 문장)의 결과는 {@link #restrictToResultSet}로 그 결과를 만든
 * 문장만 갖는다({@link SQLBatchResultStatement}). 다시 읽기가 배치 전체(UPDATE·DDL·EXEC 포함)를 다시 실행하지 않게 하기 위해서다.
 * 문장을 정하지 못한 결과는 배치를 그대로 갖되 {@link #readData}와 {@link #countData}가 거절한다: 화면이 다시 읽기를 막지 못한
 * 경로(저장 뒤 새로 고침 등)가 있어도 배치가 다시 실행되지 않는다.
 *
 * 읽기 전용 연결에서는 {@link #readData}가 보내기 직전의 최종 글자(필터, 변수, 바인딩을 넣은 뒤)를 {@link SQLReadOnlyCheck#getRefusal}로 판단해
 * 데이터나 개체를 바꾸거나 세션을 읽기·쓰기로 바꾸는 문장이면 보내지 않고 쿼리 창·SQL 스크립트 작업과 같은 글로 실패한다. 화면 경로(결과 표 다시 읽기, 내보내기 마법사,
 * {@code @export})는 SELECT 하나만 받지만, 원본이 쿼리인 저장된 내보내기 작업(Database Tasks, 예약 실행)은 작업 파일의 글자를 그대로
 * 이 컨테이너로 읽어서 그 검사를 거치지 않는다. 그래서 화면이 아니라 문장을 보내는 이 자리에서 판단한다. 프로시저 호출처럼 판단이 쓰는
 * 문장으로 보지 않는 것은 전처럼 보낸다(쿼리 창과 같음).
 *
 * 쿼리 창의 결과는 그 문장이 실행된 DB·스키마를 {@link #setResultPlace}로 갖는다. 세션이 그 뒤 다른 곳으로 옮겨 갔으면 쿼리 글자는 그곳의 같은 이름
 * 테이블을 읽는다. 그래서 다시 읽기 전에 세션이 지금 있는 곳을 서버에 묻고, 다르면 거절한다. 글자의 테이블 이름에 DB를 붙이지 않는 것은 뷰·함수·동의어·
 * 임시 테이블을 확실히 가려낼 수 없어서이고, 세션을 옮겼다 되돌리지 않는 것은 열린 트랜잭션과 세션을 함께 쓰는 창 때문이다. 화면의 버튼이
 * 아니라 여기서 보는 것은 새로 고침, 다음 페이지, 행 수, 내보내기, 저장 뒤 새로 고침이 모두 이 컨테이너로 읽기 때문이다.
 *
 * 변경 이력:
 * - 2026-11-08 {@link ParameterBinder}: 값을 바인딩한 쿼리의 결과도 다시 읽음 (docs/chromite/swing-query-library.md "매개변수 바인딩")
 * - 2026-11-08 {@link #countData}: 쿼리 결과의 전체 행 수(결과 뷰어 "행 수 세기", 데이터 전송의 "행 수 읽기"). 전에는 -1이라 상태 줄에
 *   "전체 -1행"이 보이고 내보내기는 전체 행 수를 몰랐다 (docs/chromite/swing-grid-navigation.md "전체 행 수")
 * - 2026-11-08 {@link #restrictToResultSet}: 배치 결과를 다시 읽으면 그 결과를 만든 문장만 실행하고, 문장을 정하지 못하면 거절
 *   (docs/chromite/sql-batch-reread.md)
 * - 2026-11-17 {@link #countData}: 문장 접두어가 있는 SELECT는 세지 않음. 이제 그 종류가 SELECT로 정해지는데 세는 문장으로 감싸면
 *   접두어를 잃는다(앱 변경 #139, docs/chromite/swing-sql-exec-safety.md "문장 접두어")
 * - 2026-11-17 {@link #countData}: 방언이 하위 질의 형태를 주는 접두어 SELECT는 셈({@link SQLQuery#hasSubqueryForm()}, COUNT 변환기가
 *   그 형태를 씀). 형태가 없으면 전처럼 거절(앱 변경 #139 작업 6b, docs/chromite/shardsphere.md "접두어 문장 다시 읽기")
 * - 2026-12-06 {@link #readData}: 읽기 전용 연결에서 데이터나 개체를 바꾸는 문장은 보내지 않고 거절({@link SQLReadOnlyCheck}). 원본이 쿼리인
 *   저장된 내보내기 작업이 SQL Server·Oracle에서 쓰기와 DDL을 실행했다(앱 변경 266, docs/chromite/swing-sql-exec-safety.md
 *   "쿼리 원본 내보내기의 읽기 전용 연결")
 * - 2026-12-12 {@link #readData}: 세션을 읽기·쓰기로 바꾸는 문장도 그 거절 글로 거절({@link SQLReadOnlyCheck#getRefusal}, 앱 변경 326,
 *   docs/chromite/swing-sql-exec-safety.md "읽기·쓰기 전환을 모든 경로에서 거절")
 * - 2026-12-26 {@link #readData}: 연결 유형의 쓰기 허용 시간 밖도 같은 자리에서 거절({@link SQLReadOnlyCheck#isRefusing}) (작업 722,
 *   docs/chromite/production-protection.md "쓰기 허용 시간")
 * - 2026-12-26 {@link #setResultPlace}: 결과가 나온 DB·스키마에 세션이 없으면 다시 읽지 않고 거절. 창을 옮긴 뒤 필터·다음 페이지·행 수·내보내기가
 *   옮긴 곳의 같은 이름 테이블을 읽었다 (작업 741, docs/chromite/swing-sql-editor-plus.md "결과가 나온 DB에서만 다시 읽기")
 * - 2026-12-27 {@link #readData}: 저장한 내보내기 작업의 쿼리와 필터 조건에서 CR로 끝낸 줄 주석이 뒤의 글을 삼키지 않게 함
 *   (작업 860, docs/chromite/model-fixes.md "원문을 보내는 길의 홀로 있는 CR")
 * - 2026-12-27 {@link #getParameterValues}: 이 쿼리가 도는 매개변수 값. 내보내기를 작업으로 저장할 때 함께 저장한다
 *   (작업 895, docs/chromite/swing-database-tasks.md "작업 변수")
 */
public class SQLQueryDataContainer implements DBSDataContainer, SQLQueryContainer, DBPContextProvider, DBPImageProvider {

    /**
     * Binds parameter values natively (JDBC) instead of writing them into the query text.
     */
    public interface ParameterBinder {
        /**
         * Rewrites a query whose parameters were parsed from its final text (after the filters), e.g. {@code :name} to
         * {@code ?}; the returned query is prepared and passed to {@link #bindParameters}.
         *
         * @throws DBException a parameter has no value
         */
        @NotNull
        SQLQuery prepareQuery(@NotNull SQLQuery query) throws DBException;

        void bindParameters(@NotNull DBCStatement statement, @NotNull SQLQuery query) throws DBCException;

        /**
         * The bound value of a parameter as SQL text, empty for NULL, or null when the parameter has no value.
         */
        @Nullable
        String getParameterSql(@NotNull DBPDataSource dataSource, @NotNull SQLQueryParameter parameter);
    }

    private final DBPContextProvider contextProvider;
    private final SQLScriptContext scriptContext;
    private SQLQuery query;
    private final Log log;
    @Nullable
    private ParameterBinder parameterBinder;
    // The query has several statements and the one that produced the result is not known (restrictToResultSet)
    private boolean wholeBatchOnly;
    // Where the statement of the result ran; null when not known (a saved task, a query that has not run)
    @Nullable
    private DBCCachedContextDefaults resultPlace;

    public SQLQueryDataContainer(DBPContextProvider contextProvider, SQLQuery query, SQLScriptContext scriptContext, Log log) {
        this.contextProvider = contextProvider;
        this.query = query;
        this.scriptContext = scriptContext;
        this.log = log;
    }

    @Nullable
    @Override
    public DBCExecutionContext getExecutionContext() {
        return contextProvider.getExecutionContext();
    }

    @NotNull
    @Override
    public String[] getSupportedFeatures() {
        return new String[] {FEATURE_DATA_SELECT, FEATURE_DATA_COUNT, FEATURE_DATA_FILTER};
    }

    @Override
    public SQLScriptContext getScriptContext() {
        return scriptContext;
    }

    @NotNull
    @Override
    public DBCStatistics readData(
        @Nullable DBCExecutionSource source,
        @NotNull DBCSession session,
        @NotNull DBDDataReceiver dataReceiver,
        DBDDataFilter dataFilter,
        long firstRow,
        long maxRows,
        long flags,
        int fetchSize
    ) throws DBException
    {
        checkCanReadAgain(session);
        checkResultPlace(session);
        DBCStatistics statistics = new DBCStatistics();
        // Modify query (filters + parameters)
        DBPDataSource dataSource = session.getDataSource();
        SQLQuery sqlQuery = query;
        String queryText = sqlQuery.getText();//.trim();
        if (dataFilter != null && dataFilter.hasFilters()) {
            try {
                queryText = dataSource.getSQLDialect().addFiltersToQuery(
                    session.getProgressMonitor(),
                    dataSource,
                    queryText,
                    dataFilter
                );
            } catch (DBException e) {
                throw new DBCException("Unable to apply filters to query", e, session.getExecutionContext());
            }
        }
        // The query of a saved export task and the filter's conditions do not come from the script parser
        sqlQuery = new SQLQuery(dataSource, SQLScriptParser.fixLineFeeds(dataSource, queryText), sqlQuery);

        if (scriptContext != null) {
            // parse sql text when the filters are applied, because filters may change the parameters positions
            sqlQuery.setParameters(parseParameters(dataSource, sqlQuery.getText()));
            if (parameterBinder != null) {
                sqlQuery = parameterBinder.prepareQuery(sqlQuery);
            } else if (!scriptContext.fillQueryParameters(sqlQuery, () -> dataReceiver, CommonUtils.isBitSet(flags, DBSDataContainer.FLAG_REFRESH))) {
                // User canceled
                return statistics;
            }
        }

        // The final text (filters, variables, bound parameters) is checked right before it is sent: a saved export task
        // whose source is a query reaches here without the query window's check (see the class comment)
        if (SQLReadOnlyCheck.isRefusing(dataSource.getContainer())) {
            String refusal = SQLReadOnlyCheck.getRefusal(dataSource, SQLReadOnlyCheck.createSyntaxManager(dataSource), List.of(sqlQuery));
            if (refusal != null) {
                throw new DBCException(refusal);
            }
        }

        final SQLQueryResult curResult = new SQLQueryResult(sqlQuery);
        if (firstRow > 0) {
            curResult.setRowOffset(firstRow);
        }
        statistics.setQueryText(sqlQuery.getText());

        long startTime = System.currentTimeMillis();

        // Natively bound values need a prepared statement (as in SQLQueryExecuteJob.executeStatement)
        boolean bound = parameterBinder != null && scriptContext != null;
        try (final DBCStatement dbcStatement = DBUtils.makeStatement(
            source,
            session,
            bound ? DBCStatementType.QUERY : DBCStatementType.SCRIPT,
            sqlQuery,
            firstRow,
            maxRows))
        {
            if (bound) {
                parameterBinder.bindParameters(dbcStatement, sqlQuery);
            }
            DBExecUtils.setStatementFetchSize(dbcStatement, firstRow, maxRows, fetchSize);

            // Execute statement

            session.getProgressMonitor().subTask("Execute query");

            boolean hasResultSet = dbcStatement.executeStatement();

            statistics.addExecuteTime(System.currentTimeMillis() - startTime);
            statistics.addStatementsCount();

            curResult.setHasResultSet(hasResultSet);

            if (hasResultSet) {
                DBCResultSet resultSet = dbcStatement.openResultSet();
                if (resultSet != null) {
                    SQLQueryResult.ExecuteResult executeResult = curResult.addExecuteResult(true);
                    DBRProgressMonitor monitor = session.getProgressMonitor();
                    monitor.subTask("Fetch result set");
                    DBFetchProgress fetchProgress = new DBFetchProgress(session.getProgressMonitor());

                    DBDDataReceiver.startFetchWorkflow(dataReceiver, session, resultSet, firstRow, maxRows);

                    try (resultSet) {
                        long fetchStartTime = System.currentTimeMillis();

                        // Fetch all rows
                        while (!fetchProgress.isMaxRowsFetched(maxRows) && !fetchProgress.isCanceled() && resultSet.nextRow()) {
                            dataReceiver.fetchRow(session, resultSet);
                            fetchProgress.monitorRowFetch();
                        }
                        statistics.addFetchTime(System.currentTimeMillis() - fetchStartTime);
                    }

                    if (executeResult != null) {
                        executeResult.setRowCount(fetchProgress.getRowCount());
                    }
                    statistics.setRowsFetched(fetchProgress.getRowCount());
                    monitor.subTask(fetchProgress.getRowCount() + " rows fetched");
                }
            } else {
                log.warn("No results returned by query execution");
            }
            try {
                curResult.addWarnings(dbcStatement.getStatementWarnings());
            } catch (Throwable e) {
                log.warn("Can't read execution warnings", e);
            }
        }

        return statistics;
    }

    @Nullable
    private static List<SQLQueryParameter> parseParameters(@NotNull DBPDataSource dataSource, @NotNull String text) {
        SQLSyntaxManager syntaxManager = new SQLSyntaxManager();
        syntaxManager.init(dataSource.getSQLDialect(), dataSource.getContainer().getPreferenceStore());
        SQLRuleManager ruleManager = new SQLRuleManager(syntaxManager);
        ruleManager.loadRules(dataSource, false);
        SQLParserContext parserContext = new SQLParserContext(dataSource, syntaxManager, ruleManager, new Document(text));
        return SQLScriptParser.parseParametersAndVariables(parserContext, 0, text.length());
    }

    /**
     * The values the parameters of the query have here, as SQL text by name (empty: NULL), for a saved task: it keeps the
     * original text and its run has no window to ask in. A parameter without a value is left out.
     */
    @NotNull
    public Map<String, String> getParameterValues() {
        Map<String, String> values = new LinkedHashMap<>();
        DBPDataSource dataSource = getDataSource();
        if (dataSource == null || scriptContext == null) {
            return values;
        }
        String text = query.getOriginalText();
        for (SQLQueryParameter parameter : CommonUtils.safeList(parseParameters(dataSource, text))) {
            String value;
            if (parameterBinder != null) {
                value = parameterBinder.getParameterSql(dataSource, parameter);
            } else if (scriptContext.isIgnoreParameters()) {
                // The user said that it is no parameter: the run writes the same text
                value = text.substring(parameter.getTokenOffset(), parameter.getTokenOffset() + parameter.getTokenLength());
            } else {
                value = scriptContext.getScriptValue(parameter.getName());
            }
            if (value != null) {
                values.putIfAbsent(parameter.getName(), value);
            }
        }
        return values;
    }

    /**
     * Counts the rows {@link #readData} reads: the query with the filter's conditions, turned into a count by the model's
     * {@link SQLQueryTransformerCount} (SWT counted query results the same way), and read through {@link #readData} so
     * that its parameters are filled or bound as for the rows. Only a single SELECT is counted: wrapping another
     * statement would run it.
     */
    @Override
    public long countData(@NotNull DBCExecutionSource source, @NotNull DBCSession session, @Nullable DBDDataFilter dataFilter, long flags)
        throws DBCException
    {
        checkCanReadAgain(session);
        checkResultPlace(session);
        // A prefixed SELECT (SQLDialect.getStatementPrefixLength) is counted only through the dialect's subquery form
        if (query.getType() != SQLQueryType.SELECT || query.isModifying() || !query.hasSubqueryForm()) {
            throw new DBCException("Can't count the rows of a statement that is not a single SELECT");
        }
        DBPDataSource dataSource = session.getDataSource();
        try {
            String queryText = query.getText();
            if (dataFilter != null && dataFilter.hasConditions()) {
                // The order does not change the count
                DBDDataFilter conditions = new DBDDataFilter(dataFilter);
                conditions.resetOrderBy();
                queryText = dataSource.getSQLDialect().addFiltersToQuery(session.getProgressMonitor(), dataSource, queryText, conditions);
            }
            SQLSyntaxManager syntaxManager = new SQLSyntaxManager();
            syntaxManager.init(dataSource.getSQLDialect(), dataSource.getContainer().getPreferenceStore());
            SQLQuery countQuery = new SQLQueryTransformerCount().transformQuery(dataSource, syntaxManager, new SQLQuery(dataSource, queryText, query));
            SQLQueryDataContainer counter = new SQLQueryDataContainer(contextProvider, countQuery, scriptContext, log);
            counter.setParameterBinder(parameterBinder);
            CountReceiver receiver = new CountReceiver();
            // FLAG_REFRESH: the parameters keep the values of the rows' read instead of being asked again
            counter.readData(source, session, receiver, null, 0, 1, flags | DBSDataContainer.FLAG_REFRESH, 0);
            if (receiver.count < 0) {
                throw new DBCException("Row count query didn't return any value");
            }
            return receiver.count;
        } catch (DBCException e) {
            throw e;
        } catch (DBException e) {
            throw new DBCException("Can't count the rows of the query", e, session.getExecutionContext());
        }
    }

    /**
     * The first value of a count query's result.
     */
    private static final class CountReceiver implements DBDDataReceiver {
        private long count = -1;

        @Override
        public void fetchStart(@NotNull DBCSession session, @NotNull DBCResultSet resultSet, long offset, long maxRows) {
        }

        @Override
        public void fetchRow(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) throws DBException {
            if (count < 0 && resultSet.getAttributeValue(0) instanceof Number number) {
                count = number.longValue();
            }
        }

        @Override
        public void fetchEnd(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) {
        }

        @Override
        public void close() {
        }
    }

    @Nullable
    @Override
    public String getDescription()
    {
        return "SQL Query";
    }

    @Nullable
    @Override
    public DBSObject getParentObject()
    {
        return getDataSource();
    }

    @NotNull
    @Override
    public DBPDataSource getDataSource()
    {
        DBCExecutionContext executionContext = getExecutionContext();
        return executionContext == null ? null : executionContext.getDataSource();
    }

    @Override
    public boolean isPersisted() {
        return false;
    }

    @NotNull
    @Override
    public String getName()
    {
        String name = query.getOriginalText();
        if (name == null) {
            name = "SQL";
        }
        return name;
    }

    @Nullable
    @Override
    public DBPDataSourceContainer getDataSourceContainer() {
        DBPDataSource dataSource = getDataSource();
        return dataSource == null ? null : dataSource.getContainer();
    }

    @Override
    public String toString() {
        return query.getOriginalText();
    }

    @Override
    public SQLScriptElement getQuery() {
        return query;
    }

    public void setQuery(SQLQuery query) {
        this.query = query;
    }

    /**
     * The binder of a query whose parameter values are bound natively, or null when the script context writes them
     * into the text. It is used only with a script context (the parameters are parsed from the final text then).
     */
    @Nullable
    public ParameterBinder getParameterBinder() {
        return parameterBinder;
    }

    public void setParameterBinder(@Nullable ParameterBinder parameterBinder) {
        this.parameterBinder = parameterBinder;
    }

    /**
     * Makes the container of a result read only the statement of its query that produced the result set, for a query
     * of several statements (a {@code GO} batch, selected statements run as one): reading the result again (filters,
     * sorting, next pages, export) must not run the other statements. When that statement can't be found, the
     * container keeps the query and refuses to read it again ({@link #isWholeBatchOnly()}).
     *
     * @param resultSetNumber the number of the result set among the query's result sets, 0 for the first one
     */
    public void restrictToResultSet(int resultSetNumber) {
        DBPDataSource dataSource = query.getDataSource() != null ? query.getDataSource() : getDataSource();
        SQLQuery statement = dataSource == null ? null : SQLBatchResultStatement.find(dataSource, query, resultSetNumber);
        if (statement == null) {
            wholeBatchOnly = true;
        } else {
            query = statement;
        }
    }

    /**
     * Whether the result can only be read again by running all statements of its query again, which this container
     * refuses ({@link #restrictToResultSet}).
     */
    public boolean isWholeBatchOnly() {
        return wholeBatchOnly;
    }

    private void checkCanReadAgain(@NotNull DBCSession session) throws DBCException {
        if (wholeBatchOnly) {
            throw new DBCException("This result can't be read again without running the whole batch again", null,
                session.getExecutionContext());
        }
    }

    /**
     * The database and schema where the statement of the result ran, or null when they are not known.
     */
    @Nullable
    public DBCCachedContextDefaults getResultPlace() {
        return resultPlace;
    }

    /**
     * Makes the container refuse to read its query in a session that is in another database or schema than this one.
     */
    public void setResultPlace(@Nullable DBCCachedContextDefaults resultPlace) {
        this.resultPlace = resultPlace;
    }

    /**
     * Refuses a session that is not where the result came from: its query would read the tables of the same name there.
     * The session is asked, since a procedure or another window that shares it may have moved it. Names that are not known
     * are not compared, nor is a schema the session can't change (SQL Server).
     */
    public void checkResultPlace(@NotNull DBCSession session) throws DBCException {
        DBCExecutionContext context = session.getExecutionContext();
        DBCExecutionContextDefaults<?, ?> defaults = context.getContextDefaults();
        if (resultPlace == null || defaults == null) {
            return;
        }
        DBUtils.refreshContextDefaultsAndReflect(session.getProgressMonitor(), defaults, context);
        DBCCachedContextDefaults current = defaults.getCachedDefault();
        checkSamePlace(resultPlace.catalogName(), current.catalogName(), context);
        if (defaults.supportsSchemaChange()) {
            checkSamePlace(resultPlace.schemaName(), current.schemaName(), context);
        }
    }

    private static void checkSamePlace(@Nullable String resultName, @Nullable String currentName, @NotNull DBCExecutionContext context)
        throws DBCException {
        if (!CommonUtils.isEmpty(resultName) && !CommonUtils.isEmpty(currentName) && !resultName.equals(currentName)) {
            throw new DBCException(NLS.bind(ModelSQLMessages.model_sql_exec_result_place_refused, resultName, currentName), null, context);
        }
    }

    @Override
    public Map<String, Object> getQueryParameters() {
        if (query.getParameters() == null) {
            return scriptContext.getAllParameters();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (SQLQueryParameter parameter : query.getParameters()) {
            result.put(parameter.getVarName(), parameter.getValue());
        }
        return result;
    }

    @Nullable
    @Override
    public DBPImage getObjectImage() {
        return DBIcon.TREE_FILE;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof SQLQueryDataContainer &&
            CommonUtils.equalObjects(query, ((SQLQueryDataContainer) obj).query);
    }
}
