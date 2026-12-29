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
import com.formdev.flatlaf.util.UIScale;
import com.seizia.chromite.model.DBIcon;
import com.seizia.chromite.model.DBPDataSourceFolder;
import com.seizia.chromite.model.app.DBPDataSourceRegistry;
import com.seizia.chromite.registry.ConnectionTransfer;
import com.seizia.chromite.registry.ConnectionTransfer.ConflictAction;
import com.seizia.chromite.registry.ConnectionTransfer.ConflictKind;
import com.seizia.chromite.registry.ConnectionTransfer.FolderMode;
import com.seizia.chromite.registry.ConnectionTransfer.ImportEntry;
import com.seizia.chromite.ui.swing.internal.ConnectionTransferMessages;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.LifecycleMessages;
import com.seizia.chromite.utils.GeneralUtils;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.SequencedSet;
import java.util.Set;
import java.util.function.Function;

/**
 * 연결 가져오기 미리 보기: 가져올 연결과 들어갈 자리를 고르고, 연결(이름, 호스트, 드라이버, 그룹, 사용자, 비밀번호 유무)과 기존 연결과의 충돌을
 * 보고 충돌마다 할 일을 고른다.
 *
 * 설계:
 * <ul>
 *     <li>목록은 내보내기({@link ConnectionExportDialog})와 같다: 파일의 그룹과 서버를 트리 순서로 들여 쓰고, 그룹을 체크하면 그 아래가 함께
 *     체크된다. 검색은 줄을 숨기기만 하고 체크는 남긴다. 그룹의 체크, 모두 선택·해제, 모든 충돌에 적용은 보이는 줄에만 한다.</li>
 *     <li>그룹의 체크는 그 아래 서버의 체크에서만 나온다(모두, 일부, 없음). 그룹이 자기 체크를 따로 가지면 같은 서버를 골라도 누른 순서에 따라
 *     자리가 달라진다. 빈 그룹만 자기 체크가 있다.</li>
 *     <li>체크, 위치, 파일의 그룹을 바꿀 때마다 모델({@link ConnectionTransfer#setPlacement})이 자리·이름·충돌을 다시 정한다. 그룹 칸은
 *     늘 실제로 들어갈 자리다. 사용자가 정한 할 일은 충돌의 종류와 함께 기억해, 같은 종류의 충돌이면 그대로 쓴다.</li>
 *     <li>새 그룹은 이름과 자리만 정해 두고 가져올 때 만든다. 취소하면 아무것도 남지 않는다.</li>
 *     <li>설정 가져오기({@link SettingsTransferCommands})는 고르기 없이 쓴다(레지스트리를 넘기지 않음): 파일의 모든 연결이 파일의 그룹으로
 *     간다.</li>
 *     <li>충돌(같은 ID, 또는 같은 그룹의 같은 이름)마다 건너뛰기·바꾸기·사본으로 가져오기를 고른다. 기본은 건너뛰기다(기존 연결을
 *     모르게 바꾸지 않기 위해). "모든 충돌에" 한 번에 정할 수도 있다. 충돌이 없는 연결은 그대로 가져온다.</li>
 *     <li>기존 연결이 연결 중이면 "바꾸기"를 고를 수 없다(세션과 트랜잭션을 건드리지 않음). 모델도 가져오는 순간 다시 확인한다.</li>
 *     <li>이 PC에 없는 드라이버는 드라이버 열에 "설치 안 됨"으로 표시하고 표 아래에 알린다.</li>
 *     <li>연결할 때나 끊을 때 이 PC에서 명령을 실행하거나 DB에서 SQL을 실행하는 연결은 이름 앞에 경고 아이콘을 두고, 도구 설명에 그 글을 보인다.
 *     알리기만 한다: 명령은 실행하기 전에 따로 승인을 묻고, 초기화 SQL은 연결 속성에서 고친다. 설정 가져오기에서도 같다.</li>
 *     <li>계정 지정({@link ConnectionImportAccount})은 체크가 아니라 선택한 줄의 서버에 쓴다. 가져올 서버를 바꾸지 않고 묶음마다 다른 계정을 줄 수 있다. 사용자
 *     칸은 파일의 이름과 새 이름을 함께 보인다.</li>
 *     <li>키, 인증서, 데이터베이스 파일을 쓰는 서버가 있으면 그 파일이 이 PC에 있는지 보인다({@link ConnectionImportFiles}).</li>
 *     <li>다른 도구에서 가져온 연결 중 DB 종류를 알아보지 못한 것은 드라이버 열에 원본 종류와 "Generic JDBC"를 보이고 표 아래에
 *     드라이버 관리자에서 설정해야 한다고 알린다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/connection-transfer.md)
 * - 2026-11-08 취소를 기본 단추로 하고 처음 포커스를 둠: Enter로 기존 연결이 바뀌지 않게 함 (docs/chromite/swing-frontend.md "실행 확인의 기본 단추")
 * - 2026-11-08 다른 도구에서 가져올 때 알아보지 못한 DB 종류 표시 (docs/chromite/connection-transfer.md "다른 도구에서 가져오기")
 * - 2026-11-13 표 아래 안내를 HTML 라벨 대신 경고 아이콘과 {@link WrappingNote}로: Swing 줄 바꿈이 한국어 낱말 가운데서 끊었다
 *   (앱 변경 #90, docs/chromite/swing-options.md "HTML 라벨 안내")
 * - 2026-11-13 아이콘과 안내를 {@link WrappingNote#withIcon}으로 세로 가운데에 맞춤: 한 줄 안내가 아이콘 가운데보다 위에 있었다(#90 검토)
 * - 2026-12-26 회사가 주는 연결은 가져온 연결로 바꾸지 않음 (작업 740, docs/chromite/company-policy.md "회사가 주는 연결")
 * - 2026-12-29 가져올 연결과 그룹을 체크로 고름, 검색, 가져올 위치, 파일의 그룹 쓰는 방법 (작업 1162, docs/chromite/connection-transfer.md
 *   "고르기와 자리")
 * - 2026-12-29 연결이 실행하는 명령과 초기화 SQL의 표시 (작업 1174, 같은 문서 "연결할 때 실행하는 것")
 * - 2026-12-29 사용자 칸과 계정 지정, 이 PC의 파일 칸 (작업 1163, 같은 문서 "계정", "이 PC의 파일")
 * - 2026-12-29 기존 연결에서 바뀌는 것과 새 서버·바뀐 서버만 보기 (작업 1164, 같은 문서 "기존 연결과 비교")
 */
