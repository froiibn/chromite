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

import com.seizia.chromite.model.sql.exec.SQLQuestionedStatements;
import com.seizia.chromite.model.sql.exec.SQLReadOnlyCheck;
import com.seizia.chromite.model.sql.exec.SQLScriptBatches;
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import com.seizia.chromite.ui.swing.internal.QueryCommandMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPDataSourcePermission;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.sql.SQLSyntaxManager;
import com.seizia.chromite.registry.confirmation.ConfirmationConstants;

import javax.swing.*;
import java.awt.*;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 쿼리 창(F5)의 실행 전 안전 확인: 연결의 "스크립트 실행 제한", 읽기 전용 연결의 변경 문 거절과 데이터를 잃을 수 있는 문(WHERE 없는 UPDATE/DELETE, TRUNCATE, DROP)의 확인.
 *
 * 설계:
 * <ul>
 *     <li>실행 제한: SWT {@code SQLEditor.processQueries}처럼 연결(또는 연결 종류)이 {@link DBPDataSourcePermission#PERMISSION_EXECUTE_SCRIPTS}를
 *     막으면 쿼리 창의 실행을 모두 거절한다. 실행 명령(F5, 커서 위치 문장, 커서부터, 행 수, 식)과 문장 수로 나누면 위험한 문도 한 문장씩
 *     실행할 수 있어 제한이 의미가 없으므로 명령과 문장 수에 관계없이 막는다. 연결하기 전에 EDT에서 검사한다.</li>
 *     <li>위험한 문: 판단은 모델의 파서 도우미({@link SQLQuery#isDeleteUpdateDangerous()}, {@link SQLQuery#isTruncate()},
 *     {@link SQLQuery#isDropDangerous()})를 쓴다. JSQLParser가 읽지 못하는 DROP(DATABASE, USER 등)은 SWT 편집기처럼 LSM 파서로 찾는다
 *     ({@link SQLReadOnlyCheck#isDrop}). TRUNCATE는 WHERE 없는 DELETE와 같이 모든 행을 지우고 MySQL·MariaDB·Oracle에서는 되돌릴 수 없어
 *     같은 확인(위험한 SQL)으로 묻는다. 연결의 방언으로 나눈 문장이 필요하므로 실행 준비 Job에서 나눈 뒤에 검사하고,
 *     실행 전체에서 한 번만 묻고 위험한 문 목록(줄 번호, 종류, 문장)을 보여 준다(SWT는 문장마다 물었다).
 *     SQL Server처럼 배치 구분자({@code GO})가 있는 방언은 실행 요소가 배치 단위로 합쳐져 있어({@link SQLScriptBatches}) 그대로 파서에 넘기면
 *     여러 문장이라 판단하지 못한다. 그래서 그런 방언은 배치를 다시 문장으로 나눠 검사한다({@link SQLReadOnlyCheck#getStatements}).</li>
 *     <li>설정: SWT와 같은 설정 키({@link ConfirmationConstants#CONFIRM_DANGER_SQL_KEY}, {@link ConfirmationConstants#CONFIRM_DROP_SQL_KEY})를
 *     플랫폼 설정 저장소에 두고 값의 뜻도 SWT 확인 대화상자와 같게 한다. SWT의 "다시 묻지 않음"은 {@code always}(또는 {@code never})를 저장했고
 *     두 값 모두 묻지 않고 실행했으며, 그 밖의 값(비어 있음, {@code prompt})은 물었다. 새 키를 만들지 않은 것은 모델에 이미 있는 상수와
 *     확인 등록({@code model.sql}의 {@code com.seizia.chromite.confirmations})을 그대로 쓰기 위해서다. 기본값은 묻기이고
 *     Options 대화상자(General ▸ Query editor)에서 켜고 끈다. 값을 읽고 쓰는 규칙은 다른 확인 질문과 함께 {@link ConfirmationAnswers}에 있다.
 *     이 질문에는 "다시 묻지 않음"을 두지 않는다(사용자 결정 D8).</li>
 *     <li>읽기 전용 연결: SWT {@code SQLEditor.processQueries}처럼 데이터나 개체를 바꾸는 문장이 하나라도 있으면 실행 전체를 거절한다
 *     ({@link #checkReadOnly}). 연결의 읽기 전용은 JDBC {@code setReadOnly}로만 전해지는데 SQL Server 드라이버는 그것을 무시하고
 *     Oracle 드라이버는 막지 않아 서버가 쓰기와 DDL을 실행했다. 판단({@link SQLReadOnlyCheck#isWriting})은 위험한 문과 같은 두 파서에
 *     GRANT·REVOKE·DENY를 더한 것이고, 그 밖의 문장(프로시저 호출, 블록 등)은 SWT처럼 서버로 보낸다: 불린 프로시저가 하는 일은 읽기 전용
 *     설정이 막을 수 없다(사용자 결정 2026-12-02). 세션을 읽기·쓰기로 바꾸는 문장도 자기 거절 글로 거절한다(결정 2026-12-12).
 *     판단과 거절 글({@link SQLReadOnlyCheck#getRefusal})은 모델에 있어 SQL 스크립트 작업도 같은 것을 쓴다(앱 변경 234). 쿼리 창은 실행 전체를
 *     거절하고, 작업은 그 문장만 거절한다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/swing-sql-exec-safety.md)
 * - 2026-11-07 DROP DATABASE 등 JSQLParser가 읽지 못하는 DROP을 놓치던 것을 고침(LSM 파서로도 찾음), TRUNCATE도 물음
 *   (docs/chromite/swing-sql-exec-safety.md "DROP 판단의 근본 원인")
 * - 2026-11-08 {@code @include}로 읽은 파일의 문장도 끼우기 전에 검사하고, 목록에 파일 이름을 붙임(줄 번호는 그 파일의 줄)
 *   (docs/chromite/swing-query-commands.md "@include")
 * - 2026-12-02 {@link #checkReadOnly}: 읽기 전용 연결에서 데이터나 개체를 바꾸는 문장을 보내기 전에 거절(SWT에 있던 검사, 앱 변경 213,
 *   docs/chromite/swing-sql-exec-safety.md "읽기 전용 연결의 변경 문 거절")
 * - 2026-12-02 거절 글을 {@code editor_sql_read_only_refused}로 따로 둠(사용자 결정, 전에는 실행 제한 글을 빌려 씀)
 * - 2026-12-02 읽기 전용 연결에서 GRANT·REVOKE·DENY도 거절({@code isPermissionStatement}, 사용자 결정). 프로시저 호출과 블록은 그대로 서버로 보냄
 * - 2026-12-02 첫 낱말 앞의 공백과 주석을 정규식 대신 한 번 훑어 건너뜀({@code skipSpaceAndComments}). 반복 안에 반복이 있는 정규식이
 *   긴 공백이나 블록 주석의 열기·닫기가 길게 이어진 글에서 지수 시간 되짚기를 할 수 있었다(CodeQL java/redos). 판단은 같다
 * - 2026-12-05 읽기 전용 판단(쓰는 문장, DROP, GRANT·REVOKE·DENY, 배치 다시 나누기)과 거절 글을 모델의 {@link SQLReadOnlyCheck}와
 *   {@code ModelSQLMessages.model_sql_exec_read_only_refused}로 옮김. SQL 스크립트 작업도 같은 판단을 쓰게 하기 위해서다. 쿼리 창의 동작은 같다
 *   (앱 변경 234, docs/chromite/swing-sql-exec-safety.md "SQL 스크립트 작업의 읽기 전용 연결")
 * - 2026-12-12 {@link #checkReadOnly}: 세션을 읽기·쓰기로 바꾸는 문장도 거절({@link SQLReadOnlyCheck#getRefusal}). 쿼리 창, Query Library 예약
 *   실행, 조회 쿼리가 그 문장을 보내 세션이 읽기·쓰기가 되고 뒤의 프로시저 호출이 썼다(앱 변경 326, docs/chromite/swing-sql-exec-safety.md
 *   "읽기·쓰기 전환을 모든 경로에서 거절")
 * - 2026-12-15 설정 값 읽기·쓰기를 {@link ConfirmationAnswers}로 옮김(끝내기·드라이버 다운로드 질문과 같은 규칙, 동작은 같음, 앱 변경 384)
 * - 2026-12-25 UPDATE·DELETE 질문이 바뀔 행의 수와 처음 몇 행을 보임: 문장마다 묻는 연결 종류의 질문({@link #confirmUpdateOrDelete})과 실행이 WHERE
 *   없는 UPDATE·DELETE 하나일 때의 질문 (docs/chromite/swing-sql-exec-safety.md "바뀔 행 미리 보기")
 * - 2026-12-26 두 질문이 되돌리기 스크립트의 확인란을 보이고 저장한 스크립트를 돌려줌. 문장마다 묻는 연결 종류의 질문에는 여러 문장의 실행일 때
 *   모두 실행 단추를 더함({@link #confirmStatement}은 UPDATE·DELETE가 아닌 문장의 질문) (docs/chromite/undo-script.md)
 * - 2026-12-26 엔진의 질문 둘이 연결 이름을 입력하게 함. 위험한 문 질문은 그 앞의 보통 질문으로 두고, 되돌리기 스크립트는 문장 바로 앞의
 *   질문이 묻는다 (작업 721, docs/chromite/production-protection.md)
 * - 2026-12-26 {@link #checkReadOnly}: 연결 유형의 쓰기 허용 시간 밖도 거절({@link SQLReadOnlyCheck#isRefusing}) (작업 722,
 *   docs/chromite/production-protection.md "쓰기 허용 시간")
 * - 2026-12-26 목록 줄이 주 문장이 아니라 WHERE 없는 문장의 종류를 적음: WITH 안의 DELETE를 "WHERE 절이 없는 SELECT"로 적었다 (작업 733,
 *   docs/chromite/swing-sql-exec-safety.md "WITH 안의 WHERE 없는 문장")
 * - 2026-12-27 {@code @ai}가 만든 UPDATE·DELETE의 질문({@link #confirmCommandStatement}) (작업 767, docs/chromite/undo-script.md "@ai")
 * - 2026-12-28 블록 안의 위험한 문과 구분자 없이 이어 쓴 T-SQL의 위험한 문도 물음({@link SQLQuestionedStatements}). 전에는 묻지 않고
 *   실행되었다 (작업 987, docs/chromite/swing-sql-exec-safety.md "블록 안의 문장과 이어 쓴 T-SQL 문장")
 * - 2026-12-28 SQL Server의 세션 임시 테이블({@code #t})만 지우거나 비우는 문장은 묻지 않음(사용자 결정, 같은 문서
 *   "임시 표만 지우거나 비우는 문장")
 * - 2026-12-30 다른 문장 뒤에 이어 쓴 T-SQL의 DROP 하나를 두 개로 세지 않음 (작업 1303, 같은 문서 "블록 안의 문장과 이어 쓴 T-SQL 문장")
 */
final class SqlExecutionSafety {

    private SqlExecutionSafety() {
    }

    static boolean isConfirmDangerousSql() {
        return ConfirmationAnswers.isAsking(ConfirmationConstants.CONFIRM_DANGER_SQL_KEY);
    }

    static void setConfirmDangerousSql(boolean confirm) {
        ConfirmationAnswers.setAsking(ConfirmationConstants.CONFIRM_DANGER_SQL_KEY, confirm);
    }

    static boolean isConfirmDropSql() {
        return ConfirmationAnswers.isAsking(ConfirmationConstants.CONFIRM_DROP_SQL_KEY);
    }

    static void setConfirmDropSql(boolean confirm) {
        ConfirmationAnswers.setAsking(ConfirmationConstants.CONFIRM_DROP_SQL_KEY, confirm);
    }

    /**
     * EDT, before connecting. Tells the user and returns {@code false} when the connection or its connection type
     * restricts executing SQL ("Restrict script execute").
     */
    static boolean checkExecutePermission(@NotNull Component parent, @NotNull DBPDataSourceContainer container) {
        if (container.hasModifyPermission(DBPDataSourcePermission.PERMISSION_EXECUTE_SCRIPTS)) {
            return true;
        }
        JOptionPane.showMessageDialog(parent,
            SwingPlatformUI.createMessageComponent(NLS.bind(EditorMessages.editor_sql_execution_restricted,
                container.getName(), DBPDataSourcePermission.PERMISSION_EXECUTE_SCRIPTS.getLabel())),
            EditorMessages.editor_sql_execution_restricted_title, JOptionPane.ERROR_MESSAGE);
        return false;
    }

    /**
     * Job thread, after the text was split into the elements to execute. On a connection that refuses writes now
     * ({@link SQLReadOnlyCheck#isRefusing}: read-only, or outside the write hours of its type), the message that
     * refuses the whole run when one of its statements changes data or database objects or switches the session to
     * read-write ({@link SQLReadOnlyCheck#getRefusal}), before any statement is sent; otherwise null.
     */
    @Nullable
    static String checkReadOnly(@NotNull DBPDataSource dataSource, @NotNull List<SQLScriptElement> elements) {
        if (!SQLReadOnlyCheck.isRefusing(dataSource.getContainer())) {
            return null;
        }
        SQLSyntaxManager syntaxManager = SQLReadOnlyCheck.createSyntaxManager(dataSource);
        return SQLReadOnlyCheck.getRefusal(dataSource, syntaxManager, elements);
    }

    /**
     * Job thread, after the text was split into the elements to execute. Asks once for all UPDATE/DELETE statements
     * without a WHERE clause, TRUNCATE and DROP statements of the run (as far as the confirmations are turned on).
     *
     * @param text     the editor text that the offsets of the elements refer to (line numbers)
     * @param fileName the included file that {@code text} is, or null for the editor text
     * @param context  the session that will run the statements, to show the rows of a run of one UPDATE or DELETE; null
     *                 when statements before these may change them
     * @param monitor  the calling job's monitor, given with {@code context}
     * @return what the user chose; an undo script only for a run of one UPDATE or DELETE
     */
    @NotNull
    static SqlConfirmDialog.Answer confirmDangerousStatements(
        @NotNull Component parent,
        @NotNull DBPDataSource dataSource,
        @NotNull String text,
        @NotNull List<SQLScriptElement> elements,
        @Nullable String fileName,
        @Nullable DBCExecutionContext context,
        @Nullable DBRProgressMonitor monitor
    ) {
        boolean deleteUpdate = isConfirmDangerousSql();
        boolean drop = isConfirmDropSql();
        if (!deleteUpdate && !drop) {
            return SqlConfirmDialog.Answer.EXECUTE;
        }
        SQLSyntaxManager syntaxManager = SQLReadOnlyCheck.createSyntaxManager(dataSource);
        List<SQLQuestionedStatements.Candidate> statements = SQLQuestionedStatements.getCandidates(dataSource, syntaxManager, elements);
        // In the order of the text; a statement of the run comes before the same one cut out of it
        Map<Integer, Finding> findings = new TreeMap<>();
        LineCounter lines = new LineCounter(text);
        SQLQuery updateOrDelete = null;
        // Where the statement of the run starts whose inner statements follow, when it is a DROP, else -1
        int dropHead = -1;
        for (SQLQuestionedStatements.Candidate statement : statements) {
            SQLQuery query = statement.query();
            int head = statement.getHeadOffset();
            dropHead = statement.inner() ? dropHead : -1;
            if (SQLQuestionedStatements.losesOnlyTemporaryTables(syntaxManager.getDialect(), query.getText())) {
                continue;
            }
            String kind;
            boolean isDrop = drop && SQLReadOnlyCheck.isDrop(dataSource, syntaxManager, query);
            if (isDrop) {
                kind = NLS.bind(EditorMessages.editor_sql_danger_drop, lines.getLine(statement.offset()));
            } else if (deleteUpdate && query.isDeleteUpdateDangerous()) {
                kind = NLS.bind(EditorMessages.editor_sql_danger_no_where, lines.getLine(statement.offset()),
                    query.getDeleteUpdateWithoutWhere().name());
                updateOrDelete = statement.inner() ? updateOrDelete : query;
            } else if (deleteUpdate && query.isTruncate()) {
                kind = NLS.bind(EditorMessages.editor_sql_danger_truncate, lines.getLine(statement.offset()));
            } else {
                continue;
            }
            if (fileName != null) {
                kind = NLS.bind(QueryCommandMessages.query_include_location, fileName, kind);
            }
            if (!statement.inner()) {
                dropHead = isDrop ? head : -1;
            } else if (isDrop && dropHead >= 0) {
                // SET NOCOUNT ON DROP TABLE t is a DROP only because of the one inside it, which has its own line
                if (head != dropHead) {
                    findings.remove(dropHead);
                }
                dropHead = -1;
            }
            findings.putIfAbsent(head, new Finding(kind, statement.offset(), statement.text()));
        }
        if (findings.isEmpty()) {
            return SqlConfirmDialog.Answer.EXECUTE;
        }
        StringBuilder sql = new StringBuilder();
        Finding previous = null;
        for (Finding finding : findings.values()) {
            appendFinding(sql, previous, finding);
            previous = finding;
        }
        appendFinding(sql, previous, null);
        String message = findings.size() == 1 ? EditorMessages.editor_sql_danger_message_one
            : NLS.bind(EditorMessages.editor_sql_danger_message_many, findings.size());
        // Other elements of the run (GO 5 repeats the batch) would run before it or run it again
        if (updateOrDelete != null && findings.size() == 1 && statements.stream().filter(statement -> !statement.inner()).count() == 1
            && elements.size() == 1 && context != null && monitor != null) {
            // On a connection type that confirms every statement or has the connection's name typed the engine asks again right
            // before the statement, and saves then
            return SqlConfirmDialog.confirmWithRows(parent, EditorMessages.editor_sql_danger_title, message, sql.toString(),
                context, monitor, updateOrDelete, false,
                !isConfirmedAgain(context.getDataSource().getContainer(), false, false), null);
        }
        return SqlConfirmDialog.confirm(parent, EditorMessages.editor_sql_danger_title, message, sql.toString(), true)
            ? SqlConfirmDialog.Answer.EXECUTE : SqlConfirmDialog.Answer.CANCEL;
    }

    /**
     * A line of the question.
     *
     * @param offset where the text starts in the script
     */
    private record Finding(@NotNull String kind, int offset, @NotNull String text) {
    }

    // The text of a T-SQL statement can go on with the next one, which has its own line
    private static void appendFinding(@NotNull StringBuilder sql, @Nullable Finding finding, @Nullable Finding next) {
        if (finding == null) {
            return;
        }
        String text = finding.text();
        if (next != null && next.offset() > finding.offset() && next.offset() - finding.offset() < text.length()) {
            text = text.substring(0, next.offset() - finding.offset());
        }
        if (!sql.isEmpty()) {
            sql.append("\n\n"); //$NON-NLS-1$
        }
        sql.append("-- ").append(finding.kind()).append('\n').append(text.strip()); //$NON-NLS-1$
    }

    /**
     * The engine asks about the UPDATE or DELETE itself, right before it sends it.
     *
     * @param allConfirmed  the user answered "execute all" earlier in the run
     * @param nameTyped     the user typed the connection's name earlier in the run
     */
    static boolean isConfirmedAgain(@NotNull DBPDataSourceContainer container, boolean allConfirmed, boolean nameTyped) {
        return !allConfirmed && container.getConnectionConfiguration().getConnectionType().isConfirmExecute()
            || !nameTyped && ConnectionNameRow.isRequired(container);
    }

    /**
     * Engine job thread. The question about the UPDATE or DELETE that a script command made ({@code @ai}), with the command's
     * title and message: shows the rows it hits.
     *
     * @param query          the query as it will be sent
     * @param confirmedAgain the engine's own question follows ({@link #isConfirmedAgain}): the box for the undo script is there
     */
    @NotNull
    static SqlConfirmDialog.Answer confirmCommandStatement(
        @NotNull Component parent,
        @NotNull DBCExecutionContext context,
        @NotNull DBRProgressMonitor monitor,
        @NotNull String title,
        @NotNull String message,
        @NotNull SQLQuery query,
        boolean confirmedAgain
    ) {
        String text = query.getText();
        UnattendedRuns.refuseQuestion(title, message + '\n' + text);
        if (SwingPlatformUI.skipWhileExiting(title, message + '\n' + text, null)) {
            return SqlConfirmDialog.Answer.CANCEL;
        }
        return SqlConfirmDialog.confirmWithRows(parent, title, message, text, context, monitor, query, false,
            !confirmedAgain, null);
    }

    /**
     * Engine job thread. The question of a connection type that confirms every statement, for an UPDATE or DELETE: shows the
     * rows it hits. As {@link SwingPlatformUI#confirmAction} the other statements are asked with, it is not shown in an
     * unattended run or while exiting.
     *
     * @param session the session that will run the query
     * @param query   the query as it will be sent
     * @param script  the run has more statements: offers to execute them all
     * @param typeNameOf the connection whose name the user types to execute, or null
     */
    @NotNull
    static SqlConfirmDialog.Answer confirmUpdateOrDelete(
        @NotNull Component parent,
        @NotNull DBCSession session,
        @NotNull SQLQuery query,
        boolean script,
        @Nullable DBPDataSourceContainer typeNameOf
    ) {
        String title = EditorMessages.editor_sql_confirm_title;
        String message = EditorMessages.editor_sql_confirm_message;
        String text = query.getText();
        UnattendedRuns.refuseQuestion(title, message + '\n' + text);
        if (SwingPlatformUI.skipWhileExiting(title, message + '\n' + text, null)) {
            return SqlConfirmDialog.Answer.CANCEL;
        }
        return SqlConfirmDialog.confirmWithRows(parent, title, message, text, session.getExecutionContext(),
            session.getProgressMonitor(), query, script, true, typeNameOf);
    }

    /**
     * Engine job thread. The question of a connection type that confirms every statement, for another statement than an UPDATE
     * or DELETE.
     *
     * @param script the run has more statements: offers to execute them all
     * @param typeNameOf the connection whose name the user types to execute, or null
     */
    @NotNull
    static SqlConfirmDialog.Choice confirmStatement(
        @NotNull Component parent,
        @NotNull SQLQuery query,
        boolean script,
        @Nullable DBPDataSourceContainer typeNameOf
    ) {
        String title = EditorMessages.editor_sql_confirm_title;
        String message = EditorMessages.editor_sql_confirm_message;
        String text = query.getText();
        UnattendedRuns.refuseQuestion(title, message + '\n' + text);
        if (SwingPlatformUI.skipWhileExiting(title, message + '\n' + text, null)) {
            return SqlConfirmDialog.Choice.CANCEL;
        }
        return SqlConfirmDialog.confirm(parent, title, message, text, true, script, typeNameOf);
    }

    /**
     * Counts from the place asked before: the statements come nearly in the order of the text, and a script can have
     * thousands to ask about.
     */
    private static final class LineCounter {
        private final String text;
        private int offset;
        private int line = 1;

        private LineCounter(@NotNull String text) {
            this.text = text;
        }

        private int getLine(int wanted) {
            if (wanted < offset) {
                offset = 0;
                line = 1;
            }
            for (int end = Math.min(wanted, text.length()); offset < end; offset++) {
                if (text.charAt(offset) == '\n') {
                    line++;
                }
            }
            return line;
        }
    }
}
