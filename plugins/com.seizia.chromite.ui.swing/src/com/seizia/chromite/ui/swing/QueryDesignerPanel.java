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
import com.seizia.chromite.ui.swing.internal.ToolsMessages;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.osgi.util.NLS;
import org.fife.ui.rtextarea.RTextScrollPane;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.DBRRunnableWithReturn;
import com.seizia.chromite.model.sql.SQLJoinKind;
import com.seizia.chromite.model.sql.builder.SQLSelectBuilder;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.runtime.DBWorkbench;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.dnd.DropTargetAdapter;
import java.awt.dnd.DropTargetDropEvent;
import java.awt.dnd.DropTargetEvent;
import java.awt.dnd.DropTargetListener;
import java.awt.event.ActionEvent;
import java.awt.event.HierarchyEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Point2D;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.TooManyListenersException;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 쿼리 디자이너 문서 탭: 고른 테이블의 상자에서 열과 조인을 고르고 열 표에서 조건·정렬·그룹을 정하면 아래에 SELECT가 나온다.
 *
 * 설계:
 * <ul>
 *     <li>그림은 ER 다이어그램의 캔버스와 그리기를 그대로 쓰고({@link ErdCanvas}, {@link ErdRenderer.Marks}), 확대와 단축키도 같다.</li>
 *     <li>SQL은 보기만 한다. 고칠 수 있으면 그림과 어긋나고, 고친 SQL을 그림으로 되돌리려면 버리는 부분이 생긴다. 고치고 실행하는 곳은 새 쿼리
 *     창이고, 이 화면은 아무것도 실행하지 않는다.</li>
 *     <li>쿼리 창의 문장에서 열었으면({@link QueryDesignerStatement}) 그 문장을 바꿀 수도 있다. 바꿀 수 없게 된 까닭은 단추의 도구 설명에 있고, 새 쿼리
 *     창은 언제나 열 수 있다.</li>
 *     <li>열과 외래 키는 테이블을 넣을 때 작업 스레드에서 한 번 읽고 탭을 닫으면 취소한다. 탐색기가 읽는 모델 API를 쓰므로 세션을 따로 열지 않는다.
 *     한 번에 한 읽기만 한다: 읽는 동안에는 테이블을 놓을 수 없다.</li>
 *     <li>앞의 바깥 조인이 남긴 행을 버리는 조인은 경고 색으로 보인다. SQL은 돌고 맞아 보여서 행이 빠진 것을 알기 어렵다. 사용자가 뜻한 것일 수
 *     있으므로 막거나 고치지 않는다.</li>
 *     <li>탭을 닫을 때 묻지 않는다(ER 다이어그램과 같음). 저장할 것이 없고, 고른 것은 다시 고를 수 있다.</li>
 *     <li>완성되지 않은 SELECT는 쿼리 창으로 보내지 않는다. 까닭은 단추의 도구 설명에 있다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (docs/chromite/query-designer.md)
 * - 2026-12-29 열 표({@link QueryDesignerGrid}), DISTINCT, 최대 행 수 (docs/chromite/query-designer.md "열 표")
 * - 2026-12-29 탐색기에서 테이블 끌어 놓기({@link TableDropHandler}), 열에서 열로 선 긋기 (docs/chromite/query-designer.md)
 * - 2026-12-29 쿼리 창의 문장 열기와 적용 (docs/chromite/query-designer.md "쿼리 창의 문장")
 */
final class QueryDesignerPanel extends JPanel implements ToolDocument {

    private static final Log log = Log.getLog(QueryDesignerPanel.class);

    private static final String CARD_MESSAGE = "message"; //$NON-NLS-1$
    private static final String CARD_DESIGNER = "designer"; //$NON-NLS-1$
    /**
     * Tables named in the tab's tool tip.
     */
    private static final int TOOL_TIP_TABLES = 3;
    private static final int LIMIT_COLUMNS = 6;
    /**
     * The largest limit every server takes.
     */
    private static final long MAX_LIMIT = Integer.MAX_VALUE;

