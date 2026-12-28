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
import com.seizia.chromite.tools.transfer.DataTransferSettings;
import com.seizia.chromite.tools.transfer.IDataTransferProducer;
import com.seizia.chromite.tools.transfer.database.DatabaseProducerSettings;
import com.seizia.chromite.ui.swing.internal.TransferOptionsMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import java.awt.*;
import java.text.ParseException;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;

/**
 * 데이터 내보내기·테이블 복사의 "원본 읽기 설정" 단계: 별도 연결, 행 수 세기, 가져오기 크기, 구간으로 나눠 읽기, 동시에 읽는 테이블 수,
 * 결과 표에서 열었으면 가져온 행·선택한 행·열만 내보내기 (SWT {@code DatabaseProducerPageExtractSettings}).
 *
 * 설계:
 * <ul>
 *     <li>값은 모델의 {@link DatabaseProducerSettings}에 넣는다. 그래서 작업으로 저장하면 그 설정의 {@code saveSettings}로 함께 저장된다.
 *     화면 기본값은 그 클래스의 필드 기본값이다(새 객체를 만들어 읽음, 상수를 따로 두지 않음).</li>
 *     <li>파일 내보내기와 테이블 복사가 같은 원본(producer)을 쓰므로 한 페이지를 두 경로가 함께 쓴다({@link DataExportWizard}).</li>
 *     <li>동시에 읽는 테이블 수(SWT "동시 추출 수"): 모델의 {@link DataTransferSettings#setMaxJobCount}다. 모델은 그 수만큼 작업 Job을 띄우고
 *     Job마다 파이프(테이블 하나)를 가져간다. 테이블마다 원본을 별도 연결로 읽을 때만 켠다. 별도 연결이 아니면 모든 Job이 연결의 한 실행 문맥을
 *     동시에 쓰게 되기 때문이다. 테이블 복사는 대상도 별도 연결일 때만이다({@code parallelAllowed}, 넣기 설정 페이지의 값을 실행할 때 읽음).
 *     원본이 하나면 끈다. 작업으로 저장하면 모델이 {@code maxJobCount}로 저장한다({@link #setJobCount}로 되살림).</li>
 *     <li>가져온 행(결과 표의 Export Data…에서만, {@link ResultSetFetchedRows}): 모델의 {@link DatabaseProducerSettings.FetchedRowsPolicy}를 넣는다.
 *     모델은 그때 새 연결을 열지 않고 읽기 플래그만 붙이며, 그 플래그를 {@link ResultSetFetchedRows}가 읽어 표의 행을 넘긴다. 그래서 DB를 읽는 다른 칸
 *     (별도 연결, 행 수, 가져오기 크기, 구간, 동시 수)은 끈다. 선택한 행·열은 표에 선택이 있을 때만 고를 수 있다.
 *     표의 행은 다시 얻을 수 없으므로 이 설정은 작업으로 저장하지 않는다({@link #getTaskSaveProblem}).</li>
 *     <li>요약의 "별도 연결 없이 읽음" 줄은 어느 세션인지 말하지 않는다. 결과 표·{@code @export}는 그 쿼리 창의 세션, 탐색기 테이블·
 *     데이터베이스 복사·저장된 작업은 연결의 주 문맥에서 읽는데, 이 페이지는 어느 진입인지 모르고 쿼리 원본만으로는 가를 수 없다
 *     (저장된 쿼리 작업은 주 문맥).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성 (docs/chromite/swing-data-transfer.md "고급 옵션")
 * - 2026-12-07 요약 줄 "연결의 기본 세션으로 읽음"이 결과 표·{@code @export}(쿼리 창의 세션)에서 틀려 "별도 연결 없이 읽음"으로,
 *   키 {@code summary_extract_no_new_connection} (앱 변경 296, docs/chromite/swing-data-transfer.md "고급 옵션")
 * - 2026-12-15 동시에 읽는 테이블 수, 결과 표의 가져온 행·선택한 행·열만 내보내기 (앱 변경 411, docs/chromite/swing-data-transfer.md
 *   "동시에 읽는 테이블 수", "가져온 행 내보내기")
 * - 2026-12-16 가져온 행 체크 상자도 좁은 줄에서 글이 줄을 바꿈({@link DataTransferObjects#createCheckBoxRow}, 행 수는 글 뒤):
 *   한 줄 패널이라 작은 마법사에서 잘렸다. 페이지가 출력 페이지처럼 보기 폭을 따라 스크롤됨({@link OptionsDialog.PageView}): 가져온 행이
 *   있으면 최소 크기에서 아래 안내가 잘렸다 (결함 419, docs/chromite/swing-data-transfer.md "좁은 마법사의 체크 상자 글")
 * - 2026-12-28 가져온 행은 마법사를 연 결과만 내보낼 때 고를 수 있음: 다른 결과의 행은 모른다 (로드맵 8,
 *   docs/chromite/swing-data-transfer.md "여러 결과 내보내기")
 */