final class ConnectionImportDialog extends JDialog {

    private static final int COLUMN_CHECK = 0;
    private static final int COLUMN_NAME = 1;
    private static final int COLUMN_HOST = 2;
    private static final int COLUMN_DRIVER = 3;
    private static final int COLUMN_GROUP = 4;
    private static final int COLUMN_USER = 5;
    private static final int COLUMN_PASSWORD = 6;
    private static final int COLUMN_FILES = 7;
    private static final int COLUMN_CONFLICT = 8;
    private static final int COLUMN_ACTION = 9;

    private static final ConflictAction[] ALL_ACTIONS = {ConflictAction.SKIP, ConflictAction.REPLACE, ConflictAction.COPY};
    private static final ConflictAction[] KEPT_ACTIONS = {ConflictAction.SKIP, ConflictAction.COPY};
    private static final int MAX_TIP_LINES = 30;
    private static final int MAX_TIP_COLUMNS = 120;
    /**
     * The item of {@link #placeCombo} for the top level; the other items are group paths.
     */
    private static final String TOP_LEVEL = ""; //$NON-NLS-1$

    /**
     * The servers that the list shows.
     */
    private enum Filter {
        ALL,
        NEW,
        CHANGED
    }

    /**
     * A group or server of the file.
     */
    private static final class Row {
        @Nullable
        final Row parent;
        /**
         * Null for a group.
         */
        @Nullable
        final ImportEntry entry;
        /**
         * Path of the group, or of the server's group, in the file.
         */
        @Nullable
        final String groupPath;
        final String searchText;
        boolean checked = true;
        /**
         * A group with checked and unchecked servers below it.
         */
        boolean partly;
        /**
         * A server, or a group with nothing in it: its check is its own. The check of any other group follows from what is
         * below it.
         */
        boolean leaf = true;
        boolean shown = true;

        Row(@Nullable Row parent, @Nullable ImportEntry entry, @Nullable String groupPath) {
            this.parent = parent;
            if (parent != null) {
                parent.leaf = false;
            }
            this.entry = entry;
            this.groupPath = groupPath;
            // Found as it is shown, and without the spaces
            String group = CommonUtils.notEmpty(groupPath) + "\n" + getPathText(CommonUtils.notEmpty(groupPath)); //$NON-NLS-1$
            this.searchText = (entry == null ? group : entry.getName() + "\n" + entry.getAddress() + "\n" + group) //$NON-NLS-1$ //$NON-NLS-2$
                .toLowerCase(Locale.ROOT);
        }

        boolean isIn(@NotNull Row group) {
            for (Row row = parent; row != null; row = row.parent) {
                if (row == group) {
                    return true;
                }
            }
            return false;
        }

        /**
         * A server that runs commands or SQL when it is connected.
         */
        boolean runs() {
            return entry != null && !(entry.getCommands().isEmpty() && entry.getInitQueries().isEmpty());
        }

        int getDepth() {
            return parent == null ? 0 : parent.getDepth() + 1;
        }

        /**
         * The name, with the new one after it when the connection gets another one than in the file.
         */
        @Override
        public String toString() {
            if (entry == null) {
                return RegisteredServerCommands.getGroupName(CommonUtils.notEmpty(groupPath));
            }
            return entry.getTargetName().equals(entry.getName()) ? entry.getName() : entry.getName() + " → " + entry.getTargetName(); //$NON-NLS-1$
        }
    }

    /**
     * What the user set for a conflict.
     */
    private record Choice(@NotNull ConflictKind kind, @NotNull ConflictAction action) {
    }

    private final ConnectionTransfer.ImportFile importFile;
    /**
     * Null: everything goes where the file has it, without a choice.
     */
    @Nullable
    private final DBPDataSourceRegistry registry;
    private final List<Row> rows = new ArrayList<>();
    private final List<Row> shownRows = new ArrayList<>();
    /**
     * The action of each conflict of the chosen connections, by entry ID.
     */
    private final Map<String, ConflictAction> actions = new HashMap<>();
    private final Map<String, Choice> choices = new HashMap<>();
    private final EntriesModel entriesModel = new EntriesModel();
    private final JTable table = new JTable(entriesModel) {
        /**
         * The whole text of a cell that is cut off.
         */
        @Override
        public String getToolTipText(@NotNull MouseEvent event) {
            int row = rowAtPoint(event.getPoint());
            int column = columnAtPoint(event.getPoint());
            if (row >= 0 && column >= 0 && getValueAt(row, column) instanceof Row item && item.runs()) {
                return getRunText(item.entry);
            }
            if (row >= 0 && column >= 0 && getValueAt(row, column) instanceof ConnectionImportFiles.Mark mark) {
                return CommonUtils.nullIfEmpty(mark.tip());
            }
            if (row >= 0 && column >= 0 && convertColumnIndexToModel(column) == COLUMN_CONFLICT && shownRows.get(row).entry != null) {
                String text = ConnectionImportChanges.getTip(shownRows.get(row).entry);
                if (text != null) {
                    return text;
                }
            }
            if (row >= 0 && column >= 0 && prepareRenderer(getCellRenderer(row, column), row, column) instanceof JLabel label) {
                String text = String.valueOf(getValueAt(row, column));
                if (!text.equals(label.getText()) || label.getPreferredSize().width > getCellRect(row, column, false).width) {
                    return text;
                }
            }
            return null;
        }
    };
    private final JTextField searchField = new JTextField();
    private final JComboBox<Filter> filterCombo = createCombo(Filter.values(), ConnectionImportDialog::getFilterText);
    private final JLabel countLabel = new JLabel();
    private final JComboBox<String> placeCombo = new JComboBox<>();
    /**
     * Groups named here, which the import creates.
     */
    private final List<String> newGroupPaths = new ArrayList<>();
    private final JComboBox<FolderMode> foldersCombo = createCombo(FolderMode.values(), ConnectionImportDialog::getFolderModeText);
    private final JComboBox<ConflictAction> allCombo = createCombo(ALL_ACTIONS, ConnectionImportDialog::getActionText);
    private final JButton applyButton = new JButton(ConnectionTransferMessages.transfer_import_apply);
    private final JButton accountButton = new JButton(ConnectionTransferMessages.transfer_import_account);
    private final JButton importButton = new JButton(ConnectionTransferMessages.transfer_import_button);
    private final ConnectionImportFiles files;
    private boolean accepted;

