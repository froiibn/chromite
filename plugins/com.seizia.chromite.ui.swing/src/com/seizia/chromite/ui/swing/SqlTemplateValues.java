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

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.event.CaretEvent;
import javax.swing.event.CaretListener;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import javax.swing.text.BadLocationException;
import java.awt.*;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.FocusListener;
import java.awt.event.HierarchyEvent;
import java.awt.event.HierarchyListener;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * Values of the table and column variables of an inserted template ({@code ${table}}, {@code ${column}},
 * {@code ${col:column(table)}}): the names of the active connection in a list under the variable.
 *
 * 설계: SWT 템플릿의 변수 해석기({@code SQLEntityResolver}, {@code SQLAttributeResolver})를 옮겼다.
 * <ul>
 *     <li>{@code table}: 쿼리 창 세션의 현재 스키마(없으면 데이터베이스, 그것도 없으면 연결)의 테이블·뷰 이름. {@code column}: 템플릿의
 *     테이블 변수(인자로 준 변수, 없으면 {@code table})에 지금 쓰인 이름의 테이블 열 이름(SWT는 늘 {@code table}). 이름은 연결 방언의
 *     따옴표 규칙으로 넣는다.</li>
 *     <li>메타데이터는 Job에서 읽고 EDT는 기다리지 않는다. 쿼리 창의 세션이 아직 없으면(실행 전인 새 창) 완성처럼 연결의 기본 세션으로
 *     읽는다. 연결이 끊겨 있으면 목록 없이 변수 이름만 남는다(연결도 세션도 열지 않는다). 읽는 동안 보인 목록을 닫는 일(Esc, 캐럿 이동,
 *     포커스 잃음, 편집기 숨음)이 하나라도 있었으면 늦게 온 목록은 버린다({@link Pending}). 도착했을 때도 세션이 그 변수를 고르고
 *     있고 편집기가 보이며 포커스를 가졌을 때만 보인다. 읽기는 멈추지 않는다(중간에 멈추면 모델 캐시에 일부만 남을 수 있다).</li>
 *     <li>목록이 보이는 동안 위·아래 화살표와 Enter, Esc는 목록이 받고, 그 밖의 입력은 편집기로 가서 목록을 닫는다(직접 치는 값).
 *     고른 이름은 템플릿 세션을 거쳐 같은 변수의 모든 자리에 들어간다({@link SqlTemplates.Session#replaceCurrent}).
 *     목록은 글 상자 밖의 팝업이라, 편집기가 포커스를 잃거나 화면에서 사라지면(다른 창으로 전환, 탭 닫기) 닫는다.</li>
 * </ul>
 * EDT에서 부른다.
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (작업 412, SWT 대조 B-S29, docs/chromite/swing-sql-editor-plus.md "템플릿")
 * - 2026-12-15 창의 세션이 아직 없으면 연결의 기본 세션으로 읽음(실행 전인 새 창에서도 목록이 보이도록, 작업 412 검토).
 *   편집기가 포커스를 잃거나 숨으면 목록을 닫음(다른 창으로 바꾼 뒤에도 목록이 남았다)
 * - 2026-12-16 읽는 동안 Esc, 캐럿 이동, 포커스 잃음, 편집기 숨음이 있었으면 늦게 온 목록을 버림({@link Pending}, 작업 420): 도착할 때
 *   변수가 다시 선택되어 있는지만 보아, Esc 뒤나 포커스를 잃은 뒤, 캐럿이 나갔다 돌아온 뒤에도 목록이 떴다
 */
final class SqlTemplateValues {

    private static final Log log = Log.getLog(SqlTemplateValues.class);

    static final String TYPE_TABLE = "table"; //$NON-NLS-1$
    static final String TYPE_COLUMN = "column"; //$NON-NLS-1$
    private static final int MAX_VISIBLE_ROWS = 12;

    private SqlTemplateValues() {
    }

    /**
     * Reads the values of the session's selected variable in a job and shows them under it, if it is a table or column
     * variable and the window's connection is connected.
     *
     * @param windowContext the query window's own session, null before its first run
     */
    static void show(@NotNull SqlEditorPanel.SqlTextArea textArea, @NotNull SqlTemplates.Session session,
                     @Nullable DBPDataSourceContainer container, @Nullable DBCExecutionContext windowContext) {
        SqlTemplates.Variable variable = session.getCurrentVariable();
        DBCExecutionContext context = getContext(container, windowContext);
        if (variable == null || context == null) {
            return;
        }
        String type = variable.type().toLowerCase(Locale.ENGLISH);
        String tableName;
        if (TYPE_TABLE.equals(type)) {
            tableName = null;
        } else if (TYPE_COLUMN.equals(type)) {
            tableName = session.getText(variable.params().isEmpty() ? TYPE_TABLE : variable.params().getFirst());
            if (CommonUtils.isEmptyTrimmed(tableName)) {
                return;
            }
        } else {
            return;
        }
        Pending pending = new Pending(textArea);
        AbstractJob job = new AbstractJob("Read template variable values") {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                List<String> values = List.of();
                try {
                    values = tableName == null ? readTables(monitor, context) : readColumns(monitor, context, tableName.strip());
                } catch (Throwable e) {
                    log.debug("Can't read template variable values", e);
                }
                List<String> result = values;
                SwingUtilities.invokeLater(() -> {
                    // Nothing happened while the names were read (Esc, caret, focus, hidden), the session still waits on
                    // this variable, and the editor can take the list's keys
                    if (pending.end() && !result.isEmpty() && session.isActive() && session.getCurrentVariable() == variable
                        && session.isCurrentSelected() && textArea.isShowing() && textArea.isFocusOwner()) {
                        showList(textArea, session, result);
                    }
                });
                return Status.OK_STATUS;
            }
        };
        job.setSystem(true);
        job.setUser(false);
        job.schedule();
    }

    /**
     * The window's own session when it is open on the window's connection, else the connection's default session (as
     * completion reads names); null when the connection is not connected. Opens nothing.
     */
    @Nullable
    private static DBCExecutionContext getContext(@Nullable DBPDataSourceContainer container, @Nullable DBCExecutionContext windowContext) {
        DBPDataSource dataSource = container == null || !container.isConnected() ? null : container.getDataSource();
        if (dataSource == null) {
            return null;
        }
        if (windowContext != null && windowContext.getDataSource() == dataSource && windowContext.isConnected()) {
            return windowContext;
        }
        DBCExecutionContext defaultContext = DBUtils.getDefaultContext(dataSource.getDefaultInstance(), false);
        return defaultContext != null && defaultContext.isConnected() ? defaultContext : null;
    }

    /**
     * Table names of the session's current schema (else database, else the connection), quoted for the dialect.
     */
    @NotNull
    private static List<String> readTables(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context) throws DBException {
        List<String> names = new ArrayList<>();
        for (DBSEntity entity : findTables(monitor, context)) {
            names.add(DBUtils.getQuotedIdentifier(entity));
        }
        return names;
    }

    @NotNull
    private static List<String> readColumns(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context, @NotNull String tableName)
        throws DBException {
        DBPDataSource dataSource = context.getDataSource();
        String name = DBUtils.getUnQuotedIdentifier(dataSource, tableName);
        List<DBSEntity> tables = findTables(monitor, context);
        DBSEntity table = DBUtils.findObject(tables, name);
        if (table == null) {
            table = DBUtils.findObject(tables, name, true);
        }
        List<String> names = new ArrayList<>();
        if (table != null) {
            for (DBSEntityAttribute attribute : CommonUtils.safeCollection(table.getAttributes(monitor))) {
                if (!DBUtils.isHiddenObject(attribute)) {
                    names.add(DBUtils.getQuotedIdentifier(attribute));
                }
            }
        }
        return names;
    }

    /**
     * The tables and views of the container the session works in (SWT {@code SQLEntityResolver.resolveTables}).
     */
    @NotNull
    private static List<DBSEntity> findTables(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context) throws DBException {
        DBSObjectContainer container = DBUtils.getSelectedObject(context, DBSObjectContainer.class);
        if (container == null) {
            // Neither databases nor schemas
            container = DBUtils.getAdapter(DBSObjectContainer.class, context.getDataSource());
        }
        List<DBSEntity> tables = new ArrayList<>();
        if (container != null) {
            Collection<? extends DBSObject> children = container.getChildren(monitor);
            for (DBSObject child : CommonUtils.safeCollection(children)) {
                if (child instanceof DBSEntity entity) {
                    tables.add(entity);
                }
            }
        }
        return tables;
    }

    /**
     * The values in a list under the selected variable; the text area keeps the focus.
     */
    private static void showList(@NotNull SqlEditorPanel.SqlTextArea textArea, @NotNull SqlTemplates.Session session, @NotNull List<String> values) {
        JList<String> list = new JList<>(values.toArray(String[]::new));
        list.setFocusable(false);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setSelectedIndex(0);
        list.setVisibleRowCount(Math.min(values.size(), MAX_VISIBLE_ROWS));
        list.setFont(textArea.getFont());
        JScrollPane scrollPane = new JScrollPane(list);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        scrollPane.setFocusable(false);
        JPopupMenu popup = new JPopupMenu();
        popup.setFocusable(false);
        popup.setLayout(new BorderLayout());
        popup.add(scrollPane, BorderLayout.CENTER);

        Runnable choose = () -> {
            String value = list.getSelectedValue();
            popup.setVisible(false);
            if (value != null) {
                session.replaceCurrent(value);
            }
        };
        KeyListener keys = new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                switch (e.getKeyCode()) {
                    case KeyEvent.VK_UP, KeyEvent.VK_DOWN, KeyEvent.VK_PAGE_UP, KeyEvent.VK_PAGE_DOWN -> {
                        int step = switch (e.getKeyCode()) {
                            case KeyEvent.VK_UP -> -1;
                            case KeyEvent.VK_DOWN -> 1;
                            case KeyEvent.VK_PAGE_UP -> -MAX_VISIBLE_ROWS;
                            default -> MAX_VISIBLE_ROWS;
                        };
                        int index = Math.clamp(list.getSelectedIndex() + step, 0, values.size() - 1);
                        list.setSelectedIndex(index);
                        list.ensureIndexIsVisible(index);
                        e.consume();
                    }
                    case KeyEvent.VK_ENTER -> {
                        e.consume();
                        choose.run();
                    }
                    case KeyEvent.VK_ESCAPE -> {
                        e.consume();
                        popup.setVisible(false);
                    }
                    default -> {
                        // Any other key goes to the editor (a value typed by hand, Tab to the next variable)
                    }
                }
            }
        };
        // Typing or moving the caret (Tab, a click) closes the list
        CaretListener caret = e -> popup.setVisible(false);
        // So does leaving the editor without a click (Ctrl+Tab to another window, closing the tab): the list is not part
        // of the text area and would stay on screen
        FocusListener focus = new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
                popup.setVisible(false);
            }
        };
        HierarchyListener hierarchy = e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && !textArea.isShowing()) {
                popup.setVisible(false);
            }
        };
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int index = list.locationToIndex(e.getPoint());
                if (index >= 0) {
                    list.setSelectedIndex(index);
                    choose.run();
                }
            }
        });
        popup.addPopupMenuListener(new PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(PopupMenuEvent e) {
            }

            @Override
            public void popupMenuWillBecomeInvisible(PopupMenuEvent e) {
                textArea.removeKeyListener(keys);
                textArea.removeCaretListener(caret);
                textArea.removeFocusListener(focus);
                textArea.removeHierarchyListener(hierarchy);
            }

            @Override
            public void popupMenuCanceled(PopupMenuEvent e) {
            }
        });
        textArea.addKeyListener(keys);
        Rectangle place;
        try {
            place = textArea.modelToView2D(textArea.getSelectionStart()).getBounds();
        } catch (BadLocationException e) {
            place = new Rectangle(0, 0, 0, 0);
        }
        popup.show(textArea, place.x, place.y + place.height);
        // After show: showing the popup does not move the caret
        textArea.addCaretListener(caret);
        textArea.addFocusListener(focus);
        textArea.addHierarchyListener(hierarchy);
    }

    /**
     * The time between Tab and the arrival of the names: what closes a shown list (Esc, a moved caret, a lost focus,
     * a hidden editor) drops the list that has not arrived yet. The read itself runs on: stopping it halfway could leave
     * a partly read object list in the model cache.
     */
    private static final class Pending extends KeyAdapter implements CaretListener, FocusListener, HierarchyListener {
        private final SqlEditorPanel.SqlTextArea textArea;
        private boolean dropped;

        Pending(@NotNull SqlEditorPanel.SqlTextArea textArea) {
            this.textArea = textArea;
            textArea.addKeyListener(this);
            textArea.addCaretListener(this);
            textArea.addFocusListener(this);
            textArea.addHierarchyListener(this);
        }

        /**
         * The names arrived: stops listening and tells whether the list may still show.
         */
        boolean end() {
            textArea.removeKeyListener(this);
            textArea.removeCaretListener(this);
            textArea.removeFocusListener(this);
            textArea.removeHierarchyListener(this);
            return !dropped;
        }

        @Override
        public void keyPressed(KeyEvent e) {
            // Not consumed: Esc does what it does without a list
            if (e.getKeyCode() == KeyEvent.VK_ESCAPE) {
                dropped = true;
            }
        }

        @Override
        public void caretUpdate(CaretEvent e) {
            dropped = true;
        }

        @Override
        public void focusGained(FocusEvent e) {
        }

        @Override
        public void focusLost(FocusEvent e) {
            dropped = true;
        }

        @Override
        public void hierarchyChanged(HierarchyEvent e) {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && !textArea.isShowing()) {
                dropped = true;
            }
        }
    }
}
