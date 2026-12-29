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
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.data.office.export.DataExporterXLSX;
import com.seizia.chromite.model.DBPNamedObject;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDContentStorage;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.tools.transfer.DTUtils;
import com.seizia.chromite.tools.transfer.stream.ExportFile;
import com.seizia.chromite.tools.transfer.stream.IStreamDataExporterSite;
import com.seizia.chromite.utils.GeneralUtils;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.io.BufferedOutputStream;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 결과 표 하나의 CSV·XLSX 내보내기(복사는 {@link ResultSetCopyFormats#copySelection}).
 *
 * 설계:
 * <ul>
 *     <li>결과 표가 이미 읽어 둔 행을 내보낸다. 쿼리를 다시 실행하지 않으므로 최대 행 수에서 멈춘 결과는 그만큼만 나가고,
 *     대화상자에 그 사실을 적는다.</li>
 *     <li>값은 표에 보이는 표시 문자열이다. 결과 표는 C단계 설계대로 작업 스레드에서 값을 표시 문자열로 바꾸고 원래 값을 놓아 주므로
 *     ({@link ResultSetGridReceiver}), 원래 값과 열 바인딩, 열린 세션(LOB 읽기)이 필요한 data.transfer의 {@code DataExporterCSV}는
 *     이 데이터로 쓸 수 없다. 그래서 CSV는 RFC 4180 규칙(구분자·큰따옴표·줄바꿈이 있는 값만 큰따옴표로 감싸고 큰따옴표는 두 번,
 *     줄 끝 CRLF)으로 여기서 쓴다. NULL은 빈 칸이다({@code DataExporterCSV}의 기본 NULL 문자열과 같음).</li>
 *     <li>수식 이스케이프: {@code DataExporterCSV}의 기본 동작처럼 {@code = + - @}, 탭, 줄바꿈으로 시작하는 글자 값 앞에 {@code '}를 붙여
 *     스프레드시트가 수식으로 실행하지 않게 한다(CSV injection). 숫자 열은 건드리지 않는다. 대화상자에서 끌 수 있다.</li>
 *     <li>파일 쓰기는 진행 대화상자({@link ProgressDialog}, 취소 가능)의 작업 스레드에서 한다. {@link ExportFile}로 쓰므로 취소하거나 실패하면
 *     고른 이름의 파일은 전과 같다(있던 파일이 남고, 없던 파일은 생기지 않음).</li>
 *     <li>XLSX는 모델의 내보내기 엔진 {@link DataExporterXLSX}({@code com.seizia.chromite.data.office}, Apache POI)로 쓴다(SWT Office 확장의 "Open in Excel"과 같은 기본 속성).
 *     숫자·불리언·날짜 칸은 결과 표가 표시 문자열과 함께 남긴 원래 값({@link ResultSetGrid.Data#values()})을 넘겨 숫자·불리언·날짜 셀이 되고,
 *     나머지 값은 표에 보이는 표시 문자열을 그대로 쓴다({@link GridXlsxExporter}). 그래서 세션·결과 집합 없이 쓸 수 있다(LOB 값이 엔진에 가지 않음).
 *     날짜 셀 형식, 큰 수, 시트의 모양은 엔진의 기본값을 따르므로 마법사가 쓴 파일과 같다. NULL은 빈 칸이다.</li>
 *     <li>Excel에서 열기({@link #openXlsx}, SWT Office 확장의 "Open in Excel"): 같은 XLSX 쓰기({@link #writeXlsx})로 플랫폼 임시 폴더
 *     ({@code DBPPlatform.getTempFolder}, 이름 {@value #OPEN_TEMP_FOLDER}, SWT와 같은 이름)의 새 파일에 쓰고 {@link Desktop#open}으로 .xlsx의 기본 앱에
 *     넘긴다. 내보내기처럼 표가 가져온 행 전부(편집 중인 값 포함)이고 열 머리글을 넣는다(엔진 기본값. 묻는 대화상자는 없다). 파일 이름은 시각을 넣어
 *     매번 새로 만든다: 엑셀은 이름이 같은 통합 문서 둘을 함께 열지 못한다. 앱이 파일을 열고 있는 동안 지울 수 없으므로 끝날 때 지운다:
 *     플랫폼 임시 폴더는 이 세션의 폴더라 Chromite를 닫을 때 지워지고, 그때 열려 있어 남은 폴더는 다음 세션이 임시 폴더를 처음 쓸 때 지워진다
 *     (파일에도 {@code deleteOnExit}).
 *     열기에 실패하면(.xlsx에 연결된 앱이 없음 등) 파일을 바로 지우고 오류 창에 운영체제의 이유를 보인다. 열기는 프로그램이 뜨는 동안 기다리지
 *     않도록 따로 스레드에서 부른다({@link ResultSetExternalEditor}와 같음).</li>
 *     <li>LOB 칸: 칸 글자가 값의 일부(앞부분·자리 표시)이면 DB 없이 얻을 수 있는 값 전체를 쓴다. 글은 {@link ResultSetCellContent#readFullText}(쓰는 동안 한 칸씩 읽음),
 *     이진 값은 짧아도 내보내기 마법사의 기본 형식인 {@code 0x…}다. 값의 앞부분에 {@code ...}이 붙은 글은 진짜 값처럼 보이고, 글자로 보이는 바이트는 되돌릴 수 없기 때문이다. XLSX는 엑셀 칸 하나에 드는 32,767자까지만
 *     넘기고({@link #getXlsxText}) 자르기와 그 알림은 엔진이 한다. DB만 가진 값은 칸 글자를 쓰고, 쓴 곳에서 센 수를 끝난 뒤 알린다({@link Losses}).</li>
 *     <li>쿼리 기록의 내보내기({@link QueryHistoryExport})도 같은 저장 대화상자와 쓰기를 쓴다. 파일을 고른 뒤 작업 스레드에서 행을 만들고({@link DataReader}),
 *     가져온 행 안내 대신 자기 안내를 준다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-06 E단계: 최초 작성 (docs/chromite/swing-frontend.md "구현 현황 — E단계")
 * - 2026-11-06 F단계: XLSX 내보내기 (docs/chromite/swing-frontend.md "구현 현황 — F단계")
 * - 2026-11-06 화면 문구를 EditorMessages로 옮김(OS 언어를 따름)
 * - 2026-11-08 파일 덮어쓰기 확인은 바꾸기 / 취소 단추(취소가 기본) (docs/chromite/swing-frontend.md "실행 확인의 기본 단추")
 * - 2026-11-13 가져온 행 안내를 HTML 라벨 대신 {@link WrappingNote}로, 멈춘 가져오기는 굵은 안내 한 문단과 나머지 문단으로 나눔:
 *   Swing 줄 바꿈이 한국어 낱말 가운데서 끊었다(앱 변경 #90, docs/chromite/swing-options.md "HTML 라벨 안내")
 * - 2026-11-22 CSV 내보내기가 이미 읽은 LOB의 전문을 씀(앱 변경 #160 후속, docs/chromite/swing-result-viewer.md "긴 LOB 칸")
 * - 2026-11-28 머리글 포함 복사의 글자 만들기를 지움: 복사와 함께 {@link ResultSetCopyFormats#copySelection}으로 옮김
 *   (앱 변경 #189, docs/chromite/swing-grid-editing.md "엑셀로 붙여넣는 복사")
 * - 2026-12-19 Excel에서 열기({@link #openXlsx}): 임시 파일로 쓰고 .xlsx의 기본 앱으로 엶 (앱 변경 447 P43,
 *   docs/chromite/swing-data-transfer.md "Excel에서 열기")
 * - 2026-12-27 쿼리 기록의 내보내기가 함께 씀({@link DataReader}) (작업 810, docs/chromite/swing-sql-editor-plus.md "기록 내보내기")
 * - 2026-12-27 덮어쓰기가 실패하거나 취소되어도 있던 파일이 남음({@link ExportFile}). 전에는 먼저 비우고 끝에 지웠다 (작업 892,
 *   docs/chromite/swing-data-transfer.md "실패한 내보내기는 다 된 것처럼 보이지 않음")
 * - 2026-12-27 XLSX의 날짜 형식을 따로 정하지 않고 엔진의 종류별 형식을 씀. 전에는 날짜에 00:00:00이, TIME에 1970-01-01이 붙었다
 *   (작업 896, docs/chromite/swing-data-transfer.md "읽기 좋은 Excel 파일")
 * - 2026-12-28 오류를 보이는 칸을 NULL로 쓰고 끝난 뒤 그 수를 알림. 오류 글이 값으로 파일에 쓰였다
 *   (작업 1026, docs/chromite/swing-saved-filters-virtual-columns.md "식의 결과")
 * - 2026-12-29 읽지 않은 LOB의 칸 수도 끝난 뒤 알림. {@code [XML]} 같은 화면의 글이 말없이 파일에 쓰였다
 *   (작업 1197, docs/chromite/swing-data-transfer.md "읽지 않은 값")
 * - 2026-12-29 XLSX도 LOB의 전문을 쓰고, 이진 값을 CSV와 XLSX에 {@code 0x…}로 씀. {@code abab...}이 값처럼 파일에 쓰였다.
 *   읽지 않은 값은 쓰면서 셈 (작업 1209, 같은 문서 "잘린 글")
 * - 2026-12-29 CSV에 표가 줄여 보이는 소수 초를 씀. 칸이 많을 때 창이 멈추지 않도록 파일을 쓰는 스레드에서 값마다 채움 (작업 1184,
 *   docs/chromite/exact-times.md "CSV와 XML")
 * - 2026-12-29 XLSX에 글로 쓰는 시각도 같게 함 (작업 1285, 같은 문서 "Excel")
 */
final class ResultSetExport {

    private static final Log log = Log.getLog(ResultSetExport.class);

    private static final String CSV_LINE_END = "\r\n"; //$NON-NLS-1$
    private static final int PROGRESS_STEP = 1000;
    // Width of the note beside the file chooser
    private static final int NOTE_WIDTH = 260;

    /**
     * Property ids of the XLSX processor ({@code com.seizia.chromite.data.office} plugin.xml, {@code DataExporterXLSX.PROP_*}).
     */
    private static final String XLSX_PROP_HEADER = "header"; //$NON-NLS-1$
    private static final String XLSX_HEADER_LABEL = "label"; //$NON-NLS-1$
    private static final String XLSX_HEADER_NONE = "none"; //$NON-NLS-1$

    private static final int XLSX_MAX_CELL_CHARACTERS = 32767;

    private static final String BINARY_PREFIX = "0x"; //$NON-NLS-1$

    private static final String RESULTS_NAME = "Results"; //$NON-NLS-1$

    /**
     * Folder of the workbooks opened in the spreadsheet application, under the platform's temporary folder.
     */
    private static final String OPEN_TEMP_FOLDER = "office-files"; //$NON-NLS-1$
    private static final String OPEN_FILE_PREFIX = "Results-"; //$NON-NLS-1$
    private static final DateTimeFormatter OPEN_FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"); //$NON-NLS-1$

    private static final String[] DELIMITER_LABELS = {EditorMessages.editor_export_delimiter_comma, EditorMessages.editor_export_delimiter_semicolon,
        EditorMessages.editor_export_delimiter_tab};
    private static final char[] DELIMITERS = {',', ';', '\t'};

    // Remembered for the session, like the file dialogs of the editor
    @Nullable
    private static Path lastDirectory;
    private static boolean lastIncludeHeaders = true;
    private static int lastDelimiter;
    private static boolean lastBom = true;
    private static boolean lastEscapeFormulas = true;
    private static boolean lastXlsxHeaders = true;

    /**
     * Makes the rows to export, after the file was chosen and in the job of the progress dialog.
     */
    interface DataReader {
        @NotNull
        ResultSetGrid.Data read(@NotNull DBRProgressMonitor monitor) throws DBException;
    }

    private ResultSetExport() {
    }

    /**
     * Asks for the file and options, then writes the fetched rows as CSV.
     *
     * @param contents the cells whose text is not their value ({@link ResultSetGrid#getExportContents}): they are
     *                 written whole when their value is available without the database
     * @param cellValues the values of the cells ({@link ResultSetGrid.Host#getCellValues})
     */
    static void exportCsv(
        @NotNull Component parent,
        @NotNull ResultSetGrid.Data data,
        @NotNull Map<Long, ResultSetCellContent> contents,
        @NotNull List<Object[]> cellValues
    ) {
        exportCsv(parent, RESULTS_NAME, createFetchedRowsNote(data), monitor -> data, contents, cellValues);
    }

    /**
     * Asks for the file and options, then writes the rows as CSV.
     *
     * @param name the file name offered, without the extension
     * @param note what the user should know about the rows, under the options
     * @param cellValues as above, empty if the texts of the rows are the values
     */
    static void exportCsv(
        @NotNull Component parent,
        @NotNull String name,
        @NotNull JComponent note,
        @NotNull DataReader reader,
        @NotNull Map<Long, ResultSetCellContent> contents,
        @NotNull List<Object[]> cellValues
    ) {
        JCheckBox headersCheck = new JCheckBox(EditorMessages.editor_export_include_headers, lastIncludeHeaders);
        JComboBox<String> delimiterCombo = new JComboBox<>(DELIMITER_LABELS);
        delimiterCombo.setSelectedIndex(lastDelimiter);
        JCheckBox bomCheck = new JCheckBox(EditorMessages.editor_export_bom, lastBom);
        JCheckBox formulaCheck = new JCheckBox(EditorMessages.editor_export_escape_formulas, lastEscapeFormulas);
        JPanel options = new JPanel(new GridBagLayout());
        options.setBorder(BorderFactory.createTitledBorder(EditorMessages.editor_export_csv_options));
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.gridx = 0;
        constraints.anchor = GridBagConstraints.WEST;
        constraints.insets = new Insets(2, 6, 2, 6);
        options.add(headersCheck, constraints);
        JPanel delimiterPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        delimiterPanel.add(new JLabel(EditorMessages.editor_export_delimiter));
        delimiterPanel.add(delimiterCombo);
        options.add(delimiterPanel, constraints);
        options.add(bomCheck, constraints);
        options.add(formulaCheck, constraints);
        options.add(note, constraints);

        Path file = chooseFile(parent, EditorMessages.editor_export_csv_title, options,
            new FileNameExtensionFilter(EditorMessages.editor_export_csv_filter, "csv"), name + ".csv", "csv"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        if (file == null) {
            return;
        }
        lastIncludeHeaders = headersCheck.isSelected();
        lastDelimiter = delimiterCombo.getSelectedIndex();
        lastBom = bomCheck.isSelected();
        lastEscapeFormulas = formulaCheck.isSelected();

        CsvOptions csvOptions = new CsvOptions(lastIncludeHeaders, DELIMITERS[lastDelimiter], lastBom, lastEscapeFormulas);
        Path target = file;
        try {
            reportLosses(EditorMessages.editor_export_csv_title, ProgressDialog.runTask(EditorMessages.editor_export_csv_title,
                monitor -> writeCsv(monitor, target, reader.read(monitor), csvOptions, contents, cellValues)));
        } catch (DBInterruptedException e) {
            // Canceled: the partial file was removed
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(EditorMessages.editor_export_csv_title, NLS.bind(EditorMessages.editor_export_cant_export, target), e);
        }
    }

    /**
     * Note under the export options: the grid's fetched rows are exported, the query is not run again.
     */
    @NotNull
    private static JComponent createFetchedRowsNote(@NotNull ResultSetGrid.Data data) {
        int rowCount = data.rows().size();
        String note = NLS.bind(rowCount == 1 ? EditorMessages.editor_export_note_one : EditorMessages.editor_export_note_many, rowCount);
        // Notes that wrap at spaces only (an HTML label broke Korean words), at most as wide as the HTML label was (200 CSS
        // px, which Swing's HTML draws 1.3 times as wide). The stopped fetch is said first in bold, as before.
        JPanel notes = new JPanel();
        notes.setLayout(new BoxLayout(notes, BoxLayout.Y_AXIS));
        notes.add(new WrappingNote(note, NOTE_WIDTH));
        if (data.truncated()) {
            JTextArea stopped = new WrappingNote(EditorMessages.editor_export_note_truncated, NOTE_WIDTH);
            stopped.putClientProperty(FlatClientProperties.STYLE, "font: bold"); //$NON-NLS-1$
            notes.add(stopped);
            notes.add(new WrappingNote(EditorMessages.editor_export_note_truncated_rest, NOTE_WIDTH));
        }
        // The options panel is laid out at its minimum size when the chooser gives it less than it asks for (as the HTML label,
        // whose minimum was its size): the notes keep their width and the height of their lines there
        notes.setMinimumSize(notes.getPreferredSize());
        return notes;
    }

    /**
     * One paragraph for the options panel, as wide as {@link #createFetchedRowsNote} and never narrower.
     */
    @NotNull
    static JComponent createNote(@NotNull String text) {
        WrappingNote note = new WrappingNote(text, NOTE_WIDTH);
        note.setMinimumSize(note.getPreferredSize());
        return note;
    }

    /**
     * Save dialog with the options as accessory; adds the extension when the name has none and confirms replacing
     * an existing file. Returns null when canceled. The folder is remembered for the session.
     */
    @Nullable
    private static Path chooseFile(
        @NotNull Component parent,
        @NotNull String title,
        @NotNull JComponent options,
        @NotNull FileNameExtensionFilter filter,
        @NotNull String defaultName,
        @NotNull String extension
    ) {
        JFileChooser chooser = new JFileChooser(lastDirectory != null ? lastDirectory.toFile() : null);
        chooser.setDialogTitle(title);
        chooser.setFileFilter(filter);
        chooser.setSelectedFile(new java.io.File(defaultName));
        chooser.setAccessory(options);
        if (chooser.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION) {
            return null;
        }
        Path file = chooser.getSelectedFile().toPath();
        if (!file.getFileName().toString().contains(".")) {
            file = file.resolveSibling(file.getFileName() + "." + extension);
        }
        if (Files.exists(file) && !SwingPlatformUI.confirmChange(parent, NLS.bind(EditorMessages.editor_export_replace_confirm, file.getFileName()),
            title, CoreMessages.common_replace, JOptionPane.WARNING_MESSAGE)) {
            return null;
        }
        lastDirectory = file.toAbsolutePath().getParent();
        return file;
    }

    /**
     * Asks for the file and options, then writes the fetched rows as an Excel workbook.
     *
     * @param contents as in {@link #exportCsv}
     * @param cellValues as in {@link #exportCsv}
     */
    static void exportXlsx(
        @NotNull Component parent,
        @NotNull ResultSetGrid.Data data,
        @NotNull Map<Long, ResultSetCellContent> contents,
        @NotNull List<Object[]> cellValues
    ) {
        exportXlsx(parent, RESULTS_NAME, createFetchedRowsNote(data), monitor -> data, contents, cellValues);
    }

    /**
     * Asks for the file and options, then writes the rows as an Excel workbook.
     *
     * @param name the file name offered, without the extension
     * @param note what the user should know about the rows, under the options
     * @param cellValues as in {@link #exportCsv}
     */
    static void exportXlsx(
        @NotNull Component parent,
        @NotNull String name,
        @NotNull JComponent note,
        @NotNull DataReader reader,
        @NotNull Map<Long, ResultSetCellContent> contents,
        @NotNull List<Object[]> cellValues
    ) {
        JCheckBox headersCheck = new JCheckBox(EditorMessages.editor_export_include_headers, lastXlsxHeaders);
        JPanel options = new JPanel(new GridBagLayout());
        options.setBorder(BorderFactory.createTitledBorder(EditorMessages.editor_export_excel_options));
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.gridx = 0;
        constraints.anchor = GridBagConstraints.WEST;
        constraints.insets = new Insets(2, 6, 2, 6);
        options.add(headersCheck, constraints);
        options.add(note, constraints);

        Path file = chooseFile(parent, EditorMessages.editor_export_xlsx_title, options,
            new FileNameExtensionFilter(EditorMessages.editor_export_xlsx_filter, "xlsx"), name + ".xlsx", "xlsx"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        if (file == null) {
            return;
        }
        lastXlsxHeaders = headersCheck.isSelected();
        boolean headers = lastXlsxHeaders;
        try {
            reportLosses(EditorMessages.editor_export_xlsx_title, ProgressDialog.runTask(EditorMessages.editor_export_xlsx_title,
                monitor -> writeXlsx(monitor, file, reader.read(monitor), headers, contents, cellValues)));
        } catch (DBInterruptedException e) {
            // Canceled: the partial file was removed
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(EditorMessages.editor_export_xlsx_title, NLS.bind(EditorMessages.editor_export_cant_export, file), e);
        }
    }

    private static void reportLosses(@NotNull String title, @NotNull Losses losses) {
        String text = Stream.of(DTUtils.describeErrorCells(losses.errorCells), DTUtils.describeUnreadCells(losses.unreadCells))
            .filter(Objects::nonNull)
            .collect(Collectors.joining(", ")); //$NON-NLS-1$
        if (!text.isEmpty()) {
            DBWorkbench.getPlatformUI().showWarningNotification(title, text);
        }
    }

    /**
     * Whether the platform opens files in their default application; the command is hidden otherwise.
     */
    static boolean canOpenXlsx() {
        return Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN);
    }

    /**
     * Writes the fetched rows as an Excel workbook to a new file of the platform's temporary folder and opens it in the
     * default application for .xlsx files.
     *
     * @param contents as in {@link #exportCsv}
     * @param cellValues as in {@link #exportCsv}
     */
    static void openXlsx(
        @NotNull ResultSetGrid.Data data,
        @NotNull Map<Long, ResultSetCellContent> contents,
        @NotNull List<Object[]> cellValues
    ) {
        Map.Entry<Path, Losses> written;
        try {
            written = ProgressDialog.runTask(EditorMessages.editor_grid_open_xlsx, monitor -> {
                Path created = createOpenFile(monitor);
                try {
                    return Map.entry(created, writeXlsx(monitor, created, data, true, contents, cellValues));
                } catch (DBException e) {
                    // The empty file that took the name
                    created.toFile().delete();
                    throw e;
                }
            });
        } catch (DBInterruptedException e) {
            // Canceled: the partial file was removed
            return;
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(EditorMessages.editor_grid_open_xlsx, null, e);
            return;
        }
        Path file = written.getKey();
        reportLosses(EditorMessages.editor_grid_open_xlsx, written.getValue());
        file.toFile().deleteOnExit();
        Thread thread = new Thread(() -> {
            try {
                Desktop.getDesktop().open(file.toFile());
            } catch (IOException | RuntimeException e) {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException ignored) {
                    // Removed with the temporary folder
                }
                SwingUtilities.invokeLater(() -> DBWorkbench.getPlatformUI().showError(EditorMessages.editor_grid_open_xlsx,
                    NLS.bind(EditorMessages.editor_export_cant_open_xlsx, file.getFileName()), e));
            }
        }, "Open results in the spreadsheet application"); //$NON-NLS-1$
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * A new empty file for {@link #openXlsx}, named by the time (with a counter when that name is taken).
     */
    @NotNull
    private static Path createOpenFile(@NotNull DBRProgressMonitor monitor) throws DBException {
        Path folder = null;
        try {
            folder = DBWorkbench.getPlatform().getTempFolder(monitor, OPEN_TEMP_FOLDER);
            String name = OPEN_FILE_PREFIX + LocalDateTime.now().format(OPEN_FILE_TIME);
            for (int i = 1; ; i++) {
                try {
                    return Files.createFile(folder.resolve(i == 1 ? name + ".xlsx" : name + "-" + i + ".xlsx")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                } catch (FileAlreadyExistsException e) {
                    // Opened twice in the same second: the next number
                }
            }
        } catch (IOException e) {
            throw new DBException(NLS.bind(EditorMessages.editor_export_error_writing, folder != null ? folder : OPEN_TEMP_FOLDER), e);
        }
    }

    @NotNull
    private static Losses writeXlsx(
        @NotNull DBRProgressMonitor monitor,
        @NotNull Path file,
        @NotNull ResultSetGrid.Data data,
        boolean headers,
        @NotNull Map<Long, ResultSetCellContent> contents,
        @NotNull List<Object[]> cellValues
    ) throws DBException {
        Losses losses = new Losses();
        List<Object[]> rows = data.rows();
        monitor.beginTask(NLS.bind(EditorMessages.editor_export_task, rows.size(), file.getFileName()), rows.size());
        Map<String, Object> properties = DataExporterXLSX.getDefaultProperties();
        properties.put(XLSX_PROP_HEADER, headers ? XLSX_HEADER_LABEL : XLSX_HEADER_NONE);
        try (ExportFile exportFile = ExportFile.open(file, false)) {
            // Closed before the commit: the stream writes its last bytes then
            try (OutputStream out = new BufferedOutputStream(exportFile.openStream(false))) {
                writeXlsxRows(monitor, out, file, data, properties, contents, cellValues, losses);
            }
            exportFile.commit();
            return losses;
        } catch (IOException e) {
            throw ExportFile.createError(file, e);
        } finally {
            monitor.done();
        }
    }

    private static void writeXlsxRows(
        @NotNull DBRProgressMonitor monitor,
        @NotNull OutputStream out,
        @NotNull Path file,
        @NotNull ResultSetGrid.Data data,
        @NotNull Map<String, Object> properties,
        @NotNull Map<Long, ResultSetCellContent> contents,
        @NotNull List<Object[]> cellValues,
        @NotNull Losses losses
    ) throws DBException, IOException {
        List<Object[]> rows = data.rows();
        GridXlsxExporter exporter = new GridXlsxExporter();
        exporter.init(new XlsxSite(data.bindings(), properties, out, file));
        try {
            // No session: the header has no column descriptions and the values hold no LOB content
            exporter.exportHeader(null);
            for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
                exporter.exportRow(null, null, getExportValues(data, rowIndex, contents, cellValues, losses));
                if ((rowIndex + 1) % PROGRESS_STEP == 0) {
                    if (monitor.isCanceled()) {
                        throw new DBInterruptedException("Export canceled");
                    }
                    monitor.worked(PROGRESS_STEP);
                }
            }
            exporter.exportFooter(monitor);
        } finally {
            // Writes the workbook to the stream and releases POI's temporary files
            exporter.dispose();
        }
    }

    /**
     * Values of one row for the XLSX exporter: the kept original value (number, boolean, date) where there is one,
     * null for NULL and errors, otherwise the display string of the grid, or the value where that is not it.
     */
    @NotNull
    private static Object[] getExportValues(
        @NotNull ResultSetGrid.Data data,
        int rowIndex,
        @NotNull Map<Long, ResultSetCellContent> contents,
        @NotNull List<Object[]> cellValues,
        @NotNull Losses losses
    ) throws IOException {
        Object[] displayRow = data.rows().get(rowIndex);
        Object[] kept = data.values().get(rowIndex);
        Object[] values = new Object[displayRow.length];
        for (int i = 0; i < displayRow.length; i++) {
            Object display = displayRow[i];
            if (kept != null && kept[i] != null) {
                values[i] = kept[i];
            } else if (hasValue(display, data.columns()[i], losses)) {
                ResultSetCellContent content = contents.get(ResultSetGrid.cellKey(rowIndex, i));
                String text = content == null ? null : getXlsxText(content);
                if (content != null && text == null) {
                    losses.addUnread(data.columns()[i]);
                }
                values[i] = text == null ? getExactText(data, rowIndex, i, cellValues) : text;
            }
        }
        return values;
    }

    /**
     * The value of a cell whose text is not its value, or null when only the database has it. A longer value than an
     * Excel cell holds has one character too many, for which the exporter cuts it and tells so: the texts of a whole row are
     * in memory at once.
     */
    @Nullable
    private static String getXlsxText(@NotNull ResultSetCellContent content) throws IOException {
        String text = getFullText(content);
        if (text != null) {
            return text.substring(0, Math.min(text.length(), XLSX_MAX_CELL_CHARACTERS + 1));
        }
        byte[] bytes = content.getBytesInMemory();
        return bytes == null ? null : getBinaryText(bytes, Math.min(bytes.length, XLSX_MAX_CELL_CHARACTERS / 2));
    }

    /**
     * The bytes of a text that {@link #getBinaryText} wrote, or null for any other text.
     */
    @Nullable
    static byte[] parseBinaryText(@NotNull String text) {
        if (!text.startsWith(BINARY_PREFIX)) {
            return null;
        }
        try {
            return HexFormat.of().parseHex(text, BINARY_PREFIX.length(), text.length());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * The text of binary values in the files, also for the copies of the grid.
     */
    @NotNull
    static String getBinaryText(@NotNull byte[] bytes, int length) throws IOException {
        StringWriter hex = new StringWriter(BINARY_PREFIX.length() + length * 2);
        writeBinary(hex, bytes, length);
        return hex.toString();
    }

    /**
     * Writes bytes as the export wizard does by default.
     */
    private static void writeBinary(@NotNull Writer writer, @NotNull byte[] bytes, int length) throws IOException {
        writer.write(BINARY_PREFIX);
        GeneralUtils.writeBytesAsHex(writer, bytes, 0, length);
    }

    /**
     * Whether the cell has a value to write; an error, which has none, is counted.
     */
    private static boolean hasValue(@Nullable Object display, @NotNull String column, @NotNull Losses losses) {
        if (display instanceof ResultSetGrid.ErrorCell) {
            losses.errorCells.merge(column, 1L, Long::sum);
            return false;
        }
        return display != null && display != ResultSetGrid.NULL_VALUE;
    }

    /**
     * The cells of the file without their value, by column: NULL because the grid shows an error there, or the grid's text
     * ("[CLOB]", or a beginning) because the value was not read. Told after the export.
     */
    private static final class Losses {
        private final Map<String, Long> errorCells = new LinkedHashMap<>();
        private final Map<String, Long> unreadCells = new LinkedHashMap<>();

        private void addUnread(@NotNull String column) {
            unreadCells.merge(column, 1L, Long::sum);
        }
    }

    /**
     * Display strings are written as they are, without going through the column's value handler again.
     */
    private static final class GridXlsxExporter extends DataExporterXLSX {
        @Override
        protected String getValueDisplayString(DBDAttributeBinding column, Object value) {
            return value instanceof String text ? text : super.getValueDisplayString(column, value);
        }
    }

    /**
     * Exporter site of the grid: the result set's bindings, the export properties and the file stream.
     */
    private static final class XlsxSite implements IStreamDataExporterSite {
        private final DBDAttributeBinding[] bindings;
        private final Map<String, Object> properties;
        private final OutputStream out;
        private final Path file;

        XlsxSite(
            @NotNull DBDAttributeBinding[] bindings,
            @NotNull Map<String, Object> properties,
            @NotNull OutputStream out,
            @NotNull Path file
        ) {
            this.bindings = bindings;
            this.properties = properties;
            this.out = out;
            this.file = file;
        }

        @Override
        public DBPNamedObject getSource() {
            // Sheets keep the default names (useDefaultSpreadsheetNames); the source only needs a name
            return () -> RESULTS_NAME;
        }

        @Override
        public DBDDisplayFormat getExportFormat() {
            return DBDDisplayFormat.UI;
        }

        @Override
        public Map<String, Object> getProperties() {
            return properties;
        }

        @Override
        public DBDAttributeBinding[] getAttributes() {
            return bindings;
        }

        @Override
        public OutputStream getOutputStream() {
            return out;
        }

        @Nullable
        @Override
        public Path getOutputFile() {
            return file;
        }

        @Override
        public PrintWriter getWriter() {
            throw new UnsupportedOperationException("The XLSX exporter writes binary data"); //$NON-NLS-1$
        }

        @Override
        public void flush() throws IOException {
            out.flush();
        }

        @Override
        public void writeBinaryData(@NotNull DBDContentStorage cs) {
            throw new UnsupportedOperationException("The grid holds no content values"); //$NON-NLS-1$
        }

        @NotNull
        @Override
        public String getOutputEncoding() {
            return StandardCharsets.UTF_8.name();
        }
    }

    private record CsvOptions(boolean headers, char delimiter, boolean bom, boolean escapeFormulas) {
    }

    /**
     * The whole text of a LOB cell that shows only part of it, read now (job thread) so that one cell's text is in
     * memory at a time; null when there is none to read without the database, or the file can't be read (the cell's
     * text is written then, as the grid shows it).
     */
    @Nullable
    private static String getFullText(@NotNull ResultSetCellContent content) {
        try {
            return content.readFullText();
        } catch (IOException e) {
            log.debug("Can't read the whole text of a LOB to export", e);
            return null;
        }
    }

    /**
     * The text of a cell in the grid, with the digits of a time's fraction that the default format leaves out.
     */
    @NotNull
    private static String getExactText(
        @NotNull ResultSetGrid.Data data,
        int rowIndex,
        int column,
        @NotNull List<Object[]> cellValues
    ) {
        String text = data.rows().get(rowIndex)[column].toString();
        if (rowIndex >= cellValues.size()) {
            return text;
        }
        DBDAttributeBinding binding = data.bindings()[column];
        return DBValueFormatting.getExactDisplayString(binding.getValueRenderer(), binding, cellValues.get(rowIndex)[column], text);
    }

    @NotNull
    private static Losses writeCsv(
        @NotNull DBRProgressMonitor monitor,
        @NotNull Path file,
        @NotNull ResultSetGrid.Data data,
        @NotNull CsvOptions options,
        @NotNull Map<Long, ResultSetCellContent> contents,
        @NotNull List<Object[]> cellValues
    ) throws DBException {
        Losses losses = new Losses();
        List<Object[]> rows = data.rows();
        monitor.beginTask(NLS.bind(EditorMessages.editor_export_task, rows.size(), file.getFileName()), rows.size());
        try (ExportFile exportFile = ExportFile.open(file, false)) {
            // Closed before the commit: the writer writes its last characters then
            try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(exportFile.openStream(false), StandardCharsets.UTF_8))) {
                writeCsvRows(monitor, writer, data, options, contents, cellValues, losses);
            }
            exportFile.commit();
            return losses;
        } catch (IOException e) {
            throw ExportFile.createError(file, e);
        } finally {
            monitor.done();
        }
    }

    private static void writeCsvRows(
        @NotNull DBRProgressMonitor monitor,
        @NotNull BufferedWriter writer,
        @NotNull ResultSetGrid.Data data,
        @NotNull CsvOptions options,
        @NotNull Map<Long, ResultSetCellContent> contents,
        @NotNull List<Object[]> cellValues,
        @NotNull Losses losses
    ) throws DBException, IOException {
        List<Object[]> rows = data.rows();
        if (options.bom()) {
            writer.write('﻿');
        }
        if (options.headers()) {
            String[] columns = data.columns();
            for (int i = 0; i < columns.length; i++) {
                if (i > 0) {
                    writer.write(options.delimiter());
                }
                writer.write(quote(escapeFormula(columns[i], options), options.delimiter()));
            }
            writer.write(CSV_LINE_END);
        }
        for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            Object[] row = rows.get(rowIndex);
            for (int i = 0; i < row.length; i++) {
                if (i > 0) {
                    writer.write(options.delimiter());
                }
                Object value = row[i];
                if (!hasValue(value, data.columns()[i], losses)) {
                    continue;
                }
                ResultSetCellContent content = contents.get(ResultSetGrid.cellKey(rowIndex, i));
                String text = content == null ? null : getFullText(content);
                if (content != null && text == null) {
                    byte[] bytes = content.getBytesInMemory();
                    if (bytes != null) {
                        writeBinary(writer, bytes, bytes.length);
                        continue;
                    }
                    losses.addUnread(data.columns()[i]);
                }
                if (text == null) {
                    text = getExactText(data, rowIndex, i, cellValues);
                }
                if (i >= data.numeric().length || !data.numeric()[i]) {
                    text = escapeFormula(text, options);
                }
                writer.write(quote(text, options.delimiter()));
            }
            writer.write(CSV_LINE_END);
            if ((rowIndex + 1) % PROGRESS_STEP == 0) {
                if (monitor.isCanceled()) {
                    throw new DBInterruptedException("Export canceled");
                }
                monitor.worked(PROGRESS_STEP);
            }
        }
    }

    /**
     * RFC 4180: a field with the delimiter, a double quote or a line break is enclosed in double quotes,
     * and its double quotes are doubled.
     */
    @NotNull
    static String quote(@NotNull String value, char delimiter) {
        boolean needsQuotes = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == delimiter || c == '"' || c == '\r' || c == '\n') {
                needsQuotes = true;
                break;
            }
        }
        return needsQuotes ? '"' + value.replace("\"", "\"\"") + '"' : value;
    }

    /**
     * Same prefixes as {@code DataExporterCSV#sanitizeFormula} (see OWASP "CSV Injection").
     */
    @NotNull
    private static String escapeFormula(@NotNull String value, @NotNull CsvOptions options) {
        if (!options.escapeFormulas() || value.isEmpty()) {
            return value;
        }
        return switch (value.charAt(0)) {
            case '=', '+', '-', '@', '\t', '\r', '\n', '＝', '＋', '－', '＠' -> "'" + value;
            default -> value;
        };
    }
}
