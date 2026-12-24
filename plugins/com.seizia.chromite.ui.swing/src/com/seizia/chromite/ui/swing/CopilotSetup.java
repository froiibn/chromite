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
import com.seizia.chromite.model.ai.engine.copilot.CopilotAccountAuthenticator;
import com.seizia.chromite.model.ai.engine.copilot.CopilotRuntimeInstaller;
import com.seizia.chromite.model.ai.engine.copilot.CopilotRuntimePackage;
import com.seizia.chromite.model.ai.engine.openai.AIAccountAuthenticator;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.ui.swing.internal.AiMessages;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import javax.swing.*;
import java.awt.*;
import java.util.concurrent.CompletableFuture;

/**
 * What GitHub Copilot needs before the first request: the download of its runtime and the GitHub sign-in.
 *
 * 설계:
 * <ul>
 *     <li>실행 파일은 처음 쓸 때(대화의 보내기, 설정의 테스트) 크기와 출처, 라이선스를 보이고 한 번 묻는다. 묻지 않고 받는 길은 없다.
 *     취소하면 아무것도 보내지 않고 입력한 글도 그대로 둔다.</li>
 *     <li>진행과 취소는 앱의 다른 긴 작업과 같은 {@link ProgressDialog}다.</li>
 *     <li>로그인 창은 코드를 보이고 브라우저를 연 뒤 GitHub의 답을 기다린다. 받은 토큰은 토큰 칸에 들어갈 뿐이고, 저장은 설정 화면의 저장이
 *     한다. 그래서 직접 넣은 토큰과 저장·취소·제거가 같다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-25 최초 작성 (작업 36, docs/chromite/copilot-provider.md "화면")
 */
final class CopilotSetup {

    private CopilotSetup() {
    }

    /**
     * Makes sure the runtime is installed: asks and downloads it if it is not. Called on the EDT.
     *
     * @return false when it is not installed (declined, canceled or failed; a failure was shown)
     */
    static boolean ensureRuntime(@NotNull Component parent) {
        CopilotRuntimeInstaller installer = CopilotRuntimeInstaller.getInstance();
        if (installer == null) {
            JOptionPane.showMessageDialog(parent, AiMessages.ai_copilot_unsupported, AiMessages.ai_copilot_title, JOptionPane.INFORMATION_MESSAGE);
            return false;
        }
        if (installer.getExecutable() != null) {
            return true;
        }
        if (!confirmDownload(parent, installer.getPackage())) {
            return false;
        }
        try {
            ProgressDialog.runTask(AiMessages.ai_copilot_title, monitor -> {
                installer.install(monitor);
                return null;
            });
            return true;
        } catch (DBInterruptedException e) {
            return false;
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(AiMessages.ai_copilot_title, null, e);
            return false;
        }
    }

    private static boolean confirmDownload(@NotNull Component parent, @NotNull CopilotRuntimePackage runtime) {
        JButton license = new JButton(AiMessages.ai_copilot_license);
        license.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_BORDERLESS);
        license.putClientProperty(FlatClientProperties.STYLE, "foreground: $Component.linkColor; margin: 2,0,2,0"); //$NON-NLS-1$
        license.addActionListener(e -> DBWorkbench.getPlatformUI().executeShellProgram(CopilotRuntimePackage.LICENSE_URL));
        JPanel licenseRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        licenseRow.add(license);

        JPanel message = new JPanel(new BorderLayout(0, 6));
        message.add(SwingPlatformUI.createMessageComponent(
            NLS.bind(AiMessages.ai_copilot_download_question, runtime.sizeInMegabytes(), CopilotRuntimePackage.SOURCE)), BorderLayout.CENTER);
        message.add(licenseRow, BorderLayout.SOUTH);
        Object[] options = {AiMessages.ai_copilot_download, CoreMessages.common_cancel};
        return JOptionPane.showOptionDialog(
            parent,
            message,
            AiMessages.ai_copilot_title,
            JOptionPane.DEFAULT_OPTION,
            JOptionPane.QUESTION_MESSAGE,
            null,
            options,
            options[0]) == 0;
    }

    /**
     * Signs in to GitHub with a code the user enters in the browser. Called on the EDT.
     *
     * @return the token, or null when canceled or failed (a failure was shown)
     */
    @Nullable
    static String signIn(@NotNull Component parent) {
        AIAccountAuthenticator authenticator = new CopilotAccountAuthenticator();
        AIAccountAuthenticator.DeviceAuthorization authorization;
        try {
            authorization = ProgressDialog.runTask(AiMessages.ai_copilot_sign_in, monitor -> authenticator.startDeviceAuthorization());
        } catch (DBInterruptedException e) {
            return null;
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(AiMessages.ai_copilot_sign_in, null, e);
            return null;
        }

        JTextField codeField = new JTextField(authorization.userCode());
        codeField.setEditable(false);
        codeField.setHorizontalAlignment(SwingConstants.CENTER);
        codeField.putClientProperty(FlatClientProperties.STYLE_CLASS, "h1"); //$NON-NLS-1$
        JButton openButton = new JButton(AiMessages.ai_copilot_open_github);
        openButton.addActionListener(e -> DBWorkbench.getPlatformUI().executeShellProgram(authorization.verificationUri().toString()));
        JButton cancelButton = new JButton(CoreMessages.common_cancel);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(openButton);
        buttons.add(cancelButton);
        JPanel waiting = new JPanel(new BorderLayout(10, 0));
        waiting.add(SpinnerIcon.createLabel(), BorderLayout.WEST);
        waiting.add(new JLabel(AiMessages.ai_copilot_enter_code), BorderLayout.CENTER);
        JPanel content = new JPanel(new BorderLayout(0, 14));
        content.setBorder(BorderFactory.createEmptyBorder(14, 14, 14, 14));
        content.add(waiting, BorderLayout.NORTH);
        content.add(codeField, BorderLayout.CENTER);
        content.add(buttons, BorderLayout.SOUTH);

        JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(parent), AiMessages.ai_copilot_sign_in, Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setIconImages(ChromiteIcons.getWindowIcons());
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setContentPane(content);
        dialog.getRootPane().setDefaultButton(openButton);
        dialog.pack();
        dialog.setLocationRelativeTo(parent);
        cancelButton.addActionListener(e -> dialog.dispose());

        CompletableFuture<Void> cancellation = new CompletableFuture<>();
        String[] token = new String[1];
        DBException[] error = new DBException[1];
        new AbstractJob(AiMessages.ai_copilot_sign_in) {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                try {
                    String accessToken = authenticator.completeDeviceAuthorization(authorization, cancellation).accessToken();
                    SwingUtilities.invokeLater(() -> {
                        token[0] = accessToken;
                        dialog.dispose();
                    });
                } catch (DBException e) {
                    SwingUtilities.invokeLater(() -> {
                        error[0] = e;
                        dialog.dispose();
                    });
                }
                return Status.OK_STATUS;
            }
        }.schedule();
        // Returns when the token came, the sign-in failed or the user closed the window
        dialog.setVisible(true);
        if (token[0] == null && error[0] == null) {
            cancellation.cancel(false);
        } else if (error[0] != null) {
            DBWorkbench.getPlatformUI().showError(AiMessages.ai_copilot_sign_in, null, error[0]);
        }
        return token[0];
    }
}
