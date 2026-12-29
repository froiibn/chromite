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

import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.PlainSelect;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.ai.agent.AIToolAccess;
import com.seizia.chromite.model.impl.sql.BasicSQLDialect;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLImplicitCommit;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLQueryType;
import com.seizia.chromite.model.sql.SQLSyntaxManager;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.exec.SQLQuestionedStatements;
import com.seizia.chromite.model.sql.exec.SQLReadOnlyCheck;
import com.seizia.chromite.model.sql.exec.SQLScriptBatches;
import com.seizia.chromite.model.sql.parser.SQLParserContext;
import com.seizia.chromite.model.sql.parser.SQLScriptParser;
import com.seizia.chromite.model.sql.parser.tokens.SQLTokenType;
import com.seizia.chromite.model.text.parser.TPRuleBasedScanner;
import com.seizia.chromite.model.text.parser.TPToken;
import com.seizia.chromite.model.text.parser.TPTokenDefault;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.dbeaver.DBException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Decides whether a statement written by the model is provably read-only.
 *
 * 설계(docs/chromite/ai-agent.md "읽기 전용 보호"):
 * <ul>
 *     <li>"증명하지 못하면 쓰기"가 원칙이다. JSQLParser(DBeaver {@link SQLQuery})가 SELECT로 해석했고, 데이터를 바꾸는 부분
 *     ({@link SQLQuery#isMutatingStatement()}: 쓰기 CTE 포함), {@code INTO}(SQL Server SELECT INTO는 테이블을 만든다),
 *     {@code FOR UPDATE}가 없을 때만 읽기다. {@link SQLQuery#isModifying()}은 해석 실패(UNKNOWN)를 "바꾸지 않음"으로 보므로 SELECT로 해석된 뒤에만 쓴다.</li>
 *     <li>해석기가 모르는 진단 명령 중 읽기 전용으로 알려진 것({@code SHOW}, {@code DESCRIBE}, ANALYZE 없는 {@code EXPLAIN}, 읽기 DBCC,
 *     인수 없는 읽기 시스템 프로시저)은 이름으로 허용한다. 정규식은 문장 전체에 맞아야 해서 뒤에 다른 문장을 붙이면 맞지 않는다.</li>
 *     <li>읽기 도구는 이 분류에 더해 읽기 전용 트랜잭션과 롤백으로 실행한다({@link AgentSql.Mode#READ_ONLY}). 분류기가 틀려도 두 번째 겹이 막는다.
 *     "단일 연결" 연결(공유 세션)에는 두 번째·세 번째 겹이 없어, 읽기 도구는 그 연결에서 실행하지 않는다({@link AgentSql#sharedSessionReadRefusal}).</li>
 *     <li>글에 문장이 둘 이상이면(연결 방언의 스크립트 파서로 나눈 수) 읽기가 아니다. JSQLParser는 첫 문장만 읽고 구분자에서 멈추므로
 *     {@code SELECT 1; INSERT …}를 SELECT로 보았다. SQL Server는 읽기 전용 트랜잭션이 없어 격리 문맥에서도 {@code …; COMMIT}으로
 *     쓴 것이 남았다.</li>
 *     <li>파서의 판정만으로는 증명이 아니다. 쿼리 창의 토크나이저(방언 규칙, 문자열·따옴표·대괄호 식별자·주석은 건너뜀)로 읽은 맨 단어 중
 *     첫 단어 뒤에 문장을 시작하는 단어({@link #STATEMENT_WORDS})가 있으면 읽기가 아니다. T-SQL은 문장 사이에 {@code ;}가 없어도 되고
 *     JSQLParser는 {@code DELETE}·{@code COMMIT}을 별칭으로 읽기 때문이다. 그런 이름의 열은 따옴표로 감싸야 통과한다(잘못된 거절은 받아들임).</li>
 *     <li>세션이나 그 트랜잭션을 읽기·쓰기로 바꾸는 문장은 읽기가 아니다. 판단은 사용자가 쓴 SQL을 보내는 다른 길과 같은
 *     {@link SQLReadOnlyCheck#hasReadWriteSwitch}이다(형식을 이 번들에 옮기지 않음). SELECT로 해석되는 것은 PostgreSQL
 *     {@code set_config('default_transaction_read_only', 'off', false)}이다. 연결이 읽기 전용이 아니어도 읽기로 보지 않는다(그 판단이 처음
 *     막은 것은 "단일 연결" 연결의 공유 세션에서 돌던 읽기 도구였고, 지금 그 연결에서는 읽기 도구가 실행되지 않는다).
 *     읽기 전용으로 바꾸는 쪽({@code 'on'})은 그 판단에 없어 그대로 통과한다.</li>
 *     <li>그 판단이 바꾸는 문장이라고 하는 문장({@link SQLReadOnlyCheck#hasWritingStatement})도 읽기가 아니다. {@link #classify}가 이 클래스의
 *     증명({@link #proveRead}: 파서, 토큰 검사, 이름으로 허용하는 읽기 명령) 뒤에 그 판단을 한 번 묻고, 읽기를 빼기만 한다. 그래서 모든 도구가
 *     같은 답을 받고, 그 판단에 더한 규칙(시퀀스를 진행하거나 값을 정하는 문장, docs/chromite/swing-sql-exec-safety.md "시퀀스")이 이 번들을
 *     고치지 않아도 에이전트의 읽기에 닿는다. {@code SHOW … WHERE}처럼 식을 실행하는 읽기 명령도 판단을 받는다. 글에 보이지 않는 것(안에서
 *     시퀀스를 진행하는 사용자 함수나 뷰)은 그 판단처럼 읽기로 남는다.</li>
 *     <li>한 문장 판정({@link #foreignStatementWord}, docs/chromite/ai-agent.md "한 문장 판정")은 문장 단어가 서버 문법에서 한 문장에 속하는
 *     자리(괄호 안, 문장 첫 단어가 정하는 절, SQL Server 루틴 정의의 나머지 배치)에서만 그 단어를 허용한다. 단어가 어디선가 한 문장에 쓰인다고
 *     모든 자리에서 허용하지 않는다: 그 자리 밖에서 시작하는 두 번째 문장을 거절하기 위해서다. 일부 서버에만 있는 형태는 연결의
 *     {@link DbFamily}로 그 서버에만 허용한다.</li>
 *     <li>데이터 소스가 없으면(연결하기 전의 정책 판정) 스크립트 파서, 방언의 토크나이저, 문장 접두어, 읽기·쓰기 전환과 다른 길의 판단을 묻지
 *     못해 증명이 약하다. 그래서 실행기가 연결한 뒤 같은 호출을 다시 분류하고, 올라간 분류는 정책에 다시 보낸다
 *     (docs/chromite/ai-agent.md "권한 분류를 정하는 때").</li>
 *     <li>위험 분류: {@code DROP}, {@code TRUNCATE}, WHERE 없는 {@code DELETE}/{@code UPDATE}({@link SQLQuery#isDropDangerous()},
 *     {@link SQLQuery#isDeleteUpdateDangerous()}), 그리고 되돌릴 수 없는 서버 명령({@code SHUTDOWN}, {@code KILL}, {@code RESTORE} 등).
 *     글의 모든 문장(파서가 나눈 것)을 판정해 가장 위험한 것이 정한다. 한 부분 안에서도 위험 단어가 어디에 있든, 또는 첫 단어 뒤의
 *     DELETE/UPDATE(FOR·ON·KEY·THEN·DO 뒤 제외, WHERE를 알 수 없음)는 DANGEROUS다. THEN과 DO 뒤는 MERGE와 업서트의 절일 수도, 블록 안의
 *     문장일 수도 있어 낱말로 정하지 않고, 쿼리 창의 질문이 찾는 블록 안의 문장({@link SQLQuestionedStatements})을 같은 기준으로 판정한다.
 *     그래서 창이 묻는 문장은 여기서도 DANGEROUS다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성
 * - 2026-11-12 문장이 둘 이상인 글은 읽기가 아님(앱 변경 #91). 공유 세션에서는 이 분류만 읽기 도구를 지키는데 첫 문장만 보았다
 *   (docs/chromite/ai-agent.md "공유 세션에서 롤백에 기대는 호출")
 * - 2026-11-12 {@link #trimTrailingDelimiter}: 서버로 보내는 글의 끝 구분자를 쿼리 창의 파서 판단대로 남김(앱 변경 #87). 끝의 {@code ;}를 모두
 *   지워 Oracle PL/SQL 블록이 PLS-00103으로 실패하고 프로시저가 INVALID로 만들어졌으며, SQL Server MERGE가 10713으로 실패했다
 *   (docs/chromite/ai-agent.md "문장 끝의 구분자")
 * - 2026-11-12 읽기 판정에 독립된 토큰 검사를 더하고, 위험 판정은 모든 문장 중 가장 위험한 것으로 함(앱 변경 #93). SQL Server는 문장 사이에
 *   {@code ;}가 없어도 되어 {@code SELECT 1 DELETE FROM t COMMIT}을 JSQLParser가 별칭 붙은 SELECT로 읽었고 runReadOnlySql이 지우고 커밋했다.
 *   {@code INSERT …; DROP …}은 첫 문장만 보아 WRITE였다 (docs/chromite/ai-agent.md "읽기 판정의 토큰 검사")
 * - 2026-11-12 #93 검토 뒤 고침: {@code SHOW CREATE …}·{@code SHOW CHARACTER SET}을 그 자리에서만 허용(토큰 검사가 READ_ONLY_COMMAND의 SHOW를
 *   거절했다), 업서트({@code ON CONFLICT … DO UPDATE SET}, {@code ON DUPLICATE KEY UPDATE})는 한 문장이고 WRITE, 힌트의 USE
 *   ({@code USE HINT}, {@code USE PLAN}, MySQL {@code USE INDEX/KEY})는 문장이 아님, SQL Server 끝의 {@code OPTION (…)}은 떼고 해석
 *   (JSQLParser가 해석하지 못해 {@code SELECT … OPTION (RECOMPILE)}이 거절됐다)
 * - 2026-11-17 문장 접두어(방언의 {@code getStatementPrefixLength})를 뺀 본문으로 토큰 검사와 위험 판정을 함. 접두어가 있는 SELECT는
 *   이제 읽기(전에는 해석 실패라 쓰기), 접두어가 있는 쓰기는 접두어 없는 같은 문장과 같은 분류(전에는 접두어 뒤의 DELETE·UPDATE를 둘째
 *   낱말로 보아 DANGEROUS). 접두어가 있는 문장은 파싱한 문장이 없으므로 INTO·FOR UPDATE를 {@link SQLQuery#isModifying()}으로 봄
 *   (앱 변경 #139, docs/chromite/ai-agent.md "문장 접두어")
 * - 2026-12-12 세션을 읽기·쓰기로 바꾸는 문장은 읽기가 아님({@link SQLReadOnlyCheck#hasReadWriteSwitch}). "단일 연결" PostgreSQL 연결에서
 *   runReadOnlySql의 {@code SELECT set_config('default_transaction_read_only', 'off', false)}가 공유 세션을 읽기·쓰기로 남겨 쿼리 창의
 *   프로시저 호출이 썼다. 그 문장을 runSql·runLibraryQuery로 보내면 READ가 아니라 WRITE다 (앱 변경 332,
 *   docs/chromite/ai-agent.md "읽기 도구의 읽기·쓰기 전환")
 * - 2026-12-13 읽기 판정이 다른 길의 읽기 전용 판단({@link SQLReadOnlyCheck#hasWritingStatement})도 물음({@link #classify}, {@link #proveRead}).
 *   그 판단의 시퀀스 규칙이 에이전트에 없어 {@code SELECT NEXT VALUE FOR s}, {@code SELECT nextval('s')}, {@code SELECT s.NEXTVAL FROM dual}이
 *   읽기였고, SQL Server·Oracle에서, "단일 연결" 연결에서는 모든 DB에서 읽기 도구가 시퀀스를 진행했다 (앱 변경 337,
 *   docs/chromite/ai-agent.md "읽기 판정과 다른 길의 판단")
 * - 2026-12-14 데이터 소스 없는 판정을 설명에 따로 둠: 실행기가 연결한 뒤 다시 분류한다(앱 변경 339, docs/chromite/ai-agent.md
 *   "권한 분류를 정하는 때")
 * - 2026-12-14 한 문장 판정이 서버 문법의 한 문장을 두 문장으로 거절하지 않음({@link #foreignStatementWord}, 앱 변경 344). 문장 단어를 바로 앞
 *   단어 몇 가지로만 허용해 MariaDB {@code REPLACE INTO}, {@code SELECT ... INTO}(SQL Server·PostgreSQL·MariaDB), SQL Server
 *   {@code CREATE OR ALTER PROCEDURE}, {@code WITH ... UPDATE}, 외래 키 {@code ON DELETE CASCADE}, {@code ALTER TABLE ... DROP}(SQL Server
 *   밖), 트리거 사건, GRANT 권한 등을 "may start another statement"로 거절했다 (docs/chromite/ai-agent.md "한 문장 판정")
 * - 2026-12-22 주석만: "단일 연결" 연결에서는 읽기 도구가 실행되지 않으므로(작업 692) 이 분류가 그 연결의 유일한 보호라는 말을 고침
   (docs/chromite/ai-agent.md "단일 연결 연결의 읽기 도구")
 * - 2026-12-27 {@link #implicitCommit}: 서버가 열린 트랜잭션을 스스로 커밋하는 문장을 첫 낱말로 앎. {@link QueryTools}가 글의 첫 글자만 비교하던
 *   것을 옮김 (작업 817, docs/chromite/ai-agent.md "암묵적 커밋 앞의 질문")
 * - 2026-12-27 {@link #stripTrailingDelimiter}: CR로 끝낸 줄 주석이 보낼 때 뒤의 글을 삼키지 않게 함. 판정한 WHERE를 서버가 주석으로 읽어
 *   MariaDB·Oracle·SQLite에서 모든 행이 바뀌었다 (작업 860, docs/chromite/model-fixes.md "원문을 보내는 길의 홀로 있는 CR")
 * - 2026-12-28 {@link #scan}이 낱말 앞의 구분자({@link Word#separator})도 알림: {@link SharedSessionRules}가 한 글 안의 문장 시작을 찾음
 *   (작업 1010, docs/chromite/ai-agent.md "공유 세션의 트랜잭션을 끝내는 글")
 * - 2026-12-28 읽기로 증명한 조회도, 읽기 전용 트랜잭션이 없는 DB에서 목록 밖의 함수({@link ReadFunctions})를 부르거나 파일을 읽으면, MySQL·MariaDB에서
 *   서버가 실행하는 주석이 있으면 읽기가 아님({@link #askedBecause}). H2에서 읽기 도구가 묻지 않고 파일을 쓰고 덮어썼다
 *   (작업 1121, docs/chromite/ai-agent.md "읽기에서 부를 수 있는 함수")
 * - 2026-12-28 다섯 서버에서 서버가 읽을 수 있는 방법을 모두 봄({@link #readings}): SQL Server가 {@code 1eDELETE}를 수와 문장으로,
 *   standard_conforming_strings나 NO_BACKSLASH_ESCAPES가 바뀐 세션이 따옴표를 달리 읽어, 읽기로 판정한 글 안의 문장이 실행되고 커밋됐다.
 *   PostgreSQL set_config는 읽기가 아님 (작업 1129, docs/chromite/ai-agent.md "숨은 문장")
 * - 2026-12-28 다섯 서버에서도 목록에 있는 함수만 부르는 조회가 읽기({@link #classify}). 괄호 없이 부르는 함수는 {@link BareCalls}가 서버에
 *   물음. 뷰가 될 조회는 {@link #classifyQuery}로 봄 (작업 1121, docs/chromite/ai-agent.md "다섯 서버의 함수")
 * - 2026-12-29 위험 판정이 블록 안의 문장도 봄({@link #hasDangerousInnerStatement}). THEN이나 DO 바로 뒤의 WHERE 없는
 *   DELETE·UPDATE와 문자열로 쓴 PostgreSQL {@code DO '…'} 안의 문장이 WRITE여서 허용 규칙에서 묻지 않고 실행됐다 (작업 1155,
 *   docs/chromite/ai-agent.md "블록 안의 위험한 문장")
 * - 2026-12-29 {@link #implicitCommit}이 MariaDB 복합문 안의 문장도 봄({@link #withInnerStatements}). 안의 DDL이 에이전트의 커밋하지 않은
 *   변경을 묻지 않고 확정했다 (작업 978, docs/chromite/ai-agent.md "암묵적 커밋 앞의 질문")
 * - 2026-12-29 {@link #implicitCommit}이 방언의 답({@code SQLDialect.getImplicitCommit})도 봄. Oracle의 {@code CREATE PRIVATE TEMPORARY TABLE …
 *   ON COMMIT PRESERVE DEFINITION}은 커밋하는데 묻지 않았고, {@code DROP PREPARE}와 MariaDB의 {@code LOAD INDEX}는 커밋하지 않는데 물었다
 *   (작업 1175, docs/chromite/ai-agent.md "암묵적 커밋 앞의 질문")
 * - 2026-12-29 {@link #runsUnseenCode}: 글에 보이지 않는 코드를 실행하는지 (작업 1208,
 *   docs/chromite/ai-agent.md "열린 트랜잭션을 커밋할 수 있는 호출")
 */
public final class AgentSqlClassifier {

    private static final Pattern READ_ONLY_COMMAND = Pattern.compile(
        "(?is)\\s*(" +
            "SHOW\\s+[^;]+" +
            "|DESC(RIBE)?\\s+[\\w.`\"\\[\\]]+" +
            "|EXPLAIN\\s+(?!.*\\bANALY[SZ]E\\b)(FORMAT\\s*=\\s*\\w+\\s+)?SELECT\\b[^;]+" +
            "|DBCC\\s+(SHOW_STATISTICS|SQLPERF|INPUTBUFFER|OPENTRAN|USEROPTIONS|TRACESTATUS)\\b[^;]*" +
            "|EXEC(UTE)?\\s+(sys\\.|master\\.dbo\\.|dbo\\.)?(sp_who2?|sp_lock|sp_helpindex|sp_helptext|sp_help|sp_helpdb|sp_helpstats|sp_spaceused)\\b(\\s+N?'[^';]*')?" +
            "|(EXEC(UTE)?\\s+)?(sys\\.)?sp_readerrorlog\\b[^;]*" +
        ")\\s*;?\\s*");

    // SQL Server query hints at the end of a SELECT: OPTION (RECOMPILE, MAXDOP 1, USE HINT ('...')); one level of parentheses
    private static final Pattern TRAILING_QUERY_HINTS = Pattern.compile("(?is)\\s+OPTION\\s*\\((?:[^()]|\\([^()]*\\))*\\)\\s*$");

    private static final Pattern DANGEROUS_COMMAND = Pattern.compile(
        "(?is)\\s*(TRUNCATE|SHUTDOWN|KILL|RESTORE|DROP|ALTER\\s+SYSTEM|ALTER\\s+DATABASE\\b.*\\bSET\\s+(OFFLINE|SINGLE_USER|EMERGENCY))\\b.*");

    /**
     * Words that start a statement that writes, changes the schema, ends or starts a transaction, calls code or changes the
     * session. T-SQL needs no delimiter between statements, and JSQLParser reads such a word as an alias
     * ({@code SELECT 1 DELETE FROM t COMMIT} is "SELECT 1 AS DELETE FROM t AS COMMIT"), so a bare one anywhere after the
     * first word means the text may hold another statement. Not REPLACE or COMMENT (common function and column names).
     */
    static final Set<String> STATEMENT_WORDS = Set.of(
        "INSERT", "UPDATE", "DELETE", "MERGE", "UPSERT", "TRUNCATE", "DROP", "CREATE", "ALTER", "RENAME", "GRANT", "REVOKE",
        "DENY", "EXEC", "EXECUTE", "CALL", "COMMIT", "ROLLBACK", "SAVE", "BEGIN", "SET", "USE", "DBCC", "KILL", "BACKUP",
        "RESTORE", "SHUTDOWN", "INTO", "DECLARE", "WAITFOR", "RECONFIGURE", "CHECKPOINT", "DISABLE", "ENABLE", "OPENROWSET",
        "LOCK", "COPY", "VACUUM", "ANALYZE", "REINDEX", "CLUSTER", "LOAD", "HANDLER", "PREPARE", "DEALLOCATE", "NOTIFY",
        "REFRESH", "RESET", "REVERT", "SETUSER", "PRAGMA", "ATTACH", "DETACH");

    /**
     * Words that make a part of runSql/runScript DANGEROUS wherever they stand (the regex only looked at the start).
     */
    private static final Set<String> DANGEROUS_WORDS = Set.of("DROP", "TRUNCATE", "SHUTDOWN", "KILL", "RESTORE");

    /**
     * The first words of the statements EXPLAIN (PostgreSQL, MySQL, Oracle EXPLAIN PLAN ... FOR) and MariaDB ANALYZE take.
     */
    private static final Set<String> EXPLAINED_STATEMENTS = Set.of(
        "SELECT", "WITH", "VALUES", "TABLE", "INSERT", "UPDATE", "DELETE", "MERGE", "REPLACE", "CREATE", "DECLARE", "EXECUTE");

    /**
     * The statement words that name an action of ALTER TABLE in PostgreSQL, MySQL/MariaDB and Oracle (DROP COLUMN, ALTER
     * COLUMN ... SET DEFAULT, RENAME TO, SET UNUSED, RESET (...), ENABLE/DISABLE TRIGGER, CLUSTER ON, ATTACH/DETACH PARTITION,
     * TRUNCATE/ANALYZE PARTITION, LOCK = ...).
     */
    private static final Set<String> ALTER_TABLE_ACTIONS = Set.of(
        "DROP", "ALTER", "RENAME", "SET", "RESET", "ENABLE", "DISABLE", "CLUSTER", "ATTACH", "DETACH", "TRUNCATE", "ANALYZE", "LOCK");

    /**
     * The first words of the DDL statements that commit the open transaction: of Oracle (its DDL list), and of MySQL and
     * MariaDB (their lists of implicit commits). Wider than what the dialect answers ({@code SQLDialect.getImplicitCommit}) and
     * not to be merged with it: these words only lead to a question, so a doubtful one belongs here. The query manager forgets
     * the statements before one that the dialect names, so there a doubtful one must be missing.
     */
    private static final Set<String> ORACLE_COMMITTING_DDL = Set.of("CREATE", "ALTER", "DROP", "TRUNCATE", "RENAME", "GRANT", "REVOKE",
        "COMMENT", "ANALYZE", "PURGE", "FLASHBACK", "AUDIT", "NOAUDIT", "ASSOCIATE", "DISASSOCIATE");
    private static final Set<String> MYSQL_COMMITTING_DDL = Set.of("CREATE", "ALTER", "DROP", "TRUNCATE", "RENAME", "GRANT", "REVOKE",
        "INSTALL", "UNINSTALL");

    /**
     * The first words of the other statements that commit in MySQL or MariaDB, whatever follows; {@link #implicitCommit}
     * reads on where that depends on the next words.
     */
    private static final Set<String> MYSQL_COMMITTING_COMMANDS = Set.of("START", "STOP", "CHECK", "OPTIMIZE", "REPAIR", "FLUSH", "CACHE",
        "RESET", "CHANGE");

    /**
     * The first words of the statements whose text says what they do to the transaction ({@link #runsUnseenCode}). One that is
     * missing here only leads to a question while a transaction is open, so a doubtful one must be missing.
     */
    private static final Set<String> PLAIN_STATEMENTS = Set.of(
        "SELECT", "WITH", "VALUES", "TABLE", "INSERT", "UPDATE", "DELETE", "MERGE", "REPLACE", "UPSERT", "CREATE", "ALTER", "DROP",
        "TRUNCATE", "RENAME", "COMMENT", "GRANT", "REVOKE", "DENY", "SET", "RESET", "USE", "SHOW", "DESCRIBE", "DESC", "EXPLAIN",
        "COMMIT", "ROLLBACK", "SAVEPOINT", "SAVE", "RELEASE", "START", "STOP", "LOCK", "UNLOCK", "LOAD", "ANALYZE", "CHECK",
        "CHECKSUM", "OPTIMIZE", "REPAIR", "FLUSH", "CACHE", "CHANGE", "PURGE", "FLASHBACK", "AUDIT", "NOAUDIT", "ASSOCIATE",
        "DISASSOCIATE", "INSTALL", "UNINSTALL", "KILL", "PREPARE", "DEALLOCATE", "HANDLER", "DO", "PRINT", "RAISERROR", "THROW",
        "WAITFOR", "DBCC", "BACKUP", "RESTORE", "BULK", "OPEN", "FETCH", "CLOSE", "RETURN", "GOTO", "RECONFIGURE", "CHECKPOINT",
        "ENABLE", "DISABLE", "REVERT", "SETUSER", "SHUTDOWN", "PRAGMA", "ATTACH", "DETACH", "VACUUM", "REINDEX", "COPY");
    /**
     * The words after BEGIN that begin a transaction and not a block.
     */
    private static final Set<String> TRANSACTION_WORDS = Set.of(
        "TRANSACTION", "TRAN", "WORK", "DEFERRED", "IMMEDIATE", "EXCLUSIVE", "CONCURRENT");

    private static final Pattern WORD_OR_SIGN = Pattern.compile("[\\p{L}\\p{N}_@#$]+|[(),;]");

    private AgentSqlClassifier() {
    }

    /**
     * The bare words of a text as the query window's tokenizer reads them (the dialect's rules from the script parser's
     * context): strings, quoted or bracketed identifiers and comments are skipped. Upper case, in order.
     */
    @NotNull
    static List<String> words(@Nullable DBPDataSource dataSource, @NotNull String text) {
        List<String> words = new ArrayList<>();
        for (Word word : scan(dataSource, text)) {
            words.add(word.text());
        }
        return words;
    }

    /**
     * A bare word with the depth of the parentheses it stands in, whether a closing parenthesis comes right before it, and
     * the delimiter since the word before it: ';', else ',', else 0.
     */
    record Word(@NotNull String text, int depth, boolean afterClose, char separator) {
    }

    /**
     * The bare words of {@link #words} with their parentheses: the tokenizer's skipped pieces (strings, quoted identifiers,
     * comments) don't count, so a parenthesis inside them does not either.
     */
    @NotNull
    static List<Word> scan(@Nullable DBPDataSource dataSource, @NotNull String text) {
        SQLParserContext context = dataSource != null
            ? SQLScriptBatches.createParserContext(dataSource, text)
            : SQLScriptParser.prepareSqlParserContext(null, BasicSQLDialect.INSTANCE,
                DBWorkbench.getPlatform().getPreferenceStore(), text);
        TPRuleBasedScanner scanner = context.getScanner();
        scanner.setRange(context.getDocument(), 0, text.length());
        List<Word> words = new ArrayList<>();
        int depth = 0;
        boolean afterClose = false;
        char separator = 0;
        for (TPToken token = scanner.nextToken(); !token.isEOF(); token = scanner.nextToken()) {
            if (token.isWhitespace()) {
                continue;
            }
            SQLTokenType type = token instanceof TPTokenDefault typed && typed.getData() instanceof SQLTokenType t ? t : SQLTokenType.T_OTHER;
            if (type == SQLTokenType.T_STRING || type == SQLTokenType.T_QUOTED || type == SQLTokenType.T_COMMENT) {
                continue;
            }
            int start = scanner.getTokenOffset();
            int end = Math.min(text.length(), start + scanner.getTokenLength());
            if (start < 0 || start >= end) {
                continue;
            }
            // A token may hold more than one word (rules that read up to a delimiter): the runs of word characters, and the
            // parentheses and delimiters between them
            Matcher matcher = WORD_OR_SIGN.matcher(text.substring(start, end));
            while (matcher.find()) {
                String piece = matcher.group();
                if (piece.equals("(")) {
                    depth++;
                    afterClose = false;
                } else if (piece.equals(")")) {
                    // A stray ')' does not take the words after it out of the statement's own level
                    depth = Math.max(0, depth - 1);
                    afterClose = true;
                } else if (piece.equals(";") || piece.equals(",")) {
                    if (separator != ';') {
                        separator = piece.charAt(0);
                    }
                } else {
                    words.add(new Word(piece.toUpperCase(Locale.ROOT), depth, afterClose, separator));
                    afterClose = false;
                    separator = 0;
                }
            }
        }
        return words;
    }

    /**
     * For a statement that may write but must stay one statement (the plan tools measure it in a transaction they roll
     * back, validateSql compiles it under NOEXEC/PREPARE): the first word after the first that can't belong to that one
     * statement, or null. A COMMIT, a SET NOEXEC/SHOWPLAN/IMPLICIT_TRANSACTIONS OFF or a second DML statement glued on
     * without ';' would otherwise run, or keep what the rollback should undo.
     * <p>
     * A statement word ({@link #STATEMENT_WORDS}) is allowed only where one statement of the server's grammar has it, after
     * the statement's own first word: inside parentheses (no statement starts there: a subquery, a CTE's body, EXPLAIN's
     * options, a column definition); MERGE ... THEN UPDATE/DELETE/INSERT; INTO of an INSERT or MERGE, of a query's
     * {@code SELECT ... INTO} and of a T-SQL OUTPUT clause; UPDATE ... SET; FOR UPDATE; the upserts ON CONFLICT ... DO UPDATE
     * SET and ON DUPLICATE KEY UPDATE; a foreign key's ON DELETE/UPDATE action; the privileges of GRANT, REVOKE and DENY; a
     * trigger's events; the statement an EXPLAIN explains and the DML after a WITH list, which then decide as the
     * statement's first word. Forms that exist only in some servers are allowed for those (the connection's
     * {@link DbFamily}); without a data source, before the connection is connected, for any of them: the plan tools and the
     * executor check again with the data source before anything runs. SQL Server reads everything after
     * {@code CREATE|ALTER [OR ALTER] PROCEDURE|FUNCTION|TRIGGER|VIEW} as that one statement (the body of a procedure or
     * trigger, a syntax error after a view or function), so no word there starts another. GO, NOEXEC, PARSEONLY, SHOWPLAN_*
     * and IMPLICIT_TRANSACTIONS are refused everywhere: they end the batch or turn off the check itself.
     */
    @Nullable
    static String foreignStatementWord(@Nullable DBPDataSource dataSource, @NotNull String text) {
        List<Word> words = scan(dataSource, text);
        DbFamily family = dataSource == null ? null : DbFamily.of(dataSource.getContainer());
        boolean sqlServer = isFamily(family, DbFamily.SQLSERVER);
        boolean postgres = isFamily(family, DbFamily.POSTGRESQL);
        boolean mysql = isFamily(family, DbFamily.MYSQL) || isFamily(family, DbFamily.MARIADB);
        boolean oracle = isFamily(family, DbFamily.ORACLE);
        boolean routineBatch = sqlServer && isRoutineDefinition(words);
        // The statement whose first word decides (index into words): it moves on from EXPLAIN to the statement it explains,
        // from a WITH list to the DML after it, and from a MySQL trigger's head to its body
        int first = 0;
        boolean explainHead = !words.isEmpty() && (words.getFirst().text().equals("EXPLAIN") && (postgres || mysql || oracle)
            || words.getFirst().text().equals("ANALYZE") && isFamily(family, DbFamily.MARIADB));
        int triggerBody = -1;
        for (int i = 1; i < words.size(); i++) {
            Word current = words.get(i);
            String word = current.text();
            String previous = words.get(i - 1).text();
            String next = i + 1 < words.size() ? words.get(i + 1).text() : "";
            if (word.equals("GO") || word.equals("NOEXEC") || word.equals("PARSEONLY") || word.startsWith("SHOWPLAN") ||
                word.equals("IMPLICIT_TRANSACTIONS")) {
                return word;
            }
            if (routineBatch || current.depth() > 0) {
                continue;
            }
            String verb = words.get(first).text();
            if (explainHead) {
                if (EXPLAINED_STATEMENTS.contains(word)) {
                    explainHead = false;
                    first = i;
                    continue;
                }
                // EXPLAIN ANALYZE (PostgreSQL, MySQL); EXPLAIN PLAN SET STATEMENT_ID = '...' INTO table FOR (Oracle)
                if (!STATEMENT_WORDS.contains(word) || word.equals("ANALYZE") && (postgres || mysql)
                    || (word.equals("SET") || word.equals("INTO")) && oracle) {
                    continue;
                }
                return word;
            }
            if (i == triggerBody) {
                if (word.equals("FOLLOWS") || word.equals("PRECEDES")) {
                    triggerBody = i + 2;
                } else {
                    first = i;
                }
                continue;
            }
            if (verb.equals("WITH") && current.afterClose() && !seen(words, first, i, Set.of("SELECT", "VALUES", "TABLE"), true)
                && (sqlServer || postgres ? Set.of("INSERT", "UPDATE", "DELETE", "MERGE").contains(word)
                    : isFamily(family, DbFamily.MYSQL) && (word.equals("UPDATE") || word.equals("DELETE")))) {
                first = i;
                continue;
            }
            boolean trigger = isTriggerDefinition(words, first);
            if (trigger && mysql && i >= 3 && word.equals("ROW") && previous.equals("EACH") && words.get(i - 2).text().equals("FOR")) {
                triggerBody = i + 1;
            }
            if (!STATEMENT_WORDS.contains(word)) {
                continue;
            }
            // GRANT/REVOKE/DENY privileges come before ON (object privileges) or TO/FROM (system privileges)
            boolean privilege = Set.of("GRANT", "REVOKE", "DENY").contains(verb) && !seen(words, first, i, Set.of("ON", "TO", "FROM"), true);
            // CREATE TRIGGER ... BEFORE|AFTER|INSTEAD OF event [OR event | OF columns] ON table
            boolean triggerEvent = trigger && Set.of("BEFORE", "AFTER", "OF", "OR").contains(previous) && !seen(words, first, i, Set.of("ON"), true);
            // ALTER TABLE takes a list of actions in these servers (one action right after the table name in SQL Server)
            boolean alterAction = (postgres || mysql || oracle) && verb.equals("ALTER") && first + 1 < words.size()
                && words.get(first + 1).text().equals("TABLE") && ALTER_TABLE_ACTIONS.contains(word);
            if (privilege || triggerEvent || alterAction) {
                continue;
            }
            boolean allowed = switch (word) {
                case "INSERT" -> previous.equals("THEN");
                // Oracle MERGE ... WHEN MATCHED THEN UPDATE SET ... DELETE WHERE
                case "DELETE" -> previous.equals("THEN") || foreignKeyAction(words, first, i)
                    || oracle && verb.equals("MERGE") && next.equals("WHERE");
                case "UPDATE" -> previous.equals("THEN") || previous.equals("FOR") || previous.equals("DO") || previous.equals("KEY")
                    || foreignKeyAction(words, first, i);
                // The statement's own INTO comes before any SELECT of it outside parentheses, or after its one query's SELECT: an
                // INTO after another SELECT belongs to a SELECT ... INTO glued on (T-SQL SELECT 1 SELECT id INTO t FROM u)
                case "INTO" -> previous.equals("INSERT") || previous.equals("MERGE") || switch (countTopLevel(words, first, i, "SELECT")) {
                    // the target of INSERT [IGNORE | TOP (n) | ALL] ... INTO, MERGE [TOP (n)] INTO, REPLACE INTO, Oracle INSERT ALL
                    // INTO ... INTO; T-SQL OUTPUT ... INTO; Oracle RETURNING ... INTO; SELECT ... INTO a table, variables or a file
                    case 0 -> verb.equals("INSERT") || verb.equals("MERGE") || mysql && verb.equals("REPLACE")
                        || sqlServer && seen(words, first, i, Set.of("OUTPUT"), true)
                        || oracle && seen(words, first, i, Set.of("RETURNING"), true)
                        || (sqlServer || postgres || mysql) && verb.equals("SELECT");
                    // WITH ... SELECT ... INTO
                    case 1 -> (sqlServer || postgres || mysql) && verb.equals("WITH");
                    default -> false;
                };
                case "SET" -> updateSet(words, i)
                    // the first SET of UPDATE (UPDATE t1 JOIN t2 ON ... SET), and of MySQL INSERT/REPLACE ... SET
                    || (verb.equals("UPDATE") && first + 1 < words.size() && !words.get(first + 1).text().equals("STATISTICS")
                        || mysql && (verb.equals("INSERT") || verb.equals("REPLACE"))) && !seen(words, first, i, Set.of("SET"), true)
                    // ON DELETE|UPDATE SET NULL|DEFAULT of a foreign key
                    || (previous.equals("DELETE") || previous.equals("UPDATE")) && i >= 2 && words.get(i - 2).text().equals("ON")
                        && (next.equals("NULL") || next.equals("DEFAULT")) && seen(words, first, i, Set.of("REFERENCES"), false);
                // MySQL CREATE|ALTER ALGORITHM = MERGE VIEW
                case "MERGE" -> mysql && previous.equals("ALGORITHM");
                // T-SQL INSERT [INTO] t [(columns)] EXEC procedure: the source, before any other
                case "EXEC", "EXECUTE" -> sqlServer && verb.equals("INSERT") && !seen(words, first, i, Set.of("VALUES", "SELECT", "DEFAULT", "EXEC", "EXECUTE"), true)
                    // PostgreSQL trigger EXECUTE FUNCTION|PROCEDURE f()
                    || postgres && trigger && (next.equals("FUNCTION") || next.equals("PROCEDURE"));
                // Hints, not the USE statement (as in statementWordAfterFirst)
                case "USE" -> Set.of("HINT", "PLAN", "INDEX", "KEY").contains(next);
                default -> false;
            };
            if (!allowed) {
                return word;
            }
        }
        return null;
    }

    /**
     * Why the server may find another statement in a text in which {@link #foreignStatementWord} finds none, as the end of a
     * sentence about the text, or null.
     */
    @Nullable
    static String hiddenStatement(@Nullable DBPDataSource dataSource, @NotNull String text) {
        SqlReadings readings = serverReadings(dataSource, text);
        if (readings == null || readings.refusal() != null) {
            return readings == null ? null : readings.refusal();
        }
        for (String reading : readings.plain()) {
            if (QueryTools.splitScript(dataSource, reading).size() > 1 || foreignStatementWord(dataSource, reading) != null) {
                return FunctionCalls.HIDDEN_STATEMENT_REASON;
            }
        }
        return null;
    }

    /**
     * The text as the server may read it, which is not always as the dialect does: the setting of the session decides what a
     * backslash means, and SQL Server reads {@code 1eDELETE} as a number and a statement. Null where the database is none of
     * the five ({@link DbFamily}): there {@link #classify} asks about everything that is no plain read.
     */
    @Nullable
    private static SqlReadings serverReadings(@Nullable DBPDataSource dataSource, @NotNull String text) {
        return dataSource == null || DbFamily.of(dataSource.getContainer()) == DbFamily.OTHER ? null
            : SqlReadings.of(SqlReadings.Server.of(dataSource), text);
    }

    /**
     * The other readings of a text ({@link #serverReadings}), each as a text that the dialect reads in the same way.
     */
    @NotNull
    static List<String> otherReadings(@Nullable DBPDataSource dataSource, @NotNull String text) {
        SqlReadings readings = serverReadings(dataSource, text);
        return readings == null ? List.of() : readings.plain();
    }

    /**
     * The statements of a text in every reading, the dialect's first. A text of several statements is read as one, as it may be
     * sent, and statement by statement, as a script is.
     */
    @NotNull
    static List<List<String>> readings(@NotNull DBPDataSource dataSource, @NotNull String text) {
        List<String> statements = QueryTools.splitScript(dataSource, text);
        List<List<String>> result = new ArrayList<>();
        result.add(statements);
        for (String reading : otherReadings(dataSource, text)) {
            result.add(QueryTools.splitScript(dataSource, reading));
        }
        if (statements.size() > 1) {
            for (String statement : statements) {
                for (String reading : otherReadings(dataSource, statement)) {
                    result.add(QueryTools.splitScript(dataSource, reading));
                }
            }
        }
        return result;
    }

    private static boolean isFamily(@Nullable DbFamily family, @NotNull DbFamily wanted) {
        return family == null || family == wanted;
    }

    /**
     * Whether one of the words between {@code from} (exclusive) and {@code to} (exclusive) is in {@code wanted}; with
     * {@code topLevel} only the words outside parentheses count.
     */
    private static boolean seen(@NotNull List<Word> words, int from, int to, @NotNull Set<String> wanted, boolean topLevel) {
        for (int j = from + 1; j < to; j++) {
            if ((!topLevel || words.get(j).depth() == 0) && wanted.contains(words.get(j).text())) {
                return true;
            }
        }
        return false;
    }

    // How many of the words between from and to (both exclusive) outside parentheses are the wanted one
    private static int countTopLevel(@NotNull List<Word> words, int from, int to, @NotNull String wanted) {
        int count = 0;
        for (int j = from + 1; j < to; j++) {
            if (words.get(j).depth() == 0 && words.get(j).text().equals(wanted)) {
                count++;
            }
        }
        return count;
    }

    // UPDATE t SET / UPDATE s.t AS x SET: the nearest UPDATE just before, with no other SET between
    private static boolean updateSet(@NotNull List<Word> words, int i) {
        for (int j = i - 1; j >= Math.max(0, i - 6) && !words.get(j).text().equals("SET"); j--) {
            if (words.get(j).text().equals("UPDATE")) {
                return true;
            }
        }
        return false;
    }

    // ON DELETE|UPDATE CASCADE | RESTRICT | SET NULL | SET DEFAULT | NO ACTION after REFERENCES (a foreign key of CREATE/ALTER TABLE)
    private static boolean foreignKeyAction(@NotNull List<Word> words, int first, int i) {
        String previous = words.get(i - 1).text();
        String next = i + 1 < words.size() ? words.get(i + 1).text() : "";
        String afterNext = i + 2 < words.size() ? words.get(i + 2).text() : "";
        return previous.equals("ON") && seen(words, first, i, Set.of("REFERENCES"), false)
            && (next.equals("CASCADE") || next.equals("RESTRICT") || next.equals("SET") && (afterNext.equals("NULL") || afterNext.equals("DEFAULT"))
                || next.equals("NO") && afterNext.equals("ACTION"));
    }

    // CREATE|ALTER [OR ALTER] PROC|PROCEDURE|FUNCTION|TRIGGER|VIEW at the start of the text
    static boolean isRoutineDefinition(@NotNull List<Word> words) {
        if (words.isEmpty() || !words.getFirst().text().equals("CREATE") && !words.getFirst().text().equals("ALTER")) {
            return false;
        }
        int kind = words.size() > 2 && words.get(1).text().equals("OR") && words.get(2).text().equals("ALTER") ? 3 : 1;
        return kind < words.size() && Set.of("PROC", "PROCEDURE", "FUNCTION", "TRIGGER", "VIEW").contains(words.get(kind).text());
    }

    // CREATE [OR REPLACE] [CONSTRAINT | EVENT | EDITIONABLE | DEFINER = user] TRIGGER, starting at the statement's first word
    private static boolean isTriggerDefinition(@NotNull List<Word> words, int first) {
        if (!words.get(first).text().equals("CREATE")) {
            return false;
        }
        for (int j = first + 1; j < Math.min(words.size(), first + 6); j++) {
            if (words.get(j).text().equals("TRIGGER")) {
                return true;
            }
        }
        return false;
    }

    /**
     * The first statement word ({@link #STATEMENT_WORDS}) after the first word of the text, or null.
     */
    @Nullable
    static String statementWordAfterFirst(@NotNull List<String> words) {
        boolean show = !words.isEmpty() && words.getFirst().equals("SHOW");
        for (int i = 1; i < words.size(); i++) {
            // The read-only commands that contain a statement word in a fixed place (SHOW CREATE TABLE, SHOW CHARACTER SET):
            // only there, so a statement glued on after them is still refused
            if (show && (i == 1 && words.get(i).equals("CREATE")
                || i == 2 && words.get(1).equals("CHARACTER") && words.get(i).equals("SET"))) {
                continue;
            }
            // Hints, not the USE statement: SQL Server OPTION (USE HINT ('...')), USE PLAN; MySQL USE INDEX/KEY (...)
            String next = i + 1 < words.size() ? words.get(i + 1) : "";
            if (words.get(i).equals("USE") && (next.equals("HINT") || next.equals("PLAN") || next.equals("INDEX") || next.equals("KEY"))) {
                continue;
            }
            if (STATEMENT_WORDS.contains(words.get(i))) {
                return words.get(i);
            }
        }
        return null;
    }

    /**
     * What makes the server commit the open transaction at a statement that is not a COMMIT.
     */
    enum ImplicitCommit {
        NONE,
        /** A statement that is not DDL: MySQL's and MariaDB's START TRANSACTION, LOCK TABLES, ANALYZE TABLE, SET autocommit = 1 */
        COMMAND,
        DDL
    }

    /**
     * Whether the server commits the open transaction at the statement or at one inside it ({@link #withInnerStatements}), told
     * from its first words as the server reads them: comments and a statement prefix are skipped, the content of a comment the
     * server runs is read. A statement that only the dialect knows counts too. What a procedure, a PL/SQL block or dynamic SQL
     * does is not looked into: {@link #runsUnseenCode} tells that there is one.
     *
     * @param family MySQL, MariaDB or Oracle
     */
    @NotNull
    static ImplicitCommit implicitCommit(@NotNull DBPDataSource dataSource, @NotNull DbFamily family, @NotNull String statement) {
        ImplicitCommit result = ImplicitCommit.NONE;
        for (String part : withInnerStatements(dataSource, statement)) {
            ImplicitCommit commit = implicitCommit(family, scanExecuted(dataSource, part).stream().map(Word::text).toList());
            if (commit == ImplicitCommit.NONE && dataSource.getSQLDialect().getImplicitCommit(dataSource, part) != SQLImplicitCommit.NONE) {
                commit = ImplicitCommit.COMMAND;
            }
            if (commit.compareTo(result) > 0) {
                result = commit;
            }
        }
        return result;
    }

    /**
     * Whether the text runs code that it does not show, which can commit the open transaction: a routine, dynamic SQL or a
     * PL/SQL block. Told by what is known to show itself ({@link #PLAIN_STATEMENTS}), so a statement that nothing here can
     * read counts too. A trigger that commits is not told. PostgreSQL refuses a COMMIT in code that runs in a transaction.
     *
     * @param text what the call sends: one statement, a script or a whole T-SQL batch
     */
    static boolean runsUnseenCode(@NotNull DBPDataSource dataSource, @NotNull DbFamily family, @NotNull String text) {
        if (family == DbFamily.POSTGRESQL) {
            return false;
        }
        if (family == DbFamily.SQLSERVER) {
            // A batch may begin with a procedure's name; a quoted one is no word (scan)
            String start = SQLUtils.stripComments(dataSource.getSQLDialect(), text).stripLeading();
            // T-SQL needs no ';' between statements: the batch as a whole
            return start.startsWith("[") || start.startsWith("\"") || runsUnseenCode(family, scanExecuted(dataSource, text))
                || otherReadings(dataSource, text).stream().anyMatch(reading -> runsUnseenCode(family, scanExecuted(dataSource, reading)));
        }
        return readings(dataSource, text).stream().flatMap(List::stream)
            .filter(statement -> !SQLUtils.stripComments(dataSource.getSQLDialect(), statement).isBlank())
            .flatMap(statement -> withInnerStatements(dataSource, statement).stream())
            .anyMatch(statement -> runsUnseenCode(family, scanExecuted(dataSource, statement)));
    }

    private static boolean runsUnseenCode(@NotNull DbFamily family, @NotNull List<Word> words) {
        String first = words.isEmpty() ? "" : words.getFirst().text();
        if (family == DbFamily.MARIADB && first.equals("SET") && words.size() > 1 && words.get(1).text().equals("STATEMENT")) {
            // SET STATEMENT variable = value FOR statement
            int statement = words.stream().map(Word::text).toList().indexOf("FOR") + 1;
            return statement > 0 && runsUnseenCode(family, words.subList(statement, words.size()));
        }
        if (PLAIN_STATEMENTS.contains(first)) {
            return family == DbFamily.SQLSERVER && !isRoutineDefinition(words) && runsProcedure(words);
        }
        if (!SharedSessionRules.BLOCK_WORDS.contains(first)) {
            return true;
        }
        return switch (family) {
            case SQLSERVER -> runsProcedure(words);
            case MYSQL, MARIADB -> words.stream().anyMatch(word -> word.text().equals("CALL") || word.text().equals("EXECUTE"));
            default -> !first.equals("END") && !(first.equals("BEGIN")
                && (words.size() == 1 || TRANSACTION_WORDS.contains(words.get(1).text())));
        };
    }

    // EXEC anywhere in a batch, not the permission (GRANT EXECUTE) and not EXECUTE AS, which only changes the user
    private static boolean runsProcedure(@NotNull List<Word> words) {
        for (int i = 0; i < words.size(); i++) {
            Word word = words.get(i);
            if ((word.text().equals("EXEC") || word.text().equals("EXECUTE")) && word.separator() != ','
                && (i == 0 || !Set.of("GRANT", "DENY", "REVOKE").contains(words.get(i - 1).text()))
                && (i + 1 == words.size() || !words.get(i + 1).text().equals("AS") || words.get(i + 1).afterClose())
            ) {
                return true;
            }
        }
        return false;
    }

    /**
     * The statement, and after it the statements that the server may run from inside it when it is a block outside of any
     * routine (MariaDB {@code IF … END IF}, {@code BEGIN NOT ATOMIC … END}).
     */
    @NotNull
    static List<String> withInnerStatements(@NotNull DBPDataSource dataSource, @NotNull String statement) {
        List<String> result = new ArrayList<>(List.of(statement));
        for (SQLReadOnlyCheck.Statement part : SQLReadOnlyCheck.getStatements(
            dataSource, SQLReadOnlyCheck.createSyntaxManager(dataSource), SQLScriptParser.parseScript(dataSource, statement))) {
            if (part.inner()) {
                result.add(part.query().getText());
            }
        }
        return result;
    }

    /**
     * {@link #scan} of the statement as the server reads it: without its prefix, with the content of a comment the server runs.
     */
    @NotNull
    static List<Word> scanExecuted(@NotNull DBPDataSource dataSource, @NotNull String statement) {
        return scan(dataSource, withoutPrefix(dataSource, SQLUtils.getExecutedText(dataSource.getSQLDialect(), statement)));
    }

    /**
     * {@link #implicitCommit(DBPDataSource, DbFamily, String)} of the words of one statement.
     */
    @NotNull
    static ImplicitCommit implicitCommit(@NotNull DbFamily family, @NotNull List<String> words) {
        if (words.size() > 1 && words.getFirst().equals("SET") && words.get(1).equals("STATEMENT")) {
            // MariaDB SET STATEMENT variable = value FOR statement
            words = words.subList(words.indexOf("FOR") + 1, words.size());
        }
        if (words.isEmpty()) {
            return ImplicitCommit.NONE;
        }
        String first = words.getFirst();
        String second = words.size() > 1 ? words.get(1) : "";
        if (family == DbFamily.ORACLE) {
            // A private temporary table: only one that outlives the transaction commits
            boolean session = first.equals("ALTER") && second.equals("SESSION") || first.equals("CREATE") && second.equals("PRIVATE")
                && Collections.indexOfSubList(words, List.of("ON", "COMMIT", "PRESERVE")) < 0;
            return ORACLE_COMMITTING_DDL.contains(first) && !session ? ImplicitCommit.DDL : ImplicitCommit.NONE;
        }
        if (MYSQL_COMMITTING_DDL.contains(first)) {
            boolean temporary = second.equals("TEMPORARY")
                || second.equals("OR") && words.size() > 3 && words.get(2).equals("REPLACE") && words.get(3).equals("TEMPORARY");
            // DROP PREPARE name is DEALLOCATE PREPARE
            boolean prepared = first.equals("DROP") && second.equals("PREPARE");
            return temporary || prepared ? ImplicitCommit.NONE : ImplicitCommit.DDL;
        }
        boolean commits = MYSQL_COMMITTING_COMMANDS.contains(first) || switch (first) {
            // MariaDB BEGIN NOT ATOMIC starts a compound statement
            case "BEGIN" -> !second.equals("NOT");
            case "LOCK" -> second.equals("TABLE") || second.equals("TABLES");
            // Not MariaDB ANALYZE SELECT, which runs the query for its plan
            case "ANALYZE" -> second.equals("TABLE") || second.equals("LOCAL") || second.equals("NO_WRITE_TO_BINLOG");
            // MariaDB keeps the transaction
            case "LOAD" -> second.equals("INDEX") && family == DbFamily.MYSQL;
            case "SET" -> second.equals("PASSWORD") || turnsAutoCommitOn(words);
            default -> false;
        };
        return commits ? ImplicitCommit.COMMAND : ImplicitCommit.NONE;
    }

    // SET [other = value,] [SESSION | @@] autocommit = 1 | ON | TRUE
    private static boolean turnsAutoCommitOn(@NotNull List<String> words) {
        for (int i = 1; i < words.size() - 1; i++) {
            if ((words.get(i).equals("AUTOCOMMIT") || words.get(i).equals("@@AUTOCOMMIT"))
                && Set.of("1", "ON", "TRUE").contains(words.get(i + 1))) {
                return true;
            }
        }
        return false;
    }

    /**
     * The verdict for one statement.
     *
     * @param readOnly provably read-only
     * @param type     parsed statement type (UNKNOWN when the parser failed)
     * @param reason   why it is not read-only (null when it is)
     * @param unlisted the statement is proved to be a query, and only what it calls or hides makes it no read
     * @param hidden   {@code unlisted}, and not for what it calls: the server may find another statement in it
     */
    public record Verdict(boolean readOnly, @NotNull SQLQueryType type, @Nullable String reason, boolean unlisted, boolean hidden) {
        Verdict(boolean readOnly, @NotNull SQLQueryType type, @Nullable String reason) {
            this(readOnly, type, reason, false, false);
        }

        /**
         * The first line of the question about a statement that would be a read but for what it calls or hides, or an empty
         * text: the SQL alone does not tell the user why a SELECT is asked.
         */
        @NotNull
        String askedBecause() {
            return unlisted ? AgentSqlClassifier.askedBecause(reason) : "";
        }
    }

    /**
     * The verdict for one statement: read-only when {@link #classifyQuery} calls it a query, and it calls only functions
     * that are known to only read.
     *
     * @param catalog asks the server whether a name is a function that the text calls without parentheses ({@link BareCalls});
     *                null when there is no session to ask: a PostgreSQL or Oracle text with such a name is then no read
     * @throws DBException the session was lost
     */
    @NotNull
    static Verdict classify(@Nullable DBPDataSource dataSource, @NotNull String sql, @Nullable BareCalls.Catalog catalog) throws DBException {
        List<SqlReadings> reads = new ArrayList<>();
        Verdict verdict = classifyCalls(dataSource, sql, reads);
        String reason = dataSource == null ? null : BareCalls.find(SqlReadings.Server.of(dataSource), reads, catalog);
        return reason == null ? verdict : new Verdict(false, verdict.type(), reason, true, false);
    }

    /**
     * The verdict with the calls that have parentheses.
     *
     * @param reads takes the text when it is a read of a known server so far: {@link BareCalls} is still to be asked
     */
    @NotNull
    private static Verdict classifyCalls(@Nullable DBPDataSource dataSource, @NotNull String sql, @NotNull List<SqlReadings> reads) {
        Verdict verdict = classifyQuery(dataSource, sql);
        SqlReadings.Server server = dataSource == null ? SqlReadings.Server.ANY : SqlReadings.Server.of(dataSource);
        if (!verdict.readOnly() || server == SqlReadings.Server.ANY) {
            return verdict;
        }
        SqlReadings readings = SqlReadings.of(server, stripTrailingDelimiter(dataSource, sql));
        String reason = FunctionCalls.findUnlisted(server, readings);
        if (reason != null) {
            return new Verdict(false, verdict.type(), reason, true, false);
        }
        reads.add(readings);
        return verdict;
    }

    /**
     * Whether the statement is one query that changes nothing itself: {@link #proveRead} proves it, the read-only check of every
     * other path that sends SQL ({@link SQLReadOnlyCheck#hasWritingStatement}) does not call it a change, and no other reading of
     * the text has another statement. That check only takes a read away: a statement it finds nothing in keeps the verdict of
     * {@link #proveRead}. What the query calls on one of the known servers is not looked at: for a text that becomes a view, not run.
     */
    @NotNull
    static Verdict classifyQuery(@Nullable DBPDataSource dataSource, @NotNull String sql) {
        String text = stripTrailingDelimiter(dataSource, sql);
        Verdict verdict = proveRead(dataSource, text);
        if (!verdict.readOnly() || dataSource == null) {
            return verdict;
        }
        // The judgement of the user's paths, not a copy of its forms: a rule added there reaches the Agent's reads too. Asked
        // after every way of proving a read, so the named read-only commands (SHOW … WHERE runs an expression) are judged too
        if (SQLReadOnlyCheck.hasWritingStatement(dataSource, SQLReadOnlyCheck.createSyntaxManager(dataSource),
            SQLScriptParser.parseScript(dataSource, text))) {
            return new Verdict(false, verdict.type(), "the read-only check of the query window calls it a change, for example it " +
                "advances or sets a sequence (NEXT VALUE FOR, nextval, setval, name.NEXTVAL), which no rollback undoes; a sequence's " +
                "current value or the catalog reads it");
        }
        SqlReadings readings = serverReadings(dataSource, text);
        // A product that only speaks the protocol of a known server has functions of its own
        boolean unknown = readings == null || SqlReadings.Server.of(dataSource) == SqlReadings.Server.ANY;
        if (unknown) {
            readings = SqlReadings.of(text);
        }
        String hidden = null;
        if (FunctionCalls.hasExecutedComment(text)
            && (unknown || dataSource.getSQLDialect().getExecutableCommentPrefixes().length > 0)
        ) {
            hidden = FunctionCalls.EXECUTED_COMMENT_REASON;
        } else if (readings.refusal() != null) {
            hidden = readings.refusal();
        } else if (FunctionCalls.hidesStatement(readings)) {
            hidden = FunctionCalls.HIDDEN_STATEMENT_REASON;
        }
        if (hidden != null) {
            return new Verdict(false, verdict.type(), hidden, true, true);
        }
        // No read-only transaction stops anything on an unknown product, and a rollback undoes no file and no other connection
        String reason = unknown ? FunctionCalls.findUnlisted(ReadFunctions.of(dataSource), readings) : null;
        return reason == null ? verdict : new Verdict(false, verdict.type(), reason, true, false);
    }

    /**
     * The first lines of the question about statements that would be reads but for what they call or hide ({@link
     * Verdict#unlisted}): the SQL alone does not tell the user why a SELECT is asked. Empty for all other statements.
     */
    @NotNull
    static String askedBecause(@Nullable DBPDataSource dataSource, @NotNull List<String> statements, @Nullable BareCalls.Catalog catalog)
        throws DBException {
        Set<String> reasons = new LinkedHashSet<>();
        List<SqlReadings> reads = new ArrayList<>();
        for (String statement : statements) {
            reasons.add(classifyCalls(dataSource, statement, reads).askedBecause());
        }
        String reason = dataSource == null ? null : BareCalls.find(SqlReadings.Server.of(dataSource), reads, catalog);
        if (reason != null) {
            reasons.add(askedBecause(reason));
        }
        return String.join("", reasons);
    }

    @NotNull
    private static String askedBecause(@NotNull String reason) {
        return "-- Asked because " + reason + "\n";
    }

    /**
     * The verdict of this class's own proof that a statement reads only (the parser, the token scan, the named read-only
     * commands), before the read-only check of the other paths is asked ({@link #classify}).
     */
    @NotNull
    private static Verdict proveRead(@Nullable DBPDataSource dataSource, @NotNull String text) {
        // JSQLParser reads the first statement and stops at its delimiter: "SELECT 1; DELETE ..." parsed as a SELECT
        if (dataSource != null && QueryTools.splitScript(dataSource, text).size() > 1) {
            return new Verdict(false, SQLQueryType.UNKNOWN, "the text holds more than one statement");
        }
        // The parser's verdict alone is not proof: an independent token scan must agree (T-SQL statements need no ';'). It
        // reads the statement proper: the words of a statement prefix are not statements
        String word = statementWordAfterFirst(words(dataSource, withoutPrefix(dataSource, text)));
        if (word != null) {
            return new Verdict(false, SQLQueryType.UNKNOWN, "the text has the bare word " + word + " after its first word, which " +
                "may start another statement (SQL Server needs no ';' between statements). If it is a column or alias name, quote " +
                "the identifier; otherwise run it with runSql");
        }
        if (READ_ONLY_COMMAND.matcher(text).matches()) {
            return new Verdict(true, SQLQueryType.SELECT, null);
        }
        // JSQLParser can't parse SQL Server's trailing query hints, OPTION (RECOMPILE): parse without them. The token scan above
        // read the whole text, hints included
        SQLQuery query = new SQLQuery(dataSource, TRAILING_QUERY_HINTS.matcher(text).replaceFirst(""));
        SQLQueryType type = query.getType();
        if (type != SQLQueryType.SELECT) {
            return new Verdict(false, type, type == SQLQueryType.UNKNOWN
                ? "the statement could not be parsed as a single SELECT" + parseError(query)
                : "the statement is " + type.name());
        }
        if (query.isMutatingStatement()) {
            return new Verdict(false, type, "the SELECT changes data (SELECT INTO, a data-modifying CTE or a locking clause)");
        }
        Statement statement = query.getStatement();
        if (statement instanceof PlainSelect plain) {
            if (plain.getIntoTables() != null && !plain.getIntoTables().isEmpty()) {
                return new Verdict(false, type, "SELECT ... INTO creates a table");
            }
            if (plain.getForMode() != null) {
                return new Verdict(false, type, "SELECT ... FOR " + plain.getForMode() + " takes write locks");
            }
        }
        // A prefixed statement has no parsed statement above (SQLQuery keeps only its kind): its INTO and FOR UPDATE are read here
        if (query.isModifying()) {
            return new Verdict(false, type, "the SELECT changes data (SELECT INTO, a data-modifying CTE or a locking clause)");
        }
        String upper = text.toUpperCase(Locale.ROOT);
        if (upper.matches("(?s).*\\bINTO\\s+(OUTFILE|DUMPFILE)\\b.*")) {
            return new Verdict(false, type, "SELECT ... INTO OUTFILE writes a file");
        }
        // A read must not lift the session's read-only state (PostgreSQL set_config is a function, called from a SELECT): the
        // judgement of every other path that sends SQL, not a copy of its forms
        if (dataSource != null && SQLReadOnlyCheck.hasReadWriteSwitch(dataSource, SQLReadOnlyCheck.createSyntaxManager(dataSource),
            SQLScriptParser.parseScript(dataSource, text))) {
            return new Verdict(false, type, "the statement switches the session or its transactions to read-write");
        }
        return new Verdict(true, type, null);
    }

    /**
     * The permission class of a statement for {@code runSql}: DANGEROUS for drops, truncates and unbounded deletes/updates,
     * READ for provably read-only statements, WRITE otherwise. Every statement of the text is rated and the most dangerous
     * one decides: the parts the script parser finds, and inside a part (T-SQL needs no ';') a dangerous word anywhere, or
     * a DELETE/UPDATE after the first word whose WHERE can't be told, or a statement in a block that the query window asks
     * about. So is every statement of the text's other readings ({@link #readings}).
     */
    @NotNull
    static AIToolAccess access(@Nullable DBPDataSource dataSource, @NotNull String sql, @Nullable BareCalls.Catalog catalog)
        throws DBException {
        String text = stripTrailingDelimiter(dataSource, sql);
        if (isDangerous(dataSource, text)) {
            return AIToolAccess.DANGEROUS;
        }
        if (dataSource != null) {
            Set<String> judged = new HashSet<>(Set.of(text));
            for (List<String> statements : readings(dataSource, text)) {
                for (String statement : statements) {
                    String part = stripTrailingDelimiter(dataSource, statement);
                    if (judged.add(part) && isDangerous(dataSource, part)) {
                        return AIToolAccess.DANGEROUS;
                    }
                }
            }
        }
        return classify(dataSource, text, catalog).readOnly() ? AIToolAccess.READ : AIToolAccess.WRITE;
    }

    private static boolean isDangerous(@Nullable DBPDataSource dataSource, @NotNull String text) {
        // The statement proper decides, after a statement prefix: the prefix's words are not statements
        String body = withoutPrefix(dataSource, text);
        if (DANGEROUS_COMMAND.matcher(body).matches()) {
            return true;
        }
        List<String> words = words(dataSource, body);
        for (int i = 0; i < words.size(); i++) {
            String word = words.get(i);
            String previous = i == 0 ? "" : words.get(i - 1);
            if (DANGEROUS_WORDS.contains(word)) {
                return true;
            }
            // Not FOR UPDATE, ON UPDATE/DELETE (foreign keys), MERGE ... THEN UPDATE/DELETE, the upserts DO UPDATE and
            // ON DUPLICATE KEY UPDATE. After THEN and DO a statement of a block may stand too: hasDangerousInnerStatement
            if (i > 0 && (word.equals("DELETE") || word.equals("UPDATE")) && !previous.equals("FOR") && !previous.equals("ON")
                && !previous.equals("THEN") && !previous.equals("DO") && !previous.equals("KEY")) {
                return true;
            }
        }
        SQLQuery query = new SQLQuery(dataSource, text);
        return query.isDropDangerous() || query.isDeleteUpdateDangerous()
            || dataSource != null && hasDangerousInnerStatement(dataSource, text);
    }

    /**
     * Whether the server runs a statement from inside the text (IF … THEN DELETE FROM t; END IF, PostgreSQL DO) that the query
     * window asks about before it runs.
     */
    private static boolean hasDangerousInnerStatement(@NotNull DBPDataSource dataSource, @NotNull String text) {
        SQLSyntaxManager syntaxManager = SQLReadOnlyCheck.createSyntaxManager(dataSource);
        for (SQLQuestionedStatements.Candidate candidate : SQLQuestionedStatements.getCandidates(
            dataSource, syntaxManager, SQLScriptParser.parseScript(dataSource, text))) {
            SQLQuery query = candidate.query();
            if (query.isDeleteUpdateDangerous() || query.isTruncate() || SQLReadOnlyCheck.isDrop(dataSource, syntaxManager, query)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The text after the connection dialect's statement prefix ({@code SQLDialect.getStatementPrefixLength}), or the text.
     */
    @NotNull
    private static String withoutPrefix(@Nullable DBPDataSource dataSource, @NotNull String text) {
        return dataSource == null ? text : text.substring(dataSource.getSQLDialect().getStatementPrefixLength(text));
    }

    @NotNull
    private static String parseError(@NotNull SQLQuery query) {
        Throwable error = query.getParseError();
        if (error == null || error.getMessage() == null) {
            return "";
        }
        String message = error.getMessage();
        int newline = message.indexOf('\n');
        return " (" + (newline > 0 ? message.substring(0, newline) : message) + ")";
    }

    /**
     * The statement text as it goes to the server: the trailing delimiter is dropped, except where the query window keeps
     * it. The dialect's script parser (the one that splits the query window's and runScript's statements) leaves the
     * delimiter on a statement that needs it, such as an Oracle PL/SQL block or body ({@code BEGIN ... END;},
     * {@code DECLARE ...}, {@code CREATE PROCEDURE ... END name;}) or a SQL Server {@code MERGE}, and drops it otherwise. The
     * trailing delimiter belongs to the text's last statement, so the parser's result for that one decides.
     */
    @NotNull
    static String trimTrailingDelimiter(@Nullable DBPDataSource dataSource, @NotNull String sql) {
        String text = stripTrailingDelimiter(dataSource, sql);
        if (dataSource == null || !sql.stripTrailing().endsWith(SQLConstants.DEFAULT_STATEMENT_DELIMITER)) {
            return text;
        }
        List<String> statements = QueryTools.splitScript(dataSource, sql);
        return !statements.isEmpty() && statements.getLast().endsWith(SQLConstants.DEFAULT_STATEMENT_DELIMITER)
            ? text + SQLConstants.DEFAULT_STATEMENT_DELIMITER
            : text;
    }

    /**
     * The statement text without its trailing delimiters, with the line ends the script parser gives a statement
     * ({@link SQLScriptParser#fixLineFeeds(DBPDataSource, String)}): on MySQL, MariaDB, Oracle and SQLite a lone CR does not end
     * a {@code --} comment, so the server would drop the WHERE after it that was judged and shown. Without a data source the
     * text is only judged, and judged again once connected.
     */
    @NotNull
    static String stripTrailingDelimiter(@Nullable DBPDataSource dataSource, @NotNull String sql) {
        String text = (dataSource == null ? sql : SQLScriptParser.fixLineFeeds(dataSource, sql)).strip();
        while (text.endsWith(";")) {
            text = text.substring(0, text.length() - 1).strip();
        }
        return text;
    }
}
