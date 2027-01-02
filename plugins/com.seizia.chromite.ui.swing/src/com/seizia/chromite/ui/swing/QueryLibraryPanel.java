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
import com.formdev.flatlaf.ui.FlatUIUtils;
import com.formdev.flatlaf.util.UIScale;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.ToolsMessages;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreeNode;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Query Library 도구 창: 라이브러리 루트·폴더·쿼리 트리와 쿼리 명령(실행, 편집, 새로 만들기, 이름 바꾸기, 복제, 삭제, 끌어다 옮기기).
 *
 * 설계:
 * <ul>
 *     <li>트리는 디스크의 폴더 구조({@link QueryLibrary})를 그대로 보여 준다. 다시 읽기는 작업 스레드에서 모든 루트를 읽은 뒤 EDT에서 트리를
 *     다시 만들고, 펼친 폴더와 선택을 경로로 되살린다. 이 창에서 바꾼 것은 {@link QueryLibrary}의 알림으로 바로 다시 읽고, 다른 사람이 바꾼 공유 폴더는
 *     {@link QueryLibraryWatcher}가 알려 저절로 다시 읽는다(이때는 스크롤 위치도 그대로 둔다). Refresh(도구 막대, 트리에 초점이 있을 때 F5)도 된다.
 *     다시 읽을 때마다 열린 쿼리 창에 디스크의 내용을 알린다({@link QueryLibraryEditor#libraryRead}).</li>
 *     <li>공유: Git 작업 사본인 루트는 이름 뒤에 브랜치·앞섬/뒤처짐·충돌 수를 보이고 Pull, Commit &amp; Push…를 단다({@link QueryLibraryGit}).
 *     충돌 파일은 노란 점과 "conflict"로 표시한다. 폴더를 {@code .chromite-queries}로 내보내고 가져온다({@link QueryLibraryArchive}).
 *     쿼리 하나를 평범한 {@code .sql}로 내보낸다(Save As .sql…).</li>
 *     <li>검색란은 이름·설명에 글자가 들어 있는 쿼리와 그 상위 폴더만 남기고 모두 펼친다.</li>
 *     <li>명령: Enter·Run(기본 대상에서 실행), Run on…(연결 고르기), 더블클릭·Edit(쿼리 창에서 편집), New Query, New Folder, Duplicate,
 *     Rename(F2), Delete(Delete 키, 확인 후 휴지통), Open Folder(탐색기에서 열기), Refresh, Library Roots….
 *     읽기 전용 루트에서는 쓰기 명령을 끈다. 실행·편집은 {@link QueryLibraryEditor}가 쿼리 창으로 한다.</li>
 *     <li>끌어다 놓기: 쿼리·폴더를 다른 폴더로 옮긴다(파일 이동, ID는 그대로). 파일 탐색기에서 {@code .sql} 파일을 놓으면 그 폴더에 복사한다.</li>
 *     <li>모양은 Object Explorer와 같다: 머리말 아래 아이콘 도구 막대, 아이콘 팩 아이콘, 이름 뒤 보조 글자(읽기 전용, 고정 대상 연결), 마우스를 올린 행의 둥근 바탕.</li>
 *     <li>"Save to Query Library…"(Query 메뉴)는 활성 쿼리 창의 선택(없으면 전체)을 고른 폴더에 새 쿼리로 저장한다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-06 Query Library: 최초 작성 (docs/chromite/swing-query-library.md)
 * - 2026-11-06 Query Library ③: Schedule…, History…, Scheduled Queries…, 알림 배지와 예약 보조 글자, 예약 실행기 시작·정지
 *   (docs/chromite/swing-query-library.md "예약 실행")
 * - 2026-11-06 화면 문구를 ToolsMessages로 옮김(OS 언어를 따름)
 * - 2026-11-07 밀도 B: 치수를 테마의 Chromite.size.* 키({@link UiSizes})에서 읽음 (docs/chromite/design-spec.md "치수 토큰")
 * - 2026-11-07 도구 막대를 {@link OverflowToolBar}로: 좁힌 도구 창에서 들어가지 않는 단추는 넘침 메뉴로 (docs/chromite/swing-frontend.md "도구 창 최소 폭")
 * - 2026-11-07 ④ 공유: 자동 새로 고침, Git Pull·Commit &amp; Push와 충돌 표시, 내보내기·가져오기, Save As .sql…
 *   (docs/chromite/swing-query-library.md "공유")
 * - 2026-11-08 삭제 확인은 삭제 / 취소, 내보내기 파일 덮어쓰기 확인은 바꾸기 / 취소 단추(취소가 기본) (docs/chromite/swing-frontend.md "실행 확인의 기본 단추")
 * - 2026-11-08 마우스를 올린 행을 그리는 트리({@link LibraryTree})를 Scripts 도구 창도 쓰도록 패키지 안에 엶 (docs/chromite/swing-scripts-explorer.md)
 * - 2026-11-08 마우스 올림 잔상: 강조가 바뀐 행을 위아래 1px 넓혀 다시 그림 (docs/chromite/design-spec.md "마우스 올림 다시 그리기")
 * - 2026-11-08 {@link Host#getSaveAction}: 쿼리 창 머리말의 저장 단추가 메인 창의 Save(Ctrl+S)를 그대로 씀
 *   (docs/chromite/swing-query-library.md "머리말 저장 단추")
 * - 2026-11-09 단축키를 플랫폼 명령 키로({@link UiKeys}: macOS Command, 앱 변경 #24) (docs/chromite/shortcuts.md)
 * - 2026-11-12 예약 실행기 시작·정지를 메인 창으로 옮김: 쿼리와 저장된 작업이 같은 스케줄러({@link RunScheduler})를 씀
 *   (앱 변경 #104, docs/chromite/task-scheduling.md)
 * - 2026-11-12 아이콘 단추의 도구 설명을 설명문 대신 기능 이름(동작·메뉴의 이름)과 단축키로 (앱 변경 #103, docs/chromite/swing-frontend.md "아이콘 단추의 도구 설명")
 * - 2026-11-13 커밋 메시지 칸을 {@link WrappingNote.MessageArea}로: Swing 단어 줄 바꿈이 한국어 낱말 가운데서 끊었다(입력은 그대로)
 *   (앱 변경 #90, docs/chromite/swing-options.md "HTML 라벨 안내")
 * - 2026-11-17 오른쪽 클릭 메뉴: Rename·Delete는 루트가 아닌 폴더·쿼리에서, Export는 폴더에서, Open Folder는 데스크톱이 폴더를 열 수 있을 때만 보임.
 *   읽기 전용 루트는 Library Roots에서 바꿀 수 있어 쓰기 명령은 전처럼 꺼짐({@link ContextMenus}, 앱 변경 #141, docs/chromite/context-menus.md)
 * - 2026-12-05 저장소의 무시된·추적하지 않는 폴더인 루트는 Git 작업 사본이 아님: 바깥 저장소의 상태를 보이거나 그 저장소에 Pull·Commit &amp; Push하지 않음
 *   ({@link QueryLibraryGit#isTracked}, 앱 변경 245, docs/chromite/swing-query-library.md "Git 루트")
 * - 2026-12-26 Schedule… 대화상자에 루트가 읽기 전용인지 알림: 정의를 저장하지 않으므로 값 검사가 확인을 막지 않게 함(앱 변경 719)
 * - 2026-12-26 일정을 읽을 수 없는 쿼리에 경고 점과 까닭(보조 글자, 도구 설명)을 보임(결함 725)
 * - 2026-12-29 앱의 HTML 글을 {@link UiHtml#own}으로 표시: 표시하지 않은 글은 {@code <html>}로 시작해도 글자 그대로 보임. 가져오기 충돌 안내에 넣는 이름을 이스케이프 (작업 1157,
 *   docs/chromite/outside-text.md)
 * - 2026-12-30 고른 글을 저장할 때 줄바꿈을 그대로 둠 (작업 1325, docs/chromite/swing-query-library.md "저장 형식")
 * - 2027-01-02 Commit &amp; Push가 충돌 표시 없는 충돌 파일의 버전을 묻고, 브랜치나 원격이 없으면 커밋하기 전에 멈춤 (작업 1449,
 *   docs/chromite/swing-query-library.md "충돌 해결")
 * - 2027-01-02 Commit &amp; Push가 저장하지 않은 쿼리 창을 묻고, Pull이 병합하기 전에 묻고, 병합을 취소할 수 있음 (작업 1448,
 *   docs/chromite/swing-query-library.md "Git 루트")
 * - 2027-01-02 새 커밋의 자동 확인({@link QueryLibraryFetcher})과 그 실패·시각 표시, Pull은 물어본 커밋만 병합함 (작업 1448,
 *   docs/chromite/swing-query-library.md "새 커밋 확인", "Git 루트")
 * - 2027-01-02 루트를 Git 저장소로 만들고, 원격이 없으면 처음 Commit &amp; Push 할 때 주소를 물음 (작업 1448,
 *   docs/chromite/swing-query-library.md "복제와 저장소 만들기")
 * - 2027-01-02 Pull과 Commit &amp; Push가 성공하면 로그인을 거절한 서버의 확인을 다시 시작함 (작업 1448,
 *   docs/chromite/swing-query-library.md "새 커밋 확인")
 * - 2027-01-02 Git 명령이 바꾼 SQL 파일의 창을 새로 읽거나 알림: 그 창의 Save가 받아 온 변경을 되돌렸다 (작업 1448,
 *   docs/chromite/swing-query-library.md "바뀐 SQL 파일의 창")
 * - 2027-01-02 브랜치 바꾸기와 만들기 (작업 1448, docs/chromite/swing-query-library.md "브랜치")
 */
final class QueryLibraryPanel extends JPanel {

    private static final Log log = Log.getLog(QueryLibraryPanel.class);

    private static final DataFlavor PATH_FLAVOR = createPathFlavor();

    /**
     * The main window side of the Query Library.
     */
    interface Host {
        /**
         * Parent of the dialogs.
         */
        @NotNull
        Component getComponent();

        /**
         * The connection selected in Object Explorer, else the one of the active query window.
         */
        @Nullable
        DBPDataSourceContainer getCurrentConnection();

        @NotNull
        List<SqlEditorPanel> getQueryWindows();

        @Nullable
        SqlEditorPanel getActiveQueryWindow();

        void showQueryWindow(@NotNull SqlEditorPanel editor);

        /**
         * Saves a query window.
         *
         * @return false if it was not saved (canceled or failed)
         */
        boolean saveQueryWindow(@NotNull SqlEditorPanel editor);

        /**
         * Opens a new query window tab.
         */
        @NotNull
        SqlEditorPanel openQueryWindow(@Nullable DBPDataSourceContainer container, @NotNull String fileName);

        /**
         * File &gt; Save (Ctrl+S): saves the active query window.
         */
        @NotNull
        Action getSaveAction();
    }

    private final Host host;
    private final QueryLibrary library = QueryLibrary.getInstance();
    private final DefaultMutableTreeNode rootNode = new DefaultMutableTreeNode();
    private final DefaultTreeModel treeModel = new DefaultTreeModel(rootNode);
    private final LibraryTree tree = new LibraryTree(treeModel);
    private final JTextField searchField = new JTextField();
    private final Action runAction;
    private final Action runOnAction;
    private final Action editAction;
    private final Action newQueryAction;
    private final Action newFolderAction;
    private final Action duplicateAction;
    private final Action renameAction;
    private final Action deleteAction;
    private final Action openFolderAction;
    private final Action refreshAction;
    private final Action rootsAction;
    private final Action saveToLibraryAction;
    private final Action scheduleAction;
    private final Action historyAction;
    private final Action scheduledAction;
    private final Action saveSqlAction;
    private final Action exportAction;
    private final Action importAction;
    private final Action pullAction;
    private final Action commitPushAction;
    private final Action createRepositoryAction;
    private final Action switchBranchAction;
    private final Action newBranchAction;
    private final Action cancelMergeAction;
    private final JScrollPane scrollPane;
    private final QueryLibraryWatcher watcher;
    private final QueryLibraryFetcher fetcher;
    private List<QueryLibrary.Folder> folders = List.of();
    private int loadSerial;
    // A git command of this window is running (one at a time)
    private boolean gitRunning;
    @Nullable
    private Runnable showWindow;

    QueryLibraryPanel(@NotNull Host host) {
        super(new BorderLayout());
        this.host = host;

        runAction = createAction(ToolsMessages.library_action_run, ToolsMessages.library_action_run_tip, this::runSelected);
        runOnAction = createAction(ToolsMessages.library_action_run_on, ToolsMessages.library_action_run_on_tip, this::runSelectedOn);
        editAction = createAction(ToolsMessages.library_action_edit, ToolsMessages.library_action_edit_tip, this::editSelected);
        newQueryAction = createAction(ToolsMessages.library_action_new_query, ToolsMessages.library_action_new_query_tip, this::newQuery);
        newFolderAction = createAction(ToolsMessages.library_action_new_folder, ToolsMessages.library_action_new_folder_tip, this::newFolder);
        duplicateAction = createAction(ToolsMessages.library_duplicate, ToolsMessages.library_action_duplicate_tip, this::duplicateSelected);
        renameAction = createAction(ToolsMessages.library_action_rename, ToolsMessages.library_action_rename_tip, this::renameSelected);
        deleteAction = createAction(ToolsMessages.library_delete, ToolsMessages.library_action_delete_tip, this::deleteSelected);
        openFolderAction = createAction(ToolsMessages.library_open_folder, ToolsMessages.library_action_open_folder_tip, this::openFolder);
        refreshAction = createAction(ToolsMessages.library_action_refresh, ToolsMessages.library_action_refresh_tip, this::reload);
        rootsAction = createAction(ToolsMessages.library_action_roots, ToolsMessages.library_action_roots_tip, this::editRoots);
        saveToLibraryAction = createAction(ToolsMessages.library_action_save,
            ToolsMessages.library_action_save_tip, this::saveActiveWindow);
        scheduleAction = createAction(ToolsMessages.library_action_schedule, ToolsMessages.library_action_schedule_tip, this::scheduleSelected);
        historyAction = createAction(ToolsMessages.library_action_history, ToolsMessages.library_action_history_tip, this::showHistory);
        scheduledAction = createAction(ToolsMessages.library_action_scheduled, ToolsMessages.library_action_scheduled_tip,
            () -> QueryScheduledDialog.open(host.getComponent()));
        saveSqlAction = createAction(ToolsMessages.library_action_save_sql, ToolsMessages.library_action_save_sql_tip, this::saveSelectedAsSql);
        exportAction = createAction(ToolsMessages.library_action_export, ToolsMessages.library_action_export_tip, this::exportFolder);
        importAction = createAction(ToolsMessages.library_action_import, ToolsMessages.library_action_import_tip, this::importArchive);
        pullAction = createAction(ToolsMessages.library_git_pull, ToolsMessages.library_git_pull_tip, this::pull);
        commitPushAction = createAction(ToolsMessages.library_git_commit_push, ToolsMessages.library_git_commit_push_tip, this::commitAndPush);
        createRepositoryAction = createAction(ToolsMessages.library_git_create, ToolsMessages.library_git_create_tip, this::createRepository);
        switchBranchAction = createAction(ToolsMessages.library_git_switch, ToolsMessages.library_git_switch_tip, this::switchBranch);
        newBranchAction = createAction(ToolsMessages.library_git_new_branch, ToolsMessages.library_git_new_branch_tip, this::createBranch);
        cancelMergeAction = createAction(ToolsMessages.library_git_cancel_merge, ToolsMessages.library_git_cancel_merge_tip, this::cancelMerge);

        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.setCellRenderer(new LibraryCellRenderer());
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.putClientProperty(FlatClientProperties.TREE_WIDE_SELECTION, true);
        tree.setDragEnabled(true);
        tree.setDropMode(DropMode.ON);
        tree.setTransferHandler(new LibraryTransferHandler());
        ToolTipManager.sharedInstance().registerComponent(tree);
        tree.addTreeSelectionListener(e -> updateActions());
        tree.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                maybeShowMenu(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                maybeShowMenu(e);
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e) && getSelectedQuery() != null) {
                    editSelected();
                }
            }
        });
        bindKey(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "chromite.run", () -> { //$NON-NLS-1$
            if (getSelectedQuery() != null) {
                runSelected();
            } else {
                TreePath path = tree.getSelectionPath();
                if (path != null) {
                    if (tree.isExpanded(path)) {
                        tree.collapsePath(path);
                    } else {
                        tree.expandPath(path);
                    }
                }
            }
        });
        bindKey(KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0), "chromite.rename", this::renameSelected); //$NON-NLS-1$
        bindKey(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), "chromite.delete", this::deleteSelected); //$NON-NLS-1$
        // As in Object Explorer: F5 refreshes while the tree has the focus, it executes the query elsewhere
        bindKey(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0), "chromite.refresh", this::reload); //$NON-NLS-1$
        bindKey(UiKeys.command(KeyEvent.VK_D), "chromite.duplicate", this::duplicateSelected); //$NON-NLS-1$

        searchField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, ToolsMessages.library_search_placeholder);
        searchField.putClientProperty(FlatClientProperties.TEXT_FIELD_LEADING_ICON, UiIcons.get("search")); //$NON-NLS-1$
        searchField.putClientProperty(FlatClientProperties.TEXT_FIELD_SHOW_CLEAR_BUTTON, true);
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                rebuildTree();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                rebuildTree();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
            }
        });
        searchField.registerKeyboardAction(e -> tree.requestFocusInWindow(),
            KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0), JComponent.WHEN_FOCUSED);

        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        top.add(createToolBar(), BorderLayout.NORTH);
        JPanel searchPanel = new JPanel(new BorderLayout());
        searchPanel.setOpaque(false);
        searchPanel.setBorder(BorderFactory.createEmptyBorder(0, UIScale.scale(8), UIScale.scale(4), UIScale.scale(8)));
        searchPanel.add(searchField, BorderLayout.CENTER);
        top.add(searchPanel, BorderLayout.SOUTH);
        add(top, BorderLayout.NORTH);
        scrollPane = new JScrollPane(tree);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        add(scrollPane, BorderLayout.CENTER);

        library.addListener(this::reload);
        // Changes by others (shared folder, git pull, file manager): read again without moving the view
        watcher = new QueryLibraryWatcher(() -> SwingUtilities.invokeLater(() -> reload(true)));
        fetcher = new QueryLibraryFetcher(new QueryLibraryFetcher.Host() {
            @Override
            public boolean isReady() {
                return tree.isShowing() && !gitRunning && !isDialogOpen();
            }

            @NotNull
            @Override
            public List<QueryLibrary.Folder> getRoots() {
                return folders;
            }

            @Override
            public void checked(@NotNull Path workTree, @NotNull String branch, @Nullable QueryLibraryGit.Distance distance) {
                showDistance(workTree, branch, distance);
            }
        });
        // Alerts and schedule state show in the tree
        QueryScheduler.getInstance().addListener(tree::repaint);
        updateActions();
        reload();
    }

    /**
     * The main window closes: the folders are no longer watched (the main window stops the scheduled runs, {@link RunScheduler#stop}).
     */
    void dispose() {
        watcher.stop();
        fetcher.stop();
    }

    /**
     * Query &gt; Save to Query Library… of the main window.
     */
    @NotNull
    Action getSaveToLibraryAction() {
        return saveToLibraryAction;
    }

    /**
     * Shows the tool window (after "Save to Query Library…").
     */
    void setShowWindow(@NotNull Runnable showWindow) {
        this.showWindow = showWindow;
    }

    @NotNull
    private static Action createAction(@NotNull String name, @NotNull String description, @NotNull Runnable task) {
        Action action = new AbstractAction(name) {
            @Override
            public void actionPerformed(ActionEvent e) {
                task.run();
            }
        };
        action.putValue(Action.SHORT_DESCRIPTION, description);
        return action;
    }

    private void bindKey(@NotNull KeyStroke keyStroke, @NotNull String actionKey, @NotNull Runnable task) {
        tree.getInputMap(JComponent.WHEN_FOCUSED).put(keyStroke, actionKey);
        tree.getActionMap().put(actionKey, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                task.run();
            }
        });
    }

    /**
     * Icon tool bar below the header: Run | New Query, New Folder, Save to Query Library | Scheduled Queries, Refresh, Library Roots.
     * The buttons that don't fit a narrow tool window go to the overflow menu.
     */
    @NotNull
    private JComponent createToolBar() {
        JToolBar toolBar = new OverflowToolBar();
        toolBar.setOpaque(false);
        toolBar.setBorder(UiSizes.createPadding(UiSizes.TOOL_WINDOW_TOOL_BAR_PADDING));
        // The tree's Enter and F5 (bindKey) are not the actions' accelerators: the tool tips name them
        toolBar.add(UiIcons.createActionButton(runAction, "run", KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0))); //$NON-NLS-1$
        toolBar.addSeparator();
        toolBar.add(UiIcons.createActionButton(newQueryAction, "new-query")); //$NON-NLS-1$
        toolBar.add(UiIcons.createActionButton(newFolderAction, "new-folder")); //$NON-NLS-1$
        toolBar.add(UiIcons.createActionButton(saveToLibraryAction, "save")); //$NON-NLS-1$
        toolBar.addSeparator();
        toolBar.add(UiIcons.createActionButton(scheduledAction, "schedule")); //$NON-NLS-1$
        toolBar.add(UiIcons.createActionButton(refreshAction, "refresh", KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0))); //$NON-NLS-1$
        toolBar.add(UiIcons.createActionButton(rootsAction, "settings")); //$NON-NLS-1$
        return toolBar;
    }

    //////////////////////////////////////////////////////////
    // Loading (job) and tree (EDT)

    /**
     * Reads all roots in a job and rebuilds the tree (a change made here, Refresh).
     */
    void reload() {
        reload(false);
    }

    /**
     * Reads all roots in a job and rebuilds the tree.
     *
     * @param automatic read because the files changed on disk: the view does not scroll to the selection
     */
    private void reload(boolean automatic) {
        int serial = ++loadSerial;
        List<QueryLibrary.Root> roots = library.getRoots();
        new AbstractJob("Read Query Library") {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                // Before reading: a change while the files are read is seen by the next check
                watcher.setBaseline(roots, QueryLibraryWatcher.fingerprint(roots));
                List<QueryLibrary.Folder> loaded = new ArrayList<>();
                for (QueryLibrary.Root root : roots) {
                    QueryLibrary.Folder folder;
                    try {
                        folder = library.load(root);
                    } catch (IOException e) {
                        log.warn("Can't read Query Library root " + root.path(), e);
                        folder = new QueryLibrary.Folder(root, root.path());
                    }
                    readGitStatus(folder);
                    loaded.add(folder);
                }
                List<QueryLibraryItem> scheduled = new ArrayList<>();
                loaded.forEach(folder -> collectScheduled(folder, scheduled));
                QueryScheduler.getInstance().update(scheduled);
                Map<String, QueryLibraryItem> queries = new HashMap<>();
                loaded.forEach(folder -> collectQueries(folder, queries));
                SwingUtilities.invokeLater(() -> {
                    if (serial == loadSerial) {
                        folders = loaded;
                        for (QueryLibrary.Folder folder : loaded) {
                            folder.remote = folder.git != null && folder.git.branch() != null
                                ? fetcher.getState(folder.workTree, folder.git.branch()) : null;
                        }
                        rebuildTree(automatic);
                        QueryLibraryEditor.libraryRead(host, queries);
                    }
                });
                return Status.OK_STATUS;
            }
        }.schedule();
    }

    /**
     * The Git state of a root in a Git working copy (job thread). Without git the root is still marked as a working
     * copy, so that the Git commands show why they are off. A root that is ignored by or not tracked in the enclosing
     * repository is not a working copy: its state and Pull / Commit &amp; Push would be the enclosing repository's.
     */
    private static void readGitStatus(@NotNull QueryLibrary.Folder folder) {
        if (folder.missing) {
            return;
        }
        folder.workTree = QueryLibraryGit.findWorkTree(folder.path);
        if (folder.workTree == null || !QueryLibraryGit.checkAvailable()) {
            return;
        }
        if (!QueryLibraryGit.isTracked(folder.path, folder.workTree)) {
            folder.workTree = null;
            return;
        }
        try {
            folder.git = QueryLibraryGit.status(folder.path, folder.workTree);
            folder.merging = QueryLibraryGit.isMerging(folder.path);
        } catch (IOException e) {
            log.debug("Can't read the Git status of " + folder.path + ": " + e.getMessage());
        }
    }

    /**
     * Shows what a check of the remote found. The files are not read again for it: a shared folder can be slow.
     */
    private void showDistance(@NotNull Path workTree, @NotNull String branch, @Nullable QueryLibraryGit.Distance distance) {
        for (int i = 0; i < rootNode.getChildCount(); i++) {
            TreeNode node = rootNode.getChildAt(i);
            // The branch may have been switched since
            if (((DefaultMutableTreeNode) node).getUserObject() instanceof QueryLibrary.Folder folder && workTree.equals(folder.workTree)
                && folder.git != null && branch.equals(folder.git.branch())) {
                if (distance != null) {
                    folder.git = folder.git.withDistance(distance);
                }
                treeModel.nodeChanged(node);
            }
        }
    }

    private static void collectQueries(@NotNull QueryLibrary.Folder folder, @NotNull Map<String, QueryLibraryItem> result) {
        for (QueryLibraryItem item : folder.queries) {
            result.put(item.getStateKey(), item);
        }
        folder.folders.forEach(f -> collectQueries(f, result));
    }

    /**
     * Rebuilds the tree from the last read folders with the search filter, keeping expanded folders and the selection.
     */
    private void rebuildTree() {
        rebuildTree(false);
    }

    /**
     * @param keepView keep the scroll position instead of showing the selection (the tree was read again because of
     *                 changes on disk, the user did not ask for it)
     */
    private void rebuildTree(boolean keepView) {
        Point viewPosition = scrollPane.getViewport().getViewPosition();
        Set<String> expanded = new HashSet<>();
        Enumeration<TreePath> expandedPaths = tree.getExpandedDescendants(new TreePath(rootNode));
        boolean firstBuild = rootNode.getChildCount() == 0;
        if (expandedPaths != null) {
            while (expandedPaths.hasMoreElements()) {
                String key = getKey(expandedPaths.nextElement().getLastPathComponent());
                if (key != null) {
                    expanded.add(key);
                }
            }
        }
        String selected = tree.getSelectionPath() != null ? getKey(tree.getSelectionPath().getLastPathComponent()) : null;

        String filter = searchField.getText().strip().toLowerCase(Locale.ROOT);
        rootNode.removeAllChildren();
        for (QueryLibrary.Folder folder : folders) {
            DefaultMutableTreeNode node = createFolderNode(folder, filter);
            // Roots stay visible even if nothing in them matches
            rootNode.add(node != null ? node : new DefaultMutableTreeNode(folder));
        }
        treeModel.reload();

        List<DefaultMutableTreeNode> nodes = new ArrayList<>();
        collectNodes(rootNode, nodes);
        for (DefaultMutableTreeNode node : nodes) {
            if (node == rootNode || node.isLeaf()) {
                continue;
            }
            String key = getKey(node);
            if (!filter.isEmpty() || (firstBuild && node.getParent() == rootNode) || (key != null && expanded.contains(key))) {
                tree.expandPath(new TreePath(node.getPath()));
            }
        }
        if (selected != null) {
            for (DefaultMutableTreeNode node : nodes) {
                if (selected.equals(getKey(node))) {
                    TreePath path = new TreePath(node.getPath());
                    tree.setSelectionPath(path);
                    if (!keepView) {
                        tree.scrollPathToVisible(path);
                    }
                    break;
                }
            }
        }
        if (keepView) {
            // After the layout of the new rows
            SwingUtilities.invokeLater(() -> {
                JViewport viewport = scrollPane.getViewport();
                Dimension view = viewport.getViewSize();
                Dimension extent = viewport.getExtentSize();
                viewport.setViewPosition(new Point(Math.max(0, Math.min(viewPosition.x, view.width - extent.width)),
                    Math.max(0, Math.min(viewPosition.y, view.height - extent.height))));
            });
        }
        updateActions();
    }

    @Nullable
    private static DefaultMutableTreeNode createFolderNode(@NotNull QueryLibrary.Folder folder, @NotNull String filter) {
        DefaultMutableTreeNode node = new DefaultMutableTreeNode(folder);
        for (QueryLibrary.Folder subfolder : folder.folders) {
            DefaultMutableTreeNode child = createFolderNode(subfolder, filter);
            if (child != null) {
                node.add(child);
            }
        }
        for (QueryLibraryItem item : folder.queries) {
            if (filter.isEmpty() || item.getName().toLowerCase(Locale.ROOT).contains(filter)
                || CommonUtils.notEmpty(item.getDescription()).toLowerCase(Locale.ROOT).contains(filter)) {
                node.add(new DefaultMutableTreeNode(item, false));
            }
        }
        return filter.isEmpty() || node.getChildCount() > 0 ? node : null;
    }

    private static void collectScheduled(@NotNull QueryLibrary.Folder folder, @NotNull List<QueryLibraryItem> result) {
        for (QueryLibraryItem item : folder.queries) {
            if (item.getSchedule() != null && item.getId() != null) {
                result.add(item);
            }
        }
        folder.folders.forEach(f -> collectScheduled(f, result));
    }

    private static void collectNodes(@NotNull DefaultMutableTreeNode node, @NotNull List<DefaultMutableTreeNode> result) {
        result.add(node);
        for (int i = 0; i < node.getChildCount(); i++) {
            collectNodes((DefaultMutableTreeNode) node.getChildAt(i), result);
        }
    }

    /**
     * Identity of a node across reloads: its file or folder path.
     */
    @Nullable
    private static String getKey(@Nullable Object node) {
        Path path = getPath(node);
        return path != null ? path.toString() : null;
    }

    @Nullable
    private static Path getPath(@Nullable Object node) {
        Object userObject = node instanceof DefaultMutableTreeNode treeNode ? treeNode.getUserObject() : null;
        if (userObject instanceof QueryLibrary.Folder folder) {
            return folder.path;
        }
        return userObject instanceof QueryLibraryItem item ? item.getFile() : null;
    }

    //////////////////////////////////////////////////////////
    // Selection

    @Nullable
    private DefaultMutableTreeNode getSelectedNode() {
        TreePath path = tree.getSelectionPath();
        return path != null && path.getLastPathComponent() instanceof DefaultMutableTreeNode node ? node : null;
    }

    @Nullable
    private QueryLibraryItem getSelectedQuery() {
        DefaultMutableTreeNode node = getSelectedNode();
        return node != null && node.getUserObject() instanceof QueryLibraryItem item ? item : null;
    }

    /**
     * The selected folder, the folder of the selected query, or the first root.
     */
    @Nullable
    private QueryLibrary.Folder getTargetFolder() {
        DefaultMutableTreeNode node = getSelectedNode();
        while (node != null) {
            if (node.getUserObject() instanceof QueryLibrary.Folder folder) {
                return folder;
            }
            node = (DefaultMutableTreeNode) node.getParent();
        }
        for (QueryLibrary.Folder folder : folders) {
            if (!folder.root.readOnly()) {
                return folder;
            }
        }
        return null;
    }

    private void updateActions() {
        DefaultMutableTreeNode node = getSelectedNode();
        QueryLibraryItem query = getSelectedQuery();
        Path path = getPath(node);
        boolean writable = path != null && !library.isReadOnly(path);
        boolean isRoot = node != null && node.getParent() == rootNode;
        QueryLibrary.Folder targetFolder = getTargetFolder();
        boolean targetWritable = targetFolder != null && !targetFolder.root.readOnly();
        runAction.setEnabled(query != null);
        runOnAction.setEnabled(query != null);
        editAction.setEnabled(query != null);
        scheduleAction.setEnabled(query != null && (writable || query.getSchedule() != null));
        historyAction.setEnabled(query != null);
        newQueryAction.setEnabled(targetWritable);
        newFolderAction.setEnabled(targetWritable);
        duplicateAction.setEnabled(query != null && targetWritable);
        // A root is renamed and removed in Library Roots; a read-only root can be made writable there, so it is "now"
        ContextMenus.set(renameAction, path != null && !isRoot, writable);
        ContextMenus.set(deleteAction, path != null && !isRoot, writable);
        ContextMenus.set(openFolderAction, path != null && Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN), true);
        saveSqlAction.setEnabled(query != null);
        // A root whose folder was missing when it was read can be there on the next read
        ContextMenus.set(exportAction, node != null && node.getUserObject() instanceof QueryLibrary.Folder,
            node != null && node.getUserObject() instanceof QueryLibrary.Folder folder && !folder.missing);
        importAction.setEnabled(targetWritable);
        QueryLibrary.Folder root = getSelectedRoot();
        boolean gitAvailable = QueryLibraryGit.isAvailable();
        boolean workingCopy = root != null && root.workTree != null;
        pullAction.setEnabled(workingCopy && gitAvailable && !gitRunning);
        commitPushAction.setEnabled(workingCopy && gitAvailable && !gitRunning && !root.root.readOnly());
        cancelMergeAction.setEnabled(workingCopy && gitAvailable && !gitRunning);
        switchBranchAction.setEnabled(workingCopy && gitAvailable && !gitRunning && !root.merging);
        // A read-only root gets no commits; switching only reads, as Pull does
        ContextMenus.set(newBranchAction, workingCopy && !root.root.readOnly(), gitAvailable && !gitRunning && workingCopy && !root.merging);
        ContextMenus.set(createRepositoryAction, root != null && !workingCopy && !root.missing && !root.root.readOnly(), !gitRunning);
        // Why the commands are off when git can't be run
        pullAction.putValue(Action.SHORT_DESCRIPTION, gitAvailable ? ToolsMessages.library_git_pull_tip : ToolsMessages.library_git_missing);
        commitPushAction.putValue(Action.SHORT_DESCRIPTION, !gitAvailable ? ToolsMessages.library_git_missing
            : root != null && root.root.readOnly() ? ToolsMessages.library_git_read_only : ToolsMessages.library_git_commit_push_tip);
    }

    /**
     * The root folder of the selection, or null.
     */
    @Nullable
    private QueryLibrary.Folder getSelectedRoot() {
        DefaultMutableTreeNode node = getSelectedNode();
        while (node != null && node.getParent() != rootNode) {
            node = (DefaultMutableTreeNode) node.getParent();
        }
        return node != null && node.getUserObject() instanceof QueryLibrary.Folder folder ? folder : null;
    }

    private void maybeShowMenu(@NotNull MouseEvent e) {
        if (!e.isPopupTrigger()) {
            return;
        }
        int row = tree.getClosestRowForLocation(e.getX(), e.getY());
        Rectangle bounds = row >= 0 ? tree.getRowBounds(row) : null;
        if (bounds != null && e.getY() >= bounds.y && e.getY() < bounds.y + bounds.height) {
            tree.setSelectionRow(row);
        } else {
            tree.clearSelection();
        }
        updateActions();
        JPopupMenu menu = new JPopupMenu();
        if (getSelectedQuery() != null) {
            JMenuItem runItem = menu.add(runAction);
            runItem.setFont(runItem.getFont().deriveFont(Font.BOLD));
            menu.add(runOnAction);
            menu.add(editAction);
            menu.addSeparator();
            menu.add(scheduleAction);
            menu.add(historyAction);
            menu.addSeparator();
        }
        menu.add(newQueryAction);
        menu.add(newFolderAction);
        if (getSelectedQuery() != null) {
            menu.add(duplicateAction);
            menu.add(saveSqlAction);
        }
        menu.addSeparator();
        menu.add(renameAction);
        menu.add(deleteAction);
        menu.addSeparator();
        if (getSelectedQuery() == null) {
            menu.add(exportAction);
        }
        menu.add(importAction);
        QueryLibrary.Folder root = getSelectedRoot();
        if (root != null && root.workTree != null) {
            menu.addSeparator();
            menu.add(pullAction);
            menu.add(commitPushAction);
            menu.add(switchBranchAction);
            menu.add(newBranchAction);
            if (root.merging) {
                menu.add(cancelMergeAction);
            }
        } else if (root != null) {
            menu.addSeparator();
            menu.add(createRepositoryAction);
        }
        menu.addSeparator();
        menu.add(openFolderAction);
        menu.add(scheduledAction);
        menu.add(refreshAction);
        menu.add(rootsAction);
        ContextMenus.tidy(menu);
        menu.show(tree, e.getX(), e.getY());
    }

    //////////////////////////////////////////////////////////
    // Commands (EDT)

    private void runSelected() {
        QueryLibraryItem item = getSelectedQuery();
        if (item != null) {
            QueryLibraryEditor.run(host, readCurrent(item), null);
        }
    }

    private void runSelectedOn() {
        QueryLibraryItem item = getSelectedQuery();
        if (item == null) {
            return;
        }
        DBPDataSourceContainer container = QueryLibraryEditor.chooseConnection(host.getComponent(),
            NLS.bind(ToolsMessages.library_run_on_title, item.getName()),
            null, host.getCurrentConnection());
        if (container != null) {
            QueryLibraryEditor.run(host, readCurrent(item), container);
        }
    }

    private void editSelected() {
        QueryLibraryItem item = getSelectedQuery();
        if (item != null) {
            QueryLibraryEditor.edit(host, readCurrent(item));
        }
    }

    /**
     * The query as it is on disk now (another person may have changed a shared file since the tree was read).
     */
    @NotNull
    private QueryLibraryItem readCurrent(@NotNull QueryLibraryItem item) {
        Path file = library.resolveFile(item);
        if (file != null && Files.isRegularFile(file)) {
            try {
                return QueryLibraryFile.read(file);
            } catch (IOException e) {
                log.debug("Can't read " + file, e);
            }
        }
        return item;
    }

    /**
     * Schedule…: edits the schedule in the query file (the definition is shared with the file) and whether it runs on
     * this computer (local). In a read-only root only the local part can change.
     */
    private void scheduleSelected() {
        QueryLibraryItem selected = getSelectedQuery();
        if (selected == null) {
            return;
        }
        QueryLibraryItem item = readCurrent(selected);
        Path file = library.resolveFile(item);
        boolean readOnly = file == null || library.isReadOnly(file);
        QueryScheduleDialog.Result result = QueryScheduleDialog.open(host.getComponent(), item,
            item.getId() != null && QueryLibraryState.isScheduleActive(item), readOnly);
        if (result == null) {
            return;
        }
        if (readOnly) {
            // The shared definition stays as it is; only this computer's choice changes
            QueryLibraryState.setScheduleActive(item, result.active() && item.getSchedule() != null);
            library.fireChanged();
            return;
        }
        item.setSchedule(result.schedule());
        try {
            library.save(item);
        } catch (IOException e) {
            DBWorkbench.getPlatformUI().showError(ToolsMessages.library_schedule_title,
                NLS.bind(ToolsMessages.library_error_save_schedule, item.getName()), e);
            return;
        }
        QueryLibraryState.setScheduleActive(item, result.active() && result.schedule() != null);
        library.fireChanged();
    }

    private void showHistory() {
        QueryLibraryItem item = getSelectedQuery();
        if (item != null) {
            QueryRunHistoryDialog.open(host.getComponent(), item);
        }
    }

    private void newQuery() {
        QueryLibrary.Folder folder = getTargetFolder();
        if (folder == null || folder.root.readOnly()) {
            return;
        }
        String name = askName(ToolsMessages.library_new_query, ToolsMessages.library_new_query_prompt, ToolsMessages.library_new_query);
        if (name == null) {
            return;
        }
        QueryLibraryItem item = QueryLibraryItem.create(name, ""); //$NON-NLS-1$
        DBPDataSourceContainer current = host.getCurrentConnection();
        if (current != null) {
            item.setTargetMode(QueryLibraryItem.TargetMode.CONNECTION);
            item.setTarget(current.getId(), current.getName());
        }
        try {
            library.createQuery(folder.path, item);
        } catch (IOException e) {
            DBWorkbench.getPlatformUI().showError(ToolsMessages.library_new_query, ToolsMessages.library_error_create_query, e);
            return;
        }
        selectAfterReload(item.getFile());
        QueryLibraryEditor.edit(host, item);
    }

    private void newFolder() {
        QueryLibrary.Folder folder = getTargetFolder();
        if (folder == null || folder.root.readOnly()) {
            return;
        }
        String name = askName(ToolsMessages.library_new_folder, ToolsMessages.library_new_folder_prompt, ToolsMessages.library_new_folder);
        if (name == null) {
            return;
        }
        try {
            selectAfterReload(library.createFolder(folder.path, name));
        } catch (IOException e) {
            DBWorkbench.getPlatformUI().showError(ToolsMessages.library_new_folder, ToolsMessages.library_error_create_folder, e);
        }
    }

    private void duplicateSelected() {
        QueryLibraryItem item = getSelectedQuery();
        QueryLibrary.Folder folder = getTargetFolder();
        if (item == null || folder == null) {
            return;
        }
        // A query of a read-only root is copied to the first editable root
        Path target = folder.root.readOnly() ? null : folder.path;
        if (target == null) {
            for (QueryLibrary.Folder root : folders) {
                if (!root.root.readOnly()) {
                    target = root.path;
                    break;
                }
            }
        }
        if (target == null) {
            return;
        }
        try {
            QueryLibraryItem copy = library.duplicate(readCurrent(item), target);
            selectAfterReload(copy.getFile());
        } catch (IOException e) {
            DBWorkbench.getPlatformUI().showError(ToolsMessages.library_duplicate, ToolsMessages.library_error_duplicate, e);
        }
    }

    private void renameSelected() {
        DefaultMutableTreeNode node = getSelectedNode();
        Path path = getPath(node);
        if (node == null || path == null || library.isReadOnly(path) || node.getParent() == rootNode) {
            return;
        }
        try {
            if (node.getUserObject() instanceof QueryLibraryItem item) {
                String name = askName(ToolsMessages.library_rename, ToolsMessages.library_rename_query_prompt, item.getName());
                if (name != null && !name.equals(item.getName())) {
                    library.renameQuery(item, name);
                    selectAfterReload(library.resolveFile(readCurrent(item)));
                }
            } else if (node.getUserObject() instanceof QueryLibrary.Folder folder) {
                String name = askName(ToolsMessages.library_rename, ToolsMessages.library_rename_folder_prompt, folder.getName());
                if (name != null && !name.equals(folder.getName())) {
                    selectAfterReload(library.renameFolder(folder.path, name));
                }
            }
        } catch (IOException e) {
            DBWorkbench.getPlatformUI().showError(ToolsMessages.library_rename, NLS.bind(ToolsMessages.library_error_rename, path.getFileName()), e);
        }
    }

    private void deleteSelected() {
        DefaultMutableTreeNode node = getSelectedNode();
        Path path = getPath(node);
        if (node == null || path == null || library.isReadOnly(path) || node.getParent() == rootNode) {
            return;
        }
        String question = node.getUserObject() instanceof QueryLibraryItem item
            ? NLS.bind(ToolsMessages.library_confirm_delete_query, item.getName())
            : NLS.bind(ToolsMessages.library_confirm_delete_folder, path.getFileName());
        if (!SwingPlatformUI.confirmChange(host.getComponent(), question,
            ToolsMessages.library_delete, ToolsMessages.library_delete, JOptionPane.WARNING_MESSAGE)) {
            return;
        }
        try {
            library.delete(path);
        } catch (IOException e) {
            DBWorkbench.getPlatformUI().showError(ToolsMessages.library_delete, NLS.bind(ToolsMessages.library_error_delete, path.getFileName()), e);
        }
    }

    private void openFolder() {
        Path path = getPath(getSelectedNode());
        if (path == null) {
            return;
        }
        Path folder = Files.isDirectory(path) ? path : path.getParent();
        try {
            Desktop.getDesktop().open(folder.toFile());
        } catch (IOException | RuntimeException e) {
            DBWorkbench.getPlatformUI().showError(ToolsMessages.library_open_folder, NLS.bind(ToolsMessages.library_error_open_folder, folder), e);
        }
    }

    /**
     * Save As .sql…: the query's SQL without the header as a plain file, in the charset and line separator of its file.
     */
    private void saveSelectedAsSql() {
        QueryLibraryItem selected = getSelectedQuery();
        if (selected == null) {
            return;
        }
        QueryLibraryItem item = readCurrent(selected);
        Path file = library.resolveFile(item);
        SqlFileContent content = SqlFileContent.newFile(item.getSql());
        if (file != null && Files.isRegularFile(file)) {
            try {
                content = SqlFileContent.read(file).withText(item.getSql());
            } catch (IOException e) {
                log.debug("Can't read " + file, e);
            }
        }
        QueryLibraryEditor.exportSql(host.getComponent(), content, QueryLibraryFile.toFileName(item.getName()) + QueryLibraryFile.EXTENSION);
    }

    //////////////////////////////////////////////////////////
    // Export and import (.chromite-queries)

    @NotNull
    private static JFileChooser createArchiveChooser(@NotNull String title) {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(title);
        chooser.setFileFilter(new FileNameExtensionFilter(ToolsMessages.library_archive_filter, QueryLibraryArchive.EXTENSION.substring(1)));
        return chooser;
    }

    private void exportFolder() {
        DefaultMutableTreeNode node = getSelectedNode();
        if (node == null || !(node.getUserObject() instanceof QueryLibrary.Folder folder)) {
            return;
        }
        JFileChooser chooser = createArchiveChooser(ToolsMessages.library_export_title);
        chooser.setSelectedFile(new File(chooser.getCurrentDirectory(), QueryLibraryFile.toFileName(folder.getName()) + QueryLibraryArchive.EXTENSION));
        if (chooser.showSaveDialog(host.getComponent()) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path selected = chooser.getSelectedFile().toPath().toAbsolutePath().normalize();
        Path target = selected.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(QueryLibraryArchive.EXTENSION)
            ? selected : selected.resolveSibling(selected.getFileName() + QueryLibraryArchive.EXTENSION);
        if (Files.exists(target) && !SwingPlatformUI.confirmChange(host.getComponent(), NLS.bind(ToolsMessages.library_save_sql_exists, target.getFileName()),
            ToolsMessages.library_export_title, CoreMessages.common_replace, JOptionPane.WARNING_MESSAGE)) {
            return;
        }
        new AbstractJob("Export Query Library folder") {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                try {
                    int count = QueryLibraryArchive.export(folder.path, target);
                    SwingUtilities.invokeLater(() -> {
                        if (count == 0) {
                            JOptionPane.showMessageDialog(host.getComponent(), NLS.bind(ToolsMessages.library_export_empty, folder.getName()),
                                ToolsMessages.library_export_title, JOptionPane.INFORMATION_MESSAGE);
                        } else {
                            DBWorkbench.getPlatformUI().showNotification(ToolsMessages.library_export_title,
                                NLS.bind(ToolsMessages.library_export_done, count, target), false, null);
                        }
                    });
                } catch (IOException e) {
                    SwingUtilities.invokeLater(() -> DBWorkbench.getPlatformUI().showError(ToolsMessages.library_export_title,
                        NLS.bind(ToolsMessages.library_export_error, target), e));
                }
                return Status.OK_STATUS;
            }
        }.schedule();
    }

    /**
     * Import…: the queries of an archive into the selected folder. Queries whose id is in the library already are
     * overwritten, imported as copies or skipped, as the user answers (once for all if asked so).
     */
    private void importArchive() {
        QueryLibrary.Folder folder = getTargetFolder();
        if (folder == null || folder.root.readOnly()) {
            return;
        }
        JFileChooser chooser = createArchiveChooser(ToolsMessages.library_import_title);
        if (chooser.showOpenDialog(host.getComponent()) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path archive = chooser.getSelectedFile().toPath();
        new AbstractJob("Read Query Library archive") {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                try {
                    List<QueryLibraryArchive.Entry> entries = QueryLibraryArchive.read(archive, library);
                    SwingUtilities.invokeLater(() -> importEntries(folder, archive, entries));
                } catch (IOException | RuntimeException e) {
                    SwingUtilities.invokeLater(() -> DBWorkbench.getPlatformUI().showError(ToolsMessages.library_import_title,
                        NLS.bind(ToolsMessages.library_import_error, archive), e));
                }
                return Status.OK_STATUS;
            }
        }.schedule();
    }

    private void importEntries(@NotNull QueryLibrary.Folder folder, @NotNull Path archive, @NotNull List<QueryLibraryArchive.Entry> entries) {
        if (entries.isEmpty()) {
            JOptionPane.showMessageDialog(host.getComponent(), NLS.bind(ToolsMessages.library_import_empty, archive.getFileName()),
                ToolsMessages.library_import_title, JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        List<QueryLibraryArchive.Choice> choices = new ArrayList<>();
        int clashes = (int) entries.stream().filter(e -> e.existing() != null).count();
        QueryLibraryArchive.Choice forAll = null;
        for (QueryLibraryArchive.Entry entry : entries) {
            Path existing = entry.existing();
            if (existing == null) {
                choices.add(null);
                continue;
            }
            clashes--;
            boolean existingReadOnly = library.isReadOnly(existing);
            QueryLibraryArchive.Choice choice = forAll == QueryLibraryArchive.Choice.OVERWRITE && existingReadOnly ? null : forAll;
            if (choice == null) {
                JCheckBox allBox = new JCheckBox(NLS.bind(ToolsMessages.library_import_clash_all, clashes));
                JPanel message = new JPanel(new BorderLayout(0, 8));
                message.add(new JLabel(UiHtml.own(NLS.bind(
                    existingReadOnly ? ToolsMessages.library_import_clash_read_only : ToolsMessages.library_import_clash,
                    CommonUtils.escapeHtml(entry.item().getName()), CommonUtils.escapeHtml(existing.toString())))), BorderLayout.CENTER);
                if (clashes > 0) {
                    message.add(allBox, BorderLayout.SOUTH);
                }
                List<String> options = new ArrayList<>();
                List<QueryLibraryArchive.Choice> values = new ArrayList<>();
                if (!existingReadOnly) {
                    options.add(ToolsMessages.library_import_overwrite);
                    values.add(QueryLibraryArchive.Choice.OVERWRITE);
                }
                options.add(ToolsMessages.library_import_copy);
                values.add(QueryLibraryArchive.Choice.COPY);
                options.add(ToolsMessages.library_import_skip);
                values.add(QueryLibraryArchive.Choice.SKIP);
                options.add(ToolsMessages.button_cancel);
                int answer = JOptionPane.showOptionDialog(host.getComponent(), message, ToolsMessages.library_import_title,
                    JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, options.toArray(), options.get(values.indexOf(QueryLibraryArchive.Choice.COPY)));
                if (answer < 0 || answer >= values.size()) {
                    // Canceled: nothing is imported
                    return;
                }
                choice = values.get(answer);
                if (allBox.isSelected()) {
                    forAll = choice;
                }
            }
            choices.add(choice);
        }
        new AbstractJob("Import Query Library archive") {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                QueryLibraryArchive.Summary summary = QueryLibraryArchive.write(library, folder.path, entries, choices);
                SwingUtilities.invokeLater(() -> {
                    library.fireChanged();
                    String text = NLS.bind(ToolsMessages.library_import_done, new Object[]{summary.added(), summary.overwritten(),
                        summary.copied(), summary.skipped()});
                    if (summary.errors().isEmpty()) {
                        DBWorkbench.getPlatformUI().showNotification(ToolsMessages.library_import_title, text, false, null);
                    } else {
                        showOutput(ToolsMessages.library_import_title, text + "\n" + NLS.bind(ToolsMessages.library_import_failed, //$NON-NLS-1$
                            summary.errors().size()), String.join("\n", summary.errors()), JOptionPane.WARNING_MESSAGE); //$NON-NLS-1$
                    }
                });
                return Status.OK_STATUS;
            }
        }.schedule();
    }

    //////////////////////////////////////////////////////////
    // Git

    /**
     * Pull: gets the new commits and merges them. With commits on both sides it asks first, as that makes a merge commit (or
     * conflicts). Conflicts are not merged here: the conflicted files are marked in the tree and listed.
     *
     * <p>The merge takes exactly what was asked about: if another program changed the branch or what was fetched before the answer,
     * it gets the new commits and asks again.
     */
    private void pull() {
        QueryLibrary.Folder root = getSelectedRoot();
        if (root == null || root.workTree == null || gitRunning) {
            return;
        }
        Path workTree = root.workTree;
        runGit(ToolsMessages.library_git_pull, monitor -> pull(root, workTree, false));
    }

    /**
     * Gets the new commits and merges them, or asks first (job thread).
     *
     * @param again whether the repository changed after the question
     */
    @NotNull
    private Runnable pull(@NotNull QueryLibrary.Folder root, @NotNull Path workTree, boolean again) throws IOException {
        QueryLibraryGit.Status before = QueryLibraryGit.status(root.path, workTree);
        if (!before.conflicts().isEmpty()) {
            return () -> showConflicts(root, before, ""); //$NON-NLS-1$
        }
        if (QueryLibraryGit.isMerging(root.path)) {
            return () -> JOptionPane.showMessageDialog(host.getComponent(), NLS.bind(ToolsMessages.library_git_merging, root.getName()),
                ToolsMessages.library_git_pull, JOptionPane.WARNING_MESSAGE);
        }
        QueryLibraryGit.Result result = QueryLibraryGit.fetch(root.path);
        if (!result.ok()) {
            return () -> showOutput(ToolsMessages.library_git_pull, ToolsMessages.library_git_pull_failed, result.output(),
                JOptionPane.ERROR_MESSAGE);
        }
        fetcher.reached(root.path, workTree, before.branch());
        QueryLibraryGit.Incoming incoming = QueryLibraryGit.readIncoming(root.path);
        if (!incoming.isDiverged()) {
            return merge(root, workTree, incoming);
        }
        return () -> {
            String question = NLS.bind(ToolsMessages.library_git_merge_question, incoming.distance().behind(), incoming.distance().ahead());
            String[] options = {ToolsMessages.library_git_merge, ToolsMessages.button_cancel};
            if (JOptionPane.showOptionDialog(host.getComponent(), again ? ToolsMessages.library_git_merge_changed + "\n" + question : question, //$NON-NLS-1$
                ToolsMessages.library_git_pull, JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, options[0]) == 0) {
                runGit(ToolsMessages.library_git_pull, monitor -> incoming.equals(QueryLibraryGit.readIncoming(root.path))
                    ? merge(root, workTree, incoming) : pull(root, workTree, true));
            }
        };
    }

    /**
     * The merge of a Pull (job thread).
     */
    @NotNull
    private Runnable merge(
        @NotNull QueryLibrary.Folder root,
        @NotNull Path workTree,
        @NotNull QueryLibraryGit.Incoming incoming
    ) throws IOException {
        QueryLibraryGit.Result result = QueryLibraryGit.merge(root.path, incoming);
        QueryLibraryGit.Status status = QueryLibraryGit.status(root.path, workTree);
        return () -> {
            if (!status.conflicts().isEmpty()) {
                showConflicts(root, status, result.output());
            } else if (!result.ok()) {
                showOutput(ToolsMessages.library_git_pull, ToolsMessages.library_git_pull_failed, result.output(), JOptionPane.ERROR_MESSAGE);
            } else {
                DBWorkbench.getPlatformUI().showNotification(ToolsMessages.library_git_pull,
                    NLS.bind(ToolsMessages.library_git_pull_done, root.getName()), false, null);
            }
        };
    }

    private void showConflicts(@NotNull QueryLibrary.Folder root, @NotNull QueryLibraryGit.Status status, @NotNull String output) {
        showOutput(ToolsMessages.library_git_pull, NLS.bind(ToolsMessages.library_git_conflicts,
            describeFiles(root.path, status.conflicts())), output, JOptionPane.WARNING_MESSAGE);
    }

    /**
     * Cancel Merge: puts the folder back to before the Pull. What was resolved is lost, so it asks.
     */
    private void cancelMerge() {
        QueryLibrary.Folder root = getSelectedRoot();
        if (root == null || root.workTree == null || gitRunning) {
            return;
        }
        Path workTree = root.workTree;
        String[] options = {ToolsMessages.library_git_cancel_merge, ToolsMessages.library_git_keep_merging};
        if (JOptionPane.showOptionDialog(host.getComponent(), NLS.bind(ToolsMessages.library_git_cancel_merge_question, root.getName()),
            ToolsMessages.library_git_cancel_merge, JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[1]) != 0) {
            return;
        }
        runGit(ToolsMessages.library_git_cancel_merge, monitor -> {
            QueryLibraryGit.Result result = QueryLibraryGit.abortMerge(workTree);
            return () -> {
                if (!result.ok()) {
                    showOutput(ToolsMessages.library_git_cancel_merge, ToolsMessages.library_git_cancel_merge_failed, result.output(),
                        JOptionPane.ERROR_MESSAGE);
                }
            };
        });
    }

    /**
     * Switch Branch…: the files of the whole working copy change. Nothing is thrown away: changes that are not committed go along,
     * which it asks about, and Git refuses a switch that would overwrite one.
     */
    private void switchBranch() {
        QueryLibrary.Folder root = getSelectedRoot();
        String title = ToolsMessages.library_git_switch_title;
        if (root == null || root.workTree == null || gitRunning
            || !saveWindows(root.workTree, title, ToolsMessages.library_git_switch_unsaved, false)) {
            return;
        }
        Path workTree = root.workTree;
        runGit(title, monitor -> {
            QueryLibraryGit.Status status = QueryLibraryGit.status(workTree, workTree);
            int lone = status.branch() == null ? QueryLibraryGit.countLoneCommits(workTree) : 0;
            List<QueryLibraryGit.Branch> branches = QueryLibraryGit.readBranches(workTree);
            return () -> {
                QueryLibraryGit.Branch current = branches.stream().filter(QueryLibraryGit.Branch::current).findFirst().orElse(null);
                QueryLibraryGit.Branch branch = ObjectChooserDialog.choose(host.getComponent(), title, branches, current,
                    QueryLibraryGit.Branch::name, item -> null, ToolsMessages.library_git_switch_button, null);
                // Text can have been typed while the branches were read
                if (branch == null || branch.current() || !confirmSwitch(workTree, status, lone, branch)
                    || !saveWindows(workTree, title, ToolsMessages.library_git_switch_unsaved, false)) {
                    return;
                }
                runGit(title, m -> {
                    QueryLibraryGit.Result result = QueryLibraryGit.switchBranch(workTree, branch);
                    return () -> {
                        if (!result.ok()) {
                            showOutput(title, ToolsMessages.library_git_switch_failed, result.output(), JOptionPane.ERROR_MESSAGE);
                        }
                    };
                });
            };
        });
    }

    /**
     * Asks before a switch that does more than show other files: changes that are not committed, commits without a branch, active
     * schedules.
     */
    private boolean confirmSwitch(
        @NotNull Path workTree,
        @NotNull QueryLibraryGit.Status status,
        int loneCommits,
        @NotNull QueryLibraryGit.Branch branch
    ) {
        List<String> notes = new ArrayList<>();
        if (!status.changes().isEmpty()) {
            notes.add(NLS.bind(ToolsMessages.library_git_switch_changes, describeFiles(workTree, status.changes())));
        }
        if (loneCommits > 0) {
            notes.add(NLS.bind(ToolsMessages.library_git_switch_lone, loneCommits));
        }
        Map<String, QueryLibraryItem> queries = new HashMap<>();
        folders.stream().filter(folder -> workTree.equals(folder.workTree)).forEach(folder -> collectQueries(folder, queries));
        long schedules = queries.values().stream().filter(item -> item.getId() != null && item.getSchedule() != null
            && item.getSchedule().isEnabled() && QueryLibraryState.isScheduleActive(item)).count();
        if (schedules > 0) {
            notes.add(NLS.bind(ToolsMessages.library_git_switch_schedules, schedules));
        }
        if (notes.isEmpty()) {
            return true;
        }
        notes.add(NLS.bind(ToolsMessages.library_git_switch_question, branch.name()));
        String[] options = {ToolsMessages.library_git_switch_button, ToolsMessages.button_cancel};
        return JOptionPane.showOptionDialog(host.getComponent(), String.join("\n\n", notes), ToolsMessages.library_git_switch_title, //$NON-NLS-1$
            JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[0]) == 0;
    }

    /**
     * New Branch…: starts at the current commit, so no file changes. It is pushed by the next Commit &amp; Push.
     */
    private void createBranch() {
        QueryLibrary.Folder root = getSelectedRoot();
        if (root != null && root.workTree != null && !gitRunning) {
            createBranch(root, root.workTree, ""); //$NON-NLS-1$
        }
    }

    private void createBranch(@NotNull QueryLibrary.Folder root, @NotNull Path workTree, @NotNull String initial) {
        String title = ToolsMessages.library_git_new_branch_title;
        String current = root.git != null && root.git.branch() != null ? root.git.branch() : ToolsMessages.library_tree_git_detached;
        Object answer = JOptionPane.showInputDialog(host.getComponent(), NLS.bind(ToolsMessages.library_git_new_branch_name, current), title,
            JOptionPane.PLAIN_MESSAGE, null, null, initial);
        String name = CommonUtils.toString(answer).strip();
        if (name.isEmpty()) {
            return;
        }
        runGit(title, monitor -> {
            QueryLibraryGit.Result result = QueryLibraryGit.createBranch(workTree, name);
            return () -> {
                if (!result.ok()) {
                    showOutput(title, ToolsMessages.library_git_new_branch_failed, result.output(), JOptionPane.ERROR_MESSAGE);
                    createBranch(root, workTree, name);
                }
            };
        });
    }

    /**
     * Asks about the query windows of a folder with changes that are not saved: Git takes the files as they are on disk.
     *
     * @param question the text before the files
     * @param optional whether the command can go on without the changes
     * @return false if the command is not to go on
     */
    private boolean saveWindows(@NotNull Path path, @NotNull String title, @NotNull String question, boolean optional) {
        Path folder = path.toAbsolutePath().normalize();
        List<SqlEditorPanel> windows = host.getQueryWindows().stream()
            .filter(editor -> editor.isDirty() && editor.getFile() != null && editor.getFile().toAbsolutePath().normalize().startsWith(folder))
            .toList();
        if (windows.isEmpty()) {
            return true;
        }
        String[] options = optional
            ? new String[]{ToolsMessages.library_git_save_all, ToolsMessages.library_git_commit_without, ToolsMessages.button_cancel}
            : new String[]{ToolsMessages.library_git_save_all, ToolsMessages.button_cancel};
        int answer = JOptionPane.showOptionDialog(host.getComponent(), NLS.bind(question,
            describeFiles(folder, windows.stream().map(SqlEditorPanel::getFile).toList())), title,
            JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[0]);
        if (answer != 0) {
            return optional && answer == 1;
        }
        SqlEditorPanel active = host.getActiveQueryWindow();
        for (SqlEditorPanel editor : windows) {
            // In view, as saving may ask
            host.showQueryWindow(editor);
            if (!host.saveQueryWindow(editor)) {
                return false;
            }
        }
        if (active != null) {
            host.showQueryWindow(active);
        }
        return true;
    }

    /**
     * Create Git Repository: {@code git init} in the root. The address of a remote is asked for by the first Commit &amp; Push.
     */
    private void createRepository() {
        QueryLibrary.Folder root = getSelectedRoot();
        if (root == null || gitRunning) {
            return;
        }
        runGit(ToolsMessages.library_git_create, monitor -> {
            // A root that the repository around it ignores or does not track has no Git commands either
            Path enclosing = QueryLibraryGit.findWorkTree(root.path);
            String problem = !QueryLibraryGit.checkAvailable() ? ToolsMessages.library_git_missing
                : enclosing != null ? NLS.bind(ToolsMessages.library_git_inside, root.path, enclosing) : null;
            if (problem != null) {
                return () -> JOptionPane.showMessageDialog(host.getComponent(), problem, ToolsMessages.library_git_create, JOptionPane.WARNING_MESSAGE);
            }
            QueryLibraryGit.Result result = QueryLibraryGit.init(root.path);
            return () -> {
                if (!result.ok()) {
                    showOutput(ToolsMessages.library_git_create, ToolsMessages.library_git_create_failed, result.output(), JOptionPane.ERROR_MESSAGE);
                }
            };
        });
    }

    /**
     * Commit &amp; Push…: asks for a commit message (with the changed files), then commits the root's changes and
     * pushes. What would fail after the commit (no branch, a remote that can't take it) and a conflict that is not resolved stop it
     * before. Without a remote it asks for its address.
     */
    private void commitAndPush() {
        QueryLibrary.Folder root = getSelectedRoot();
        if (root == null || root.workTree == null || root.root.readOnly() || gitRunning
            || !saveWindows(root.path, ToolsMessages.library_git_commit_push_title, ToolsMessages.library_git_unsaved, true)) {
            return;
        }
        Path workTree = root.workTree;
        runGit(ToolsMessages.library_git_commit_push_title, monitor -> {
            QueryLibraryGit.Status status = QueryLibraryGit.status(root.path, workTree);
            boolean canPush = status.upstream() || QueryLibraryGit.hasDefaultRemote(root.path);
            boolean hasCommit = QueryLibraryGit.hasCommit(root.path);
            Map<QueryLibraryGit.Conflict, QueryLibraryGit.ConflictState> conflicts = new LinkedHashMap<>();
            for (QueryLibraryGit.Conflict conflict : QueryLibraryGit.conflicts(workTree)) {
                conflicts.put(conflict, QueryLibraryGit.examine(root.path, workTree, conflict));
            }
            return () -> {
                String problem = status.branch() == null ? ToolsMessages.library_git_no_branch : describeUnresolved(root.path, conflicts);
                if (problem != null) {
                    JOptionPane.showMessageDialog(host.getComponent(), problem, ToolsMessages.library_git_commit_push_title,
                        JOptionPane.WARNING_MESSAGE);
                    return;
                }
                Map<String, QueryLibraryGit.Choice> choices = askConflictChoices(conflicts);
                if (choices == null) {
                    return;
                }
                if (status.changes().isEmpty() && (status.upstream() ? status.ahead() == 0 : !hasCommit)) {
                    JOptionPane.showMessageDialog(host.getComponent(), ToolsMessages.library_git_nothing,
                        ToolsMessages.library_git_commit_push_title, JOptionPane.INFORMATION_MESSAGE);
                    return;
                }
                if (canPush) {
                    commitAndPush(root, workTree, status, choices, null);
                } else {
                    askRemote(root, "", address -> commitAndPush(root, workTree, status, choices, address)); //$NON-NLS-1$
                }
            };
        });
    }

    /**
     * Asks for the commit message, commits and pushes.
     *
     * @param address the remote to add before, or null if there is one. It is only kept if the push succeeds, as it can't be changed
     *                here
     */
    private void commitAndPush(
        @NotNull QueryLibrary.Folder root,
        @NotNull Path workTree,
        @NotNull QueryLibraryGit.Status status,
        @NotNull Map<String, QueryLibraryGit.Choice> choices,
        @Nullable String address
    ) {
        String message = askCommitMessage(root, status);
        if (message == null) {
            return;
        }
        runGit(ToolsMessages.library_git_commit_push_title, monitor -> {
            QueryLibraryGit.Result added = address == null ? null : QueryLibraryGit.addRemote(root.path, address);
            QueryLibraryGit.Result result = added != null && !added.ok() ? added
                : QueryLibraryGit.commitAndPush(root.path, workTree, message, status.upstream(), choices);
            if (result.ok()) {
                fetcher.reached(root.path, workTree, status.branch());
            } else if (added != null && added.ok()) {
                QueryLibraryGit.removeRemote(root.path);
            }
            return () -> {
                if (result.ok()) {
                    DBWorkbench.getPlatformUI().showNotification(ToolsMessages.library_git_commit_push_title,
                        NLS.bind(ToolsMessages.library_git_pushed, root.getName()), false, null);
                } else {
                    showOutput(ToolsMessages.library_git_commit_push_title, ToolsMessages.library_git_push_failed, result.output(),
                        JOptionPane.ERROR_MESSAGE);
                }
            };
        });
    }

    /**
     * Asks for the address of the remote repository and checks that it can take the commits of the root, before anything changes.
     */
    private void askRemote(@NotNull QueryLibrary.Folder root, @NotNull String initial, @NotNull Consumer<String> next) {
        Object answer = JOptionPane.showInputDialog(host.getComponent(), ToolsMessages.library_git_remote_address,
            NLS.bind(ToolsMessages.library_git_commit_title, root.getName()), JOptionPane.PLAIN_MESSAGE, null, null, initial);
        String address = CommonUtils.toString(answer).strip();
        if (address.isEmpty()) {
            return;
        }
        if (QueryLibraryGit.hasPassword(address)) {
            JOptionPane.showMessageDialog(host.getComponent(), ToolsMessages.library_git_address_password,
                ToolsMessages.library_git_commit_push_title, JOptionPane.WARNING_MESSAGE);
            askRemote(root, address, next);
            return;
        }
        runGit(ToolsMessages.library_git_commit_push_title, monitor -> {
            QueryLibraryGit.Result unknown = QueryLibraryGit.findUnknownBranches(root.path, address);
            return () -> {
                if (!unknown.ok()) {
                    showOutput(ToolsMessages.library_git_commit_push_title, ToolsMessages.library_git_remote_failed, unknown.output(),
                        JOptionPane.ERROR_MESSAGE);
                    askRemote(root, address, next);
                } else if (!unknown.output().isEmpty()) {
                    JOptionPane.showMessageDialog(host.getComponent(), ToolsMessages.library_git_remote_not_empty,
                        ToolsMessages.library_git_commit_push_title, JOptionPane.WARNING_MESSAGE);
                } else {
                    next.accept(address);
                }
            };
        });
    }

    /**
     * The conflicts that have to be edited first, or null: those with markers, and those outside the root, which Chromite
     * does not change.
     */
    @Nullable
    private static String describeUnresolved(
        @NotNull Path root,
        @NotNull Map<QueryLibraryGit.Conflict, QueryLibraryGit.ConflictState> conflicts
    ) {
        List<Path> marked = new ArrayList<>();
        List<Path> outside = new ArrayList<>();
        conflicts.forEach((conflict, state) -> {
            if (state == QueryLibraryGit.ConflictState.MARKERS) {
                marked.add(conflict.file());
            } else if (state == QueryLibraryGit.ConflictState.OUTSIDE) {
                outside.add(conflict.file());
            }
        });
        if (!marked.isEmpty()) {
            return NLS.bind(ToolsMessages.library_git_unresolved, describeFiles(root, marked));
        }
        return outside.isEmpty() ? null : NLS.bind(ToolsMessages.library_git_conflicts_outside, describeFiles(root, outside));
    }

    /**
     * Asks for each conflict without markers which version, or whether the file, stays. Nothing is changed here.
     *
     * @return how to resolve all conflicts, by their path, or null if canceled
     */
    @Nullable
    private Map<String, QueryLibraryGit.Choice> askConflictChoices(@NotNull Map<QueryLibraryGit.Conflict, QueryLibraryGit.ConflictState> conflicts) {
        Map<String, QueryLibraryGit.Choice> choices = new HashMap<>();
        for (Map.Entry<QueryLibraryGit.Conflict, QueryLibraryGit.ConflictState> entry : conflicts.entrySet()) {
            QueryLibraryGit.Conflict conflict = entry.getKey();
            QueryLibraryGit.Choice choice = QueryLibraryGit.Choice.KEEP;
            if (entry.getValue() != QueryLibraryGit.ConflictState.RESOLVED) {
                boolean versions = entry.getValue() == QueryLibraryGit.ConflictState.CHOOSE_VERSION;
                String question = versions ? ToolsMessages.library_git_choose_version
                    : conflict.mine() != null ? ToolsMessages.library_git_choose_file_mine : ToolsMessages.library_git_choose_file_theirs;
                String[] options = versions
                    ? new String[]{ToolsMessages.library_git_use_mine, ToolsMessages.library_git_use_theirs, ToolsMessages.button_cancel}
                    : new String[]{ToolsMessages.library_git_keep_file, ToolsMessages.library_git_delete_file, ToolsMessages.button_cancel};
                int answer = JOptionPane.showOptionDialog(host.getComponent(), NLS.bind(question, conflict.path()),
                    ToolsMessages.library_git_commit_push_title, JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, options[2]);
                if (answer != 0 && answer != 1) {
                    return null;
                }
                if (answer == 1) {
                    choice = versions ? QueryLibraryGit.Choice.THEIRS : QueryLibraryGit.Choice.DELETE;
                }
            }
            choices.put(conflict.path(), choice);
        }
        return choices;
    }

    @Nullable
    private String askCommitMessage(@NotNull QueryLibrary.Folder root, @NotNull QueryLibraryGit.Status status) {
        JTextArea messageArea = new WrappingNote.MessageArea(ToolsMessages.library_git_default_message, 3, 50);
        messageArea.setLineWrap(true);
        messageArea.setWrapStyleWord(true);
        messageArea.selectAll();
        JTextArea filesArea = new JTextArea(status.changes().isEmpty() ? ToolsMessages.library_git_no_changes
            : describeFiles(root.path, status.changes()), 8, 50);
        filesArea.setEditable(false);
        JPanel panel = new JPanel(new BorderLayout(0, 6));
        JPanel top = new JPanel(new BorderLayout(0, 4));
        top.add(new JLabel(ToolsMessages.library_git_message), BorderLayout.NORTH);
        top.add(new JScrollPane(messageArea), BorderLayout.CENTER);
        panel.add(top, BorderLayout.NORTH);
        JPanel files = new JPanel(new BorderLayout(0, 4));
        files.add(new JLabel(NLS.bind(ToolsMessages.library_git_changes, status.changes().size())), BorderLayout.NORTH);
        files.add(new JScrollPane(filesArea), BorderLayout.CENTER);
        panel.add(files, BorderLayout.CENTER);
        JLabel hint = new JLabel(ToolsMessages.library_git_credentials_hint);
        hint.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        panel.add(hint, BorderLayout.SOUTH);
        while (true) {
            if (JOptionPane.showConfirmDialog(host.getComponent(), panel, NLS.bind(ToolsMessages.library_git_commit_title, root.getName()),
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
                return null;
            }
            if (!messageArea.getText().isBlank()) {
                return messageArea.getText().strip();
            }
        }
    }

    /**
     * A git step that runs in a job and then finishes on the EDT; the tree is read again afterwards.
     */
    private interface GitTask {
        @NotNull
        Runnable run(@NotNull DBRProgressMonitor monitor) throws IOException;
    }

    /**
     * Whether a question is open, of a Git command or any other.
     */
    private static boolean isDialogOpen() {
        for (Window window : Window.getWindows()) {
            if (window instanceof Dialog dialog && dialog.isModal() && dialog.isShowing()) {
                return true;
            }
        }
        return false;
    }

    /**
     * The windows of SQL files below a working copy that were opened from the disk. Those of queries notice a change when the
     * library is read ({@link QueryLibraryEditor#libraryRead}).
     */
    @NotNull
    private Map<SqlEditorPanel, Path> getFileWindows() {
        List<Path> workTrees = folders.stream().filter(folder -> folder.workTree != null)
            .map(folder -> folder.workTree.toAbsolutePath().normalize()).toList();
        Map<SqlEditorPanel, Path> windows = new LinkedHashMap<>();
        for (SqlEditorPanel window : host.getQueryWindows()) {
            Path file = window.getFile();
            if (window.getExtension() == null && file != null && workTrees.stream().anyMatch(file.toAbsolutePath().normalize()::startsWith)) {
                windows.put(window, file);
            }
        }
        return windows;
    }

    /**
     * The files of windows; one that is missing or can't be read has no entry.
     */
    @NotNull
    private static Map<SqlEditorPanel, byte[]> readFiles(@NotNull Map<SqlEditorPanel, Path> windows) {
        Map<SqlEditorPanel, byte[]> files = new HashMap<>();
        windows.forEach((window, file) -> {
            try {
                files.put(window, Files.readAllBytes(file));
            } catch (IOException e) {
                log.debug("Can't read " + file, e);
            }
        });
        return files;
    }

    private static void fileChanged(@NotNull SqlEditorPanel window, @Nullable byte[] bytes) {
        if (bytes == null && Files.exists(window.getFile())) {
            // Can't be read just now
            return;
        }
        try {
            window.fileChanged(bytes != null ? SqlFileContent.parse(bytes) : null);
        } catch (IOException e) {
            log.debug("Can't show " + window.getFile() + " again", e);
        }
    }

    private void runGit(@NotNull String title, @NotNull GitTask task) {
        gitRunning = true;
        updateActions();
        Map<SqlEditorPanel, Path> windows = getFileWindows();
        new AbstractJob("Query Library: " + title) { //$NON-NLS-1$
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                Runnable finish;
                fetcher.interrupt();
                Map<SqlEditorPanel, byte[]> before = readFiles(windows);
                try {
                    finish = task.run(monitor);
                } catch (IOException e) {
                    finish = () -> DBWorkbench.getPlatformUI().showError(title, ToolsMessages.library_git_failed, e);
                }
                Runnable done = finish;
                Map<SqlEditorPanel, byte[]> after = readFiles(windows);
                SwingUtilities.invokeLater(() -> {
                    gitRunning = false;
                    reload();
                    windows.forEach((window, file) -> {
                        if (!Arrays.equals(before.get(window), after.get(window)) && file.equals(window.getFile())) {
                            fileChanged(window, after.get(window));
                        }
                    });
                    done.run();
                });
                return Status.OK_STATUS;
            }
        }.schedule();
    }

    /**
     * Files relative to the root, one per line (at most 50).
     */
    @NotNull
    private static String describeFiles(@NotNull Path root, @NotNull Collection<Path> files) {
        Path base = root.toAbsolutePath().normalize();
        StringBuilder text = new StringBuilder();
        int count = 0;
        for (Path file : files) {
            if (count++ == 50) {
                text.append("…\n"); //$NON-NLS-1$
                break;
            }
            Path normalized = file.toAbsolutePath().normalize();
            text.append(normalized.startsWith(base) ? base.relativize(normalized) : normalized).append('\n');
        }
        return text.toString().strip();
    }

    /**
     * A message with the output of a command below it (scrollable).
     */
    private void showOutput(@NotNull String title, @NotNull String message, @NotNull String output, int messageType) {
        showOutput(host.getComponent(), title, message, output, messageType);
    }

    static void showOutput(
        @NotNull Component parent,
        @NotNull String title,
        @NotNull String message,
        @NotNull String output,
        int messageType
    ) {
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        JTextArea messageArea = new JTextArea(message);
        messageArea.setEditable(false);
        messageArea.setOpaque(false);
        panel.add(messageArea, BorderLayout.NORTH);
        if (!output.isBlank()) {
            JTextArea outputArea = new JTextArea(output.strip(), Math.min(15, (int) output.strip().lines().count() + 1), 70);
            outputArea.setEditable(false);
            outputArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, outputArea.getFont().getSize()));
            panel.add(new JScrollPane(outputArea), BorderLayout.CENTER);
        }
        JOptionPane.showMessageDialog(parent, panel, title, messageType);
    }

    private void editRoots() {
        List<QueryLibrary.Root> roots = QueryLibraryRootsDialog.open(host.getComponent(), library.getRoots());
        if (roots != null) {
            library.setRoots(roots);
        }
    }

    /**
     * Query &gt; Save to Query Library…: the selection of the active query window (or its whole text) as a new query
     * in a folder, with the window's connection as its target.
     */
    private void saveActiveWindow() {
        SqlEditorPanel editor = host.getActiveQueryWindow();
        if (editor == null) {
            JOptionPane.showMessageDialog(host.getComponent(), ToolsMessages.library_save_error_no_window, ToolsMessages.library_save_title,
                JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        String selection = editor.getSelectedSentText();
        String sql = !CommonUtils.isEmpty(selection) && !selection.isBlank() ? selection : editor.getContent().text();
        if (sql.isBlank()) {
            JOptionPane.showMessageDialog(host.getComponent(), ToolsMessages.library_save_error_empty, ToolsMessages.library_save_title,
                JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        List<QueryLibrary.Folder> writableFolders = new ArrayList<>();
        for (QueryLibrary.Folder folder : folders) {
            collectWritableFolders(folder, writableFolders);
        }
        if (writableFolders.isEmpty()) {
            JOptionPane.showMessageDialog(host.getComponent(), ToolsMessages.library_save_error_no_root, ToolsMessages.library_save_title,
                JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        String fileName = editor.getFileName();
        String suggestedName = fileName.toLowerCase(Locale.ROOT).endsWith(QueryLibraryFile.EXTENSION)
            ? fileName.substring(0, fileName.length() - QueryLibraryFile.EXTENSION.length()) : fileName;
        JTextField nameField = new JTextField(suggestedName, 28);
        JTextField descriptionField = new JTextField(28);
        JComboBox<QueryLibrary.Folder> folderCombo = new JComboBox<>(writableFolders.toArray(new QueryLibrary.Folder[0]));
        folderCombo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value instanceof QueryLibrary.Folder folder) {
                    setText(describeFolder(folder));
                    setIcon(UiIcons.get(folder.path.equals(folder.root.path()) ? "library" : "folder")); //$NON-NLS-1$ //$NON-NLS-2$
                }
                return this;
            }
        });
        QueryLibrary.Folder selectedFolder = getTargetFolder();
        if (selectedFolder != null && writableFolders.contains(selectedFolder)) {
            folderCombo.setSelectedItem(selectedFolder);
        }
        DBPDataSourceContainer connection = editor.getDataSourceContainer();
        JCheckBox targetBox = new JCheckBox(connection != null ? NLS.bind(ToolsMessages.library_save_run_on_default, connection.getName())
            : ToolsMessages.library_save_run_on_current,
            connection != null);
        targetBox.setEnabled(connection != null);

        JPanel form = new JPanel(new GridBagLayout());
        addFormRow(form, 0, ToolsMessages.library_field_name, nameField);
        addFormRow(form, 1, ToolsMessages.library_field_description, descriptionField);
        addFormRow(form, 2, ToolsMessages.library_field_folder, folderCombo);
        addFormRow(form, 3, null, targetBox);
        while (true) {
            if (JOptionPane.showConfirmDialog(host.getComponent(), form, ToolsMessages.library_save_title, JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
                return;
            }
            if (!nameField.getText().isBlank()) {
                break;
            }
            JOptionPane.showMessageDialog(host.getComponent(), ToolsMessages.library_error_enter_name, ToolsMessages.library_save_title,
                JOptionPane.INFORMATION_MESSAGE);
        }
        QueryLibraryItem item = QueryLibraryItem.create(nameField.getText().strip(), sql);
        item.setDescription(descriptionField.getText().strip());
        if (connection != null && targetBox.isSelected()) {
            item.setTargetMode(QueryLibraryItem.TargetMode.CONNECTION);
            item.setTarget(connection.getId(), connection.getName());
        }
        item.getParameters().addAll(QueryParameterDefinitionsDialog.merge(List.of(), QueryParameterBinder.detect(connection, sql)));
        QueryLibrary.Folder folder = (QueryLibrary.Folder) folderCombo.getSelectedItem();
        try {
            library.createQuery(folder != null ? folder.path : writableFolders.getFirst().path, item);
        } catch (IOException e) {
            DBWorkbench.getPlatformUI().showError(ToolsMessages.library_save_title, ToolsMessages.library_error_save, e);
            return;
        }
        if (showWindow != null) {
            showWindow.run();
        }
        selectAfterReload(item.getFile());
    }

    @NotNull
    private static String describeFolder(@NotNull QueryLibrary.Folder folder) {
        Path relative = folder.root.path().relativize(folder.path);
        String rest = relative.toString().replace(File.separatorChar, '/');
        return rest.isEmpty() ? folder.root.name() : folder.root.name() + " / " + rest.replace("/", " / "); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    private static void collectWritableFolders(@NotNull QueryLibrary.Folder folder, @NotNull List<QueryLibrary.Folder> result) {
        if (folder.root.readOnly()) {
            return;
        }
        result.add(folder);
        folder.folders.forEach(f -> collectWritableFolders(f, result));
    }

    private static void addFormRow(@NotNull JPanel form, int row, @Nullable String label, @NotNull JComponent control) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = row;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(0, 0, 6, 8);
        if (label != null) {
            c.gridx = 0;
            form.add(new JLabel(label), c);
        }
        c.gridx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        form.add(control, c);
    }

    @Nullable
    private String askName(@NotNull String title, @NotNull String message, @NotNull String initial) {
        Object input = JOptionPane.showInputDialog(host.getComponent(), message, title, JOptionPane.PLAIN_MESSAGE, null, null, initial);
        if (input == null) {
            return null;
        }
        String name = input.toString().strip();
        return name.isEmpty() ? null : name;
    }

    /**
     * Selects a file or folder once the tree has been read again (changes reload it through the library listener).
     */
    private void selectAfterReload(@Nullable Path path) {
        if (path == null) {
            return;
        }
        int serial = loadSerial;
        String key = path.toString();
        // The reload started by the change finishes later; poll a few times on the EDT
        Timer timer = new Timer(100, null);
        int[] attempts = {0};
        timer.addActionListener(e -> {
            attempts[0]++;
            if (loadSerial != serial || attempts[0] > 30) {
                List<DefaultMutableTreeNode> nodes = new ArrayList<>();
                collectNodes(rootNode, nodes);
                for (DefaultMutableTreeNode node : nodes) {
                    if (key.equals(getKey(node))) {
                        TreePath treePath = new TreePath(node.getPath());
                        tree.setSelectionPath(treePath);
                        tree.scrollPathToVisible(treePath);
                        tree.requestFocusInWindow();
                        timer.stop();
                        return;
                    }
                }
                if (attempts[0] > 30) {
                    timer.stop();
                }
            }
        });
        timer.start();
    }

    //////////////////////////////////////////////////////////
    // Drag and drop

    @Nullable
    private static DataFlavor createPathFlavor() {
        try {
            return new DataFlavor(DataFlavor.javaJVMLocalObjectMimeType + ";class=java.nio.file.Path", "Query Library item", //$NON-NLS-1$
                Path.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            log.error("No Path flavor", e);
            return null;
        }
    }

    /**
     * Moves queries and folders between folders; copies {@code .sql} files dropped from the file manager.
     */
    private final class LibraryTransferHandler extends TransferHandler {
        @Override
        public int getSourceActions(JComponent c) {
            return MOVE;
        }

        @Nullable
        @Override
        protected Transferable createTransferable(JComponent c) {
            DefaultMutableTreeNode node = getSelectedNode();
            Path path = getPath(node);
            if (node == null || path == null || node.getParent() == rootNode || library.isReadOnly(path) || PATH_FLAVOR == null) {
                return null;
            }
            return new Transferable() {
                @Override
                public DataFlavor[] getTransferDataFlavors() {
                    return new DataFlavor[]{PATH_FLAVOR};
                }

                @Override
                public boolean isDataFlavorSupported(DataFlavor flavor) {
                    return PATH_FLAVOR.equals(flavor);
                }

                @NotNull
                @Override
                public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException {
                    if (!isDataFlavorSupported(flavor)) {
                        throw new UnsupportedFlavorException(flavor);
                    }
                    return path;
                }
            };
        }

        @Override
        public boolean canImport(TransferSupport support) {
            if (!support.isDrop() || (!support.isDataFlavorSupported(DataFlavor.javaFileListFlavor)
                && (PATH_FLAVOR == null || !support.isDataFlavorSupported(PATH_FLAVOR)))) {
                return false;
            }
            Path target = getDropFolder(support);
            return target != null && !library.isReadOnly(target);
        }

        @Override
        public boolean importData(TransferSupport support) {
            if (!canImport(support)) {
                return false;
            }
            Path target = getDropFolder(support);
            if (target == null) {
                return false;
            }
            try {
                if (PATH_FLAVOR != null && support.isDataFlavorSupported(PATH_FLAVOR)) {
                    Path source = (Path) support.getTransferable().getTransferData(PATH_FLAVOR);
                    selectAfterReload(library.move(source, target));
                    return true;
                }
                List<?> files = (List<?>) support.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                for (Object file : files) {
                    if (file instanceof File sqlFile && sqlFile.getName().toLowerCase(Locale.ROOT).endsWith(QueryLibraryFile.EXTENSION)) {
                        Path copy = QueryLibrary.uniquePath(target, sqlFile.getName().substring(0,
                            sqlFile.getName().length() - QueryLibraryFile.EXTENSION.length()), QueryLibraryFile.EXTENSION);
                        Files.copy(sqlFile.toPath(), copy);
                    }
                }
                library.fireChanged();
                return true;
            } catch (UnsupportedFlavorException | IOException e) {
                DBWorkbench.getPlatformUI().showError(ToolsMessages.library_move_title, ToolsMessages.library_error_move, e);
                return false;
            }
        }

        @Nullable
        private Path getDropFolder(@NotNull TransferSupport support) {
            if (!(support.getDropLocation() instanceof JTree.DropLocation location) || location.getPath() == null) {
                return null;
            }
            Object node = location.getPath().getLastPathComponent();
            Object userObject = node instanceof DefaultMutableTreeNode treeNode ? treeNode.getUserObject() : null;
            if (userObject instanceof QueryLibrary.Folder folder) {
                return folder.path;
            }
            if (userObject instanceof QueryLibraryItem item && item.getFile() != null) {
                return item.getFile().getParent();
            }
            return null;
        }
    }

    //////////////////////////////////////////////////////////
    // Look

    /**
     * The tree with a rounded background on the row under the mouse (as Object Explorer); also the tree of the Scripts
     * tool window ({@link ScriptsPanel}).
     */
    static final class LibraryTree extends JTree {
        /**
         * Logical pixels repainted above and below a row whose hover changes. At a display scale above 100% the
         * anti-aliased, stroke-normalized hover shape reaches into a device pixel row next to its row; repainting only
         * the row bounds left that pixel row in the hover color (an afterimage when the mouse moved up at 150%, either
         * way at 125%). One logical pixel is at least one device pixel.
         */
        private static final int HOVER_REPAINT_MARGIN = 1;

        private int hoverRow = -1;

        LibraryTree(@NotNull DefaultTreeModel model) {
            super(model);
            MouseAdapter hoverListener = new MouseAdapter() {
                @Override
                public void mouseMoved(MouseEvent e) {
                    setHoverRow(getRowAtY(e.getY()));
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    setHoverRow(-1);
                }
            };
            addMouseListener(hoverListener);
            addMouseMotionListener(hoverListener);
        }

        private int getRowAtY(int y) {
            int row = getClosestRowForLocation(0, y);
            Rectangle bounds = row >= 0 ? getRowBounds(row) : null;
            return bounds != null && y >= bounds.y && y < bounds.y + bounds.height ? row : -1;
        }

        private void setHoverRow(int row) {
            if (row != hoverRow) {
                repaintRow(hoverRow);
                hoverRow = row;
                repaintRow(row);
            }
        }

        private void repaintRow(int row) {
            Rectangle bounds = row >= 0 ? getRowBounds(row) : null;
            if (bounds != null) {
                repaint(0, bounds.y - HOVER_REPAINT_MARGIN, getWidth(), bounds.height + 2 * HOVER_REPAINT_MARGIN);
            }
        }

        @Override
        protected void paintComponent(Graphics g) {
            if (ui == null) {
                return;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                if (isOpaque()) {
                    g2.setColor(getBackground());
                    g2.fillRect(0, 0, getWidth(), getHeight());
                }
                Rectangle bounds = hoverRow >= 0 && hoverRow < getRowCount() && !isRowSelected(hoverRow) ? getRowBounds(hoverRow) : null;
                Color color = UIManager.getColor("Chromite.Tree.hoverBackground"); //$NON-NLS-1$
                if (bounds != null && color != null) {
                    Insets selectionInsets = UIManager.getInsets("Tree.selectionInsets"); //$NON-NLS-1$
                    Insets insets = UIScale.scale(selectionInsets != null ? selectionInsets : new Insets(0, 0, 0, 0));
                    float arc = UIScale.scale((float) UIManager.getInt("Tree.selectionArc")); //$NON-NLS-1$
                    Object[] oldHints = FlatUIUtils.setRenderingHints(g2);
                    g2.setColor(color);
                    g2.fill(new RoundRectangle2D.Float(insets.left, bounds.y + insets.top, getWidth() - insets.left - insets.right,
                        bounds.height - insets.top - insets.bottom, arc, arc));
                    FlatUIUtils.resetRenderingHints(g2, oldHints);
                }
                ui.paint(g2, this);
            } finally {
                g2.dispose();
            }
        }
    }

    /**
     * Roots (library icon, "read-only"), folders, queries (name, target connection as secondary text, description and
     * file as tool tip). A query with an unseen alert has a red dot, and so has a collapsed folder that contains one.
     */
    private static final class LibraryCellRenderer extends DefaultTreeCellRenderer {
        private static final DateTimeFormatter CHECK_TIME = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT);

        @Nullable
        private String secondaryText;

        @Override
        public Component getTreeCellRendererComponent(JTree tree, Object value, boolean selected, boolean expanded, boolean leaf, int row, boolean hasFocus) {
            super.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, hasFocus);
            setIconTextGap(UiSizes.get(UiSizes.TREE_ICON_TEXT_GAP));
            secondaryText = null;
            Object userObject = value instanceof DefaultMutableTreeNode node ? node.getUserObject() : null;
            if (userObject instanceof QueryLibrary.Folder folder) {
                boolean root = folder.path.equals(folder.root.path());
                setText(folder.getName());
                Icon icon = UiIcons.get(root ? "library" : expanded ? "folder-open" : "folder"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                // An alert inside a collapsed folder still shows
                setIcon(!expanded && hasAlert((DefaultMutableTreeNode) value) ? UiIcons.withStatusDot(icon, UiIcons.Status.ERROR) : icon);
                setToolTipText(root && folder.git != null && folder.git.upstream() && folder.remote != null
                    ? describeRemote(folder.path, folder.remote) : folder.path.toString());
                if (root && folder.missing) {
                    secondaryText = ToolsMessages.library_tree_folder_missing;
                } else if (root) {
                    List<String> parts = new ArrayList<>();
                    if (folder.root.readOnly()) {
                        parts.add(ToolsMessages.library_tree_read_only);
                    }
                    if (folder.git != null) {
                        parts.add(describeGit(folder.git));
                        if (folder.merging && folder.git.conflicts().isEmpty()) {
                            parts.add(ToolsMessages.library_tree_git_merging);
                        }
                        if (folder.git.upstream() && folder.remote != null && folder.remote.getProblem() != null) {
                            parts.add(ToolsMessages.library_tree_git_fetch_failed);
                        }
                    }
                    secondaryText = parts.isEmpty() ? null : String.join(" · ", parts); //$NON-NLS-1$
                }
            } else if (userObject instanceof QueryLibraryItem item) {
                setText(item.getName());
                Icon icon = UiIcons.get("library-query"); //$NON-NLS-1$
                boolean conflict = isConflicted((DefaultMutableTreeNode) value, item);
                QueryLibrarySchedule schedule = item.getSchedule();
                String problem = schedule != null ? schedule.getProblem() : null;
                // A scheduled run met its condition and nobody has looked at it yet; a merge conflict and a schedule that
                // can't be read wait for the user
                setIcon(conflict || problem != null ? UiIcons.withStatusDot(icon, UiIcons.Status.WARNING)
                    : item.getId() != null && QueryLibraryState.hasAlert(item) ? UiIcons.withStatusDot(icon, UiIcons.Status.ERROR) : icon);
                String description = item.getDescription();
                setToolTipText(UiHtml.own("<html>" + (description != null ? CommonUtils.escapeHtml(description) + "<br>" : "") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    + CommonUtils.escapeHtml(String.valueOf(item.getFile()))
                    + (conflict ? "<br>" + CommonUtils.escapeHtml(ToolsMessages.library_tree_conflict_tip) : "") //$NON-NLS-1$ //$NON-NLS-2$
                    + (problem != null ? "<br>" + CommonUtils.escapeHtml(problem) : "") + "</html>")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                if (conflict) {
                    secondaryText = ToolsMessages.library_tree_conflict;
                } else if (item.getTargetMode() == QueryLibraryItem.TargetMode.CONNECTION) {
                    secondaryText = item.getTargetName();
                } else if (item.getTargetMode() == QueryLibraryItem.TargetMode.ASK) {
                    secondaryText = ToolsMessages.library_tree_ask;
                }
                if (schedule != null && schedule.isEnabled()
                    && (problem != null || item.getId() != null && QueryLibraryState.isScheduleActive(item))) {
                    secondaryText = (secondaryText != null ? secondaryText + " · " : "") + schedule.describe(); //$NON-NLS-1$ //$NON-NLS-2$
                }
            }
            return this;
        }

        /**
         * Branch, ahead and behind the upstream (as of the last fetch), conflicts: "main ↑1 ↓2 · 1 conflict".
         */
        @NotNull
        private static String describeGit(@NotNull QueryLibraryGit.Status git) {
            StringBuilder text = new StringBuilder(git.branch() != null ? git.branch() : ToolsMessages.library_tree_git_detached);
            if (git.ahead() > 0) {
                text.append(" ↑").append(git.ahead()); //$NON-NLS-1$
            }
            if (git.behind() > 0) {
                text.append(" ↓").append(git.behind()); //$NON-NLS-1$
            }
            if (!git.conflicts().isEmpty()) {
                text.append(" · ").append(NLS.bind(ToolsMessages.library_tree_git_conflicts, git.conflicts().size())); //$NON-NLS-1$
            }
            return text.toString();
        }

        /**
         * The tool tip of a root: when the number of commits to pull was right, and why it may not be now.
         */
        @NotNull
        private static String describeRemote(@NotNull Path path, @NotNull QueryLibraryFetcher.State remote) {
            StringBuilder text = new StringBuilder("<html>").append(CommonUtils.escapeHtml(path.toString())).append("<br>"); //$NON-NLS-1$ //$NON-NLS-2$
            text.append(CommonUtils.escapeHtml(remote.getSucceeded() == null ? ToolsMessages.library_git_not_checked
                : NLS.bind(ToolsMessages.library_git_checked, CHECK_TIME.format(remote.getSucceeded()))));
            if (remote.getProblem() != null) {
                text.append("<br>").append(CommonUtils.escapeHtml(NLS.bind(ToolsMessages.library_git_check_failed, remote.getProblem()))); //$NON-NLS-1$
            }
            return UiHtml.own(text.append("</html>").toString()); //$NON-NLS-1$
        }

        /**
         * Whether the query's file has a merge conflict in the Git working copy of its root.
         */
        private static boolean isConflicted(@NotNull DefaultMutableTreeNode node, @NotNull QueryLibraryItem item) {
            TreeNode[] path = node.getPath();
            if (path.length < 2 || item.getFile() == null
                || !(((DefaultMutableTreeNode) path[1]).getUserObject() instanceof QueryLibrary.Folder root) || root.git == null) {
                return false;
            }
            return root.git.conflicts().contains(item.getFile().toAbsolutePath().normalize());
        }

        private static boolean hasAlert(@NotNull DefaultMutableTreeNode node) {
            for (int i = 0; i < node.getChildCount(); i++) {
                DefaultMutableTreeNode child = (DefaultMutableTreeNode) node.getChildAt(i);
                if (child.getUserObject() instanceof QueryLibraryItem item ? item.getId() != null && QueryLibraryState.hasAlert(item) : hasAlert(child)) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public Dimension getPreferredSize() {
            Dimension size = super.getPreferredSize();
            if (size != null && secondaryText != null) {
                size.width += UiSizes.get(UiSizes.TREE_SECONDARY_GAP) + getFontMetrics(getFont()).stringWidth(secondaryText);
            }
            return size;
        }

        @Override
        public void paint(Graphics g) {
            super.paint(g);
            if (secondaryText == null) {
                return;
            }
            FontMetrics metrics = getFontMetrics(getFont());
            Icon icon = getIcon();
            Insets insets = getInsets();
            int x = insets.left + (icon != null ? icon.getIconWidth() + getIconTextGap() : 0)
                + metrics.stringWidth(CommonUtils.notEmpty(getText())) + UiSizes.get(UiSizes.TREE_SECONDARY_GAP);
            int y = insets.top + (getHeight() - insets.top - insets.bottom - metrics.getHeight()) / 2 + metrics.getAscent();
            Color color = UIManager.getColor("Chromite.secondaryForeground"); //$NON-NLS-1$
            g.setColor(color != null ? color : getForeground());
            g.setFont(getFont());
            FlatUIUtils.drawString(this, g, secondaryText, x, y);
        }
    }
}
