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
package com.seizia.chromite.model.ai.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.ai.AIFunctionDescriptor;
import com.seizia.chromite.model.ai.agent.AIToolAccess;
import com.seizia.chromite.model.ai.agent.AIToolAccessClassifier;
import com.seizia.chromite.model.ai.agent.AIToolArgumentException;
import com.seizia.chromite.model.ai.agent.AIToolCallContext;
import com.seizia.chromite.model.ai.agent.AIToolExecutor;
import com.seizia.chromite.model.ai.agent.AIToolPreviewProvider;
import com.seizia.chromite.model.exec.plan.DBCPlan;
import com.seizia.chromite.model.exec.plan.DBCPlanCostNode;
import com.seizia.chromite.model.exec.plan.DBCPlanNode;
import com.seizia.chromite.model.exec.plan.DBCPlanUtils;
import com.seizia.chromite.model.exec.plan.DBCQueryPlanner;
import com.seizia.chromite.model.exec.plan.DBCQueryPlannerConfiguration;
import com.seizia.chromite.model.sql.SQLQueryType;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Execution plan tools: estimated plan, actual plan with run-time statistics, plan comparison — as structured JSON.
 *
 * 설계(docs/chromite/ai-agent.md "설계 결정과 이유" — 계획은 DB 원래 형식에서 직접):
 * <ul>
 *     <li>SQL Server: 예상은 {@code SET SHOWPLAN_XML ON}(실행하지 않음), 실제는 {@code SET STATISTICS XML, IO, TIME ON}으로 실행해
 *     계획 XML과 I/O·시간 메시지를 받는다. PostgreSQL: {@code EXPLAIN (FORMAT JSON, VERBOSE)}, 실제는 {@code ANALYZE, BUFFERS}를 더한다.
 *     MySQL: {@code EXPLAIN FORMAT=JSON}, 실제는 MariaDB {@code ANALYZE FORMAT=JSON}, MySQL {@code EXPLAIN ANALYZE}(글자 트리).
 *     Oracle: {@code EXPLAIN PLAN} + {@code DBMS_XPLAN.DISPLAY}와 PLAN_TABLE 행(롤백), 실제는 {@code GATHER_PLAN_STATISTICS} 힌트로 실행한 커서의
 *     {@code V$SQL_PLAN_STATISTICS_ALL} 행과 {@code DBMS_XPLAN.DISPLAY_CURSOR('ALLSTATS LAST')}(Diagnostics/Tuning Pack 필요 없음).
 *     그 밖의 DB는 드라이버 계획기({@link DBCQueryPlanner}) 노드.</li>
 *     <li>실제 계획은 문장을 실행한다. 읽기라고 증명된 문장은 읽기 전용 보호 안에서 실행해 READ다. 아니면 WRITE로 올리고(확인 요청에 실행 후 롤백한다는
 *     줄을 보임) 항상 롤백되는 트랜잭션에서 잰다({@link AgentSql.Mode#ROLLBACK}: 에이전트 트랜잭션이 열려 있으면 거부, 그 일을 버리지 않기 위해).
 *     롤백이 되돌리지 못하는 것(시퀀스 진행, 쓴 IDENTITY·AUTO_INCREMENT 값, 비트랜잭션 엔진 표의 쓰기)은 남는다. 그래서 확인 요청의
 *     미리 보기({@link #getPreview}), 결과의 {@code note}, 도구 설명은 롤백한다는 말과 함께 그런 것은 남는다고 같은 한 문장으로 말한다. 문장 형태를
 *     알아내 글을 고르지 않는다: 그 글은 측정이 받는 모든 문장에 맞아야 하고, 형태 목록은 늘 모자란다.
 *     "단일 연결" 연결(공유 세션)에서는 계획 도구를 모두 거절한다({@link AgentSql#sharedSessionReadRefusal}): 그 세션에는 읽기 전용
 *     트랜잭션도 롤백할 자기 트랜잭션도 없어, 읽기로 보이는 문장(쓰는 함수를 부르는 SELECT)의 실제 계획도 사용자 세션에서 썼다. 확인 요청을
 *     띄우기 전에 거절하도록 호출별 분류({@link #classify})의 처음에서 하고, {@link AgentSql#run}도 같은 호출을 거절한다.</li>
 *     <li>측정이 받는 문장은 DB마다 한 곳({@link #unmeasured})에 둔다: 서버의 측정 문장이 받는 문장(PostgreSQL {@code EXPLAIN}, MariaDB
 *     {@code ANALYZE}, MySQL {@code EXPLAIN ANALYZE}의 문법, Oracle은 힌트를 넣을 첫 키워드), SQL Server는 쿼리를 실행하지 않아 계획이 없는
 *     문장. 문장의 글로 측정하지 못한다고 알 수 있으면 확인 요청 전에 분류({@link #classify})에서 거절한다. 사용자에게 실행하지 않을 호출을
 *     허락받지 않기 위해서다. 문장에 따라 계획이 있기도 한 것(SQL Server 프로시저 호출, 블록, DECLARE, ALTER)은 전처럼 묻는다.
 *     SQL Server가 계획 없이 끝나면 결과는 실행했다(측정이면 롤백 문장)와 계획이 없다를 말한다. SHOWPLAN 권한이 없으면 서버가 문장을
 *     자기 오류로 실패시키므로, 계획이 없다는 것은 권한 문제가 아니다.</li>
 *     <li>예상 계획은 읽기 전용 트랜잭션에서 만든다. MariaDB·MySQL은 쓰려고 표를 여는 문장(모든 데이터 변경, MySQL {@code WITH … UPDATE|DELETE},
 *     MariaDB {@code SELECT … FOR UPDATE}와 시퀀스 변경)을 거기서 계획하지 않는다. 그런 문장이 읽기라고 증명되지 않으면 롤백되는 트랜잭션에서
 *     계획하고 호출은 WRITE다({@link #plannedRolledBack}). 문장은 실행되지 않지만 서버가 계획하며 닿는 것(파생 표·하위 쿼리·뷰의 쓰는 함수, 시퀀스,
 *     사용자 변수)을 평가하므로 사용자가 확인해야 한다. 분류({@link #classifyEstimate})와 실행 방식({@link #plan})이 같은 판단을 불러, 읽기로 정한
 *     호출이 읽기 전용 트랜잭션 밖으로 나가지 않는다. 확인 요청의 미리 보기와 결과의 {@code note}는 실행하지 않았다, 롤백했다, 닿는 함수는 돌 수
 *     있다, 롤백이 되돌리지 못하는 것은 남는다고 말한다.</li>
 *     <li>그 밖의 DB의 계획기({@link #genericPlan})는 DB마다 보내는 것이 다르다: EXPLAIN, 준비(prepare), 계획 표 쓰기, 문장 실행(Exasol, Altibase
 *     EXPLAIN PLAN = ON), 세션의 트랜잭션을 끝냄(SAP HANA, Exasol). 모델이 이를 알리지 않으므로 계획기는 에이전트 자기 세션의 늘 롤백되는
 *     트랜잭션({@link AgentSql.Mode#ROLLBACK})에서만 돈다. 사용자의 세션(연결의 기본 문맥, 쿼리 창)에도, 에이전트의 열린 트랜잭션에도 닿지
 *     않는다(그 트랜잭션이 없는 에이전트 문맥에서 돌고, 그런 문맥이 없으면 거절). 읽기라고 증명되지 않은 문장은 WRITE로 묻고({@link #plannerMayExecute}), "단일 연결" 연결에서는 모든 문장을 확인 요청
 *     전에 거절한다. 분류, 결과의 {@code note}, 미리 보기가 같은 판단을 부른다.</li>
 *     <li>SQL Server SHOWPLAN·STATISTICS 설정은 세션 설정이라 끝나면 늘 끈다. Oracle은 세션 설정(statistics_level)을 바꾸지 않고 힌트를 쓴다.</li>
 *     <li>가상 인덱스({@code whatIfIndex}): PostgreSQL hypopg가 그 DB에 있을 때만 쓴다. 확장을 만들지 않고, 없으면 이유를 돌려준다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성
 * - 2026-11-08 Oracle 실제 계획, whatIfIndex(hypopg), Oracle 계획 노드를 {@link PlanParser#parseOracle}로 옮겨 예상·실제 계획이 함께 씀
 *   (docs/chromite/ai-agent.md "1b단계 도구")
 * - 2026-11-08 Oracle 실제 계획의 첫 키워드 찾기: 앞 공백·주석은 반복문({@link #skipLeadingComments})으로 건너뛰고 정규식은 그 자리의 키워드만
 *   본다. 주석 패턴의 그룹이 글자마다 반복되어 약 2,000자 넘는 머리 주석에서 StackOverflowError가 났다(회귀 테스트
 *   {@code PlanToolsOracleHintTest}, docs/chromite/regression-tests.md)
 * - 2026-11-12 "단일 연결" 연결에서 읽기라고 증명되지 않은 문장의 실제 계획을 거절함(앱 변경 #91). 공유 세션에서는 롤백이 없어 측정한 UPDATE가
 *   사용자 세션에서 실행·커밋됐다 (docs/chromite/ai-agent.md "공유 세션에서 롤백에 기대는 호출")
 * - 2026-11-12 한 문장에 속할 수 없는 단어가 있으면 계획 도구가 거절함(앱 변경 #93, {@link #requireOneStatement}). SQL Server는 {@code ;} 없이
 *   문장을 이어 써서, getActualPlan {@code SELECT 1 AS a DELETE FROM dbo.t COMMIT}이 롤백되는 측정 안에서 DELETE를 커밋했다
 *   (docs/chromite/ai-agent.md "읽기 판정의 토큰 검사")
 * - 2026-11-12 계획 도구가 끝의 {@code ;}를 runSql과 같은 판단으로 남김({@code trimTrailingDelimiter}, #87과 같은 원인): SQL Server MERGE의 실제
 *   계획이 "must be terminated by a semi-colon"으로 실패했다 (docs/chromite/ai-agent.md "읽기 판정의 토큰 검사")
 * - 2026-11-15 hypopg가 없을 때의 안내가 changeSchema createIndex를 부름, MCP 힌트용 가장 높은 분류({@link #getHighestAccess})
 *   (도구 정리, docs/chromite/ai-agent.md "별칭")
 * - 2026-12-14 {@code getActualPlan}의 분류가 데이터 소스를 {@link AIToolCallContext#getDataSource}로 받음(앱 변경 339): 연결하지 않은 연결에서
 *   READ로 정한 문장을 실행기가 연결한 뒤 다시 정하고, "단일 연결"의 거절도 그때 한다 (docs/chromite/ai-agent.md "권한 분류를 정하는 때")
 * - 2026-12-14 측정의 확인 요청 미리 보기와 결과 {@code note}가 롤백이 되돌리지 못하는 것(시퀀스 진행 등)은 남는다고 말함(앱 변경 340).
 *   "then rolls it back"·"rolled back"만 말해, 시퀀스를 진행한 측정을 허용하면 값이 바뀐 채 남는데도 되돌린다고 알렸다
 *   (docs/chromite/ai-agent.md "실제 계획 측정의 롤백이 되돌리지 못하는 것")
 * - 2026-12-14 측정하지 못할 문장을 확인 요청 전에 거절함({@link #unmeasured}), SQL Server의 계획 없는 결과가 실행·롤백과 계획 없음을 말함
 *   (앱 변경 343). 측정이 받지 않는 문장(예: Oracle·PostgreSQL·MariaDB의 {@code CREATE TABLE})을 WRITE로 물은 뒤 INVALID·문법 오류로
 *   끝났고, SQL Server는 실행한 문장에 "SHOWPLAN permission is needed"라고 답했다 (docs/chromite/ai-agent.md "측정하지 못하는 문장")
 * - 2026-12-14 SQL Server {@code GRANT}·{@code REVOKE}·{@code DENY}와 {@code ALTER VIEW|PROC(EDURE)|FUNCTION|TRIGGER}도 확인 요청 전에
 *   거절함(앱 변경 347). 실행해 보아 계획이 없는데도 WRITE로 물은 뒤 실행·롤백하고 "It produced no plan"으로 끝났다
 *   (docs/chromite/ai-agent.md "측정하지 못하는 문장")
 * - 2026-12-15 MariaDB·MySQL이 읽기 전용 트랜잭션에서 계획하지 않는 데이터 변경의 예상 계획을 WRITE로 묻고 롤백되는 트랜잭션에서 만듦
 *   ({@link #plannedRolledBack}, 앱 변경 348). 전에는 서버의 "Cannot execute statement in a READ ONLY transaction"으로 끝났다. 미리 보기는
 *   예상 계획 호출에서 그 문장 위에만 주석을 단다(전에는 모든 계획 도구에 "Runs and rolls back"). MCP 힌트용 가장 높은 분류는 explainQuery·
 *   comparePlans가 WRITE (docs/chromite/ai-agent.md "MariaDB·MySQL 데이터 변경의 예상 계획")
 * - 2026-12-15 그 밖의 DB의 계획기가 에이전트 세션의 롤백되는 트랜잭션에서 계획함({@link #genericPlan}, 앱 변경 351). 전에는 연결의 기본
 *   문맥에서 READ로 묻지 않고 계획해, 계획기가 문장을 실행하거나 트랜잭션을 끝내면 그 문맥(단일 연결이면 쿼리 창의 세션)에 닿았고 database
 *   인자도 보지 않았다. 읽기라고 증명되지 않은 문장은 WRITE로 묻고({@link #plannerMayExecute}), "단일 연결" 연결에서는 묻기 전에 거절한다
 *   (docs/chromite/ai-agent.md "드라이버 계획기의 예상 계획")
 * - 2026-12-21 드라이버 계획기의 노드 목록에서 null을 건너뛰고, 읽지 못하는 노드(게터의 런타임 예외)는 그 계획의 오류로 알림({@link DBCPlanUtils},
 *   결함 646). 전에는 null 뿌리·자식에서 도구 결과가 NPE의 JVM 글("Cannot invoke … because "node" is null")뿐이었다
 *   (docs/chromite/ai-agent.md "드라이버 계획기의 예상 계획")
 * - 2026-12-22 "단일 연결" 연결에서 계획 도구를 모두 확인 요청 전에 거절함({@link #classify}, 작업 692, 사용자 결정). 읽기라고 판정한
 *   {@code SELECT f()}의 실제 계획이 사용자 세션에서 쓰는 함수를 실행했다. 실제 계획·MariaDB/MySQL·드라이버 계획기별 거절은 이 거절에
 *   들어가 지움 (docs/chromite/ai-agent.md "단일 연결 연결의 읽기 도구")
 * - 2026-12-27 글이 없는 오류를 결과에 말로 적음({@link AIToolExecutor#getMessage}): "null"이라고 적었다 (작업 777)
 * - 2026-12-27 {@link #unmeasured}: 연결하기 전의 MariaDB 드라이버 연결은 MySQL 서버일 수 있어 두 서버 모두 측정하지 않는 문장만 거절함 (작업 824)
 * - 2026-12-28 드라이버 계획기로 묻는 확인 요청이 조회를 묻는 까닭도 적음
 *   (작업 1121, docs/chromite/ai-agent.md "읽기에서 부를 수 있는 함수")
 * - 2026-12-28 서버가 달리 읽을 수 있는 글에 숨은 문장도 봄 (작업 1129, docs/chromite/ai-agent.md "숨은 문장")
 * - 2026-12-28 다섯 서버의 조회가 부르는 함수도 봄. getActualPlan의 확인 요청이 까닭을 적음
 *   (작업 1121, docs/chromite/ai-agent.md "다섯 서버의 함수")
 */
public class PlanTools extends AgentTool implements AIToolAccessClassifier, AIToolPreviewProvider {

    private static final String SHOWPLAN_COLUMN = "Showplan"; //$NON-NLS-1$
    private static final AgentLimits ORACLE_PLAN_LIMITS = new AgentLimits(1000, 4000, AgentLimits.DEFAULT_BYTES);
    // The first DML keyword where the statement starts (after its leading comments, skipped by skipLeadingComments);
    // a WITH query's first SELECT (the first query block). Only single-character repetitions: java.util.regex runs a
    // repeated group recursively, once per repetition, so a group per comment character overflowed the stack on long
    // comments, and an ambiguous comment group backtracked exponentially (CodeQL java/redos)
    private static final Pattern ORACLE_FIRST_KEYWORD = Pattern.compile(
        "(?:WITH\\b.*?)?\\b(SELECT|INSERT|UPDATE|DELETE|MERGE)\\b", //$NON-NLS-1$
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern ORACLE_HINT = Pattern.compile("\\s*/\\*\\+(.*?)\\*/", Pattern.DOTALL); //$NON-NLS-1$
    private static final Pattern CREATE_INDEX = Pattern.compile("\\s*CREATE\\s+(UNIQUE\\s+)?INDEX\\b", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    private static final String ROLLED_BACK_NOTE = "The statement was executed in a transaction that was rolled back; what a " +
        "rollback can't undo, e.g. a sequence advance, stays.";
    // An estimated plan of MariaDB or MySQL made in a rolled-back transaction (plannedRolledBack): the statement is not executed,
    // but the server evaluates what it reaches while it plans (docs/chromite/ai-agent.md "MariaDB·MySQL 데이터 변경의 예상 계획")
    private static final String PLANNED_ROLLED_BACK_NOTE = "The statement was not executed: it was planned in a transaction that " +
        "was rolled back. Functions it reaches (also through views and subqueries) may have run while it was planned; what a " +
        "rollback can't undo stays: non-transactional tables, sequences, user variables.";
    private static final String PLANNED_ROLLED_BACK_PREVIEW = "-- Planned, not executed, in a transaction that is rolled back.\n" +
        "-- Functions it reaches (also through views and subqueries) can run while it is planned;\n" +
        "-- what a rollback can't undo stays: non-transactional tables, sequences, user variables\n";
    // A statement not provably read-only, planned by a database's own planner (plannerMayExecute) in a rolled-back
    // transaction: some planners execute the statement to plan it (docs/chromite/ai-agent.md "드라이버 계획기의 예상 계획")
    private static final String DRIVER_PLANNED_NOTE = "The statement was planned by the database's own planner in a transaction " +
        "that was rolled back. A planner may execute the statement to plan it; what a rollback can't undo stays.";
    private static final String DRIVER_PLANNED_PREVIEW = "-- Planned by the database's own planner in a transaction that is rolled back;\n" +
        "-- a planner may execute the statement to plan it, and what a rollback can't undo stays\n";
    // MariaDB and MySQL refuse in a read-only transaction to plan a statement that opens a table for writing: every data change
    private static final Set<String> MYSQL_DATA_CHANGES = Set.of("INSERT", "REPLACE", "UPDATE", "DELETE");
    // The query forms of MariaDB whose FOR UPDATE or sequence change it also refuses to plan in a read-only transaction
    private static final Set<String> MARIADB_QUERIES = Set.of("SELECT", "WITH", "VALUES");
    private static final String ORACLE_TAKES = "Oracle actual plans take a SELECT, INSERT, UPDATE, DELETE or MERGE statement (or a WITH query)";
    // The statements each server's measuring statement accepts (PostgreSQL EXPLAIN, MariaDB ANALYZE, MySQL EXPLAIN ANALYZE); a
    // WITH query and a parenthesized SELECT start with WITH or SELECT here (the words skip parentheses)
    private static final Set<String> POSTGRESQL_MEASURED = Set.of(
        "SELECT", "WITH", "VALUES", "TABLE", "INSERT", "UPDATE", "DELETE", "MERGE", "EXECUTE", "DECLARE");
    private static final Set<String> MARIADB_MEASURED = Set.of("SELECT", "WITH", "VALUES", "INSERT", "REPLACE", "UPDATE", "DELETE");
    private static final Set<String> MYSQL_MEASURED = Set.of("SELECT", "WITH", "TABLE", "INSERT", "REPLACE", "UPDATE", "DELETE");
    // What may follow AS in PostgreSQL CREATE TABLE ... AS (a query); AS in a column definition is followed by IDENTITY or an expression
    private static final Set<String> POSTGRESQL_CTAS_QUERY = Set.of("SELECT", "WITH", "VALUES", "TABLE", "EXECUTE");
    // SQL Server statements that run no query, so SET STATISTICS XML returns no plan for them
    private static final Set<String> SQLSERVER_NO_PLAN_CREATE = Set.of(
        "TABLE", "VIEW", "PROC", "PROCEDURE", "FUNCTION", "TRIGGER", "SEQUENCE", "SCHEMA");
    // ALTER of a routine or view only stores its definition; ALTER TABLE, INDEX and the rest stay asked (some forms scan data)
    private static final Set<String> SQLSERVER_NO_PLAN_ALTER = Set.of("VIEW", "PROC", "PROCEDURE", "FUNCTION", "TRIGGER");
    private static final Set<String> SQLSERVER_NO_PLAN_FIRST = Set.of(
        "DROP", "TRUNCATE", "COMMIT", "ROLLBACK", "SAVE", "GRANT", "REVOKE", "DENY");

    @NotNull
    @Override
    protected JsonElement call(
        @NotNull AIToolCallContext context,
        @NotNull String toolId,
        @NotNull Map<String, Object> args
    ) throws DBException {
        DBPDataSourceContainer container = requireConnection(context);
        AgentSql.connect(context.getMonitor(), container);
        String database = AgentArgs.getString(args, "database");
        return switch (toolId) {
            case "explainQuery" -> plan(context, container, database, AgentArgs.require(args, "sql"), false);
            case "getActualPlan" -> plan(context, container, database, AgentArgs.require(args, "sql"), true);
            case "comparePlans" -> {
                boolean actual = AgentArgs.getBoolean(args, "actual", false);
                String sqlA = AgentArgs.require(args, "sqlA");
                String sqlB = AgentArgs.require(args, "sqlB");
                if (actual) {
                    BareCalls.Catalog catalog = AgentSql.catalog(context.getMonitor(), container, database);
                    QueryTools.requireReadOnly(container.getDataSource(), sqlA, "comparePlans with actual=true", catalog);
                    QueryTools.requireReadOnly(container.getDataSource(), sqlB, "comparePlans with actual=true", catalog);
                }
                JsonObject a = plan(context, container, database, sqlA, actual);
                JsonObject b = plan(context, container, database, sqlB, actual);
                JsonObject json = new JsonObject();
                JsonObject planA = a.getAsJsonObject("plan");
                JsonObject planB = b.getAsJsonObject("plan");
                json.add("diff", planA != null && planB != null ? PlanParser.compare(planA, planB) : new JsonObject());
                json.add("a", a);
                json.add("b", b);
                yield json;
            }
            case "whatIfIndex" -> whatIfIndex(context, container, database, args);
            default -> throw unknownTool(toolId);
        };
    }

    @Override
    public boolean supports(@NotNull AIFunctionDescriptor tool, @NotNull DbFamily family) {
        // The plan tools fall back to the driver's planner; hypothetical indexes exist only in PostgreSQL's hypopg
        return !tool.getId().equals("whatIfIndex") || family == DbFamily.POSTGRESQL;
    }

    // ------------------------------------------------------------------ hypothetical index (PostgreSQL hypopg)

    /**
     * Estimated plan before and after a hypothetical index. hypopg keeps the index in the backend's memory only (no catalog
     * row, nothing on disk, invisible to other sessions), so this stays a READ tool and runs in the read-only transaction;
     * the index is dropped again before the call ends. The extension is never created here: without it the tool says why.
     */
    @NotNull
    private JsonObject whatIfIndex(
        @NotNull AIToolCallContext context,
        @NotNull DBPDataSourceContainer container,
        @Nullable String database,
        @NotNull Map<String, Object> args
    ) throws DBException {
        DbFamily family = DbFamily.of(container);
        DBPDataSource dataSource = container.getDataSource();
        String sql = AgentSqlClassifier.stripTrailingDelimiter(dataSource, AgentArgs.require(args, "sql"));
        String index = AgentSqlClassifier.stripTrailingDelimiter(dataSource, AgentArgs.require(args, "index"));
        JsonObject result = new JsonObject();
        result.addProperty("family", family.getId());
        if (family != DbFamily.POSTGRESQL) {
            result.addProperty("available", false);
            result.addProperty("reason", "Hypothetical indexes need PostgreSQL with the hypopg extension; " + family.getDisplayName() +
                " has none in Chromite. Compare explainQuery before and after a real index (changeSchema createIndex, confirmed by the user) instead.");
            return result;
        }
        if (dataSource != null && QueryTools.splitScript(dataSource, sql).size() > 1) {
            throw new AIToolArgumentException("Pass exactly one statement in 'sql'");
        }
        if (!CREATE_INDEX.matcher(index).lookingAt() || dataSource != null && QueryTools.splitScript(dataSource, index).size() > 1) {
            throw new AIToolArgumentException("Argument 'index' must be one CREATE INDEX statement");
        }
        return AgentSql.run(context.getMonitor(), container, database, AgentSql.Mode.READ_ONLY, (connection, runner) -> {
            String version = null;
            try (Statement statement = connection.createStatement();
                 ResultSet rs = statement.executeQuery("SELECT extversion FROM pg_extension WHERE extname = 'hypopg'")) { //$NON-NLS-1$
                if (rs.next()) {
                    version = rs.getString(1);
                }
            }
            if (version == null) {
                boolean onServer;
                try (Statement statement = connection.createStatement();
                     ResultSet rs = statement.executeQuery("SELECT 1 FROM pg_available_extensions WHERE name = 'hypopg'")) { //$NON-NLS-1$
                    onServer = rs.next();
                }
                result.addProperty("available", false);
                result.addProperty("reason", onServer
                    ? "The hypopg extension is installed on the server but not created in this database. A user with CREATE privilege " +
                        "on the database can run CREATE EXTENSION hypopg; Chromite Agent does not create extensions. Until then compare " +
                        "explainQuery before and after a real index."
                    : "The hypopg extension is not installed on this PostgreSQL server (pg_available_extensions has no hypopg), so " +
                        "hypothetical indexes are not available. Compare explainQuery before and after a real index instead.");
                return result;
            }
            result.addProperty("available", true);
            result.addProperty("hypopgVersion", version);
            JsonObject before = PlanParser.parsePostgres(singleValue(connection, runner, "EXPLAIN (VERBOSE, FORMAT JSON) " + sql)); //$NON-NLS-1$
            long indexOid;
            String indexName;
            try (PreparedStatement statement = connection.prepareStatement("SELECT indexrelid, indexname FROM hypopg_create_index(?)")) { //$NON-NLS-1$
                statement.setString(1, index);
                try (ResultSet rs = statement.executeQuery()) {
                    if (!rs.next()) {
                        throw new DBException("hypopg did not create the hypothetical index");
                    }
                    indexOid = rs.getLong(1);
                    indexName = rs.getString(2);
                }
            }
            try {
                JsonObject after = PlanParser.parsePostgres(singleValue(connection, runner, "EXPLAIN (VERBOSE, FORMAT JSON) " + sql)); //$NON-NLS-1$
                JsonObject hypothetical = new JsonObject();
                hypothetical.addProperty("name", indexName);
                hypothetical.addProperty("definition", index);
                try (PreparedStatement statement = connection.prepareStatement("SELECT hypopg_relation_size(?)")) { //$NON-NLS-1$
                    statement.setLong(1, indexOid);
                    try (ResultSet rs = statement.executeQuery()) {
                        if (rs.next()) {
                            hypothetical.addProperty("estimatedSizeBytes", rs.getLong(1));
                        }
                    }
                }
                result.add("hypotheticalIndex", hypothetical);
                result.addProperty("indexUsed", after.toString().contains(indexName));
                result.add("diff", PlanParser.compare(before, after));
                result.add("before", before);
                result.add("after", after);
            } finally {
                try (PreparedStatement statement = connection.prepareStatement("SELECT hypopg_drop_index(?)")) { //$NON-NLS-1$
                    statement.setLong(1, indexOid);
                    statement.execute();
                }
            }
            return result;
        });
    }

    @NotNull
    private JsonObject plan(
        @NotNull AIToolCallContext context,
        @NotNull DBPDataSourceContainer container,
        @Nullable String database,
        @NotNull String rawSql,
        boolean actual
    ) throws DBException {
        DBPDataSource dataSource = container.getDataSource();
        // The ';' a statement needs stays, as runSql sends it (SQL Server MERGE fails without it)
        String sql = AgentSqlClassifier.trimTrailingDelimiter(dataSource, rawSql);
        // The statement is appended to EXPLAIN: a second statement after it must never run
        if (dataSource != null && QueryTools.splitScript(dataSource, sql).size() > 1) {
            throw new com.seizia.chromite.model.ai.agent.AIToolArgumentException("Pass exactly one statement");
        }
        requireOneStatement(dataSource, sql);
        DbFamily family = DbFamily.of(container);
        if (actual) {
            // getActualPlan was refused before the question already; comparePlans with actual=true is refused here
            requireMeasured(family, dataSource, sql);
        }
        // An estimated plan does not run the statement
        boolean measuredWrite = actual &&
            !AgentSqlClassifier.classify(dataSource, sql, AgentSql.catalog(context.getMonitor(), container, database)).readOnly();
        // The same test as the class the executor decided (classify): only a call decided as a write gets here with true
        boolean rolledBackPlan = !actual && plannedRolledBack(family, dataSource, sql);
        AgentSql.Mode mode = family == DbFamily.ORACLE || measuredWrite || rolledBackPlan
            ? AgentSql.Mode.ROLLBACK : AgentSql.Mode.READ_ONLY;
        JsonObject result = new JsonObject();
        result.addProperty("family", family.getId());
        result.addProperty("kind", actual ? "actual" : "estimated");
        if (measuredWrite) {
            result.addProperty("note", ROLLED_BACK_NOTE);
        } else if (rolledBackPlan) {
            result.addProperty("note", PLANNED_ROLLED_BACK_NOTE);
        } else if (plannerMayExecute(family, dataSource, sql)) {
            result.addProperty("note", DRIVER_PLANNED_NOTE);
        }
        switch (family) {
            case SQLSERVER -> AgentSql.run(context.getMonitor(), container, database, mode, (connection, runner) -> {
                sqlServerPlan(connection, runner, sql, actual, result);
                return null;
            });
            case POSTGRESQL -> AgentSql.run(context.getMonitor(), container, database, mode, (connection, runner) -> {
                String options = actual ? "ANALYZE, BUFFERS, VERBOSE, FORMAT JSON" : "VERBOSE, FORMAT JSON";
                String json = singleValue(connection, runner, "EXPLAIN (" + options + ") " + sql); //$NON-NLS-1$ //$NON-NLS-2$
                result.add("plan", PlanParser.parsePostgres(json));
                return null;
            });
            case MYSQL, MARIADB -> AgentSql.run(context.getMonitor(), container, database, mode, (connection, runner) -> {
                if (!actual) {
                    result.add("plan", rawPlan(JsonParser.parseString(singleValue(connection, runner, "EXPLAIN FORMAT=JSON " + sql)))); //$NON-NLS-1$
                } else if (family == DbFamily.MARIADB) {
                    result.add("plan", rawPlan(JsonParser.parseString(singleValue(connection, runner, "ANALYZE FORMAT=JSON " + sql)))); //$NON-NLS-1$
                } else {
                    JsonObject text = new JsonObject();
                    text.addProperty("tree", singleValue(connection, runner, "EXPLAIN ANALYZE " + sql)); //$NON-NLS-1$
                    result.add("plan", text);
                }
                return null;
            });
            case ORACLE -> {
                if (actual) {
                    // The cursor statistics are read from V$ views, which a read-only transaction may read
                    AgentSql.run(context.getMonitor(), container, database, measuredWrite ? AgentSql.Mode.ROLLBACK : AgentSql.Mode.READ_ONLY,
                        (connection, runner) -> {
                            oracleActualPlan(connection, runner, sql, result);
                            return null;
                        });
                } else {
                    AgentSql.run(context.getMonitor(), container, database, AgentSql.Mode.ROLLBACK, (connection, runner) -> {
                        oraclePlan(connection, runner, sql, result);
                        return null;
                    });
                }
            }
            default -> genericPlan(context, container, database, sql, result);
        }
        return result;
    }

    // ------------------------------------------------------------------ SQL Server

    private static void sqlServerPlan(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull String sql,
        boolean actual,
        @NotNull JsonObject result
    ) throws SQLException, DBException {
        List<String> plans = new ArrayList<>();
        List<String> messages = new ArrayList<>();
        JsonArray resultSets = new JsonArray();
        try (Statement statement = connection.createStatement()) {
            String[] on = actual
                ? new String[] {"SET STATISTICS XML ON", "SET STATISTICS IO ON", "SET STATISTICS TIME ON"} //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                : new String[] {"SET SHOWPLAN_XML ON"}; //$NON-NLS-1$
            String[] off = actual
                ? new String[] {"SET STATISTICS XML OFF", "SET STATISTICS IO OFF", "SET STATISTICS TIME OFF"} //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                : new String[] {"SET SHOWPLAN_XML OFF"}; //$NON-NLS-1$
            for (String s : on) {
                statement.execute(s);
            }
            runner.track(statement, true);
            try {
                boolean isResultSet = statement.execute(sql);
                while (true) {
                    AgentSql.collectWarnings(statement.getWarnings(), messages);
                    statement.clearWarnings();
                    if (isResultSet) {
                        try (ResultSet rs = statement.getResultSet()) {
                            ResultSetMetaData meta = rs.getMetaData();
                            if (meta.getColumnCount() == 1 && meta.getColumnLabel(1).contains(SHOWPLAN_COLUMN)) {
                                while (rs.next()) {
                                    plans.add(rs.getString(1));
                                }
                            } else {
                                // Rows of the measured query: count them, the model wants the plan, not the data
                                int rows = 0;
                                while (rs.next()) {
                                    rows++;
                                }
                                resultSets.add(rows);
                            }
                        }
                    } else if (statement.getUpdateCount() == -1) {
                        break;
                    }
                    isResultSet = statement.getMoreResults();
                }
            } finally {
                runner.track(statement, false);
                for (String s : off) {
                    try {
                        statement.execute(s);
                    } catch (SQLException e) {
                        messages.add("Can't reset " + s + ": " + AIToolExecutor.getMessage(e));
                    }
                }
            }
        }
        if (plans.isEmpty()) {
            // Not a permission problem: without SHOWPLAN the server fails the statement itself with its own error (SET
            // STATISTICS XML, "Permissions"); a statement that runs no query just has no plan
            String cause = "SQL Server makes plans only for statements that run a query.";
            throw new DBException(!actual ? "The server returned no plan: " + cause
                : (result.has("note") ? result.get("note").getAsString() : "The statement was executed.") + " It produced no plan: " + cause);
        }
        JsonArray parsed = new JsonArray();
        for (String xml : plans) {
            parsed.add(PlanParser.parseSqlServer(xml));
        }
        result.add("plan", plans.size() == 1 ? parsed.get(0) : merge(parsed));
        if (actual) {
            JsonObject runtime = new JsonObject();
            runtime.add("resultRows", resultSets);
            JsonArray msg = new JsonArray();
            messages.forEach(msg::add);
            runtime.add("statisticsMessages", msg);
            result.add("runtime", runtime);
        }
    }

    // Several batches/plans (e.g. a statement list): one object with all statements, hotspots and findings
    @NotNull
    private static JsonObject merge(@NotNull JsonArray plans) {
        JsonObject merged = new JsonObject();
        JsonArray statements = new JsonArray();
        JsonArray hotspots = new JsonArray();
        JsonArray findings = new JsonArray();
        for (JsonElement p : plans) {
            JsonObject plan = p.getAsJsonObject();
            statements.addAll(plan.getAsJsonArray("statements"));
            hotspots.addAll(plan.getAsJsonArray("hotspots"));
            findings.addAll(plan.getAsJsonArray("findings"));
        }
        merged.add("statements", statements);
        merged.add("hotspots", hotspots);
        merged.add("findings", findings);
        return merged;
    }

    // ------------------------------------------------------------------ Oracle

    private static void oraclePlan(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull String sql,
        @NotNull JsonObject result
    ) throws SQLException {
        String id = "chr_ai_" + UUID.randomUUID().toString().substring(0, 8); //$NON-NLS-1$
        try (Statement statement = connection.createStatement()) {
            runner.track(statement, true);
            try {
                statement.execute("EXPLAIN PLAN SET STATEMENT_ID = '" + id + "' FOR " + sql); //$NON-NLS-1$ //$NON-NLS-2$
            } finally {
                runner.track(statement, false);
            }
        }
        JsonObject rows = runner.query(connection,
            "SELECT id, parent_id, operation, options, object_owner, object_name, cost, cardinality, bytes, " + //$NON-NLS-1$
                "access_predicates, filter_predicates FROM plan_table WHERE statement_id = ? ORDER BY id", //$NON-NLS-1$
            List.of(id), ORACLE_PLAN_LIMITS, true);
        JsonObject text = runner.query(connection, "SELECT plan_table_output FROM TABLE(DBMS_XPLAN.DISPLAY(NULL, ?, 'TYPICAL'))", //$NON-NLS-1$
            List.of(id), ORACLE_PLAN_LIMITS, true);
        AgentJson.lowerCaseColumns(rows);
        result.add("plan", PlanParser.parseOracle(rows.getAsJsonArray("rows"), planText(text)));
    }

    /**
     * Oracle actual plan: runs the statement with the {@code GATHER_PLAN_STATISTICS} hint (row source statistics for this
     * cursor only, no session or system setting changes) and reads the last execution's statistics of its cursor.
     * The cursor is found by a marker comment in V$SQL, not by the session's previous statement: the driver may run its own
     * statements in between. Row source statistics, V$SQL and DBMS_XPLAN.DISPLAY_CURSOR need no Diagnostics or Tuning Pack.
     */
    private static void oracleActualPlan(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull String sql,
        @NotNull JsonObject result
    ) throws SQLException, DBException {
        String marker = "chr_ai_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        String hinted = oracleHint(sql, marker);
        JsonObject runtime = new JsonObject();
        long started = System.nanoTime();
        try (Statement statement = connection.createStatement()) {
            runner.track(statement, true);
            try {
                if (statement.execute(hinted)) {
                    // Fetch every row: the row source statistics are complete only when the cursor is exhausted
                    long rows = 0;
                    try (ResultSet rs = statement.getResultSet()) {
                        while (rs.next()) {
                            rows++;
                        }
                    }
                    runtime.addProperty("resultRows", rows);
                } else {
                    runtime.addProperty("updateCount", statement.getUpdateCount());
                }
            } finally {
                runner.track(statement, false);
            }
        }
        runtime.addProperty("elapsedMs", (System.nanoTime() - started) / 1_000_000);
        String sqlId;
        long child;
        try (PreparedStatement statement = connection.prepareStatement(
            "SELECT sql_id, child_number FROM v$sql WHERE sql_fulltext LIKE ? ORDER BY last_active_time DESC FETCH FIRST 1 ROWS ONLY")) { //$NON-NLS-1$
            // The marker is bound, so this query's own text does not contain it
            statement.setString(1, "%" + marker + "%"); //$NON-NLS-1$ //$NON-NLS-2$
            try (ResultSet rs = statement.executeQuery()) {
                if (!rs.next()) {
                    throw new DBException("The statement ran, but its cursor was not found in V$SQL (aged out of the shared pool)");
                }
                sqlId = rs.getString(1);
                child = rs.getLong(2);
            }
        } catch (SQLException e) {
            throw new DBException("The statement ran, but its run-time statistics can't be read: " + AIToolExecutor.getMessage(e) +
                ". Reading them needs SELECT on V$SQL, V$SQL_PLAN_STATISTICS_ALL and V$SESSION: GRANT SELECT_CATALOG_ROLE (or SELECT ANY DICTIONARY) TO <user>", e);
        }
        JsonObject rows = runner.query(connection,
            "SELECT id, parent_id, operation, options, object_owner, object_name, cost, cardinality, " + //$NON-NLS-1$
                "last_starts, last_output_rows, last_elapsed_time, last_cr_buffer_gets, last_disk_reads, last_memory_used, " + //$NON-NLS-1$
                "last_tempseg_size, access_predicates, filter_predicates " + //$NON-NLS-1$
                "FROM v$sql_plan_statistics_all WHERE sql_id = ? AND child_number = ? ORDER BY id", //$NON-NLS-1$
            List.of(sqlId, child), ORACLE_PLAN_LIMITS, true);
        JsonObject text = runner.query(connection,
            "SELECT plan_table_output FROM TABLE(DBMS_XPLAN.DISPLAY_CURSOR(?, ?, 'ALLSTATS LAST'))", //$NON-NLS-1$
            List.of(sqlId, child), ORACLE_PLAN_LIMITS, true);
        AgentJson.lowerCaseColumns(rows);
        String planText = planText(text);
        // DISPLAY_CURSOR reports a missing privilege as plan text instead of an error
        if (planText.contains("User has no SELECT privilege")) { //$NON-NLS-1$
            throw new DBException(planText.strip() + " Reading actual plans needs GRANT SELECT_CATALOG_ROLE (or SELECT ANY DICTIONARY) TO <user>");
        }
        JsonObject plan = PlanParser.parseOracle(rows.getAsJsonArray("rows"), planText);
        plan.addProperty("sqlId", sqlId);
        plan.addProperty("childNumber", child);
        result.add("plan", plan);
        result.add("runtime", runtime);
    }

    /**
     * Puts the hint and the marker after the statement's first keyword. A hint is read only right after the keyword of a query
     * block; GATHER_PLAN_STATISTICS applies to the whole statement from any block, so the first SELECT of a WITH query does.
     */
    @NotNull
    static String oracleHint(@NotNull String sql, @NotNull String marker) throws AIToolArgumentException {
        int start = skipLeadingComments(sql);
        Matcher keyword = start < 0 ? null : ORACLE_FIRST_KEYWORD.matcher(sql).region(start, sql.length());
        if (keyword == null || !keyword.lookingAt()) {
            throw new AIToolArgumentException(ORACLE_TAKES);
        }
        int at = keyword.end();
        Matcher hint = ORACLE_HINT.matcher(sql).region(at, sql.length());
        if (hint.lookingAt()) {
            // Oracle reads only the first comment after the keyword as the hint: join the user's hint instead of hiding it
            return sql.substring(0, hint.start(1)) + " GATHER_PLAN_STATISTICS" + sql.substring(hint.start(1), hint.end()) + //$NON-NLS-1$
                " /* " + marker + " */" + sql.substring(hint.end()); //$NON-NLS-1$ //$NON-NLS-2$
        }
        return sql.substring(0, at) + " /*+ GATHER_PLAN_STATISTICS */ /* " + marker + " */" + sql.substring(at); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Where the statement starts: past leading whitespace, {@code --} line comments (up to their line break) and block
     * comments (slash-star up to the first star-slash, not nested, as Oracle reads them). A loop and not a regex, so that
     * its stack does not grow with the comments and its time stays linear.
     *
     * @return the index of the first character that is not whitespace or comment, or -1 when the text ends inside a
     * comment (an unclosed block comment, a line comment without a line break): there is no statement to run
     */
    static int skipLeadingComments(@NotNull String sql) {
        int pos = 0;
        int length = sql.length();
        while (pos < length) {
            char c = sql.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\u000B' || c == '\f' || c == '\r') {
                pos++;
            } else if (sql.startsWith("--", pos)) { //$NON-NLS-1$
                int end = sql.indexOf('\n', pos + 2);
                if (end < 0) {
                    return -1;
                }
                pos = end + 1;
            } else if (sql.startsWith("/*", pos)) { //$NON-NLS-1$
                int end = sql.indexOf("*/", pos + 2); //$NON-NLS-1$
                if (end < 0) {
                    return -1;
                }
                pos = end + 2;
            } else {
                return pos;
            }
        }
        return pos;
    }

    @NotNull
    private static String planText(@NotNull JsonObject table) {
        StringBuilder lines = new StringBuilder();
        for (JsonElement r : table.getAsJsonArray("rows")) {
            String line = DiagnosticPostProcessor.str(r.getAsJsonObject(), "PLAN_TABLE_OUTPUT", "plan_table_output");
            lines.append(line == null ? "" : line).append('\n');
        }
        return lines.toString();
    }

    // ------------------------------------------------------------------ others

    // MySQL/MariaDB JSON plans differ too much to normalize safely; keep them, and list the full table scans
    @NotNull
    private static JsonObject rawPlan(@NotNull JsonElement json) {
        JsonObject plan = new JsonObject();
        plan.add("native", json);
        JsonArray findings = new JsonArray();
        collectMySqlFindings(json, findings);
        plan.add("findings", findings);
        return plan;
    }

    private static void collectMySqlFindings(@NotNull JsonElement json, @NotNull JsonArray findings) {
        if (json.isJsonObject()) {
            JsonObject object = json.getAsJsonObject();
            if (object.has("table_name") && object.has("access_type")) {
                String access = object.get("access_type").getAsString();
                if (access.equals("ALL") || access.equals("index")) {
                    findings.add((access.equals("ALL") ? "Full table scan" : "Full index scan") + " on " +
                        object.get("table_name").getAsString() +
                        (object.has("rows_examined_per_scan") ? " (" + object.get("rows_examined_per_scan").getAsString() + " rows)" :
                            object.has("rows") ? " (" + object.get("rows").getAsString() + " rows)" : ""));
                }
            }
            if (object.has("using_filesort") && object.get("using_filesort").getAsBoolean()) {
                findings.add("Sort without an index (filesort)");
            }
            if (object.has("using_temporary_table") && object.get("using_temporary_table").getAsBoolean()) {
                findings.add("Temporary table");
            }
            object.entrySet().forEach(e -> collectMySqlFindings(e.getValue(), findings));
        } else if (json.isJsonArray()) {
            json.getAsJsonArray().forEach(e -> collectMySqlFindings(e, findings));
        }
    }

    /**
     * The estimated plan of the other databases, from the database's own planner ({@link DBCQueryPlanner}). Planners differ
     * in what they send: an EXPLAIN, a prepare, rows written to plan tables, the statement itself (Exasol; Altibase with
     * EXPLAIN PLAN = ON), and some end the session's transaction (SAP HANA, Exasol). So the planner gets the agent's own
     * session in a transaction that is always rolled back ({@link AgentSql.Mode#ROLLBACK}): never the connection's or a
     * query window's session, never the agent's open transaction (another agent context, or refused), and refused before
     * the question on a "single connection" connection, like every plan call ({@link #classify}). A null in the plan's node lists is no
     * node, and a node the planner can't read (a getter that throws) fails the call with the plan's error ({@link DBCPlanUtils}).
     */
    private static void genericPlan(
        @NotNull AIToolCallContext context,
        @NotNull DBPDataSourceContainer container,
        @Nullable String database,
        @NotNull String sql,
        @NotNull JsonObject result
    ) throws DBException {
        DBPDataSource dataSource = AgentSql.connect(context.getMonitor(), container);
        DBCQueryPlanner planner = DBUtils.getAdapter(DBCQueryPlanner.class, dataSource);
        if (planner == null) {
            throw new DBException("This database has no query planner in Chromite; use runReadOnlySql with the server's EXPLAIN syntax");
        }
        DBCPlan plan = AgentSql.run(context.getMonitor(), container, database, AgentSql.Mode.ROLLBACK,
            (connection, runner) -> planner.planQueryExecution(runner.getSession(), sql, new DBCQueryPlannerConfiguration()));
        JsonArray nodes = new JsonArray();
        try {
            for (DBCPlanNode node : DBCPlanUtils.getRootNodes(plan, Map.of())) {
                nodes.add(genericNode(node));
            }
        } catch (RuntimeException e) {
            // A planner's node getter failed: the plan's error, not only the JVM's text of an NPE
            throw new DBException(DBCPlanUtils.UNREADABLE_NODE, e);
        }
        JsonObject json = new JsonObject();
        JsonArray statements = new JsonArray();
        JsonObject statement = new JsonObject();
        statement.add("nodes", nodes);
        statements.add(statement);
        json.add("statements", statements);
        result.add("plan", json);
    }

    @NotNull
    private static JsonObject genericNode(@NotNull DBCPlanNode node) {
        JsonObject json = new JsonObject();
        json.addProperty("op", node.getNodeType());
        json.addProperty("object", node.getNodeName());
        json.addProperty("description", node.getNodeDescription());
        if (node instanceof DBCPlanCostNode cost) {
            if (cost.getNodeCost() != null) {
                json.addProperty("cost", cost.getNodeCost());
            }
            if (cost.getNodeRowCount() != null) {
                json.addProperty("estRows", cost.getNodeRowCount());
            }
        }
        List<DBCPlanNode> nested = DBCPlanUtils.getChildNodes(node);
        if (!nested.isEmpty()) {
            JsonArray children = new JsonArray();
            for (DBCPlanNode child : nested) {
                children.add(genericNode(child));
            }
            json.add("children", children);
        }
        return json;
    }

    @NotNull
    private static String singleValue(@NotNull Connection connection, @NotNull AgentSql.Runner runner, @NotNull String sql)
        throws SQLException, DBException {
        try (Statement statement = connection.createStatement()) {
            runner.track(statement, true);
            try (ResultSet rs = statement.executeQuery(sql)) {
                StringBuilder text = new StringBuilder();
                while (rs.next()) {
                    if (!text.isEmpty()) {
                        text.append('\n');
                    }
                    text.append(rs.getString(1));
                }
                if (text.isEmpty()) {
                    throw new DBException("The server returned no plan");
                }
                return text.toString();
            } finally {
                runner.track(statement, false);
            }
        }
    }

    // ------------------------------------------------------------------ policy hooks

    // getActualPlan runs the statement it measures: as dangerous as that statement. explainQuery and comparePlans are writes
    // when MariaDB or MySQL plans a statement only in a rolled-back transaction (plannedRolledBack) or a database's own
    // planner may execute it (plannerMayExecute); whatIfIndex only reads
    @NotNull
    @Override
    public AIToolAccess getHighestAccess(@NotNull AIFunctionDescriptor tool) {
        return switch (tool.getId()) {
            case "getActualPlan" -> AIToolAccess.DANGEROUS;
            case "explainQuery", "comparePlans" -> tool.getAccess().max(AIToolAccess.WRITE);
            default -> tool.getAccess();
        };
    }

    @NotNull
    @Override
    public AIToolAccess classify(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments)
        throws DBException {
        String toolId = context.getTool().getId();
        DBPDataSourceContainer connection = context.getConnection();
        if (connection != null) {
            // Every plan tool sends SQL: refused before the user is asked to confirm a call that would be refused anyway
            AgentSql.refuseSharedSessionRead(context, connection);
        }
        if (toolId.equals("explainQuery") || toolId.equals("comparePlans") && !AgentArgs.getBoolean(arguments, "actual", false)) {
            return classifyEstimate(context, toolId.equals("explainQuery") ? List.of("sql") : List.of("sqlA", "sqlB"), arguments);
        }
        if (!toolId.equals("getActualPlan")) {
            return AIToolAccess.READ;
        }
        String sql = AgentArgs.getString(arguments, "sql");
        DBPDataSourceContainer container = context.getConnection();
        DBPDataSource dataSource = context.getDataSource();
        if (sql != null) {
            // Refused before the user is asked to confirm a measured run, as plan() would refuse it after the answer
            if (dataSource != null && QueryTools.splitScript(dataSource, AgentSqlClassifier.trimTrailingDelimiter(dataSource, sql)).size() > 1) {
                throw new AIToolArgumentException("Pass exactly one statement");
            }
            requireOneStatement(dataSource, AgentSqlClassifier.stripTrailingDelimiter(dataSource, sql));
            if (container != null) {
                requireMeasured(DbFamily.of(container), dataSource, AgentSqlClassifier.stripTrailingDelimiter(dataSource, sql));
            }
        }
        AgentSqlClassifier.Verdict verdict = sql == null ? null
            : AgentSqlClassifier.classify(dataSource, AgentSqlClassifier.stripTrailingDelimiter(dataSource, sql),
                getCatalog(context, arguments));
        if (verdict == null || verdict.readOnly()) {
            return AIToolAccess.READ;
        }
        // No catalog: only whether it is dangerous is left to tell
        return AgentSqlClassifier.access(dataSource, sql, null).max(AIToolAccess.WRITE);
    }

    /**
     * The class of an estimated plan call (explainQuery, comparePlans with actual=false): WRITE when one of its statements is
     * planned in a rolled-back transaction ({@link #plannedRolledBack}) or by a database's own planner that may execute it
     * ({@link #plannerMayExecute}), else READ. Such a statement is refused here, before the user is asked, where
     * {@link #plan} would refuse it after the answer (a word that may start another statement).
     */
    @NotNull
    private static AIToolAccess classifyEstimate(
        @NotNull AIToolCallContext context,
        @NotNull List<String> sqlArguments,
        @NotNull Map<String, Object> arguments
    ) throws DBException {
        DBPDataSourceContainer container = context.getConnection();
        if (container == null) {
            return AIToolAccess.READ;
        }
        DbFamily family = DbFamily.of(container);
        DBPDataSource dataSource = context.getDataSource();
        AIToolAccess access = AIToolAccess.READ;
        for (String name : sqlArguments) {
            String sql = AgentArgs.getString(arguments, name);
            if (sql != null && plannerMayExecute(family, dataSource, sql)) {
                requireOneStatement(dataSource, AgentSqlClassifier.stripTrailingDelimiter(dataSource, sql));
                access = AIToolAccess.WRITE;
                continue;
            }
            if (sql == null || !plannedRolledBack(family, dataSource, sql)) {
                continue;
            }
            requireOneStatement(dataSource, AgentSqlClassifier.stripTrailingDelimiter(dataSource, sql));
            access = AIToolAccess.WRITE;
        }
        return access;
    }

    /**
     * Whether the estimated plan of a statement is made in a transaction that is rolled back ({@link AgentSql.Mode#ROLLBACK})
     * instead of the read-only one. MariaDB and MySQL refuse in a read-only transaction to plan a statement that opens a table
     * for writing: every data change, MySQL's {@code WITH ... UPDATE|DELETE}, and MariaDB's {@code SELECT ... FOR UPDATE} and
     * sequence change. Such a statement is planned in a rolled-back transaction when it is not provably read-only
     * ({@link AgentSqlClassifier#classify}). There the server evaluates what the statement reaches while it plans it (writing
     * functions in derived tables, subqueries and views, sequences, user variables), so the call is a write the user confirms.
     * The class of the call ({@link #classifyEstimate}) and the mode of the plan ({@link #plan}) both come from here: a call
     * decided as a read is never planned outside the read-only transaction. A statement the classifier calls read-only stays
     * in the read-only transaction even where the server refuses it there (a SELECT calling a function that writes).
     */
    static boolean plannedRolledBack(@NotNull DbFamily family, @Nullable DBPDataSource dataSource, @NotNull String sql)
        throws DBException {
        // Before the connection is connected a MariaDB server on the MySQL driver is not known yet: the forms of both servers
        boolean mariaDb = family == DbFamily.MARIADB || family == DbFamily.MYSQL && dataSource == null;
        boolean mySql = family == DbFamily.MYSQL;
        if (!mariaDb && !mySql) {
            return false;
        }
        String text = AgentSqlClassifier.stripTrailingDelimiter(dataSource, sql);
        // EXPLAIN takes one statement: for several the server answers with a syntax error in either transaction
        if (dataSource != null && QueryTools.splitScript(dataSource, text).size() > 1) {
            return false;
        }
        AgentSqlClassifier.Verdict verdict = AgentSqlClassifier.classify(dataSource, text, null);
        if (verdict.readOnly()) {
            return false;
        }
        List<String> words = AgentSqlClassifier.words(dataSource, text);
        String first = words.isEmpty() ? "" : words.getFirst();
        if (MYSQL_DATA_CHANGES.contains(first)) {
            return true;
        }
        // MariaDB's grammar has no data change after a WITH list
        if (mySql && first.equals("WITH") && (verdict.type() == SQLQueryType.UPDATE || verdict.type() == SQLQueryType.DELETE)) {
            return true;
        }
        // MySQL plans a FOR UPDATE query in a read-only transaction and has no sequences
        return mariaDb && MARIADB_QUERIES.contains(first) && (adjacent(words, "FOR", "UPDATE") || adjacent(words, "NEXT", "VALUE")
            || words.contains("NEXTVAL") || words.contains("SETVAL"));
    }

    /**
     * Whether the estimated plan of the connection comes from the database's own planner ({@link #genericPlan}): a database
     * without a plan path of its own here ({@link DbFamily#OTHER}) whose model has a {@link DBCQueryPlanner}. Before the
     * connection is connected the planner is not known: false, and the executor decides again after connecting.
     */
    private static boolean plannedByDriver(@NotNull DbFamily family, @Nullable DBPDataSource dataSource) {
        return family == DbFamily.OTHER && dataSource != null && DBUtils.getAdapter(DBCQueryPlanner.class, dataSource) != null;
    }

    /**
     * Whether a database's own planner ({@link #plannedByDriver}) gets a statement that is not provably read-only
     * ({@link AgentSqlClassifier#classify}). Planners may execute the statement to plan it (Exasol always, Altibase with
     * EXPLAIN PLAN = ON), and the model does not say which, so every such statement is a write the user confirms; the
     * rolled-back transaction undoes what a rollback can. The class of the call ({@link #classifyEstimate}), the note of the
     * result ({@link #plan}) and the preview ({@link #getPreview}) all come from here. Several statements are refused by
     * {@link #plan} before anything is sent.
     */
    private static boolean plannerMayExecute(@NotNull DbFamily family, @Nullable DBPDataSource dataSource, @NotNull String sql)
        throws DBException {
        if (!plannedByDriver(family, dataSource)) {
            return false;
        }
        String text = AgentSqlClassifier.stripTrailingDelimiter(dataSource, sql);
        return QueryTools.splitScript(dataSource, text).size() <= 1 && !AgentSqlClassifier.classify(dataSource, text, null).readOnly();
    }

    private static boolean adjacent(@NotNull List<String> words, @NotNull String first, @NotNull String second) {
        for (int i = 0; i + 1 < words.size(); i++) {
            if (words.get(i).equals(first) && words.get(i + 1).equals(second)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The plan tools run the statement after EXPLAIN / under SHOWPLAN, or measure it in a transaction they roll back: a second
     * statement glued on without ';' (T-SQL) would run unmeasured, and a COMMIT would keep what the rollback should undo.
     */
    private static void requireOneStatement(@Nullable DBPDataSource dataSource, @NotNull String sql) throws AIToolArgumentException {
        String word = AgentSqlClassifier.foreignStatementWord(dataSource, sql);
        if (word != null) {
            throw new AIToolArgumentException("Pass exactly one statement: the bare word " + word + " after its first word may " +
                "start another statement (SQL Server needs no ';'), which would not be measured or rolled back. If it is a column " +
                "or alias name, quote the identifier; otherwise run the statements with runSql");
        }
        String hidden = AgentSqlClassifier.hiddenStatement(dataSource, sql);
        if (hidden != null) {
            throw new AIToolArgumentException("Pass exactly one statement that every server reads alike: " + hidden + ". Write it " +
                "without that, or run it with runSql");
        }
    }

    /**
     * Refuses a statement whose text shows that the actual plan of its database will not measure it ({@link #unmeasured}).
     */
    private static void requireMeasured(@NotNull DbFamily family, @Nullable DBPDataSource dataSource, @NotNull String sql)
        throws AIToolArgumentException {
        String takes = unmeasured(family, dataSource, sql);
        if (takes != null) {
            throw new AIToolArgumentException("Refused, nothing ran: " + takes + ". For a plan without running the statement use " +
                "explainQuery; to run it use runSql (the user confirms it).");
        }
    }

    /**
     * What the actual-plan measurement of each database takes, by the statement's first words: the statements the server's
     * measuring statement accepts (PostgreSQL EXPLAIN, MariaDB ANALYZE, MySQL EXPLAIN ANALYZE; the Oracle hint goes after the
     * first keyword, {@link #oracleHint}), and for SQL Server, which runs any statement under SET STATISTICS XML, the statements
     * that run no query and so have no plan.
     *
     * @return what the measurement takes, as the refusal says it, when the text shows that it will not measure the statement;
     * null when it does, or when that depends on more than the text (SQL Server: a procedure call, a block, DECLARE, SET of a
     * variable, ALTER of a table or index, which have a plan when they run a query)
     */
    @Nullable
    static String unmeasured(@NotNull DbFamily family, @Nullable DBPDataSource dataSource, @NotNull String sql) {
        if (family == DbFamily.ORACLE) {
            int start = skipLeadingComments(sql);
            return start >= 0 && ORACLE_FIRST_KEYWORD.matcher(sql).region(start, sql.length()).lookingAt() ? null : ORACLE_TAKES;
        }
        if (family == DbFamily.OTHER) {
            return "Actual plans are available for SQL Server, PostgreSQL, MySQL, MariaDB and Oracle";
        }
        List<String> words = AgentSqlClassifier.words(dataSource, sql);
        String first = words.isEmpty() ? "" : words.get(0);
        String second = words.size() > 1 ? words.get(1) : "";
        return switch (family) {
            case POSTGRESQL -> POSTGRESQL_MEASURED.contains(first) || first.equals("CREATE") && postgresCreateMeasured(words) ? null
                : "PostgreSQL actual plans take a SELECT, INSERT, UPDATE, DELETE, MERGE, VALUES, TABLE, EXECUTE, DECLARE, " +
                    "CREATE TABLE ... AS or CREATE MATERIALIZED VIEW statement (or a WITH query)";
            // Before the connection is connected the server on either driver can be the other one: refused only when neither
            // server measures it
            case MARIADB -> MARIADB_MEASURED.contains(first) || dataSource == null && MYSQL_MEASURED.contains(first) ? null
                : "MariaDB actual plans take a SELECT, INSERT, REPLACE, UPDATE, DELETE or VALUES statement (or a WITH query)";
            case MYSQL -> MYSQL_MEASURED.contains(first) || dataSource == null && MARIADB_MEASURED.contains(first) ? null
                : "MySQL actual plans take a SELECT, TABLE, INSERT, REPLACE, UPDATE or DELETE statement (or a WITH query)";
            case SQLSERVER -> {
                String created = second.equals("OR") && words.size() > 3 ? words.get(3) : second;
                boolean noPlan = SQLSERVER_NO_PLAN_FIRST.contains(first)
                    || first.equals("CREATE") && SQLSERVER_NO_PLAN_CREATE.contains(created)
                    || first.equals("ALTER") && SQLSERVER_NO_PLAN_ALTER.contains(second)
                    || first.equals("BEGIN") && (second.equals("TRAN") || second.equals("TRANSACTION"))
                    || first.equals("SET") && !second.startsWith("@");
                yield noPlan ? "SQL Server returns actual plans only for statements that run a query; CREATE TABLE, VIEW, " +
                    "PROCEDURE, FUNCTION, TRIGGER, SEQUENCE or SCHEMA, ALTER VIEW, PROCEDURE, FUNCTION or TRIGGER, DROP, TRUNCATE, " +
                    "GRANT, REVOKE, DENY, SET options and transaction statements have none"
                    : null;
            }
            default -> null;
        };
    }

    // CREATE [GLOBAL | LOCAL] [TEMP | TEMPORARY | UNLOGGED] TABLE ... AS query, CREATE MATERIALIZED VIEW ... AS query
    private static boolean postgresCreateMeasured(@NotNull List<String> words) {
        int i = 1;
        if (i < words.size() && (words.get(i).equals("GLOBAL") || words.get(i).equals("LOCAL"))) {
            i++;
        }
        if (i < words.size() && Set.of("TEMP", "TEMPORARY", "UNLOGGED").contains(words.get(i))) {
            i++;
        }
        if (i + 1 < words.size() && words.get(i).equals("MATERIALIZED") && words.get(i + 1).equals("VIEW")) {
            return true;
        }
        if (i >= words.size() || !words.get(i).equals("TABLE")) {
            return false;
        }
        for (int j = i + 1; j + 1 < words.size(); j++) {
            if (words.get(j).equals("AS") && POSTGRESQL_CTAS_QUERY.contains(words.get(j + 1))) {
                return true;
            }
        }
        return false;
    }

    @NotNull
    private static String askedBecause(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments, @NotNull String sql)
        throws DBException {
        return AgentSqlClassifier.askedBecause(context.getDataSource(), List.of(sql), getCatalog(context, arguments));
    }

    @Nullable
    private static BareCalls.Catalog getCatalog(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments) {
        DBPDataSourceContainer container = context.getConnection();
        return container == null ? null : AgentSql.catalog(context.getMonitor(), container, AgentArgs.getString(arguments, "database"));
    }

    @Nullable
    @Override
    public String getPreview(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments) throws DBException {
        String toolId = context.getTool().getId();
        if (toolId.equals("getActualPlan")) {
            String sql = AgentArgs.getString(arguments, "sql");
            return sql == null ? null : askedBecause(context, arguments, sql) +
                "-- Runs and rolls back; what a rollback can't undo, e.g. a sequence advance, stays\n" + sql;
        }
        if (!toolId.equals("explainQuery") && !toolId.equals("comparePlans")) {
            return null;
        }
        // The statements of an estimated plan call; the comment only above those planned in a rolled-back transaction (an
        // actual comparePlans runs only read-only statements and refuses the others)
        DBPDataSourceContainer container = context.getConnection();
        boolean estimate = toolId.equals("explainQuery") || !AgentArgs.getBoolean(arguments, "actual", false);
        StringBuilder preview = new StringBuilder();
        for (String name : toolId.equals("explainQuery") ? List.of("sql") : List.of("sqlA", "sqlB")) {
            String sql = AgentArgs.getString(arguments, name);
            if (sql == null) {
                continue;
            }
            if (!preview.isEmpty()) {
                preview.append("\n\n");
            }
            if (estimate && container != null && plannedRolledBack(DbFamily.of(container), context.getDataSource(), sql)) {
                preview.append(PLANNED_ROLLED_BACK_PREVIEW);
            } else if (estimate && container != null && plannerMayExecute(DbFamily.of(container), context.getDataSource(), sql)) {
                preview.append(AgentSqlClassifier.askedBecause(context.getDataSource(), List.of(sql), null)).append(DRIVER_PLANNED_PREVIEW);
            }
            preview.append(sql);
        }
        return preview.isEmpty() ? null : preview.toString();
    }
}
