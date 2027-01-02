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

import org.antlr.v4.runtime.misc.Interval;
import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.ITypedRegion;
import org.eclipse.jface.text.TextUtilities;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.lsm.sql.impl.syntax.SQLStandardParser;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.parser.SQLParserContext;
import com.seizia.chromite.model.sql.parser.SQLParserPartitions;
import com.seizia.chromite.model.sql.parser.SQLScriptParser;
import com.seizia.chromite.model.stm.STMTreeNode;
import com.seizia.chromite.model.stm.STMTreeTermErrorNode;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * 자동완성이 읽을 PL/SQL 블록의 글: 커서가 블록 안에 있으면 그 블록 문장 전체를 찾고, 커서가 없는 선언을 공백으로 지운 글
 * (위치는 그대로)을 돌려준다({@link #find}). 이름만으로 루틴을 부르는 방언({@code SQLDialectFeatures.isRoutineCallByNameInBlocks},
 * Oracle과 그 방언을 물려받는 YashanDB)에서만 쓴다. 다른 방언에서는 본문 안의 문장 하나만 돌려준다({@link #findInnerStatement}).
 *
 * 설계:
 * <ul>
 *     <li>커서 문장은 스크립트 파서({@code SQLScriptParser.extractQueryAtPos})가 찾는다. 그 파서는 시작을 글자로 정한다: 빈 줄 뒤(기본 설정),
 *     {@code END}가 아직 없는 블록에서는 커서 줄에서 커서 앞 {@code ;} 뒤(한 줄의 두 문장). 블록 안에서는 그 자리가 문장 시작이 아니라서 블록의 뒷부분만 문장이 되었고,
 *     {@code END}가 아직 없는 블록은 문장을 돌려주지 않았다(블록 안 낱말은 값어치 있는 토큰으로 세지 않음). 실행의 문장 나누기도 같은 파서를 쓰므로
 *     파서는 그대로 두고, 자동완성만 블록 구조를 따라 문장을 다시 정한다.</li>
 *     <li>블록 구조는 문서의 분할(주석·문자열·따옴표 이름은 방언의 분할기가 나눈 그대로)에서 일반 SQL 부분의 낱말과 {@code ;}만 보고 센다.
 *     여는 것: 문장 첫 낱말 {@code DECLARE}·{@code BEGIN}, {@code CREATE … PROCEDURE|FUNCTION|PACKAGE [BODY]|TYPE BODY}의 {@code IS|AS},
 *     {@code CREATE … TRIGGER}의 {@code DECLARE}·{@code BEGIN}, 선언부의 {@code PROCEDURE|FUNCTION … IS|AS}, 실행부의 {@code BEGIN}·
 *     {@code DECLARE}·{@code IF}·{@code LOOP}·{@code CASE}(선언부에서는 {@code CASE}만). 닫는 것: {@code END}(뒤의 {@code IF}·{@code LOOP}·
 *     {@code CASE}·이름은 그 일부). 선언부는 같은 블록의 {@code BEGIN}에서 실행부가 된다. {@code IS|AS} 바로 뒤가 {@code LANGUAGE}·
 *     {@code EXTERNAL}이면 본문 없는 호출 명세, 서브프로그램 머리가 {@code ;}로 끝나면 앞선 선언이다. 줄에 {@code /}만 있으면(SQL*Plus의
 *     블록 끝, {@code SQLSlashLineRule}) 블록 밖으로 돌아간다. 그래서 커서 앞의 마지막 {@code /} 줄부터 세면 되고, 긴 스크립트에서도
 *     그 뒤만 읽는다.</li>
 *     <li>선언은 의미 분석 문법이 모두 읽지 못한다({@code SUBTYPE}, {@code NOT NULL}, 그 밖의 PL/SQL 선언). 읽지 못하는 선언 하나가 블록의 구문
 *     트리를 무너뜨려 블록 안 어디서도 완성이 되지 않았다. 그래서 두 글을 낸다({@link Block}): 쓴 그대로의 블록과, 선언부마다 커서가 없는
 *     선언을 공백으로 지운 블록. 먼저 쓴 그대로 분석하고, 문법이 블록을 읽지 못했을 때만({@link Block#isReadAt}: 커서 자리에 블록 규칙이 없거나
 *     선언 안에 오류 단말) 지운 글로 다시 분석한다. 읽히는 선언의 이름(값 자리의 지역 변수)은 그대로 쓰이고, 지운 글에서는 커서가 든
 *     선언(커서 질의, 초기값, 안쪽 서브프로그램)만 남는다. 선언 형태를 낱말로 골라 지우지 않고 문법의 판정을 따르므로 문법이 새 선언을 읽게
 *     되면 그대로 따라간다. 머리({@code CREATE PROCEDURE p(a NUMBER) IS}, 트리거의 {@code ON t})와 실행부는 그대로 두어 매개변수·
 *     {@code :NEW}의 뜻은 같다. 글자 수와 줄은 그대로이므로 위치와 교체 범위는 문서와 같다(문장 접두어를 지우는
 *     {@code SqlCompletionAnalysis.blankStatementPrefix}와 같은 방식).</li>
 *     <li>패키지 본문({@code CREATE PACKAGE BODY}, {@code CREATE TYPE BODY})은 문법에 규칙이 없다. 커서가 그 서브프로그램 안이면 그
 *     서브프로그램만, 초기화 부분({@code BEGIN})이면 본문 전체를 분석하고, 머리({@code PROCEDURE p(a NUMBER) IS},
 *     {@code CREATE PACKAGE BODY k IS})를 같은 길이의 {@code DECLARE}와 공백으로 바꿔 익명 블록으로 읽게 한다. 매개변수는 사라지지만 문장
 *     맨 앞의 이름 완성에는 쓰이지 않는다. 패키지 수준의 선언부에 커서가 있으면 전과 같다.</li>
 *     <li>{@code END}가 없는 블록은 커서 줄 끝까지를 문장으로 한다. 문서 끝까지 가면 뒤의 문장을 모두 블록 안으로 읽어 긴 스크립트에서 느려진다.
 *     분석할 글 뒤에는 열린 것을 닫는 낱말({@code END IF;}, {@code END;} …)을 붙인다. 문법은 글 끝에서 끝나는 블록도 받지만
 *     ({@code proceduralBlock}의 {@code EOF}), 완성 엔진이 글 끝 바로 앞의 이름을 값 자리로 읽어(괄호 붙은 함수, 테이블) {@code END}가 있는
 *     블록과 목록이 달랐다. 붙인 낱말은 문서에 없으므로 문장의 범위(위치·길이)는 문서의 것 그대로다.</li>
 *     <li>다른 방언은 문장 맨 앞의 이름으로 루틴을 부르지 않아 블록의 구조가 필요 없고, 문법은 입력 중인 문장이 든 본문을 잘 읽지 못한다
 *     ({@code SELECT l.| FROM t l}, {@code DELETE FROM t WHERE |}에 열이 없음). 그래서 {@link #findInnerStatement}는 커서 앞뒤의
 *     {@code ;}(본문의 첫 문장은 {@code BEGIN}) 사이만 떼어, 밖에 쓴 문장과 같은 제안을 얻는다. 배치가 있는 방언(SQL Server, Sybase)에서는 빈 줄도
 *     그 경계다: T-SQL 본문은 {@code ;} 없이 빈 줄로 문장을 나누는 일이 흔하고, 파서는 본문의 빈 줄에서 끊지 않는다. 실행은 문장 전체를 보낸다.</li>
 *     <li>T-SQL 모듈은 이름을 얻으려고 전체를 읽지 않는다: 문법이 긴 본문을 읽는 데 몇 초가 들고, {@code BEGIN} 없는 본문에서는 이름을 읽지도
 *     못한다. 매개변수는 머리에서({@link #findHeading}), 변수는 앞의 {@code DECLARE}에서 얻어 둘 다 스크립트의 {@code DECLARE}처럼 읽게 한다.
 *     {@code FROM} 뒤의 테이블 변수는 문법이 블록 안에서만 읽으므로 앞의 {@code DECLARE}와 떼어 낸 문장을 블록으로
 *     만들어 한 번 더 읽는다({@link #asBlock}).</li>
 *     <li>T-SQL에서는 {@code ;} 없이 문장을 이어 쓰는 일이 흔하다. 문장을 시작하는 낱말은 T-SQL의 예약어라서, 낱말의 차례만 보고 다음 문장의
 *     시작을 정한다({@link BatchStatement}). 구문 트리로 정하면 문법이 블록 안에서만 문장을 나누고, {@code ;} 없는 2,000문장에서 완성
 *     한 번에 몇 초가 들었다.</li>
 *     <li>커서가 블록 밖이면 아무것도 하지 않는다(일반 SQL과 다른 방언은 전과 같음). 알 수 없는 구조(복합 트리거)도 전과 같이 둔다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-16 최초 작성: 한 줄의 두 문장, 빈 줄이 있는 블록, {@code END}가 없는 블록, 문법이 읽지 못하는 선언이 있는 블록, 패키지 본문의
 *   서브프로그램에서도 블록 안 완성이 되게 함 (작업 429, docs/chromite/swing-sql-completion.md "PL/SQL 블록의 문장과 선언부")
 * - 2026-12-27 스크립트 파서가 닫힌 블록 안의 {@code ;} 뒤를 시작으로 보지 않게 되어 위 설명을 고침 (작업 862)
 * - 2026-12-27 {@link #findInnerStatement}: 다른 방언의 본문에서는 커서의 안쪽 문장만 분석. 커서 문장이 본문 전체가 되면서 SQLite 트리거와
 *   한 줄 본문에서 열 제안이 사라졌다 (작업 878, docs/chromite/swing-sql-completion.md "본문 안의 문장")
 * - 2026-12-28 {@link #findInnerStatement}: 배치가 있는 방언에서는 빈 줄에서도 끊고, 본문의 첫 문장은 머리와 함께 뗌. 커서 문장이 언제나 모듈 전체가
 *   되면서 {@code ;} 없이 빈 줄로 나눈 본문에서 제안이 사라졌다 (작업 963, docs/chromite/swing-sql-completion.md "본문 안의 문장")
 * - 2026-12-29 {@link #findHeading}, {@link #asBlock}: 2,000줄 T-SQL 본문의 완성에 4~8초가 들어, 모듈 전체 대신 머리와 {@code DECLARE}와
 *   커서의 문장만 읽게 함. 본문의 첫 문장은 머리 뒤에서 시작한다. MariaDB의 {@code BEGIN NOT ATOMIC} 뒤도 본문의 시작이다
 *   (작업 984, docs/chromite/swing-sql-completion.md "본문 안의 문장")
 * - 2026-12-29 {@link #findInnerStatement}: {@code IF … THEN}, {@code CASE} 문의 {@code THEN}, {@code ELSE}, {@code WHILE … DO} 뒤도 문장의 시작이다.
 *   {@link #withoutRelations}, {@link #addPieces}: 한 {@code DECLARE}에 테이블 변수나 커서 변수가 섞이면 문법이 어느 이름도 읽지 못하므로 이름마다
 *   나눠 준다. 문법을 고치면 모든 문장의 분석이 달라져 글에서 나눈다 (작업 1170, docs/chromite/swing-sql-completion.md "본문 안의 문장")
 * - 2026-12-29 형식 앞의 {@code AS}도 같은 까닭으로 글에서 지움. {@link #findTableVariables}: 테이블 변수의 선언을 하나씩 줌
 *   (작업 1239, docs/chromite/swing-sql-completion.md "본문 안의 문장")
 * - 2026-12-29 {@link Tokens}를 {@link SqlOpenBrackets}도 씀 (작업 1250)
 * - 2027-01-02 {@link #findInnerStatement}, {@link BatchStatement}: T-SQL 본문에서 {@code ;} 없이 이어 쓴 문장도 뗌. 커서 앞 문장의 이름이
 *   나왔다 (작업 1401, docs/chromite/swing-sql-completion.md "본문 안의 문장")
 * - 2027-01-02 {@link #findInnerStatement}: 모듈 밖의 T-SQL 스크립트에서도 {@code ;} 없이 이어 쓴 문장을 뗌. 둘째 문장부터 앞 문장의
 *   이름이 나왔다. 실행하는 글은 그대로 스크립트 파서가 정한다 (작업 1421, docs/chromite/swing-sql-completion.md "본문 안의 문장")
 */
final class SqlProceduralBlockText {

    private static final Log log = Log.getLog(SqlProceduralBlockText.class);

    private enum Kind {
        /** Declaration section: DECLARE, or the IS / AS of a routine, package (body) or type body */
        DECLARATIONS,
        /** A subprogram heading in a declaration section, before its IS / AS or the ";" of a forward declaration */
        HEADING,
        /** Executable section and the constructs in it that END closes (IF, LOOP, CASE) */
        BODY
    }

    private static final class Frame {
        Kind kind;
        // Of a declaration section: where its current declaration starts, and whether its first word is still to come
        int declarationStart;
        boolean firstWord = true;
        // Of a heading: open parentheses of its parameter list
        int parens;
        // Of a declaration section opened by a call specification (IS LANGUAGE ..., AS EXTERNAL ...): no body follows
        boolean callSpecification;
        // Of a subprogram declared in a declaration section: where its heading starts and where its IS / AS ends
        int headingStart = -1;
        int headingEnd = -1;
        // Of an executable section or construct: the words that close it
        @NotNull
        String end = CLOSE_BLOCK;

        Frame(@NotNull Kind kind, int declarationStart) {
            this.kind = kind;
            this.declarationStart = declarationStart;
        }
    }

    /** What CREATE starts at the top level */
    private enum Header {
        NONE, ROUTINE, PACKAGE, TRIGGER, OTHER
    }

    private static final String WORD_CREATE = "CREATE";
    private static final String WORD_IF = "IF";
    private static final String WORD_LOOP = "LOOP";
    private static final String WORD_LANGUAGE = "LANGUAGE";
    private static final String WORD_EXTERNAL = "EXTERNAL";
    // What closes an open construct after the caret line of an unclosed block. CASE (a statement or an expression) takes
    // END alone (proceduralCase); a declaration section gets an empty executable section.
    private static final String CLOSE_BLOCK = "END;";
    private static final String CLOSE_IF = "END IF;";
    private static final String CLOSE_LOOP = "END LOOP;";
    private static final String CLOSE_DECLARATIONS = "BEGIN NULL; END;";
    // The words after BEGIN that belong to it, not to the first statement of the body
    private static final Set<String> BEGIN_SUFFIXES = Set.of("ATOMIC", "TRY", "CATCH", "TRAN", "TRANSACTION");
    private static final String WORD_NOT = "NOT";
    // The words after a BEGIN that END does not close (T-SQL)
    private static final Set<String> BEGIN_WITHOUT_END = Set.of("TRAN", "TRANSACTION", "DISTRIBUTED", "CONVERSATION", "DIALOG");
    private static final Set<String> BLOCK_END_SUFFIXES = Set.of("TRY", "CATCH");
    private static final String WORD_THEN = "THEN";
    private static final String WORD_ELSE = "ELSE";
    private static final Set<String> WORDS_ELSE_IF = Set.of("ELSEIF", "ELSIF");
    private static final String WORD_WHEN = "WHEN";
    private static final String WORD_DO = "DO";
    private static final Set<String> WORDS_LOOP_HEADING = Set.of("WHILE", "FOR");
    // What a T-SQL DECLARE makes besides variables of a data type
    private static final String WORD_TABLE = "TABLE";
    private static final String WORD_CURSOR = "CURSOR";
    private static final String WORD_RETURNS = "RETURNS";
    private static final Set<String> AFTER_DECLARED_NAME = Set.of(",", ";", SQLConstants.KEYWORD_DECLARE);
    // The heading of a T-SQL module: CREATE, ALTER or CREATE OR ALTER, and what is defined
    private static final Set<String> WORDS_DEFINE = Set.of(WORD_CREATE, "OR", "ALTER");
    private static final Set<String> WORDS_ROUTINE = Set.of("PROC", SQLConstants.KEYWORD_PROCEDURE, SQLConstants.KEYWORD_FUNCTION);
    private static final String WORD_TRIGGER = "TRIGGER";
    private static final String WORD_RETURN = "RETURN";
    // Before the AS of EXECUTE AS, which does not end a heading
    private static final Set<String> WORDS_EXECUTE = Set.of("EXEC", "EXECUTE");
    // What follows the type of a parameter
    private static final Set<String> AFTER_PARAMETER_TYPE = Set.of(
        "=", "NOT", "NULL", "VARYING", "OUT", "OUTPUT", "READONLY", "WITH", "FOR", SQLConstants.KEYWORD_AS);
    // The longest word read (NONEDITIONABLE): longer words are names, skipped without a copy
    private static final int MAX_KEYWORD_LENGTH = 14;

    private SqlProceduralBlockText() {
    }

    /**
     * The block statement holding the caret.
     *
     * @param query                the block as written (a package body's heading read as DECLARE, an unclosed block closed)
     * @param withoutDeclarations  the same with the declarations that do not hold the caret blanked, or null when there
     *                             are none
     * @param declarations         those declarations, as ranges of the statement text (start, end)
     */
    record Block(@NotNull SQLQuery query, @Nullable SQLQuery withoutDeclarations, @NotNull List<int[]> declarations) {

        /**
         * Whether the grammar read the block as written around a position of the statement text: a procedural block holds
         * the position and none of the declarations holds an error. Otherwise a declaration the grammar does not know
         * broke the block's structure (an error node in it, or the block body read as plain tokens), and the block is
         * analyzed without its declarations.
         */
        boolean isReadAt(@NotNull STMTreeNode root, int position) {
            boolean inBlock = false;
            for (STMTreeNode node = root; node != null; ) {
                inBlock |= node.getNodeKindId() == SQLStandardParser.RULE_proceduralBlock;
                STMTreeNode next = null;
                for (int i = 0; i < node.getChildCount() && next == null; i++) {
                    Interval interval = node.getChildNode(i).getRealInterval();
                    if (interval.a <= position && position <= interval.b + 1 && interval.a >= 0) {
                        next = node.getChildNode(i);
                    }
                }
                node = next;
            }
            return inBlock && !hasErrorInDeclarations(root);
        }

        private boolean hasErrorInDeclarations(@NotNull STMTreeNode node) {
            if (node instanceof STMTreeTermErrorNode) {
                int start = node.getRealInterval().a;
                for (int[] declaration : declarations) {
                    if (start >= declaration[0] && start < declaration[1]) {
                        return true;
                    }
                }
                return false;
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                if (hasErrorInDeclarations(node.getChildNode(i))) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * The block statement holding the caret, or null when the caret is not inside a block (or the block's structure is
     * not one this reads).
     */
    @Nullable
    static Block find(@NotNull SQLParserContext context, int caret) {
        IDocument document = context.getDocument();
        try {
            return new Scan(context, document, caret).run();
        } catch (BadLocationException e) {
            log.debug(e);
            return null;
        }
    }

    /**
     * A statement inside a body.
     *
     * @param query        null when nothing is written at the caret between two statements of the body
     * @param inBlock      whether a BEGIN stands before it: only then does the grammar read the names declared around it
     * @param declarations in a dialect with batches, the statements of the body before it that hold a DECLARE, from that word on
     */
    record InnerStatement(@Nullable SQLQuery query, boolean inBlock, @NotNull List<SQLQuery> declarations) {
    }

    /**
     * The statement holding the caret inside the body of a routine, trigger or block: from the ";" or BEGIN before the caret
     * to the ";" after it. The statement itself when it has no body before the caret. In a dialect with batches the parser's
     * statement is the whole module, and its body often has no ";": where the settings let a blank line end a statement, it
     * bounds the inner one too, and the body's first statement starts after the heading. Statements with nothing between them
     * are told apart by their words ({@link BatchStatement}), also outside a module, where the parser's statement holds all of
     * them. Only for reading names: what is executed is always the parser's statement.
     */
    @NotNull
    static InnerStatement findInnerStatement(@NotNull SQLParserContext context, @NotNull SQLQuery statement, int caret) {
        IDocument document = context.getDocument();
        String text = document.get();
        // The length also counts a GO after the statement, its text does not
        int statementEnd = Math.min(
            text.length(), statement.getOffset() + Math.min(statement.getLength(), statement.getOriginalText().length()));
        if (statementEnd > statement.getOffset() && text.charAt(statementEnd - 1) == ';') {
            // The statement's own end
            statementEnd--;
        }
        InnerStatement itself = new InnerStatement(statement, false, List.of());
        boolean batches = context.getSyntaxManager().getBatchDelimiters().length > 0;
        boolean blankLines = batches && context.getSyntaxManager().getStatementDelimiterMode().useBlankLine;
        boolean ended = false;
        if (caret > statementEnd) {
            if (!batches) {
                return itself;
            }
            // Behind the last statement of a module: that one goes on unless something ended it
            String behind = text.substring(statementEnd, Math.min(caret, text.length()));
            ended = behind.startsWith(";") || blankLines && behind.indexOf('\n') != behind.lastIndexOf('\n');
            caret = statementEnd;
        }
        Heading heading = batches ? findHeading(context, statement) : null;
        // Several statements of a script without a ";" between them are one statement to the script parser
        boolean script = batches && !heading.module();
        int headingEnd = batches ? heading.end() : -1;
        // With the caret in the heading, the statement is the heading with the first one of the body
        int start = script ? statement.getOffset() : headingEnd <= caret ? headingEnd : -1;
        int end = -1;
        boolean closed = false;
        boolean afterBegin = false;
        boolean smart = context.getSyntaxManager().getStatementDelimiterMode().useSmart;
        int brackets = 0;
        boolean inBlock = false;
        // The first word of the part being read, and the CASEs open in it
        String firstWord = "";
        int firstWordEnd = -1;
        int cases = 0;
        // The first DECLARE of the part being read: in front of it may stand the heading of the module
        int declareStart = -1;
        // The statements of T-SQL need no ";" between them
        BatchStatement batchStatement = batches && start >= 0 ? new BatchStatement("") : null;
        List<SQLQuery> declarations = new ArrayList<>();
        try {
            int offset = Math.max(statement.getOffset(), start);
            while (offset < statementEnd && end < 0) {
                ITypedRegion region = TextUtilities.getPartition(document, SQLParserPartitions.SQL_PARTITIONING, offset, false);
                int regionEnd = Math.min(statementEnd, region.getOffset() + region.getLength());
                if (regionEnd <= offset) {
                    break;
                }
                if (batchStatement != null && !IDocument.DEFAULT_CONTENT_TYPE.equals(region.getType())
                    && !SQLParserPartitions.CONTENT_TYPE_SQL_COMMENT.equals(region.getType())
                    && !SQLParserPartitions.CONTENT_TYPE_SQL_MULTILINE_COMMENT.equals(region.getType())) {
                    batchStatement.previous = "'";
                }
                // Strings, comments and quoted names hold no word and no ";" of the statement
                for (int i = IDocument.DEFAULT_CONTENT_TYPE.equals(region.getType()) ? offset : regionEnd; i < regionEnd; i++) {
                    char c = text.charAt(i);
                    int newStart = -1;
                    // The word that starts the new part, where it is one of the part
                    String opening = "";
                    if (batchStatement != null && !Scan.isWordPart(c) && !Character.isWhitespace(c)) {
                        batchStatement.previous = String.valueOf(c);
                    }
                    if (c == ';') {
                        if (i >= caret) {
                            end = i;
                            closed = true;
                            break;
                        }
                        newStart = i + 1;
                        afterBegin = false;
                    } else if (c == '(') {
                        brackets++;
                    } else if (c == ')') {
                        brackets = Math.max(0, brackets - 1);
                    } else if (c == ':' && i == firstWordEnd && (i + 1 >= regionEnd || text.charAt(i + 1) != '=')) {
                        // The label of a loop
                        firstWord = "";
                    } else if (blankLines && c == '\n' && isBlankLineBefore(text, i)
                        && (!smart || isStatementStart(context, text, i + 1, statementEnd))) {
                        if (i < caret) {
                            newStart = i + 1;
                            afterBegin = false;
                        } else if (brackets == 0) {
                            end = text.lastIndexOf('\n', i - 1);
                            break;
                        }
                    } else if (Scan.isWordPart(c)) {
                        int wordStart = i;
                        while (i + 1 < regionEnd && Scan.isWordPart(text.charAt(i + 1))) {
                            i++;
                        }
                        if (batchStatement != null && brackets == 0 && (i + 1 < caret || wordStart >= caret)) {
                            String word = text.substring(wordStart, i + 1).toUpperCase(Locale.ENGLISH);
                            boolean opens = batchStatement.isEndedBy(word, text, i + 1);
                            if (opens && wordStart > caret) {
                                end = wordStart;
                                break;
                            }
                            // The code below reads what follows a BEGIN
                            if (opens && !(word.equals(SQLConstants.BLOCK_BEGIN) && i + 1 < caret)) {
                                boolean separator = BatchStatement.SEPARATORS.contains(word);
                                newStart = separator ? i + 1 : wordStart;
                                opening = separator ? "" : word;
                            }
                        }
                        // The word at the caret is being typed
                        if (i + 1 < caret) {
                            String word = text.substring(wordStart, i + 1).toUpperCase(Locale.ENGLISH);
                            boolean begin = word.equals(SQLConstants.BLOCK_BEGIN);
                            inBlock |= begin;
                            // BEGIN as the first word may start a transaction
                            begin &= wordStart > statement.getOffset() || statement.isCompound();
                            if (begin || afterBegin && BEGIN_SUFFIXES.contains(word)) {
                                newStart = i + 1;
                            }
                            // BEGIN NOT ATOMIC
                            afterBegin = begin || afterBegin && word.equals(WORD_NOT);
                            if (firstWord.isEmpty()) {
                                firstWord = word;
                                firstWordEnd = i + 1;
                            }
                            if (word.equals(SQLConstants.KEYWORD_CASE)) {
                                cases++;
                            } else if (word.equals(SQLConstants.BLOCK_END)) {
                                cases = Math.max(0, cases - 1);
                            } else if (!batches && opensStatements(word, firstWord, cases)) {
                                newStart = i + 1;
                            }
                            if (batches && newStart < 0 && declareStart < 0 && word.equals(SQLConstants.KEYWORD_DECLARE)) {
                                declareStart = wordStart;
                            }
                        }
                    }
                    if (newStart >= 0) {
                        if (declareStart >= 0) {
                            SQLQuery declaration = new SQLQuery(
                                context.getDataSource(), text.substring(declareStart, newStart), declareStart, newStart - declareStart);
                            declaration.setHasVariableKeyword(true);
                            declarations.add(declaration);
                        }
                        start = newStart;
                        declareStart = -1;
                        brackets = 0;
                        firstWord = opening;
                        if (!opening.isEmpty()) {
                            firstWordEnd = i + 1;
                        }
                        cases = 0;
                        if (opening.equals(SQLConstants.KEYWORD_DECLARE)) {
                            declareStart = newStart;
                        }
                        if (batches && opening.isEmpty()) {
                            batchStatement = new BatchStatement(batchStatement == null ? "" : batchStatement.previous);
                        }
                    }
                }
                offset = regionEnd;
            }
        } catch (BadLocationException e) {
            log.debug(e);
            return itself;
        }
        if (start < 0) {
            if (!batches || end < 0) {
                return itself;
            }
            // The heading of a module with the first statement of its body
            start = statement.getOffset();
        }
        if (script && !inBlock) {
            if (start == statement.getOffset() && end < 0) {
                return itself;
            }
            // Behind its ";" the last statement is still the one at the caret, as when it stands alone
            closed |= ended && end < 0 && statementEnd < text.length() && text.charAt(statementEnd) == ';';
            ended = false;
        }
        if (end < 0) {
            end = statementEnd;
        }
        while (start < end && Character.isWhitespace(text.charAt(start))) {
            start++;
        }
        if (ended || start >= end || start > caret) {
            return new InnerStatement(null, inBlock, declarations);
        }
        // As the script parser gives it: the length counts the ";", the text does not hold it
        SQLQuery query = new SQLQuery(context.getDataSource(), text.substring(start, end), start, end - start + (closed ? 1 : 0));
        query.setEndsWithDelimiter(closed);
        return new InnerStatement(query, inBlock, declarations);
    }

    /**
     * The statement of a T-SQL body being read word by word, to find where the next one starts without a ";". The words that
     * start a statement are reserved in T-SQL, so each one starts a new statement unless the one before still lacks it
     * (the SELECT of an INSERT, the SET of an UPDATE) or the words around it make it a part of a clause.
     */
    private static final class BatchStatement {
        /**
         * Words between two statements
         */
        static final Set<String> SEPARATORS = Set.of(WORD_ELSE, SQLConstants.BLOCK_END, "TRY", "CATCH");
        private static final Set<String> STARTS = Set.of(
            SQLConstants.KEYWORD_DECLARE, SQLConstants.BLOCK_BEGIN, "WHILE", "PRINT", "RETURN", "THROW", "RAISERROR", "WAITFOR", "GOTO",
            "BREAK", "CONTINUE", "COMMIT", "ROLLBACK", "TRUNCATE", "OPEN", "CLOSE", "DEALLOCATE");
        private static final Set<String> QUERIES = Set.of("SELECT", "INSERT", "UPDATE", "DELETE", "MERGE");
        private static final Set<String> BEFORE_SELECT = Set.of("UNION", "ALL", "EXCEPT", "INTERSECT", "FOR");
        // FOR UPDATE, the branches of a MERGE, BULK INSERT
        private static final Set<String> BEFORE_CHANGE = Set.of("FOR", "THEN", "BULK");
        private static final Set<String> PERMISSIONS = Set.of("GRANT", "DENY", "REVOKE");
        private static final Set<String> INSERT_ROWS = Set.of("VALUES", "DEFAULT", "SELECT", "EXEC", "EXECUTE");
        private static final Set<String> CHANGED_KINDS = Set.of(
            "TABLE", "VIEW", "INDEX", "PROC", "PROCEDURE", "FUNCTION", "TRIGGER", "SEQUENCE", "SYNONYM", "TYPE", "STATISTICS");

        // The word that says what the statement is; of a WITH the one behind its list
        private String kind = "";
        // The word, character or string read last
        private String previous;
        // Whether the INSERT has its rows, the UPDATE its SET, the GRANT its names
        private boolean complete;
        private int cases;

        BatchStatement(@NotNull String previous) {
            this.previous = previous;
        }

        /**
         * Reads a word outside brackets.
         *
         * @return whether the statement ends before it: it starts the next one, or is one of the {@link #SEPARATORS}
         */
        boolean isEndedBy(@NotNull String word, @NotNull String text, int end) {
            boolean ended = !previous.equals(".") && !previous.equals("@") && startsNext(word, text, skipBlanks(text, end));
            boolean first = kind.isEmpty();
            if (ended || first || kind.equals("WITH") && QUERIES.contains(word)) {
                kind = word;
                complete = false;
                cases = 0;
            } else if (word.equals(SQLConstants.KEYWORD_CASE)) {
                cases++;
            } else if (word.equals(SQLConstants.BLOCK_END)) {
                cases = Math.max(0, cases - 1);
            } else if (kind.equals("INSERT")) {
                complete |= INSERT_ROWS.contains(word);
            } else if (PERMISSIONS.contains(kind)) {
                complete |= word.equals("TO") || word.equals("FROM");
            } else {
                complete |= word.equals("SET");
            }
            previous = word;
            return ended && (!first || SEPARATORS.contains(word));
        }

        private boolean startsNext(@NotNull String word, @NotNull String text, int behind) {
            if (isWaiting(PERMISSIONS)) {
                return false;
            }
            String next = text.substring(behind, skipWord(text, behind)).toUpperCase(Locale.ENGLISH);
            return switch (word) {
                case WORD_ELSE -> cases == 0;
                case SQLConstants.BLOCK_END -> cases == 0 && !next.equals("CONVERSATION");
                // Not WITH GRANT OPTION
                case "GRANT", "DENY", "REVOKE" -> !previous.equals("WITH");
                case "TRY", "CATCH" -> previous.equals(SQLConstants.BLOCK_END);
                // Not DROP TABLE IF EXISTS t
                case "IF" -> !next.equals("EXISTS") || isBracketAt(text, skipBlanks(text, behind + next.length()));
                // A list of queries, not WITH (NOLOCK) or WITH RECOMPILE
                case "WITH" -> {
                    int nameEnd = skipBlanks(text, skipWord(text, behind));
                    yield nameEnd > behind && (isBracketAt(text, nameEnd) && !isBracketAt(text, behind)
                        || text.substring(nameEnd, skipWord(text, nameEnd)).equalsIgnoreCase(SQLConstants.KEYWORD_AS));
                }
                case "SELECT" -> !BEFORE_SELECT.contains(previous) && !isWaiting(Set.of("INSERT", "WITH"));
                case "EXEC", "EXECUTE" -> !isWaiting(Set.of("INSERT"));
                case "INSERT" -> !BEFORE_CHANGE.contains(previous) && !kind.equals("WITH");
                // Not INNER MERGE JOIN
                case "MERGE" -> !kind.equals("WITH") && !next.equals("JOIN");
                // Not ON DELETE CASCADE, not IF UPDATE(column) of a trigger
                case "UPDATE", "DELETE" -> !BEFORE_CHANGE.contains(previous) && !kind.equals("WITH") && !isBracketAt(text, behind)
                    && !(previous.equals("ON") && (kind.equals(WORD_CREATE) || kind.equals("ALTER")));
                case "SET" -> !previous.equals("UPDATE") && !isWaiting(Set.of("UPDATE")) && !kind.equals("ALTER");
                // ALTER TABLE t ALTER COLUMN c, ALTER TABLE t DROP CONSTRAINT c
                case WORD_CREATE, "ALTER", "DROP" -> !kind.equals("ALTER") || CHANGED_KINDS.contains(next);
                // OFFSET 5 ROWS FETCH NEXT 5 ROWS ONLY
                case "FETCH" -> !previous.equals("ROWS") && !previous.equals("ROW");
                default -> STARTS.contains(word);
            };
        }

        private static boolean isBracketAt(@NotNull String text, int offset) {
            return offset < text.length() && text.charAt(offset) == '(';
        }

        private boolean isWaiting(@NotNull Set<String> kinds) {
            return kinds.contains(kind) && !complete;
        }

        private static int skipBlanks(@NotNull String text, int offset) {
            while (offset < text.length() && Character.isWhitespace(text.charAt(offset))) {
                offset++;
            }
            return offset;
        }

        private static int skipWord(@NotNull String text, int offset) {
            while (offset < text.length() && Scan.isWordPart(text.charAt(offset))) {
                offset++;
            }
            return offset;
        }
    }

    /**
     * Whether a word ends the heading of a control statement, so that a statement follows it: the THEN of IF and of a CASE
     * statement, ELSE between statements, the DO of WHILE and FOR. By the first word of the part, as THEN and ELSE also stand
     * in a CASE expression and in MERGE.
     */
    private static boolean opensStatements(@NotNull String word, @NotNull String firstWord, int openCases) {
        return switch (word) {
            case WORD_THEN -> switch (firstWord) {
                case WORD_IF, WORD_WHEN -> openCases == 0;
                case SQLConstants.KEYWORD_CASE -> openCases == 1;
                default -> openCases == 0 && WORDS_ELSE_IF.contains(firstWord);
            };
            case WORD_ELSE -> firstWord.equals(WORD_ELSE);
            case WORD_DO -> WORDS_LOOP_HEADING.contains(firstWord);
            default -> false;
        };
    }

    /**
     * A name of a T-SQL DECLARE.
     *
     * @param typeStart where its type stands
     * @param as        whether an AS stands before the type
     * @param relation  whether the type is TABLE or CURSOR
     */
    private record DeclaredName(@NotNull String name, int start, int end, int typeStart, boolean as, boolean relation, boolean table) {
    }

    /**
     * The names of a DECLARE.
     *
     * @param start where the DECLARE stands
     * @param end   where the last name's declaration ends
     */
    private record DeclaredNames(int start, int end, @NotNull List<DeclaredName> names) {
        /**
         * Whether the grammar reads it as it is written. It knows no AS before a type, no cursor variable, and a table variable
         * only alone in its DECLARE; the names from there on are not read.
         */
        boolean isReadAsWritten() {
            return names.stream().noneMatch(name -> name.as() || name.relation() && !(name.table() && names.size() == 1));
        }
    }

    /**
     * The first DECLARE between the offsets that the grammar can't read as it is written, or null
     */
    @Nullable
    private static DeclaredNames findDeclaredNames(@NotNull SQLParserContext context, int from, int to) throws BadLocationException {
        DeclaredNames declared = findDeclaredNames(context, from, to, SQLConstants.KEYWORD_DECLARE);
        while (declared != null && declared.isReadAsWritten()) {
            declared = findDeclaredNames(context, declared.end(), to, SQLConstants.KEYWORD_DECLARE);
        }
        return declared;
    }

    /**
     * The first names between the offsets that are declared as T-SQL variables after the keyword, or null
     */
    @Nullable
    private static DeclaredNames findDeclaredNames(
        @NotNull SQLParserContext context,
        int from,
        int to,
        @NotNull String keyword
    ) throws BadLocationException {
        String text = context.getDocument().get();
        Tokens tokens = new Tokens(context.getDocument(), from, to);
        boolean more = tokens.next();
        while (more) {
            if (!tokens.word.equals(keyword)) {
                more = tokens.next();
                continue;
            }
            int start = tokens.start;
            List<DeclaredName> names = new ArrayList<>();
            do {
                more = tokens.next();
                if (!more || tokens.word.charAt(0) != '@') {
                    break;
                }
                int nameStart = tokens.start;
                int end = tokens.end;
                String name = text.substring(nameStart, end);
                more = tokens.next();
                boolean as = more && tokens.word.equals(SQLConstants.KEYWORD_AS);
                if (as) {
                    end = tokens.end;
                    more = tokens.next();
                }
                boolean table = more && tokens.word.equals(WORD_TABLE);
                boolean relation = table || more && tokens.word.equals(WORD_CURSOR);
                int typeStart = more ? tokens.start : end;
                int brackets = 0;
                while (more && (brackets > 0
                    || !AFTER_DECLARED_NAME.contains(tokens.word)
                    && !(tokens.start > typeStart && SQLScriptParser.isStatementStart(context, tokens.word)))
                ) {
                    if (tokens.word.equals("(")) {
                        brackets++;
                    } else if (tokens.word.equals(")")) {
                        brackets--;
                    }
                    end = tokens.end;
                    more = tokens.next();
                    if (relation && brackets == 0 && !tokens.word.equals("(")) {
                        // The next statement may follow without a ";"
                        break;
                    }
                }
                if (brackets > 0) {
                    // Still being written
                    end = to;
                }
                names.add(new DeclaredName(name, nameStart, end, Math.min(typeStart, end), as, relation, table));
            } while (more && tokens.word.equals(","));
            if (!names.isEmpty()) {
                return new DeclaredNames(start, names.getLast().end(), names);
            }
        }
        return null;
    }

    /**
     * A T-SQL DECLARE as the script variables read it: without the table variables, which are none, without the type of a
     * cursor variable and without the AS before a type. Every other character stays where it is. A DECLARE of nothing but table
     * variables goes as a whole where a statement follows it: the grammar reads none behind it. The statement itself where the
     * caret is still in the first DECLARE.
     */
    @NotNull
    static SQLQuery withoutRelations(@NotNull SQLParserContext context, @NotNull SQLQuery statement, int caret) {
        int start = statement.getOffset();
        String text = statement.getOriginalText();
        char[] chars = text.toCharArray();
        // Where a statement follows a DECLARE that has nothing but table variables
        int from = 0;
        try {
            int end = start + text.length();
            DeclaredNames declared = findDeclaredNames(context, start, end, SQLConstants.KEYWORD_DECLARE);
            if (declared == null || declared.end() >= caret) {
                return statement;
            }
            while (declared != null && declared.end() < caret) {
                boolean named = false;
                int previousEnd = -1;
                for (DeclaredName name : declared.names()) {
                    if (previousEnd >= 0 && (name.table() || !named)) {
                        // The comma before it
                        Tokens comma = new Tokens(context.getDocument(), previousEnd, name.start());
                        comma.next();
                        Arrays.fill(chars, comma.start - start, comma.end - start, ' ');
                    }
                    int nameEnd = name.start() + name.name().length();
                    if (name.relation()) {
                        Arrays.fill(chars, (name.table() ? name.start() : nameEnd) - start, name.end() - start, ' ');
                    } else if (name.as()) {
                        Arrays.fill(chars, nameEnd - start, name.typeStart() - start, ' ');
                    }
                    named |= !name.table();
                    previousEnd = name.end();
                }
                if (!named) {
                    int behind = declared.end() - start;
                    if (behind < text.length() && text.charAt(behind) == ';') {
                        behind++;
                    }
                    if (!text.substring(behind).isBlank()) {
                        Arrays.fill(chars, declared.start() - start, behind, ' ');
                        if (new String(chars, from, behind - from).isBlank()) {
                            from = behind;
                        }
                    }
                }
                declared = findDeclaredNames(context, declared.end(), end, SQLConstants.KEYWORD_DECLARE);
            }
        } catch (BadLocationException e) {
            log.debug(e);
            return statement;
        }
        while (from > 0 && start + from < caret && Character.isWhitespace(chars[from])) {
            // The grammar reads nothing where the statement starts with a blank
            from++;
        }
        if (from == 0) {
            return new SQLQuery(context.getDataSource(), new String(chars), statement, false);
        }
        SQLQuery behind = new SQLQuery(
            context.getDataSource(), new String(chars, from, chars.length - from), start + from, statement.getLength() - from);
        behind.setEndsWithDelimiter(statement.isEndsWithDelimiter());
        return behind;
    }

    /**
     * A piece of the text {@link #asBlock} makes, with the offset it has in the script
     */
    private record Piece(int offset, @NotNull String text) {
    }

    /**
     * Adds a part of a block: each name of a DECLARE the grammar can't read as a whole ({@link DeclaredNames}) with a DECLARE
     * of its own, the text around it as it is.
     */
    private static void addPieces(
        @NotNull SQLParserContext context,
        int offset,
        @NotNull String text,
        int caret,
        @NotNull List<Piece> pieces
    ) throws BadLocationException {
        int end = offset + text.length();
        int from = offset;
        DeclaredNames declared;
        while (from < end && (declared = findDeclaredNames(context, from, end)) != null && declared.end() < caret) {
            addPiece(from, text.substring(from - offset, declared.start() - offset), pieces);
            for (DeclaredName name : declared.names()) {
                addPiece(name.start(), getDeclaration(name, text, offset), pieces);
            }
            from = declared.end();
        }
        addPiece(from, text.substring(from - offset), pieces);
    }

    /**
     * A name of a DECLARE with a DECLARE of its own, as the grammar reads it
     *
     * @param offset where the text starts
     */
    @NotNull
    private static String getDeclaration(@NotNull DeclaredName name, @NotNull String text, int offset) {
        return SQLConstants.KEYWORD_DECLARE + ' ' + name.name() + ' ' + text.substring(name.typeStart() - offset, name.end() - offset);
    }

    /**
     * The table variables a part of a script declares before the caret, each as a DECLARE of its own. With the heading of a
     * function also the table it returns.
     */
    @NotNull
    static List<String> findTableVariables(@NotNull SQLParserContext context, int from, int to, int caret) {
        List<String> tables = new ArrayList<>();
        String text = context.getDocument().get();
        try {
            for (String keyword : List.of(WORD_RETURNS, SQLConstants.KEYWORD_DECLARE)) {
                DeclaredNames declared = findDeclaredNames(context, from, to, keyword);
                while (declared != null && declared.end() < caret) {
                    for (DeclaredName name : declared.names()) {
                        if (name.table()) {
                            tables.add(getDeclaration(name, text, 0));
                        }
                    }
                    declared = findDeclaredNames(context, declared.end(), to, keyword);
                }
            }
        } catch (BadLocationException e) {
            log.debug(e);
        }
        return tables;
    }

    private static void addPiece(int offset, @NotNull String text, @NotNull List<Piece> pieces) {
        if (!text.isBlank()) {
            pieces.add(new Piece(offset, text));
        }
    }

    /**
     * The inner statement of a T-SQL block behind the statements that declare names before it, in a block of its own: only in
     * a block does the grammar read a table variable, and the whole module takes seconds for a long body.
     * Each stands at its own offset with blanks between them, or in front of it where a DECLARE takes more room than in the
     * script ({@link #addPieces}). An END whose BEGIN is not in the text gets one in front, and the block stays open where more
     * than its END follows.
     */
    @NotNull
    static SQLQuery asBlock(@NotNull SQLParserContext context, @NotNull InnerStatement inner, int caret) {
        SQLQuery query = Objects.requireNonNull(inner.query());
        List<SQLQuery> parts = new ArrayList<>(inner.declarations());
        parts.add(query);
        List<Piece> pieces = new ArrayList<>();
        int blocks = 0;
        int open = 0;
        boolean closed = false;
        String previous = "";
        try {
            for (SQLQuery part : parts) {
                int partStart = part.getOffset();
                char[] text = part.getText().toCharArray();
                // Where an ELSE belongs to an IF before the text
                boolean elseAhead = true;
                Tokens tokens = new Tokens(context.getDocument(), partStart, partStart + text.length);
                while (tokens.next()) {
                    String word = tokens.word;
                    closed = false;
                    if (word.equals(SQLConstants.BLOCK_END)) {
                        elseAhead = open == 0;
                        if (open > 0) {
                            open--;
                        } else {
                            blocks++;
                            closed = true;
                        }
                    } else if (word.equals(SQLConstants.BLOCK_BEGIN) || word.equals(SQLConstants.KEYWORD_CASE)) {
                        open++;
                        elseAhead = false;
                    } else if (elseAhead && word.equals(WORD_ELSE)) {
                        Arrays.fill(text, tokens.start - partStart, tokens.end - partStart, ' ');
                        elseAhead = false;
                    } else {
                        if (previous.equals(SQLConstants.BLOCK_BEGIN) && BEGIN_WITHOUT_END.contains(word)) {
                            open--;
                        }
                        elseAhead &= previous.equals(SQLConstants.BLOCK_END) && BLOCK_END_SUFFIXES.contains(word);
                    }
                    previous = word;
                }
                addPieces(context, partStart, new String(text), caret, pieces);
            }
        } catch (BadLocationException e) {
            log.debug(e);
        }
        if (!closed) {
            blocks++;
        }
        // From the last piece on, as the text at the caret must stay where it is
        int start = query.getOffset() + query.getText().length();
        StringBuilder text = new StringBuilder();
        String begin = SQLConstants.BLOCK_BEGIN + ' ';
        for (Piece piece : pieces.reversed()) {
            int length = piece.text().length();
            int offset = Math.min(piece.offset(), start - length - (text.isEmpty() ? 0 : 1));
            if (offset < blocks * begin.length() && !text.isEmpty()) {
                // No room for the first declarations: the heading in front of them was shorter than what they took more
                break;
            }
            text.insert(0, piece.text() + " ".repeat(start - offset - length));
            start = offset;
        }
        String before = begin.repeat(Math.min(blocks, start / begin.length()));
        int blockStart = start - before.length();
        SQLQuery block = new SQLQuery(
            context.getDataSource(), before + text, blockStart, query.getOffset() + query.getLength() - blockStart);
        block.setEndsWithDelimiter(query.isEndsWithDelimiter());
        return block;
    }

    /**
     * The heading of a T-SQL module.
     *
     * @param module     whether the statement creates or changes a procedure, function or trigger
     * @param end        where the body starts: after the AS, and after the RETURN of a function without a block; -1 when the
     *                   statement is no module or its heading has no AS
     * @param parameters the parameters as the script's DECLARE would have them, at their own offsets; null without any
     */
    record Heading(boolean module, int end, @Nullable SQLQuery parameters) {
    }

    /**
     * Reads the heading of a T-SQL procedure, function or trigger. Of a parameter only the name and the type are taken: a
     * default value, OUTPUT and READONLY are nothing a DECLARE has.
     */
    @NotNull
    static Heading findHeading(@NotNull SQLParserContext context, @NotNull SQLQuery statement) {
        int start = statement.getOffset();
        IDocument document = context.getDocument();
        int length = Math.min(statement.getLength(), statement.getOriginalText().length());
        Tokens tokens = new Tokens(document, start, Math.min(document.getLength(), start + length));
        StringBuilder declare = new StringBuilder(SQLConstants.KEYWORD_DECLARE);
        int end = -1;
        try {
            boolean defines = false;
            while (tokens.next() && WORDS_DEFINE.contains(tokens.word)) {
                defines = true;
            }
            boolean trigger = tokens.word.equals(WORD_TRIGGER);
            if (!defines || !trigger && !WORDS_ROUTINE.contains(tokens.word)) {
                return new Heading(false, -1, null);
            }
            boolean function = tokens.word.equals(SQLConstants.KEYWORD_FUNCTION);
            int brackets = 0;
            // The brackets the parameters are in: a procedure may have none; -1 behind the parameters
            int list = trigger ? -1 : 0;
            boolean nameAhead = true;
            boolean inType = false;
            String previous = "";
            while (end < 0 && tokens.next()) {
                String word = tokens.word;
                boolean ofParameter = word.charAt(0) == '@' && nameAhead && brackets == list;
                if (ofParameter) {
                    if (declare.length() > SQLConstants.KEYWORD_DECLARE.length()) {
                        declare.append(',');
                    }
                    nameAhead = false;
                    inType = true;
                } else if (word.equals("(")) {
                    brackets++;
                    if (list == 0 && nameAhead) {
                        list = brackets;
                    }
                } else if (word.equals(")")) {
                    brackets--;
                    if (brackets < list) {
                        list = -1;
                        inType = false;
                    }
                } else if (word.equals(",") && brackets == list) {
                    nameAhead = true;
                    inType = false;
                } else if (AFTER_PARAMETER_TYPE.contains(word)) {
                    if (!word.equals(SQLConstants.KEYWORD_AS)) {
                        inType = false;
                    } else if (previous.startsWith("@")) {
                        // @p AS int
                        previous = word;
                        continue;
                    } else if (brackets == 0 && !WORDS_EXECUTE.contains(previous)) {
                        end = tokens.end;
                        inType = false;
                    }
                }
                if (inType) {
                    declare.append(" ".repeat(Math.max(0, tokens.start - start - declare.length())));
                    declare.append(document.get(), tokens.start, tokens.end);
                }
                previous = word;
            }
            if (function && end >= 0 && tokens.next() && tokens.word.equals(WORD_RETURN)) {
                end = tokens.end;
            }
        } catch (BadLocationException e) {
            log.debug(e);
            return new Heading(true, -1, null);
        }
        if (declare.length() == SQLConstants.KEYWORD_DECLARE.length()) {
            return new Heading(true, end, null);
        }
        SQLQuery parameters = new SQLQuery(context.getDataSource(), declare.toString(), start, declare.length());
        parameters.setHasVariableKeyword(true);
        return new Heading(true, end, parameters);
    }

    /**
     * The words, names and single characters of a part of a script, without blanks, comments and strings
     */
    static final class Tokens {
        private final IDocument document;
        private final String text;
        private final int limit;
        private int offset;
        private int regionEnd;
        // The token read last: in upper case, with the @ of a variable and the quotes of a name
        String word = "";
        int start;
        int end;

        Tokens(@NotNull IDocument document, int offset, int limit) {
            this.document = document;
            this.text = document.get();
            this.offset = offset;
            this.regionEnd = offset;
            this.limit = limit;
        }

        boolean next() throws BadLocationException {
            while (offset < limit) {
                start = offset;
                if (offset >= regionEnd) {
                    ITypedRegion region = TextUtilities.getPartition(document, SQLParserPartitions.SQL_PARTITIONING, offset, false);
                    regionEnd = Math.min(limit, Math.max(offset + 1, region.getOffset() + region.getLength()));
                    if (!IDocument.DEFAULT_CONTENT_TYPE.equals(region.getType())) {
                        offset = regionEnd;
                        if (SQLParserPartitions.CONTENT_TYPE_SQL_QUOTED.equals(region.getType())) {
                            return read();
                        }
                        continue;
                    }
                }
                offset++;
                if (isNamePart(text.charAt(start))) {
                    while (offset < regionEnd && isNamePart(text.charAt(offset))) {
                        offset++;
                    }
                }
                if (!Character.isWhitespace(text.charAt(start))) {
                    return read();
                }
            }
            word = "";
            return false;
        }

        private boolean read() {
            end = offset;
            word = text.substring(start, end).toUpperCase(Locale.ENGLISH);
            return true;
        }

        private static boolean isNamePart(char c) {
            return c == '@' || Scan.isWordPart(c);
        }
    }

    /**
     * Whether the first word from the offset on, after blanks and comments, starts a statement, as the smart mode of blank
     * lines asks
     */
    private static boolean isStatementStart(@NotNull SQLParserContext context, @NotNull String text, int from, int end)
        throws BadLocationException {
        int offset = from;
        while (offset < end) {
            ITypedRegion region = TextUtilities.getPartition(context.getDocument(), SQLParserPartitions.SQL_PARTITIONING, offset, false);
            int regionEnd = Math.min(end, region.getOffset() + region.getLength());
            if (IDocument.DEFAULT_CONTENT_TYPE.equals(region.getType())) {
                while (offset < regionEnd && Character.isWhitespace(text.charAt(offset))) {
                    offset++;
                }
                if (offset < regionEnd) {
                    int wordEnd = offset + 1;
                    while (wordEnd < regionEnd && Scan.isWordPart(text.charAt(offset)) && Scan.isWordPart(text.charAt(wordEnd))) {
                        wordEnd++;
                    }
                    return SQLScriptParser.isStatementStart(context, text.substring(offset, wordEnd));
                }
            } else if (!SQLParserPartitions.CONTENT_TYPE_SQL_COMMENT.equals(region.getType())
                && !SQLParserPartitions.CONTENT_TYPE_SQL_MULTILINE_COMMENT.equals(region.getType())) {
                return false;
            }
            offset = Math.max(regionEnd, offset + 1);
        }
        return false;
    }

    /**
     * Whether the line that ends at the line feed is blank and is not the first line
     */
    private static boolean isBlankLineBefore(@NotNull String text, int lineFeed) {
        int i = lineFeed - 1;
        while (i >= 0 && text.charAt(i) != '\n' && Character.isWhitespace(text.charAt(i))) {
            i--;
        }
        return i >= 0 && text.charAt(i) == '\n';
    }

    private static final class Scan {
        private final SQLParserContext context;
        private final IDocument document;
        private final String text;
        private final int caret;
        private final Deque<Frame> stack = new ArrayDeque<>();
        private final List<int[]> blanks = new ArrayList<>();

        // Top level: whether the next word starts a statement, what CREATE started and how far its heading is read
        private boolean statementStart = true;
        private Header header = Header.NONE;
        private boolean headerKindRead;
        private int headerParens;
        private int createOffset = -1;
        // A compound trigger since the last "/" line: its timing point sections are not read
        private boolean unknownStructure;
        // Start of the outermost construct now open, and whether it is a package body or type body
        private int blockStart = -1;
        private boolean packageBody;
        // Number of constructs left open when the analyzed statement's END is read: 0, or 1 for a subprogram of a package
        private int closeDepth;
        // End of the heading of the analyzed block (its IS / AS, DECLARE or BEGIN): a package body's or its subprogram's
        // is read as DECLARE
        private int headingEnd = -1;
        private boolean caretSeen;
        // The last word was END (END IF, END LOOP and END CASE close one construct, not two)
        private boolean afterEnd;
        // After the outermost END that follows the caret: where the statement ends unless a label or ";" comes next
        private int closedAt = -1;
        // The caret is not inside a block: the editor's own statement is used
        private boolean outside;

        Scan(@NotNull SQLParserContext context, @NotNull IDocument document, int caret) {
            this.context = context;
            this.document = document;
            this.text = document.get();
            this.caret = caret;
        }

        @Nullable
        Block run() throws BadLocationException {
            int length = text.length();
            int offset = lastSlashLineBefore(caret);
            while (offset < length) {
                ITypedRegion region = TextUtilities.getPartition(document, SQLParserPartitions.SQL_PARTITIONING, offset, false);
                int regionEnd = Math.min(length, region.getOffset() + region.getLength());
                if (regionEnd <= offset) {
                    break;
                }
                if (IDocument.DEFAULT_CONTENT_TYPE.equals(region.getType())) {
                    int end = scanCode(offset, regionEnd);
                    if (outside) {
                        return null;
                    }
                    if (end >= 0) {
                        return result(end, true);
                    }
                } else if (!caretSeen && regionEnd > caret && !markCaret()) {
                    // The caret is inside a string, comment or quoted name: the structure is the one before it
                    return null;
                }
                offset = regionEnd;
            }
            if (!caretSeen && !markCaret()) {
                return null;
            }
            if (closedAt >= 0) {
                return result(closedAt, true);
            }
            // No END closed the block before the end of the text
            return result(unclosedEnd(length), false);
        }

        /**
         * Reads the words and semicolons of one plain SQL region. Returns the end of the block statement once its last END
         * (and the ";" after it) is read after the caret, otherwise -1.
         */
        private int scanCode(int from, int to) {
            int i = from;
            while (i < to) {
                char c = text.charAt(i);
                if (Character.isLetter(c) || c == '_') {
                    int start = i;
                    while (i < to && isWordPart(text.charAt(i))) {
                        i++;
                    }
                    // The word at the caret is being typed: the structure is the one before it
                    if (!caretSeen && i >= caret && !markCaret()) {
                        return -1;
                    }
                    if (closedAt >= 0) {
                        // A label after the block's last END; another word ends the statement before it
                        if (!afterEnd) {
                            return closedAt;
                        }
                        afterEnd = false;
                        closedAt = i;
                        continue;
                    }
                    if (i - start <= MAX_KEYWORD_LENGTH) {
                        word(text.substring(start, i).toUpperCase(Locale.ENGLISH), start, i);
                    } else {
                        afterEnd = false;
                        statementStart = false;
                    }
                    continue;
                }
                if (Character.isWhitespace(c)) {
                    if (c == '\n' && stack.isEmpty() && !isInBlockHeading() && isBlankLineAhead(i, to)
                        && context.getSyntaxManager().getStatementDelimiterMode().useBlankLine) {
                        // A blank line ends a statement outside blocks (the script parser's blank-line delimiter)
                        statementStart = true;
                    }
                    i++;
                    continue;
                }
                if (!caretSeen && i >= caret && !markCaret()) {
                    return -1;
                }
                if (c == '/' && isSlashLine(i)) {
                    if (caretSeen) {
                        // SQL*Plus block end after the caret: the block was not closed before it
                        return closedAt >= 0 ? closedAt : lineStart(i);
                    }
                    reset();
                } else if (c == ';') {
                    if (closedAt >= 0) {
                        return i + 1;
                    }
                    semicolon(i);
                } else {
                    if (closedAt >= 0) {
                        return closedAt;
                    }
                    afterEnd = false;
                    if (c == '<' && i + 1 < to && text.charAt(i + 1) == '<') {
                        // A label (<<name>>) is not the first word of a statement
                        int labelEnd = text.indexOf(">>", i + 2);
                        if (labelEnd > 0 && labelEnd < to && (caretSeen || labelEnd + 2 <= caret)) {
                            i = labelEnd + 2;
                            continue;
                        }
                    } else if (c == '(' || c == ')') {
                        int delta = c == '(' ? 1 : -1;
                        if (!stack.isEmpty() && stack.peek().kind == Kind.HEADING) {
                            stack.peek().parens += delta;
                        } else if (stack.isEmpty()) {
                            headerParens += delta;
                        }
                    }
                }
                i++;
            }
            return -1;
        }

        private void word(@NotNull String word, int start, int end) {
            boolean wasEnd = afterEnd;
            afterEnd = false;
            Frame top = stack.peek();
            if (top == null) {
                topLevelWord(word, start, end);
                return;
            }
            switch (top.kind) {
                case HEADING -> {
                    if (top.parens <= 0 && (word.equals(SQLConstants.KEYWORD_IS) || word.equals(SQLConstants.KEYWORD_AS))) {
                        // The nested subprogram's declarations, or its call specification
                        top.kind = Kind.DECLARATIONS;
                        top.declarationStart = end;
                        top.headingEnd = end;
                        top.firstWord = true;
                    }
                }
                case DECLARATIONS -> {
                    boolean first = top.firstWord;
                    top.firstWord = false;
                    if (top.callSpecification) {
                        return;
                    }
                    if (first && (word.equals(WORD_LANGUAGE) || word.equals(WORD_EXTERNAL))) {
                        top.callSpecification = true;
                    } else if (word.equals(SQLConstants.BLOCK_BEGIN)) {
                        closeDeclaration(top, start);
                        top.kind = Kind.BODY;
                    } else if (word.equals(SQLConstants.BLOCK_END)) {
                        // The end of a package (body) or type body without an initialization section
                        closeDeclaration(top, start);
                        pop(end);
                    } else if (word.equals(SQLConstants.KEYWORD_CASE)) {
                        // A CASE expression of an initial value or a cursor query
                        push(Kind.BODY, end);
                    } else if (word.equals(SQLConstants.KEYWORD_PROCEDURE) || word.equals(SQLConstants.KEYWORD_FUNCTION)) {
                        push(Kind.HEADING, end).headingStart = start;
                    }
                }
                case BODY -> {
                    switch (word) {
                        case SQLConstants.BLOCK_BEGIN -> push(Kind.BODY, end);
                        case SQLConstants.KEYWORD_DECLARE -> push(Kind.DECLARATIONS, end);
                        case SQLConstants.KEYWORD_CASE, WORD_IF, WORD_LOOP -> {
                            if (!wasEnd) {
                                push(Kind.BODY, end).end = word.equals(WORD_IF) ? CLOSE_IF : word.equals(WORD_LOOP) ? CLOSE_LOOP : CLOSE_BLOCK;
                            }
                        }
                        case SQLConstants.BLOCK_END -> {
                            pop(end);
                            afterEnd = true;
                        }
                        default -> {
                        }
                    }
                }
            }
        }

        private void topLevelWord(@NotNull String word, int start, int end) {
            // A block or CREATE also starts a statement as the first word of its line: the line before may be one without
            // a delimiter (SQL*Plus SET SERVEROUTPUT ON, a statement ended by a blank line in another delimiter mode)
            boolean opener = word.equals(SQLConstants.KEYWORD_DECLARE) || word.equals(SQLConstants.BLOCK_BEGIN)
                || word.equals(WORD_CREATE);
            boolean first = statementStart || (opener && !isInBlockHeading() && isFirstOnLine(start));
            statementStart = false;
            if (first && opener) {
                header = Header.NONE;
                headerKindRead = false;
                headerParens = 0;
                switch (word) {
                    case SQLConstants.KEYWORD_DECLARE -> open(Kind.DECLARATIONS, start, end);
                    case SQLConstants.BLOCK_BEGIN -> open(Kind.BODY, start, end);
                    default -> {
                        header = Header.OTHER;
                        createOffset = start;
                    }
                }
                return;
            }
            if (header == Header.NONE || header == Header.OTHER && headerKindRead) {
                return;
            }
            if (!headerKindRead) {
                switch (word) {
                    case "OR", "REPLACE", "EDITIONABLE", "NONEDITIONABLE", "EDITIONING" -> {
                    }
                    case SQLConstants.KEYWORD_PROCEDURE, SQLConstants.KEYWORD_FUNCTION -> {
                        header = Header.ROUTINE;
                        headerKindRead = true;
                    }
                    // A type body is read as a package body; a type specification has no block (TYPE t AS OBJECT)
                    case "PACKAGE" -> {
                        header = Header.PACKAGE;
                        headerKindRead = true;
                    }
                    case "BODY" -> {
                        header = Header.PACKAGE;
                        headerKindRead = true;
                    }
                    case "TYPE" -> header = Header.OTHER;
                    case "TRIGGER" -> {
                        header = Header.TRIGGER;
                        headerKindRead = true;
                    }
                    default -> headerKindRead = true;
                }
                return;
            }
            switch (header) {
                case ROUTINE, PACKAGE -> {
                    if (headerParens <= 0 && (word.equals(SQLConstants.KEYWORD_IS) || word.equals(SQLConstants.KEYWORD_AS))) {
                        open(Kind.DECLARATIONS, createOffset, end);
                    }
                }
                case TRIGGER -> {
                    if (word.equals(SQLConstants.KEYWORD_DECLARE)) {
                        open(Kind.DECLARATIONS, createOffset, end);
                    } else if (word.equals(SQLConstants.BLOCK_BEGIN)) {
                        open(Kind.BODY, createOffset, end);
                    } else if (word.equals("COMPOUND")) {
                        unknownStructure = true;
                        header = Header.OTHER;
                    }
                }
                default -> {
                }
            }
        }

        private boolean isInBlockHeading() {
            return header == Header.ROUTINE || header == Header.PACKAGE || header == Header.TRIGGER;
        }

        /** Opens the outermost construct of a statement. */
        private void open(@NotNull Kind kind, int statementOffset, int end) {
            packageBody = header == Header.PACKAGE;
            header = Header.NONE;
            blockStart = statementOffset;
            headingEnd = end;
            blanks.clear();
            push(kind, end);
        }

        @NotNull
        private Frame push(@NotNull Kind kind, int end) {
            Frame frame = new Frame(kind, end);
            stack.push(frame);
            return frame;
        }

        private void pop(int end) {
            stack.pop();
            if (stack.size() == closeDepth && caretSeen) {
                closedAt = end;
                afterEnd = true;
            } else if (stack.isEmpty()) {
                afterEnd = true;
            }
        }

        private void semicolon(int offset) {
            afterEnd = false;
            Frame top = stack.peek();
            if (top == null) {
                statementStart = true;
                header = Header.NONE;
                return;
            }
            if (top.kind == Kind.HEADING && top.parens <= 0 || top.kind == Kind.DECLARATIONS && top.callSpecification) {
                // A forward declaration (PROCEDURE p(x NUMBER);) or the end of a call specification: one declaration of
                // the section below, or the whole statement at the top level
                stack.pop();
                top = stack.peek();
                if (top == null) {
                    statementStart = true;
                    if (caretSeen) {
                        closedAt = offset + 1;
                    }
                    return;
                }
            }
            if (top.kind == Kind.DECLARATIONS && !top.callSpecification) {
                closeDeclaration(top, offset + 1);
                top.declarationStart = offset + 1;
            }
        }

        /** The declaration from its start to {@code end} is blanked unless the caret is in it. */
        private void closeDeclaration(@NotNull Frame section, int end) {
            closeDeclaration(section, end, false);
        }

        /**
         * @param caretAtEnd whether a caret at {@code end} is in the declaration (the text stops there), not after its ";"
         */
        private void closeDeclaration(@NotNull Frame section, int end, boolean caretAtEnd) {
            int start = section.declarationStart;
            if (end > start && !(caret >= start && (caret < end || caretAtEnd && caret == end))) {
                blanks.add(new int[]{start, end});
            }
        }

        private void reset() {
            stack.clear();
            statementStart = true;
            header = Header.NONE;
            blockStart = -1;
            packageBody = false;
            unknownStructure = false;
        }

        /**
         * The caret is reached. Returns false (the scan stops, the editor's statement is used as before) when the caret is
         * outside any block, in a top-level call specification, or in a structure this does not read.
         */
        private boolean markCaret() {
            caretSeen = true;
            Frame top = stack.peek();
            outside = top == null || blockStart < 0 || unknownStructure || (stack.size() == 1 && top.callSpecification);
            if (!outside && packageBody && stack.peekLast().kind == Kind.DECLARATIONS) {
                // In a package body's declarations: only inside one of its subprograms, which is analyzed on its own
                // (the grammar reads no package body). Its heading, read as DECLARE, opens the block and its END ends it.
                Frame subprogram = stack.size() >= 2 ? (Frame) stack.toArray()[stack.size() - 2] : null;
                if (subprogram == null || subprogram.headingStart < 0 || subprogram.headingEnd < 0 || subprogram.callSpecification) {
                    outside = true;
                } else {
                    blockStart = subprogram.headingStart;
                    headingEnd = subprogram.headingEnd;
                    closeDepth = 1;
                }
            }
            return !outside;
        }

        /** End of an unclosed block statement: the caret's line, not the rest of the script the block would swallow. */
        private int unclosedEnd(int length) {
            int lineEnd = text.indexOf('\n', caret);
            return lineEnd < 0 ? length : lineEnd;
        }

        @NotNull
        private Block result(int end, boolean closed) {
            for (Frame frame : stack) {
                if (frame.kind == Kind.DECLARATIONS && !frame.callSpecification) {
                    // Sections still open where the statement text stops: their last declaration may end at the caret
                    closeDeclaration(frame, end, true);
                }
            }
            char[] chars = text.substring(blockStart, end).toCharArray();
            if (packageBody) {
                // The package (or type) body's heading, or the subprogram's: DECLARE in its place, so the grammar reads an
                // anonymous block (the subprogram's parameters are not known there; names at a statement start do not
                // need them)
                for (int k = 0; k < headingEnd - blockStart; k++) {
                    if (chars[k] != '\n' && chars[k] != '\r') {
                        chars[k] = ' ';
                    }
                }
                SQLConstants.KEYWORD_DECLARE.getChars(0, SQLConstants.KEYWORD_DECLARE.length(), chars, 0);
            }
            String closing = closed ? "" : closingWords(end);
            SQLQuery query = query(new String(chars) + closing, end, closed);
            List<int[]> declarations = new ArrayList<>();
            for (int[] blank : blanks) {
                int from = Math.max(blank[0], blockStart);
                int to = Math.min(blank[1], end);
                if (from >= to) {
                    continue;
                }
                declarations.add(new int[]{from - blockStart, to - blockStart});
                for (int k = from; k < to; k++) {
                    char c = chars[k - blockStart];
                    if (c != '\n' && c != '\r') {
                        chars[k - blockStart] = ' ';
                    }
                }
            }
            return new Block(query, declarations.isEmpty() ? null : query(new String(chars) + closing, end, closed), declarations);
        }

        /** The words added after an unclosed block are not in the document: the statement's range stays the document's. */
        @NotNull
        private SQLQuery query(@NotNull String statement, int end, boolean closed) {
            SQLQuery query = new SQLQuery(context.getDataSource(), statement, blockStart, end - blockStart);
            query.setEndsWithDelimiter(closed && text.charAt(end - 1) == ';');
            return query;
        }

        /**
         * The words that close what is still open after the caret line of an unclosed block, innermost first. The grammar
         * reads a block that stops at the end of the text ({@code proceduralBlock} ends with EOF), but the completion
         * engine then reads a name right before the end as a value (functions with parentheses, tables) rather than a
         * call at a statement start; closed, the block completes as one with its END. Nothing is added inside a
         * subprogram heading or a call specification, which have no executable section to close. A declaration being
         * written gets its ";".
         */
        @NotNull
        private String closingWords(int end) {
            StringBuilder words = new StringBuilder();
            int open = stack.size() - closeDepth;
            for (Frame frame : stack) {
                if (open-- <= 0) {
                    break;
                }
                if (frame.kind == Kind.HEADING || frame.callSpecification) {
                    return "";
                }
                words.append('\n');
                if (frame.kind == Kind.DECLARATIONS) {
                    // The declaration being written ends first
                    if (!text.substring(Math.min(frame.declarationStart, end), end).isBlank()) {
                        words.append(';');
                    }
                    words.append(CLOSE_DECLARATIONS);
                } else {
                    words.append(frame.end);
                }
            }
            return words.toString();
        }

        /** Start of the line after the last line before the caret that holds only "/" (outside comments and strings). */
        private int lastSlashLineBefore(int position) {
            int lineEnd = lineStart(Math.min(position, text.length()));
            while (lineEnd > 0) {
                int lineStart = lineStart(lineEnd - 1);
                int slash = onlySlash(lineStart, lineEnd - 1);
                if (slash >= 0 && IDocument.DEFAULT_CONTENT_TYPE.equals(getContentType(slash))) {
                    return lineEnd;
                }
                lineEnd = lineStart;
            }
            return 0;
        }

        @NotNull
        private String getContentType(int offset) {
            try {
                return TextUtilities.getContentType(document, SQLParserPartitions.SQL_PARTITIONING, offset, false);
            } catch (BadLocationException e) {
                return SQLParserPartitions.CONTENT_TYPE_SQL_COMMENT;
            }
        }

        /** The offset of the "/" when the text from {@code from} to {@code to} is only that and spaces, otherwise -1. */
        private int onlySlash(int from, int to) {
            int slash = -1;
            for (int k = from; k < to; k++) {
                char c = text.charAt(k);
                if (c == '/' && slash < 0) {
                    slash = k;
                } else if (!Character.isWhitespace(c)) {
                    return -1;
                }
            }
            return slash;
        }

        private boolean isSlashLine(int slash) {
            return onlySlash(lineStart(slash), lineEnd(slash)) == slash;
        }

        private boolean isFirstOnLine(int offset) {
            for (int k = offset - 1; k >= 0; k--) {
                char c = text.charAt(k);
                if (c == '\n') {
                    return true;
                }
                if (!Character.isWhitespace(c)) {
                    return false;
                }
            }
            return true;
        }

        private int lineStart(int offset) {
            return text.lastIndexOf('\n', offset - 1) + 1;
        }

        private int lineEnd(int offset) {
            int end = text.indexOf('\n', offset);
            return end < 0 ? text.length() : end;
        }

        /** Whether only spaces and tabs follow this line feed up to the next one (inside the same plain SQL region). */
        private boolean isBlankLineAhead(int lineFeed, int to) {
            for (int k = lineFeed + 1; k < to; k++) {
                char c = text.charAt(k);
                if (c == '\n') {
                    return true;
                }
                if (!Character.isWhitespace(c)) {
                    return false;
                }
            }
            return false;
        }

        private static boolean isWordPart(char c) {
            return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#';
        }
    }
}
