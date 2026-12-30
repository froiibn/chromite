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

import com.seizia.chromite.ui.swing.internal.CoreMessages;
import org.eclipse.osgi.util.NLS;
import org.fife.ui.rtextarea.RTextScrollPane;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPDataSourceContainer;

import javax.swing.*;
import java.awt.*;
import java.util.List;
import java.util.function.IntFunction;

/**
 * Object Explorer "View DDL" 문서 탭: 객체의 DDL을 읽기 전용으로 보여 준다.
 *
 * 설계: SQL 편집기와 같은 {@link SqlEditorPanel.SqlTextArea}(구문 강조, 테마 색)를 편집할 수 없게 해서 쓴다.
 * 실행·저장 대상이 아니므로 {@link SqlEditorPanel}(연결, 결과, 파일)을 쓰지 않는다. 고쳐서 실행하려면 "Script as > CREATE To"로 편집기를 연다.
 *
 * 변경 이력:
 * - 2026-11-06 E단계: 최초 작성 (docs/chromite/swing-frontend.md "구현 현황 — E단계")
 * - 2026-11-06 P1: Edit &gt; Find가 쓰는 편집기 접근자 (docs/chromite/swing-frontend.md "P1 디자인 적용")
 * - 2026-11-06 객체의 연결을 받아 그 SQL 방언으로 강조 (docs/chromite/design-spec.md "편집기 글꼴과 SQL 색")
 * - 2026-11-06 화면 문구를 CoreMessages로 옮김(OS 언어를 따름)
 * - 2026-11-08 DDL 형식 콤보({@link Formats}): Oracle 테이블·뷰·구체화된 뷰의 전체 / 저장소 제외 / 간단히, SWT DDL 탭과 같음
 *   (SWT 감사 O14, docs/chromite/swing-routines.md)
 * - 2026-11-12 객체의 연결 접근자: 텍스트 비교가 창 목록과 머리글에 연결을 보임 (docs/chromite/text-compare.md)
 * - 2026-12-02 DDL의 줄바꿈을 {@code \n}으로 바꿔 넣음({@link SqlFileContent#toEditorText}, 앱 변경 #217): 모델이 만든 DDL의 {@code \r\n}이
 *   문서에 CR로 남았다 (docs/chromite/swing-sql-editor-plus.md "SQL 서식과 편집 명령")
 * - 2026-12-30 받은 글을 그대로 돌려줌({@link #getDdl}): 쿼리 창에서 열 때 서버의 줄바꿈을 쓴다 (작업 1325, docs/chromite/swing-sql-editor-plus.md "줄바꿈")
 */
final class DdlViewerPanel extends JPanel {

    /**
     * The DDL formats of the object (SWT DDL tab combo): their labels, the one shown, and how to read the DDL in
     * another one.
     *
     * @param regenerate the DDL in the format of an index, read in a progress dialog; null if it failed or was canceled
     */
    record Formats(@NotNull List<String> labels, int selected, @NotNull IntFunction<String> regenerate) {
    }

    private final String title;
    @Nullable
    private final DBPDataSourceContainer dataSource;
    private final SqlEditorPanel.SqlTextArea textArea = new SqlEditorPanel.SqlTextArea();
    private String ddl;

    /**
     * @param dataSource connection of the object, for the keywords and functions of its SQL dialect
     * @param objectName full name of the object (tab title and header)
     * @param ddl        object definition
     * @param formats    DDL formats to choose from, or null
     */
    DdlViewerPanel(@Nullable DBPDataSourceContainer dataSource, @NotNull String objectName, @NotNull String ddl, @Nullable Formats formats) {
        super(new BorderLayout());
        this.title = objectName + " [DDL]";
        this.dataSource = dataSource;
        this.ddl = ddl;
        textArea.setDataSourceContainer(dataSource);
        // The DDL comes with the platform line separator (CRLF on Windows); the document holds "\n" only
        textArea.setText(SqlFileContent.toEditorText(ddl));
        textArea.setCaretPosition(0);
        textArea.setEditable(false);
        textArea.discardAllEdits();
        RTextScrollPane scrollPane = new RTextScrollPane(textArea, true);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        // The gutter takes its colors from the theme too, so the theme is applied once the scroll pane exists
        textArea.applyTheme();

        JLabel header = new JLabel(NLS.bind(CoreMessages.ddl_header, objectName));
        header.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        if (formats == null) {
            add(header, BorderLayout.NORTH);
        } else {
            JComboBox<String> formatCombo = new JComboBox<>(formats.labels().toArray(new String[0]));
            formatCombo.setSelectedIndex(formats.selected());
            formatCombo.setToolTipText(CoreMessages.ddl_format_tip);
            int[] shown = {formats.selected()};
            formatCombo.addActionListener(e -> {
                int index = formatCombo.getSelectedIndex();
                if (index < 0 || index == shown[0]) {
                    return;
                }
                String formatted = formats.regenerate().apply(index);
                if (formatted == null) {
                    // Failed or canceled: the text still shows the previous format
                    formatCombo.setSelectedIndex(shown[0]);
                    return;
                }
                shown[0] = index;
                this.ddl = formatted;
                textArea.setText(SqlFileContent.toEditorText(formatted));
                textArea.setCaretPosition(0);
                textArea.discardAllEdits();
            });
            JPanel top = new JPanel(new BorderLayout());
            top.add(header, BorderLayout.CENTER);
            JPanel formatPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 2));
            formatPanel.add(new JLabel(CoreMessages.ddl_format));
            formatPanel.add(formatCombo);
            top.add(formatPanel, BorderLayout.EAST);
            add(top, BorderLayout.NORTH);
        }
        add(scrollPane, BorderLayout.CENTER);
    }

    @NotNull
    String getTitle() {
        return title;
    }

    /**
     * Connection of the object (Compare shows it with the tab's title), or null.
     */
    @Nullable
    DBPDataSourceContainer getDataSourceContainer() {
        return dataSource;
    }

    /**
     * The definition shown, with its own line breaks.
     */
    @NotNull
    String getDdl() {
        return ddl;
    }

    /**
     * The read-only text, for Edit &gt; Find and Compare.
     */
    @NotNull
    SqlEditorPanel.SqlTextArea getTextArea() {
        return textArea;
    }
}