    private ConnectionImportDialog(
        @Nullable Window owner,
        @NotNull String fileName,
        @NotNull ConnectionTransfer.ImportFile importFile,
        @Nullable DBPDataSourceRegistry registry,
        @Nullable DBPDataSourceFolder folder
    ) {
        super(owner, ConnectionTransferMessages.transfer_import_title, ModalityType.APPLICATION_MODAL);
        this.importFile = importFile;
        this.registry = registry;
        addRows();
        shownRows.addAll(rows);
        List<String> filePaths = importFile.getEntries().stream().flatMap(entry -> entry.getFiles().stream()).toList();
        files = new ConnectionImportFiles(filePaths, this::updateRows);
        boolean anyMissingDriver = false;
        boolean anyUnrecognizedType = false;
        for (ImportEntry entry : importFile.getEntries()) {
            anyMissingDriver |= entry.isDriverMissing();
            anyUnrecognizedType |= entry.getUnrecognizedType() != null;
        }

        JPanel header = new JPanel(new GridLayout(0, 1, 0, 2));
        header.add(new JLabel(NLS.bind(ConnectionTransferMessages.transfer_import_file, fileName)));
        header.add(new JLabel(importFile.hasSecrets()
            ? ConnectionTransferMessages.transfer_import_with_passwords
            : ConnectionTransferMessages.transfer_import_without_passwords));

        setUpTable();
        if (filePaths.isEmpty()) {
            table.removeColumn(table.getColumn(ConnectionTransferMessages.transfer_import_column_files));
        }
        JScrollPane scrollPane = new JScrollPane(table);
        scrollPane.setPreferredSize(new Dimension(UIScale.scale(1100), UIScale.scale(300)));
        JPanel north = new JPanel(new BorderLayout(0, 10));
        north.add(header, BorderLayout.NORTH);
        JComponent list = scrollPane;
        if (registry != null) {
            north.add(createPlacePanel(folder == null ? TOP_LEVEL : folder.getFolderPath()), BorderLayout.CENTER);
            list = createChoicePanel(scrollPane);
            scrollPane.setPreferredSize(new Dimension(UIScale.scale(1290), UIScale.scale(400)));
        }
        update();

        JPanel south = new JPanel(new BorderLayout(0, 6));
        JPanel notes = new JPanel(new GridLayout(0, 1, 0, 6));
        if (anyMissingDriver) {
            notes.add(createNote(ConnectionTransferMessages.transfer_import_drivers_missing_note));
        }
        if (anyUnrecognizedType) {
            notes.add(createNote(ConnectionTransferMessages.transfer_import_drivers_unrecognized_note));
        }
        if (notes.getComponentCount() > 0) {
            south.add(notes, BorderLayout.NORTH);
        }
        // With a choice of the place, conflicts come and go
        if (registry != null || !actions.isEmpty()) {
            applyButton.addActionListener(e -> applyToAll((ConflictAction) allCombo.getSelectedItem()));
            JPanel allPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            allPanel.add(new JLabel(ConnectionTransferMessages.transfer_import_all_conflicts));
            allPanel.add(allCombo);
            allPanel.add(applyButton);
            south.add(allPanel, BorderLayout.CENTER);
        }

        JButton cancelButton = new JButton(CoreMessages.common_cancel);
        importButton.addActionListener(e -> {
            stopEditing();
            accepted = true;
            dispose();
        });
        cancelButton.addActionListener(e -> dispose());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(importButton);
        buttons.add(cancelButton);
        buttons.setBorder(BorderFactory.createEmptyBorder(10, 0, 0, 0));
        south.add(buttons, BorderLayout.SOUTH);

        JPanel content = new JPanel(new BorderLayout(0, 10));
        // Dialog insets of docs/chromite/design-spec.md "11. 대화상자" (10, 12)
        content.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        content.add(north, BorderLayout.NORTH);
        content.add(list, BorderLayout.CENTER);
        content.add(south, BorderLayout.SOUTH);
        setContentPane(content);
        // Cancel is the default button: Import can replace existing connections (conflicts set to Replace)
        getRootPane().setDefaultButton(cancelButton);
        getRootPane().registerKeyboardAction(e -> dispose(),
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        pack();
        setLocationRelativeTo(owner);
        // The list gives way on a small screen or at a high scale; the buttons stay on it
        setBounds(QueryWindowFrame.fitToScreen(getBounds(), owner == null ? null : owner.getGraphicsConfiguration()));
        SwingUtilities.invokeLater(cancelButton::requestFocusInWindow);
    }

    /**
     * Shows the preview of a file whose connections all go where the file has them.
     *
     * @return the action of each conflict by entry ID, or null when canceled
     */
    @Nullable
    static Map<String, ConflictAction> open(@NotNull Component parent, @NotNull String fileName, @NotNull ConnectionTransfer.ImportFile importFile) {
        return open(parent, fileName, importFile, null, null);
    }

    /**
     * Shows the preview with the choice of the connections and their place, which is then set in the file
     * ({@link ConnectionTransfer#setPlacement}).
     *
     * @param registry the connections there are; null for a preview without that choice
     * @param folder   the group offered first as the place; null offers the top level
     * @return the action of each conflict by entry ID, or null when canceled
     */
    @Nullable
    static Map<String, ConflictAction> open(
        @NotNull Component parent,
        @NotNull String fileName,
        @NotNull ConnectionTransfer.ImportFile importFile,
        @Nullable DBPDataSourceRegistry registry,
        @Nullable DBPDataSourceFolder folder
    ) {
        Window owner = parent instanceof Window window ? window : SwingUtilities.getWindowAncestor(parent);
        ConnectionImportDialog dialog = new ConnectionImportDialog(owner, fileName, importFile, registry, folder);
        dialog.setVisible(true);
        dialog.files.cancel();
        return dialog.accepted ? dialog.actions : null;
    }

    //////////////////////////////////////////////////////////
    // Contents

    /**
     * The groups and servers of the file in the order of Registered Servers, or only the servers without a choice.
     */
    private void addRows() {
        if (registry == null) {
            for (ImportEntry entry : importFile.getEntries()) {
                rows.add(new Row(null, entry, null));
            }
            return;
        }
        Map<String, List<ImportEntry>> entriesByGroup = new HashMap<>();
        for (ImportEntry entry : importFile.getEntries()) {
            entriesByGroup.computeIfAbsent(entry.getSourceFolderPath(), key -> new ArrayList<>()).add(entry);
        }
        // The servers of a group come after its subgroups
        Deque<Row> openGroups = new ArrayDeque<>();
        for (String path : RegisteredServerCommands.sortPaths(importFile.getFolderPaths())) {
            String parentPath = RegisteredServerCommands.getParentPath(path);
            while (!openGroups.isEmpty() && !openGroups.peek().groupPath.equals(parentPath)) {
                addServers(openGroups.pop(), entriesByGroup);
            }
            Row group = new Row(openGroups.peek(), null, path);
            rows.add(group);
            openGroups.push(group);
        }
        while (!openGroups.isEmpty()) {
            addServers(openGroups.pop(), entriesByGroup);
        }
        addServers(null, entriesByGroup);
    }

    private void addServers(@Nullable Row group, @NotNull Map<String, List<ImportEntry>> entriesByGroup) {
        String groupPath = group == null ? null : group.groupPath;
        List<ImportEntry> entries = entriesByGroup.getOrDefault(groupPath, new ArrayList<>());
        entries.sort(Comparator.comparing(ImportEntry::getName, RegisteredServerCommands.NAME_ORDER));
        for (ImportEntry entry : entries) {
            rows.add(new Row(group, entry, groupPath));
        }
    }

    private void setUpTable() {
        table.setFillsViewportHeight(true);
        table.setRowHeight(Math.max(table.getRowHeight(), UIScale.scale(22)));
        table.getColumnModel().getColumn(COLUMN_CHECK).setMaxWidth(UIScale.scale(32));
        table.getColumnModel().getColumn(COLUMN_NAME).setPreferredWidth(UIScale.scale(180));
        table.getColumnModel().getColumn(COLUMN_HOST).setPreferredWidth(UIScale.scale(160));
        table.getColumnModel().getColumn(COLUMN_DRIVER).setPreferredWidth(UIScale.scale(120));
        table.getColumnModel().getColumn(COLUMN_GROUP).setPreferredWidth(UIScale.scale(110));
        table.getColumnModel().getColumn(COLUMN_USER).setPreferredWidth(UIScale.scale(110));
        table.getColumnModel().getColumn(COLUMN_PASSWORD).setPreferredWidth(UIScale.scale(80));
        table.getColumnModel().getColumn(COLUMN_FILES).setPreferredWidth(UIScale.scale(90));
        table.getColumnModel().getColumn(COLUMN_FILES).setCellRenderer(new FilesRenderer());
        table.getColumnModel().getColumn(COLUMN_CONFLICT).setPreferredWidth(UIScale.scale(170));
        table.getColumnModel().getColumn(COLUMN_ACTION).setPreferredWidth(UIScale.scale(130));
        table.getColumnModel().getColumn(COLUMN_ACTION).setCellEditor(new ActionEditor());
        if (registry == null) {
            table.getColumnModel().getColumn(COLUMN_NAME).setCellRenderer(new MarkRenderer());
            table.removeColumn(table.getColumnModel().getColumn(COLUMN_CHECK));
            return;
        }
        table.setShowGrid(false);
        table.getColumnModel().getColumn(COLUMN_CHECK).setCellRenderer(new CheckRenderer());
        table.getColumnModel().getColumn(COLUMN_NAME).setCellRenderer(new NameRenderer());
        // Room for 30 characters of a host, whose end often makes the difference
        int[] widths = {32, 240, 215, 105, 170, 140, 80, 90, 195, 115};
        for (int column = COLUMN_NAME; column < widths.length; column++) {
            TableColumn tableColumn = table.getColumnModel().getColumn(column);
            // Never narrower than its header
            int headerWidth = table.getTableHeader().getDefaultRenderer()
                .getTableCellRendererComponent(table, tableColumn.getHeaderValue(), false, false, -1, column).getPreferredSize().width;
            tableColumn.setMinWidth(headerWidth + UIScale.scale(4));
            tableColumn.setPreferredWidth(Math.max(tableColumn.getMinWidth(), UIScale.scale(widths[column])));
        }
        // Tab goes on to the buttons instead of through hundreds of cells
        table.setFocusTraversalKeys(KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS, null);
        table.setFocusTraversalKeys(KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS, null);
        // Space checks the selected rows from any column
        table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
            .put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0), "chromite.toggle"); //$NON-NLS-1$
        table.getActionMap().put("chromite.toggle", new AbstractAction() { //$NON-NLS-1$
            @Override
            public void actionPerformed(ActionEvent e) {
                toggleSelected();
            }
        });
    }

    /**
     * Where the connections go, and what becomes of the groups of the file.
     */
    @NotNull
    private JComponent createPlacePanel(@NotNull String place) {
        fillPlaces(place);
        placeCombo.setMaximumRowCount(20);
        placeCombo.setRenderer(new PlaceRenderer());
        // As wide as the dialog leaves it, not as the longest path
        placeCombo.setPreferredSize(new Dimension(UIScale.scale(280), placeCombo.getPreferredSize().height));
        placeCombo.addActionListener(e -> {
            stopEditing();
            update();
            updateFilter();
        });
        foldersCombo.addActionListener(e -> {
            stopEditing();
            update();
            updateFilter();
        });
        JButton newGroupButton = new JButton(ConnectionTransferMessages.transfer_import_new_group);
        newGroupButton.addActionListener(e -> addNewGroup());

        JPanel panel = new JPanel(new GridBagLayout());
        GridBagConstraints gc = new GridBagConstraints();
        gc.insets = new Insets(0, 0, 0, 6);
        panel.add(createLabel(ConnectionTransferMessages.transfer_import_target, placeCombo), gc);
        gc.weightx = 1;
        gc.fill = GridBagConstraints.HORIZONTAL;
        panel.add(placeCombo, gc);
        gc.weightx = 0;
        gc.insets = new Insets(0, 0, 0, 24);
        panel.add(newGroupButton, gc);
        gc.insets = new Insets(0, 0, 0, 6);
        panel.add(createLabel(ConnectionTransferMessages.transfer_import_folders, foldersCombo), gc);
        gc.insets = new Insets(0, 0, 0, 0);
        panel.add(foldersCombo, gc);
        return panel;
    }

    /**
     * The list with the search field above it and the buttons for all rows below it.
     */
    @NotNull
    private JComponent createChoicePanel(@NotNull JComponent list) {
        searchField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, ConnectionTransferMessages.transfer_import_search);
        searchField.putClientProperty(FlatClientProperties.TEXT_FIELD_LEADING_ICON, UiIcons.get("search")); //$NON-NLS-1$
        searchField.putClientProperty(FlatClientProperties.TEXT_FIELD_SHOW_CLEAR_BUTTON, true);
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                applyFilter();
            }
        });
        // Enter goes to the list; without an action it would press Cancel, the default button
        searchField.addActionListener(e -> {
            table.requestFocusInWindow();
            if (table.getSelectedRow() < 0 && !shownRows.isEmpty()) {
                table.changeSelection(0, COLUMN_NAME, false, false);
            }
        });
        filterCombo.addActionListener(e -> applyFilter());
        JButton selectAllButton = new JButton(ConnectionTransferMessages.transfer_export_select_all);
        JButton selectNoneButton = new JButton(ConnectionTransferMessages.transfer_export_select_none);
        selectAllButton.addActionListener(e -> setAllChecked(true));
        selectNoneButton.addActionListener(e -> setAllChecked(false));
        accountButton.addActionListener(e -> setAccount());
        accountButton.setEnabled(false);
        table.getSelectionModel().addListSelectionListener(e -> accountButton.setEnabled(!getSelectedEntries().isEmpty()));
        JPanel selectPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        selectPanel.add(selectAllButton);
        selectPanel.add(selectNoneButton);
        selectPanel.add(accountButton);
        selectPanel.add(Box.createHorizontalStrut(6));
        selectPanel.add(countLabel);

        JPanel panel = new JPanel(new BorderLayout(0, 6));
        JPanel filterPanel = new JPanel(new BorderLayout(6, 0));
        filterPanel.add(searchField, BorderLayout.CENTER);
        filterPanel.add(filterCombo, BorderLayout.EAST);
        panel.add(filterPanel, BorderLayout.NORTH);
        panel.add(list, BorderLayout.CENTER);
        panel.add(selectPanel, BorderLayout.SOUTH);
        return panel;
    }

    @NotNull
    private static JLabel createLabel(@NotNull String text, @NotNull JComponent component) {
        JLabel label = new JLabel(text);
        label.setLabelFor(component);
        return label;
    }

    //////////////////////////////////////////////////////////
    // Choice

    /**
     * Works out the places, names and conflicts for what is chosen now.
     */
    private void update() {
        if (registry != null) {
            SequencedSet<String> connectionIds = new LinkedHashSet<>();
            Set<String> emptyGroupPaths = new HashSet<>();
            for (Row row : rows) {
                if (row.leaf && row.checked) {
                    if (row.entry != null) {
                        connectionIds.add(row.entry.getId());
                    } else {
                        emptyGroupPaths.add(row.groupPath);
                    }
                }
            }
            updateGroupChecks();
            String place = (String) placeCombo.getSelectedItem();
            ConnectionTransfer.setPlacement(importFile, new ConnectionTransfer.Placement(connectionIds, emptyGroupPaths,
                TOP_LEVEL.equals(place) ? null : place, (FolderMode) foldersCombo.getSelectedItem()));
            updateCount();
            importButton.setEnabled(!connectionIds.isEmpty());
        }
        actions.clear();
        for (Row row : rows) {
            ImportEntry entry = row.entry;
            if (entry == null || !row.checked || entry.getConflict() == ConflictKind.NONE) {
                continue;
            }
            Choice choice = choices.get(entry.getId());
            ConflictAction action = choice != null && choice.kind() == entry.getConflict() ? choice.action() : ConflictAction.SKIP;
            // Connections that cannot be replaced stay skipped
            actions.put(entry.getId(), action == ConflictAction.REPLACE && !canReplace(entry) ? ConflictAction.SKIP : action);
        }
        allCombo.setEnabled(!actions.isEmpty());
        applyButton.setEnabled(!actions.isEmpty());
        updateRows();
    }

    private void updateRows() {
        if (!shownRows.isEmpty()) {
            // Not "all data changed", which would clear the selection
            entriesModel.fireTableRowsUpdated(0, shownRows.size() - 1);
        }
    }

    /**
     * The check of a group: all, some or nothing of what it has, also of what the search hides.
     */
    private void updateGroupChecks() {
        Set<Row> withChecked = new HashSet<>();
        Set<Row> withUnchecked = new HashSet<>();
        for (Row row : rows) {
            for (Row group = row.leaf ? row.parent : null; group != null; group = group.parent) {
                (row.checked ? withChecked : withUnchecked).add(group);
            }
        }
        for (Row row : rows) {
            if (!row.leaf) {
                row.checked = !withUnchecked.contains(row);
                row.partly = !row.checked && withChecked.contains(row);
            }
        }
    }

    /**
     * The checked servers of all, and how many of them the search hides: they are imported too.
     */
    private void updateCount() {
        int checked = 0;
        int hidden = 0;
        for (Row row : rows) {
            if (row.entry != null && row.checked) {
                checked++;
                hidden += row.shown ? 0 : 1;
            }
        }
        countLabel.setText(NLS.bind(
            hidden == 0 ? ConnectionTransferMessages.transfer_import_selected : ConnectionTransferMessages.transfer_import_selected_hidden,
            new Object[]{checked, importFile.getEntries().size(), hidden}));
    }

    /**
     * Before a change from outside the table. Not in {@link #update}: a cell editor that ends calls it too.
     */
    private void stopEditing() {
        if (table.isEditing()) {
            table.getCellEditor().stopCellEditing();
        }
    }

    /**
     * Shows the rows of the filter whose name, host or group contains the search text, with the groups they are in.
     */
    private void applyFilter() {
        stopEditing();
        int selectedIndex = table.getSelectedRow();
        Row selected = selectedIndex < 0 ? null : shownRows.get(selectedIndex);
        String text = searchField.getText().trim().toLowerCase(Locale.ROOT);
        for (Row row : rows) {
            row.shown = row.searchText.contains(text) && isInFilter(row);
        }
        for (Row row : rows) {
            for (Row group = row.shown ? row.parent : null; group != null; group = group.parent) {
                group.shown = true;
            }
        }
        shownRows.clear();
        for (Row row : rows) {
            if (row.shown) {
                shownRows.add(row);
            }
        }
        entriesModel.fireTableDataChanged();
        updateCount();
        int index = selected == null ? -1 : shownRows.indexOf(selected);
        if (index >= 0) {
            table.changeSelection(index, COLUMN_NAME, false, false);
        }
    }

    private boolean isInFilter(@NotNull Row row) {
        Filter filter = (Filter) filterCombo.getSelectedItem();
        ImportEntry entry = row.entry;
        if (filter == null || filter == Filter.ALL || entry == null) {
            return filter != Filter.NEW && filter != Filter.CHANGED;
        }
        // One that can't be compared may have changed
        return filter == Filter.NEW ? entry.getConflict() == ConflictKind.NONE
            : entry.getConflict() != ConflictKind.NONE && !entry.isExistingOfPolicy()
            && (entry.getChanges() == null || !entry.getChanges().isEmpty());
    }

    /**
     * Not in {@link #update}: a server must not leave the list when it is unchecked.
     */
    private void updateFilter() {
        if (filterCombo.getSelectedItem() != Filter.ALL) {
            applyFilter();
        }
    }

    /**
     * True if the row, or something shown below it, is not checked: a click checks it then.
     */
    private boolean hasShownUnchecked(@NotNull Row row) {
        return row.leaf ? !row.checked : shownRows.stream().anyMatch(other -> other.leaf && !other.checked && other.isIn(row));
    }

    /**
     * Checks a row, or what is shown below a group.
     */
    private void setChecked(@NotNull Row row, boolean checked) {
        for (Row other : shownRows) {
            if (other.leaf && (other == row || other.isIn(row))) {
                other.checked = checked;
            }
        }
    }

    private void toggleSelected() {
        int lead = table.getSelectionModel().getLeadSelectionIndex();
        if (lead < 0 || lead >= shownRows.size()) {
            return;
        }
        boolean checked = hasShownUnchecked(shownRows.get(lead));
        for (int index : table.getSelectedRows()) {
            setChecked(shownRows.get(index), checked);
        }
        update();
    }

    /**
     * The selected servers, and those shown below the selected groups.
     */
    @NotNull
    private List<ImportEntry> getSelectedEntries() {
        SequencedSet<ImportEntry> entries = new LinkedHashSet<>();
        for (int index : table.getSelectedRows()) {
            // The selection of the rows before a search is told before the new one
            Row selected = index < shownRows.size() ? shownRows.get(index) : null;
            for (Row row : shownRows) {
                if (selected != null && row.entry != null && (row == selected || row.isIn(selected))) {
                    entries.add(row.entry);
                }
            }
        }
        return new ArrayList<>(entries);
    }

    private void setAccount() {
        stopEditing();
        if (ConnectionImportAccount.ask(this, importFile, getSelectedEntries())) {
            updateRows();
            updateFilter();
        }
    }

    /**
     * Checks (or unchecks) what is shown.
     */
    private void setAllChecked(boolean checked) {
        stopEditing();
        for (Row row : shownRows) {
            if (row.leaf) {
                row.checked = checked;
            }
        }
        update();
    }

    /**
     * Fills the list of places: the top level, then the existing and the new groups.
     */
    private void fillPlaces(@NotNull String selected) {
        List<String> places = new ArrayList<>();
        places.add(TOP_LEVEL);
        places.addAll(RegisteredServerCommands.sortPaths(getPlacePaths()));
        DefaultComboBoxModel<String> model = new DefaultComboBoxModel<>(places.toArray(new String[0]));
        model.setSelectedItem(selected);
        placeCombo.setModel(model);
    }

    @NotNull
    private List<String> getPlacePaths() {
        List<String> paths = registry == null ? new ArrayList<>() : RegisteredServerCommands.getGroupPaths(registry);
        paths.addAll(newGroupPaths);
        return paths;
    }

    /**
     * New Group: the import creates it, so nothing is left behind by Cancel.
     */
    private void addNewGroup() {
        stopEditing();
        String place = (String) placeCombo.getSelectedItem();
        String path = RegisteredServerCommands.askNewGroup(this, getPlacePaths(), TOP_LEVEL.equals(place) ? null : place, true);
        if (path != null) {
            newGroupPaths.add(path);
            fillPlaces(path);
            update();
            updateFilter();
        }
    }

    //////////////////////////////////////////////////////////
    // Look

    /**
     * The warning icon beside a note that wraps at spaces only (an HTML label broke Korean words), at most as wide as the
     * HTML label was (760 CSS px, which Swing's HTML draws 1.3 times as wide).
     */
    @NotNull
    private static JComponent createNote(@NotNull String text) {
        return WrappingNote.withIcon(UIManager.getIcon("OptionPane.warningIcon"), text, UIScale.scale(988)); //$NON-NLS-1$
    }

    /**
     * Sets the action of the shown conflicts.
     */
    private void applyToAll(@Nullable ConflictAction action) {
        if (action == null) {
            return;
        }
        stopEditing();
        for (Row row : shownRows) {
            if (row.entry != null && actions.containsKey(row.entry.getId())) {
                choices.put(row.entry.getId(), new Choice(row.entry.getConflict(), action));
            }
        }
        update();
    }

    @NotNull
    private static <T> JComboBox<T> createCombo(@NotNull T[] choices, @NotNull Function<T, String> text) {
        JComboBox<T> combo = new JComboBox<>(choices);
        combo.setRenderer(new DefaultListCellRenderer() {
            @Override
            @SuppressWarnings("unchecked")
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                return super.getListCellRendererComponent(list, text.apply((T) value), index, isSelected, cellHasFocus);
            }
        });
        return combo;
    }

    @NotNull
    private static String getFilterText(@NotNull Filter filter) {
        return switch (filter) {
            case ALL -> ConnectionTransferMessages.transfer_import_filter_all;
            case NEW -> ConnectionTransferMessages.transfer_import_filter_new;
            case CHANGED -> ConnectionTransferMessages.transfer_import_filter_changed;
        };
    }

    @NotNull
    private static String getFolderModeText(@NotNull FolderMode mode) {
        return switch (mode) {
            case KEEP -> ConnectionTransferMessages.transfer_import_folders_keep;
            case FROM_CHOSEN -> ConnectionTransferMessages.transfer_import_folders_chosen;
            case NONE -> ConnectionTransferMessages.transfer_import_folders_none;
        };
    }

    @NotNull
    private static String getActionText(@Nullable ConflictAction action) {
        if (action == null) {
            return ConnectionTransferMessages.transfer_import_action_new;
        }
        return switch (action) {
            case SKIP -> ConnectionTransferMessages.transfer_import_action_skip;
            case REPLACE -> ConnectionTransferMessages.transfer_import_action_replace;
            case COPY -> ConnectionTransferMessages.transfer_import_action_copy;
        };
    }

    /**
     * The user name, with the one it replaces before it.
     */
    @NotNull
    private static String getUserText(@NotNull ImportEntry entry) {
        String fileName = CommonUtils.notEmpty(entry.getUserName());
        String accountName = entry.getAccountUserName();
        if (accountName == null || accountName.equals(fileName)) {
            return fileName;
        }
        String text = accountName.isEmpty() ? ConnectionTransferMessages.transfer_import_account_asked : accountName;
        return fileName.isEmpty() ? text : fileName + " → " + text; //$NON-NLS-1$
    }

    private static boolean canReplace(@NotNull ImportEntry entry) {
        return !entry.isExistingConnected() && !entry.isExistingOfPolicy();
    }

    @NotNull
    private static String getConflictText(@NotNull ImportEntry entry) {
        if (entry.isExistingOfPolicy()) {
            return ConnectionTransferMessages.transfer_import_conflict_policy;
        }
        if (entry.getChanges() != null) {
            String text = ConnectionImportChanges.getText(entry.getChanges());
            return entry.isExistingConnected() ? ConnectionTransferMessages.transfer_import_change_connected + " · " + text //$NON-NLS-1$
                : entry.getConflict() == ConflictKind.SAME_NAME ? ConnectionTransferMessages.transfer_import_change_same_name + " · " + text //$NON-NLS-1$
                : text;
        }
        return switch (entry.getConflict()) {
            case NONE -> ConnectionTransferMessages.transfer_import_conflict_none;
            case SAME_ID -> entry.isExistingConnected()
                ? ConnectionTransferMessages.transfer_import_conflict_connected
                : ConnectionTransferMessages.transfer_import_conflict_same_id;
            case SAME_NAME -> entry.isExistingConnected()
                ? ConnectionTransferMessages.transfer_import_conflict_connected
                : ConnectionTransferMessages.transfer_import_conflict_same_name;
        };
    }

    private final class EntriesModel extends AbstractTableModel {
        @Override
        public int getRowCount() {
            return shownRows.size();
        }

        @Override
        public int getColumnCount() {
            return 10;
        }

        @Override
        public String getColumnName(int column) {
            return switch (column) {
                case COLUMN_CHECK -> ""; //$NON-NLS-1$
                case COLUMN_NAME -> ConnectionTransferMessages.transfer_import_column_name;
                case COLUMN_HOST -> ConnectionTransferMessages.transfer_import_column_host;
                case COLUMN_DRIVER -> ConnectionTransferMessages.transfer_import_column_driver;
                case COLUMN_GROUP -> ConnectionTransferMessages.transfer_import_column_group;
                case COLUMN_USER -> ConnectionTransferMessages.transfer_import_column_user;
                case COLUMN_PASSWORD -> ConnectionTransferMessages.transfer_import_column_passwords;
                case COLUMN_FILES -> ConnectionTransferMessages.transfer_import_column_files;
                case COLUMN_CONFLICT -> ConnectionTransferMessages.transfer_import_column_conflict;
                default -> ConnectionTransferMessages.transfer_import_column_action;
            };
        }

        @Override
        public Class<?> getColumnClass(int column) {
            return column == COLUMN_CHECK ? Boolean.class : Object.class;
        }

        @Override
        public boolean isCellEditable(int rowIndex, int column) {
            ImportEntry entry = shownRows.get(rowIndex).entry;
            return column == COLUMN_CHECK || column == COLUMN_ACTION && entry != null && actions.containsKey(entry.getId());
        }

        @Override
        public Object getValueAt(int rowIndex, int column) {
            Row row = shownRows.get(rowIndex);
            if (column == COLUMN_CHECK) {
                return row.checked;
            }
            if (column == COLUMN_NAME) {
                return row;
            }
            ImportEntry entry = row.entry;
            // A server that is not chosen has no place and no action
            if (entry == null || !row.checked && (column == COLUMN_GROUP || column == COLUMN_ACTION)) {
                return ""; //$NON-NLS-1$
            }
            return switch (column) {
                case COLUMN_HOST -> entry.getAddress();
                case COLUMN_DRIVER -> entry.getUnrecognizedType() != null
                    ? NLS.bind(ConnectionTransferMessages.transfer_import_driver_unrecognized, entry.getUnrecognizedType())
                    : entry.isDriverMissing()
                    ? NLS.bind(ConnectionTransferMessages.transfer_import_driver_missing, entry.getDriverName())
                    : entry.getDriverName();
                case COLUMN_GROUP -> getPathText(CommonUtils.notEmpty(entry.getFolderPath()));
                case COLUMN_USER -> getUserText(entry);
                case COLUMN_FILES -> files.getMark(entry.getFiles());
                case COLUMN_PASSWORD -> entry.hasPassword() ? ConnectionTransferMessages.transfer_import_yes : ConnectionTransferMessages.transfer_import_no;
                case COLUMN_CONFLICT -> getConflictText(entry);
                default -> getActionText(actions.get(entry.getId()));
            };
        }

        @Override
        public void setValueAt(Object value, int rowIndex, int column) {
            Row row = shownRows.get(rowIndex);
            if (column == COLUMN_CHECK) {
                // Not the value: a click on a half checked group checks the rest, also when the search hides the unchecked part
                setChecked(row, hasShownUnchecked(row));
                update();
            } else if (column == COLUMN_ACTION && row.entry != null && value instanceof ConflictAction action) {
                choices.put(row.entry.getId(), new Choice(row.entry.getConflict(), action));
                actions.put(row.entry.getId(), action);
                fireTableCellUpdated(rowIndex, column);
            }
        }
    }

    /**
     * What a server runs, under the name (which may be cut off in the table).
     */
    @NotNull
    private static String getRunText(@NotNull ImportEntry entry) {
        List<String> lines = new ArrayList<>();
        lines.add(entry.getName());
        entry.getCommands().forEach((event, command) -> addText(lines, event, command));
        entry.getInitQueries().forEach(query -> addText(lines, LifecycleMessages.sqlite_ext_queries, query));
        return getTip(lines);
    }

    /**
     * The first lines, for a tooltip.
     */
    @NotNull
    static String getTip(@NotNull List<String> lines) {
        if (lines.size() > MAX_TIP_LINES) {
            lines.subList(MAX_TIP_LINES, lines.size()).clear();
            lines.add("…"); //$NON-NLS-1$
        }
        return String.join("\n", lines); //$NON-NLS-1$
    }

    static void addText(@NotNull List<String> lines, @NotNull String title, @NotNull String text) {
        for (String line : (title + ": " + HiddenCharacters.escape(text)).split("\\R")) { //$NON-NLS-1$ //$NON-NLS-2$
            int start = 0;
            while (line.length() - start > MAX_TIP_COLUMNS) {
                int end = GeneralUtils.characterEnd(line, start + MAX_TIP_COLUMNS);
                lines.add(line.substring(start, end));
                start = end;
            }
            lines.add(line.substring(start));
        }
    }

    @NotNull
    private static String getPathText(@NotNull String path) {
        return path.replace("/", " / "); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * The check of a row, half checked for a group of which only a part is checked.
     */
    private final class CheckRenderer implements TableCellRenderer {
        private final TableCellRenderer renderer = table.getDefaultRenderer(Boolean.class);

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
            Component component = renderer.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            if (component instanceof JComponent check) {
                Row item = shownRows.get(row);
                check.putClientProperty(FlatClientProperties.SELECTED_STATE,
                    item.partly ? FlatClientProperties.SELECTED_STATE_INDETERMINATE : null);
            }
            return component;
        }
    }

    /**
     * Name with a warning icon for a server that runs something.
     */
    private static class MarkRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
            super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            setIcon(value instanceof Row item && item.runs() ? NodeIcons.getIcon(DBIcon.STATUS_WARNING) : null);
            return this;
        }
    }

    /**
     * Missing files with a warning icon.
     */
    private static final class FilesRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
            super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            setIcon(value instanceof ConnectionImportFiles.Mark mark && mark.state() == ConnectionImportFiles.Presence.MISSING
                ? NodeIcons.getIcon(DBIcon.STATUS_WARNING) : null);
            return this;
        }
    }

    /**
     * Two icons side by side.
     */
    private record IconPair(@NotNull Icon first, @NotNull Icon second) implements Icon {
        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            first.paintIcon(c, g, x, y + (getIconHeight() - first.getIconHeight()) / 2);
            second.paintIcon(c, g, x + getIconWidth() - second.getIconWidth(), y + (getIconHeight() - second.getIconHeight()) / 2);
        }

        @Override
        public int getIconWidth() {
            return first.getIconWidth() + UIScale.scale(4) + second.getIconWidth();
        }

        @Override
        public int getIconHeight() {
            return Math.max(first.getIconHeight(), second.getIconHeight());
        }
    }

    /**
     * Name with the group or driver icon, indented by depth. When a name and its new one don't fit, the first one is cut off.
     */
    private static final class NameRenderer extends MarkRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
            super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            if (value instanceof Row item) {
                Icon mark = getIcon();
                Icon icon = item.entry == null ? UiIcons.get("folder") //$NON-NLS-1$
                    : NodeIcons.getIcon(item.entry.getDriver() == null ? DBIcon.DATABASE_DEFAULT : item.entry.getDriver().getIcon());
                setIcon(mark == null ? icon : new IconPair(icon, mark));
                setBorder(BorderFactory.createEmptyBorder(0, UIScale.scale(4 + 16 * item.getDepth()), 0, 0));
                if (item.entry != null && !item.entry.getTargetName().equals(item.entry.getName())) {
                    int width = table.getColumnModel().getColumn(column).getWidth() - table.getColumnModel().getColumnMargin()
                        - getInsets().left - getIcon().getIconWidth() - getIconTextGap();
                    setText(getNameText(item.entry, getFontMetrics(getFont()), width));
                }
            }
            return this;
        }

        @NotNull
        private static String getNameText(@NotNull ImportEntry entry, @NotNull FontMetrics metrics, int width) {
            String name = entry.getName();
            String text = name + " → " + entry.getTargetName(); //$NON-NLS-1$
            for (int length = name.length() - 1; length >= 0 && metrics.stringWidth(text) > width; length--) {
                text = name.substring(0, length) + "… → " + entry.getTargetName(); //$NON-NLS-1$
            }
            // The new name does not fit either: its number stays
            String number = entry.getTargetName().substring(name.length());
            for (int length = name.length() - 1; length >= 0 && metrics.stringWidth(text) > width; length--) {
                text = "→ " + name.substring(0, length) + "…" + number; //$NON-NLS-1$ //$NON-NLS-2$
            }
            return text;
        }
    }

    /**
     * A place: in the list as in Move To (indented by depth), alone with its whole path.
     */
    private static final class PlaceRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
            String path = CommonUtils.toString(value);
            boolean topLevel = TOP_LEVEL.equals(path);
            String text = topLevel ? CoreMessages.servers_top_level : index < 0 ? getPathText(path) : RegisteredServerCommands.getGroupName(path);
            super.getListCellRendererComponent(list, text, index, isSelected, cellHasFocus);
            setIcon(topLevel ? null : UiIcons.get("folder")); //$NON-NLS-1$
            if (index >= 0 && !topLevel) {
                int depth = path.split("/").length; //$NON-NLS-1$
                setBorder(BorderFactory.createCompoundBorder(getBorder(), BorderFactory.createEmptyBorder(0, UIScale.scale(16 * depth), 0, 0)));
            }
            return this;
        }
    }

    /**
     * Combo editor of the action column; a connected existing connection or one of the company policy offers no "Replace".
     */
    private final class ActionEditor extends DefaultCellEditor {
        ActionEditor() {
            super(createCombo(ALL_ACTIONS, ConnectionImportDialog::getActionText));
        }

        @Override
        @SuppressWarnings("unchecked")
        public Component getTableCellEditorComponent(JTable table, Object value, boolean isSelected, int row, int column) {
            JComboBox<ConflictAction> combo = (JComboBox<ConflictAction>) getComponent();
            ImportEntry entry = shownRows.get(row).entry;
            if (entry != null) {
                combo.setModel(new DefaultComboBoxModel<>(canReplace(entry) ? ALL_ACTIONS : KEPT_ACTIONS));
                combo.setSelectedItem(actions.getOrDefault(entry.getId(), ConflictAction.SKIP));
            }
            return combo;
        }
    }
}
