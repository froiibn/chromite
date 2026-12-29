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

import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import com.seizia.chromite.utils.WholeFileWriter;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 차트 그림을 PNG 파일로 저장하고 클립보드에 복사한다. 결과 표의 차트 보기({@link ResultSetChartView})와 서버 대시보드
 * ({@link DashboardPanel})가 같이 쓴다.
 *
 * 설계: 그림은 차트마다 다르게 그리므로(각 차트의 {@code createImage}) 여기서는 그린 그림을 받기만 한다. 저장 대화상자, 확장자 붙이기,
 * 덮어쓰기 확인, 마지막 폴더 기억은 두 차트에 같아야 해서 한곳에 둔다(마지막 폴더도 두 차트가 같이 쓴다).
 * 복사는 받는 클립보드에 그림 하나({@link DataFlavor#imageFlavor})를 넣는다. 클립보드를 인자로 받는 것은 부르는 쪽이 시스템
 * 클립보드를 고르게 하기 위해서다.
 * EDT에서만 쓴다.
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성: 결과 차트의 PNG 저장을 옮겨 대시보드 차트와 같이 쓰고, 그림 복사를 더함 (앱 변경 364, docs/chromite/swing-dashboard.md)
 * - 2026-12-29 저장이 실패해도 있던 그림이 남음, 다이어그램도 {@link #writePng}를 씀 (작업 1267, docs/chromite/settings-files.md "내보낸 파일")
 */
final class ChartImages {

    private static Path lastDirectory;

    private ChartImages() {
    }

    /**
     * Pixels per component unit of the screen the component is on, so that an image is as sharp as the chart on screen.
     */
    static double getScreenScale(@NotNull Component component) {
        GraphicsConfiguration configuration = component.getGraphicsConfiguration();
        return configuration != null ? Math.max(1, configuration.getDefaultTransform().getScaleX()) : 1;
    }

    /**
     * Writes the image. A write that fails leaves an existing file as it was.
     */
    static void writePng(@NotNull BufferedImage image, @NotNull Path file) throws IOException {
        ByteArrayOutputStream content = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", content)) { //$NON-NLS-1$
            throw new IOException("No PNG writer");
        }
        WholeFileWriter.write(file, content.toByteArray());
    }

    /**
     * Asks for a file (".png" is added when missing, an existing file is replaced only after a question) and writes the image.
     */
    static void savePng(@NotNull Component parent, @NotNull BufferedImage image, @NotNull String fileName) {
        String title = EditorMessages.editor_chart_save_png_title;
        JFileChooser chooser = new JFileChooser(lastDirectory != null ? lastDirectory.toFile() : null);
        chooser.setDialogTitle(title);
        FileNameExtensionFilter filter = new FileNameExtensionFilter(EditorMessages.editor_chart_png_filter, "png"); //$NON-NLS-1$
        chooser.setFileFilter(filter);
        chooser.setSelectedFile(new File(fileName));
        if (chooser.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path file = chooser.getSelectedFile().toPath();
        if (!file.getFileName().toString().toLowerCase().endsWith(".png")) { //$NON-NLS-1$
            file = file.resolveSibling(file.getFileName() + ".png"); //$NON-NLS-1$
        }
        if (Files.exists(file) && !SwingPlatformUI.confirmChange(parent, NLS.bind(EditorMessages.editor_export_replace_confirm, file.getFileName()),
            title, CoreMessages.common_replace, JOptionPane.WARNING_MESSAGE)) {
            return;
        }
        lastDirectory = file.toAbsolutePath().getParent();
        try {
            writePng(image, file);
        } catch (IOException e) {
            JOptionPane.showMessageDialog(parent, NLS.bind(EditorMessages.editor_export_error_writing, file.getFileName()) + "\n" + ErrorText.describe(e), //$NON-NLS-1$
                title, JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * Puts the image on the clipboard.
     */
    static void copy(@NotNull Clipboard clipboard, @NotNull BufferedImage image) {
        ImageSelection selection = new ImageSelection(image);
        clipboard.setContents(selection, null);
    }

    private record ImageSelection(@NotNull Image image) implements Transferable {
        @Override
        public DataFlavor[] getTransferDataFlavors() {
            return new DataFlavor[] {DataFlavor.imageFlavor};
        }

        @Override
        public boolean isDataFlavorSupported(DataFlavor flavor) {
            return DataFlavor.imageFlavor.equals(flavor);
        }

        @NotNull
        @Override
        public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException {
            if (!isDataFlavorSupported(flavor)) {
                throw new UnsupportedFlavorException(flavor);
            }
            return image;
        }
    }
}
