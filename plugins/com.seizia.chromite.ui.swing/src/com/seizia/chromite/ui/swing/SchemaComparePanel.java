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
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.navigator.DBNDataSource;
import com.seizia.chromite.model.navigator.DBNNode;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.model.struct.DBSWrapper;
import com.seizia.chromite.model.struct.DBStructUtils;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.model.struct.rdb.DBSSchema;
import com.seizia.chromite.model.struct.rdb.DBSTable;
import com.seizia.chromite.model.struct.rdb.DBSView;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.tools.compare.schema.SchemaCompareItem;
import com.seizia.chromite.tools.compare.schema.SchemaCompareResult;
import com.seizia.chromite.tools.compare.schema.SchemaComparer;
import com.seizia.chromite.tools.compare.schema.SchemaScriptGenerator;
import com.seizia.chromite.ui.swing.internal.CompareMessages;
import com.seizia.chromite.utils.GeneralUtils;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreeCellRenderer;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/**
 * Schema Compare 문서 탭: 두 스키마(또는 데이터베이스)를 비교하고, 고른 차이를 대상에 반영하는 스크립트를 쿼리 창에 연다.
 *
 * 설계:
 * <ul>
 *     <li>CE에는 스키마 비교가 없다(SWT {@code cmp.simple.ui}의 "Simple compare"는 객체 속성 보고서일 뿐 스크립트가 없음).
 *     비교와 스크립트는 모델 번들 {@code cmp.simple}의 {@link SchemaComparer}, {@link SchemaScriptGenerator}가 하고(UI 없음),
 *     이 화면은 고르기·결과·DDL 보기만 한다. 배치는 SSMS·DataGrip의 비교 창처럼 위에 원본·대상, 가운데 차이 트리, 아래 두 DDL이다.</li>
 *     <li>고르기({@link CompareSidePicker}): 처음 값은 Object Explorer에서 고른 노드의 연결·데이터베이스·스키마, 없으면 연결의 기본값이다.</li>
 *     <li>결과 트리: 원본에만, 대상에만, 다름 세 묶음. 확인란을 누르거나 Space로 스크립트에 넣을 항목을 고른다. 대상에만 있는 항목(DROP)은
 *     처음에 꺼져 있다({@link SchemaCompareItem}). 항목을 고르면 그 객체(열·키는 그 테이블)의 원본·대상 DDL을 나란히 보이고 다른 줄을
 *     칠한다(텍스트 비교와 함께 쓰는 {@link TextDiffView}, 줄 앞뒤 공백 무시). 같은 종류 DB면 원본 DDL의 스키마 이름을 대상 이름으로 바꿔 보인다(비교와 같은 기준).</li>
 *     <li>안전: 스크립트는 대상 연결의 새 쿼리 창에 열기만 하고 실행하지 않는다({@code openPlacedScript}).
 *     쿼리 창의 실행 확인·트랜잭션 규칙이 그대로 적용된다. 스크립트 글은 Modify와 같은 {@link SourceScripts#generateContainerScript}가
 *     구분자(SQL Server {@code GO}, MySQL {@code DELIMITER})와 SQL Server {@code USE} 배치를 정한다. 쿼리 창은 개체에서 연 창과 같이
 *     대상 DB/스키마에서 열리고, 글이 대상으로 옮겨 가므로({@code USE}) 창의 실행도 늘 그곳에서 돈다: 주 세션을 함께 쓰는 SQL Server·MySQL/MariaDB·Oracle
 *     창은 그곳으로 연 자기 세션에서 돈다(어느 세션도 옮기지 않음, {@code SqlEditorPanel.setScriptPlace}).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성 (docs/chromite/schema-compare.md)
 * - 2026-11-12 DDL 나란히 보기를 텍스트 비교와 함께 쓰는 {@link TextDiffView}로 옮김: 줄 비교는 LCS 대신 모델의 Myers {@code Diff}(EDT 밖),
 *   좌우 맞춤 빈 행·바뀐 낱말 표시·스크롤 맞춤이 더해짐, 색과 줄 앞뒤 공백 무시는 그대로 (docs/chromite/text-compare.md)
 * - 2026-11-22 {@code showError}의 취소 검사를 지움: 오류 창이 사용자의 취소를 스스로 건너뜀(앱 변경 #168,
 *   docs/chromite/cancel-busy-connection.md "취소는 오류가 아님")
 * - 2026-11-28 스크립트를 만들기 전에 대상 연결 주 세션의 열린 트랜잭션을 물음({@code SourceScripts.confirmBindDefaultContext},
 *   다른 DB로 옮길 때만) (docs/chromite/swing-sql-editor-session-ui.md "주 세션을 다른 DB로 옮기기 전 트랜잭션 질문")
 * - 2026-11-29 위 질문과 주 세션 옮기기를 지움: 스크립트 창이 대상 DB/스키마에서 열린다
 *   (docs/chromite/swing-sql-editor-session-ui.md "주 세션을 옮기던 명령: 개체의 DB/스키마에서 여는 창")
 * - 2026-11-30 스크립트 창을 {@code openPlacedScript}로 엶: 주 세션을 함께 쓰는 창에서 글의 {@code USE}가 그 세션을 대상 DB로 옮기던 것을
 *   그 창의 자기 세션에서 돌게 함(앱 변경 #197, docs/chromite/swing-sql-editor-session-ui.md "개체의 곳으로 옮겨 가는 글: 주 세션을 함께 쓰는 창")
 * - 2026-12-06 UNIQUE 제약 조건 항목과 자동 생성 차이의 이름·아이콘 (docs/chromite/schema-compare.md "자동 생성과 UNIQUE")
 * - 2026-12-20 설명 차이: 값을 따옴표 안에 한 줄로(줄바꿈은 공백, 긴 설명은 잘라) 보임. 자식이 있는 항목의 자기 차이(테이블의 설명)도
 *   확인란이 고르는 것에 넣음({@link #isFullySelected}) (작업 607, docs/chromite/schema-compare.md "설명")
 * - 2026-12-21 차이 값의 긴 글을 두 반쪽 문자(UTF-16 서로게이트 쌍) 사이에서 자르지 않음(결함 656, docs/chromite/swing-frontend.md "화면 글을 자르는 곳의 두 반쪽 문자")
 * - 2026-12-27 고르기를 데이터 비교와 함께 쓰는 {@link CompareSidePicker}로 옮김 (작업 833, docs/chromite/data-compare.md)
 * - 2026-12-27 시스템 스키마에서 열면 목록의 첫 스키마가 원본이 되던 것을 고침: 연 스키마가 원본이고, 찾지 못하면 비워 두고 상태 줄이 알림
 *   (작업 875, docs/chromite/schema-compare.md "화면")
 * - 2026-12-27 좁은 창에서 고르는 칸을 두 줄로, 단추를 그 아래로 옮김: 창 밖으로 잘려 비교를 누를 수 없었다
 *   (작업 874, docs/chromite/schema-compare.md "화면")
 * - 2026-12-27 데이터베이스도 스키마도 없는 연결(SQLite)에서 열면 원본이 비어 있던 것을 고침: 연결 노드의 개체는 데이터 소스가 아니라
 *   연결 정보인데 데이터 소스인지 물었다 (작업 833, docs/chromite/schema-compare.md "화면")
 * - 2026-12-28 생성 식, CHECK, 테이블 옵션 차이의 이름 (작업 960, docs/chromite/schema-compare.md "SQLite에서 알리기만 하는 차이")
 * - 2026-12-28 인덱스 조건 차이의 이름 (작업 1029, docs/chromite/schema-compare.md "인덱스의 조건")
 * - 2026-12-28 필터나 "테이블과 뷰만 표시" 때문에 비교하지 않은 것을 상태 줄에 알림 (작업 1073, docs/chromite/schema-compare.md
 *   "읽지 못한 것과 없는 것")
 * - 2026-12-28 MySQL과 MariaDB 열의 ON UPDATE 차이의 이름 (작업 1140, docs/chromite/schema-compare.md "MySQL과 MariaDB의 ON UPDATE")
 * - 2026-12-29 MySQL과 MariaDB 열의 INVISIBLE 차이의 이름 (작업 1145, docs/chromite/schema-compare.md "MySQL과 MariaDB의 INVISIBLE 열")
 * - 2026-12-29 읽지 못한 열·키·인덱스가 있는 테이블을 알림 (작업 1083, docs/chromite/unread-table-parts.md)
 * - 2026-12-29 SQL Server 열의 성질 차이의 이름 (작업 1076, docs/chromite/schema-compare.md "SQL Server 열의 성질")
 * - 2026-12-29 CHECK 항목의 이름과 아이콘 (작업 1154, docs/chromite/schema-compare.md "CHECK 제약 조건")
 * - 2026-12-30 CHECK를 비교하지 않은 제품을 요약 아래 한 줄로 알림 (작업 1291, 같은 절)
 * - 2027-01-02 행 보안과 정책 항목의 이름과 아이콘 (작업 1399, docs/chromite/schema-compare.md "PostgreSQL의 행 보안")
 * - 2027-01-02 보안 정책을 비교하지 못한 쪽을 상태 줄 아래에 알림 (작업 1400, 같은 문서 "SQL Server와 Oracle의 보안 정책")
 */
