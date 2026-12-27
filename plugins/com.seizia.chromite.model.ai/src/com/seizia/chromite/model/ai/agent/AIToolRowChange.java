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
package com.seizia.chromite.model.ai.agent;

import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.sql.exec.SQLAffectedRowsPreview;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.util.List;
import java.util.Map;

/**
 * The one UPDATE or DELETE that a tool call will run, for the question that asks the user about the call: its rows and the
 * undo script that the user saved for it.
 *
 * 설계:
 * <ul>
 *     <li>질문(화면), 실행기, 도구는 서로 다른 번들에 있다. 도구가 세션을 주고, 화면이 그 세션에서 행을 세고 스크립트를 저장하고, 도구가 문장을 보내기
 *     직전과 결과를 알리고, 실행기가 끝을 정리한다. 이 개체가 한 호출 동안 그 사이를 잇는다.</li>
 *     <li>저장한 뒤에는 세션을 놓지 않고 호출이 그 세션에서 실행한다. 저장과 실행 사이에 에이전트의 다른 호출이 같은 행을 바꾸지 못하게 하기 위해서다.
 *     실행기의 {@link #end}가 놓는다. 저장하지 않은 질문은 답을 기다리는 동안 세션을 쥐지 않는다.</li>
 *     <li>모델과 감사 기록에는 파일 이름과 행 수만 간다({@link AIToolExecutor}). 값과 스크립트의 글은 이 개체에도 없다.</li>
 *     <li>모든 메서드는 호출을 실행하는 스레드에서 부른다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 767, docs/chromite/undo-script.md "Chromite Agent")
 * - 2026-12-27 모델이 예상한 행 수({@link #getExpectedRows}): 다르면 질문이 알린다 (작업 807)
 */
public abstract class AIToolRowChange implements SQLAffectedRowsPreview.Source {

    /**
     * A tool whose call may run one UPDATE or DELETE.
     */
    public interface Provider {
        /**
         * @return null when the call runs anything else
         */
        @Nullable
        AIToolRowChange getRowChange(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments) throws DBException;
    }

    /**
     * What was saved before the statement.
     */
    public interface UndoScript {
        /**
         * The statement may be sent from now on: without its outcome the script must stay.
         */
        void statementStarted();

        /**
         * Compares the script with what the statement did. Never throws.
         *
         * @param updateCounts the numbers of rows that the database reported, in order
         * @param errors       empty when the statement ended without an error
         * @return what to tell, null when there is nothing to tell
         */
        @Nullable
        Outcome statementEnded(@NotNull DBCSession session, @NotNull List<Long> updateCounts, @NotNull List<Throwable> errors);

        /**
         * The statement was not sent.
         */
        void delete();
    }

    /**
     * What became of the undo script of a call.
     *
     * @param file     the name of the script's file; null when no rows were saved
     * @param rows     the rows it holds
     * @param message  what to tell the user
     * @param database the database and schema the script opens in, null when unknown
     */
    public record Outcome(
        @Nullable String file,
        long rows,
        @NotNull String message,
        boolean warning,
        @NotNull String connectionId,
        @Nullable String database,
        @Nullable String schema
    ) {
    }

    @Nullable
    private UndoScript undoScript;
    private boolean started;
    private boolean notSent;
    @Nullable
    private Outcome outcome;

    /**
     * Whether the statement is a DELETE.
     */
    public abstract boolean isDelete();

    /**
     * How many rows the model said the statement changes, null when it did not say. Only shown: it never stops the call.
     */
    @Nullable
    public abstract Long getExpectedRows();

    /**
     * The user allowed the call with an undo script, which is saved: the session stays taken for the call.
     */
    public void setUndoScript(@NotNull UndoScript undoScript) {
        this.undoScript = undoScript;
    }

    /**
     * The user allowed the call, but the statement must not be sent: a cancel of the row count can still reach the session.
     */
    public void setNotSent() {
        notSent = true;
    }

    boolean isNotSent() {
        return notSent;
    }

    public void statementStarted() {
        if (undoScript != null) {
            started = true;
            undoScript.statementStarted();
        }
    }

    public void statementEnded(@NotNull DBCSession session, @NotNull List<Long> updateCounts, @NotNull List<Throwable> errors) {
        if (undoScript != null) {
            outcome = undoScript.statementEnded(session, updateCounts, errors);
        }
    }

    @Nullable
    Outcome getOutcome() {
        return outcome;
    }

    /**
     * The call is over, whether its statement ran or not.
     */
    void end() {
        release();
        if (undoScript != null && !started) {
            undoScript.delete();
        }
    }
}
