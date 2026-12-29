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
import com.seizia.chromite.ui.swing.internal.DatabaseTasksMessages;
import org.eclipse.core.runtime.jobs.IJobChangeEvent;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.core.runtime.jobs.JobChangeAdapter;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.admin.nativetool.NativeBackupRestore;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.connection.DBPNativeClientLocation;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.task.DBTTask;
import com.seizia.chromite.model.task.DBTTaskEvent;
import com.seizia.chromite.model.task.DBTTaskExecutionListener;
import com.seizia.chromite.model.task.DBTTaskFolderEvent;
import com.seizia.chromite.model.task.DBTTaskInfoCollector;
import com.seizia.chromite.model.task.DBTTaskListener;
import com.seizia.chromite.model.task.DBTTaskManager;
import com.seizia.chromite.model.task.DBTTaskRun;
import com.seizia.chromite.model.task.DBTTaskType;
import com.seizia.chromite.model.task.DBTaskUtils;
import com.seizia.chromite.registry.task.ReadOnlyConnectionGuard;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.tools.sql.SQLScriptExecuteSettings;
import com.seizia.chromite.tools.sql.SessionPlace;
import com.seizia.chromite.tools.transfer.DataTransferSettings;
import com.seizia.chromite.tools.transfer.database.DatabaseTransferConsumer;
import com.seizia.chromite.tools.transfer.stream.StreamTransferProducer;
import com.seizia.chromite.tools.transfer.task.DTSavedTasks;
import com.seizia.chromite.utils.GeneralUtils;
import com.seizia.chromite.utils.RuntimeUtils;
import org.jkiss.utils.BeanUtils;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Database Tasks 도구 창: 프로젝트에 저장한 작업(백업, 복원, 네이티브 클라이언트 스크립트 실행 등)의 목록과 실행·편집·삭제, 마지막 결과.
 *
 * 설계: SWT의 Database Tasks 보기({@code DatabaseTasksView})에서 매일 쓰는 부분만 옮겼다. 작업은 모델의 작업 관리자
 * ({@link DBTTaskManager}, 프로젝트의 tasks.json과 실행 기록)에 있고 이 창은 그것을 표로 보인다.
 * <ul>
 *     <li>열: 이름, 마지막 결과(성공과 처리기의 결과 글 / 실패와 오류 문구 / 취소 / 실행 중), 마지막 실행 시각, 연결(네이티브 도구 작업은 저장된 설정의
 *     연결), 형식, 걸린 시간. 좁은 오른쪽 열에서 열리므로 이름과 결과를 앞에 둔다. 실행 기록은 모델이 남긴다({@link DBTTask#getLastRun}).</li>
 *     <li>실행: 백그라운드 작업({@link DBTTaskManager#scheduleTask})으로 돌리고, 끝나면 행을 다시 읽고 알림을 띄운다. 네이티브 도구 작업은
 *     처리기가 도구를 시작하기 전에 실제 명령줄을 셸 명령 승인 대화상자(Cancel이 기본)로 묻는다(저장된 설정이므로,
 *     docs/chromite/shell-command-approval.md). 그 밖의 형식은 이 창이 먼저 실행할지 묻는다(Cancel이 기본).
 *     연결에 로컬 클라이언트가 정해져 있지 않으면 실행하지 않는다: 처리기가 사용자가 고르지 않은 클라이언트를 고를 수 있다.</li>
 *     <li>편집: 백업·복원·스크립트 실행 작업은 같은 대화상자로 연다({@link NativeBackupRestoreDialog#openTask}). 데이터 전송 작업(내보내기,
 *     가져오기, 테이블 복사; Swing이나 SWT에서 저장한 것)은 모델이 설정을 읽은 뒤(원본·대상을 찾으므로 연결함) 원본·대상 노드에 맞는 마법사를
 *     그 설정으로 연다: 파일 원본이면 가져오기, 아니면 내보내기·복사({@link DataImportWizard#openForTask}, {@link DataExportWizard#openForTask}).
 *     SQL 스크립트 작업은 {@link SqlScriptTaskDialog}로 연다. 그 밖의 형식은 편집 화면이 없어 실행·삭제만 된다.</li>
 *     <li>새 SQL 스크립트 작업: 여러 스크립트 파일을 연결에서 차례로 실행하는 작업은 저장할 다른 화면이 없으므로 이 창에서 만든다.</li>
 *     <li>네이티브 도구가 아닌 작업의 실행 확인에는 그 작업이 하는 일 중 되돌릴 수 없는 것을 적는다: 데이터 전송이 대상 테이블을 비우거나
 *     다시 만드는지, SQL 스크립트 작업이 어떤 스크립트를 어느 연결에서 돌리는지(저장된 JSON에서 읽음, 연결하지 않음).</li>
 *     <li>복사(오른쪽 클릭 메뉴): SWT의 Copy task처럼 새 이름을 묻고 형식·설명·폴더·설정(작업 변수 포함)을 깊은 복사한 새 작업을 만든 뒤,
 *     편집 화면이 있는 형식이면 그 편집을 연다. 일정은 복사하지 않는다: 복사본이 같은 시각에 함께 돌게 된다.</li>
 *     <li>삭제는 확인한다(Delete / Cancel, Cancel이 기본).</li>
 *     <li>도구 > 최근 작업({@link #fillRecentTasksMenu}): 마지막으로 실행한 작업 몇 개를 실행 기록에서 읽어 보이고, 고르면 이 창의 실행과 같은
 *     {@link #runTask}로 돈다(같은 확인·알림, 실행 중 표시). 이 창이 숨어 있어도 알림은 주 창에 뜬다.</li>
 *     <li>작업 변수: 실행은 저장된 값으로 돌고 묻지 않는다(사용자 결정 D45). 대신 실행 로그 첫머리에 어떤 변수를 저장된 값으로 썼는지
 *     이름을 적는다({@link #logStoredVariables}, 손 실행과 예약 실행 모두). 값은 적지 않는다: 비밀인지 알 표시가 없다.</li>
 *     <li>작업 관리자의 변경 알림({@link DBTTaskListener})으로 다른 곳에서 저장한 작업도 바로 보인다. 알림은 아무 스레드에서나 오므로
 *     EDT에서 다시 읽는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성 (docs/chromite/swing-database-tasks.md)
 * - 2026-11-08 데이터 전송·SQL 스크립트 작업 편집, 새 SQL 스크립트 작업, 실행 확인의 작업 내용, 그 작업들의 연결 열
 *   (docs/chromite/swing-database-tasks.md "데이터 전송 작업", "SQL 스크립트 작업")
 * - 2026-11-12 예약 실행(앱 변경 #104, docs/chromite/task-scheduling.md "화면"): 일정 명령({@link TaskScheduleDialog}), 일정·다음 실행 열
 *   (놓친 시각, 건너뛴 실행, 이 PC에서 돌지 않는 이유), 마지막 결과에 예약 실행 표시, 아래에 사용 중인 일정 수와 다음 실행. 예약 실행이 도는 동안도
 *   실행 중으로 보고 실행·삭제를 막는다. 실행 확인의 작업 내용({@link #describeRun})과 오류 문구({@link #describeError})는 예약 쪽도 씀
 * - 2026-11-12 아이콘 단추의 도구 설명을 설명문 대신 기능 이름(동작·메뉴의 이름)과 단축키로 (앱 변경 #103, docs/chromite/swing-frontend.md "아이콘 단추의 도구 설명")
 * - 2026-11-17 편집 화면이 없는 작업 종류에서는 오른쪽 클릭 메뉴의 Edit를 숨기고, 꺼진 이유 도구 설명을 지움(종류 이유. {@link ContextMenus},
 *   앱 변경 #141, docs/chromite/context-menus.md)
 * - 2026-12-06 마지막 결과: 성공한 실행이 결과 글(처리기의 통계, 스크립트 작업의 무시한 오류 수)을 남겼으면 "성공: 결과 글"로 보임(실패와 같은 꼴, 한 줄).
 *   전에는 "성공"만 보여 무시한 오류를 표에서 알 수 없었다. 좁은 창에서 잘리므로 결과 칸의 도구 설명이 그 줄 전체다. 앱 변경 267,
 *   docs/chromite/swing-database-tasks.md "SQL 스크립트 작업"
 * - 2026-12-15 작업 복사(오른쪽 클릭 메뉴의 Copy…, SWT의 Copy task). 앱 변경 355, docs/chromite/swing-database-tasks.md "작업 복사"
 * - 2026-12-15 실행이 끝나면(성공·실패) 작업 완료 소리(켰을 때만, SWT의 작업 완료 알림 소리). 앱 변경 379, docs/chromite/swing-notifications.md
 * - 2026-12-15 실행 로그에 저장된 값으로 쓴 작업 변수의 이름, 도구 > 최근 작업 메뉴(실행은 이 창과 같은 {@link #runTask}). 앱 변경 385,
 *   docs/chromite/swing-database-tasks.md "작업 변수", "최근 작업"
 * - 2026-12-21 실행 기록 글의 뒤쪽만 남길 때 두 반쪽 문자(UTF-16 서로게이트 쌍) 사이에서 자르지 않음(결함 656, docs/chromite/swing-frontend.md "화면 글을 자르는 곳의 두 반쪽 문자")
 * - 2026-12-25 주석에서 내려받는 클라이언트를 뺌(작업 714, docs/chromite/swing-backup-restore.md "로컬 클라이언트")
 * - 2026-12-26 손으로 실행한 작업이 쓰는 연결({@link #getWrittenConnections})의 유형이 쓰기 전에 연결 이름을 입력하게 하면 실행 질문이 이름을
 *   입력하게 함. 묻지 않던 네이티브 복원·스크립트도 그때는 물음. 예약 실행은 전과 같음 (작업 721, docs/chromite/production-protection.md)
 * - 2026-12-26 실행 중인지는 이 창의 목록이 아니라 작업 관리자가 앎({@link DBTTaskManager#isTaskRunning}): 이 창에서 돌린 작업이 예약 실행과
 *   겹쳤다. 비우기·다시 만들기 확인이 대상 연결과 테이블 이름을 보임(결함 725, docs/chromite/task-scheduling.md)
 * - 2026-12-26 연결 유형의 쓰기 허용 시간 밖이면 쓰는 작업을 묻지 않고 거절. SQL 스크립트 작업은 읽기만 할 수 있어 묻고, 쓰는 문장은 실행이 거절
 *   ({@link SwingPlatformUI#askChange}) (작업 722,
 *   docs/chromite/production-protection.md "쓰기 허용 시간")
 * - 2026-12-26 실패 글({@link #describeError}): 기록의 글이 원인의 글을 이미 담고 있으면 그 글을 그대로 보임. 가장 안쪽 원인만 보여 SQL 스크립트
 *   작업의 오류 번호·상태·파일이 빠졌다 (작업 737, docs/chromite/swing-database-tasks.md "실패의 까닭")
 * - 2026-12-26 SQL 스크립트 작업의 실행 확인이 연결마다 시작하는 DB를 보임({@link #describeStartPlace}) (작업 742, docs/chromite/swing-database-tasks.md
 *   "스크립트가 도는 세션과 DB")
 * - 2026-12-27 {@link #describeError}: 원인의 글에 예외 이름만 붙인 글은 더 말하는 것이 없으므로 가장 안쪽 원인을 보임. 커밋의 답이 오지 않은
 *   전송이 "Error while finishing result set fetching"으로만 보였다 (작업 883, docs/chromite/swing-database-tasks.md "실패의 까닭")
 * - 2026-12-29 {@link #describeStartPlace}: 작업에도 연결에도 DB가 없으면(MySQL) 실행 확인이 "데이터베이스 없음"이라고 함 (작업 1237,
 *   docs/chromite/swing-database-tasks.md "스크립트가 도는 세션과 DB")
 */
final class DatabaseTasksPanel extends JPanel implements DBTTaskListener {

    private static final Log log = Log.getLog(DatabaseTasksPanel.class);

    // The log viewer reads at most the end of a long log
    private static final int MAX_LOG_CHARS = 1_000_000;
    private static final DateTimeFormatter SHORT_TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm"); //$NON-NLS-1$
    // As many as SWT's recent tasks menu showed
    private static final int MAX_RECENT_TASKS = 5;
    // The question about emptied tables stays readable; the others are counted
    private static final int MAX_CONFIRMED_TABLES = 10;

    private final TasksModel model = new TasksModel();
    private final JTable table = new JTable(model);
    private final CardLayout cards = new CardLayout();
    private final JPanel body = new JPanel(cards);
    private final Action runAction;
    private final Action editAction;
    private final Action copyAction;
    private final Action showLogAction;
    private final Action deleteAction;
    private final Action refreshAction;
    private final Action newScriptAction;
    private final Action scheduleAction;
    private final JLabel scheduleStatus = new JLabel();
    private final Runnable schedulerListener = this::schedulesChanged;
    @Nullable
    private DBTTaskManager listenedManager;

    DatabaseTasksPanel() {
        super(new BorderLayout());
        newScriptAction = createAction(DatabaseTasksMessages.tasks_new_script, DatabaseTasksMessages.tasks_new_script_tip,
            () -> SqlScriptTaskDialog.openNew(this));
        runAction = createAction(DatabaseTasksMessages.tasks_run, DatabaseTasksMessages.tasks_run_tip, this::runSelected);
        editAction = createAction(DatabaseTasksMessages.tasks_edit, null, this::editSelected);
        copyAction = createAction(DatabaseTasksMessages.tasks_copy, null, this::copySelected);
        showLogAction = createAction(DatabaseTasksMessages.tasks_show_log, DatabaseTasksMessages.tasks_show_log_tip, this::showLog);
        deleteAction = createAction(DatabaseTasksMessages.tasks_delete, DatabaseTasksMessages.tasks_delete_tip, this::deleteSelected);
        refreshAction = createAction(DatabaseTasksMessages.tasks_refresh, DatabaseTasksMessages.tasks_refresh_tip, this::reload);
        // The tool bar tooltip is the command's name (app change #103)
        scheduleAction = createAction(DatabaseTasksMessages.tasks_schedule, DatabaseTasksMessages.tasks_schedule, this::scheduleSelected);

        JToolBar toolBar = new OverflowToolBar();
        toolBar.setOpaque(false);
        toolBar.setBorder(UiSizes.createPadding(UiSizes.TOOL_WINDOW_TOOL_BAR_PADDING));
        toolBar.add(UiIcons.createActionButton(runAction, "run")); //$NON-NLS-1$
        toolBar.add(UiIcons.createActionButton(editAction, "properties")); //$NON-NLS-1$
        toolBar.add(UiIcons.createActionButton(showLogAction, "history")); //$NON-NLS-1$
        toolBar.add(UiIcons.createActionButton(scheduleAction, "schedule")); //$NON-NLS-1$
        toolBar.addSeparator();
        toolBar.add(UiIcons.createActionButton(newScriptAction, "new-query")); //$NON-NLS-1$
        // The table's F5 is not the action's accelerator: the tool tip names it
        toolBar.add(UiIcons.createActionButton(refreshAction, "refresh", KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0))); //$NON-NLS-1$
        add(toolBar, BorderLayout.NORTH);

        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoCreateRowSorter(true);
        table.setFillsViewportHeight(true);
        table.getSelectionModel().addListSelectionListener(e -> updateActions());
        // Name and last result first: the window opens in a narrow column; the rest scrolls sideways
        int[] widths = {160, 200, 140, 130, 150, 120, 150, 80};
        for (int i = 0; i < widths.length; i++) {
            table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        }
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        // The result can be longer than the narrow window shows (handler statistics, an error): the whole line as the tool tip
        table.getColumnModel().getColumn(1).setCellRenderer(new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean selected, boolean focus, int row, int column) {
                Component c = super.getTableCellRendererComponent(t, value, selected, focus, row, column);
                setToolTipText(value == null || value.toString().isEmpty() ? null : value.toString());
                return c;
            }
        });
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                selectRowAt(e);
                if (e.isPopupTrigger()) {
                    showPopup(e);
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    showPopup(e);
                }
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && e.getClickCount() == 2 && getSelectedTask() != null) {
                    // As the other object lists: double-click opens the settings
                    if (editAction.isEnabled()) {
                        editSelected();
                    } else {
                        showLog();
                    }
                }
            }
        });
        table.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), "deleteTask"); //$NON-NLS-1$
        table.getActionMap().put("deleteTask", deleteAction); //$NON-NLS-1$
        table.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0), "refreshTasks"); //$NON-NLS-1$
        table.getActionMap().put("refreshTasks", refreshAction); //$NON-NLS-1$

        JTextArea empty = DatabaseTaskDialog.FormPanel.note(DatabaseTasksMessages.tasks_empty);
        JPanel emptyPanel = new JPanel(new BorderLayout());
        emptyPanel.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        emptyPanel.add(empty, BorderLayout.NORTH);
        body.add(new JScrollPane(table), "table"); //$NON-NLS-1$
        body.add(emptyPanel, "empty"); //$NON-NLS-1$
        add(body, BorderLayout.CENTER);
        scheduleStatus.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        scheduleStatus.setVisible(false);
        add(scheduleStatus, BorderLayout.SOUTH);
        updateActions();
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

    @Override
    public void addNotify() {
        super.addNotify();
        // The list is read when the window is shown, and follows the task manager while it is
        DBTTaskManager manager = getTaskManager();
        if (manager != null && manager != listenedManager) {
            manager.getRegistry().addTaskListener(this);
            listenedManager = manager;
        }
        RunScheduler.getInstance().addListener(schedulerListener);
        reload();
    }

    @Override
    public void removeNotify() {
        RunScheduler.getInstance().removeListener(schedulerListener);
        if (listenedManager != null) {
            listenedManager.getRegistry().removeTaskListener(this);
            listenedManager = null;
        }
        super.removeNotify();
    }

    @Override
    public void handleTaskEvent(@NotNull DBTTaskEvent event) {
        SwingUtilities.invokeLater(this::reload);
    }

    @Override
    public void handleTaskFolderEvent(@NotNull DBTTaskFolderEvent event) {
        SwingUtilities.invokeLater(this::reload);
    }

    @Nullable
    private static DBTTaskManager getTaskManager() {
        DBPProject project = DBWorkbench.getPlatform().getWorkspace().getActiveProject();
        return project == null ? null : project.getTaskManager();
    }

    /**
     * Reads the saved tasks of the active project again (sorted by name), keeping the selection.
     */
    private void reload() {
        DBTTask selected = getSelectedTask();
        DBTTaskManager manager = getTaskManager();
        List<DBTTask> tasks = new ArrayList<>();
        if (manager != null) {
            tasks.addAll(Arrays.asList(manager.getAllTasks()));
            tasks.sort(Comparator.comparing(DBTTask::getName, String.CASE_INSENSITIVE_ORDER));
        }
        model.setTasks(tasks);
        cards.show(body, tasks.isEmpty() ? "empty" : "table"); //$NON-NLS-1$ //$NON-NLS-2$
        updateScheduleStatus();
        if (selected != null) {
            int row = tasks.indexOf(selected);
            if (row >= 0) {
                int viewRow = table.convertRowIndexToView(row);
                table.getSelectionModel().setSelectionInterval(viewRow, viewRow);
            }
        }
        updateActions();
    }

    @Nullable
    private DBTTask getSelectedTask() {
        int viewRow = table.getSelectedRow();
        return viewRow < 0 ? null : model.getTask(table.convertRowIndexToModel(viewRow));
    }

    /**
     * A scheduled run started or ended, or a schedule changed: the rows and the status line are drawn again (rows updated,
     * not the table changed: that would clear the selection).
     */
    private void schedulesChanged() {
        if (model.getRowCount() > 0) {
            model.fireTableRowsUpdated(0, model.getRowCount() - 1);
        }
        updateScheduleStatus();
        updateActions();
    }

    /**
     * The line below the list: how many schedules are on here and which task runs next, or nothing.
     */
    private void updateScheduleStatus() {
        int count = 0;
        TaskScheduler.TaskEntry next = null;
        for (TaskScheduler.TaskEntry entry : TaskScheduler.getInstance().getEntries()) {
            if (entry.timing.isEnabled() && entry.isActive()) {
                count++;
                if (entry.nextRun != null && (next == null || entry.nextRun.isBefore(next.nextRun))) {
                    next = entry;
                }
            }
        }
        scheduleStatus.setVisible(count > 0);
        scheduleStatus.setText(next == null ? NLS.bind(DatabaseTasksMessages.tasks_schedule_status_none, count)
            : NLS.bind(DatabaseTasksMessages.tasks_schedule_status, new Object[]{count, next.task.getName(), formatShort(next.nextRun)}));
    }

    /**
     * The task manager knows every run; a scheduled one that is about to reach it counts too.
     */
    private static boolean isRunning(@NotNull DBTTask task) {
        if (task.getProject().getTaskManager().isTaskRunning(task)) {
            return true;
        }
        TaskScheduler.TaskEntry entry = TaskScheduler.getInstance().getEntry(task);
        return entry != null && entry.isRunning();
    }

    private void updateActions() {
        DBTTask task = getSelectedTask();
        boolean selected = task != null;
        scheduleAction.setEnabled(selected);
        runAction.setEnabled(selected && !isRunning(task));
        // A task type without an editor never gets one: Edit is not shown for it
        ContextMenus.set(editAction, selected && isEditable(task), true);
        copyAction.setEnabled(selected);
        showLogAction.setEnabled(selected && task.getLastRun() != null);
        deleteAction.setEnabled(selected && !isRunning(task));
    }

    private void selectRowAt(@NotNull MouseEvent e) {
        int row = table.rowAtPoint(e.getPoint());
        if (row >= 0 && !table.isRowSelected(row)) {
            table.setRowSelectionInterval(row, row);
        }
    }

    private void showPopup(@NotNull MouseEvent e) {
        JPopupMenu menu = new JPopupMenu();
        if (getSelectedTask() != null) {
            menu.add(runAction);
            menu.add(editAction);
            menu.add(copyAction);
            menu.add(showLogAction);
            menu.add(scheduleAction);
            menu.addSeparator();
            menu.add(deleteAction);
            menu.addSeparator();
        }
        menu.add(newScriptAction);
        menu.add(refreshAction);
        ContextMenus.tidy(menu);
        menu.show(table, e.getX(), e.getY());
    }

    private static boolean isEditable(@NotNull DBTTask task) {
        return NativeBackupRestore.isEditableTaskType(task.getType()) || DTSavedTasks.isTransferTask(task.getType())
            || DTSavedTasks.isScriptTask(task.getType());
    }

    /**
     * The connection of a task for the list, from its saved settings (no connecting).
     */
    @Nullable
    private static DBPDataSourceContainer getTaskConnection(@NotNull DBTTask task) {
        return NativeBackupRestore.isNativeToolTask(task.getType()) ? NativeBackupRestore.getTaskConnection(task)
            : DTSavedTasks.findTaskConnection(task);
    }

    //////////////////////////////////////////////////////////
    // Commands

    private void runSelected() {
        DBTTask task = getSelectedTask();
        if (task != null) {
            runTask(task, this);
        }
    }

    /**
     * Runs a task in the background: Run of this window and Tools > Recent Tasks. A native tool task needs a local client on
     * its connection (the handler would otherwise take the first client it finds, which the user did not choose); its command line
     * is approved in the handler. Other task types are confirmed here.
     *
     * @param owner where the questions and the notification at the end go (this window, or the main window for the menu,
     *              which works also while this window is hidden)
     */
    void runTask(@NotNull DBTTask task, @NotNull Component owner) {
        if (isRunning(task)) {
            return;
        }
        if (NativeBackupRestore.isNativeToolTask(task.getType())) {
            DBPDataSourceContainer container = NativeBackupRestore.getTaskConnection(task);
            DBPNativeClientLocation client = container == null ? null : NativeBackupRestore.findConnectionClient(container);
            if (container != null && client == null) {
                JOptionPane.showMessageDialog(owner, NLS.bind(DatabaseTasksMessages.tasks_no_client, container.getName()),
                    task.getName(), JOptionPane.WARNING_MESSAGE);
                return;
            }
            if (container != null && getWrittenConnections(task).contains(container)
                && !SwingPlatformUI.confirmWrite(container, owner, task.getName(), DatabaseTasksMessages.tasks_run_confirm_title, DatabaseTasksMessages.tasks_run)) {
                return;
            }
        } else {
            String details = describeRun(task);
            String question = NLS.bind(DatabaseTasksMessages.tasks_run_confirm, task.getName(), task.getType().getName());
            Collection<DBPDataSourceContainer> connections = getWrittenConnections(task);
            // A script may only read: its run refuses the statements that write
            Collection<DBPDataSourceContainer> written = DTSavedTasks.isScriptTask(task.getType()) ? List.of() : connections;
            if (!SwingPlatformUI.checkWriteHours(written, owner, task.getName()) || !SwingPlatformUI.askChange(connections, owner,
                details == null ? question : question + "\n\n" + details, //$NON-NLS-1$
                DatabaseTasksMessages.tasks_run_confirm_title, DatabaseTasksMessages.tasks_run,
                details == null ? JOptionPane.QUESTION_MESSAGE : JOptionPane.WARNING_MESSAGE)
                || !SwingPlatformUI.checkWriteHours(written, owner, task.getName())) {
                return;
            }
        }
        Job job;
        try {
            job = task.getProject().getTaskManager().scheduleTask(task, new DBTTaskExecutionListener() {
                @Override
                public void taskStarted(@Nullable DBTTask t) {
                }

                @Override
                public void taskFinished(@Nullable DBTTask t, @Nullable Object result, @Nullable Throwable error, @Nullable Object settings) {
                }

                @Override
                public void subTaskFinished(@Nullable DBTTask t, @Nullable Throwable error, @Nullable Object settings) {
                }

                @Override
                public void checkBeforeRun(@NotNull DBTTask t) {
                    logStoredVariables(t);
                }
            });
        } catch (DBException e) {
            log.debug("Can't run the task", e);
            ErrorDialog.show(owner, task.getName(), ErrorText.describe(e), e);
            return;
        }
        job.addJobChangeListener(new JobChangeAdapter() {
            @Override
            public void done(IJobChangeEvent event) {
                SwingUtilities.invokeLater(() -> taskDone(task, owner));
            }
        });
        // Rows updated, not the whole table changed: that would clear the selection
        if (model.getRowCount() > 0) {
            model.fireTableRowsUpdated(0, model.getRowCount() - 1);
        }
        updateActions();
    }

    /**
     * Writes into the run's log which task variables the run takes with their stored values (job thread, while the task
     * runner sends this thread's log lines to the run's log). Every run of a saved task, by hand or scheduled, comes here
     * before its handler starts. The runs never ask for the values (user decision D45, 2026-12-15), also when the task
     * was saved to ask ({@code promptTaskVariables}); the line says so then. Only the names are written: a task variable
     * has no mark for a secret, and its value can be a password.
     */
    static void logStoredVariables(@NotNull DBTTask task) {
        Map<DBTTask, Map<String, Object>> variables = new LinkedHashMap<>();
        try {
            DBTaskUtils.collectTaskVariables(task, t -> true, variables);
        } catch (DBException e) {
            log.debug("Can't read the task variables", e);
            return;
        }
        for (Map.Entry<DBTTask, Map<String, Object>> entry : variables.entrySet()) {
            DBTTask owner = entry.getKey();
            boolean prompt = CommonUtils.toBoolean(owner.getProperties().get(DBTaskUtils.TASK_PROMPT_VARIABLES));
            String line = NLS.bind(prompt ? DatabaseTasksMessages.tasks_log_variables_not_asked : DatabaseTasksMessages.tasks_log_variables,
                String.join(", ", entry.getValue().keySet())); //$NON-NLS-1$
            // A task that runs other tasks (none in Chromite yet) names the task of each line
            log.info(owner == task ? line : owner.getName() + ": " + line); //$NON-NLS-1$
        }
    }

    /**
     * Tools > Recent Tasks: the tasks of the active project that ran last, the latest first (SWT's recent tasks of
     * Database > Tasks), each running as Run does. Read from the run records when the menu opens, so a deleted task is gone;
     * the menu is off when no task has run.
     */
    void fillRecentTasksMenu(@NotNull JMenu menu, @NotNull Component owner) {
        menu.removeAll();
        DBTTaskManager manager = getTaskManager();
        List<DBTTask> tasks = new ArrayList<>();
        if (manager != null) {
            for (DBTTask task : manager.getAllTasks()) {
                if (task.getLastRun() != null) {
                    tasks.add(task);
                }
            }
        }
        tasks.sort(Comparator.comparing((DBTTask task) -> task.getLastRun().getStartTime()).reversed());
        for (int i = 0; i < Math.min(tasks.size(), MAX_RECENT_TASKS); i++) {
            DBTTask task = tasks.get(i);
            JMenuItem item = new JMenuItem((i + 1) + " " + task.getName()); //$NON-NLS-1$
            item.setMnemonic(KeyEvent.VK_1 + i);
            item.setToolTipText(task.getType().getName());
            item.setEnabled(!isRunning(task));
            item.addActionListener(e -> runTask(task, owner));
            menu.add(item);
        }
        menu.setEnabled(menu.getItemCount() > 0);
    }

    private void taskDone(@NotNull DBTTask task, @NotNull Component owner) {
        reload();
        Window window = owner instanceof Window ownerWindow ? ownerWindow : SwingUtilities.getWindowAncestor(owner);
        if (!(window instanceof JFrame frame)) {
            return;
        }
        DBTTaskRun run = task.getLastRun();
        boolean success = run != null && run.isRunSuccess();
        NotificationToast.show(frame,
            NLS.bind(success ? DatabaseTasksMessages.tasks_finished : DatabaseTasksMessages.tasks_failed, task.getName()),
            success || run == null ? null : describeError(run),
            success ? NotificationToast.Kind.INFO : NotificationToast.Kind.ERROR, null);
        NotificationToast.playCompletionSound();
    }

    /**
     * TaskRunJob records a canceled run with this fixed text.
     */
    static boolean isCanceled(@NotNull DBTTaskRun run) {
        return "Canceled".equals(run.getErrorMessage()); //$NON-NLS-1$
    }

    /**
     * Why a run failed. The run keeps the message of the outermost error, which for a native tool is the handler's generic
     * "Error executing process"; the innermost cause in the saved stack trace says what happened (the tool's exit code,
     * a missing file, a declined approval). A message that holds the text of one of its causes and more says it better:
     * a SQL script task's message has the error number, the state and the script file.
     */
    @NotNull
    static String describeError(@NotNull DBTTaskRun run) {
        String message = CommonUtils.notEmpty(run.getErrorMessage());
        String stackTrace = run.getErrorStackTrace();
        if (stackTrace != null) {
            String cause = null;
            for (String line : stackTrace.split("\\R")) { //$NON-NLS-1$
                if (line.startsWith("Caused by: ")) { //$NON-NLS-1$
                    // "class.Name: message"
                    int separator = line.indexOf(": ", "Caused by: ".length()); //$NON-NLS-1$ //$NON-NLS-2$
                    cause = separator > 0 ? line.substring(separator + 2) : ""; //$NON-NLS-1$
                    // A layer that only repeats its cause's text may repeat a generic one: the innermost cause decides then
                    if (!cause.isBlank() && message.contains(cause)
                        && !ErrorText.clean(message.lines().findFirst().orElse("")).equals(ErrorText.clean(cause)) //$NON-NLS-1$
                    ) {
                        return ErrorText.clean(message);
                    }
                }
            }
            if (!CommonUtils.isEmpty(cause)) {
                message = cause;
            }
        }
        return ErrorText.clean(message);
    }

    /**
     * What the run of a saved transfer or script task does that can't be undone, from its saved settings (no connecting),
     * or null: a transfer that empties or recreates destination tables (which ones and where), the scripts of a script task and where they run.
     */
    @Nullable
    static String describeRun(@NotNull DBTTask task) {
        if (DTSavedTasks.isTransferTask(task.getType())) {
            DTSavedTasks.TargetChanges changes = DTSavedTasks.getTargetChanges(task);
            if (changes.isEmpty()) {
                return null;
            }
            List<String> lines = new ArrayList<>();
            if (changes.truncate()) {
                lines.add(NLS.bind(DatabaseTasksMessages.tasks_run_confirm_truncate, joinTables(TaskScheduler.getTargetTables(task))));
            }
            if (!changes.recreated().isEmpty()) {
                lines.add(NLS.bind(DatabaseTasksMessages.tasks_run_confirm_recreate, joinTables(changes.recreated())));
            }
            lines.add(NLS.bind(DatabaseTasksMessages.tasks_run_confirm_target, TaskScheduler.describeTarget(task)));
            return String.join("\n", lines); //$NON-NLS-1$
        }
        if (DTSavedTasks.isScriptTask(task.getType())) {
            try {
                SQLScriptExecuteSettings settings = DTSavedTasks.loadScriptTask(task);
                List<String> connections = new ArrayList<>();
                settings.getDataSources().forEach(connection -> connections.add(describeStartPlace(settings, connection)));
                return NLS.bind(DatabaseTasksMessages.tasks_run_confirm_scripts,
                    String.join("\n", settings.getScriptFiles()), String.join(", ", connections)); //$NON-NLS-1$ //$NON-NLS-2$
            } catch (DBException e) {
                log.debug("Can't read the script task settings", e);
            }
        }
        return null;
    }

    /**
     * A connection of a script task and the database (and schema) the scripts start in there: {@code name (database.schema)},
     * or that there is none.
     */
    @NotNull
    private static String describeStartPlace(@NotNull SQLScriptExecuteSettings settings, @NotNull DBPDataSourceContainer connection) {
        String place = settings.getStartPlace(connection).getDisplayName();
        if (place.isEmpty()) {
            if (SessionPlace.isWithoutDatabase(connection)) {
                place = DatabaseTasksMessages.tasks_run_confirm_no_database;
            } else if (connection.isConnected()) {
                // No databases or schemas (SQLite)
                return connection.getName();
            } else {
                place = DatabaseTasksMessages.tasks_run_confirm_default_database;
            }
        }
        return connection.getName() + " (" + place + ")"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * The connections a run of the task writes to, from its saved settings (no connecting). Settings that can't be read give
     * none: the run reads the same settings first and fails.
     */
    @NotNull
    private static Collection<DBPDataSourceContainer> getWrittenConnections(@NotNull DBTTask task) {
        DBTTaskType type = task.getType();
        try {
            if (DTSavedTasks.isScriptTask(type)) {
                return DTSavedTasks.loadScriptTask(task).getDataSources();
            }
            if (DTSavedTasks.isTransferTask(type)) {
                Map<String, Object> properties = task.getProperties();
                if (JSONUtils.getObjectList(properties, "consumers").stream() //$NON-NLS-1$
                    .noneMatch(consumer -> "databaseTransferConsumer".equals(consumer.get("type")))) { //$NON-NLS-1$ //$NON-NLS-2$
                    return List.of();
                }
                String target = JSONUtils.getString(JSONUtils.getObject(JSONUtils.getObject(properties, "configuration"), //$NON-NLS-1$
                    DatabaseTransferConsumer.class.getSimpleName()), "entityId"); //$NON-NLS-1$
                if (target != null) {
                    DBPDataSourceContainer container = DBUtils.findDataSourceByObjectId(task.getProject(), target);
                    return container == null ? List.of() : List.of(container);
                }
                // An old task without a target of its own copies into the source's connection, which the handler names
            } else if (!ReadOnlyConnectionGuard.requiresMutableDatabase(type)) {
                return List.of();
            }
            DBTTaskInfoCollector.TaskInformation information = new DBTTaskInfoCollector.TaskInformation();
            if (type.createHandler() instanceof DBTTaskInfoCollector collector) {
                collector.collectTaskInfo(task, information);
            }
            return information.getDataSources();
        } catch (DBException e) {
            log.debug("Can't read the task's connections", e);
            return List.of();
        }
    }

    @NotNull
    private static String joinTables(@NotNull List<String> tables) {
        String text = String.join(", ", tables.subList(0, Math.min(tables.size(), MAX_CONFIRMED_TABLES))); //$NON-NLS-1$
        return tables.size() <= MAX_CONFIRMED_TABLES ? text
            : NLS.bind(DatabaseTasksMessages.tasks_run_confirm_more, text, tables.size() - MAX_CONFIRMED_TABLES);
    }

    private void editSelected() {
        DBTTask task = getSelectedTask();
        if (task == null) {
            return;
        }
        if (NativeBackupRestore.isEditableTaskType(task.getType())) {
            NativeBackupRestoreDialog.openTask(this, task);
        } else if (DTSavedTasks.isTransferTask(task.getType())) {
            editTransferTask(task);
        } else if (DTSavedTasks.isScriptTask(task.getType())) {
            SqlScriptTaskDialog.openTask(this, task);
        }
        reload();
    }

    /**
     * Reads a saved transfer (this connects to its source and destination) and opens the wizard of its kind with it:
     * Import Data for a file source, else Export Data or Copy Tables.
     */
    private void editTransferTask(@NotNull DBTTask task) {
        DataTransferSettings settings;
        try {
            settings = ProgressDialog.runTask(NLS.bind(DatabaseTasksMessages.tasks_loading, task.getName()),
                monitor -> DataTransferWizard.loadTaskSettings(monitor, task));
        } catch (DBInterruptedException e) {
            return;
        } catch (DBException e) {
            log.debug("Can't read the task settings", e);
            ErrorDialog.show(this, task.getName(), ErrorText.describe(e), e);
            return;
        }
        boolean fileSource = settings.getProducer() != null && settings.getProducer().getNodeClass() == StreamTransferProducer.class;
        boolean opened = fileSource ? DataImportWizard.openForTask(this, task, settings) : DataExportWizard.openForTask(this, task, settings, null);
        if (!opened) {
            JOptionPane.showMessageDialog(this, NLS.bind(DatabaseTasksMessages.tasks_edit_transfer_unsupported, task.getName()),
                task.getName(), JOptionPane.WARNING_MESSAGE);
        }
    }

    /**
     * Copy…: a new task with another name and a deep copy of the selected task's settings (as SWT's Copy task), then its
     * editor when its type has one. The copy has no schedule.
     */
    private void copySelected() {
        DBTTask task = getSelectedTask();
        if (task == null) {
            return;
        }
        DBTTaskManager manager = task.getProject().getTaskManager();
        String name = task.getName();
        for (;;) {
            Object input = JOptionPane.showInputDialog(this, DatabaseTasksMessages.tasks_name, DatabaseTasksMessages.tasks_copy_title,
                JOptionPane.QUESTION_MESSAGE, null, null, name);
            if (input == null || input.toString().isBlank()) {
                return;
            }
            name = input.toString().strip();
            if (manager.getTaskByName(name) == null) {
                break;
            }
            JOptionPane.showMessageDialog(this, NLS.bind(DatabaseTasksMessages.tasks_copy_exists, name),
                DatabaseTasksMessages.tasks_copy_title, JOptionPane.WARNING_MESSAGE);
        }
        DBTTask copy;
        try {
            // Deep: the settings are nested maps and lists, which the copy must not share with the original
            copy = manager.createTask(task.getType(), name, task.getDescription(),
                task.getTaskFolder() == null ? null : task.getTaskFolder().getName(), BeanUtils.deepCopy(task.getProperties()));
            manager.updateTaskConfiguration(copy);
        } catch (DBException e) {
            log.debug("Can't copy the task", e);
            ErrorDialog.show(this, DatabaseTasksMessages.tasks_copy_title, ErrorText.describe(e), e);
            return;
        }
        reload();
        for (int row = 0; row < model.getRowCount(); row++) {
            if (model.getTask(row) == copy) {
                int viewRow = table.convertRowIndexToView(row);
                table.getSelectionModel().setSelectionInterval(viewRow, viewRow);
            }
        }
        if (isEditable(copy)) {
            editSelected();
        }
    }

    /**
     * Schedule…: the schedule of the selected task (when, on or off, on this computer), turned on with the answers to what a
     * hand run asks every time.
     */
    private void scheduleSelected() {
        DBTTask task = getSelectedTask();
        if (task != null) {
            TaskScheduleDialog.open(this, task);
            reload();
        }
    }

    private void deleteSelected() {
        DBTTask task = getSelectedTask();
        if (task == null || isRunning(task)) {
            return;
        }
        if (!SwingPlatformUI.confirmChange(this, NLS.bind(DatabaseTasksMessages.tasks_delete_confirm, task.getName()),
            DatabaseTasksMessages.tasks_delete_title, DatabaseTasksMessages.tasks_delete_button, JOptionPane.WARNING_MESSAGE)) {
            return;
        }
        try {
            task.getProject().getTaskManager().deleteTaskConfiguration(task);
        } catch (DBException e) {
            log.debug("Can't delete the task", e);
            ErrorDialog.show(this, DatabaseTasksMessages.tasks_delete_title, ErrorText.describe(e), e);
        }
        reload();
    }

    /**
     * Shows the log of the last run (the tool's output and the task runner's lines) in a read-only window.
     */
    private void showLog() {
        DBTTask task = getSelectedTask();
        DBTTaskRun run = task == null ? null : task.getLastRun();
        if (run == null) {
            return;
        }
        String text;
        try (InputStream input = task.getRunLogInputStream(run)) {
            text = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (DBException | IOException e) {
            log.debug("Can't read the task log", e);
            text = DatabaseTasksMessages.tasks_log_none;
        }
        if (text.length() > MAX_LOG_CHARS) {
            text = text.substring(GeneralUtils.characterEnd(text, text.length() - MAX_LOG_CHARS));
        }
        JTextArea area = new JTextArea(text, 24, 100);
        area.setEditable(false);
        area.putClientProperty(FlatClientProperties.STYLE_CLASS, "monospaced"); //$NON-NLS-1$
        area.setCaretPosition(area.getDocument().getLength());
        JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(this),
            NLS.bind(DatabaseTasksMessages.tasks_log_title, task.getName(), formatTime(run)), Dialog.ModalityType.MODELESS);
        dialog.setIconImages(ChromiteIcons.getWindowIcons());
        dialog.setContentPane(new JScrollPane(area));
        dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(),
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.pack();
        dialog.setLocationRelativeTo(SwingUtilities.getWindowAncestor(this));
        dialog.setVisible(true);
    }

    @NotNull
    private static String formatTime(@NotNull DBTTaskRun run) {
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM).format(run.getStartTime());
    }

    /**
     * A schedule time in the list: "11-13 02:00".
     */
    @NotNull
    static String formatShort(@NotNull LocalDateTime time) {
        return SHORT_TIME.format(time);
    }

    /**
     * The Schedule column: when it runs, and why it does not (off, not on this computer, a reason it can't run here).
     */
    @NotNull
    private static String describeSchedule(@NotNull DBTTask task) {
        ScheduleTiming timing = TaskScheduler.readTiming(task);
        if (timing == null) {
            return ""; //$NON-NLS-1$
        }
        String text = timing.describe();
        if (timing.getProblem() != null) {
            return text;
        }
        if (!timing.isEnabled()) {
            return NLS.bind(DatabaseTasksMessages.tasks_schedule_off, text);
        }
        if (!TaskScheduler.isActiveHere(task)) {
            return NLS.bind(DatabaseTasksMessages.tasks_schedule_not_here, text);
        }
        String reason = TaskScheduler.getNotRunnableReason(task);
        return reason == null ? text : NLS.bind(DatabaseTasksMessages.tasks_schedule_inactive, text, reason);
    }

    /**
     * The Next Run column: the next time of an active schedule, then a missed or skipped time.
     */
    @NotNull
    private static String describeNextRun(@NotNull DBTTask task) {
        TaskScheduler.TaskEntry entry = TaskScheduler.getInstance().getEntry(task);
        if (entry == null || !entry.timing.isEnabled()) {
            return ""; //$NON-NLS-1$
        }
        List<String> parts = new ArrayList<>();
        if (entry.isRunning()) {
            parts.add(DatabaseTasksMessages.tasks_schedule_running);
        } else if (entry.isActive() && entry.nextRun != null) {
            parts.add(formatShort(entry.nextRun));
        }
        LocalDateTime missed = entry.getMissed(TaskScheduler.getInstance().getStartTime());
        if (missed != null) {
            parts.add(NLS.bind(DatabaseTasksMessages.tasks_schedule_missed, formatShort(missed)));
        }
        String note = entry.note;
        if (note != null) {
            parts.add(note);
        }
        return String.join(" · ", parts); //$NON-NLS-1$
    }

    //////////////////////////////////////////////////////////
    // Table

    private final class TasksModel extends AbstractTableModel {
        private final String[] columns = {
            DatabaseTasksMessages.tasks_column_name, DatabaseTasksMessages.tasks_column_result, DatabaseTasksMessages.tasks_column_last_run,
            DatabaseTasksMessages.tasks_column_schedule, DatabaseTasksMessages.tasks_column_next_run,
            DatabaseTasksMessages.tasks_column_connection, DatabaseTasksMessages.tasks_column_type, DatabaseTasksMessages.tasks_column_duration};
        private List<DBTTask> tasks = List.of();

        void setTasks(@NotNull List<DBTTask> tasks) {
            this.tasks = tasks;
            fireTableDataChanged();
        }

        @Nullable
        DBTTask getTask(int row) {
            return row >= 0 && row < tasks.size() ? tasks.get(row) : null;
        }

        @Override
        public int getRowCount() {
            return tasks.size();
        }

        @Override
        public int getColumnCount() {
            return columns.length;
        }

        @Override
        public String getColumnName(int column) {
            return columns[column];
        }

        @Override
        public Object getValueAt(int row, int column) {
            DBTTask task = tasks.get(row);
            DBTTaskRun run = task.getLastRun();
            return switch (column) {
                case 0 -> task.getName();
                case 1 -> describeResult(task, run);
                case 2 -> run == null ? "" : formatTime(run); //$NON-NLS-1$
                case 3 -> describeSchedule(task);
                case 4 -> describeNextRun(task);
                case 5 -> {
                    DBPDataSourceContainer container = getTaskConnection(task);
                    yield container == null ? "" : container.getName(); //$NON-NLS-1$
                }
                case 6 -> task.getType().getName();
                default -> run == null || isRunning(task) ? "" : RuntimeUtils.formatExecutionTime(run.getRunDuration()); //$NON-NLS-1$
            };
        }

        @NotNull
        private String describeResult(@NotNull DBTTask task, @Nullable DBTTaskRun run) {
            if (isRunning(task)) {
                return DatabaseTasksMessages.tasks_result_running;
            }
            if (run == null) {
                return DatabaseTasksMessages.tasks_result_never;
            }
            String result = describeRunResult(run);
            // A run by the scheduler is marked; a run by hand is not
            return TaskScheduler.STARTED_BY.equals(run.getStartedBy()) ? NLS.bind(DatabaseTasksMessages.tasks_result_scheduled, result) : result;
        }

        @NotNull
        private String describeRunResult(@NotNull DBTTaskRun run) {
            if (run.isRunSuccess()) {
                // What the handler reported (statistics, errors ignored by a script task); a native tool reports nothing
                String text = CommonUtils.notEmpty(run.getExtraMessage()).strip();
                return text.isEmpty() ? DatabaseTasksMessages.tasks_result_success
                    : NLS.bind(DatabaseTasksMessages.tasks_result_success_text, firstLine(text));
            }
            if (isCanceled(run)) {
                // Its result text is TaskRunJob's English reason ("by user")
                return DatabaseTasksMessages.tasks_result_canceled;
            }
            // One line in the table (psql reports each error over several lines); the whole text is in the toast and the log
            return NLS.bind(DatabaseTasksMessages.tasks_result_failed, firstLine(describeError(run).strip()));
        }

        @NotNull
        private String firstLine(@NotNull String text) {
            int lineEnd = text.indexOf('\n');
            return lineEnd > 0 ? text.substring(0, lineEnd).strip() : text;
        }
    }
}