final class SchemaComparePanel extends JPanel implements ToolDocument {

    private static final Log log = Log.getLog(SchemaComparePanel.class);
    /**
     * The characters of a free-text difference value (a description) the tree shows.
     */
    private static final int MAX_TEXT_VALUE = 80;
    /**
     * Narrower, the names in three combo boxes and the buttons beside each other can't be read any more.
     */
    private static final int MIN_WIDE_FORM = 800;

    private static int documentCounter;

    private final ObjectExplorerPanel.QueryWindows host;
    private final CompareSidePicker sourcePicker = new CompareSidePicker(false, this::clearResult, this::showError);
    private final CompareSidePicker targetPicker = new CompareSidePicker(false, this::clearResult, this::showError);
    private final JButton generateButton = new JButton(CompareMessages.compare_generate);
    private final JLabel statusLabel = new JLabel(CompareMessages.compare_hint);
    // A line of its own: the end of a long summary is cut off
    private final JLabel notComparedLabel = new JLabel();
    private final DefaultMutableTreeNode treeRoot = new DefaultMutableTreeNode();
    private final DefaultTreeModel treeModel = new DefaultTreeModel(treeRoot);
    private final JTree tree = new JTree(treeModel);
    private final ItemRenderer itemRenderer = new ItemRenderer();
    private final TextDiffView ddlView = new TextDiffView();
    @Nullable
    private SchemaCompareResult result;
    @Nullable
    private AbstractJob ddlJob;
    private int ddlSerial;

