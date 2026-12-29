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

import com.seizia.chromite.ext.postgresql.model.data.PostgreHStoreValueHandler;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import com.seizia.chromite.ui.swing.internal.ValueEditMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDCollection;
import com.seizia.chromite.model.data.DBDComplexValue;
import com.seizia.chromite.model.data.DBDComposite;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDValueCloneable;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.impl.jdbc.data.JDBCCompositeStatic;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 결과 칸 하나를 대화상자로 고치는 값 편집기: 참조 값 고르기, MySQL/MariaDB {@code SET} 값 고르기, 배열·구조체·hstore 항목 편집.
 * 그리드의 "값 편집"(Shift+Enter)과 칸 편집기의 단추가 연다({@link ResultSetGrid}).
 *
 * 설계:
 * <ul>
 *     <li>SWT는 값 관리자 확장점({@code ReferenceValueEditor}, {@code ComplexObjectEditor}, {@code MySQLEnumValueManager})이 값 형식마다
 *     편집기를 만들었다. Swing에는 그 확장점이 없어 칸의 형식을 모델 정보로만 판단한다({@link #getKind}): 열의 외래 키(바인딩이 이미 아는 관계,
 *     DB를 읽지 않음), {@code SET} 열({@link ResultSetEditModel#isMultiValueColumn}), 자료형 {@code ARRAY}·{@code STRUCT}, PostgreSQL hstore 처리기.</li>
 *     <li>대화상자는 값만 만든다. 결과는 열의 값 처리기로 셀 값이 되고({@link ResultSetEditModel#parseObject}) 다른 셀 편집처럼 저장할 때 DB에 쓴다.
 *     그래서 저장·저장하고 커밋, 실행 취소 규칙이 그대로다(swing-grid-editing.md). DB를 바꾸지 않으므로 OK가 기본 단추이고 Esc는 취소다.</li>
 *     <li>배열·구조체 항목은 글자로 고친다. 글자는 항목 형식의 값 처리기가 편집 형식으로 만들고 값으로 바꾼다(SWT {@code ComplexObjectEditor}가
 *     항목마다 값 처리기를 부르는 것과 같음). 새 값은 원래 값 객체를 복제해 항목만 바꾼다({@link DBDValueCloneable}): 요소 형식과 바인딩 방식이
 *     그대로 남아 PostgreSQL 처리기가 배열 문자열·복합 형식 문자열로 바인딩한다. 안에 든 배열·구조체는 여기서 고치지 않는다: 글자로 고치는 열은
 *     셀 글자로(F2) 고치고, 대화상자로만 고치는 열(Oracle 컬렉션·객체, F2도 이 대화상자를 엶)에서는 고칠 수 없다. 안내 문구도 열에 따라 다르다.
 *     글자를 바꾸지 않은 항목은 읽어 온 값 그대로다({@link EntriesEditor#parseItem}): 편집 형식은 표시 형식이라 값을 다 보이지 않을 수 있다
 *     (시각의 소수 초).</li>
 *     <li>편집 글자에 줄바꿈(LF, CR)이 있는 항목(hstore는 키도)은 표에서 고치지 않는다({@link #keepLineBreakEntries}). 항목 편집기는 한 줄
 *     {@code JTextField}이고 그 문서는 LF를 공백으로 바꿔 받아, 편집기를 열었다 닫기만 해도 줄바꿈이 공백으로 저장되었다. 그런 항목은 안에 든
 *     배열·구조체처럼 읽어 온 값 그대로 두고(흐리게, 까닭은 도구 설명), 값은 셀을 값 패널에서 글자로 고친다(그 칸의 F2가 값 패널을 엶).
 *     SWT는 항목의 Shift+Enter로 여러 줄 편집기를 열었지만, 이 대화상자에는 여러 줄 편집기가 없어 새로 만들지 않는다.</li>
 *     <li>항목은 결과 표의 칸과 같은 한 줄 글자로 보인다({@link ResultSetDisplayOptions#toCellText}, 결과 연결의 공백 문자 표시 설정을 따름).
 *     표의 칸 그리기는 줄바꿈을 그리지 않아 "a⏎b"가 "ab"인 항목과 같아 보이기 때문이다. 표의 값(복사되는 글자)은 항목 글자 그대로다.
 *     {@code SET}의 확인란 글자와 커서 행의 칸도 같다. 확인란은 보이는 글자가 아니라 허용 값으로 결과 글자를 만든다.</li>
 *     <li>hstore 값은 모델이 문자열로 다룬다({@code PostgreHStoreValueHandler}). 키·값 표로 고치고 PostgreSQL hstore 입력 형식
 *     ({@code "키"=>"값", "키"=>NULL}, 큰따옴표·역슬래시는 역슬래시로 이스케이프)으로 만든다({@link #formatHStore}, {@link #parseHStore}).</li>
 *     <li>NULL 항목은 회색 NULL로 보이고 "항목을 NULL로"로 만든다. 빈 글자는 빈 문자열이다(빈 문자열과 NULL을 구분).</li>
 *     <li>Oracle 객체 형식(일반 JDBC 구조체, {@link ResultSetEditModel#isDialogOnlyColumn})은 복제하지 않고 같은 형식의 새 구조체를 속성 값으로
 *     만든다({@link #rebuildStruct}). 일반 JDBC 구조체는 읽어 온 구조체가 있으면 속성과 상관없이 그것을 바인딩하므로, 읽어 온 구조체가 없는 값이어야
 *     바인딩할 때 속성 값으로 구조체를 만든다({@code Connection.createStruct}). 속성이 모두 NULL이면 모델이 값 전체를 NULL로 바인딩하므로 막는다.
 *     형식을 모델이 모르는 구조체는 만들 수 없어 고치지 않는다.</li>
 *     <li>값 객체가 없는 칸(Set NULL 뒤)의 배열은 처리기가 만든 빈 배열로 연다. 대화상자로만 고치는 열(Oracle 컬렉션)은 처리기가 글자로 값을
 *     만들지 않으므로 열의 NULL 컬렉션(요소 형식을 가짐)으로 연다.</li>
 *     <li>값 보기({@link #view}): 편집하지 않는 칸의 구조체 속성과 커서 행({@link ResultSetCursorView})을 같은 표 모양으로 읽기 전용으로 보인다.
 *     구조체는 고치지 않는 이유를 아래 줄에 쓴다. 대화상자에는 닫기만 있다({@link #showView}).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성: 참조 값·SET·배열·구조체·hstore 편집기 (docs/chromite/swing-value-editors.md)
 * - 2026-11-09 한국어 메뉴 이름의 끝 말줄임표를 없앤 것에 맞춰 주석의 메뉴 이름을 고침 (docs/chromite/swing-l10n.md)
 * - 2026-11-28 항목 표의 Ctrl+C가 결과 표처럼 복사({@link ResultSetCopyFormats.TableCopyHandler}: 필요할 때 따옴표, 이스케이프한 HTML)
 *   (앱 변경 #189, docs/chromite/swing-grid-editing.md "엑셀로 붙여넣는 복사")
 * - 2026-12-15 Oracle 객체 형식 편집(속성 값으로 새 구조체), 값 보기(구조체·커서, 읽기 전용) (앱 변경 414 P11, docs/chromite/swing-value-editors.md)
 * - 2026-12-16 NULL 구조체는 "값 전체가 NULL"이 켜진 채 열림(모델이 NULL 객체를 NULL로 나타내게 되어), NULL로 둔 칸(값 객체 없음)도 열의
 *   처리기가 만든 NULL 구조체로 열어 값으로 바꿀 수 있음 (결함 423, docs/chromite/swing-value-editors.md)
 * - 2026-12-17 대화상자로만 고치는 배열 열(Oracle 컬렉션)은 값 객체가 없을 때 열의 NULL 컬렉션으로 엶: "{}" 글자는 그 처리기가 받지 않는다
 *   (결함 432, docs/chromite/swing-value-editors.md)
 * - 2026-12-19 열지 못하는 까닭이 열에 맞게 나옴: 대화상자로만 고치는 열에는 F2(그 열에서는 같은 대화상자를 엶)를 권하지 않고, 속성이 없는
 *   구조체는 "안에 든 배열·구조체"가 아님 (결함 441, docs/chromite/swing-value-editors.md)
 * - 2026-12-19 글자를 바꾸지 않은 항목은 읽어 온 값 그대로: 모든 항목을 편집 글자에서 다시 읽어, 다른 항목만 고쳐도 시각 속성·요소의
 *   소수 초가 잘려 저장되었다 (결함 434, docs/chromite/swing-value-editors.md)
 * - 2026-12-19 줄바꿈이 있는 항목은 읽기 전용, 까닭은 도구 설명({@link #keepLineBreakEntries}): 한 줄 항목 편집기가 LF를 공백으로 바꿔,
 *   편집기를 열었다 닫기만 해도 줄바꿈이 공백으로 저장되었다 (결함 464, docs/chromite/swing-value-editors.md)
 * - 2026-12-19 항목이 결과 표처럼 한 줄로 보임({@link ResultSetDisplayOptions#toCellText}): 줄바꿈이 빠져 "a⏎b"가 "ab"로 보였다
 *   (결함 480, docs/chromite/swing-value-editors.md)
 * - 2026-12-19 {@code SET} 확인란과 값 보기의 커서 행이 결과 표처럼 한 줄로 보임: 줄바꿈이 빠져 "a⏎b"가 "ab"로 보였다. 확인란의 결과 글자는
 *   허용 값에서 만듦 (결함 486, docs/chromite/swing-value-editors.md "SET", "커서 보기")
 * - 2026-12-29 앞부분만 보이는 항목은 읽기 전용: 잘린 글이 값으로 저장됐다 (작업 1209, docs/chromite/swing-data-transfer.md "잘린 글")
 * - 2026-12-29 배열 처리기가 없는 DB에서 NULL로 둔 배열 칸을 빈 배열로 엶. <code>{}</code>라는 글이 요소로 있었다
 *   (작업 1260, docs/chromite/array-text.md)
 * - 2026-12-29 앞부분만 보이는 항목도 복사하면 값 전체임
 *   (작업 1253, docs/chromite/swing-result-viewer.md "표 밖의 복사")
 */
final class ResultSetValueDialogs {

    /**
     * The kind of value dialog of a cell.
     */
    enum Kind {
        /**
         * A column of a foreign key: pick a key of the referenced table ({@link ResultSetReferencePicker}).
         */
        REFERENCE,
        /**
         * MySQL/MariaDB {@code SET}: check any of the allowed values.
         */
        MULTI_VALUE,
        ARRAY,
        STRUCT,
        HSTORE
    }

    /**
     * What a dialog made: the input for the column's value handler ({@link ResultSetEditModel#parseObject}), or null
     * for NULL.
     */
    record Picked(@Nullable Object input) {
    }

    private ResultSetValueDialogs() {
    }

    /**
     * The dialog of a cell's column, or null when the cell is only typed (no database access).
     */
    @Nullable
    static Kind getKind(@NotNull ResultSetEditModel model, int column) {
        DBDAttributeBinding binding = model.getAttributes()[column];
        if (model.isMultiValueColumn(column)) {
            return Kind.MULTI_VALUE;
        }
        if (!ResultSetReferences.getCellAssociations(binding).isEmpty()) {
            return Kind.REFERENCE;
        }
        DBPDataKind dataKind = binding.getDataKind();
        if (dataKind == DBPDataKind.ARRAY) {
            return Kind.ARRAY;
        }
        if (dataKind == DBPDataKind.STRUCT) {
            return Kind.STRUCT;
        }
        if (binding.getValueHandler() instanceof PostgreHStoreValueHandler) {
            return Kind.HSTORE;
        }
        return null;
    }

    /**
     * Opens the dialog of a cell (EDT, modal).
     *
     * @return what to put in the cell, or null if the dialog was canceled
     */
    @Nullable
    static Picked edit(@NotNull Component parent, @NotNull ResultSetEditModel model, int row, int column) {
        Kind kind = getKind(model, column);
        if (kind == null) {
            return null;
        }
        Object value = model.getRow(row).values[column];
        try {
            return switch (kind) {
                case REFERENCE -> ResultSetReferencePicker.pick(parent, model, row, column);
                case MULTI_VALUE -> chooseSetValues(parent, model, column, value);
                case ARRAY -> editArray(parent, model, column, value);
                case STRUCT -> editStruct(parent, model, column, value);
                case HSTORE -> editHStore(parent, model, column, value);
            };
        } catch (DBCException e) {
            JOptionPane.showMessageDialog(parent, NLS.bind(ValueEditMessages.valueedit_cant_edit, ErrorText.describeLine(e)),
                model.getAttributes()[column].getName(), JOptionPane.WARNING_MESSAGE);
            return null;
        }
    }

    /**
     * Whether View Value shows a cell's value: the rows of a cursor ({@link ResultSetCursorView}), or the attributes of
     * a structure that is not edited in its dialog.
     */
    static boolean canView(@Nullable Object value) {
        return value instanceof ResultSetCursorView.Snapshot
            || value instanceof DBDComposite composite && !DBUtils.isNullValue(composite) && composite.getAttributeCount() > 0;
    }

    /**
     * View Value (EDT, modal): a cursor's rows, or a structure's attributes read-only with the reason it is not edited.
     *
     * @param reason why the value is not edited, or null
     */
    static void view(@NotNull Component parent, @NotNull DBDAttributeBinding binding, @NotNull Object value, @Nullable String reason) {
        if (value instanceof ResultSetCursorView.Snapshot snapshot) {
            DBPDataSource dataSource = binding.getDataSource();
            ResultSetCursorView.show(parent, binding.getName(), snapshot, dataSource != null
                ? ResultSetDisplayOptions.read(dataSource.getContainer().getPreferenceStore())
                : ResultSetDisplayOptions.read((DBCExecutionContext) null));
        } else if (value instanceof DBDComposite composite && binding.getDataSource() != null) {
            List<Entry> entries;
            try {
                entries = readStructEntries(binding.getDataSource(), composite, new DBDValueHandler[composite.getAttributes().length]);
            } catch (DBCException e) {
                JOptionPane.showMessageDialog(parent, NLS.bind(ValueEditMessages.valueedit_cant_edit, ErrorText.describeLine(e)),
                    binding.getName(), JOptionPane.WARNING_MESSAGE);
                return;
            }
            entries.forEach(entry -> entry.readOnly = true);
            EntriesEditor editor = new EntriesEditor(EntriesEditor.Mode.STRUCT, entries,
                ResultSetDisplayOptions.read(binding.getDataSource().getContainer().getPreferenceStore()), true);
            showView(parent, NLS.bind(ValueEditMessages.valueedit_struct_view_title, binding.getName()), editor.panel, reason);
        }
    }

    /**
     * A modal dialog that only shows: content, a note line and Close (also Esc and Enter).
     */
    static void showView(@NotNull Component parent, @NotNull String title, @NotNull JComponent content, @Nullable String note) {
        JDialog dialog = new JDialog(parent instanceof Window w ? w : SwingUtilities.getWindowAncestor(parent), title, Dialog.ModalityType.APPLICATION_MODAL);
        JButton closeButton = new JButton(EditorMessages.editor_common_close);
        closeButton.addActionListener(e -> dialog.dispose());
        JLabel noteLabel = new JLabel(note == null ? " " : note); //$NON-NLS-1$
        noteLabel.setToolTipText(note);
        noteLabel.putClientProperty(com.formdev.flatlaf.FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        JPanel south = new JPanel(new BorderLayout(8, 0));
        south.add(noteLabel, BorderLayout.CENTER);
        south.add(closeButton, BorderLayout.EAST);
        JPanel root = new JPanel(new BorderLayout(0, 8));
        root.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        root.add(content, BorderLayout.CENTER);
        root.add(south, BorderLayout.SOUTH);
        dialog.setContentPane(root);
        dialog.getRootPane().setDefaultButton(closeButton);
        dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
            JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.pack();
        dialog.setLocationRelativeTo(parent);
        dialog.setVisible(true);
    }

    private static boolean isNullable(@NotNull DBDAttributeBinding binding) {
        return binding.getAttribute() == null || !binding.getAttribute().isRequired();
    }

    //////////////////////////////////////////////////////////
    // SET

    /**
     * MySQL/MariaDB {@code SET} (SWT {@code MySQLEnumValueManager}): check boxes of the allowed values. The text is the
     * checked values in their declared order, separated by commas, as MySQL writes it. A box shows its value on one line as
     * the grid shows a cell (the box would draw "a&lt;LF&gt;b" as "ab"), so the text is made from the allowed values, not
     * from the boxes' labels.
     */
    @Nullable
    private static Picked chooseSetValues(@NotNull Component parent, @NotNull ResultSetEditModel model, int column, @Nullable Object value) {
        DBDAttributeBinding binding = model.getAttributes()[column];
        String[] allowed = model.getEnumValues(column);
        if (allowed == null) {
            return null;
        }
        Set<String> current = new HashSet<>();
        boolean isNull = DBUtils.isNullValue(value);
        if (!isNull) {
            current.addAll(Arrays.asList(value.toString().split(","))); //$NON-NLS-1$
        }
        JPanel boxes = new JPanel(new GridLayout(0, 1, 0, 2));
        List<JCheckBox> checks = new ArrayList<>();
        ResultSetDisplayOptions displayOptions = ResultSetDisplayOptions.read(model.getExecutionContext());
        for (String allowedValue : allowed) {
            JCheckBox check = new JCheckBox(displayOptions.toCellText(allowedValue), current.contains(allowedValue));
            checks.add(check);
            boxes.add(check);
        }
        JCheckBox nullBox = new JCheckBox(ValueEditMessages.valueedit_value_null, isNull);
        nullBox.addActionListener(e -> checks.forEach(check -> check.setEnabled(!nullBox.isSelected())));
        checks.forEach(check -> check.setEnabled(!isNull));

        JPanel content = new JPanel(new BorderLayout(0, 6));
        content.add(new JLabel(ValueEditMessages.valueedit_set_hint), BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(boxes);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setPreferredSize(new Dimension(320, Math.min(320, boxes.getPreferredSize().height + 8)));
        content.add(scroll, BorderLayout.CENTER);
        if (isNullable(binding)) {
            content.add(nullBox, BorderLayout.SOUTH);
        }
        ValueDialog dialog = new ValueDialog(parent, NLS.bind(ValueEditMessages.valueedit_set_title, binding.getName()), content, () -> {
            if (nullBox.isSelected()) {
                return new Picked(null);
            }
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < checks.size(); i++) {
                if (checks.get(i).isSelected()) {
                    if (!text.isEmpty()) {
                        text.append(',');
                    }
                    text.append(allowed[i]);
                }
            }
            return new Picked(text.toString());
        });
        return dialog.open();
    }

    //////////////////////////////////////////////////////////
    // Array, structure, hstore

    /**
     * Array elements (SWT {@code ComplexObjectEditor} for collections): one line per element, added, removed and moved.
     */
    @Nullable
    private static Picked editArray(@NotNull Component parent, @NotNull ResultSetEditModel model, int column, @Nullable Object value)
        throws DBCException {
        DBDAttributeBinding binding = model.getAttributes()[column];
        DBDCollection collection = value instanceof DBDCollection c ? c : null;
        if (collection == null) {
            // A cell set to NULL holds no value object: the handler makes an empty array, or for a column edited in its
            // dialog only (no value of text) the column's NULL collection
            Object made = model.isDialogOnlyColumn(column) ? model.parseObject(column, null) : model.makeEmptyArray(column);
            collection = made instanceof DBDCollection c ? c : null;
        }
        if (collection == null || collection.getComponentType() == null) {
            throw new DBCException(ValueEditMessages.valueedit_no_element_type);
        }
        DBSTypedObject itemType = collection.getComponentType();
        DBDValueHandler itemHandler = collection.getComponentValueHandler();
        List<Entry> entries = new ArrayList<>();
        for (int i = 0; i < collection.getItemCount(); i++) {
            Object item = collection.getItem(i);
            if (item instanceof DBDComplexValue && !DBUtils.isNullValue(item)) {
                // F2 opens this dialog again on a column edited in its dialog only
                throw new DBCException(model.isDialogOnlyColumn(column)
                    ? ValueEditMessages.valueedit_nested_not_editable : ValueEditMessages.valueedit_nested_read_only);
            }
            entries.add(Entry.of(null, itemHandler, itemType, item));
        }
        keepLineBreakEntries(entries, model, column, false);
        DBDCollection original = collection;
        EntriesEditor editor = new EntriesEditor(EntriesEditor.Mode.ARRAY, entries, ResultSetDisplayOptions.read(model.getExecutionContext()));
        boolean nullable = isNullable(binding);
        return openEntries(parent, NLS.bind(ValueEditMessages.valueedit_array_title, binding.getName()), editor,
            nullable, DBUtils.isNullValue(value), () -> {
                Object[] items = new Object[editor.entries.size()];
                try (DBCSession session = openSession(model)) {
                    for (int i = 0; i < items.length; i++) {
                        items[i] = editor.parseItem(i, session, itemHandler, itemType);
                    }
                }
                if (original instanceof DBDValueCloneable cloneable) {
                    // Same element type and handler: the column's handler binds it as it binds fetched arrays
                    DBDCollection copy = (DBDCollection) cloneable.cloneValue(new VoidProgressMonitor());
                    copy.setContents(items);
                    return new Picked(copy);
                }
                return new Picked(items);
            });
    }

    /**
     * Composite attributes (SWT {@code ComplexObjectEditor} for structures): one line per attribute, with its type.
     */
    @Nullable
    private static Picked editStruct(@NotNull Component parent, @NotNull ResultSetEditModel model, int column, @Nullable Object value)
        throws DBCException {
        DBDAttributeBinding binding = model.getAttributes()[column];
        if (value == null) {
            // A cell set to NULL holds no value object: the handler makes the column's NULL structure, which has the
            // type's attributes to fill
            value = model.parseObject(column, null);
        }
        if (!(value instanceof DBDComposite composite) || composite.getAttributeCount() == 0 || !(composite instanceof DBDValueCloneable)) {
            // No attributes to list: a column edited in its dialog only can't make a value of this type, another column
            // takes its text
            throw new DBCException(model.isDialogOnlyColumn(column)
                ? ValueEditMessages.valueedit_struct_type_unknown : ValueEditMessages.valueedit_no_dialog);
        }
        // A generic JDBC structure (Oracle object type) is written as a structure made of its attribute values
        boolean rebuilt = model.isDialogOnlyColumn(column);
        if (rebuilt && !(composite instanceof JDBCCompositeStatic)) {
            // Its type is not known to the model (a dynamic structure): no structure of that type can be made
            throw new DBCException(ValueEditMessages.valueedit_struct_type_unknown);
        }
        DBSAttributeBase[] attributes = composite.getAttributes();
        DBDValueHandler[] handlers = new DBDValueHandler[attributes.length];
        List<Entry> entries = readStructEntries(model.getExecutionContext().getDataSource(), composite, handlers);
        keepLineBreakEntries(entries, model, column, false);
        EntriesEditor editor = new EntriesEditor(EntriesEditor.Mode.STRUCT, entries, ResultSetDisplayOptions.read(model.getExecutionContext()));
        // A NULL structure opens as NULL; without the NULL box (NOT NULL column) its attributes stay editable
        boolean nullable = isNullable(binding);
        return openEntries(parent, NLS.bind(ValueEditMessages.valueedit_struct_title, binding.getName()), editor,
            nullable, nullable && DBUtils.isNullValue(composite), () -> {
                try (DBCSession session = openSession(model)) {
                    if (rebuilt) {
                        return new Picked(rebuildStruct(session, composite, attributes, handlers, editor));
                    }
                    DBDComposite copy = (DBDComposite) ((DBDValueCloneable) composite).cloneValue(new VoidProgressMonitor());
                    for (int i = 0; i < attributes.length; i++) {
                        if (!editor.entries.get(i).readOnly) {
                            copy.setAttributeValue(attributes[i], editor.parseItem(i, session, handlers[i], attributes[i]));
                        }
                    }
                    return new Picked(copy);
                }
            });
    }

    /**
     * The attribute lines of a composite (nested arrays and structures read-only).
     *
     * @param handlers receives the value handler of each attribute
     */
    @NotNull
    private static List<Entry> readStructEntries(@NotNull DBPDataSource dataSource, @NotNull DBDComposite composite, @NotNull DBDValueHandler[] handlers)
        throws DBCException {
        DBSAttributeBase[] attributes = composite.getAttributes();
        List<Entry> entries = new ArrayList<>();
        for (int i = 0; i < attributes.length; i++) {
            handlers[i] = DBUtils.findValueHandler(dataSource, attributes[i]);
            Object item = composite.getAttributeValue(attributes[i]);
            Entry entry = Entry.of(attributes[i].getName(), handlers[i], attributes[i], item);
            entry.type = attributes[i].getTypeName();
            // Nested arrays and structures keep their value: edited as the cell's text, or not at all in a column edited in
            // its dialog only
            entry.readOnly |= item instanceof DBDComplexValue && !DBUtils.isNullValue(item);
            entries.add(entry);
        }
        return entries;
    }

    /**
     * Makes the entries whose text holds a line break read-only, with the reason as their tool tip. The table's editor is
     * a one-line {@code JTextField}, whose document turns each line feed into a space, so ending an edit there changed
     * the value even when nothing was typed. A read-only entry keeps the value read ({@link EntriesEditor#parseItem}; an
     * hstore entry its text). The value is edited as the cell's text in the value panel, which F2 opens on a cell with a
     * line break; a column edited in its dialog only takes no text.
     *
     * @param keys whether the keys are edited too (hstore)
     */
    private static void keepLineBreakEntries(@NotNull List<Entry> entries, @NotNull ResultSetEditModel model, int column, boolean keys) {
        String reason = model.isDialogOnlyColumn(column)
            ? ValueEditMessages.valueedit_line_break_not_editable : ValueEditMessages.valueedit_line_break_read_only;
        for (Entry entry : entries) {
            if (!entry.readOnly && (ResultSetEditModel.hasLineBreak(entry.text)
                || (keys && entry.key != null && ResultSetEditModel.hasLineBreak(entry.key)))) {
                entry.readOnly = true;
                entry.readOnlyReason = reason;
            }
        }
    }

    /**
     * A new structure of the composite's type with the edited attribute values. The generic JDBC structure binds the
     * structure it was fetched as, whatever its attributes are now ({@code JDBCComposite.getStructValue}); one made
     * without a fetched structure is created from its attribute values when it is bound ({@code Connection.createStruct}).
     *
     * @throws DBCException an attribute is not valid, or every attribute is NULL (the structure would be bound as NULL)
     */
    @NotNull
    private static DBDComposite rebuildStruct(
        @NotNull DBCSession session,
        @NotNull DBDComposite composite,
        @NotNull DBSAttributeBase[] attributes,
        @NotNull DBDValueHandler[] handlers,
        @NotNull EntriesEditor editor
    ) throws DBCException {
        JDBCCompositeStatic copy = new JDBCCompositeStatic(session, composite.getDataType(), null);
        for (int i = 0; i < attributes.length; i++) {
            copy.setAttributeValue(attributes[i], editor.parseItem(i, session, handlers[i], attributes[i]));
        }
        if (copy.isNull()) {
            throw new DBCException(ValueEditMessages.valueedit_struct_all_null);
        }
        return copy;
    }

    /**
     * PostgreSQL hstore: key and value lines. Values may be NULL; keys can't.
     */
    @Nullable
    private static Picked editHStore(@NotNull Component parent, @NotNull ResultSetEditModel model, int column, @Nullable Object value)
        throws DBCException {
        DBDAttributeBinding binding = model.getAttributes()[column];
        boolean isNull = DBUtils.isNullValue(value);
        List<Entry> entries = new ArrayList<>();
        if (!isNull) {
            for (String[] pair : parseHStore(value.toString())) {
                Entry entry = new Entry(pair[0], pair[1] == null ? "" : pair[1], pair[1] == null);
                entries.add(entry);
            }
        }
        keepLineBreakEntries(entries, model, column, true);
        EntriesEditor editor = new EntriesEditor(EntriesEditor.Mode.HSTORE, entries, ResultSetDisplayOptions.read(model.getExecutionContext()));
        return openEntries(parent, NLS.bind(ValueEditMessages.valueedit_hstore_title, binding.getName()), editor,
            isNullable(binding), isNull, () -> {
                List<String[]> pairs = new ArrayList<>();
                Set<String> keys = new HashSet<>();
                for (int i = 0; i < editor.entries.size(); i++) {
                    Entry entry = editor.entries.get(i);
                    String key = CommonUtils.notEmpty(entry.key);
                    if (key.isEmpty()) {
                        throw new DBCException(NLS.bind(ValueEditMessages.valueedit_empty_key, i + 1));
                    }
                    if (!keys.add(key)) {
                        throw new DBCException(NLS.bind(ValueEditMessages.valueedit_duplicate_key, key));
                    }
                    pairs.add(new String[]{key, entry.isNull ? null : entry.text});
                }
                return new Picked(formatHStore(pairs));
            });
    }

    @NotNull
    private static DBCSession openSession(@NotNull ResultSetEditModel model) {
        return model.getExecutionContext().openSession(new VoidProgressMonitor(), DBCExecutionPurpose.UTIL, "Make value from editor"); //$NON-NLS-1$
    }

    /**
     * Shows the entries table with the whole-value NULL box and waits.
     */
    @Nullable
    private static Picked openEntries(
        @NotNull Component parent,
        @NotNull String title,
        @NotNull EntriesEditor editor,
        boolean nullable,
        boolean isNull,
        @NotNull ValueMaker maker
    ) {
        JCheckBox nullBox = new JCheckBox(ValueEditMessages.valueedit_value_null, isNull);
        editor.setEnabledAll(!isNull);
        nullBox.addActionListener(e -> editor.setEnabledAll(!nullBox.isSelected()));
        JPanel content = new JPanel(new BorderLayout(0, 6));
        content.add(editor.panel, BorderLayout.CENTER);
        if (nullable) {
            content.add(nullBox, BorderLayout.SOUTH);
        }
        ValueDialog dialog = new ValueDialog(parent, title, content, () -> {
            if (nullBox.isSelected()) {
                return new Picked(null);
            }
            editor.stopEditing();
            return maker.make();
        });
        return dialog.open();
    }

    //////////////////////////////////////////////////////////
    // hstore text

    /**
     * Parses hstore text ({@code "a"=>"1", b=>NULL}; PostgreSQL output quotes every key and value, input may leave
     * them bare).
     *
     * @return key and value pairs in order; a NULL value is null
     * @throws DBCException not hstore text
     */
    @NotNull
    static List<String[]> parseHStore(@NotNull String text) throws DBCException {
        List<String[]> pairs = new ArrayList<>();
        int[] position = {0};
        skipSpaces(text, position);
        while (position[0] < text.length()) {
            String key = readHStoreToken(text, position, true);
            skipSpaces(text, position);
            if (!text.startsWith("=>", position[0])) { //$NON-NLS-1$
                throw new DBCException("Expected => at position " + (position[0] + 1) + " of the hstore value"); //$NON-NLS-1$ //$NON-NLS-2$
            }
            position[0] += 2;
            skipSpaces(text, position);
            boolean quoted = position[0] < text.length() && text.charAt(position[0]) == '"';
            String value = readHStoreToken(text, position, false);
            pairs.add(new String[]{key, !quoted && "NULL".equalsIgnoreCase(value) ? null : value}); //$NON-NLS-1$
            skipSpaces(text, position);
            if (position[0] < text.length()) {
                if (text.charAt(position[0]) != ',') {
                    throw new DBCException("Expected a comma at position " + (position[0] + 1) + " of the hstore value"); //$NON-NLS-1$ //$NON-NLS-2$
                }
                position[0]++;
                skipSpaces(text, position);
            }
        }
        return pairs;
    }

    private static void skipSpaces(@NotNull String text, @NotNull int[] position) {
        while (position[0] < text.length() && Character.isWhitespace(text.charAt(position[0]))) {
            position[0]++;
        }
    }

    @NotNull
    private static String readHStoreToken(@NotNull String text, @NotNull int[] position, boolean key) throws DBCException {
        StringBuilder token = new StringBuilder();
        int i = position[0];
        if (i < text.length() && text.charAt(i) == '"') {
            i++;
            while (true) {
                if (i >= text.length()) {
                    throw new DBCException("Unterminated quoted string in the hstore value"); //$NON-NLS-1$
                }
                char c = text.charAt(i++);
                if (c == '\\' && i < text.length()) {
                    token.append(text.charAt(i++));
                } else if (c == '"') {
                    break;
                } else {
                    token.append(c);
                }
            }
        } else {
            // A bare token ends at a space, a comma, or (a key) at =>
            while (i < text.length()) {
                char c = text.charAt(i);
                if (Character.isWhitespace(c) || c == ',' || (key && text.startsWith("=>", i))) { //$NON-NLS-1$
                    break;
                }
                token.append(c == '\\' && i + 1 < text.length() ? text.charAt(++i) : c);
                i++;
            }
            if (token.isEmpty()) {
                throw new DBCException("Empty token at position " + (position[0] + 1) + " of the hstore value"); //$NON-NLS-1$ //$NON-NLS-2$
            }
        }
        position[0] = i;
        return token.toString();
    }

    /**
     * Makes hstore input text: every key and value quoted, {@code \} and {@code "} escaped, NULL values bare.
     */
    @NotNull
    static String formatHStore(@NotNull List<String[]> pairs) {
        StringBuilder text = new StringBuilder();
        for (String[] pair : pairs) {
            if (!text.isEmpty()) {
                text.append(", "); //$NON-NLS-1$
            }
            appendQuoted(text, pair[0]);
            text.append("=>"); //$NON-NLS-1$
            if (pair[1] == null) {
                text.append("NULL"); //$NON-NLS-1$
            } else {
                appendQuoted(text, pair[1]);
            }
        }
        return text.toString();
    }

    private static void appendQuoted(@NotNull StringBuilder text, @NotNull String value) {
        text.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\\') {
                text.append('\\');
            }
            text.append(c);
        }
        text.append('"');
    }

    //////////////////////////////////////////////////////////
    // Dialog parts

    /**
     * Makes the dialog's result when OK is pressed.
     */
    @FunctionalInterface
    interface ValueMaker {
        /**
         * @throws DBCException an entry is not a valid value; the dialog stays open and shows why
         */
        @NotNull
        Picked make() throws DBCException;
    }

    /**
     * A modal dialog with content, an error line and OK / Cancel. OK is the default (the cell changes, not the
     * database); Esc cancels. A value the maker rejects keeps the dialog open with the reason.
     */
    static final class ValueDialog extends JDialog {
        private final ValueMaker maker;
        private final JLabel errorLabel = new JLabel(" "); //$NON-NLS-1$
        @Nullable
        private Picked result;

        ValueDialog(@NotNull Component parent, @NotNull String title, @NotNull JComponent content, @NotNull ValueMaker maker) {
            super(parent instanceof Window w ? w : SwingUtilities.getWindowAncestor(parent), title, ModalityType.APPLICATION_MODAL);
            this.maker = maker;
            errorLabel.putClientProperty(com.formdev.flatlaf.FlatClientProperties.STYLE, "foreground: $Chromite.status.error"); //$NON-NLS-1$
            JButton okButton = new JButton(CoreMessages.common_ok);
            okButton.addActionListener(e -> accept());
            JButton cancelButton = new JButton(CoreMessages.common_cancel);
            cancelButton.addActionListener(e -> dispose());
            JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
            buttons.add(okButton);
            buttons.add(cancelButton);
            JPanel south = new JPanel(new BorderLayout(8, 0));
            south.add(errorLabel, BorderLayout.CENTER);
            south.add(buttons, BorderLayout.EAST);
            JPanel root = new JPanel(new BorderLayout(0, 8));
            root.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
            root.add(content, BorderLayout.CENTER);
            root.add(south, BorderLayout.SOUTH);
            setContentPane(root);
            getRootPane().setDefaultButton(okButton);
            getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
            pack();
            setLocationRelativeTo(parent);
        }

        private void accept() {
            try {
                result = maker.make();
                dispose();
            } catch (DBCException e) {
                errorLabel.setText(ErrorText.describeLine(e));
                errorLabel.setToolTipText(errorLabel.getText());
                UIManager.getLookAndFeel().provideErrorFeedback(this);
            }
        }

        @Nullable
        Picked open() {
            setVisible(true);
            return result;
        }
    }

    /**
     * One line of the entries table: a key (hstore), attribute name (structure) or nothing (array), and the value as
     * text or NULL.
     */
    static final class Entry {
        @Nullable
        String key;
        @Nullable
        String type;
        @NotNull
        String text;
        boolean isNull;
        boolean readOnly;
        /**
         * Why a read-only entry is not edited, shown as its tool tip, or null.
         */
        @Nullable
        String readOnlyReason;
        /**
         * The value read (a read-only entry keeps it, and so does an entry whose text is still {@link #readText}).
         */
        @Nullable
        Object value;
        /**
         * The text the value was shown with when read, or null when the entry has no value read.
         */
        @Nullable
        String readText;

        Entry(@Nullable String key, @NotNull String text, boolean isNull) {
            this.key = key;
            this.text = text;
            this.isNull = isNull;
        }

        @NotNull
        static Entry of(@Nullable String key, @NotNull DBDValueHandler handler, @NotNull DBSTypedObject type, @Nullable Object value) {
            boolean isNull = DBUtils.isNullValue(value);
            boolean cut = DBValueFormatting.isDisplayedInPart(value);
            Entry entry = new Entry(key, isNull ? "" : handler.getValueDisplayString(type, value, cut ? DBDDisplayFormat.UI : DBDDisplayFormat.EDIT), isNull);
            entry.value = value;
            if (cut) {
                entry.readOnly = true;
                entry.readOnlyReason = NLS.bind(
                    EditorMessages.editor_value_showing_first_bytes, String.format("%,d", DBValueFormatting.MAX_DISPLAYED_BYTES)); //$NON-NLS-1$
            }
            if (!isNull) {
                entry.readText = entry.text;
            }
            return entry;
        }
    }

    /**
     * The entries table with its buttons: Add, Remove, Move Up, Move Down (array), Add and Remove (hstore), and Set
     * Item to NULL.
     */
    static final class EntriesEditor {
        enum Mode {
            ARRAY,
            STRUCT,
            HSTORE
        }

        private final Mode mode;
        final List<Entry> entries;
        /**
         * How an entry's text is shown: as the result's grid shows a cell.
         */
        private final ResultSetDisplayOptions displayOptions;
        final JPanel panel = new JPanel(new BorderLayout(6, 6));
        private final JTable table;
        private final EntriesModel tableModel = new EntriesModel();
        private final List<JComponent> controls = new ArrayList<>();

        EntriesEditor(@NotNull Mode mode, @NotNull List<Entry> entries, @NotNull ResultSetDisplayOptions displayOptions) {
            this(mode, entries, displayOptions, false);
        }

        /**
         * @param displayOptions the display settings of the result's connection
         * @param viewOnly       the entries are shown only: no buttons and no typing hint
         */
        EntriesEditor(@NotNull Mode mode, @NotNull List<Entry> entries, @NotNull ResultSetDisplayOptions displayOptions, boolean viewOnly) {
            this.mode = mode;
            this.entries = entries;
            this.displayOptions = displayOptions;
            table = new JTable(tableModel);
            table.setTransferHandler(new ResultSetCopyFormats.TableCopyHandler() {
                @Nullable
                @Override
                protected Object getCellValue(@NotNull JTable entriesTable, int row, int column) {
                    Object shown = super.getCellValue(entriesTable, row, column);
                    // An item shown in part can't be edited: its value is the one that was read
                    return column == entriesTable.getColumnCount() - 1 && shown instanceof String text
                        ? DBValueFormatting.getWholeDisplayString(entries.get(row).value, text) : shown;
                }
            });
            table.setFillsViewportHeight(true);
            table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE); //$NON-NLS-1$
            table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
            table.getTableHeader().setReorderingAllowed(false);
            table.setDefaultRenderer(Object.class, new EntryRenderer());
            // A NULL item starts its editor empty, not with the NULL marker's text
            table.setDefaultEditor(Object.class, new DefaultCellEditor(new JTextField()) {
                @Override
                public Component getTableCellEditorComponent(JTable editorTable, Object value, boolean isSelected, int row, int column) {
                    return super.getTableCellEditorComponent(editorTable, value == ResultSetGrid.NULL_VALUE ? "" : value, isSelected, row, column); //$NON-NLS-1$
                }
            });
            if (mode == Mode.ARRAY) {
                table.getColumnModel().getColumn(0).setPreferredWidth(40);
                table.getColumnModel().getColumn(0).setMaxWidth(60);
                table.getColumnModel().getColumn(1).setPreferredWidth(360);
            } else if (mode == Mode.STRUCT) {
                table.getColumnModel().getColumn(0).setPreferredWidth(140);
                table.getColumnModel().getColumn(1).setPreferredWidth(100);
                table.getColumnModel().getColumn(2).setPreferredWidth(260);
            } else {
                table.getColumnModel().getColumn(0).setPreferredWidth(160);
                table.getColumnModel().getColumn(1).setPreferredWidth(260);
            }
            JScrollPane scroll = new JScrollPane(table);
            scroll.setPreferredSize(new Dimension(500, 260));
            panel.add(scroll, BorderLayout.CENTER);
            controls.add(table);
            if (viewOnly) {
                return;
            }

            JPanel buttons = new JPanel(new GridLayout(0, 1, 0, 4));
            if (mode != Mode.STRUCT) {
                addButton(buttons, ValueEditMessages.valueedit_add, this::addEntry);
                addButton(buttons, ValueEditMessages.valueedit_remove, this::removeEntries);
            }
            if (mode == Mode.ARRAY) {
                addButton(buttons, ValueEditMessages.valueedit_move_up, () -> moveEntry(-1));
                addButton(buttons, ValueEditMessages.valueedit_move_down, () -> moveEntry(1));
            }
            addButton(buttons, ValueEditMessages.valueedit_item_null, this::setItemsNull);
            JPanel east = new JPanel(new BorderLayout());
            east.add(buttons, BorderLayout.NORTH);
            panel.add(east, BorderLayout.EAST);
            JLabel hintLabel = new JLabel(ValueEditMessages.valueedit_hint_text);
            hintLabel.putClientProperty(com.formdev.flatlaf.FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
            panel.add(hintLabel, BorderLayout.SOUTH);
        }

        private void addButton(@NotNull JPanel buttons, @NotNull String text, @NotNull Runnable task) {
            JButton button = new JButton(text);
            button.addActionListener(e -> task.run());
            buttons.add(button);
            controls.add(button);
        }

        void setEnabledAll(boolean enabled) {
            if (!enabled) {
                stopEditing();
            }
            controls.forEach(control -> control.setEnabled(enabled));
        }

        void stopEditing() {
            if (table.isEditing()) {
                table.getCellEditor().stopCellEditing();
            }
        }

        private void addEntry() {
            stopEditing();
            int index = table.getSelectionModel().getMaxSelectionIndex() + 1;
            if (index <= 0) {
                index = entries.size();
            }
            entries.add(index, new Entry(mode == Mode.HSTORE ? "" : null, "", false)); //$NON-NLS-1$
            tableModel.fireTableDataChanged();
            table.changeSelection(index, mode == Mode.HSTORE ? 0 : 1, false, false);
            table.editCellAt(index, mode == Mode.HSTORE ? 0 : 1);
            if (table.getEditorComponent() != null) {
                table.getEditorComponent().requestFocusInWindow();
            }
        }

        private void removeEntries() {
            stopEditing();
            int[] rows = table.getSelectedRows();
            for (int i = rows.length - 1; i >= 0; i--) {
                entries.remove(rows[i]);
            }
            tableModel.fireTableDataChanged();
        }

        private void moveEntry(int delta) {
            stopEditing();
            int row = table.getSelectedRow();
            int target = row + delta;
            if (row < 0 || target < 0 || target >= entries.size()) {
                return;
            }
            entries.add(target, entries.remove(row));
            tableModel.fireTableDataChanged();
            table.changeSelection(target, 1, false, false);
        }

        private void setItemsNull() {
            stopEditing();
            for (int row : table.getSelectedRows()) {
                Entry entry = entries.get(row);
                if (!entry.readOnly) {
                    entry.isNull = true;
                    entry.text = ""; //$NON-NLS-1$
                }
            }
            tableModel.fireTableDataChanged();
        }

        /**
         * The value of an entry, made by the item's handler from its text (null for a NULL entry, the read value for a
         * read-only one and for one whose text was not changed).
         *
         * @throws DBCException the text is not a valid value; the message names the row
         */
        @Nullable
        Object parseItem(int index, @NotNull DBCSession session, @NotNull DBDValueHandler handler, @NotNull DBSTypedObject type)
            throws DBCException {
            Entry entry = entries.get(index);
            if (entry.readOnly) {
                return entry.value;
            }
            if (entry.isNull) {
                return null;
            }
            if (entry.text.equals(entry.readText)) {
                // The edit text is the display format, which may not show the whole value (the fraction of a time):
                // read again it would change an item nobody edited
                return entry.value;
            }
            try {
                return handler.getValueFromObject(session, type, entry.text, false, true);
            } catch (DBCException | RuntimeException e) {
                table.changeSelection(index, table.getColumnCount() - 1, false, false);
                throw new DBCException(NLS.bind(ValueEditMessages.valueedit_invalid_item, index + 1, ErrorText.describeLine(e)), e);
            }
        }

        private final class EntriesModel extends AbstractTableModel {
            @Override
            public int getRowCount() {
                return entries.size();
            }

            @Override
            public int getColumnCount() {
                return mode == Mode.STRUCT ? 3 : 2;
            }

            @Override
            public String getColumnName(int column) {
                return switch (mode) {
                    case ARRAY -> column == 0 ? ValueEditMessages.valueedit_col_index : ValueEditMessages.valueedit_col_value;
                    case STRUCT -> column == 0 ? ValueEditMessages.valueedit_col_attribute
                        : column == 1 ? ValueEditMessages.valueedit_col_type : ValueEditMessages.valueedit_col_value;
                    case HSTORE -> column == 0 ? ValueEditMessages.valueedit_col_key : ValueEditMessages.valueedit_col_value;
                };
            }

            @Override
            public Object getValueAt(int rowIndex, int columnIndex) {
                Entry entry = entries.get(rowIndex);
                if (columnIndex == getColumnCount() - 1) {
                    return entry.isNull ? ResultSetGrid.NULL_VALUE : entry.text;
                }
                return switch (mode) {
                    case ARRAY -> rowIndex + 1;
                    case STRUCT -> columnIndex == 0 ? entry.key : entry.type;
                    case HSTORE -> entry.key;
                };
            }

            @Override
            public boolean isCellEditable(int rowIndex, int columnIndex) {
                Entry entry = entries.get(rowIndex);
                if (entry.readOnly) {
                    return false;
                }
                return columnIndex == getColumnCount() - 1 || (mode == Mode.HSTORE && columnIndex == 0);
            }

            @Override
            public void setValueAt(Object aValue, int rowIndex, int columnIndex) {
                Entry entry = entries.get(rowIndex);
                String text = aValue == ResultSetGrid.NULL_VALUE ? "" : CommonUtils.toString(aValue); //$NON-NLS-1$
                if (columnIndex == getColumnCount() - 1) {
                    if (entry.isNull && text.isEmpty()) {
                        // An untouched NULL item stays NULL
                        return;
                    }
                    entry.text = text;
                    entry.isNull = false;
                } else {
                    entry.key = text;
                }
                fireTableRowsUpdated(rowIndex, rowIndex);
            }
        }

        /**
         * Texts on one line as the grid shows a cell (the label would draw "a<LF>b" as "ab"), NULL items in the secondary
         * color, read-only items (nested values, values with a line break) dimmed, with the reason they are not edited as
         * tool tip.
         */
        private final class EntryRenderer extends DefaultTableCellRenderer {
            @Override
            public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                super.getTableCellRendererComponent(table, value instanceof String text ? displayOptions.toCellText(text) : value,
                    isSelected, hasFocus, row, column);
                Entry entry = entries.get(row);
                if (!isSelected) {
                    setForeground(value == ResultSetGrid.NULL_VALUE || entry.readOnly || (column < table.getColumnCount() - 1 && mode != Mode.HSTORE)
                        ? UIManager.getColor("Chromite.secondaryForeground") : table.getForeground()); //$NON-NLS-1$
                }
                setToolTipText(entry.readOnlyReason);
                return this;
            }
        }
    }

}