final class DataTransferExtractPage implements DataTransferWizard.Page {

    /**
     * The largest number of tables read at once the page offers.
     */
    private static final int MAX_JOB_COUNT = 16;

    // The setting names of DatabaseProducerSettings (its loadSettings), used by @export
    static final String OPTION_FETCH_SIZE = "fetchSize"; //$NON-NLS-1$
    static final String OPTION_OPEN_NEW_CONNECTIONS = "openNewConnections"; //$NON-NLS-1$
    static final String OPTION_QUERY_ROW_COUNT = "queryRowCount"; //$NON-NLS-1$
    static final String OPTION_EXTRACT_TYPE = "extractType"; //$NON-NLS-1$
    static final String OPTION_SEGMENT_SIZE = "segmentSize"; //$NON-NLS-1$

    private final JPanel panel = new JPanel(new BorderLayout());
    private final JCheckBox newConnectionCheck = new JCheckBox(TransferOptionsMessages.extract_new_connection);
    private final JCheckBox rowCountCheck = new JCheckBox(TransferOptionsMessages.extract_row_count);
    private final JSpinner fetchSizeSpinner = new JSpinner(new SpinnerNumberModel(1, 1, Integer.MAX_VALUE, 1000));
    private final JCheckBox segmentsCheck = new JCheckBox(TransferOptionsMessages.extract_segments);
    private final JSpinner segmentSizeSpinner = new JSpinner(new SpinnerNumberModel(1, 1, Integer.MAX_VALUE, 10000));
    private final JSpinner jobsSpinner = new JSpinner(new SpinnerNumberModel(DataTransferSettings.DEFAULT_THREADS_NUM, 1, MAX_JOB_COUNT, 1));
    private final JCheckBox fetchedRowsCheck = new JCheckBox(TransferOptionsMessages.extract_fetched_rows);
    private final JCheckBox selectedRowsCheck = new JCheckBox(TransferOptionsMessages.extract_selected_rows);
    private final JCheckBox selectedColumnsCheck = new JCheckBox(TransferOptionsMessages.extract_selected_columns);
    private final IntSupplier sourceCount;
    private final BooleanSupplier parallelAllowed;
    @Nullable
    private final ResultSetFetchedRows fetchedRows;
    private final BooleanSupplier fetchedRowsAllowed;

