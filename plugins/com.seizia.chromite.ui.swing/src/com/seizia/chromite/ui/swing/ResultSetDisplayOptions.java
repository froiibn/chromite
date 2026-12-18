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

import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import javax.swing.*;
import java.util.List;

/**
 * 결과 표의 표시 설정(Tools &gt; Options &gt; Query Results의 "결과 표" 절, SWT Data Editor &gt; Grid 페이지의 표시 항목, B-R26).
 *
 * 설계:
 * <ul>
 *     <li>키는 SWT {@code ResultSetPreferences}와 같은 이름이다. SWT에서 옮긴 설정 파일의 값이 그대로 쓰인다.</li>
 *     <li>표가 만들어질 때 결과 연결의 설정 저장소(연결별 값이 없으면 전체 설정)에서 한 번 읽는다({@link #read}). 그래서 다음 실행·정렬·다시 읽기부터
 *     보이고 열려 있는 표는 바뀌지 않는다. 저장소를 칸마다 읽지 않으려고 표의 client property에 둔다({@link #of}).</li>
 *     <li>기본값은 지금까지의 Swing 표 모양이다: 숫자만 오른쪽 정렬, 줄무늬·행 강조·공백 표시 없음, 열 너비에 이름 포함. SWT의 기본값
 *     (줄무늬, 행 강조, 날짜 오른쪽 정렬 켬)을 따르면 설정을 바꾸지 않은 사용자의 표가 달라진다.</li>
 *     <li>"열 너비를 값에만 맞추기"는 SWT {@code OPTION_EXCLUDE_COLUMN_NAME_FOR_WIDTH_CALC}처럼 머리글의 이름 대신 한 글자를 잰다
 *     ({@link #headerWidthValue}): 머리글의 정렬·필터 아이콘 자리는 남는다.</li>
 *     <li>공백 문자는 SWT {@code GridCellRenderer}의 표시 글자(·, », ¶, 전각 공백 °, 폭 없는 공백 █)로 바꾼다. 복사·내보내기·편집은 원래 값이다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-19 최초 작성 (앱 변경 452 P03, docs/chromite/swing-options.md "결과 표 표시")
 */
record ResultSetDisplayOptions(
    boolean oddRows,
    boolean highlightSelectedRows,
    boolean widthByValues,
    boolean rightJustifyNumbers,
    boolean rightJustifyDateTime,
    boolean showWhitespace
) {

    static final String PREF_ODD_ROWS = "resultset.show.oddRows"; //$NON-NLS-1$
    static final String PREF_HIGHLIGHT_SELECTED_ROWS = "resultset.highlight.selectedRows"; //$NON-NLS-1$
    static final String PREF_WIDTH_BY_VALUES = "resultset.calc.columnWidthByValues"; //$NON-NLS-1$
    static final String PREF_RIGHT_JUSTIFY_NUMBERS = "resultset.show.rightJustifyNumbers"; //$NON-NLS-1$
    static final String PREF_RIGHT_JUSTIFY_DATETIME = "resultset.show.rightJustifyDateTime"; //$NON-NLS-1$
    static final String PREF_SHOW_WHITESPACE = "resultset.show.whitespace.characters"; //$NON-NLS-1$

    static final List<String> KEYS = List.of(PREF_ODD_ROWS, PREF_HIGHLIGHT_SELECTED_ROWS, PREF_WIDTH_BY_VALUES,
        PREF_RIGHT_JUSTIFY_NUMBERS, PREF_RIGHT_JUSTIFY_DATETIME, PREF_SHOW_WHITESPACE);

    private static final String CLIENT_PROPERTY = "chromite.resultSetDisplayOptions"; //$NON-NLS-1$
    // The measured text of a header when only the values set the width (SWT measures "X")
    private static final String HEADER_WIDTH_TEXT = "X"; //$NON-NLS-1$

    /**
     * The settings of a result's connection, or the global ones without a connection.
     */
    @NotNull
    static ResultSetDisplayOptions read(@Nullable DBCExecutionContext context) {
        return read(context != null ? context.getDataSource().getContainer().getPreferenceStore() : DBWorkbench.getPlatform().getPreferenceStore());
    }

    @NotNull
    static ResultSetDisplayOptions read(@NotNull DBPPreferenceStore store) {
        registerDefaults();
        return new ResultSetDisplayOptions(store.getBoolean(PREF_ODD_ROWS), store.getBoolean(PREF_HIGHLIGHT_SELECTED_ROWS),
            store.getBoolean(PREF_WIDTH_BY_VALUES), store.getBoolean(PREF_RIGHT_JUSTIFY_NUMBERS),
            store.getBoolean(PREF_RIGHT_JUSTIFY_DATETIME), store.getBoolean(PREF_SHOW_WHITESPACE));
    }

    /**
     * The default (on) of the numbers' alignment goes to the global settings, so a connection without a value of its own
     * follows Tools &gt; Options; the other defaults are off.
     */
    static void registerDefaults() {
        DBWorkbench.getPlatform().getPreferenceStore().setDefault(PREF_RIGHT_JUSTIFY_NUMBERS, true);
    }

    /**
     * The settings a grid's table was made with, or the global ones for another table.
     */
    @NotNull
    static ResultSetDisplayOptions of(@NotNull JTable table) {
        return table.getClientProperty(CLIENT_PROPERTY) instanceof ResultSetDisplayOptions options ? options : read((DBCExecutionContext) null);
    }

    void install(@NotNull JTable table) {
        table.putClientProperty(CLIENT_PROPERTY, this);
    }

    /**
     * The header value to measure for a column's width.
     */
    @Nullable
    Object headerWidthValue(@Nullable Object name) {
        return widthByValues ? HEADER_WIDTH_TEXT : name;
    }

    boolean isRightAligned(@Nullable DBDAttributeBinding binding, boolean numeric) {
        return numeric ? rightJustifyNumbers : rightJustifyDateTime && binding != null && binding.getDataKind() == DBPDataKind.DATETIME;
    }

    /**
     * A cell's one-line text: line breaks become spaces, or with whitespace shown every whitespace character its sign.
     */
    @NotNull
    String toCellText(@NotNull String text) {
        if (!showWhitespace) {
            return text.replace('\r', ' ').replace('\n', ' ');
        }
        StringBuilder shown = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case ' ' -> shown.append('·');
                case '\t' -> shown.append('»');
                case '\r' -> {
                    shown.append('¶');
                    if (i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                        i++;
                    }
                }
                case '\n' -> shown.append('¶');
                case '　' -> shown.append('°');
                case '​' -> shown.append('█');
                default -> shown.append(c);
            }
        }
        return shown.toString();
    }
}
