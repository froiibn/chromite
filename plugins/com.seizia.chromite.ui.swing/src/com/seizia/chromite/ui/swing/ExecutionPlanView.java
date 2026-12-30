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
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import com.seizia.chromite.ui.swing.internal.PlanMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPNamedObject;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.exec.plan.DBCPlan;
import com.seizia.chromite.model.exec.plan.DBCPlanNode;
import com.seizia.chromite.model.exec.plan.DBCPlanNodeKind;
import com.seizia.chromite.model.exec.plan.DBCPlanUtils;
import com.seizia.chromite.model.exec.plan.DBCQueryPlannerSerializable;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.preferences.DBPPropertyDescriptor;
import com.seizia.chromite.model.preferences.DBPPropertySource;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.runtime.properties.ObjectAttributeDescriptor;
import com.seizia.chromite.runtime.properties.ObjectPropertyDescriptor;
import com.seizia.chromite.runtime.properties.PropertyCollector;
import com.seizia.chromite.utils.GeneralUtils;
import com.seizia.chromite.utils.PrefUtils;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.event.ChangeEvent;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

/**
 * Execution plan tab of a query window: the plans in three views (graphical, tree, raw), with the selected node's
 * properties beside the graphical and tree views.
 *
 * 설계: 계획 탭 자체 도구 막대의 분할 단추(그래픽 | 트리 | 원본)로 보기를 바꾼다. 마지막에 고른 보기는 사용자 설정
 * ({@value #PREF_VIEW})에 남겨 다음 계획 탭도 그 보기로 연다(기본은 그래픽). 쿼리 창의 연결이 예상 계획에 EXPLAIN 옵션을 주면(PostgreSQL,
 * {@link SqlPlanExplainer.PlanOption}) 같은 도구 막대에 Options 단추가 보이고, 메뉴의 확인란이 다음 예상 계획의 옵션이다. 보기와 같이
 * 사용자 설정에 남는다. 옵션은 계획을 만들 때 쓰이므로 이미 보이는 계획은 바꾸지 않는다.
 * <ul>
 *     <li>그래픽: {@link PlanDiagramView}(계획 모델을 모르는 그림)와 {@link PlanDiagramBuilder}(계획 → 그림 내용). 상자를 누르면 트리의
 *     같은 노드를 고르므로 오른쪽 속성 표는 두 보기가 함께 쓴다. 확대·축소·창에 맞추기 단추는 그래픽 보기에서만 보인다.</li>
 *     <li>트리: 아래의 트리 표(SWT 계획 보기를 옮긴 것).</li>
 *     <li>원본: {@link PlanRawView}. 서버가 돌려준 계획 글자라 속성 표 없이 탭 전체를 쓰고, 복사·저장 단추와 문장 목록이 보인다.</li>
 * </ul>
 * SQL 편집기({@code SqlEditorPanel})는 이 클래스의 API({@link #clear}, {@link #addEntry})만 쓰므로 세 보기를 더해도 바뀌지 않았다.
 *
 * 계획기가 실패한 문장({@link Entry}에 오류): 그래픽은 "No plan: 오류", 트리는 문장 줄 끝의 오류, 원본은 그래픽과 같은 "No plan: 오류"이고, 세 보기
 * 모두 같은 오류 글이다. 트리 줄과 그래픽 글은 한 줄이라 긴 오류는 잘릴 수 있으므로, 온전한 글은 오른쪽 상세 표의 Error 행이 줄을 바꿔 보인다
 * ({@link #fitWrappedRow}).
 *
 * 보이지 못하는 계획: 세 보기는 EDT에서 계획기의 노드를 읽는다(노드 목록, 이름, 종류, 속성, 비용). 노드의 게터가 예외를 던지거나 모델이 약속한
 * 값이 null이면 {@link #addEntry}는 그 문장을 계획기가 실패한 문장과 같이 오류({@link ErrorText})로 보인다. 예외가 EDT로 나가면 보기가 반쯤 만들어진
 * 채 멈추고 탭이 비어 오류는 로그에만 남았다. 노드 목록의 null은 노드가 없는 것으로 보고 건너뛴다(모델의 {@link DBCPlanUtils}: 계획 파일 쓰기, Agent의 실행 계획 도구와
 * 같은 규칙).
 * 노드를 골랐을 때만 읽는 값(설명, 속성 목록)을 읽지 못하면 상세 표가 읽은 값 다음에 Error 행을 보인다.
 *
 * 트리 보기 설계: SWT 편집기의 계획 보기({@code ExplainPlanViewer}의 단순 보기 {@code PlanNodesTree}, {@code SQLPlanTreeViewer})를 옮겼다.
 * <ul>
 *     <li>계획은 DBeaver 계획 모델({@link DBCPlan}, {@link DBCPlanNode})이라 DB마다 다른 화면을 만들지 않는다. 노드는
 *     {@code DBCPlan.getPlanNodes(keepOriginal)}로 받는다(SWT와 같은 옵션: 서버가 만든 구조를 그대로).</li>
 *     <li>열은 SWT 목록과 같이 노드 클래스의 {@code @Property(viewable = true)} 속성이다({@link ObjectAttributeDescriptor#extractAnnotations}).
 *     첫 열은 트리(노드 종류)이고, 같은 값을 다시 보이지 않도록 {@code nodeType} 속성은 뺀다. 문장마다 맨 위에
 *     "Query N" 행을 두고(SQL Server 계획 도구처럼 일괄 처리 대비 비용을 함께 보이는 문장 행) 그 아래에 계획 트리를 둔다.</li>
 *     <li>트리 표는 Swing에 없으므로 {@link JTable}에 펼친 행만 넣고 첫 열에 들여쓰기·펼침 화살표를 그린다. 첫 열 화살표를 누르거나
 *     행을 두 번 누르면 접고 편다. 처음에는 모두 펼친다(SWT {@code expandToLevel(10)}과 같은 의도).</li>
 *     <li>열 너비는 계획이 들어올 때 머리글과 보이는 행의 내용에 맞춘다({@link #fitColumns}, SWT 계획 표 {@code PlanNodesTree}의 상위 {@code ObjectListControl}이 내용을 채운 뒤 열을 다시 맞추는 것과 같은 의도).
 *     열이 보기보다 좁으면 보기를 채우고, 넓으면 가로로 스크롤한다. 모든 열을 보기 안에 밀어 넣으면(속성 열이 많은 SQL Server 계획)
 *     연산 이름이 잘렸다.</li>
 *     <li>SWT와 같이 테이블 전체 읽기({@link DBCPlanNodeKind#TABLE_SCAN})는 오류 색, 인덱스 전체 읽기({@link DBCPlanNodeKind#INDEX_SCAN})는
 *     경고 색으로 행 바탕을 옅게 칠한다(테마의 상태 색을 섞어 두 테마 모두에서 읽히게).</li>
 *     <li>오른쪽 상세 표는 선택한 노드의 모든 속성이다. 노드가 {@link DBPPropertySource}이면(PostgreSQL 노드의 계획 속성 전체) 그것을,
 *     아니면 {@link PropertyCollector}로 {@code @Property} 게터를 모은다(Properties 창과 같은 방법).</li>
 * </ul>
 * 모든 메서드는 EDT에서 부른다.
 *
 * 변경 이력:
 * - 2026-11-06 최초 작성 (docs/chromite/swing-sql-editor-plus.md)
 * - 2026-11-06 열이 너무 좁아 연산 이름이 잘리던 문제: 고정 비율로 보기에 맞추던 열을 내용에 맞추고, 넘치면 가로 스크롤 (docs/chromite/swing-sql-editor-plus.md)
 * - 2026-11-06 화면 문구를 EditorMessages로 옮김(OS 언어를 따름)
 * - 2026-11-07 세 보기(그래픽·트리·원본)와 보기 전환 도구 막대, 마지막 보기 기억 (docs/chromite/swing-sql-editor-plus.md "실행 계획 세 보기")
 * - 2026-11-09 단축키를 플랫폼 명령 키로({@link UiKeys}: macOS Command, 앱 변경 #24) (docs/chromite/shortcuts.md), 빈 계획 안내와 확대·축소 도움말의 키 글자
 * - 2026-11-12 보기 전환(그래픽 / 트리 / 원본)의 좌우 여백을 {@link UiSizes#TEXT_TOOL_BUTTON_STYLE}로: 아이콘 단추 여백(4)이라 눌린 바탕과 글자 사이가 거의 없었다
 *   (앱 변경 #71 e, docs/chromite/design-spec.md "치수 토큰")
 * - 2026-12-15 상세 표의 Error 행이 줄을 바꿈: 한 줄 칸이라 오류 끝이 잘렸다 (앱 변경 350, docs/chromite/swing-sql-editor-plus.md "계획을 만들지 못한 문장")
 * - 2026-12-15 PostgreSQL 예상 계획의 Options 단추({@link #setPlanOptions}, 앱 변경 380, docs/chromite/swing-sql-editor-plus.md
 *   "PostgreSQL 예상 계획 옵션")
 * - 2026-12-15 도구 막대의 계획 불러오기 단추({@link #setLoadAction}), 예상 계획을 계획 파일로 저장할 수 있게 하는 계획기({@link #setPlanSerializer})
 *   (앱 변경 410, P24, docs/chromite/swing-sql-editor-plus.md "계획 파일 저장과 불러오기")
 * - 2026-12-21 읽지 못하는 노드가 있는 계획은 문장 줄의 오류로, 노드 목록의 null은 건너뜀, 상세 표가 읽지 못한 노드 값에 Error 행, {@link #clear}가
 *   속성 열을 표에서도 지움(속성 열이 없는 계획이 앞 계획의 열을 읽다 멈췄다): 전에는 EDT 예외로 계획 탭이 비었다 (결함 645,
 *   docs/chromite/swing-sql-editor-plus.md "보이지 못하는 계획")
 * - 2026-12-21 세 보기의 노드 목록은 모델의 {@link DBCPlanUtils}로({@link #NODE_OPTIONS}): 결함 646이 같은 null 건너뛰기를 모델에 두어 이 클래스의
 *   사본을 지움(결함 647, docs/chromite/swing-sql-editor-plus.md "보이지 못하는 계획")
 * - 2026-12-21 계획 나무의 쿼리 첫 줄(200자)을 두 반쪽 문자(UTF-16 서로게이트 쌍) 사이에서 자르지 않음(결함 656, docs/chromite/swing-frontend.md "화면 글을 자르는 곳의 두 반쪽 문자")
 * - 2026-12-28 머리 글이 실제 계획과 예상 계획을 따로 셈: 직접 친 EXPLAIN은 한 스크립트에서 둘 다 줄 수 있다 (작업 1130,
 *   docs/chromite/swing-sql-editor-plus.md "직접 친 EXPLAIN의 계획")
 * - 2026-12-30 속성의 문장을 줄바꿈 {@code \n}으로 보임: 실행한 문장이 파일의 줄바꿈을 가진다 (작업 1325,
 *   docs/chromite/swing-sql-editor-plus.md "줄바꿈")
 */
