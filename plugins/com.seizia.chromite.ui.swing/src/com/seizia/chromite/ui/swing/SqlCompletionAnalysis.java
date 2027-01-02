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

import com.seizia.chromite.model.sql.exec.SQLScriptBatches;
import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.IRegion;
import org.eclipse.jface.text.TextUtilities;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.DBIcon;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPImage;
import com.seizia.chromite.model.DBPKeywordType;
import com.seizia.chromite.model.DBPNamedObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLBatchDelimiterElement;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLModelPreferences;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.sql.SQLScriptVariableScope;
import com.seizia.chromite.model.sql.SQLSyntaxManager;
import com.seizia.chromite.model.sql.completion.SQLCompletionContext;
import com.seizia.chromite.model.sql.completion.SQLCompletionProposalBase;
import com.seizia.chromite.model.sql.completion.SQLCompletionRequest;
import com.seizia.chromite.model.sql.parser.SQLParserContext;
import com.seizia.chromite.model.sql.parser.SQLParserPartitions;
import com.seizia.chromite.model.sql.parser.SQLRuleManager;
import com.seizia.chromite.model.sql.parser.SQLScriptParser;
import com.seizia.chromite.model.sql.registry.SQLCommandHandlerDescriptor;
import com.seizia.chromite.model.sql.registry.SQLCommandsRegistry;
import com.seizia.chromite.model.sql.semantics.SQLDocumentScriptItemSyntaxContext;
import com.seizia.chromite.model.sql.semantics.SQLDocumentSyntaxContext;
import com.seizia.chromite.model.sql.semantics.SQLQueryModelRecognizer;
import com.seizia.chromite.model.sql.semantics.SQLQueryRecognitionContext;
import com.seizia.chromite.model.sql.semantics.SQLQuerySymbolEntry;
import com.seizia.chromite.model.sql.semantics.SQLQueryVariablesSubset;
import com.seizia.chromite.model.sql.semantics.SQLScriptItemAtOffset;
import com.seizia.chromite.model.sql.semantics.completion.SQLQueryCompletionAnalyzer;
import com.seizia.chromite.model.sql.semantics.completion.SQLQueryCompletionContext;
import com.seizia.chromite.model.sql.semantics.completion.SQLQueryCompletionItemKind;
import com.seizia.chromite.model.sql.semantics.completion.SQLQueryCompletionProposal;
import com.seizia.chromite.model.sql.semantics.completion.SQLQueryCompletionProposalContext;
import com.seizia.chromite.model.sql.semantics.completion.SQLQueryWordEntry;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryLocalVariableInfo;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryModel;
import com.seizia.chromite.model.sql.semantics.model.statements.SQLQueryRelationDeclarationStatement;
import com.seizia.chromite.model.sql.semantics.tracking.SQLScriptVariablesTracker;
import com.seizia.chromite.model.struct.DBSObject;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 편집기 자동완성 제안 계산(작업 스레드). 화면은 {@link SqlCompletionPopup}이 맡는다.
 *
 * 설계:
 * <ul>
 *     <li>분석기는 SWT 편집기의 기본 자동완성 엔진과 같은 {@link SQLQueryCompletionAnalyzer}(model.sql의 의미 분석 기반 "새 엔진")다.
 *     SWT는 설정 {@code SQLEditor.ContentAssistant.experimental.mode}의 기본값이 {@code NEW}이고({@code SQLEditorPreferencesInitializer}),
 *     모든 방언이 {@code BasicSQLDialect}를 상속하므로 기본 설정에서는 새 엔진만 쓴다({@code SQLCompletionProcessor.computeCompletionProposals}).
 *     예전 엔진({@code SQLCompletionAnalyzer})은 그 설정을 바꿔야 쓰이므로 Swing 편집기에는 넣지 않았다.</li>
 *     <li>SWT는 편집기의 백그라운드 파싱 Job이 미리 만들어 둔 의미 모델에서 완성 문맥을 얻는다({@code SQLBackgroundParsingJob.obtainCompletionContext}).
 *     Swing 편집기에는 그 Job이 없으므로 요청마다 커서가 있는 문장 하나만 파서로 찾아({@code SQLScriptParser.extractQueryAtPos}, SWT의
 *     {@code SQLEditorBase.extractQueryAtPos}와 같음) SWT 파싱 Job과 같은 인자로 의미 모델을 만든다({@link SQLQueryModelRecognizer}).
 *     메타데이터 읽기·함수 검사 설정은 SWT 기본값(읽기 켬, 검사 끔)이다. 모델 계층에는 그 기본값이 없어 설정을 그대로 읽으면 꺼짐이 된다.</li>
 *     <li>방언의 스크립트 변수(SQL Server {@code DECLARE @v}, MySQL·MariaDB {@code SET @v})는 SWT 파싱 Job의 변수 추적기와 같은 추적기
 *     ({@code SQLScriptVariablesTracker})로 문장 앞에서 보이는 것을 구해 의미 모델에 넘긴다. 백그라운드 파싱이 없으므로 스크립트 글에서
 *     추적기를 만들고({@link #getVisibleScriptVariables}), 큰 스크립트에서 입력할 때마다 다시 읽지 않도록 커서 문장 밖의 글이 같으면 앞 결과를 쓴다.
 *     앞 결과는 쿼리 창의 팝업이 갖고 요청으로 넘긴다({@link KeptVariables}). 세션과 스크립트 글을 잡고 있으므로 창보다 오래 남지 않게 했다.
 *     마우스 올림·Ctrl+클릭의 모델은 변수 없이 만든다.</li>
 *     <li>파서 문맥(방언 구문, 연결별 규칙, 주석·문자열 분할기)은 실행과 같은 {@link SQLScriptBatches#createParserContext}로 만든다.
 *     SWT처럼 커서 바로 앞이 한 줄 주석이나 제어 명령이면 제안하지 않고, 커서 위치가 일반 SQL·문자열·따옴표 이름일 때만 분석한다.
 *     단어 바로 앞이 제어 명령 접두어({@code @})이고 그 자리에서 명령이 시작될 수 있으면(일반 SQL에서 줄의 처음이나 문장 구분자 뒤) 등록된
 *     명령 이름만 제안한다({@link #getCommandProposals}). SWT는 문자열·따옴표 이름 안과 문장 중간에서도 제안했다.</li>
 *     <li>완성 옵션({@link SQLCompletionContext})은 SWT 설정 화면의 기본값({@code SQLEditorPreferencesInitializer})과 같다.
 *     그 설정 키는 SWT 번들({@code SQLPreferenceConstants})에 있어 Swing 제품에서는 읽을 수 없으므로 값을 그대로 옮겼다.
 *     짧은 이름/완전한 이름 형식만 모델 설정({@link SQLModelPreferences})을 연결 설정에서 읽는다(SWT와 같음).
 *     프로시저·함수 제안({@code isSearchProcedures}, SWT {@code SHOW_COLUMN_PROCEDURES})은 Tools &gt; Options의 설정을 따른다(SWT처럼 기본 끔).
 *     이 설정은 SELECT 목록·WHERE 같은 값 자리와 PL/SQL 블록 안 문장 맨 앞(이름만 쓴 호출)용이고, CALL/EXEC 뒤의 루틴 이름은
 *     엔진이 설정과 상관없이 제안한다.</li>
 *     <li>분석은 SWT처럼 {@link DBExecUtils#tryExecuteRecover}로 감싸 연결이 끊긴 경우 복구를 시도한다.
 *     실행 문맥은 F5 실행과 같은 연결의 기본(주) 문맥이다.</li>
 *     <li>결과 제안({@link Proposal})은 넣을 글자(교체 문자열), 교체 시작 위치, 표시 문자열·꾸밈 글자·아이콘을 담는다.
 *     입력을 계속해 목록을 거를 때는 엔진의 {@link SQLQueryCompletionProposal#validate}를 그대로 쓴다(SWT 팝업과 같은 일치 규칙·점수).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-06 F단계: 최초 작성 (docs/chromite/swing-frontend.md "구현 현황 — F단계")
 * - 2026-11-07 프로시저·함수 제안을 늘 끄던 것을 Tools &gt; Options 설정으로 바꿈 (docs/chromite/swing-followup-fixes.md "자동완성 프로시저")
 * - 2026-11-07 쿼리 창의 실행 문맥({@link Request#executionContext})을 씀: 창이 자기 세션을 쓰면 기본 카탈로그·스키마가 창마다 다르다
 *   (docs/chromite/transactions.md "쿼리 창마다 별도 연결")
 * - 2026-11-07 설정이 값 자리에만 적용됨을 적음. CALL/EXEC 뒤 제안은 모델 엔진이 함 (docs/chromite/swing-sql-completion.md)
 * - 2026-11-08 문장 의미 모델 만들기를 {@link #recognizeStatement}로 떼어 편집기의 마우스 올림·Ctrl+클릭({@link SqlObjectNavigation})도 씀,
 *   (문장의 기호를 문맥에 등록해 위치로 찾을 수 있게 함), 제안 설명 창이 쓰는 {@link Proposal#getObject()} (docs/chromite/swing-sql-editor-ergonomics.md)
 * - 2026-11-17 문장 접두어(방언의 {@code getStatementPrefixLength}): 접두어 뒤에서는 접두어를 공백으로 지운 글로 분석({@link #blankStatementPrefix},
 *   위치는 그대로)하고, 의미 모델은 접두어와 뒤 공백을 뺀 본문을 그 자리에 등록해 만듦(마우스 올림·Ctrl+클릭도). 접두어가 있으면 파서가
 *   실패해 제안이 없었다. 입력 중인 접두어는 방언의 제안({@link #getStatementPrefixProposals})
 *   (앱 변경 #139 작업 6b, docs/chromite/shardsphere.md "접두어 문장 다시 읽기")
 * - 2026-12-15 제어 명령 접두어 뒤의 명령 이름 제안, 방언 스크립트 변수 추적(빈 변수 집합이던 것)
 *   (앱 변경 359, docs/chromite/swing-sql-completion.md "스크립트 변수와 제어 명령")
 * - 2026-12-15 명령 이름은 명령이 시작될 수 있는 자리에서만(문자열·문장 중간의 {@code @} 제외), 보이는 변수는 커서 문장 밖의 글이
 *   같으면 다시 계산하지 않음(큰 스크립트에서 요청마다 수십~수백 ms) (앱 변경 359 검토)
 * - 2026-12-15 기억한 변수를 정적 필드 대신 쿼리 창(팝업)이 갖게 함: 닫힌 창·끊긴 연결의 세션과 스크립트 글이 앱이 끝날 때까지 남았다.
 *   스크립트 글은 요청이 가진 문자열을 그대로 쓰고 제자리에서 비교함 (앱 변경 359 검토 2)
 * - 2026-12-15 프로시저 제안 설정이 PL/SQL 블록 안 문장 맨 앞에도 적용됨을 적음. 제안은 모델 엔진이 함
 *   (앱 변경 387, docs/chromite/swing-sql-completion.md "PL/SQL 블록 안의 이름만 쓴 호출")
 * - 2026-12-15 문장 접두어 뒤 본문의 시작({@link #getStatementProperStart})을 Outline의 문장 안 구조({@link SqlOutlineBuilder})도 씀
 *   (앱 변경 410, docs/chromite/swing-sql-editor-ergonomics.md "Outline (S28)")
 * - 2026-12-16 이름만으로 루틴을 부르는 방언(Oracle)에서 커서가 PL/SQL 블록 안이면 블록 전체를 분석하고({@link SqlProceduralBlockText}),
 *   문법이 그 블록을 읽지 못하면 커서가 없는 선언을 지운 글로 한 번 더 분석. 스크립트 파서의 문장은 한 줄의 두 문장·블록 안 빈 줄에서
 *   블록의 뒷부분뿐이었고 END 없는 블록에서는 없었다 (작업 429, docs/chromite/swing-sql-completion.md "PL/SQL 블록의 문장과 선언부")
 * - 2026-12-27 다른 방언에서는 루틴·트리거 본문 안의 문장 하나를 분석하고({@link SqlProceduralBlockText#findInnerStatement}), 그 밖에서
 *   선언한 매개변수와 변수는 문장 전체의 분석에서 더함
 *   (작업 878, docs/chromite/swing-sql-completion.md "본문 안의 문장")
 * - 2026-12-27 본문 안의 문장에 보이는 스크립트 변수는 문장 전체의 자리에서 찾음: 안쪽 문장의 자리에서 찾으면 본문의 나머지를 한 번 더 읽어
 *   긴 본문에서 시간이 두 배였다 (작업 888)
 * - 2026-12-28 배치가 있는 방언(T-SQL)의 모듈에서는 본문 앞쪽의 {@code DECLARE}도 스크립트 변수로 읽고, 커서 앞에 {@code BEGIN}이 없으면 모듈 전체를
 *   분석하지 않음: 커서 문장이 모듈 전체가 되었는데, 문법은 {@code BEGIN} 없는 본문에서 이름을 읽지 못하고 3,000줄에 20초가 들었다 (작업 963)
 * - 2026-12-29 배치가 있는 방언의 모듈은 {@code BEGIN}이 있어도 전체를 분석하지 않음: 2,000줄에 4~8초가 들었다. 매개변수는 머리에서 읽어
 *   변수처럼 제안한다 (작업 984, docs/chromite/swing-sql-completion.md "본문 안의 문장")
 * - 2026-12-29 배치가 있는 방언의 {@code DECLARE}는 테이블 변수를 지우고 읽음({@link SqlProceduralBlockText#withoutRelations}): 하나만 섞여도 같은
 *   {@code DECLARE}의 변수가 모두 빠졌다 (작업 1170, docs/chromite/swing-sql-completion.md "본문 안의 문장")
 * - 2026-12-29 배치가 있는 방언의 테이블 변수를 문장의 분석에 넘김({@link #addTableVariables}): 문법은 입력 중인 문장이 든 블록을 일부만 읽어, 선언을 글로 앞에
 *   붙여서는 열이 나오지 않는다 (작업 1239, docs/chromite/swing-sql-completion.md "본문 안의 문장")
 * - 2026-12-29 커서 앞에 닫히지 않은 괄호가 있으면 닫은 글로도 분석({@link SqlOpenBrackets}): 문법이 그 괄호부터 뒤를 읽지 못해
 *   {@code SELECT max(t.| FROM t}에 열이 없었다 (작업 1250, docs/chromite/swing-sql-completion.md "닫히지 않은 괄호")
 */
final class SqlCompletionAnalysis {

    private static final Log log = Log.getLog(SqlCompletionAnalysis.class);

    /**
     * Same value as {@code SQLPreferenceConstants.PROPOSALS_MATCH_CONTAINS} default of the SWT editor:
     * proposals match the typed text anywhere in the name, ranked by the engine's score.
     */
    static final boolean SEARCH_INSIDE_NAMES = true;
    /**
     * Same value as {@code SQLPreferenceConstants.PROPOSAL_SORT_ALPHABETICALLY} default of the SWT editor.
     */
    static final boolean SORT_ALPHABETICALLY = true;

    private SqlCompletionAnalysis() {
    }

    /**
     * Snapshot of the editor taken in the EDT.
     *
     * @param executionContext the query window's session (its default catalog/schema), or null to use the connection's
     *                         main context (not connected yet, or the window's own session is not open yet)
     * @param explicit         Ctrl+Space (connects if needed) rather than auto-activation while typing
     * @param keptVariables    the query window's last visible script variables ({@link #getVisibleScriptVariables})
     */
    record Request(
        @NotNull DBPDataSourceContainer dataSourceContainer,
        @Nullable DBCExecutionContext executionContext,
        @NotNull String text,
        int offset,
        boolean explicit,
        @NotNull KeptVariables keptVariables
    ) {
    }

    /**
     * The last visible script variables of one query window ({@link #getVisibleScriptVariables}), owned by its popup so
     * that they, the session and the script text they hold live no longer than the window and are dropped when its
     * connection changes ({@link #clear}). The analysis runs in jobs, and a canceled job may still finish while the
     * next one runs: each entry is immutable and published whole through a volatile field, the last one written wins.
     */
    static final class KeptVariables {
        @Nullable
        private volatile VisibleVariables last;

        void clear() {
            last = null;
        }
    }

    /**
     * Proposals of one request.
     *
     * @param requestOffset caret offset the proposals were computed for
     */
    record Result(@NotNull Request request, int requestOffset, @NotNull List<Proposal> proposals) {
    }

    /**
     * Computes the proposals in a job thread. Returns {@code null} when there is nothing to propose here
     * (not connected for an auto-activation, comment, canceled).
     */
    @Nullable
    static Result compute(@NotNull DBRProgressMonitor monitor, @NotNull Request request) throws DBException {
        DBPDataSourceContainer container = request.dataSourceContainer();
        if (!container.isConnected()) {
            if (!request.explicit()) {
                // Typing must not open connections; Ctrl+Space does, like F5
                return null;
            }
            // Reports connection errors itself (SwingConnectionService)
            DBUtils.initDataSource(monitor, container, null);
        }
        DBPDataSource dataSource = container.getDataSource();
        if (dataSource == null || !container.isConnected() || monitor.isCanceled()) {
            return null;
        }
        // The window's session when it belongs to this data source (not one closed by a reconnect)
        DBCExecutionContext windowContext = request.executionContext();
        DBCExecutionContext executionContext = windowContext != null && windowContext.getDataSource() == dataSource
            ? windowContext : DBUtils.getDefaultContext(dataSource.getDefaultInstance(), false);
        if (executionContext == null) {
            return null;
        }

        SQLParserContext textContext = SQLScriptBatches.createParserContext(dataSource, request.text());
        int offset = request.offset();
        String contentType = getCompletionContentType(textContext.getDocument(), offset);
        if (contentType == null) {
            return null;
        }

        SwingCompletionContext completionContext = new SwingCompletionContext(
            dataSource, executionContext, textContext.getSyntaxManager(), textContext.getRuleManager());
        // A control command name being typed after its prefix: the command names
        List<Proposal> commandProposals = getCommandProposals(textContext,
            new SQLCompletionRequest(completionContext, textContext.getDocument(), offset, null, !request.explicit()), offset);
        if (commandProposals != null) {
            return new Result(request, offset, commandProposals);
        }
        SQLScriptElement textQuery = SQLScriptParser.extractQueryAtPos(textContext, offset, false);
        SQLParserContext parserContext = textContext;
        if (textQuery instanceof SQLQuery query) {
            // A statement prefix being typed: the dialect's words
            List<Proposal> prefixProposals = getStatementPrefixProposals(textContext,
                new SQLCompletionRequest(completionContext, textContext.getDocument(), offset, query, !request.explicit()), query, offset);
            if (prefixProposals != null) {
                return new Result(request, offset, prefixProposals);
            }
            // After a statement prefix the engine sees the text with the prefix blanked out (same offsets): the statement
            // proper completes as the same statement without the prefix, and right after the prefix a statement starts
            String blanked = blankStatementPrefix(parserContext.getDialect(), request.text(), query, offset);
            if (blanked != null) {
                parserContext = SQLScriptBatches.createParserContext(dataSource, blanked);
            }
        }
        SQLScriptElement editorQuery = parserContext == textContext ? textQuery : SQLScriptParser.extractQueryAtPos(parserContext, offset, false);
        // Inside a PL/SQL block: the whole block, as the script parser's statement may be only the block's tail or nothing
        // at all. Inside the body of a routine or trigger of another dialect: first only the statement at the caret, as the
        // grammar reads a body with an unfinished statement only partly (SqlProceduralBlockText)
        boolean wholeBlock = parserContext.getDialect().getDialectFeatures().isRoutineCallByNameInBlocks();
        SqlProceduralBlockText.Block block = wholeBlock ? SqlProceduralBlockText.find(parserContext, offset) : null;
        SqlProceduralBlockText.InnerStatement inner = !wholeBlock && editorQuery instanceof SQLQuery query
            ? SqlProceduralBlockText.findInnerStatement(parserContext, query, offset) : null;
        SQLScriptElement activeQuery = block != null ? block.query() : inner != null ? inner.query() : editorQuery;
        // The names of the body itself come from the whole statement below: tracking them here reads the body once more. Not in
        // a dialect with batches: there the heading and the DECLAREs before the statement are read for them, as a module may
        // have no block and is often long
        boolean batches = parserContext.getSyntaxManager().getBatchDelimiters().length > 0;
        SQLScriptElement variablesQuery = wholeBlock || batches ? activeQuery : editorQuery;
        // The variables a T-SQL statement declares itself, without a ";" behind the DECLARE
        SQLScriptElement readQuery = batches && activeQuery instanceof SQLQuery query
            ? SqlProceduralBlockText.withoutRelations(parserContext, query, offset) : activeQuery;
        SqlOpenBrackets brackets = IDocument.DEFAULT_CONTENT_TYPE.equals(contentType) && activeQuery instanceof SQLQuery query
            ? SqlOpenBrackets.find(parserContext, query, offset) : null;
        Result result = analyze(
            monitor, parserContext, completionContext, executionContext, readQuery, variablesQuery, block, brackets, contentType, request);
        if (result == null || wholeBlock || activeQuery == null || activeQuery == editorQuery) {
            return result;
        }
        if (batches && !inner.inBlock()) {
            return result;
        }
        SQLScriptElement wholeQuery = batches ? SqlProceduralBlockText.asBlock(parserContext, inner, offset) : editorQuery;
        Result whole = analyze(
            monitor, parserContext, completionContext, executionContext, wholeQuery, variablesQuery, null,
            hasOnlyKeywords(result) ? brackets : null, contentType, request);
        if (whole == null) {
            return null;
        }
        if (hasOnlyKeywords(result) && !hasOnlyKeywords(whole)) {
            // What the grammar reads only in a block (T-SQL), or the condition of an IF before the statement
            return whole;
        }
        // The parameters and variables of the body are declared outside the statement at the caret (T-SQL: also in the same
        // text before it, without a ";")
        Set<String> names = result.proposals().stream().map(Proposal::getDisplayString).collect(Collectors.toSet());
        for (Proposal proposal : whole.proposals()) {
            if (proposal.getItemKind() == SQLQueryCompletionItemKind.LOCAL_VARIABLE && names.add(proposal.getDisplayString())) {
                result.proposals().add(proposal);
            }
        }
        return result;
    }

    private static boolean hasOnlyKeywords(@NotNull Result result) {
        return result.proposals().stream().allMatch(p -> p.getItemKind() == SQLQueryCompletionItemKind.RESERVED);
    }

    /**
     * Whether the list has a name that the other one lacks.
     */
    private static boolean hasNewName(@NotNull Result result, @NotNull Result other) {
        Set<String> names = other.proposals().stream().map(Proposal::getDisplayString).collect(Collectors.toSet());
        return result.proposals().stream()
            .anyMatch(p -> p.getItemKind() != SQLQueryCompletionItemKind.RESERVED && !names.contains(p.getDisplayString()));
    }

    /**
     * {@link #analyze(DBRProgressMonitor, SQLParserContext, SwingCompletionContext, DBCExecutionContext, SQLScriptElement,
     * SQLScriptElement, SqlProceduralBlockText.Block, String, Request)}, and where brackets before the caret are open, the
     * same with the statement that has them closed. The grammar reads nothing behind an open bracket, but it does not read
     * every closed one either ({@code IN ()}), so the closed statement only counts where it gives more. Behind a dot the list of
     * the open one is of no use when the closed one has names, so that one goes first and is mostly the only one read.
     */
    @Nullable
    private static Result analyze(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLParserContext parserContext,
        @NotNull SwingCompletionContext completionContext,
        @NotNull DBCExecutionContext executionContext,
        @Nullable SQLScriptElement activeQuery,
        @Nullable SQLScriptElement variablesQuery,
        @Nullable SqlProceduralBlockText.Block block,
        @Nullable SqlOpenBrackets brackets,
        @NotNull String contentType,
        @NotNull Request request
    ) throws DBException {
        if (brackets == null || !(activeQuery instanceof SQLQuery query)) {
            return analyze(
                monitor, parserContext, completionContext, executionContext, activeQuery, variablesQuery, block, contentType, request);
        }
        SQLQuery closedQuery = brackets.close(parserContext, query, block != null);
        SQLQuery withoutDeclarations = block == null ? null : block.withoutDeclarations();
        SqlProceduralBlockText.Block closedBlock = block == null ? null : new SqlProceduralBlockText.Block(closedQuery,
            withoutDeclarations == null ? null : brackets.close(parserContext, withoutDeclarations, true), block.declarations());
        Result closed = null;
        if (brackets.isAfterDot()) {
            closed = analyze(
                monitor, parserContext, completionContext, executionContext, closedQuery, variablesQuery, closedBlock, contentType, request);
            if (closed == null || !hasOnlyKeywords(closed)) {
                return closed;
            }
        }
        Result result = analyze(
            monitor, parserContext, completionContext, executionContext, activeQuery, variablesQuery, block, contentType, request);
        if (result == null) {
            return null;
        }
        if (closed == null) {
            closed = analyze(
                monitor, parserContext, completionContext, executionContext, closedQuery, variablesQuery, closedBlock, contentType, request);
            if (closed == null) {
                return null;
            }
        }
        return result.proposals().isEmpty() || hasNewName(closed, result) ? closed : result;
    }

    /**
     * The engine's proposals with {@code activeQuery} as the statement at the caret and the script variables visible at
     * {@code variablesQuery}; null when canceled.
     */
    @Nullable
    private static Result analyze(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLParserContext parserContext,
        @NotNull SwingCompletionContext completionContext,
        @NotNull DBCExecutionContext executionContext,
        @Nullable SQLScriptElement activeQuery,
        @Nullable SQLScriptElement variablesQuery,
        @Nullable SqlProceduralBlockText.Block block,
        @NotNull String contentType,
        @NotNull Request request
    ) throws DBException {
        int offset = request.offset();
        // The SWT editor uses the simple mode for auto-activated sessions
        SQLCompletionRequest completionRequest = new SQLCompletionRequest(
            completionContext, parserContext.getDocument(), offset, activeQuery, !request.explicit());
        completionRequest.setContentType(contentType);

        Analyzer analyzer = new Analyzer(
            m -> obtainCompletionContext(m, parserContext, executionContext, activeQuery, variablesQuery, block, offset, request),
            completionRequest,
            () -> offset);
        DBExecUtils.tryExecuteRecover(monitor, parserContext.getDataSource(), analyzer);
        if (monitor.isCanceled()) {
            return null;
        }
        List<Proposal> proposals = new ArrayList<>(analyzer.getResult().size());
        for (SQLQueryCompletionProposal proposal : analyzer.getResult()) {
            if (proposal instanceof Proposal swingProposal) {
                proposals.add(swingProposal);
            }
        }
        Integer contextOffset = analyzer.getActualContextOffset();
        return new Result(request, contextOffset != null ? contextOffset : offset, proposals);
    }

    /**
     * The proposals of the connection's dialect for a statement prefix being typed at the caret
     * ({@link SQLDialect#getStatementPrefixProposals}), or null when the caret is not inside one.
     */
    @Nullable
    private static List<Proposal> getStatementPrefixProposals(
        @NotNull SQLParserContext parserContext,
        @NotNull SQLCompletionRequest completionRequest,
        @NotNull SQLQuery query,
        int offset
    ) {
        int start = query.getOffset();
        if (offset < start) {
            return null;
        }
        SQLDialect.StatementPrefixProposals proposals;
        try {
            proposals = parserContext.getDialect().getStatementPrefixProposals(parserContext.getDocument().get(start, offset - start));
        } catch (BadLocationException e) {
            log.debug(e);
            return null;
        }
        if (proposals == null) {
            return null;
        }
        ProposalContext proposalContext = new ProposalContext(completionRequest, offset);
        int replaceFrom = start + proposals.start();
        List<Proposal> result = new ArrayList<>(proposals.words().size());
        for (String word : proposals.words()) {
            // The icon of the engine's keyword proposals (SQLQueryCompletionAnalyzer)
            result.add(new Proposal(proposalContext, SQLQueryCompletionItemKind.RESERVED, null, DBIcon.SQL_TEXT, word, null, word, word,
                replaceFrom, offset - replaceFrom, new SQLQueryWordEntry(replaceFrom, word), 0));
        }
        return result;
    }

    /**
     * The names of the script's control commands ({@code @set}, {@code @include}...) when the word at the caret follows
     * the control command prefix, or null otherwise. Same rule as the SWT editor ({@code SQLCompletionProcessor}: the
     * text right before the word is the prefix, and the registered command ids starting with the typed word are offered),
     * but only where a command can begin ({@link #isControlCommandStart}); SWT also offered them inside strings, quoted
     * names and after statement text. A dialect that reads the prefix as part of a word (T-SQL {@code @variable}) never
     * gets here, as in the SWT editor.
     */
    @Nullable
    private static List<Proposal> getCommandProposals(
        @NotNull SQLParserContext parserContext,
        @NotNull SQLCompletionRequest completionRequest,
        int offset
    ) {
        String commandPrefix = parserContext.getSyntaxManager().getControlCommandPrefix();
        int wordStart = completionRequest.getWordDetector().getStartOffset();
        if (CommonUtils.isEmpty(commandPrefix) || wordStart < commandPrefix.length() || wordStart > offset) {
            return null;
        }
        String typed;
        try {
            IDocument document = parserContext.getDocument();
            if (!commandPrefix.equals(document.get(wordStart - commandPrefix.length(), commandPrefix.length()))) {
                return null;
            }
            if (!isControlCommandStart(parserContext, wordStart - commandPrefix.length())) {
                // Not where a command begins: a bind parameter or text (WHERE id = @p, 'kim@se'), completed as usual
                return null;
            }
            typed = document.get(wordStart, offset - wordStart);
        } catch (BadLocationException e) {
            log.debug(e);
            return null;
        }
        ProposalContext proposalContext = new ProposalContext(completionRequest, offset);
        List<Proposal> result = new ArrayList<>();
        for (SQLCommandHandlerDescriptor command : SQLCommandsRegistry.getInstance().getCommandHandlers()) {
            String id = command.getId();
            if (id.startsWith(typed)) {
                // Most commands have no icon of their own: the icon of the keyword proposals, so the list keeps its look
                DBPImage icon = command.getIcon() != null ? command.getIcon() : DBIcon.SQL_TEXT;
                result.add(new Proposal(proposalContext, SQLQueryCompletionItemKind.RESERVED, null, icon, id, null,
                    CommonUtils.notEmpty(command.getDescription()), id, wordStart, offset - wordStart,
                    new SQLQueryWordEntry(wordStart, id), 0));
            }
        }
        return result;
    }

    /**
     * Whether a control command can begin at the prefix: in plain SQL (the tokenizer reads strings, quoted names and
     * comments before the command rules, {@code SQLPartitionScanner}), as the first thing on its line or right after a
     * statement delimiter. The script parser takes a command as a statement start ({@code SQLScriptParser}
     * statement start keywords), also on its own line after a statement without a delimiter. It would also cut a
     * statement at a command written after statement text on the same line; there the prefix is far more often a
     * bind parameter or variable ({@code WHERE id = @p}), so no command names are offered.
     */
    private static boolean isControlCommandStart(@NotNull SQLParserContext parserContext, int prefixOffset) throws BadLocationException {
        IDocument document = parserContext.getDocument();
        String partition = TextUtilities.getContentType(document, SQLParserPartitions.SQL_PARTITIONING, prefixOffset, false);
        if (!IDocument.DEFAULT_CONTENT_TYPE.equals(partition)) {
            return false;
        }
        int lineStart = document.getLineInformationOfOffset(prefixOffset).getOffset();
        String before = document.get(lineStart, prefixOffset - lineStart).stripTrailing();
        if (before.isBlank()) {
            return true;
        }
        for (String delimiter : parserContext.getSyntaxManager().getStatementDelimiters()) {
            if (!delimiter.isBlank() && before.endsWith(delimiter)) {
                int delimiterOffset = lineStart + before.length() - delimiter.length();
                return IDocument.DEFAULT_CONTENT_TYPE.equals(
                    TextUtilities.getContentType(document, SQLParserPartitions.SQL_PARTITIONING, delimiterOffset, false));
            }
        }
        return false;
    }

    /**
     * Partition at the caret, as {@code SQLCompletionProcessor.computeCompletionProposals}: nothing right after a
     * single-line comment or a control command, and only plain SQL, strings and quoted identifiers are analyzed.
     */
    @Nullable
    private static String getCompletionContentType(@NotNull IDocument document, int offset) {
        try {
            IRegion line = document.getLineInformationOfOffset(offset);
            if (offset <= line.getOffset() + line.getLength() && line.getLength() > 0 && offset > 0) {
                String previousType = TextUtilities.getContentType(document, SQLParserPartitions.SQL_PARTITIONING, offset - 1, true);
                if (SQLParserPartitions.CONTENT_TYPE_SQL_COMMENT.equals(previousType)
                    || SQLParserPartitions.CONTENT_TYPE_SQL_CONTROL.equals(previousType)) {
                    return null;
                }
            }
            String contentType = TextUtilities.getContentType(document, SQLParserPartitions.SQL_PARTITIONING, offset, true);
            if (IDocument.DEFAULT_CONTENT_TYPE.equals(contentType)
                || SQLParserPartitions.CONTENT_TYPE_SQL_STRING.equals(contentType)
                || SQLParserPartitions.CONTENT_TYPE_SQL_QUOTED.equals(contentType)) {
                return contentType;
            }
            return null;
        } catch (BadLocationException e) {
            log.debug(e);
            return null;
        }
    }

    /**
     * Semantic model of the statement at the caret, built with the arguments of {@code SQLBackgroundParsingJob}
     * (real metadata unless extra metadata reads are disabled, function validation setting, the connection's dialect).
     */
    @NotNull
    private static SQLQueryCompletionContext obtainCompletionContext(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLParserContext parserContext,
        @NotNull DBCExecutionContext executionContext,
        @Nullable SQLScriptElement activeQuery,
        @Nullable SQLScriptElement variablesQuery,
        @Nullable SqlProceduralBlockText.Block block,
        int offset,
        @NotNull Request request
    ) {
        if (!(activeQuery instanceof SQLQuery query)) {
            // Between statements (or in a control command): keywords that can start a statement
            return activeQuery == null || activeQuery instanceof SQLBatchDelimiterElement
                ? SQLQueryCompletionContext.prepareOffquery(0, offset)
                : SQLQueryCompletionContext.prepareEmpty(0, offset);
        }
        SQLQuery outerQuery = variablesQuery instanceof SQLQuery outer ? outer : query;
        SQLDocumentSyntaxContext syntaxContext = recognizeStatement(monitor, parserContext, executionContext, query, outerQuery, request);
        if (block != null && block.withoutDeclarations() != null && !monitor.isCanceled() && !isBlockRead(syntaxContext, block, offset)) {
            // A declaration the grammar does not know broke the block: again without the declarations away from the caret
            // (their names are then not known, as they were not in the broken block). Kept only when the grammar reads that
            // one, so a caret in a declaration the grammar cannot read either completes as before.
            SQLDocumentSyntaxContext withoutDeclarations = recognizeStatement(
                monitor, parserContext, executionContext, block.withoutDeclarations(), block.withoutDeclarations(), request);
            if (isBlockRead(withoutDeclarations, block, offset)) {
                syntaxContext = withoutDeclarations;
            }
        }
        if (syntaxContext == null) {
            return SQLQueryCompletionContext.prepareEmpty(0, offset);
        }
        // The character before the caret belongs to the statement being completed (as in SQLBackgroundParsingJob)
        SQLScriptItemAtOffset scriptItem = syntaxContext.findScriptItem(offset - 1);
        return scriptItem != null
            ? SQLQueryCompletionContext.prepareCompletionContext(scriptItem, offset, executionContext, parserContext.getDialect())
            : SQLQueryCompletionContext.prepareOffquery(0, offset);
    }

    /**
     * Whether the grammar read the PL/SQL block of a completion request as written ({@link SqlProceduralBlockText.Block#isReadAt}).
     */
    private static boolean isBlockRead(
        @Nullable SQLDocumentSyntaxContext syntaxContext,
        @NotNull SqlProceduralBlockText.Block block,
        int offset
    ) {
        SQLScriptItemAtOffset scriptItem = syntaxContext == null ? null : syntaxContext.findScriptItem(offset - 1);
        SQLQueryModel model = scriptItem == null ? null : scriptItem.item.getQueryModel();
        return model != null && block.isReadAt(model.getSyntaxNode(), offset - block.query().getOffset());
    }

    /**
     * Semantic model of one statement, registered in a document syntax context at the statement's offset; also used
     * by the hover and Ctrl+click of the editor ({@link SqlObjectNavigation}) to find what a name refers to.
     *
     * @return null when the statement can't be recognized or the monitor was canceled
     */
    @Nullable
    static SQLDocumentSyntaxContext recognizeStatement(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLParserContext parserContext,
        @NotNull DBCExecutionContext executionContext,
        @NotNull SQLQuery query
    ) {
        return recognizeStatement(monitor, parserContext, executionContext, query, query, null);
    }

    /**
     * Same as {@link #recognizeStatement(DBRProgressMonitor, SQLParserContext, DBCExecutionContext, SQLQuery)}, with the
     * script variables visible at {@code variablesQuery} for a completion request ({@link #getVisibleScriptVariables}).
     */
    @Nullable
    private static SQLDocumentSyntaxContext recognizeStatement(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLParserContext parserContext,
        @NotNull DBCExecutionContext executionContext,
        @NotNull SQLQuery query,
        @NotNull SQLQuery variablesQuery,
        @Nullable Request request
    ) {
        // SWT defaults: READ_METADATA_FOR_SEMANTIC_ANALYSIS = true, VALIDATE_FUNCTIONS = false (the SWT preference
        // initializer sets them; the model layer has no defaults for them). Extra metadata reads can still be disabled
        // per connection with the model setting, as in SQLBackgroundParsingJob.isReadMetadataEnabled.
        boolean useRealMetadata = !parserContext.getPreferenceStore().getBoolean(ModelPreferences.META_DISABLE_EXTRA_READ);
        boolean validateFunctions = false;
        SQLDialect dialect = parserContext.getDialect();
        SQLQueryRecognitionContext recognitionContext = new SQLQueryRecognitionContext(
            monitor, executionContext, useRealMetadata, validateFunctions, parserContext.getSyntaxManager(), dialect);
        ScriptNames names = ScriptNames.NONE;
        if (request != null) {
            names = getVisibleScriptVariables(recognitionContext, parserContext, variablesQuery, request);
            if (parserContext.getSyntaxManager().getBatchDelimiters().length > 0) {
                // Those the statement declares itself, without a ";" behind the DECLARE
                List<SQLQueryLocalVariableInfo> tables = new ArrayList<>(names.tables());
                addTableVariables(recognitionContext, parserContext, variablesQuery.getOffset(),
                    variablesQuery.getOffset() + variablesQuery.getOriginalText().length(), request.offset(), tables);
                names = new ScriptNames(names.variables(), tables);
            }
            if (monitor.isCanceled()) {
                return null;
            }
            // As SQLBackgroundParsingJob: the variable statements' problems are not the statement's
            recognitionContext.reset();
        }
        // The statement after a statement prefix (SQLDialect.getStatementPrefixLength), registered at its own offset: the
        // parser does not know the prefix, and the statement proper completes as without it
        String text = query.getOriginalText();
        int prefixLength = getStatementProperStart(dialect, text);
        String statement = text.substring(prefixLength);
        SQLQueryModel model = SQLQueryModelRecognizer.recognizeQuery(recognitionContext, statement, names.variables(), names.tables());
        if (model == null || monitor.isCanceled()) {
            return null;
        }
        SQLDocumentSyntaxContext syntaxContext = new SQLDocumentSyntaxContext();
        SQLDocumentScriptItemSyntaxContext itemContext = syntaxContext.registerScriptItemContext(statement, model,
            query.getOffset() + prefixLength, query.getLength() - prefixLength, Boolean.TRUE.equals(query.isEndsWithDelimiter()));
        // The names of the statement, so a position finds its symbol and definition (as SQLBackgroundParsingJob registers them);
        // the completion context does not read them
        for (SQLQuerySymbolEntry entry : model.getAllSymbols()) {
            itemContext.registerToken(entry.getInterval().a, entry);
        }
        return syntaxContext;
    }

    /**
     * The names the script before a statement declares: its variables, and in a dialect with batches the table variables
     */
    private record ScriptNames(@NotNull SQLQueryVariablesSubset variables, @NotNull List<SQLQueryLocalVariableInfo> tables) {
        static final ScriptNames NONE = new ScriptNames(SQLQueryVariablesSubset.EMPTY, List.of());
    }

    /**
     * Adds the table variables with their columns that a part of a T-SQL script declares before the caret
     */
    private static void addTableVariables(
        @NotNull SQLQueryRecognitionContext recognitionContext,
        @NotNull SQLParserContext parserContext,
        int from,
        int to,
        int caret,
        @NotNull List<SQLQueryLocalVariableInfo> tables
    ) {
        for (String declaration : SqlProceduralBlockText.findTableVariables(parserContext, from, to, caret)) {
            SQLQueryModel model = SQLQueryModelRecognizer.recognizeQuery(recognitionContext, declaration);
            if (model != null && model.getQueryModel() instanceof SQLQueryRelationDeclarationStatement table && table.getBinding() != null) {
                tables.add(table.getBinding());
            }
        }
    }

    /**
     * The script variables of the dialect (SQL Server {@code DECLARE @v}, MySQL/MariaDB {@code SET @v}...) visible at the
     * statement, by the dialect's variable lifetime ({@link SQLDialect#getScriptVariableScope}) and the connection's
     * tracking setting, as the SWT editor's background parsing tracked them ({@code SQLBackgroundParsingJob}). The Swing
     * editor has no background parse, so a tracker is built from the script text: positional lifetimes (script, batch)
     * read the statements before this one, the session lifetime every other statement of the script.
     * Parsing a large script takes tens to hundreds of milliseconds, and typing changes only the statement at the caret,
     * so the query window keeps the result ({@link Request#keptVariables}) and it is built again only when the text
     * outside that statement, the session or the lifetime changes.
     */
    @NotNull
    private static ScriptNames getVisibleScriptVariables(
        @NotNull SQLQueryRecognitionContext recognitionContext,
        @NotNull SQLParserContext parserContext,
        @NotNull SQLQuery query,
        @NotNull Request request
    ) {
        SQLScriptVariableScope scope = parserContext.getPreferenceStore().getBoolean(SQLModelPreferences.TRACK_SCRIPT_VARIABLES)
            ? parserContext.getDialect().getScriptVariableScope() : null;
        int length = scope == SQLScriptVariableScope.SESSION ? parserContext.getDocument().getLength() : query.getOffset();
        if (scope == null || length <= 0) {
            return ScriptNames.NONE;
        }
        // The request's text equals the analyzed document outside the statement (a statement prefix is blanked inside
        // it only, same offsets), so the kept entry holds the string the request already holds instead of a copy
        VisibleVariables kept = new VisibleVariables(recognitionContext.getExecutionContext(), scope, request.text(),
            query.getOffset(), Math.min(request.text().length(), query.getOffset() + query.getLength()), ScriptNames.NONE);
        KeptVariables window = request.keptVariables();
        VisibleVariables last = window.last;
        if (last != null && last.sameOutside(kept)) {
            // Same variables; keep this request's text so the window holds one script text, not an old one as well
            window.last = kept.with(last.names());
            return last.names();
        }
        ScriptNames names = trackScriptVariables(recognitionContext, parserContext, query, scope, length);
        if (!recognitionContext.getMonitor().isCanceled()) {
            window.last = kept.with(names);
        }
        return names;
    }

    /**
     * A result of {@link #getVisibleScriptVariables} with what it depends on: the session, the lifetime and the script
     * text outside the statement ({@code statementStart} to {@code statementEnd}). Immutable; the names are not changed
     * after they are read.
     */
    private record VisibleVariables(
        @Nullable DBCExecutionContext executionContext,
        @NotNull SQLScriptVariableScope scope,
        @NotNull String text,
        int statementStart,
        int statementEnd,
        @NotNull ScriptNames names
    ) {
        /**
         * Same session and lifetime, the same text before the statement, and for the session lifetime also after it.
         * Compared in place, without copying the parts.
         */
        boolean sameOutside(@NotNull VisibleVariables other) {
            if (executionContext != other.executionContext || scope != other.scope || statementStart != other.statementStart
                || !text.regionMatches(0, other.text, 0, statementStart)
            ) {
                return false;
            }
            if (scope != SQLScriptVariableScope.SESSION) {
                return true;
            }
            int afterLength = text.length() - statementEnd;
            return afterLength == other.text.length() - other.statementEnd
                && text.regionMatches(statementEnd, other.text, other.statementEnd, afterLength);
        }

        @NotNull
        VisibleVariables with(@NotNull ScriptNames names) {
            return new VisibleVariables(executionContext, scope, text, statementStart, statementEnd, names);
        }
    }

    @NotNull
    private static ScriptNames trackScriptVariables(
        @NotNull SQLQueryRecognitionContext recognitionContext,
        @NotNull SQLParserContext parserContext,
        @NotNull SQLQuery query,
        @NotNull SQLScriptVariableScope scope,
        int length
    ) {
        SQLScriptVariablesTracker tracker = SQLScriptVariablesTracker.create(scope);
        // A statement inside a T-SQL module: the script around is what stands around the module, and its parameters and the
        // statements of its body before this one declare their names as statements of a script do
        SQLQuery module = parserContext.getSyntaxManager().getBatchDelimiters().length > 0
            && SQLScriptParser.extractQueryAtPos(parserContext, query.getOffset(), false) instanceof SQLQuery around
            && around.getOffset() < query.getOffset() ? around : null;
        int statementStart = module != null ? module.getOffset() : query.getOffset();
        int scriptLength = module != null && scope != SQLScriptVariableScope.SESSION ? statementStart : length;
        // The same elements the SWT parsing job gives the tracker (batch delimiters included)
        List<SQLScriptElement> relevantElements = new ArrayList<>();
        for (SQLScriptElement element : SQLScriptParser.extractScriptQueries(parserContext, 0, scriptLength, false, false, false, true)) {
            if (element.getOffset() != statementStart && SQLScriptVariablesTracker.isRelevant(element)) {
                relevantElements.add(element);
            }
        }
        if (module != null) {
            SQLQuery parameters = SqlProceduralBlockText.findHeading(parserContext, module).parameters();
            if (parameters != null) {
                relevantElements.add(parameters);
            }
            relevantElements.addAll(SqlProceduralBlockText.findInnerStatement(parserContext, module, query.getOffset()).declarations());
        }
        List<SQLQueryLocalVariableInfo> tables = new ArrayList<>();
        if (parserContext.getSyntaxManager().getBatchDelimiters().length > 0) {
            int batchStart = 0;
            for (int i = 0; i < relevantElements.size(); i++) {
                if (relevantElements.get(i) instanceof SQLBatchDelimiterElement) {
                    batchStart = i + 1;
                }
            }
            for (SQLScriptElement element : relevantElements.subList(batchStart, relevantElements.size())) {
                addTableVariables(recognitionContext, parserContext, element.getOffset(),
                    element.getOffset() + element.getOriginalText().length(), query.getOffset(), tables);
            }
            if (module != null) {
                // The table a function returns
                addTableVariables(recognitionContext, parserContext, statementStart,
                    SqlProceduralBlockText.findHeading(parserContext, module).end(), query.getOffset(), tables);
            }
            relevantElements.replaceAll(element -> element instanceof SQLQuery declaration && declaration.hasVariableKeyword()
                ? SqlProceduralBlockText.withoutRelations(parserContext, declaration, query.getOffset()) : element);
        }
        if (tracker.usesReconciledElements()) {
            // Positional: the tracker recognizes the variable statements itself when asked
            tracker.trackElements(relevantElements);
        } else {
            // Session: knows what was accepted, in script order
            for (SQLScriptElement element : relevantElements) {
                if (recognitionContext.getMonitor().isCanceled()) {
                    return ScriptNames.NONE;
                }
                if (element instanceof SQLQuery) {
                    SQLQueryModel model = SQLQueryModelRecognizer.recognizeVariableStatement(recognitionContext,
                        element.getOriginalText(), tracker.getVisibleVariablesAt(recognitionContext, element.getOffset()));
                    if (model != null) {
                        tracker.acceptAnalysisResult(element, model);
                    }
                }
            }
        }
        return new ScriptNames(tracker.getVisibleVariablesAt(recognitionContext, query.getOffset()), tables);
    }

    /**
     * Where the statement proper starts after a statement prefix ({@link SQLDialect#getStatementPrefixLength}) and the
     * whitespace after it, or 0 without a prefix: the semantic model is built from there, so the statement completes as
     * the same statement without the prefix (a body starting with whitespace gave no proposals).
     */
    static int getStatementProperStart(@NotNull SQLDialect dialect, @NotNull String text) {
        int start = Math.max(0, Math.min(text.length(), dialect.getStatementPrefixLength(text)));
        if (start > 0) {
            while (start < text.length() && Character.isWhitespace(text.charAt(start))) {
                start++;
            }
        }
        return start;
    }

    /**
     * The text with the statement prefix of the statement at the caret replaced by spaces (line breaks kept, so every
     * offset stays), or null when the statement has no prefix or the caret is inside it. The engine reads a line's first
     * word as the statement's first keyword and the parser does not know the prefix.
     */
    @Nullable
    private static String blankStatementPrefix(@NotNull SQLDialect dialect, @NotNull String text, @NotNull SQLQuery query, int offset) {
        int start = query.getOffset();
        int prefixLength = Math.max(0, Math.min(text.length() - start, dialect.getStatementPrefixLength(query.getOriginalText())));
        if (prefixLength == 0 || offset < start + prefixLength) {
            return null;
        }
        char[] chars = text.toCharArray();
        for (int i = start; i < start + prefixLength; i++) {
            if (chars[i] != '\n' && chars[i] != '\r') {
                chars[i] = ' ';
            }
        }
        return new String(chars);
    }

    /**
     * The model analyzer, creating {@link Proposal}s that expose what the popup needs.
     */
    private static final class Analyzer extends SQLQueryCompletionAnalyzer {
        private SQLQueryCompletionProposalContext proposalContext;

        Analyzer(
            @NotNull Function<DBRProgressMonitor, SQLQueryCompletionContext> completionContextSupplier,
            @NotNull SQLCompletionRequest request,
            @NotNull Supplier<Integer> currentCompletionOffsetSupplier
        ) {
            super(completionContextSupplier, request, currentCompletionOffsetSupplier);
        }

        @NotNull
        @Override
        protected SQLQueryCompletionProposalContext createProposalContext(@NotNull SQLQueryCompletionContext completionContext) {
            return proposalContext = new ProposalContext(request, completionContext.getRequestOffset());
        }

        @NotNull
        @Override
        protected SQLQueryCompletionProposal createProposal(
            @NotNull SQLQueryCompletionItemKind itemKind,
            @Nullable DBSObject object,
            @Nullable DBPImage image,
            @Nullable String displayString,
            @Nullable String decorationString,
            @NotNull String description,
            @NotNull String replacementString,
            int replacementOffset,
            int replacementLength,
            @Nullable SQLQueryWordEntry filterString,
            int proposalScore
        ) {
            return new Proposal(proposalContext, itemKind, object, image, displayString, decorationString, description,
                replacementString, replacementOffset, replacementLength, filterString, proposalScore);
        }
    }

    /**
     * Same as the SWT {@code SQLEditorQueryCompletionProposalContext} with its default setting
     * ({@code INSERT_SPACE_AFTER_PROPOSALS} = true): a space follows inserted table and column names.
     */
    private static final class ProposalContext extends SQLQueryCompletionProposalContext {
        ProposalContext(@NotNull SQLCompletionRequest completionRequest, int requestOffset) {
            super(completionRequest, requestOffset);
        }

        @Override
        public boolean isInsertSpaceAfterProposal() {
            return true;
        }
    }

    /**
     * A proposal of the model analyzer with access to its insertion text and decoration.
     */
    static final class Proposal extends SQLQueryCompletionProposal {
        Proposal(
            @NotNull SQLQueryCompletionProposalContext proposalContext,
            @NotNull SQLQueryCompletionItemKind itemKind,
            @Nullable DBSObject object,
            @Nullable DBPImage image,
            @Nullable String displayString,
            @Nullable String decorationString,
            @NotNull String description,
            @NotNull String replacementString,
            int replacementOffset,
            int replacementLength,
            @Nullable SQLQueryWordEntry filterString,
            int proposalScore
        ) {
            super(proposalContext, itemKind, object, image, displayString, decorationString, description,
                replacementString, replacementOffset, replacementLength, filterString, proposalScore);
        }

        /**
         * Text inserted from {@link #getReplacementOffset()} to the caret, including a trailing space where the engine
         * adds one ({@link #getReplacementString()} returns the display text instead).
         */
        @NotNull
        String getInsertText() {
            return replacementString;
        }

        /**
         * Gray text after the name (e.g. the table of a column), may be null.
         */
        @Nullable
        String getDecoration() {
            return decorationString;
        }

        /**
         * Database object of the proposal (table, column, routine...), null for keywords and other words.
         */
        @Nullable
        DBSObject getObject() {
            return object;
        }
    }

    /**
     * Completion options with the defaults of the SWT editor's preference initializer, except the procedure proposals,
     * which follow the Tools &gt; Options setting ({@link SqlCompletionPopup#isShowProcedures()}).
     */
    private static final class SwingCompletionContext implements SQLCompletionContext {
        private final DBPDataSource dataSource;
        private final DBCExecutionContext executionContext;
        private final SQLSyntaxManager syntaxManager;
        private final SQLRuleManager ruleManager;
        private final boolean useShortNames;
        private final boolean useFqNames;
        private final boolean searchProcedures;

        SwingCompletionContext(
            @NotNull DBPDataSource dataSource,
            @NotNull DBCExecutionContext executionContext,
            @NotNull SQLSyntaxManager syntaxManager,
            @NotNull SQLRuleManager ruleManager
        ) {
            this.dataSource = dataSource;
            this.executionContext = executionContext;
            this.syntaxManager = syntaxManager;
            this.ruleManager = ruleManager;
            // SQLCompletionObjectNameFormKind.getFromPreferences reads these model settings of the connection
            DBPPreferenceStore preferences = dataSource.getContainer().getPreferenceStore();
            this.useShortNames = preferences.getBoolean(SQLModelPreferences.SQL_EDITOR_PROPOSAL_SHORT_NAME);
            this.useFqNames = preferences.getBoolean(SQLModelPreferences.SQL_EDITOR_PROPOSAL_ALWAYS_FQ);
            this.searchProcedures = SqlCompletionPopup.isShowProcedures();
        }

        @Override
        public DBPDataSource getDataSource() {
            return dataSource;
        }

        @Nullable
        @Override
        public DBCExecutionContext getExecutionContext() {
            return executionContext;
        }

        @Override
        public SQLSyntaxManager getSyntaxManager() {
            return syntaxManager;
        }

        @Override
        public SQLRuleManager getRuleManager() {
            return ruleManager;
        }

        @Override
        public boolean isUseFQNames() {
            return useFqNames;
        }

        @Override
        public boolean isReplaceWords() {
            return false;
        }

        @Override
        public boolean isShowServerHelp() {
            return false;
        }

        @Override
        public boolean isUseShortNames() {
            return useShortNames;
        }

        @Override
        public int getInsertCase() {
            return PROPOSAL_CASE_DEFAULT;
        }

        @Override
        public boolean isSearchProcedures() {
            return searchProcedures;
        }

        @Override
        public boolean isSearchInsideNames() {
            return SEARCH_INSIDE_NAMES;
        }

        @Override
        public boolean isSortAlphabetically() {
            return SORT_ALPHABETICALLY;
        }

        @Override
        public boolean isSearchGlobally() {
            return false;
        }

        @Override
        public boolean isHideDuplicates() {
            return false;
        }

        @Override
        public boolean isShowValues() {
            return false;
        }

        @Override
        public boolean isForceQualifiedColumnNames() {
            return false;
        }

        @Override
        public SQLCompletionProposalBase createProposal(
            @NotNull SQLCompletionRequest request,
            @NotNull String displayString,
            @NotNull String replacementString,
            int cursorPosition,
            @Nullable DBPImage image,
            @NotNull DBPKeywordType proposalType,
            @Nullable String description,
            @Nullable DBPNamedObject object,
            @NotNull Map<String, Object> params
        ) {
            // Used by the older analyzer only; kept functional as in the LSP completion context
            return new SQLCompletionProposalBase(request, displayString, replacementString, cursorPosition, image,
                proposalType, description, object, params);
        }
    }
}
