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
package com.seizia.chromite.model.ai.engine.copilot;

import com.microsoft.copilot.generated.SessionErrorEvent;
import com.seizia.chromite.model.ai.internal.AIMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.runtime.DBInterruptedException;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Waits for answers of the GitHub Copilot runtime and turns its failures into short errors.
 *
 * 설계:
 * <ul>
 *     <li>SDK는 실패를 {@code session.error} 이벤트의 {@code errorType}이나 RPC 예외의 글로 알린다. 사용자가 할 일이 다른 것(토큰, 구독·조직 정책,
 *     사용량, 연결)만 나누고 나머지는 실행 파일의 글을 그대로 보인다. {@code errorType}이 없는 RPC 예외는 글로 가른다.</li>
 *     <li>SDK 예외를 원인으로 달지 않는다. SDK 예외의 글에는 실행 파일의 표준 오류 출력이 들어갈 수 있어 로그와 대화에 남기지 않는다.</li>
 *     <li>토큰은 어떤 글에서도 지운다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-25 최초 작성 (작업 36, docs/chromite/copilot-provider.md "오류")
 */
final class CopilotErrors {

    private static final int MAX_DETAIL_LENGTH = 300;
    private static final long WAIT_STEP_MS = 200;
    // A refused request (opening a session checks the token first) has GitHub's HTTP status only in its text
    private static final Pattern HTTP_STATUS = Pattern.compile("\\b(401|402|403|429)\\b"); //$NON-NLS-1$

    private CopilotErrors() {
    }

    /**
     * Waits for an answer of the runtime; the wait ends with the monitor's cancel, the time limit or the runtime's end.
     */
    static <T> T await(
        @NotNull DBRProgressMonitor monitor,
        @NotNull CompletableFuture<T> future,
        int timeoutSeconds,
        @Nullable String token
    ) throws DBException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        while (true) {
            try {
                return future.get(WAIT_STEP_MS, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                if (monitor.isCanceled()) {
                    future.cancel(true);
                    throw new DBInterruptedException("Canceled");
                }
                if (System.nanoTime() > deadline) {
                    future.cancel(true);
                    throw new DBException(AIMessages.ai_copilot_no_answer);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new DBInterruptedException("Interrupted", e);
            } catch (ExecutionException e) {
                throw toException(e, token);
            }
        }
    }

    @NotNull
    static DBException toException(@NotNull SessionErrorEvent.SessionErrorEventData error, @Nullable String token) {
        return toException(error.errorType(), error.statusCode(), error.message(), token);
    }

    @NotNull
    private static DBException toException(@NotNull Throwable error, @Nullable String token) {
        Throwable cause = error;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        Matcher status = HTTP_STATUS.matcher(CommonUtils.notEmpty(cause.getMessage()));
        return toException(null, status.find() ? Long.valueOf(status.group(1)) : null, cause.getMessage(), token);
    }

    @NotNull
    private static DBException toException(
        @Nullable String type,
        @Nullable Long status,
        @Nullable String message,
        @Nullable String token
    ) {
        String detail = CommonUtils.notEmpty(message);
        String text = detail.toLowerCase(Locale.ENGLISH);
        if (text.contains("network fetch failed")) { //$NON-NLS-1$
            return new DBException(AIMessages.ai_copilot_no_connection);
        }
        if ("authentication".equals(type) || status != null && status == 401 //$NON-NLS-1$
            || text.contains("not authenticated") || text.contains("not signed in")) { //$NON-NLS-1$ //$NON-NLS-2$
            return new DBException(AIMessages.ai_copilot_token_rejected);
        }
        String summary = switch (CommonUtils.notEmpty(type)) {
            case "authorization", "policy" -> AIMessages.ai_copilot_no_access; //$NON-NLS-1$ //$NON-NLS-2$
            case "quota", "rate_limit", "session_limits" -> AIMessages.ai_copilot_limit_reached; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            default -> status == null ? AIMessages.ai_copilot_request_failed
                : status == 403 ? AIMessages.ai_copilot_no_access
                : status == 402 || status == 429 ? AIMessages.ai_copilot_limit_reached
                : AIMessages.ai_copilot_request_failed;
        };
        return new DBException(CommonUtils.isEmptyTrimmed(detail) ? summary : summary + ": " + clean(detail, token)); //$NON-NLS-1$
    }

    /**
     * The runtime's text without the token, on one line and not longer than an error line should be.
     */
    @NotNull
    private static String clean(@NotNull String text, @Nullable String token) {
        String result = CommonUtils.isEmpty(token) ? text : text.replace(token, "***"); //$NON-NLS-1$
        result = result.replaceAll("\\s+", " ").trim(); //$NON-NLS-1$ //$NON-NLS-2$
        return CommonUtils.truncateString(result, MAX_DETAIL_LENGTH);
    }
}
