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

import com.seizia.chromite.ext.h2.util.H2Utils;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.ui.swing.internal.SettingsMessages;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;

import javax.swing.*;
import java.awt.*;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.function.Predicate;

/**
 * Tools &gt; Options &gt; H2: the classes embedded H2 databases may load in aliases and triggers (SWT {@code PrefPageH2}).
 *
 * 설계:
 * <ul>
 *     <li>값은 H2 모델이 가진다({@link H2Utils#getUserAllowedClasses}, {@link H2Utils#setUserAllowedClasses}, 키는 모델 번들 밖에 열려 있지 않다).
 *     그래서 페이지 키 없이 저장소 밖 값으로 세고 저장한다({@link #getOtherChangeCount}, {@link #apply}).</li>
 *     <li>H2 번들이 시작될 때 이 목록을 JVM 속성 {@code h2.allowedClasses}로 넘기고 H2 드라이버는 그것을 한 번만 읽는다. 그래서 다시 시작해야
 *     적용된다(SWT도 다시 시작을 물었다). 목록이 {@code *} 하나면 내장 H2의 Java 소스 별칭·트리거도 허용된다({@code H2ConnectionImpl}의 오류 글이
 *     이 페이지를 가리킨다).</li>
 *     <li>한 줄에 쉼표로 여러 개를 적어도 나눠 읽는다. 모델이 목록을 쉼표로 이어 저장하고 쉼표로 나눠 읽기 때문에, 그러지 않으면 저장한 뒤에도
 *     바뀐 것으로 남는다.</li>
 *     <li>전역 설정이라 연결 대화상자에는 넣지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 365, docs/chromite/swing-options.md "PostgreSQL과 H2 (#365)")
 */
final class H2OptionsPage extends SettingsPage {

    private final JTextArea classesArea = new JTextArea(8, 40);

    H2OptionsPage() {
        JPanel form = new JPanel(new GridBagLayout());
        int row = OptionsDialog.addSection(form, 0, SettingsMessages.h2_tab);
        OptionsDialog.addRow(form, row, SettingsMessages.h2_allowed_classes, new JScrollPane(classesArea), SettingsMessages.h2_allowed_classes_hint);
        add(OptionsDialog.wrapPage(form), BorderLayout.CENTER);
        revertOther();
    }

    @NotNull
    @Override
    String getTitle() {
        return SettingsMessages.h2_tab;
    }

    @NotNull
    @Override
    Collection<String> getKeys() {
        return List.of();
    }

    @Override
    void load(@NotNull DBPPreferenceStore store) {
    }

    @Override
    void save(@NotNull Writer writer) {
    }

    @Override
    int getOtherChangeCount() {
        return getShownClasses().equals(H2Utils.getUserAllowedClasses()) ? 0 : 1;
    }

    @Override
    void revertOther() {
        classesArea.setText(String.join("\n", H2Utils.getUserAllowedClasses())); //$NON-NLS-1$
    }

    @Override
    void apply() throws DBException {
        List<String> classes = getShownClasses();
        if (!classes.equals(H2Utils.getUserAllowedClasses())) {
            H2Utils.setUserAllowedClasses(classes);
        }
    }

    /**
     * One class or package pattern per line, blank entries left out. A line is also split on commas, because the model stores the
     * list comma-separated and reads it back split on commas: a typed {@code a.*,b.*} would otherwise never match the saved value.
     */
    @NotNull
    private List<String> getShownClasses() {
        return classesArea.getText().lines()
            .flatMap(line -> Arrays.stream(line.split(","))) //$NON-NLS-1$
            .map(String::strip)
            .filter(Predicate.not(String::isEmpty))
            .toList();
    }
}
