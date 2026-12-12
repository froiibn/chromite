/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
 * Modifications Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.registry.task;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.task.DBTTaskRun;
import org.jkiss.utils.CommonUtils;

import java.util.Date;

/**
 * TaskRunImpl
 *
 * 설계: 실행 기록 파일({@code meta.json})은 작업의 Gson이 날짜를 분 단위 형식({@code GeneralUtils.DEFAULT_TIMESTAMP_PATTERN})으로
 * 쓴다. 시작 시각의 초 이하는 {@code startTimeMillis}(epoch 밀리초)에 따로 둔다. {@code startTime}은 예전 그대로 둬서 이전 버전이
 * 같은 파일을 같은 값으로 읽고(모르는 필드는 건너뜀), 이 필드가 없는 예전 기록은 {@code startTime}(분)으로 읽는다.
 *
 * 변경 이력(Chromite):
 * - 2026-12-12 시작 시각의 초가 다시 읽을 때 사라지던 것을 고침: {@code startTimeMillis}를 함께 씀(앱 변경 321,
 *   docs/chromite/swing-database-tasks.md "실행 기록의 시작 시각")
 */
public class TaskRunImpl implements DBTTaskRun {
    private final String id;
    // Written in the minute pattern of the task's Gson: older versions read only this field
    private final Date startTime;
    // The exact start; null in records written before this field existed, which keep only the minute
    @Nullable
    private final Long startTimeMillis;
    private final String startUser;
    private final String startedBy;
    private long duration = -1;
    private String errorMessage;
    private String errorStackTrace;
    private String extraMessage;

    protected TaskRunImpl(
        @NotNull String id,
        @NotNull Date startTime,
        @NotNull String startUser,
        @NotNull String startedBy,
        @Nullable String errorMessage,
        @Nullable String errorStackTrace
    ) {
        this.id = id;
        this.startTime = startTime;
        this.startTimeMillis = startTime.getTime();
        this.startUser = startUser;
        this.startedBy = startedBy;
        this.errorMessage = errorMessage;
        this.errorStackTrace = errorStackTrace;
    }

    @NotNull
    public String getId() {
        return id;
    }

    @NotNull
    @Override
    public Date getStartTime() {
        return startTimeMillis == null ? startTime : new Date(startTimeMillis);
    }

    @NotNull
    @Override
    public String getStartUser() {
        return startUser;
    }

    @NotNull
    @Override
    public String getStartedBy() {
        return startedBy;
    }

    @Override
    public long getRunDuration() {
        return duration;
    }

    public void setRunDuration(long duration) {
        this.duration = duration;
    }

    @Override
    public boolean isRunSuccess() {
        return errorMessage == null;
    }

    @Override
    public boolean isFinished() {
        return duration >= 0;
    }

    @Nullable
    @Override
    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    @Nullable
    @Override
    public String getErrorStackTrace() {
        return errorStackTrace;
    }

    public void setErrorStackTrace(String errorStackTrace) {
        this.errorStackTrace = errorStackTrace;
    }

    @Nullable
    @Override
    public String getExtraMessage() {
        return extraMessage;
    }

    public void setExtraMessage(String message) {
        extraMessage = message;
    }

    @Override
    public String toString() {
        return id + "; " + startUser + "; " + startedBy + "; " + (isRunSuccess() ? "Success" : CommonUtils.notEmpty(errorMessage));
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof TaskRunImpl && id.equals(((TaskRunImpl) obj).id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }
}
