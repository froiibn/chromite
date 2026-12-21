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
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import com.seizia.chromite.utils.GeneralUtils;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import javax.swing.*;
import javax.swing.event.CaretListener;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.TreeExpansionEvent;
import javax.swing.event.TreeExpansionListener;
import javax.swing.text.BadLocationException;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.awt.*;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Outline 도구 창: 활성 쿼리 창 스크립트의 문장과 문장 안 구조의 나무. 고르면 편집기에서 그 부분을 선택한다.
 *
 * 설계:
 * <ul>
 *     <li>SWT의 Outline 보기({@code SQLEditorOutlinePage})처럼 스크립트의 구조를 보이고 탐색한다. 문장 경계는 코드 접기와 같은
 *     {@link SqlFoldParser#findStatements}다(연결이 없는 창에서도 되고, 접기 범위와 목록이 같다). 문장마다 줄 번호와 주석을 뺀 첫 줄을 보인다.</li>
 *     <li>문장 아래는 SWT처럼 모델의 의미 분석으로 만든 구조다({@link SqlOutlineBuilder}: SELECT 목록, FROM의 표·별칭·조인·하위 쿼리·CTE,
 *     WHERE 등 절, INSERT·UPDATE·DELETE의 대상, CREATE TABLE의 열). 분석은 작업 스레드에서 하고 결과는 문장 글자별로 기억해, 바뀐 문장만
 *     다시 분석한다. 결과가 오기 전에는 문장만 보이고, 분석하지 못한 문장(구문 오류)도 문장만 보인다. 창의 연결·세션이 바뀌면 다시 분석한다.</li>
 *     <li>문장은 SWT처럼 처음에 펼쳐 첫 단계(절)를 보인다. 사용자가 접은 문장, 펼친 하위 노드는 다시 만들어도 그대로 둔다(문장 글자가 같을 때).</li>
 *     <li>문서가 바뀌면 잠시({@value #REFRESH_DELAY}ms) 기다렸다가 다시 만들고, 커서가 움직이면 커서가 있는 노드(펼친 곳까지 가장 깊은 것)를 고른다.
 *     나무에서 고르면(누르기, Enter) 편집기에서 그 부분을 선택하고 화면에 보이게 하며, 두 번 누르거나 Enter면 편집기로 초점을 옮긴다.</li>
 *     <li>활성 문서가 쿼리 창이 아니면(DDL 탭, 다른 도구 문서, 문서 없음) 빈 나무와 안내 글자를 보인다. DDL 탭의 읽기 전용 편집기도 보인다.</li>
 * </ul>
 * 작업 스레드의 분석 말고는 모든 메서드를 EDT에서 부른다.
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성 (docs/chromite/swing-sql-editor-ergonomics.md)
 * - 2026-12-15 문장 목록을 나무로 바꾸고 문장 안 구조를 보임(SWT Outline의 문장 안 나무, 앱 변경 410, P24,
 *   docs/chromite/swing-sql-editor-ergonomics.md "Outline (S28)")
 * - 2026-12-21 문장 요약을 두 반쪽 문자(UTF-16 서로게이트 쌍) 사이에서 자르지 않음(결함 656, docs/chromite/swing-frontend.md "화면 글을 자르는 곳의 두 반쪽 문자")
 */
final class SqlOutlinePanel extends JPanel {

    private static final Log log = Log.getLog(SqlOutlinePanel.class);

    private static final int REFRESH_DELAY = 400;
    private static final int MAX_SUMMARY_LENGTH = 120;

    /**
     * The connection and session of the active document, read when the outline is built (a window connects or changes
     * its connection later).
     */
    record Connection(@NotNull Supplier<DBPDataSourceContainer> container, @NotNull Supplier<DBCExecutionContext> context) {
    }

    /**
     * A node of the tree: a statement (with its line) or a part of it; {@code [start, end)} in the document.
     */
    private record Item(@NotNull String text, @Nullable String extra, @Nullable String icon, int start, int end, int line) {
        boolean isStatement() {
            return line > 0;
        }
    }

    /**
     * A statement of the current text and the key of its expansion state (its text, numbered when it repeats).
     */
    private record Statement(@NotNull SqlFoldParser.Statement range, @NotNull String text, int line, @NotNull String key) {
    }

    private final DefaultMutableTreeNode root = new DefaultMutableTreeNode();
    private final DefaultTreeModel model = new DefaultTreeModel(root);
    private final JTree tree = new JTree(model);
    private final JLabel placeholder = new JLabel(EditorMessages.editor_outline_none, SwingConstants.CENTER);
    private final CardLayout cards = new CardLayout();
    private final Timer refreshTimer;
    @Nullable
    private SqlEditorPanel.SqlTextArea textArea;
    @Nullable
    private Connection connection;
    private List<Statement> statements = List.of();
    // Structure of each statement by its text, from the analysis for structureOwner (connection, connected, session)
    private Map<String, List<SqlOutlineBuilder.Node>> structures = new HashMap<>();
    @Nullable
    private List<Object> structureOwner;
    @Nullable
    private AbstractJob analysisJob;
    // Analysis results are taken only for the text they were made for
    private int serial;
    // Expansion state kept over rebuilds: statements the user collapsed, inner nodes the user expanded (keys: nodeKey)
    private final Set<String> collapsedStatements = new HashSet<>();
    private final Set<String> expandedNodes = new HashSet<>();
    // Rebuilding expands and collapses nodes itself; those are not the user's
    private boolean rebuilding;
    // Set while the outline moves the tree selection or the editor's selection itself: neither follows the other then
    private boolean followingCaret;
    private final DocumentListener documentListener = new DocumentListener() {
        @Override
        public void insertUpdate(DocumentEvent e) {
            refreshTimer.restart();
        }

        @Override
        public void removeUpdate(DocumentEvent e) {
            refreshTimer.restart();
        }

        @Override
        public void changedUpdate(DocumentEvent e) {
        }
    };
    // Not for the selection the outline makes itself: the node the user chose stays chosen (its first child starts at the same place)
    private final CaretListener caretListener = e -> {
        if (!followingCaret) {
            selectCaretNode();
        }
    };

    SqlOutlinePanel() {
        setLayout(cards);
        refreshTimer = new Timer(REFRESH_DELAY, e -> refresh());
        refreshTimer.setRepeats(false);
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        // Double-click takes the focus to the editor, as in the statement list before; the handles and keys expand
        tree.setToggleClickCount(0);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.setCellRenderer(new ItemRenderer());
        ToolTipManager.sharedInstance().registerComponent(tree);
        tree.addTreeSelectionListener(e -> {
            if (!followingCaret) {
                goToSelected(false);
            }
        });
        tree.addTreeExpansionListener(new TreeExpansionListener() {
            @Override
            public void treeExpanded(TreeExpansionEvent event) {
                expansionChanged(event.getPath(), true);
            }

            @Override
            public void treeCollapsed(TreeExpansionEvent event) {
                expansionChanged(event.getPath(), false);
            }
        });
        tree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && tree.getPathForLocation(e.getX(), e.getY()) != null) {
                    goToSelected(e.getClickCount() == 2);
                }
            }
        });
        tree.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ENTER) {
                    goToSelected(true);
                    e.consume();
                }
            }
        });
        JScrollPane scrollPane = new JScrollPane(tree);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        placeholder.putClientProperty(FlatClientProperties.STYLE, "foreground: $Label.disabledForeground"); //$NON-NLS-1$
        add(scrollPane, "list"); //$NON-NLS-1$
        add(placeholder, "none"); //$NON-NLS-1$
        cards.show(this, "none"); //$NON-NLS-1$
    }

    /**
     * The active document changed: the outline follows the text area of the active query window (or DDL tab), or none,
     * with the connection the statements are analysed with.
     */
    void setTextArea(@Nullable SqlEditorPanel.SqlTextArea newTextArea, @Nullable Connection newConnection) {
        connection = newConnection;
        if (newTextArea == textArea) {
            return;
        }
        if (textArea != null) {
            textArea.getDocument().removeDocumentListener(documentListener);
            textArea.removeCaretListener(caretListener);
        }
        textArea = newTextArea;
        if (textArea != null) {
            textArea.getDocument().addDocumentListener(documentListener);
            textArea.addCaretListener(caretListener);
        }
        // Another script: nothing of the last one's structure or expansion applies
        structures = new HashMap<>();
        structureOwner = null;
        collapsedStatements.clear();
        expandedNodes.clear();
        refreshTimer.stop();
        refresh();
    }

    /**
     * The active window's connection or session may have changed (connected, disconnected, another connection): the
     * statements are analysed again when the structures were made with another one.
     */
    void connectionChanged() {
        if (structureOwner != null && !structureOwner.equals(currentOwner())) {
            refreshTimer.restart();
        }
    }

    @NotNull
    private List<Object> currentOwner() {
        DBPDataSourceContainer container = connection == null ? null : connection.container().get();
        DBCExecutionContext context = connection == null ? null : connection.context().get();
        return Arrays.asList(container, container != null && container.isConnected(), context);
    }

    private void refresh() {
        SqlEditorPanel.SqlTextArea area = textArea;
        serial++;
        cancelAnalysis();
        if (area == null || !isShowing()) {
            // Built again when shown (addNotify) or when the document changes while shown
            statements = List.of();
            rebuild();
            return;
        }
        String text = area.getText();
        List<Statement> newStatements = new ArrayList<>();
        Map<String, Integer> occurrences = new HashMap<>();
        for (SqlFoldParser.Statement range : SqlFoldParser.findStatements(area)) {
            int line;
            try {
                line = area.getLineOfOffset(range.start()) + 1;
            } catch (BadLocationException e) {
                continue;
            }
            String statementText = text.substring(range.start(), Math.min(range.end(), text.length()));
            int occurrence = occurrences.merge(statementText, 1, Integer::sum);
            newStatements.add(new Statement(range, statementText, line, occurrence == 1 ? statementText : statementText + '\u0000' + occurrence));
        }
        statements = newStatements;

        List<Object> owner = currentOwner();
        DBPDataSourceContainer container = (DBPDataSourceContainer) owner.get(0);
        DBCExecutionContext context = (DBCExecutionContext) owner.get(2);
        if (!owner.equals(structureOwner)) {
            structures = new HashMap<>();
            structureOwner = owner;
        }
        // Only the structures of the statements that are still there; the others are analysed
        Map<String, List<SqlOutlineBuilder.Node>> kept = new HashMap<>();
        Set<String> missing = new LinkedHashSet<>();
        for (Statement statement : statements) {
            List<SqlOutlineBuilder.Node> structure = structures.get(statement.text());
            if (structure != null) {
                kept.put(statement.text(), structure);
            } else {
                missing.add(statement.text());
            }
        }
        structures = kept;
        rebuild();
        if (!missing.isEmpty()) {
            analyze(new ArrayList<>(missing), container, context, serial);
        }
    }

    @Override
    public void addNotify() {
        super.addNotify();
        // The outline is not built while its tool window is hidden
        SwingUtilities.invokeLater(this::refresh);
    }

    //////////////////////////////////////////////////////////
    // Analysis (job thread)

    private void analyze(@NotNull List<String> texts, @Nullable DBPDataSourceContainer container, @Nullable DBCExecutionContext context, int forSerial) {
        AbstractJob job = new AbstractJob("Outline structure") {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                SqlOutlineBuilder.Source source = SqlOutlineBuilder.Source.of(container, context);
                Map<String, List<SqlOutlineBuilder.Node>> result = new HashMap<>();
                for (String text : texts) {
                    if (monitor.isCanceled()) {
                        return Status.CANCEL_STATUS;
                    }
                    List<SqlOutlineBuilder.Node> structure;
                    try {
                        structure = SqlOutlineBuilder.analyze(monitor, source, text);
                    } catch (Throwable e) {
                        // A statement that can't be analysed is shown alone
                        log.debug("Outline analysis failed", e);
                        structure = List.of();
                    }
                    result.put(text, structure);
                }
                SwingUtilities.invokeLater(() -> {
                    if (forSerial == serial) {
                        analysisJob = null;
                        structures.putAll(result);
                        rebuild();
                    }
                });
                return Status.OK_STATUS;
            }
        };
        job.setSystem(true);
        job.setUser(false);
        analysisJob = job;
        job.schedule();
    }

    private void cancelAnalysis() {
        if (analysisJob != null) {
            analysisJob.cancel();
            analysisJob = null;
        }
    }

    //////////////////////////////////////////////////////////
    // Tree

    /**
     * Builds the tree from the statements and the structures known so far, with the expansion state the user left.
     */
    private void rebuild() {
        rebuilding = true;
        followingCaret = true;
        try {
            root.removeAllChildren();
            Set<String> keys = new HashSet<>();
            for (Statement statement : statements) {
                DefaultMutableTreeNode statementNode = new DefaultMutableTreeNode(new Item(summarize(statement.text()), null, null,
                    statement.range().start(), statement.range().end(), statement.line()));
                List<SqlOutlineBuilder.Node> structure = structures.get(statement.text());
                if (structure != null) {
                    addNodes(statementNode, structure, statement.range().start());
                }
                root.add(statementNode);
                keys.add(statement.key());
            }
            model.reload();
            // Forget the state of statements that are gone
            collapsedStatements.retainAll(keys);
            expandedNodes.removeIf(key -> !keys.contains(key.substring(0, Math.max(0, key.indexOf('\u0001')))));
            for (int i = 0; i < root.getChildCount(); i++) {
                DefaultMutableTreeNode statementNode = (DefaultMutableTreeNode) root.getChildAt(i);
                String key = statements.get(i).key();
                if (!collapsedStatements.contains(key)) {
                    tree.expandPath(new TreePath(statementNode.getPath()));
                }
                restoreExpanded(statementNode, key);
            }
        } finally {
            rebuilding = false;
            followingCaret = false;
        }
        cards.show(this, statements.isEmpty() ? "none" : "list"); //$NON-NLS-1$ //$NON-NLS-2$
        selectCaretNode();
    }

    private static void addNodes(@NotNull DefaultMutableTreeNode parent, @NotNull List<SqlOutlineBuilder.Node> nodes, int offset) {
        for (SqlOutlineBuilder.Node node : nodes) {
            DefaultMutableTreeNode treeNode = new DefaultMutableTreeNode(new Item(node.text, node.extra, node.icon,
                offset + node.start, offset + node.end, 0));
            addNodes(treeNode, node.children, offset);
            parent.add(treeNode);
        }
    }

    private void restoreExpanded(@NotNull DefaultMutableTreeNode parent, @NotNull String parentKey) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            DefaultMutableTreeNode child = (DefaultMutableTreeNode) parent.getChildAt(i);
            String key = childKey(parentKey, i, child);
            if (expandedNodes.contains(key)) {
                tree.expandPath(new TreePath(child.getPath()));
            }
            restoreExpanded(child, key);
        }
    }

    /**
     * The key of a node below a statement: the statement's key, then the index and text of each node on the way.
     */
    @NotNull
    private static String childKey(@NotNull String parentKey, int index, @NotNull DefaultMutableTreeNode child) {
        return parentKey + '\u0001' + index + ':' + ((Item) child.getUserObject()).text();
    }

    @Nullable
    private String nodeKey(@NotNull TreePath path) {
        if (path.getPathCount() < 2) {
            return null;
        }
        int statementIndex = root.getIndex((DefaultMutableTreeNode) path.getPathComponent(1));
        if (statementIndex < 0 || statementIndex >= statements.size()) {
            return null;
        }
        String key = statements.get(statementIndex).key();
        for (int i = 2; i < path.getPathCount(); i++) {
            DefaultMutableTreeNode parent = (DefaultMutableTreeNode) path.getPathComponent(i - 1);
            DefaultMutableTreeNode child = (DefaultMutableTreeNode) path.getPathComponent(i);
            key = childKey(key, parent.getIndex(child), child);
        }
        return key;
    }

    private void expansionChanged(@NotNull TreePath path, boolean expanded) {
        if (rebuilding) {
            return;
        }
        String key = nodeKey(path);
        if (key == null) {
            return;
        }
        if (path.getPathCount() == 2) {
            if (expanded) {
                collapsedStatements.remove(key);
            } else {
                collapsedStatements.add(key);
            }
        } else if (expanded) {
            expandedNodes.add(key);
        } else {
            expandedNodes.remove(key);
        }
    }

    /**
     * The first line of the statement without comments, with runs of white space as one space.
     */
    @NotNull
    private static String summarize(@NotNull String statement) {
        for (String line : statement.split("\\R")) { //$NON-NLS-1$
            String stripped = line.strip();
            if (!stripped.isEmpty() && !stripped.startsWith("--") && !stripped.startsWith("/*") && !stripped.startsWith("*")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                String summary = stripped.replaceAll("\\s+", " "); //$NON-NLS-1$ //$NON-NLS-2$
                return summary.length() > MAX_SUMMARY_LENGTH ? summary.substring(0, GeneralUtils.characterEnd(summary, MAX_SUMMARY_LENGTH)) + "…" : summary; //$NON-NLS-1$
            }
        }
        return statement.strip().replaceAll("\\s+", " "); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Selects the node at the caret: its statement, then down the expanded nodes to the deepest one that contains it.
     */
    private void selectCaretNode() {
        SqlEditorPanel.SqlTextArea area = textArea;
        if (area == null || root.getChildCount() == 0) {
            return;
        }
        int caret = area.getCaretPosition();
        DefaultMutableTreeNode found = null;
        for (int i = 0; i < root.getChildCount(); i++) {
            DefaultMutableTreeNode statementNode = (DefaultMutableTreeNode) root.getChildAt(i);
            Item item = (Item) statementNode.getUserObject();
            if (caret >= item.start() && caret <= item.end()) {
                found = statementNode;
                break;
            }
        }
        while (found != null && tree.isExpanded(new TreePath(found.getPath()))) {
            DefaultMutableTreeNode inner = null;
            for (int i = 0; i < found.getChildCount() && inner == null; i++) {
                DefaultMutableTreeNode child = (DefaultMutableTreeNode) found.getChildAt(i);
                Item item = (Item) child.getUserObject();
                if (caret >= item.start() && caret < item.end()) {
                    inner = child;
                }
            }
            if (inner == null) {
                break;
            }
            found = inner;
        }
        followingCaret = true;
        try {
            if (found == null) {
                tree.clearSelection();
            } else {
                TreePath path = new TreePath(found.getPath());
                if (!path.equals(tree.getSelectionPath())) {
                    tree.setSelectionPath(path);
                    Rectangle row = tree.getPathBounds(path);
                    if (row != null) {
                        // Only up or down: a long row would scroll the tree sideways and hide the statements' handles
                        tree.scrollRectToVisible(new Rectangle(tree.getVisibleRect().x, row.y, 1, row.height));
                    }
                }
            }
        } finally {
            followingCaret = false;
        }
    }

    /**
     * Selects the chosen node's text in the editor and scrolls to it; with {@code focus} the editor gets the focus.
     */
    private void goToSelected(boolean focus) {
        TreePath path = tree.getSelectionPath();
        SqlEditorPanel.SqlTextArea area = textArea;
        if (path == null || area == null || !(((DefaultMutableTreeNode) path.getLastPathComponent()).getUserObject() instanceof Item item)) {
            return;
        }
        int length = area.getDocument().getLength();
        int start = Math.min(item.start(), length);
        int end = Math.min(Math.max(item.end(), start), length);
        followingCaret = true;
        try {
            // Caret at the start first, so the start of a long statement is in view
            area.setCaretPosition(end);
            area.moveCaretPosition(start);
            try {
                Rectangle view = area.modelToView2D(start).getBounds();
                area.scrollRectToVisible(view);
            } catch (BadLocationException e) {
                // The selection is enough
            }
        } finally {
            followingCaret = false;
        }
        if (focus) {
            area.requestFocusInWindow();
        }
    }

    /**
     * A statement: its line number, then its first line (the whole line in the tool tip when the column is narrow). A part:
     * its text and type, with its icon.
     */
    private static final class ItemRenderer extends DefaultTreeCellRenderer {
        @Override
        public Component getTreeCellRendererComponent(JTree tree, Object value, boolean selected, boolean expanded, boolean leaf, int row, boolean hasFocus) {
            super.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, hasFocus);
            if (value instanceof DefaultMutableTreeNode node && node.getUserObject() instanceof Item item) {
                String text = item.isStatement() ? item.line() + "   " + item.text() : item.text() + Objects.requireNonNullElse(item.extra(), ""); //$NON-NLS-1$ //$NON-NLS-2$
                setText(text);
                setToolTipText(text);
                setIcon(UiIcons.get(item.isStatement() ? "file-sql" : Objects.requireNonNull(item.icon()))); //$NON-NLS-1$
            }
            setBorder(BorderFactory.createEmptyBorder(UIScale.scale(1), UIScale.scale(2), UIScale.scale(1), UIScale.scale(4)));
            return this;
        }
    }
}