    /**
     * @param sourceCount     the number of checked sources (one source is not read in parallel)
     * @param parallelAllowed whether the destination allows tables to be read at once (a copy: its own connections)
     * @param fetchedRows     the rows of the result grid the wizard was opened from, or null
     * @param fetchedRowsAllowed whether that result is the only checked one
     * @param changed         called when the choice of the fetched rows changes (a saved task can't have them)
     */
    DataTransferExtractPage(
        @NotNull IntSupplier sourceCount,
        @NotNull BooleanSupplier parallelAllowed,
        @Nullable ResultSetFetchedRows fetchedRows,
        @NotNull BooleanSupplier fetchedRowsAllowed,
        @NotNull Runnable changed
    ) {
        this.sourceCount = sourceCount;
        this.parallelAllowed = parallelAllowed;
        this.fetchedRows = fetchedRows;
        this.fetchedRowsAllowed = fetchedRowsAllowed;
        DatabaseProducerSettings defaults = new DatabaseProducerSettings();
        newConnectionCheck.setSelected(defaults.isOpenNewConnections());
        rowCountCheck.setSelected(defaults.isQueryRowCount());
        fetchSizeSpinner.setValue(defaults.getFetchSize());
        segmentsCheck.setSelected(defaults.getExtractType() == DatabaseProducerSettings.ExtractType.SEGMENTS);
        segmentSizeSpinner.setValue(defaults.getSegmentSize());
        segmentsCheck.addActionListener(e -> updateEnablement());
        newConnectionCheck.addActionListener(e -> updateEnablement());
        fetchedRowsCheck.addActionListener(e -> {
            updateEnablement();
            changed.run();
        });

        JPanel form = new JPanel(new GridBagLayout());
        int row = 0;
        if (fetchedRows != null) {
            // The row count beside the check box, not in the hint column: its width would push the other hints right
            JLabel rowCount = new JLabel(NLS.bind(TransferOptionsMessages.extract_fetched_rows_note, fetchedRows.getRowCount()));
            rowCount.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
            row = DataTransferObjects.addRow(form, row, null, DataTransferObjects.createCheckBoxRow(fetchedRowsCheck, rowCount), null);
            row = DataTransferObjects.addRow(form, row, null, selectedRowsCheck, null);
            row = DataTransferObjects.addRow(form, row, null, selectedColumnsCheck, null);
        }
        row = DataTransferObjects.addRow(form, row, null, newConnectionCheck, null);
        row = DataTransferObjects.addRow(form, row, null, rowCountCheck, null);
        row = DataTransferObjects.addRow(form, row, TransferOptionsMessages.extract_fetch_size, fetchSizeSpinner,
            TransferOptionsMessages.extract_fetch_size_note);
        row = DataTransferObjects.addRow(form, row, null, segmentsCheck, null);
        row = DataTransferObjects.addRow(form, row, TransferOptionsMessages.extract_segment_size, segmentSizeSpinner, null);
        DataTransferObjects.addRow(form, row, TransferOptionsMessages.extract_jobs, jobsSpinner, TransferOptionsMessages.extract_jobs_note);
        JPanel content = new JPanel(new BorderLayout(0, 12));
        content.add(form, BorderLayout.NORTH);
        content.add(DataTransferObjects.createNote(TransferOptionsMessages.extract_note), BorderLayout.CENTER);
        // With the fetched rows taller than the wizard's minimum size: the rows scroll as on the Output page, as wide as the view
        // so that they wrap
        JPanel top = new JPanel(new BorderLayout());
        top.add(content, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(new OptionsDialog.PageView(top));
        scroll.setBorder(BorderFactory.createEmptyBorder());
        panel.add(scroll, BorderLayout.CENTER);
        updateEnablement();
    }

    private void updateEnablement() {
        boolean query = !isFetchedRows();
        boolean selection = !query && fetchedRows.hasSelection();
        fetchedRowsCheck.setEnabled(fetchedRowsAllowed.getAsBoolean());
        if (!fetchedRowsCheck.isEnabled()) {
            // Not checked and disabled: the page would seem to export them
            fetchedRowsCheck.setSelected(false);
        }
        selectedRowsCheck.setEnabled(selection);
        selectedColumnsCheck.setEnabled(selection);
        newConnectionCheck.setEnabled(query);
        rowCountCheck.setEnabled(query);
        fetchSizeSpinner.setEnabled(query);
        segmentsCheck.setEnabled(query);
        segmentSizeSpinner.setEnabled(query && segmentsCheck.isSelected());
        jobsSpinner.setEnabled(isParallelApplicable());
    }

    /**
     * Whether the grid's fetched rows are exported instead of running the query again.
     */
    boolean isFetchedRows() {
        return fetchedRows != null && fetchedRowsCheck.isSelected() && fetchedRowsAllowed.getAsBoolean();
    }

    /**
     * The source of the export of the fetched rows, or null when the query runs again.
     */
    @Nullable
    ResultSetFetchedRows getFetchedRows() {
        return isFetchedRows() ? fetchedRows : null;
    }

    /**
     * Why the settings can't be saved as a task, or null.
     */
    @Nullable
    String getTaskSaveProblem() {
        return isFetchedRows() ? TransferOptionsMessages.extract_fetched_no_task : null;
    }

    /**
     * Tables are read at once only from several sources, each read with its own connection (see the class comment).
     */
    private boolean isParallelApplicable() {
        return !isFetchedRows() && newConnectionCheck.isSelected() && sourceCount.getAsInt() > 1 && parallelAllowed.getAsBoolean();
    }

    /**
     * The number of tables the transfer reads at once.
     */
    private int getJobCount() {
        return isParallelApplicable() ? getInt(jobsSpinner) : DataTransferSettings.DEFAULT_THREADS_NUM;
    }

    /**
     * Shows the number of tables a saved task reads at once.
     */
    void setJobCount(int count) {
        jobsSpinner.setValue(Math.clamp(count, 1, MAX_JOB_COUNT));
    }

    /**
     * Puts the source options of an {@code @export} command into the fields, so the user sees them.
     */
    void applyCommandOptions(@NotNull Map<String, Object> options) {
        if (options.containsKey(OPTION_FETCH_SIZE)) {
            fetchSizeSpinner.setValue(Math.max(1, CommonUtils.toInt(options.get(OPTION_FETCH_SIZE), getInt(fetchSizeSpinner))));
        }
        if (options.containsKey(OPTION_OPEN_NEW_CONNECTIONS)) {
            newConnectionCheck.setSelected(CommonUtils.toBoolean(options.get(OPTION_OPEN_NEW_CONNECTIONS)));
        }
        if (options.containsKey(OPTION_QUERY_ROW_COUNT)) {
            rowCountCheck.setSelected(CommonUtils.toBoolean(options.get(OPTION_QUERY_ROW_COUNT)));
        }
        if (options.containsKey(OPTION_EXTRACT_TYPE)) {
            segmentsCheck.setSelected(CommonUtils.valueOf(DatabaseProducerSettings.ExtractType.class,
                CommonUtils.toString(options.get(OPTION_EXTRACT_TYPE)), DatabaseProducerSettings.ExtractType.SINGLE_QUERY)
                == DatabaseProducerSettings.ExtractType.SEGMENTS);
        }
        if (options.containsKey(OPTION_SEGMENT_SIZE)) {
            segmentSizeSpinner.setValue(Math.max(1, CommonUtils.toInt(options.get(OPTION_SEGMENT_SIZE), getInt(segmentSizeSpinner))));
        }
        updateEnablement();
    }

    /**
     * Puts the options into the source settings of a prepared transfer.
     */
    void apply(@NotNull DataTransferSettings settings) throws DBException {
        settings.setMaxJobCount(getJobCount());
        IDataTransferProducer<?>[] producers = settings.getInitProducers();
        if (producers == null || producers.length == 0
            || !(settings.getNodeSettings(producers[0]) instanceof DatabaseProducerSettings producerSettings)) {
            return;
        }
        producerSettings.setOpenNewConnections(newConnectionCheck.isSelected());
        producerSettings.setQueryRowCount(rowCountCheck.isSelected());
        producerSettings.setFetchSize(getInt(fetchSizeSpinner));
        producerSettings.setExtractType(segmentsCheck.isSelected()
            ? DatabaseProducerSettings.ExtractType.SEGMENTS : DatabaseProducerSettings.ExtractType.SINGLE_QUERY);
        producerSettings.setSegmentSize(getInt(segmentSizeSpinner));
        if (isFetchedRows()) {
            producerSettings.setFetchedRowsPolicy(new DatabaseProducerSettings.FetchedRowsPolicy(
                selectedRowsCheck.isSelected() && selectedRowsCheck.isEnabled(),
                selectedColumnsCheck.isSelected() && selectedColumnsCheck.isEnabled()));
            // One read of the rows in memory (SWT sets the same)
            producerSettings.setExtractType(DatabaseProducerSettings.ExtractType.SINGLE_QUERY);
        } else {
            producerSettings.setFetchedRowsPolicy(null);
        }
    }

    /**
     * The options that differ from the usual reading, for the wizard summary.
     */
    void appendSummary(@NotNull StringBuilder summary) {
        if (isFetchedRows()) {
            summary.append(NLS.bind(TransferOptionsMessages.summary_extract_fetched, fetchedRows.getRowCount())).append('\n');
            if (selectedRowsCheck.isSelected() && selectedRowsCheck.isEnabled()) {
                summary.append(NLS.bind(TransferOptionsMessages.summary_extract_selected_rows, fetchedRows.getSelectedRowCount())).append('\n');
            }
            if (selectedColumnsCheck.isSelected() && selectedColumnsCheck.isEnabled()) {
                summary.append(NLS.bind(TransferOptionsMessages.summary_extract_selected_columns, fetchedRows.getSelectedColumnCount()))
                    .append('\n');
            }
            return;
        }
        if (!newConnectionCheck.isSelected()) {
            summary.append(TransferOptionsMessages.summary_extract_no_new_connection).append('\n');
        }
        if (!rowCountCheck.isSelected()) {
            summary.append(TransferOptionsMessages.summary_extract_no_count).append('\n');
        }
        summary.append(NLS.bind(TransferOptionsMessages.summary_extract_fetch_size, getInt(fetchSizeSpinner))).append('\n');
        if (segmentsCheck.isSelected()) {
            summary.append(NLS.bind(TransferOptionsMessages.summary_extract_segments, getInt(segmentSizeSpinner))).append('\n');
        }
        if (getJobCount() > 1) {
            summary.append(NLS.bind(TransferOptionsMessages.summary_extract_jobs, getJobCount())).append('\n');
        }
    }

    private static int getInt(@NotNull JSpinner spinner) {
        return ((Number) spinner.getValue()).intValue();
    }

    @NotNull
    @Override
    public String getTitle() {
        return TransferOptionsMessages.extract_title;
    }

    @NotNull
    @Override
    public String getDescription() {
        return TransferOptionsMessages.extract_description;
    }

    @NotNull
    @Override
    public JComponent getComponent() {
        return panel;
    }

    @Override
    public void activate() {
        updateEnablement();
    }

    @Nullable
    @Override
    public String leave() {
        for (JSpinner spinner : new JSpinner[]{fetchSizeSpinner, segmentSizeSpinner, jobsSpinner}) {
            try {
                spinner.commitEdit();
            } catch (ParseException e) {
                // The spinner keeps its last valid value
            }
        }
        return null;
    }
}
