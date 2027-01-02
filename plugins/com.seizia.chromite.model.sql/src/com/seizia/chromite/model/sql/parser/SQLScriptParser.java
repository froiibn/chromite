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

package com.seizia.chromite.model.sql.parser;

import org.antlr.v4.runtime.Token;
import org.eclipse.jface.text.*;
import org.eclipse.jface.text.rules.FastPartitioner;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.impl.sql.AbstractSQLDialect;
import com.seizia.chromite.model.lsm.LSMAnalyzerParameters;
import com.seizia.chromite.model.lsm.sql.dialect.SQLStandardAnalyzer;
import com.seizia.chromite.model.lsm.sql.impl.syntax.SQLStandardLexer;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.sql.*;
import com.seizia.chromite.model.sql.parser.tokens.SQLBatchDelimiterToken;
import com.seizia.chromite.model.sql.parser.tokens.SQLControlToken;
import com.seizia.chromite.model.sql.parser.tokens.SQLMultilineCommentToken;
import com.seizia.chromite.model.sql.parser.tokens.SQLTokenType;
import com.seizia.chromite.model.sql.parser.tokens.predicates.SQLTokenEntry;
import com.seizia.chromite.model.sql.parser.tokens.predicates.SQLTokenPredicateEvaluator;
import com.seizia.chromite.model.sql.registry.SQLCommandHandlerDescriptor;
import com.seizia.chromite.model.sql.registry.SQLCommandsRegistry;
import com.seizia.chromite.model.stm.LSMInspections;
import com.seizia.chromite.model.stm.STMSource;
import com.seizia.chromite.model.text.TextUtils;
import com.seizia.chromite.model.text.parser.TPRuleBasedScanner;
import com.seizia.chromite.model.text.parser.TPToken;
import com.seizia.chromite.model.text.parser.TPTokenAbstract;
import com.seizia.chromite.model.text.parser.TPTokenDefault;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.*;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SQL parser
 *
 * 변경 이력:
 * - 2026-11-17 Chromite: 문장 접두어({@link SQLDialect#getStatementPrefixLength})의 토큰은 방언의 블록 규칙(건너뛸 토큰 조건)과 첫 키워드에
 *   넣지 않음. 조건은 문장 앞에서부터 맞추므로 {@code NODE[meta] CREATE PROCEDURE p AS v INTEGER; BEGIN … END;}가 선언의 {@code ;}에서
 *   나뉘었다(앱 변경 #139, docs/chromite/swing-sql-exec-safety.md "문장 접두어")
 * - 2026-11-25 Chromite: 조건이 연 머리 블록(루틴의 {@code AS}/{@code IS})을 {@code BEGIN} 없이 조건({@code END_BLOCK})이 닫은 문장은 본문 없는
 *   루틴(호출 명세)이다. 그 뒤에는 건너뛸 끝 조건({@code SKIP_SUFFIX_TERM})을 쓰지 않고 다음 구분자에서 문장을 끝낸다. Oracle
 *   {@code AS LANGUAGE C … PARAMETERS (n);}의 {@code );}가 선언으로 건너뛰어져 다음 문장과 합쳐졌다. 그 구분자 {@code ;}는
 *   {@code END;}처럼 문장에 남긴다({@link SQLDialect#isDelimiterAfterBlock}인 방언, Oracle은 없으면 PLS-00103). 그 조건은 머리를 연
 *   {@code AS}/{@code IS} 바로 뒤의 낱말일 때만 머리를 닫는다: 선언부의 안쪽 서브프로그램 호출 명세({@code AS PROCEDURE c IS
 *   LANGUAGE C …;})는 바깥 루틴의 끝이 아니다 (docs/chromite/swing-query-commands.md "본문 없는 Oracle 루틴의 문장 나누기")
 * - 2026-11-25 Chromite: 열린 블록이 없을 때 맞은 끝 조건({@code END_BLOCK})도 본문 없는 루틴이다. Oracle
 *   {@code CREATE FUNCTION … AGGREGATE USING t;}는 {@code AS}/{@code IS}가 없어 머리가 열리지 않으므로 위의 길을 타지 않고 {@code ;} 없이
 *   가서 PLS-00103으로 INVALID였다. 이 길에 닿는 방언: 그런 조건을 가진 Oracle(YashanDB, OceanBase Oracle 모드)과 BigQuery. BigQuery의
 *   조건은 {@code IF}가 연 블록을 닫으므로 블록이 늘 열려 있고, 열려 있지 않더라도 건너뛸 끝 조건이 없고 {@code isDelimiterAfterBlock}이
 *   거짓이라 결과가 같다 (docs/chromite/swing-query-commands.md "Oracle 스크립트 나누기 2")
 * - 2026-11-25 Chromite: 조건이 연 머리 블록 안에서 {@link SQLParserActionKind#NESTED_BLOCK_HEADER}가 맞으면(선언부의 안쪽 서브프로그램) 그
 *   안에 머리를 하나 더 연다. 그 서브프로그램의 {@code AS}/{@code IS}가 선언부로 바꾸고, 그 {@code BEGIN}이나 호출 명세가 닫고,
 *   {@code AS}/{@code IS} 전의 {@code ;}는 앞선 선언으로 닫는다. 전에는 안쪽 {@code BEGIN}이 바깥 머리를 닫아 안쪽 {@code END;}에서 문장이
 *   끝났다. 이 길에 닿는 방언: 그 조건을 가진 Oracle(YashanDB, OceanBase Oracle 모드)뿐이다
 *   (docs/chromite/swing-query-commands.md "Oracle 스크립트 나누기 2")
 * - 2026-11-25 Chromite: 조건({@code BEGIN_BLOCK})이 연 블록을 끝 조건({@code END_BLOCK})이 닫으면 그 블록을 열기 전 상태로 돌아간다(그때 내린 머리
 *   블록 포함). Oracle {@code CREATE PACKAGE IF NOT EXISTS p AS …}에서 {@code IF} 조건이 {@code NOT}에 연 블록이 {@code PACKAGE} 머리를 내리고
 *   {@code EXISTS}가 그 블록만 닫아, 명세가 첫 {@code ;}에서 나뉘었다. 이 길에 닿는 것: {@code BEGIN_BLOCK} 블록을 {@code END_BLOCK}이 닫는 경우로,
 *   지금은 Oracle의 {@code IF NOT EXISTS}뿐이다(Altibase의 끝 조건은 루틴 머리를, BigQuery의 것은 {@code IF} 낱말이 연 블록을 닫는다)
 *   (docs/chromite/swing-query-commands.md "Oracle 스크립트 나누기 2")
 * - 2026-11-25 Chromite: 머리 블록 조건({@code BLOCK_HEADER})이 맞을 때 열린 블록이 문장 맨 바깥에서 머리 낱말이 연 머리면, 그 머리를 조건이
 *   여는 머리로 바꾼다. Oracle {@code CREATE PACKAGE BODY p AS}: 방언이 이제 본문의 선언부 머리를 루틴처럼 {@code AS}에서 여는데,
 *   {@code PACKAGE} 낱말이 연 머리가 본문의 {@code BEGIN … END} 뒤에도 남았다. 이 길에 닿는 방언: 그 조건을 가진 Oracle(YashanDB,
 *   OceanBase Oracle 모드)과 Altibase 계열. 그 루틴·트리거에서는 첫 {@code AS}/{@code IS} 앞에 머리 낱말이 오지 않는다
 *   (docs/chromite/swing-query-commands.md "Oracle 스크립트 나누기 3")
 * - 2026-11-25 Chromite: {@code DECLARE}가 연 머리 안에서도 {@link SQLParserActionKind#NESTED_BLOCK_HEADER}가 서브프로그램 머리를 연다.
 *   서브프로그램 머리는 방언의 안쪽 블록 앞붙이({@link SQLDialect#getInnerBlockPrefixes}, Oracle {@code AS}/{@code IS})에서 선언부가 된다
 *   ({@code DECLARE}에는 루틴의 {@code BLOCK_HEADER} 조건이 없다). 전에는 {@code DECLARE} 안의 {@code BEGIN}이 그 앞 낱말이 {@code AS}/{@code IS}일
 *   때만 안쪽 서브프로그램의 것으로 보아, 두 단계로 겹친 서브프로그램이나 선언을 가진 서브프로그램의 {@code BEGIN}이 {@code DECLARE} 머리를 닫고
 *   그 {@code END;}에서 문장이 끝났다. 이 길에 닿는 방언: {@code NESTED_BLOCK_HEADER} 조건을 가진 Oracle(YashanDB, OceanBase Oracle 모드)뿐이다
 *   (docs/chromite/swing-query-commands.md "Oracle 스크립트 나누기 3")
 * - 2026-12-20 Chromite: 블록 토글이 연 본문(코드로 읽는 PostgreSQL {@code $$ … $$}) 안의 토큰은 방언의 블록 규칙에 넣지 않음. 본문은 서버에게
 *   문자열인데, PostgreSQL 방언의 {@code BEGIN ATOMIC} 규칙이 PL/pgSQL 본문의 {@code END}로 본문 블록을 닫았다. 이 길에 닿는 방언: 블록 규칙과
 *   블록 토글을 함께 가진 방언, 지금은 PostgreSQL 계열뿐이다(결함 522, docs/chromite/swing-query-commands.md "PostgreSQL 스크립트 나누기")
 * - 2026-12-27 Chromite: 홀로 있는 CR을 줄바꿈으로 바꾸는 일({@link #fixLineFeeds})에서 문자열, 따옴표 이름, 달러 따옴표 본문, 여러 줄 주석을 뺌.
 *   문장 전체를 바꾸어, 스크립트에 적힌 값과 다른 값이 말없이 저장됐다(앱 변경 858, docs/chromite/model-fixes.md "문자열 안의 홀로 있는 CR")
 * - 2026-12-27 Chromite: 파서의 문장이 아니라 원문을 보내는 길도 그 일을 하도록 {@link #fixLineFeeds(DBPDataSource, String)}를 공개함
 *   (작업 860, docs/chromite/model-fixes.md "원문을 보내는 길의 홀로 있는 CR")
 * - 2026-12-27 Chromite: {@link #extractQueryAtPos}가 커서 줄의 구분자 뒤를, 그 구분자가 문장을 끝낼 때만 문장의 시작으로 봄
 *   ({@link #isInsideStatement}). 방언이 알리면 본문 안의 빈 줄도 시작이 아니다({@link #findStatementAroundBlankLine}). 전에는 본문의
 *   ';' 뒤 조각이 따로 실행됐고, SQLite 트리거의 마지막 END는 COMMIT이었다
 *   (작업 862, docs/chromite/swing-query-commands.md "SQLite 스크립트 나누기")
 * - 2026-12-27 Chromite: 커서가 문장의 첫 글자 바로 앞이면 앞 문장이 바로 그 앞에서 끝나도 그 문장이다({@link #isBeforeStatementText}). 전에는 같은 줄의 구분자
 *   뒤와 명령({@code @include}) 다음 줄에서 앞 문장이어서 {@code delete from t; |select 1}이 DELETE를 실행했고, 다음 문장으로 가기는 같은
 *   문장에 머물렀다
 *   (작업 880, docs/chromite/swing-query-commands.md "한 줄의 여러 문장과 커서")
 * - 2026-12-28 Chromite: 블록 끝 낱말이 {@code END}인데 {@code CASE}가 블록 낱말이 아닌 방언에서, 열린 블록이나 괄호 안의 {@code CASE}도 세어 그
 *   {@code END}가 바깥 블록을 닫지 않음({@link #isCaseEndedLikeBlock}). 전에는 {@code BEGIN … END} 본문이 첫 {@code CASE … END;}에서 끝나고 나머지가 따로
 *   실행됐다. {@code WHEN}이 없는 {@code CASE}는 이름이다. {@code GO}는 끝나지 않은 블록도 끝내고, {@code END} 바로 뒤의
 *   {@code BEGIN}은 새 블록이다(T-SQL). 이 길에 닿는 방언: SQL Server, Sybase, Firebird, Snowflake와 기본 블록 규칙을 쓰는 방언
 *   (작업 963, docs/chromite/swing-query-commands.md "본문의 CASE … END와 문장 나누기")
 * - 2026-12-28 Chromite: 배치 구분자가 있는 방언에서 프로시저·함수·트리거의 정의({@link ModuleDefinitionReader})부터는 배치 구분자나 스크립트 끝만 문장을
 *   끝냄. 본문의 {@code ;}, 빈 줄, {@code END}, {@code @}로 시작하는 줄은 본문의 글이다. {@link #extractQueryAtPos}는 정의 뒤의 어느 자리에서나
 *   그 문장을 돌려준다({@link #findModuleAround}). 서버에게 본문의 끝은 배치의 끝뿐인데 {@code BEGIN}이 없는 본문을 {@code ;}마다 나누어 잘린
 *   프로시저가 저장되고 나머지가 바로 실행됐다. 다른 방언은 이 길에 닿지 않는다
 *   (작업 963, docs/chromite/swing-query-commands.md "SQL Server 프로시저·함수·트리거의 본문")
 * - 2026-12-28 Chromite: 스크립트 끝까지 닫히지 않은 블록도 문장으로 돌려줌. 전에는 {@code BEGIN}·{@code DECLARE}로 시작해 닫히지 않은 글을 뒤의 문장까지
 *   말없이 버렸다. 트랜잭션을 시작하는 {@code BEGIN}({@link #isTransactionStart})은 블록이 아니라 한 문장이다. {@code BEGIN;}만 쓰면 {@code BEGIN}이
 *   빠져 뒤의 {@code ROLLBACK}이 아무것도 되돌리지 못했다. T-SQL과 PL/SQL의 {@code BEGIN;}은 블록이다
 *   (작업 978, docs/chromite/swing-query-commands.md "닫히지 않은 블록과 트랜잭션의 BEGIN")
 * - 2026-12-28 Chromite: {@link #hasModuleDefinition}: 정의가 있는 배치는 스크립트 작업이 묶어 보내면 안 되므로, 정의를 아는 규칙을 한 곳에 둔 채 묻게 함
 *   (작업 970, docs/chromite/swing-database-tasks.md "변수를 선언한 배치")
 * - 2026-12-28 Chromite: {@code END IF}, {@code END LOOP}, {@code END WHILE}, {@code END FOR}, {@code END REPEAT}는 그 낱말을 블록으로 세지 않는
 *   방언에서 바깥 블록을 닫지 않음({@link #endsUncountedStatement}). 전에는 본문이 첫 {@code END IF;}에서 끝나고 나머지가 따로 실행됐다. 열린 블록
 *   안의 {@code DO}는 머리가 아니다(SAP HANA). 전에는 반복문이 있는 본문이 뒤의 문장까지 삼켰다. 루틴 밖의 복합문은
 *   {@link #findCompoundEnd}가 끝까지 읽는다(MariaDB)
 *   (작업 978, docs/chromite/swing-query-commands.md "본문 안의 END IF와 MariaDB의 단독 복합문")
 * - 2026-12-29 Chromite: 블록 낱말이 이름이나 절인 것이 확실하면({@code DROP TABLE IF EXISTS}, 열 이름 {@code loop}, {@code FOR UPDATE},
 *   {@code AS begin}) 블록을 열지 않음({@link #isNoBlockWord}). 전에는 그 문장부터 스크립트 끝까지가 한 문장이 되었다. 확실하지 않으면 전처럼
 *   연다: 본문이 {@code ;}마다 나뉘면 그 문장이 조건 없이 따로 실행된다
 *   (작업 1156, docs/chromite/swing-query-commands.md "이름이나 절인 블록 낱말")
 * - 2027-01-02 Chromite: {@code PACKAGE}는 패키지를 만드는 문장에서만 선언부의 머리임({@link #isPackageDefinition}). 전에는
 *   {@code DROP PACKAGE p;} 뒤의 문장이 모두 그 문장에 붙어 서버가 거절했다
 *   (작업 1472, docs/chromite/swing-query-commands.md "PACKAGE를 쓰는 다른 문장")
 * - 2027-01-02 Chromite: 선언부의 {@code CASE … END}는 머리를 닫지 않음. 전에는 커서나 초깃값에 {@code CASE}가 있는 PL/SQL 블록이 다음 {@code ;}에서
 *   나뉘었다 (작업 1458, docs/chromite/swing-query-commands.md "선언부의 CASE")
 */
public class SQLScriptParser {

    static protected final Log log = Log.getLog(SQLScriptParser.class);

    // CREATE, ALTER or CREATE OR ALTER (Sybase: REPLACE) and the kinds of the modules whose body ends only with the batch
    private static final String KEYWORD_CREATE = "CREATE";
    private static final String KEYWORD_ALTER = "ALTER";
    private static final String KEYWORD_REPLACE = "REPLACE";
    private static final Set<String> BATCH_MODULE_KINDS = Set.of("PROC", "PROCEDURE", "FUNCTION", "TRIGGER");
    // What follows the permission of that name (GRANT CREATE PROCEDURE, CREATE FUNCTION TO ...) where a definition has its name
    private static final Set<String> AFTER_PERMISSION = Set.of(",", "TO", "ON", "FROM", ";");
    // Where a definition may start, before its words are read
    private static final Pattern MODULE_START = Pattern.compile(
        "(?<![\\w@#$])(?:" + KEYWORD_CREATE + "|" + KEYWORD_ALTER + ")(?![\\w@#$])", Pattern.CASE_INSENSITIVE);

    // What the look ahead after BEGIN reads at a delimiter and at the end of the text
    private static final String END_OF_STATEMENT = "";

    private static final String KEYWORD_WHEN = "WHEN";
    // The words a CASE statement may follow. After them a CASE may also be an expression
    private static final Set<String> BEFORE_STATEMENT = Set.of("THEN", "ELSE", "DO", "LOOP");

    // The statements of a procedural language that end with END and the same word
    private static final String KEYWORD_IF = "IF";
    private static final String KEYWORD_FOR = "FOR";
    private static final Set<String> STATEMENTS_WITH_END = Set.of(KEYWORD_IF, "LOOP", "WHILE", KEYWORD_FOR, "REPEAT");
    // A name or an expression follows them, no statement (isNoBlockWord)
    private static final Set<String> SIGNS_BEFORE_OPERAND = Set.of("=", ":=", ",", "(");
    private static final Set<String> WORDS_BEFORE_OPERAND = Set.of(
        "SELECT", "DISTINCT", "FROM", "JOIN", "WHERE", "AND", "OR", "BY", "HAVING", "SET", "INTO");
    private static final Set<String> SIGNS_AFTER_ALIAS = Set.of(",", ")");
    private static final Set<String> AFTER_LAST_ALIAS = Set.of("FROM", "INTO", END_OF_STATEMENT);
    private static final Set<String> STATEMENTS_WITH_ALIAS = Set.of("SELECT", "INSERT", "UPDATE", "DELETE");
    private static final Set<String> AFTER_FOR_OF_LOOP = Set.of("SELECT", "WITH", "VALUES", "(");
    // The header word of a package, and the words before it in the statement that creates one
    private static final String KEYWORD_PACKAGE = "PACKAGE";
    private static final Set<String> WORDS_BEFORE_PACKAGE = Set.of(
        KEYWORD_CREATE, KEYWORD_REPLACE, "EDITIONABLE", "NONEDITIONABLE");
    // The header word of an anonymous block of SAP HANA, and the word before the body of WHILE and FOR
    private static final String KEYWORD_DO = "DO";

    // The text read from a statement's start to find its prefix: a prefix with its leading comments is short
    private static final int STATEMENT_PREFIX_WINDOW = 1024;

    private static final String CLI_ARG_DEBUG_DISABLE_SKIP_TOKEN_EVALUATION = "chromite.debug.sql.disable-skip-token-evaluation";

    private static boolean isPredicateEvaluationEnabled() {
        String property = System.getProperty(CLI_ARG_DEBUG_DISABLE_SKIP_TOKEN_EVALUATION); // Turn off processor settings save.
        return CommonUtils.isEmpty(property);
    }

    /**
     * Parses sql query.
     *
     * @param context        the context
     * @param startPos       the start position
     * @param endPos         the end position
     * @param currentPos     the current position
     * @param scriptMode     the script mode
     * @param keepDelimiters the keep delimiters option
     * @return the sql script element
     */
    @Nullable
    public static SQLScriptElement parseQuery(
        @NotNull final SQLParserContext context,
        final int startPos,
        final int endPos,
        final int currentPos,
        final boolean scriptMode,
        final boolean keepDelimiters
    ) {
        return tryExpandElement(
            parseQueryImpl(
                context, startPos, endPos, currentPos, scriptMode, keepDelimiters, false, false
            ), context
        );
    }

    @Nullable
    public static SQLScriptElement parseQuery(
        @Nullable DBPDataSource dataSource,
        @NotNull SQLDialect dialect,
        @NotNull DBPPreferenceStore preferenceStore,
        @NotNull String sqlScriptContent,
        int cursorPosition
    ) {
        SQLParserContext parserContext = prepareSqlParserContext(dataSource, dialect, preferenceStore, sqlScriptContent);
        return SQLScriptParser.extractQueryAtPos(parserContext, cursorPosition, true);
    }

    @Nullable
    private static SQLScriptElement parseQueryImpl(
        @NotNull final SQLParserContext context,
        final int startPos,
        final int endPos,
        final int currentPos,
        final boolean scriptMode,
        final boolean keepDelimiters,
        boolean forceExtractComments,
        boolean includeBatchDelimiterElements
    ) {
        int length = endPos - startPos;
        IDocument document = context.getDocument();
        if (length <= 0 || length > document.getLength()) {
            return null;
        }
        SQLDialect dialect = context.getDialect();
        SQLTokenPredicateEvaluator predicateEvaluator = new SQLTokenPredicateEvaluator(dialect.getSkipTokenPredicates());
        boolean isPredicateEvaluationEnabled = isPredicateEvaluationEnabled();
        boolean isVariablesTrackingEnabled = dialect.getScriptVariableScope() != null &&
            context.getPreferenceStore().getBoolean(SQLModelPreferences.TRACK_SCRIPT_VARIABLES);
        boolean newTokenCaptured = false;

        // Parse range
        TPRuleBasedScanner ruleScanner = context.getScanner();
        boolean useBlankLines = scriptMode
            ? context.getSyntaxManager().getStatementDelimiterMode().useSmart // respect blank lines in script mode if smart mode is on
            : context.getSyntaxManager().getStatementDelimiterMode().useBlankLine; // respect blank lines always in single query exec if set
        boolean lineFeedIsDelimiter = ArrayUtils.contains(context.getSyntaxManager().getStatementDelimiters(), "\n");
        ruleScanner.setRange(document, startPos, endPos - startPos);
        int statementStart = startPos;
        boolean hasValuableTokens = false;
        ScriptBlockInfo curBlock = null;
        boolean hasBlocks = false;
        int lastTokenLineFeeds = 0;
        boolean hasVariableKeyword = false;
        boolean hasNonCommentToken = false;
        SQLTokenType prevNotEmptyTokenType = SQLTokenType.T_UNKNOWN;
        String firstKeyword = null, lastKeyword = null;
        boolean endClosedCaseBlock = false;
        // The dialect the block words come from: without a connection the context has another one
        boolean caseEndsLikeBlock = isCaseEndedLikeBlock(context.getSyntaxManager().getDialect());
        boolean isTransactSql = context.getSyntaxManager().getDialect().getBatchDelimiters().length > 0;
        boolean beginStartsTransaction = isTransactionStartedByBegin(context.getSyntaxManager().getDialect());
        // Not in a script whose settings turn the batch delimiters off: nothing would end the body
        ModuleDefinitionReader moduleReader = context.getSyntaxManager().getBatchDelimiters().length > 0
            ? new ModuleDefinitionReader() : null;
        boolean inModule = false;
        // In upper case, without comments
        String lastToken = END_OF_STATEMENT;
        // After the statement's prefix, null until it is read
        String firstToken = null;
        // The IF of this statement's IF EXISTS opened no block: the dialect's predicate has none to end (BigQuery)
        boolean isIfWithoutBlock = false;
        // A dialect predicate closed the header block a predicate had opened, with no BEGIN, or ended the statement with no
        // block open: a routine without a body (a call specification, a function implemented by a type). Its rest is not a
        // declaration section, so the next delimiter ends it
        boolean bodilessRoutine = false;
        boolean isCompound = false;
        // Tokens of the statement given to the predicate evaluator
        int capturedTokens = 0;
        // The statement start the prefix end was read for, and the end of that statement's prefix
        int prefixStatementStart = -1;
        int statementPrefixEnd = startPos;
        for (; ; ) {
            TPToken token = ruleScanner.nextToken();
            int tokenOffset = ruleScanner.getTokenOffset();
            int tokenLength = ruleScanner.getTokenLength();
            int tokenEnd = tokenOffset + tokenLength;

            if (tokenEnd > document.getLength()) {
                log.debug("Token location is outside of the document boundaries during query parsing");
                token = TPTokenAbstract.EOF;
                tokenOffset = document.getLength();
                tokenLength = 0;
                tokenEnd = tokenOffset;
            }

            boolean isBatchSeparator = token instanceof SQLBatchDelimiterToken;
            SQLTokenType tokenType = token instanceof TPTokenDefault tpTokenDefault
                ? (SQLTokenType) tpTokenDefault.getData()
                : SQLTokenType.T_OTHER;
            if (tokenOffset < startPos) {
                // This may happen with EOF tokens (bug in jface?)
                return null;
            }

            boolean isControl = false;
            String delimiterText = null;
            try {
                if (tokenType == SQLTokenType.T_BLOCK_BEGIN && beginStartsTransaction
                    && isWord(document, tokenOffset, tokenLength, SQLConstants.BLOCK_BEGIN)) {
                    if (isTransactionStart(ruleScanner, document, tokenEnd, endPos)) {
                        // A statement of its own (#7821): no END closes it
                        tokenType = SQLTokenType.T_KEYWORD;
                    }
                    ruleScanner.setRange(document, tokenEnd, endPos - tokenEnd);
                }
                if (isBatchSeparator && moduleReader != null) {
                    moduleReader.reset();
                    inModule = false;
                } else if (moduleReader != null && !token.isEOF()) {
                    if (!inModule && moduleReader.accept(document, token, tokenOffset, tokenLength)) {
                        inModule = true;
                        curBlock = null;
                        hasValuableTokens = true;
                    }
                    if (inModule) {
                        if (tokenType == SQLTokenType.T_CONTROL) {
                            // A parameter or a line of the body, not a command: its text may open a string or a comment
                            ruleScanner.setRange(document, tokenOffset + 1, endPos - tokenOffset - 1);
                        }
                        continue;
                    }
                }
                // A statement prefix (SQLDialect.getStatementPrefixLength) is not the statement: the dialect's block rules
                // and the first keyword start after it, as for the same statement without the prefix
                boolean inStatementPrefix = false;
                if (tokenLength > 0 && !token.isWhitespace()) {
                    if (prefixStatementStart != statementStart) {
                        prefixStatementStart = statementStart;
                        firstToken = null;
                        int window = Math.min(STATEMENT_PREFIX_WINDOW, document.getLength() - statementStart);
                        statementPrefixEnd = statementStart + (window > 0 ? dialect.getStatementPrefixLength(document.get(statementStart, window)) : 0);
                    }
                    inStatementPrefix = tokenOffset < statementPrefixEnd;
                    boolean isBlockWord = tokenType == SQLTokenType.T_BLOCK_BEGIN || tokenType == SQLTokenType.T_BLOCK_END
                        || tokenType == SQLTokenType.T_BLOCK_HEADER;
                    if (isBlockWord && isAfterDot(document, tokenOffset)) {
                        tokenType = SQLTokenType.T_KEYWORD;
                    } else if ((tokenType == SQLTokenType.T_BLOCK_BEGIN || tokenType == SQLTokenType.T_BLOCK_END) && !isTransactSql
                        && !isWord(document, tokenOffset, tokenLength, SQLConstants.KEYWORD_CASE)
                        && isNoBlockWord(ruleScanner, document, tokenOffset, tokenLength, endPos, firstToken, lastToken)) {
                        isIfWithoutBlock |= isWord(document, tokenOffset, tokenLength, KEYWORD_IF);
                        tokenType = SQLTokenType.T_KEYWORD;
                    } else if (tokenType == SQLTokenType.T_BLOCK_HEADER && isWord(document, tokenOffset, tokenLength, KEYWORD_PACKAGE)
                        && !isPackageDefinition(ruleScanner, document, tokenEnd, endPos, lastToken)) {
                        tokenType = SQLTokenType.T_KEYWORD;
                    }
                    if (tokenType != SQLTokenType.T_COMMENT) {
                        lastToken = document.get(tokenOffset, tokenLength).toUpperCase(Locale.ENGLISH);
                        if (firstToken == null && !inStatementPrefix) {
                            firstToken = lastToken;
                        }
                    }
                }
                // The body of a block toggle (PostgreSQL $$ … $$ read as code) is a string for the server: its words, such as
                // the END of a PL/pgSQL body, are not the statement's and must not meet the dialect's block rules
                if (isPredicateEvaluationEnabled && tokenLength > 0 && !token.isWhitespace() && tokenType != SQLTokenType.T_COMMENT
                    && !inStatementPrefix && !isInToggledBlock(curBlock)) {
                    String tokenText = document.get(tokenOffset, tokenLength);
                    predicateEvaluator.captureToken(new SQLTokenEntry(tokenText, tokenType, false));
                    newTokenCaptured = true;
                    capturedTokens++;
                }

                boolean isDelimiter = (tokenType == SQLTokenType.T_DELIMITER) ||
                    (lineFeedIsDelimiter && token.isWhitespace() && document.get(tokenOffset, tokenLength).contains("\n"));
                if (isDelimiter) {
                    // Save delimiter text
                    delimiterText = document.get(tokenOffset, tokenLength);
                } else if (useBlankLines && token.isWhitespace() && tokenLength > 1) {
                    // Check for blank line delimiter
                    if (lastTokenLineFeeds + countLineFeeds(document, tokenOffset, tokenLength) >= 2) {
                        isDelimiter = true;
                        if (moduleReader != null && moduleReader.isReading()) {
                            // Between the words of a definition it ends nothing
                            isDelimiter = !isModuleDefinition(context, moduleReader.getStart());
                            ruleScanner.setRange(document, tokenEnd, endPos - tokenEnd);
                        }
                    }
                }
                if (isDelimiter) {
                    isIfWithoutBlock = false;
                }
                lastTokenLineFeeds = 0;
                if (curBlock != null && (isBatchSeparator || token.isEOF())) {
                    // The statement is not finished: the server must get it and say so
                    hasValuableTokens = true;
                    if (isBatchSeparator) {
                        // It ends the batch for the server too, whatever is open
                        curBlock = null;
                    }
                }
                if (tokenType == SQLTokenType.T_BLOCK_END && !isTransactSql && curBlock != null && curBlock.beginToken != null
                    && isWord(document, tokenOffset, tokenLength, SQLConstants.BLOCK_END)) {
                    if (endsUncountedStatement(ruleScanner, document, tokenEnd, endPos)) {
                        // The block around the statement goes on
                        tokenType = SQLTokenType.T_KEYWORD;
                    }
                    ruleScanner.setRange(document, tokenEnd, endPos - tokenEnd);
                }
                if (caseEndsLikeBlock && curBlock != null) {
                    if (tokenType == SQLTokenType.T_DELIMITER) {
                        curBlock = leaveCase(curBlock, block -> block.isCaseWithoutWhen || block.isCaseExpression);
                    } else if (tokenType == SQLTokenType.T_BLOCK_END) {
                        curBlock = leaveCase(curBlock, block -> block.isCaseWithoutWhen);
                    } else if (tokenLength == 1 && ")]}".indexOf(document.getChar(tokenOffset)) >= 0) {
                        curBlock = leaveCase(curBlock, block -> true);
                    } else if (curBlock.isCaseWithoutWhen && isWord(document, tokenOffset, tokenLength, KEYWORD_WHEN)) {
                        curBlock.isCaseWithoutWhen = false;
                    } else if (prevNotEmptyTokenType != SQLTokenType.T_BLOCK_END
                        && isWord(document, tokenOffset, tokenLength, SQLConstants.KEYWORD_CASE)
                        && (tokenOffset == 0 || document.getChar(tokenOffset - 1) != '.')) {
                        // Its END would close the block around it. With no block open there is nothing to close
                        boolean isStatement = prevNotEmptyTokenType == SQLTokenType.T_DELIMITER
                            || prevNotEmptyTokenType == SQLTokenType.T_BLOCK_BEGIN
                            || prevNotEmptyTokenType == SQLTokenType.T_COMMENT
                            || (lastKeyword != null && BEFORE_STATEMENT.contains(lastKeyword.toUpperCase(Locale.ENGLISH)));
                        boolean isExpression = curBlock.isCaseExpression || !isStatement;
                        curBlock = new ScriptBlockInfo(curBlock, false);
                        curBlock.beginToken = SQLConstants.KEYWORD_CASE;
                        curBlock.isCaseWithoutWhen = true;
                        curBlock.isCaseExpression = isExpression;
                    }
                }
                if (tokenLength == 1) {
                    // Check for bracket block begin/end
                    char aChar = document.getChar(tokenOffset);
                    if (aChar == '(' || aChar == '{' || aChar == '[') {
                        curBlock = new ScriptBlockInfo(curBlock, false);
                    } else if (aChar == ')' || aChar == '}' || aChar == ']') {
                        if (curBlock != null) {
                            curBlock = curBlock.parent;
                        }
                    }
                }
                if (tokenType == SQLTokenType.T_BLOCK_BEGIN && prevNotEmptyTokenType == SQLTokenType.T_BLOCK_END
                    && !(isTransactSql && isWord(document, tokenOffset, tokenLength, SQLConstants.BLOCK_BEGIN))) {
                    // This is a tricky thing.
                    // In some dialects block end looks like END CASE, END LOOP. It is parsed as
                    // Block end followed by block begin (as CASE and LOOP are block begin tokens)
                    // So let's ignore block begin if previous token was block end and there were no delimiters.
                    // Not a BEGIN of T-SQL: it names no kind of block, and that END was of a CASE (IF @x = CASE ... END BEGIN) or
                    // of a block before it
                    tokenType = SQLTokenType.T_UNKNOWN;
                }
                if (tokenType == SQLTokenType.T_DELIMITER && prevNotEmptyTokenType == SQLTokenType.T_BLOCK_BEGIN) {
                    // A word that opens a block opens none right before a delimiter. A BEGIN that is still a block here does:
                    // T-SQL allows BEGIN; ... END (BEGIN; THROW ...; END), and PL/SQL refuses it
                    if (curBlock != null && !SQLConstants.BLOCK_BEGIN.equalsIgnoreCase(curBlock.beginToken)) {
                        curBlock = curBlock.parent;
                    }
                }
                if (dialect.isStripCommentsBeforeBlocks() && tokenType == SQLTokenType.T_BLOCK_HEADER
                    && prevNotEmptyTokenType == SQLTokenType.T_COMMENT) {
                    statementStart = tokenOffset;
                }
                if (tokenType == SQLTokenType.T_BLOCK_HEADER && curBlock != null
                    && isWord(document, tokenOffset, tokenLength, KEYWORD_DO)) {
                    // WHILE … DO, FOR … DO in a block: no BEGIN of its own follows, which would close a header
                    tokenType = SQLTokenType.T_KEYWORD;
                }
                if (tokenType == SQLTokenType.T_BLOCK_HEADER) {
                    curBlock = new ScriptBlockInfo(curBlock, true);
                    curBlock.beginToken = document.get(tokenOffset, tokenLength);
                    hasBlocks = true;
                } else if (tokenType == SQLTokenType.T_BLOCK_TOGGLE) {
                    String togglePattern;
                    try {
                        togglePattern = document.get(tokenOffset, tokenLength);
                    } catch (BadLocationException e) {
                        log.warn(e);
                        togglePattern = "";
                    }

                    if (curBlock != null && togglePattern.equals(curBlock.togglePattern)) {
                        curBlock = curBlock.parent;
                    } else {
                        curBlock = new ScriptBlockInfo(curBlock, togglePattern);
                        hasBlocks = true;
                    }
                } else if (tokenType == SQLTokenType.T_BLOCK_BEGIN) {
                    // Drop header block if it is followed by a regular block and
                    // that block is not preceded by the prefix e.g 'AS', because in many dialects
                    // there's no direct header block terminators
                    // like 'BEGIN ... END' but 'DECLARE ... BEGIN ... END'.
                    // A CASE there is an expression of a declaration (an initial value, the query of a cursor): the BEGIN is still
                    // to come
                    if (curBlock != null && curBlock.isHeader
                        && !isWord(document, tokenOffset, tokenLength, SQLConstants.KEYWORD_CASE)) {
                        if (curBlock.isPredicateHeaderBlock || !ArrayUtils.containsIgnoreCase(
                            dialect.getInnerBlockPrefixes(),
                            lastKeyword
                        )) {
                            curBlock = curBlock.parent;
                        }
                    }
                    curBlock = new ScriptBlockInfo(curBlock, false);
                    curBlock.beginToken = document.get(tokenOffset, tokenLength);
                    hasBlocks = true;
                } else if (tokenType == SQLTokenType.T_BLOCK_END) {
                    if (curBlock != null) {
                        if (curBlock.togglePattern != null) {
                            log.trace(
                                "SQLScriptParser: blocks structure recognition inconsistency - trying to leave toggled block on non-togging token");
                        } else {
                            // CASE...END is an expression, not a control block. Don't let
                            // its END be treated as a statement-block terminator that
                            // forces appending the trailing delimiter (issue 40779).
                            if (SQLConstants.KEYWORD_CASE.equalsIgnoreCase(curBlock.beginToken)) {
                                endClosedCaseBlock = true;
                            }
                            curBlock = curBlock.parent;
                        }
                    }
                } else if (isDelimiter && curBlock != null) {
                    // Delimiter in some brackets or inside block. Ignore it.
                    if (curBlock.isSubprogramHeading && tokenType == SQLTokenType.T_DELIMITER) {
                        // A nested subprogram's heading ended before any AS / IS: a forward declaration, no body follows.
                        // Not a blank line (smart delimiter mode): the heading may go on after one
                        curBlock = curBlock.parent;
                    }
                    continue;
                } else if (tokenType == SQLTokenType.T_SET_DELIMITER || tokenType == SQLTokenType.T_CONTROL) {
                    isDelimiter = true;
                    // see https://github.com/dbeaver/pro/issues/3935
                    // If there is a statement preceding a command (e.g., @ai, @echo)
                    // and it does not contain any delimiters, then that statement should be extracted.
                    boolean cursorInsideToken = currentPos >= tokenOffset && currentPos <= tokenEnd;
                    if (!hasValuableTokens || cursorInsideToken) {
                        isControl = true;
                    }
                } else if (tokenType == SQLTokenType.T_COMMENT) {
                    lastTokenLineFeeds = tokenLength < 2 ? 0 : countLineFeeds(document, tokenEnd - 2, 2);
                }

                if (tokenLength > 0 && !token.isWhitespace()) {
                    String tokenText = null;
                    if (isVariablesTrackingEnabled) {
                        tokenText = document.get(tokenOffset, tokenLength);
                        if (SQLConstants.KEYWORD_DECLARE.equalsIgnoreCase(tokenText) ||
                            (!hasNonCommentToken && SQLConstants.KEYWORD_SET.equalsIgnoreCase(tokenText))) {
                            hasVariableKeyword = true;
                        }
                    }
                    if (tokenType != SQLTokenType.T_COMMENT) {
                        hasNonCommentToken = true;
                    }
                    switch (inStatementPrefix ? SQLTokenType.T_OTHER : tokenType) {
                        case T_BLOCK_END:
                            if (endClosedCaseBlock) {
                                // Skip lastKeyword overwrite — END here closed a CASE
                                // expression, not a real block, so it must not influence
                                // the block-end-based delimiter retention logic.
                                break;
                            }
                            // fall through
                        case T_BLOCK_BEGIN:
                        case T_BLOCK_TOGGLE:
                        case T_BLOCK_HEADER:
                        case T_KEYWORD:
                        case T_UNKNOWN:
                            lastKeyword = tokenText == null
                                ? document.get(tokenOffset, tokenLength)
                                : tokenText;
                            if (firstKeyword == null) {
                                firstKeyword = lastKeyword;
                            }
                            break;
                    }
                }
                endClosedCaseBlock = false;

                if (isPredicateEvaluationEnabled && !token.isEOF() && newTokenCaptured) {
                    newTokenCaptured = false;
                    SQLParserActionKind actionKind = predicateEvaluator.evaluatePredicates();
                    if (actionKind == SQLParserActionKind.END_BLOCK && isIfWithoutBlock) {
                        actionKind = null;
                        isIfWithoutBlock = false;
                    }
                    if (actionKind == SQLParserActionKind.COMPOUND_STATEMENT && !isDelimiter) {
                        int end = findCompoundEnd(ruleScanner, document, statementStart, endPos, null);
                        // Without an end it goes to the end of the script, as any block
                        curBlock = end < 0 ? new ScriptBlockInfo(null, false) : null;
                        end = end < 0 ? endPos : end;
                        ruleScanner.setRange(document, end, endPos - end);
                        isCompound = true;
                        hasBlocks = true;
                        hasValuableTokens = true;
                        hasVariableKeyword |= isVariablesTrackingEnabled;
                        continue;
                    }
                    if (actionKind == SQLParserActionKind.BEGIN_BLOCK) {
                        ScriptBlockInfo openedOver = curBlock;
                        // header blocks seems optional and we are in the block either way
                        while (curBlock != null && curBlock.isHeader) {
                            curBlock = curBlock.parent;
                        }
                        curBlock = new ScriptBlockInfo(curBlock, false);
                        curBlock.predicateOpenedOver = openedOver;
                        hasBlocks = true;
                    }

                    if (actionKind == SQLParserActionKind.END_BLOCK && curBlock == null) {
                        // Nothing is open to end: a routine whose body-less end comes with no AS / IS before it (Oracle
                        // AGGREGATE USING t;). It is a whole unit as the call specification below is
                        bodilessRoutine = true;
                    } else if (actionKind == SQLParserActionKind.END_BLOCK) {
                        if (!curBlock.isPredicateHeaderBlock) {
                            // A block a BEGIN_BLOCK predicate opened and an END_BLOCK predicate ends was no block (Oracle: the IF
                            // rule's block at CREATE PACKAGE IF NOT EXISTS): back to what was open before it, the header it
                            // dropped included
                            curBlock = curBlock.predicateOpenedOver != null ? curBlock.predicateOpenedOver : curBlock.parent;
                        } else if (capturedTokens - curBlock.headerTokenIndex < predicateEvaluator.getLastMatchedPredicate().getMaxSuffixLength()) {
                            // Only words that follow the AS / IS which opened the header end it. A nested subprogram's call
                            // specification ("AS PROCEDURE c IS LANGUAGE C …;") ends that subprogram's header, not the routine
                            if (!curBlock.isNestedHeader) {
                                bodilessRoutine = true;
                            }
                            curBlock = curBlock.parent;
                        }
                    }

                    if (actionKind == SQLParserActionKind.NESTED_BLOCK_HEADER && curBlock != null && (
                        (curBlock.isPredicateHeaderBlock && !curBlock.isSubprogramHeading) ||
                            (curBlock.isHeader && !curBlock.isPredicateHeaderBlock
                                && SQLConstants.KEYWORD_DECLARE.equalsIgnoreCase(curBlock.beginToken)))) {
                        // A subprogram declared in a routine's declarations or in a DECLARE section gets a header of its own
                        // inside that one: its BEGIN closes that one, so its END does not end the routine or leave the DECLARE
                        // section, whose own BEGIN then comes after any number of nested subprograms
                        curBlock = new ScriptBlockInfo(curBlock, true, true);
                        curBlock.isNestedHeader = true;
                        curBlock.isSubprogramHeading = true;
                    } else if (curBlock != null && curBlock.isSubprogramHeading
                        && ArrayUtils.containsIgnoreCase(dialect.getInnerBlockPrefixes(), document.get(tokenOffset, tokenLength))) {
                        // The nested subprogram's AS / IS (the dialect's inner block prefix, not the routine's BLOCK_HEADER
                        // predicate, which a DECLARE section has none of): its declarations follow, or a call specification that
                        // ends it
                        curBlock.isSubprogramHeading = false;
                        curBlock.headerTokenIndex = capturedTokens;
                    }

                    if (actionKind == SQLParserActionKind.BLOCK_HEADER && curBlock != null && curBlock.isHeader
                        && !curBlock.isPredicateHeaderBlock && curBlock.parent == null) {
                        // A header word opened this header at the statement's top level (Oracle: the PACKAGE of CREATE PACKAGE
                        // BODY p AS). The predicate's AS / IS opens the declaration header of that same unit below, which its
                        // BEGIN or END closes; the word's header would stay open after them
                        curBlock = null;
                    }

                    if (curBlock != null && !token.isEOF()) {
                        // if we are still inside the block, so statement definitely hasn't ended yet
                        // and will not be ended until we leave the block at least
                        continue;
                    }

                    // The suffix skip rules keep a routine's declarations ("v NUMBER;", "PROCEDURE p(x NUMBER);") in it where no
                    // header block holds them; after a call specification they would skip its own end ("PARAMETERS (n);")
                    if (actionKind == SQLParserActionKind.SKIP_SUFFIX_TERM && !bodilessRoutine) {
                        continue;
                    }

                    if (actionKind == SQLParserActionKind.BLOCK_HEADER) {
                        curBlock = new ScriptBlockInfo(curBlock, true, true);
                        curBlock.headerTokenIndex = capturedTokens;
                        hasBlocks = true;
                    }
                }

                boolean cursorInsideToken = currentPos >= tokenOffset && currentPos < tokenEnd;
                if (includeBatchDelimiterElements && isBatchSeparator && !hasValuableTokens) {
                    return new SQLBatchDelimiterElement(
                        context.getDataSource(),
                        document.get(tokenOffset, tokenLength),
                        tokenOffset,
                        tokenLength
                    );
                }
                if (isControl && (
                    ((scriptMode || cursorInsideToken) && !hasValuableTokens)
                        || (token.isEOF() || (isDelimiter && tokenEnd >= currentPos))
                )) {
                    // Control query
                    String controlText = document.get(tokenOffset, tokenLength);
                    String commandId = null;
                    if (token instanceof SQLControlToken) {
                        commandId = ((SQLControlToken) token).getCommandId();
                    }
                    SQLControlCommand command = new SQLControlCommand(
                        context.getDataSource(),
                        context.getSyntaxManager(),
                        controlText.trim(),
                        commandId,
                        tokenOffset,
                        tokenLength,
                        tokenType == SQLTokenType.T_SET_DELIMITER
                    );
                    if (command.isEmptyCommand() || (
                        command.getCommandId() != null &&
                            SQLCommandsRegistry.getInstance().getCommandHandler(command.getCommandId()) != null
                    )) {
                        return command;
                    }
                    // This is not a valid command
                    isControl = false;
                }
                if (hasValuableTokens && (
                    token.isEOF() || (isDelimiter && tokenEnd >= currentPos) || tokenOffset > endPos
                )) {
                    if (tokenOffset > endPos) {
                        tokenOffset = endPos;
                    }
                    if (tokenOffset >= document.getLength()) {
                        // Sometimes (e.g. when comment finishing script text)
                        // last token offset is beyond document range
                        tokenOffset = document.getLength();
                    }
                    assert (tokenOffset >= currentPos);

                    // remove leading spaces
                    while (statementStart < tokenOffset && Character.isWhitespace(document.getChar(statementStart))) {
                        statementStart++;
                    }
                    // remove trailing spaces
/*
                    while (statementStart < tokenOffset && Character.isWhitespace(document.getChar(tokenOffset - 1))) {
                        tokenOffset--;
                        tokenLength++;
                    }
*/
                    if (tokenOffset == statementStart) {
                        // Empty statement
                        if (token.isEOF()) {
                            return null;
                        }
                        statementStart = tokenEnd;
                        continue;
                    }
                    String queryText = document.get(statementStart, tokenOffset - statementStart);
                    queryText = fixLineFeeds(context, queryText);

                    int queryEndPos = tokenOffset;
                    if (isDelimiter && (
                        keepDelimiters ||
                            (hasBlocks && dialect.isDelimiterAfterQuery()) ||
                            (needsDelimiterAfterBlock(firstKeyword, lastKeyword, dialect)) ||
                            // A routine without a body is a whole unit as one ending in END is (Oracle: PLS-00103 without the ";")
                            (bodilessRoutine && dialect.isDelimiterAfterBlock())
                    )) {
                        if (delimiterText != null && delimiterText.equals(SQLConstants.DEFAULT_STATEMENT_DELIMITER)) {
                            // Add delimiter in the end of query. Do this only for semicolon delimiters.
                            // For SQL server add it in the end of query. For Oracle only after END clause
                            // Quite dirty workaround needed for Oracle and SQL Server.
                            // TODO: move this transformation into SQLDialect
                            queryText += delimiterText;
                        }
                    }
                    if (tokenType == SQLTokenType.T_DELIMITER && !(includeBatchDelimiterElements && isBatchSeparator)) {
                        queryEndPos = tokenEnd;
                    }
                    if (curBlock != null) {
                        log.trace("Found leftover blocks in script after parsing");
                    }

                    SQLTokenPredicate lastMatchedPredicate = predicateEvaluator.getLastMatchedPredicate();
                    if (lastMatchedPredicate != null && lastMatchedPredicate.getActionKind() == SQLParserActionKind.CAPTURE_COMMAND) {
                        return new SQLControlCommand(
                            context.getDataSource(),
                            queryText,
                            lastMatchedPredicate.getParameter(),
                            statementStart,
                            queryEndPos - statementStart,
                            predicateEvaluator.obtainPrefixCaptures()
                        );
                    } else {
                        // make script line
                        SQLQuery query = new SQLQuery(
                            context.getDataSource(),
                            queryText,
                            statementStart,
                            queryEndPos - statementStart
                        );
                        query.setEndsWithDelimiter(tokenType == SQLTokenType.T_DELIMITER);
                        query.setHasVariableKeyword(hasVariableKeyword);
                        query.setHasOpenBlock(curBlock != null);
                        query.setCompound(isCompound);
                        return query;
                    }
                }
                if (isDelimiter) {
                    statementStart = tokenEnd;
                    hasVariableKeyword = false;
                    hasNonCommentToken = false;
                    if (isPredicateEvaluationEnabled) {
                        firstKeyword = null;
                        predicateEvaluator.reset();
                        bodilessRoutine = false;
                        isCompound = false;
                        capturedTokens = 0;
                        isControl = false;
                        hasBlocks = false;
                        hasValuableTokens = false;
                    }
                }
                if (token.isEOF()) {
                    return null;
                }
                if (!hasValuableTokens && !token.isWhitespace() && !isControl && !isDelimiter) {
                    if (tokenType == SQLTokenType.T_COMMENT) {
                        hasValuableTokens = dialect.supportsCommentQuery() || forceExtractComments;
                    } else {
                        hasValuableTokens = true;
                    }
                }
            } catch (BadLocationException e) {
                log.warn("Error parsing query", e);
                StringWriter buf = new StringWriter();
                e.printStackTrace(new PrintWriter(buf, true));
                return new SQLQuery(context.getDataSource(), buf.toString());
            } finally {
                if (!token.isWhitespace() && !token.isEOF()) {
                    prevNotEmptyTokenType = tokenType;
                }
            }
        }
    }

    /**
     * Parses sql query.
     *
     * @param dialect          the dialect
     * @param preferenceStore  the preference store
     * @param sqlScriptContent the sql script content
     * @param cursorPosition   the cursor position
     * @return the sql script element
     */
    @Nullable
    public static SQLScriptElement parseQuery(
        @Nullable DBPDataSource dataSource,
        @NotNull SQLDialect dialect,
        @NotNull DBPPreferenceStore preferenceStore,
        @NotNull String sqlScriptContent,
        int cursorPosition,
        boolean forceExtractComments
    ) {
        SQLParserContext parserContext = prepareSqlParserContext(dataSource, dialect, preferenceStore, sqlScriptContent);
        return SQLScriptParser.extractQueryAtPos(parserContext, cursorPosition, forceExtractComments);
    }

    private static boolean needsDelimiterAfterBlock(
        @Nullable String firstKeyword,
        @Nullable String lastKeyword,
        @NotNull SQLDialect dialect
    ) {
        if (dialect.needsDelimiterFor(firstKeyword, lastKeyword)) {
            // SQL Server needs delimiters after MERGE
            return true;
        }
        // FIXME: special workaround for Oracle
        if (!dialect.isDelimiterAfterBlock()) {
            return false;
        }
        if (firstKeyword == null) {
            return false;
        }
        if (!SQLConstants.BLOCK_END.equalsIgnoreCase(lastKeyword)) {
            return false;
        }
        firstKeyword = firstKeyword.toUpperCase(Locale.ENGLISH);

        String[][] blockBoundStrings = dialect.getBlockBoundStrings();
        if (blockBoundStrings != null) {
            for (String[] bb : blockBoundStrings) {
                if (bb[0].equals(firstKeyword)) {
                    return true;
                }
            }
        }
        return ArrayUtils.contains(dialect.getBlockHeaderStrings(), firstKeyword) ||
            ArrayUtils.contains(dialect.getDDLKeywords(), firstKeyword);
    }

    /**
     * Whether CREATE or ALTER at the offset starts the definition of a procedure, a function or a trigger. The scanner of
     * the context is left inside the text.
     */
    private static boolean isModuleDefinition(@NotNull SQLParserContext context, int offset) throws BadLocationException {
        IDocument document = context.getDocument();
        TPRuleBasedScanner scanner = context.getScanner();
        scanner.setRange(document, offset, document.getLength() - offset);
        ModuleDefinitionReader reader = new ModuleDefinitionReader();
        do {
            TPToken token = scanner.nextToken();
            if (token.isEOF() || token instanceof SQLBatchDelimiterToken) {
                return false;
            }
            if (reader.accept(document, token, scanner.getTokenOffset(), scanner.getTokenLength())) {
                return true;
            }
        } while (reader.isReading());
        return false;
    }

    /**
     * Whether a procedure, a function or a trigger is defined between the offsets, which must be of one batch.
     */
    public static boolean hasModuleDefinition(@NotNull SQLParserContext context, int from, int to) {
        IDocument document = context.getDocument();
        IDocumentPartitioner partitioner = document instanceof IDocumentExtension3
            ? ((IDocumentExtension3) document).getDocumentPartitioner(SQLParserPartitions.SQL_PARTITIONING)
            : null;
        Matcher matcher = MODULE_START.matcher(document.get()).region(from, to);
        try {
            while (matcher.find()) {
                if (isDefaultPartition(partitioner, matcher.start()) && isModuleDefinition(context, matcher.start())) {
                    return true;
                }
            }
        } catch (BadLocationException e) {
            throw new IllegalStateException("Range " + from + ".." + to + " is outside of the script", e);
        }
        return false;
    }

    /**
     * The start of the module definition that holds the position: the first one in its batch, as the body goes on to the end
     * of the batch. -1 if there is none before the position, or if the dialect has no batches.
     */
    private static int findModuleAround(
        @NotNull SQLParserContext context,
        @Nullable IDocumentPartitioner partitioner,
        int pos
    ) throws BadLocationException {
        String[] batchDelimiters = context.getSyntaxManager().getBatchDelimiters();
        if (batchDelimiters.length == 0) {
            return -1;
        }
        IDocument document = context.getDocument();
        int batchStart = 0;
        for (int line = document.getLineOfOffset(pos) - 1; line >= 0 && batchStart == 0; line--) {
            IRegion region = document.getLineInformation(line);
            if (isBatchDelimiterLine(context, partitioner, region, batchDelimiters)) {
                batchStart = region.getOffset() + region.getLength();
            }
        }
        Matcher matcher = MODULE_START.matcher(document.get());
        for (int from = batchStart; matcher.find(from) && matcher.start() <= pos; from = matcher.end()) {
            if (isDefaultPartition(partitioner, matcher.start()) && isModuleDefinition(context, matcher.start())) {
                return matcher.start();
            }
        }
        return -1;
    }

    private static boolean isBatchDelimiterLine(
        @NotNull SQLParserContext context,
        @Nullable IDocumentPartitioner partitioner,
        @NotNull IRegion line,
        @NotNull String[] batchDelimiters
    ) throws BadLocationException {
        IDocument document = context.getDocument();
        int end = line.getOffset() + line.getLength();
        int start = line.getOffset();
        while (start < end && Character.isWhitespace(document.getChar(start))) {
            start++;
        }
        for (String delimiter : batchDelimiters) {
            if (start + delimiter.length() <= end && delimiter.equalsIgnoreCase(document.get(start, delimiter.length()))
                && isDefaultPartition(partitioner, start)) {
                TPRuleBasedScanner scanner = context.getScanner();
                scanner.setRange(document, line.getOffset(), document.getLength() - line.getOffset());
                TPToken token = scanner.nextToken();
                while (token.isWhitespace()) {
                    token = scanner.nextToken();
                }
                return token instanceof SQLBatchDelimiterToken;
            }
        }
        return false;
    }

    /**
     * Whether END closes a block in the dialect and CASE, which also ends with END, is not one of its block words
     */
    private static boolean isCaseEndedLikeBlock(@NotNull SQLDialect dialect) {
        boolean blockEnd = false;
        for (String[] bounds : ArrayUtils.safeArray(dialect.getBlockBoundStrings())) {
            if (SQLConstants.KEYWORD_CASE.equalsIgnoreCase(bounds[0])) {
                return false;
            }
            blockEnd |= bounds.length == 2 && SQLConstants.BLOCK_END.equalsIgnoreCase(bounds[1]);
        }
        return blockEnd;
    }

    /**
     * Whether BEGIN alone, or with a word such as WORK, may start a transaction in the dialect. Not in T-SQL (only BEGIN TRAN,
     * for which its dialects have a rule) and PL/SQL, where BEGIN is always a block and BEGIN work; calls a procedure. Asked
     * only where BEGIN is a block word: GaussDB and Kingbase keep the delimiter after a block too, but BEGIN opens none there,
     * as in PostgreSQL
     */
    private static boolean isTransactionStartedByBegin(@NotNull SQLDialect dialect) {
        return dialect.getBatchDelimiters().length == 0 && !dialect.isDelimiterAfterBlock();
    }

    /**
     * Whether the BEGIN before the offset starts a transaction and not a block. The scanner is left after the words read
     */
    private static boolean isTransactionStart(
        @NotNull TPRuleBasedScanner scanner,
        @NotNull IDocument document,
        int offset,
        int endPos
    ) throws BadLocationException {
        scanner.setRange(document, offset, endPos - offset);
        String word = nextWord(scanner, document);
        return switch (word) {
            case END_OF_STATEMENT -> true;
            case "TRANSACTION", "TRAN", "WORK" -> {
                // The rest is the server's to judge, but not a variable, a label or a call of that name in a block
                String next = nextWord(scanner, document);
                yield next.equals(END_OF_STATEMENT) || ":=.(%".indexOf(next.charAt(0)) < 0;
            }
            case "READ" -> Set.of("ONLY", "WRITE").contains(nextWord(scanner, document));
            case "ISOLATION" -> "LEVEL".equals(nextWord(scanner, document));
            case "DEFERRED", "IMMEDIATE", "EXCLUSIVE" -> Set.of("TRANSACTION", END_OF_STATEMENT).contains(nextWord(scanner, document));
            // Also ATOMIC and NOT ATOMIC
            default -> false;
        };
    }

    /**
     * Whether the END before the offset ends a statement (END IF; or END LOOP label;) whose start opened no block, as the
     * dialect has no such block word. Only with a delimiter after it: in Firebird the word may start the next statement
     * (END IF (a = 1) THEN). The scanner is left after the words read
     */
    private static boolean endsUncountedStatement(
        @NotNull TPRuleBasedScanner scanner,
        @NotNull IDocument document,
        int offset,
        int endPos
    ) throws BadLocationException {
        scanner.setRange(document, offset, endPos - offset);
        TPToken token = nextCodeToken(scanner);
        // By the token: without a data source the context's dialect is not the one the words are read by
        if (token instanceof TPTokenDefault defaultToken && defaultToken.getData() == SQLTokenType.T_BLOCK_BEGIN
            || !STATEMENTS_WITH_END.contains(tokenWord(token, scanner, document))) {
            return false;
        }
        return isDelimiterWord(nextWord(scanner, document)) || isDelimiterWord(nextWord(scanner, document));
    }

    // A script with another delimiter has the ';' of a body as a character
    private static boolean isDelimiterWord(@NotNull String word) {
        return word.equals(END_OF_STATEMENT) || word.equals(SQLConstants.DEFAULT_STATEMENT_DELIMITER);
    }

    /**
     * The statements in the text of a block outside of any routine ({@link SQLQuery#isCompound}), each up to the next one, so
     * an IF only with its condition.
     */
    @NotNull
    public static List<TextRange> getCompoundStatements(@NotNull SQLParserContext context) {
        List<TextRange> statements = new ArrayList<>();
        try {
            findCompoundEnd(context.getScanner(), context.getDocument(), 0, context.getDocument().getLength(), statements);
        } catch (BadLocationException e) {
            log.warn("Error reading a block", e);
        }
        return statements;
    }

    private static void addRange(@Nullable List<TextRange> ranges, int start, int end) {
        if (ranges != null && start >= 0) {
            ranges.add(new TextRange(start, end));
        }
    }

    /**
     * The end of a block outside of any routine ({@link SQLParserActionKind#COMPOUND_STATEMENT}) that starts at the offset, after
     * its END and the word that belongs to it; -1 if it has none. Reads where a statement starts, as only there IF and REPEAT
     * are no functions, and BEGIN and END, which MariaDB doesn't reserve, no names. Adds the statements to the list, if given.
     */
    private static int findCompoundEnd(
        @NotNull TPRuleBasedScanner scanner,
        @NotNull IDocument document,
        int start,
        int endPos,
        @Nullable List<TextRange> statements
    ) throws BadLocationException {
        int statementStart = -1;
        // The first words of the open statements; an expression's CASE is an empty one
        Deque<String> open = new ArrayDeque<>();
        boolean atStatement = true;
        String first = "";
        boolean afterName = false;
        // After DECLARE … HANDLER FOR come conditions with commas between them, then a statement
        boolean handler = false;
        boolean inConditions = false;
        boolean conditionRead = false;
        scanner.setRange(document, start, endPos - start);
        while (true) {
            TPToken token = scanner.nextToken();
            if (token.isEOF()) {
                addRange(statements, statementStart, endPos);
                return -1;
            }
            Object type = token instanceof TPTokenDefault defaultToken ? defaultToken.getData() : null;
            int offset = scanner.getTokenOffset();
            int length = scanner.getTokenLength();
            if (token.isWhitespace() || type == SQLTokenType.T_COMMENT || length <= 0) {
                continue;
            }
            char c = document.getChar(offset);
            if (length > 1 && (type == SQLTokenType.T_CONTROL || c == ':')) {
                // A user variable at the start of a line is no command, and the word after a label's colon no parameter
                length = 1;
                scanner.setRange(document, offset + 1, endPos - offset - 1);
            }
            String word = document.get(offset, length).toUpperCase(Locale.ENGLISH);
            if (type == SQLTokenType.T_DELIMITER || word.equals(SQLConstants.DEFAULT_STATEMENT_DELIMITER)) {
                addRange(statements, statementStart, offset);
                statementStart = -1;
                atStatement = true;
                handler = false;
                inConditions = false;
                continue;
            }
            if (inConditions) {
                if (!conditionRead || c == ',') {
                    // NOT FOUND, SQLSTATE [VALUE] '…'; the others are one word
                    conditionRead = c != ',' && !Set.of("NOT", "SQLSTATE", "VALUE").contains(word);
                    continue;
                }
                inConditions = false;
                atStatement = true;
            }
            String inner = open.peek();
            boolean startsHere = atStatement;
            atStatement = false;
            boolean label = afterName && c == ':';
            afterName = false;
            if (startsHere) {
                addRange(statements, statementStart, offset);
                statementStart = offset;
            }
            if (word.equals(SQLConstants.BLOCK_END) && inner != null
                && (startsHere || inner.isEmpty() || inner.equals("REPEAT") && first.equals("UNTIL"))) {
                open.pop();
                int end = offset + length;
                if (!inner.isEmpty() && !inner.equals(SQLConstants.BLOCK_BEGIN) && nextWord(scanner, document).equals(inner)) {
                    end = scanner.getTokenOffset() + scanner.getTokenLength();
                }
                if (open.isEmpty()) {
                    return end;
                }
                scanner.setRange(document, end, endPos - end);
            } else if (startsHere) {
                first = word;
                switch (word) {
                    case "IF", "WHILE", "FOR", SQLConstants.KEYWORD_CASE -> open.push(word);
                    case "LOOP", "REPEAT", SQLConstants.BLOCK_BEGIN -> {
                        open.push(word);
                        atStatement = true;
                    }
                    // Of BEGIN NOT ATOMIC, and the words between the parts of an IF or a CASE
                    case "NOT", "ATOMIC", "ELSE" -> atStatement = true;
                    default -> afterName = true;
                }
            } else if (label) {
                atStatement = true;
            } else if (word.equals(SQLConstants.KEYWORD_CASE)) {
                open.push("");
            } else if (word.equals("THEN") || word.equals("ELSE")) {
                atStatement = inner != null && !inner.isEmpty();
            } else if (word.equals(KEYWORD_DO)) {
                atStatement = inner != null && inner.equals(first);
            } else if (word.equals("HANDLER")) {
                handler = first.equals(SQLConstants.KEYWORD_DECLARE);
            } else if (handler && word.equals("FOR")) {
                handler = false;
                inConditions = true;
                conditionRead = false;
            }
            if (startsHere && (atStatement || word.equals(SQLConstants.BLOCK_END))) {
                // BEGIN, ELSE or END: nothing of its own to run
                statementStart = -1;
            }
        }
    }

    /**
     * The next token in upper case, without spaces and comments; empty at a delimiter and at the end of the text
     */
    @NotNull
    private static String nextWord(@NotNull TPRuleBasedScanner scanner, @NotNull IDocument document) throws BadLocationException {
        return tokenWord(nextCodeToken(scanner), scanner, document);
    }

    // The next token that is no space and no comment
    @NotNull
    private static TPToken nextCodeToken(@NotNull TPRuleBasedScanner scanner) {
        while (true) {
            TPToken token = scanner.nextToken();
            if (token.isEOF() || token instanceof TPTokenDefault defaultToken && defaultToken.getData() == SQLTokenType.T_DELIMITER
                || !token.isWhitespace() && scanner.getTokenLength() > 0
                && !(token instanceof TPTokenDefault commentToken && commentToken.getData() == SQLTokenType.T_COMMENT)) {
                return token;
            }
        }
    }

    // The word of the token just read
    @NotNull
    private static String tokenWord(
        @NotNull TPToken token,
        @NotNull TPRuleBasedScanner scanner,
        @NotNull IDocument document
    ) throws BadLocationException {
        if (token.isEOF() || token instanceof TPTokenDefault defaultToken && defaultToken.getData() == SQLTokenType.T_DELIMITER) {
            return END_OF_STATEMENT;
        }
        return document.get(scanner.getTokenOffset(), scanner.getTokenLength()).toUpperCase(Locale.ENGLISH);
    }

    /**
     * The open block without the innermost CASE words that end here though no END came
     */
    @Nullable
    private static ScriptBlockInfo leaveCase(@NotNull ScriptBlockInfo block, @NotNull Predicate<ScriptBlockInfo> endsHere) {
        ScriptBlockInfo b = block;
        while (b != null && SQLConstants.KEYWORD_CASE.equals(b.beginToken) && endsHere.test(b)) {
            b = b.parent;
        }
        return b;
    }

    /**
     * Whether PACKAGE belongs to the statement that creates one, whose declarations follow. Elsewhere (DROP, ALTER, GRANT,
     * COMMENT, AUDIT, a column of that name) nothing is open. Only the words right before it are read, not the start of the
     * statement: a forgotten delimiter may be between it and the CREATE, and a package split at its delimiters would run in
     * parts.
     *
     * @param lastToken the token before the word in upper case, without comments
     */
    private static boolean isPackageDefinition(
        @NotNull TPRuleBasedScanner scanner,
        @NotNull IDocument document,
        int end,
        int endPos,
        @NotNull String lastToken
    ) throws BadLocationException {
        if (!WORDS_BEFORE_PACKAGE.contains(lastToken)) {
            return false;
        }
        scanner.setRange(document, end, endPos - end);
        // CREATE AUDIT POLICY a ACTIONS CREATE PACKAGE, CREATE PACKAGE BODY
        String next = nextWord(scanner, document);
        if (next.equals("BODY")) {
            next = nextWord(scanner, document);
        }
        boolean isAction = next.equals(END_OF_STATEMENT) || AFTER_PERMISSION.contains(next);
        scanner.setRange(document, end, endPos - end);
        return !isAction;
    }

    /**
     * Whether a block word of the dialect certainly opens or ends no block: it is a name there (a column, an alias) or begins a
     * clause (IF EXISTS, FOR UPDATE). In doubt it is a block word. Then the rest of the script goes to the server with the
     * statement and fails as a whole, while a body split at its delimiters would run without its condition. The start of the
     * statement alone doesn't tell: a forgotten delimiter may be between it and a block.
     *
     * @param firstToken the first token of the statement in upper case, null before it
     * @param lastToken  the token before the word in upper case, without comments
     */
    private static boolean isNoBlockWord(
        @NotNull TPRuleBasedScanner scanner,
        @NotNull IDocument document,
        int offset,
        int length,
        int endPos,
        @Nullable String firstToken,
        @NotNull String lastToken
    ) throws BadLocationException {
        if (SIGNS_BEFORE_OPERAND.contains(lastToken) || WORDS_BEFORE_OPERAND.contains(lastToken)) {
            return true;
        }
        int end = offset + length;
        scanner.setRange(document, end, endPos - end);
        boolean isNoBlock = false;
        if (lastToken.equals("AS")) {
            // a AS begin, or a AS begin FROM t. The AS of a routine has a statement after its BEGIN, and FROM starts one for some
            String next = nextWord(scanner, document);
            isNoBlock = SIGNS_AFTER_ALIAS.contains(next)
                || firstToken != null && STATEMENTS_WITH_ALIAS.contains(firstToken) && AFTER_LAST_ALIAS.contains(next);
        } else if (isWord(document, offset, length, KEYWORD_FOR)) {
            // FOR UPDATE, FOR EACH ROW, FOR SYSTEM_TIME AS OF, SUBSTRING(a FROM 1 FOR 2). A loop is FOR r IN, FOR r AS or, as
            // far as is known, FOR and its query
            String first = nextWord(scanner, document);
            String second = first.isEmpty() ? first : nextWord(scanner, document);
            isNoBlock = !AFTER_FOR_OF_LOOP.contains(first) && !second.equals("IN")
                && (!second.equals("AS") || nextWord(scanner, document).equals("OF"));
        } else if (isWord(document, offset, length, KEYWORD_IF)) {
            String word = nextWord(scanner, document);
            if (word.equals("NOT")) {
                word = nextWord(scanner, document);
            }
            // IF EXISTS (SELECT ...) is a condition
            isNoBlock = word.equals("EXISTS") && !nextWord(scanner, document).equals("(");
        }
        scanner.setRange(document, end, endPos - end);
        return isNoBlock;
    }

    // t.loop. 1..loop is a range
    private static boolean isAfterDot(@NotNull IDocument document, int offset) throws BadLocationException {
        return offset > 0 && document.getChar(offset - 1) == '.' && (offset == 1 || document.getChar(offset - 2) != '.');
    }

    private static boolean isWord(@NotNull IDocument document, int offset, int length, @NotNull String word) throws BadLocationException {
        return length == word.length() && word.equalsIgnoreCase(document.get(offset, length));
    }

    /**
     * Whether the block, or a block it is in, was opened by a block toggle token (a quoted body)
     */
    private static boolean isInToggledBlock(@Nullable ScriptBlockInfo block) {
        for (ScriptBlockInfo b = block; b != null; b = b.parent) {
            if (b.togglePattern != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * {@link SQLUtils#fixLineFeeds} for the code of a statement: a CR that ends a line comment only for the parser must end
     * it for the server too. What the server stores or looks up as written stays: strings, quoted names, quoted bodies
     * (PostgreSQL $$ … $$, also when read as code) and multi-line comments, which no line end closes and which may hold
     * code with strings (MySQL /*!40000 … *&#47;). A place in the text stays where it is: the CR becomes an LF.
     */
    @NotNull
    private static String fixLineFeeds(@NotNull SQLParserContext context, @NotNull String text) {
        if (SQLUtils.fixLineFeeds(text).equals(text)) {
            return text;
        }
        StringBuilder fixed = new StringBuilder(text.length());
        int written = 0;
        String openToggle = null;
        TPRuleBasedScanner scanner = context.getScanner();
        scanner.setRange(new Document(text), 0, text.length());
        for (TPToken token = scanner.nextToken(); !token.isEOF(); token = scanner.nextToken()) {
            int start = scanner.getTokenOffset();
            int end = scanner.getTokenEndOffset();
            Object type = token instanceof TPTokenDefault defaultToken ? defaultToken.getData() : null;
            boolean kept = openToggle != null || type == SQLTokenType.T_STRING || type == SQLTokenType.T_QUOTED
                || token instanceof SQLMultilineCommentToken;
            if (type == SQLTokenType.T_BLOCK_TOGGLE) {
                String toggle = text.substring(start, end);
                if (openToggle == null) {
                    openToggle = toggle;
                } else if (openToggle.equals(toggle)) {
                    openToggle = null;
                }
            }
            if (kept && end > start) {
                // With the first character of the kept token: a CR right before it is not the end of the text
                fixed.append(SQLUtils.fixLineFeeds(text.substring(written, start + 1))).append(text, start + 1, end);
                written = end;
            }
        }
        return fixed.append(SQLUtils.fixLineFeeds(text.substring(written))).toString();
    }

    /**
     * What the parser does to the line ends of its statements, for a text that is sent as it is given: the server then reads
     * the statement that the app's checks and the user read. The sender judges and sends the result.
     */
    @NotNull
    public static String fixLineFeeds(@NotNull DBPDataSource dataSource, @NotNull String sql) {
        // The usual text needs no parser
        return SQLUtils.fixLineFeeds(sql).equals(sql) ? sql : fixLineFeeds(createParserContext(dataSource, sql), sql);
    }

    private static int countLineFeeds(@NotNull final IDocument document, final int offset, final int length) {
        int lfCount = 0;
        try {
            for (int i = offset; i < offset + length; i++) {
                if (document.getChar(i) == '\n') {
                    lfCount++;
                }
            }
        } catch (BadLocationException e) {
            log.error(e);
        }
        return lfCount;
    }

    @Nullable
    public static SQLScriptElement extractQueryAtPos(@NotNull SQLParserContext context, int currentPos, boolean forceExtractComments) {
        return tryExpandElement(extractQueryAtPosImpl(context, currentPos, forceExtractComments), context);
    }

    @Nullable
    private static SQLScriptElement extractQueryAtPosImpl(@NotNull SQLParserContext context, int currentPos, boolean forceExtractComments) {
        IDocument document = context.getDocument();
        if (document.getLength() == 0) {
            return null;
        }
        SQLSyntaxManager syntaxManager = context.getSyntaxManager();
        final int docLength = document.getLength();
        IDocumentPartitioner partitioner = document instanceof IDocumentExtension3
            ? ((IDocumentExtension3) document).getDocumentPartitioner(SQLParserPartitions.SQL_PARTITIONING)
            : null;
        try {
            int module = findModuleAround(context, partitioner, currentPos);
            if (module >= 0) {
                // Wherever the position is in the module, its statement is the one the definition is in
                currentPos = module;
            }
        } catch (BadLocationException e) {
            log.debug(e);
        }
        if (partitioner != null) {
            try {
                int currLineIndex = document.getLineOfOffset(currentPos);
                IRegion currLine = document.getLineInformation(currLineIndex);
                int currLineEnd = currLine.getOffset() + currLine.getLength();
                boolean hasNextLine = currLineIndex + 1 < document.getNumberOfLines();
                boolean inTailComment = SQLParserPartitions.CONTENT_TYPE_SQL_COMMENT.equals(partitioner.getContentType(currentPos));
                if (!inTailComment && currentPos >= currLineEnd &&
                    (!hasNextLine || (hasNextLine && currentPos < document.getLineInformation(currLineIndex + 1).getOffset()))
                ) {
                    inTailComment = SQLParserPartitions.CONTENT_TYPE_SQL_COMMENT.equals(partitioner.getContentType(currLineEnd - 1));
                }
                if (inTailComment) {
                    int observablePosition = currentPos < document.getLength() ? currentPos : currentPos - 1;
                    int letterBeforeComment = skipCommentsBackTillLetter(document, partitioner, observablePosition, currLine.getOffset());
                    if (letterBeforeComment >= currLine.getOffset()) {
                        // if we are in the single-line comment and there are letters before the comment, then extract
                        currentPos = letterBeforeComment;
                    }
                }
            } catch (BadLocationException ex) {
                return null;
            }
            // Move to default partition. We don't want to be in the middle of multi-line comment or string
            while (currentPos < docLength && isMultiCommentPartition(partitioner, currentPos)) {
                currentPos++;
            }
        }
        // Extract part of document between empty lines
        int startPos = 0;
        boolean useBlankLines = syntaxManager.getStatementDelimiterMode().useBlankLine;
        final String[] statementDelimiters = syntaxManager.getStatementDelimiters();
        int lastPos = currentPos >= docLength ? docLength - 1 : currentPos;
        boolean lineFeedIsDelimiter = ArrayUtils.contains(statementDelimiters, "\n");

        try {
            int originalPosLine = document.getLineOfOffset(currentPos);
            int currentLine = originalPosLine;
            if (useBlankLines) {
                if (TextUtils.isEmptyLine(document, currentLine)) {
                    if (currentLine == 0) {
                        return null;
                    }
                    currentLine--;
                    if (TextUtils.isEmptyLine(document, currentLine)) {
                        // Prev line empty too. No chance.
                        return null;
                    }
                }
            }

            if (!lineFeedIsDelimiter) {
                int lineOffset = document.getLineOffset(currentLine);
                int firstLine = currentLine;
                int blockStart = -1;
                while (firstLine > 0) {
                    if (useBlankLines) {
                        if (TextUtils.isEmptyLine(document, firstLine) &&
                            isDefaultPartition(partitioner, document.getLineOffset(firstLine))) {
                            blockStart = findStatementAroundBlankLine(context, document.getLineOffset(firstLine));
                            break;
                        }
                    }
                    if (currentLine == firstLine) {
                        for (String delim : statementDelimiters) {
                            if (Character.isLetterOrDigit(delim.charAt(0))) {
                                // Skip literal delimiters
                                continue;
                            }
                            final int offset = TextUtils.getOffsetOf(document, firstLine, delim);
                            if (offset >= 0) {
                                int delimOffset = document.getLineOffset(firstLine) + offset + delim.length();
                                if (isDefaultPartition(partitioner, delimOffset)) {
                                    if (currentPos > startPos) {
                                        if (docLength > delimOffset) {
                                            boolean hasValuableChars = false;
                                            for (int i = delimOffset; i <= lastPos; i++) {
                                                if (!Character.isWhitespace(document.getChar(i))) {
                                                    hasValuableChars = true;
                                                    break;
                                                }
                                            }
                                            if (hasValuableChars) {
                                                startPos = delimOffset;
                                                break;
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    firstLine--;
                }
                if (blockStart < 0) {
                    blockStart = document.getLineOffset(firstLine);
                }
                if (startPos == 0 || isInsideStatement(context, blockStart, startPos)) {
                    startPos = blockStart;
                }
            }

            /*if (currentLine != originalPosLine) {
                // Move currentPos before last delimiter
                currentPos = lineOffset;
            } else */
            {
                // Move currentPos at line begin
                IRegion region = document.getLineInformation(currentLine);
                if (lineFeedIsDelimiter) {
                    startPos = currentPos = region.getOffset();
                } else if (isBeforeStatementText(document, currentPos, statementDelimiters)) {
                    // The end of a statement counts as inside it, so at the first character of the next one both match.
                    // One character further only the next one does
                    currentPos++;
                } else if (region.getLength() > 0) {
                    int offsetFromLineStart = currentPos - region.getOffset();
                    String lineStr = document.get(region.getOffset(), offsetFromLineStart);
                    for (String delim : statementDelimiters) {
                        int delimIndex = lineStr.lastIndexOf(delim);
                        if (delimIndex != -1) {
                            // There is a delimiter in current line
                            // Move pos before it if there are no valuable chars between delimiter and cursor position
                            boolean hasValuableChars = false;
                            for (int i = region.getOffset() + delimIndex + delim.length(); i < currentPos; i++) {
                                if (!Character.isWhitespace(document.getChar(i))) {
                                    hasValuableChars = true;
                                    break;
                                }
                            }
                            if (!hasValuableChars) {
                                currentPos = region.getOffset() + delimIndex - 1;
                                break;
                            }
                        }
                    }
                }
            }

        } catch (BadLocationException e) {
            log.warn(e);
        }
        return parseQueryImpl(
            context, startPos, document.getLength(), currentPos, false, false, forceExtractComments, false
        );
    }

    /**
     * Whether the position is directly before a character of a statement, not before white space or a delimiter
     */
    private static boolean isBeforeStatementText(@NotNull IDocument document, int pos, @NotNull String[] delimiters) throws BadLocationException {
        if (pos >= document.getLength() || Character.isWhitespace(document.getChar(pos))) {
            return false;
        }
        for (String delimiter : delimiters) {
            // A word (GO) is a delimiter only on a line of its own
            if (!Character.isLetterOrDigit(delimiter.charAt(0)) && pos + delimiter.length() <= document.getLength()
                && document.get(pos, delimiter.length()).equals(delimiter)) {
                return false;
            }
        }
        return true;
    }

    /**
     * The start of the statement that has the blank line inside its body, if the dialect keeps such a statement whole; -1
     * otherwise.
     */
    private static int findStatementAroundBlankLine(@NotNull SQLParserContext context, int blankLinePos) {
        if (!context.getDialect().isStatementKeptAtBlankLines()) {
            return -1;
        }
        return findStatementAround(context, 0, blankLinePos, blankLinePos);
    }

    /**
     * The start of the statement that begins before and ends after the range; -1 if there is none, or if a block or a
     * bracket of it has no end.
     */
    private static int findStatementAround(@NotNull SQLParserContext context, int startPos, int rangeStart, int rangeEnd) {
        SQLScriptElement element = parseQueryImpl(
            context, startPos, context.getDocument().getLength(), rangeStart, false, false, false, false);
        return element != null && !(element instanceof SQLQuery query && query.hasOpenBlock())
            && element.getOffset() < rangeStart && element.getOffset() + element.getLength() > rangeEnd ? element.getOffset() : -1;
    }

    /**
     * Whether the delimiter that ends at the offset ends no statement: it is in the body of a routine or trigger, a string,
     * a comment or brackets. The text after it is a part of that statement, not a statement of its own.
     */
    private static boolean isInsideStatement(@NotNull SQLParserContext context, int startPos, int delimiterEnd) {
        return findStatementAround(context, startPos, delimiterEnd - 1, delimiterEnd) >= 0;
    }

    private static boolean isDefaultPartition(@Nullable IDocumentPartitioner partitioner, int currentPos) {
        return partitioner == null || IDocument.DEFAULT_CONTENT_TYPE.equals(partitioner.getContentType(currentPos));
    }

    private static boolean isMultiCommentPartition(@Nullable IDocumentPartitioner partitioner, int currentPos) {
        return partitioner != null && SQLParserPartitions.CONTENT_TYPE_SQL_MULTILINE_COMMENT.equals(partitioner.getContentType(currentPos));
    }

    @Nullable
    public static SQLScriptElement extractNextQuery(@NotNull SQLParserContext context, int offset, boolean next) {
        SQLScriptElement curElement = extractQueryAtPos(context, offset, false);
        return tryExpandElement(extractNextQueryImpl(context, curElement, next), context);
    }

    @Nullable
    public static SQLScriptElement extractNextQuery(
        @NotNull SQLParserContext context,
        @Nullable SQLScriptElement curElement,
        boolean next
    ) {
        return tryExpandElement(extractNextQueryImpl(context, curElement, next), context);
    }

    @Nullable
    private static SQLScriptElement extractNextQueryImpl(
        @NotNull SQLParserContext context,
        @Nullable SQLScriptElement curElement,
        boolean next
    ) {
        if (curElement == null) {
            return null;
        }

        IDocument document = context.getDocument();
        IDocumentPartitioner partitioner = document instanceof IDocumentExtension3
            ? ((IDocumentExtension3) document).getDocumentPartitioner(SQLParserPartitions.SQL_PARTITIONING)
            : null;
        try {
            int docLength = document.getLength();
            int curPos;
            if (next) {
                final String[] statementDelimiters = context.getSyntaxManager().getStatementDelimiters();
                curPos = curElement.getOffset() + curElement.getLength();
                while (curPos < docLength) {
                    if (partitioner != null) {
                        ITypedRegion region = partitioner.getPartition(curPos);
                        switch (region.getType()) {
                            case SQLParserPartitions.CONTENT_TYPE_SQL_COMMENT:
                            case SQLParserPartitions.CONTENT_TYPE_SQL_MULTILINE_COMMENT: {
                                curPos = region.getOffset() + region.getLength();
                                continue;
                            }
                        }
                    }
                    char c = document.getChar(curPos);
                    if (!Character.isWhitespace(c)) {
                        boolean isDelimiter = false;
                        for (String delim : statementDelimiters) {
                            if (delim.indexOf(c) != -1) {
                                isDelimiter = true;
                            }
                        }
                        if (!isDelimiter) {
                            break;
                        }
                    }
                    curPos++;
                }
            } else {
                curPos = curElement.getOffset() - 1;
                curPos = skipCommentsBackTillLetter(document, partitioner, curPos, 0);
            }
            if (curPos <= 0 || curPos >= docLength) {
                return null;
            }
            return extractQueryAtPosImpl(context, curPos, false);
        } catch (BadLocationException e) {
            log.warn(e);
            return null;
        }
    }

    private static int skipCommentsBackTillLetter(
        @NotNull IDocument document,
        @Nullable IDocumentPartitioner partitioner,
        int pos,
        int limit
    ) throws BadLocationException {
        int curPos = pos;
        while (curPos >= limit) {
            if (partitioner != null) {
                ITypedRegion region = partitioner.getPartition(curPos);
                switch (region.getType()) {
                    case SQLParserPartitions.CONTENT_TYPE_SQL_COMMENT:
                    case SQLParserPartitions.CONTENT_TYPE_SQL_MULTILINE_COMMENT: {
                        curPos = region.getOffset() - 1;
                        continue;
                    }
                }
            }
            char c = document.getChar(curPos);
            if (Character.isLetter(c)) {
                return curPos;
            }
            curPos--;
        }
        return -1;
    }

    @Nullable
    public static SQLScriptElement extractActiveQuery(@NotNull SQLParserContext context, int selOffset, int selLength) {
        return extractActiveQuery(context, new IRegion[] {new Region(selOffset, selLength)});
    }

    @Nullable
    public static SQLScriptElement extractActiveQuery(@NotNull SQLParserContext context, @NotNull IRegion[] regions) {
        String selText = null;

        try {
            final StringJoiner text = new StringJoiner(CommonUtils.getLineSeparator());
            for (IRegion region : regions) {
                if (region.getOffset() >= 0 && region.getLength() > 0) {
                    text.add(context.getDocument().get(region.getOffset(), region.getLength()));
                }
            }
            if (text.length() > 0) {
                selText = text.toString();
            }
        } catch (BadLocationException e) {
            log.debug(e);
        }

        if (selText != null && context.getPreferenceStore().getBoolean(ModelPreferences.QUERY_REMOVE_TRAILING_DELIMITER)) {
            SQLSyntaxManager syntaxManager = context.getSyntaxManager();
            selText = SQLUtils.trimQueryStatement(syntaxManager, selText, !syntaxManager.getDialect().isDelimiterAfterQuery());
        }

        final IRegion region = regions[0];
        final SQLScriptElement element;
        if (!CommonUtils.isEmpty(selText)) {
            SQLScriptElement parsedElement = SQLScriptParser.parseQuery(
                context,
                region.getOffset(), region.getOffset() + region.getLength(), region.getOffset(), false, false
            );
            if (parsedElement instanceof SQLControlCommand) {
                // This is a command
                element = parsedElement;
            } else {
                // Use selected query as is
                selText = fixLineFeeds(context, selText);
                element = new SQLQuery(context.getDataSource(), selText, region.getOffset(), region.getLength());
            }
        } else if (region.getOffset() >= 0) {
            element = extractQueryAtPos(context, region.getOffset(), false);
        } else {
            element = null;
        }

        // Check query do not ends with delimiter
        // (this may occur if user selected statement including delimiter)
        if (element == null || CommonUtils.isEmpty(element.getText())) {
            return null;
        }
        if (element instanceof SQLQuery) {
            SQLQuery query = (SQLQuery) element;
            query.setParameters(parseParametersAndVariables(context, query.getText()));
        }
        return element;
    }

    @Nullable
    public static List<SQLQueryParameter> parseParametersAndVariables(
        @NotNull SQLParserContext context,
        @NotNull String selectedQueryText
    ) {
        SQLParserContext ctx = new SQLParserContext(
            context.getDataSource(),
            context.getSyntaxManager(),
            context.getRuleManager(),
            new Document(selectedQueryText)
        );
        return parseParametersAndVariables(ctx, 0, selectedQueryText.length());
    }

    @Nullable
    public static List<SQLQueryParameter> parseParametersAndVariables(@NotNull SQLParserContext context, int queryOffset, int queryLength) {
        SQLQueryParameterParser parser = DBUtils.getAdapter(SQLQueryParameterParser.class, context.getDataSource());
        return parser == null ? new DefaultSQLQueryParameterParser(context, queryOffset, queryLength).parseParametersAndVariables() :
            parser.parseParametersAndVariables(context, queryOffset, queryLength);
    }

    @NotNull
    public static List<SQLScriptElement> extractScriptQueries(
        @NotNull SQLParserContext parserContext,
        int startOffset,
        int length,
        boolean scriptMode,
        boolean keepDelimiters,
        boolean parseParameters
    ) {
        return extractScriptQueries(
            parserContext,
            startOffset,
            length,
            scriptMode,
            keepDelimiters,
            parseParameters,
            false
        );
    }

    @NotNull
    public static List<SQLScriptElement> extractScriptQueries(
        @NotNull SQLParserContext parserContext,
        int startOffset,
        int length,
        boolean scriptMode,
        boolean keepDelimiters,
        boolean parseParameters,
        boolean includeBatchDelimiterElements
    ) {
        // LinkedList is crucial to prevent copy on expand and for many-to-one replacements efficiency
        List<SQLScriptElement> queryList = new LinkedList<>();

        IDocument document = parserContext.getDocument();
        if (document.getLength() == 0) {
            return queryList;
        }

        parserContext.startScriptEvaluation();
        try {
            for (int queryOffset = startOffset; ; ) {
                SQLScriptElement query = parseQueryImpl(
                    parserContext,
                    queryOffset,
                    startOffset + length,
                    queryOffset,
                    scriptMode,
                    keepDelimiters,
                    false,
                    includeBatchDelimiterElements
                );
                if (query == null) {
                    break;
                }
                queryList.add(query);
                queryOffset = query.getOffset() + query.getLength();
            }
        } finally {
            parserContext.endScriptEvaluation();
        }

        if (parserContext.getSyntaxManager().getStatementDelimiterMode().useSmart) {
            expandQueries(parserContext, queryList);
        }

        if (parseParameters) {
            // Parse parameters
            for (SQLScriptElement element : queryList) {
                if (element instanceof SQLQuery query) {
                    query.setParameters(parseParametersAndVariables(parserContext, query.getOffset(), query.getLength()));
                }
            }
        }
        return queryList;
    }

    private static void expandQueries(@NotNull SQLParserContext parserContext, @NotNull List<SQLScriptElement> queryList) {
        var continuationDetector = new ScriptElementContinuationDetector(parserContext);
        var it = queryList.listIterator();
        while (it.hasNext()) {
            SQLScriptElement firstElement = it.next();
            if (firstElement instanceof SQLQuery queryStart && !Boolean.TRUE.equals(queryStart.isEndsWithDelimiter()) && it.hasNext()) {
                SQLQuery prevElement = queryStart;
                SQLScriptElement currElement = it.next();
                boolean captureCurrElement;
                while ((captureCurrElement = (
                    currElement instanceof SQLQuery queryElement && !continuationDetector.elementStartsProperly(queryElement) &&
                        !Boolean.TRUE.equals(prevElement.isEndsWithDelimiter())
                )) && it.hasNext()) {
                    it.remove(); // remove currElement while it is a continuation of the query started at the firstElement
                    prevElement = (SQLQuery) currElement;
                    currElement = it.next();
                }
                SQLQuery lastElement = captureCurrElement ? (SQLQuery) currElement : prevElement;
                if (lastElement != firstElement) {
                    if (captureCurrElement) {
                        it.remove();
                    }
                    SQLScriptElement prev = it.previous();
                    if (!captureCurrElement) {
                        // first previous() call returns currElement again, if we didn't remove it yet
                        assert prev == currElement;
                        prev = it.previous();
                    }
                    assert prev == firstElement;
                    // replace the original query head element with extended element
                    it.remove();
                    it.add(continuationDetector.prepareExtendedSQLScriptElement(queryStart, lastElement));
                } else {
                    // if there is nothing to capture, return the currElement back
                    // because it apparently is a head of the next query to handle on the next iteration
                    it.previous();
                }
            }
        }
    }

    @NotNull
    public static List<SQLScriptElement> parseScript(@NotNull DBPDataSource dataSource, @NotNull String sqlScriptContent) {
        return SQLScriptParser.extractScriptQueries(
            createParserContext(dataSource, sqlScriptContent), 0, sqlScriptContent.length(), true, false, true);
    }

    @NotNull
    private static SQLParserContext createParserContext(@NotNull DBPDataSource dataSource, @NotNull String sqlScriptContent) {
        SQLSyntaxManager syntaxManager = new SQLSyntaxManager();
        syntaxManager.init(dataSource.getSQLDialect(), dataSource.getContainer().getPreferenceStore());
        SQLRuleManager ruleManager = new SQLRuleManager(syntaxManager);
        ruleManager.loadRules(dataSource, false);

        Document sqlDocument = new Document(sqlScriptContent);

        return new SQLParserContext(dataSource, syntaxManager, ruleManager, sqlDocument);
    }

    @NotNull
    public static List<SQLScriptElement> parseScript(
        @Nullable DBPDataSource dataSource,
        @NotNull SQLDialect dialect,
        @NotNull DBPPreferenceStore preferenceStore,
        @NotNull String sqlScriptContent
    ) {
        return parseScript(dataSource, dialect, preferenceStore, sqlScriptContent, false);
    }

    @NotNull
    public static List<SQLScriptElement> parseScript(
        @Nullable DBPDataSource dataSource,
        @NotNull SQLDialect dialect,
        @NotNull DBPPreferenceStore preferenceStore,
        @NotNull String sqlScriptContent,
        boolean includeBatchDelimiterElements
    ) {
        SQLParserContext parserContext = prepareSqlParserContext(dataSource, dialect, preferenceStore, sqlScriptContent);
        return SQLScriptParser.extractScriptQueries(
            parserContext,
            0,
            sqlScriptContent.length(),
            true,
            false,
            true,
            includeBatchDelimiterElements
        );
    }

    @NotNull
    public static SQLParserContext prepareSqlParserContext(
        @Nullable DBPDataSource dataSource,
        @NotNull SQLDialect dialect,
        @NotNull DBPPreferenceStore preferenceStore,
        @NotNull String sqlScriptContent
    ) {
        SQLSyntaxManager syntaxManager = new SQLSyntaxManager();
        syntaxManager.init(dialect, preferenceStore);
        SQLRuleManager ruleManager = new SQLRuleManager(syntaxManager);
        ruleManager.loadRules();

        Document sqlDocument = new Document(sqlScriptContent);

        FastPartitioner partitioner = new FastPartitioner(
            new SQLPartitionScanner(dataSource, dialect, ruleManager),
            SQLParserPartitions.SQL_CONTENT_TYPES
        );
        partitioner.connect(sqlDocument);

        sqlDocument.setDocumentPartitioner(SQLParserPartitions.SQL_PARTITIONING, partitioner);

        SQLParserContext parserContext = new SQLParserContext(dataSource, syntaxManager, ruleManager, sqlDocument);
        parserContext.setPreferenceStore(preferenceStore);
        return parserContext;
    }

    /**
     * A part of a text
     */
    public record TextRange(int start, int end) {
    }

    private static class ScriptBlockInfo {
        @Nullable
        final ScriptBlockInfo parent;
        @Nullable
        final String togglePattern;
        boolean isHeader; // block started by DECLARE, FUNCTION, etc
        boolean isPredicateHeaderBlock;
        // Of a predicate header block: the statement's captured token count at the token that opened it
        int headerTokenIndex;
        // Of a nested subprogram's header (NESTED_BLOCK_HEADER): it is inside the routine's declarations, and it is still the
        // subprogram's heading, before its AS / IS
        boolean isNestedHeader;
        boolean isSubprogramHeading;
        // Of a block a BEGIN_BLOCK predicate opened: the block that was open then, before the header blocks it dropped
        @Nullable
        ScriptBlockInfo predicateOpenedOver;
        // The word that opened a block begin token's block (BEGIN, CASE, LOOP) or a header word's header (DECLARE, PACKAGE)
        @Nullable
        String beginToken;
        // Of a CASE that is no block word of the dialect (isCaseEndedLikeBlock). No WHEN came after it yet: maybe a name (an
        // alias, a label), which nothing ends
        boolean isCaseWithoutWhen;
        // An expression, which holds no delimiter, and not the CASE statement of a procedural language
        boolean isCaseExpression;

        ScriptBlockInfo(@Nullable ScriptBlockInfo parent, boolean isHeader) {
            this.parent = parent;
            this.togglePattern = null;
            this.isHeader = isHeader;
        }

        ScriptBlockInfo(@Nullable ScriptBlockInfo parent, boolean isHeader, boolean isPredicateHeaderBlock) {
            this(parent, isHeader);
            this.isPredicateHeaderBlock = isPredicateHeaderBlock;
        }

        ScriptBlockInfo(@Nullable ScriptBlockInfo parent, @NotNull String togglePattern) {
            this.parent = parent;
            this.togglePattern = togglePattern;
        }
    }

    @Nullable
    private static SQLScriptElement tryExpandElement(@Nullable SQLScriptElement element, @NotNull SQLParserContext context) {
        if (element instanceof SQLQuery queryElement && context.getSyntaxManager().getStatementDelimiterMode().useSmart) {
            var continuationDetector = new ScriptElementContinuationDetector(context);
            SQLScriptElement extendedElement = continuationDetector.tryPrepareExtendedElement(queryElement);
            if (extendedElement != null) {
                return extendedElement;
            }
        }
        return element;
    }

    /**
     * Reads the words of a script for the definition of a procedure, a function or a trigger in a dialect with batch
     * delimiters. It is found by its words, not at the start of a statement: the statement before it may have no delimiter.
     */
    private static final class ModuleDefinitionReader {
        private enum State { NONE, CREATE, CREATE_OR, BEFORE_KIND, KIND }

        private State state = State.NONE;
        private int start = -1;

        /**
         * @return whether the token is the name of the module, so that a definition is read
         */
        boolean accept(@NotNull IDocument document, @NotNull TPToken token, int offset, int length) throws BadLocationException {
            if (length == 0 || token.isWhitespace()) {
                return false;
            }
            Object type = token instanceof TPTokenDefault defaultToken ? defaultToken.getData() : null;
            if (type == SQLTokenType.T_COMMENT) {
                return false;
            }
            if (type == SQLTokenType.T_CONTROL) {
                state = State.NONE;
                return false;
            }
            if (state == State.NONE && length != KEYWORD_CREATE.length() && length != KEYWORD_ALTER.length()) {
                return false;
            }
            String word = document.get(offset, length).toUpperCase(Locale.ENGLISH);
            if (state == State.KIND) {
                state = State.NONE;
                return !AFTER_PERMISSION.contains(word);
            }
            if (KEYWORD_CREATE.equals(word)) {
                state = State.CREATE;
                start = offset;
            } else if (KEYWORD_ALTER.equals(word)) {
                if (state != State.CREATE_OR) {
                    start = offset;
                }
                state = State.BEFORE_KIND;
            } else if (state == State.CREATE_OR && KEYWORD_REPLACE.equals(word)) {
                state = State.BEFORE_KIND;
            } else if (state == State.CREATE && SQLConstants.KEYWORD_OR.equals(word)) {
                state = State.CREATE_OR;
            } else if ((state == State.CREATE || state == State.BEFORE_KIND) && BATCH_MODULE_KINDS.contains(word)) {
                state = State.KIND;
            } else {
                state = State.NONE;
            }
            return false;
        }

        /**
         * A batch ends: no definition goes on after it
         */
        void reset() {
            state = State.NONE;
        }

        /**
         * Whether the last word may be a part of a definition that goes on
         */
        boolean isReading() {
            return state != State.NONE;
        }

        /**
         * Where the CREATE or ALTER of the last definition starts
         */
        int getStart() {
            return start;
        }
    }

    /**
     * Whether a blank line before the text ends a statement in the smart mode: the text begins with a word that starts one
     */
    public static boolean isStatementStart(@NotNull SQLParserContext context, @NotNull String text) {
        return new ScriptElementContinuationDetector(context).startsStatement(text);
    }

    private static class ScriptElementContinuationDetector {
        private static final Set<Integer> statementStartTokenIds = LSMInspections.prepareOffquerySyntaxInspection().predictedTokenIds();

        private static final Map<SQLDialect, Set<String>> statementStartKeywordsByDialect
            = Collections.synchronizedMap(new WeakHashMap<>());

        private final Set<String> statementStartKeywords;

        private final SQLParserContext context;
        private final LSMAnalyzerParameters analyzerParameters;

        public ScriptElementContinuationDetector(@NotNull SQLParserContext context) {
            this.context = context;
            this.statementStartKeywords = getStatementStartKeywords(this.context);
            this.analyzerParameters = LSMAnalyzerParameters.forDialect(this.context.getDialect(), this.context.getSyntaxManager());
        }

        @NotNull
        private static Set<String> getStatementStartKeywords(@NotNull SQLParserContext context) {
            return statementStartKeywordsByDialect.computeIfAbsent(context.getDialect(), d -> prepareStatementStartKeywordsSet(context));
        }

        @NotNull
        private static Set<String> prepareStatementStartKeywordsSet(@NotNull SQLParserContext context) {
            SQLDialect dialect = context.getDialect();
            Set<String> statementStartKeywords = new HashSet<>();

            if (dialect.getBlockHeaderStrings() != null) {
                Arrays.stream(dialect.getBlockHeaderStrings()).map(String::toUpperCase).forEach(statementStartKeywords::add);
            }
            String[][] blockBoundStrings = dialect.getBlockBoundStrings();
            if (blockBoundStrings != null) {
                for (String[] block : blockBoundStrings) {
                    statementStartKeywords.add(block[0]);
                }
            }
            if (dialect.getTransactionCommitKeywords() != null) {
                Arrays.stream(dialect.getTransactionCommitKeywords()).map(String::toUpperCase).forEach(statementStartKeywords::add);
            }
            if (dialect.getTransactionRollbackKeywords() != null) {
                Arrays.stream(dialect.getTransactionRollbackKeywords()).map(String::toUpperCase).forEach(statementStartKeywords::add);
            }
            if (dialect instanceof AbstractSQLDialect abstractSQLDialect) {
                Arrays.stream(abstractSQLDialect.getNonTransactionKeywords()).map(String::toUpperCase).forEach(statementStartKeywords::add);
            }
            Arrays.stream(dialect.getExecuteKeywords()).map(String::toUpperCase).forEach(statementStartKeywords::add);
            String commandPrefix = context.getSyntaxManager().getControlCommandPrefix();
            String multilineCommandPrefix = commandPrefix.repeat(2);
            for (SQLCommandHandlerDescriptor controlCommand : SQLCommandsRegistry.getInstance().getCommandHandlers()) {
                statementStartKeywords.add(commandPrefix + controlCommand.getId().toUpperCase());
                statementStartKeywords.add(multilineCommandPrefix + controlCommand.getId().toUpperCase());
            }
            Arrays.stream(dialect.getQueryKeywords()).map(String::toUpperCase).forEach(statementStartKeywords::add);
            Arrays.stream(dialect.getDMLKeywords()).map(String::toUpperCase).forEach(statementStartKeywords::add);
            Arrays.stream(dialect.getDDLKeywords()).map(String::toUpperCase).forEach(statementStartKeywords::add);

            return statementStartKeywords;
        }

        private boolean elementStartsProperly(@NotNull SQLScriptElement element) {
            return startsStatement(element.getOriginalText());
        }

        private boolean startsStatement(@NotNull String text) {
            SQLStandardLexer lexer = SQLStandardAnalyzer.createLexer(
                STMSource.fromString(text),
                this.analyzerParameters
            );
            Token token = lexer.nextToken();
            while (token != null && token.getType() != -1 && token.getChannel() != Token.DEFAULT_CHANNEL) {
                token = lexer.nextToken();
            }
            return token != null && (
                statementStartTokenIds.contains(token.getType()) || statementStartKeywords.contains(token.getText().toUpperCase())
            );
        }

        @NotNull
        private SQLQuery findSmartStatementBegginning(@NotNull SQLQuery element) {
            SQLQuery lastElement = element;
            SQLScriptElement prevElement = extractNextQueryImpl(this.context, element, false);
            boolean takePrev = true;
            while (
                prevElement instanceof SQLQuery prevQueryFragment &&
                    (takePrev = (
                        !Boolean.TRUE.equals(prevQueryFragment.isEndsWithDelimiter()) ||
                            prevElement.getOffset() + prevElement.getLength() >= lastElement.getOffset() + lastElement.getLength()
                    )) && !elementStartsProperly(prevElement) && prevElement.getOffset() < lastElement.getOffset()
            ) {
                lastElement = prevQueryFragment;
                prevElement = extractNextQueryImpl(this.context, lastElement, false);
            }
            SQLQuery boundaryElement = prevElement instanceof SQLQuery prevQueryElement && takePrev ? prevQueryElement : lastElement;
            return boundaryElement;
        }

        @NotNull
        private SQLQuery findSmartStatementEnding(@NotNull SQLQuery element) {
            SQLQuery lastElement = element;
            SQLScriptElement nextElement = extractNextQueryImpl(this.context, element, true);
            while (nextElement instanceof SQLQuery nextQueryFragment &&
                !Boolean.TRUE.equals(lastElement.isEndsWithDelimiter()) &&
                !elementStartsProperly(nextElement) &&
                nextElement.getOffset() > lastElement.getOffset()
            ) {
                lastElement = nextQueryFragment;
                nextElement = extractNextQueryImpl(this.context, lastElement, true);
            }
            return lastElement;
        }

        @Nullable
        public SQLScriptElement tryPrepareExtendedElement(@NotNull SQLQuery element) {
            SQLQuery headElement = this.elementStartsProperly(element) ? element : this.findSmartStatementBegginning(element);
            SQLQuery extendedHead = headElement == element ? element : this.prepareExtendedSQLScriptElement(headElement, element);
            SQLQuery tailElement = this.findSmartStatementEnding(extendedHead);
            return prepareExtendedSQLScriptElement(extendedHead, tailElement);
        }

        @NotNull
        public SQLQuery prepareExtendedSQLScriptElement(
            @NotNull SQLQuery headElement,
            @NotNull SQLQuery tailElement
        ) {
            try {
                int start = headElement.getOffset();
                int headEnd = headElement.getOffset() + headElement.getLength();
                int tailEnd = tailElement.getOffset() + tailElement.getLength();
                int realEnd;
                int extractionEnd;
                if (headEnd > tailEnd) {
                    realEnd = headEnd;
                    extractionEnd = headElement.getOffset() + headElement.getOriginalText().length();
                } else {
                    realEnd = tailEnd;
                    extractionEnd = tailElement.getOffset() + tailElement.getOriginalText().length();
                }
                String text = this.context.getDocument().get(start, extractionEnd - start);
                SQLQuery query = new SQLQuery(this.context.getDataSource(), text, start, realEnd - start);
                query.setEndsWithDelimiter(tailElement.isEndsWithDelimiter());
                query.setHasVariableKeyword(headElement.hasVariableKeyword() || tailElement.hasVariableKeyword());
                return query;
            } catch (BadLocationException ex) {
                return headElement;
            }
        }
    }

}
