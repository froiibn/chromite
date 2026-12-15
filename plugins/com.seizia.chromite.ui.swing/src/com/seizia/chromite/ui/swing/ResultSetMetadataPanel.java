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

import com.formdev.flatlaf.FlatClientProperties;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDAttributeBindingCustom;
import com.seizia.chromite.model.data.DBDRowIdentifier;
import com.seizia.chromite.model.exec.DBCAttributeMetaData;
import com.seizia.chromite.model.exec.DBCEntityMetaData;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import com.seizia.chromite.ui.swing.internal.GridNavMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;
import java.util.stream.Collectors;

/**
 * 메타데이터 패널(SWT {@code MetaDataPanel}): 결과의 열마다 위치, 이름, 형식(길이·정밀도·소수 자릿수), NULL 허용, 키, 읽기 전용, 원본 테이블과
 * 원본 열, 설명을 표로 보이고, 위 줄에 저장에 쓰는 행 식별자와 읽기 전용인 이유를 보인다.
 *
 * 설계:
 * <ul>
 *     <li>결과가 이미 가진 것만 읽는다: 열 바인딩({@link DBDAttributeBinding}), 그 결과 집합 메타데이터({@link DBCAttributeMetaData}),
 *     결과를 받을 때 모델이 묶어 둔 테이블 열과 행 식별자({@link DBDRowIdentifier}), 그리드의 편집 모델과 읽기 전용 이유.
 *     쿼리를 보내지 않고 트랜잭션·세션을 건드리지 않는다. SWT 패널은 목록을 로딩 Job으로 채웠지만 그 Job도 같은 바인딩을 돌려줄 뿐이라
 *     여기서는 EDT에서 바로 채운다.</li>
 *     <li>SWT 패널은 열 객체마다 드라이버의 {@code @Property} 속성을 모두 보였다(테이블 열이면 드라이버마다 다른 열). 여기서는 모든 DB에
 *     같은 열을 고정해 둔다: 결과의 종류와 관계없이 같은 자리에서 같은 것을 비교하기 위해서다.</li>
 *     <li>원본 테이블·열은 모델이 묶은 테이블 열(탐색기의 테이블)을 먼저 쓰고, 묶이지 않은 열은 드라이버가 준 결과 집합 메타데이터의
 *     카탈로그·스키마·테이블 이름을 쓴다. 가상(계산) 열({@link DBDAttributeBindingCustom})은 원본이 없다.</li>
 *     <li>"키"는 열이 자기 테이블의 행 식별자에 드는지, "읽기 전용"은 그리드가 그 열을 고칠 수 있는지({@link ResultSetEditModel#isColumnEditable})다.
 *     위 줄의 행 식별자는 편집 모델과 같은 규칙(열 순서로 첫 식별자)으로 고르고, 결과가 그 자체로 편집되는 것일 때만 보인다(조인·키 없는
 *     결과는 저장하지 않으므로). 읽기 전용 이유는 그리드의 줄과 같은 문구다.</li>
 *     <li>드라이버는 길이·정밀도·소수 자릿수를 모든 형식에 채운다(숫자·날짜의 표시 폭을 길이로, 글자의 길이를 정밀도로, 제한 없음을
 *     {@link Integer#MAX_VALUE}로). 그래서 길이는 글자·이진 열에만, 정밀도·소수 자릿수는 숫자 열에만 보인다.</li>
 *     <li>중첩 열(구조체 속성), 이름으로 거르기, 고른 줄의 열을 그리드에서 고르기, 결과로 DDL 만들기는 옮기지 않았다
 *     (docs/chromite/swing-grid-navigation.md "메타데이터 패널").</li>
 * </ul>
 * 모든 메서드는 EDT에서 부른다.
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 401, P25, docs/chromite/swing-grid-navigation.md "메타데이터 패널")
 */
final class ResultSetMetadataPanel extends JPanel {

    /**
     * The result the panel shows.
     */
    interface Source {
        @NotNull
        ResultSetGrid.Fetched getFetched();
    }

    private enum Column {
        POSITION, NAME, TYPE, LENGTH, PRECISION, SCALE, NULLABLE, AUTO, KEY, READ_ONLY, TABLE, SOURCE_COLUMN, DESCRIPTION;

