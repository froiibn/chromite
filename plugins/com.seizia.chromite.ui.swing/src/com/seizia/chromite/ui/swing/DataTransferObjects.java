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
import com.seizia.chromite.ui.swing.internal.DbCopyMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPSystemObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.impl.PropertyDescriptor;
import com.seizia.chromite.model.navigator.DBNDataSource;
import com.seizia.chromite.model.navigator.DBNDatabaseFolder;
import com.seizia.chromite.model.navigator.DBNDatabaseNode;
import com.seizia.chromite.model.preferences.DBPPropertyDescriptor;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.LocalCacheProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.struct.DBSDataContainer;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.struct.DBSDataManipulator;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSFolder;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.model.struct.rdb.DBSSchema;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.tools.transfer.registry.DataTransferProcessorDescriptor;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 데이터 내보내기·가져오기 마법사가 함께 쓰는 것: 원본 객체 찾기, 양식 줄, 안내 문구, 객체 칸 렌더러.
 *
 * 설계: 원본 목록은 SWT {@code DataExportHandler}·{@code DataImportHandler}처럼 모델 객체의 형식으로 판단한다
 * (테이블·뷰 = {@link DBSDataContainer}이면서 {@link DBSEntity}, 그 부모 = 주 자식 형식이 {@link DBSDataContainer}인
 * {@link DBSObjectContainer}, 탐색기 폴더 = 자식 형식이 그런 {@link DBSFolder}). 양식 줄 모양은 {@link OptionsDialog}와 같다
 * (이름표에 쌍점 없음, 간격 6, 보조 설명은 text.secondary).
 * 데이터베이스 노드: SQL Server·PostgreSQL 데이터베이스는 테이블이 아니라 스키마를 담으므로({@code getPrimaryChildType}이 {@link DBSSchema})
 * 위 "테이블의 부모" 판단에 걸리지 않는다. 그래서 스키마를 담는 컨테이너({@link #isSchemaContainer})를 따로 알아보고, 원본은 스키마마다 읽는다
 * ({@link #readSchemaTables}). 연결 노드는 이미 읽은 탐색기 노드에서 데이터베이스가 하나뿐일 때만 그 데이터베이스로 본다
 * ({@link #findConnectionDatabase}). 메뉴를 켤지는 EDT에서 정하므로 메타데이터를 읽지 않기 위해서다.
 *
 * 변경 이력:
 * - 2026-11-06 데이터 전송: 최초 작성 (docs/chromite/swing-data-transfer.md)
 * - 2026-11-06 데이터베이스 노드에서 가져오기·내보내기·테이블 복사: 스키마를 담는 컨테이너, 연결의 유일한 데이터베이스, 스키마별 원본 읽기
 *   (docs/chromite/swing-data-transfer.md "데이터베이스 노드")
 * - 2026-11-08 저장된 작업의 형식 속성 바꾸기({@link #convertProcessorProperties}) (docs/chromite/swing-database-tasks.md "데이터 전송 작업")
 * - 2026-12-16 이름 없는 체크 상자({@link #createCheckBoxRow})와 체크 상자·스피너 옆 보조 설명이 좁은 줄에서 줄을 바꿈: 한 줄 글은 자기보다
 *   좁아질 수 없어 작은 마법사에서 오른쪽 끝이 잘렸다(결함 419, docs/chromite/swing-data-transfer.md "좁은 마법사의 체크 상자 글")
 * - 2026-11-13 안내 문구({@link #createNote})를 HTML 라벨 대신 {@link WrappingNote}로: Swing 줄 바꿈이 한국어 낱말 가운데서 끊었다
 *   (앱 변경 #90, docs/chromite/swing-options.md "HTML 라벨 안내")
 * - 2026-11-16 연결 노드의 작업이 그 종류에 해당하는지({@link #appliesToConnection}, 메뉴에 보임; 데이터베이스가 여럿이거나 아직 읽지 않았으면 꺼짐)
 *   (앱 변경 #137, docs/chromite/context-menus.md)
 * - 2026-11-22 행을 받을 수 있는 객체인지({@link #acceptsRows}, 모델의 데이터 기능 FEATURE_DATA_INSERT): 가져오기·테이블 복사의 대상 판단이
 *   형식만 보아 서버가 INSERT를 거절하는 객체(큐)도 대상이 되었다 (앱 변경 #157, docs/chromite/swing-data-transfer.md "행을 받지 않는 객체")
 * - 2026-11-22 비울 수 있는 대상인지({@link #acceptsEmptying}), 구조를 바꿀 수 있는 대상인지({@link #isStructureEditable}): 행만 받는
 *   객체(서버 확장이 스키마의 개체 목록에 더한 객체)에 "대상 비우기", 다시 만들기, 새 열을 내지 않음
 *   (앱 변경 #163, docs/chromite/swing-data-transfer.md "구조를 바꿀 수 없는 대상")
 * - 2026-12-29 대상이 여러 행 INSERT를 쓰는지({@link #acceptsMultiRowInsert}) (작업 1075, docs/chromite/swing-data-transfer.md "여러 행 INSERT를 쓰지
 *   않는 대상")
 * - 2026-12-29 저장한 작업이 옮기던 열이 원본에 없으면 매핑 화면에 이름을 적음({@link #showColumnsGone}) (작업 1304,
 *   docs/chromite/swing-data-transfer.md "원본에서 사라진 열")
 */
final class DataTransferObjects {

    private static final Log log = Log.getLog(DataTransferObjects.class);

    private static final int MAX_COLUMNS_GONE_LENGTH = 200;

    private DataTransferObjects() {
    }

    /**
     * A schema, catalog or Object Explorer folder whose children are tables or views. Called on the EDT: it only
     * looks at types (as the SWT {@code DataImportHandler.isObjectContainerSupportsImport}).
     */
    static boolean isDataContainerParent(@Nullable DBSObject object) {
        try {
            if (object instanceof DBNDatabaseFolder folder) {
                Class<? extends DBSObject> childrenClass = folder.getChildrenClass();
                return childrenClass != null && DBSDataContainer.class.isAssignableFrom(childrenClass);
            }
            if (object instanceof DBSObjectContainer container) {
                Class<? extends DBSObject> childType = container.getPrimaryChildType(null);
                return childType != null && DBSDataContainer.class.isAssignableFrom(childType);
            }
        } catch (DBException e) {
            log.debug("Can't get the child type of " + object.getName(), e);
        }
        return false;
    }

    /**
     * A database whose children are schemas, not tables (SQL Server and PostgreSQL databases, the connection of a driver
     * without databases such as Oracle): its primary child type is a {@link DBSSchema}. Called on the EDT: types only.
     */
    static boolean isSchemaContainer(@Nullable DBSObject object) {
        if (object instanceof DBSObjectContainer container && !(object instanceof DBSEntity)) {
            try {
                Class<? extends DBSObject> childType = container.getPrimaryChildType(null);
                return childType != null && DBSSchema.class.isAssignableFrom(childType);
            } catch (DBException e) {
                log.debug("Can't get the child type of " + object.getName(), e);
            }
        }
        return false;
    }

    /**
     * A database node: a catalog that holds tables (MySQL, MariaDB) or a container of schemas ({@link #isSchemaContainer}).
     * A schema is not a database, so a schema node keeps its own behaviour. Called on the EDT: types only.
     */
    static boolean isDatabase(@Nullable DBSObject object) {
        return isSchemaContainer(object) || object instanceof DBSCatalog && isDataContainerParent(object);
    }

    /**
     * An object that can receive inserted rows: a {@link DBSDataManipulator} whose model says so
     * ({@link DBSDataManipulator#FEATURE_DATA_INSERT}). An object the model says refuses them (a queue, written with its own
     * statement) is not an import or copy target. Called on the EDT: the model answers from what it has read.
     */
    static boolean acceptsRows(@Nullable DBSObject object) {
        return object instanceof DBSDataManipulator manipulator && manipulator.isFeatureSupported(DBSDataManipulator.FEATURE_DATA_INSERT);
    }

    /**
     * An existing target whose rows can be removed before a load ("truncate before load"): its model accepts truncating or
     * deleting rows (the load truncates, or deletes where the table does not truncate). Called on the EDT.
     */
    static boolean acceptsEmptying(@Nullable DBSObject object) {
        return object instanceof DBSDataManipulator manipulator && (manipulator.isFeatureSupported(DBSDataManipulator.FEATURE_DATA_TRUNCATE)
            || manipulator.isFeatureSupported(DBSDataManipulator.FEATURE_DATA_DELETE));
    }

    /**
     * Whether a load can write several rows with one INSERT there; otherwise it writes them one by one whatever its settings say.
     */
    static boolean acceptsMultiRowInsert(@Nullable DBPDataSource dataSource) {
        return dataSource != null
            && dataSource.getSQLDialect().getDefaultMultiValueInsertMode() == SQLDialect.MultiValueInsertMode.GROUP_ROWS;
    }

    /**
     * Whether an existing target's structure can change (new columns) or the target be dropped and created again: the model
     * has an editor for its class. An object without one (an object a server extension adds to a schema's object list)
     * only receives rows; the structure DDL would be made by the container's table manager, which does not know it.
     */
    static boolean isStructureEditable(@NotNull DBSObject target) {
        return DBWorkbench.getPlatform().getEditorsRegistry().getObjectManager(target.getClass()) != null;
    }

    /**
     * The database a connection node stands for: the connection itself when it holds schemas (no database level), or its
     * only database among the nodes Object Explorer has already read (connection, "Databases" folder, database). Null when
     * it is not connected, has several databases, or they are not read yet: metadata is never read here (called on the EDT).
     */
    @Nullable
    static DBSObject findConnectionDatabase(@NotNull DBNDataSource node) {
        DBPDataSourceContainer container = node.getDataSourceContainer();
        if (!container.isConnected()) {
            return null;
        }
        DBSObjectContainer root = DBUtils.getAdapter(DBSObjectContainer.class, container.getDataSource());
        if (isSchemaContainer(root)) {
            return root;
        }
        List<DBSObject> databases = new ArrayList<>();
        collectLoadedDatabases(node, 2, databases);
        return databases.size() == 1 ? databases.getFirst() : null;
    }

    /**
     * True if the tasks of a connection node (Import, Export, Copy Tables) apply to its kind: a connection whose top level
     * is schemas (no database level) or databases. While it is not connected that is not known (true). Types only (EDT).
     */
    static boolean appliesToConnection(@NotNull DBNDataSource node) {
        DBPDataSourceContainer container = node.getDataSourceContainer();
        if (!container.isConnected()) {
            return true;
        }
        DBSObjectContainer root = DBUtils.getAdapter(DBSObjectContainer.class, container.getDataSource());
        if (root == null || isSchemaContainer(root)) {
            return root != null;
        }
        try {
            Class<? extends DBSObject> childType = root.getPrimaryChildType(null);
            return childType != null && DBSCatalog.class.isAssignableFrom(childType);
        } catch (DBException e) {
            log.debug("Can't get the child type of " + container.getName(), e);
            return false;
        }
    }

    private static void collectLoadedDatabases(@NotNull DBNDatabaseNode node, int depth, @NotNull List<DBSObject> result) {
        DBNDatabaseNode[] children;
        try {
            // The cache-only monitor returns the children already read and never loads them
            children = node.needsInitialization() ? null : node.getChildren(new LocalCacheProgressMonitor(new VoidProgressMonitor()));
        } catch (DBException e) {
            return;
        }
        if (children == null) {
            return;
        }
        for (DBNDatabaseNode child : children) {
            if (child instanceof DBNDatabaseFolder folder) {
                if (depth > 1) {
                    collectLoadedDatabases(folder, depth - 1, result);
                }
                continue;
            }
            DBSObject object = child.getObject();
            if (object instanceof DBSCatalog && isDatabase(object) && !DBUtils.isHiddenObject(object)
                && !(object instanceof DBPSystemObject system && system.isSystem())) {
                result.add(object);
            }
        }
    }

    /**
     * Tool tips of Tasks ▸ Import Data…, Export Data… and Copy Tables… for the object they act on: what they do with a
     * database or a table, or which nodes they work on when they are off.
     */
    static void updateTaskTooltips(@Nullable DBSObject object, @NotNull Action importAction, @NotNull Action exportAction, @NotNull Action copyAction) {
        boolean database = isDatabase(object);
        importAction.putValue(Action.SHORT_DESCRIPTION, !importAction.isEnabled() ? DbCopyMessages.dbnode_tip_import_disabled
            : database ? DbCopyMessages.dbnode_tip_import_database : DbCopyMessages.dbnode_tip_import_table);
        exportAction.putValue(Action.SHORT_DESCRIPTION, !exportAction.isEnabled() ? DbCopyMessages.dbnode_tip_transfer_disabled
            : database ? DbCopyMessages.dbnode_tip_export_database : DbCopyMessages.dbnode_tip_export);
        copyAction.putValue(Action.SHORT_DESCRIPTION, !copyAction.isEnabled() ? DbCopyMessages.dbnode_tip_transfer_disabled
            : database ? DbCopyMessages.dbnode_tip_copy_database : DbCopyMessages.dbnode_tip_copy);
    }

    /**
     * A schema of a database with its tables and views; {@code tables} is null until they are read (system schemas are
     * read only when they are shown).
     */
    record SchemaTables(@NotNull DBSObjectContainer schema, boolean system, @Nullable List<DBSDataContainer> tables) {
    }

    /**
     * The schemas of a database by name, without hidden ones and those the connection's navigator filters leave out
     * (the model's schema list applies them), with the tables and views of the schemas that are not system schemas.
     */
    @NotNull
    static List<SchemaTables> readSchemaTables(@NotNull DBRProgressMonitor monitor, @NotNull DBSObjectContainer database) throws DBException {
        List<DBSObjectContainer> schemas = new ArrayList<>();
        for (DBSObject child : CommonUtils.safeCollection(database.getChildren(monitor))) {
            if (child instanceof DBSObjectContainer schema && !(child instanceof DBSEntity) && !DBUtils.isHiddenObject(child)) {
                schemas.add(schema);
            }
        }
        schemas.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        List<SchemaTables> result = new ArrayList<>();
        for (DBSObjectContainer schema : schemas) {
            boolean system = schema instanceof DBPSystemObject systemObject && systemObject.isSystem();
            result.add(new SchemaTables(schema, system, system ? null : readSchema(monitor, schema)));
        }
        return result;
    }

    /**
     * The tables and views of one schema, with the schema name as the progress text; a cancel stops the reading.
     */
    @NotNull
    static List<DBSDataContainer> readSchema(@NotNull DBRProgressMonitor monitor, @NotNull DBSObjectContainer schema) throws DBException {
        if (monitor.isCanceled()) {
            throw new DBInterruptedException("Canceled"); //$NON-NLS-1$
        }
        monitor.subTask(schema.getName());
        return readDataContainers(monitor, schema);
    }

    /**
     * Tables and views of a parent (a container's children or a folder's), in its order (reads metadata).
     *
     * @param parent a {@link DBSObjectContainer} or a {@link DBSFolder}
     */
    @NotNull
    static List<DBSDataContainer> readDataContainers(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject parent) throws DBException {
        Collection<? extends DBSObject> children = null;
        if (parent instanceof DBSFolder folder) {
            children = folder.getChildrenObjects(monitor);
        } else if (parent instanceof DBSObjectContainer container) {
            children = container.getChildren(monitor);
        }
        List<DBSDataContainer> result = new ArrayList<>();
        if (children != null) {
            for (DBSObject child : children) {
                if (child instanceof DBSDataContainer dataContainer && child instanceof DBSEntity && !DBUtils.isHiddenObject(child)) {
                    result.add(dataContainer);
                }
            }
        }
        return result;
    }

    /**
     * Label, control and optional hint in one form row (as {@link OptionsDialog}). A check box without a label wraps its
     * text ({@link #createCheckBoxRow}), and so does the hint beside a check box or spinner, where the row is narrower
     * than the text (a small wizard): a one-line text can't be narrower than itself and was cut at the right edge.
     */
    static int addRow(@NotNull JPanel form, int row, @Nullable String label, @NotNull JComponent control, @Nullable String hint) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = row;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(0, 0, 6, 6);
        if (label != null) {
            c.gridx = 0;
            form.add(new JLabel(label), c);
        }
        c.gridx = 1;
        // Fields and combos take the width; check boxes and spinners keep their size, and their hint takes the rest
        boolean fixedSize = control instanceof JSpinner || control instanceof AbstractButton;
        if (control instanceof JSpinner spinner) {
            ((JSpinner.DefaultEditor) spinner.getEditor()).getTextField().setColumns(8);
        }
        JComponent cell = control;
        if (label == null && control instanceof JCheckBox box && !CommonUtils.isEmpty(box.getText())) {
            // The box keeps its size, its text takes the width of the row to wrap in
            cell = createCheckBoxRow(box, null);
        }
        boolean keepsSize = fixedSize && cell == control;
        c.fill = keepsSize ? GridBagConstraints.NONE : GridBagConstraints.HORIZONTAL;
        c.weightx = keepsSize ? 0 : 1;
        if (hint == null) {
            c.gridwidth = 2;
        }
        form.add(cell, c);
        if (hint != null) {
            JComponent hintText;
            if (fixedSize) {
                hintText = createNote(hint);
            } else {
                // Beside a field the field gives way first (a wrapping hint would get only its longest word)
                JLabel hintLabel = new JLabel(hint);
                hintLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
                hintText = hintLabel;
            }
            c.gridx = 2;
            c.fill = fixedSize ? GridBagConstraints.HORIZONTAL : GridBagConstraints.NONE;
            c.weightx = fixedSize ? 1 : 0;
            form.add(hintText, c);
        }
        return row + 1;
    }

    /**
     * A check box whose text wraps where its row is narrower than the text, with an optional component after the text
     * (a short secondary text). The text is a {@link WrappingNote} beside the box that does what the box's own text did:
     * a click on it toggles the box, it is dimmed with the box and shows the box's tooltip, and the box keeps the text as
     * its accessible name.
     */
    @NotNull
    static JComponent createCheckBoxRow(@NotNull JCheckBox box, @Nullable JComponent after) {
        WrappingNote text = new WrappingNote(""); //$NON-NLS-1$
        JPanel row = new JPanel(new CheckBoxRowLayout(box, text, after));
        row.add(box);
        row.add(text);
        if (after != null) {
            row.add(after);
        }
        moveCheckBoxText(box, text);
        mirrorCheckBox(box, text);
        box.addPropertyChangeListener(e -> {
            switch (e.getPropertyName()) {
                case "enabled", JComponent.TOOL_TIP_TEXT_KEY -> mirrorCheckBox(box, text); //$NON-NLS-1$
                case AbstractButton.TEXT_CHANGED_PROPERTY -> moveCheckBoxText(box, text);
                default -> {
                }
            }
        });
        text.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (box.isEnabled() && box.isShowing()) {
                    box.requestFocusInWindow();
                    box.doClick(0);
                }
            }
        });
        return row;
    }

    private static void moveCheckBoxText(@NotNull JCheckBox box, @NotNull WrappingNote text) {
        String value = box.getText();
        if (!CommonUtils.isEmpty(value)) {
            text.setText(value);
            box.getAccessibleContext().setAccessibleName(value);
            box.setText(null);
            text.revalidate();
        }
    }

    private static void mirrorCheckBox(@NotNull JCheckBox box, @NotNull WrappingNote text) {
        // A FlatLaf style, so that the colors follow a theme change
        text.putClientProperty(FlatClientProperties.STYLE, box.isEnabled()
            ? "foreground: $CheckBox.foreground" //$NON-NLS-1$
            : "foreground: $Label.disabledForeground"); //$NON-NLS-1$
        text.setToolTipText(box.getToolTipText());
    }

    /**
     * The box, its text where the box's own text starts, and the component after the text. The text is as wide as it
     * needs up to the width left (then it wraps, down to its longest word); its first line is centred on the box, as the
     * box's own text was.
     */
    private static final class CheckBoxRowLayout implements LayoutManager {
        // Between the text and the component after it
        private static final int AFTER_GAP = 8;

        private final JCheckBox box;
        private final WrappingNote text;
        @Nullable
        private final JComponent after;

        CheckBoxRowLayout(@NotNull JCheckBox box, @NotNull WrappingNote text, @Nullable JComponent after) {
            this.box = box;
            this.text = text;
            this.after = after;
        }

        @Override
        public void addLayoutComponent(String name, Component comp) {
        }

        @Override
        public void removeLayoutComponent(Component comp) {
        }

        // Where the box's own text started: after the icon and the gap (the box's right inset belongs to the icon only)
        private int textX() {
            return box.getPreferredSize().width - box.getInsets().right + box.getIconTextGap();
        }

        private int afterWidth() {
            return after == null ? 0 : AFTER_GAP + after.getPreferredSize().width;
        }

        private int lineHeight() {
            return text.getFontMetrics(text.getFont()).getHeight();
        }

        private int height(int textHeight) {
            int boxHeight = box.getPreferredSize().height;
            int textY = Math.max(0, (boxHeight - lineHeight()) / 2);
            int height = Math.max(boxHeight, textY + textHeight);
            return after == null ? height : Math.max(height, after.getPreferredSize().height);
        }

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            Insets insets = parent.getInsets();
            Dimension size = text.getPreferredSize();
            return new Dimension(textX() + size.width + afterWidth() + insets.left + insets.right,
                height(size.height) + insets.top + insets.bottom);
        }

        @Override
        public Dimension minimumLayoutSize(Container parent) {
            Insets insets = parent.getInsets();
            return new Dimension(textX() + text.getMinimumSize().width + afterWidth() + insets.left + insets.right,
                height(text.getPreferredSize().height) + insets.top + insets.bottom);
        }

        @Override
        public void layoutContainer(Container parent) {
            Insets insets = parent.getInsets();
            int width = parent.getWidth() - insets.left - insets.right;
            Dimension boxSize = box.getPreferredSize();
            int lineHeight = lineHeight();
            int textX = textX();
            int textWidth = Math.max(text.getMinimumSize().width, Math.min(text.getPreferredSize().width, width - textX - afterWidth()));
            int textY = Math.max(0, (boxSize.height - lineHeight) / 2);
            box.setBounds(insets.left, insets.top + Math.max(0, (lineHeight - boxSize.height) / 2), boxSize.width, boxSize.height);
            // The height of the text at its width: the width first
            text.setBounds(insets.left + textX, insets.top + textY, textWidth, text.getHeight());
            text.setBounds(insets.left + textX, insets.top + textY, textWidth, text.getPreferredSize().height);
            if (after != null) {
                Dimension afterSize = after.getPreferredSize();
                after.setBounds(insets.left + textX + textWidth + AFTER_GAP,
                    insets.top + Math.max(0, textY + (lineHeight - afterSize.height) / 2), afterSize.width, afterSize.height);
            }
        }
    }

    /**
     * The format properties of a saved task (saved as text), converted to the property types as the wizards edit them;
     * properties the format does not have are left out.
     */
    @NotNull
    static Map<String, Object> convertProcessorProperties(
        @NotNull DataTransferProcessorDescriptor processor,
        @Nullable Map<String, Object> saved
    ) {
        Map<String, Object> properties = new HashMap<>();
        if (saved != null) {
            for (Map.Entry<String, Object> entry : saved.entrySet()) {
                DBPPropertyDescriptor descriptor = processor.getProperty(entry.getKey());
                if (descriptor != null && entry.getValue() != null) {
                    properties.put(entry.getKey(), PropertyDescriptor.convertString(CommonUtils.toString(entry.getValue()), descriptor.getDataType()));
                }
            }
        }
        return properties;
    }

    /**
     * Explanatory text in the secondary color, wrapped.
     */
    @NotNull
    static JTextArea createNote(@NotNull String text) {
        // Wraps at spaces only (an HTML label broke Korean words); like the label, it asks for its one-line width
        JTextArea note = new WrappingNote(text);
        note.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        return note;
    }

    /**
     * A line under the mapping page's note, hidden until {@link #showColumnsGone} has something to say.
     */
    @NotNull
    static JTextArea createColumnsGoneNote() {
        JTextArea note = new WrappingNote(""); //$NON-NLS-1$
        note.setVisible(false);
        return note;
    }

    /**
     * Names the columns that the opened task transfers and its source has lost: the mapping can't show them.
     */
    static void showColumnsGone(@NotNull JTextArea note, @NotNull List<String> columns) {
        String names = String.join(", ", columns); //$NON-NLS-1$
        note.setText(NLS.bind(DbCopyMessages.mapping_columns_gone, CommonUtils.truncateString(names, MAX_COLUMNS_GONE_LENGTH)));
        note.setToolTipText(names.length() > MAX_COLUMNS_GONE_LENGTH ? names : null);
        note.setVisible(!columns.isEmpty());
    }

    /**
     * Database objects with their icon and full name.
     */
    static final class ObjectRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
            super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            if (value instanceof DBSObject object) {
                setText(DBUtils.getObjectFullName(object, DBPEvaluationContext.UI));
                setIcon(NodeIcons.getIcon(DBValueFormatting.getObjectImage(object)));
            } else {
                setIcon(null);
            }
            return this;
        }
    }
}
