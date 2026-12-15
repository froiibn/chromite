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
import com.seizia.chromite.ui.swing.internal.ConnectionMessages;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DatabaseURL;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.registry.driver.DriverUtils;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * JDBC URL로 새 연결(SWT {@code NewConnectionFromUrlDialog}, 명령 {@code new.connection.from.url}): URL을 붙여 넣으면 URL 형식이 맞는
 * 드라이버를 보이고, 고른 드라이버의 URL 형식으로 읽은 주소(호스트, 포트, 서버, DB 또는 파일, 사용자, 비밀번호)를 돌려준다.
 *
 * 설계: Connect 대화상자의 새 연결에서 "URL에서"로 연다({@link ConnectionDialog}). 찾기는 SWT와 같이 모델의 URL 형식만 쓴다.
 * DB마다 URL을 읽는 코드를 두지 않기 위해서다.
 * <ul>
 *     <li>맞는 드라이버: 드라이버의 예시 URL({@code sampleURL})을 {@link DatabaseURL#getUrlPattern}으로 읽은 형식이 URL 앞부분을 읽으면 맞다
 *     (뒤에 붙은 매개변수는 읽지 않고 버린다). 맞지 않으면 모델의 범용 형식({@link DatabaseURL.Generic#getUrlPattern}:
 *     {@code jdbc:<종류>://[사용자:비밀번호@]호스트[:포트][/DB]})이 읽은 종류가 드라이버 ID에 들어 있거나(SWT와 같음) 드라이버 예시 URL이
 *     {@code jdbc:<종류>://}로 시작하면 맞다. 고를 수 있는 드라이버는 Database type 콤보와 같다({@link DriverSelectionPanel#getConnectableDrivers}).</li>
 *     <li>순서: 드라이버 자신의 형식으로 맞은 것, 제품에 들어 있는 드라이버, 모델의 추천 점수 순. 첫 줄을 미리 고른다. 여럿이면 사용자가 고른다.</li>
 *     <li>맞는 드라이버가 없으면 그렇다고 한 줄로 보이고 OK를 끈다. 드라이버의 URL 형식에 없는 형태(예: Oracle의 SID 형식
 *     {@code @host:port:SID}, {@code @//host} 형식)는 맞지 않는다.</li>
 *     <li>비밀번호: URL 안의 비밀번호는 돌려주는 설정에만 담고, 로그·도구 설명·제목에 쓰지 않는다. 대화상자는 그 값을 양식의 Password 칸에만
 *     넣고, 저장 여부는 양식의 Remember password가 정한다. URL 자체는 어디에도 저장하지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성(앱 변경 399, docs/chromite/swing-frontend.md "JDBC URL로 새 연결")
 */
final class ConnectionUrlDialog extends JDialog {

    private static final Log log = Log.getLog(ConnectionUrlDialog.class);

    /**
     * Typing pause before the drivers are matched again (SWT: 300 ms).
     */
    private static final int MATCH_DELAY = 300;
    private static final String GENERIC_DRIVER_PARAM = "driver"; //$NON-NLS-1$
    private static final String JDBC_PREFIX = "jdbc:"; //$NON-NLS-1$

    /**
     * The chosen driver and the address read from the URL with the driver's URL template.
     */
    record Result(@NotNull DBPDriver driver, @NotNull DBPConnectionConfiguration configuration) {
    }

    private record Match(@NotNull DBPDriver driver, @NotNull DatabaseURL.Pattern pattern, boolean ownTemplate) {
    }

    private final JTextField urlField = new JTextField(48);
    private final DefaultListModel<DBPDriver> driverModel = new DefaultListModel<>();
    private final JList<DBPDriver> driverList = new JList<>(driverModel);
    private final JLabel problemLabel = new JLabel(" ");
    private final JButton okButton = new JButton(ConnectionMessages.common_ok);
    private final Map<DBPDriver, DatabaseURL.Pattern> patterns = new HashMap<>();
    private final Timer matchTimer = new Timer(MATCH_DELAY, e -> matchDrivers());
    @Nullable
    private Result result;

    private ConnectionUrlDialog(@Nullable Window owner) {
        super(owner, ConnectionMessages.url_dialog_title, ModalityType.APPLICATION_MODAL);
        setIconImages(ChromiteIcons.getWindowIcons());
        matchTimer.setRepeats(false);
        // A sample of the form, not a value: the same in every language
        urlField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "jdbc:postgresql://localhost:5432/postgres"); //$NON-NLS-1$
        urlField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                matchTimer.restart();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                matchTimer.restart();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                matchTimer.restart();
            }
        });
        driverList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        driverList.setCellRenderer(new DriverSelectionPanel.DriverRenderer());
        driverList.setVisibleRowCount(8);
        driverList.addListSelectionListener(e -> updateButtons());
        driverList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    choose();
                }
            }
        });
        problemLabel.setForeground(ConnectionDialog.getThemeColor("Chromite.status.error", "Component.error.focusedBorderColor", Color.RED)); //$NON-NLS-1$ //$NON-NLS-2$

        JPanel form = new JPanel(new BorderLayout(0, 6));
        JPanel urlRow = new JPanel(new BorderLayout(0, 4));
        urlRow.add(new JLabel(ConnectionMessages.url_dialog_url), BorderLayout.NORTH);
        urlRow.add(urlField, BorderLayout.CENTER);
        form.add(urlRow, BorderLayout.NORTH);
        JPanel driverRow = new JPanel(new BorderLayout(0, 4));
        driverRow.add(new JLabel(ConnectionMessages.url_dialog_drivers), BorderLayout.NORTH);
        driverRow.add(new JScrollPane(driverList), BorderLayout.CENTER);
        driverRow.add(problemLabel, BorderLayout.SOUTH);
        form.add(driverRow, BorderLayout.CENTER);

        JButton cancelButton = new JButton(ConnectionMessages.common_cancel);
        okButton.addActionListener(e -> choose());
        cancelButton.addActionListener(e -> dispose());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(okButton);
        buttons.add(cancelButton);

        JPanel content = new JPanel(new BorderLayout(0, 12));
        // Dialog insets of docs/chromite/design-spec.md "11. 대화상자" (10, 12)
        content.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        content.add(form, BorderLayout.CENTER);
        content.add(buttons, BorderLayout.SOUTH);
        setContentPane(content);
        getRootPane().setDefaultButton(okButton);
        getRootPane().registerKeyboardAction(e -> dispose(),
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                matchTimer.stop();
            }
        });
        updateButtons();
        pack();
        setLocationRelativeTo(owner);
    }

    /**
     * Asks for a JDBC URL and the driver it is for. Blocks until the dialog is closed.
     *
     * @return the driver and the address read from the URL, or null if canceled
     */
    @Nullable
    static Result open(@Nullable Window owner) {
        ConnectionUrlDialog dialog = new ConnectionUrlDialog(owner);
        dialog.setVisible(true);
        return dialog.result;
    }

    private void matchDrivers() {
        DBPDriver selected = driverList.getSelectedValue();
        List<Match> matches = findDrivers(urlField.getText().trim());
        patterns.clear();
        driverModel.clear();
        for (Match match : matches) {
            patterns.put(match.driver(), match.pattern());
            driverModel.addElement(match.driver());
        }
        int index = selected == null ? -1 : driverModel.indexOf(selected);
        driverList.setSelectedIndex(index >= 0 ? index : driverModel.isEmpty() ? -1 : 0);
        updateButtons();
    }

    private void updateButtons() {
        boolean noDriver = driverModel.isEmpty() && !urlField.getText().isBlank();
        problemLabel.setText(noDriver ? ConnectionMessages.url_dialog_no_driver : " "); //$NON-NLS-1$
        okButton.setEnabled(driverList.getSelectedValue() != null);
    }

    private void choose() {
        matchTimer.stop();
        DBPDriver driver = driverList.getSelectedValue();
        DatabaseURL.Pattern pattern = driver == null ? null : patterns.get(driver);
        if (pattern == null) {
            return;
        }
        DBPConnectionConfiguration configuration = DatabaseURL.extractConfigurationFromUrl(pattern, urlField.getText().trim());
        if (configuration == null) {
            // The URL changed after the list was made: match again
            matchDrivers();
            return;
        }
        result = new Result(driver, configuration);
        dispose();
    }

    /**
     * The drivers whose URL template reads the URL (see the class comment for the rules and the order).
     */
    @NotNull
    private static List<Match> findDrivers(@NotNull String url) {
        List<Match> matches = new ArrayList<>();
        if (url.isEmpty()) {
            return matches;
        }
        DatabaseURL.Pattern genericPattern = DatabaseURL.Generic.getUrlPattern();
        Map<String, String> genericParams = genericPattern.tryRecognize(url);
        String genericDriver = genericParams == null ? null : genericParams.get(GENERIC_DRIVER_PARAM);
        List<DBPDriver> drivers = DriverSelectionPanel.getConnectableDrivers();
        for (DBPDriver driver : drivers) {
            String sampleURL = driver.getSampleURL();
            if (CommonUtils.isEmpty(sampleURL)) {
                continue;
            }
            try {
                DatabaseURL.Pattern pattern = DatabaseURL.getUrlPattern(sampleURL);
                if (pattern.tryRecognize(url) != null) {
                    matches.add(new Match(driver, pattern, true));
                    continue;
                }
            } catch (DBException e) {
                // The driver's own template, never the pasted URL
                log.debug("Can't parse the sample URL of " + driver.getName() + " (" + sampleURL + ")", e); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            }
            if (!CommonUtils.isEmpty(genericDriver) && (driver.getId().contains(genericDriver)
                || sampleURL.startsWith(JDBC_PREFIX + genericDriver + "://"))) { //$NON-NLS-1$
                matches.add(new Match(driver, genericPattern, false));
            }
        }
        Set<DBPDriver> bundled = Set.copyOf(DriverUtils.getBundledDrivers(drivers));
        matches.sort(Comparator.comparing((Match match) -> !match.ownTemplate())
            .thenComparing(match -> !bundled.contains(match.driver()))
            .thenComparing(match -> -match.driver().getPromotedScore())
            .thenComparing(match -> match.driver().getName(), String.CASE_INSENSITIVE_ORDER));
        return matches;
    }
}
