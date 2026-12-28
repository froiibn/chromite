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
import com.seizia.chromite.ui.swing.internal.DbCopyMessages;
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import com.seizia.chromite.ui.swing.internal.ToolsMessages;
import com.seizia.chromite.ui.swing.internal.TransferOptionsMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBIcon;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPContextProvider;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDDataFilter;
import com.seizia.chromite.model.data.DBDDataFormatterProfile;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.exec.DBCCachedContextDefaults;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionContextDefaults;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLQueryContainer;
import com.seizia.chromite.model.sql.SQLQueryType;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.data.SQLQueryDataContainer;
import com.seizia.chromite.model.sql.parser.SQLScriptParser;
import com.seizia.chromite.model.struct.DBSDataContainer;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.model.task.DBTTask;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.properties.PropertySourceCustom;
import com.seizia.chromite.tools.transfer.DataTransferPipe;
import com.seizia.chromite.tools.transfer.DataTransferSettings;
import com.seizia.chromite.tools.transfer.database.DatabaseProducerSettings;
import com.seizia.chromite.tools.transfer.database.DatabaseTransferConsumer;
import com.seizia.chromite.tools.transfer.database.DatabaseTransferProducer;
import com.seizia.chromite.tools.transfer.processor.ExecuteCommandEventProcessor;
import com.seizia.chromite.tools.transfer.processor.ShowInExplorerEventProcessor;
import com.seizia.chromite.tools.transfer.registry.DataTransferNodeDescriptor;
import com.seizia.chromite.tools.transfer.registry.DataTransferProcessorDescriptor;
import com.seizia.chromite.tools.transfer.registry.DataTransferRegistry;
import com.seizia.chromite.tools.transfer.stream.StreamConsumerSettings;
import com.seizia.chromite.tools.transfer.stream.StreamMappingContainer;
import com.seizia.chromite.tools.transfer.stream.StreamTransferConsumer;
import com.seizia.chromite.utils.GeneralUtils;
import com.seizia.chromite.utils.PrefUtils;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.*;
import java.io.File;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Export Data 마법사: 테이블·뷰(여러 개) 또는 결과 표의 쿼리를 모델이 등록한 파일 형식(CSV, XLSX, JSON, XML, HTML, Markdown, SQL INSERT, TXT 등)으로 내보낸다.
 *
 * 설계 (SWT {@code DataTransferWizard}의 내보내기 흐름을 Swing으로 옮김):
 * <ul>
 *     <li>원본: Object Explorer에서는 고른 테이블이 있는 스키마(또는 고른 스키마·폴더)의 테이블·뷰 목록에 체크 상자를 두어 여러 개를 고른다
 *     (SSMS "Select Source Tables and Views"). 트리의 단일 선택을 바꾸지 않고 여러 테이블을 고르기 위해서다. 원본마다
 *     {@link DatabaseTransferProducer}(SWT {@code DataExportHandler}와 같음)를 만들어 테이블 전체를 다시 읽는다.
 *     결과 표에서는 그 쿼리의 {@code SQLQueryDataContainer}로 producer를 만들어 쿼리를 다시 실행해 모든 행을 내보낸다(SWT 결과 표 내보내기의 기본값).
 *     다시 실행해도 되는 쿼리만 받는다({@link #canExportQuery}). 결과 뷰어가 서버에서 다시 읽은 필터와 정렬({@link DBDDataFilter}: WHERE, ORDER BY)은
 *     producer에 넘겨 같은 조건으로 내보낸다(SWT {@code ResultSetHandlerMain}이 모델의 데이터 필터를 넘기는 것과 같음). 표 안에서만 한 정렬은
 *     내보내기가 따를 수 없으므로 원본 페이지와 요약에 그렇다고 적는다.</li>
 *     <li>형식: {@link StreamTransferConsumer} 노드에 등록된 처리기 전체(SWT "Choose export format"과 같은 목록, 원본 형식에 맞는 것만)다.
 *     형식별 설정은 처리기 속성을 {@link PropertySourceCustom}에 담아 {@link ConnectionPropertiesTable}로 고친다(SWT {@code StreamConsumerPageSettings}).</li>
 *     <li>출력: {@link StreamConsumerSettings}의 폴더, 파일 이름 패턴(변수), 문자 집합, BOM, 하나의 파일, ZIP, 클립보드, 같은 이름 파일 처리,
 *     끝나면 폴더 열기({@link ShowInExplorerEventProcessor}),
 *     끝나면 명령 실행({@link ExecuteCommandEventProcessor}: 명령, 작업 폴더) — SWT {@code StreamConsumerPageOutput}.
 *     마법사는 명령을 설정에 넣기만 한다. 실행은 그 단계가 할 때마다 승인 서비스로 묻는다(docs/chromite/shell-command-approval.md).
 *     명령은 기억하지 않는다: 나중의 내보내기가 사용자가 그때 넣지 않은 명령을 실행하면 안 되기 때문이다.</li>
 *     <li>설정 기억: 폴더·패턴·문자 집합·BOM·형식·폴더 열기는 이 번들 설정 저장소에, 형식별 속성은 실행 중에만 기억한다.</li>
 *     <li>노드 설정은 모델의 저장된 대화상자 설정을 읽는 {@code loadNodeSettings}를 부르지 않고 객체의 기본값에서 시작해 화면 값을 직접 넣는다.
 *     빈 설정을 읽으면 {@link DatabaseProducerSettings}의 새 연결·행 수 세기가 꺼지기 때문이다(그 클래스의 {@code loadSettings}).</li>
 *     <li>다른 연결·데이터베이스로 테이블 복사: SWT 마법사가 같은 원본 목록에서 대상 노드로 파일 또는 데이터베이스를 고르게 하듯이, 형식 목록 맨 앞에
 *     "Database"를 두고 고르면 파일 단계(형식 설정, 출력) 대신 {@link DatabaseCopyPages}의 대상·매핑·넣기 설정 단계를 보인다.
 *     Object Explorer의 Copy Tables…는 같은 마법사를 형식 단계 없이 연다({@link #openForCopy}). 원본 단계, 요약, 진행 페이지를 그대로 쓰기 위해서다.
 *     결과 표의 쿼리는 이 대상을 두지 않는다(쿼리 원본의 대상 테이블 만들기는 확인하지 않았다).</li>
 *     <li>데이터베이스 노드(스키마를 담는 SQL Server·PostgreSQL 데이터베이스): 원본 단계에 모든 스키마의 테이블·뷰를 스키마 행 아래에 묶어 보인다.
 *     스키마 행의 체크 상자가 그 스키마 전체를 고른다. 트리 대신 같은 표에 머리 행을 둔 것은 체크 상자·전체 선택·요약이 같은 원본 목록을 쓰게
 *     하기 위해서다. 시스템 스키마는 기본으로 숨기고 체크 상자로 보일 때 그 스키마만 읽는다. producer는 스키마와 관계없이 고른 원본마다 만든다.
 *     여러 스키마에 같은 이름의 테이블이 있으면 파일 이름 패턴에 {@code ${schema}}가 있어야 다음으로 간다(파일이 서로 덮어쓰지 않도록).</li>
 *     <li>{@code @export} 명령({@link SqlExportPragma}): SWT처럼 마법사를 열고 명령의 형식, 형식 속성, 출력({@code consumer})·원본({@code producer})
 *     옵션을 미리 채운다. 받는 옵션은 모두 화면의 칸(출력 페이지, 원본 읽기 설정 페이지)에 넣어 사용자가 보고 고칠 수 있게 한다.
 *     받는 옵션은 {@link #EXPORT_CONSUMER_OPTIONS}·{@link #EXPORT_PRODUCER_OPTIONS}이고 나머지는 명령 처리기가 거절한다.
 *     명령으로 연 마법사는 폴더·패턴·형식·형식 속성을 기억하지 않는다. 스크립트의 옵션이 Export Data…의 기본값을 바꾸면 안 되기 때문이다.</li>
 *     <li>고급 옵션(SWT {@code DatabaseProducerPageExtractSettings}, {@code StreamConsumerPageOutput}, {@code ConfigureColumnsDialog}):
 *     원본 읽기 설정({@link DataTransferExtractPage}, 파일과 테이블 복사가 함께 씀), 시각 형식, 파일 나누기, 데이터 형식 프로필, 내보낼 열 고르기.
 *     모두 모델의 노드 설정({@link DatabaseProducerSettings}, {@link StreamConsumerSettings}과 그 열 매핑)에 넣으므로 작업으로 저장하면 함께 저장된다.
 *     열 고르기는 파일 내보내기만 쓴다(테이블 복사는 열 매핑 단계의 건너뛰기).</li>
 *     <li>결과 표에서 연 내보내기는 표의 가져온 행({@link ResultSetFetchedRows})을 함께 받는다. 원본 읽기 설정에서 "가져온 행 내보내기"를 고르면
 *     producer의 원본이 그 객체가 되어 쿼리를 다시 실행하지 않고(필터도 넘기지 않음) 표의 행이나 선택한 행·열만 내보낸다. 내보낼 열 고르기는
 *     쿼리의 열 매핑을 그 원본에도 쓴다. 표의 행은 작업으로 저장할 수 없다.</li>
 *     <li>저장된 작업 편집({@link #openForTask}): 파일로 내보내는 작업은 {@code @export} 명령과 같은 길로 채운다. 작업의 형식·형식 속성·
 *     출력·원본 옵션을 {@link ExportCommand}로 만들어 넘기므로 옵션이 칸에 들어가고 Export Data…의 기본값은
 *     바뀌지 않는다. 데이터 형식 프로필, 내보낼 열, 끝난 뒤 명령도 칸에 넣는다. 테이블 복사 작업은 읽은 설정과
 *     매핑을 그대로 복사 단계에 넘긴다(모델이 저장한 매핑이 SWT와 같게 되살아나도록). 결과 표 필터가 걸린 쿼리는 작업으로 저장하지 않는다:
 *     모델이 producer의 필터를 저장하지만 다시 읽지 않아 다른 행을 내보내게 되기 때문이다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-06 데이터 전송: 최초 작성 (docs/chromite/swing-data-transfer.md)
 * - 2026-11-06 필터·정렬한 결과 표의 Export Data…가 원래 쿼리(모든 행, 원래 순서)를 내보내던 문제: 뷰어의 서버 필터를 producer에 넘김,
 *   표 안에서만 한 정렬은 알림 (docs/chromite/swing-data-transfer.md)
 * - 2026-11-06 화면 문구를 ToolsMessages로 옮김(OS 언어를 따름)
 * - 2026-11-06 테이블 복사: 형식 목록의 "Database"와 Copy Tables… 진입점, 복사 단계({@link DatabaseCopyPages}) (docs/chromite/swing-data-transfer.md)
 * - 2026-11-06 데이터베이스 노드에서 Export Data…·Copy Tables…: 스키마별로 묶은 원본 목록, 시스템 스키마 보이기, 같은 이름 파일 검사
 *   (docs/chromite/swing-data-transfer.md "데이터베이스 노드")
 * - 2026-11-07 스크립트의 {@code @export} 명령: 다음 쿼리를 원본으로, 명령의 형식·옵션을 미리 채워 연다({@link #openForExportCommand},
 *   {@link ExportCommand}) (docs/chromite/swing-data-transfer.md "@export 명령")
 * - 2026-11-08 고급 옵션: 원본 읽기 설정 단계, 시각 형식, 파일 나누기, 데이터 형식 프로필, 내보낼 열 고르기. {@code @export}의 원본 옵션과
 *   시각 형식·파일 나누기 옵션은 이제 화면 칸에 들어간다(전에는 칸 없이 설정에 넣음). 저장된 작업을 열면 데이터 형식 프로필·내보낼 열·
 *   복사 작업의 원본 옵션도 칸에 넣는다 (docs/chromite/swing-data-transfer.md "고급 옵션")
 * - 2026-11-08 작업으로 저장, 저장된 내보내기·복사 작업 편집({@link #openForTask}) (docs/chromite/swing-database-tasks.md "데이터 전송 작업")
 * - 2026-11-08 {@link #canExportQuery}: 배치 결과는 그 결과를 만든 SELECT만 내보내고, 문장을 정하지 못한 배치 결과는 내보내지 않음
 *   (docs/chromite/sql-batch-reread.md)
 * - 2026-11-13 안내({@link DataTransferObjects#createNote})가 {@link WrappingNote}가 되어 칸 형식을 {@code JTextArea}로(앱 변경 #90,
 *   docs/chromite/swing-options.md "HTML 라벨 안내")
 * - 2026-11-16 {@link #appliesExportQuery}: 쿼리가 무엇인지만 보는 부분을 나눔, 결과 그리드 메뉴가 SELECT 하나가 아닌 결과에서 Export Data…를 숨김
 *   (앱 변경 #137, docs/chromite/context-menus.md "결과 그리드")
 * - 2026-11-17 {@link #appliesExportQuery}: 문장 접두어가 있는 SELECT는 다시 실행해 내보내지 않음(전처럼). 이제 종류가 SELECT로 정해지지만
 *   필터·정렬을 넣은 다시 쓰기가 접두어를 잃는다(앱 변경 #139, docs/chromite/swing-sql-exec-safety.md "문장 접두어")
 * - 2026-11-17 {@link #appliesExportQuery}: 방언이 하위 질의 형태를 주는 접두어 SELECT는 다시 실행해 내보냄({@code SQLQuery.hasSubqueryForm},
 *   앱 변경 #139 작업 6b, docs/chromite/shardsphere.md "접두어 문장 다시 읽기")
 * - 2026-12-15 출력 페이지의 끝나면 명령 실행(명령, 작업 폴더), 저장된 작업의 명령을 칸에 넣음(앱 변경 #371,
 *   docs/chromite/swing-data-transfer.md "끝나면 명령 실행")
 * - 2026-12-15 결과 표의 가져온 행·선택한 행·열 내보내기({@link #openForQuery}의 {@code fetchedRows}), 동시에 읽는 테이블 수와 저장된 작업의
 *   그 값 (앱 변경 411, docs/chromite/swing-data-transfer.md "가져온 행 내보내기", "동시에 읽는 테이블 수")
 * - 2026-12-16 출력 페이지의 스크롤 내용이 보기 폭을 따름({@link OptionsDialog.PageView}): 한 줄 폭으로 놓여 작은 마법사에서 옆으로
 *   스크롤되고 글이 줄을 바꾸지 않았다 (결함 419, docs/chromite/swing-data-transfer.md "좁은 마법사의 체크 상자 글")
 * - 2026-12-21 원본 이름(200자)과 요약의 원본 이름(300자)을 두 반쪽 문자(UTF-16 서로게이트 쌍) 사이에서 자르지 않음(결함 656, docs/chromite/swing-frontend.md "화면 글을 자르는 곳의 두 반쪽 문자")
 * - 2026-12-26 쿼리 결과를 새 연결로 내보내면 결과가 나온 DB·스키마에서 시작({@link #readContextDefaults}). 전에는 창이 지금 있는 곳이라 옮긴 뒤에는
 *   그곳의 같은 이름 테이블을 내보냈다 (작업 741, docs/chromite/swing-sql-editor-plus.md "결과가 나온 DB에서만 다시 읽기")
 * - 2026-12-27 출력 페이지의 "내보내기에 실패하면 파일 삭제"를 뺌: 실패한 내보내기는 이제 파일을 남기지 않음. {@code @export}의 그 옵션은 받기만
 *   함 (작업 892, docs/chromite/swing-data-transfer.md "실패한 내보내기는 다 된 것처럼 보이지 않음")
 * - 2026-12-28 이진 값의 인코딩은 16진수가 먼저 골라져 있음 (작업 1007, docs/chromite/swing-data-transfer.md "내보낸 이진 값")
 * - 2026-12-28 쿼리 창의 다른 결과도 함께 내보냄({@link ResultSource}, 로드맵 8): 전에는 결과마다 마법사를 열어 파일을 따로 만들었다
 *   (docs/chromite/swing-data-transfer.md "여러 결과 내보내기")
 * - 2026-12-28 저장된 작업이나 {@code @export}에서 형식을 바꿔도 그 설정이 새 내보내기의 기본값이 되지 않음 (작업 1069,
 *   docs/chromite/swing-data-transfer.md "CSV의 역슬래시")
 * - 2026-12-29 앱의 HTML 글을 {@link UiHtml#own}으로 표시: 표시하지 않은 글은 {@code <html>}로 시작해도 글자 그대로 보임 (작업 1157, docs/chromite/outside-text.md)
 */
final class DataExportWizard extends DataTransferWizard {

    private static final String PREF_FOLDER = "dataTransfer.export.folder"; //$NON-NLS-1$
    private static final String PREF_PATTERN = "dataTransfer.export.filePattern"; //$NON-NLS-1$
    private static final String PREF_ENCODING = "dataTransfer.export.encoding"; //$NON-NLS-1$
    private static final String PREF_BOM = "dataTransfer.export.bom"; //$NON-NLS-1$
    private static final String PREF_FORMAT = "dataTransfer.export.format"; //$NON-NLS-1$
    private static final String PREF_OPEN_FOLDER = "dataTransfer.export.openFolder"; //$NON-NLS-1$

    // @export options: the setting names of StreamConsumerSettings / DatabaseProducerSettings (their loadSettings)
    private static final String EXPORT_OUTPUT_FOLDER = "outputFolder"; //$NON-NLS-1$
    private static final String EXPORT_OUTPUT_PATTERN = "outputFilePattern"; //$NON-NLS-1$
    private static final String EXPORT_OUTPUT_ENCODING = "outputEncoding"; //$NON-NLS-1$
    private static final String EXPORT_OUTPUT_BOM = "outputEncodingBOM"; //$NON-NLS-1$
    private static final String EXPORT_OUTPUT_CLIPBOARD = "outputClipboard"; //$NON-NLS-1$
    private static final String EXPORT_COMPRESS = "compressResults"; //$NON-NLS-1$
    private static final String EXPORT_SINGLE_FILE = "useSingleFile"; //$NON-NLS-1$
    private static final String EXPORT_OPEN_FOLDER = "openFolderOnFinish"; //$NON-NLS-1$
    // Accepted for old scripts, without an effect: a failed export leaves no file (removed on 2026-12-27)
    private static final String EXPORT_DELETE_ON_FAILURE = "deleteFileInCaseOfFail"; //$NON-NLS-1$
    private static final String EXPORT_CONFLICT = "dataFileConflictBehavior"; //$NON-NLS-1$
    private static final String EXPORT_VALUE_FORMAT = "valueFormat"; //$NON-NLS-1$
    private static final String EXPORT_LOB_EXTRACT = "lobExtractType"; //$NON-NLS-1$
    private static final String EXPORT_LOB_ENCODING = "lobEncoding"; //$NON-NLS-1$
    private static final String EXPORT_TIMESTAMP_PATTERN = "outputTimestampPattern"; //$NON-NLS-1$
    private static final String EXPORT_SPLIT_FILES = "splitOutFiles"; //$NON-NLS-1$
    private static final String EXPORT_MAX_FILE_SIZE = "maxOutFileSize"; //$NON-NLS-1$

    /**
     * The {@code consumer} options of {@code @export} the wizard applies; others are refused by the command's handler.
     */
    static final Set<String> EXPORT_CONSUMER_OPTIONS = Set.of(EXPORT_OUTPUT_FOLDER, EXPORT_OUTPUT_PATTERN, EXPORT_OUTPUT_ENCODING,
        EXPORT_OUTPUT_BOM, EXPORT_OUTPUT_CLIPBOARD, EXPORT_COMPRESS, EXPORT_SINGLE_FILE, EXPORT_OPEN_FOLDER, EXPORT_DELETE_ON_FAILURE,
        EXPORT_CONFLICT, EXPORT_VALUE_FORMAT, EXPORT_LOB_EXTRACT, EXPORT_LOB_ENCODING, EXPORT_TIMESTAMP_PATTERN, EXPORT_SPLIT_FILES,
        EXPORT_MAX_FILE_SIZE);
    /**
     * The {@code producer} options of {@code @export} the wizard applies. The grid selection options (selected rows or
     * columns, fetched rows only) do not apply to a query that has not run.
     */
    static final Set<String> EXPORT_PRODUCER_OPTIONS = Set.of(DataTransferExtractPage.OPTION_FETCH_SIZE,
        DataTransferExtractPage.OPTION_OPEN_NEW_CONNECTIONS, DataTransferExtractPage.OPTION_QUERY_ROW_COUNT,
        DataTransferExtractPage.OPTION_EXTRACT_TYPE, DataTransferExtractPage.OPTION_SEGMENT_SIZE);

    /**
     * Options of an {@code @export} script command, checked by its handler ({@link SqlExportPragma}).
     *
     * @param processorProperties the format's properties, converted to their types
     * @param consumer            output options ({@link #EXPORT_CONSUMER_OPTIONS})
     * @param producer            source options ({@link #EXPORT_PRODUCER_OPTIONS})
     */
    record ExportCommand(
        @NotNull DataTransferProcessorDescriptor processor,
        @NotNull Map<String, Object> processorProperties,
        @NotNull Map<String, Object> consumer,
        @NotNull Map<String, Object> producer
    ) {
    }

    /**
     * Format properties edited in this session, by processor id (the SWT wizard keeps them in its dialog settings).
     */
    private static final Map<String, Map<String, Object>> processorPropertiesHistory = new HashMap<>();
    /**
     * The format property with the title of one report (XLSX): no wizard offers the title of an earlier export.
     */
    private static final String PROPERTY_TITLE = "title"; //$NON-NLS-1$
    /**
     * Those this wizard reads and writes: a copy when it edits a saved task or an @export command, whose options do not
     * become the defaults of a new export.
     */
    private Map<String, Map<String, Object>> editedProperties = processorPropertiesHistory;

    private static final String[] VARIABLES = {
        StreamTransferConsumer.VARIABLE_TABLE, StreamTransferConsumer.VARIABLE_TIMESTAMP, StreamTransferConsumer.VARIABLE_DATE,
        StreamTransferConsumer.VARIABLE_SCHEMA, StreamTransferConsumer.VARIABLE_DATASOURCE, StreamTransferConsumer.VARIABLE_INDEX
    };

    /**
     * A result of a query window that its query can read again.
     *
     * @param name      its tab's title, with the pin time of a pinned one: two runs can have results of the same name
     * @param filter    its grid's filter and server-side sort, applied to the query when it runs again, or null
     * @param orderNote why the exported rows are not in the grid's order (a sort done in the grid only), or null
     */
    record ResultSource(
        @NotNull String name,
        @NotNull DBSDataContainer container,
        @Nullable DBDDataFilter filter,
        @Nullable String orderNote
    ) {
    }

    /**
     * What only a result of a query has: its name in the export, and the catalog and schema its query runs in.
     */
    private static final class ResultOptions {
        @Nullable
        private final DBDDataFilter filter;
        @Nullable
        private final String orderNote;
        private String name;
        // The user gave the name here: it is used for a single result too
        private boolean named;
        @Nullable
        private String catalog;
        @Nullable
        private String schema;

        ResultOptions(@NotNull ResultSource source) {
            this.name = source.name();
            this.filter = source.filter() != null && source.filter().hasFilters() ? new DBDDataFilter(source.filter()) : null;
            this.orderNote = source.orderNote();
        }
    }

    /**
     * @param result null for a table or view
     */
    private record SourceItem(@NotNull DBSDataContainer container, boolean[] selected, @Nullable ResultOptions result) {
    }

    /**
     * A schema of the source database and its rows in the source list ({@code items} is null until they are read).
     */
    private static final class SchemaGroup {
        private final DBSObjectContainer schema;
        private final boolean system;
        @Nullable
        private List<SourceItem> items;

        SchemaGroup(@NotNull DBSObjectContainer schema, boolean system) {
            this.schema = schema;
            this.system = system;
        }
    }

    /**
     * The "Database" entry of the format list (copy the tables into a database instead of files).
     */
    private static final Object DATABASE_TARGET = new Object();

    private final List<SourceItem> sources = new ArrayList<>();
    /**
     * Opened for a database: its schemas, whose tables and views are listed under them; empty otherwise.
     */
    private final List<SchemaGroup> schemaGroups = new ArrayList<>();
    private boolean showSystemSchemas;
    /**
     * Opened as Copy Tables…: the destination is a database, the format page is not shown.
     */
    private final boolean copyOnly;
    /**
     * The copy pages; null for a query (see the class comment) or when the model has no database consumer.
     */
    @Nullable
    private final DatabaseCopyPages copy;
    private boolean toDatabase;
    /**
     * The sources are queries, not tables and views.
     */
    private final boolean fromQueries;
    private final DataTransferNodeDescriptor consumerNode;
    private final List<DataTransferProcessorDescriptor> processors;
    @Nullable
    private DataTransferProcessorDescriptor processor;
    @Nullable
    private PropertySourceCustom processorProperties;

    // Format settings
    private final ConnectionPropertiesTable propertiesTable = new ConnectionPropertiesTable(false);
    private final JComboBox<DBDDisplayFormat> valueFormatCombo = new JComboBox<>(DBDDisplayFormat.values());
    private final JComboBox<StreamConsumerSettings.LobExtractType> lobExtractCombo =
        new JComboBox<>(StreamConsumerSettings.LobExtractType.values());
    private final JComboBox<StreamConsumerSettings.LobEncoding> lobEncodingCombo =
        new JComboBox<>(StreamConsumerSettings.LobEncoding.values());
    /**
     * Null (the source connection's format) or a data format profile.
     */
    private final JComboBox<DBDDataFormatterProfile> profileCombo = new JComboBox<>();
    private final JLabel columnsLabel = new JLabel();
    /**
     * The exported columns of the sources whose columns were chosen (a source without one exports all its columns).
     */
    private final Map<DBSDataContainer, StreamMappingContainer> columnMappings = new HashMap<>();
    private final DataTransferExtractPage extractPage;

    // Output
    private final JTextField folderField = new JTextField(30);
    private final JTextField patternField = new JTextField(30);
    private final JComboBox<String> encodingCombo = new JComboBox<>();
    private final JCheckBox bomCheck = new JCheckBox(ToolsMessages.export_output_bom);
    private final JCheckBox singleFileCheck = new JCheckBox(ToolsMessages.export_output_single_file);
    private final JCheckBox compressCheck = new JCheckBox(ToolsMessages.export_output_compress);
    private final JCheckBox clipboardCheck = new JCheckBox(ToolsMessages.export_output_clipboard);
    private final JComboBox<StreamConsumerSettings.DataFileConflictBehavior> conflictCombo =
        new JComboBox<>(StreamConsumerSettings.DataFileConflictBehavior.values());
    private final JCheckBox openFolderCheck = new JCheckBox(ToolsMessages.export_output_open_folder);
    // The model's "execute process" step (ExecuteCommandEventProcessor); not remembered between exports
    private final JCheckBox runCommandCheck = new JCheckBox(ToolsMessages.export_output_run_command);
    private final JTextField commandField = new JTextField(30);
    private final JTextField workingDirectoryField = new JTextField(30);
    private final JTextField timestampField = new JTextField(20);
    private final JCheckBox splitCheck = new JCheckBox(TransferOptionsMessages.output_split);
    private final JSpinner maxSizeSpinner = new JSpinner(new SpinnerNumberModel(Long.valueOf(1), Long.valueOf(1), Long.valueOf(Long.MAX_VALUE),
        Long.valueOf(1_000_000)));
    /**
     * Options of the {@code @export} command the wizard was opened for, or null.
     */
    @Nullable
    private final ExportCommand exportCommand;

    private DataExportWizard(
        @Nullable Window owner,
        @NotNull List<DBSDataContainer> containers,
        @NotNull Set<DBSDataContainer> selected,
        @Nullable List<ResultSource> results,
        boolean copyOnly,
        @Nullable ObjectExplorerPanel.QueryWindows queryWindows,
        @Nullable List<DataTransferObjects.SchemaTables> schemas,
        @Nullable ExportCommand exportCommand,
        @Nullable ResultSetFetchedRows fetchedRows
    ) {
        super(owner, copyOnly ? DbCopyMessages.copy_title : ToolsMessages.export_title);
        this.fromQueries = results != null;
        this.exportCommand = exportCommand;
        this.copyOnly = copyOnly;
        processorPropertiesHistory.values().forEach(properties -> properties.remove(PROPERTY_TITLE));
        Map<DBSDataContainer, SourceItem> items = new HashMap<>();
        for (int i = 0; i < containers.size(); i++) {
            DBSDataContainer container = containers.get(i);
            ResultOptions result = results == null ? null : new ResultOptions(results.get(i));
            if (result != null && container instanceof SQLQueryContainer query) {
                readContextDefaults(query, result);
            }
            SourceItem item = new SourceItem(container, new boolean[]{selected.contains(container)}, result);
            sources.add(item);
            items.put(container, item);
        }
        if (schemas != null) {
            for (DataTransferObjects.SchemaTables schema : schemas) {
                SchemaGroup group = new SchemaGroup(schema.schema(), schema.system());
                if (schema.tables() != null) {
                    group.items = new ArrayList<>();
                    for (DBSDataContainer table : schema.tables()) {
                        group.items.add(items.get(table));
                    }
                }
                schemaGroups.add(group);
            }
        }
        DataTransferRegistry registry = DataTransferRegistry.getInstance();
        consumerNode = registry.getNodeByType(StreamTransferConsumer.class);
        List<DBSObject> sourceObjects = new ArrayList<>(containers);
        processors = consumerNode == null ? List.of() : new ArrayList<>(consumerNode.getAvailableProcessors(sourceObjects));
        // By name: processors of several plugins (XLSX comes from data.office) form one alphabetical list
        processors.sort(Comparator.comparing(DataTransferProcessorDescriptor::getName, String.CASE_INSENSITIVE_ORDER));
        String lastFormat = getPreferences().getString(PREF_FORMAT);
        for (DataTransferProcessorDescriptor descriptor : processors) {
            if (processor == null || descriptor.getId().equals(lastFormat)) {
                processor = descriptor;
            }
        }
        if (exportCommand != null) {
            // The command's format with its properties over the format's defaults (not the ones edited in this session)
            processor = exportCommand.processor();
            editedProperties = new HashMap<>(processorPropertiesHistory);
            processorProperties = new PropertySourceCustom(processor.getProperties(), exportCommand.processorProperties());
        }
        DataTransferNodeDescriptor databaseNode = !fromQueries ? DatabaseCopyPages.findConsumerNode(containers) : null;
        DBPDataSource sourceDataSource = containers.isEmpty() ? null : containers.getFirst().getDataSource();
        copy = databaseNode == null ? null : new DatabaseCopyPages(this, databaseNode, this::getSelectedSources, () -> toDatabase,
            queryWindows, sourceDataSource == null ? null : sourceDataSource.getContainer());
        toDatabase = copyOnly && copy != null;
        // A copy reads tables at once only when it also writes them with their own connections
        extractPage = new DataTransferExtractPage(this::getSelectedCount, () -> !toDatabase || copy == null || copy.isNewTargetConnection(),
            fetchedRows, () -> fetchedRows != null && isOnlySelected(fetchedRows.getQueryContainer()), this::refreshSteps);
        List<Page> pages = new ArrayList<>(List.of(new SourcePage(), new FormatPage(), extractPage));
        if (copy != null) {
            pages.addAll(copy.createPages());
        }
        pages.addAll(List.of(new FormatSettingsPage(), new OutputPage(), new SummaryPage()));
        if (exportCommand != null) {
            // After the pages: they put the remembered values into the fields first
            applyExportCommandFields(exportCommand.consumer());
            extractPage.applyCommandOptions(exportCommand.producer());
        }
        initWizard(pages);
    }

    //////////////////////////////////////////////////////////
    // Entry points

    /**
     * Whether Object Explorer can export from this object: a table or view, a container of them, or a database that
     * holds schemas (its tables and views are listed by schema).
     */
    static boolean canExport(@Nullable DBSObject object) {
        if (object instanceof DBSDataContainer && object instanceof DBSEntity) {
            return true;
        }
        return DataTransferObjects.isDataContainerParent(object) || DataTransferObjects.isSchemaContainer(object);
    }

    /**
     * Opens the wizard for an Object Explorer object: a table or view (its siblings are listed, it is checked),
     * or a schema, catalog or folder (all its tables and views are listed).
     *
     * @param queryWindows opens the copied tables when the "Database" destination is chosen
     */
    static void openForObject(@NotNull Component parent, @NotNull DBSObject object, @Nullable ObjectExplorerPanel.QueryWindows queryWindows) {
        open(parent, object, false, queryWindows);
    }

    /**
     * Opens the wizard to copy tables of an Object Explorer object into another connection or database (Copy Tables…):
     * the same sources as {@link #openForObject}, the destination is a database.
     */
    static void openForCopy(@NotNull Component parent, @NotNull DBSObject object, @Nullable ObjectExplorerPanel.QueryWindows queryWindows) {
        open(parent, object, true, queryWindows);
    }

    private static void open(@NotNull Component parent, @NotNull DBSObject object, boolean copyOnly, @Nullable ObjectExplorerPanel.QueryWindows queryWindows) {
        String title = copyOnly ? DbCopyMessages.copy_title : ToolsMessages.export_title;
        if (DataTransferObjects.isSchemaContainer(object) && object instanceof DBSObjectContainer database) {
            openForDatabase(parent, database, copyOnly, queryWindows, title);
            return;
        }
        DBSObject container;
        Set<DBSDataContainer> selected = new LinkedHashSet<>();
        if (object instanceof DBSDataContainer dataContainer && object instanceof DBSEntity) {
            selected.add(dataContainer);
            container = object.getParentObject() instanceof DBSObjectContainer parentContainer ? parentContainer : null;
        } else {
            container = DataTransferObjects.isDataContainerParent(object) ? object : null;
        }
        List<DBSDataContainer> containers;
        try {
            containers = container == null ? new ArrayList<>(selected)
                : ProgressDialog.runTask(title, monitor -> DataTransferObjects.readDataContainers(monitor, container));
        } catch (DBInterruptedException e) {
            return;
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(title,
                NLS.bind(ToolsMessages.export_error_read_tables, DBUtils.getObjectFullName(object, DBPEvaluationContext.UI)), e);
            return;
        }
        for (DBSDataContainer dataContainer : selected) {
            if (!containers.contains(dataContainer)) {
                containers.addFirst(dataContainer);
            }
        }
        if (containers.isEmpty()) {
            JOptionPane.showMessageDialog(parent, copyOnly ? DbCopyMessages.copy_error_nothing : ToolsMessages.export_error_nothing, title,
                JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        new DataExportWizard(SwingUtilities.getWindowAncestor(parent), containers, selected, null, copyOnly, queryWindows, null, null,
            null).open();
    }

    /**
     * Opens the wizard for a database that holds schemas: the tables and views of its schemas, grouped by schema
     * (system schemas are read when they are shown).
     */
    private static void openForDatabase(
        @NotNull Component parent,
        @NotNull DBSObjectContainer database,
        boolean copyOnly,
        @Nullable ObjectExplorerPanel.QueryWindows queryWindows,
        @NotNull String title
    ) {
        List<DataTransferObjects.SchemaTables> schemas;
        try {
            schemas = ProgressDialog.runTask(title, monitor -> DataTransferObjects.readSchemaTables(monitor, database));
        } catch (DBInterruptedException e) {
            return;
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(title,
                NLS.bind(ToolsMessages.export_error_read_tables, DBUtils.getObjectFullName(database, DBPEvaluationContext.UI)), e);
            return;
        }
        List<DBSDataContainer> containers = new ArrayList<>();
        for (DataTransferObjects.SchemaTables schema : schemas) {
            if (schema.tables() != null) {
                containers.addAll(schema.tables());
            }
        }
        if (containers.isEmpty()) {
            JOptionPane.showMessageDialog(parent, copyOnly ? DbCopyMessages.copy_error_nothing : ToolsMessages.export_error_nothing, title,
                JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        new DataExportWizard(SwingUtilities.getWindowAncestor(parent), containers, Set.of(), null, copyOnly, queryWindows, schemas, null,
            null).open();
    }

    /**
     * Whether the query of a result grid can be run again to export all its rows: one SELECT statement without INTO
     * or FOR UPDATE (re-running other statements would repeat their changes). The result of a batch is exported with the
     * statement that produced it; a batch result whose statement is not known can't be exported.
     */
    static boolean canExportQuery(@Nullable DBSDataContainer container) {
        return appliesExportQuery(container) && container.getDataSource() != null;
    }

    /**
     * {@link #canExportQuery} by what the query is, for the result grid's menu: also true when the query's data source
     * is not there now, as the statements can't be counted without it.
     */
    static boolean appliesExportQuery(@Nullable DBSDataContainer container) {
        if (!(container instanceof SQLQueryContainer queryContainer)
            || container instanceof SQLQueryDataContainer resultContainer && resultContainer.isWholeBatchOnly()) {
            return false;
        }
        SQLScriptElement element = queryContainer.getQuery();
        // isModifying: SELECT … INTO, data-changing CTEs (SelectMutationVisitor) and SELECT … FOR UPDATE
        if (!(element instanceof SQLQuery sqlQuery) || sqlQuery.getType() != SQLQueryType.SELECT || sqlQuery.isModifying()) {
            return false;
        }
        // A prefixed SELECT (SQLDialect.getStatementPrefixLength): the export's filter and order go around the dialect's
        // subquery form; without one the rewrite would lose the prefix
        if (!sqlQuery.hasSubqueryForm()) {
            return false;
        }
        // A GO batch of several statements is one query (SQLScriptBatches) and the type above is that of its first
        // statement only: count the statements so that "SELECT …; DELETE …" is not run again (@export takes the next
        // query as it is; a result's container has the statement of its result set only)
        DBPDataSource dataSource = container.getDataSource();
        return dataSource == null || SQLScriptParser.parseScript(dataSource, sqlQuery.getText()).size() == 1;
    }

    /**
     * Opens the wizard for the query of a result grid; the query runs again to export all rows, unless the user chooses
     * to export the grid's fetched rows.
     *
     * @param source      the grid's result; its filter is applied to the query as when the grid read it again
     *                    (SWT exports a result with its model's data filter)
     * @param fetchedRows the grid's rows and selection, offered on the source settings page, or null
     * @param others      the results of its query window, among them this one: they are listed, this one is checked
     */
    static void openForQuery(
        @NotNull Component parent,
        @NotNull ResultSource source,
        @Nullable ResultSetFetchedRows fetchedRows,
        @NotNull List<ResultSource> others
    ) {
        if (!canExportQuery(source.container())) {
            return;
        }
        // A result in a window of its own is not one of the query window's tabs
        List<ResultSource> results = others.stream().anyMatch(other -> other.container() == source.container()) ? others : List.of(source);
        // Containers of the same SQL text are equal, and a pinned result and the next run's have the same text
        Set<DBSDataContainer> checked = Collections.newSetFromMap(new IdentityHashMap<>());
        checked.add(source.container());
        new DataExportWizard(SwingUtilities.getWindowAncestor(parent), results.stream().map(ResultSource::container).toList(),
            checked, results, false, null, null, null, fetchedRows).open();
    }

    /**
     * Opens the wizard for the query that follows an {@code @export} command, with the command's format and options
     * (the command's handler checked them). The query runs in the export, not in the query window.
     */
    static void openForExportCommand(@Nullable Component parent, @NotNull DBSDataContainer container, @NotNull ExportCommand command) {
        if (!canExportQuery(container)) {
            return;
        }
        Window owner = parent == null ? null : parent instanceof Window window ? window : SwingUtilities.getWindowAncestor(parent);
        new DataExportWizard(owner, List.of(container), Set.of(container), createTaskResults(List.of(container), null), false, null, null,
            command, null).open();
    }

    /**
     * Opens the wizard for a saved export or copy task (Database Tasks > Edit) with the settings read from it
     * ({@link DataTransferWizard#loadTaskSettings}). Save updates the task; Finish runs it.
     * <ul>
     *     <li>Tables and views: listed with the other tables and views of their schema (as Export Data… on a table), the task's
     *     ones checked. Queries: the page of a query window's results, with the names the task has for them.</li>
     *     <li>Files: the task's format, format properties and output options go into the fields as the options of an
     *     {@code @export} command do ({@link ExportCommand}); its data format profile, exported columns and command after
     *     the export too.</li>
     *     <li>A database (Copy Tables): the task's settings and mappings become those of the copy pages
     *     ({@link DatabaseCopyPages#applyTask}).</li>
     * </ul>
     *
     * @return false when the task is not an export or a copy this wizard shows (another source or destination)
     */
    static boolean openForTask(
        @NotNull Component parent,
        @NotNull DBTTask task,
        @NotNull DataTransferSettings loaded,
        @Nullable ObjectExplorerPanel.QueryWindows queryWindows
    ) {
        List<DBSDataContainer> taskSources = new ArrayList<>();
        List<DatabaseTransferProducer> producers = new ArrayList<>();
        for (DataTransferPipe pipe : loaded.getDataPipes()) {
            if (!(pipe.getProducer() instanceof DatabaseTransferProducer producer) || !(producer.getDatabaseObject() instanceof DBSDataContainer source)) {
                return false;
            }
            producers.add(producer);
            taskSources.add(source);
        }
        DataTransferNodeDescriptor consumer = loaded.getConsumer();
        boolean toDatabase = consumer != null && consumer.getNodeClass() == DatabaseTransferConsumer.class;
        boolean toFiles = consumer != null && consumer.getNodeClass() == StreamTransferConsumer.class;
        if (producers.isEmpty() || !toDatabase && !toFiles) {
            return false;
        }
        Window owner = SwingUtilities.getWindowAncestor(parent);
        ExportCommand preset = toFiles ? createTaskPreset(loaded) : null;
        if (toFiles && preset == null) {
            return false;
        }
        DataExportWizard wizard;
        if (taskSources.getFirst() instanceof SQLQueryContainer) {
            if (toDatabase || !taskSources.stream().allMatch(DataExportWizard::canExportQuery)) {
                return false;
            }
            StreamConsumerSettings output = loaded.getNodeSettings(consumer) instanceof StreamConsumerSettings settings ? settings : null;
            wizard = new DataExportWizard(owner, taskSources, new LinkedHashSet<>(taskSources), createTaskResults(taskSources, output), false,
                null, null, preset, null);
            for (int i = 0; i < producers.size(); i++) {
                ResultOptions result = wizard.sources.get(i).result();
                if (result != null) {
                    // The query runs in the catalog and schema it was saved with
                    result.catalog = producers.get(i).getDefaultCatalog();
                    result.schema = producers.get(i).getDefaultSchema();
                    result.named = getTaskName(output, taskSources.get(i)) != null;
                }
            }
        } else {
            List<DBSDataContainer> containers = listTaskSources(parent, taskSources);
            if (containers == null) {
                return true;
            }
            wizard = new DataExportWizard(owner, containers, new LinkedHashSet<>(taskSources), null, toDatabase, queryWindows, null, preset,
                null);
        }
        if (toDatabase) {
            if (wizard.copy == null || !wizard.copy.applyTask(loaded, wizard.getSelectedSources())) {
                wizard.dispose();
                return false;
            }
            // A file task's source options come with the preset; a copy task's are put into the source settings page here
            wizard.extractPage.applyCommandOptions(getSourceOptions(loaded));
            wizard.editedProperties = new HashMap<>(processorPropertiesHistory);
        } else if (loaded.getNodeSettings(consumer) instanceof StreamConsumerSettings output) {
            wizard.applyTaskCommand(output);
            wizard.selectProfile(output.getFormatterProfile());
            output.getDataMappings().forEach((source, mapping) -> {
                if (mapping.getTargetName() == null || mapping.isComplete()) {
                    wizard.columnMappings.put(source, mapping);
                }
            });
        }
        wizard.extractPage.setJobCount(loaded.getMaxJobCount());
        wizard.setSavedTask(task);
        wizard.open();
        return true;
    }

    /**
     * The queries of a saved task or of an {@code @export} command, with the names the task has for them.
     */
    @NotNull
    private static List<ResultSource> createTaskResults(@NotNull List<DBSDataContainer> queries, @Nullable StreamConsumerSettings output) {
        List<ResultSource> results = new ArrayList<>();
        for (DBSDataContainer query : queries) {
            String name = getTaskName(output, query);
            results.add(new ResultSource(name != null ? name : NLS.bind(EditorMessages.editor_results_tab, results.size() + 1), query, null, null));
        }
        return results;
    }

    @Nullable
    private static String getTaskName(@Nullable StreamConsumerSettings output, @NotNull DBSDataContainer query) {
        StreamMappingContainer mapping = output == null ? null : output.getDataMapping(query);
        return mapping == null ? null : mapping.getTargetName();
    }

    /**
     * The tables and views of a saved task, with the other tables and views of their schema when they all have the same one.
     *
     * @return null when reading the schema was canceled
     */
    @Nullable
    private static List<DBSDataContainer> listTaskSources(@NotNull Component parent, @NotNull List<DBSDataContainer> taskSources) {
        DBSObject container = taskSources.getFirst().getParentObject();
        for (DBSDataContainer source : taskSources) {
            if (source.getParentObject() != container) {
                container = null;
                break;
            }
        }
        List<DBSDataContainer> containers = new ArrayList<>();
        if (container != null && DataTransferObjects.isDataContainerParent(container)) {
            DBSObject schema = container;
            try {
                containers.addAll(ProgressDialog.runTask(ToolsMessages.export_title, monitor -> DataTransferObjects.readDataContainers(monitor, schema)));
            } catch (DBInterruptedException e) {
                return null;
            } catch (DBException e) {
                // The task's own tables are enough to edit it
                DBWorkbench.getPlatformUI().showError(ToolsMessages.export_title,
                    NLS.bind(ToolsMessages.export_error_read_tables, DBUtils.getObjectFullName(schema, DBPEvaluationContext.UI)), e);
            }
        }
        for (DBSDataContainer source : taskSources.reversed()) {
            if (!containers.contains(source)) {
                containers.addFirst(source);
            }
        }
        return containers;
    }

    /**
     * The format, format properties and output and source options of a saved export to files, as the options of an
     * {@code @export} command; null if its format is not a format of the export.
     */
    @Nullable
    private static ExportCommand createTaskPreset(@NotNull DataTransferSettings loaded) {
        DataTransferProcessorDescriptor processor = loaded.getProcessor();
        DataTransferNodeDescriptor consumerNode = loaded.getConsumer();
        DataTransferNodeDescriptor producerNode = loaded.getProducer();
        if (processor == null || consumerNode == null || producerNode == null
            || !(loaded.getNodeSettings(consumerNode) instanceof StreamConsumerSettings output)) {
            return null;
        }
        Map<String, Object> properties = DataTransferObjects.convertProcessorProperties(processor, loaded.getProcessorProperties());
        Map<String, Object> outputSettings = new HashMap<>();
        output.saveSettings(outputSettings);
        outputSettings.keySet().retainAll(EXPORT_CONSUMER_OPTIONS);
        outputSettings.put(EXPORT_OPEN_FOLDER, output.hasEventProcessor(ShowInExplorerEventProcessor.ID));
        return new ExportCommand(processor, properties, outputSettings, getSourceOptions(loaded));
    }

    /**
     * The source options of a saved task ({@link #EXPORT_PRODUCER_OPTIONS}), for the source settings page.
     */
    @NotNull
    private static Map<String, Object> getSourceOptions(@NotNull DataTransferSettings loaded) {
        Map<String, Object> sourceSettings = new HashMap<>();
        DataTransferNodeDescriptor producerNode = loaded.getProducer();
        if (producerNode != null && loaded.getNodeSettings(producerNode) instanceof DatabaseProducerSettings producerSettings) {
            producerSettings.saveSettings(sourceSettings);
            sourceSettings.keySet().retainAll(EXPORT_PRODUCER_OPTIONS);
        }
        return sourceSettings;
    }

    /**
     * Shows the command a saved task runs after the export (its "execute process" step) in the output page's fields.
     */
    private void applyTaskCommand(@NotNull StreamConsumerSettings output) {
        // getEventProcessors, not getEventProcessorSettings: that one adds the step to the settings
        Map<String, Object> command = output.getEventProcessors().get(ExecuteCommandEventProcessor.ID);
        runCommandCheck.setSelected(command != null);
        if (command != null) {
            commandField.setText(CommonUtils.toString(command.get(ExecuteCommandEventProcessor.PROP_COMMAND)));
            workingDirectoryField.setText(CommonUtils.toString(command.get(ExecuteCommandEventProcessor.PROP_WORKING_DIRECTORY)));
        }
    }

    /**
     * Shows a saved task's data format profile in the profile list (null: the source connection's format). A named
     * profile of the task that the list does not have yet is added.
     */
    private void selectProfile(@Nullable DBDDataFormatterProfile profile) {
        if (profile != null && ((DefaultComboBoxModel<DBDDataFormatterProfile>) profileCombo.getModel()).getIndexOf(profile) < 0) {
            profileCombo.addItem(profile);
        }
        profileCombo.setSelectedItem(profile);
    }

    /**
     * Puts the {@code @export} output options that have a field on the pages into the fields, so the user sees them.
     */
    private void applyExportCommandFields(@NotNull Map<String, Object> consumer) {
        if (consumer.containsKey(EXPORT_OUTPUT_FOLDER)) {
            folderField.setText(CommonUtils.toString(consumer.get(EXPORT_OUTPUT_FOLDER)));
        }
        if (consumer.containsKey(EXPORT_OUTPUT_PATTERN)) {
            patternField.setText(CommonUtils.toString(consumer.get(EXPORT_OUTPUT_PATTERN)));
        }
        if (consumer.containsKey(EXPORT_OUTPUT_ENCODING)) {
            encodingCombo.setSelectedItem(CommonUtils.toString(consumer.get(EXPORT_OUTPUT_ENCODING)));
        }
        applyCheck(consumer, EXPORT_OUTPUT_BOM, bomCheck);
        applyCheck(consumer, EXPORT_OUTPUT_CLIPBOARD, clipboardCheck);
        applyCheck(consumer, EXPORT_COMPRESS, compressCheck);
        applyCheck(consumer, EXPORT_SINGLE_FILE, singleFileCheck);
        applyCheck(consumer, EXPORT_OPEN_FOLDER, openFolderCheck);
        if (consumer.containsKey(EXPORT_CONFLICT)) {
            conflictCombo.setSelectedItem(CommonUtils.valueOf(StreamConsumerSettings.DataFileConflictBehavior.class,
                CommonUtils.toString(consumer.get(EXPORT_CONFLICT)), (StreamConsumerSettings.DataFileConflictBehavior) conflictCombo.getSelectedItem()));
        }
        if (consumer.containsKey(EXPORT_VALUE_FORMAT)) {
            valueFormatCombo.setSelectedItem(DBDDisplayFormat.safeValueOf(CommonUtils.toString(consumer.get(EXPORT_VALUE_FORMAT))));
        }
        if (consumer.containsKey(EXPORT_LOB_EXTRACT)) {
            lobExtractCombo.setSelectedItem(CommonUtils.valueOf(StreamConsumerSettings.LobExtractType.class,
                CommonUtils.toString(consumer.get(EXPORT_LOB_EXTRACT)), (StreamConsumerSettings.LobExtractType) lobExtractCombo.getSelectedItem()));
        }
        if (consumer.containsKey(EXPORT_LOB_ENCODING)) {
            lobEncodingCombo.setSelectedItem(CommonUtils.valueOf(StreamConsumerSettings.LobEncoding.class,
                CommonUtils.toString(consumer.get(EXPORT_LOB_ENCODING)), (StreamConsumerSettings.LobEncoding) lobEncodingCombo.getSelectedItem()));
        }
        if (consumer.containsKey(EXPORT_TIMESTAMP_PATTERN)) {
            timestampField.setText(CommonUtils.toString(consumer.get(EXPORT_TIMESTAMP_PATTERN)));
        }
        applyCheck(consumer, EXPORT_SPLIT_FILES, splitCheck);
        if (consumer.containsKey(EXPORT_MAX_FILE_SIZE)) {
            maxSizeSpinner.setValue(Math.max(1, CommonUtils.toLong(consumer.get(EXPORT_MAX_FILE_SIZE), getMaxFileSize())));
        }
    }

    private static void applyCheck(@NotNull Map<String, Object> options, @NotNull String key, @NotNull JCheckBox check) {
        if (options.containsKey(key)) {
            check.setSelected(CommonUtils.toBoolean(options.get(key)));
        }
    }

    /**
     * The grid's filter and sort applied to the exported query, as SQL ("WHERE …", "ORDER BY …"); empty without one.
     */
    @NotNull
    private static List<String> describeQueryFilter(@NotNull SourceItem item) {
        List<String> lines = new ArrayList<>();
        DBDDataFilter queryFilter = item.result() == null ? null : item.result().filter;
        DBPDataSource dataSource = item.container().getDataSource();
        if (queryFilter == null || dataSource == null) {
            return lines;
        }
        try {
            if (queryFilter.hasConditions()) {
                StringBuilder where = new StringBuilder();
                SQLUtils.appendConditionString(queryFilter, dataSource, null, where, true);
                lines.add("WHERE " + where);
            }
            if (queryFilter.hasOrdering()) {
                StringBuilder order = new StringBuilder();
                SQLUtils.appendOrderString(queryFilter, dataSource, null, false, order);
                lines.add("ORDER BY " + order);
            }
        } catch (DBException e) {
            lines.add(NLS.bind(ToolsMessages.export_filter_line, CommonUtils.notEmpty(queryFilter.getWhere())));
        }
        return lines;
    }

    /**
     * The new connection of the export starts where the statement of the result ran: the editor's session may have moved
     * since. A query without a result (not run in the editor) starts in the editor's default catalog and schema.
     */
    private static void readContextDefaults(@NotNull SQLQueryContainer queryContainer, @NotNull ResultOptions result) {
        DBCCachedContextDefaults place = queryContainer instanceof SQLQueryDataContainer container ? container.getResultPlace() : null;
        if (place != null) {
            result.catalog = place.catalogName();
            result.schema = place.schemaName();
            return;
        }
        DBCExecutionContext context = queryContainer instanceof DBPContextProvider provider ? provider.getExecutionContext() : null;
        DBCExecutionContextDefaults<?, ?> defaults = context == null ? null : context.getContextDefaults();
        if (defaults != null) {
            result.catalog = defaults.getDefaultCatalog() == null ? null : defaults.getDefaultCatalog().getName();
            result.schema = defaults.getDefaultSchema() == null ? null : defaults.getDefaultSchema().getName();
        }
    }

    //////////////////////////////////////////////////////////
    // Transfer

    @Nullable
    @Override
    protected DataTransferSettings prepareTransfer(boolean run) {
        DataTransferSettings settings = toDatabase ? copy == null ? null : copy.prepareTransfer(run) : prepareExport(run);
        if (settings == null) {
            return null;
        }
        try {
            extractPage.apply(settings);
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(getTitle(), ToolsMessages.export_error_configure, e);
            return null;
        }
        return settings;
    }

    /**
     * The settings of an export to files, or null if it can't start.
     */
    @Nullable
    private DataTransferSettings prepareExport(boolean run) {
        if (consumerNode == null || processor == null || processorProperties == null) {
            return null;
        }
        // The grid's fetched rows: the query is not run again, so its filter is not passed either
        ResultSetFetchedRows fetchedRows = extractPage.getFetchedRows();
        List<DatabaseTransferProducer> producers = new ArrayList<>();
        Map<DBSDataContainer, StreamMappingContainer> mappings = new LinkedHashMap<>();
        for (SourceItem item : sources) {
            if (item.selected()[0]) {
                ResultOptions result = item.result();
                DBSDataContainer source = fetchedRows != null ? fetchedRows : item.container();
                DatabaseTransferProducer producer = new DatabaseTransferProducer(source,
                    fetchedRows != null || result == null ? null : result.filter);
                if (result != null) {
                    producer.setDefaultCatalog(result.catalog);
                    producer.setDefaultSchema(result.schema);
                }
                producers.add(producer);
                // The columns chosen for the query are also those of its grid's rows (the export looks them up by its source)
                StreamMappingContainer mapping = columnMappings.get(item.container());
                if (result != null && (result.named || getSelectedCount() > 1)) {
                    mapping = mapping == null ? new StreamMappingContainer(item.container()) : new StreamMappingContainer(mapping);
                    mapping.setTargetName(result.name);
                }
                if (mapping != null) {
                    mappings.put(source, mapping);
                }
            }
        }
        DataTransferSettings settings = createSettings(producers, null, true);
        settings.selectConsumer(consumerNode, processor, true);
        Map<String, Object> properties = processorProperties.getPropertiesWithDefaults();
        settings.setProcessorProperties(properties);
        editedProperties.put(processor.getId(), new HashMap<>(processorProperties.getPropertyValues()));

        if (!(settings.getNodeSettings(consumerNode) instanceof StreamConsumerSettings output)) {
            return null;
        }
        output.setValueFormat((DBDDisplayFormat) valueFormatCombo.getSelectedItem());
        output.setLobExtractType((StreamConsumerSettings.LobExtractType) lobExtractCombo.getSelectedItem());
        output.setLobEncoding((StreamConsumerSettings.LobEncoding) lobEncodingCombo.getSelectedItem());
        output.setOutputClipboard(isClipboardOutput());
        output.setOutputFolder(folderField.getText().trim());
        output.setOutputFilePattern(patternField.getText().trim());
        output.setOutputEncoding(getEncoding());
        output.setOutputEncodingBOM(bomCheck.isSelected() && bomCheck.isEnabled());
        output.setUseSingleFile(singleFileCheck.isSelected() && singleFileCheck.isEnabled());
        output.setCompressResults(compressCheck.isSelected() && compressCheck.isEnabled());
        output.setDataFileConflictBehavior((StreamConsumerSettings.DataFileConflictBehavior) conflictCombo.getSelectedItem());
        output.setBlobFileConflictBehavior(StreamConsumerSettings.BlobFileConflictBehavior.PATCHNAME);
        output.setOutputTimestampPattern(timestampField.getText().trim());
        output.setSplitOutFiles(splitCheck.isSelected() && splitCheck.isEnabled());
        output.setMaxOutFileSize(getMaxFileSize());
        output.setFormatterProfile((DBDDataFormatterProfile) profileCombo.getSelectedItem());
        output.getDataMappings().putAll(mappings);
        if (openFolderCheck.isSelected() && !isClipboardOutput()) {
            output.getEventProcessorSettings(ShowInExplorerEventProcessor.ID);
        }
        if (isRunCommand()) {
            // Only stored here: the step asks for approval every time it runs (ExecuteCommandEventProcessor)
            Map<String, Object> command = output.getEventProcessorSettings(ExecuteCommandEventProcessor.ID);
            command.put(ExecuteCommandEventProcessor.PROP_COMMAND, commandField.getText().trim());
            String workingDirectory = workingDirectoryField.getText().trim();
            if (!workingDirectory.isEmpty()) {
                command.put(ExecuteCommandEventProcessor.PROP_WORKING_DIRECTORY, workingDirectory);
            }
        }
        if (run && exportCommand == null) {
            saveOutputPreferences();
        }
        return settings;
    }

    @Nullable
    @Override
    protected String getTaskSaveProblem() {
        // Called by the base class before this class has made its pages
        String extractProblem = extractPage == null ? null : extractPage.getTaskSaveProblem();
        if (extractProblem != null) {
            return extractProblem;
        }
        // The model saves a producer's filter but does not read it back (DatabaseTransferProducer.ObjectSerializer)
        boolean filtered = extractPage != null
            && sources.stream().anyMatch(item -> item.selected()[0] && item.result() != null && item.result().filter != null);
        if (filtered) {
            return DatabaseTasksMessages.tasks_save_filter;
        }
        String parameter = findParameterWithTwoValues();
        return parameter != null ? NLS.bind(DatabaseTasksMessages.tasks_save_parameter, parameter) : null;
    }

    /**
     * The name of a parameter that two of the chosen queries have with different values: a task keeps one value by name.
     */
    @Nullable
    private String findParameterWithTwoValues() {
        Map<String, String> values = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (SourceItem item : sources) {
            if (item.selected()[0] && item.container() instanceof SQLQueryDataContainer query) {
                for (Map.Entry<String, String> parameter : query.getParameterValues().entrySet()) {
                    String other = values.putIfAbsent(parameter.getKey(), parameter.getValue());
                    if (other != null && !other.equals(parameter.getValue())) {
                        return parameter.getKey();
                    }
                }
            }
        }
        return null;
    }

    @NotNull
    @Override
    protected String describeSource(@NotNull DataTransferPipe pipe) {
        return pipe.getProducer() == null ? "?" : GeneralUtils.truncateText(pipe.getProducer().getObjectName(), 200);
    }

    @NotNull
    @Override
    protected String describeTarget(@NotNull DataTransferPipe pipe) {
        if (toDatabase && copy != null) {
            return copy.describeTarget(pipe);
        }
        if (isClipboardOutput()) {
            return ToolsMessages.export_target_clipboard;
        }
        return folderField.getText().trim();
    }

    @Nullable
    @Override
    protected String describeResult(@NotNull DataTransferPipe pipe) {
        if (toDatabase && copy != null) {
            // A new table has its final name now
            return copy.describeTarget(pipe);
        }
        if (pipe.getConsumer() instanceof StreamTransferConsumer consumer && !consumer.getOutputFiles().isEmpty()) {
            return consumer.getOutputFiles().stream().map(Path::toString).reduce((a, b) -> a + ", " + b).orElse(null);
        }
        return null;
    }

    @Override
    protected void transferSucceeded() {
        if (toDatabase && copy != null) {
            copy.transferSucceeded();
        }
    }

    private long getMaxFileSize() {
        return ((Number) maxSizeSpinner.getValue()).longValue();
    }

    private boolean isClipboardOutput() {
        return clipboardCheck.isSelected() && clipboardCheck.isEnabled();
    }

    /**
     * Whether a command runs after the export: an export to files only, as the SWT output page offered it.
     */
    private boolean isRunCommand() {
        return runCommandCheck.isSelected() && !isClipboardOutput();
    }

    @NotNull
    private String getEncoding() {
        Object selected = encodingCombo.getEditor().getItem();
        String encoding = selected == null ? "" : selected.toString().trim();
        return encoding.isEmpty() ? GeneralUtils.getDefaultFileEncoding() : encoding;
    }

    private int getSelectedCount() {
        int count = 0;
        for (SourceItem item : sources) {
            if (item.selected()[0]) {
                count++;
            }
        }
        return count;
    }

    /**
     * Whether the export has this very source and no other one.
     */
    private boolean isOnlySelected(@NotNull DBSDataContainer source) {
        List<DBSDataContainer> selected = getSelectedSources();
        return selected.size() == 1 && selected.getFirst() == source;
    }

    @NotNull
    private List<DBSDataContainer> getSelectedSources() {
        List<DBSDataContainer> selected = new ArrayList<>();
        for (SourceItem item : sources) {
            if (item.selected()[0]) {
                selected.add(item.container());
            }
        }
        return selected;
    }

    @NotNull
    private static DBPPreferenceStore getPreferences() {
        return ChromiteSwingActivator.getInstance().getPreferences();
    }

    private void saveOutputPreferences() {
        DBPPreferenceStore preferences = getPreferences();
        preferences.setValue(PREF_FOLDER, folderField.getText().trim());
        preferences.setValue(PREF_PATTERN, patternField.getText().trim());
        preferences.setValue(PREF_ENCODING, getEncoding());
        preferences.setValue(PREF_BOM, bomCheck.isSelected());
        preferences.setValue(PREF_OPEN_FOLDER, openFolderCheck.isSelected());
        if (processor != null) {
            preferences.setValue(PREF_FORMAT, processor.getId());
        }
        PrefUtils.savePreferenceStore(preferences);
    }

    //////////////////////////////////////////////////////////
    // Pages

    /**
     * Source tables and views with check boxes (SSMS "Select Source Tables and Views"), or the query of a grid: with other
     * results in its query window, a list of them above the query of the selected one.
     */
    private final class SourcePage implements Page {
        private final JPanel panel = new JPanel(new BorderLayout(0, 8));
        private final SourceTableModel model = new SourceTableModel();

        SourcePage() {
            if (fromQueries) {
                panel.add(DataTransferObjects.createNote(ToolsMessages.export_source_query_note), BorderLayout.NORTH);
                panel.add(sources.size() == 1 ? createQueryPanel(sources.getFirst()) : createResultsPanel(), BorderLayout.CENTER);
                return;
            }
            JTable table = new JTable(model);
            table.setFillsViewportHeight(true);
            table.getTableHeader().setReorderingAllowed(false);
            table.getColumnModel().getColumn(0).setMaxWidth(40);
            table.getColumnModel().getColumn(1).setPreferredWidth(320);
            table.getColumnModel().getColumn(1).setCellRenderer(
                schemaGroups.isEmpty() ? new DataTransferObjects.ObjectRenderer() : new GroupedObjectRenderer());
            JButton selectAll = new JButton(ToolsMessages.export_source_select_all);
            selectAll.addActionListener(e -> model.setAll(true));
            JButton deselectAll = new JButton(ToolsMessages.export_source_deselect_all);
            deselectAll.addActionListener(e -> model.setAll(false));
            JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            buttons.add(selectAll);
            buttons.add(deselectAll);
            panel.add(new JScrollPane(table), BorderLayout.CENTER);
            if (!schemaGroups.isEmpty()) {
                panel.add(DataTransferObjects.createNote(DbCopyMessages.dbnode_source_note), BorderLayout.NORTH);
                if (schemaGroups.stream().anyMatch(group -> group.system)) {
                    JCheckBox systemCheck = new JCheckBox(DbCopyMessages.dbnode_source_show_system);
                    systemCheck.addActionListener(e -> {
                        if (!showSystemSchemas(systemCheck.isSelected())) {
                            systemCheck.setSelected(false);
                        }
                        model.fireTableDataChanged();
                    });
                    buttons.add(Box.createHorizontalStrut(12));
                    buttons.add(systemCheck);
                }
            }
            panel.add(buttons, BorderLayout.SOUTH);
        }

        /**
         * The query of a result, with the filter and the order of its grid.
         */
        @NotNull
        private static JPanel createQueryPanel(@NotNull SourceItem item) {
            JPanel queryPanel = new JPanel(new BorderLayout(0, 8));
            SQLScriptElement element = item.container() instanceof SQLQueryContainer query ? query.getQuery() : null;
            JTextArea text = new JTextArea(CommonUtils.notEmpty(element == null ? null : element.getText()));
            text.setEditable(false);
            text.setLineWrap(true);
            text.putClientProperty(FlatClientProperties.STYLE_CLASS, "monospaced"); //$NON-NLS-1$
            queryPanel.add(new JScrollPane(text), BorderLayout.CENTER);
            List<String> filterLines = describeQueryFilter(item);
            String orderNote = item.result() == null ? null : item.result().orderNote;
            if (!filterLines.isEmpty() || orderNote != null) {
                JPanel notes = new JPanel(new GridLayout(0, 1, 0, 4));
                if (!filterLines.isEmpty()) {
                    notes.add(DataTransferObjects.createNote(NLS.bind(ToolsMessages.export_source_filter_note, String.join(" ", filterLines))));
                }
                if (orderNote != null) {
                    notes.add(DataTransferObjects.createNote(orderNote));
                }
                queryPanel.add(notes, BorderLayout.SOUTH);
            }
            return queryPanel;
        }

        @NotNull
        private JComponent createResultsPanel() {
            JTable table = new JTable(new ResultTableModel());
            table.setFillsViewportHeight(true);
            table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            table.putClientProperty("terminateEditOnFocusLost", true); //$NON-NLS-1$
            table.getTableHeader().setReorderingAllowed(false);
            table.getColumnModel().getColumn(0).setMaxWidth(40);
            table.getColumnModel().getColumn(1).setPreferredWidth(160);
            table.getColumnModel().getColumn(2).setPreferredWidth(400);
            JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(table), new JPanel());
            split.setResizeWeight(0.5);
            table.getSelectionModel().addListSelectionListener(e -> {
                if (!e.getValueIsAdjusting() && table.getSelectedRow() >= 0) {
                    int divider = split.getDividerLocation();
                    split.setBottomComponent(createQueryPanel(sources.get(table.getSelectedRow())));
                    split.setDividerLocation(divider);
                }
            });
            for (int i = 0; i < sources.size(); i++) {
                if (sources.get(i).selected()[0]) {
                    table.setRowSelectionInterval(i, i);
                    break;
                }
            }
            return split;
        }

        @NotNull
        @Override
        public String getTitle() {
            return !fromQueries ? ToolsMessages.export_source_tables_title
                : sources.size() == 1 ? ToolsMessages.export_source_query_title : ToolsMessages.export_source_results_title;
        }

        @NotNull
        @Override
        public String getDescription() {
            return fromQueries && sources.size() > 1 ? ToolsMessages.export_source_results_description
                : fromQueries ? ToolsMessages.export_source_query_description
                : copyOnly ? DbCopyMessages.copy_source_description : ToolsMessages.export_source_tables_description;
        }

        @NotNull
        @Override
        public JComponent getComponent() {
            return panel;
        }

        @Nullable
        @Override
        public String leave() {
            return getSelectedCount() > 0 ? null
                : fromQueries ? ToolsMessages.export_source_error_no_result : ToolsMessages.export_source_error_none;
        }
    }

    /**
     * The results of a query window: checked or not, the name (of the sheet or file), the statement.
     */
    private final class ResultTableModel extends AbstractTableModel {
        private final String[] columns = {"", ToolsMessages.export_source_column_name, ToolsMessages.export_source_column_source};

        @Override
        public int getRowCount() {
            return sources.size();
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
        public Class<?> getColumnClass(int columnIndex) {
            return columnIndex == 0 ? Boolean.class : String.class;
        }

        @Override
        public boolean isCellEditable(int rowIndex, int columnIndex) {
            return columnIndex < 2;
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            SourceItem item = sources.get(rowIndex);
            return switch (columnIndex) {
                case 0 -> item.selected()[0];
                case 1 -> item.result() == null ? "" : item.result().name;
                default -> GeneralUtils.truncateText(item.container().getName().strip().replaceAll("\\s+", " "), 200);
            };
        }

        @Override
        public void setValueAt(Object value, int rowIndex, int columnIndex) {
            SourceItem item = sources.get(rowIndex);
            if (columnIndex == 0) {
                item.selected()[0] = Boolean.TRUE.equals(value);
                // A result with a filter can't be saved in a task
                refreshSteps();
            } else if (item.result() != null) {
                String name = CommonUtils.toString(value).strip();
                if (!name.isEmpty() && !name.equals(item.result().name)) {
                    item.result().name = name;
                    item.result().named = true;
                }
            }
        }
    }

    /**
     * The tables and views of a database's schemas are read when the system schemas are shown; they are hidden (and
     * unchecked, so that they are not exported) again with the check box.
     *
     * @return false if the reading was canceled or failed
     */
    private boolean showSystemSchemas(boolean show) {
        if (!show) {
            for (SchemaGroup group : schemaGroups) {
                if (group.system && group.items != null) {
                    group.items.forEach(item -> item.selected()[0] = false);
                }
            }
            showSystemSchemas = false;
            return true;
        }
        List<SchemaGroup> unread = new ArrayList<>();
        for (SchemaGroup group : schemaGroups) {
            if (group.system && group.items == null) {
                unread.add(group);
            }
        }
        if (!unread.isEmpty()) {
            List<List<DBSDataContainer>> tables;
            try {
                tables = ProgressDialog.runTask(getTitle(), monitor -> {
                    List<List<DBSDataContainer>> result = new ArrayList<>();
                    for (SchemaGroup group : unread) {
                        result.add(DataTransferObjects.readSchema(monitor, group.schema));
                    }
                    return result;
                });
            } catch (DBInterruptedException e) {
                return false;
            } catch (DBException e) {
                DBWorkbench.getPlatformUI().showError(getTitle(), DbCopyMessages.dbnode_error_read_system, e);
                return false;
            }
            for (int i = 0; i < unread.size(); i++) {
                List<SourceItem> items = new ArrayList<>();
                for (DBSDataContainer table : tables.get(i)) {
                    SourceItem item = new SourceItem(table, new boolean[]{false}, null);
                    sources.add(item);
                    items.add(item);
                }
                unread.get(i).items = items;
            }
        }
        showSystemSchemas = true;
        return true;
    }

    /**
     * The checked tables and views, or for a database its schemas, each followed by its tables and views (the
     * schema's check box checks them all). Schemas without tables and hidden system schemas have no rows.
     */
    private final class SourceTableModel extends AbstractTableModel {
        private final String[] columns = {"", ToolsMessages.export_source_column_source, ToolsMessages.export_source_column_type};
        /**
         * {@link SourceItem}s and, for a database, {@link SchemaGroup} headers.
         */
        private final List<Object> rows = new ArrayList<>();

        SourceTableModel() {
            updateRows();
        }

        private void updateRows() {
            rows.clear();
            if (schemaGroups.isEmpty()) {
                rows.addAll(sources);
                return;
            }
            for (SchemaGroup group : schemaGroups) {
                if (group.items != null && !group.items.isEmpty() && (!group.system || showSystemSchemas)) {
                    rows.add(group);
                    rows.addAll(group.items);
                }
            }
        }

        @Override
        public void fireTableDataChanged() {
            updateRows();
            super.fireTableDataChanged();
        }

        void setAll(boolean selected) {
            for (Object row : rows) {
                if (row instanceof SourceItem item) {
                    item.selected()[0] = selected;
                }
            }
            fireTableDataChanged();
        }

        @Override
        public int getRowCount() {
            return rows.size();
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
        public Class<?> getColumnClass(int columnIndex) {
            return columnIndex == 0 ? Boolean.class : Object.class;
        }

        @Override
        public boolean isCellEditable(int rowIndex, int columnIndex) {
            return columnIndex == 0;
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            if (rows.get(rowIndex) instanceof SchemaGroup group) {
                List<SourceItem> items = group.items == null ? List.of() : group.items;
                long checked = items.stream().filter(item -> item.selected()[0]).count();
                return switch (columnIndex) {
                    case 0 -> checked == items.size();
                    case 1 -> group;
                    default -> NLS.bind(DbCopyMessages.dbnode_source_checked, checked, items.size());
                };
            }
            SourceItem item = (SourceItem) rows.get(rowIndex);
            return switch (columnIndex) {
                case 0 -> item.selected()[0];
                case 1 -> item.container();
                default -> item.container() instanceof DBSEntity entity ? entity.getEntityType().getName() : "";
            };
        }

        @Override
        public void setValueAt(Object value, int rowIndex, int columnIndex) {
            if (columnIndex != 0) {
                return;
            }
            boolean checked = Boolean.TRUE.equals(value);
            if (rows.get(rowIndex) instanceof SchemaGroup group) {
                List<SourceItem> items = group.items == null ? List.of() : group.items;
                items.forEach(item -> item.selected()[0] = checked);
                fireTableRowsUpdated(rowIndex, rowIndex + items.size());
                return;
            }
            ((SourceItem) rows.get(rowIndex)).selected()[0] = checked;
            // The schema row above shows how many of its tables are checked
            for (int header = rowIndex - 1; header >= 0; header--) {
                if (rows.get(header) instanceof SchemaGroup) {
                    fireTableRowsUpdated(header, rowIndex);
                    break;
                }
            }
        }
    }

    /**
     * A schema row in bold, its tables and views indented under it with their own name (the schema is the row above).
     */
    private static final class GroupedObjectRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
            super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            if (value instanceof SchemaGroup group) {
                setText(UiHtml.own("<html><b>" + escape(group.schema.getName()) + "</b></html>")); //$NON-NLS-1$ //$NON-NLS-2$
                setIcon(NodeIcons.getIcon(DBValueFormatting.getObjectImage(group.schema)));
                setBorder(BorderFactory.createEmptyBorder(0, 4, 0, 0));
            } else if (value instanceof DBSObject object) {
                setText(object.getName());
                setIcon(NodeIcons.getIcon(DBValueFormatting.getObjectImage(object)));
                setBorder(BorderFactory.createEmptyBorder(0, 24, 0, 0));
            }
            return this;
        }
    }

    /**
     * Export format (SSMS "Choose a Destination"): a database (copy, if the model has a database consumer for the
     * sources) and the processors registered for the stream consumer.
     */
    private final class FormatPage implements Page {
        private final JPanel panel = new JPanel(new BorderLayout(0, 8));
        private final JList<Object> list = new JList<>();

        FormatPage() {
            DefaultListModel<Object> formats = new DefaultListModel<>();
            if (copy != null) {
                formats.addElement(DATABASE_TARGET);
            }
            processors.forEach(formats::addElement);
            list.setModel(formats);
            list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            list.setCellRenderer(new DefaultListCellRenderer() {
                @Override
                public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                    super.getListCellRendererComponent(l, value, index, isSelected, cellHasFocus);
                    if (value instanceof DataTransferProcessorDescriptor descriptor) {
                        setText(UiHtml.own("<html><b>" + escape(descriptor.getName()) + "</b>&nbsp;&nbsp;"
                            + escape(CommonUtils.notEmpty(descriptor.getDescription())) + "</html>"));
                        setIcon(NodeIcons.getIcon(descriptor.getIcon()));
                        setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
                    } else if (value == DATABASE_TARGET) {
                        setText(UiHtml.own("<html><b>" + escape(DbCopyMessages.format_database) + "</b>&nbsp;&nbsp;"
                            + escape(DbCopyMessages.format_database_description) + "</html>"));
                        setIcon(NodeIcons.getIcon(DBIcon.TREE_DATABASE));
                        setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
                    }
                    return this;
                }
            });
            list.setSelectedValue(toDatabase ? DATABASE_TARGET : processor, true);
            list.addListSelectionListener(e -> {
                if (e.getValueIsAdjusting()) {
                    return;
                }
                Object selected = list.getSelectedValue();
                if (selected instanceof DataTransferProcessorDescriptor descriptor) {
                    toDatabase = false;
                    setProcessor(descriptor);
                } else if (selected == DATABASE_TARGET) {
                    toDatabase = true;
                }
                // The following steps differ for files and a database
                refreshSteps();
            });
            panel.add(new JScrollPane(list), BorderLayout.CENTER);
        }

        @Override
        public boolean isApplicable() {
            return !copyOnly;
        }

        @NotNull
        @Override
        public String getTitle() {
            return ToolsMessages.export_format_title;
        }

        @NotNull
        @Override
        public String getDescription() {
            return ToolsMessages.export_format_description;
        }

        @NotNull
        @Override
        public JComponent getComponent() {
            return panel;
        }

        @Nullable
        @Override
        public String leave() {
            return processor == null && !toDatabase ? ToolsMessages.export_format_error_none : null;
        }
    }

    private void setProcessor(@NotNull DataTransferProcessorDescriptor descriptor) {
        if (processor != null && processorProperties != null) {
            propertiesTable.stopEditing();
            editedProperties.put(processor.getId(), new HashMap<>(processorProperties.getPropertyValues()));
        }
        processor = descriptor;
        processorProperties = null;
    }

    @NotNull
    private PropertySourceCustom getProcessorProperties() {
        if (processorProperties == null && processor != null) {
            processorProperties = new PropertySourceCustom(processor.getProperties(),
                editedProperties.getOrDefault(processor.getId(), Map.of()));
        }
        return processorProperties == null ? new PropertySourceCustom() : processorProperties;
    }

    /**
     * How many of the checked sources export only some columns (unchecked sources keep their choice for later).
     */
    private void updateColumnsLabel() {
        int chosen = 0;
        for (DBSDataContainer source : getSelectedSources()) {
            if (columnMappings.containsKey(source)) {
                chosen++;
            }
        }
        columnsLabel.setText(chosen == 0 ? TransferOptionsMessages.format_columns_all
            : NLS.bind(TransferOptionsMessages.format_columns_some, chosen));
    }

    @NotNull
    private static String getProfileLabel(@Nullable DBDDataFormatterProfile profile) {
        if (profile == null) {
            return TransferOptionsMessages.format_profile_connection;
        }
        return profile == DBWorkbench.getPlatform().getDataFormatterRegistry().getGlobalProfile()
            ? TransferOptionsMessages.format_profile_global : profile.getProfileName();
    }

    /**
     * Properties of the chosen format, the exported columns, and the value format and binary handling of the stream consumer.
     */
    private final class FormatSettingsPage implements Page {
        private final JPanel panel = new JPanel(new BorderLayout(0, 12));

        FormatSettingsPage() {
            valueFormatCombo.setRenderer(new DefaultListCellRenderer() {
                @Override
                public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                    super.getListCellRendererComponent(l, value, index, isSelected, cellHasFocus);
                    if (value instanceof DBDDisplayFormat format) {
                        setText(getValueFormatLabel(format));
                    }
                    return this;
                }
            });
            valueFormatCombo.setSelectedItem(DBDDisplayFormat.UI);
            lobExtractCombo.setRenderer(new DefaultListCellRenderer() {
                @Override
                public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                    super.getListCellRendererComponent(l, value, index, isSelected, cellHasFocus);
                    if (value instanceof StreamConsumerSettings.LobExtractType type) {
                        setText(switch (type) {
                            case SKIP -> ToolsMessages.export_lob_skip;
                            case FILES -> ToolsMessages.export_lob_files;
                            case INLINE -> ToolsMessages.export_lob_inline;
                        });
                    }
                    return this;
                }
            });
            lobExtractCombo.setSelectedItem(StreamConsumerSettings.LobExtractType.INLINE);
            lobEncodingCombo.setRenderer(new DefaultListCellRenderer() {
                @Override
                public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                    super.getListCellRendererComponent(l, value, index, isSelected, cellHasFocus);
                    if (value instanceof StreamConsumerSettings.LobEncoding encoding) {
                        setText(switch (encoding) {
                            case BASE64 -> ToolsMessages.export_encoding_base64;
                            case HEX -> ToolsMessages.export_encoding_hex;
                            case BINARY -> ToolsMessages.export_encoding_binary;
                            case NATIVE -> ToolsMessages.export_encoding_native;
                        });
                    }
                    return this;
                }
            });
            lobEncodingCombo.setSelectedItem(new StreamConsumerSettings().getLobEncoding());
            lobExtractCombo.addActionListener(e -> lobEncodingCombo.setEnabled(
                lobExtractCombo.getSelectedItem() == StreamConsumerSettings.LobExtractType.INLINE));
            profileCombo.addItem(null);
            profileCombo.addItem(DBWorkbench.getPlatform().getDataFormatterRegistry().getGlobalProfile());
            for (DBDDataFormatterProfile profile : DBWorkbench.getPlatform().getDataFormatterRegistry().getCustomProfiles()) {
                profileCombo.addItem(profile);
            }
            profileCombo.setRenderer(new DefaultListCellRenderer() {
                @Override
                public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                    super.getListCellRendererComponent(l, value, index, isSelected, cellHasFocus);
                    setText(getProfileLabel((DBDDataFormatterProfile) value));
                    return this;
                }
            });
            JButton columnsButton = new JButton(TransferOptionsMessages.format_columns_button);
            columnsButton.addActionListener(e -> {
                DataTransferOptionDialogs.openExportColumns(DataExportWizard.this, getSelectedSources(), columnMappings);
                updateColumnsLabel();
            });
            JPanel columnsRow = new JPanel(new BorderLayout(12, 0));
            columnsRow.add(columnsLabel, BorderLayout.CENTER);
            columnsRow.add(columnsButton, BorderLayout.EAST);

            JPanel form = new JPanel(new GridBagLayout());
            int row = 0;
            row = DataTransferObjects.addRow(form, row, TransferOptionsMessages.format_columns, columnsRow, null);
            row = DataTransferObjects.addRow(form, row, ToolsMessages.export_settings_value_format, valueFormatCombo,
                ToolsMessages.export_settings_value_format_note);
            row = DataTransferObjects.addRow(form, row, TransferOptionsMessages.format_profile, profileCombo,
                TransferOptionsMessages.format_profile_note);
            row = DataTransferObjects.addRow(form, row, ToolsMessages.export_settings_lob, lobExtractCombo, ToolsMessages.export_settings_lob_note);
            DataTransferObjects.addRow(form, row, ToolsMessages.export_settings_lob_encoding, lobEncodingCombo,
                ToolsMessages.export_settings_lob_encoding_note);
            panel.add(propertiesTable, BorderLayout.CENTER);
            panel.add(form, BorderLayout.SOUTH);
        }

        @NotNull
        @Override
        public String getTitle() {
            return ToolsMessages.export_settings_title;
        }

        @NotNull
        @Override
        public String getDescription() {
            return processor == null ? ToolsMessages.export_settings_description
                : NLS.bind(ToolsMessages.export_settings_description_format, processor.getName());
        }

        @NotNull
        @Override
        public JComponent getComponent() {
            return panel;
        }

        @Override
        public boolean isApplicable() {
            return !toDatabase;
        }

        @Override
        public void activate() {
            propertiesTable.setSource(getProcessorProperties(), null);
            updateColumnsLabel();
        }

        @Nullable
        @Override
        public String leave() {
            propertiesTable.stopEditing();
            return null;
        }
    }

    /**
     * Output folder, file name pattern, encoding and what happens after the export (SWT "Output" page).
     */
    private final class OutputPage implements Page {
        private final JPanel panel = new JPanel(new BorderLayout());
        private final JButton workingDirectoryBrowse = new JButton(ToolsMessages.button_browse);

        OutputPage() {
            DBPPreferenceStore preferences = getPreferences();
            String folder = preferences.getString(PREF_FOLDER);
            folderField.setText(CommonUtils.isEmpty(folder) ? System.getProperty("user.home") : folder); //$NON-NLS-1$
            String pattern = preferences.getString(PREF_PATTERN);
            patternField.setText(CommonUtils.isEmpty(pattern)
                ? GeneralUtils.variablePattern(StreamTransferConsumer.VARIABLE_TABLE) + "_" + GeneralUtils.variablePattern(StreamTransferConsumer.VARIABLE_TIMESTAMP)
                : pattern);
            encodingCombo.setEditable(true);
            Set<String> encodings = new LinkedHashSet<>();
            encodings.add(GeneralUtils.getDefaultFileEncoding());
            for (String name : new String[]{"UTF-8", "UTF-16", "UTF-16LE", "UTF-16BE", "ISO-8859-1", "windows-1252", "US-ASCII"}) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$
                encodings.add(name);
            }
            encodings.add(Charset.defaultCharset().name());
            String nativeEncoding = System.getProperty("native.encoding"); //$NON-NLS-1$
            if (!CommonUtils.isEmpty(nativeEncoding)) {
                encodings.add(nativeEncoding);
            }
            encodings.forEach(encodingCombo::addItem);
            String encoding = preferences.getString(PREF_ENCODING);
            encodingCombo.setSelectedItem(CommonUtils.isEmpty(encoding) ? GeneralUtils.getDefaultFileEncoding() : encoding);
            bomCheck.setSelected(preferences.getBoolean(PREF_BOM));
            openFolderCheck.setSelected(preferences.getBoolean(PREF_OPEN_FOLDER));
            conflictCombo.setRenderer(new DefaultListCellRenderer() {
                @Override
                public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                    super.getListCellRendererComponent(l, value, index, isSelected, cellHasFocus);
                    if (value instanceof StreamConsumerSettings.DataFileConflictBehavior behavior) {
                        setText(behavior == StreamConsumerSettings.DataFileConflictBehavior.ASK ? ToolsMessages.export_output_conflict_ask : behavior.title);
                    }
                    return this;
                }
            });
            conflictCombo.setSelectedItem(StreamConsumerSettings.DataFileConflictBehavior.ASK);
            clipboardCheck.addActionListener(e -> updateEnablement());
            StreamConsumerSettings defaults = new StreamConsumerSettings();
            timestampField.setText(defaults.getOutputTimestampPattern());
            splitCheck.setSelected(defaults.isSplitOutFiles());
            maxSizeSpinner.setValue(defaults.getMaxOutFileSize());
            // Byte counts with digit grouping (10,000,000)
            maxSizeSpinner.setEditor(new JSpinner.NumberEditor(maxSizeSpinner, "#,##0")); //$NON-NLS-1$
            splitCheck.addActionListener(e -> updateEnablement());
            runCommandCheck.addActionListener(e -> updateEnablement());

            JButton browse = new JButton(ToolsMessages.button_browse);
            browse.addActionListener(e -> chooseFolder(folderField, ToolsMessages.export_output_choose_title));
            JPanel folderPanel = new JPanel(new BorderLayout(6, 0));
            folderPanel.add(folderField, BorderLayout.CENTER);
            folderPanel.add(browse, BorderLayout.EAST);
            workingDirectoryBrowse.addActionListener(e -> chooseFolder(workingDirectoryField, ToolsMessages.export_output_working_directory));
            JPanel workingDirectoryPanel = new JPanel(new BorderLayout(6, 0));
            workingDirectoryPanel.add(workingDirectoryField, BorderLayout.CENTER);
            workingDirectoryPanel.add(workingDirectoryBrowse, BorderLayout.EAST);
            StringBuilder variables = new StringBuilder();
            for (String variable : VARIABLES) {
                variables.append(variables.isEmpty() ? "" : ", ").append(GeneralUtils.variablePattern(variable));
            }

            JPanel form = new JPanel(new GridBagLayout());
            int row = 0;
            row = DataTransferObjects.addRow(form, row, ToolsMessages.export_output_directory, folderPanel, null);
            row = DataTransferObjects.addRow(form, row, ToolsMessages.export_output_pattern, patternField, null);
            row = DataTransferObjects.addRow(form, row, null,
                DataTransferObjects.createNote(NLS.bind(ToolsMessages.export_output_variables, variables)), null);
            // The note is the tooltip: a hint column would push the "bytes" hint of the file size away from it
            timestampField.setToolTipText(TransferOptionsMessages.output_timestamp_note);
            row = DataTransferObjects.addRow(form, row, TransferOptionsMessages.output_timestamp, timestampField, null);
            row = DataTransferObjects.addRow(form, row, ToolsMessages.export_output_encoding, encodingCombo, null);
            row = DataTransferObjects.addRow(form, row, null, bomCheck, null);
            row = DataTransferObjects.addRow(form, row, ToolsMessages.export_output_conflict, conflictCombo, null);
            row = DataTransferObjects.addRow(form, row, null, singleFileCheck, null);
            row = DataTransferObjects.addRow(form, row, null, compressCheck, null);
            row = DataTransferObjects.addRow(form, row, null, splitCheck, null);
            row = DataTransferObjects.addRow(form, row, TransferOptionsMessages.output_max_size, maxSizeSpinner,
                TransferOptionsMessages.output_max_size_note);
            row = DataTransferObjects.addRow(form, row, null, clipboardCheck, null);
            row = DataTransferObjects.addRow(form, row, null, openFolderCheck, null);
            row = DataTransferObjects.addRow(form, row, null, runCommandCheck, null);
            row = DataTransferObjects.addRow(form, row, ToolsMessages.export_output_command, commandField, null);
            DataTransferObjects.addRow(form, row, ToolsMessages.export_output_working_directory, workingDirectoryPanel, null);
            // The rows are taller than the wizard's default size: they scroll instead of being cut off. As wide as the
            // view, so that the texts wrap there instead of scrolling sideways
            JPanel top = new JPanel(new BorderLayout());
            top.add(form, BorderLayout.NORTH);
            JScrollPane scroll = new JScrollPane(new OptionsDialog.PageView(top));
            scroll.setBorder(BorderFactory.createEmptyBorder());
            panel.add(scroll, BorderLayout.CENTER);
        }

        private void chooseFolder(@NotNull JTextField field, @NotNull String title) {
            JFileChooser chooser = new JFileChooser(field.getText().trim());
            chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            chooser.setDialogTitle(title);
            if (chooser.showDialog(DataExportWizard.this, ToolsMessages.export_output_choose_button) == JFileChooser.APPROVE_OPTION) {
                File folder = chooser.getSelectedFile();
                field.setText(folder.getAbsolutePath());
            }
        }

        private void updateEnablement() {
            boolean binary = processor != null && processor.isBinaryFormat();
            boolean appendable = processor != null && processor.isAppendable();
            clipboardCheck.setEnabled(!binary);
            boolean toFile = !isClipboardOutput();
            folderField.setEnabled(toFile);
            patternField.setEnabled(toFile);
            encodingCombo.setEnabled(!binary);
            bomCheck.setEnabled(toFile && !binary);
            conflictCombo.setEnabled(toFile);
            singleFileCheck.setEnabled(toFile && appendable && getSelectedCount() > 1);
            compressCheck.setEnabled(toFile);
            timestampField.setEnabled(toFile);
            // The model splits text output only (StreamTransferConsumer.fetchRow)
            splitCheck.setEnabled(toFile && !binary);
            maxSizeSpinner.setEnabled(splitCheck.isSelected() && splitCheck.isEnabled());
            openFolderCheck.setEnabled(toFile);
            runCommandCheck.setEnabled(toFile);
            boolean runCommand = isRunCommand();
            commandField.setEnabled(runCommand);
            workingDirectoryField.setEnabled(runCommand);
            workingDirectoryBrowse.setEnabled(runCommand);
        }

        @NotNull
        @Override
        public String getTitle() {
            return ToolsMessages.export_output_title;
        }

        @NotNull
        @Override
        public String getDescription() {
            return ToolsMessages.export_output_description;
        }

        @NotNull
        @Override
        public JComponent getComponent() {
            return panel;
        }

        @Override
        public boolean isApplicable() {
            return !toDatabase;
        }

        @Override
        public void activate() {
            updateEnablement();
        }

        @Nullable
        @Override
        public String leave() {
            if (!isClipboardOutput()) {
                if (folderField.getText().isBlank()) {
                    return ToolsMessages.export_output_error_directory;
                }
                if (patternField.getText().isBlank()) {
                    return ToolsMessages.export_output_error_pattern;
                }
                try {
                    maxSizeSpinner.commitEdit();
                    new SimpleDateFormat(timestampField.getText().trim());
                } catch (IllegalArgumentException e) {
                    return NLS.bind(TransferOptionsMessages.output_error_timestamp, timestampField.getText().trim());
                } catch (ParseException e) {
                    // The spinner keeps its last valid value
                }
                if (isRunCommand() && commandField.getText().isBlank()) {
                    return ToolsMessages.export_output_error_command;
                }
            }
            String encoding = getEncoding();
            if (!Charset.isSupported(encoding)) {
                return NLS.bind(ToolsMessages.export_output_error_encoding, encoding);
            }
            return checkSameFileNames();
        }
    }

    /**
     * Tables and views of different schemas can have the same name: the default file name pattern uses the table name
     * only, so their files would overwrite each other. Asks for {@code ${schema}} in the pattern then.
     */
    @Nullable
    private String checkSameFileNames() {
        String schemaVariable = "${" + StreamTransferConsumer.VARIABLE_SCHEMA + "}"; //$NON-NLS-1$ //$NON-NLS-2$
        if (schemaGroups.isEmpty() || isClipboardOutput() || singleFileCheck.isSelected() && singleFileCheck.isEnabled()
            || patternField.getText().contains(schemaVariable)) {
            return null;
        }
        Set<String> names = new HashSet<>();
        for (DBSDataContainer source : getSelectedSources()) {
            if (!names.add(source.getName().toLowerCase(Locale.ROOT))) {
                return NLS.bind(DbCopyMessages.dbnode_output_error_same_name, source.getName(), schemaVariable);
            }
        }
        return null;
    }

    /**
     * What will be done (SSMS "Complete the Wizard").
     */
    private final class SummaryPage implements Page {
        private final JTextArea text = new JTextArea();
        private final JPanel panel = new JPanel(new BorderLayout());

        SummaryPage() {
            text.setEditable(false);
            text.setLineWrap(true);
            text.setWrapStyleWord(true);
            panel.add(new JScrollPane(text), BorderLayout.CENTER);
        }

        @NotNull
        @Override
        public String getTitle() {
            return ToolsMessages.wizard_summary_title;
        }

        @NotNull
        @Override
        public String getDescription() {
            return toDatabase ? DbCopyMessages.summary_description : ToolsMessages.export_summary_description;
        }

        @NotNull
        @Override
        public JComponent getComponent() {
            return panel;
        }

        @Override
        public void activate() {
            StringBuilder summary = new StringBuilder();
            summary.append(ToolsMessages.export_summary_source).append('\n');
            for (SourceItem item : sources) {
                if (item.selected()[0]) {
                    summary.append("    ");
                    if (item.result() != null && sources.size() > 1) {
                        summary.append(item.result().name).append(": ");
                    }
                    summary.append(GeneralUtils.truncateText(DBUtils.getObjectFullName(item.container(), DBPEvaluationContext.UI), 300)).append('\n');
                    if (item.result() != null && !extractPage.isFetchedRows()) {
                        for (String line : describeQueryFilter(item)) {
                            summary.append("    ").append(line).append('\n');
                        }
                        if (item.result().orderNote != null) {
                            summary.append("    ").append(item.result().orderNote).append('\n');
                        }
                    }
                }
            }
            if (fromQueries && !extractPage.isFetchedRows()) {
                summary.append("    ").append(ToolsMessages.export_summary_query_rerun).append('\n');
            }
            summary.append('\n');
            extractPage.appendSummary(summary);
            if (toDatabase && copy != null) {
                summary.append('\n');
                copy.appendSummary(summary);
                text.setText(summary.toString());
                text.setCaretPosition(0);
                return;
            }
            summary.append('\n').append(NLS.bind(ToolsMessages.export_summary_format, processor == null ? "?" : processor.getName())).append('\n');
            Map<String, Object> changed = getProcessorProperties().getPropertyValues();
            for (Map.Entry<String, Object> entry : changed.entrySet()) {
                summary.append("    ").append(entry.getKey()).append(" = ").append(entry.getValue()).append('\n');
            }
            for (SourceItem item : sources) {
                String columns = item.selected()[0] ? DataTransferOptionDialogs.describeExportColumns(columnMappings.get(item.container())) : null;
                if (columns != null) {
                    summary.append(NLS.bind(TransferOptionsMessages.summary_columns, item.container().getName(), columns)).append('\n');
                }
            }
            if (valueFormatCombo.getSelectedItem() instanceof DBDDisplayFormat format) {
                summary.append(NLS.bind(ToolsMessages.export_summary_value_format, getValueFormatLabel(format))).append('\n');
            }
            if (profileCombo.getSelectedItem() != null) {
                summary.append(NLS.bind(TransferOptionsMessages.summary_profile,
                    getProfileLabel((DBDDataFormatterProfile) profileCombo.getSelectedItem()))).append('\n');
            }
            summary.append('\n').append(ToolsMessages.export_summary_output).append(' ');
            if (isClipboardOutput()) {
                summary.append(ToolsMessages.export_summary_clipboard).append('\n');
            } else {
                summary.append(Path.of(folderField.getText().trim()).resolve(patternField.getText().trim()))
                    .append(processor == null ? "" : "." + CommonUtils.notEmpty(CommonUtils.toString(
                        getProcessorProperties().getPropertiesWithDefaults().get(StreamConsumerSettings.PROP_FILE_EXTENSION))))
                    .append('\n');
                summary.append(NLS.bind(bomCheck.isSelected() && bomCheck.isEnabled()
                        ? ToolsMessages.export_summary_encoding_bom : ToolsMessages.export_summary_encoding,
                    getEncoding())).append('\n');
                if (singleFileCheck.isSelected() && singleFileCheck.isEnabled()) {
                    summary.append(ToolsMessages.export_summary_single_file).append('\n');
                }
                if (compressCheck.isSelected()) {
                    summary.append(ToolsMessages.export_summary_compress).append('\n');
                }
                if (splitCheck.isSelected() && splitCheck.isEnabled()) {
                    summary.append(NLS.bind(TransferOptionsMessages.summary_split, String.format("%,d", getMaxFileSize()))).append('\n'); //$NON-NLS-1$
                }
                if (patternField.getText().contains(GeneralUtils.variablePattern(StreamTransferConsumer.VARIABLE_TIMESTAMP))) {
                    summary.append(NLS.bind(TransferOptionsMessages.summary_timestamp, timestampField.getText().trim())).append('\n');
                }
                if (openFolderCheck.isSelected()) {
                    summary.append(ToolsMessages.export_summary_open_folder).append('\n');
                }
                if (isRunCommand()) {
                    summary.append(NLS.bind(ToolsMessages.export_summary_run_command, commandField.getText().trim())).append('\n');
                    if (!workingDirectoryField.getText().isBlank()) {
                        summary.append(NLS.bind(ToolsMessages.export_summary_working_directory, workingDirectoryField.getText().trim())).append('\n');
                    }
                }
            }
            text.setText(summary.toString());
            text.setCaretPosition(0);
        }
    }

    @NotNull
    private static String getValueFormatLabel(@NotNull DBDDisplayFormat format) {
        return switch (format) {
            case UI -> ToolsMessages.export_value_format_display;
            case EDIT -> ToolsMessages.export_value_format_edit;
            case NATIVE -> ToolsMessages.export_value_format_native;
        };
    }

    @NotNull
    private static String escape(@NotNull String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
    }
}
