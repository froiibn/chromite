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
package com.seizia.chromite.registry;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.runtime.DBWorkbench;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.jkiss.code.NotNull;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Tells the user that a settings file was not saved.
 *
 * 설계: 연결 유형, 작업, 전역 네트워크 프로필의 저장은 오류를 돌려주지 않아서 부른 쪽이 알 수 없다. 저장마다 되풀이하지 않도록 다시 저장될 때까지
 * 한 번만 보인다. 저장한 스레드가 잠금을 쥐고 있을 수 있으므로 창은 다른 작업이 띄운다. 연결의 저장은 부른 쪽이 오류를 가져가 보일 수 있어
 * {@link DataSourceRegistry}가 따로 다룬다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1221, docs/chromite/settings-files.md "저장하지 못했을 때")
 */
public final class SaveErrorNotice {

    private static final Log log = Log.getLog(SaveErrorNotice.class);

    private final AtomicBoolean shown = new AtomicBoolean();

    public void saved() {
        shown.set(false);
    }

    public void failed(@NotNull String title, @NotNull String message, @NotNull Throwable error) {
        log.error(message, error);
        if (shown.getAndSet(true)) {
            return;
        }
        AbstractJob job = new AbstractJob("Show that settings were not saved") {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                DBWorkbench.getPlatformUI().showError(title, message, error);
                return Status.OK_STATUS;
            }
        };
        job.setSystem(true);
        job.schedule();
    }
}
