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
package com.seizia.chromite.ui.swing;

import com.seizia.chromite.ui.swing.internal.ToolsMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.oracle.data.OracleTimestampConverter;
import com.seizia.chromite.ext.oracle.model.OracleDataSource;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.ext.postgresql.model.jdbc.PostgreParameterTypes;
import com.seizia.chromite.ext.sqlite.SQLiteUtils;
import com.seizia.chromite.ext.sqlite.model.SQLiteDataSource;
import com.seizia.chromite.model.DBPContextProvider;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDDataReceiver;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionContextDefaults;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.impl.SimpleTypedObject;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCPreparedStatementImpl;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.RelativeDate;
import com.seizia.chromite.model.sql.SQLParametersProviderBase;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLQueryParameter;
import com.seizia.chromite.model.sql.SQLScriptContext;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.data.SQLQueryDataContainer;
import com.seizia.chromite.model.sql.exec.SQLScriptBatches;
import com.seizia.chromite.model.sql.registry.SQLQueryParameterRegistry;
import com.seizia.chromite.model.struct.DBSInstance;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.utils.CommonUtils;

import javax.swing.SwingUtilities;
import java.awt.Component;
import java.lang.reflect.InvocationTargetException;
import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 쿼리 창의 매개변수 바인딩. Query Library 쿼리(실행 창, 예약 실행)와 기록에서 다시 연 바인딩 실행({@link Recorded})은 {@code :name}을
 * prepared statement의 {@code ?}로 바꿔 값을 바인딩하고, {@code ${name}} 변수는 값을 SQL 글자로 끼운다. 평범한 쿼리 창의 스크립트가
 * 실행 중에 만난 매개변수는 엔진의 매개변수 제공자({@link ScriptProvider})가 같은 대화상자({@link QueryParameterDialog})로 묻고 값을 SQL 글자로 넣는다.
 *
 * 설계:
 * <ul>
 *     <li>매개변수 찾기는 SWT 편집기와 같은 모델 파서다: {@code SQLScriptBatches.extractQueries}가 문장마다
 *     {@code SQLScriptParser.parseParametersAndVariables}(→ {@code DefaultSQLQueryParameterParser})로 찾은 {@link SQLQueryParameter}
 *     목록을 붙인다. 문자열·주석 안의 {@code :x}, PostgreSQL의 {@code ::type}, DDL 문장은 파서가 이미 건너뛴다.</li>
 *     <li>SWT 편집기는 값을 SQL 글자로 치환한다({@code SQLScriptContext.fillQueryParameters} → {@code SQLUtils.fillQueryParameters},
 *     사용자가 {@code 'text'}처럼 따옴표까지 입력). Query Library는 다른 사람이 만든 쿼리에 값만 넣는 용도라 이 방식은 SQL 주입과 따옴표 실수를
 *     부른다. 그래서 {@code :name} 자리는 {@code ?}로 바꾸고 형식에 맞는 Java 값({@link QueryLibraryParameter#toJdbcValue})을 JDBC로 바인딩한다
 *     (엔진의 {@code SQLQueryExecuteHandler.bindParameters}). 같은 이름이 여러 번 나오면 자리마다 같은 값을 바인딩한다.</li>
 *     <li>{@code ${name}}·{@code {{name}}}은 SWT에서도 텍스트 치환 변수다(식별자·SQL 조각 자리). 바인딩할 수 없으므로 값을 그대로 끼우고,
 *     대화상자에 "SQL text"로 표시한다(문서 "매개변수 바인딩"). 익명 {@code ?}는 이름이 없어 정의를 붙일 수 없으므로 받지 않는다.</li>
 *     <li>쿼리의 기본 DB/스키마가 있으면 실행 전에 실행할 문맥에 설정하고, 쓸 수 없으면 실행하지 않는다({@link QueryDefaults}). 창의 자기 세션을 다른
 *     DB 인스턴스로 옮기면(PostgreSQL) 세션을 다시 열어 트랜잭션이 끝나므로, 창이 실행 전에 묻는다({@link #changesInstance}).
 *     주 세션을 함께 쓰는 PostgreSQL 창은 그 세션을 옮기지 않도록 실행 전에 그 DB의 주 세션을 고르고({@link #getDefaultObjectNames},
 *     {@code SqlEditorPanel.getRunContext}), 여기서는 이미 맞는 기본값을 바꾸지 않는다. 서버 세션 하나가 모든 DB/스키마를 다루는 연결(SQL Server·
 *     MySQL/MariaDB·Oracle)에서 주 세션을 함께 쓰는 창은 그 세션 대신 그 DB/스키마로 연 자기 세션에서 돈다(같은 메서드). 여기서는 역시 바꿀 것이 없다.</li>
 *     <li>{@code ${name}} 변수는 파서가 문자열·따옴표 이름·주석·{@code $$} 블록·DDL에서도 찾고({@code LIKE '%${x}%'}), 거기서 찾은 것은
 *     {@link SQLQueryParameter#getOriginalName}에 {@code ${}}가 없다. 그래서 바인딩할지 끼울지는 SQL에 쓰인 표식으로 정한다.</li>
 *     <li>실행 전(EDT)의 매개변수 목록({@link #detect})도 같은 파서로 찾는다. 연결되어 있지 않으면 그 드라이버의 방언을 쓴다(연결하지 않음).
 *     그래도 실행할 때 파서가 찾은 이름에 값이 없으면 실행하지 않고 오류를 낸다.</li>
 *     <li>이름은 대소문자를 가리지 않는다: {@code :Dept}와 {@code :dept}, {@code ${X}}와 {@code :x}는 값 하나를 쓰는 매개변수 하나다.</li>
 *     <li>PostgreSQL에서 드라이버의 형식을 서버가 받지 않는 자리는 {@link PostgreParameterTypes}가 다시 바인딩한다.</li>
 *     <li>결과를 다시 읽을 때(필터, 서버 정렬, 다음 페이지, Export Data)도 같은 값을 바인딩한다({@link #createDataContainer}). 데이터 컨테이너는
 *     {@code ?} 글자가 아니라 {@code :name}이 남은 글자를 갖고, 필터를 넣은 최종 글자에서 매개변수를 다시 찾아 이름으로 바인딩한다
 *     ({@code SQLQueryDataContainer.ParameterBinder}). 필터·정렬이 쿼리를 감싸거나 ORDER BY를 바꿔도 {@code ?}의 순서에 기대지 않는다.</li>
 *     <li>Query History에는 {@code :name}이 남은 글자와 바인딩한 값·형식을 남긴다({@link #getHistoryText}, {@link #getHistoryParameters}).
 *     기록에서 Execute하면 같은 값을 다시 바인딩하고, Open한 창은 실행할 때 그 값을 채운 대화상자로 묻는다({@link Recorded}).
 *     처음에는 값을 SQL 리터럴로 넣은 글자를 남겼는데, 리터럴은 서버마다 뜻이 달라(Oracle의 날짜 문자열은 NLS 설정에 따름, SQL Server에는 불리언
 *     리터럴이 없음) 다시 실행하면 처음과 다르게 동작할 수 있었다.</li>
 *     <li>평범한 쿼리 창의 {@code :name}은 SWT와 같이 SQL 글자다(사용자가 {@code 'abc'}처럼 따옴표까지 입력, {@code IN (1,2)}처럼 SQL 조각도 됨).
 *     문장마다 스크립트 변수({@code @set})가 값을 줄 수 있어 엔진이 실행 중에 값이 없는 매개변수만 묻는다. 그래서 이 경로는 바인딩으로 바꾸지 않고
 *     대화상자만 합쳤다. 값은 DBeaver의 {@link SQLQueryParameterRegistry}(작업 공간의 {@code parameter-bindings.xml})에 이름별로 기억한다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-06 Query Library: 최초 작성 (docs/chromite/swing-query-library.md "매개변수 바인딩")
 * - 2026-11-06 Query History용 글자({@link #getHistoryText}): 값을 SQL 리터럴로 넣은 원래 문장. 엔진이 보낸 {@code ?} 문장이 기록되어
 *   기록에서 다시 열거나 실행할 수 없던 문제 (docs/chromite/swing-query-library.md "매개변수 바인딩")
 * - 2026-11-06 화면 문구를 ToolsMessages로 옮김(OS 언어를 따름)
 * - 2026-11-07 오류 문구를 {@link ErrorText}로 만듦(클래스 이름이 화면에 나오지 않게, docs/chromite/swing-frontend.md "오류 문구")
 * - 2026-11-08 쿼리 창의 매개변수 제공자({@link ScriptProvider}, 예전 {@code SqlParameterDialog.Provider})를 옮겨 와 매개변수 입력을 하나로 합침,
 *   결과를 다시 읽을 때도 바인딩({@link #createDataContainer}), 기록에는 리터럴 대신 {@code :name} 글자와 값({@link #getHistoryParameters}, {@link Recorded})
 *   (docs/chromite/swing-query-library.md "매개변수 대화상자와 바인딩 하나로")
 * - 2026-11-28 {@link #changesInstance}: 쿼리의 기본 DB가 창 세션과 다른 DB 인스턴스(PostgreSQL DB)인지. 창의 자기 세션이 그 DB로 다시
 *   연결되며 열린 트랜잭션이 묻지 않고 롤백되던 것을 창이 실행 전에 묻게 함 (docs/chromite/swing-query-library.md "기본 DB와 열린 트랜잭션")
 * - 2026-11-29 {@link #getDefaultObjectNames}: 머리말 DB/스키마를 창에 알림. 주 세션을 함께 쓰는 PostgreSQL 창에서 {@code applyDefaults}가
 *   그 세션(연결의 기본 DB)을 옮기던 것을 창이 그 DB의 주 세션에서 실행하게 함
 *   (docs/chromite/swing-sql-editor-session-ui.md "Query Library 머리말 DB: 주 세션을 함께 쓰는 창")
 * - 2026-11-29 주석만: SQL Server·MySQL/MariaDB·Oracle에서 주 세션을 함께 쓰는 창은 머리말 DB/스키마로 연 자기 세션에서 돎({@code applyDefaults}
 *   설명, docs/chromite/swing-sql-editor-session-ui.md "주 세션을 함께 쓰는 창의 자기 세션")
 * - 2026-12-26 대화상자의 줄을 {@link QueryParameterForm.Field}로 받음(입력 폼을 떼어 냄, 앱 변경 719)
 * - 2026-12-26 {@link #detect}가 문자열·따옴표 이름·주석·{@code $$} 블록 안의 {@code ${name}}도 찾음(실행이 "값이 없습니다"로 실패하고 저장하면
 *   정의가 없어졌다). 그 자리와 DDL의 {@code ${name}}을 {@code ?}로 바꾸지 않고 값을 끼움(앱 변경 720, docs/chromite/swing-query-library.md "찾기")
 * - 2026-12-26 기본 DB/스키마 설정({@code applyDefaults})을 {@link QueryDefaults}로 옮김: 그 DB/스키마를 쓸 수 없으면 실행하지 않는다.
 *   {@link #changesInstance}는 이름을 글자 그대로 비교(대소문자만 다른 PostgreSQL DB로 묻지 않고 옮길 수 있었다)
 *   (앱 변경 727, 같은 문서 "머리말 DB를 쓸 수 없을 때")
 * - 2026-12-26 {@link #detect}를 엔진의 파서로 바꿈(문자 단위 검사를 지움): {@code ARRAY[:a, :b]}, MySQL의 {@code \'}와 {@code #}, Oracle의
 *   {@code q'[…]'} 뒤에서 놓치던 매개변수를 찾고, 실행이 바꾸지 않는 것(DDL의 {@code :new}, {@code 10/:n})은 묻지 않음. 대소문자만 다른 이름은
 *   하나로 물음. PostgreSQL의 형식({@link PostgreParameterTypes}) (앱 변경 728, 같은 문서 "찾기", "PostgreSQL의 매개변수 형식")
 * - 2026-12-26 {@link PostgreParameterTypes}가 PostgreSQL 모델 번들로 옮겨져 드라이버의 문장과 형식의 종류({@link #getKind})를 넘김
 *   (작업 743, docs/chromite/ai-agent.md "Query Library 매개변수")
 * - 2026-12-27 {@link #getParameterSql}: 바인딩한 값을 SQL 글자로. 저장된 내보내기 작업의 변수는 SQL 글자라, 형식을 잃지 않도록 서버의
 *   리터럴로 저장함 (작업 895, docs/chromite/swing-database-tasks.md "작업 변수")
 * - 2026-12-28 {@code java.util.Date}에 없는 날짜와 시각을 옮기지 않음 (작업 1008, docs/chromite/missing-times.md)
 * - 2026-12-28 SQLite에 날짜를 밀리초 대신 SQLite의 글로 보냄: 글로 담긴 날짜를 찾지 못했다 (작업 1017, docs/chromite/sqlite-date-text.md)
 * - 2026-12-28 기원전 날짜의 SQL 글자가 서기 날짜가 되지 않고, 시대를 지킨다고 확인한 DB에만 보냄
 *   (작업 1035, docs/chromite/bc-dates.md "쿼리 매개변수")
 * - 2026-12-28 9999년 뒤의 날짜도 그런 해가 있는 DB에만 보냄: MySQL과 MariaDB는 NULL로 읽었다
 *   (작업 1042, docs/chromite/bc-dates.md "9999년 뒤의 연도")
 * - 2026-12-28 상대 날짜({@code yesterday})를 만들 때 한 번 날짜로 바꿈: 결과를 다시 읽거나 자정을 넘겨도 같은 기간이다. 작업에 저장할 때는
 *   말을 남김 (로드맵 8, docs/chromite/swing-query-library.md "상대 날짜")
 */
final class QueryParameterBinder implements SqlParameterBinding, SQLQueryDataContainer.ParameterBinder {

    private static final Log log = Log.getLog(QueryParameterBinder.class);
    // yyyy-MM-dd
    private static final int DATE_LENGTH = 10;

    /**
     * Values bound to the {@code ?} markers of one rewritten query, in order; kept as the query's data.
     *
     * @param namedText  the query with its {@code :name} markers (variables written in): results are read again from it,
     *                   and the query history keeps it
     * @param parameters the bound parameters with their values, for the query history
     */
    private record BoundValues(
        @NotNull List<Object> values,
        @NotNull List<QueryLibraryParameter.Type> types,
        @NotNull String namedText,
        @NotNull List<QueryHistory.Parameter> parameters
    ) {
    }

    // Lower-case name -> value as typed, but for a relative date the date
    private final Map<String, String> values = new LinkedHashMap<>();
    // Lower-case name -> relative date as typed
    private final Map<String, String> relativeDates = new LinkedHashMap<>();
    private final Map<String, QueryLibraryParameter> definitions = new LinkedHashMap<>();
    @Nullable
    private final String database;
    @Nullable
    private final String schema;

    /**
     * @param item   query with the parameter definitions and the default database/schema (not changed)
     * @param values values by parameter name
     */
    QueryParameterBinder(@NotNull QueryLibraryItem item, @NotNull Map<String, String> values) {
        this(item.getParameters(), values, item.getDatabase(), item.getSchema());
    }

    /**
     * @param definitions parameter types (not changed)
     * @param values      values by parameter name
     */
    private QueryParameterBinder(
        @NotNull List<QueryLibraryParameter> definitions,
        @NotNull Map<String, String> values,
        @Nullable String database,
        @Nullable String schema
    ) {
        values.forEach((name, value) -> this.values.put(name.toLowerCase(Locale.ROOT), value));
        for (QueryLibraryParameter parameter : definitions) {
            String key = parameter.getName().toLowerCase(Locale.ROOT);
            this.definitions.put(key, parameter.copy());
            String value = this.values.get(key);
            if (parameter.isDate() && RelativeDate.isRelative(value)) {
                this.relativeDates.put(key, value);
                this.values.put(key, RelativeDate.resolve(value));
            }
        }
        this.database = database;
        this.schema = schema;
    }

    /**
     * Whether binding is needed at all (parameters or a default database/schema).
     */
    boolean isNeeded() {
        return !values.isEmpty() || database != null || schema != null;
    }

    @NotNull
    @Override
    public List<SQLScriptElement> prepare(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        @NotNull List<SQLScriptElement> elements
    ) throws DBException {
        QueryDefaults.apply(monitor, context, database, schema);
        List<SQLScriptElement> result = new ArrayList<>(elements.size());
        for (SQLScriptElement element : elements) {
            result.add(element instanceof SQLQuery query && !CommonUtils.isEmpty(query.getParameters()) ? rewrite(query) : element);
        }
        return result;
    }

    @Nullable
    @Override
    public SqlEditorPanel.DefaultObjectNames getDefaultObjectNames() {
        return database == null && schema == null ? null : new SqlEditorPanel.DefaultObjectNames(database, schema);
    }

    @Override
    public boolean isBound(@NotNull SQLQuery query) {
        return query.getData() instanceof BoundValues;
    }

    @Override
    public void bind(@NotNull DBCStatement statement, @NotNull SQLQuery query) throws DBCException {
        if (!(query.getData() instanceof BoundValues bound)) {
            return;
        }
        if (!(statement instanceof PreparedStatement prepared)) {
            throw new DBCException("Query parameters can only be bound on JDBC connections");
        }
        try {
            DBPDataSource dataSource = statement.getSession().getDataSource();
            for (int i = 0; i < bound.values().size(); i++) {
                Object value = bound.values().get(i);
                if (dataSource instanceof SQLiteDataSource sqlite) {
                    value = SQLiteUtils.getParameterValue(sqlite, value);
                }
                if (value instanceof Temporal date && !(dataSource instanceof PostgreDataSource)) {
                    bindMissingDate(statement, i, date);
                } else {
                    bindValue(prepared, i, value, bound.types().get(i));
                }
            }
            if (statement instanceof JDBCPreparedStatementImpl<?> wrapper) {
                PostgreParameterTypes.adjust(statement.getSession(),
                    wrapper.getOriginal(), bound.values(), bound.types().stream().map(QueryParameterBinder::getKind).toList(),
                    (original, i) -> bindValue(original, i, bound.values().get(i), bound.types().get(i)));
            }
        } catch (SQLException e) {
            throw new DBCException("Can't bind query parameters", e);
        }
    }

    @NotNull
    private static PostgreParameterTypes.Kind getKind(@NotNull QueryLibraryParameter.Type type) {
        return switch (type) {
            case TEXT, CHOICE, LOOKUP -> PostgreParameterTypes.Kind.TEXT;
            case DATE -> PostgreParameterTypes.Kind.DATE;
            case DATETIME -> PostgreParameterTypes.Kind.DATETIME;
            default -> PostgreParameterTypes.Kind.OTHER;
        };
    }

    /**
     * Binds a date that java.util.Date does not have as the result grid does: the servers need it in different ways.
     */
    private static void bindMissingDate(
        @NotNull DBCStatement statement,
        int index,
        @NotNull Temporal value
    ) throws DBCException {
        DBCSession session = statement.getSession();
        boolean withTime = value instanceof LocalDateTime;
        DBSTypedObject type = new SimpleTypedObject(withTime ? "TIMESTAMP" : "DATE") { //$NON-NLS-1$ //$NON-NLS-2$
            @Override
            public int getTypeID() {
                return withTime ? Types.TIMESTAMP : Types.DATE;
            }

            @NotNull
            @Override
            public DBPDataKind getDataKind() {
                return DBPDataKind.DATETIME;
            }
        };
        DBUtils.findValueHandler(session, type).bindValueObject(session, statement, type, index, value);
    }

    /**
     * A date as java.sql value; one that java.util.Date does not have is moved.
     */
    @NotNull
    static java.util.Date toSqlDate(@NotNull Object value) {
        return value instanceof LocalDateTime dateTime ? Timestamp.valueOf(dateTime)
            : value instanceof LocalDate date ? java.sql.Date.valueOf(date) : (java.util.Date) value;
    }

    private static void bindValue(
        @NotNull PreparedStatement statement,
        int index,
        @Nullable Object value,
        @NotNull QueryLibraryParameter.Type type
    ) throws SQLException {
        if (value == null) {
            statement.setNull(index + 1, toSqlType(type));
        } else if (value instanceof Temporal date) {
            PostgreParameterTypes.bindDate(statement, index, date);
        } else {
            statement.setObject(index + 1, value);
        }
    }

    @NotNull
    @Override
    public String getHistoryText(@NotNull SQLQuery query) {
        return query.getData() instanceof BoundValues bound ? bound.namedText() : query.getText();
    }

    @Nullable
    @Override
    public List<QueryHistory.Parameter> getHistoryParameters(@NotNull SQLQuery query) {
        return query.getData() instanceof BoundValues bound ? bound.parameters() : null;
    }

    @NotNull
    @Override
    public SQLQueryDataContainer createDataContainer(
        @NotNull DBPContextProvider contextProvider,
        @NotNull SQLQuery query,
        @NotNull SQLScriptContext scriptContext,
        @NotNull Log log
    ) {
        if (!(query.getData() instanceof BoundValues bound)) {
            return SqlParameterBinding.super.createDataContainer(contextProvider, query, scriptContext, log);
        }
        // The text with the ":name" markers: a re-read finds them again in the filtered text and binds them by name
        SQLQuery namedQuery = new SQLQuery(query.getDataSource(), bound.namedText(), query.getOffset(), query.getLength());
        SQLQueryDataContainer container = new SQLQueryDataContainer(contextProvider, namedQuery, scriptContext, log);
        container.setParameterBinder(this);
        return container;
    }

    @NotNull
    @Override
    public SQLQuery prepareQuery(@NotNull SQLQuery query) throws DBException {
        return CommonUtils.isEmpty(query.getParameters()) ? query : rewrite(query);
    }

    @Override
    public void bindParameters(@NotNull DBCStatement statement, @NotNull SQLQuery query) throws DBCException {
        bind(statement, query);
    }

    @Nullable
    @Override
    public String getParameterSql(@NotNull DBPDataSource dataSource, @NotNull SQLQueryParameter parameter) {
        String key = parameter.getName().toLowerCase(Locale.ROOT);
        if (!values.containsKey(key)) {
            return null;
        }
        QueryLibraryParameter definition = definitions.get(key);
        Object value = definition != null ? definition.toJdbcValue(values.get(key)) : CommonUtils.nullIfEmpty(values.get(key));
        if (value == null) {
            return ""; //$NON-NLS-1$
        }
        String sql = toSql(dataSource, value);
        String relativeDate = relativeDates.get(key);
        if (relativeDate == null) {
            return sql;
        }
        String date = values.get(key).substring(0, DATE_LENGTH);
        // SQLite with a date class: its number is no date that a run could replace. No value, so that the task fails and says so
        return sql.contains(date) ? sql.replace(date, RelativeDate.getMark(relativeDate)) : null;
    }

    /**
     * A bound value ({@link QueryLibraryParameter#toJdbcValue}) as a literal of the same type.
     */
    @NotNull
    private static String toSql(@NotNull DBPDataSource dataSource, @NotNull Object value) {
        String dialect = CommonUtils.notEmpty(dataSource.getSQLDialect().getDialectId());
        return switch (value) {
            case Number number -> {
                String text = number instanceof BigDecimal decimal ? decimal.toPlainString() : number.toString();
                // "x -:n" must not become the comment "x --1"
                yield text.startsWith("-") ? "(" + text + ")" : text; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            }
            // Servers without a boolean literal in every version; their drivers bind 1 and 0
            case Boolean flag -> switch (dialect) {
                case "sqlserver", "oracle", "sqlite" -> flag ? "1" : "0"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
                default -> flag ? "TRUE" : "FALSE"; //$NON-NLS-1$ //$NON-NLS-2$
            };
            case java.util.Date date when dataSource instanceof SQLiteDataSource sqlite -> SQLiteUtils.getDateLiteral(sqlite, date);
            case Temporal date when dataSource instanceof SQLiteDataSource sqlite -> SQLiteUtils.getDateLiteral(sqlite, date);
            case java.util.Date date -> toDateSql(dialect, date, date instanceof Timestamp);
            case Temporal date -> toDateSql(dialect, date, date instanceof LocalDateTime);
            default -> SQLUtils.quoteString(dataSource, value.toString());
        };
    }

    @NotNull
    private static String toDateSql(@NotNull String dialect, @NotNull Object date, boolean withTime) {
        String text = QueryLibraryParameter.formatDate(date);
        if (dialect.equals("oracle") && DateTimeDataFormatter.isBC(date)) { //$NON-NLS-1$
            // Its literals have a sign and no year 0: 44 BC is -0044
            text = "-" + text.substring(0, text.length() - DateTimeDataFormatter.BC_SUFFIX.length()); //$NON-NLS-1$
        }
        return switch (dialect) {
            // It has no date literal; the T makes the text mean the same under every DATEFORMAT
            case "sqlserver" -> "CAST('" + text.replace(' ', 'T') + "' AS " + (withTime ? "datetime2" : "date") + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
            default -> (withTime ? "TIMESTAMP '" : "DATE '") + text + "'"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        };
    }

    /**
     * Replaces the parameter markers of a parsed query: {@code :name} by {@code ?} with a bound value, {@code ${name}}
     * by its value as SQL text.
     */
    @NotNull
    private SQLQuery rewrite(@NotNull SQLQuery query) throws DBException {
        String text = query.getText();
        StringBuilder newText = new StringBuilder(text.length());
        // The same text with the ":name" markers kept: re-reads and the query history bind the values to it again
        StringBuilder namedText = new StringBuilder(text.length());
        List<Object> boundValues = new ArrayList<>();
        List<QueryLibraryParameter.Type> boundTypes = new ArrayList<>();
        Map<String, QueryHistory.Parameter> boundParameters = new LinkedHashMap<>();
        int position = 0;
        for (Marker marker : findMarkers(query)) {
            SQLQueryParameter parameter = marker.parameter();
            if (!parameter.isNamed() && !marker.isSqlText()) {
                throw new DBException(NLS.bind(ToolsMessages.param_error_unnamed, marker.text()));
            }
            String key = parameter.getName().toLowerCase(Locale.ROOT);
            if (!values.containsKey(key)) {
                throw new DBException(NLS.bind(ToolsMessages.param_error_no_value, marker.text()));
            }
            String value = values.get(key);
            newText.append(text, position, marker.start());
            namedText.append(text, position, marker.start());
            if (marker.isSqlText()) {
                newText.append(CommonUtils.notEmpty(value));
                namedText.append(CommonUtils.notEmpty(value));
            } else {
                QueryLibraryParameter definition = definitions.get(key);
                QueryLibraryParameter.Type type = definition != null ? definition.getType() : QueryLibraryParameter.Type.TEXT;
                Object boundValue;
                try {
                    boundValue = definition != null ? definition.toJdbcValue(value) : CommonUtils.nullIfEmpty(value);
                } catch (IllegalArgumentException e) {
                    throw new DBException(NLS.bind(ToolsMessages.param_error_value, marker.text(), ErrorText.describeLine(e)));
                }
                if (!isUsableDate(query.getDataSource(), boundValue)) {
                    throw new DBException(NLS.bind(
                        ToolsMessages.param_error_value,
                        marker.text(),
                        NLS.bind(ToolsMessages.param_error_date_database, value)));
                }
                boundValues.add(boundValue);
                boundTypes.add(type);
                newText.append('?');
                namedText.append(marker.text());
                boundParameters.putIfAbsent(key, new QueryHistory.Parameter(parameter.getName(), value, getHistoryType(type).getId()));
            }
            position = marker.end();
        }
        newText.append(text, position, text.length());
        namedText.append(text, position, text.length());
        SQLQuery rewritten = new SQLQuery(query.getDataSource(), newText.toString(), query.getOffset(), query.getLength());
        if (!boundValues.isEmpty()) {
            rewritten.setData(new BoundValues(boundValues, boundTypes, namedText.toString(), List.copyOf(boundParameters.values())));
        }
        return rewritten;
    }

    /**
     * Whether a date stays the same day on its way to the server; true for what is no date. Most drivers drop the era of a date
     * BC, and most servers end at the year 9999: MySQL makes NULL of a later date. So only the databases that are known to keep
     * such a date get one.
     */
    private static boolean isUsableDate(@Nullable DBPDataSource dataSource, @Nullable Object value) {
        boolean bc = DateTimeDataFormatter.isBC(value);
        if (!bc && !DateTimeDataFormatter.isAfterYear9999(value)) {
            return true;
        }
        return dataSource instanceof PostgreDataSource || dataSource instanceof SQLiteDataSource
            || bc && dataSource instanceof OracleDataSource && OracleTimestampConverter.isOracleDate(value, Types.TIMESTAMP);
    }

    /**
     * The type a value is bound with: choice and lookup values are text (their lists are not recorded in the history).
     */
    @NotNull
    private static QueryLibraryParameter.Type getHistoryType(@NotNull QueryLibraryParameter.Type type) {
        return switch (type) {
            case NUMBER, DATE, DATETIME, BOOLEAN -> type;
            default -> QueryLibraryParameter.Type.TEXT;
        };
    }

    /**
     * Whether {@link QueryDefaults#apply} moves the context's session to another database instance (a PostgreSQL database): the
     * context's session is then reopened there, which ends its transaction. In-memory model data only (the window asks
     * about that transaction in the EDT before the run, {@link QueryLibraryEditor#prepareExecution}).
     */
    boolean changesInstance(@NotNull DBCExecutionContext context) {
        DBCExecutionContextDefaults<?, ?> defaults = context.getContextDefaults();
        if (database == null || defaults == null || !defaults.supportsCatalogChange()) {
            return false;
        }
        DBSInstance instance = DBUtils.findObject(context.getDataSource().getAvailableInstances(), database);
        return instance != null && instance != context.getOwnerInstance();
    }

    private static int toSqlType(@NotNull QueryLibraryParameter.Type type) {
        return switch (type) {
            case NUMBER -> Types.NUMERIC;
            case DATE -> Types.DATE;
            case DATETIME -> Types.TIMESTAMP;
            case BOOLEAN -> Types.BOOLEAN;
            default -> Types.VARCHAR;
        };
    }

    /**
     * The parameters of the text of a run, a schedule or the definitions, in order of first use: true for {@code :name}
     * (bound), false for {@code ${name}} (SQL text). Found as the run finds them, with the connection's dialect; nothing
     * connects. Names that differ only in case are one parameter, spelled as it is used first.
     *
     * @param container the connection the text runs on; null (not chosen yet): found with a plain SQL dialect
     */
    @NotNull
    static Map<String, Boolean> detect(@Nullable DBPDataSourceContainer container, @NotNull String sql) {
        Map<String, Boolean> result = new LinkedHashMap<>();
        Set<String> found = new HashSet<>();
        for (SQLScriptElement element : SQLScriptBatches.extractQueries(container, sql)) {
            if (!(element instanceof SQLQuery query)) {
                continue;
            }
            for (Marker marker : findMarkers(query)) {
                String name = marker.parameter().getName();
                // A "?" has no name to ask for: the run refuses it
                if ((marker.parameter().isNamed() || marker.isSqlText()) && found.add(name.toLowerCase(Locale.ROOT))) {
                    result.put(name, !marker.isSqlText());
                }
            }
        }
        return result;
    }

    /**
     * A parameter as it is written in a query's text.
     */
    private record Marker(@NotNull SQLQueryParameter parameter, @NotNull String text, int start, int end) {
        /**
         * Whether the value goes into the SQL as text. Not told by getOriginalName: it has no ${ } for a variable found in
         * a string, a quoted name, a comment or DDL.
         */
        boolean isSqlText() {
            return text.startsWith("$") || text.startsWith("{{"); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    /**
     * The parameters the parser found in a query, in the order of the text.
     */
    @NotNull
    private static List<Marker> findMarkers(@NotNull SQLQuery query) {
        List<SQLQueryParameter> parameters = new ArrayList<>(CommonUtils.safeList(query.getParameters()));
        parameters.sort(Comparator.comparingInt(SQLQueryParameter::getTokenOffset));
        String text = query.getText();
        List<Marker> markers = new ArrayList<>(parameters.size());
        int position = 0;
        for (SQLQueryParameter parameter : parameters) {
            int start = parameter.getTokenOffset();
            int end = start + parameter.getTokenLength();
            if (start >= position && end <= text.length()) {
                markers.add(new Marker(parameter, text.substring(start, end), start, end));
                position = end;
            }
        }
        return markers;
    }

    //////////////////////////////////////////////////////////
    // A bound run reopened from the query history

    /**
     * The bound values of a run reopened from the query history (Query History: Open, Execute). The window binds the
     * {@code :name} parameters of its text as values again, with the recorded types; a parameter the text got since then
     * is text. Values typed in the dialog replace the recorded ones for the window's next runs.
     */
    static final class Recorded {
        private final List<QueryLibraryParameter> definitions = new ArrayList<>();
        private final Map<String, String> values = new LinkedHashMap<>();

        Recorded(@NotNull List<QueryHistory.Parameter> parameters) {
            for (QueryHistory.Parameter parameter : parameters) {
                QueryLibraryParameter definition = new QueryLibraryParameter(parameter.name());
                definition.setType(QueryLibraryParameter.Type.fromId(parameter.type()));
                definitions.add(definition);
                values.put(parameter.name(), CommonUtils.notEmpty(parameter.value()));
            }
        }

        /**
         * Makes the binding of a run (EDT).
         *
         * @param title     the window name, in the dialog title
         * @param container the connection (lookup values), or null
         * @param sql       the text that runs
         * @param ask       false to use the recorded values without asking when every parameter has one (History: Execute)
         * @return the binding, or null if canceled
         */
        @Nullable
        SqlParameterBinding prepareExecution(
            @NotNull Component parent,
            @NotNull String title,
            @Nullable DBPDataSourceContainer container,
            @NotNull String sql,
            boolean ask
        ) {
            Map<String, Boolean> kinds = detect(container, sql);
            if (kinds.isEmpty()) {
                return SqlParameterBinding.NONE;
            }
            List<QueryLibraryParameter> fields = QueryParameterDefinitionsDialog.merge(definitions, kinds);
            if (ask || !hasValues(fields)) {
                Map<String, String> answer = QueryParameterDialog.open(parent, title, fields, kinds, values, container, null);
                if (answer == null) {
                    return null;
                }
                answer.forEach((name, value) -> QueryLibraryParameter.putValue(values, name, value));
            }
            return new QueryParameterBinder(fields, values, null, null);
        }

        private boolean hasValues(@NotNull List<QueryLibraryParameter> fields) {
            for (QueryLibraryParameter field : fields) {
                if (QueryLibraryParameter.findValue(values, field.getName()) == null) {
                    return false;
                }
            }
            return true;
        }
    }

    //////////////////////////////////////////////////////////
    // Parameters of a query window's script (values as SQL text)

    /**
     * The engine's parameter provider of a query window: the engine calls it in the job thread only for the parameters
     * of a statement that script variables and defaults do not fill. It asks in the EDT ({@link QueryParameterDialog},
     * script mode) and waits; the engine writes the values into the statement as SQL text (SWT:
     * {@code SQLEditorParametersProvider} + {@code SQLQueryParameterBindDialog}).
     */
    static final class ScriptProvider extends SQLParametersProviderBase {
        private final Component parent;

        ScriptProvider(@NotNull Component parent) {
            this.parent = parent;
        }

        @Nullable
        @Override
        protected Boolean collectAndAssignVariables(
            @NotNull SQLScriptContext scriptContext,
            @NotNull SQLQuery sqlStatement,
            @NotNull List<SQLQueryParameter> parameters,
            @NotNull Supplier<DBDDataReceiver> dataReceiverSupplier
        ) {
            QueryParameterDialog.Action[] action = {QueryParameterDialog.Action.CANCEL};
            try {
                SwingUtilities.invokeAndWait(() -> action[0] = askScriptValues(parent, sqlStatement, parameters));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            } catch (InvocationTargetException e) {
                log.error("Parameter dialog failed", e.getTargetException());
                return false;
            }
            switch (action[0]) {
                case RUN -> {
                    // Values are remembered for the rest of the script, as in the SWT editor
                    for (SQLQueryParameter parameter : parameters) {
                        if (parameter.isNamed()) {
                            if (scriptContext.hasVariable(parameter.getName())) {
                                scriptContext.setVariable(parameter.getName(), parameter.getValue());
                            } else if (scriptContext.hasVariable(parameter.getVarName())) {
                                scriptContext.setVariable(parameter.getVarName(), parameter.getValue());
                            } else {
                                scriptContext.setParameterDefaultValue(parameter.getName(), parameter.getValue());
                            }
                        }
                    }
                    return true;
                }
                case IGNORE -> {
                    scriptContext.setIgnoreParameters(true);
                    return null;
                }
                default -> {
                    return false;
                }
            }
        }
    }

    /**
     * Asks for the values of a statement's parameters (EDT) and, on Execute, assigns them and remembers them by name.
     * Parameters with the same name (ignoring case) are one field, in the order the names first appear; unnamed ones ({@code ?}) are
     * numbered.
     */
    @NotNull
    private static QueryParameterDialog.Action askScriptValues(
        @Nullable Component parent,
        @NotNull SQLQuery query,
        @NotNull List<SQLQueryParameter> parameters
    ) {
        Map<String, List<SQLQueryParameter>> parametersByName = new LinkedHashMap<>();
        for (SQLQueryParameter parameter : parameters) {
            String name = parameter.isNamed() ? parameter.getName() : "?" + (parameter.getOrdinalPosition() + 1); //$NON-NLS-1$
            // The script's variables ignore case too (SQLScriptContext)
            String key = parametersByName.keySet().stream().filter(name::equalsIgnoreCase).findFirst().orElse(name);
            parametersByName.computeIfAbsent(key, k -> new ArrayList<>()).add(parameter);
        }
        SQLQueryParameterRegistry registry = SQLQueryParameterRegistry.getInstance();
        List<QueryParameterForm.Field> fields = new ArrayList<>();
        Map<String, String> initialValues = new LinkedHashMap<>();
        for (Map.Entry<String, List<SQLQueryParameter>> entry : parametersByName.entrySet()) {
            SQLQueryParameter first = entry.getValue().getFirst();
            String value = first.getValue();
            if (value == null && first.isNamed()) {
                SQLQueryParameterRegistry.ParameterInfo saved = registry.getParameter(first.getName());
                value = saved != null ? saved.value : null;
            }
            initialValues.put(entry.getKey(), CommonUtils.notEmpty(value));
            String marker = first.isNamed() ? CommonUtils.notEmpty(first.getOriginalName()) : "?"; //$NON-NLS-1$
            fields.add(new QueryParameterForm.Field(new QueryLibraryParameter(entry.getKey()), marker, true));
        }
        QueryParameterDialog.Answer answer = QueryParameterDialog.openForScript(parent, query.getText(), fields, initialValues);
        if (answer.action() == QueryParameterDialog.Action.RUN) {
            for (Map.Entry<String, List<SQLQueryParameter>> entry : parametersByName.entrySet()) {
                String value = answer.values().getOrDefault(entry.getKey(), ""); //$NON-NLS-1$
                for (SQLQueryParameter parameter : entry.getValue()) {
                    parameter.setValue(value);
                    parameter.setVariableSet(!CommonUtils.isEmpty(value));
                    if (parameter.isNamed()) {
                        registry.setParameter(parameter.getName(), value);
                    }
                }
            }
            registry.save();
        }
        return answer.action();
    }
}
