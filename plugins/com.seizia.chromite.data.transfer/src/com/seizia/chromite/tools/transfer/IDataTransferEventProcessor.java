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
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.task.DBTTask;

import java.util.Map;

/**
 * A step that runs after a data transfer has succeeded.
 *
 * 변경 이력:
 * - 2026-12-27 Chromite: 실패했을 때 부르던 processError를 지움. 그것을 쓰던 실패한 파일 지우기가 없어짐 (작업 892,
 *   docs/chromite/swing-data-transfer.md "실패한 내보내기는 다 된 것처럼 보이지 않음")
 */
public interface IDataTransferEventProcessor<T extends IDataTransferConsumer<?, ?>> {
    void processEvent(
        @NotNull DBRProgressMonitor monitor,
        @NotNull Event event,
        @NotNull T consumer,
        @Nullable DBTTask task,
        @NotNull Map<String, Object> settings
    ) throws DBException;

    enum Event {
        START,
        FINISH
    }
}