    private final List<DBSEntity> tables;
    private final ObjectExplorerPanel.QueryWindows queryWindows;
    /**
     * The statement the designer was opened from, or null.
     */
    @Nullable
    private final QueryDesignerStatement statement;
    private final ErdRenderer renderer = new ErdRenderer();
    private final ErdCanvas canvas;
    private final QueryDesignerGrid grid;
    private final JCheckBox distinctBox = new JCheckBox("DISTINCT"); //$NON-NLS-1$
    private final JTextField limitField = new JTextField(LIMIT_COLUMNS);
    private final SqlEditorPanel.SqlTextArea sqlArea = new SqlEditorPanel.SqlTextArea();
    private final CardLayout cards = new CardLayout();
    private final JPanel center = new JPanel(cards);
    private final JLabel messageLabel = new JLabel(ErdMessages.erd_loading, SwingConstants.CENTER);
    private final Action applyAction;
    private final Action openAction;
    private final Action zoomInAction;
    private final Action zoomOutAction;
    private final Action zoomActualAction;
    private final Action fitAction;
    private final Action layoutAction;
    /**
     * Reads the tables; null when nothing is read.
     */
    @Nullable
    private AbstractJob readJob;
    @Nullable
    private QueryDesignerModel model;
    private boolean disposed;

    /**
     * @param tables tables and views of {@link QueryDesignerModel#canDesign}, in the order of the FROM clause
     */
    QueryDesignerPanel(@NotNull List<DBSEntity> tables, @NotNull ObjectExplorerPanel.QueryWindows queryWindows) {
        this(tables, queryWindows, null);
        DBSEntity root = this.tables.getFirst();
        read(monitor -> new QueryDesignerModel(root, QueryDesignerModel.read(monitor, List.of(), this.tables)), this::loaded,
            () -> messageLabel.setText(QueryDesignerMessages.qd_load_failed));
    }

    /**
     * @param statement the statement of a query window
     * @param model     the statement read ({@link QueryDesignerModel#open})
     */
    QueryDesignerPanel(@NotNull QueryDesignerStatement statement, @NotNull QueryDesignerModel model,
                       @NotNull ObjectExplorerPanel.QueryWindows queryWindows) {
        this(model.getTables().stream().map(table -> table.entity().object).toList(), queryWindows, statement);
        loaded(model);
        // Not the row limit, where a key would change the statement
        SwingUtilities.invokeLater(canvas::requestFocusInWindow);
    }

