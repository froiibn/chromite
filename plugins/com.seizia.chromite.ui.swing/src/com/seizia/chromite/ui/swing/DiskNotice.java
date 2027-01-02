/*
 * Chromite - Database Workbench
 * Copyright (C) 2026-2027 Chromite contributors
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

import com.formdev.flatlaf.util.UIScale;
import com.seizia.chromite.ui.swing.internal.ToolsMessages;
import org.jkiss.code.NotNull;

import javax.swing.*;
import java.awt.*;

/**
 * 쿼리 창 위의 알림 줄: 창의 파일이 디스크에서 바뀌었거나(다시 읽었거나, 다시 읽기를 권하거나) 없어졌다.
 *
 * 설계: 라이브러리 쿼리의 창({@link QueryLibraryEditor})과 SQL 파일의 창({@link SqlEditorPanel})이 같은 모양으로 알리도록 따로 둔다.
 * 언제 무엇을 알릴지는 창이 정한다.
 *
 * 변경 이력:
 * - 2027-01-02 QueryLibraryEditor에서 나눔 (작업 1448, docs/chromite/swing-query-library.md "바뀐 SQL 파일의 창")
 */
final class DiskNotice extends JPanel {

    private final JLabel label = new JLabel();
    private final JButton reloadButton = new JButton(ToolsMessages.library_disk_reload);
    private boolean warning;

    /**
     * @param reload    the user wants the version on disk
     * @param dismissed the user closed the notice
     */
    DiskNotice(@NotNull Runnable reload, @NotNull Runnable dismissed) {
        super(new BorderLayout(UIScale.scale(8), 0));
        setBorder(BorderFactory.createEmptyBorder(UIScale.scale(4), UIScale.scale(10), UIScale.scale(2), UIScale.scale(10)));
        label.setIconTextGap(UIScale.scale(6));
        add(label, BorderLayout.CENTER);
        reloadButton.setToolTipText(ToolsMessages.library_disk_reload_tip);
        reloadButton.addActionListener(e -> reload.run());
        JButton dismiss = new JButton(ToolsMessages.library_disk_dismiss);
        dismiss.addActionListener(e -> {
            setVisible(false);
            dismissed.run();
        });
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, UIScale.scale(4), 0));
        buttons.setOpaque(false);
        buttons.add(reloadButton);
        buttons.add(dismiss);
        add(buttons, BorderLayout.EAST);
        setVisible(false);
    }

    void show(boolean warning, @NotNull String text, boolean offerReload) {
        this.warning = warning;
        label.setIcon(UiIcons.get(warning ? "warning" : "info")); //$NON-NLS-1$ //$NON-NLS-2$
        label.setText(text);
        reloadButton.setVisible(offerReload);
        setVisible(true);
        revalidate();
    }

    /**
     * Whether the notice shown last was a warning: the window and the disk differ.
     */
    boolean isWarning() {
        return warning;
    }
}
