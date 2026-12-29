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

import com.seizia.chromite.ui.swing.internal.ConnectionMessages;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.DriverManagerMessages;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPDataSourceFolder;
import com.seizia.chromite.model.DBPRefreshableObject;
import com.seizia.chromite.model.app.DBPDataSourceRegistry;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.connection.DBPAuthInfo;
import com.seizia.chromite.model.connection.DBPCompanyPolicy;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPConnectionType;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.connection.DBPNativeClientLocation;
import com.seizia.chromite.model.navigator.DBNDatabaseNode;
import com.seizia.chromite.model.navigator.DBNEvent;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.registry.DataSourceDescriptor;
import com.seizia.chromite.registry.DataSourceRegistry;
import com.seizia.chromite.registry.driver.DriverDescriptor;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.jobs.ConnectionTestJob;
import com.seizia.chromite.utils.DataSourceUtils;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.event.AncestorEvent;
import javax.swing.event.AncestorListener;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.StringTokenizer;

/**
 * 연결 만들기·편집 대화상자(SSMS "Connect to Server"에 해당). 한 화면이다.
 *
 * 설계: SSMS처럼 새 연결도 한 화면에서 끝낸다. 맨 위 "Database type" 콤보({@link DatabaseTypeCombo})로 드라이버를 고르면 그 아래
 * 설정 화면({@link ConnectionSettingsPanel})을 그 드라이버에 맞게 다시 만든다. "Options >>"는 설정 화면 아래의 탭(연결 속성, 드라이버·공급자 속성,
 * 추가 연결 매개변수)을 펼치거나 접는다. 단추는 왼쪽에 Test Connection, 오른쪽에 Connect(편집은 Save) / Cancel / Options.
 * Help는 열 문서(사용자용 도움말 주소)가 아직 없어 두지 않는다. 저장 방식은 SWT 마법사를 모델 코드로 따른다.
 * <ul>
 *     <li>새 연결(SWT {@code ConnectionWizard.getActiveDataSource}, {@code NewConnectionWizard.persistDataSource}):
 *     활성 프로젝트의 레지스트리로 아직 등록하지 않은 {@link DataSourceDescriptor}를 만들고(기본 연결 종류, 기본 클라이언트,
 *     비밀번호 저장 켬), Connect에서 폼 값을 쓴 뒤 {@code DBPDataSourceRegistry.addDataSource}로 등록하고 SSMS처럼 바로 연결한다
 *     ({@link ConnectionCommands#connect}, 연결 Job. 실패하면 연결 서비스가 오류를 보이고 연결 설정은 남는다).
 *     {@code addDataSource}가 설정 파일({@code .chromite/data-sources.json})을 바로 저장하고 {@code OBJECT_ADD} 이벤트를 보내므로
 *     Object Explorer가 이벤트로 새 연결을 보여 준다. 드라이버를 바꾸면 이전 드라이버로 만든 연결은 버린다.</li>
 *     <li>편집(SWT {@code EditConnectionWizard}): 원본의 사본(ID 같음)에서 폼을 채우고, Save에서 바뀐 것이
 *     있을 때만 원본에 쓰고 {@code persistConfiguration}으로 저장한다. 연결 중이면 다시 연결할지 묻는다.</li>
 *     <li>드라이버 바꾸기(SWT "Change Connection(s) Driver", {@code MigrateConnectionWizard}): 편집의 Database type 콤보는 같은 공급자의
 *     드라이버만 담는다({@link DatabaseTypeCombo#getReplacementDrivers}). 고르면 사본에 모델의 {@code DataSourceDescriptor.setDriver}로
 *     드라이버만 바꾸고 폼을 다시 만든다. 그 밖의 설정(ID, 폴더, 저장한 비밀번호, 네트워크 핸들러, 연결 종류, 읽기 전용, 필터, 연결 직후 SQL)은
 *     모델이 그대로 두므로 그 ID를 가리키는 쿼리 창과 저장한 작업도 그대로 쓴다. 원본은 Save에서만 바뀐다.
 *     연결되어 있거나 연결 중이면 바꾸지 않는다(콤보를 끄고 이유를 보임, 그 사이에 연결되면 Save가 거절). 열린 세션을 묻지 않고 닫지 않기 위해서고,
 *     끊기는 열린 트랜잭션·쿼리 창을 묻는 기존 명령이 한다.</li>
 *     <li>Test Connection(SWT {@code ConnectionWizard.testConnection}): 폼 값을 쓴 임시 연결(새 ID, 임시, 메타데이터용
 *     별도 연결 없음)로 모델의 {@link ConnectionTestJob}을 돌리고, 진행 대화상자(취소 가능)에서 기다린 뒤 서버·드라이버 버전과
 *     쓴 네트워크 핸들러(SSH 터널, 프록시, SSL)를 보여 준다. 임시 연결에도 폼의 핸들러 설정이 들어가므로 터널·SSL을 거쳐 연결해 본다.</li>
 *     <li>이름: 비워 두면 SWT 기본 이름 규칙({@code ${host_or_database}}, {@code ConnectionNameResolver}의 legacy 규칙: DB 이름 →
 *     호스트 → 서버 → 드라이버 이름)으로 만들고, 다른 연결과 겹치면 {@code DataSourceUtils.generateUniqueDataSourceName}으로 번호를 붙인다.
 *     사용자가 바꾼 이름 규칙 설정({@code navigator.settings.default.connectionPattern})은 아직 읽지 않는다.</li>
 *     <li>기록: Connect·Save가 끝나면 서버 이름과 드라이버를 {@link ConnectionHistory}에 넣는다(Server name 목록, Database type 콤보의 최근 항목).</li>
 *     <li>URL에서(새 연결만, SWT {@code new.connection.from.url}): 붙여 넣은 JDBC URL에 맞는 드라이버를 고르면({@link ConnectionUrlDialog})
 *     그 드라이버의 새 연결에 URL의 주소·사용자·비밀번호를 넣고 양식을 다시 만든다({@link #fillFromUrl}).</li>
 *     <li>개체 탐색기 보기(Connection Properties 탭): 바뀌어도 다시 연결을 묻지 않는다. 연결되어 있으면 F5처럼 연결의 트리를 다시 읽는다
 *     ({@link #refreshExplorer}). 메타데이터를 다시 읽지 못하는 데이터 소스(모델의 새로 고침이 다시 연결함)만 다시 연결을 묻는다.</li>
 * </ul>
 * 연결 폴더와 필터는 SWT의 다른 페이지 몫이라 여기서 바꾸지 않는다(편집할 때는 원래 값이 그대로 남는다).
 * 연결 직후 SQL과 네트워크 핸들러(SSH, Proxy, SSL)는 설정 화면의 Options 탭이 고친다.
 *
 * 변경 이력:
 * - 2026-11-06 D단계: 최초 작성 (docs/chromite/swing-frontend.md "구현 현황 — D단계")
 * - 2026-11-06 SSMS식 Connect 대화상자: 2단계 마법사(드라이버 고르기 → 설정, Back/Next) → 한 화면(Database type 콤보, Options >>),
 *   새 연결의 Save → Connect(저장하고 연결), 서버·드라이버 기록, 테마 키로 읽는 색 (docs/chromite/swing-frontend.md "Connect 대화상자 (SSMS식)")
 * - 2026-11-06 Registered Servers: {@link #openNew}가 등록한 연결을 돌려준다(Object Explorer에 넣거나 Registered Servers에서 고르기 위해)
 *   (docs/chromite/swing-registered-servers.md)
 * - 2026-11-06 고급 연결 설정: Test Connection 결과에 쓴 네트워크 핸들러 표시 (docs/chromite/swing-conn-advanced.md)
 * - 2026-11-06 화면 문구를 ConnectionMessages로 옮김(OS 언어를 따름)
 * - 2026-11-07 Database type 옆 Edit Driver…: 드라이버 편집({@link DriverEditorDialog}) 뒤 입력한 값을 지키며 설정 화면을 다시 만듦
 *   (docs/chromite/swing-driver-manager.md)
 * - 2026-11-07 {@link #openEditAutoCommit}: 쿼리 상태 줄의 커밋 방식 칸이 연결 설정의 Auto-commit으로 안내. 연결된 연결의 Auto-commit을 바꾸면
 *   다시 연결하지 않고 열린 세션에 적용({@link AutoCommitApplier}), 다시 연결 질문은 그 밖의 설정이 바뀌었을 때만 (docs/chromite/swing-frontend.md "자동 커밋 상태")
 * - 2026-11-07 새 연결의 저장 실패(OS 보안 저장소가 비밀번호를 저장하지 못함)를 알림. 연결은 만들어진 채로 둔다
 *   (docs/chromite/credential-storage.md "실패")
 * - 2026-11-07 쿼리 창 세션 설정(쿼리 창마다 별도 연결)만 바꾸면 다시 연결을 묻지 않음: 그 뒤 연결하는 창부터 적용
 *   (docs/chromite/transactions.md "쿼리 창마다 별도 연결")
 * - 2026-11-08 모델이 작업마다 읽는 연결별 설정(Settings 탭의 Query Execution·Query Results·Data Formats·Errors and Timeouts·Metadata)도
 *   다시 연결을 묻지 않음({@link ConnectionSettingsPanel#getPreferencesAppliedWithoutReconnect}) (docs/chromite/swing-options.md "연결별 설정")
 * - 2026-11-08 연결 설명만 바꾸면 다시 연결을 묻지 않음: 세션과 관계없는 값 (docs/chromite/swing-conn-advanced.md "4. 일반 설정")
 * - 2026-11-08 잠긴 연결(SWT {@code EditConnectionWizard.checkLockPassword}): 로그인 말고 다른 설정을 바꾸면 잠금 비밀번호를 물음.
 *   연결별 제한만 바꾸면 다시 연결을 묻지 않음(명령마다 읽음) (docs/chromite/swing-conn-advanced.md "연결별 제한과 연결 잠금")
 * - 2026-11-11 Test Connection의 임시 연결 만들기({@link #createTestDataSource})를 설정 화면의 데이터베이스 목록도 씀
 *   (docs/chromite/swing-conn-advanced.md "데이터베이스 목록에서 고르기")
 * - 2026-12-01 연결 편집에서 사용자 지정 색만 바꾸거나 끄면 저장되지 않던 것(앱 변경 201): 모델의 설정 비교
 *   ({@code DBPConnectionConfiguration.equals})가 색을 보지 않아 "바뀐 것 없음"으로 끝났다. 비교({@link #equalSettings})에 색을 더하고,
 *   색은 세션과 관계없어 다시 연결은 묻지 않음 (docs/chromite/swing-conn-advanced.md "4. 일반 설정")
 * - 2026-12-15 {@link #checkLockPassword}를 연결 메뉴의 읽기 전용 켜고 끄기도 씀(정적 메서드, 부모 창을 받음, 앱 변경 372)
 *   (docs/chromite/swing-sql-exec-safety.md "연결 메뉴의 읽기 전용 켜고 끄기")
 * - 2026-12-15 {@link #openEditDriverProperty}: 쿼리 창의 SQLite 확장 오류 링크가 Driver Properties 탭의 {@code enable_load_extension}으로
 *   안내(앱 변경 376, docs/chromite/connection-lifecycle.md "초기화 SQL과 SQLite 확장 승인")
 * - 2026-12-15 {@link #addFileConnection}: 데이터베이스 파일을 열면(File &gt; Open, 끌어 놓기) 이 대화상자의 새 연결과 같은 기본값·이름 규칙으로
 *   그 파일의 연결을 저장(앱 변경 375, docs/chromite/swing-frontend.md "데이터베이스 파일 열기")
 * - 2026-12-15 있는 연결의 드라이버 바꾸기(앱 변경 390, {@link #changeDriver}): 편집의 Database type 콤보를 같은 공급자의 드라이버로 켬,
 *   연결되어 있으면 끄고 Save도 거절 (docs/chromite/swing-frontend.md "있는 연결의 드라이버 바꾸기")
 * - 2026-12-15 새 연결의 "URL에서"({@link #fillFromUrl}), 개체 탐색기 보기를 바꾸면 다시 연결 대신 트리를 다시 읽음({@link #refreshExplorer})
 *   (앱 변경 399, docs/chromite/swing-frontend.md "JDBC URL로 새 연결", docs/chromite/swing-conn-advanced.md "개체 탐색기 보기")
 * - 2026-12-15 Remember password를 끄고 입력한 비밀번호를 새 연결의 Connect와 편집 뒤 받아들인 다시 연결이 묻지 않고 씀(저장은 하지 않음).
 *   전에는 폼이 그 비밀번호를 버려 연결이 다시 물었다(앱 변경 404, docs/chromite/swing-frontend.md "저장하지 않은 비밀번호로 연결")
 * - 2026-12-21 기본 연결 이름(50자)을 두 반쪽 문자(UTF-16 서로게이트 쌍) 사이에서 자르지 않음. 전에는 반쪽이 남아 저장된 이름이 깨졌다(결함 656, docs/chromite/swing-frontend.md "화면 글을 자르는 곳의 두 반쪽 문자")
 * - 2026-12-26 새 연결의 읽기 전용 칸은 고른 연결 유형을 따름({@link ConnectionSettingsPanel#followTypeReadOnly}) (작업 722,
 *   docs/chromite/production-protection.md "새 연결을 읽기 전용으로")
 * - 2026-12-26 회사가 주는 연결은 드라이버를 바꾸지 않음 (작업 740, docs/chromite/company-policy.md "회사가 주는 연결")
 * - 2026-12-29 파일이 밖에서 바뀌어 저장하지 않은 오류는 레지스트리가 물으므로 보이지 않음 (작업 1218, docs/chromite/connection-files.md "밖에서 바뀐 파일")
 */