    private QueryDesignerPanel(@NotNull List<DBSEntity> tables, @NotNull ObjectExplorerPanel.QueryWindows queryWindows,
                               @Nullable QueryDesignerStatement statement) {
        super(new BorderLayout());
        this.tables = List.copyOf(tables);
        this.queryWindows = queryWindows;
        this.statement = statement;

        CanvasListener canvasListener = new CanvasListener();
        canvas = new ErdCanvas(renderer, canvasListener);
        canvas.getAccessibleContext().setAccessibleName(QueryDesignerMessages.qd_title);

        grid = new QueryDesignerGrid(new QueryDesignerGrid.Listener() {
            @Override
            public void queryChanged() {
                QueryDesignerPanel.this.queryChanged();
            }

            @NotNull
            @Override
            public String getLostRowsToolTip(@NotNull List<SQLSelectBuilder.LostRows> lostRows) {
                return describeLostRows(lostRows);
            }
        });
        grid.getAccessibleContext().setAccessibleName(QueryDesignerMessages.qd_column);

        applyAction = createAction(QueryDesignerMessages.qd_apply, this::applyToQueryWindow);
        openAction = createAction(ToolsMessages.script_preview_open, this::openQueryWindow);
        zoomInAction = createAction(NLS.bind(ErdMessages.erd_zoom_in, UiKeys.getCommandText()), canvas::zoomIn);
        zoomOutAction = createAction(NLS.bind(ErdMessages.erd_zoom_out, UiKeys.getCommandText()), canvas::zoomOut);
        zoomActualAction = createAction("100%", () -> canvas.setZoom(1.0, null)); //$NON-NLS-1$
        zoomActualAction.putValue(Action.SHORT_DESCRIPTION, ErdMessages.erd_zoom_actual);
        fitAction = createAction(ErdMessages.erd_zoom_fit, canvas::zoomToFit);
        layoutAction = createAction(ErdMessages.erd_layout, this::layoutTables);
        for (Action action : List.of(applyAction, openAction, zoomInAction, zoomOutAction, zoomActualAction, fitAction, layoutAction)) {
            action.setEnabled(false);
        }

        JButton zoomButton = new JButton(zoomActualAction);
        zoomButton.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
        zoomButton.setFocusable(false);
        JToolBar toolBar = new OverflowToolBar();
        toolBar.setOpaque(false);
        if (statement != null) {
            JButton applyButton = UiIcons.createToolButton(applyAction, "check"); //$NON-NLS-1$
            // The query window changes while the designer is open: looked at again before the button can be used
            applyButton.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    updateApplyAction();
                }
            });
            addHierarchyListener(e -> {
                if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing()) {
                    updateApplyAction();
                }
            });
            toolBar.add(applyButton);
        }
        toolBar.add(UiIcons.createToolButton(openAction, "new-query")); //$NON-NLS-1$
        toolBar.addSeparator();
        distinctBox.setOpaque(false);
        distinctBox.setEnabled(false);
        distinctBox.addActionListener(e -> {
            model.setDistinct(distinctBox.isSelected());
            queryChanged();
        });
        toolBar.add(distinctBox);
        JLabel limitLabel = new JLabel(CoreMessages.options_max_rows);
        limitLabel.setLabelFor(limitField);
        limitLabel.setBorder(BorderFactory.createEmptyBorder(0, UIScale.scale(12), 0, UIScale.scale(6)));
        toolBar.add(limitLabel);
        NumberInputFilter.install(limitField, false);
        limitField.setEnabled(false);
        limitField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                limitChanged();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                limitChanged();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                // Attributes only
            }
        });
        toolBar.add(limitField);
        // Last: in a narrow window buttons go to the overflow menu, which can't take a field
        toolBar.addSeparator();
        toolBar.add(UiIcons.createActionButton(zoomOutAction, "zoom-out")); //$NON-NLS-1$
        toolBar.add(zoomButton);
        toolBar.add(UiIcons.createActionButton(zoomInAction, "zoom-in")); //$NON-NLS-1$
        toolBar.add(UiIcons.createActionButton(fitAction, "zoom-fit")); //$NON-NLS-1$
        toolBar.addSeparator();
        toolBar.add(UiIcons.createActionButton(layoutAction, "layout")); //$NON-NLS-1$
        toolBar.setBorder(UiSizes.createPadding(UiSizes.TOOL_WINDOW_TOOL_BAR_PADDING));
        add(toolBar, BorderLayout.NORTH);

        JScrollPane canvasScroll = new JScrollPane(canvas);
        canvasScroll.setBorder(BorderFactory.createEmptyBorder());
        canvasScroll.getVerticalScrollBar().setUnitIncrement(UIScale.scale(20));
        canvasScroll.getHorizontalScrollBar().setUnitIncrement(UIScale.scale(20));
        sqlArea.setDataSourceContainer(getContainer());
        sqlArea.setEditable(false);
        RTextScrollPane sqlScroll = new RTextScrollPane(sqlArea, true);
        sqlScroll.setBorder(BorderFactory.createEmptyBorder());
        // The gutter takes its colors from the theme too, so the theme is applied once the scroll pane exists
        sqlArea.applyTheme();
        JScrollPane gridScroll = new JScrollPane(grid);
        gridScroll.setBorder(BorderFactory.createEmptyBorder());
        JSplitPane details = new JSplitPane(JSplitPane.VERTICAL_SPLIT, gridScroll, sqlScroll);
        details.setResizeWeight(0.5);
        details.setBorder(BorderFactory.createEmptyBorder());
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, canvasScroll, details);
        split.setResizeWeight(0.5);
        split.setBorder(BorderFactory.createEmptyBorder());

        messageLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        center.add(messageLabel, CARD_MESSAGE);
        center.add(split, CARD_DESIGNER);
        add(center, BorderLayout.CENTER);

        bindKey(UiKeys.command(KeyEvent.VK_EQUALS), "zoomIn", zoomInAction); //$NON-NLS-1$
        bindKey(UiKeys.command(KeyEvent.VK_ADD), "zoomIn", zoomInAction); //$NON-NLS-1$
        bindKey(UiKeys.command(KeyEvent.VK_MINUS), "zoomOut", zoomOutAction); //$NON-NLS-1$
        bindKey(UiKeys.command(KeyEvent.VK_SUBTRACT), "zoomOut", zoomOutAction); //$NON-NLS-1$
        bindKey(UiKeys.command(KeyEvent.VK_0), "zoomActual", zoomActualAction); //$NON-NLS-1$

        // The context menu key and Shift+F10, as in the lists of Object Details
        Action menuAction = createAction("menu", canvasListener::showMenuOfSelection); //$NON-NLS-1$
        for (KeyStroke key : List.of(KeyStroke.getKeyStroke(KeyEvent.VK_CONTEXT_MENU, 0), KeyStroke.getKeyStroke(KeyEvent.VK_F10, InputEvent.SHIFT_DOWN_MASK))) {
            canvas.getInputMap().put(key, "menu"); //$NON-NLS-1$
        }
        canvas.getActionMap().put("menu", menuAction); //$NON-NLS-1$

        TableDropHandler dropHandler = new TableDropHandler();
        canvas.setTransferHandler(dropHandler);
        try {
            canvas.getDropTarget().addDropTargetListener(dropHandler.getEndListener());
        } catch (TooManyListenersException e) {
            // Swing's drop target takes any number
            throw new IllegalStateException(e);
        }
    }

    /**
     * Reads tables in a job.
     *
     * @param failed called before the error is shown
     */
    private <T> void read(@NotNull DBRRunnableWithReturn<T> reader, @NotNull Consumer<T> done, @NotNull Runnable failed) {
        readJob = new AbstractJob("Read tables of the query designer") { //$NON-NLS-1$
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                try {
                    T read = reader.runTask(monitor);
                    SwingUtilities.invokeLater(() -> finished(() -> done.accept(read)));
                } catch (Throwable e) {
                    SwingUtilities.invokeLater(() -> finished(() -> {
                        log.error("Error reading the tables of the query designer", e);
                        failed.run();
                        DBWorkbench.getPlatformUI().showError(QueryDesignerMessages.qd_title, QueryDesignerMessages.qd_load_failed, e);
                    }));
                }
                return Status.OK_STATUS;
            }

            private void finished(@NotNull Runnable command) {
                readJob = null;
                if (!disposed) {
                    command.run();
                }
            }
        };
        readJob.schedule();
    }

    //////////////////////////////////////////////////////////
    // ToolDocument

    @NotNull
    @Override
    public String getTitle() {
        return NLS.bind(QueryDesignerMessages.qd_tab_title, tables.getFirst().getName());
    }

    @NotNull
    @Override
    public String getToolTip() {
        String names = tables.stream().limit(TOOL_TIP_TABLES)
            .map(table -> DBUtils.getObjectFullName(table, DBPEvaluationContext.UI)).collect(Collectors.joining(", ")); //$NON-NLS-1$
        return NLS.bind(QueryDesignerMessages.qd_tab_tooltip, tables.size() > TOOL_TIP_TABLES ? names + ", …" : names, getContainer().getName()); //$NON-NLS-1$
    }

    @NotNull
    @Override
    public Icon getIcon() {
        return UiIcons.get("diagram"); //$NON-NLS-1$
    }

    @Override
    public void dispose() {
        disposed = true;
        if (readJob != null) {
            readJob.cancel();
        }
    }

    @NotNull
    private DBPDataSourceContainer getContainer() {
        return tables.getFirst().getDataSource().getContainer();
    }

    //////////////////////////////////////////////////////////
    // Content

    private void loaded(@NotNull QueryDesignerModel read) {
        model = read;
        renderer.marks = new ErdRenderer.Marks() {
            @Override
            public boolean isChecked(@NotNull ErdDiagramModel.Entity entity, @NotNull ErdDiagramModel.Column column) {
                return read.isSelected(entity, column);
            }

            @Nullable
            @Override
            public String getJoinText(@NotNull ErdDiagramModel.Link link) {
                SQLJoinKind kind = read.getJoinKind(link);
                return kind != null ? kind.name() : null;
            }

            @Override
            public boolean isWarning(@NotNull ErdDiagramModel.Link link) {
                return !read.getLostRows(link).isEmpty() || read.isOfDifferentKinds(link);
            }
        };
        renderer.measure(read.getDiagram().entities);
        ErdLayout.layout(read.getDiagram().entities, read.getDiagram().links);
        for (Action action : List.of(zoomInAction, zoomOutAction, zoomActualAction, fitAction, layoutAction)) {
            action.setEnabled(true);
        }
        distinctBox.setEnabled(true);
        distinctBox.setSelected(read.isDistinct());
        if (read.getLimit() > 0) {
            limitField.setText(String.valueOf(read.getLimit()));
        }
        limitField.setEnabled(read.hasLimit());
        limitField.setToolTipText(read.hasLimit() ? null : QueryDesignerMessages.qd_row_limit_unknown);
        grid.setQuery(read);
        diagramChanged();
        cards.show(center, CARD_DESIGNER);
        // After the scroll pane got its size
        SwingUtilities.invokeLater(canvas::zoomToFit);
    }

    /**
     * Boxes or lines were added or removed.
     */
    private void diagramChanged() {
        canvas.setModel(model.getDiagram());
        queryChanged();
    }

    private void queryChanged() {
        SQLSelectBuilder.Result result = model.getResult();
        if (!sqlArea.getText().equals(result.text())) {
            sqlArea.setText(result.text());
            sqlArea.setCaretPosition(0);
            sqlArea.discardAllEdits();
        }
        String problem = describeProblem(result);
        openAction.setEnabled(problem == null);
        openAction.putValue(Action.SHORT_DESCRIPTION, problem == null ? ToolsMessages.script_preview_open_tip : problem);
        updateApplyAction();
        grid.refresh();
        canvas.repaint();
    }

    private void updateApplyAction() {
        if (statement == null) {
            return;
        }
        String problem = describeProblem(model.getResult());
        String reason = problem != null ? problem : statement.getRefusal();
        applyAction.setEnabled(reason == null);
        applyAction.putValue(Action.SHORT_DESCRIPTION, reason == null ? QueryDesignerMessages.qd_apply_tip : reason);
    }

    @Nullable
    private String describeProblem(@NotNull SQLSelectBuilder.Result result) {
        String alias = result.source() != null ? result.source().getAlias() : null;
        QueryDesignerModel.Line invalid = model.getInvalidLine();
        return switch (result.problem()) {
            case NO_TABLE -> QueryDesignerMessages.qd_problem_no_table;
            case NOT_JOINED -> NLS.bind(QueryDesignerMessages.qd_problem_not_joined, alias);
            case MIXED_KINDS -> NLS.bind(QueryDesignerMessages.qd_problem_mixed_kinds, alias);
            case KIND_NOT_SUPPORTED -> NLS.bind(QueryDesignerMessages.qd_problem_kind_not_supported, alias);
            case NO_COLUMN -> QueryDesignerMessages.qd_problem_no_column;
            case SORT_NOT_SELECTED -> NLS.bind(QueryDesignerMessages.qd_problem_sort_not_selected, model.getProblemColumn());
            case null -> invalid != null
                ? NLS.bind(QueryDesignerMessages.qd_problem_condition, model.getName(invalid), invalid.getError()) : null;
        };
    }

    @NotNull
    private static String describeLostRows(@NotNull List<SQLSelectBuilder.LostRows> lostRows) {
        return NLS.bind(QueryDesignerMessages.qd_join_lost_rows,
            lostRows.stream().map(rows -> rows.kind().getText()).distinct().collect(Collectors.joining(", ")), //$NON-NLS-1$
            lostRows.stream().flatMap(rows -> rows.sources().stream()).map(SQLSelectBuilder.Source::getAlias).distinct()
                .collect(Collectors.joining(", "))); //$NON-NLS-1$
    }

    private void limitChanged() {
        String text = limitField.getText();
        // More digits than a long has are more rows than any limit
        model.setLimit(text.isEmpty() ? 0 : text.length() > 18 ? MAX_LIMIT : Math.min(Long.parseLong(text), MAX_LIMIT));
        queryChanged();
    }

    //////////////////////////////////////////////////////////
    // Commands

    private void applyToQueryWindow() {
        grid.finishEditing();
        updateApplyAction();
        if (applyAction.isEnabled()) {
            statement.replace(model.getResult().text());
            updateApplyAction();
        }
    }

    private void openQueryWindow() {
        grid.finishEditing();
        if (!openAction.isEnabled()) {
            // The text of the cell is not a value
            return;
        }
        if (statement != null) {
            statement.openCopy(model.getResult().text());
        } else {
            queryWindows.openScript(getContainer(), tables.getFirst(), model.getResult().text(), 0, false);
        }
    }

    private void layoutTables() {
        ErdLayout.layout(model.getDiagram().entities, model.getDiagram().links);
        canvas.diagramResized();
        canvas.zoomToFit();
    }

    private void addAgain(@NotNull ErdDiagramModel.Entity entity) {
        ErdDiagramModel.Entity added = model.addAgain(entity);
        renderer.measure(List.of(added));
        ErdLayout.placeNew(model.getDiagram().entities);
        diagramChanged();
    }

    /**
     * @param place where they were dropped, in diagram coordinates
     */
    private void addTables(@NotNull List<DBSEntity> objects, @NotNull Point2D place) {
        List<QueryDesignerModel.Table> shown = model.getTables();
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        read(monitor -> QueryDesignerModel.read(monitor, shown, objects), read -> {
            setCursor(null);
            grid.finishEditing();
            List<ErdDiagramModel.Entity> added = model.add(read);
            renderer.measure(added);
            ErdLayout.placeNew(model.getDiagram().entities, added, place.getX(), place.getY());
            diagramChanged();
            canvas.scrollToVisible(added);
        }, () -> setCursor(null));
    }

    /**
     * Takes tables dragged from Object Explorer. Files go to the main window, as from the places around the canvas
     * ({@link FileDropHandler}).
     */
    private final class TableDropHandler extends TransferHandler {
        @Override
        public boolean canImport(@NotNull TransferSupport support) {
            if (FileDropHandler.isFileDrop(support)) {
                return FileDropHandler.acceptsFiles(support);
            }
            List<DBSObject> objects = support.isDrop() ? getObjects(support) : null;
            if (objects == null) {
                return false;
            }
            String refusal = describeRefusal(objects);
            canvas.showToolTip(refusal, support.getDropLocation().getDropPoint());
            return refusal == null;
        }

        /**
         * Why tables can't be dropped now, or null.
         */
        @Nullable
        private String describeRefusal(@NotNull List<DBSObject> objects) {
            DBSEntity root = tables.getFirst();
            DBPDataSourceContainer container = getContainer();
            if (readJob != null) {
                return ErdMessages.erd_loading;
            }
            if (objects.isEmpty() || !objects.stream().allMatch(ObjectScripts::canSelect)) {
                return QueryDesignerMessages.qd_drop_tables_only;
            }
            if (objects.stream().anyMatch(object -> object.getDataSource() == null || object.getDataSource().getContainer() != container)) {
                return NLS.bind(QueryDesignerMessages.qd_drop_other_connection, container.getName());
            }
            if (!container.isConnected()) {
                return NLS.bind(ObjectExplorerMessages.oe_details_not_connected, container.getName());
            }
            if (!QueryDesignerModel.canDesign(Stream.concat(Stream.of(root), objects.stream()).toList())) {
                return NLS.bind(QueryDesignerMessages.qd_drop_other_database, QueryDesignerModel.getCatalogName(root));
            }
            return model.getDiagram().entities.size() + objects.size() > QueryDesignerModel.MAX_TABLES
                ? NLS.bind(QueryDesignerMessages.qd_too_many_tables, QueryDesignerModel.MAX_TABLES) : null;
        }

        /**
         * Hides the reason when the drag leaves or ends.
         */
        @NotNull
        private DropTargetListener getEndListener() {
            return new DropTargetAdapter() {
                @Override
                public void dragExit(DropTargetEvent event) {
                    canvas.showToolTip(null, new Point());
                }

                @Override
                public void drop(DropTargetDropEvent event) {
                    canvas.showToolTip(null, new Point());
                }
            };
        }

        @Override
        public boolean importData(@NotNull TransferSupport support) {
            if (FileDropHandler.isFileDrop(support)) {
                return FileDropHandler.importFiles(support);
            }
            List<DBSObject> objects = canImport(support) ? getObjects(support) : null;
            if (objects == null) {
                return false;
            }
            addTables(objects.stream().map(DBSEntity.class::cast).toList(), canvas.toDiagram(support.getDropLocation().getDropPoint()));
            return true;
        }

        /**
         * The dragged objects, or null when something else is dragged (a text).
         */
        @Nullable
        private static List<DBSObject> getObjects(@NotNull TransferSupport support) {
            DataFlavor flavor = ExplorerObjectCommands.DRAG_FLAVOR;
            if (flavor == null || !support.isDataFlavorSupported(flavor)) {
                return null;
            }
            try {
                return ((ExplorerObjectCommands.DragNames) support.getTransferable().getTransferData(flavor)).getObjects();
            } catch (UnsupportedFlavorException | IOException e) {
                log.debug("Can't read the dragged objects", e);
                return null;
            }
        }
    }

    private final class CanvasListener implements ErdCanvas.Listener {
        @Override
        public void entityOpened(@NotNull ErdDiagramModel.Entity entity) {
            // A double click on a box means nothing here
        }

        @Override
        public void popupRequested(@NotNull MouseEvent event, @Nullable ErdDiagramModel.Entity entity) {
            showMenu(entity, event.getX(), event.getY());
        }

        private void showMenu(@Nullable ErdDiagramModel.Entity entity, int x, int y) {
            JPopupMenu menu = new JPopupMenu();
            if (entity != null) {
                menu.add(createJoinMenu(entity));
                menu.addSeparator();
                Action addAgain = createAction(QueryDesignerMessages.qd_add_again, () -> addAgain(entity));
                // The boxes of the tables being read count too
                if (readJob != null || model.isFull()) {
                    addAgain.setEnabled(false);
                    addAgain.putValue(Action.SHORT_DESCRIPTION, readJob != null ? ErdMessages.erd_loading
                        : NLS.bind(QueryDesignerMessages.qd_too_many_tables, QueryDesignerModel.MAX_TABLES));
                }
                menu.add(addAgain);
                menu.add(createAction(QueryDesignerMessages.qd_remove, () -> {
                    model.remove(entity);
                    diagramChanged();
                }));
            } else {
                menu.add(layoutAction);
                menu.add(fitAction);
            }
            menu.show(canvas, x, y);
        }

        /**
         * The context menu key: the menu of the selected box, or of the empty space.
         */
        private void showMenuOfSelection() {
            if (model == null) {
                return;
            }
            Rectangle visible = canvas.getVisibleRect();
            if (canvas.getSelection().size() == 1) {
                ErdDiagramModel.Entity entity = canvas.getSelection().iterator().next();
                showMenu(entity, (int) (entity.centerX() * canvas.getZoom()), (int) ((entity.y + ErdRenderer.HEADER_HEIGHT) * canvas.getZoom()));
            } else {
                showMenu(null, visible.x, visible.y);
            }
        }

        @Nullable
        @Override
        public String getJoinToolTip(@NotNull ErdDiagramModel.Link link) {
            List<String> warnings = new ArrayList<>();
            List<SQLSelectBuilder.LostRows> lostRows = model.getLostRows(link);
            if (!lostRows.isEmpty()) {
                warnings.add(describeLostRows(lostRows));
            }
            if (model.isOfDifferentKinds(link)) {
                warnings.add(describeKinds(link.source(), link.sourceColumns().getFirst(), link.target(), link.targetColumns().getFirst()));
            }
            if (!warnings.isEmpty()) {
                return String.join("; ", warnings); //$NON-NLS-1$
            }
            SQLJoinKind kind = model.getJoinKind(link);
            List<String> kept = kind != null ? model.getKeptTables(link, kind) : List.of();
            return kept.isEmpty() ? null : NLS.bind(QueryDesignerMessages.qd_join_all_rows, String.join(", ", kept)); //$NON-NLS-1$
        }

        @Override
        public void layoutChanged() {
            // The places of the boxes are not part of the query
        }

        @Override
        public void zoomChanged() {
            zoomActualAction.putValue(Action.NAME, Math.round(canvas.getZoom() * 100) + "%"); //$NON-NLS-1$
        }

        @Override
        public void checkBoxPressed(@NotNull ErdDiagramModel.Entity entity, @Nullable ErdDiagramModel.Column column) {
            // The canvas takes the focus only after this click, and a cell being edited would lose its text with its row
            grid.finishEditing();
            model.toggle(entity, column);
            queryChanged();
        }

        @Override
        public void linkPressed(@NotNull ErdDiagramModel.Link link) {
            // A joined line is only selected by the click: its join goes by the menu, not by a slip of the mouse
            if (model.getJoinKind(link) == null) {
                setJoined(link, true);
            }
        }

        @Override
        public boolean drawsLines() {
            return true;
        }

        @NotNull
        @Override
        public ErdCanvas.LineCheck checkLine(@NotNull ErdDiagramModel.Entity source, @NotNull ErdDiagramModel.Column sourceColumn,
                                             @NotNull ErdDiagramModel.Entity target, @NotNull ErdDiagramModel.Column targetColumn) {
            boolean comparable = model.canCompare(source, sourceColumn);
            if (!comparable || !model.canCompare(target, targetColumn)) {
                return new ErdCanvas.LineCheck(false, NLS.bind(QueryDesignerMessages.qd_line_not_comparable,
                    comparable ? describe(target, targetColumn.name()) : describe(source, sourceColumn.name())));
            }
            return new ErdCanvas.LineCheck(true, model.isSameKind(source, sourceColumn.name(), target, targetColumn.name()) ? null
                : describeKinds(source, sourceColumn.name(), target, targetColumn.name()));
        }

        @Override
        public void lineDrawn(@NotNull ErdDiagramModel.Entity source, @NotNull ErdDiagramModel.Column sourceColumn,
                              @NotNull ErdDiagramModel.Entity target, @NotNull ErdDiagramModel.Column targetColumn) {
            model.draw(source, sourceColumn, target, targetColumn);
            diagramChanged();
        }

        @NotNull
        private String describeKinds(@NotNull ErdDiagramModel.Entity source, @NotNull String sourceColumn,
                                     @NotNull ErdDiagramModel.Entity target, @NotNull String targetColumn) {
            return NLS.bind(QueryDesignerMessages.qd_line_different_kinds, describe(source, sourceColumn), describe(target, targetColumn));
        }

        /**
         * A column with its type.
         */
        @NotNull
        private String describe(@NotNull ErdDiagramModel.Entity entity, @NotNull String column) {
            String type = entity.columns.stream().filter(item -> item.name().equals(column)).map(ErdDiagramModel.Column::type)
                .findFirst().orElse(""); //$NON-NLS-1$
            return model.getAlias(entity) + '.' + column + " (" + type + ')'; //$NON-NLS-1$
        }

        @Override
        public boolean linkPopupRequested(@NotNull MouseEvent event, @NotNull ErdDiagramModel.Link link) {
            JPopupMenu menu = new JPopupMenu();
            SQLJoinKind current = model.getJoinKind(link);
            if (current == null) {
                menu.add(createAction(QueryDesignerMessages.qd_join, () -> setJoined(link, true)));
            } else {
                if (current != SQLJoinKind.CROSS) {
                    ButtonGroup group = new ButtonGroup();
                    for (SQLJoinKind kind : SQLJoinKind.values()) {
                        if (kind == SQLJoinKind.CROSS || !model.hasJoinKind(kind)) {
                            continue;
                        }
                        List<String> kept = model.getKeptTables(link, kind);
                        JMenuItem item = new JRadioButtonMenuItem(createAction(
                            kept.isEmpty() ? kind.getText()
                                : NLS.bind(QueryDesignerMessages.qd_join_kept, kind.getText(), String.join(", ", kept)), //$NON-NLS-1$
                            () -> {
                                model.setJoinKind(link, kind);
                                queryChanged();
                            }));
                        item.setSelected(kind == current);
                        group.add(item);
                        menu.add(item);
                    }
                    menu.addSeparator();
                }
                menu.add(createAction(QueryDesignerMessages.qd_join_remove, () -> setJoined(link, false)));
            }
            menu.show(event.getComponent(), event.getX(), event.getY());
            return true;
        }

        /**
         * The keys that join a table, and a cross join with each table no joins lead to.
         */
        @NotNull
        private JMenu createJoinMenu(@NotNull ErdDiagramModel.Entity entity) {
            JMenu menu = new JMenu(QueryDesignerMessages.qd_join);
            for (ErdDiagramModel.Link link : model.getDiagram().links) {
                if ((link.source() == entity || link.target() == entity) && !link.sourceColumns().isEmpty()) {
                    boolean joined = model.getJoinKind(link) != null;
                    JMenuItem item = new JCheckBoxMenuItem(createAction(describe(link), () -> setJoined(link, !joined)));
                    item.setSelected(joined);
                    menu.add(item);
                }
            }
            List<ErdDiagramModel.Entity> others = model.getUnjoined(entity);
            if (!others.isEmpty() && menu.getItemCount() > 0) {
                menu.addSeparator();
            }
            for (ErdDiagramModel.Entity other : others) {
                menu.add(createAction(SQLJoinKind.CROSS.getText() + " " + other.title, () -> { //$NON-NLS-1$
                    model.joinCross(entity, other);
                    diagramChanged();
                }));
            }
            menu.setEnabled(menu.getItemCount() > 0);
            return menu;
        }

        private void setJoined(@NotNull ErdDiagramModel.Link link, boolean joined) {
            model.setJoined(link, joined);
            diagramChanged();
        }

        @NotNull
        private String describe(@NotNull ErdDiagramModel.Link link) {
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < link.sourceColumns().size(); i++) {
                text.append(i > 0 ? ", " : "") //$NON-NLS-1$ //$NON-NLS-2$
                    .append(model.getAlias(link.source())).append('.').append(link.sourceColumns().get(i)).append(" = ") //$NON-NLS-1$
                    .append(model.getAlias(link.target())).append('.').append(link.targetColumns().get(i));
            }
            return text.toString();
        }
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
}
