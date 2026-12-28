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
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.ErdMessages;
import com.seizia.chromite.ui.swing.internal.ObjectExplorerMessages;
import com.seizia.chromite.ui.swing.internal.QueryDesignerMessages;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPObjectWithLongId;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.navigator.DBNDataSource;
import com.seizia.chromite.model.navigator.DBNDatabaseNode;
import com.seizia.chromite.model.navigator.DBNEvent;
import com.seizia.chromite.model.navigator.DBNNode;
import com.seizia.chromite.model.navigator.DBNUtils;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.PrefUtils;
import org.jkiss.utils.CommonUtils;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Object Explorer "View Diagram" 문서 탭: 스키마의 테이블 또는 테이블과 관련 테이블의 ER 다이어그램.
 *
 * 설계:
 * <ul>
 *     <li>SWT의 "View Diagram"(ViewDiagramHandler → ERDEditorEmbedded)에 해당한다. SWT는 GEF 편집기라 쓸 수 없어
 *     모델({@link ErdDiagramModel}, model.erd 번들) 위에 Java2D 캔버스({@link ErdCanvas})를 새로 만들었다.</li>
 *     <li>읽기는 작업(Job)에서 하고 그동안 탭에 "로드하는 중"을 보인다. 다 읽으면 저장된 배치({@link ErdDiagramState}, SWT와 같은
 *     가상 모델 속성)가 있으면 그 위치를, 없으면 자동 배치({@link ErdLayout})를 쓰고 창에 맞춘다.
 *     저장된 배치에 없는 테이블(그 뒤 새로 만든 테이블)은 오른쪽에 놓는다.</li>
 *     <li>도구 막대(SSMS 다이어그램 도구 막대와 SWT ERD 도구 막대를 합친 것): 축소·비율·확대·창에 맞추기, 자동 레이아웃,
 *     열 표시(모두/키만/없음), 데이터 형식 표시, 새로 고침(위치 유지), 레이아웃 저장, 내보내기(PNG, SVG, .erd 파일).
 *     열 표시·형식 표시는 모든 다이어그램의 기본값으로 이 번들 설정에 저장한다.</li>
 *     <li>자동 배치 상태에서 열 표시를 바꾸면 상자 크기가 바뀌므로 다시 자동 배치한다. 사용자가 옮겼거나 저장된 배치를 연 경우는 위치를 둔다.</li>
 *     <li>상자 두 번 클릭은 Object Explorer에서 그 테이블을 고르고(SWT의 두 번 클릭은 테이블 편집기를 연다. Swing에는 그 편집기가 없으므로
 *     SSMS처럼 탐색기로 보낸다), 오른쪽 클릭 메뉴는 Object Explorer와 같은 Design·Select Top 1000 Rows다.</li>
 *     <li>PNG는 화면 배율과 관계없이 선명하도록 두 배로 그린다(아주 큰 다이어그램은 한 배). 색은 지금 테마를 따른다.</li>
 *     <li>연결을 닫으면 모델은 그 아래 노드와 객체를 버리고, 다시 연결하면 새로 만든다. 다이어그램은 루트(스키마·테이블) 노드의 자리를 들고 있다가
 *     ({@link DocumentNodeBinding}, 개체 세부 정보 문서와 같은 코드) 연결이 닫히면 다이어그램 대신 "연결되어 있지 않음"을 보이고 모든 단추를 끈다:
 *     상자 메뉴(개체 탐색기에서 표시, 디자인, 상위 행 선택)와 새로 고침이 닫힌 연결의 객체를 쓰면 연결을 다시 열거나 옛 객체를 연다. 연결이 열리면
 *     그 자리의 새 루트로 다시 읽고(보인 상자의 위치와 저장하지 않은 배치는 둔다), 루트가 없으면(닫힌 사이에 지움) 그렇다고 보인다.</li>
 *     <li>그리는 이름(상자 제목, 열, 관계)은 읽을 때 복사해 둔다(EDT가 메타데이터를 읽지 않게). 그래서 모델이 루트, 상자의 테이블, 그 안(열, 키)이나
 *     위(스키마)의 객체를 바꾸면(이름 바꾸기, 탐색기의 새로 고침) 그 내비게이터 사건에 모델에서 다시 읽는다({@link #navigatorNodeChanged}, 새로 고침과
 *     같고 상자 위치는 둔다). 이름을 바꾼 테이블도 자리를 지키도록 옛 상자는 같은 객체, 같은 객체 번호(새로 고침이 객체를 바꾼 경우), 같은 이름 순으로
 *     찾는다({@link #keepPlaces}). 탭의 제목·설명도 루트와 그 위 노드의 갱신마다 다시 읽는다.</li>
 *     <li>저장한 배치는 이름으로 테이블을 찾는다(SWT와 같은 형식). 열린 다이어그램에서 사용자가 놓은 상자의 이름이 바뀌면 "변경됨(저장 안 됨)"으로
 *     두어 다시 저장할 수 있게 한다. 자동으로 저장하지는 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-06 최초 작성 (docs/chromite/swing-erd.md)
 * - 2026-11-07 밀도 B: 치수를 테마의 Chromite.size.* 키({@link UiSizes})에서 읽음 (docs/chromite/design-spec.md "치수 토큰")
 * - 2026-11-08 파일 덮어쓰기 확인은 바꾸기 / 취소 단추(취소가 기본) (docs/chromite/swing-frontend.md "실행 확인의 기본 단추")
 * - 2026-11-09 단축키를 플랫폼 명령 키로({@link UiKeys}: macOS Command, 앱 변경 #24) (docs/chromite/shortcuts.md), 확대·축소 도움말의 수정자 이름
 * - 2026-11-12 아이콘 단추의 도구 설명을 설명문 대신 기능 이름(동작·메뉴의 이름)과 단축키로 (앱 변경 #103, docs/chromite/swing-frontend.md "아이콘 단추의 도구 설명")
 * - 2026-11-16 개체 메뉴의 Design·Select Top은 해당하는 개체에서만 보임(전에는 꺼짐, 앱 변경 #137, docs/chromite/context-menus.md)
 * - 2026-11-28 Select Top의 창이 표의 DB/스키마에서 돈다(전에는 연결의 기본 DB, docs/chromite/swing-sql-editor-session-ui.md "개체에서 연 창의 DB")
 * - 2026-12-20 연결을 끊었다 다시 연결하면 루트 노드의 자리로 새 루트를 찾아 다시 읽음({@link #bindingListener}), 끊긴 동안과 찾지 못한 루트는
 *   그렇다고 보이고 단추를 끔. 전에는 닫힌 연결의 객체를 계속 보여, 상자의 개체 탐색기에서 표시가 끊긴 연결을 다시 열고, 디자인은 옛 객체로
 *   "연결되어 있지 않음" 오류를 냈고, 새로 고침은 지운 테이블까지 옛 객체를 다시 보였다 (결함 592, docs/chromite/swing-erd.md "연결을 끊었다 다시 연결하면")
 * - 2026-12-20 모델이 다이어그램의 객체나 그 위·아래 객체를 바꾸면 다시 읽음({@link #navigatorNodeChanged}), 탭 제목을 루트에서 다시 읽음, 다시 읽을 때
 *   이름을 바꾼 테이블의 상자도 자리를 지킴({@link #keepPlaces}), 저장한 배치가 옛 이름이 되면 변경됨으로 둠, 앞선 읽기의 늦은 결과를 버림.
 *   전에는 이름을 바꿔도 상자와 탭이 새로 고침 전까지 옛 이름이었고, 새로 고침은 이름을 바꾼 상자를 새 테이블처럼 오른쪽에 놓았다
 *   (결함 595, docs/chromite/swing-erd.md "이름을 바꾸면")
 * - 2026-12-29 메뉴에 쿼리 디자이너: 고른 테이블로, 고른 것이 없으면 모든 테이블로 엶 (docs/chromite/query-designer.md)
 */
final class ErdDiagramPanel extends JPanel implements ToolDocument {

    private static final Log log = Log.getLog(ErdDiagramPanel.class);

    private static final String PREF_COLUMNS = "erd.columns"; //$NON-NLS-1$
    private static final String PREF_SHOW_TYPES = "erd.showTypes"; //$NON-NLS-1$
    private static final String CARD_MESSAGE = "message"; //$NON-NLS-1$
    private static final String CARD_DIAGRAM = "diagram"; //$NON-NLS-1$
    private static final int PNG_SCALE = 2;
    /**
     * Above this many pixels the PNG is written at scale 1 (memory).
     */
    private static final long PNG_MAX_PIXELS = 60_000_000L;

    @Nullable
    private static File lastDirectory;

    /**
     * The schema or table of the diagram; after its connection was closed and opened again, the model's new object of it.
     */
    private DBSObject root;
    private final ObjectExplorerPanel.QueryWindows queryWindows;
    private final Consumer<DBNNode> revealer;
    /**
     * The tab's name of the root, read again when the model may have renamed it or its schema ({@link #getTitleOf}).
     */
    private String title;
    private final ErdRenderer renderer = new ErdRenderer();
    private final ErdCanvas canvas;
    private final CardLayout cards = new CardLayout();
    private final JPanel center = new JPanel(cards);
    private final JLabel messageLabel = new JLabel("", SwingConstants.CENTER);
    private final JLabel statusLabel = new JLabel();
    private final JComboBox<String> columnsCombo;
    private final JCheckBox typesCheck;
    private final Action zoomInAction;
    private final Action zoomOutAction;
    private final Action zoomActualAction;
    private final Action fitAction;
    private final Action layoutAction;
    private final Action refreshAction;
    private final Action saveAction;
    private final Action exportAction;
    private final Action exportPngAction;
    private final Action exportSvgAction;
    private final Action exportErdAction;

    /**
     * The positions come from the automatic layout (not moved by the user, not a saved layout).
     */
    private boolean autoLayout = true;
    private boolean dirty;
    private boolean disposed;
    @Nullable
    private AbstractJob loadJob;
    /**
     * Follows the root's node across a reconnect; made once the node is known.
     */
    @Nullable
    private DocumentNodeBinding binding;
    /**
     * False while the diagram's objects are no longer the model's (the connection was closed, the root is gone): the diagram
     * is not shown and nothing acts on them.
     */
    private boolean bound = true;
    private boolean reloadPending;
    private final DocumentNodeBinding.Listener bindingListener = new DocumentNodeBinding.Listener() {
        @Override
        public void unbound() {
            bound = false;
            showUnbound(NLS.bind(ObjectExplorerMessages.oe_details_not_connected, binding.getConnectionName()));
        }

        @Override
        public void finding() {
            showUnbound(ErdMessages.erd_loading);
        }

        @Override
        public void found(@NotNull DBNDatabaseNode node) {
            if (!(node.getObject() instanceof DBSObject object)) {
                notFound(null);
                return;
            }
            bound = true;
            root = object;
            showTitle();
            // The boxes shown keep their places (also a layout not saved yet)
            load(true);
        }

        @Override
        public void notFound(@Nullable Throwable error) {
            bound = false;
            showUnbound(error == null ? NLS.bind(ObjectExplorerMessages.oe_details_gone, title, binding.getConnectionName())
                : NLS.bind(ObjectExplorerMessages.oe_details_error, title, ErrorText.describe(error)));
        }

        @Override
        public void nodeChanged(@NotNull DBNEvent event) {
            navigatorNodeChanged(event);
        }
    };

    /**
     * @param root         schema (all its tables) or table (with related tables)
     * @param queryWindows main window: table designer and query windows
     * @param revealer     selects a node in Object Explorer
     */
    ErdDiagramPanel(@NotNull DBSObject root, @NotNull ObjectExplorerPanel.QueryWindows queryWindows, @NotNull Consumer<DBNNode> revealer) {
        super(new BorderLayout());
        this.root = root;
        this.queryWindows = queryWindows;
        this.revealer = revealer;
        this.title = getTitleOf(root);

        DBPPreferenceStore preferences = getPreferences();
        renderer.columnMode = CommonUtils.valueOf(ErdRenderer.ColumnMode.class, preferences.getString(PREF_COLUMNS), ErdRenderer.ColumnMode.ALL);
        renderer.showTypes = CommonUtils.isEmpty(preferences.getString(PREF_SHOW_TYPES)) || preferences.getBoolean(PREF_SHOW_TYPES);

        canvas = new ErdCanvas(renderer, new ErdCanvas.Listener() {
            @Override
            public void entityOpened(@NotNull ErdDiagramModel.Entity entity) {
                showInExplorer(entity);
            }

            @Override
            public void popupRequested(@NotNull MouseEvent event, @Nullable ErdDiagramModel.Entity entity) {
                showPopup(event, entity);
            }

            @Override
            public void layoutChanged() {
                autoLayout = false;
                setDirty(true);
            }

            @Override
            public void zoomChanged() {
                updateZoomLabel();
            }
        });

        zoomInAction = createAction(NLS.bind(ErdMessages.erd_zoom_in, UiKeys.getCommandText()), canvas::zoomIn);
        zoomOutAction = createAction(NLS.bind(ErdMessages.erd_zoom_out, UiKeys.getCommandText()), canvas::zoomOut);
        zoomActualAction = createAction("100%", () -> canvas.setZoom(1.0, null)); //$NON-NLS-1$
        zoomActualAction.putValue(Action.SHORT_DESCRIPTION, ErdMessages.erd_zoom_actual);
        fitAction = createAction(ErdMessages.erd_zoom_fit, canvas::zoomToFit);
        layoutAction = createAction(ErdMessages.erd_layout, this::autoLayout);
        layoutAction.putValue(Action.SHORT_DESCRIPTION, ErdMessages.erd_layout_tip);
        refreshAction = createAction(ErdMessages.erd_refresh, () -> load(true));
        saveAction = createAction(ErdMessages.erd_save_layout, this::saveLayout);
        exportPngAction = createAction(ErdMessages.erd_export_png, this::exportPng);
        exportSvgAction = createAction(ErdMessages.erd_export_svg, this::exportSvg);
        exportErdAction = createAction(ErdMessages.erd_export_erd, this::exportErd);
        exportAction = new AbstractAction(ErdMessages.erd_export) {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (e.getSource() instanceof Component source) {
                    JPopupMenu menu = createExportMenu();
                    menu.show(source, 0, source.getHeight());
                }
            }
        };

        columnsCombo = new JComboBox<>(new String[]{
            ErdMessages.erd_columns_all, ErdMessages.erd_columns_keys, ErdMessages.erd_columns_none});
        columnsCombo.setSelectedIndex(renderer.columnMode.ordinal());
        columnsCombo.setMaximumSize(columnsCombo.getPreferredSize());
        columnsCombo.addActionListener(e -> {
            renderer.columnMode = ErdRenderer.ColumnMode.values()[columnsCombo.getSelectedIndex()];
            optionsChanged();
        });
        typesCheck = new JCheckBox(ErdMessages.erd_show_types, renderer.showTypes);
        typesCheck.setOpaque(false);
        typesCheck.setFocusable(false);
        typesCheck.addActionListener(e -> {
            renderer.showTypes = typesCheck.isSelected();
            optionsChanged();
        });

        // The zoom ratio as a text button: resets to 100%
        JButton zoomButton = new JButton(zoomActualAction);
        zoomButton.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
        zoomButton.setFocusable(false);

        JToolBar toolBar = new JToolBar();
        toolBar.setFloatable(false);
        toolBar.setOpaque(false);
        toolBar.add(UiIcons.createActionButton(zoomOutAction, "zoom-out")); //$NON-NLS-1$
        toolBar.add(zoomButton);
        toolBar.add(UiIcons.createActionButton(zoomInAction, "zoom-in")); //$NON-NLS-1$
        toolBar.add(UiIcons.createActionButton(fitAction, "zoom-fit")); //$NON-NLS-1$
        toolBar.addSeparator();
        toolBar.add(UiIcons.createActionButton(layoutAction, "layout")); //$NON-NLS-1$
        toolBar.addSeparator();
        JLabel columnsLabel = new JLabel(ErdMessages.erd_columns);
        columnsLabel.setBorder(BorderFactory.createEmptyBorder(0, UIScale.scale(4), 0, UIScale.scale(4)));
        toolBar.add(columnsLabel);
        toolBar.add(columnsCombo);
        toolBar.add(Box.createHorizontalStrut(UIScale.scale(8)));
        toolBar.add(typesCheck);
        toolBar.addSeparator();
        toolBar.add(UiIcons.createActionButton(refreshAction, "refresh")); //$NON-NLS-1$
        toolBar.add(UiIcons.createActionButton(saveAction, "save")); //$NON-NLS-1$
        toolBar.add(UiIcons.createToolButton(exportAction, "export")); //$NON-NLS-1$

        statusLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        // Below the diagram, so a narrow tab does not push tool bar buttons out of view
        statusLabel.setBorder(BorderFactory.createEmptyBorder(UIScale.scale(4), UIScale.scale(12), UIScale.scale(4), UIScale.scale(12)));
        toolBar.setBorder(UiSizes.createPadding(UiSizes.TOOL_WINDOW_TOOL_BAR_PADDING));
        add(toolBar, BorderLayout.NORTH);
        add(statusLabel, BorderLayout.SOUTH);

        JScrollPane scrollPane = new JScrollPane(canvas);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        scrollPane.getVerticalScrollBar().setUnitIncrement(UIScale.scale(20));
        scrollPane.getHorizontalScrollBar().setUnitIncrement(UIScale.scale(20));
        messageLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        center.add(messageLabel, CARD_MESSAGE);
        center.add(scrollPane, CARD_DIAGRAM);
        add(center, BorderLayout.CENTER);

        bindKey(UiKeys.command(KeyEvent.VK_EQUALS), "zoomIn", zoomInAction); //$NON-NLS-1$
        bindKey(UiKeys.command(KeyEvent.VK_ADD), "zoomIn", zoomInAction); //$NON-NLS-1$
        bindKey(UiKeys.command(KeyEvent.VK_MINUS), "zoomOut", zoomOutAction); //$NON-NLS-1$
        bindKey(UiKeys.command(KeyEvent.VK_SUBTRACT), "zoomOut", zoomOutAction); //$NON-NLS-1$
        bindKey(UiKeys.command(KeyEvent.VK_0), "zoomActual", zoomActualAction); //$NON-NLS-1$

        updateZoomLabel();
        // The root's node, which the diagram follows across a reconnect (Object Explorer has read it; else found by the load)
        DBNDatabaseNode rootNode = DBWorkbench.getPlatform().getNavigatorModel().getNodeByObject(root);
        if (rootNode != null) {
            binding = new DocumentNodeBinding(rootNode, bindingListener);
        }
        load(false);
    }

    /**
     * The schema or table of the diagram (the main window shows an open diagram tab again instead of a second one).
     */
    @NotNull
    DBSObject getRoot() {
        return root;
    }

    //////////////////////////////////////////////////////////
    // ToolDocument

    /**
     * {@code schema.table} for a table (as its box), else the name.
     */
    @NotNull
    private static String getTitleOf(@NotNull DBSObject root) {
        DBSObject parent = root.getParentObject();
        return root instanceof DBSEntity && parent instanceof DBSObjectContainer && parent != root.getDataSource()
            ? parent.getName() + "." + root.getName() : root.getName(); //$NON-NLS-1$
    }

    /**
     * Reads the root's name again and has the main window show the tab again (title and tool tip). EDT.
     */
    private void showTitle() {
        title = getTitleOf(root);
        firePropertyChange(ToolDocument.TAB_PROPERTY, false, true);
    }

    @NotNull
    @Override
    public String getTitle() {
        return NLS.bind(ErdMessages.erd_tab_title, title);
    }

    @NotNull
    @Override
    public String getToolTip() {
        return NLS.bind(ErdMessages.erd_tab_tooltip, DBUtils.getObjectFullName(root, DBPEvaluationContext.UI),
            root.getDataSource().getContainer().getName());
    }

    @NotNull
    @Override
    public Icon getIcon() {
        return UiIcons.get("diagram"); //$NON-NLS-1$
    }

    @Override
    public void dispose() {
        disposed = true;
        if (loadJob != null) {
            loadJob.cancel();
        }
        if (binding != null) {
            binding.dispose();
        }
    }

    //////////////////////////////////////////////////////////
    // Loading

    /**
     * Reads the diagram in a job. A read that is running is canceled and its result dropped.
     *
     * @param keepPositions keep the positions of the boxes shown now (Refresh)
     */
    private void load(boolean keepPositions) {
        ErdDiagramModel previous = keepPositions ? canvas.getModel() : null;
        messageLabel.setText(ErdMessages.erd_loading);
        cards.show(center, CARD_MESSAGE);
        setActionsEnabled(false);
        if (loadJob != null) {
            loadJob.cancel();
        }
        DBSObject diagramRoot = root;
        AbstractJob job = new AbstractJob("Load ER diagram " + root.getName()) { //$NON-NLS-1$
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                try {
                    ErdDiagramModel model = ErdDiagramModel.load(monitor, diagramRoot);
                    // The root's node, which the diagram follows across a reconnect
                    DBNDatabaseNode rootNode = DBWorkbench.getPlatform().getNavigatorModel().getNodeByObject(monitor, diagramRoot, false);
                    Map<String, Point2D> saved = null;
                    if (previous == null && model.savedState != null) {
                        try {
                            saved = ErdDiagramState.parsePositions(model.savedState);
                        } catch (DBException e) {
                            log.warn("Saved diagram of " + root.getName() + " is not readable, using the automatic layout", e);
                        }
                    }
                    Map<String, Point2D> savedPositions = saved;
                    SwingUtilities.invokeLater(() -> loaded(this, rootNode, model, previous, savedPositions));
                } catch (Throwable e) {
                    SwingUtilities.invokeLater(() -> loadFailed(this, e));
                }
                return Status.OK_STATUS;
            }
        };
        loadJob = job;
        job.schedule();
    }

    /**
     * @param previous the diagram shown before (Refresh, a read after a change in the model): its boxes keep their places
     * @param saved    the positions of the saved layout (first read)
     */
    private void loaded(@NotNull AbstractJob job, @Nullable DBNDatabaseNode rootNode, @NotNull ErdDiagramModel model,
                        @Nullable ErdDiagramModel previous, @Nullable Map<String, Point2D> saved) {
        if (disposed || job != loadJob || !bound) {
            // Replaced by a later read, or read from a root the connection has closed since
            return;
        }
        if (binding == null && rootNode != null) {
            binding = new DocumentNodeBinding(rootNode, bindingListener);
        }
        for (String error : model.errors) {
            log.warn("ER diagram of " + root.getName() + ": " + error);
        }
        renderer.measure(model.entities);
        boolean refreshed = previous != null;
        boolean anyPlaced = false;
        boolean renamed = false;
        if (refreshed) {
            renamed = keepPlaces(previous, model);
            anyPlaced = model.entities.stream().anyMatch(entity -> entity.placed);
        } else if (saved != null) {
            for (ErdDiagramModel.Entity entity : model.entities) {
                Point2D p = saved.get(entity.getLayoutKey());
                if (p != null) {
                    entity.x = p.getX();
                    entity.y = p.getY();
                    entity.placed = true;
                    anyPlaced = true;
                }
            }
        }
        if (anyPlaced) {
            ErdLayout.placeNew(model.entities);
            if (!refreshed) {
                autoLayout = false;
            }
        } else {
            ErdLayout.layout(model.entities, model.links);
            autoLayout = true;
        }
        if (renamed && !autoLayout) {
            // The saved layout finds tables by name: the boxes the user placed keep their places only once saved again
            dirty = true;
        }
        canvas.setModel(model);
        setActionsEnabled(true);
        showTitle();
        if (model.entities.isEmpty()) {
            messageLabel.setText(ErdMessages.erd_empty);
            return;
        }
        cards.show(center, CARD_DIAGRAM);
        updateStatus();
        if (!refreshed) {
            // After the scroll pane got its size
            SwingUtilities.invokeLater(canvas::zoomToFit);
        }
    }

    private void loadFailed(@NotNull AbstractJob job, @NotNull Throwable error) {
        if (disposed || job != loadJob || !bound) {
            return;
        }
        log.error("Error loading ER diagram of " + root.getName(), error);
        messageLabel.setText(ErdMessages.erd_load_failed);
        setActionsEnabled(false);
        refreshAction.setEnabled(true);
        DBWorkbench.getPlatformUI().showError(ErdMessages.erd_title, ErdMessages.erd_load_failed, error);
    }

    /**
     * Shows why there is no diagram in its place (the connection is closed, the root is gone) and turns every action off:
     * the boxes' menu and Refresh would act on objects of the closed connection. EDT.
     */
    private void showUnbound(@NotNull String message) {
        if (disposed) {
            return;
        }
        if (loadJob != null) {
            loadJob.cancel();
        }
        messageLabel.setText(message);
        cards.show(center, CARD_MESSAGE);
        setActionsEnabled(false);
        statusLabel.setText("");
    }

    /**
     * Puts each box of a diagram read again where the same table's box was. The same table is the same object (renamed in
     * place by the model), else an object of the same kind with the same number (PostgreSQL OID, SQL Server object_id:
     * a refresh replaced the object, also one renamed by a script), else the same names. EDT.
     *
     * @return whether a box that kept its place has another layout key now (a rename): a saved layout does not find it
     */
    private static boolean keepPlaces(@NotNull ErdDiagramModel previous, @NotNull ErdDiagramModel model) {
        Map<DBSEntity, ErdDiagramModel.Entity> byObject = new IdentityHashMap<>();
        Map<String, ErdDiagramModel.Entity> byNumber = new HashMap<>();
        Map<String, ErdDiagramModel.Entity> byKey = new HashMap<>();
        for (ErdDiagramModel.Entity entity : previous.entities) {
            byObject.put(entity.object, entity);
            String number = getObjectNumber(entity);
            if (number != null) {
                byNumber.put(number, entity);
            }
            byKey.put(entity.getLayoutKey(), entity);
        }
        boolean renamed = false;
        for (ErdDiagramModel.Entity entity : model.entities) {
            ErdDiagramModel.Entity shown = byObject.get(entity.object);
            String number = shown == null ? getObjectNumber(entity) : null;
            if (number != null) {
                shown = byNumber.get(number);
            }
            if (shown == null) {
                shown = byKey.get(entity.getLayoutKey());
            }
            if (shown != null) {
                entity.x = shown.x;
                entity.y = shown.y;
                entity.placed = true;
                renamed |= !shown.getLayoutKey().equals(entity.getLayoutKey());
            }
        }
        return renamed;
    }

    @Nullable
    private static String getObjectNumber(@NotNull ErdDiagramModel.Entity entity) {
        return entity.object instanceof DBPObjectWithLongId numbered
            ? entity.dataSourceId + "#" + numbered.getClass().getName() + "#" + numbered.getObjectId() : null; //$NON-NLS-1$ //$NON-NLS-2$
    }

    //////////////////////////////////////////////////////////
    // Changes in the model

    /**
     * A navigator event, after the binding handled it. An update of the root's node or of a node above it (its schema, the
     * connection's name) shows the tab again. An object of the diagram changed by the model reads the diagram again
     * ({@link #reloadLater}): the root, the table of a box, an object below them (a column, a key, a folder of them) or
     * above them below the connection (a schema). Renames (Object Explorer, Object Details, the properties) and refreshes
     * (Object Explorer's, the one after DDL in a query window) send these events. Nothing is read while the diagram is
     * not bound. EDT.
     */
    private void navigatorNodeChanged(@NotNull DBNEvent event) {
        if (disposed || binding == null || !binding.isBound()) {
            return;
        }
        DBNNode changed = event.getNode();
        DBNDatabaseNode rootNode = binding.getNode();
        if (event.getAction() == DBNEvent.Action.UPDATE && (changed == rootNode || rootNode.isChildOf(changed))) {
            showTitle();
        }
        if (changed instanceof DBNDatabaseNode databaseNode && !(changed instanceof DBNDataSource)
            && databaseNode.getDataSourceContainer() == rootNode.getDataSourceContainer()
            && (event.getAction() != DBNEvent.Action.UPDATE || event.getNodeChange() == DBNEvent.NodeChange.REFRESH
            || event.getNodeChange() == DBNEvent.NodeChange.STRUCT_REFRESH)
            && isShownOrRelated(databaseNode.getObject())) {
            reloadLater();
        }
    }

    /**
     * Whether a changed object is the root or the table of a box, or is below or above one of them below the connection.
     */
    private boolean isShownOrRelated(@Nullable DBSObject object) {
        if (object == null || object instanceof DBPDataSource) {
            return false;
        }
        Set<DBSObject> shown = Collections.newSetFromMap(new IdentityHashMap<>());
        shown.add(root);
        ErdDiagramModel model = canvas.getModel();
        if (model != null) {
            model.entities.forEach(entity -> shown.add(entity.object));
        }
        for (DBSObject item = object; item != null && !(item instanceof DBPDataSource); item = item.getParentObject()) {
            if (shown.contains(item)) {
                return true;
            }
        }
        for (DBSObject item : shown) {
            for (DBSObject parent = item.getParentObject(); parent != null && !(parent instanceof DBPDataSource); parent = parent.getParentObject()) {
                if (parent == object) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Reads the diagram again from the model once the current navigator events are handled (a refresh sends one per
     * node), keeping the boxes' places. The root is read from its node: a refresh may have put a new object there.
     */
    private void reloadLater() {
        if (reloadPending) {
            return;
        }
        reloadPending = true;
        SwingUtilities.invokeLater(() -> {
            reloadPending = false;
            if (disposed || binding == null || !binding.isBound()) {
                return;
            }
            if (binding.getNode().getObject() instanceof DBSObject object) {
                root = object;
            }
            load(true);
        });
    }

    //////////////////////////////////////////////////////////
    // Commands

    private void autoLayout() {
        ErdDiagramModel model = canvas.getModel();
        if (model == null) {
            return;
        }
        ErdLayout.layout(model.entities, model.links);
        autoLayout = true;
        setDirty(true);
        canvas.diagramResized();
        canvas.zoomToFit();
    }

    private void optionsChanged() {
        DBPPreferenceStore preferences = getPreferences();
        preferences.setValue(PREF_COLUMNS, renderer.columnMode.name());
        preferences.setValue(PREF_SHOW_TYPES, renderer.showTypes);
        PrefUtils.savePreferenceStore(preferences);
        ErdDiagramModel model = canvas.getModel();
        if (model == null) {
            return;
        }
        renderer.measure(model.entities);
        if (autoLayout) {
            ErdLayout.layout(model.entities, model.links);
        }
        canvas.diagramResized();
    }

    private void saveLayout() {
        ErdDiagramModel model = canvas.getModel();
        if (model == null) {
            return;
        }
        try {
            ErdDiagramState.save(model);
            setDirty(false);
            statusLabel.setText(ErdMessages.erd_status_saved);
        } catch (Exception e) {
            DBWorkbench.getPlatformUI().showError(ErdMessages.erd_title, ErdMessages.erd_save_layout_failed, e);
        }
    }

    private void showInExplorer(@NotNull ErdDiagramModel.Entity entity) {
        DBNNode node = DBNUtils.getNodeByObject(entity.object);
        if (node == null) {
            try {
                node = ProgressDialog.runTask(ErdMessages.erd_show_in_explorer,
                    monitor -> DBNUtils.getNodeByObject(monitor, entity.object, true));
            } catch (DBException e) {
                log.debug("Can't find the navigator node of " + entity.fullName, e);
            }
        }
        if (node != null) {
            revealer.accept(node);
        }
    }

    private void selectTop(@NotNull DBSEntity table) {
        int rows = ObjectExplorerPanel.SELECT_TOP_ROWS;
        String commandTitle = NLS.bind(CoreMessages.explorer_select_top, rows);
        DBPDataSourceContainer dataSource = table.getDataSource().getContainer();
        try {
            String script = ProgressDialog.runTask(commandTitle, monitor -> ObjectScripts.generateSelect(monitor, table, rows));
            if (script != null) {
                queryWindows.openScript(dataSource, table, script, rows, true);
            }
        } catch (DBInterruptedException e) {
            // Canceled in the progress dialog
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(commandTitle, CoreMessages.explorer_cant_generate, e);
        }
    }

    private void showPopup(@NotNull MouseEvent event, @Nullable ErdDiagramModel.Entity entity) {
        JPopupMenu menu = new JPopupMenu();
        if (entity != null) {
            menu.add(createAction(ErdMessages.erd_show_in_explorer, () -> showInExplorer(entity)));
            menu.addSeparator();
            // Both depend on the kind of entity (a view has no designer): shown only where they apply
            Action design = createAction(CoreMessages.explorer_design, () -> queryWindows.designTable(entity.object));
            ContextMenus.set(design, TableDesignSession.canDesign(entity.object), true);
            menu.add(design);
            Action select = createAction(NLS.bind(CoreMessages.explorer_select_top, ObjectExplorerPanel.SELECT_TOP_ROWS),
                () -> selectTop(entity.object));
            ContextMenus.set(select, ObjectScripts.canSelect(entity.object), true);
            menu.add(select);
            menu.add(createDesignQueryAction());
        } else {
            menu.add(layoutAction);
            menu.add(fitAction);
            menu.addSeparator();
            menu.add(createDesignQueryAction());
            menu.addSeparator();
            menu.add(exportPngAction);
            menu.add(exportSvgAction);
            menu.add(exportErdAction);
        }
        ContextMenus.tidy(menu);
        menu.show(event.getComponent(), event.getX(), event.getY());
    }

    /**
     * A query designer with the selected tables, or with all when none is selected.
     */
    @NotNull
    private Action createDesignQueryAction() {
        ErdDiagramModel model = canvas.getModel();
        Collection<ErdDiagramModel.Entity> chosen = model != null && canvas.getSelection().isEmpty() ? model.entities : canvas.getSelection();
        List<DBSEntity> tables = chosen.stream().map(entity -> entity.object).toList();
        Action action = createAction(QueryDesignerMessages.qd_title, () -> queryWindows.designQuery(tables));
        QueryDesignerModel.updateAction(action, tables);
        return action;
    }

    @NotNull
    private JPopupMenu createExportMenu() {
        JPopupMenu menu = new JPopupMenu();
        menu.add(exportPngAction);
        menu.add(exportSvgAction);
        menu.addSeparator();
        menu.add(exportErdAction);
        return menu;
    }

    //////////////////////////////////////////////////////////
    // Export

    private void exportPng() {
        Path file = chooseFile(ErdMessages.erd_export_png, ErdMessages.erd_filter_png, "png", null); //$NON-NLS-1$
        if (file == null) {
            return;
        }
        ErdRenderer.Palette palette = ErdRenderer.Palette.current();
        Rectangle2D bounds = diagramBounds();
        int width = (int) Math.ceil(bounds.getWidth());
        int height = (int) Math.ceil(bounds.getHeight());
        int scale = (long) width * height * PNG_SCALE * PNG_SCALE > PNG_MAX_PIXELS ? 1 : PNG_SCALE;
        try {
            BufferedImage image = new BufferedImage(width * scale, height * scale, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = image.createGraphics();
            try {
                g.scale(scale, scale);
                g.setColor(palette.canvas());
                g.fillRect(0, 0, width, height);
                canvas.paintDiagram(new ErdPainter.Java2D(g), palette);
            } finally {
                g.dispose();
            }
            if (!ImageIO.write(image, "png", file.toFile())) { //$NON-NLS-1$
                throw new IOException("No PNG writer");
            }
        } catch (IOException | RuntimeException e) {
            DBWorkbench.getPlatformUI().showError(ErdMessages.erd_title, ErdMessages.erd_export_failed, e);
        }
    }

    private void exportSvg() {
        Path file = chooseFile(ErdMessages.erd_export_svg, ErdMessages.erd_filter_svg, "svg", null); //$NON-NLS-1$
        if (file == null) {
            return;
        }
        ErdRenderer.Palette palette = ErdRenderer.Palette.current();
        Rectangle2D bounds = diagramBounds();
        ErdPainter.Svg svg = new ErdPainter.Svg();
        canvas.paintDiagram(svg, palette);
        try {
            Files.writeString(file, svg.toDocument((int) Math.ceil(bounds.getWidth()), (int) Math.ceil(bounds.getHeight()), palette.canvas()),
                StandardCharsets.UTF_8);
        } catch (IOException e) {
            DBWorkbench.getPlatformUI().showError(ErdMessages.erd_title, ErdMessages.erd_export_failed, e);
        }
    }

    /**
     * Writes the diagram as an .erd file; the chooser starts in the project's "Diagrams" folder (where the SWT diagram
     * editor keeps its files) if it exists.
     */
    private void exportErd() {
        ErdDiagramModel model = canvas.getModel();
        if (model == null) {
            return;
        }
        File diagramsFolder = null;
        DBPProject project = root.getDataSource().getContainer().getProject();
        Path projectPath = project.getAbsolutePath();
        if (projectPath != null && Files.isDirectory(projectPath.resolve("Diagrams"))) { //$NON-NLS-1$
            diagramsFolder = projectPath.resolve("Diagrams").toFile(); //$NON-NLS-1$
        }
        Path file = chooseFile(ErdMessages.erd_export_erd, ErdMessages.erd_filter_erd, "erd", diagramsFolder); //$NON-NLS-1$
        if (file == null) {
            return;
        }
        try {
            Files.writeString(file, ErdDiagramState.serialize(model, title, false), StandardCharsets.UTF_8);
        } catch (IOException e) {
            DBWorkbench.getPlatformUI().showError(ErdMessages.erd_title, ErdMessages.erd_export_failed, e);
        }
    }

    @NotNull
    private Rectangle2D diagramBounds() {
        ErdDiagramModel model = canvas.getModel();
        return model == null ? new Rectangle2D.Double() : ErdRenderer.diagramBounds(model.entities);
    }

    /**
     * Save dialog with one file type; adds the extension and asks before replacing a file.
     */
    @Nullable
    private Path chooseFile(@NotNull String dialogTitle, @NotNull String filterName, @NotNull String extension, @Nullable File directory) {
        JFileChooser chooser = new JFileChooser(directory != null ? directory : lastDirectory);
        chooser.setDialogTitle(dialogTitle);
        chooser.setFileFilter(new FileNameExtensionFilter(filterName, extension));
        chooser.setAcceptAllFileFilterUsed(false);
        chooser.setSelectedFile(new File(title.replaceAll("[\\\\/:*?\"<>|]", "_") + "." + extension)); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        if (chooser.showSaveDialog(SwingUtilities.getWindowAncestor(this)) != JFileChooser.APPROVE_OPTION) {
            return null;
        }
        Path file = chooser.getSelectedFile().toPath();
        if (!file.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith("." + extension)) { //$NON-NLS-1$
            file = file.resolveSibling(file.getFileName() + "." + extension); //$NON-NLS-1$
        }
        lastDirectory = file.getParent() != null ? file.getParent().toFile() : null;
        if (Files.exists(file) && !SwingPlatformUI.confirmChange(this,
            NLS.bind(CoreMessages.main_file_exists, file.getFileName()), dialogTitle,
            CoreMessages.common_replace, JOptionPane.WARNING_MESSAGE)) {
            return null;
        }
        return file;
    }

    //////////////////////////////////////////////////////////
    // State

    private void setDirty(boolean dirty) {
        this.dirty = dirty;
        saveAction.setEnabled(dirty && canvas.getModel() != null);
        updateStatus();
    }

    private void updateStatus() {
        ErdDiagramModel model = canvas.getModel();
        if (model == null) {
            statusLabel.setText("");
        } else if (dirty) {
            statusLabel.setText(ErdMessages.erd_status_unsaved);
        } else {
            statusLabel.setText(NLS.bind(ErdMessages.erd_status_counts, model.entities.size(), model.links.size()));
        }
    }

    private void updateZoomLabel() {
        zoomActualAction.putValue(Action.NAME, Math.round(canvas.getZoom() * 100) + "%"); //$NON-NLS-1$
    }

    private void setActionsEnabled(boolean enabled) {
        boolean hasDiagram = enabled && canvas.getModel() != null && !canvas.getModel().entities.isEmpty();
        for (Action action : new Action[]{zoomInAction, zoomOutAction, zoomActualAction, fitAction, layoutAction, exportAction,
            exportPngAction, exportSvgAction, exportErdAction}) {
            action.setEnabled(hasDiagram);
        }
        refreshAction.setEnabled(enabled);
        saveAction.setEnabled(hasDiagram && dirty);
        columnsCombo.setEnabled(enabled);
        typesCheck.setEnabled(enabled);
    }

    private void bindKey(@NotNull KeyStroke keyStroke, @NotNull String name, @NotNull Action action) {
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(keyStroke, name);
        getActionMap().put(name, action);
    }

    @NotNull
    private static Action createAction(@NotNull String name, @NotNull Runnable command) {
        return new AbstractAction(name) {
            @Override
            public void actionPerformed(ActionEvent e) {
                command.run();
            }
        };
    }

    @NotNull
    private static DBPPreferenceStore getPreferences() {
        return ChromiteSwingActivator.getInstance().getPreferences();
    }
}