final class ConnectionDialog extends JDialog {

    private final DBPDataSourceRegistry registry;
    @Nullable
    private final DataSourceDescriptor original;
    @Nullable
    private final DBPDataSourceFolder folder;

    private final JPanel settingsHolder = new JPanel(new BorderLayout());
    private final DatabaseTypeCombo databaseTypeCombo;
    /**
     * The "Database type" row: the combo and Edit Driver….
     */
    private final JPanel driverRow = new JPanel(new BorderLayout(6, 0));
    @Nullable
    private ConnectionSettingsPanel settingsPanel;
    /**
     * New connection: not yet registered; edit: a copy of the original with the same ID.
     */
    @Nullable
    private DataSourceDescriptor working;
    private boolean registered;

    private final JLabel problemLabel = new JLabel(" ");
    private final JButton testButton = new JButton(ConnectionMessages.dialog_button_test);
    private final JButton connectButton;
    private final JButton cancelButton = new JButton(ConnectionMessages.common_cancel);
    private final JButton optionsButton = new JButton(ConnectionMessages.dialog_button_options_show);

    private ConnectionDialog(
        @Nullable Window owner,
        @NotNull DBPDataSourceRegistry registry,
        @Nullable DataSourceDescriptor original,
        @Nullable DBPDataSourceFolder folder,
        @NotNull DBPDriver driver
    ) {
        super(owner, original == null ? ConnectionMessages.dialog_title_connect : NLS.bind(ConnectionMessages.dialog_title_edit, original.getName()),
            ModalityType.APPLICATION_MODAL);
        this.registry = registry;
        this.original = original;
        this.folder = folder;
        setIconImages(ChromiteIcons.getWindowIcons());
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                close();
            }
        });

        if (original == null) {
            databaseTypeCombo = new DatabaseTypeCombo(driver, this::driverSelected);
        } else {
            List<DBPDriver> drivers = DatabaseTypeCombo.getReplacementDrivers(driver);
            databaseTypeCombo = new DatabaseTypeCombo(driver, drivers, this::driverSelected);
            // An open connection keeps its driver: its sessions are not closed under the user
            if (DBPCompanyPolicy.isPolicyConnection(original)) {
                CompanyPolicyUi.setLocked(databaseTypeCombo, true);
            } else if (isConnectedOrConnecting(original)) {
                databaseTypeCombo.setEnabled(false);
                databaseTypeCombo.setToolTipText(NLS.bind(ConnectionMessages.dialog_driver_connected, original.getName()));
            } else {
                databaseTypeCombo.setEnabled(drivers.size() > 1);
                databaseTypeCombo.setToolTipText(drivers.size() > 1 ? ConnectionMessages.dialog_driver_change_tip : null);
            }
        }
        JButton editDriverButton = new JButton(DriverManagerMessages.driveredit_button_edit_driver);
        editDriverButton.setToolTipText(DriverManagerMessages.driveredit_button_edit_driver_tip);
        editDriverButton.addActionListener(e -> editDriver());
        driverRow.add(databaseTypeCombo, BorderLayout.CENTER);
        if (original == null) {
            JButton fromUrlButton = new JButton(ConnectionMessages.dialog_from_url);
            fromUrlButton.setToolTipText(ConnectionMessages.dialog_from_url_tip);
            fromUrlButton.addActionListener(e -> fillFromUrl());
            JPanel driverButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
            driverButtons.add(fromUrlButton);
            driverButtons.add(editDriverButton);
            driverRow.add(driverButtons, BorderLayout.EAST);
        } else {
            driverRow.add(editDriverButton, BorderLayout.EAST);
        }

        connectButton = new JButton(original == null ? ConnectionMessages.dialog_button_connect : ConnectionMessages.dialog_button_save);
        testButton.addActionListener(e -> testConnection());
        connectButton.addActionListener(e -> save());
        cancelButton.addActionListener(e -> close());
        optionsButton.addActionListener(e -> toggleOptions());
        optionsButton.setToolTipText(ConnectionMessages.dialog_button_options_tip);

        problemLabel.setForeground(getThemeColor("Chromite.status.error", "Component.error.focusedBorderColor", Color.RED)); //$NON-NLS-1$ //$NON-NLS-2$
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(connectButton);
        buttons.add(cancelButton);
        buttons.add(optionsButton);
        JPanel south = new JPanel(new BorderLayout(12, 0));
        south.setBorder(BorderFactory.createEmptyBorder(20, 0, 0, 0));
        JPanel left = new JPanel(new BorderLayout(12, 0));
        left.add(testButton, BorderLayout.WEST);
        left.add(problemLabel, BorderLayout.CENTER);
        south.add(left, BorderLayout.CENTER);
        south.add(buttons, BorderLayout.EAST);

        JPanel content = new JPanel(new BorderLayout());
        // Dialog insets of docs/chromite/design-spec.md "11. 대화상자" (10, 12)
        content.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        content.add(settingsHolder, BorderLayout.CENTER);
        content.add(south, BorderLayout.SOUTH);
        setContentPane(content);
        getRootPane().setDefaultButton(connectButton);
        getRootPane().registerKeyboardAction(e -> close(),
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);

        if (original != null) {
            working = registry.createDataSource(original);
            working.setId(original.getId());
            if (!working.isSavePassword()) {
                working.resetPassword();
            }
        } else {
            working = createNewDataSource(registry, driver, folder);
        }
        createSettingsPanel(original == null);
        fitToContent();
        setLocationRelativeTo(owner);
        // Only when the dialog opens: after a driver change the focus stays in the Database type combo
        SwingUtilities.invokeLater(() -> {
            if (settingsPanel != null) {
                settingsPanel.focusFirstField();
            }
        });
    }

    /**
     * New connection in a project (File > New Connection, Object Explorer). Blocks until the dialog is closed.
     *
     * @param folder connection folder of the new connection (the server group selected in Registered Servers)
     * @return the registered connection, or null if the dialog was canceled
     */
    @Nullable
    static DataSourceDescriptor openNew(@Nullable Window owner, @NotNull DBPProject project, @Nullable DBPDataSourceFolder folder) {
        DBPDriver driver = DatabaseTypeCombo.getDefaultDriver();
        if (driver == null) {
            DBWorkbench.getPlatformUI().showError(ConnectionMessages.dialog_new_connection, ConnectionMessages.dialog_no_drivers);
            return null;
        }
        ConnectionDialog dialog = new ConnectionDialog(owner, project.getDataSourceRegistry(), null, folder, driver);
        dialog.setVisible(true);
        return dialog.registered ? dialog.working : null;
    }

    /**
     * Edits a connection ({@code DBPPlatformUI.openConnectionEditor}, Object Explorer). Blocks until the dialog is closed.
     */
    static void openEdit(@Nullable Window owner, @NotNull DataSourceDescriptor dataSource) {
        new ConnectionDialog(owner, dataSource.getRegistry(), dataSource, null, dataSource.getDriver()).setVisible(true);
    }

    /**
     * Edits a connection with the options shown and the Auto-commit field focused: the only place the commit mode is
     * changed (the query status line's segment only leads here, user decision 2026-11-07). Blocks until the dialog is closed.
     */
    static void openEditAutoCommit(@Nullable Window owner, @NotNull DataSourceDescriptor dataSource) {
        ConnectionDialog dialog = new ConnectionDialog(owner, dataSource.getRegistry(), dataSource, null, dataSource.getDriver());
        // After the constructor's focusFirstField, which is queued first
        SwingUtilities.invokeLater(() -> {
            if (dialog.settingsPanel != null) {
                dialog.settingsPanel.focusAutoCommit();
                dialog.fitToContent();
            }
        });
        dialog.setVisible(true);
    }

    /**
     * Edits a connection with the Driver Properties tab shown and the row of one driver property selected (the query
     * window's SQLite extension error leads to {@code enable_load_extension}). Nothing is changed until the user saves;
     * Save asks to reconnect as for any other change. Blocks until the dialog is closed.
     */
    static void openEditDriverProperty(@Nullable Window owner, @NotNull DataSourceDescriptor dataSource, @NotNull String propertyId) {
        ConnectionDialog dialog = new ConnectionDialog(owner, dataSource.getRegistry(), dataSource, null, dataSource.getDriver());
        // After the constructor's focusFirstField, which is queued first
        SwingUtilities.invokeLater(() -> {
            if (dialog.settingsPanel != null) {
                dialog.settingsPanel.focusDriverProperty(propertyId);
                dialog.fitToContent();
            }
        });
        dialog.setVisible(true);
    }

    /**
     * A theme color: the Chromite token key (docs/chromite/design-spec.md "색 토큰"), else the FlatLaf key, else the fallback.
     */
    @NotNull
    static Color getThemeColor(@NotNull String chromiteKey, @NotNull String flatLafKey, @NotNull Color fallback) {
        Color color = UIManager.getColor(chromiteKey);
        if (color == null) {
            color = UIManager.getColor(flatLafKey);
        }
        return color != null ? color : fallback;
    }

    //////////////////////////////////////////////////////////
    // Layout

    private void driverSelected(@NotNull DBPDriver driver) {
        if (working == null || working.getDriver() == driver) {
            return;
        }
        if (original != null) {
            changeDriver(driver);
            return;
        }
        // Another driver: the connection made for the previous one is not needed any more
        working.dispose();
        working = createNewDataSource(registry, driver, folder);
        createSettingsPanel(true);
        fitToContent();
    }

    /**
     * An existing connection moves to another driver of its provider: the working copy (same ID) gets the driver through
     * the model ({@code DataSourceDescriptor.setDriver}, which keeps every other setting), and the form is built again
     * for it from what was typed. The original changes only on Save.
     */
    private void changeDriver(@NotNull DBPDriver driver) {
        if (working == null || settingsPanel == null || !(driver instanceof DriverDescriptor descriptor)) {
            return;
        }
        settingsPanel.saveSettings(working, false);
        // The name is applied only when saving (applyName); the rebuilt form reads it from the connection
        working.setName(settingsPanel.getConnectionName());
        working.setDriver(descriptor);
        createSettingsPanel(false);
        fitToContent();
    }

    /**
     * From URL (new connection only): the user pastes a JDBC URL and picks one of the drivers whose URL template reads it
     * ({@link ConnectionUrlDialog}); the form is built again for that driver from a new connection holding what the URL
     * gave (host, port, server, database or file, user, password). What the URL does not give takes the driver's defaults
     * as for any new connection. A password goes only into the Password field; Remember password decides whether it is saved.
     */
    private void fillFromUrl() {
        ConnectionUrlDialog.Result result = ConnectionUrlDialog.open(this);
        if (result == null || original != null) {
            return;
        }
        DBPDriver driver = result.driver();
        DBPConnectionConfiguration fromUrl = result.configuration();
        databaseTypeCombo.selectDriver(driver);
        if (working != null) {
            working.dispose();
        }
        working = createNewDataSource(registry, driver, folder);
        DBPConnectionConfiguration configuration = working.getConnectionConfiguration();
        configuration.setHostName(fromUrl.getHostName());
        configuration.setHostPort(fromUrl.getHostPort());
        configuration.setServerName(fromUrl.getServerName());
        configuration.setDatabaseName(fromUrl.getDatabaseName());
        configuration.setUserName(fromUrl.getUserName());
        configuration.setUserPassword(fromUrl.getUserPassword());
        createSettingsPanel(true);
        fitToContent();
    }

    /**
     * Edit Driver…: the driver's URL template and defaults shape the form, so after a change the form is built again
     * from what was typed (written into the working connection first).
     */
    private void editDriver() {
        if (working == null || settingsPanel == null || !(working.getDriver() instanceof DriverDescriptor driver)) {
            return;
        }
        if (DriverEditorDialog.openEdit(this, driver)) {
            settingsPanel.saveSettings(working, false);
            // The name is applied only when saving (applyName); the rebuilt form reads it from the connection
            working.setName(settingsPanel.getConnectionName());
            createSettingsPanel(false);
            fitToContent();
        }
    }

    private void createSettingsPanel(boolean isNew) {
        boolean optionsVisible = settingsPanel != null && settingsPanel.isOptionsVisible();
        boolean readOnlySetByType = settingsPanel != null && settingsPanel.isReadOnlySetByType();
        settingsHolder.removeAll();
        settingsPanel = new ConnectionSettingsPanel(working, isNew, driverRow, this::updateButtons, this::createTestDataSource);
        if (original == null) {
            settingsPanel.followTypeReadOnly(!isNew, readOnlySetByType);
        }
        settingsPanel.setOptionsVisible(optionsVisible);
        settingsHolder.add(settingsPanel, BorderLayout.CENTER);
        settingsHolder.revalidate();
        settingsHolder.repaint();
        updateButtons();
    }

    private void toggleOptions() {
        if (settingsPanel == null) {
            return;
        }
        settingsPanel.setOptionsVisible(!settingsPanel.isOptionsVisible());
        fitToContent();
    }

    /**
     * Sizes the dialog to the form: as tall as the content (with the options tabs, a taller size the user made is kept),
     * never narrower than now.
     */
    void fitToContent() {
        boolean optionsVisible = settingsPanel != null && settingsPanel.isOptionsVisible();
        optionsButton.setText(optionsVisible ? ConnectionMessages.dialog_button_options_hide : ConnectionMessages.dialog_button_options_show);
        Dimension current = isShowing() ? getSize() : null;
        setMinimumSize(null);
        // pack: the preferred size includes the window frame only once the dialog is displayable
        pack();
        Dimension preferred = getSize();
        int width = Math.max(Math.max(preferred.width, 640), current == null ? 0 : current.width);
        int height = optionsVisible && current != null ? Math.max(preferred.height, current.height) : preferred.height;
        setMinimumSize(new Dimension(520, optionsVisible ? Math.min(preferred.height, 480) : preferred.height));
        setSize(width, height);
        validate();
    }

    private void updateButtons() {
        String problem = settingsPanel == null ? "" : settingsPanel.validateSettings();
        testButton.setEnabled(problem == null);
        connectButton.setEnabled(problem == null);
        problemLabel.setText(CommonUtils.isEmpty(problem) ? " " : problem);
        problemLabel.setToolTipText(CommonUtils.isEmpty(problem) ? null : problem);
    }

    /**
     * Saves a new connection to a database file (File &gt; Open, a dropped file, {@link DatabaseFileHandler}) as Connect saves
     * one made in this dialog: the defaults of a new connection, the file as its database, the generated name (the file
     * name) made unique, at the top level.
     *
     * @throws DBException when the registry could not add it
     */
    @NotNull
    static DataSourceDescriptor addFileConnection(@NotNull DBPDataSourceRegistry registry, @NotNull DBPDriver driver, @NotNull Path file)
        throws DBException {
        DataSourceDescriptor dataSource = createNewDataSource(registry, driver, null);
        dataSource.getConnectionConfiguration().setDatabaseName(file.toString());
        String name = generateName(dataSource);
        if (registry.findDataSourceByName(name) != null) {
            name = DataSourceUtils.generateUniqueDataSourceName(registry, name, 1);
        }
        dataSource.setName(name);
        try {
            registry.addDataSource(dataSource);
        } catch (DBException e) {
            dataSource.dispose();
            throw e;
        }
        // The registry keeps a save failure (the secure storage could not keep the password) as its last error
        Throwable saveError = registry.getLastError();
        if (saveError != null && !DataSourceRegistry.isAsked(saveError)) {
            DBWorkbench.getPlatformUI().showError(ConnectionMessages.dialog_save_failed_title, ConnectionMessages.dialog_save_failed, saveError);
        }
        return dataSource;
    }

    /**
     * A not yet registered connection for the driver, as ConnectionWizard.getActiveDataSource creates it.
     */
    @NotNull
    private static DataSourceDescriptor createNewDataSource(
        @NotNull DBPDataSourceRegistry registry,
        @NotNull DBPDriver driver,
        @Nullable DBPDataSourceFolder folder
    ) {
        DBPConnectionType connectionType = DBPConnectionType.getDefaultConnectionType();
        DBPConnectionConfiguration configuration = new DBPConnectionConfiguration();
        configuration.setConnectionType(connectionType);
        configuration.setCloseIdleConnection(connectionType.isAutoCloseConnections());
        DataSourceDescriptor dataSource = registry.createDataSource(DataSourceDescriptor.generateNewId(driver), driver, configuration);
        if (driver instanceof DriverDescriptor driverDescriptor) {
            DBPNativeClientLocation defaultClientLocation = driverDescriptor.getDefaultClientLocation();
            if (defaultClientLocation != null) {
                dataSource.getConnectionConfiguration().setClientHomeId(defaultClientLocation.getName());
            }
        }
        dataSource.setSavePassword(true);
        if (folder != null) {
            dataSource.setFolder(folder);
        }
        return dataSource;
    }

    //////////////////////////////////////////////////////////
    // Actions

    private void testConnection() {
        if (working == null || settingsPanel == null || settingsPanel.validateSettings() != null) {
            return;
        }
        DataSourceDescriptor testDataSource = createTestDataSource();

        ConnectionTestJob testJob = new ConnectionTestJob(testDataSource, session -> {
            // No page-specific testers (SWT pages implementing IDataSourceConnectionTester)
        });
        try {
            ProgressDialog.runTask(ConnectionMessages.dialog_button_test, monitor -> {
                testJob.setOwnerMonitor(monitor);
                testJob.schedule();
                try {
                    while (!testJob.join(100, null)) {
                        if (monitor.isCanceled()) {
                            testJob.cancel();
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    testJob.cancel();
                }
                return null;
            });
            Throwable error = testJob.getConnectError();
            if (error != null) {
                DBWorkbench.getPlatformUI().showError(ConnectionMessages.dialog_test_title, ConnectionMessages.dialog_test_connect_error, error);
            } else if (testJob.getConnectStatus() != null && testJob.getConnectStatus().isOK()) {
                String network = settingsPanel.getNetworkSummary();
                Object[] arguments = {testJob.getConnectTime(), testJob.getServerVersion(), testJob.getClientVersion(), network};
                JOptionPane.showMessageDialog(this,
                    NLS.bind(network == null ? ConnectionMessages.dialog_test_result : ConnectionMessages.dialog_test_result_network, arguments),
                    ConnectionMessages.dialog_test_title,
                    JOptionPane.INFORMATION_MESSAGE);
            }
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(ConnectionMessages.dialog_test_title, ConnectionMessages.dialog_test_error, e);
        } finally {
            testDataSource.dispose();
        }
    }

    /**
     * A temporary connection with the form's values (Test Connection and the Database list connect with it).
     * The caller disposes it.
     */
    @NotNull
    private DataSourceDescriptor createTestDataSource() {
        DataSourceDescriptor source = Objects.requireNonNull(working);
        DataSourceDescriptor testDataSource = registry.createDataSource(source);
        // New ID (createDataSource) to avoid session conflicts in the query manager; no separate metadata connection
        testDataSource.setTemporary(true);
        testDataSource.getPreferenceStore().setValue(
            ModelPreferences.META_SEPARATE_CONNECTION, ModelPreferences.SeparateConnectionBehavior.NEVER.name());
        Objects.requireNonNull(settingsPanel).saveSettings(testDataSource, true);
        // Named like the saved connection would be: the name appears in the progress dialog and the log
        applyName(testDataSource);
        testDataSource.getConnectionConfiguration().setRuntimeAttribute(
            DBPConnectionConfiguration.ATTRIBUTE_TEST_CONNECTION_SOURCE, source);
        return testDataSource;
    }

    private void save() {
        if (working == null || settingsPanel == null || settingsPanel.validateSettings() != null) {
            return;
        }
        if (original == null) {
            settingsPanel.saveSettings(working, false);
            applyName(working);
            try {
                registry.addDataSource(working);
            } catch (DBException e) {
                DBWorkbench.getPlatformUI().showError(ConnectionMessages.dialog_create_failed_title, ConnectionMessages.dialog_create_failed, e);
                return;
            }
            // The registry keeps a save failure (the secure storage could not keep the password) as its last error
            Throwable saveError = registry.getLastError();
            if (saveError != null && !DataSourceRegistry.isAsked(saveError)) {
                DBWorkbench.getPlatformUI().showError(ConnectionMessages.dialog_save_failed_title, ConnectionMessages.dialog_save_failed, saveError);
            }
            registered = true;
            rememberHistory();
            dispose();
            // SSMS: Connect saves the connection and connects to it, with the password typed even when it is not saved
            ConnectionCommands.connect(working, settingsPanel.getUnsavedCredentials());
            return;
        }

        DBPDriver newDriver = working.getDriver();
        boolean driverChanged = newDriver != original.getDriver();
        if (driverChanged && isConnectedOrConnecting(original)) {
            // Connected while the dialog was open: the dialog stays open with the changes, nothing is closed
            JOptionPane.showMessageDialog(this, NLS.bind(ConnectionMessages.dialog_driver_connected, original.getName()),
                ConnectionMessages.dialog_driver_title, JOptionPane.WARNING_MESSAGE);
            return;
        }
        // Edit: compare the settings first, like EditConnectionWizard.persistDataSource
        DataSourceDescriptor before = registry.createDataSource(original);
        before.setId(original.getId());
        DataSourceDescriptor after = registry.createDataSource(working);
        after.setId(working.getId());
        boolean changed;
        boolean autoCommitChanged;
        boolean otherChanged;
        boolean lockedChange;
        boolean navigatorChanged;
        try {
            settingsPanel.saveSettings(after, false);
            applyName(after);
            changed = !equalSettings(before, after);
            // EditConnectionWizard: a locked connection needs the lock password for any change but the login
            lockedChange = changed && original.isLocked() && !equalSettingsWithoutLogin(before, after);
            // The commit mode is applied to the open sessions (AutoCommitApplier); anything else needs a reconnect
            autoCommitChanged = before.isDefaultAutoCommit() != after.isDefaultAutoCommit();
            after.getConnectionConfiguration().getBootstrap().setDefaultAutoCommit(
                before.getConnectionConfiguration().getBootstrap().getDefaultAutoCommit());
            // Settings the model reads at each operation (query window sessions, the Settings pages such as Query
            // Execution): no reconnect either
            for (String key : settingsPanel.getPreferencesAppliedWithoutReconnect()) {
                if (before.getPreferenceStore().contains(key)) {
                    after.getPreferenceStore().setValue(key, before.getPreferenceStore().getString(key));
                } else if (after.getPreferenceStore().contains(key)) {
                    after.getPreferenceStore().setToDefault(key);
                }
            }
            // The description is not used by the sessions either
            after.setDescription(before.getDescription());
            // Nor the restrictions: each command reads them when it runs (hasModifyPermission)
            after.setModifyPermissions(before.getModifyPermission());
            // Nor the color: the explorer, the servers list and the status lines read it when they paint (registry event)
            after.getConnectionConfiguration().setConnectionColor(before.getConnectionConfiguration().getConnectionColor());
            // Nor the Object Explorer view: the navigator reads it when it reads the tree, so the tree is read again instead
            navigatorChanged = !before.getOriginalNavigatorSettings().equals(after.getOriginalNavigatorSettings());
            after.setNavigatorSettings(before.getOriginalNavigatorSettings());
            otherChanged = !equalSettings(before, after);
        } finally {
            before.dispose();
            after.dispose();
        }
        if (lockedChange && !checkLockPassword(this, original)) {
            // The dialog stays open with the changes, as in SWT
            return;
        }
        if (changed) {
            if (driverChanged && newDriver instanceof DriverDescriptor descriptor) {
                original.setDriver(descriptor);
            }
            settingsPanel.saveSettings(original, false);
            applyName(original);
            if (!original.persistConfiguration()) {
                // persistConfiguration has shown the error
                return;
            }
        }
        rememberHistory();
        // Read before close: the reconnect the user accepts uses the password typed even when it is not saved
        DBPAuthInfo typedCredentials = settingsPanel.getUnsavedCredentials();
        close();
        if (!changed || !original.isConnected()) {
            return;
        }
        Runnable askReconnect = () -> {
            // A data source that cannot read its metadata again is reconnected by the model's refresh: then it is asked
            boolean refreshable = original.getDataSource() instanceof DBPRefreshableObject;
            if ((otherChanged || navigatorChanged && !refreshable) && original.isConnected()
                && DBWorkbench.getPlatformUI().confirmAction(ConnectionMessages.dialog_changed_title,
                NLS.bind(ConnectionMessages.dialog_changed_reconnect, original.getName()))) {
                // The reconnect reads the tree again with the new view
                ConnectionCommands.reconnect(original, typedCredentials);
            } else if (navigatorChanged && refreshable && original.isConnected()) {
                refreshExplorer(original);
            }
        };
        if (autoCommitChanged) {
            // User request 2026-11-07: the new commit mode also applies to the sessions that are open now
            AutoCommitApplier.apply(getOwner(), original, askReconnect);
        } else {
            askReconnect.run();
        }
    }

    /**
     * EditConnectionWizard.isOnlyUserCredentialChanged: the settings are the same apart from the user name and password.
     * Compared on copies, the given descriptors stay as they are.
     */
    private boolean equalSettingsWithoutLogin(@NotNull DataSourceDescriptor before, @NotNull DataSourceDescriptor after) {
        DataSourceDescriptor beforeCopy = registry.createDataSource(before);
        beforeCopy.setId(before.getId());
        DataSourceDescriptor afterCopy = registry.createDataSource(after);
        afterCopy.setId(after.getId());
        try {
            for (DataSourceDescriptor copy : new DataSourceDescriptor[] {beforeCopy, afterCopy}) {
                copy.getConnectionConfiguration().setUserName(null);
                copy.getConnectionConfiguration().setUserPassword(null);
            }
            return equalSettings(beforeCopy, afterCopy);
        } finally {
            beforeCopy.dispose();
            afterCopy.dispose();
        }
    }

    /**
     * {@code DataSourceDescriptor.equalSettings} plus the connection color, which {@code DBPConnectionConfiguration.equals}
     * leaves out: without it a change of the custom color alone (or turning it off) was taken for "nothing changed" and not
     * saved (app change 201).
     */
    private static boolean equalSettings(@NotNull DataSourceDescriptor before, @NotNull DataSourceDescriptor after) {
        return before.equalSettings(after) && CommonUtils.equalOrEmptyStrings(
            before.getConnectionConfiguration().getConnectionColor(), after.getConnectionConfiguration().getConnectionColor());
    }

    /**
     * The driver of such a connection is not changed: its sessions run on the driver. The user disconnects with the
     * existing command, which asks about open transactions and query windows.
     */
    private static boolean isConnectedOrConnecting(@NotNull DataSourceDescriptor dataSource) {
        return dataSource.isConnected() || dataSource.isConnecting();
    }

    /**
     * Reads a connected connection's tree again after its Object Explorer view changed, as Refresh (F5) on the connection
     * does ({@code DBNDataSource#refreshNode}): the navigator applies the view when it reads children, and the model's
     * caches that leave out system and utility objects are read again. The data source reads its metadata again
     * ({@link DBPRefreshableObject}); its sessions stay open. Object Explorer shows the result through the navigator's event.
     */
    private static void refreshExplorer(@NotNull DataSourceDescriptor dataSource) {
        DBNDatabaseNode node = DBWorkbench.getPlatform().getNavigatorModel().getNodeByObject(dataSource);
        if (node == null) {
            return;
        }
        new AbstractJob("Refresh " + dataSource.getName()) { //$NON-NLS-1$
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                try {
                    node.refreshNode(monitor, DBNEvent.FORCE_REFRESH);
                } catch (DBInterruptedException e) {
                    // Canceled
                } catch (DBException e) {
                    DBWorkbench.getPlatformUI().showError(CoreMessages.explorer_refresh, null, e);
                }
                return Status.OK_STATUS;
            }
        }.schedule();
    }

    /**
     * EditConnectionWizard.checkLockPassword: asks for the lock password of a locked connection (the {@code lockPassword}
     * of data-sources.json, written by other DBeaver-based products; Chromite only checks it). The saved value is the
     * lower-case hex MD5 of the UTF-8 password, so the same format is computed here. The connection menu's read-only
     * switch asks it too ({@link ConnectionCommands#toggleReadOnly}).
     *
     * @return {@code true} when the password matches
     */
    static boolean checkLockPassword(@Nullable Component parent, @NotNull DataSourceDescriptor locked) {
        JPasswordField passwordField = new JPasswordField(20);
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        panel.add(new JLabel(NLS.bind(ConnectionMessages.lock_prompt, locked.getName())), BorderLayout.NORTH);
        JPanel passwordRow = new JPanel(new BorderLayout(8, 0));
        passwordRow.add(new JLabel(ConnectionMessages.lock_password), BorderLayout.WEST);
        passwordRow.add(passwordField, BorderLayout.CENTER);
        panel.add(passwordRow, BorderLayout.CENTER);
        // The option pane focuses its OK button; the password is typed right away
        passwordField.addAncestorListener(new AncestorListener() {
            @Override
            public void ancestorAdded(AncestorEvent event) {
                SwingUtilities.invokeLater(passwordField::requestFocusInWindow);
            }

            @Override
            public void ancestorRemoved(AncestorEvent event) {
            }

            @Override
            public void ancestorMoved(AncestorEvent event) {
            }
        });
        int result = JOptionPane.showConfirmDialog(parent, panel, ConnectionMessages.lock_title, JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.PLAIN_MESSAGE);
        char[] password = passwordField.getPassword();
        try {
            if (result != JOptionPane.OK_OPTION || password.length == 0) {
                return false;
            }
            byte[] hash = MessageDigest.getInstance("MD5").digest(new String(password).getBytes(StandardCharsets.UTF_8)); //$NON-NLS-1$
            if (CommonUtils.toHexString(hash).toLowerCase(Locale.ENGLISH).equals(locked.getLockPasswordHash())) {
                return true;
            }
            JOptionPane.showMessageDialog(parent, ConnectionMessages.lock_wrong_password, ConnectionMessages.lock_title, JOptionPane.ERROR_MESSAGE);
            return false;
        } catch (NoSuchAlgorithmException e) {
            // Java SE requires MD5, so this is not expected
            DBWorkbench.getPlatformUI().showError(ConnectionMessages.lock_title, ConnectionMessages.lock_check_error, e);
            return false;
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private void rememberHistory() {
        if (settingsPanel == null) {
            return;
        }
        DBPDriver driver = settingsPanel.getDriver();
        ConnectionHistory.addRecentDriver(driver);
        String server = settingsPanel.getServerHistoryEntry();
        if (server != null) {
            ConnectionHistory.addServer(driver, server);
        }
    }

    private void close() {
        if (working != null && !registered) {
            working.dispose();
            working = null;
        }
        dispose();
    }

    /**
     * The typed name, or a generated one; made unique among the other connections of the project.
     */
    private void applyName(@NotNull DataSourceDescriptor target) {
        String name = settingsPanel == null ? "" : settingsPanel.getConnectionName();
        if (original != null && name.equals(original.getName())) {
            target.setName(name);
            return;
        }
        if (name.isEmpty()) {
            name = generateName(target);
        }
        DBPDataSourceContainer existing = registry.findDataSourceByName(name);
        if (existing != null && existing != original) {
            name = DataSourceUtils.generateUniqueDataSourceName(registry, name, 1);
        }
        target.setName(name);
    }

    /**
     * The legacy connection name of ConnectionNameResolver (the default name pattern {@code ${host_or_database}}):
     * the last non-numeric part of the database name (a file name for file databases), else the host, the server
     * or the driver name.
     */
    @NotNull
    private static String generateName(@NotNull DataSourceDescriptor dataSource) {
        DBPConnectionConfiguration configuration = dataSource.getConnectionConfiguration();
        String name = configuration.getDatabaseName();
        if (CommonUtils.isEmpty(name) || name.isBlank()) {
            name = configuration.getHostName();
        }
        if (CommonUtils.isEmpty(name)) {
            name = configuration.getServerName();
        }
        if (CommonUtils.isEmpty(name)) {
            name = dataSource.getDriver().getName();
        }
        if (CommonUtils.isEmpty(name)) {
            // A saved connection name, not UI text: the same in every language
            name = "New Connection"; //$NON-NLS-1$
        }
        StringTokenizer tokenizer = new StringTokenizer(name, "/\\"); //$NON-NLS-1$
        while (tokenizer.hasMoreTokens()) {
            String part = tokenizer.nextToken();
            if (!part.matches("[0-9]+")) { //$NON-NLS-1$
                name = part;
            }
        }
        return CommonUtils.trim(GeneralUtils.truncateText(name, 50));
    }
}