        @NotNull
        String getLabel() {
            return switch (this) {
                case POSITION -> GridNavMessages.gridnav_meta_position;
                case NAME -> GridNavMessages.gridnav_meta_column;
                case TYPE -> GridNavMessages.gridnav_meta_type;
                case LENGTH -> GridNavMessages.gridnav_meta_length;
                case PRECISION -> GridNavMessages.gridnav_meta_precision;
                case SCALE -> GridNavMessages.gridnav_meta_scale;
                case NULLABLE -> GridNavMessages.gridnav_meta_nullable;
                case AUTO -> GridNavMessages.gridnav_meta_auto;
                case KEY -> GridNavMessages.gridnav_meta_key;
                case READ_ONLY -> GridNavMessages.gridnav_meta_read_only;
                case TABLE -> GridNavMessages.gridnav_meta_table;
                case SOURCE_COLUMN -> GridNavMessages.gridnav_meta_source_column;
                case DESCRIPTION -> GridNavMessages.gridnav_meta_description;
            };
        }

        @NotNull
        Class<?> getType() {
            return switch (this) {
                case POSITION, LENGTH, PRECISION, SCALE -> Integer.class;
                case NULLABLE, AUTO, KEY, READ_ONLY -> Boolean.class;
                default -> String.class;
            };
        }
    }

    private final Source source;
    private final MetadataModel model = new MetadataModel();
    private final JTable table = new JTable(model);
    private final JLabel keyLabel = new JLabel();
    private final JLabel readOnlyLabel = new JLabel();

    ResultSetMetadataPanel(@NotNull Source source) {
        super(new BorderLayout());
        this.source = source;
        // A box: a hidden line takes no room (a grid layout keeps a row for it)
        JPanel lines = new JPanel();
        lines.setLayout(new BoxLayout(lines, BoxLayout.Y_AXIS));
        for (JLabel label : new JLabel[]{keyLabel, readOnlyLabel}) {
            label.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
            label.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
            lines.add(label);
        }
        add(lines, BorderLayout.NORTH);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        // Ctrl+C copies the selected rows as the app's other read-only tables do
        table.setTransferHandler(new ResultSetCopyFormats.TableCopyHandler());
        table.getTableHeader().setReorderingAllowed(false);
        add(new JScrollPane(table), BorderLayout.CENTER);
    }

    /**
     * Shows the columns of the viewer's current result again (a new result: navigation, another read).
     */
    void refresh() {
        ResultSetGrid.Fetched fetched = source.getFetched();
        DBDAttributeBinding[] bindings = fetched.data().bindings();
        ResultSetEditModel editModel = fetched.editModel();
        List<Object[]> rows = new ArrayList<>(bindings.length);
        for (int i = 0; i < bindings.length; i++) {
            rows.add(describe(bindings[i], i, editModel == null || !editModel.isColumnEditable(i)));
        }
        model.setRows(rows);
        if (bindings.length == 0) {
            keyLabel.setText(GridNavMessages.gridnav_meta_no_columns);
            keyLabel.setVisible(true);
            readOnlyLabel.setVisible(false);
            return;
        }
        DBDRowIdentifier identifier = findRowIdentifier(bindings);
        // Only the identifier saving uses: a result that is not editable by what it is (a join, no key, an incomplete
        // key) saves nothing, and the read-only line says why
        boolean hasKey = fetched.editingApplies() && identifier != null && !identifier.isIncomplete();
        keyLabel.setVisible(hasKey);
        if (hasKey) {
            String columns = identifier.getAttributes().stream().map(DBDAttributeBinding::getName).collect(Collectors.joining(", ")); //$NON-NLS-1$
            keyLabel.setText(NLS.bind(GridNavMessages.gridnav_meta_row_key,
                new Object[]{identifier.getUniqueKey().getConstraintType().getLocalizedName(), identifier.getUniqueKey().getName(), columns}));
        }
        // The grid's own read-only line (the same reason, as the grid shows it above the rows)
        boolean readOnly = editModel == null && !CommonUtils.isEmpty(fetched.readOnlyReason());
        readOnlyLabel.setVisible(readOnly);
        if (readOnly) {
            readOnlyLabel.setText(NLS.bind(EditorMessages.editor_grid_read_only, fetched.readOnlyReason()));
        }
    }

