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
import com.seizia.chromite.ui.swing.internal.ObjectExplorerMessages;
import com.seizia.chromite.ui.swing.internal.ToolsMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.connection.DBPCompanyPolicy;
import com.seizia.chromite.model.navigator.DBNDatabaseFolder;
import com.seizia.chromite.model.navigator.DBNDatabaseNode;
import com.seizia.chromite.model.navigator.DBNEvent;
import com.seizia.chromite.model.navigator.INavigatorListener;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.DBRRunnableWithReturn;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSEntityConstraint;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSPartiallyRead;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.properties.ObjectPropertyDescriptor;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 테이블 디자이너 문서 탭(SSMS의 테이블 "Design"): 열·키·외래 키·인덱스 표와 선택한 행의 속성 시트, 테이블 속성.
 *
 * 설계:
 * <ul>
 *     <li>모델 작업은 {@link TableDesignSession}(SWT {@code EntityEditor}와 같은 명령 체계)에 맡기고, 이 패널은 화면만 다룬다.
 *     바뀐 내용은 바로 DB에 적용하지 않는다. Save는 SSMS처럼 변경 스크립트를 먼저 보여 주고({@link ScriptPreviewDialog}),
 *     Execute를 고르면 저장한다. Generate Script는 스크립트만 보여 준다(쿼리 창으로 열기, 복사).</li>
 *     <li>탭 배치는 SSMS 디자이너를 따른다: 위쪽 표에서 행(열 하나)을 고르면 아래쪽 속성 시트(SSMS "Column Properties")가
 *     그 객체의 모든 속성을 보여 준다. 표의 열은 그 객체 종류의 표시 속성이다(SWT 객체 목록과 같음, {@link TableDesignSession#getGridProperties}).
 *     Columns 표 맨 앞의 PK 확인란은 SSMS "Set Primary Key"에 해당한다({@link TableDesignSession#setPrimaryKeyColumn}).</li>
 *     <li>읽기·편집·저장은 모두 진행 대화상자의 작업 스레드에서 한다({@link ProgressDialog}, 짧은 작업은 창이 뜨지 않음).
 *     편집 한 번마다 명령을 만든 뒤 모든 표의 값을 다시 읽는다: 한 편집이 다른 칸을 바꿀 수 있고(PK → NOT NULL),
 *     값은 모델 캐시에서 읽으므로 DB를 다시 읽지 않는다. 표의 선택은 객체로 기억해 다시 고른다.</li>
 *     <li>저장 뒤 세션이 탐색기 노드를 새로 읽고(모델 이벤트), Object Explorer가 그 이벤트로 트리를 갱신한다.</li>
 *     <li>테이블 노드나 위 노드(스키마, 데이터베이스, 연결)의 갱신 사건마다 탭(제목·도구 설명·아이콘)을 다시 읽고 모델을 따른다({@link #followModel}).
 *     다른 곳에서 이름을 바꾸면 모델의 같은 객체가 새 이름이 되므로 탭과 이름 칸이 그 이름을 보인다. 변경이 없으면 표를 다시 읽고, 노드가 새 객체를
 *     가지면(폴더·스키마 새로 고침) 그 객체를 받는다. 변경이 있으면 그대로 두고, 저장이 테이블이 아직 모델의 객체인지 먼저 본다
 *     ({@link TableDesignSession#checkSaveTarget}): 옛 객체의 옛 이름으로 다른 테이블을 바꾸지 않게.</li>
 *     <li>연결을 닫으면 모델은 그 아래 노드와 객체를 버리고, 다시 연결하면 새로 만든다. 디자이너는 테이블 노드의 자리를 들고 있다가
 *     ({@link DocumentNodeBinding}, 개체 세부 정보 문서와 같은 코드) 연결이 닫히면 도구 막대 아래 안내 줄에 그렇다고 보이고, 표·이름 칸 편집과
 *     추가·삭제·스크립트·되돌리기를 끈다(닫힌 연결의 객체를 읽으면 연결이 다시 열린다, {@link TableDesignSession#isCurrent}). 연결이 열리면 변경이
 *     없을 때 그 자리의 새 테이블로 세션을 다시 열고 표를 다시 읽는다({@link TableDesignSession#reopen}). 변경이 있으면 변경을 그대로 두고 테이블을
 *     다시 열어야 한다고 보이며, 저장은 문장 없이 거절한다. 그 자리에 테이블이 없으면(닫힌 사이에 지움) 그렇다고 보인다.</li>
 *     <li>탭을 닫을 때 저장하지 않은 변경이 있으면 Save / Don't Save / Cancel을 묻고, Don't Save면 명령을 되돌린다
 *     (저장하지 않은 새 테이블은 모델에서 사라진다).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-06 테이블 디자이너: 최초 작성 (docs/chromite/swing-table-designer.md)
 * - 2026-11-06 탭 제목에 연결 이름(쿼리 창과 같은 "이름 - 연결" 형식): 여러 연결의 같은 이름 테이블이 구별되지 않던 문제
 *   (docs/chromite/swing-table-designer.md)
 * - 2026-11-06 화면 문구를 ToolsMessages로 옮김(OS 언어를 따름)
 * - 2026-11-07 밀도 B: 치수를 테마의 Chromite.size.* 키({@link UiSizes})에서 읽음 (docs/chromite/design-spec.md "치수 토큰")
 * - 2026-11-08 저장 전 열린 트랜잭션 질문({@link ExitTransactionCheck#confirmObjectChange}): 저장 경로는 명령마다 커밋하고
 *   MySQL·Oracle DDL은 암묵 커밋하므로 연결의 열린 트랜잭션이 함께 커밋되던 것 (docs/chromite/swing-create-objects.md "트랜잭션")
 * - 2026-11-08 일부만 적용된 저장의 오류 창에 적용한 문장과 적용하지 못한 문장을 보임 (docs/chromite/swing-table-designer.md "저장이 중간에 실패할 때")
 * - 2026-11-09 저장 도구 설명의 키 글자를 플랫폼 키에서 만듦({@link UiKeys}, 앱 변경 #24) (docs/chromite/shortcuts.md)
 * - 2026-11-12 표의 처음 열 폭을 머리글 글자 수(글자당 8px)가 아니라 머리글과 값의 실제 폭으로, 목록에서 고르는 열은 콤보 화살표
 *   단추 자리까지 더해 정함({@link DesignerTable#getContentWidth}): 데이터 형식 칸을 편집하면 "char(80)"처럼 앞이 가려졌다(앱 변경 #78,
 *   docs/chromite/swing-table-designer.md "열 폭과 편집기")
 * - 2026-11-12 아이콘 단추의 도구 설명을 설명문 대신 기능 이름(동작·메뉴의 이름)과 단축키로 (앱 변경 #103, docs/chromite/swing-frontend.md "아이콘 단추의 도구 설명")
 * - 2026-11-21 새 테이블의 TTL: 연결의 서버가 새 테이블에 TTL을 줄 때만 "테이블" 탭의 속성 시트 아래에 {@link AltibaseNewTableTtlPart}.
 *   표를 다시 읽을 때 컬럼 목록을 넘기고, 저장·스크립트 보기 전에 입력을 검사한다(앱 변경 #155,
 *   docs/chromite/swing-table-designer.md "새 테이블의 TTL")
 * - 2026-11-22 키·인덱스·외래 키 추가의 이름 읽기에서 취소 검사를 지움: 오류 창이 사용자의 취소를 스스로 건너뜀(앱 변경 #168,
 *   docs/chromite/cancel-busy-connection.md "취소는 오류가 아님")
 * - 2026-11-28 스크립트를 여는 창이 테이블의 DB/스키마에서 돈다({@link Host#openScript}, 전에는 연결의 기본 DB,
 *   docs/chromite/swing-sql-editor-session-ui.md "개체에서 연 창의 DB")
 * - 2026-12-15 추가 단추를 표를 다시 읽을 때마다 다시 정함: 저장한 새 테이블은 저장된 테이블이 되어, ALTER TABLE이 없는 DB에서는 키·외래 키
 *   추가가 꺼지고 "새 테이블에서만"을 알림(앱 변경 395, P07, docs/chromite/swing-table-designer.md)
 * - 2026-12-20 테이블 노드의 갱신 사건을 따름({@link #navigatorNodeChanged}, {@link #followModel}): 다른 곳에서(Object Explorer F2) 이름을
 *   바꾸면 탭과 이름 칸이 옛 이름으로 남았고, 이름 칸의 옛 이름은 칸을 떠날 때 이름 바꾸기로 나갈 수 있었다. 탭 아이콘은 노드의 아이콘
 *   ({@link #getIcon}). 저장 전에 테이블이 아직 모델의 객체인지 봄({@link #checkSaveTarget}) (결함 584,
 *   docs/chromite/swing-table-designer.md "다른 곳에서 바꾼 이름")
 * - 2026-12-20 연결을 끊었다 다시 연결하면 테이블 노드의 자리로 새 테이블을 찾아 따름({@link #bindingListener}), 끊긴 동안·변경이 있는 채 다시
 *   연결한 뒤·찾지 못한 테이블은 안내 줄({@link #getNotice})로 보이고 편집과 DB를 읽는 단추를 끔. 전에는 닫힌 연결의 옛 객체를 계속 보이고 편집하게
 *   두어, 변경 없이 다시 연결한 디자이너도 저장이 늘 거절되었다 (결함 592, docs/chromite/swing-table-designer.md "연결을 끊었다 다시 연결하면")
 * - 2026-12-26 확인 질문에 연결 이름을 입력하는 줄({@link ConnectionNameRow}, 그런 연결 유형에서만) (작업 721, docs/chromite/production-protection.md)
 * - 2026-12-26 회사 정책으로 읽기 전용인 연결은 상태와 추가 단추의 도움말이 정책을 말함 (작업 738, docs/chromite/company-policy.md)
 * - 2026-12-27 연결이 끊긴 저장의 글을 가름 (작업 803,
 *   docs/chromite/transactions.md "답이 오지 않은 커밋")
 * - 2026-12-27 일부만 적용하고 취소된 저장을 {@link ScriptPreviewDialog#showCanceled}로 알림. 테이블은 알린 뒤에 다시 읽음 (작업 837,
 *   docs/chromite/swing-table-designer.md "저장을 취소할 때")
 * - 2026-12-27 일부만 적용하고 실패한 저장의 알림이 답이 오지 않은 커밋에서도 적용한 문장을 보임({@link SwingPlatformUI#showPartialError})
 *   (작업 844, docs/chromite/swing-table-designer.md "저장이 중간에 실패할 때")
 * - 2026-12-27 취소된 문장이 적용되었는지 모르면 하나뿐이어도 그렇다고 알림
 *   (작업 894, docs/chromite/transactions.md "드라이버가 만든 취소")
 * - 2026-12-28 열·키·인덱스를 저장하지 않은 새 이름으로 보임({@link #getName}). 저장이 중간에 멈추면 서버의 지금 이름과 남은 새 이름을 알림
 *   (작업 1127·1080, docs/chromite/swing-table-designer.md "열·키·인덱스의 새 이름도 저장까지 디자이너에만")
 * - 2026-12-29 읽지 못한 열·키·인덱스를 안내 줄에 보임 (작업 1083, docs/chromite/unread-table-parts.md)
 */
final class TableDesignerPanel extends JPanel {

    /**
     * Widest initial grid column (unscaled): a long value (a default expression) does not make its column very wide;
     * its editor shows the start of the value.
     */
    private static final int MAX_COLUMN_WIDTH = 300;

    /**
     * The main window side.
     */
    interface Host {
        /**
         * Title, tool tip, icon or dirty state changed (also after an update of the table's node).
         */
        void designerChanged(@NotNull TableDesignerPanel designer);

        /**
         * Opens a script in a new query window without running it, in the database and schema of the table
         * ({@link ObjectExplorerPanel.QueryWindows#openScript(DBPDataSourceContainer, DBSObject, String, long, boolean)}).
         */
        void openScript(@NotNull DBPDataSourceContainer dataSource, @Nullable DBSObject location, @NotNull String script, long maxRows,
                        boolean execute);
    }

    private final TableDesignSession session;
    private final Host host;
    private final JTabbedPane sectionTabs = new JTabbedPane();
    private final Map<TableDesignSession.Section, SectionView> views = new EnumMap<>(TableDesignSession.Section.class);
    private final DesignerTable.SheetModel tableSheetModel;
    private final JTextField nameField = new JTextField(24);
    private final JLabel stateLabel = new JLabel(" ");
    /**
     * Why the designer does not act on the table now (its connection closed, the table gone), below the tool bar.
     */
    private final AccessNoticeBar noticeBar = new AccessNoticeBar();
    private final Action saveAction;
    private final Action scriptAction;
    private final Action revertAction;
    // The TTL of a new table, where the connection's server gives one (otherwise null and the "Table" tab is the sheet only)
    @Nullable
    private final AltibaseNewTableTtlPart ttlPart;
    @Nullable
    private Snapshot snapshot;
    private boolean disposed;
    private final INavigatorListener navigatorListener = this::navigatorNodeChanged;
    /**
     * The table's node in Object Explorer, looked up after each read of the grids (a saved new table gets one); null while
     * the model has none (a table outside the tree's filter). It keeps the node when the node took a new object.
     */
    @Nullable
    private DBNDatabaseNode node;
    /**
     * The table name the grids were read with ({@link #apply}).
     */
    @Nullable
    private String shownName;
    private boolean followPending;
    /**
     * Follows the table's node across a reconnect; made once the node is known ({@link #apply}).
     */
    @Nullable
    private DocumentNodeBinding binding;
    /**
     * After a reconnect the table was not found again at its node's path (dropped meanwhile), or the search failed.
     */
    private boolean gone;
    @Nullable
    private Throwable findError;
    private final DocumentNodeBinding.Listener bindingListener = new DocumentNodeBinding.Listener() {
        @Override
        public void unbound() {
            gone = false;
            findError = null;
            connectionStateChanged();
        }

        @Override
        public void found(@NotNull DBNDatabaseNode tableNode) {
            gone = false;
            findError = null;
            // The tab (title, icon) and the rename following (584) go by the model's node from now on
            node = tableNode;
            if (!disposed && !session.isDirty() && tableNode.getObject() instanceof DBSEntity object && object != session.getTable()) {
                // The connection was opened again: the session takes its new table and context, the grids read it. Pending
                // changes belong to the closed connection's objects and stay (they cannot be saved)
                try {
                    session.reopen(object);
                    reload();
                } catch (DBException e) {
                    findError = e;
                }
            }
            connectionStateChanged();
        }

        @Override
        public void notFound(@Nullable Throwable error) {
            gone = error == null;
            findError = error;
            connectionStateChanged();
        }
    };

    /**
     * Everything the grids show, read in a background task.
     */
    private record Snapshot(
        @NotNull Map<TableDesignSession.Section, SectionData> sections,
        @NotNull SheetData tableSheet,
        @NotNull Map<DBSObject, SheetData> sheets,
        @NotNull Set<DBPObject> editedObjects,
        @Nullable ObjectPropertyDescriptor nameProperty,
        @NotNull Map<DBPObject, String> pendingNames,
        boolean dirty
    ) {
    }

    private record SectionData(@NotNull List<DBSObject> objects, @NotNull List<ObjectPropertyDescriptor> properties,
                               @NotNull Map<DBSObject, Object[]> values, @NotNull Set<DBSObject> keyObjects) {
    }

    private record SheetData(@NotNull List<ObjectPropertyDescriptor> properties, @NotNull Object[] values) {
    }

    /**
     * A model change done in the background task before the grids are read again.
     */
    private interface DesignTask {
        void run(@NotNull DBRProgressMonitor monitor) throws DBException;
    }

    private TableDesignerPanel(@NotNull TableDesignSession session, @NotNull Host host, @NotNull Snapshot snapshot) {
        super(new BorderLayout());
        this.session = session;
        this.host = host;
        DesignerTable.EditHandler editHandler = this::edit;
        tableSheetModel = new DesignerTable.SheetModel(session, editHandler);

        // The main window's File > Save key saves the active designer
        saveAction = createAction(ToolsMessages.designer_save, UiKeys.format(ToolsMessages.designer_save_tip, UiKeys.command(KeyEvent.VK_S)), this::save);
        scriptAction = createAction(ToolsMessages.designer_generate_script, ToolsMessages.designer_generate_script_tip, this::showScript);
        revertAction = createAction(ToolsMessages.designer_revert, null, this::revert);

        for (TableDesignSession.Section section : TableDesignSession.Section.values()) {
            SectionView view = new SectionView(section, editHandler);
            views.put(section, view);
            sectionTabs.addTab(section.title, UiIcons.get(getSectionIcon(section)), view);
        }
        DesignerTable tableSheet = createSheetTable(tableSheetModel);
        JScrollPane tableSheetScroll = new JScrollPane(tableSheet);
        tableSheetScroll.setBorder(BorderFactory.createEmptyBorder());
        ttlPart = session.isNewTable() ? AltibaseNewTableTtlPart.create(session.getTable()) : null;
        JComponent tableTab = tableSheetScroll;
        if (ttlPart != null) {
            tableTab = new JPanel(new BorderLayout());
            tableTab.add(tableSheetScroll, BorderLayout.CENTER);
            tableTab.add(ttlPart.getComponent(), BorderLayout.SOUTH);
        }
        sectionTabs.addTab(ToolsMessages.designer_section_table, UiIcons.get("table"), tableTab); //$NON-NLS-1$
        sectionTabs.putClientProperty(FlatClientProperties.STYLE, UiSizes.TOOL_TABS_STYLE);

        nameField.addActionListener(e -> renameTable());
        nameField.addFocusListener(new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
                renameTable();
            }
        });

        JPanel north = new JPanel(new BorderLayout());
        north.add(createHeader(), BorderLayout.NORTH);
        north.add(noticeBar, BorderLayout.SOUTH);
        add(north, BorderLayout.NORTH);
        add(sectionTabs, BorderLayout.CENTER);
        apply(snapshot);
        DBWorkbench.getPlatform().getNavigatorModel().addListener(navigatorListener);
    }

    /**
     * Opens the designer of an existing table, reading it in a progress dialog. Null if it failed (reported) or was canceled.
     */
    @Nullable
    static TableDesignerPanel open(@NotNull Host host, @NotNull DBSEntity table) {
        return create(host, NLS.bind(ToolsMessages.designer_progress_open, table.getName()), monitor -> TableDesignSession.open(table));
    }

    /**
     * Opens the designer of a new table in a "Tables" folder.
     */
    @Nullable
    static TableDesignerPanel createTable(@NotNull Host host, @NotNull DBNDatabaseFolder folder) {
        return create(host, ToolsMessages.designer_new_table, monitor -> TableDesignSession.createTable(monitor, folder));
    }

    @Nullable
    private static TableDesignerPanel create(@NotNull Host host, @NotNull String title,
                                             @NotNull DBRRunnableWithReturn<TableDesignSession> opener) {
        try {
            Object[] result = ProgressDialog.runTask(title, monitor -> {
                TableDesignSession session = opener.runTask(monitor);
                // The table's node, which the designer follows across a reconnect: loaded if the tree has not read it yet
                // (a table opened from a diagram)
                DBWorkbench.getPlatform().getNavigatorModel().getNodeByObject(monitor, session.getTable(), false);
                return new Object[]{session, readSnapshot(monitor, session)};
            });
            return new TableDesignerPanel((TableDesignSession) result[0], host, (Snapshot) result[1]);
        } catch (DBInterruptedException e) {
            return null;
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(title, ToolsMessages.designer_error_open, e);
            return null;
        }
    }

    @NotNull
    private static String getSectionIcon(@NotNull TableDesignSession.Section section) {
        return switch (section) {
            case COLUMNS -> "column"; //$NON-NLS-1$
            case KEYS -> "primary-key"; //$NON-NLS-1$
            case FOREIGN_KEYS -> "foreign-key"; //$NON-NLS-1$
            case INDEXES -> "index"; //$NON-NLS-1$
        };
    }

    @NotNull
    private static Action createAction(@NotNull String name, @Nullable String description, @NotNull Runnable task) {
        Action action = new AbstractAction(name) {
            @Override
            public void actionPerformed(ActionEvent e) {
                task.run();
            }
        };
        action.putValue(Action.SHORT_DESCRIPTION, description);
        return action;
    }

    /**
     * Tool bar (Save, Generate Script, Revert) and the table name.
     */
    @NotNull
    private JComponent createHeader() {
        JToolBar toolBar = new JToolBar();
        toolBar.setFloatable(false);
        toolBar.add(UiIcons.createToolButton(saveAction, "save")); //$NON-NLS-1$
        toolBar.add(UiIcons.createToolButton(scriptAction, "file-sql")); //$NON-NLS-1$
        toolBar.add(UiIcons.createActionButton(revertAction, "rollback")); //$NON-NLS-1$
        toolBar.addSeparator();
        toolBar.add(new JLabel(ToolsMessages.designer_label_name));
        toolBar.add(Box.createHorizontalStrut(UIScale.scale(6)));
        nameField.setMaximumSize(new Dimension(UIScale.scale(260), nameField.getPreferredSize().height));
        toolBar.add(nameField);
        toolBar.add(Box.createHorizontalStrut(UIScale.scale(12)));
        stateLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Label.disabledForeground"); //$NON-NLS-1$
        toolBar.add(stateLabel);
        toolBar.setBorder(UiSizes.createPadding(UiSizes.EDITOR_TOOL_BAR_PADDING));
        return toolBar;
    }

    @NotNull
    private DesignerTable createSheetTable(@NotNull DesignerTable.SheetModel model) {
        DesignerTable table = new DesignerTable(model, this::getName);
        table.getColumnModel().getColumn(0).setPreferredWidth(180);
        table.getColumnModel().getColumn(1).setPreferredWidth(320);
        return table;
    }

    //////////////////////////////////////////////////////////
    // State

    @NotNull
    TableDesignSession getSession() {
        return session;
    }

    boolean isDirty() {
        return snapshot != null && snapshot.dirty();
    }

    /**
     * The name of an object as the designer shows it: the new one while its rename is not saved
     * ({@link TableDesignSession#getName}).
     */
    @NotNull
    private String getName(@NotNull DBSObject object) {
        Snapshot current = snapshot;
        String newName = current == null ? null : current.pendingNames().get(object);
        return newName == null ? CommonUtils.notEmpty(object.getName()) : newName;
    }

    @NotNull
    private String getTableName() {
        return getName(session.getTable());
    }

    /**
     * Tab title: the table name, "[Design]" and the connection (as query windows name theirs: tables of the same name on
     * several connections are told apart), "*" while there are pending changes.
     */
    @NotNull
    String getTitle() {
        DBSEntity table = session.getTable();
        return NLS.bind(ToolsMessages.designer_tab_title, getTableName(), table.getDataSource().getContainer().getName())
            + (isDirty() ? "*" : ""); //$NON-NLS-1$ //$NON-NLS-2$
    }

    @NotNull
    String getToolTip() {
        DBSEntity table = session.getTable();
        String name = DBUtils.getObjectFullName(table, DBPEvaluationContext.UI);
        String connection = table.getDataSource().getContainer().getName();
        return session.isNewTable() ? NLS.bind(ToolsMessages.designer_tab_tooltip_new, name, connection) : name + " - " + connection; //$NON-NLS-1$
    }

    /**
     * Tab icon: the table node's icon, as Object Explorer draws it; the table icon while there is no node.
     */
    @NotNull
    Icon getIcon() {
        DBNDatabaseNode tableNode = node;
        return tableNode != null && !tableNode.isDisposed() ? NodeIcons.getNodeIcon(tableNode, false) : UiIcons.get("table"); //$NON-NLS-1$
    }

    //////////////////////////////////////////////////////////
    // Reading

    @NotNull
    private static Snapshot readSnapshot(@NotNull DBRProgressMonitor monitor, @NotNull TableDesignSession session) throws DBException {
        Map<TableDesignSession.Section, SectionData> sections = new EnumMap<>(TableDesignSession.Section.class);
        Map<DBSObject, SheetData> sheets = new HashMap<>();
        Set<DBSObject> keyColumns = new HashSet<>();
        DBSEntityConstraint primaryKey = session.findPrimaryKey(monitor);
        if (primaryKey != null) {
            keyColumns.addAll(TableDesignSession.readKeyColumns(monitor, primaryKey));
        }
        for (TableDesignSession.Section section : TableDesignSession.Section.values()) {
            monitor.subTask(NLS.bind(ToolsMessages.designer_progress_read, section.title.toLowerCase()));
            List<DBSObject> objects = session.readObjects(monitor, section);
            List<ObjectPropertyDescriptor> properties = new ArrayList<>(session.getGridProperties(section, objects));
            Map<DBSObject, Object[]> values = new LinkedHashMap<>();
            for (DBSObject object : objects) {
                Object[] row = new Object[properties.size()];
                for (int i = 0; i < properties.size(); i++) {
                    row[i] = session.readValue(monitor, object, properties.get(i));
                }
                values.put(object, row);
                sheets.put(object, readSheet(monitor, session, object));
            }
            dropOwnerColumns(session.getTable(), properties, values);
            sections.put(section, new SectionData(objects, properties, values,
                section == TableDesignSession.Section.COLUMNS ? keyColumns : Set.of()));
        }
        SheetData tableSheet = readSheet(monitor, session, session.getTable());
        ObjectPropertyDescriptor nameProperty = tableSheet.properties().stream().filter(ObjectPropertyDescriptor::isNameProperty).findFirst().orElse(null);
        return new Snapshot(sections, tableSheet, sheets, session.getEditedObjects(), nameProperty, session.getPendingNames(),
            session.isDirty());
    }

    /**
     * Leaves out the grid columns whose value is the edited table in every row (the owner: "Table" of indexes and keys),
     * as they repeat the tab's table. The sheet below still shows them.
     */
    private static void dropOwnerColumns(@NotNull DBSEntity table, @NotNull List<ObjectPropertyDescriptor> properties,
                                         @NotNull Map<DBSObject, Object[]> values) {
        if (values.isEmpty()) {
            return;
        }
        for (int i = properties.size() - 1; i >= 0; i--) {
            int column = i;
            if (values.values().stream().allMatch(row -> row[column] == table)) {
                properties.remove(column);
                for (Map.Entry<DBSObject, Object[]> entry : values.entrySet()) {
                    Object[] row = entry.getValue();
                    Object[] shorter = new Object[row.length - 1];
                    System.arraycopy(row, 0, shorter, 0, column);
                    System.arraycopy(row, column + 1, shorter, column, row.length - column - 1);
                    entry.setValue(shorter);
                }
            }
        }
    }

    @NotNull
    private static SheetData readSheet(@NotNull DBRProgressMonitor monitor, @NotNull TableDesignSession session, @NotNull DBSObject object) {
        List<ObjectPropertyDescriptor> properties = session.getObjectProperties(object);
        Object[] values = new Object[properties.size()];
        for (int i = 0; i < properties.size(); i++) {
            values[i] = session.readValue(monitor, object, properties.get(i));
        }
        return new SheetData(properties, values);
    }

    private void apply(@NotNull Snapshot newSnapshot) {
        snapshot = newSnapshot;
        DBNDatabaseNode tableNode = DBWorkbench.getPlatform().getNavigatorModel().getNodeByObject(session.getTable());
        if (tableNode != null) {
            node = tableNode;
            if (binding == null && !disposed) {
                binding = new DocumentNodeBinding(tableNode, bindingListener);
            }
        }
        shownName = session.getTable().getName();
        for (Map.Entry<TableDesignSession.Section, SectionView> entry : views.entrySet()) {
            SectionData data = newSnapshot.sections().get(entry.getKey());
            entry.getValue().setContent(data, newSnapshot.editedObjects());
        }
        tableSheetModel.setContent(session.getTable(), newSnapshot.tableSheet().properties(), newSnapshot.tableSheet().values());
        if (!nameField.isFocusOwner()) {
            nameField.setText(getTableName());
        }
        nameField.setEditable(newSnapshot.nameProperty() != null && session.isEditable(session.getTable(), newSnapshot.nameProperty()));
        if (ttlPart != null) {
            ttlPart.setColumns(session.isNewTable() ? getColumns() : null);
        }
        updateState();
    }

    private void updateState() {
        boolean dirty = isDirty();
        // Save stays on with pending changes: on objects of a closed connection it refuses before any statement and says why
        // (TableDesignSession#checkSaveTarget). The script and Revert read those objects, which would open the connection again
        saveAction.setEnabled(dirty && !session.isReadOnly());
        scriptAction.setEnabled(dirty && session.isCurrent());
        revertAction.setEnabled(dirty && !session.isNewTable() && session.isCurrent());
        stateLabel.setText(session.isReadOnly() ? ToolsMessages.designer_state_read_only
            : session.isNewTable() ? ToolsMessages.designer_state_new
            : dirty ? ToolsMessages.designer_state_dirty : " ");
        stateLabel.setToolTipText(DBPCompanyPolicy.getReadOnlyRefusal(session.getTable().getDataSource().getContainer()));
        noticeBar.setNotice(getNotice());
        host.designerChanged(this);
    }

    /**
     * What the user has to know about the table now, or null. Why the designer does not act on it: the table is gone, its
     * connection is closed, pending changes were made on the objects of a connection closed since, or on an object the model has
     * replaced (584). Or, without that, which columns, keys and indexes it lacks because they could not be read. A new table is
     * never found again (it is not in the database): its pending changes are what the notice is about.
     */
    @Nullable
    private String getNotice() {
        DBSEntity table = session.getTable();
        DBPDataSourceContainer container = table.getDataSource().getContainer();
        if (gone && !session.isNewTable()) {
            return NLS.bind(ObjectExplorerMessages.oe_details_gone, table.getName(), container.getName());
        }
        if (session.isDirty() && !session.isCurrent()) {
            return NLS.bind(ToolsMessages.designer_changes_connection_closed, table.getName(), container.getName());
        }
        if (findError != null) {
            return NLS.bind(ObjectExplorerMessages.oe_details_error, table.getName(), ErrorText.describe(findError));
        }
        if (!container.isConnected()) {
            return NLS.bind(ObjectExplorerMessages.oe_details_not_connected, container.getName());
        }
        DBNDatabaseNode tableNode = node;
        if (session.isDirty() && tableNode != null && !tableNode.isDisposed() && tableNode.getObject() != table) {
            return NLS.bind(ToolsMessages.designer_error_table_replaced, table.getName());
        }
        List<DBSPartiallyRead.UnreadPart> unreadParts = DBSPartiallyRead.of(table);
        if (!unreadParts.isEmpty()) {
            return NLS.bind(ToolsMessages.designer_notice_unread,
                String.join(", ", unreadParts.stream().map(DBSPartiallyRead.UnreadPart::name).distinct().toList())); //$NON-NLS-1$
        }
        return null;
    }

    /**
     * The connection was closed or opened, or the table was looked for again: a cell being edited is dropped, and what can
     * be edited and pressed is decided again ({@link TableDesignSession#isCurrent}).
     */
    private void connectionStateChanged() {
        if (disposed) {
            return;
        }
        JTable editing = getEditingTable();
        if (editing != null && !session.isCurrent()) {
            editing.getCellEditor().cancelCellEditing();
        }
        Snapshot current = snapshot;
        nameField.setEditable(current != null && current.nameProperty() != null && session.isEditable(session.getTable(), current.nameProperty()));
        views.values().forEach(SectionView::updateActions);
        updateState();
        repaint();
    }

    /**
     * Runs a model change in a background task, then reads the grids again (also after a failure: the model may have
     * changed partly).
     */
    private void run(@NotNull String title, @NotNull DesignTask task) {
        DBException error = null;
        try {
            Snapshot newSnapshot = ProgressDialog.runTask(title, monitor -> {
                try {
                    task.run(monitor);
                } catch (IllegalArgumentException e) {
                    // Property values are checked by the property writer (ObjectPropertyDescriptor.writeValue)
                    throw new DBException(CommonUtils.notEmpty(e.getMessage()), e);
                }
                return readSnapshot(monitor, session);
            });
            apply(newSnapshot);
            return;
        } catch (DBInterruptedException e) {
            // Canceled
        } catch (DBException e) {
            error = e;
        }
        if (error != null) {
            DBWorkbench.getPlatformUI().showError(title, null, error);
        }
        reload();
    }

    /**
     * Reads the grids again.
     */
    void reload() {
        reload(monitor -> {});
    }

    private void reload(@NotNull DesignTask before) {
        try {
            apply(ProgressDialog.runTask(NLS.bind(ToolsMessages.designer_progress_read, getTableName()), monitor -> {
                before.run(monitor);
                return readSnapshot(monitor, session);
            }));
        } catch (DBInterruptedException e) {
            // Canceled: keep what is shown
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(ToolsMessages.designer_title, NLS.bind(ToolsMessages.designer_error_read, getTableName()), e);
        }
    }

    /**
     * A navigator event (EDT): an update of the table's node or of a node above it (a rename of the table, its schema,
     * database or connection; a refresh; the connection's state) shows the tab again, and the designer follows the model
     * after the event ({@link #followModel}).
     */
    private void navigatorNodeChanged(@NotNull DBNEvent event) {
        DBNDatabaseNode tableNode = node;
        if (disposed || tableNode == null || tableNode.isDisposed() || event.getAction() != DBNEvent.Action.UPDATE
            || event.getNode() != tableNode && !tableNode.isChildOf(event.getNode())) {
            return;
        }
        host.designerChanged(this);
        if (!followPending) {
            followPending = true;
            // A read of the grids may open a progress dialog: not inside the model's event loop
            SwingUtilities.invokeLater(this::followModel);
        }
    }

    /**
     * Follows the model after an update of the table's node. The name field shows the table's name unless the user is
     * typing in it: a stale name there would go out as a rename when the field loses the focus. Without pending changes
     * the grids are read again when the name changed or the node holds a new object (a refresh of the table's folder or
     * schema read one), which the designer takes. Pending changes, and a cell being edited, stay as they are: a save first
     * checks that the table is still the model's object ({@link TableDesignSession#checkSaveTarget}).
     */
    private void followModel() {
        followPending = false;
        DBNDatabaseNode tableNode = node;
        if (disposed || tableNode == null || tableNode.isDisposed()) {
            return;
        }
        if (!nameField.isFocusOwner()) {
            nameField.setText(getTableName());
        }
        if (isDirty() || session.isDirty() || isEditingCell()) {
            // The node may hold another object now: the notice says the table must be opened again
            noticeBar.setNotice(getNotice());
            return;
        }
        boolean replaced = tableNode.getObject() instanceof DBSEntity object && object != session.getTable();
        if (replaced) {
            session.followObject((DBSEntity) tableNode.getObject());
        }
        if (replaced || !session.getTable().getName().equals(shownName)) {
            reload();
        }
    }

    /**
     * True while a cell of the designer's grids is being edited (its value is not committed yet).
     */
    private boolean isEditingCell() {
        return getEditingTable() != null;
    }

    /**
     * The designer's grid or sheet whose cell is being edited, or null.
     */
    @Nullable
    private JTable getEditingTable() {
        Component focused = KeyboardFocusManager.getCurrentKeyboardFocusManager().getPermanentFocusOwner();
        JTable table = focused instanceof JTable focusedTable ? focusedTable : (JTable) SwingUtilities.getAncestorOfClass(JTable.class, focused);
        return table != null && table.isEditing() && SwingUtilities.isDescendingFrom(table, this) ? table : null;
    }

    //////////////////////////////////////////////////////////
    // Editing

    /**
     * A cell edit: a property change, or (no property) the primary key flag of a column. It runs after the table has
     * finished editing (the grids are rebuilt by the reload).
     */
    private void edit(@NotNull DBSObject object, @Nullable ObjectPropertyDescriptor property, @Nullable Object value) {
        SwingUtilities.invokeLater(() -> applyEdit(object, property, value));
    }

    private void applyEdit(@NotNull DBSObject object, @Nullable ObjectPropertyDescriptor property, @Nullable Object value) {
        if (!session.isCurrent()) {
            // An edit committed as the connection closed: the objects are no longer the connection's
            return;
        }
        if (property == null) {
            if (object instanceof DBSEntityAttribute column) {
                run(ToolsMessages.designer_progress_set_primary_key, monitor -> session.setPrimaryKeyColumn(monitor, column, Boolean.TRUE.equals(value)));
            }
            return;
        }
        run(NLS.bind(ToolsMessages.designer_progress_edit, property.getDisplayName()), monitor -> session.setValue(monitor, object, property, value));
    }

    private void renameTable() {
        Snapshot current = snapshot;
        if (current == null || current.nameProperty() == null || !nameField.isEditable()) {
            return;
        }
        String newName = nameField.getText().trim();
        if (newName.isEmpty() || newName.equals(getTableName())) {
            nameField.setText(getTableName());
            return;
        }
        ObjectPropertyDescriptor nameProperty = current.nameProperty();
        run(ToolsMessages.designer_progress_rename, monitor -> session.setValue(monitor, session.getTable(), nameProperty, newName));
    }

    private void addObject(@NotNull TableDesignSession.Section section) {
        switch (section) {
            case COLUMNS -> run(ToolsMessages.designer_new_column, monitor -> views.get(section).select(session.createColumn(monitor)));
            case KEYS -> addKey();
            case FOREIGN_KEYS -> addForeignKey();
            case INDEXES -> addIndex();
        }
    }

    @NotNull
    private List<DBSEntityAttribute> getColumns() {
        List<DBSEntityAttribute> columns = new ArrayList<>();
        if (snapshot != null) {
            for (DBSObject object : snapshot.sections().get(TableDesignSession.Section.COLUMNS).objects()) {
                if (object instanceof DBSEntityAttribute attribute) {
                    columns.add(attribute);
                }
            }
        }
        return columns;
    }

    private void addKey() {
        List<DBSEntityConstraintType> types = session.getKeyTypes();
        Map<DBSEntityConstraintType, String> names;
        try {
            names = ProgressDialog.runTask(ToolsMessages.designer_add_key, monitor -> {
                Map<DBSEntityConstraintType, String> result = new HashMap<>();
                for (DBSEntityConstraintType type : types) {
                    result.put(type, session.suggestKeyName(monitor, type));
                }
                return result;
            });
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(ToolsMessages.designer_add_key, null, e);
            return;
        }
        TableDesignSession.KeySpec spec = DesignerDialogs.editKey(this, getColumns(), this::getName, types, names);
        if (spec != null) {
            run(ToolsMessages.designer_add_key, monitor -> views.get(TableDesignSession.Section.KEYS).select(session.createKey(monitor, spec)));
        }
    }

    private void addIndex() {
        List<DBSEntityAttribute> columns = getColumns();
        Map<DBSEntityAttribute, String> names;
        try {
            names = ProgressDialog.runTask(ToolsMessages.designer_add_index, monitor -> {
                Map<DBSEntityAttribute, String> result = new HashMap<>();
                result.put(null, session.suggestIndexName(monitor, null));
                for (DBSEntityAttribute column : columns) {
                    result.put(column, session.suggestIndexName(monitor, column));
                }
                return result;
            });
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(ToolsMessages.designer_add_index, null, e);
            return;
        }
        DesignerDialogs.IndexSpec spec = DesignerDialogs.editIndex(this, columns, this::getName, names);
        if (spec != null) {
            run(ToolsMessages.designer_add_index, monitor -> views.get(TableDesignSession.Section.INDEXES)
                .select(session.createIndex(monitor, spec.name(), spec.unique(), spec.columns())));
        }
    }

    private void addForeignKey() {
        List<DBSEntity> referenceTables;
        try {
            referenceTables = ProgressDialog.runTask(ToolsMessages.designer_add_foreign_key, session::readReferenceTables);
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(ToolsMessages.designer_add_foreign_key, null, e);
            return;
        }
        DesignerDialogs.ForeignKeySpec spec = DesignerDialogs.editForeignKey(this, session.getTable(), getColumns(), this::getName, referenceTables);
        if (spec != null) {
            run(ToolsMessages.designer_add_foreign_key, monitor -> views.get(TableDesignSession.Section.FOREIGN_KEYS).select(session.createForeignKey(
                monitor, spec.name(), spec.referencedKey(), spec.deleteRule(), spec.updateRule(), spec.columns())));
        }
    }

    private void deleteObject(@NotNull TableDesignSession.Section section) {
        DBSObject object = views.get(section).getSelectedObject();
        if (object == null || !session.canDelete(object)) {
            return;
        }
        run(NLS.bind(ToolsMessages.designer_progress_delete, getName(object)), monitor -> session.delete(object));
    }

    //////////////////////////////////////////////////////////
    // Script, save, revert

    @Nullable
    private String generateScript(@NotNull String title) {
        try {
            return ProgressDialog.runTask(title, session::generateScript);
        } catch (DBInterruptedException e) {
            return null;
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(title, ToolsMessages.designer_error_script, e);
            return null;
        }
    }

    private void showScript() {
        if (!checkTtl(ToolsMessages.designer_generate_script)) {
            return;
        }
        String script = generateScript(ToolsMessages.designer_generate_script);
        if (script == null) {
            return;
        }
        if (script.isBlank()) {
            JOptionPane.showMessageDialog(this, ToolsMessages.designer_script_none, ToolsMessages.designer_generate_script, JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (ScriptPreviewDialog.show(this, NLS.bind(ToolsMessages.designer_change_script_title, getTableName()), script, null)
            == ScriptPreviewDialog.Result.OPEN_IN_EDITOR) {
            host.openScript(session.getTable().getDataSource().getContainer(), session.getTable(), script, 0, false);
        }
    }

    /**
     * Shows the change script and applies it if the user executes it.
     *
     * @return true if there is nothing left to save
     */
    boolean save() {
        if (!isDirty()) {
            return true;
        }
        if (nameField.isFocusOwner()) {
            renameTable();
        }
        if (!checkTtl(ToolsMessages.designer_save) || !checkSaveTarget()) {
            return false;
        }
        String script = generateScript(ToolsMessages.designer_save);
        if (script == null) {
            return false;
        }
        if (!script.isBlank()) {
            ScriptPreviewDialog.Result result = ScriptPreviewDialog.show(this,
                NLS.bind(ToolsMessages.designer_save_changes_title, getTableName()), script,
                session.getTable().getDataSource().getContainer());
            if (result == ScriptPreviewDialog.Result.OPEN_IN_EDITOR) {
                host.openScript(session.getTable().getDataSource().getContainer(), session.getTable(), script, 0, false);
                return false;
            }
            // The save commits after each command and MySQL/Oracle DDL commits implicitly: an open transaction of the
            // connection is answered first (user rule "transaction safety")
            if (result != ScriptPreviewDialog.Result.EXECUTE
                || !ExitTransactionCheck.confirmObjectChange(this, session.getTable().getDataSource().getContainer())) {
                return false;
            }
        }
        try {
            apply(ProgressDialog.runTask(NLS.bind(ToolsMessages.designer_progress_save, getTableName()), monitor -> {
                session.save(monitor);
                Snapshot snapshot = readSnapshot(monitor, session);
                TableDesignSession.checkReadCanceled(monitor);
                return snapshot;
            }));
            return true;
        } catch (DBInterruptedException e) {
            if (session.isDirty()) {
                // Canceled before a statement was applied, as far as is known: the changes stay pending
                if (session.isStoppedStatementUnknown()) {
                    ScriptPreviewDialog.showCanceled(this, ToolsMessages.designer_save, "", script, true, ""); //$NON-NLS-1$ //$NON-NLS-2$
                }
                reload();
                return false;
            }
            // Everything was saved, and the cancel came while the table was read again
            reload(session::readSaved);
            return true;
        } catch (TableDesignSession.PartialSaveException e) {
            // Part of the script is in the database: say which part, then show the table as the database has it
            if (ErrorText.isUserCancel(e.getCause())) {
                ScriptPreviewDialog.showCanceled(this, ToolsMessages.designer_save, e.getAppliedScript(), e.getNotAppliedScript(),
                    e.isAnswerLost(), describeKeptNames(e));
            } else {
                String message = NLS.bind(
                    e.isAnswerLost() ? ToolsMessages.designer_error_save_partial_lost : ToolsMessages.designer_error_save_partial,
                    new Object[]{getTableName(), e.getAppliedScript().strip(), e.getNotAppliedScript().strip()});
                SwingPlatformUI.showPartialError(ToolsMessages.designer_save, null, message + describeKeptNames(e), e.getCause());
            }
            reload(session::readSaved);
            return false;
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(ToolsMessages.designer_save, NLS.bind(ToolsMessages.designer_error_save, getTableName()), e);
            reload();
            return false;
        }
    }

    @NotNull
    private static String describeKeptNames(@NotNull TableDesignSession.PartialSaveException e) {
        return e.getKeptNames().isEmpty() ? ""
            : "\n\n" + NLS.bind(ToolsMessages.designer_error_save_name_kept, e.getKeptNames()); //$NON-NLS-1$
    }

    /**
     * A new table's TTL as entered: an incomplete one (no column, a wrong amount) is refused before any script; the
     * input stays.
     */
    private boolean checkTtl(@NotNull String title) {
        String error = ttlPart == null ? null : ttlPart.check();
        if (error == null) {
            return true;
        }
        sectionTabs.setSelectedIndex(sectionTabs.getTabCount() - 1);
        JOptionPane.showMessageDialog(this, error, title, JOptionPane.WARNING_MESSAGE);
        return false;
    }

    /**
     * Refuses the save, before its script, when the table is no longer the model's object
     * ({@link TableDesignSession#checkSaveTarget}). The pending changes stay.
     */
    private boolean checkSaveTarget() {
        try {
            ProgressDialog.runTask(ToolsMessages.designer_save, monitor -> {
                session.checkSaveTarget(monitor);
                return null;
            });
            return true;
        } catch (DBInterruptedException e) {
            return false;
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(ToolsMessages.designer_save, NLS.bind(ToolsMessages.designer_error_save, getTableName()), e);
            return false;
        }
    }

    private void revert() {
        if (!isDirty() || JOptionPane.showConfirmDialog(this, NLS.bind(ToolsMessages.designer_confirm_revert, getTableName()),
            ToolsMessages.designer_revert, JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.OK_OPTION) {
            return;
        }
        run(ToolsMessages.designer_revert, monitor -> session.revert());
    }

    /**
     * Before the tab closes: asks to save pending changes (Save / Don't Save / Cancel).
     *
     * @return true if the tab may close
     */
    boolean confirmClose() {
        if (!isDirty()) {
            return true;
        }
        String[] options = {ToolsMessages.designer_save, ToolsMessages.designer_dont_save, ToolsMessages.button_cancel};
        int answer = JOptionPane.showOptionDialog(this, NLS.bind(ToolsMessages.designer_confirm_close, getTableName()),
            ToolsMessages.designer_title, JOptionPane.YES_NO_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[0]);
        return switch (answer) {
            case 0 -> save();
            case 1 -> true;
            default -> false;
        };
    }

    /**
     * The tab closed: pending changes are discarded so that the model does not keep them (a new table disappears), and the
     * navigator events are no longer followed.
     */
    void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        DBWorkbench.getPlatform().getNavigatorModel().removeListener(navigatorListener);
        if (binding != null) {
            binding.dispose();
        }
        if (session.isDirty()) {
            try {
                ProgressDialog.runTask(ToolsMessages.designer_progress_discard, monitor -> {
                    session.revert();
                    return null;
                });
            } catch (DBException e) {
                DBWorkbench.getPlatformUI().showError(ToolsMessages.designer_title, ToolsMessages.designer_error_discard, e);
            }
        }
    }

    //////////////////////////////////////////////////////////
    // Section view

    /**
     * One tab: tool bar (add, delete), the grid, and the property sheet of the selected row.
     */
    private final class SectionView extends JPanel {
        private final TableDesignSession.Section section;
        private final DesignerTable.GridModel gridModel;
        private final DesignerTable grid;
        private final DesignerTable.SheetModel sheetModel;
        private final JLabel sheetTitle = new JLabel();
        private final Action addAction;
        private final Action deleteAction;
        @Nullable
        private DBSObject pendingSelection;

        SectionView(@NotNull TableDesignSession.Section section, @NotNull DesignerTable.EditHandler editHandler) {
            super(new BorderLayout());
            this.section = section;
            gridModel = new DesignerTable.GridModel(session, editHandler,
                section == TableDesignSession.Section.COLUMNS && session.canEditPrimaryKey());
            grid = new DesignerTable(gridModel, TableDesignerPanel.this::getName);
            grid.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
            sheetModel = new DesignerTable.SheetModel(session, editHandler);

            addAction = createAction(switch (section) {
                case COLUMNS -> ToolsMessages.designer_new_column;
                case KEYS -> ToolsMessages.designer_action_add_key;
                case FOREIGN_KEYS -> ToolsMessages.designer_action_add_foreign_key;
                case INDEXES -> ToolsMessages.designer_action_add_index;
            }, ToolsMessages.designer_action_add_tip, () -> addObject(section));
            deleteAction = createAction(ToolsMessages.designer_action_delete, ToolsMessages.designer_action_delete_tip,
                () -> deleteObject(section));
            updateAddAction();

            JToolBar toolBar = new JToolBar();
            toolBar.setFloatable(false);
            toolBar.add(UiIcons.createToolButton(addAction, getSectionIcon(section)));
            toolBar.add(UiIcons.createToolButton(deleteAction, "close")); //$NON-NLS-1$
            toolBar.setBorder(BorderFactory.createEmptyBorder(UIScale.scale(2), UIScale.scale(6), UIScale.scale(2), UIScale.scale(6)));

            grid.getSelectionModel().addListSelectionListener(e -> {
                if (!e.getValueIsAdjusting()) {
                    showSelected();
                }
            });
            grid.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), "chromite.designer.delete"); //$NON-NLS-1$
            grid.getActionMap().put("chromite.designer.delete", deleteAction); //$NON-NLS-1$
            JScrollPane gridScroll = new JScrollPane(grid);
            gridScroll.setBorder(BorderFactory.createEmptyBorder());

            JPanel top = new JPanel(new BorderLayout());
            top.add(toolBar, BorderLayout.NORTH);
            top.add(gridScroll, BorderLayout.CENTER);

            DesignerTable sheet = createSheetTable(sheetModel);
            JScrollPane sheetScroll = new JScrollPane(sheet);
            sheetScroll.setBorder(BorderFactory.createEmptyBorder());
            sheetTitle.putClientProperty(FlatClientProperties.STYLE_CLASS, "semibold"); //$NON-NLS-1$
            sheetTitle.setBorder(BorderFactory.createEmptyBorder(UIScale.scale(6), UIScale.scale(8), UIScale.scale(6), UIScale.scale(8)));
            JPanel bottom = new JPanel(new BorderLayout());
            bottom.add(sheetTitle, BorderLayout.NORTH);
            bottom.add(sheetScroll, BorderLayout.CENTER);

            JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, top, bottom);
            split.setResizeWeight(0.6);
            split.setBorder(BorderFactory.createEmptyBorder());
            split.setContinuousLayout(true);
            add(split, BorderLayout.CENTER);
        }

        void setContent(@NotNull SectionData data, @NotNull Set<DBPObject> editedObjects) {
            DBSObject selected = pendingSelection != null ? pendingSelection : getSelectedObject();
            pendingSelection = null;
            int columnsBefore = gridModel.getColumnCount();
            gridModel.setContent(data.objects(), data.properties(), data.values(), data.keyObjects(), editedObjects);
            if (columnsBefore != gridModel.getColumnCount() || columnsBefore == 0) {
                sizeColumns();
            }
            int row = selected == null ? -1 : data.objects().indexOf(selected);
            if (row >= 0) {
                grid.setRowSelectionInterval(row, row);
                grid.scrollRectToVisible(grid.getCellRect(row, 0, true));
            } else if (!data.objects().isEmpty() && grid.getSelectedRow() < 0) {
                grid.setRowSelectionInterval(0, 0);
            }
            showSelected();
            updateAddAction();
        }

        /**
         * Enables the add action, or says why it is off. Checked again on every reload: a new table becomes a saved one,
         * where some databases add keys and foreign keys only with a new table.
         */
        private void updateAddAction() {
            boolean enabled = session.canCreate(section);
            addAction.setEnabled(enabled);
            String policyRefusal = DBPCompanyPolicy.getReadOnlyRefusal(session.getTable().getDataSource().getContainer());
            addAction.putValue(Action.SHORT_DESCRIPTION, enabled ? ToolsMessages.designer_action_add_tip
                : policyRefusal != null ? policyRefusal
                : session.isReadOnly() ? ToolsMessages.designer_action_read_only
                : !session.isCurrent() ? getNotice()
                : session.isNewTableOnly(section) ? ToolsMessages.designer_action_new_table_only
                : ToolsMessages.designer_action_not_supported);
        }

        /**
         * Decides again what can be added and deleted, and repaints the grid (whose cells ask the session whether they can be
         * edited), after the connection was closed or opened.
         */
        void updateActions() {
            updateAddAction();
            DBSObject object = getSelectedObject();
            deleteAction.setEnabled(object != null && session.canDelete(object));
            grid.repaint();
        }

        /**
         * Initial widths: the key flag narrow, the first property (the name) wide, the others as wide as their header and
         * values need, also while a value is edited ({@link DesignerTable#getContentWidth}).
         */
        private void sizeColumns() {
            for (int i = 0; i < grid.getColumnCount(); i++) {
                ObjectPropertyDescriptor property = gridModel.getProperty(0, i);
                int width = property == null ? UIScale.scale(40)
                    : property.isNameProperty() ? UIScale.scale(180)
                    : grid.getContentWidth(i, UIScale.scale(90), UIScale.scale(MAX_COLUMN_WIDTH));
                grid.getColumnModel().getColumn(i).setPreferredWidth(width);
            }
        }

        /**
         * Selects an object after the next reload (a new row).
         */
        void select(@NotNull DBSObject object) {
            pendingSelection = object;
        }

        @Nullable
        DBSObject getSelectedObject() {
            int row = grid.getSelectedRow();
            return row < 0 ? null : gridModel.getObjects().get(grid.convertRowIndexToModel(row));
        }

        private void showSelected() {
            DBSObject object = getSelectedObject();
            SheetData data = object == null || snapshot == null ? null : snapshot.sheets().get(object);
            if (data == null) {
                sheetModel.setContent(null, List.of(), new Object[0]);
                sheetTitle.setText(ToolsMessages.designer_sheet_properties);
            } else {
                sheetModel.setContent(object, data.properties(), data.values());
                sheetTitle.setText(getSheetTitle() + " - " + TableDesignerPanel.this.getName(object));
            }
            deleteAction.setEnabled(object != null && session.canDelete(object));
        }

        @NotNull
        private String getSheetTitle() {
            return switch (section) {
                case COLUMNS -> ToolsMessages.designer_sheet_column;
                case KEYS -> ToolsMessages.designer_sheet_key;
                case FOREIGN_KEYS -> ToolsMessages.designer_sheet_foreign_key;
                case INDEXES -> ToolsMessages.designer_sheet_index;
            };
        }
    }
}
