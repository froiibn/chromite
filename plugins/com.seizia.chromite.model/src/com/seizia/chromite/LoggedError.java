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
package com.seizia.chromite;

import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.MultiStatus;
import org.eclipse.core.runtime.Status;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * An error as the logs write it: the same messages, causes and stack frames, without the user's statement that a driver
 * put into one of the causes.
 *
 * 설계: Oracle 드라이버는 거절된 문장을 오류의 원인({@code OracleDatabaseException})에 넣고, 그 {@code toString()}이 문장을 찍는다. 스택을 찍는
 * 것은 {@link Throwable}이고 원인은 나중에 바꿀 수 없으므로, 그런 원인이 있을 때만 사슬을 베낀다. 문장은 메시지의 모양이 아니라 예외의 종류로
 * 안다. 그 예외의 메시지에는 서버의 오류 글만 있어 그대로 둔다. 사본은 예외의 종류를 잃으므로 로그에 쓰는 곳에서만 만든다: {@link Log}와, 실패한
 * 결과를 Eclipse의 작업 관리자가 스스로 플랫폼 로그에 쓰는 {@link com.seizia.chromite.model.runtime.AbstractJob}. 화면은 상태에 든 예외의 종류로
 * 창을 고른다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1317, docs/chromite/support-tools.md "오류에 실린 문장")
 * - 2026-12-29 {@link #of(IStatus)}: 상태를 만들 때가 아니라 로그에 쓸 때 베낌 (작업 1317, 같은 절)
 */
public final class LoggedError extends Throwable {
    // Its toString() prints the statement, its message does not
    private static final String ORACLE_STATEMENT_ERROR = "oracle.jdbc.OracleDatabaseException";

    private final String text;

    private LoggedError(@NotNull Throwable error, @Nullable Throwable cause) {
        super(error.getMessage(), cause);
        this.text = hasStatement(error) ? error.getClass().getName() + ": " + error.getMessage() : error.toString();
        setStackTrace(error.getStackTrace());
    }

    /**
     * The error itself when no statement is in it.
     */
    @NotNull
    public static Throwable of(@NotNull Throwable error) {
        Throwable copy = containsStatement(error, newSet()) ? copy(error, newSet()) : null;
        return copy != null ? copy : error;
    }

    /**
     * The status itself when no statement is in its errors.
     */
    @NotNull
    public static IStatus of(@NotNull IStatus status) {
        Throwable error = status.getException() == null ? null : of(status.getException());
        // A MultiStatus gives its own array
        IStatus[] children = status.getChildren().clone();
        boolean changed = error != status.getException();
        for (int i = 0; i < children.length; i++) {
            IStatus child = of(children[i]);
            changed |= child != children[i];
            children[i] = child;
        }
        if (!changed) {
            return status;
        }
        return children.length == 0
            ? new Status(status.getSeverity(), status.getPlugin(), status.getCode(), status.getMessage(), error)
            : new MultiStatus(status.getPlugin(), status.getCode(), children, status.getMessage(), error);
    }

    /**
     * Whether the text of this very error, not of its causes, has the statement in it.
     */
    public static boolean hasStatement(@NotNull Throwable error) {
        return ORACLE_STATEMENT_ERROR.equals(error.getClass().getName());
    }

    private static boolean containsStatement(@Nullable Throwable error, @NotNull Set<Throwable> seen) {
        if (error == null || !seen.add(error)) {
            return false;
        }
        if (hasStatement(error) || containsStatement(error.getCause(), seen)) {
            return true;
        }
        for (Throwable suppressed : error.getSuppressed()) {
            if (containsStatement(suppressed, seen)) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private static LoggedError copy(@Nullable Throwable error, @NotNull Set<Throwable> seen) {
        if (error == null || !seen.add(error)) {
            return null;
        }
        LoggedError copy = new LoggedError(error, copy(error.getCause(), seen));
        for (Throwable suppressed : error.getSuppressed()) {
            LoggedError suppressedCopy = copy(suppressed, seen);
            if (suppressedCopy != null) {
                copy.addSuppressed(suppressedCopy);
            }
        }
        return copy;
    }

    @NotNull
    private static Set<Throwable> newSet() {
        return Collections.newSetFromMap(new IdentityHashMap<>());
    }

    @Override
    public String toString() {
        return text;
    }
}