final class ExecutionPlanView {

    private static final Log log = Log.getLog(ExecutionPlanView.class);

    /**
     * Preference: the last chosen view ({@link View} name).
     */
    static final String PREF_VIEW = "plan.view"; //$NON-NLS-1$
    private static final String CARD_SPLIT = "split"; //$NON-NLS-1$
    private static final String CARD_RAW = "raw"; //$NON-NLS-1$

    /**
     * Options of the root nodes all three views show ({@link DBCPlanUtils#getRootNodes}): the server's own node
     * structure, as the SWT plan tree has it.
     */
    static final Map<String, Object> NODE_OPTIONS = Collections.singletonMap(DBCPlan.OPTION_KEEP_ORIGINAL, true);

    /**
     * The views of the plan tab, in the order of the switch.
     */
    enum View {
        GRAPHICAL,
        TREE,
        RAW
    }

    private static final String NODE_TYPE_PROPERTY = "nodeType"; //$NON-NLS-1$
    private static final int INDENT = 16;
    // Column fitting (fitColumns), unscaled pixels
    private static final int MEASURED_ROWS = 2000;
    private static final int MIN_OPERATION_WIDTH = 200;
    private static final int MAX_OPERATION_WIDTH = 700;
    private static final int MIN_PROPERTY_WIDTH = 60;
    private static final int MAX_PROPERTY_WIDTH = 360;
    private static final int COLUMN_PADDING = 12;

