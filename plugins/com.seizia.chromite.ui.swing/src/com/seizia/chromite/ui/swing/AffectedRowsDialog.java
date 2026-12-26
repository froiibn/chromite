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
package com.seizia.chromite.ui.swing;

import org.jkiss.code.NotNull;

/**
 * A dialog with a {@link SqlConfirmDialog.AffectedRowsPanel} that asks whether to run its statement
 * ({@link SqlConfirmDialog#askWithRows}). EDT.
 *
 * 설계: 쿼리 창의 확인({@link SqlConfirmDialog})과 Chromite Agent의 확인({@link AiConfirmationDialog})은 보이는 것이 다르지만 행을 세고 스크립트를 저장하고
 * 답을 받는 순서는 같다. 그 순서는 한 곳에 두고 대화상자는 이만큼만 맞춘다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 767, docs/chromite/undo-script.md "Chromite Agent")
 */
interface AffectedRowsDialog {

    @NotNull
    SqlConfirmDialog.AffectedRowsPanel getRowsPanel();

    /**
     * Shows the dialog and returns when it is closed.
     */
    void open();

    /**
     * The script was not saved and the statement not sent: the user decides again.
     */
    void showNotSaved(@NotNull String reason);

    void dispose();
}
