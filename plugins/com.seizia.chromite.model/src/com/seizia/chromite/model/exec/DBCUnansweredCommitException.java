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
package com.seizia.chromite.model.exec;

import com.seizia.chromite.model.messages.ModelMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;

/**
 * A commit was sent and its answer never came: the connection was lost or the call timed out. The changes may or may not
 * be saved. The message says so; the driver's error is the cause.
 *
 * 설계: 커밋을 보내는 곳(스크립트, 개체 변경, 데이터 전송, 결과 표, 메뉴)은 많지만 답이 오지 않았다는 사실은 커밋 하나를 보내는 자리에서만 정확히 안다.
 * 그래서 호출자마다 오류를 다시 판단하지 않고 커밋이 이 예외를 던진다. 원인이 그대로 있어 연결이 끊겼는지는 전처럼 읽힌다. 다시 실행하는 복구는
 * 이 예외가 있으면 작업을 다시 보내지 않는다({@link DBExecUtils#tryExecuteRecover}).
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 803, docs/chromite/transactions.md "답이 오지 않은 커밋")
 */
public class DBCUnansweredCommitException extends DBCException {

    private static final long serialVersionUID = 1L;

    public DBCUnansweredCommitException(@NotNull Throwable cause, @NotNull DBCExecutionContext context) {
        super(NLS.bind(ModelMessages.error_commit_unanswered, context.getDataSource().getContainer().getName()), cause, context);
    }

    /**
     * Whether the error or one of its causes is an unanswered commit.
     */
    public static boolean isCauseOf(@NotNull Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof DBCUnansweredCommitException) {
                return true;
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return false;
    }
}