    @NotNull
    private static Object[] describe(@NotNull DBDAttributeBinding binding, int index, boolean readOnly) {
        Object[] row = new Object[Column.values().length];
        row[Column.POSITION.ordinal()] = index + 1;
        row[Column.NAME.ordinal()] = binding.getLabel();
        row[Column.TYPE.ordinal()] = binding.getFullTypeName();
        // Drivers fill these for every type (a display size as the length of a number or a date, the length again as
        // the precision of a text, Integer.MAX_VALUE for "no limit"): only the ones the type has are shown
        DBPDataKind dataKind = binding.getDataKind();
        long maxLength = binding.getMaxLength();
        if ((dataKind == DBPDataKind.STRING || dataKind == DBPDataKind.BINARY) && maxLength > 0 && maxLength < Integer.MAX_VALUE) {
            row[Column.LENGTH.ordinal()] = (int) maxLength;
        }
        if (dataKind == DBPDataKind.NUMERIC) {
            Integer precision = binding.getPrecision();
            row[Column.PRECISION.ordinal()] = precision != null && precision > 0 && precision < Integer.MAX_VALUE ? precision : null;
            row[Column.SCALE.ordinal()] = binding.getScale();
        }
        row[Column.NULLABLE.ordinal()] = !binding.isRequired();
        row[Column.AUTO.ordinal()] = binding.isAutoGenerated();
        row[Column.KEY.ordinal()] = binding.isInRowIdentifier();
        row[Column.READ_ONLY.ordinal()] = readOnly;
        DBSEntityAttribute attribute = binding instanceof DBDAttributeBindingCustom ? null : binding.getEntityAttribute();
        DBCAttributeMetaData meta = binding.getMetaAttribute();
        if (attribute != null && attribute.getParentObject() != null) {
            // The table the model bound the column to (as the Object Explorer names it)
            row[Column.TABLE.ordinal()] = DBUtils.getObjectFullName(attribute.getParentObject(), DBPEvaluationContext.UI);
            row[Column.SOURCE_COLUMN.ordinal()] = attribute.getName();
        } else if (meta != null && !(binding instanceof DBDAttributeBindingCustom)) {
            // Not bound: the table names the driver gave in the result set metadata, if any
            String table = getMetaTable(meta);
            if (table != null) {
                row[Column.TABLE.ordinal()] = table;
                row[Column.SOURCE_COLUMN.ordinal()] = meta.getName();
            }
        }
        row[Column.DESCRIPTION.ordinal()] = binding.getDescription();
        return row;
    }

    @Nullable
    private static String getMetaTable(@NotNull DBCAttributeMetaData meta) {
        DBCEntityMetaData entity = meta.getEntityMetaData();
        if (entity == null) {
            return CommonUtils.isEmptyTrimmed(meta.getEntityName()) ? null : meta.getEntityName();
        }
        if (CommonUtils.isEmptyTrimmed(entity.getEntityName())) {
            return null;
        }
        StringJoiner name = new StringJoiner("."); //$NON-NLS-1$
        for (String part : new String[]{entity.getCatalogName(), entity.getSchemaName(), entity.getEntityName()}) {
            if (!CommonUtils.isEmptyTrimmed(part)) {
                name.add(part);
            }
        }
        return name.toString();
    }

    /**
     * The row identifier saving uses: the first one in column order ({@link ResultSetEditModel#getDefaultRowIdentifier}).
     */
    @Nullable
    private static DBDRowIdentifier findRowIdentifier(@NotNull DBDAttributeBinding[] bindings) {
        for (DBDAttributeBinding binding : bindings) {
            DBDRowIdentifier identifier = binding.getRowIdentifier();
            if (identifier != null) {
                return identifier;
            }
        }
        return null;
    }

    private static final class MetadataModel extends AbstractTableModel {
        private List<Object[]> rows = List.of();

        void setRows(@NotNull List<Object[]> rows) {
            this.rows = rows;
            fireTableDataChanged();
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return Column.values().length;
        }

        @Override
        public String getColumnName(int column) {
            return Column.values()[column].getLabel();
        }

        @Override
        public Class<?> getColumnClass(int column) {
            return Column.values()[column].getType();
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            return rows.get(rowIndex)[columnIndex];
        }
    }
}