    /**
     * The plan of one statement, or why it could not be made.
     *
     * @param query  statement text
     * @param plan   the plan, or null when it failed
     * @param error  error message when there is no plan
     * @param actual true for a plan with run-time values (the statement was executed)
     */
    record Entry(@NotNull String query, @Nullable DBCPlan plan, @Nullable String error, boolean actual) {
    }

    // Declared before the tables: their models read them while the tables are created
    private final List<Entry> entries = new ArrayList<>();
    // Visible rows of the tree; nodes and entries are compared by identity
    private final List<Row> rows = new ArrayList<>();
    private final Set<Object> collapsed = Collections.newSetFromMap(new IdentityHashMap<>());
    private List<ObjectPropertyDescriptor> columns = List.of();
    private final JPanel component = new JPanel(new BorderLayout());
    private final JLabel headerLabel = new JLabel();
    private final PlanTableModel tableModel = new PlanTableModel();
    private final JTable table = new JTable(tableModel) {
        /**
         * Fills the view when the fitted columns are narrower than it, scrolls horizontally otherwise (squeezing every
         * column into the view cut the operation names).
         */
        @Override
        public boolean getScrollableTracksViewportWidth() {
            return getParent() instanceof JViewport viewport && getPreferredSize().width < viewport.getWidth();
        }
    };
    private final DetailsModel detailsModel = new DetailsModel();
    private final JTable detailsTable = new JTable(detailsModel) {
        /**
         * The wrapped error row follows the value column's width.
         */
        @Override
        public void columnMarginChanged(ChangeEvent e) {
            super.columnMarginChanged(e);
            fitWrappedRow(this);
        }
    };
    private final PlanDiagramView diagramView;
    private final PlanRawView rawView = new PlanRawView();
    private final CardLayout mainCards = new CardLayout();
    private final JPanel mainPanel = new JPanel(mainCards);
    private final CardLayout leftCards = new CardLayout();
    private final JPanel leftPanel = new JPanel(leftCards);
    private final Map<View, JToggleButton> viewButtons = new LinkedHashMap<>();
    private final List<Component> graphicalTools = new ArrayList<>();
    private final List<Component> rawTools = new ArrayList<>();
    private final JButton zoomButton = new JButton();
    private final JButton optionsButton = new JButton();
    private List<SqlPlanExplainer.PlanOption> planOptions = List.of();
    @Nullable
    private Runnable loadAction;
    private View view;