    /**
     * Opens a new Schema Compare tab (each command opens its own, so two compares can stay side by side).
     *
     * @param selectedNode node selected in Object Explorer: its connection, database and schema are the first source
     */
    static void open(@NotNull ObjectExplorerPanel.QueryWindows host, @Nullable DBNNode selectedNode) {
        DBSObjectContainer initial = findContainer(selectedNode);
        host.openToolDocument("schemaCompare#" + (++documentCounter), () -> new SchemaComparePanel(host, initial)); //$NON-NLS-1$
    }

    private SchemaComparePanel(@NotNull ObjectExplorerPanel.QueryWindows host, @Nullable DBSObjectContainer initial) {
        super(new BorderLayout());
        this.host = host;

        JButton swapButton = new JButton(CompareMessages.compare_swap);
        swapButton.setToolTipText(CompareMessages.compare_swap_tip);
        swapButton.addActionListener(e -> swap());
        JButton compareButton = new JButton(CompareMessages.compare_button);
        compareButton.addActionListener(e -> compare());

        JPanel form = new JPanel(new GridBagLayout());
        form.setOpaque(false);
        form.setBorder(BorderFactory.createEmptyBorder(UIScale.scale(10), UIScale.scale(12), UIScale.scale(6), UIScale.scale(12)));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        buttons.setOpaque(false);
        buttons.add(compareButton);
        buttons.add(Box.createHorizontalStrut(UIScale.scale(6)));
        buttons.add(swapButton);
        CompareSidePicker.foldWhenNarrow(this, MIN_WIDE_FORM, folded -> fillForm(form, buttons, folded));

        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.setCellRenderer(itemRenderer);
        // The renderer's tool tip says what checking a DROP item does
        ToolTipManager.sharedInstance().registerComponent(tree);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                TreePath path = tree.getPathForLocation(e.getX(), e.getY());
                Rectangle bounds = path == null ? null : tree.getPathBounds(path);
                if (bounds != null && SwingUtilities.isLeftMouseButton(e) && e.getX() < bounds.x + itemRenderer.getCheckWidth()) {
                    toggle((DefaultMutableTreeNode) path.getLastPathComponent());
                }
            }
        });
        tree.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0), "chromite.toggle"); //$NON-NLS-1$
        tree.getActionMap().put("chromite.toggle", new AbstractAction() { //$NON-NLS-1$
            @Override
            public void actionPerformed(ActionEvent e) {
                TreePath path = tree.getSelectionPath();
                if (path != null) {
                    toggle((DefaultMutableTreeNode) path.getLastPathComponent());
                }
            }
        });
        tree.addTreeSelectionListener(e -> showDdl());
        JScrollPane treeScroll = new JScrollPane(tree);
        treeScroll.setBorder(BorderFactory.createEmptyBorder());
        // The split gives the rest to the DDL views; without this the expanded tree's height would take it all
        treeScroll.setPreferredSize(new Dimension(UIScale.scale(600), UIScale.scale(260)));

        JSplitPane mainSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, treeScroll, ddlView);
        mainSplit.setResizeWeight(0.45);
        mainSplit.setBorder(BorderFactory.createEmptyBorder());

        generateButton.setToolTipText(CompareMessages.compare_generate_tip);
        generateButton.setEnabled(false);
        generateButton.addActionListener(e -> generateScript());
        statusLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Label.disabledForeground"); //$NON-NLS-1$
        JPanel statusBar = new JPanel(new BorderLayout(UIScale.scale(8), 0));
        statusBar.setBorder(BorderFactory.createEmptyBorder(UIScale.scale(4), UIScale.scale(12), UIScale.scale(6), UIScale.scale(12)));
        notComparedLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Label.disabledForeground"); //$NON-NLS-1$
        notComparedLabel.setVisible(false);
        JPanel statusLines = new JPanel(new BorderLayout());
        statusLines.add(statusLabel, BorderLayout.CENTER);
        statusLines.add(notComparedLabel, BorderLayout.SOUTH);
        statusBar.add(statusLines, BorderLayout.CENTER);
        statusBar.add(generateButton, BorderLayout.EAST);

        add(form, BorderLayout.NORTH);
        add(mainSplit, BorderLayout.CENTER);
        add(statusBar, BorderLayout.SOUTH);

        if (initial != null) {
            SwingUtilities.invokeLater(() -> sourcePicker.select(initial, null));
        }
    }

    private void fillForm(@NotNull JPanel form, @NotNull JPanel buttons, boolean folded) {
        form.removeAll();
        sourcePicker.addRow(form, 0, CompareMessages.compare_label_source, folded);
        targetPicker.addRow(form, 2, CompareMessages.compare_label_target, folded);
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.gridx = folded ? 1 : 7;
        constraints.gridy = folded ? 4 : 0;
        constraints.gridwidth = GridBagConstraints.REMAINDER;
        constraints.gridheight = folded ? 1 : 3;
        constraints.anchor = GridBagConstraints.WEST;
        constraints.insets = folded ? new Insets(UIScale.scale(4), 0, 0, 0) : new Insets(0, UIScale.scale(12), 0, 0);
        form.add(buttons, constraints);
        form.revalidate();
        form.repaint();
    }

    /**
     * The database or schema of the node or of its nearest ancestor that is one, else its connection when that is open.
     */
    @Nullable
    static DBSObjectContainer findContainer(@Nullable DBNNode node) {
        for (DBNNode current = node; current != null; current = current.getParentNode()) {
            if (current instanceof DBSWrapper wrapper && (wrapper.getObject() instanceof DBSSchema || wrapper.getObject() instanceof DBSCatalog)) {
                return (DBSObjectContainer) wrapper.getObject();
            }
            if (current instanceof DBNDataSource connection
                && connection.getDataSource() instanceof DBSObjectContainer container) {
                return container;
            }
        }
        return null;
    }

    private void swap() {
        DBSObjectContainer source = sourcePicker.getContainer();
        DBSObjectContainer target = targetPicker.getContainer();
        if (target != null) {
            sourcePicker.select(target, null);
        }
        if (source != null) {
            targetPicker.select(source, null);
        }
    }

    //////////////////////////////////////////////////////////
    // Compare

    private void clearResult() {
        result = null;
        treeRoot.removeAllChildren();
        treeModel.reload();
        generateButton.setEnabled(false);
        notComparedLabel.setVisible(false);
        setHint(CompareMessages.compare_hint);
        showTexts(null, null, null, null);
    }

    // What was asked for and not found comes first
    private void setHint(@NotNull String hint) {
        String missing = sourcePicker.getMissing() != null ? sourcePicker.getMissing() : targetPicker.getMissing();
        statusLabel.setText(missing != null ? missing : hint);
        statusLabel.setIcon(missing != null ? UiIcons.get("warning") : null); //$NON-NLS-1$
    }

    private void compare() {
        DBSObjectContainer source = sourcePicker.getContainer();
        DBSObjectContainer target = targetPicker.getContainer();
        if (source == null || target == null) {
            setHint(CompareMessages.compare_choose_both);
            return;
        }
        if (source == target) {
            statusLabel.setText(CompareMessages.compare_same);
            return;
        }
        clearResult();
        SchemaCompareResult compared;
        try {
            compared = ProgressDialog.runTask(CompareMessages.compare_progress_compare, monitor -> SchemaComparer.compare(monitor, source, target));
        } catch (DBException e) {
            showError(CompareMessages.compare_failed, e);
            return;
        }
        showResult(compared);
    }

    private void showResult(@NotNull SchemaCompareResult compared) {
        result = compared;
        treeRoot.removeAllChildren();
        List<DefaultMutableTreeNode> expand = new ArrayList<>();
        for (SchemaCompareItem.Status status : List.of(SchemaCompareItem.Status.ONLY_IN_SOURCE, SchemaCompareItem.Status.ONLY_IN_TARGET,
            SchemaCompareItem.Status.DIFFERENT)) {
            List<SchemaCompareItem> items = compared.getItems().stream().filter(i -> i.getStatus() == status).toList();
            if (items.isEmpty()) {
                continue;
            }
            DefaultMutableTreeNode group = new DefaultMutableTreeNode(new Group(status, items));
            treeRoot.add(group);
            expand.add(group);
            for (SchemaCompareItem item : items) {
                DefaultMutableTreeNode itemNode = new DefaultMutableTreeNode(item);
                group.add(itemNode);
                for (SchemaCompareItem child : item.getChildren()) {
                    itemNode.add(new DefaultMutableTreeNode(child));
                }
                if (!item.getChildren().isEmpty()) {
                    expand.add(itemNode);
                }
            }
        }
        treeModel.reload();
        for (DefaultMutableTreeNode node : expand) {
            tree.expandPath(new TreePath(node.getPath()));
        }
        int differences = compared.getItems().size();
        String summary = differences == 0 ? CompareMessages.compare_no_differences
            : NLS.bind(CompareMessages.compare_summary, differences, compared.getIdenticalCount());
        if (compared.getNotComparedCount() > 0) {
            summary = NLS.bind(CompareMessages.compare_summary_not_compared, summary, compared.getNotComparedCount());
        }
        SchemaCompareResult.LeftOut leftOut = compared.getLeftOut();
        if (leftOut.filtered() > 0) {
            summary = NLS.bind(CompareMessages.compare_summary_filtered,
                new Object[]{summary, leftOut.filtered(), getSideName(leftOut.filteredBySource(), leftOut.filteredByTarget())});
        }
        if (leftOut.onlyTablesSource() || leftOut.onlyTablesTarget()) {
            summary = NLS.bind(CompareMessages.compare_summary_only_tables, summary,
                getSideName(leftOut.onlyTablesSource(), leftOut.onlyTablesTarget()));
        }
        statusLabel.setText(summary);
        List<String> notCompared = new ArrayList<>();
        if (!leftOut.productsWithoutChecks().isEmpty()) {
            notCompared.add(NLS.bind(CompareMessages.compare_checks_not_compared, String.join(", ", leftOut.productsWithoutChecks()))); //$NON-NLS-1$
        }
        if (leftOut.policiesUnreadSource() || leftOut.policiesUnreadTarget()) {
            notCompared.add(NLS.bind(CompareMessages.compare_policies_not_compared,
                getSideName(leftOut.policiesUnreadSource(), leftOut.policiesUnreadTarget())));
        }
        notComparedLabel.setText(String.join("; ", notCompared)); //$NON-NLS-1$
        notComparedLabel.setVisible(!notCompared.isEmpty());
        generateButton.setEnabled(differences > 0);
        if (treeRoot.getChildCount() > 0) {
            tree.setSelectionRow(0);
        }
    }

    @NotNull
    private static String getSideName(boolean source, boolean target) {
        return source && target ? CompareMessages.compare_side_both
            : source ? CompareMessages.compare_side_source : CompareMessages.compare_side_target;
    }

    /**
     * A status group of the result tree.
     */
    private record Group(@NotNull SchemaCompareItem.Status status, @NotNull List<SchemaCompareItem> items) {
        @NotNull
        String getText() {
            return NLS.bind(switch (status) {
                case ONLY_IN_SOURCE -> CompareMessages.compare_group_only_source;
                case ONLY_IN_TARGET -> CompareMessages.compare_group_only_target;
                case DIFFERENT -> CompareMessages.compare_group_different;
            }, items.size());
        }

        boolean isSelected() {
            return items.stream().anyMatch(SchemaCompareItem::isSelected);
        }
    }

    /**
     * Checks or unchecks an item (with its children) or a whole group: everything when something was unchecked.
     */
    private void toggle(@NotNull DefaultMutableTreeNode node) {
        Object value = node.getUserObject();
        if (value instanceof SchemaCompareItem item) {
            item.setSelected(!isFullySelected(item));
        } else if (value instanceof Group group) {
            boolean select = !group.items().stream().allMatch(SchemaComparePanel::isFullySelected);
            group.items().forEach(item -> item.setSelected(select));
        } else {
            return;
        }
        tree.repaint();
    }

    /**
     * The check of the item's row. A view with a difference of its own shows that one: it is replaced only with it, not when just its
     * security policies are checked.
     */
    private static boolean isChecked(@NotNull SchemaCompareItem item) {
        return item.getKind() == SchemaCompareItem.Kind.VIEW && !item.getDifferences().isEmpty() ? item.isOwnSelected() : item.isSelected();
    }

    /**
     * Whether the item, its own differences (a table's description) and all its children are checked.
     */
    private static boolean isFullySelected(@NotNull SchemaCompareItem item) {
        if (item.getChildren().isEmpty()) {
            return item.isSelected();
        }
        return (item.getDifferences().isEmpty() || item.isOwnSelected())
            && item.getChildren().stream().allMatch(SchemaComparePanel::isFullySelected);
    }

    //////////////////////////////////////////////////////////
    // DDL views

    private void showDdl() {
        TreePath path = tree.getSelectionPath();
        SchemaCompareResult compared = result;
        if (path == null || compared == null || !(((DefaultMutableTreeNode) path.getLastPathComponent()).getUserObject() instanceof SchemaCompareItem item)) {
            return;
        }
        // A column, key or trigger shows its table. A policy shows itself: the text of the table doesn't have it
        SchemaCompareItem shown = item.getParent() != null && item.getKind() != SchemaCompareItem.Kind.POLICY ? item.getParent() : item;
        DBSObject source = shown.getSource();
        DBSObject target = shown.getTarget();
        int serial = ++ddlSerial;
        if (ddlJob != null) {
            ddlJob.cancel();
        }
        ddlView.setHeader(true, CompareMessages.compare_ddl_loading);
        ddlView.setHeader(false, CompareMessages.compare_ddl_loading);
        ddlJob = new AbstractJob("Read schema compare DDL") { //$NON-NLS-1$
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                String sourceDdl = null;
                String targetDdl = null;
                try {
                    sourceDdl = source == null ? null : readDdl(monitor, source);
                    if (sourceDdl != null && compared.isSameDialect()) {
                        sourceDdl = compared.getNameMapper().remap(sourceDdl);
                    }
                    targetDdl = target == null ? null : readDdl(monitor, target);
                } catch (Throwable e) {
                    log.debug("Can't read the DDL of " + shown.getName(), e); //$NON-NLS-1$
                    String message = "-- " + ErrorText.describeLine(e); //$NON-NLS-1$
                    sourceDdl = sourceDdl == null && source != null ? message : sourceDdl;
                    targetDdl = targetDdl == null && target != null ? message : targetDdl;
                }
                String finalSource = sourceDdl;
                String finalTarget = targetDdl;
                SwingUtilities.invokeLater(() -> {
                    if (serial == ddlSerial && compared == result) {
                        showTexts(compared, source, finalSource, finalTarget);
                    }
                });
                return Status.OK_STATUS;
            }
        };
        ddlJob.schedule();
    }

    @Nullable
    private static String readDdl(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject object) throws DBException {
        if (object instanceof DBSEntity entity && !(object instanceof DBSView) && !(object instanceof DBSTable table && table.isView())) {
            return DBStructUtils.getTableDDL(monitor, entity, new HashMap<>(), false).strip();
        }
        return SchemaComparer.readDefinition(monitor, object);
    }

    private void showTexts(@Nullable SchemaCompareResult compared, @Nullable DBSObject source, @Nullable String sourceDdl, @Nullable String targetDdl) {
        if (compared == null) {
            ddlView.setHeader(true, " "); //$NON-NLS-1$
            ddlView.setHeader(false, " "); //$NON-NLS-1$
            ddlView.compare(null, null, null, null, CompareMessages.compare_ddl_absent, TextDiff.Options.SCHEMA, null);
            return;
        }
        String sourceName = describe(compared.getSource());
        ddlView.setHeader(true, NLS.bind(compared.isSameDialect() && source != null ? CompareMessages.compare_ddl_source_mapped
            : CompareMessages.compare_ddl_source, sourceName));
        ddlView.setHeader(false, NLS.bind(CompareMessages.compare_ddl_target, describe(compared.getTarget())));
        // Lines compared without their surrounding spaces, as before the view was shared (TextDiff.Options.SCHEMA)
        ddlView.compare(sourceDdl, targetDdl, getContainer(compared.getSource()), getContainer(compared.getTarget()),
            CompareMessages.compare_ddl_absent, TextDiff.Options.SCHEMA, null);
    }

    @Nullable
    private static DBPDataSourceContainer getContainer(@NotNull DBSObjectContainer container) {
        DBPDataSource dataSource = container.getDataSource();
        return dataSource == null ? null : dataSource.getContainer();
    }

    @NotNull
    private static String describe(@NotNull DBSObjectContainer container) {
        DBPDataSource dataSource = container.getDataSource();
        return (dataSource == null ? "" : dataSource.getContainer().getName() + " / ") //$NON-NLS-1$ //$NON-NLS-2$
            + DBUtils.getObjectFullName(container, DBPEvaluationContext.UI);
    }

    //////////////////////////////////////////////////////////
    // Script

    private void generateScript() {
        SchemaCompareResult compared = result;
        if (compared == null) {
            return;
        }
        if (compared.getItems().stream().noneMatch(SchemaCompareItem::isSelected)) {
            statusLabel.setText(CompareMessages.compare_nothing_checked);
            return;
        }
        String script;
        try {
            script = ProgressDialog.runTask(CompareMessages.compare_progress_script, monitor -> {
                List<DBEPersistAction> actions = new ArrayList<>(SchemaScriptGenerator.createHeader(compared));
                actions.addAll(SchemaScriptGenerator.generate(monitor, compared));
                return SourceScripts.generateContainerScript(compared.getTarget(), actions);
            });
        } catch (DBException e) {
            showError(CompareMessages.compare_script_failed, e);
            return;
        }
        DBPDataSource dataSource = Objects.requireNonNull(compared.getTarget().getDataSource());
        // Never run here: the user reviews the script in the query window (opened in the target database/schema) and runs it there
        host.openPlacedScript(dataSource.getContainer(), compared.getTarget(), script);
    }

    private void showError(@NotNull String message, @NotNull DBException e) {
        // The user's own cancel shows nothing: showError leaves it out (ErrorText.isUserCancel)
        DBWorkbench.getPlatformUI().showError(CompareMessages.compare_title, message, e);
    }

    //////////////////////////////////////////////////////////
    // ToolDocument

    @NotNull
    @Override
    public String getTitle() {
        return CompareMessages.compare_title;
    }

    @NotNull
    @Override
    public String getToolTip() {
        return CompareMessages.compare_tooltip;
    }

    @NotNull
    @Override
    public Icon getIcon() {
        return UiIcons.get("schema"); //$NON-NLS-1$
    }

    @Override
    public void dispose() {
        ddlSerial++;
        if (ddlJob != null) {
            ddlJob.cancel();
        }
        ddlView.dispose();
    }

    //////////////////////////////////////////////////////////
    // Tree rendering

    /**
     * A check box and the item's icon and text: kind, name and what differs.
     */
    private static final class ItemRenderer extends JPanel implements TreeCellRenderer {
        private final JCheckBox check = new JCheckBox();
        private final DefaultTreeCellRenderer label = new DefaultTreeCellRenderer();

        ItemRenderer() {
            super(new BorderLayout(0, 0));
            setOpaque(false);
            check.setOpaque(false);
            add(check, BorderLayout.WEST);
            add(label, BorderLayout.CENTER);
        }

        int getCheckWidth() {
            return check.getPreferredSize().width;
        }

        @Override
        public Component getTreeCellRendererComponent(JTree tree, Object value, boolean selected, boolean expanded, boolean leaf, int row, boolean hasFocus) {
            label.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, false);
            Object userObject = value instanceof DefaultMutableTreeNode node ? node.getUserObject() : null;
            setToolTipText(null);
            if (userObject instanceof SchemaCompareItem item) {
                check.setSelected(isChecked(item));
                label.setIcon(UiIcons.get(getIconId(item.getKind())));
                label.setText(getItemText(item));
                if (item.getStatus() == SchemaCompareItem.Status.ONLY_IN_TARGET) {
                    setToolTipText(CompareMessages.compare_drop_tip);
                }
            } else if (userObject instanceof Group group) {
                check.setSelected(group.isSelected());
                label.setIcon(null);
                label.setText(group.getText());
            } else {
                check.setSelected(false);
                label.setText(""); //$NON-NLS-1$
            }
            return this;
        }
    }

    @NotNull
    private static String getIconId(@NotNull SchemaCompareItem.Kind kind) {
        return switch (kind) {
            case TABLE -> "table"; //$NON-NLS-1$
            case VIEW -> "view"; //$NON-NLS-1$
            case ROUTINE -> "procedure"; //$NON-NLS-1$
            case SEQUENCE -> "sequence"; //$NON-NLS-1$
            case COLUMN -> "column"; //$NON-NLS-1$
            case PRIMARY_KEY -> "primary-key"; //$NON-NLS-1$
            case UNIQUE_KEY -> "unique"; //$NON-NLS-1$
            case FOREIGN_KEY -> "foreign-key"; //$NON-NLS-1$
            case CHECK -> "check"; //$NON-NLS-1$
            case INDEX -> "index"; //$NON-NLS-1$
            case TRIGGER -> "trigger"; //$NON-NLS-1$
            case ROW_SECURITY, POLICY -> "role"; //$NON-NLS-1$
        };
    }

    @NotNull
    private static String getKindLabel(@NotNull SchemaCompareItem.Kind kind) {
        return switch (kind) {
            case TABLE -> CompareMessages.compare_kind_table;
            case VIEW -> CompareMessages.compare_kind_view;
            case ROUTINE -> CompareMessages.compare_kind_routine;
            case SEQUENCE -> CompareMessages.compare_kind_sequence;
            case COLUMN -> CompareMessages.compare_kind_column;
            case PRIMARY_KEY -> CompareMessages.compare_kind_primary_key;
            case UNIQUE_KEY -> CompareMessages.compare_kind_unique_key;
            case FOREIGN_KEY -> CompareMessages.compare_kind_foreign_key;
            case CHECK -> CompareMessages.compare_kind_check;
            case INDEX -> CompareMessages.compare_kind_index;
            case TRIGGER -> CompareMessages.compare_kind_trigger;
            case ROW_SECURITY -> CompareMessages.compare_kind_row_security;
            case POLICY -> CompareMessages.compare_kind_policy;
        };
    }

    @NotNull
    private static String getPropertyLabel(@NotNull SchemaCompareItem.Property property) {
        return switch (property) {
            case TYPE -> CompareMessages.compare_property_type;
            case COLLATION -> CompareMessages.compare_property_collation;
            case NULLABLE -> CompareMessages.compare_property_nullable;
            case DEFAULT -> CompareMessages.compare_property_default;
            case ON_UPDATE -> CompareMessages.compare_property_update_rule;
            case VISIBILITY -> CompareMessages.compare_property_visibility;
            case AUTO_GENERATED -> CompareMessages.compare_property_auto_generated;
            case ATTRIBUTES -> CompareMessages.compare_property_attributes;
            case EXPRESSION -> CompareMessages.compare_property_expression;
            case CHECK -> CompareMessages.compare_property_check;
            case CONDITION -> CompareMessages.compare_property_condition;
            case OPTIONS -> CompareMessages.compare_property_options;
            case COLUMNS -> CompareMessages.compare_property_columns;
            case UNIQUE -> CompareMessages.compare_property_unique;
            case REFERENCE -> CompareMessages.compare_property_reference;
            case DELETE_RULE -> CompareMessages.compare_property_delete_rule;
            case UPDATE_RULE -> CompareMessages.compare_property_update_rule;
            case DEFINITION -> CompareMessages.compare_property_definition;
            case INCREMENT -> CompareMessages.compare_property_increment;
            case MIN_VALUE -> CompareMessages.compare_property_min_value;
            case MAX_VALUE -> CompareMessages.compare_property_max_value;
            case DESCRIPTION -> CompareMessages.compare_property_description;
            case UNREAD -> CompareMessages.compare_property_unread;
        };
    }

    /**
     * "Column email — Type: source varchar(200), target varchar(100)"; a child whose status is not its group's says it.
     */
    @NotNull
    static String getItemText(@NotNull SchemaCompareItem item) {
        StringBuilder text = new StringBuilder(getKindLabel(item.getKind())).append(' ').append(item.getName());
        List<String> details = new ArrayList<>();
        if (item.getParent() != null && item.getStatus() == SchemaCompareItem.Status.ONLY_IN_SOURCE) {
            details.add(CompareMessages.compare_only_source);
        } else if (item.getParent() != null && item.getStatus() == SchemaCompareItem.Status.ONLY_IN_TARGET) {
            details.add(CompareMessages.compare_only_target);
        }
        for (SchemaCompareItem.Difference difference : item.getDifferences()) {
            if (difference.sourceValue() == null && difference.targetValue() == null) {
                details.add(getPropertyLabel(difference.property()));
            } else {
                boolean freeText = difference.property() == SchemaCompareItem.Property.DESCRIPTION;
                details.add(NLS.bind(CompareMessages.compare_difference, new Object[]{getPropertyLabel(difference.property()),
                    valueText(difference.sourceValue(), freeText), valueText(difference.targetValue(), freeText)}));
            }
        }
        if (!details.isEmpty()) {
            text.append(" — ").append(String.join("; ", details)); //$NON-NLS-1$ //$NON-NLS-2$
        }
        return text.toString();
    }

    /**
     * A value of a difference; free text (a description) in quotes on one line and cut to {@link #MAX_TEXT_VALUE}
     * characters, so the tree row stays one line and an added space shows.
     */
    @NotNull
    private static String valueText(@Nullable String value, boolean freeText) {
        if (CommonUtils.isEmpty(value)) {
            return CompareMessages.compare_empty_value;
        }
        if (!freeText) {
            return value;
        }
        String line = value.replaceAll("\\R", " "); //$NON-NLS-1$ //$NON-NLS-2$
        if (line.length() > MAX_TEXT_VALUE) {
            line = line.substring(0, GeneralUtils.characterEnd(line, MAX_TEXT_VALUE)) + "\u2026"; //$NON-NLS-1$
        }
        return "\"" + line + "\""; //$NON-NLS-1$ //$NON-NLS-2$
    }
}
