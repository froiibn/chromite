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
package com.seizia.chromite.tools.transfer.processor;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.task.DBTTask;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.tools.transfer.IDataTransferEventProcessor;
import com.seizia.chromite.tools.transfer.stream.StreamTransferConsumer;
import org.jkiss.utils.IOUtils;

import java.nio.file.Path;
import java.util.Map;

/**
 * Data transfer "open the folder" step: shows the exported file in the system's file manager.
 *
 * 변경 이력:
 * - 2026-12-27 Chromite: 설정으로 만든 경로가 아니라 실제로 쓴 파일을 보임 (작업 892, docs/chromite/swing-data-transfer.md "실패한 내보내기는
 *   다 된 것처럼 보이지 않음")
 */
public class ShowInExplorerEventProcessor implements IDataTransferEventProcessor<StreamTransferConsumer> {
    public static final String ID = "showInExplorer";

    @Override
    public void processEvent(@NotNull DBRProgressMonitor monitor, @NotNull Event event, @NotNull StreamTransferConsumer consumer, @Nullable DBTTask task, @NotNull Map<String, Object> processorSettings) throws DBException {
        // The files the export wrote: a fallback folder, a changed name or a ZIP file differ from the settings
        if (!consumer.getOutputFiles().isEmpty()) {
            Path finalFile = consumer.getOutputFiles().getLast();
            if (IOUtils.isLocalURI(finalFile.toUri())) {
                String finalPath = finalFile.toAbsolutePath().toString();
                DBWorkbench.getPlatformUI().showInSystemExplorer(finalPath);
            }
        }
    }
}
