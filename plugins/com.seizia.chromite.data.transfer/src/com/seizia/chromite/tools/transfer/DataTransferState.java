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
package com.seizia.chromite.tools.transfer;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * DataTransferState
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 원본을 읽지 못한 오류를 따로 물을 수 있게 함({@link #getSourceError}). 저장된 작업은 원본을 읽지 못하면 끝나지만,
 *   그 밖의 읽기 오류는 전처럼 알리기만 한다 (작업 1078, docs/chromite/swing-data-transfer.md "가져올 파일의 인코딩")
 */
public class DataTransferState {

    private List<Throwable> loadErrors = new ArrayList<>();
    private Throwable sourceError;

    public List<Throwable> getLoadErrors() {
        return loadErrors;
    }

    public void addError(Throwable error) {
        loadErrors.add(error);
    }

    /**
     * Adds an error that leaves a source of the transfer unknown or its columns unread.
     */
    public void addSourceError(@NotNull Throwable error) {
        addError(error);
        if (sourceError == null) {
            sourceError = error;
        }
    }

    /**
     * @return the first error of a source, or null
     */
    @Nullable
    public Throwable getSourceError() {
        return sourceError;
    }

    public boolean hasErrors() {
        return !loadErrors.isEmpty();
    }
}
