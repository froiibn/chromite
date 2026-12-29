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
import org.jkiss.code.NotNull;

import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Files dropped on the main window or a query window's own window open as File &gt; Open opens them
 * ({@link MainFrame#openFiles}): a database file as its connection, any other file as a script.
 *
 * 설계: Swing의 끌어 놓기는 커서 아래에서 가장 안쪽의, 놓기 대상이 있는 컴포넌트가 받고 부모로 넘기지 않는다. 그래서 메인 창 자체
 * ({@link JFrame#setTransferHandler})는 자기 처리기가 없는 곳(도구 막대, 문서 탭 줄, 시작 화면, 상태 표시줄)의 놓기를 받고, 넓은 자리를 차지하며
 * 자기 처리기를 가진 SQL 편집 영역, Object Explorer 트리, 쿼리 디자이너의 캔버스는 그 처리기에서 {@link #acceptsFiles}·{@link #importFiles}로 같은 길에 넘긴다.
 * 결과 표, Query Library(자기 파일 놓기가 있음), Registered Servers 트리는 넘기지 않는다.
 * 파일은 결과가 보이고 쓸 수 있는 곳에서만 받는다({@link #acceptsFiles}): 놓은 자리의 창이 메인 창이나 따로 띄운 쿼리 창
 * ({@link QueryWindowFrame})일 때다. 대화상자 안의 SQL 편집 영역(스크립트 미리 보기, 필터 등)에 놓으면 받지 않는다: 열리는 창이 대화상자 뒤의
 * 메인 창에 생기고, 데이터베이스 파일이면 드라이버 다운로드 질문이 거기서 뜬다. 앱의 모달 대화상자가 떠 있는 동안에도 받지 않는다: AWT의 Java 쪽
 * 놓기 경로(SunDropTargetContextPeer)에는 모달로 막힌 창을 거르는 곳이 없어 막힌 메인 창에도 놓기가 올 수 있고, 그러면 창과 대화상자가 모달
 * 대화상자 뒤에 생긴다.
 * 놓기 동작은 늘 복사다: 탐색기가 이동으로 끌어도 원본 파일을 지우지 않게.
 * 파일은 놓기가 끝난 뒤 연다: 여는 동안 대화상자(드라이버 다운로드 질문, 오류)가 떠도 끄는 쪽 프로그램을 붙잡지 않게.
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 375, P37, docs/chromite/swing-frontend.md "데이터베이스 파일 열기")
 */
final class FileDropHandler extends TransferHandler {

    private static final Log log = Log.getLog(FileDropHandler.class);

    /**
     * A drop of files (not a paste, not a drag of text or tree nodes), whether or not it is taken.
     */
    static boolean isFileDrop(@NotNull TransferSupport support) {
        return support.isDrop() && support.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
    }

    /**
     * A drop of files that may be copied, on a component of the main window or of a query window's own window, while no modal
     * dialog of the app is showing; sets the drop action to copy.
     */
    static boolean acceptsFiles(@NotNull TransferSupport support) {
        if (!isFileDrop(support) || (support.getSourceDropActions() & COPY) == 0) {
            return false;
        }
        Component component = support.getComponent();
        Window window = component instanceof Window own ? own : SwingUtilities.getWindowAncestor(component);
        if (!(window instanceof MainFrame) && !(window instanceof QueryWindowFrame)) {
            return false;
        }
        for (Window other : Window.getWindows()) {
            if (other instanceof Dialog dialog && dialog.isModal() && dialog.isShowing()) {
                return false;
            }
        }
        support.setDropAction(COPY);
        return true;
    }

    /**
     * Opens the dropped files in the main window, in their order, after the drop.
     *
     * @return false when the drop is not taken ({@link #acceptsFiles}) or the files could not be read
     */
    static boolean importFiles(@NotNull TransferSupport support) {
        if (!acceptsFiles(support)) {
            return false;
        }
        List<Path> files = new ArrayList<>();
        try {
            for (Object file : (List<?>) support.getTransferable().getTransferData(DataFlavor.javaFileListFlavor)) {
                if (file instanceof File dropped) {
                    files.add(dropped.toPath());
                }
            }
        } catch (UnsupportedFlavorException | IOException e) {
            log.debug("Can't read the dropped files", e);
            return false;
        }
        for (Frame frame : Frame.getFrames()) {
            if (frame instanceof MainFrame mainFrame && mainFrame.isDisplayable()) {
                SwingUtilities.invokeLater(() -> mainFrame.openFiles(files));
                return !files.isEmpty();
            }
        }
        return false;
    }

    @Override
    public boolean canImport(TransferSupport support) {
        return acceptsFiles(support);
    }

    @Override
    public boolean importData(TransferSupport support) {
        return importFiles(support);
    }
}