    ExecutionPlanView() {
        headerLabel.setBorder(BorderFactory.createEmptyBorder(0, UIScale.scale(10), 0, UIScale.scale(10)));
        headerLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        diagramView = new PlanDiagramView(new PlanDiagramView.Listener() {
            @Override
            public void selected(@Nullable Object userObject) {
                selectItem(userObject);
            }

            @Override
            public void zoomChanged() {
                updateZoomLabel();
            }
        });

        table.setAutoResizeMode(JTable.AUTO_RESIZE_SUBSEQUENT_COLUMNS);
        table.setFillsViewportHeight(true);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setShowVerticalLines(false);
        table.getTableHeader().setReorderingAllowed(false);
        table.setDefaultRenderer(Object.class, new CellRenderer());
        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                showDetails();
                int index = table.getSelectedRow();
                diagramView.setSelected(index >= 0 && index < rows.size() ? rows.get(index).item : null);
            }
        });
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                int row = table.rowAtPoint(e.getPoint());
                if (row < 0 || !SwingUtilities.isLeftMouseButton(e)) {
                    return;
                }
                Row item = rows.get(row);
                Rectangle cell = table.getCellRect(row, 0, false);
                int arrowEnd = cell.x + UIScale.scale(4 + INDENT * (item.depth + 1));
                if ((e.getClickCount() == 1 && table.columnAtPoint(e.getPoint()) == 0 && e.getX() < arrowEnd) || e.getClickCount() == 2) {
                    toggle(item);
                }
            }
        });

        detailsTable.setFillsViewportHeight(true);
        detailsTable.setShowVerticalLines(false);
        detailsTable.getTableHeader().setReorderingAllowed(false);
        detailsTable.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            // The error in lines: the one value that says why there is no plan or why a node's properties are missing (other values keep one line and their tool tip)
            private final WrappingNote.MessageArea wrappedCell = createWrappedCell();

            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                super.getTableCellRendererComponent(t, value, isSelected, false, row, column);
                setToolTipText(value == null || value.toString().isEmpty() ? null : value.toString());
                if (column == 1 && row == detailsModel.wrappedRow) {
                    wrappedCell.setText(getText());
                    wrappedCell.setFont(getFont());
                    wrappedCell.setForeground(getForeground());
                    wrappedCell.setBackground(getBackground());
                    wrappedCell.setBorder(getBorder());
                    return wrappedCell;
                }
                return this;
            }
        });
        // The theme sets the row height again (which drops the wrapped row's height)
        detailsTable.addPropertyChangeListener("rowHeight", e -> fitWrappedRow(detailsTable)); //$NON-NLS-1$

        JScrollPane treeScroll = new JScrollPane(table);
        treeScroll.setBorder(BorderFactory.createEmptyBorder());
        JScrollPane diagramScroll = new JScrollPane(diagramView);
        diagramScroll.setBorder(BorderFactory.createEmptyBorder());
        JScrollPane detailsScroll = new JScrollPane(detailsTable);
        detailsScroll.setBorder(BorderFactory.createEmptyBorder());
        leftPanel.add(diagramScroll, View.GRAPHICAL.name());
        leftPanel.add(treeScroll, View.TREE.name());
        // The divider starts from the preferred widths: most of the room for the plan
        leftPanel.setPreferredSize(new Dimension(UIScale.scale(900), UIScale.scale(200)));
        detailsScroll.setPreferredSize(new Dimension(UIScale.scale(320), UIScale.scale(200)));
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, leftPanel, detailsScroll);
        split.setResizeWeight(0.72);
        split.setBorder(BorderFactory.createEmptyBorder());
        split.setContinuousLayout(true);
        mainPanel.add(split, CARD_SPLIT);
        mainPanel.add(rawView.getComponent(), CARD_RAW);
        component.add(createToolBar(), BorderLayout.NORTH);
        component.add(mainPanel, BorderLayout.CENTER);
        bindZoomKeys();
        View saved = CommonUtils.valueOf(View.class, getPreferences().getString(PREF_VIEW), View.GRAPHICAL);
        showView(saved);
        clear();
    }

    //////////////////////////////////////////////////////////
    // Views

    /**
     * The plan tab's own tool bar: the view switch, the tools of the shown view, then the header text.
     */
    @NotNull
    private JComponent createToolBar() {
        SegmentedPanel switchPanel = new SegmentedPanel();
        ButtonGroup group = new ButtonGroup();
        addViewButton(switchPanel, group, View.GRAPHICAL, PlanMessages.plan_view_graphical, PlanMessages.plan_view_graphical_tip);
        addViewButton(switchPanel, group, View.TREE, PlanMessages.plan_view_tree, PlanMessages.plan_view_tree_tip);
        addViewButton(switchPanel, group, View.RAW, PlanMessages.plan_view_raw, PlanMessages.plan_view_raw_tip);

        JToolBar toolBar = new JToolBar();
        toolBar.setFloatable(false);
        toolBar.setOpaque(false);
        toolBar.setBorder(UiSizes.createPadding(UiSizes.TOOL_WINDOW_TOOL_BAR_PADDING));
        toolBar.add(switchPanel);

        // Load a saved plan file, in every view (SWT's plan viewer had it beside its view switch)
        Action loadPlanAction = createAction(PlanMessages.plan_load, () -> {
            if (loadAction != null) {
                loadAction.run();
            }
        });
        loadPlanAction.putValue(Action.SHORT_DESCRIPTION, PlanMessages.plan_load_tip);
        toolBar.add(Box.createHorizontalStrut(UIScale.scale(8)));
        toolBar.add(UiIcons.createActionButton(loadPlanAction, "open")); //$NON-NLS-1$

        // Graphical: zoom out, zoom ratio (resets to 100%), zoom in, fit
        zoomButton.setAction(createAction("100%", diagramView::zoomActual)); //$NON-NLS-1$
        zoomButton.setToolTipText(PlanMessages.plan_zoom_actual);
        zoomButton.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
        zoomButton.setFocusable(false);
        addTool(toolBar, graphicalTools, Box.createHorizontalStrut(UIScale.scale(8)));
        addTool(toolBar, graphicalTools, UiIcons.createActionButton(createAction(NLS.bind(PlanMessages.plan_zoom_out, UiKeys.getCommandText()), diagramView::zoomOut), "zoom-out")); //$NON-NLS-1$
        addTool(toolBar, graphicalTools, zoomButton);
        addTool(toolBar, graphicalTools, UiIcons.createActionButton(createAction(NLS.bind(PlanMessages.plan_zoom_in, UiKeys.getCommandText()), diagramView::zoomIn), "zoom-in")); //$NON-NLS-1$
        addTool(toolBar, graphicalTools, UiIcons.createActionButton(createAction(PlanMessages.plan_zoom_fit, diagramView::zoomToFit), "zoom-fit")); //$NON-NLS-1$

        // Raw: statement picker, copy, save
        addTool(toolBar, rawTools, Box.createHorizontalStrut(UIScale.scale(8)));
        JComboBox<?> selector = rawView.getSelector();
        selector.setMaximumSize(new Dimension(UIScale.scale(180), selector.getPreferredSize().height));
        toolBar.add(selector);
        Action copyAction = createAction(PlanMessages.plan_raw_copy, rawView::copy);
        copyAction.putValue(Action.SHORT_DESCRIPTION, PlanMessages.plan_raw_copy_tip);
        Action saveAction = createAction(PlanMessages.plan_raw_save, rawView::saveAs);
        saveAction.putValue(Action.SHORT_DESCRIPTION, PlanMessages.plan_raw_save_tip);
        addTool(toolBar, rawTools, UiIcons.createToolButton(copyAction, "copy")); //$NON-NLS-1$
        addTool(toolBar, rawTools, UiIcons.createToolButton(saveAction, "save")); //$NON-NLS-1$

        // PostgreSQL EXPLAIN options of the next estimated plan (setPlanOptions)
        optionsButton.setText(PlanMessages.plan_options);
        optionsButton.setToolTipText(PlanMessages.plan_options_tip);
        optionsButton.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
        optionsButton.putClientProperty(FlatClientProperties.STYLE, UiSizes.TEXT_TOOL_BUTTON_STYLE);
        optionsButton.setFocusable(false);
        optionsButton.setVisible(false);
        optionsButton.addActionListener(e -> showPlanOptions());
        toolBar.add(Box.createHorizontalStrut(UIScale.scale(8)));
        toolBar.add(optionsButton);

        JPanel bar = new JPanel(new BorderLayout());
        bar.setOpaque(false);
        bar.add(toolBar, BorderLayout.WEST);
        bar.add(headerLabel, BorderLayout.CENTER);
        return bar;
    }

    private void addViewButton(@NotNull JPanel panel, @NotNull ButtonGroup group, @NotNull View target, @NotNull String text, @NotNull String toolTip) {
        JToggleButton button = new JToggleButton(text);
        button.setToolTipText(toolTip);
        button.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
        button.putClientProperty(FlatClientProperties.STYLE, UiSizes.TEXT_TOOL_BUTTON_STYLE);
        button.setFocusable(false);
        button.addActionListener(e -> {
            showView(target);
            getPreferences().setValue(PREF_VIEW, target.name());
            PrefUtils.savePreferenceStore(getPreferences());
        });
        group.add(button);
        panel.add(button);
        viewButtons.put(target, button);
    }

    private static void addTool(@NotNull JToolBar toolBar, @NotNull List<Component> tools, @NotNull Component tool) {
        toolBar.add(tool);
        tools.add(tool);
    }

    @NotNull
    private static Action createAction(@NotNull String name, @NotNull Runnable task) {
        return new AbstractAction(name) {
            @Override
            public void actionPerformed(ActionEvent e) {
                task.run();
            }
        };
    }

    private void showView(@NotNull View newView) {
        view = newView;
        JToggleButton button = viewButtons.get(newView);
        if (button != null && !button.isSelected()) {
            button.setSelected(true);
        }
        for (Component tool : graphicalTools) {
            tool.setVisible(newView == View.GRAPHICAL);
        }
        for (Component tool : rawTools) {
            tool.setVisible(newView == View.RAW);
        }
        rawView.getSelector().setVisible(newView == View.RAW && rawView.getSelector().getItemCount() > 1);
        if (newView == View.RAW) {
            mainCards.show(mainPanel, CARD_RAW);
        } else {
            leftCards.show(leftPanel, newView.name());
            mainCards.show(mainPanel, CARD_SPLIT);
        }
        component.revalidate();
        component.repaint();
    }

    @NotNull
    View getView() {
        return view;
    }

    /**
     * The EXPLAIN options the query window's connection offers for estimated plans ({@link SqlPlanExplainer#getOptions}); the
     * Options button shows only when there are some.
     */
    void setPlanOptions(@NotNull List<SqlPlanExplainer.PlanOption> options) {
        planOptions = List.copyOf(options);
        optionsButton.setVisible(!planOptions.isEmpty());
    }

    /**
     * The planner of the estimated plans added after the last {@link #clear} when it writes plan files: the raw view's
     * Save As offers a plan file (.dbplan) that Load Execution Plan reads.
     */
    void setPlanSerializer(@Nullable DBCQueryPlannerSerializable serializer) {
        rawView.setSerializer(serializer);
    }

    /**
     * What the tool bar's Load Execution Plan button does (the query window's {@code loadPlan}).
     */
    void setLoadAction(@NotNull Runnable action) {
        loadAction = action;
    }

    private void showPlanOptions() {
        JPopupMenu popup = new JPopupMenu();
        for (SqlPlanExplainer.PlanOption option : planOptions) {
            JCheckBoxMenuItem item = new JCheckBoxMenuItem(option.getKeyword(), option.isSelected());
            item.addActionListener(e -> option.setSelected(item.isSelected()));
            popup.add(item);
        }
        popup.show(optionsButton, 0, optionsButton.getHeight());
    }

    private void bindZoomKeys() {
        InputMap inputs = diagramView.getInputMap(JComponent.WHEN_FOCUSED);
        ActionMap actions = diagramView.getActionMap();
        inputs.put(UiKeys.command(KeyEvent.VK_EQUALS), "zoomIn"); //$NON-NLS-1$
        inputs.put(UiKeys.command(KeyEvent.VK_ADD), "zoomIn"); //$NON-NLS-1$
        inputs.put(UiKeys.command(KeyEvent.VK_MINUS), "zoomOut"); //$NON-NLS-1$
        inputs.put(UiKeys.command(KeyEvent.VK_SUBTRACT), "zoomOut"); //$NON-NLS-1$
        inputs.put(UiKeys.command(KeyEvent.VK_0), "zoomActual"); //$NON-NLS-1$
        actions.put("zoomIn", createAction("zoomIn", diagramView::zoomIn)); //$NON-NLS-1$ //$NON-NLS-2$
        actions.put("zoomOut", createAction("zoomOut", diagramView::zoomOut)); //$NON-NLS-1$ //$NON-NLS-2$
        actions.put("zoomActual", createAction("zoomActual", diagramView::zoomActual)); //$NON-NLS-1$ //$NON-NLS-2$
    }

    private void updateZoomLabel() {
        zoomButton.setText(Math.round(diagramView.getZoom() * 100) + "%"); //$NON-NLS-1$
    }

    /**
     * Selects a diagram item in the tree (which shows its properties); an item hidden in a collapsed branch only shows its properties.
     */
    private void selectItem(@Nullable Object item) {
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).item == item) {
                table.getSelectionModel().setSelectionInterval(i, i);
                table.scrollRectToVisible(table.getCellRect(i, 0, true));
                return;
            }
        }
        table.clearSelection();
        showDetails(item);
        diagramView.setSelected(item);
    }

    /**
     * Rebuilds the graphical and raw views from the entries (the tree rows are rebuilt by {@link #rebuild}).
     */
    private void refreshViews() {
        diagramView.setStatements(PlanDiagramBuilder.build(entries));
        rawView.setEntries(entries);
        showView(view);
    }

    @NotNull
    private static DBPPreferenceStore getPreferences() {
        return ChromiteSwingActivator.getInstance().getPreferences();
    }

    /**
     * The view switch: toggle buttons side by side in one rounded outline.
     */
    private static final class SegmentedPanel extends JPanel {
        SegmentedPanel() {
            super(new FlowLayout(FlowLayout.LEFT, 0, 0));
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(1, 1, 1, 1));
        }

        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Color border = UIManager.getColor("Component.borderColor"); //$NON-NLS-1$
                g2.setColor(border != null ? border : getForeground());
                float arc = UIScale.scale(8f);
                g2.draw(new RoundRectangle2D.Float(0.5f, 0.5f, getWidth() - 1f, getHeight() - 1f, arc, arc));
            } finally {
                g2.dispose();
            }
        }
    }

    @NotNull
    JComponent getComponent() {
        return component;
    }

    boolean hasContent() {
        return !entries.isEmpty();
    }

    /**
     * Removes the plans and shows a message instead (e.g. while the plan is being made).
     */
    void clear(@NotNull String message) {
        // The next plans say themselves whether they can be saved as a plan file (setPlanSerializer)
        rawView.setSerializer(null);
        entries.clear();
        collapsed.clear();
        if (!columns.isEmpty()) {
            // The table's columns follow this list: a next plan without property columns compares equal to it and keeps them
            columns = List.of();
            tableModel.fireTableStructureChanged();
        }
        headerLabel.setText(message);
        rebuild();
        refreshViews();
    }

    void clear() {
        // The keys of Query > Display Estimated Plan and Include Actual Plan (MainFrame)
        clear(UiKeys.format(EditorMessages.editor_plan_empty, UiKeys.command(KeyEvent.VK_L), UiKeys.command(KeyEvent.VK_M)));
    }

    /**
     * Adds a statement's plan to the three views. A plan whose nodes the views can't read (a planner's node getter that
     * throws, a null where the model promises a value) is shown as a statement whose plan failed, with that error
     * ({@link ErrorText}, as the explain step reports a planner's failure): otherwise the exception would stop the views
     * half-built on the EDT, and the tab would stay blank with the error in the log only.
     */
    void addEntry(@NotNull Entry entry) {
        entries.add(entry);
        try {
            showEntries(entry.plan() != null);
        } catch (Throwable e) {
            log.debug("Can't show the execution plan", e);
            entries.set(entries.size() - 1, new Entry(entry.query(), null, ErrorText.describe(e), entry.actual()));
            // The columns may hold the failed plan's node classes
            showEntries(true);
        }
        if (table.getSelectedRow() < 0 && !rows.isEmpty()) {
            table.getSelectionModel().setSelectionInterval(0, 0);
        }
    }

    /**
     * Rebuilds the header, the tree rows and their column widths (which read every shown node through the table's
     * renderer), the graphical and the raw view from the entries.
     */
    private void showEntries(boolean newPlan) {
        if (newPlan) {
            collectColumns();
        }
        updateHeader();
        rebuild();
        fitColumns();
        refreshViews();
    }

    private void updateHeader() {
        long failed = entries.stream().filter(e -> e.plan() == null).count();
        long actual = 0;
        long estimated = 0;
        for (Entry entry : entries) {
            // A plan can hold several statements (a SQL Server batch has one plan with a root node per statement)
            int statements = entry.plan() == null ? 1 : Math.max(1, DBCPlanUtils.getRootNodes(entry.plan(), NODE_OPTIONS).size());
            if (entry.actual()) {
                actual += statements;
            } else {
                estimated += statements;
            }
        }
        // Both kinds: a script with EXPLAIN and EXPLAIN ANALYZE statements
        StringJoiner kinds = new StringJoiner(", "); //$NON-NLS-1$
        if (actual > 0) {
            kinds.add(NLS.bind(actual == 1
                ? EditorMessages.editor_plan_header_actual_one : EditorMessages.editor_plan_header_actual_many, actual));
        }
        if (estimated > 0) {
            kinds.add(NLS.bind(estimated == 1
                ? EditorMessages.editor_plan_header_estimated_one : EditorMessages.editor_plan_header_estimated_many, estimated));
        }
        String text = kinds.toString();
        if (failed > 0) {
            text = NLS.bind(EditorMessages.editor_plan_header_failed, text, failed);
        }
        headerLabel.setText(text);
    }

    /**
     * Viewable properties of every node class in the plans, in property order (SWT list columns).
     */
    private void collectColumns() {
        Map<Class<?>, Boolean> classes = new LinkedHashMap<>();
        for (Entry entry : entries) {
            if (entry.plan() != null) {
                for (DBCPlanNode node : DBCPlanUtils.getRootNodes(entry.plan(), NODE_OPTIONS)) {
                    collectClasses(node, classes);
                }
            }
        }
        Map<String, ObjectPropertyDescriptor> byId = new LinkedHashMap<>();
        for (Class<?> nodeClass : classes.keySet()) {
            for (ObjectPropertyDescriptor property : ObjectAttributeDescriptor.extractAnnotations(null, nodeClass, null, null)) {
                if (property.isViewable() && !NODE_TYPE_PROPERTY.equals(property.getId())) {
                    byId.putIfAbsent(property.getId(), property);
                }
            }
        }
        List<ObjectPropertyDescriptor> newColumns = new ArrayList<>(byId.values());
        if (!newColumns.equals(columns)) {
            columns = newColumns;
            tableModel.fireTableStructureChanged();
        }
    }

    private static void collectClasses(@NotNull DBCPlanNode node, @NotNull Map<Class<?>, Boolean> classes) {
        classes.putIfAbsent(node.getClass(), Boolean.TRUE);
        for (DBCPlanNode child : DBCPlanUtils.getChildNodes(node)) {
            collectClasses(child, classes);
        }
    }

    /**
     * Fits the columns to their header and the shown rows, measured with the table's renderer (indentation and font
     * included). The operation column fits the plan nodes only: a statement row is the SQL text, which the details show
     * in full. Property values are capped so that one long value (a filter, an output list) does not take the view.
     */
    private void fitColumns() {
        boolean hasNodes = rows.stream().anyMatch(row -> row.item instanceof DBCPlanNode);
        int measuredRows = Math.min(rows.size(), MEASURED_ROWS);
        for (int column = 0; column < table.getColumnCount(); column++) {
            TableColumn tableColumn = table.getColumnModel().getColumn(column);
            TableCellRenderer headerRenderer = tableColumn.getHeaderRenderer() != null
                ? tableColumn.getHeaderRenderer() : table.getTableHeader().getDefaultRenderer();
            int width = headerRenderer.getTableCellRendererComponent(table, tableColumn.getHeaderValue(), false, false, -1, column)
                .getPreferredSize().width;
            for (int row = 0; row < measuredRows; row++) {
                if (column == 0 && hasNodes && !(rows.get(row).item instanceof DBCPlanNode)) {
                    continue;
                }
                width = Math.max(width, table.prepareRenderer(table.getCellRenderer(row, column), row, column).getPreferredSize().width);
            }
            int minWidth = UIScale.scale(column == 0 ? MIN_OPERATION_WIDTH : MIN_PROPERTY_WIDTH);
            int maxWidth = UIScale.scale(column == 0 ? MAX_OPERATION_WIDTH : MAX_PROPERTY_WIDTH);
            tableColumn.setMinWidth(minWidth);
            tableColumn.setPreferredWidth(Math.clamp(width + UIScale.scale(COLUMN_PADDING), minWidth, maxWidth));
        }
    }

    //////////////////////////////////////////////////////////
    // Tree rows

    private void toggle(@NotNull Row row) {
        if (!row.expandable) {
            return;
        }
        if (!collapsed.remove(row.item)) {
            collapsed.add(row.item);
        }
        Object selected = table.getSelectedRow() >= 0 ? rows.get(table.getSelectedRow()).item : null;
        rebuild();
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).item == selected) {
                table.getSelectionModel().setSelectionInterval(i, i);
                break;
            }
        }
    }

    private void rebuild() {
        rows.clear();
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            List<? extends DBCPlanNode> roots = entry.plan() == null ? List.of() : DBCPlanUtils.getRootNodes(entry.plan(), NODE_OPTIONS);
            rows.add(new Row(entry, 0, !roots.isEmpty(), i + 1));
            if (!collapsed.contains(entry)) {
                for (DBCPlanNode root : roots) {
                    addNodeRows(root, 1);
                }
            }
        }
        tableModel.fireTableDataChanged();
        showDetails();
    }

    private void addNodeRows(@NotNull DBCPlanNode node, int depth) {
        List<DBCPlanNode> nested = DBCPlanUtils.getChildNodes(node);
        boolean expandable = !nested.isEmpty();
        rows.add(new Row(node, depth, expandable, 0));
        if (expandable && !collapsed.contains(node)) {
            for (DBCPlanNode child : nested) {
                addNodeRows(child, depth + 1);
            }
        }
    }

    /**
     * A visible row: a statement ({@link Entry}) or a plan node.
     *
     * @param number one-based statement number for statement rows
     */
    private record Row(@NotNull Object item, int depth, boolean expandable, int number) {
    }

    @NotNull
    private String getTreeText(@NotNull Row row) {
        if (row.item instanceof Entry entry) {
            String firstLine = entry.query().strip().lines().findFirst().orElse("");
            String text = NLS.bind(EditorMessages.editor_plan_query, row.number, GeneralUtils.truncateText(firstLine, 200));
            return entry.error() != null ? text + " - " + entry.error() : text;
        }
        DBCPlanNode node = (DBCPlanNode) row.item;
        String type = node.getNodeType();
        return CommonUtils.isEmpty(type) ? CommonUtils.notEmpty(node.getNodeName()) : type;
    }

    @Nullable
    private Object getValue(@NotNull Row row, int column) {
        if (column == 0) {
            return getTreeText(row);
        }
        if (!(row.item instanceof DBCPlanNode node)) {
            return null;
        }
        ObjectPropertyDescriptor property = columns.get(column - 1);
        if (!property.getGetter().getDeclaringClass().isInstance(node)) {
            return null;
        }
        try {
            return formatValue(property.readValue(node, null, true));
        } catch (Exception e) {
            log.debug("Can't read plan node property " + property.getId(), e);
            return null;
        }
    }

    @NotNull
    private static String formatValue(@Nullable Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof DBPNamedObject named) {
            return CommonUtils.notEmpty(named.getName());
        }
        if (value instanceof Double number && number == Math.rint(number) && Math.abs(number) < 1e15) {
            return String.valueOf(number.longValue());
        }
        return CommonUtils.notEmpty(DBValueFormatting.getDefaultValueDisplayString(value, DBDDisplayFormat.UI));
    }

    private final class PlanTableModel extends AbstractTableModel {
        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return columns.size() + 1;
        }

        @Override
        public String getColumnName(int column) {
            return column == 0 ? EditorMessages.editor_plan_operation : columns.get(column - 1).getDisplayName();
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            return getValue(rows.get(rowIndex), columnIndex);
        }
    }

    /**
     * Tree column with indentation, arrow and icon; scan rows tinted; numbers right-aligned.
     */
    private final class CellRenderer extends DefaultTableCellRenderer {
        private Row row;
        private boolean treeColumn;

        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected, boolean hasFocus, int rowIndex, int column) {
            // The renderer keeps colors set for a cell as its "unselected" colors: start from the table's colors again
            setForeground(null);
            setBackground(null);
            super.getTableCellRendererComponent(t, value, isSelected, false, rowIndex, column);
            row = rows.get(rowIndex);
            treeColumn = column == 0;
            setFont(t.getFont().deriveFont(row.item instanceof Entry ? Font.BOLD : Font.PLAIN));
            setToolTipText(value == null || value.toString().isEmpty() ? null : value.toString());
            setHorizontalAlignment(!treeColumn && isNumeric(value) ? RIGHT : LEFT);
            if (treeColumn) {
                setBorder(BorderFactory.createEmptyBorder(0, UIScale.scale(4 + INDENT * (row.depth + 1)), 0, UIScale.scale(4)));
                setIcon(row.item instanceof Entry ? UiIcons.get("plan") : null); //$NON-NLS-1$
            } else {
                setIcon(null);
            }
            if (row.item instanceof Entry entry && entry.error() != null && !isSelected) {
                setForeground(UIManager.getColor("Chromite.status.error")); //$NON-NLS-1$
            }
            if (!isSelected && row.item instanceof DBCPlanNode node) {
                Color tint = switch (node.getNodeKind()) {
                    case TABLE_SCAN -> UIManager.getColor("Chromite.status.error"); //$NON-NLS-1$
                    case INDEX_SCAN -> UIManager.getColor("Chromite.status.warning"); //$NON-NLS-1$
                    default -> null;
                };
                if (tint != null) {
                    setBackground(blend(t.getBackground(), tint, 0.16f));
                }
            }
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (treeColumn && row != null && row.expandable) {
                // Expand arrow left of the text, in the indentation of the row
                Graphics2D g2 = (Graphics2D) g.create();
                try {
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g2.setColor(UIManager.getColor("Label.disabledForeground")); //$NON-NLS-1$
                    int size = UIScale.scale(4);
                    int cx = UIScale.scale(4 + INDENT * row.depth + INDENT / 2);
                    int cy = getHeight() / 2;
                    Polygon arrow = new Polygon();
                    if (collapsed.contains(row.item)) {
                        arrow.addPoint(cx - size / 2, cy - size);
                        arrow.addPoint(cx + size / 2 + 1, cy);
                        arrow.addPoint(cx - size / 2, cy + size);
                    } else {
                        arrow.addPoint(cx - size, cy - size / 2);
                        arrow.addPoint(cx + size, cy - size / 2);
                        arrow.addPoint(cx, cy + size / 2 + 1);
                    }
                    g2.fillPolygon(arrow);
                } finally {
                    g2.dispose();
                }
            }
        }
    }

    private static boolean isNumeric(@Nullable Object value) {
        if (value == null) {
            return false;
        }
        String text = value.toString();
        if (text.isEmpty()) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!Character.isDigit(c) && c != '.' && c != ',' && c != '-' && c != 'E' && c != 'e') {
                return false;
            }
        }
        return true;
    }

    @NotNull
    private static Color blend(@NotNull Color base, @NotNull Color tint, float amount) {
        return new Color(
            Math.round(base.getRed() + (tint.getRed() - base.getRed()) * amount),
            Math.round(base.getGreen() + (tint.getGreen() - base.getGreen()) * amount),
            Math.round(base.getBlue() + (tint.getBlue() - base.getBlue()) * amount));
    }

    //////////////////////////////////////////////////////////
    // Details

    private void showDetails() {
        int index = table.getSelectedRow();
        showDetails(index >= 0 && index < rows.size() ? rows.get(index).item : null);
    }

    /**
     * Shows the properties of a statement or plan node in the details table.
     */
    private void showDetails(@Nullable Object item) {
        List<String[]> properties = new ArrayList<>();
        int errorRow = -1;
        if (item != null) {
            if (item instanceof Entry entry) {
                properties.add(new String[]{EditorMessages.editor_plan_statement, SqlFileContent.toEditorText(entry.query().strip())});
                if (entry.plan() != null) {
                    try {
                        String planQuery = entry.plan().getPlanQueryString();
                        if (!planQuery.equals(entry.query()) && !planQuery.equals(entry.query().strip())) {
                            properties.add(new String[]{EditorMessages.editor_plan_plan_query, SqlFileContent.toEditorText(planQuery)});
                        }
                    } catch (Exception e) {
                        log.debug("Can't read the plan query", e);
                    }
                }
                properties.add(new String[]{EditorMessages.editor_plan_plan, entry.actual() ? EditorMessages.editor_plan_actual : EditorMessages.editor_plan_estimated});
                if (entry.error() != null) {
                    errorRow = properties.size();
                    properties.add(new String[]{EditorMessages.editor_plan_error, entry.error()});
                }
            } else if (item instanceof DBCPlanNode node) {
                try {
                    readNodeProperties(node, properties);
                } catch (Throwable e) {
                    // A node getter only the details read (its description, its property list) failed: what was read, then why the rest is missing
                    log.debug("Can't read the plan node properties", e);
                    errorRow = properties.size();
                    properties.add(new String[]{EditorMessages.editor_plan_error, ErrorText.describe(e)});
                }
            }
        }
        detailsModel.setProperties(properties, errorRow);
        fitWrappedRow(detailsTable);
    }

    @NotNull
    private static WrappingNote.MessageArea createWrappedCell() {
        WrappingNote.MessageArea cell = new WrappingNote.MessageArea(""); //$NON-NLS-1$
        cell.setLineWrap(true);
        cell.setWrapStyleWord(true);
        cell.setEditable(false);
        cell.setOpaque(true);
        return cell;
    }

    /**
     * Gives the wrapped row of the details table the height of its lines at the value column's width; the other rows keep
     * the table's row height. A planner's error is often longer than the column (the tree row and the graphical view's
     * note show it in one line), so this row is the place where it is read whole at every width of the tab.
     */
    private void fitWrappedRow(@NotNull JTable details) {
        int row = detailsModel.wrappedRow;
        if (row < 0 || row >= details.getRowCount() || details.getColumnCount() < 2) {
            return;
        }
        Component cell = details.prepareRenderer(details.getCellRenderer(row, 1), row, 1);
        cell.setSize(details.getColumnModel().getColumn(1).getWidth(), Short.MAX_VALUE);
        int height = Math.max(details.getRowHeight(), cell.getPreferredSize().height);
        if (details.getRowHeight(row) != height) {
            details.setRowHeight(row, height);
        }
    }

    private static void readNodeProperties(@NotNull DBCPlanNode node, @NotNull List<String[]> properties) {
        DBPPropertySource source;
        if (node instanceof DBPPropertySource ownSource) {
            source = ownSource;
        } else {
            PropertyCollector collector = new PropertyCollector(node, false);
            collector.collectProperties();
            source = collector;
        }
        VoidProgressMonitor monitor = new VoidProgressMonitor();
        for (DBPPropertyDescriptor property : source.getProperties()) {
            if (property.isHidden()) {
                continue;
            }
            try {
                String value = formatValue(source.getPropertyValue(monitor, property.getId()));
                if (!value.isEmpty()) {
                    properties.add(new String[]{property.getDisplayName(), value});
                }
            } catch (Exception e) {
                log.debug("Can't read plan node property " + property.getId(), e);
            }
        }
        if (!CommonUtils.isEmpty(node.getNodeDescription())
            && properties.stream().noneMatch(p -> p[1].equals(node.getNodeDescription()))) {
            properties.add(new String[]{EditorMessages.editor_common_description, node.getNodeDescription()});
        }
    }

    private static final class DetailsModel extends AbstractTableModel {
        private List<String[]> properties = List.of();
        // The row whose value is shown in lines (the error of a failed statement or of a node that can't be read), -1 for none
        private int wrappedRow = -1;

        void setProperties(@NotNull List<String[]> properties, int wrappedRow) {
            this.properties = properties;
            this.wrappedRow = wrappedRow;
            fireTableDataChanged();
        }

        @Override
        public int getRowCount() {
            return properties.size();
        }

        @Override
        public int getColumnCount() {
            return 2;
        }

        @Override
        public String getColumnName(int column) {
            return column == 0 ? EditorMessages.editor_plan_property : EditorMessages.editor_common_value;
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            return properties.get(rowIndex)[columnIndex];
        }
    }
}
