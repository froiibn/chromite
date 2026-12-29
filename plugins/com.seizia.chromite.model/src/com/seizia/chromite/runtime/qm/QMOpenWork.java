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
package com.seizia.chromite.runtime.qm;

import com.seizia.chromite.model.qm.QMStatementClassifier;
import com.seizia.chromite.model.qm.meta.QMMStatementExecuteInfo;
import com.seizia.chromite.model.qm.meta.QMMTransactionSavepointInfo;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

/**
 * What the statements run since a context's transaction was last seen ended have left in it: whether one of them began it
 * explicitly, and what they hold.
 *
 * 설계(docs/chromite/idle-transactions.md "문장이 1,000개를 넘을 때"): 트랜잭션 상태는 최근 문장 1,000개만 거슬러 읽는다. DB에 물을 수
 * 없으면 그보다 앞의 BEGIN과 변경이 보이지 않아 열린 트랜잭션이 "없음"이 되었다. 문장이 끝날 때마다 그 사실만 모아 두면 문장이 몇 개든 크기가
 * 같다. 지우는 때는 {@link QMTransactionTracker}가 시작 시각을 지우는 때와 같다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1296)
 *
 * @param begin             start time of the statement that began the transaction explicitly, 0 when none did
 * @param begunInAutoCommit that statement ran in auto-commit mode: the statements after it are in the transaction in either mode
 * @param user              the user's statements; null when none ran
 * @param internal          the app's own statements (metadata reads, internal work); null when none ran
 */
public record QMOpenWork(long begin, boolean begunInAutoCommit, @Nullable Statements user, @Nullable Statements internal) {

    /**
     * @param start       start time of the first statement
     * @param last        end time of the last one
     * @param changes     one of them changed data or failed
     * @param lockingRead one of them was a locking read
     * @param setting     one of them changed a setting
     */
    public record Statements(long start, long last, boolean changes, boolean lockingRead, boolean setting) {
        @NotNull
        private static Statements add(@Nullable Statements before, @NotNull QMMStatementExecuteInfo exec) {
            QMStatementClassifier.Traits text = exec.getTextTraits();
            boolean changes = exec.isTransactional() && !text.sessionStatement();
            return before == null
                ? new Statements(exec.getOpenTime(), exec.getCloseTime(), changes, text.lockingRead(), text.setting())
                : new Statements(before.start, exec.getCloseTime(), before.changes || changes, before.lockingRead || text.lockingRead(),
                    before.setting || text.setting());
        }
    }

    /**
     * After a statement that did not commit what was before it.
     *
     * @param internal a statement of the app's own
     * @param current  the current transaction's savepoint in manual-commit mode, null in auto-commit mode
     */
    @Nullable
    static QMOpenWork add(
        @Nullable QMOpenWork before,
        @NotNull QMMStatementExecuteInfo exec,
        boolean internal,
        @Nullable QMMTransactionSavepointInfo current
    ) {
        boolean autoCommit = exec.getSavepoint() == null;
        long begin = before == null ? 0 : before.begin;
        boolean begunInAutoCommit = before != null && before.begunInAutoCommit;
        Statements userWork = before == null ? null : before.user;
        Statements internalWork = before == null ? null : before.internal;
        Boolean control = internal ? null : exec.getTransactionControl();
        if (Boolean.FALSE.equals(control)) {
            if (autoCommit) {
                return null;
            }
            // In manual-commit mode the end is recorded right after the statement, and the tracker drops all of it
            begin = 0;
            begunInAutoCommit = false;
        } else if (Boolean.TRUE.equals(control) && begin == 0) {
            begin = exec.getOpenTime();
            begunInAutoCommit = autoCommit;
            if (autoCommit) {
                // Each statement before it was committed with itself
                userWork = null;
                internalWork = null;
            }
        }
        // Not a statement of a transaction that ended while it ran
        if (exec.getSavepoint() == current || begunInAutoCommit) {
            if (!internal) {
                userWork = Statements.add(userWork, exec);
            } else if (!autoCommit || begunInAutoCommit) {
                internalWork = Statements.add(internalWork, exec);
            }
        }
        return new QMOpenWork(begin, begunInAutoCommit, userWork, internalWork);
    }
}
