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
import com.seizia.chromite.model.sql.exec.SQLActualPlanProvider;
import com.seizia.chromite.model.sql.exec.SQLActualPlanSupport;
import com.seizia.chromite.model.sql.exec.SQLAffectedRowsQuery;
import com.seizia.chromite.model.sql.exec.SQLCommandStatementConfirmation;
import com.seizia.chromite.model.sql.exec.SQLErrorPosition;
import com.seizia.chromite.model.sql.exec.SQLPlanResultReader;
import com.seizia.chromite.model.sql.exec.SQLQueryExecuteHandler;
import com.seizia.chromite.model.sql.exec.SQLQueryExecuteJob;
import com.seizia.chromite.model.sql.exec.SQLScriptBatches;
import com.seizia.chromite.model.sql.exec.SQLUncommittedChanges;
import com.seizia.chromite.ext.oracle.model.OracleDataSource;
import com.seizia.chromite.ext.sqlite.SQLiteExtensionLoading;
import com.seizia.chromite.ext.sqlite.model.SQLiteDataSource;
import com.seizia.chromite.model.admin.oracle.OracleCompileErrors;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import com.seizia.chromite.ui.swing.internal.LifecycleMessages;
import com.seizia.chromite.ui.swing.internal.PlanMessages;
import com.seizia.chromite.ui.swing.internal.QueryCommandMessages;
import com.seizia.chromite.ui.swing.internal.RoutineMessages;
import com.seizia.chromite.ui.swing.internal.ToolsMessages;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.IJobChangeEvent;
import org.eclipse.core.runtime.jobs.JobChangeAdapter;
import org.eclipse.osgi.util.NLS;
import org.fife.ui.rsyntaxtextarea.RSyntaxDocument;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextAreaEditorKit;
import org.fife.ui.rsyntaxtextarea.RSyntaxUtilities;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;
import org.fife.ui.rsyntaxtextarea.Theme;
import org.fife.ui.rtextarea.Gutter;
import org.fife.ui.rtextarea.GutterIconInfo;
import org.fife.ui.rtextarea.RTATextTransferHandler;
import org.fife.ui.rtextarea.RTextScrollPane;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.DBIcon;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPErrorAssistant;
import com.seizia.chromite.model.DBPTransactionIsolation;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.data.DBDDataReceiver;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCCachedContextDefaults;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContextDefaults;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.DBCStatistics;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.exec.output.DBCOutputSeverity;
import com.seizia.chromite.model.exec.output.DBCOutputWriter;
import com.seizia.chromite.model.exec.output.DBCServerOutputReader;
import com.seizia.chromite.model.exec.plan.DBCPlan;
import com.seizia.chromite.model.exec.plan.DBCQueryPlanner;
import com.seizia.chromite.model.exec.plan.DBCQueryPlannerSerializable;
import com.seizia.chromite.model.impl.jdbc.JDBCTransactionIsolation;
import com.seizia.chromite.model.impl.struct.ContextDefaultObjectsReader;
import com.seizia.chromite.model.navigator.DBNDatabaseNode;
import com.seizia.chromite.model.qm.QMTransactionState;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLIncludedScript;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLQueryListener;
import com.seizia.chromite.model.sql.SQLQueryResult;
import com.seizia.chromite.model.sql.SQLScriptContext;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.sql.SQLScriptErrorHandling;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.SqlJobResult;
import com.seizia.chromite.model.sql.data.SQLQueryDataContainer;
import com.seizia.chromite.model.sql.parser.SQLScriptParser;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSInstance;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.model.struct.rdb.DBSSchema;
import com.seizia.chromite.registry.DataSourceDescriptor;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.ui.DBPPlatformUI;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultEditorKit;
import javax.swing.text.Document;
import javax.swing.text.Element;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.InputMethodEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.im.InputContext;
import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * SQL 편집기 탭(SSMS의 쿼리 창 하나): 편집기, 실행/취소, 결과({@link QueryResultsView}), 상태 줄.
 *
 * 설계:
 * <ul>
 *     <li>편집기는 RSyntaxTextArea(SQL 구문 강조)다. 색은 테마마다 XML 테마 파일({@code SqlEditorLight.xml},
 *     {@code SqlEditorDark.xml})에 사용자가 바꾼 색({@link EditorColors})을 덮어 정하고, 글꼴은 {@link EditorFont}다.
 *     Look and Feel이 바뀌면({@code updateUI}) 현재 테마의 색을 다시 적용한다. 단어 분류(키워드, 함수, 연산자)는 연결의 SQL 방언을 따른다
 *     ({@link SqlTokenClassifier}).</li>
 *     <li>F5(메인 창 Query 메뉴)와 메인 창 SQL Editor 도구 막대의 Execute 단추는 선택이 1자 이상이면 선택한 부분만, 아니면 전체를 실행한다
 *     (swing-frontend.md "쿼리 실행 사양"). 범위는 전체 텍스트 안의 위치로 넘겨 쿼리 위치가 편집기 위치와 같게 한다(오류 줄 번호).</li>
 *     <li>실행은 두 Job으로 나눈다. 준비 Job이 연결(필요하면 {@link SwingConnectionService}), 실행 문맥, 문장 나누기
 *     ({@link SQLScriptBatches}: SQL Server 등은 {@code GO} 배치 단위)를 하고, 실행 엔진 {@link SQLQueryExecuteJob}을 예약한다.
 *     엔진을 직접 실행하지 않고 예약하는 것은 {@code DataSourceJob}이 실행 중 연결을 잡아 두는 동작({@code acquire/release})을 그대로 쓰기 위해서다.
 *     EDT는 기다리지 않는다. Cancel은 지금 돌고 있는 Job을 취소한다(엔진 Job은 실행 중인 문장을 취소한다).</li>
 *     <li>실행이 끝난 뒤 결과 뷰어가 결과를 다시 읽는 Job(모두 가져오기, 다음 행, 필터·정렬로 다시 읽기, 행 수 세기)도 창의 세션을 쓴다.
 *     그래서 창은 그 Job을 실행처럼 보인다({@link #resultReads}, {@link #isSessionBusy}): 상태 칸의 스피너와 "읽는 중 · 00:00:05", 탭 스피너,
 *     Stop(그 Job을 취소), 실행·실행 계획·DB 선택·연결 바꾸기·커밋 방식은 끝날 때까지 꺼짐. 끝나면 실행이 끝날 때처럼 상태와 경과 시간을 보인다.
 *     사용자 요청(앱 변경 #243): 무엇을 읽든 첫 조회처럼 조회 중인 것을 알아야 한다.</li>
 *     <li>엔진의 콜백({@link SQLQueryExecuteHandler}, {@link SQLQueryListener})은 Job 스레드에서 불리므로, 화면 변경은 모두
 *     {@link SwingUtilities#invokeLater}로 EDT에 넘긴다. 각 실행은 {@link Execution} 객체로 구분해, 끝난 실행의 늦은 결과가 다음 실행 화면에 섞이지 않게 한다.</li>
 *     <li>오류는 대화상자 대신 Messages 탭에 쓰고(오류 위치 = 편집기의 줄·열), 엔진의 "계속할까요" 질문
 *     ({@link SQLQueryExecuteHandler#handleExecutionError})에는 묻지 않고 멈춤으로 답한다. 오류로 멈추면 오류 앞의 결과(Grid의 Result 1, Result 2…)는
 *     남고 Messages 탭을 보여 준다. 오류 문장에는 결과 탭이 없다.
 *     Options &gt; Query Execution에서 "건너뛰고 계속"을 고르면 실패한 문장을 건너뛰고 다음 문장을 실행한다({@link SqlExecutionOptionsPage}).
 *     이때 다음 결과가 이어서 다음 번호의 결과 탭이 되고, 결과가 있으면 앞의 결과 탭을 그대로 두며 Messages 탭의 오류 점·개수로 알린다.
 *     어느 쪽이든 오류 뒤 세션의 트랜잭션은 커밋도 롤백도 하지 않는다(엔진 기본값 {@code STOP_ROLLBACK}은 수동 커밋 세션의 열린 트랜잭션을
 *     묻지 않고 롤백하므로 쓰지 않는다, 트랜잭션 안전 규칙).</li>
 *     <li>커밋 방식과 최대 행 수는 엔진 기본값(커밋 방식 {@code NO_COMMIT}, 연결의 최대 행 수 설정)을 쓴다.
 *     "Select Top N Rows"로 연 편집기는 N행까지 가져오도록 최대 행 수를 키운다({@link #setMaxRows}).</li>
 *     <li>실행 문맥(세션): 설정이 켜져 있으면(기본, SWT와 같음) 쿼리 창마다 자기 격리 문맥을 연다({@link QueryWindowContext}). 그래서 창마다 트랜잭션이
 *     따로다. 실행, 계획, 기본 DB/스키마, 커밋 방식과 열린 트랜잭션 표시, Commit / Roll Back, 트랜잭션 로그, 자동완성이 모두 이 창의 문맥을 쓴다
 *     ({@link #getExecutionContext}). 결과 표의 편집·저장과 {@code @export}는 실행한 문맥을 넘겨받으므로 따라온다. 설정이 꺼져 있거나 "단일 연결"
 *     연결이면 예전처럼 연결의 주 문맥을 같은 연결의 창들과 함께 쓴다(실행이 다른 DB/스키마여야 해서 자기 세션을 연 창은 빼고, {@link #getRunContext}). 자기 세션을 끝내는 동작(창 닫기, 연결 변경, 다른 DB 인스턴스로 바꾸기)은
 *     커밋하지 않은 트랜잭션이 있으면 먼저 묻는다({@link #confirmEndSession}, 트랜잭션 안전 규칙). 함께 쓰는 주 세션(연결의 것, 또는 묶인 다른 DB의 것
 *     {@link QueryWindowContext#shareInstance})은 남지만, 그 세션에서 도는 마지막 창이 닫히거나 연결을 바꾸면 그 트랜잭션을 보일 창이 없으므로 같은 자리에서 묻는다.</li>
 *     <li>서버(앱 변경 #69·#73, 사용자 결정 2026-11-12): 창의 서버는 명시적인 명령 하나, 연결 변경({@link #changeConnection}: SQL Editor 도구 막대의 첫 단추,
 *     문서 탭 메뉴, Query 메뉴)으로만 바뀐다. 목록에서 고르고 "변경"을 눌러야 하고, 열린 트랜잭션은 먼저 묻는다. 클릭이나 방향키 하나로 같은 글이
 *     다른 서버에서 돌지 않게 하기 위해서다(그래서 연결 콤보가 없다). 도구 막대는 서버를 보이지 않는다(앱 변경 #74: 문서 탭과 상태 줄이 보인다).
 *     서버 없이 열린 창(서버를 고르지 않은 파일 열기, 연결이 지워진 복원 창 등)은 서버를 한 번 고른다({@link #chooseServer}: 같은 연결 변경
 *     단추, Query &gt; Select Connection…, 서버 없이 실행·계획). 서버가 없던 창에는 세션이 없으므로 고를 때 끝낼 세션도 없다.</li>
 *     <li>도구 막대(2026-11-07 사용자 결정, SSMS): 쿼리 창이 스스로 가진 도구 막대는 없다. 실행·중지·계획·편집 명령은 이 창을 담은 창(메인 창, 또는
 *     따로 띄운 {@link QueryWindowFrame})의 SQL Editor 도구 막대({@link SqlEditorToolBar})가 그 창의 쿼리 창(메인 창은 선택된 탭의 것)에 적용한다.
 *     DB 콤보는 이 창의 상태(모델, 리스너, 켜짐)라 이 창이 만들고 가지며, 담은 창의 도구 막대에 끼워진다(결과 탭·상태 줄과 같은 방식). 단추의
 *     켜짐은 {@link #canExecute()}, {@link #canCancel()}, {@link #canExplain()}으로 메인 창이 도구 막대마다 그 창의 쿼리 창을 보고 정하고, 바뀔 때
 *     {@link Host#executionStateChanged}로 알린다.</li>
 *     <li>기본 DB/스키마 콤보(SSMS의 "Available Databases"): SWT의 활성 스키마 선택({@code SelectActiveSchemaHandler})과 같은 모델 API를 쓴다.
 *     목록과 현재 값은 {@link ContextDefaultObjectsReader}, 바꾸기는 {@link DBExecUtils#setExecutionContextDefaults}다(둘 다 작업 스레드).
 *     이 창의 실행 문맥에 적용된다(창이 자기 세션을 쓰면 이 창에만, 주 문맥을 함께 쓰면 같은 연결의 그 창들에도). 연결되어 있지 않거나 문맥이 바꾸기를
 *     지원하지 않으면 끈다.</li>
 *     <li>파일: 편집기는 텍스트만 다루고, 파일의 문자 집합·BOM·줄바꿈은 {@link SqlFileContent}로 기억해 저장할 때 되살린다.
 *     파일 대화상자와 최근 파일 목록은 메인 창이 맡는다. 문서가 바뀌면 고침 표시를 켜고 탭 제목 끝에 {@code *}를 붙인다.</li>
 *     <li>자동완성: {@link SqlCompletionPopup}(Ctrl+Space, {@code .}·글자 입력 뒤 자동)이 편집기의 현재 연결로 제안을 계산한다.</li>
 *     <li>찾기·바꾸기: 편집기가 Ctrl+F, Ctrl+H, F3, Shift+F3을 직접 받아 {@link FindReplaceDialog}를 연다(Edit 메뉴와 같은 동작).</li>
 *     <li>상태 줄({@link QueryStatusLine}): 편집기마다 하나이고 메인 창이 활성 창의 것을 메인 창 상태 표시줄에 보인다. 실행 상태, 연결의 서버·사용자, 기본 DB/스키마 콤보의 값, 시간, 행 수를 넣는다.
 *     행 수는 Grid가 앞일 때 고른 결과 탭의 행 수이고, 다른 탭이 앞에 있으면 실행에서 읽은 행 수다({@link #updateRowCount}).</li>
 *     <li>결과 편집: 결과 표에 저장하지 않은 변경이 있으면 다시 실행하기 전에 버릴지 묻고(실행하면 결과 표를 새로 만든다), 저장 중에는 실행하지 않는다.
 *     닫을 때·끝낼 때 묻기는 메인 창이 {@link #hasPendingResultChanges}, {@link #saveResultChanges}로 한다.</li>
 *     <li>실행 계획({@link ExecutionPlanView}, 메인 창의 Execution plan 탭): Ctrl+L은 선택(없으면 전체)의 문장마다 연결의 계획기로 예상 계획을 구한다
 *     ({@link SqlPlanExplainer}). Ctrl+M(쿼리 창마다 켜고 끔)을 켜고 실행하면 실제 계획을 함께 받는다. 연결이 실제 계획 어댑터
 *     ({@link SQLActualPlanProvider}: SQL Server, Oracle, Altibase)를 주면 실행 전에 창의 세션에서 켜고, 문장마다 계획을 받고(결과 집합은
 *     {@link ActualPlanReceiver}, 열린 문장은 엔진 처리기, 닫은 문장은 문장 끝 이벤트), 끝나면(오류·취소 포함) 세션 설정을 되돌린다.
 *     문장은 한 번만 실행된다. 어댑터가 없는 서버의 창은 연결 전부터 토글을 끈다({@link #getActualPlanSupport}, 드라이버로 판단하는
 *     {@link SQLActualPlanSupport}): 실제 계획을 보려면 문장을 한 번 더 실행해야 해서다.</li>
 *     <li>쿼리 기록: 엔진의 문장 끝 이벤트마다 {@link QueryHistory}에 문장, 연결, 기본 DB/스키마, 시간, 행 수, 결과를 남긴다.</li>
 *     <li>매개변수: {@code :name}, {@code ${var}}에 값이 없으면 엔진이 {@link QueryParameterBinder.ScriptProvider}로 묻고 값을 SQL 글자로 넣는다.
 *     Query Library 쿼리(확장)와 기록에서 다시 연 바인딩 실행({@link #setRecordedParameters})은 실행 전에 묻고 값을 바인딩한다
 *     ({@link SqlParameterBinding}). 대화상자는 모두 {@link QueryParameterDialog}다.</li>
 *     <li>편집 명령: SQL 서식(Ctrl+Shift+F), 대문자·소문자(Ctrl+Shift+U/L), 주석 토글(Ctrl+/, 메뉴에는 주석 넣기·빼기도),
 *     블록 주석 토글(Ctrl+Shift+/), 자동 줄 바꿈(Ctrl+Alt+Shift+W), 들여쓰기({@link SqlEditCommands}, 글자 도구는 {@link SqlTextTools}),
 *     템플릿(이름 + Tab, Ctrl+Shift+X 목록, {@link SqlTemplates})은 편집 영역({@link SqlTextArea})이 직접 키를 받는다.
 *     모두 한 번 누르는 키다(두 번 누르는 키 조합은 2026-12-02에 없앰, 앱 변경 #220).
 *     SQL Editor 도구 막대의 주석·들여쓰기·서식 단추도 같은 명령({@link SqlTextArea#runCommand})을 부른다.</li>
 *     <li>실행 안전 확인({@link SqlExecutionSafety}): 연결의 스크립트 실행 제한은 실행을 시작하기 전에(EDT), WHERE 없는 UPDATE/DELETE와
 *     DROP 확인은 준비 Job이 문장을 나눈 뒤 엔진을 예약하기 전에 한 번 묻는다. 취소하면 아무 문장도 실행하지 않고 취소로 끝난다.</li>
 *     <li>서버 출력(Oracle·CUBRID {@code DBMS_OUTPUT}, Altibase {@code PRINT}): 문장이 끝날 때마다 엔진 Job 스레드에서 연결의
 *     {@link DBCServerOutputReader}로 읽어 Server Output 탭에 쓴다. 문장의 경고 중 서버가 사용자에게 찍은 것(SQL Server PRINT,
 *     PostgreSQL NOTICE, {@link #isServerOutput})도 Server Output이고, 나머지 경고·행 수·오류는 Messages다(2026-11-12 사용자 결정, 앱 변경 #54:
 *     오류·행 수와 출력은 성격이 다르다. 전에는 SSMS처럼 모두 Messages에 차례대로 썼다).
 *     읽으면 버퍼가 비워지므로 매번 읽는다(Oracle 버퍼 넘침, Altibase 메모리 증가 방지). 경고만 되풀이하는 읽기 도구는 실행 결과 없이 불러
 *     PRINT·NOTICE가 두 번 나오지 않는다(docs/chromite/swing-server-output.md). 문장을 실행하기 전에는
 *     {@link DBCServerOutputReader#syncServerOutput}으로 세션의 서버 쪽 켜짐을 지금 설정에 맞춘다(설정이 세션을 연 뒤 바뀐 경우).
 *     켜짐은 세션 기준이다: 스크립트의 Oracle {@code SET SERVEROUTPUT}은 이 창 세션만 켜고 끈다(docs/chromite/oracle-sqlplus-commands.md).</li>
 *     <li>Oracle 컴파일 오류: 저장 단위·뷰를 만든 CREATE 문이 성공하면 그 세션에서 {@code ALL_ERRORS}를 읽어({@link OracleCompileErrors})
 *     편집기 줄·열로 바꾼 오류를 Messages 탭에 쓰고 그 줄을 오류 색으로 표시한다. Oracle은 컴파일 오류를 경고로만 알려 창이 성공으로 끝나기
 *     때문이다(SWT는 객체 편집기가 저장 뒤 오류 줄로 옮겼다). 오류가 있으면 실행을 오류로 끝낸다. 표시는 다음 실행에서 지운다.</li>
 *     <li>SQL 터미널(Query &gt; SQL Terminal, 쿼리 창마다 켜고 끔): 켜고 시작한 실행은 결과 표와 Messages 탭은 그대로 두고, 문장마다
 *     {@code SQL> 문장}, 결과 집합의 글자 표, 같은 메시지와 오류를 Terminal 탭({@link SqlTerminalView})에도 쓴다. 글자 표는 결과를 받는 Job
 *     스레드에서 만들어 두었다가 문장이 끝날 때 메시지와 함께 한 번에 EDT로 넘겨 순서가 섞이지 않는다. 실행 중에는 결과 탭 대신 Terminal 탭을
 *     앞으로 가져온다(SWT 터미널이 결과 탭 자동 포커스를 끈 것과 같음, docs/chromite/swing-sql-terminal.md).</li>
 *     <li>문장 명령(Query 메뉴: 현재 문장 Ctrl+Enter, 커서부터 Alt+P, 행 수, 식): F5와 같은 실행 경로에 무엇을 실행할지만
 *     ({@link SqlQueryCommands.ExecuteMode}) 넘긴다. 문장은 준비 Job이 연결의 방언으로 찾는다({@link SqlQueryCommands#extractElements}).
 *     이전·다음 문장과 현재 문장 복사는 실행하지 않으므로 EDT에서 바로 한다.</li>
 *     <li>{@code @set} 변수: 창마다 변수 문맥({@code windowVariables})을 하나 두고 실행마다 만드는 스크립트 문맥의 부모로 넘긴다.
 *     모델의 문맥은 값을 부모까지 올려 쓰고 부모에서 찾으므로 한 실행이 정한 값이 다음 실행에 남는다(SWT 편집기의 전역 문맥과 같음).
 *     창을 닫으면 사라지고 연결을 바꿔도 남는다. Query &gt; Variables…로 보고 고치고 지운다({@link QueryVariablesDialog}).</li>
 *     <li>{@code @include}: 실행의 스크립트 문맥에 창의 파일을 넘겨 상대 경로가 그 폴더에서 시작한다. 포함한 파일의 문장은 엔진이 끼워 실행하고,
 *     끼우기 전에 위험한 문을 묻고(이 창의 문장과 같은 확인), 오류 위치는 그 파일의 줄로 보인다({@code describeError}).</li>
 *     <li>DDL 뒤 탐색기 갱신({@link SqlMetadataRefresh}): 성공한 문장마다 바뀐 개체의 그릇을 모으고, 실행이 끝나고 세션에 열린 트랜잭션이
 *     없을 때(수동 커밋이면 커밋·롤백 뒤) Object Explorer를 다시 읽는다.</li>
 *     <li>편집 편의(docs/chromite/swing-sql-editor-ergonomics.md): 코드 접기({@link SqlFoldParser}), 커서가 있는 이름의 다른 자리 강조
 *     (RSyntaxTextArea의 같은 단어 표시), 이름 위 마우스 올림 설명과 Ctrl+클릭 이동({@link SqlObjectNavigation}, 이 창의 연결과 세션;
 *     데이터베이스 개체는 Object Explorer에서 고르고 Object Details를 연다),
 *     결과 고정({@link #pinResults}).</li>
 *     <li>다시 시작 뒤 복원({@link QueryWindowRecovery}): 복원한 창은 연결하지 않고 열리고, 예전 기본 DB/스키마
 *     ({@link #setRestoredDefaults})는 창의 세션이 처음 열릴 때 적용한다. 세션을 여는 작업(실행, 계획, 기본 DB·커밋 방식 읽기)은 모두
 *     {@link #openWindowContext}를 거치므로 첫 실행이 예전 DB/스키마에서 돈다. 주 문맥을 함께 쓰는 창은 다른 창의 기본값을 바꾸지 않도록 적용하지 않는다.
 *     다만 데이터베이스마다 세션이 따로인 연결(PostgreSQL)에서는 그 데이터베이스의 주 문맥을 함께 쓴다({@link QueryWindowContext#shareInstance}, 세션은 옮기지 않음).
 *     연결 전에는 DB 콤보(꺼짐)와 상태 줄에 복원할 이름을 보인다. New Query도 활성 쿼리 창의 DB/스키마를 같은 길로 새 창에 넘긴다
 *     ({@code MainFrame.newQuery}): 활성 창의 세션에는 아무것도 하지 않고, 새 창의 세션이 열릴 때 그 세션에만 정한다.
 *     개체에서 연 창(Object Explorer의 New Query·Select Top N·Script as 등)도 개체의 DB/스키마를 같은 길로 받는다({@code MainFrame.runWhereObjectIs}).
 *     창의 실행 기준({@link #setRunDefaults}, {@link #setScriptPlace}, {@link #setScriptLeavesPlace})은 한 묶음({@link RunPlace})으로 복원 파일에 들어가고 복원할 때 같은
 *     메서드로 다시 정한다: 기본 DB/스키마는 주 문맥을 함께 쓰는 창에 적용되지 않으므로, 실행 기준이 없으면 복원한 창의 글이 함께 쓰는 세션을 옮긴다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-06 C단계: 최초 작성 (docs/chromite/swing-frontend.md "구현 현황 — C단계")
 * - 2026-11-06 E단계: 연결 없는 편집기, 연결·기본 스키마 콤보, 파일 내용과 고침 표시, 편집기별 최대 행 수
 *   (docs/chromite/swing-frontend.md "구현 현황 — E단계")
 * - 2026-11-06 F단계: 자동완성 팝업 연결 (docs/chromite/swing-frontend.md "구현 현황 — F단계")
 * - 2026-11-06 G단계: 결과 표 편집 상태(다시 실행 전 확인, 저장 중 실행 막기, 닫을 때 저장) (docs/chromite/swing-frontend.md "구현 현황 — G단계")
 * - 2026-11-06 디자인 적용: 도구 막대 아이콘(초록 ▶ Execute, ■ 중지), 문서 탭 아이콘, 편집기 글꼴 JetBrains Mono(합성 글꼴)
 *   (docs/chromite/design-spec.md "적용 현황")
 * - 2026-11-06 P1: 편집기의 찾기 키(Ctrl+F, Ctrl+H, F3, Shift+F3) (docs/chromite/swing-frontend.md "P1 디자인 적용")
 * - 2026-11-06 P1: 상태 줄을 {@link QueryStatusLine}(SSMS 내용: 상태 아이콘, 서버, 사용자, DB/스키마, 시간, 행)으로 바꾸고 메인 창이 결과 아래에 둠
 *   (docs/chromite/swing-frontend.md "P1 디자인 적용")
 * - 2026-11-06 P1: 탭 도구 설명에 전체 경로와 연결·서버 (docs/chromite/swing-frontend.md "P1 디자인 적용")
 * - 2026-11-06 편집기 글꼴(Cascadia Mono 13, Options에서 변경)과 SSMS 구문 색(사용자 색 설정), 방언 기반 단어 분류
 *   (docs/chromite/design-spec.md "편집기 글꼴과 SQL 색")
 * - 2026-11-06 데이터 전송: 쿼리의 첫 결과 표에 다시 실행할 쿼리를 넘김(Export Data) (docs/chromite/swing-data-transfer.md)
 * - 2026-11-06 실행 계획(Ctrl+L, Ctrl+M), 쿼리 기록, 매개변수 묻기, SQL 서식·편집 명령, 템플릿, 상태 줄 커서 위치
 *   (docs/chromite/swing-sql-editor-plus.md)
 * - 2026-11-06 Query Library: 편집기 확장({@link SqlEditorExtension}: 머리말, 저장, 탭 아이콘, 매개변수 바인딩 {@link SqlParameterBinding})
 *   (docs/chromite/swing-query-library.md)
 * - 2026-11-06 Query Library와 데이터 전송·결과 뷰어를 합침: 값을 바인딩한 쿼리의 결과는 다시 읽지 않음(Export Data·필터·다음 페이지가
 *   값 없이 {@code ?}를 보내 실패하던 것) (docs/chromite/swing-query-library.md "매개변수 바인딩")
 * - 2026-11-06 매개변수 대화상자의 Cancel 뒤 상태 줄이 "Query executed successfully"이던 문제: 엔진이 알리는
 *   {@code SQLQueryExecuteJob#isCanceledByUser}로 취소 상태를 보임 (docs/chromite/swing-sql-editor-plus.md "매개변수")
 * - 2026-11-06 결과 표를 필터·정렬·다음 페이지로 다시 읽은 뒤 상태 줄 행 수를 지금 보이는 행으로 바꿈 (docs/chromite/swing-result-viewer.md)
 * - 2026-11-06 Query Library의 바인딩한 실행을 Query History에 값을 넣은 글자로 기록 (docs/chromite/swing-query-library.md "매개변수 바인딩")
 * - 2026-11-06 화면 문구를 EditorMessages로 옮김(OS 언어를 따름)
 * - 2026-11-06 실행이 끝날 때 부르는 연결 지점({@link #setExecutionFinishedListener}, Modify 창이 Object Explorer 노드를 다시 읽음)
 *   (docs/chromite/swing-source-editor.md)
 * - 2026-11-06 도구 막대에 SSMS SQL Editor 단추 추가(Comment, Uncomment, Decrease/Increase Indent, Format SQL, Query History),
 *   좁은 창에서는 콤보를 줄이고 넘치는 단추를 넘침 메뉴로 ({@link OverflowToolBar}) (docs/chromite/swing-frontend.md "도구 막대")
 * - 2026-11-07 오류 문구를 {@link ErrorText}로 만듦(클래스 이름이 화면에 나오지 않게, docs/chromite/swing-frontend.md "오류 문구")
 * - 2026-11-07 밀도 B: 치수를 테마의 Chromite.size.* 키({@link UiSizes})에서 읽음 (docs/chromite/design-spec.md "치수 토큰")
 * - 2026-11-07 쿼리 창 도구 막대 삭제(사용자 결정: SSMS처럼 메인 창 둘째 줄의 SQL Editor 도구 막대 {@link SqlEditorToolBar}).
 *   실행·중지·계획 동작과 실제 계획 토글 단추, {@code Host#openQueryHistory}를 지우고, 연결·DB 콤보는 메인 창이 끼우도록 내줌
 *   (docs/chromite/swing-frontend.md "SQL Editor 도구 막대")
 * - 2026-11-07 상태 줄의 커밋 방식: 실행 컨텍스트의 실제 자동 커밋 상태를 작업 스레드에서 읽어 보임({@link #refreshTransactionMode}),
 *   칸을 누르면 연결 설정의 Auto-commit으로 안내 (docs/chromite/swing-frontend.md "자동 커밋 상태")
 * - 2026-11-07 상태 줄의 열린 트랜잭션: 실행 문맥의 쿼리 관리자 상태를 1초마다 읽어 보이고({@link #refreshOpenTransaction}),
 *   메뉴의 Commit / Roll back은 보여 준 트랜잭션만 끝냄({@link SwingIdleTransactionService#endTransaction}) (docs/chromite/idle-transactions.md)
 * - 2026-11-07 Query 메뉴·SQL Editor 도구 막대·단축키의 Commit / Roll Back({@link #endOpenTransaction(boolean)}, 상태 줄 메뉴와 같은 경로)과
 *   Transaction Log({@link #showTransactionLog}). 열린 트랜잭션이 바뀌면 메인 창이 명령의 켜짐을 다시 정함 (docs/chromite/transactions.md)
 * - 2026-11-07 실행 안전 확인: 스크립트 실행 제한, 위험한 문 확인 (docs/chromite/swing-sql-exec-safety.md)
 * - 2026-11-07 서버 출력: 문장마다 {@link DBCServerOutputReader}를 읽어 Messages 탭에 씀(Oracle DBMS_OUTPUT이 안 보이고 버퍼가 차던 것,
 *   Altibase PRINT가 메모리에 쌓이던 것) (docs/chromite/swing-server-output.md)
 * - 2026-11-07 원본 객체({@link #setSourceObject}): Modify 창의 루틴을 Query &gt; Debug…가 디버깅 (docs/chromite/procedure-debugger.md)
 * - 2026-11-07 오류 처리 설정(Options &gt; Query Execution)을 엔진에 넘김. 오류로 멈춘 스크립트가 수동 커밋 세션의 열린 트랜잭션을
 *   묻지 않고 롤백하던 것을 고침(엔진 기본값 {@code STOP_ROLLBACK}) (docs/chromite/swing-options.md)
 * - 2026-11-07 쿼리 창마다 별도 연결({@link QueryWindowContext}): 실행·계획·기본 스키마·트랜잭션 표시와 명령·자동완성이 창의 문맥을 쓰고,
 *   창 닫기·연결 바꾸기·DB 인스턴스 바꾸기 전에 그 세션의 트랜잭션을 물음. 상태 줄 커밋 방식 칸의 도구 설명에 세션 수.
 *   자동완성이 창을 만들 때의 연결을 계속 쓰던 것(생성자 매개 변수를 잡은 람다)을 지금 연결로 고침 (docs/chromite/transactions.md)
 * - 2026-11-08 원본 객체를 Query &gt; Trace Execution…도 씀(주석) (docs/chromite/sqlserver-execution-trace.md)
 * - 2026-11-08 촘촘한 모드: 도구 막대 선택 상자의 여백을 치수 키로 정하고, 높이를 UI가 바뀔 때 다시 정함
 *   (docs/chromite/design-spec.md "적용 현황 — 촘촘한 모드")
 * - 2026-11-08 매개변수 대화상자를 하나로({@link QueryParameterDialog}, 엔진 제공자는 {@link QueryParameterBinder.ScriptProvider}),
 *   값을 바인딩한 결과도 바인딩의 데이터 컨테이너로 다시 읽음(필터·서버 정렬·다음 페이지·Export Data), 기록에 {@code :name} 글자와 값을 남기고
 *   기록에서 연 창은 그 값으로 다시 바인딩({@link #setRecordedParameters}) (docs/chromite/swing-query-library.md "매개변수 대화상자와 바인딩 하나로")
 * - 2026-11-08 문장마다 실행 전에 서버 출력 켜짐을 설정에 맞춤({@code syncServerOutput}). Oracle DBMS_OUTPUT을 끄거나 켜도 열린 세션은
 *   다시 연결할 때까지 그대로였던 것 (docs/chromite/model-fixes.md "작은 모델·안전·라이선스 수정")
 * - 2026-11-08 Oracle CREATE 뒤 컴파일 오류 줄 표시(SWT 감사 O12), 위치 보이기({@link #showSourcePosition}: Go to Source Code,
 *   Go to Error) (docs/chromite/swing-routines.md)
 * - 2026-11-08 SQL 터미널: 창마다 켜고 끄는 Terminal 탭에 문장과 결과를 글자로 씀({@link SqlTerminalView}, docs/chromite/swing-sql-terminal.md)
 * - 2026-11-08 SQL 터미널: 값을 바인딩한 실행(Query Library)은 문장 아래에 값을 {@code -- :name = 값} 줄로 씀(기록 미리 보기와 같은 형식,
 *   docs/chromite/swing-sql-terminal.md)
 * - 2026-11-08 Scripts 도구 창에서 이름을 바꾼 파일을 따라가는 {@link #fileMoved} (docs/chromite/swing-scripts-explorer.md)
 * - 2026-11-08 문장 명령(현재 문장, 커서부터, 행 수, 식, 이전·다음 문장, 현재 문장 복사), 창 단위 {@code @set} 변수와 변수 대화상자,
 *   {@code @include}(창의 파일 기준 상대 경로, 포함 파일의 위험한 문 확인과 오류 줄), DDL 뒤 탐색기 갱신 (docs/chromite/swing-query-commands.md)
 * - 2026-11-08 편집 편의: 코드 접기, 같은 이름 강조, 마우스 올림 설명·Ctrl+클릭({@link Host#revealNode}), 블록 주석 토글·글자 도구·자동 줄 바꿈·접기
 *   명령({@link SqlTextArea.Command}), 결과 고정. 다시 실행 전 버리기 묻기는 고정하지 않은 결과만 셈 (docs/chromite/swing-sql-editor-ergonomics.md)
 * - 2026-11-08 스마트 커밋({@link SmartCommit}): 엔진 처리기가 설정을 따르고, 문장이 세션을 수동 커밋으로 바꾸면 커밋·롤백 뒤 되돌릴 세션으로 기억
 *   (docs/chromite/connection-lifecycle.md "스마트 커밋"). 쿼리 관리자가 본 커밋 방식이 바뀌면 상태 줄의 커밋 방식을 다시 읽음(실행 밖의 전환)
 * - 2026-11-08 오류 위치로 가기(SWT {@code GoToErrorAction}): Messages의 오류가 머리글의 줄·열 위치를 함께 갖고, 두 번 누르면 그 자리로 가서
 *   줄을 오류 색으로 표시({@code ErrorReport}, {@link QueryResultsView.Listener#goToSource}) (docs/chromite/swing-grid-navigation.md)
 * - 2026-11-08 다시 시작 뒤 복원한 창의 기본 DB/스키마({@link #setRestoredDefaults}, {@link #getDefaultObjectNames}): 세션을 처음 열 때
 *   적용하도록 세션 열기를 {@link #openWindowContext} 하나로 모음 (docs/chromite/swing-query-window-recovery.md)
 * - 2026-11-08 결과 행에서 SQL 만들기: 결과가 만든 문장을 메인 창이 새 쿼리 창에 엶({@link Host#openScript}, 실행하지 않음)
 *   (docs/chromite/swing-result-generate-sql.md)
 * - 2026-11-08 배치 오류: 한 쿼리(GO 배치)의 오류를 모두 Messages에 각자의 줄 머리글로 쓰고, 오류가 있어도 앞뒤 문장의 행 수를 씀
 *   ({@link SQLQueryResult#getErrors()}, docs/chromite/sql-batch-errors.md)
 * - 2026-11-08 Query &gt; Auto-Commit(B-S18): 창 세션의 커밋 방식을 바꿈({@link #switchCommitMode}, {@link CommitModeSwitch}). 실행·계획·결과 저장 중에는
 *   끄고({@link #canSwitchCommitMode}), 상태 줄이 보이는 방식이 바뀌면 메인 창이 명령을 다시 정함 (docs/chromite/transactions.md "커밋 방식 전환")
 * - 2026-11-08 실제 계획을 Oracle·Altibase로 넓힘(어댑터의 실행 단위 {@link SQLActualPlanProvider.Run}). 어댑터가 없는 연결에서 성공한 SELECT를
 *   계획기의 ANALYZE로 다시 실행하던 방식을 지움(사용자 결정: 실제 계획은 문장을 한 번만 실행할 때만, 그 밖의 연결은 토글을 끔)
 *   (docs/chromite/swing-sql-editor-plus.md "실제 계획 토글을 Altibase·Oracle로")
 * - 2026-11-08 배치 결과 다시 읽기: 결과마다 데이터 컨테이너가 그 결과를 만든 문장만 갖게 함({@code restrictToResultSet}, 쿼리 안의
 *   결과 집합 번호). 첫 결과 집합만 Export Data 쿼리로 넘기던 것을 모든 결과로 넓힘(다시 읽을 수 있는지는 컨테이너가 정함)
 *   (docs/chromite/sql-batch-reread.md)
 * - 2026-11-08 주석만: 상태 줄의 열린 트랜잭션은 DB의 답으로 정함(자동 커밋 포함, 확인할 수 없음 따로) (docs/chromite/idle-transactions.md "트랜잭션 상태")
 * - 2026-11-08 결과 집합마다 탭(앱 변경 #7): 결과 탭 줄은 {@link QueryResultsView}가 계획·터미널 탭까지 가짐(창이 고른 탭을 따로 기억하던
 *   {@code planTabSelected}·{@code terminalTabSelected} 삭제), 실행 시작은 Messages, 첫 결과만 앞으로, 오류로 멈췄거나 결과가 없을 때만 끝에 Messages,
 *   상태 줄 행 수는 고른 결과 탭 (docs/chromite/swing-frontend.md "결과 탭")
 * - 2026-11-08 상태 줄은 메인 창 상태 표시줄에 보임(앱 변경 #2, 주석만) (docs/chromite/swing-frontend.md "상태 표시줄의 쿼리 창 칸")
 * - 2026-11-08 고침 상태가 바뀌면 {@link #DIRTY_PROPERTY} 속성 변경을 알림: Query Library 머리말의 저장 단추가 따름
 *   (docs/chromite/swing-query-library.md "머리말 저장 단추")
 * - 2026-11-08 연결 콤보 폭 260 → 220(앱 변경 #3), 연결·DB 콤보의 도구 설명에 고른 항목의 전체 이름(긴 이름은 콤보에서 말줄임표)
 *   (docs/chromite/swing-frontend.md "SQL Editor 도구 막대")
 * - 2026-11-09 편집기 키를 플랫폼 명령 키로({@link UiKeys}, macOS Command, Replace ⌥⌘F, 블록 주석 ⌥⌘/), 두 키 조합의 글자는
 *   {@code SqlTextArea.getChordText}가 만듦 (docs/chromite/shortcuts.md)
 * - 2026-11-09 상태 줄의 조회만 한 트랜잭션: 메뉴의 트랜잭션 끝내기({@link SwingIdleTransactionService#endReadOnlyTransaction}),
 *   자동으로 끝낸 뒤의 짧은 알림 (docs/chromite/idle-transactions.md "조회만 한 트랜잭션 끝내기")
 * - 2026-11-11 세션의 현재 DB/스키마를 문장 뒤(조회·DML 제외)와 실행 끝, 실행 밖 트랜잭션 끝에 서버에서 다시 읽음({@link #readSessionDefaults},
 *   앱 변경 #33: USE 뒤 DB 선택이 바뀌지 않았다. SWT의 실행 뒤 다시 읽기가 빠져 있었다)
 *   (docs/chromite/swing-sql-editor-session-ui.md "현재 DB 따라가기")
 * - 2026-11-11 실행 중 표시: 상태 칸 "실행 중 2/3 · 00:00:12"(경과 시간 칸은 끝난 뒤), 탭 스피너, 실행 중·오류 문장의 줄 강조와 줄 번호 옆 아이콘
 *   (아이콘 열을 켬), 쓰지 않게 된 editor_sql_executing 삭제(앱 변경 #44) (docs/chromite/swing-sql-editor-session-ui.md "실행 중 표시")
 * - 2026-11-12 {@link #setFileName}: 저장 전 창의 이름 바꾸기(문서 탭 메뉴, 앱 변경 #42) (docs/chromite/swing-frontend.md "문서 탭 메뉴")
 * - 2026-11-12 서버 출력(DBMS_OUTPUT, 출력으로 가른 PRINT·NOTICE 경고)을 Messages 대신 결과 영역의 Server Output 탭에 씀({@link #isServerOutput},
 *   앱 변경 #54 두 단계 탭) (docs/chromite/swing-frontend.md "결과 영역 두 단계 탭", docs/chromite/swing-server-output.md)
 * - 2026-11-12 실제 계획을 켠 실행이 끝나면 Execution plan 탭에 점({@link #finishActualPlan}, 앱 변경 #58)
 *   (docs/chromite/swing-sql-editor-plus.md "실제 계획 토글 점검")
 * - 2026-11-11 서버 출력을 읽을지 세션 기준으로 물음({@code isServerOutputEnabled(context)}): Oracle {@code SET SERVEROUTPUT ON}으로
 *   설정이 꺼진 연결에서도 그 창의 출력을 읽음 (docs/chromite/oracle-sqlplus-commands.md)
 * - 2026-11-12 쿼리 창은 한 서버의 창(앱 변경 #69, 사용자 결정): 연결 콤보와 전환 처리, 콤보 렌더러·목록 채우기를 지우고 고를 수 없는 서버 표시
 *   ({@code QueryWindowServerIndicator}, 2026-11-12 #74에서 삭제)로 바꿈. 서버 없는 창은 {@link #chooseServer}로 한 번 고름(서버 없이 실행·계획할 때 안내 대신 고르기)
 *   (docs/chromite/swing-frontend.md "쿼리 창은 한 서버의 창")
 * - 2026-11-12 열(사각형) 선택이 있으면 실행(F5)과 문장 명령이 보통 선택처럼 사각형의 글을 실행(Execute From Cursor는 캐럿부터 그대로)
 *   (docs/chromite/swing-sql-column-selection.md "실행")
 * - 2026-11-12 실제 계획 여부를 연결 전에 창의 서버 드라이버로 판단({@link #getActualPlanSupport}, {@link SQLActualPlanSupport}, 앱 변경 #70):
 *   PostgreSQL·MySQL 등은 토글이 처음부터 꺼짐. 전에는 연결된 뒤에야 알아 첫 실행 뒤 꺼졌다
 *   (docs/chromite/swing-sql-editor-plus.md "실제 계획 토글 점검")
 * - 2026-11-12 연결 변경({@link #changeConnection}, 앱 변경 #73, 사용자 결정): 고른 서버로 창을 옮기는 명시적인 명령. 결과 변경 버리기와 열린
 *   트랜잭션을 먼저 묻고, 옛 세션을 닫고, 옛 서버의 결과(고정 포함)·메시지·계획과 Modify 원본 객체를 지움. 서버 고르기와 같은 적용
 *   ({@code applyServer})과 연결 목록({@code listConnections})을 함께 씀. 서버가 있는 창의 Ctrl+9 안내가 연결 변경을 알려 줌
 *   (docs/chromite/swing-frontend.md "쿼리 창의 연결 변경")
 * - 2026-11-12 도구 막대의 서버 표시를 지움(앱 변경 #74, 사용자 결정): 서버 표시 필드·{@code getServerIndicator}와 표시를 고치던 줄 삭제.
 *   서버가 없는 창도 도구 막대의 연결 변경 단추로 서버를 고름 (docs/chromite/swing-frontend.md "도구 막대는 연결 변경부터")
 * - 2026-11-12 창의 서버를 세션 문맥에 알림({@code QueryWindowContext.setServer}): 연결 변경·창 닫기 전에 시작된 작업이 옛 서버에 세션을 열지 않게
 *   (docs/chromite/transactions.md "늦은 작업의 세션")
 * - 2026-11-12 DB 선택: 서버가 알려 준 현재 DB·스키마가 목록에 없으면(Object Explorer 필터로 숨김, DB 하나만 보이는 연결) "&lt; N/A &gt;" 대신 그 이름을
 *   글로 보임({@code getUnlistedDefaultName}). 상태 줄도 그 이름 (앱 변경 #79 검토 후속, docs/chromite/swing-sql-editor-session-ui.md "다시 읽어도 없는 이름")
 * - 2026-11-12 실행 중 문장의 줄 바탕을 강조 파랑(선택과 비슷해 눈에 띄지 않음)에서 테마 키 {@code Chromite.editor.runningStatementBackground}의
 *   연두색으로(앱 변경 #99, 사용자 결정). 캐럿 줄이 그 문장 안이면 현재 줄 색이 표시를 가리지 않음({@code SqlTextArea.setRunningLines}).
 *   오류 문장 표시는 그대로 (docs/chromite/swing-sql-editor-session-ui.md "실행 중 문장 색")
 * - 2026-11-13 개체 탐색기에서 끌어 온 이름을 놓은 자리에 넣음({@code SqlTextArea.ExplorerDropHandler}, 앱 변경 #112,
 *   docs/chromite/swing-explorer-object-actions.md "끌어서 이름 넣기"). 창이 개체의 DB에 있으면 DB를 뺀 이름({@link #getDefaultObjectNames})
 * - 2026-11-22 주석만: {@link #setRestoredDefaults}를 New Query도 씀(활성 창의 DB/스키마를 새 창에, 앱 변경 #172,
 *   docs/chromite/swing-frontend.md "새 쿼리는 활성 탭의 연결과 DB로")
 * - 2026-11-23 주석만: 도구 막대 설명을 지금 구조에 맞춤. 별도 창도 자기 도구 막대를 갖고(앱 변경 #173), 막대마다 자기 창의 쿼리 창 상태를
 *   보이며 그 창에 적용함(앱 변경 #175, docs/chromite/swing-frontend.md "쿼리 창을 별도 창으로")
 * - 2026-11-25 창의 자기 세션이 연결과 함께 끝나면(Disconnect, Reconnect) 보이던 DB/스키마를 다음 세션에 줌({@link #keepDefaultsOfEndedSession}).
 *   전에는 다시 연결한 창이 연결의 기본 DB로 돌아갔다(docs/chromite/swing-sql-editor-session-ui.md "다시 연결 뒤의 DB")
 * - 2026-11-25 DB 선택이 보이는 세션의 기본값이 다른 곳에서 바뀌면 다시 읽음({@link #contextDefaultsChanged}). 주 세션을 함께 쓰는 창이
 *   Modify 뒤 옛 DB를 보이며 다음 문장을 개체의 DB에서 실행했다(docs/chromite/swing-sql-editor-session-ui.md "다른 곳에서 바뀐 세션의 DB")
 * - 2026-11-28 {@link SqlTextArea}는 창이 배율이 다른 화면으로 옮겨지면 토큰 너비를 다시 잼({@link TextAreaScale}, 앱 변경 #187, docs/chromite/design-spec.md "편집기 글꼴과 SQL 색")
 * - 2026-11-28 주석만: {@link #setRestoredDefaults}를 개체에서 연 창도 씀(개체의 DB/스키마, docs/chromite/swing-sql-editor-session-ui.md
 *   "개체에서 연 창의 DB")
 * - 2026-11-28 결과에서 만든 문장의 새 창({@link Host#openScript})이 이 창 세션의 기본 스키마·DB에서 돈다(같은 문서 같은 절)
 * - 2026-11-28 탭 제목 끝(고침 표시 앞)에 창이 실행되는 서버 세션의 번호 "(52)", 탭 도구 설명에 한 줄 "Session ID : 52"(SSMS의 SPID처럼,
 *   앱 변경 #193). 세션이 열릴 때 읽어 둔 값만 쓰고({@link #getServerSessionId}), 바뀌면 1초 타이머가 탭을 고침({@link #refreshSessionId})
 *   (docs/chromite/swing-sql-editor-session-ui.md "탭의 세션 번호")
 * - 2026-11-28 주 문맥을 함께 쓰는 창이 받은 DB가 따로인 세션이면(PostgreSQL) 그 DB의 주 문맥을 함께 씀({@link #openWindowContext}), 끊었다 다시
 *   연결해도 그 DB를 지킴({@link #keepDefaultsOfEndedSession}). 전에는 다른 DB의 개체에서 연 창이 연결의 기본 DB에서 돌았다
 *   (docs/chromite/swing-sql-editor-session-ui.md "개체에서 연 창의 DB")
 * - 2026-11-29 Query Library 머리말 DB가 있는 실행: 주 문맥을 함께 쓰는 PostgreSQL 창은 그 DB의 주 문맥에서 돈다({@link #getRunContext}).
 *   전에는 바인딩이 함께 쓰는 주 세션을 그 DB로 옮기고(연결의 기본 인스턴스) 실행은 옛 DB에서 돌았다. 그 세션의 스키마를 바꿔야 하면 실행하지 않음
 *   (docs/chromite/swing-sql-editor-session-ui.md "Query Library 머리말 DB: 주 세션을 함께 쓰는 창")
 * - 2026-11-29 {@link #setRunDefaults}: 프로시저 실행 창은 실행마다 루틴의 스키마를 본다. 주 문맥을 함께 쓰는 PostgreSQL 창의 스키마가 다르면
 *   Query Library와 같은 글로 실행하지 않는다(사용자가 창의 스키마 목록에서 고름). 전에는 루틴 본문의 스키마 없는 이름이 공유 세션의 스키마로 풀렸다
 *   (docs/chromite/swing-sql-editor-session-ui.md "주 세션을 옮기던 명령: 개체의 DB/스키마에서 여는 창")
 * - 2026-11-29 서버 세션 하나가 모든 DB/스키마를 다루는 연결(SQL Server·MySQL/MariaDB·Oracle)에서 주 세션을 함께 쓰는 창의 실행이 다른 DB/스키마여야 하면
 *   (Query Library 머리말, 프로시저 실행 창) 그 창이 그때부터 자기 세션을 씀({@link #getRunContext}, {@link #takesOwnSession}). 전에는 바인딩의
 *   {@code USE}·{@code ALTER SESSION}과 SQL Server 프로시저 호출 글의 {@code USE}가 함께 쓰는 세션을 옮겨 다른 창이 모두 따라갔다
 *   (docs/chromite/swing-sql-editor-session-ui.md "주 세션을 함께 쓰는 창의 자기 세션")
 * - 2026-11-30 {@link #setScriptPlace}: 글이 개체의 DB/스키마로 옮겨 가는 창(Modify·Go to Source·오류로 가기·새 개체 틀·Schema Compare)도 그 곳을
 *   실행 기준으로 가진다. 주 세션을 함께 쓰는 SQL Server·MySQL/MariaDB·Oracle 창은 그곳으로 연 자기 세션에서 돈다(PostgreSQL은 그대로).
 *   전에는 글의 {@code USE}·{@code ALTER SESSION}이 함께 쓰는 세션을 옮기고, 가운데 문장이 실패하면 돌아오는 문장이 돌지 않아 그 세션이 개체의 곳에 남았다
 *   (앱 변경 #197, docs/chromite/swing-sql-editor-session-ui.md "개체의 곳으로 옮겨 가는 글: 주 세션을 함께 쓰는 창")
 * - 2026-12-01 {@link #scriptPlace} 설명: SQL Server 개체의 CREATE 글 창(CREATE 대상, SQL 생성 ▸ DDL)도 그 곳을 가진다(주석만, 앱 변경 #199, 같은 문서 같은 절)
 * - 2026-12-01 {@link #setScriptLeavesPlace}: 글이 시작하는 곳 밖의 DB/스키마로도 세션을 옮기는 창(삭제·이름 바꾸기·속성·새 개체 미리 보기의 창,
 *   SQL Server 보안·복원 스크립트·여러 DB의 CALL 글)은 주 세션을 함께 쓰는 SQL Server·MySQL/MariaDB·Oracle 연결에서 늘 자기 세션에서 돈다.
 *   공유 세션이 어디에 있든 그런 글은 그 세션을 옮기기 때문이다(앱 변경 #202, docs/chromite/swing-sql-editor-session-ui.md
 *   "여러 곳으로 옮겨 가는 글: 미리 보기·보안·복원 창")
 * - 2026-12-02 {@link #confirmEndSession}: 기본 DB가 아닌 DB의 주 세션에서 도는 마지막 창이 닫히거나 연결을 바꾸기 전 그 세션의 열린 트랜잭션을 물음
 *   ({@link Host#getQueryWindows}로 남는 창을 셈). 전에는 자기 세션만 보아 그 트랜잭션이 어느 창에도 보이지 않게 남았다
 *   (앱 변경 #212, docs/chromite/swing-sql-editor-session-ui.md "다른 DB에 묶인 마지막 창이 떠날 때")
 * - 2026-12-02 {@link RunPlace}, {@link #getRunPlace}, {@link #setRunPlace}: 창의 실행 기준({@link #runDefaults}, {@link #scriptPlace},
 *   {@link #scriptLeavesPlace})이 다시 시작 뒤 복원과 닫은 탭 다시 열기에 남는다({@link QueryWindowRecovery}). 전에는 저장하지 않아, 복원한 프로시저 실행·수정·
 *   CREATE 대상·SQL 생성 ▸ DDL·미리 보기 창이 주 세션을 함께 쓰는 SQL Server·MySQL/MariaDB·Oracle 연결에서 자기 세션을 열지 않고 글의 {@code USE}·
 *   {@code ALTER SESSION}으로 함께 쓰는 세션을 옮겼다(앱 변경 #211, docs/chromite/swing-query-window-recovery.md "실행 기준")
 * - 2026-12-02 읽기 전용 연결은 데이터나 개체를 바꾸는 문장이 있는 실행을 보내기 전에 거절({@code SqlExecutionSafety.checkReadOnly}, {@code @include} 파일 포함).
 *   전에는 드라이버의 {@code setReadOnly}에만 맡겨 SQL Server·Oracle에서 쓰기와 DDL이 실행됐다
 *   (앱 변경 213, docs/chromite/swing-sql-exec-safety.md "읽기 전용 연결의 변경 문 거절")
 * - 2026-12-04 결과를 다시 읽는 동안(모두 가져오기, 다음 행, 필터·정렬, 행 수 세기) 실행처럼 보임: 상태 칸 스피너와 경과 시간, 탭 스피너,
 *   Stop이 그 읽기를 취소, 세션을 쓰는 명령은 꺼짐({@link #startResultRead}, {@link #finishResultRead}, {@link #isSessionBusy}). 전에는 결과 뷰어의
 *   "읽는 중" 글자만 바뀌고 상태 표시줄은 앞 실행의 "쿼리를 실행했습니다."와 시간에 머물렀으며 Stop이 꺼져 있었다
 *   (앱 변경 #243, docs/chromite/swing-result-viewer.md "다시 읽는 동안의 표시")
 * - 2026-12-04 Ctrl+클릭한 데이터베이스 개체의 Object Details를 여는 {@link Host#openObjectDetails}(F7과 같은 길). 전에는 Object Explorer에서
 *   고르기만 했다(앱 변경 242, docs/chromite/swing-sql-editor-ergonomics.md)
 * - 2026-12-05 이름 탐색의 {@code clearMessage}: 성공한 Ctrl+클릭이 앞의 "찾지 못했습니다"가 아직 상태 줄에 있으면 "준비"로 되돌림. 전에는 남았다
 *   (앱 변경 257, docs/chromite/swing-sql-editor-ergonomics.md)
 * - 2026-12-05 중지한 실행 끝의 현재 DB/스키마 읽기({@link #readSessionDefaults})를 실행의 취소된 모니터 대신 자기 모니터로 함. 읽기는 서버에서
 *   성공했지만 쿼리 관리자가 취소된 모니터의 문장을 사용자의 취소 오류로 기록해 네 DB 모두 중지 뒤 ERROR 행이 보였다
 *   (앱 변경 221, docs/chromite/swing-sql-editor-session-ui.md "중지한 실행 끝의 읽기")
 * - 2026-12-06 {@link #readSessionDefaults}의 설명: 쿼리 관리자는 이제 이미 취소된 모니터로 시작한 문장을 취소로 기록하지 않으므로(앱 변경 269)
 *   자기 모니터로 읽는 이유는 취소된 모니터에서 읽지 않는 개체 캐시(아직 읽지 않은 DB·스키마 목록)뿐이다. 동작은 같다
 * - 2026-12-15 탭을 닫거나 연결을 바꿀 때 자동완성이 기억한 스크립트 변수도 버림({@code SqlCompletionPopup.reset})
 *   (앱 변경 359, docs/chromite/swing-sql-completion.md "스크립트 변수와 제어 명령")
 * - 2026-12-15 SQLite에서 확장 불러오기가 꺼져 {@code load_extension}이 거부된 오류에 Messages 링크 "확장 설정 열기"({@link #getErrorAction}).
 *   연결 설정의 Driver Properties {@code enable_load_extension}으로 안내(앱 변경 376, docs/chromite/connection-lifecycle.md
 *   "초기화 SQL과 SQLite 확장 승인")
 * - 2026-12-15 계획 탭의 PostgreSQL EXPLAIN 옵션을 창의 연결에 맞춤(연결·서버 바꿈, 예상 계획) (앱 변경 380,
 *   docs/chromite/swing-sql-editor-plus.md "PostgreSQL 예상 계획 옵션")
 * - 2026-12-15 Query &gt; Isolation Level: 창 세션의 격리 수준 목록·지금 수준·바꾸기({@link #switchIsolation}, 결정 D1)와 실행의 문장 시간 제한
 *   ({@code QueryHandler.getStatementTimeout}, Options &gt; Query Execution, 결정 D3) (앱 변경 392 P29, docs/chromite/transactions.md
 *   "격리 수준 바꾸기", docs/chromite/swing-options.md "Options &gt; Query Execution")
 * - 2026-12-15 결과 그리드 수신기를 {@code ResultSetGridReceiver.forQueryResult}로 만들어, 배치의 각 결과가 그 결과를 만든 문장의 테이블에만
 *   묶인다 (앱 변경 408, docs/chromite/swing-frontend.md "결과 그리드의 테이블 묶기")
 * - 2026-12-15 Query &gt; Load Execution Plan({@link #loadPlan}, SWT {@code load.plan}): 계획 파일을 창 연결의 계획기로 읽어 계획 탭에 보임.
 *   예상 계획에 계획기를 넘겨 계획 파일로 저장할 수 있게 함 (앱 변경 410, P24, docs/chromite/swing-sql-editor-plus.md "계획 파일 저장과 불러오기")
 * - 2026-12-15 포함한({@code @include}) 파일 안의 오류에 그 파일의 위치({@code ErrorReport.filePosition}): 오류 위치로 가기가 그 파일을 열고
 *   그 줄로 감({@link #showLine}, {@link Host#openFileAt}). 편집 영역이 창의 세션을 템플릿 변수 이름 목록에 넘김 (작업 412, SWT 대조 B-R27·S29,
 *   docs/chromite/swing-grid-navigation.md "오류 위치로 가기")
 * - 2026-12-19 결과 탭을 따로 창으로: 결과 창의 제목이 이 창의 제목을 쓰고, 돌아온 결과가 이 창을 보이며({@link Host#showQueryWindow}),
 *   실행 중에는 떼지 않고, 창이 닫히면 결과 창도 닫힘 (앱 변경 448, P44, docs/chromite/swing-sql-editor-ergonomics.md "결과 탭을 따로 창으로")
 * - 2026-12-19 {@link #confirmEndSession}: 연결의 기본 DB의 주 세션에서 도는 마지막 창도 닫히거나 연결을 바꾸기 전 그 세션의 열린 트랜잭션을 물음.
 *   전에는 "다음 새 창이 보인다"며 묻지 않아 창이 없는 동안 트랜잭션이 어느 창에도 보이지 않게 남았다(결함 449,
 *   docs/chromite/swing-sql-editor-session-ui.md "함께 쓰는 주 세션의 마지막 창이 떠날 때")
 * - 2026-12-25 문장마다 묻는 연결 종류의 UPDATE·DELETE 질문이 바뀔 행을 보임({@code QueryHandler.confirmQueryExecution}). 다른 문장의 질문은 전과 같다
 *   (docs/chromite/swing-sql-exec-safety.md "바뀔 행 미리 보기")
 * - 2026-12-26 확인 질문이 저장한 되돌리기 스크립트를 문장의 결과와 견줌({@link #finishUndoScript}): 행 수가 같으면 여는 링크, 다르면 경고, 실패한
 *   문장의 파일은 지우고 결과를 모르면 남김. 문장이 시작한 뒤에는 끝 알림을 처리하다 실패해도 파일을 지우지 않음
 *   ({@link #settleUndoScript}). 여러 문장의 실행에서는 질문에 모두 실행 단추 (docs/chromite/undo-script.md)
 * - 2026-12-26 실행할 DB·스키마가 연결에 없으면 창의 세션을 옮기거나 열기 전에 거절({@link #checkDefaultObjects}), 창에 준 기본 DB·스키마(복원,
 *   New Query, 개체에서 연 창)를 자기 세션에 줄 수 없었으면 다음 실행을 한 번 거절({@link #refuseWrongDefaults}). 전에는 조용히 세션이 있던 DB에서
 *   돌았다. 공유 세션을 떠날지는 이름을 글자 그대로 비교({@link #changesDefaults}) (앱 변경 727, docs/chromite/swing-query-library.md
 *   "머리말 DB를 쓸 수 없을 때", docs/chromite/swing-sql-editor-session-ui.md "준 DB를 쓸 수 없는 창")
 * - 2026-12-26 쓰기 전에 연결 이름을 입력하게 하는 연결 유형: 실행의 첫 쓰기를 묻는 질문이 이름을 입력하게 함
 *   ({@code QueryHandler.isConnectionNameRequired}) (작업 721, docs/chromite/production-protection.md)
 * - 2026-12-26 연결 유형의 쓰기 허용 시간이 실행 도중에 끝나면 다음 쓰는 문장부터 거절({@code setStoppedByWriteHoursEnd}) (작업 722,
 *   docs/chromite/production-protection.md "쓰기 허용 시간")
 * - 2026-12-26 쿼리 기록과 Query Manager에서 연 창은 첫 실행·계획을 기록의 DB/스키마에서 하고, 쓸 수 없으면 거절({@link #setRecordedPlace},
 *   {@link #openRecordedPlace}). 기록에는 문장이 시작한 DB/스키마를 남기고, 조회·DML로 시작해도 USE나 set_config가 있는 문장 뒤와 실패한 문장 뒤에
 *   세션의 DB를 다시 읽음({@link #isPlainDataStatement}). 전에는 연결의 기본 DB에서 돌았다
 *   (작업 735, docs/chromite/swing-sql-editor-plus.md "기록의 DB에서 다시 실행")
 * - 2026-12-26 거절한 {@code @include} 파일은 실행의 오류로 끝남: 메시지 탭이 거절 뒤에 "사용자가 쿼리를 취소했습니다."라고도 했고 SQL 터미널에는
 *   거절이 보이지 않았다 (작업 737, docs/chromite/swing-query-commands.md "@include")
 * - 2026-12-26 결과의 컨테이너에 문장이 시작한 DB/스키마를 넘김({@link SQLQueryDataContainer#setResultPlace}): 창을 다른 곳으로 옮긴 뒤의
 *   다시 읽기를 컨테이너가 거절한다 (작업 741, docs/chromite/swing-sql-editor-plus.md "결과가 나온 DB에서만 다시 읽기")
 * - 2026-12-26 같은 연결의 다른 읽기 때문에 취소가 미뤄진 동안 상태 칸이 그 까닭을 말함({@link #getCancelingText})
 *   (작업 746, docs/chromite/transactions.md "다른 세션이 결과를 읽는 동안")
 * - 2026-12-27 보내지 못한 중지를 메시지에 알리고({@link #cancelFailed}) 중지를 다시 누를 수 있게 함. 그 뒤 스스로 끝난 문장은 완료로 적음.
 *   전에는 문장이 끝까지 도는 동안 "취소하는 중"이고 중지가 꺼져 있었다 (작업 787, docs/chromite/cancel-busy-connection.md "보내지 못한 취소")
 * - 2026-12-27 문장의 결과로 되돌리기 스크립트의 끝을 정하는 {@link #finishUndoScript}를 Agent의 호출도 씀 (작업 767, docs/chromite/undo-script.md "Chromite Agent")
 * - 2026-12-27 {@code @ai}가 만든 UPDATE·DELETE의 질문을 실행의 세션({@link RunContext})이 맡음 (작업 767, docs/chromite/undo-script.md "@ai")
 * - 2026-12-27 되돌리기 스크립트에 행이 없는 테이블을 실행 뒤의 메시지에도 적음 (작업 768)
 * - 2026-12-27 자동 커밋에서 멈춘 문장이 이미 적용되었을 수 있으면 취소 메시지 아래에 씀
 *   (작업 894, docs/chromite/transactions.md "드라이버가 만든 취소")
 * - 2026-12-27 오류의 줄 찾기를 {@link SQLErrorPosition}으로 옮김: SQL 스크립트 작업이 같은 줄을 알림 (작업 928,
 *   docs/chromite/swing-query-commands.md "@include")
 * - 2026-12-28 에이전트나 같은 세션의 다른 창이 바꾼 트랜잭션을 1초 시계를 기다리지 않고 보임({@link #transactionStateChanged}). 전에는 그동안
 *   Commit·Roll Back이 꺼져 있었다 (작업 993, docs/chromite/transactions.md "다른 곳의 작업이 곧바로 보임")
 * - 2026-12-28 지금 문장의 번호({@link #getStatementNumber})를 문장마다 스크립트의 모든 문장을 훑어 세지 않음 (작업 1052)
 * - 2026-12-28 직접 친 EXPLAIN의 결과에 든 계획을 Execution plan 탭에도 보임({@link ExplainResultReceiver}) (작업 1130,
 *   docs/chromite/swing-sql-editor-plus.md "직접 친 EXPLAIN의 계획")
 * - 2026-12-29 앱의 HTML 글을 {@link UiHtml#own}으로 표시: 표시하지 않은 글은 {@code <html>}로 시작해도 글자 그대로 보임 (작업 1157, docs/chromite/outside-text.md)
 * - 2026-12-29 이름을 찾는 자리({@link #readSessionPlace}): 쿼리 디자이너가 창의 문장을 읽을 때 쓴다 (docs/chromite/query-designer.md
 *   "쿼리 창의 문장")
 * - 2026-12-30 문장을 들어온 줄바꿈 그대로 실행하고 저장({@link SqlDocument}, {@link SqlSentText}): 실행의 자리는 모두 보내는 글의 것이고
 *   편집기에 보일 때만 문서의 자리로 바꾼다. 전에는 CRLF 파일의 문자열 값이 LF로 저장됐다 (작업 1325, docs/chromite/swing-sql-editor-plus.md "줄바꿈")
 * - 2026-12-30 {@code @include} 파일의 오류 자리도 편집기처럼 홀로 있는 CR을 줄 끝으로 셈: 그 파일을 열어 보이는 자리다 (작업 1325)
 * - 2027-01-02 파일을 쿼리 라이브러리의 Git 명령이 바꾸면 새로 읽거나 알림({@link #fileChanged}) (작업 1448,
 *   docs/chromite/swing-query-library.md "바뀐 SQL 파일의 창")
 * - 2027-01-02 저장하기 전에 디스크의 파일을 마지막으로 읽거나 쓴 것과 비교({@link #isFileChanged}) (작업 1488,
 *   docs/chromite/swing-sql-editor-plus.md "저장할 때 디스크의 파일과 비교")
 */
final class SqlEditorPanel extends JPanel {

    private static final Log log = Log.getLog(SqlEditorPanel.class);
    // The folder of the last loaded plan file (Load Execution Plan), for the next one
    @Nullable
    private static File lastPlanDirectory;

    private static final DateTimeFormatter COMPLETION_TIME_FORMAT = DateTimeFormatter.ISO_OFFSET_DATE_TIME;
    /**
     * SQLSTATE class of the SQL standard's warnings ({@link #isServerOutput}).
     */
    private static final String SQL_STATE_WARNING_CLASS = "01"; //$NON-NLS-1$
    /**
     * First SQL Server message number of user messages ({@code RAISERROR} without a number gives 50000).
     */
    private static final int SQL_SERVER_USER_MESSAGE_CODE = 50000;

    /**
     * The main window side of an editor.
     */
    interface Host {
        /**
         * The results of the editor changed; brings a result tab or the Messages tab to the front, and shows the
         * Results card if it is the active editor.
         */
        void showResults(@NotNull SqlEditorPanel editor, boolean messages);

        /**
         * Execution or a plan started or finished, or a stop was requested: what can run now changed (Query menu and
         * SQL Editor tool bar state, {@link #canExecute()}).
         */
        void executionStateChanged(@NotNull SqlEditorPanel editor);

        /**
         * Shows a database object of the editor's text in Object Explorer (Ctrl+click on its name).
         */
        void revealNode(@NotNull DBNDatabaseNode node);

        /**
         * Opens (or shows) the Object Details document of a database object of the editor's text (Ctrl+click on its
         * name), as {@link ObjectExplorerPanel.QueryWindows#openObjectDetails} does for F7.
         */
        void openObjectDetails(@NotNull DBNDatabaseNode node);

        /**
         * The tab title or tool tip changed (file name, connection, modified marker).
         */
        void titleChanged(@NotNull SqlEditorPanel editor);

        /**
         * Brings the query window into view: its tab selected, or its window of its own to the front.
         */
        void showQueryWindow(@NotNull SqlEditorPanel editor);

        /**
         * Opens an undo script in a query window of its connection and database (or shows the window that has it open). It is
         * not run.
         *
         * @param names the database/schema its statement ran in, null when unknown
         */
        void openUndoScript(@NotNull Path file, @Nullable DBPDataSourceContainer dataSource, @Nullable DefaultObjectNames names);

        /**
         * Brings the Execution plan tab of the editor to the front.
         */
        void showPlan(@NotNull SqlEditorPanel editor);

        /**
         * Brings the Terminal tab of the editor to the front (a run while Query &gt; SQL Terminal is on).
         */
        void showTerminal(@NotNull SqlEditorPanel editor);

        /**
         * Opens a script in a new query window of a connection (statements made from a result), in a database and schema
         * as {@link ObjectExplorerPanel.QueryWindows#openScript(DBPDataSourceContainer, DBSObject, String, long, boolean)}.
         *
         * @param location where the new window runs (the default schema or database of the result's session), or null
         * @param maxRows  rows to read if it runs, 0 for the default
         * @param execute  run it right away
         */
        void openScript(@NotNull DBPDataSourceContainer dataSource, @Nullable DBSObject location, @NotNull String script, long maxRows,
                        boolean execute);

        /**
         * Opens a SQL file as File &gt; Open does (or shows its window) and goes to a line of it (Go to Error on an error
         * of an {@code @include} file).
         *
         * @param line   1-based line
         * @param column 1-based column, 0 for the line start
         */
        void openFileAt(@NotNull Path file, int line, int column);

        /**
         * All query windows: tabs, windows of their own and the right pane's ({@link #confirmEndSession}: whether another
         * window still runs in a session this one leaves).
         */
        @NotNull
        List<SqlEditorPanel> getQueryWindows();
    }

    private static final String NOT_AVAILABLE = "< N/A >"; //$NON-NLS-1$
    static final int TRANSACTION_CHANGE_DELAY_MS = 50;
    /**
     * Words of a text that starts as a query or data change and may still move the session ({@link #isPlainDataStatement}).
     */
    private static final Pattern SESSION_MOVING_WORD = Pattern.compile("\\b(?:use|set_config)\\b", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    /**
     * Bound property of the modified state ({@link #isDirty()}), for components of the window that follow it (the Save
     * button of a Query Library header).
     */
    static final String DIRTY_PROPERTY = "dirty"; //$NON-NLS-1$
    /**
     * Width of the database/schema picker, also of the empty picker shown without a query window so that the tool bar
     * does not move; longer names end in an ellipsis and are whole in the tool tip ({@link #updatePickerToolTips}).
     */
    static final int SCHEMA_PICKER_WIDTH = 200;
    private static final int PICKER_MIN_WIDTH = 100;

    private final Host host;
    // EDT only
    @Nullable
    private DBPDataSourceContainer dataSourceContainer;
    private String fileName;
    @Nullable
    private Path file;
    /**
     * Format (charset, BOM, line separator) of the file, and the hash of the bytes that were read or written last; its text is
     * not kept up to date.
     */
    private SqlFileContent fileFormat;
    @Nullable
    private DiskNotice diskNotice;
    private boolean dirty;
    private long maxRows;
    private final JComboBox<Object> schemaCombo = new JComboBox<>();
    private boolean updatingCombos;
    private boolean schemaChangeSupported;
    private int schemaSerial;
    // The next read of the pickers first reads the session's database/schema from the server (refreshOpenTransaction)
    private final AtomicBoolean sessionReadPending = new AtomicBoolean();
    private final Object sessionReadLock = new Object();
    // EDT only: a newer read of the auto-commit state replaces older ones still running
    private int transactionSerial;
    @Nullable
    private SchemaState schemaState;
    private final SqlTextArea textArea;
    private final SqlCompletionPopup completion;
    // Before the results view, whose tab row has the Execution plan tab
    private final ExecutionPlanView planView = new ExecutionPlanView();
    private final QueryResultsView resultsView = new QueryResultsView(new QueryResultsView.Listener() {
        @Override
        public void showMessages() {
            host.showResults(SqlEditorPanel.this, true);
        }

        @Override
        public void resultsEditStateChanged() {
            updateActions();
        }

        @Override
        public void resultsRowsChanged() {
            // Another tab was selected, or a grid was read again after the run (filter, sort, more rows)
            updateRowCount();
        }

        @Override
        public void resultReadStarted(@NotNull AbstractJob job, @NotNull String text) {
            startResultRead(job, text);
        }

        @Override
        public void resultReadFinished(@NotNull AbstractJob job, boolean failed, boolean canceled) {
            finishResultRead(job, failed, canceled);
        }

        @Override
        public void goToSource(int offset) {
            // Go to Error (SWT GoToErrorAction): the position the error names, its line marked
            int length = textArea.getDocument().getLength();
            int position = Math.clamp(offset, 0, length);
            int line = 0;
            try {
                line = textArea.getLineOfOffset(position);
            } catch (BadLocationException e) {
                log.debug("Error position out of the text: " + position); //$NON-NLS-1$
            }
            showSourcePosition(new SourcePosition(position, position, List.of(line)));
        }

        @Override
        public void goToFile(@NotNull QueryResultsView.FilePosition position) {
            // An error of an @include file: the file opens (File > Open) at the error
            host.openFileAt(position.file(), position.line(), position.column());
        }

        @Override
        public void openScript(@NotNull DBPDataSourceContainer container, @Nullable DBSObject location, @NotNull String script) {
            // Generate SQL from a result: never run here
            host.openScript(container, location, script, 0, false);
        }

        @Override
        public void openUndoScript(@NotNull Path file, @NotNull DBPDataSourceContainer container, @Nullable DefaultObjectNames names) {
            host.openUndoScript(file, container, names);
        }

        @NotNull
        @Override
        public String getQueryWindowTitle() {
            return getTitle();
        }

        @Override
        public boolean isRunning() {
            return execution != null;
        }

        @Override
        public void showQueryWindow() {
            host.showQueryWindow(SqlEditorPanel.this);
            host.showResults(SqlEditorPanel.this, false);
        }
    }, planView.getComponent());
    // EDT only: rows the last run read (all its results), shown while no result tab is selected; null while not known yet
    @Nullable
    private Long runRows;
    /**
     * Reads of result rows after the run that go on now (Fetch next, Fetch all, a re-read with a filter or sort, Count
     * Rows), oldest first (EDT only). They use the window's session as a run does, so the window shows them as running
     * and Stop cancels them ({@link #startResultRead}).
     */
    private final Map<AbstractJob, ResultRead> resultReads = new LinkedHashMap<>();
    // EDT only: Query > Include Actual Execution Plan for this window
    private boolean includeActualPlan;
    // EDT only
    private boolean explaining;
    // EDT only: Query > SQL Terminal for this window; the terminal keeps its output across runs
    private boolean terminalEnabled;
    private final SqlTerminalView terminalView = new SqlTerminalView();
    private final QueryStatusLine statusLine = new QueryStatusLine();
    private final Timer elapsedTimer;
    private final Timer transactionTimer;
    // Work outside this window's runs (the Chromite Agent, another window of the session) changed the transaction: shown
    // once for all changes of the delay. Starting it again while it waits does nothing, so a running load can't put it off
    private final Timer transactionChangeTimer;
    private final Consumer<DBCExecutionContext> transactionStateListener = this::transactionStateChanged;
    /**
     * The open transaction the status line shows (EDT only), null when there is none.
     */
    @Nullable
    private QMTransactionState openTransaction;
    // The open transaction at the last refreshOpenTransaction, which reads the session again after its end
    @Nullable
    private QMTransactionState checkedTransaction;
    // The commit mode (manual = true) the query manager last reported for the window's session, or null
    @Nullable
    private Boolean shownTransactionMode;
    // EDT only: the commit mode the status line shows (auto-commit = true), null while unknown or not connected
    @Nullable
    private Boolean shownAutoCommit;
    // EDT only: Query > Auto-Commit is switching the session's mode
    private boolean switchingCommitMode;
    // EDT only: the session number the tab showed at the last check (refreshSessionId), null while it showed none
    @Nullable
    private String shownSessionId;
    private final Object jobLock = new Object();
    // EDT only
    @Nullable
    private Execution execution;
    @Nullable
    private SqlEditorExtension extension;
    // EDT only: the values of a bound run reopened from the query history (its ":name" parameters are bound again), or null
    @Nullable
    private QueryParameterBinder.Recorded recordedParameters;
    // EDT only: the next run uses the recorded values without asking (History: Execute)
    private boolean runRecordedWithoutAsking;
    @Nullable
    private Runnable executionFinishedListener;
    // EDT only: the object whose definition this window edits (Modify), or null
    @Nullable
    private DBSObject sourceObject;
    // EDT only: line highlights of compile errors (cleared when a run starts)
    private final List<Object> errorLineMarks = new ArrayList<>();
    // EDT only: the statement that runs now (line highlights and the gutter icon), and the statements that failed in
    // the last run (kept until the next run)
    private final List<Object> runningStatementMarks = new ArrayList<>();
    @Nullable
    private GutterIconInfo runningStatementIcon;
    private final List<Object> failedStatementMarks = new ArrayList<>();
    private final List<GutterIconInfo> failedStatementIcons = new ArrayList<>();
    // The tab icon while the window runs
    private final SpinnerIcon tabSpinner = new SpinnerIcon();
    // The window's session: its own context or the connection's main context
    private final QueryWindowContext windowContext = new QueryWindowContext(this::getFileName);
    // The @set variables of the window: the parent of each run's script context, so what a run sets stays for the next runs
    private final SQLScriptContext windowVariables;
    // Object Explorer containers to read again after DDL of this window's runs
    private final SqlMetadataRefresh metadataRefresh = new SqlMetadataRefresh();
    /**
     * The default database/schema a restored window had before the restart ({@link QueryWindowRecovery}), or the window
     * showed when its own session ended with the connection ({@link #keepDefaultsOfEndedSession}), applied to its own
     * session when the session first opens ({@link #openWindowContext}); null when there is none or it was applied. Guarded
     * by the lock: a run waits until another job has applied it.
     */
    @Nullable
    private DefaultObjectNames restoredDefaults;
    private final Object restoredDefaultsLock = new Object();
    /**
     * Why the restored default database/schema could not be applied to the window's own session ({@link #openWindowContext}):
     * the next run or plan is refused with it once ({@link #refuseWrongDefaults}), as the window was meant to run
     * elsewhere. Null when there is nothing to refuse, or after the user picked a database or changed the connection.
     */
    @Nullable
    private volatile DBException defaultsRefusal;
    /**
     * The database/schema every run of the window is meant for when no binding names one ({@link #setRunDefaults}: an
     * Execute Procedure window), checked as a Query Library header is ({@link #getRunContext}); null for other windows.
     */
    @Nullable
    private volatile DefaultObjectNames runDefaults;
    /**
     * The database/schema the window's script moves its session to ({@link #setScriptPlace}: a Modify, Go to Source, New
     * template, Schema Compare or SQL Server CREATE text window), checked by every run that has no other database/schema
     * ({@link #getRunContext}); null for other windows.
     */
    @Nullable
    private volatile DefaultObjectNames scriptPlace;
    /**
     * The window's script moves its session also to other databases/schemas than {@link #scriptPlace}
     * ({@link #setScriptLeavesPlace}), checked by every run ({@link #getRunContext}); false for other windows.
     */
    private volatile boolean scriptLeavesPlace;
    /**
     * Where the window's text ran before ({@link #setRecordedPlace}: Query History, Query Manager) until its first run or
     * plan is there ({@link #openRecordedPlace}); null for other windows, and after the user picked a database or changed
     * the connection.
     */
    @Nullable
    private volatile RecordedPlace recordedPlace;

    /**
     * @param dataSourceContainer server (connection) of the query window, or null to choose it once later ({@link #chooseServer})
     * @param fileName            name of the new query ({@code SQLQueryN.sql}) until it is saved to a file
     */
    SqlEditorPanel(@Nullable DBPDataSourceContainer dataSourceContainer, @NotNull String fileName, @NotNull Host host) {
        super(new BorderLayout());
        this.dataSourceContainer = dataSourceContainer;
        windowContext.setServer(dataSourceContainer);
        this.fileName = fileName;
        this.fileFormat = SqlFileContent.newFile("");
        this.host = host;
        // Variable names are normalized with the dialect of the window's session (job thread: QueryWindowContext reads are lock-free)
        this.windowVariables = new SQLScriptContext(null, this::getExecutionContext, null, Writer.nullWriter(), null);
        planView.setLoadAction(this::loadPlan);

        textArea = new SqlTextArea();
        // The connection and session at the time of the request (a window without a server gets one later, the session opens later)
        completion = new SqlCompletionPopup(textArea, this::getDataSourceContainer, this::getExecutionContext);
        // Table and column names of template variables, with the session of the time Tab goes to the variable
        textArea.setExecutionContextSupplier(this::getExecutionContext);
        // Hover documentation and Ctrl+click of names, with the connection and session at the time of the request
        SqlObjectNavigation.install(textArea, new SqlObjectNavigation.Host() {
            @Nullable
            @Override
            public DBPDataSourceContainer getDataSourceContainer() {
                return SqlEditorPanel.this.getDataSourceContainer();
            }

            @Nullable
            @Override
            public DBCExecutionContext getExecutionContext() {
                return SqlEditorPanel.this.getExecutionContext();
            }

            @Override
            public void revealNode(@NotNull DBNDatabaseNode node) {
                host.revealNode(node);
            }

            @Override
            public void openObjectDetails(@NotNull DBNDatabaseNode node) {
                host.openObjectDetails(node);
            }

            @Override
            public void showMessage(@NotNull String message) {
                if (execution == null) {
                    statusLine.setState(QueryStatusLine.State.READY, message);
                }
            }

            @Override
            public void clearMessage(@NotNull String message) {
                if (statusLine.isShowingState(message)) {
                    statusLine.setState(QueryStatusLine.State.READY, EditorMessages.editor_status_ready);
                }
            }
        });
        RTextScrollPane scrollPane = new RTextScrollPane(textArea, true);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        // The icon column beside the line numbers: the statement that runs now and the ones that failed
        scrollPane.setIconRowHeaderEnabled(true);
        // The gutter takes its colors from the theme too, so the theme is applied once the scroll pane exists
        textArea.applyTheme();

        createPickers();
        add(scrollPane, BorderLayout.CENTER);

        elapsedTimer = new Timer(250, e -> {
            if (isSessionBusy()) {
                showRunState();
            }
        });
        // The open transaction segment counts up; the query manager's state is in memory, so a read each second is cheap.
        // The session number is in memory too
        transactionTimer = new Timer(1000, e -> {
            refreshOpenTransaction();
            refreshSessionId();
        });
        transactionTimer.start();
        transactionChangeTimer = new Timer(TRANSACTION_CHANGE_DELAY_MS, e -> showOpenTransaction());
        transactionChangeTimer.setRepeats(false);
        QMUtils.addTransactionStateListener(transactionStateListener);
        statusLine.setOpenTransactionActions(new QueryStatusLine.OpenTransactionActions() {
            @Override
            public void end(@NotNull QMTransactionState transaction, boolean commit) {
                endOpenTransaction(transaction, commit);
            }

            @Override
            public void endReadOnly(@NotNull QMTransactionState transaction) {
                DBCExecutionContext context = getExecutionContext();
                if (context != null) {
                    SwingIdleTransactionService.endReadOnlyTransaction(SqlEditorPanel.this, context, transaction.getTransactionStartTime(),
                        SqlEditorPanel.this::refreshOpenTransaction);
                }
            }

            @Override
            public void showLog() {
                showTransactionLog();
            }
        });
        statusLine.setConnection(dataSourceContainer);
        // The commit mode segment only leads to the connection's Auto-commit setting (user decision 2026-11-07)
        statusLine.setTransactionAction(() -> {
            if (this.dataSourceContainer != null) {
                ConnectionCommands.editAutoCommit(this, this.dataSourceContainer);
            }
        });
        textArea.addCaretListener(e -> updateCaretPosition());
        updateCaretPosition();
        textArea.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                setDirty(true);
                if (execution != null) {
                    execution.edits.add(new int[]{e.getOffset(), e.getLength()});
                }
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                setDirty(true);
                if (execution != null) {
                    execution.edits.add(new int[]{e.getOffset(), -e.getLength()});
                }
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                // Attribute changes do not modify the text
            }
        });
        refreshSchemas();
    }

    /**
     * SSMS-like tab title: {@code SQLQuery1.sql - connection (52)*} (the server's number of the session the window runs
     * in while it has one, {@code *} while modified).
     */
    @NotNull
    String getTitle() {
        String sessionId = getServerSessionId();
        return fileName + " - " + (dataSourceContainer != null ? dataSourceContainer.getName() : EditorMessages.editor_common_not_connected) //$NON-NLS-1$
            + (sessionId != null ? " (" + sessionId + ")" : "") + (dirty ? "*" : ""); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /**
     * Tab tool tip: the full file path (or the name of a query that was never saved), the connection with its server and,
     * while the window has a session, its number.
     */
    @NotNull
    String getToolTip() {
        String location = file != null ? file.toString() : NLS.bind(EditorMessages.editor_sql_tip_not_saved, fileName);
        String connection = dataSourceContainer == null ? EditorMessages.editor_sql_tip_not_connected
            : NLS.bind(EditorMessages.editor_sql_tip_connection, dataSourceContainer.getName(), QueryStatusLine.describeServerDetails(dataSourceContainer));
        String sessionId = getServerSessionId();
        return UiHtml.own("<html>" + CommonUtils.escapeHtml(location) + "<br>" + CommonUtils.escapeHtml(connection) //$NON-NLS-1$ //$NON-NLS-2$
            + (sessionId != null ? "<br>" + CommonUtils.escapeHtml(NLS.bind(EditorMessages.editor_sql_tip_session_id, sessionId)) : "") //$NON-NLS-1$ //$NON-NLS-2$
            + "</html>"); //$NON-NLS-1$
    }

    /**
     * The server's number of the session the window runs in now (its own, or the main session it shares: the
     * connection's, or that of the database it was bound to, {@link QueryWindowContext#shareInstance}),
     * as the session stored it when it opened: no server call (EDT). Null while the window has no session.
     */
    @Nullable
    private String getServerSessionId() {
        DBCExecutionContext context = getExecutionContext();
        return context != null ? context.getServerSessionId() : null;
    }

    @Nullable
    DBPDataSourceContainer getDataSourceContainer() {
        return dataSourceContainer;
    }

    @Nullable
    Path getFile() {
        return file;
    }

    /**
     * File name for Save As: the file's name, or {@code SQLQueryN.sql} for a query that was never saved.
     */
    @NotNull
    String getFileName() {
        return fileName;
    }

    boolean isDirty() {
        return dirty;
    }

    /**
     * The editor text in the format of its file, with the line breaks it came with ({@link SqlDocument}).
     */
    @NotNull
    SqlFileContent getContent() {
        return fileFormat.withText(textArea.getSentText(textArea.getText()).text());
    }

    /**
     * Replaces the text without marking the editor modified: a file that was opened, or a generated script.
     *
     * @param file the file the content was read from, or null for a script that is not a file yet
     */
    void setContent(@NotNull SqlFileContent content, @Nullable Path file) {
        textArea.setText(content.editorText());
        textArea.setLineEnds(content.text(), content.lineSeparator());
        textArea.setCaretPosition(0);
        textArea.discardAllEdits();
        fileFormat = content;
        hideDiskNotice();
        if (file != null) {
            this.file = file;
            this.fileName = file.getFileName().toString();
        }
        boolean wasDirty = dirty;
        dirty = false;
        host.titleChanged(this);
        firePropertyChange(DIRTY_PROPERTY, wasDirty, false);
    }

    /**
     * The text was written to a file (Save, Save As).
     */
    void saved(@NotNull Path file, @NotNull SqlFileContent content) {
        this.file = file;
        this.fileName = file.getFileName().toString();
        // A new query's lines have the platform's line breaks in the file now, and in the runs that follow
        this.fileFormat = content.written();
        hideDiskNotice();
        textArea.setLineSeparator(fileFormat.lineSeparator());
        boolean wasDirty = dirty;
        dirty = false;
        host.titleChanged(this);
        firePropertyChange(DIRTY_PROPERTY, wasDirty, false);
    }

    /**
     * A Git command of the query library changed or deleted the window's file. A window without changes shows the new version and
     * says so; a changed window keeps its text and offers Reload, as {@link QueryLibraryEditor} does for a query.
     *
     * @param onDisk the file as it is now, null if it is gone
     */
    void fileChanged(@Nullable SqlFileContent onDisk) {
        if (onDisk != null && onDisk.text().equals(getContent().text())) {
            fileFormat = onDisk;
            hideDiskNotice();
            return;
        }
        boolean reload = onDisk != null && !dirty;
        if (reload) {
            setContent(onDisk, file);
        }
        if (diskNotice == null) {
            diskNotice = new DiskNotice(this::reloadFile, () -> { });
            add(diskNotice, BorderLayout.NORTH);
        }
        String time = LocalTime.now().withNano(0).toString();
        diskNotice.show(!reload, NLS.bind(reload ? CoreMessages.sql_file_reloaded
            : onDisk == null ? CoreMessages.sql_file_gone : CoreMessages.sql_file_changed, time), onDisk != null && !reload);
    }

    /**
     * Whether the file is no longer the one that the window read or wrote last, so that writing it would undo somebody's change. It
     * is not if the file already is what would be written.
     *
     * @param content what the window is about to write
     * @throws IOException the file can't be reached, or the content can't be written
     */
    boolean isFileChanged(@NotNull SqlFileContent content) throws IOException {
        byte[] onDisk;
        try {
            onDisk = Files.readAllBytes(file);
        } catch (NoSuchFileException e) {
            // Without the folder writing fails anyway
            return fileFormat.fileHash() != null && Files.isDirectory(file.getParent());
        } catch (AccessDeniedException e) {
            return true;
        }
        return !SqlFileContent.hash(onDisk).equals(fileFormat.fileHash()) && !Arrays.equals(onDisk, content.encode());
    }

    /**
     * Hash of the file that the window read or wrote last ({@link SqlFileContent#fileHash}), or null.
     */
    @Nullable
    String getFileHash() {
        return fileFormat.fileHash();
    }

    private void hideDiskNotice() {
        if (diskNotice != null) {
            diskNotice.setVisible(false);
        }
    }

    private void reloadFile() {
        try {
            setContent(SqlFileContent.read(file), file);
        } catch (IOException e) {
            DBWorkbench.getPlatformUI().showError(ToolsMessages.library_disk_reload, NLS.bind(CoreMessages.main_cant_open, file), e);
        }
    }

    /**
     * The window's file was renamed or its folder renamed (Scripts tool window): the window keeps its text and modified
     * state, and saves to the new file.
     */
    void fileMoved(@NotNull Path file) {
        this.file = file;
        this.fileName = file.getFileName().toString();
        host.titleChanged(this);
    }

    /**
     * Rename of a window that was never saved (document tab menu): its name changes, in the tab title and as the file
     * name Save proposes.
     */
    void setFileName(@NotNull String fileName) {
        this.fileName = fileName;
        host.titleChanged(this);
    }

    /**
     * Makes this window a window of another document kind (a Query Library query): its header goes above the editor,
     * and saving, the tab icon and parameter binding come from the extension.
     */
    void setExtension(@NotNull SqlEditorExtension extension) {
        this.extension = extension;
        JComponent header = extension.getHeader();
        if (header != null) {
            add(header, BorderLayout.NORTH);
        }
        host.titleChanged(this);
    }

    @Nullable
    SqlEditorExtension getExtension() {
        return extension;
    }

    /**
     * Makes the window bind the {@code :name} parameters of its text with the values of a run reopened from the query
     * history (asked with those values first, unless {@code withoutAsking} for the next run).
     */
    void setRecordedParameters(@NotNull QueryParameterBinder.Recorded recorded, boolean withoutAsking) {
        this.recordedParameters = recorded;
        this.runRecordedWithoutAsking = withoutAsking;
    }

    /**
     * Called in the EDT whenever a run of this window has ended, also after errors and cancels (a Modify window reads its
     * object again in Object Explorer).
     */
    void setExecutionFinishedListener(@Nullable Runnable listener) {
        this.executionFinishedListener = listener;
    }

    /**
     * The object whose definition the window edits (Modify), for Query &gt; Debug… and Trace Execution…; null for other windows.
     */
    @Nullable
    DBSObject getSourceObject() {
        return sourceObject;
    }

    void setSourceObject(@Nullable DBSObject sourceObject) {
        this.sourceObject = sourceObject;
    }

    /**
     * A place in the text to show: the selection and the lines to mark as compile errors.
     *
     * @param start      selection start (caret when {@code end == start})
     * @param errorLines 0-based lines marked with the error color
     */
    record SourcePosition(int start, int end, @NotNull List<Integer> errorLines) {
    }

    /**
     * Selects a range, scrolls to it and marks error lines (Go to Source Code, Go to Error). The marks stay until the
     * next run or the next call.
     */
    void showSourcePosition(@NotNull SourcePosition position) {
        markErrorLines(position.errorLines());
        int length = textArea.getDocument().getLength();
        int start = Math.max(0, Math.min(position.start(), length));
        int end = Math.max(start, Math.min(position.end(), length));
        textArea.setCaretPosition(start);
        textArea.moveCaretPosition(end);
        textArea.requestFocusInWindow();
    }

    /**
     * Goes to a line and column of the text and marks the line as an error line (Go to Error on an error of this file
     * that an {@code @include} command of another window ran).
     *
     * @param line   1-based line
     * @param column 1-based column, 0 for the line start
     */
    void showLine(int line, int column) {
        Element root = textArea.getDocument().getDefaultRootElement();
        int index = Math.clamp(line - 1, 0, root.getElementCount() - 1);
        Element lineElement = root.getElement(index);
        // Within the line (the file may have changed since the run)
        int offset = Math.min(lineElement.getStartOffset() + Math.max(column - 1, 0), lineElement.getEndOffset() - 1);
        showSourcePosition(new SourcePosition(offset, offset, List.of(index)));
    }

    /**
     * Marks lines with the error color, replacing earlier marks (EDT).
     */
    private void markErrorLines(@NotNull List<Integer> lines) {
        clearErrorLines();
        addErrorLines(lines);
    }

    /**
     * Marks more lines with the error color, keeping the earlier marks (EDT).
     */
    private void addErrorLines(@NotNull List<Integer> lines) {
        Color red = UIManager.getColor("Chromite.status.error"); //$NON-NLS-1$
        Color base = red != null ? red : Color.RED;
        Color color = new Color(base.getRed(), base.getGreen(), base.getBlue(), 50);
        for (int line : lines) {
            if (line >= 0 && line < textArea.getLineCount()) {
                try {
                    errorLineMarks.add(textArea.addLineHighlight(line, color));
                } catch (BadLocationException e) {
                    log.debug("Error line out of the text: " + line); //$NON-NLS-1$
                }
            }
        }
    }

    private void clearErrorLines() {
        errorLineMarks.forEach(textArea::removeLineHighlight);
        errorLineMarks.clear();
    }

    /**
     * The state cell while a run goes on (EDT): the spinner and "Executing 2/3 · 00:00:12", or the preparation or cancel
     * text with the elapsed time. Without a run, the oldest read of result rows the same way ("Reading… · 00:00:05").
     */
    private void showRunState() {
        Execution run = execution;
        if (run == null) {
            if (!resultReads.isEmpty()) {
                ResultRead read = resultReads.values().iterator().next();
                statusLine.setState(QueryStatusLine.State.EXECUTING, NLS.bind(EditorMessages.editor_sql_state_elapsed,
                    read.cancelRequested ? getCancelingText() : read.text,
                    formatElapsed(System.currentTimeMillis() - read.startTime, false)));
            }
            return;
        }
        String elapsed = formatElapsed(System.currentTimeMillis() - run.startTime, false);
        int count = run.elements.size();
        String text;
        if (run.stateText != null) {
            text = NLS.bind(EditorMessages.editor_sql_state_elapsed, run.cancelRequested ? getCancelingText() : run.stateText, elapsed);
        } else if (count > 1 && run.statementNumber > 0) {
            text = NLS.bind(EditorMessages.editor_sql_executing_statement, new Object[]{run.statementNumber, count, elapsed});
        } else {
            text = NLS.bind(EditorMessages.editor_sql_executing_elapsed, elapsed);
        }
        statusLine.setState(QueryStatusLine.State.EXECUTING, text);
    }

    // A held cancel may take as long as the other read, and "canceling" would not say why
    @NotNull
    private String getCancelingText() {
        DBCExecutionContext context = getExecutionContext();
        return context != null && context.isCancelHeld() ? EditorMessages.editor_sql_cancel_held : EditorMessages.editor_sql_canceling;
    }

    /**
     * Marks the statement that starts now (EDT): background of its lines and an icon beside the first line number,
     * replacing the previous statement's marks. The editor does not scroll to it: the user may be editing elsewhere.
     *
     * @param start statement start in the run's text
     * @param end   statement end in the run's text
     */
    private void showRunningStatement(@NotNull Execution run, int start, int end) {
        clearRunningStatement();
        // Yellow-green from the theme (app change #99): the accent blue looked like the text selection and did not stand out
        Color color = UIManager.getColor("Chromite.editor.runningStatementBackground"); //$NON-NLS-1$
        Color mark = color != null ? color : Color.YELLOW;
        addStatementMarks(run, start, end, mark, UiIcons.get("run"), runningStatementMarks, //$NON-NLS-1$
            icon -> runningStatementIcon = icon);
        textArea.setRunningLines(runningStatementIcon, runningStatementMarks.size(), mark);
    }

    private void clearRunningStatement() {
        runningStatementMarks.forEach(textArea::removeLineHighlight);
        runningStatementMarks.clear();
        textArea.setRunningLines(null, 0, null);
        if (runningStatementIcon != null) {
            RSyntaxUtilities.getGutter(textArea).removeTrackingIcon(runningStatementIcon);
            runningStatementIcon = null;
        }
    }

    /**
     * Marks a statement that failed with the error color (EDT); the mark stays until the next run. The Messages tab's
     * error goes to the same place (Go to Error).
     */
    private void markFailedStatement(@NotNull Execution run, int start, int end) {
        Color base = UIManager.getColor("Chromite.status.error"); //$NON-NLS-1$
        if (base == null) {
            base = Color.GRAY;
        }
        // Light enough to read the text and the error lines' color under it, as the compile error lines
        Color color = new Color(base.getRed(), base.getGreen(), base.getBlue(), 40);
        addStatementMarks(run, start, end, color, UiIcons.get("error"), failedStatementMarks, failedStatementIcons::add); //$NON-NLS-1$
    }

    /**
     * Removes the marks of the last run (EDT).
     */
    private void clearStatementMarks() {
        clearRunningStatement();
        failedStatementMarks.forEach(textArea::removeLineHighlight);
        failedStatementMarks.clear();
        Gutter gutter = RSyntaxUtilities.getGutter(textArea);
        failedStatementIcons.forEach(gutter::removeTrackingIcon);
        failedStatementIcons.clear();
    }

    private void addStatementMarks(
        @NotNull Execution run,
        int start,
        int end,
        @NotNull Color color,
        @NotNull Icon icon,
        @NotNull List<Object> marks,
        @NotNull Consumer<GutterIconInfo> iconConsumer
    ) {
        // The run's offsets, moved by what was typed since it started
        int length = textArea.getDocument().getLength();
        int from = Math.min(mapOffset(run, start), length);
        int to = Math.min(Math.max(from, mapOffset(run, end)), length);
        try {
            int firstLine = textArea.getLineOfOffset(from);
            // A statement ends before the line break: its last line is the line of its last character
            int lastLine = textArea.getLineOfOffset(Math.max(from, to - 1));
            for (int line = firstLine; line <= lastLine; line++) {
                marks.add(textArea.addLineHighlight(line, color));
            }
            iconConsumer.accept(RSyntaxUtilities.getGutter(textArea).addLineTrackingIcon(firstLine, icon));
        } catch (BadLocationException e) {
            log.debug("Statement out of the text: " + start); //$NON-NLS-1$
        }
    }

    /**
     * Where an offset of the run's text is now, after the edits made since the run started.
     */
    private static int mapOffset(@NotNull Execution run, int offset) {
        int mapped = offset;
        for (int[] edit : run.edits) {
            int at = edit[0];
            int length = edit[1];
            if (length >= 0) {
                if (mapped >= at) {
                    mapped += length;
                }
            } else if (mapped > at) {
                mapped = Math.max(at, mapped + length);
            }
        }
        return mapped;
    }

    /**
     * Something besides the text changed (the extension's header fields): the window needs saving.
     */
    void markModified() {
        setDirty(true);
    }

    private void setDirty(boolean dirty) {
        if (this.dirty != dirty) {
            this.dirty = dirty;
            host.titleChanged(this);
            firePropertyChange(DIRTY_PROPERTY, !dirty, dirty);
        }
    }

    /**
     * Row limit of this query window ("Select Top N Rows"): it fetches at least this many rows, more if the
     * connection's maximum is higher. 0 uses the connection's maximum.
     */
    void setMaxRows(long maxRows) {
        this.maxRows = maxRows;
    }

    /**
     * The connection was changed elsewhere (renamed, connected, disconnected): title and default schema.
     */
    void connectionChanged() {
        host.titleChanged(this);
        statusLine.setConnection(dataSourceContainer);
        refreshSchemas();
        // The estimated plan's EXPLAIN options follow the connected server (none while disconnected)
        planView.setPlanOptions(SqlPlanExplainer.getOptions(
            dataSourceContainer != null && dataSourceContainer.isConnected() ? dataSourceContainer.getDataSource() : null));
        // Connected or disconnected: the Query actions that read the window's session (Commit, Roll Back) follow
        host.executionStateChanged(this);
    }

    /**
     * The default database or schema of an execution context changed (a model event, any source): when the picker shows
     * that context's default, it reads it again. A window sharing the connection's main context otherwise kept showing
     * the database the main context had before Modify, Execute Procedure or a New object template moved it to the object's
     * database (PostgreSQL: another database is another context, so the window's next statements ran elsewhere than it
     * showed), and kept that name for New Query and the restart. During a run the run's end reads it. EDT.
     */
    void contextDefaultsChanged(@NotNull DBCExecutionContext context) {
        SchemaState state = schemaState;
        if (execution == null && state != null && state.context() == context) {
            refreshSchemas();
        }
    }

    @NotNull
    QueryResultsView getResultsView() {
        return resultsView;
    }

    /**
     * Query &gt; Pin Results: the selected result tab (or the one selected last) is pinned and the next runs leave it.
     */
    void pinResults() {
        if (execution != null) {
            // The run is still adding result tabs
            UIManager.getLookAndFeel().provideErrorFeedback(this);
            return;
        }
        switch (resultsView.pinResults()) {
            case NOTHING_TO_PIN -> statusLine.setState(QueryStatusLine.State.READY, EditorMessages.editor_results_nothing_to_pin);
            case ALREADY_PINNED -> statusLine.setState(QueryStatusLine.State.READY, EditorMessages.editor_results_already_pinned);
            // The pinned tab is in front; the Results card comes back if it was hidden
            case PINNED -> host.showResults(this, false);
        }
    }

    /**
     * Query &gt; Include Actual Execution Plan (Ctrl+M), per query window.
     */
    boolean isIncludeActualPlan() {
        return includeActualPlan;
    }

    void setIncludeActualPlan(boolean include) {
        includeActualPlan = include;
        statusLine.setState(QueryStatusLine.State.READY, include
            ? EditorMessages.editor_sql_actual_plan_on : EditorMessages.editor_sql_actual_plan_off);
    }

    /**
     * Whether the window's server gives actual plans while the statements run once ({@link SQLActualPlanProvider}), or
     * null while the window has no server. Its driver tells before connecting ({@link SQLActualPlanSupport}), so the toggle
     * is the same before and after connecting.
     */
    @Nullable
    Boolean getActualPlanSupport() {
        DBPDataSourceContainer container = dataSourceContainer;
        return container == null ? null : SQLActualPlanSupport.isSupported(container);
    }

    boolean isExplaining() {
        return explaining;
    }

    /**
     * Query &gt; SQL Terminal, per query window: runs are also written as text to the Terminal tab
     * ({@link SqlTerminalView}).
     */
    boolean isTerminalEnabled() {
        return terminalEnabled;
    }

    /**
     * Turns the terminal on or off for the next runs; a run that is going on keeps the choice it started with. The
     * Terminal tab is in the window's tab row only while the terminal is on.
     */
    void setTerminalEnabled(boolean enabled) {
        terminalEnabled = enabled;
        resultsView.setTerminalComponent(enabled ? terminalView.getComponent() : null);
    }

    /**
     * Rows in the status line: the selected result tab's rows, or the rows the last run read while another tab
     * (Messages, plan, terminal) is in front.
     */
    private void updateRowCount() {
        long tabRows = resultsView.getRowCount();
        Long rows = tabRows >= 0 ? Long.valueOf(tabRows) : runRows;
        statusLine.setRows(rows == null ? null
            : NLS.bind(rows == 1 ? EditorMessages.editor_sql_rows_one : EditorMessages.editor_sql_rows_many, rows));
    }

    /**
     * Ln / Col of the caret in the status line (one-based, tabs count as one column).
     */
    private void updateCaretPosition() {
        int caret = textArea.getCaretPosition();
        try {
            int line = textArea.getLineOfOffset(caret);
            statusLine.setCaret(line + 1, caret - textArea.getLineStartOffset(line) + 1);
        } catch (BadLocationException e) {
            statusLine.setCaret(-1, -1);
        }
    }

    /**
     * The query status line; the main window shows the active editor's line in its status bar.
     */
    @NotNull
    QueryStatusLine getStatusLine() {
        return statusLine;
    }

    boolean isExecuting() {
        return execution != null;
    }

    /**
     * Whether a run or a read of result rows uses the window's session now (EDT): the window shows it as running, and
     * the commands that would use the session (Execute, plans, the pickers, Change Connection, the commit mode) wait.
     */
    boolean isSessionBusy() {
        return execution != null || !resultReads.isEmpty();
    }

    /**
     * A result viewer started reading rows of its result after the run (EDT): the window shows the read as it shows a
     * run (the spinner with "Reading… · 00:00:05" in the state cell, the elapsed segment hidden, the tab spinner, Stop on,
     * Execute off) until {@link #finishResultRead}. During a run the run's state stays in front; the read shows when the
     * run ends.
     *
     * @param text what the state says
     */
    private void startResultRead(@NotNull AbstractJob job, @NotNull String text) {
        ResultRead read = new ResultRead(text);
        resultReads.put(job, read);
        job.setCancelErrorHandler(e -> SwingUtilities.invokeLater(() -> {
            if (resultReads.get(job) == read) {
                read.cancelRequested = false;
                cancelFailed(e);
                host.showResults(this, true);
            }
        }));
        if (execution != null) {
            return;
        }
        showRunState();
        statusLine.setElapsed(null);
        elapsedTimer.start();
        tabSpinner.start();
        host.titleChanged(this);
        updateActions();
    }

    /**
     * A read of {@link #startResultRead} ended (EDT). When it was the last, the state says how it ended as the end of a
     * run does, with the read's time in the elapsed segment; a canceled read says so in Messages too.
     */
    private void finishResultRead(@NotNull AbstractJob job, boolean failed, boolean canceled) {
        ResultRead read = resultReads.remove(job);
        if (read == null || execution != null) {
            // The run's end shows the state
            return;
        }
        if (!resultReads.isEmpty()) {
            showRunState();
            updateActions();
            return;
        }
        elapsedTimer.stop();
        tabSpinner.stop();
        host.titleChanged(this);
        if (canceled) {
            resultsView.appendMessage(EditorMessages.editor_sql_canceled_by_user);
            statusLine.setState(QueryStatusLine.State.CANCELED, EditorMessages.editor_sql_query_canceled);
        } else if (failed) {
            statusLine.setState(QueryStatusLine.State.ERROR, EditorMessages.editor_sql_completed_with_errors);
        } else {
            statusLine.setState(QueryStatusLine.State.SUCCESS, EditorMessages.editor_sql_executed_successfully);
        }
        statusLine.setElapsed(formatElapsed(System.currentTimeMillis() - read.startTime, true));
        updateActions();
    }

    /**
     * Unsaved changes in the result grids (closing the window asks to save them).
     */
    boolean hasPendingResultChanges() {
        return resultsView.getChangeCount() > 0;
    }

    int getPendingResultChangeCount() {
        return resultsView.getChangeCount();
    }

    boolean isSavingResults() {
        return resultsView.isSaving();
    }

    /**
     * Saves the result grids' changes, waiting in a progress dialog.
     *
     * @return false if a save failed (the error is in the Messages tab)
     */
    boolean saveResultChanges() {
        return resultsView.saveChanges();
    }

    void focusEditor() {
        textArea.requestFocusInWindow();
    }

    /**
     * The editor text area, for Edit &gt; Find / Replace.
     */
    @NotNull
    SqlTextArea getTextArea() {
        return textArea;
    }

    /**
     * The selected text with its line breaks as they are executed and saved, null without a selection.
     */
    @Nullable
    String getSelectedSentText() {
        int start = textArea.getSelectionStart();
        int end = textArea.getSelectionEnd();
        if (start == end) {
            return null;
        }
        SqlSentText sent = textArea.getSentText(textArea.getText());
        return sent.text().substring(sent.toSent(start), sent.toSent(end));
    }

    /**
     * Query > Complete (Ctrl+Space): code completion proposals at the caret.
     */
    void complete() {
        textArea.requestFocusInWindow();
        completion.complete();
    }

    /**
     * Query &gt; Copy Current Statement: the statement at the caret (or the selection) to the clipboard, as it is in the
     * editor.
     */
    void copyCurrentStatement() {
        SQLScriptElement element = SqlQueryCommands.getActiveStatement(dataSourceContainer, textArea);
        if (element == null) {
            statusLine.setState(QueryStatusLine.State.READY, QueryCommandMessages.query_no_statement);
            return;
        }
        String text = textArea.getText();
        int start = element.getOffset();
        int end = start + element.getLength();
        String statement = start >= 0 && end <= text.length() && end > start ? text.substring(start, end) : element.getText();
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(statement), null);
        statusLine.setState(QueryStatusLine.State.READY, QueryCommandMessages.query_copy_statement_done);
    }

    /**
     * Query &gt; Previous / Next Statement: selects the statement before or after the one at the caret.
     */
    void selectStatement(boolean next) {
        if (!SqlQueryCommands.selectStatement(dataSourceContainer, textArea, next)) {
            UIManager.getLookAndFeel().provideErrorFeedback(textArea);
        }
    }

    /**
     * Query &gt; Variables…: the {@code @set} variables this window keeps between runs. Not while a run changes them.
     */
    void showVariables() {
        if (execution == null) {
            QueryVariablesDialog.open(this, fileName, windowVariables);
        }
    }

    /**
     * The tab is closing: stop a running query and close the window's own session (the main window asked about its
     * transaction first, {@link #confirmEndSession}) and the windows of its results (asked about with its results).
     */
    void dispose() {
        resultsView.closeWindows();
        cancel();
        completion.reset();
        elapsedTimer.stop();
        tabSpinner.stop();
        transactionTimer.stop();
        QMUtils.removeTransactionStateListener(transactionStateListener);
        transactionChangeTimer.stop();
        metadataRefresh.clear();
        windowContext.release();
    }

    /**
     * The execution context (session) the window runs in now, without opening one: its own context, or the connection's
     * main context when it shares it; null while not connected or before the window used the connection.
     */
    @Nullable
    DBCExecutionContext getExecutionContext() {
        return windowContext.get(dataSourceContainer);
    }

    /**
     * Names of a default catalog (database) and schema; either may be null.
     */
    record DefaultObjectNames(@Nullable String catalog, @Nullable String schema) {
        /**
         * {@code catalog.schema}, or the one that is set.
         */
        @NotNull
        String label() {
            return catalog != null && schema != null ? catalog + "." + schema : CommonUtils.notEmpty(schema != null ? schema : catalog); //$NON-NLS-1$
        }
    }

    /**
     * The default database/schema of the window now: the one its session shows, or the restored one that is not applied
     * yet (the window has not connected since the restart); null when unknown. EDT.
     */
    @Nullable
    DefaultObjectNames getDefaultObjectNames() {
        DBSObject object = schemaState != null ? schemaState.reader().getDefaultObject() : null;
        if (object == null) {
            synchronized (restoredDefaultsLock) {
                return restoredDefaults;
            }
        }
        return getNames(object);
    }

    @Nullable
    private static DefaultObjectNames getNames(@Nullable DBSObject object) {
        DBSObject parent = object != null ? object.getParentObject() : null;
        return object instanceof DBSSchema
            ? new DefaultObjectNames(parent instanceof DBSCatalog ? parent.getName() : null, object.getName())
            : object instanceof DBSCatalog ? new DefaultObjectNames(object.getName(), null) : null;
    }

    /**
     * A window restored after a restart ({@link QueryWindowRecovery}), opened by New Query from another window of the
     * connection ({@code MainFrame.newQuery}), or opened from an object (the object's database/schema,
     * {@code MainFrame.runWhereObjectIs}), gets that default database/schema when its own session opens, which is when
     * the user runs something or the connection is connected already. A window that shares a main context gets only a
     * database that is a session of its own, by sharing that database's main context ({@link QueryWindowContext#shareInstance}).
     * Nothing connects here. EDT.
     */
    void setRestoredDefaults(@NotNull DefaultObjectNames names) {
        synchronized (restoredDefaultsLock) {
            restoredDefaults = names;
        }
        // A read started by the constructor (connected connection) may have opened the session before the names were set
        refreshSchemas();
    }

    /**
     * The window's script is meant to run in this database/schema (Execute Procedure's call: the body of a PostgreSQL routine
     * finds its unqualified names by the caller's search_path). Every run checks it as a Query Library header
     * ({@link #getRunContext}): a window that shares a PostgreSQL main context whose schema is another one does not run and
     * asks the user to pick the schema in the window, which the window's picker may change; a window that shares the main
     * context of a connection whose one session holds every database/schema (SQL Server, MySQL, Oracle) and is elsewhere
     * runs in a session of its own there; own sessions run as before. Kept across a restart ({@link #getRunPlace}). EDT.
     */
    void setRunDefaults(@NotNull DefaultObjectNames names) {
        runDefaults = names;
    }

    /**
     * The window's script moves its session to this database/schema (a script made for an object: SQL Server and MySQL
     * {@code USE}, Oracle {@code ALTER SESSION SET CURRENT_SCHEMA}). Every run checks it ({@link #getRunContext}): a window
     * that shares the main context of a connection whose one session holds every database/schema (SQL Server, MySQL,
     * Oracle) and is elsewhere runs in a session of its own there, so that no statement of the script moves the shared
     * session, also when a statement fails before the script's switch back. PostgreSQL scripts cannot switch databases:
     * a window that shares a main context runs as before (the restored defaults gave it that database's main context),
     * with no schema check (the scripts name their schema). Kept across a restart ({@link #getRunPlace}). EDT.
     */
    void setScriptPlace(@NotNull DefaultObjectNames names) {
        scriptPlace = names;
    }

    /**
     * The window's script moves its session also to databases/schemas other than where it starts ({@link #setScriptPlace},
     * or the window's own place when it has none): a change of objects elsewhere than the session it was made with (its
     * switch to their place and back), a SQL Server security script with a {@code USE} per database, a restore script
     * that starts with {@code USE [master]}. Every run checks it ({@link #getRunContext}): a window that shares the main
     * context of a connection whose one session holds every database/schema runs in a session of its own (at the script
     * place when there is one) wherever the shared session is: no place the shared session could be in keeps such a
     * script from moving it. PostgreSQL scripts cannot switch databases: such a window runs as before. Kept across a
     * restart ({@link #getRunPlace}). EDT.
     */
    void setScriptLeavesPlace() {
        scriptLeavesPlace = true;
    }

    /**
     * The database/schema a statement ran in, as its record keeps it.
     *
     * @param names the names, or null when the record has only the label
     * @param label {@link DefaultObjectNames#label} of a query history entry of a version that kept no names, else null
     */
    record RecordedPlace(@Nullable DefaultObjectNames names, @Nullable String label) {
        /**
         * The names a session of the connection must have. A label is split as the session's own default is: a wrong guess
         * (a dot in a name) is a name the connection does not have, which is refused. The schema of a session that can't
         * change it (SQL Server) is its user's in that database, whatever the record says.
         */
        @NotNull
        DefaultObjectNames resolve(@NotNull DBCExecutionContext context) {
            DBCExecutionContextDefaults<?, ?> defaults = context.getContextDefaults();
            DefaultObjectNames place = names;
            if (place == null) {
                String text = CommonUtils.notEmpty(label);
                DBCCachedContextDefaults current = defaults != null ? defaults.getCachedDefault() : new DBCCachedContextDefaults(null, null);
                int dot = text.lastIndexOf('.');
                if (current.catalogName() == null) {
                    place = new DefaultObjectNames(null, text);
                } else if (current.schemaName() == null || dot < 0) {
                    place = new DefaultObjectNames(text, null);
                } else {
                    place = new DefaultObjectNames(text.substring(0, dot), text.substring(dot + 1));
                }
            }
            return place.catalog() != null && place.schema() != null && defaults != null && !defaults.supportsSchemaChange()
                ? new DefaultObjectNames(place.catalog(), null) : place;
        }
    }

    /**
     * The window's text ran in this database/schema before (Query History, Query Manager): its first run or plan is there
     * ({@link #openRecordedPlace}), as a run of a Query Library query with that header is. Until then a database/schema that
     * can't be used refuses every run, since the default one may have the same tables; picking a database in the window
     * is the user's answer to that. Afterwards the window is an ordinary one: its picker and a {@code USE} in its text move
     * it. Kept across a restart ({@link #getRunPlace}). EDT.
     */
    void setRecordedPlace(@NotNull RecordedPlace place) {
        recordedPlace = place;
        if (place.names() != null) {
            // The picker shows it before the first run
            setRestoredDefaults(place.names());
        }
    }

    /**
     * Where the window's runs are meant to go apart from its default database/schema: the fields set by
     * {@link #setRunDefaults}, {@link #setScriptPlace}, {@link #setScriptLeavesPlace} and {@link #setRecordedPlace} (while it
     * waits for the first run), null / false when not set.
     */
    record RunPlace(
        @Nullable DefaultObjectNames runDefaults,
        @Nullable DefaultObjectNames scriptPlace,
        boolean scriptLeavesPlace,
        @Nullable RecordedPlace recordedPlace
    ) {
    }

    /**
     * The window's run place for the restart recovery and the reopening of a closed tab ({@link QueryWindowRecovery}), or
     * null for a window that has none. The restored default database/schema alone does not bring it back: a window that
     * shares a main context does not apply it, and its script would move the shared session. EDT.
     */
    @Nullable
    RunPlace getRunPlace() {
        DefaultObjectNames run = runDefaults;
        DefaultObjectNames place = scriptPlace;
        boolean leaves = scriptLeavesPlace;
        RecordedPlace recorded = recordedPlace;
        return run == null && place == null && !leaves && recorded == null ? null : new RunPlace(run, place, leaves, recorded);
    }

    /**
     * Sets a saved run place again through the setters the opening commands use ({@link #getRunPlace}). EDT.
     */
    void setRunPlace(@NotNull RunPlace place) {
        if (place.runDefaults() != null) {
            setRunDefaults(place.runDefaults());
        }
        if (place.scriptPlace() != null) {
            setScriptPlace(place.scriptPlace());
        }
        if (place.scriptLeavesPlace()) {
            setScriptLeavesPlace();
        }
        if (place.recordedPlace() != null) {
            setRecordedPlace(place.recordedPlace());
        }
    }

    /**
     * The window's own session ended with the data source it ran on (Disconnect, Reconnect): keeps the default
     * database/schema the window showed, so that its next session gets it when it opens ({@link #openWindowContext}), as
     * after a restart, and the disabled picker shows it meanwhile. Invalidate/Reconnect keeps the data source and reopens
     * the session from itself, so it does not come here. A window that shared the connection's main context keeps
     * nothing: that context gets the connection's default again. A window that shared the main context of another
     * database ({@link QueryWindowContext#shareInstance}) keeps that database, whose main context it shares again. EDT.
     *
     * @param dataSource the data source of the window's connection now, null while disconnected
     */
    private void keepDefaultsOfEndedSession(@Nullable DBPDataSource dataSource) {
        SchemaState state = schemaState;
        if (state == null || state.dataSource() == dataSource
            || !windowContext.isOwn(state.context()) && !windowContext.isSharedIn(state.context())) {
            return;
        }
        DefaultObjectNames names = getDefaultObjectNames();
        if (names == null) {
            return;
        }
        synchronized (restoredDefaultsLock) {
            if (restoredDefaults == null) {
                restoredDefaults = names;
            }
        }
    }

    /**
     * Opens (or gets) the window's session ({@link QueryWindowContext#open}) and gives it the restored default
     * database/schema first, so that the first run after a restart runs where the window ran before (and the first run of
     * a New Query window where the window it was opened from is, of a window opened from an object where the object is,
     * {@link #setRestoredDefaults}). Every job that
     * opens the session comes here (run, plan, the default schema and commit mode reads). Job thread.
     */
    @NotNull
    private DBCExecutionContext openWindowContext(@NotNull DBRProgressMonitor monitor, @NotNull DBPDataSource dataSource) throws DBException {
        DBCExecutionContext context = windowContext.open(monitor, dataSource);
        synchronized (restoredDefaultsLock) {
            DefaultObjectNames names = restoredDefaults;
            restoredDefaults = null;
            if (names == null) {
                // A job that took the names first may have bound the window to another database's main context since the
                // open above (QueryWindowContext.shareInstance): the window's context now. Cheap, the binding is made
                return windowContext.open(monitor, dataSource);
            }
            DBCExecutionContextDefaults<?, ?> contextDefaults = context.getContextDefaults();
            if (contextDefaults == null) {
                return context;
            }
            // The connection's main context is shared with the other windows of the connection: a restored, New Query or
            // object's window does not change their default (it shows the shared one instead). A database that is a session
            // of its own (PostgreSQL) has a main context of its own, which the window shares instead; no session moves
            if (context != windowContext.getOwn(dataSource.getContainer())) {
                try {
                    DBCExecutionContext shared = names.catalog() == null ? null : windowContext.shareInstance(monitor, dataSource, names.catalog());
                    if (shared != null) {
                        return shared;
                    }
                } catch (DBException e) {
                    // As an own session's default below: the window runs in the shared context, which its picker shows
                    log.warn("Can't open the main session of '" + names.catalog() + "' for query window " + fileName, e);
                    return context;
                }
                log.debug("Restored default '" + names.label() + "' not applied: the window shares the main context of '"
                    + dataSource.getContainer().getName() + "'");
                return context;
            }
            DBSCatalog currentCatalog = contextDefaults.getDefaultCatalog();
            try {
                DBExecUtils.setExecutionContextDefaults(monitor, dataSource, context, names.catalog(),
                    currentCatalog != null ? currentCatalog.getName() : null, names.schema());
            } catch (DBException e) {
                // Dropped or renamed since, or no access: the next run is refused once and says so; the picker shows where
                // the session is
                log.warn("Can't restore the default '" + names.label() + "' of query window " + fileName, e);
                defaultsRefusal = QueryDefaults.refusal(dataSource, names.catalog(), e);
                if (names.catalog() != null && names.schema() != null) {
                    applyRestoredDatabase(monitor, dataSource, context, names.catalog());
                }
            }
        }
        return context;
    }

    /**
     * The session of the window's first run or plan when its text ran before ({@link #setRecordedPlace}): in the recorded
     * database/schema, reached and checked as those of a Query Library query's header ({@link #getRunContext},
     * {@link QueryDefaults}). No other window's session moves. Job thread.
     *
     * @param context the window's context ({@link #openWindowContext}), returned for a window without a recorded place
     * @throws DBException the recorded database/schema can't be used: nothing may be sent
     */
    @NotNull
    private DBCExecutionContext openRecordedPlace(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSource dataSource,
        @NotNull DBCExecutionContext context
    ) throws DBException {
        RecordedPlace place = recordedPlace;
        if (place == null) {
            return context;
        }
        DefaultObjectNames names = place.resolve(context);
        DBCExecutionContext runContext = getRunContext(monitor, dataSource, names, context);
        QueryDefaults.apply(monitor, runContext, names.catalog(), names.schema());
        if (runContext.isConnected()) {
            // A PostgreSQL session that could not be opened in the database has its name already: it is not there yet
            recordedPlace = null;
        }
        return runContext;
    }

    /**
     * The database alone, after its schema could not be applied: the window is then at least in the right database.
     */
    private void applyRestoredDatabase(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSource dataSource,
        @NotNull DBCExecutionContext context,
        @NotNull String catalogName
    ) {
        String currentName = context.getContextDefaults().getCachedDefault().catalogName();
        try {
            DBExecUtils.setExecutionContextDefaults(monitor, dataSource, context, catalogName, currentName, null);
        } catch (DBException e) {
            log.debug("Can't restore the database '" + catalogName + "' of query window " + fileName, e);
        }
    }

    /**
     * Refuses a run in a session that is not in the database/schema the window was given ({@link #defaultsRefusal}),
     * once: the picker shows the session's database after that. Job thread.
     */
    private void refuseWrongDefaults() throws DBException {
        DBException refusal = defaultsRefusal;
        defaultsRefusal = null;
        if (refusal != null) {
            throw refusal;
        }
    }

    /**
     * Before the window's own session ends (the window closes, changes its connection or its database instance): asks
     * Commit / Roll back / Cancel when the session has a transaction that is not committed. A main context the window
     * shares (the connection's, or that of another database the window was bound to, {@link QueryWindowContext#shareInstance})
     * stays open with its transaction. Only the query windows that run in it show that transaction: while another one
     * does, nothing is asked; when this window is the last one to leave it (closes, changes its connection), its open
     * transaction is asked about the same way ({@link ExitTransactionCheck#confirmWindowLeave}). Call in the EDT.
     *
     * @return true when the window may leave the session
     */
    boolean confirmEndSession() {
        DBCExecutionContext own = windowContext.getOwn(dataSourceContainer);
        if (own != null) {
            return ExitTransactionCheck.confirmEndSession(this, own, fileName);
        }
        DBCExecutionContext shared = getExecutionContext();
        if (shared == null) {
            return true;
        }
        for (SqlEditorPanel window : host.getQueryWindows()) {
            if (window != this && window.getExecutionContext() == shared) {
                return true;
            }
        }
        return ExitTransactionCheck.confirmWindowLeave(this, shared);
    }

    /**
     * Document tab icon: an SQL file icon for a query saved to a file, otherwise the logo of the connection's driver
     * (DataGrip console tabs).
     */
    @NotNull
    Icon getTabIcon() {
        if (isSessionBusy()) {
            return tabSpinner;
        }
        Icon extensionIcon = extension != null ? extension.getTabIcon() : null;
        if (extensionIcon != null) {
            return extensionIcon;
        }
        if (file == null && dataSourceContainer != null) {
            return NodeIcons.getIcon(dataSourceContainer.getDriver().getIcon());
        }
        return UiIcons.get("file-sql"); //$NON-NLS-1$
    }

    /**
     * The default database/schema picker. It belongs to this window (its model and listeners are its state); the main
     * window shows the active window's picker in its SQL Editor tool bar ({@link SqlEditorToolBar}).
     */
    private void createPickers() {
        schemaCombo.setRenderer(new SchemaRenderer());
        sizePicker(schemaCombo, SCHEMA_PICKER_WIDTH);
        schemaCombo.addActionListener(e -> {
            if (!updatingCombos && schemaCombo.getSelectedItem() instanceof DBSObject selected) {
                changeDefaultObject(selected);
            }
        });
        // The items are reloaded with new models (setModel fires no item event)
        schemaCombo.addItemListener(e -> updatePickerToolTips());
        schemaCombo.addPropertyChangeListener("model", e -> updatePickerToolTips()); //$NON-NLS-1$
        updatePickerToolTips();
    }

    /**
     * Tool tip of the database/schema picker with the whole name of the selected database/schema: the picker has a fixed
     * width and its renderer cuts longer names with an ellipsis. The opened list is as wide as its items.
     */
    private void updatePickerToolTips() {
        schemaCombo.setToolTipText(schemaCombo.getSelectedItem() instanceof DBSObject object
            ? NLS.bind(EditorMessages.editor_sql_schema_selected_tip, object.getName()) : EditorMessages.editor_sql_schema_tip);
    }

    /**
     * Default database/schema picker of this window, shown in the main window's SQL Editor tool bar while this window is
     * active.
     */
    @NotNull
    JComboBox<Object> getSchemaCombo() {
        return schemaCombo;
    }

    /**
     * Chooses the server of a window that has none, once (the SQL Editor tool bar's Change Connection button, Query &gt;
     * Select Connection…, a run or plan without a server). Nothing ends: a window without a server has no session. A window that
     * has its server says in its status line how to change it ({@link #changeConnection}). EDT.
     *
     * @return the window's server, null when it has none because the user canceled
     */
    @Nullable
    DBPDataSourceContainer chooseServer() {
        if (dataSourceContainer != null) {
            statusLine.setState(QueryStatusLine.State.READY, NLS.bind(EditorMessages.editor_sql_server_change_hint, dataSourceContainer.getName()));
            return dataSourceContainer;
        }
        DBPDataSourceContainer chosen = ObjectChooserDialog.choose(this, EditorMessages.editor_sql_select_server, listConnections(null), null,
            DBPDataSourceContainer::getName, container -> NodeIcons.getIcon(container.getDriver().getIcon()));
        if (chosen == null) {
            return null;
        }
        applyServer(chosen);
        statusLine.setState(QueryStatusLine.State.READY, EditorMessages.editor_status_ready);
        return chosen;
    }

    /**
     * Whether Change Connection… can start now: nothing of this window uses its session (a run, a read of result rows, a
     * plan, a result save, a commit mode switch, a statement of its open transaction). The main window asks it for the
     * command's three places.
     */
    boolean canChangeConnection() {
        return !isSessionBusy() && !explaining && !resultsView.isSaving() && !switchingCommitMode
            && (openTransaction == null || !openTransaction.isExecuting());
    }

    /**
     * Change Connection… (the first button of the SQL Editor tool bar, the document tab's menu, the Query menu; app change #73):
     * the one way an open window gets another server. The user picks it from the list (the current one selected) and
     * confirms with Change; the current server or Cancel changes nothing. Then, before anything changes: unsaved result
     * changes are discarded only when the user says so, and an open transaction of the window's own session (or of
     * a main session the window is the last to run in) is committed or rolled back only as the user
     * answers (the question closing the window asks, {@link #confirmEndSession});
     * Cancel keeps the window as it was. The old session then closes as when the window closes, and the window becomes a
     * window of the new server. The results, messages and plans of the old server are cleared, pinned ones too: their
     * grids would save to and read again from the old server's session behind a window that now shows another server. The
     * text, the {@code @set} variables and the terminal output stay. A Modify window becomes a plain query window: its
     * object (Debug, Trace, the Object Explorer refresh after a run) is on the old server. A window without a server
     * chooses it once instead ({@link #chooseServer}). EDT.
     */
    void changeConnection() {
        DBPDataSourceContainer current = dataSourceContainer;
        if (!canChangeConnection()) {
            return;
        }
        if (current == null) {
            chooseServer();
            return;
        }
        DBPDataSourceContainer chosen = ObjectChooserDialog.choose(this, EditorMessages.editor_sql_change_connection, listConnections(current),
            current, DBPDataSourceContainer::getName, container -> NodeIcons.getIcon(container.getDriver().getIcon()),
            EditorMessages.editor_sql_change_connection_ok, ConnectionPill::of);
        if (chosen == null || chosen == current) {
            return;
        }
        int pendingChanges = resultsView.getChangeCount();
        if (pendingChanges > 0) {
            String[] options = {EditorMessages.editor_sql_change_connection_discard, EditorMessages.editor_common_cancel};
            if (JOptionPane.showOptionDialog(this, NLS.bind(pendingChanges == 1 ? EditorMessages.editor_sql_change_connection_discard_one
                    : EditorMessages.editor_sql_change_connection_discard_many, pendingChanges),
                EditorMessages.editor_sql_change_connection, JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[1]) != 0) {
                return;
            }
        }
        // The window's own session on the old server ends (or a main session it was the last to show is left): its open
        // transaction is asked about first (Cancel keeps all)
        if (!confirmEndSession()) {
            return;
        }
        completion.reset();
        resultsView.clearAll();
        planView.clear();
        clearErrorLines();
        clearStatementMarks();
        runRows = null;
        statusLine.setRows(null);
        statusLine.setElapsed(null);
        windowContext.release();
        // They name objects of the old server
        synchronized (restoredDefaultsLock) {
            restoredDefaults = null;
            defaultsRefusal = null;
        }
        recordedPlace = null;
        schemaState = null;
        sourceObject = null;
        executionFinishedListener = null;
        applyServer(chosen);
        statusLine.setState(QueryStatusLine.State.READY, NLS.bind(EditorMessages.editor_sql_connection_changed, chosen.getName()));
    }

    /**
     * Makes the window a window of the server: the tab, the status line, the database/schema picker and
     * the session that opens for it, the highlighting dialect and the commands that depend on the server (the Actual Plan
     * toggle, {@link SQLActualPlanSupport}). EDT.
     */
    private void applyServer(@NotNull DBPDataSourceContainer container) {
        dataSourceContainer = container;
        // Sessions open on this server only from now on (a job started for the old one gets none)
        windowContext.setServer(container);
        statusLine.setConnection(container);
        host.titleChanged(this);
        refreshSchemas();
        planView.setPlanOptions(SqlPlanExplainer.getOptions(container.isConnected() ? container.getDataSource() : null));
        host.executionStateChanged(this);
    }

    /**
     * The connections a window can choose: the active project's that are not hidden or temporary, by name, with the
     * window's current one even when it is not among them (so that the list can select it).
     */
    @NotNull
    private static List<DBPDataSourceContainer> listConnections(@Nullable DBPDataSourceContainer current) {
        List<DBPDataSourceContainer> connections = new ArrayList<>();
        DBPProject project = DBWorkbench.getPlatform().getWorkspace().getActiveProject();
        if (project != null) {
            for (DBPDataSourceContainer container : project.getDataSourceRegistry().getDataSources()) {
                if (!container.isHidden() && !container.isTemporary()) {
                    connections.add(container);
                }
            }
        }
        if (current != null && !connections.contains(current)) {
            connections.add(current);
        }
        connections.sort(Comparator.comparing(DBPDataSourceContainer::getName, String.CASE_INSENSITIVE_ORDER));
        return connections;
    }

    /**
     * The window's server, chosen first when it has none (a run or plan of a window without a server); null when the user
     * canceled.
     */
    @Nullable
    private DBPDataSourceContainer chooseServerIfMissing() {
        return dataSourceContainer != null ? dataSourceContainer : chooseServer();
    }

    /**
     * Fixed width of a picker in the SQL Editor tool bar. In a narrow main window the pickers give way (down to
     * {@link #PICKER_MIN_WIDTH}) before the tool bar's buttons overflow ({@link OverflowToolBar}).
     * The padding comes from the density (the control margin in density B, 24 high pickers in compact mode); the height is set again
     * whenever the picker gets a new UI (theme or density change, {@link UiDensity}).
     */
    static void sizePicker(@NotNull JComboBox<?> combo, int width) {
        combo.putClientProperty(FlatClientProperties.STYLE, "padding: $" + UiSizes.EDITOR_TOOL_BAR_COMBO_PADDING); //$NON-NLS-1$
        setPickerSize(combo, width);
        combo.addPropertyChangeListener("UI", e -> setPickerSize(combo, width)); //$NON-NLS-1$
    }

    private static void setPickerSize(@NotNull JComboBox<?> combo, int width) {
        // The height the picker's UI computes, not the one fixed for the previous UI
        combo.setPreferredSize(null);
        Dimension size = new Dimension(width, combo.getPreferredSize().height);
        combo.setPreferredSize(size);
        combo.setMaximumSize(size);
        OverflowToolBar.setShrinkable(combo, PICKER_MIN_WIDTH);
    }

    //////////////////////////////////////////////////////////
    // Execution (EDT)

    /**
     * Executes the selection if at least one character is selected, otherwise the whole editor text.
     */
    void execute() {
        execute(SqlQueryCommands.ExecuteMode.SCRIPT);
    }

    /**
     * Executes what the mode says: F5's selection or whole text, or a statement command of the Query menu (the statement
     * at the caret, from the caret, its row count, an expression). A column selection counts as the selection, except
     * for From Cursor. The statement commands find their statements in the preparation job, with the connection's
     * dialect ({@link SqlQueryCommands#extractElements}).
     */
    void execute(@NotNull SqlQueryCommands.ExecuteMode mode) {
        if (isSessionBusy() || explaining) {
            return;
        }
        if (resultsView.isSaving()) {
            statusLine.setState(QueryStatusLine.State.READY, EditorMessages.editor_sql_saving_changes);
            return;
        }
        // A column selection runs as a selection: its text has the editor's offsets, so the statement marks and the error
        // positions below stay right. From Cursor runs from the caret as before
        SqlColumnSelection.RunText columnText = mode == SqlQueryCommands.ExecuteMode.FROM_CURSOR ? null : textArea.getColumnRunText();
        if (columnText != null && columnText.length() == 0) {
            // Only virtual space (right of the line ends) is selected: not the whole text, as an empty selection would
            statusLine.setState(QueryStatusLine.State.READY, EditorMessages.editor_sql_nothing_to_execute);
            return;
        }
        String text = columnText != null ? columnText.text() : textArea.getText();
        int selectionStart = textArea.getSelectionStart();
        int selectionEnd = textArea.getSelectionEnd();
        if (columnText != null) {
            selectionStart = columnText.offset();
            selectionEnd = columnText.offset() + columnText.length();
        }
        int offset = 0;
        int length = text.length();
        if (mode != SqlQueryCommands.ExecuteMode.SCRIPT) {
            // The caret and the selection, possibly empty
            offset = selectionStart;
            length = selectionEnd - selectionStart;
        } else if (selectionEnd - selectionStart >= 1) {
            offset = selectionStart;
            length = selectionEnd - selectionStart;
        }
        // The text the run can execute: F5's range, the selection, or the whole text for a statement found later
        String scope = mode == SqlQueryCommands.ExecuteMode.SCRIPT || length > 0 ? text.substring(offset, offset + length) : text;
        if (scope.isBlank()) {
            statusLine.setState(QueryStatusLine.State.READY, EditorMessages.editor_sql_nothing_to_execute);
            return;
        }
        // A window without a server chooses it once here
        DBPDataSourceContainer container = chooseServerIfMissing();
        if (container == null) {
            return;
        }
        if (!SqlExecutionSafety.checkExecutePermission(this, container)) {
            return;
        }
        // Pinned results stay, so only the current ones are replaced
        int pendingChanges = resultsView.getCurrentChangeCount();
        if (pendingChanges > 0) {
            String[] options = {EditorMessages.editor_sql_discard_and_execute, EditorMessages.editor_common_cancel};
            if (JOptionPane.showOptionDialog(this,
                NLS.bind(pendingChanges == 1 ? EditorMessages.editor_sql_discard_confirm_one : EditorMessages.editor_sql_discard_confirm_many,
                    pendingChanges),
                EditorMessages.editor_common_execute, JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[1]) != 0) {
                return;
            }
        }
        // Parameter values (Query Library, a bound run from the history): asked here in the EDT, bound in the job threads.
        // Other windows: the engine asks for the values it needs while the script runs (ScriptProvider)
        SqlParameterBinding binding = SqlParameterBinding.NONE;
        if (extension != null) {
            binding = extension.prepareExecution(this, container, scope);
            if (binding == null) {
                return;
            }
        } else if (recordedParameters != null) {
            boolean ask = !runRecordedWithoutAsking;
            runRecordedWithoutAsking = false;
            binding = recordedParameters.prepareExecution(this, getFileName(), container, scope, ask);
            if (binding == null) {
                return;
            }
        }

        long connectionMaxRows = container.getPreferenceStore().getInt(ModelPreferences.RESULT_SET_MAX_ROWS);
        SqlSentText sent = textArea.getSentText(text);
        int sentOffset = sent.toSent(offset);
        Execution run = new Execution(container, sent, sentOffset, sent.toSent(offset + length) - sentOffset,
            maxRows > 0 ? Math.max(maxRows, connectionMaxRows) : connectionMaxRows, maxRows > 0);
        // A connection known to give no actual plans has the toggle disabled: the run does not ask for one
        run.includeActualPlan = isIncludeActualPlan() && !Boolean.FALSE.equals(getActualPlanSupport());
        run.terminal = terminalEnabled;
        run.binding = binding;
        run.mode = mode;
        run.file = file;
        execution = run;
        resultsView.clear();
        clearErrorLines();
        clearStatementMarks();
        if (run.includeActualPlan) {
            planView.clear(EditorMessages.editor_sql_waiting_actual_plan);
        }
        // The state cell shows the elapsed time while running; the elapsed segment shows the run's time when it ends
        run.stateText = container.isConnected() ? null : EditorMessages.editor_sql_connecting;
        showRunState();
        statusLine.setElapsed(null);
        // The tab shows a spinner while the window runs, also when another tab is in front
        tabSpinner.start();
        host.titleChanged(this);
        runRows = null;
        statusLine.setRows(null);
        elapsedTimer.start();
        updateActions();
        // No result yet: Messages until the run's first result tab comes to the front
        showRunOutput(run, true);

        AbstractJob prepareJob = new AbstractJob("Prepare query") {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                prepareAndSchedule(run, monitor);
                return Status.OK_STATUS;
            }
        };
        prepareJob.setCancelErrorHandler(e -> post(run, () -> cancelFailed(run, e)));
        synchronized (jobLock) {
            run.job = prepareJob;
        }
        prepareJob.schedule();
    }

    /**
     * Cancels the running job: the preparation (connecting) or the query execution, and the reads of result rows.
     */
    void cancel() {
        boolean readsCanceled = false;
        for (Map.Entry<AbstractJob, ResultRead> read : resultReads.entrySet()) {
            if (!read.getValue().cancelRequested) {
                read.getValue().cancelRequested = true;
                read.getKey().cancelByUser();
                readsCanceled = true;
            }
        }
        Execution run = execution;
        if (run == null) {
            if (readsCanceled) {
                showRunState();
                host.executionStateChanged(this);
            }
            return;
        }
        synchronized (jobLock) {
            run.cancelRequested = true;
            run.cancelFailed = false;
            if (run.job != null) {
                run.job.cancelByUser();
            }
        }
        run.stateText = EditorMessages.editor_sql_canceling;
        showRunState();
        // Stop is disabled once it was pressed, until the cancel fails
        host.executionStateChanged(this);
    }

    /**
     * The statement of the run goes on (EDT). The run itself still ends after it: the monitor is canceled.
     */
    private void cancelFailed(@NotNull Execution run, @NotNull Throwable error) {
        run.cancelFailed = true;
        run.stateText = null;
        if (run.terminal) {
            terminalView.appendError(NLS.bind(CoreMessages.progress_cancel_failed, ErrorText.describe(error)));
            terminalView.append(""); //$NON-NLS-1$
        }
        cancelFailed(error);
        showRunOutput(run, true);
    }

    private void cancelFailed(@NotNull Throwable error) {
        resultsView.appendError(NLS.bind(CoreMessages.progress_cancel_failed, ErrorText.describe(error)));
        showRunState();
        host.executionStateChanged(this);
    }

    /**
     * Whether Execute can start now (the main window's Query menu and SQL Editor tool bar ask).
     */
    boolean canExecute() {
        return !isSessionBusy() && !explaining && !resultsView.isSaving();
    }

    /**
     * Whether a run or a read of result rows is going on that was not asked to stop yet.
     */
    boolean canCancel() {
        return execution != null && (!execution.cancelRequested || execution.cancelFailed)
            || resultReads.values().stream().anyMatch(read -> !read.cancelRequested);
    }

    /**
     * Whether Display Estimated Execution Plan can start now.
     */
    boolean canExplain() {
        return !isSessionBusy() && !explaining;
    }

    private void updateActions() {
        // The defaults stay as they are while a query runs on them
        schemaCombo.setEnabled(!isSessionBusy() && schemaChangeSupported);
        host.executionStateChanged(this);
    }

    /**
     * Called in the EDT when the run is over (the job finished, or preparation stopped early).
     */
    private void finishExecution(@NotNull Execution run, @NotNull IStatus status) {
        if (execution != run) {
            return;
        }
        execution = null;
        // The statement marks of errors stay until the next run; the running one goes
        clearRunningStatement();
        if (resultReads.isEmpty()) {
            elapsedTimer.stop();
            tabSpinner.stop();
        }
        host.titleChanged(this);
        long elapsed = System.currentTimeMillis() - run.startTime;

        if (status.getSeverity() == IStatus.ERROR && !run.hasErrors) {
            // Errors outside of a query (e.g. opening the session); query errors were already written by the listener
            run.hasErrors = true;
            resultsView.appendError(ErrorText.describe(status));
            if (run.terminal) {
                terminalView.appendError(ErrorText.describe(status));
                terminalView.append("");
            }
        }
        boolean canceled = run.cancelRequested || status.getSeverity() == IStatus.CANCEL;
        if (canceled) {
            String message = run.mayHaveBeenDone
                ? EditorMessages.editor_sql_canceled_by_user + "\n" + EditorMessages.editor_sql_canceled_unknown //$NON-NLS-1$
                : EditorMessages.editor_sql_canceled_by_user;
            resultsView.appendMessage(message);
            if (run.terminal) {
                terminalView.append(message);
                terminalView.append("");
            }
        }
        resultsView.appendMessage("");
        resultsView.appendMessage(NLS.bind(EditorMessages.editor_sql_completion_time, OffsetDateTime.now().format(COMPLETION_TIME_FORMAT)));

        if (run.hasErrors) {
            statusLine.setState(QueryStatusLine.State.ERROR, EditorMessages.editor_sql_completed_with_errors);
        } else if (canceled) {
            statusLine.setState(QueryStatusLine.State.CANCELED, EditorMessages.editor_sql_query_canceled);
        } else {
            statusLine.setState(QueryStatusLine.State.SUCCESS, EditorMessages.editor_sql_executed_successfully);
        }
        // The run may have connected: server version and the connected icon
        statusLine.setConnection(run.dataSourceContainer);
        statusLine.setElapsed(formatElapsed(elapsed, true));
        if (!resultReads.isEmpty()) {
            // A result was read again while the run went on (Fetch all on its first result): that read runs still
            statusLine.setElapsed(null);
            showRunState();
        }
        runRows = run.rowsFetched.get();
        updateRowCount();
        refreshOpenTransaction();
        updateActions();
        // As in SSMS: an error that stopped the run (or no results at all) brings the Messages tab to the front; the result
        // tabs before the error stay. A run that skipped failed statements keeps its results in front (Messages shows the
        // errors' count). Otherwise the tab the user is looking at stays
        boolean messages = run.hasErrors && !run.continueOnError || resultsView.getGridCount() == 0;
        if (messages || run.terminal) {
            showRunOutput(run, messages);
        }
        finishActualPlan(run, canceled);
        // The run may have connected, or changed the default database (USE)
        refreshSchemas();
        if (executionFinishedListener != null) {
            executionFinishedListener.run();
        }
    }

    /**
     * Brings the output of a run to the front: the Terminal tab when the run writes to the terminal, else a result tab
     * or the Messages tab.
     */
    private void showRunOutput(@NotNull Execution run, boolean messages) {
        if (run.terminal) {
            host.showTerminal(this);
        } else {
            host.showResults(this, messages);
        }
    }

    /**
     * Include Actual Execution Plan: the plans arrived while the statements ran; says why there is none otherwise.
     */
    private void finishActualPlan(@NotNull Execution run, boolean canceled) {
        if (!run.includeActualPlan) {
            return;
        }
        // The tab the run brought to the front stays there: the Execution plan tab gets a dot until it is looked at
        if (!run.planChecked) {
            // The run stopped before it reached the connection
            planView.clear(EditorMessages.editor_sql_plan_did_not_run);
            resultsView.markPlanUnread(false);
            return;
        }
        if (run.actualPlan == null) {
            planView.clear(run.actualPlanError != null
                ? NLS.bind(EditorMessages.editor_sql_cant_include_actual_plan, run.actualPlanError)
                : EditorMessages.editor_sql_actual_plan_unsupported);
            resultsView.markPlanUnread(false);
            return;
        }
        if (!planView.hasContent()) {
            planView.clear(canceled ? EditorMessages.editor_sql_plan_canceled : EditorMessages.editor_sql_plan_none_returned);
        }
        resultsView.markPlanUnread(planView.hasContent());
    }

    /**
     * Query &gt; Display Estimated Execution Plan (Ctrl+L): the plans of the selected statements, or of the whole script.
     */
    void explainEstimatedPlan() {
        if (isSessionBusy() || explaining) {
            return;
        }
        // A column selection is explained as a selection, as Execute runs it
        SqlColumnSelection.RunText columnText = textArea.getColumnRunText();
        String text = columnText != null ? columnText.text() : textArea.getText();
        int offset = 0;
        int length = text.length();
        if (columnText != null) {
            offset = columnText.offset();
            length = columnText.length();
        } else if (textArea.getSelectionEnd() - textArea.getSelectionStart() >= 1) {
            offset = textArea.getSelectionStart();
            length = textArea.getSelectionEnd() - offset;
        }
        if (text.substring(offset, offset + length).isBlank()) {
            statusLine.setState(QueryStatusLine.State.READY, EditorMessages.editor_sql_nothing_to_explain);
            return;
        }
        DBPDataSourceContainer container = chooseServerIfMissing();
        if (container == null) {
            return;
        }
        explaining = true;
        updateActions();
        planView.clear(container.isConnected() ? EditorMessages.editor_sql_making_estimated_plan : EditorMessages.editor_sql_connecting);
        host.showPlan(this);
        SqlSentText sent = textArea.getSentText(text);
        int finalOffset = sent.toSent(offset);
        int finalLength = sent.toSent(offset + length) - finalOffset;
        new AbstractJob("Prepare execution plan") {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                String problem = null;
                try {
                    if (!container.isConnected()) {
                        DBUtils.initDataSource(monitor, container, null);
                    }
                    DBPDataSource dataSource = container.getDataSource();
                    DBCQueryPlanner planner = SqlPlanExplainer.getPlanner(container.isConnected() ? dataSource : null);
                    // The window's session: its default schema, and its open transaction for planners that execute
                    DBCExecutionContext context = dataSource == null || !container.isConnected() ? null
                        : openRecordedPlace(monitor, dataSource, openWindowContext(monitor, dataSource));
                    refuseWrongDefaults();
                    if (dataSource == null || context == null) {
                        problem = NLS.bind(EditorMessages.editor_sql_not_connected_to, container.getName());
                    } else if (planner == null) {
                        problem = EditorMessages.editor_sql_no_plans;
                    } else {
                        List<SQLQuery> queries = new ArrayList<>();
                        for (SQLScriptElement element : SQLScriptBatches.extractQueries(dataSource, getParserText(dataSource, sent), finalOffset, finalLength)) {
                            if (element instanceof SQLQuery query) {
                                queries.add(query);
                            }
                        }
                        if (queries.isEmpty()) {
                            problem = EditorMessages.editor_sql_no_statements;
                        } else {
                            SwingUtilities.invokeLater(() -> {
                                planView.clear(EditorMessages.editor_sql_making_estimated_plan);
                                planView.setPlanOptions(SqlPlanExplainer.getOptions(dataSource));
                                // These plans can be saved as a plan file that Load Execution Plan reads
                                planView.setPlanSerializer(planner instanceof DBCQueryPlannerSerializable serializable ? serializable : null);
                                statusLine.setConnection(container);
                            });
                            SqlPlanExplainer.explain(context, planner, queries, planView::addEntry, () -> {
                                explaining = false;
                                updateActions();
                            });
                            return Status.OK_STATUS;
                        }
                    }
                } catch (Throwable e) {
                    log.debug("Execution plan preparation failed", e);
                    problem = ErrorText.describe(e);
                }
                String message = problem;
                SwingUtilities.invokeLater(() -> {
                    explaining = false;
                    planView.clear(message);
                    updateActions();
                });
                return Status.OK_STATUS;
            }
        }.schedule();
    }

    /**
     * Query &gt; Load Execution Plan (SWT {@code load.plan}): a plan file saved from the plan tab ({@code .dbplan}) shown
     * in the plan tab. The file is read by the planner of the window's connection, which must be connected (the planner
     * checks that the file was saved from the same driver); nothing is sent to the server.
     */
    void loadPlan() {
        if (isSessionBusy() || explaining) {
            return;
        }
        DBPDataSourceContainer container = chooseServerIfMissing();
        if (container == null) {
            return;
        }
        if (container.isConnected()) {
            choosePlanFile(container);
            return;
        }
        // As Display Estimated Plan: the window's connection is connected first
        explaining = true;
        updateActions();
        statusLine.setState(QueryStatusLine.State.READY, EditorMessages.editor_sql_connecting);
        new AbstractJob("Connect to load an execution plan") {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                try {
                    DBUtils.initDataSource(monitor, container, null);
                } catch (Throwable e) {
                    // The connection service reports a failed connect itself
                    log.debug("Connection for loading a plan failed", e);
                }
                SwingUtilities.invokeLater(() -> {
                    explaining = false;
                    updateActions();
                    statusLine.setConnection(container);
                    if (container.isConnected()) {
                        statusLine.setState(QueryStatusLine.State.READY, EditorMessages.editor_status_ready);
                        choosePlanFile(container);
                    } else {
                        statusLine.setState(QueryStatusLine.State.READY, NLS.bind(EditorMessages.editor_sql_not_connected_to, container.getName()));
                    }
                });
                return Status.OK_STATUS;
            }
        }.schedule();
    }

    /**
     * Asks for the plan file and reads it with the connected window's planner, when the planner reads plan files.
     */
    private void choosePlanFile(@NotNull DBPDataSourceContainer container) {
        DBPDataSource dataSource = container.getDataSource();
        if (!(SqlPlanExplainer.getPlanner(dataSource) instanceof DBCQueryPlannerSerializable serializer)) {
            statusLine.setState(QueryStatusLine.State.READY, PlanMessages.plan_load_unsupported);
            return;
        }
        JFileChooser chooser = new JFileChooser(lastPlanDirectory);
        chooser.setDialogTitle(PlanMessages.plan_load_tip);
        chooser.setFileFilter(new FileNameExtensionFilter(PlanMessages.plan_filter_dbplan, PlanRawView.DBPLAN_EXTENSION));
        if (chooser.showOpenDialog(SwingUtilities.getWindowAncestor(this)) != JFileChooser.APPROVE_OPTION || isSessionBusy() || explaining) {
            return;
        }
        Path file = chooser.getSelectedFile().toPath();
        lastPlanDirectory = file.getParent() != null ? file.getParent().toFile() : null;
        explaining = true;
        updateActions();
        new AbstractJob("Load execution plan") {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                DBCPlan plan = null;
                Throwable error = null;
                try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    plan = serializer.deserialize(reader);
                } catch (Throwable e) {
                    // Not a plan file, a plan of another driver, or a file that can't be read (a planner may also throw a runtime error)
                    error = e instanceof InvocationTargetException wrapped && wrapped.getCause() != null ? wrapped.getCause() : e;
                }
                DBCPlan loaded = plan;
                Throwable failure = loaded == null && error == null ? new IOException("No plan in " + file.getFileName()) : error;
                SwingUtilities.invokeLater(() -> {
                    explaining = false;
                    updateActions();
                    if (loaded == null) {
                        DBWorkbench.getPlatformUI().showError(PlanMessages.plan_load_tip, PlanMessages.plan_load_failed, failure);
                        return;
                    }
                    planView.clear(""); //$NON-NLS-1$
                    planView.setPlanSerializer(serializer);
                    planView.addEntry(new ExecutionPlanView.Entry(CommonUtils.notEmpty(loaded.getQueryString()), loaded, null, false));
                    host.showPlan(SqlEditorPanel.this);
                });
                return Status.OK_STATUS;
            }
        }.schedule();
    }

    //////////////////////////////////////////////////////////
    // Execution (job threads)

    private void prepareAndSchedule(@NotNull Execution run, @NotNull DBRProgressMonitor monitor) {
        DBPDataSourceContainer container = run.dataSourceContainer;
        try {
            if (!container.isConnected()) {
                // Reports connection errors itself (SwingConnectionService)
                DBUtils.initDataSource(monitor, container, null);
            }
            DBPDataSource dataSource = container.getDataSource();
            if (dataSource == null || !container.isConnected()) {
                stopPreparation(run, run.cancelRequested ? Status.CANCEL_STATUS
                    : errorStatus(NLS.bind(EditorMessages.editor_sql_not_connected_to_short, container.getName())));
                return;
            }
            // Opens the window's own session on the first run (QueryWindowContext); fails with editor_sql_no_context
            DBCExecutionContext context = getRunContext(monitor, dataSource, run.binding.getDefaultObjectNames(),
                openRecordedPlace(monitor, dataSource, openWindowContext(monitor, dataSource)));
            run.text = getParserText(dataSource, run.sent);
            List<SQLScriptElement> extracted = SqlQueryCommands.extractElements(run.mode, dataSource, run.text, run.offset, run.length);
            if (extracted == null || extracted.isEmpty() && run.mode != SqlQueryCommands.ExecuteMode.SCRIPT) {
                stopPreparation(run, errorStatus(extracted == null ? QueryCommandMessages.query_no_statement : QueryCommandMessages.query_not_a_query));
                return;
            }
            List<SQLScriptElement> elements = run.binding.prepare(monitor, context, extracted);
            if (elements.isEmpty()) {
                stopPreparation(run, Status.OK_STATUS);
                return;
            }
            run.elements = List.copyOf(elements);
            run.elementOffsets = elements.stream().mapToInt(SQLScriptElement::getOffset).sorted().toArray();
            // A read-only connection refuses writing statements here: some drivers take setReadOnly only as a hint
            // (SQL Server, Oracle). Like the question below, it needs the statements split with the connection's dialect
            String readOnlyRefusal = SqlExecutionSafety.checkReadOnly(dataSource, elements);
            if (readOnlyRefusal != null) {
                stopPreparation(run, errorStatus(readOnlyRefusal));
                return;
            }
            // Asked here, not in execute(): the statements are known only after splitting with the connection's dialect
            SqlConfirmDialog.Answer answer = SqlExecutionSafety.confirmDangerousStatements(
                this, dataSource, run.text, elements, null, context, monitor);
            if (answer.choice() == SqlConfirmDialog.Choice.CANCEL) {
                stopPreparation(run, Status.CANCEL_STATUS);
                return;
            }
            run.undoScript = answer.undoScript();
            if (run.includeActualPlan) {
                prepareActualPlan(run, monitor, dataSource, context);
            }
            // Parameters without a value are asked for in a dialog (SWT: SQLEditorParametersProvider). The window's variables
            // are the parent: @set values stay for the next runs; the window's file is where @include starts relative paths
            SQLScriptContext scriptContext = new SQLScriptContext(windowVariables, new RunContext(run, context), run.file, new MessagesWriter(run),
                new QueryParameterBinder.ScriptProvider(this));
            SQLQueryExecuteJob job = new SQLQueryExecuteJob(
                "Execute query", context, null, elements, scriptContext,
                new QueryListener(run, context), new QueryHandler(run, context, scriptContext));
            run.engine = job;
            if (run.customMaxRows) {
                job.setResultSetLimit(0, run.maxRows);
            }
            // Stop or skip on errors; never the engine default STOP_ROLLBACK (see class doc)
            SQLScriptErrorHandling errorHandling = SqlExecutionOptionsPage.getEngineErrorHandling(container.getPreferenceStore());
            run.continueOnError = errorHandling == SQLScriptErrorHandling.IGNORE;
            job.setErrorHandling(errorHandling);
            job.setStoppedByWriteHoursEnd(true);
            job.setCancelErrorHandler(e -> post(run, () -> cancelFailed(run, e)));
            job.addJobChangeListener(new JobChangeAdapter() {
                @Override
                public void done(IJobChangeEvent event) {
                    settleUndoScript(run);
                    // Also after errors and cancels: the connection must not keep returning plans
                    disableActualPlan(run);
                    // Canceling the parameter dialog (or the execution confirmation) stops the script without an error
                    // and with an OK job status
                    IStatus result = job.isCanceledByUser() ? Status.CANCEL_STATUS : event.getResult();
                    SwingUtilities.invokeLater(() -> finishExecution(run, result != null ? result : Status.OK_STATUS));
                }
            });
            synchronized (jobLock) {
                if (run.cancelRequested) {
                    disableActualPlan(run);
                    stopPreparation(run, Status.CANCEL_STATUS);
                    return;
                }
                run.job = job;
                job.schedule();
            }
            post(run, () -> {
                if (!run.cancelRequested) {
                    run.stateText = null;
                    showRunState();
                }
            });
        } catch (Throwable e) {
            log.debug("Query preparation failed", e);
            // The job that restores the session settings did not start
            disableActualPlan(run);
            stopPreparation(run, errorStatus(ErrorText.describe(e)));
        }
    }

    /**
     * The text the parser splits: a CR alone outside of strings and comments is an LF, as the parser sends it. The places
     * stay. The parser ends lines (blank lines between statements, line numbers) only with LF.
     */
    @NotNull
    private static String getParserText(@NotNull DBPDataSource dataSource, @NotNull SqlSentText sent) {
        return sent.single() ? SQLScriptParser.fixLineFeeds(dataSource, sent.text()) : sent.text();
    }

    /**
     * The context a run takes. A run with a database/schema of its own (a Query Library query's header,
     * {@link SqlParameterBinding#getDefaultObjectNames}, else the window's {@link #setRunDefaults}) in a window that shares a main context of a connection whose
     * databases are sessions of their own (PostgreSQL) runs in the main context of that database
     * ({@link QueryWindowContext#shareInstance}), the window staying there: the binding would otherwise move the shared
     * session to it ({@code PostgreDataSource.setActiveDatabase}, every window that shares it follows, an open transaction
     * stays behind unseen) while the run still took the context it had. The schema is not set on a shared session (the
     * windows that share it would move): when it differs, the run stops with an error and the user picks the schema in
     * the window. On a connection whose one server session holds every database/schema (SQL Server, MySQL {@code USE},
     * Oracle current schema) a window that shares the main context and must run elsewhere takes a session of its own
     * ({@link QueryWindowContext#openOwn}) with that database/schema, and keeps it: the defaults would otherwise move the
     * shared session, and every window that shares it with it (user decision 2026-11-29). The same holds for the place a
     * window's script moves its session to ({@link #setScriptPlace}), used when neither of the others is set; on
     * PostgreSQL it changes nothing. A window whose script also goes elsewhere ({@link #setScriptLeavesPlace}) takes the
     * session of its own wherever the shared session is. Own sessions get the defaults from the binding ({@link QueryDefaults}).
     * A database or schema the connection does not have is refused before the window leaves its session. Job thread.
     *
     * @param bindingNames the database/schema the run or the window's recorded text ({@link #openRecordedPlace}) names, or null;
     *                     the caller checks that the session is there ({@link QueryDefaults})
     * @param context      the window's context ({@link #openWindowContext})
     * @throws DBException the query's database/schema is not there, its schema is not the shared session's, the window's
     *                     own session does not open or does not take the database/schema, or the window's session is not
     *                     where the window was meant to run ({@link #refuseWrongDefaults})
     */
    @NotNull
    private DBCExecutionContext getRunContext(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSource dataSource,
        @Nullable DefaultObjectNames bindingNames,
        @NotNull DBCExecutionContext context
    ) throws DBException {
        if (bindingNames == null) {
            refuseWrongDefaults();
        } else {
            // The caller checks where the session is
            defaultsRefusal = null;
        }
        DefaultObjectNames names = bindingNames;
        if (names == null) {
            names = runDefaults;
        }
        boolean leavesPlace = scriptLeavesPlace;
        boolean scriptPlaceOnly = false;
        if (names == null) {
            names = scriptPlace;
            scriptPlaceOnly = names != null || leavesPlace;
        }
        if (names == null && !leavesPlace || context == windowContext.getOwn(dataSource.getContainer())) {
            return context;
        }
        if (!(context.getOwnerInstance() instanceof DBSCatalog)) {
            // A script that also goes elsewhere moves the shared session from any place it is in
            if (!leavesPlace && !changesDefaults(context, names)) {
                return context;
            }
            if (names != null) {
                checkDefaultObjects(monitor, dataSource, context, names);
            }
            DBCExecutionContext own = windowContext.openOwn(monitor, dataSource);
            if (names != null && names != bindingNames) {
                DBCExecutionContextDefaults<?, ?> ownDefaults = own.getContextDefaults();
                DBSCatalog ownCatalog = ownDefaults != null ? ownDefaults.getDefaultCatalog() : null;
                String ownCatalogName = ownCatalog != null ? ownCatalog.getName() : null;
                try {
                    DBExecUtils.setExecutionContextDefaults(monitor, dataSource, own,
                        names.catalog() != null ? names.catalog() : ownCatalogName, ownCatalogName, names.schema());
                } catch (DBException e) {
                    throw QueryDefaults.refusal(dataSource, names.catalog(), e);
                }
            }
            return own;
        }
        if (scriptPlaceOnly) {
            // A PostgreSQL script does not switch databases and names its schema: the window runs where it is
            return context;
        }
        checkDefaultObjects(monitor, dataSource, context, names);
        DBCExecutionContext runContext = context;
        if (names.catalog() != null) {
            DBCExecutionContext shared = windowContext.shareInstance(monitor, dataSource, names.catalog());
            if (shared != null) {
                runContext = shared;
            }
        }
        DBCExecutionContextDefaults<?, ?> defaults = runContext.getContextDefaults();
        DBSCatalog catalog = defaults != null ? defaults.getDefaultCatalog() : null;
        if (names.schema() == null || catalog == null || names.catalog() != null && !names.catalog().equals(catalog.getName())) {
            return runContext;
        }
        // The schema the binding would set (DBExecUtils.changeDefaultObject looks it up the same way); a system schema is
        // never set, and the binding refuses it
        DBSObject schema = catalog.getChild(monitor, names.schema());
        if (schema instanceof DBSSchema && schema != defaults.getDefaultSchema() && !DBUtils.isSystemObject(schema)) {
            throw new DBException(NLS.bind(EditorMessages.editor_sql_query_schema_shared, names.schema()));
        }
        return runContext;
    }

    /**
     * Refuses a run whose database or schema the connection does not have, before the window leaves the session it shares:
     * nothing is opened or moved for it.
     */
    private static void checkDefaultObjects(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSource dataSource,
        @NotNull DBCExecutionContext context,
        @NotNull DefaultObjectNames names
    ) throws DBException {
        DBCExecutionContextDefaults<?, ?> defaults = context.getContextDefaults();
        DBSCatalog current = defaults != null ? defaults.getDefaultCatalog() : null;
        String currentName = current != null ? current.getName() : null;
        try {
            DBExecUtils.checkExecutionContextDefaults(monitor, dataSource, context,
                names.catalog() != null ? names.catalog() : currentName, currentName, names.schema());
        } catch (DBException e) {
            throw QueryDefaults.refusal(dataSource, names.catalog(), e);
        }
    }

    /**
     * Whether a run with this database/schema takes a session of the window's own ({@link #getRunContext}): the window
     * shares a main context of a connection whose one server session holds every database/schema, and the names differ
     * from that session's. In-memory model data only (EDT: the Query Library window asks about the transaction it
     * leaves before the run).
     */
    boolean takesOwnSession(@Nullable DefaultObjectNames names) {
        DBCExecutionContext context = getExecutionContext();
        return names != null && context != null && context != windowContext.getOwn(dataSourceContainer)
            && !(context.getOwnerInstance() instanceof DBSCatalog) && changesDefaults(context, names);
    }

    /**
     * Whether making the names the context's defaults would change them, as {@code DBExecUtils.changeDefaultObject} does: a
     * database where the context changes databases, a schema where it changes schemas. Names are compared exactly: on
     * a server that tells them apart (MySQL on Linux) names that differ in case are two databases, and the shared session
     * would be moved. In-memory model data only.
     */
    private static boolean changesDefaults(@NotNull DBCExecutionContext context, @NotNull DefaultObjectNames names) {
        DBCExecutionContextDefaults<?, ?> defaults = context.getContextDefaults();
        if (defaults == null) {
            return false;
        }
        DBSCatalog catalog = defaults.getDefaultCatalog();
        DBSSchema schema = defaults.getDefaultSchema();
        return names.catalog() != null && defaults.supportsCatalogChange() && (catalog == null || !names.catalog().equals(catalog.getName()))
            || names.schema() != null && defaults.supportsSchemaChange() && (schema == null || !names.schema().equals(schema.getName()));
    }

    /**
     * Include Actual Execution Plan, before the run (job thread): turns actual plans on in the window's session. When
     * that fails the statements still run as asked, without a plan (the error is in the Messages tab).
     */
    private void prepareActualPlan(
        @NotNull Execution run,
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSource dataSource,
        @NotNull DBCExecutionContext context
    ) {
        SQLActualPlanProvider provider = DBUtils.getAdapter(SQLActualPlanProvider.class, dataSource);
        if (provider != null) {
            try (DBCSession session = context.openSession(monitor, DBCExecutionPurpose.UTIL, "Execution plan settings")) {
                run.actualPlanContext = context;
                run.actualPlan = provider.startRun(session);
            } catch (Throwable e) {
                log.debug("Can't turn the actual plan on", e);
                run.actualPlanError = ErrorText.describe(e);
                post(run, () -> resultsView.appendError(NLS.bind(EditorMessages.editor_sql_cant_include_actual_plan, ErrorText.describe(e))));
            }
        }
        run.planChecked = true;
    }

    /**
     * Restores the session settings the actual plan changed, after the run (also after errors and cancels) and once.
     */
    private void disableActualPlan(@NotNull Execution run) {
        SQLActualPlanProvider.Run actualPlan = run.actualPlan;
        DBCExecutionContext context = run.actualPlanContext;
        if (actualPlan == null || context == null || !run.actualPlanFinished.compareAndSet(false, true)) {
            return;
        }
        try (DBCSession session = context.openSession(new VoidProgressMonitor(), DBCExecutionPurpose.UTIL, "Execution plan settings")) {
            actualPlan.finish(session);
        } catch (Throwable e) {
            log.warn("Can't turn the actual plan off", e);
            post(run, () -> resultsView.appendError(NLS.bind(EditorMessages.editor_sql_cant_restore_actual_plan, ErrorText.describe(e))));
        }
    }

    /**
     * Shows the actual plan of a statement read while the script runs (job thread), or why it could not be read.
     */
    private void addActualPlan(@NotNull Execution run, @NotNull String query, @NotNull ActualPlanReader reader) {
        ExecutionPlanView.Entry entry;
        try {
            DBCPlan plan = reader.read();
            if (plan == null) {
                return;
            }
            entry = new ExecutionPlanView.Entry(query, plan, null, true);
        } catch (Throwable e) {
            log.debug("Can't read the actual plan", e);
            entry = new ExecutionPlanView.Entry(query, null, ErrorText.describe(e), true);
        }
        ExecutionPlanView.Entry finalEntry = entry;
        post(run, () -> planView.addEntry(finalEntry));
    }

    @FunctionalInterface
    private interface ActualPlanReader {
        @Nullable
        DBCPlan read() throws Exception;
    }

    private void stopPreparation(@NotNull Execution run, @NotNull IStatus status) {
        settleUndoScript(run);
        SwingUtilities.invokeLater(() -> finishExecution(run, status));
    }

    @NotNull
    private static IStatus errorStatus(@NotNull String message) {
        return new Status(IStatus.ERROR, ChromiteSwingActivator.PLUGIN_ID, message);
    }

    /**
     * Runs a UI update in the EDT if the run is still the current one.
     */
    private void post(@NotNull Execution run, @NotNull Runnable update) {
        SwingUtilities.invokeLater(() -> {
            if (execution == run) {
                update.run();
            }
        });
    }

    /**
     * Shows the plans of a finished EXPLAIN that the user typed, next to its result: the tab in front stays, the Execution
     * plan tab gets a dot. The first ones of a run replace what the tab had; a run without any leaves it.
     */
    private void showExplainPlans(@NotNull Execution run, @NotNull List<ExecutionPlanView.Entry> plans) {
        if (!run.explainPlansShown) {
            run.explainPlansShown = true;
            planView.clear(""); //$NON-NLS-1$
        }
        plans.forEach(planView::addEntry);
        resultsView.markPlanUnread(true);
    }

    /**
     * Output of one finished query: what the server printed (PRINT, NOTICE, DBMS_OUTPUT) to the Server Output tab, and
     * warnings, rows affected, then the time, or every error (one per failed statement of a batch) with its position in
     * the editor to the Messages tab.
     */
    private void reportQueryResult(@NotNull Execution run, @NotNull DBCSession session, @NotNull SQLQueryResult result) {
        List<String> output = new ArrayList<>();
        List<String> messages = new ArrayList<>();
        for (Throwable warning : CommonUtils.safeCollection(result.getWarnings())) {
            // SQL Server PRINT and RAISERROR (low severity), PostgreSQL NOTICE etc. arrive as SQLWarning, like real warnings
            (isServerOutput(warning) ? output : messages).add(CommonUtils.notEmpty(warning.getMessage()));
        }
        readServerOutput(session, output);
        // A batch (SQL Server GO batch) can fail in several statements: each error with its own line
        List<Throwable> errors = result.getErrors();
        List<CompileErrorLine> compileErrors = errors.isEmpty() ? readCompileErrors(run, session, result.getStatement()) : List.of();
        if (compileErrors.stream().anyMatch(CompileErrorLine::error)) {
            // The unit exists but is invalid: the run reports errors and brings the Messages tab to the front
            run.hasErrors = true;
        }
        if (errors.isEmpty() && !run.cancelRequested && !run.explainPlans.isEmpty()) {
            // An error or a cancel may have cut the rows
            List<ExecutionPlanView.Entry> plans = List.copyOf(run.explainPlans);
            post(run, () -> showExplainPlans(run, plans));
        }
        run.explainPlans.clear();
        // Counts also before errors: the statements of a batch before (and after) a failed one ran
        boolean anyCount = false;
        List<ActualPlanReceiver> planReceivers = run.planReceivers.getOrDefault(result.getStatement(), List.of());
        int resultSetIndex = 0;
        for (SQLQueryResult.ExecuteResult executeResult : result.getExecuteResults()) {
            if (executeResult.isResultSet() && resultSetIndex < planReceivers.size()
                && planReceivers.get(resultSetIndex++).isPlanResultSet()) {
                // The actual plan of the statement, shown in the Execution plan tab
                continue;
            }
            Long count = executeResult.isResultSet() ? executeResult.getRowCount() : executeResult.getUpdateCount();
            if (count == null) {
                continue;
            }
            anyCount = true;
            String line = NLS.bind(count == 1 ? EditorMessages.editor_sql_rows_affected_one : EditorMessages.editor_sql_rows_affected_many, count);
            if (executeResult.isResultSet() && run.maxRows > 0 && count >= run.maxRows) {
                line = NLS.bind(EditorMessages.editor_sql_rows_affected_max, line, run.maxRows);
            }
            messages.add(line);
        }
        List<ErrorReport> errorReports = new ArrayList<>();
        if (errors.isEmpty()) {
            if (!anyCount && (!run.cancelRequested || run.cancelFailed)) {
                // A canceled statement ends without an error and without counts; it did not complete. One whose cancel
                // could not be sent did
                messages.add(EditorMessages.editor_sql_commands_completed);
            }
            messages.add(NLS.bind(EditorMessages.editor_sql_execution_time, result.getQueryTime()));
        } else {
            run.hasErrors = true;
            for (Throwable error : errors) {
                errorReports.add(describeError(run, session, result.getStatement(), error));
                run.reportedErrors.add(error);
            }
        }
        // SQL terminal: the statement, its result sets as text tables, then the server output and the same messages as the
        // Messages tab
        String terminalText = null;
        if (run.terminal) {
            StringBuilder terminal = new StringBuilder(SqlTerminalView.formatStatement(run.binding.getHistoryText(result.getStatement())));
            // A bound run (Query Library) keeps its :name markers: the values follow as the history preview shows them
            List<QueryHistory.Parameter> boundParameters = run.binding.getHistoryParameters(result.getStatement());
            if (boundParameters != null && !boundParameters.isEmpty()) {
                terminal.append('\n').append(QueryHistory.Parameter.toCommentLines(boundParameters));
            }
            for (String table : run.terminalTables.getOrDefault(result.getStatement(), List.of())) {
                terminal.append('\n').append(table);
            }
            for (String line : output) {
                terminal.append('\n').append(line);
            }
            for (String message : messages) {
                terminal.append('\n').append(message);
            }
            // Oracle compile errors, as the Messages tab shows them after the messages
            for (CompileErrorLine compileError : compileErrors) {
                terminal.append('\n').append(compileError.text());
            }
            terminalText = terminal.toString();
        }
        String finalTerminalText = terminalText;
        post(run, () -> {
            output.forEach(resultsView::appendServerOutput);
            messages.forEach(resultsView::appendMessage);
            List<Integer> errorLines = new ArrayList<>();
            for (CompileErrorLine compileError : compileErrors) {
                if (compileError.error()) {
                    resultsView.appendError(compileError.text());
                } else {
                    resultsView.appendMessage(compileError.text());
                }
                if (compileError.line() >= 0 && compileError.error()) {
                    errorLines.add(compileError.line());
                }
            }
            addErrorLines(errorLines);
            for (ErrorReport report : errorReports) {
                resultsView.appendError(report.text(), report.offset(), report.filePosition(), report.action());
            }
            if (finalTerminalText != null) {
                terminalView.append(finalTerminalText);
                for (ErrorReport report : errorReports) {
                    terminalView.appendError(report.text());
                }
                terminalView.append("");
            }
        });
    }

    /**
     * What to tell about an undo script after its statement, or after the save of a result grid.
     *
     * @param file  null when no rows were saved
     * @param names the database and schema the script opens in
     */
    record UndoOutcome(@Nullable Path file, @NotNull String message, boolean warning, @Nullable DefaultObjectNames names) {
    }

    /**
     * The statement of an undo script ended (job thread): compares the rows that were saved with the rows it changed. The
     * script of a statement that failed without changing rows is deleted; in every other case it stays, with a note in it
     * when the rows differ or are not known. Never throws, and reads nothing from the session.
     *
     * @return what to tell, null when there is nothing to tell
     */
    @Nullable
    private static UndoOutcome finishUndoScript(
        @NotNull DBCSession session,
        @NotNull SQLQueryResult result,
        @NotNull UndoScripts.File undoScript
    ) {
        List<Long> updateCounts = new ArrayList<>();
        for (SQLQueryResult.ExecuteResult executeResult : result.getExecuteResults()) {
            if (!executeResult.isResultSet() && executeResult.getUpdateCount() != null && executeResult.getUpdateCount() >= 0) {
                updateCounts.add(executeResult.getUpdateCount());
            }
        }
        return finishUndoScript(session, updateCounts, result.getErrors(), !result.getExecuteResults().isEmpty(), undoScript);
    }

    /**
     * @param updateCounts the numbers of rows that the database reported, in order
     * @param ended        false when the statement gave no result at all, not even one without a number
     */
    @Nullable
    static UndoOutcome finishUndoScript(
        @NotNull DBCSession session,
        @NotNull List<Long> updateCounts,
        @NotNull List<Throwable> errors,
        boolean ended,
        @NotNull UndoScripts.File undoScript
    ) {
        try {
            boolean changed = updateCounts.stream().anyMatch(count -> count > 0);
            // The last one: a trigger's statements report before
            long rows = updateCounts.isEmpty() ? -1 : updateCounts.getLast();
            if (!errors.isEmpty()) {
                // Rows reported before the error: it came after the statement (reading its results)
                if (!changed && !undoScript.isFailureMayChange() && errors.stream().allMatch(error -> isRefusedByDatabase(session, error))) {
                    undoScript.delete();
                    return null;
                }
                return keepUnknownUndoScript(undoScript, session.getExecutionContext());
            }
            if (rows < 0 && (!ended || session.getProgressMonitor().isCanceled())) {
                // Stopped: the engine reports no error
                return keepUnknownUndoScript(undoScript, session.getExecutionContext());
            }
            Path file = undoScript.getPath();
            if (file == null) {
                // There were no rows to save; tell only when the statement still changed some
                return rows > 0 ? new UndoOutcome(null, EditorMessages.editor_sql_undo_none, true, null) : null;
            }
            DefaultObjectNames names = getDefaultNames(session.getExecutionContext());
            List<String> unsavedTables = undoScript.getUnsavedTables();
            String unsaved = unsavedTables.isEmpty() ? "" //$NON-NLS-1$
                : SqlConfirmDialog.describeUnsavedTables(unsavedTables);
            if (undoScript.isReported(rows)) {
                return new UndoOutcome(file, NLS.bind(EditorMessages.editor_sql_undo_saved, undoScript.getRows())
                    + (unsaved.isEmpty() ? "" : ". " + unsaved), false, names); //$NON-NLS-1$ //$NON-NLS-2$
            }
            // No count: SET NOCOUNT ON
            String note = rows < 0 ? NLS.bind(EditorMessages.editor_sql_undo_no_count, undoScript.getRows())
                : NLS.bind(EditorMessages.editor_sql_undo_different, undoScript.getRows(), rows);
            undoScript.addNote(note);
            return new UndoOutcome(file, unsaved.isEmpty() ? note : note + " " + unsaved, true, names); //$NON-NLS-1$
        } catch (Throwable e) {
            log.warn("Can't compare an undo script with its statement", e);
            return keepUnknownUndoScript(undoScript, session.getExecutionContext());
        }
    }

    /**
     * Whether the database refused the statement. An error without a {@link SQLException} came from this process, possibly
     * after the statement ran; after a lost connection or a cancel the outcome is not known.
     */
    private static boolean isRefusedByDatabase(@NotNull DBCSession session, @NotNull Throwable error) {
        DBPErrorAssistant.ErrorType type = DBExecUtils.discoverErrorType(session.getDataSource(), error);
        return type != DBPErrorAssistant.ErrorType.CONNECTION_LOST && type != DBPErrorAssistant.ErrorType.EXECUTION_CANCELED
            && findSqlException(error) != null;
    }

    /**
     * It is not known whether the statement changed rows: the script stays, with a note in it.
     */
    @Nullable
    private static UndoOutcome keepUnknownUndoScript(@NotNull UndoScripts.File undoScript, @NotNull DBCExecutionContext context) {
        Path file = undoScript.getPath();
        if (file == null) {
            return null;
        }
        undoScript.addNote(EditorMessages.editor_sql_undo_note_unknown);
        return new UndoOutcome(file, EditorMessages.editor_sql_undo_unknown, true, getDefaultNames(context));
    }

    /**
     * The session's database and schema as they were last read; null when it has none or they can't be told, as the script
     * is still there to open.
     */
    @Nullable
    static DefaultObjectNames getDefaultNames(@NotNull DBCExecutionContext context) {
        try {
            DBCExecutionContextDefaults<?, ?> defaults = context.getContextDefaults();
            DBSCatalog catalog = defaults == null ? null : defaults.getDefaultCatalog();
            DBSSchema schema = defaults == null ? null : defaults.getDefaultSchema();
            return catalog == null && schema == null ? null
                : new DefaultObjectNames(catalog == null ? null : catalog.getName(), schema == null ? null : schema.getName());
        } catch (Throwable e) {
            log.debug("Can't tell the database of an undo script", e);
            return null;
        }
    }

    /**
     * Tells in the Messages tab about the undo script, with a link that opens it.
     */
    private void reportUndoScript(@NotNull Execution run, @Nullable UndoOutcome outcome) {
        if (outcome == null) {
            return;
        }
        Path file = outcome.file();
        post(run, () -> {
            resultsView.appendMessage(outcome.message(), outcome.warning(), file == null ? null
                : new QueryResultsView.ErrorAction(file.getFileName().toString(),
                    link -> host.openUndoScript(file, run.dataSourceContainer, outcome.names())));
            if (run.terminal && file != null) {
                terminalView.append(outcome.message() + ' ' + file.getFileName());
                terminalView.append("");
            }
        });
    }

    /**
     * Ends an undo script that no end event of its statement took (job threads): deletes it only when the statement never
     * started, otherwise it stays as one whose outcome is not known. Never throws.
     */
    private void settleUndoScript(@NotNull Execution run) {
        UndoScripts.File undoScript = run.undoScript;
        if (undoScript == null) {
            return;
        }
        run.undoScript = null;
        SQLQueryExecuteJob engine = run.engine;
        if (engine == null || !undoScript.isStatementStarted()) {
            undoScript.delete();
        } else {
            reportUndoScript(run, keepUnknownUndoScript(undoScript, engine.getExecutionContext()));
        }
    }

    /**
     * A message line about a compile error, and its 0-based editor line (-1: none).
     */
    private record CompileErrorLine(@NotNull String text, int line, boolean error) {
    }

    /**
     * Oracle: the compile errors ({@code ALL_ERRORS}) of the stored unit or view a successful CREATE statement made, with
     * their lines in the editor. Oracle reports them only as a warning (ORA-17110), so the window would say the run
     * succeeded while the object is invalid (SWT showed them in the object editor after saving). Empty for other
     * statements and databases. Job thread; reads in the statement's session.
     */
    @NotNull
    private static List<CompileErrorLine> readCompileErrors(@NotNull Execution run, @NotNull DBCSession session, @NotNull SQLQuery query) {
        if (!(session.getDataSource() instanceof OracleDataSource) || !(session instanceof JDBCSession jdbcSession)) {
            return List.of();
        }
        String text = query.getText();
        OracleCompileErrors.Unit unit = OracleCompileErrors.parseCreate(text);
        if (unit == null) {
            return List.of();
        }
        List<CompileErrorLine> lines = new ArrayList<>();
        try {
            String owner = unit.owner() != null ? unit.owner() : OracleCompileErrors.readCurrentSchema(jdbcSession);
            List<OracleCompileErrors.CompileError> errors = OracleCompileErrors.read(jdbcSession, owner, unit.name(), List.of(unit.type()));
            if (errors.isEmpty()) {
                return List.of();
            }
            boolean anyError = errors.stream().anyMatch(OracleCompileErrors.CompileError::error);
            lines.add(new CompileErrorLine(NLS.bind(anyError ? RoutineMessages.routine_compile_errors_header : RoutineMessages.routine_compile_warnings_header,
                unit.type(), owner + "." + unit.name()), -1, anyError)); //$NON-NLS-1$
            // The statement's text starts at its offset in the run's text (the editor text when the run started)
            boolean aligned = run.text.startsWith(text, query.getOffset());
            for (OracleCompileErrors.CompileError error : errors) {
                int offset = query.getOffset() + OracleCompileErrors.getErrorOffset(text, unit.sourceStart(), error);
                int line = run.sent.getLine(aligned ? offset : query.getOffset());
                int column = aligned ? run.sent.getColumn(offset) : 0;
                String message = column > 0 ? NLS.bind(RoutineMessages.routine_compile_error_position, new Object[] {line, column, error.text()})
                    : NLS.bind(RoutineMessages.routine_compile_error_line, line, error.text());
                lines.add(new CompileErrorLine(message, line - 1, error.error()));
            }
        } catch (SQLException e) {
            log.debug("Can't read the compile errors", e); //$NON-NLS-1$
        }
        return lines;
    }

    /**
     * Whether a statement's warning is output the server printed for the user (PostgreSQL {@code RAISE NOTICE}/{@code INFO},
     * SQL Server {@code PRINT} and {@code RAISERROR} with a low severity) rather than a warning about the statement. JDBC
     * gives both as {@link java.sql.SQLWarning}; they are told apart by the standard SQLSTATE and the vendor code:
     * <ul>
     *     <li>SQLSTATE class {@code 01} is the SQL standard's warning class (PostgreSQL {@code RAISE WARNING} 01000, MySQL
     *     warnings): a warning.</li>
     *     <li>Otherwise vendor code 0 (PostgreSQL notices, state 00000; SQL Server {@code PRINT}) or a SQL Server user message
     *     ({@code RAISERROR}, 50000 and up): output. Other vendor codes (SQL Server's informational messages such as
     *     "Changed database context", MySQL notes, Oracle warnings) and warnings without a SQLSTATE stay in Messages.</li>
     * </ul>
     */
    private static boolean isServerOutput(@NotNull Throwable warning) {
        if (!(warning instanceof SQLException sqlWarning) || sqlWarning.getSQLState() == null
            || sqlWarning.getSQLState().startsWith(SQL_STATE_WARNING_CLASS)) {
            return false;
        }
        int code = sqlWarning.getErrorCode();
        return code == 0 || code >= SQL_SERVER_USER_MESSAGE_CODE;
    }

    /**
     * Server output of the finished statement (Oracle and CUBRID {@code DBMS_OUTPUT}, Altibase {@code PRINT}), read in the
     * job thread after every statement, also after errors and cancels. Reading drains the server buffer (Oracle
     * {@code GET_LINE}) or the data source's message buffer (Altibase), so it does not fill up (ORU-10027) or grow while
     * the connection is open. Off when the session's server output is off (the connection's preference, or the window's
     * {@code SET SERVEROUTPUT}).
     */
    private static void readServerOutput(@NotNull DBCSession session, @NotNull List<String> output) {
        DBCExecutionContext context = session.getExecutionContext();
        DBCServerOutputReader reader = DBUtils.getAdapter(DBCServerOutputReader.class, context.getDataSource());
        if (reader == null || !reader.isServerOutputEnabled(context)) {
            return;
        }
        try {
            // No execution result and no statement: readers that only repeat the statement's SQLWarning (PostgreSQL, the
            // default reader) write nothing, so PRINT and NOTICE are not shown twice
            reader.readServerOutput(session.getProgressMonitor(), context, null, null, new DBCOutputWriter() {
                @Override
                public void println(@Nullable DBCOutputSeverity severity, @Nullable String message) {
                    // PUT_LINE(NULL) is an empty line
                    output.add(CommonUtils.notEmpty(message));
                }

                @Override
                public void flush() {
                }
            });
        } catch (Throwable e) {
            log.debug("Can't read the server output", e);
        }
    }

    /**
     * Turns the server output on or off on this session when the setting changed after the session opened (Oracle and
     * CUBRID {@code DBMS_OUTPUT}, Altibase {@code PRINT} callback), before the statement runs: a statement run after turning it on is read, and a session
     * turned off no longer buffers output that nobody reads.
     */
    private static void syncServerOutput(@NotNull DBCSession session) {
        DBCExecutionContext context = session.getExecutionContext();
        DBCServerOutputReader reader = DBUtils.getAdapter(DBCServerOutputReader.class, context.getDataSource());
        if (reader == null) {
            return;
        }
        try {
            reader.syncServerOutput(session.getProgressMonitor(), context);
        } catch (Throwable e) {
            log.debug("Can't turn the server output on or off", e);
        }
    }

    /**
     * An error's Messages text, where it is in the window's text and its link.
     *
     * @param offset       the error position in the editor text at the run (Go to Error), or -1 when it is in an included file
     * @param filePosition the error position in an included file (Go to Error opens it), or null
     * @param action       the link under the error ({@link #getErrorAction}), or null
     */
    private record ErrorReport(@NotNull String text, int offset, @Nullable QueryResultsView.FilePosition filePosition,
                               @Nullable QueryResultsView.ErrorAction action) {
    }

    /**
     * The Messages link of an error whose cause is a setting of the connection, or null. Only one error has one: SQLite's
     * {@code load_extension(…)} refused because the connection does not allow extension loading. It opens the connection's
     * Driver Properties at {@code enable_load_extension} (SWT's error action enabled the setting and reconnected by itself;
     * here the user changes it, and Save asks to reconnect as for any other change). The error is recognised by the model's
     * test ({@link SQLiteExtensionLoading#isLoadingDenied}), the same as SWT: the driver reports it only as text (generic
     * SQLITE_ERROR "not authorized"), the statement must call {@code load_extension}. A library that is not found while
     * loading is allowed is another message and gets no link.
     */
    @Nullable
    private static QueryResultsView.ErrorAction getErrorAction(@NotNull DBPDataSource dataSource, @NotNull Throwable error) {
        if (dataSource instanceof SQLiteDataSource && SQLiteExtensionLoading.isLoadingDenied(error)
            && dataSource.getContainer() instanceof DataSourceDescriptor container) {
            return new QueryResultsView.ErrorAction(LifecycleMessages.sqlite_ext_settings_link,
                link -> ConnectionDialog.openEditDriverProperty(SwingUtilities.getWindowAncestor(link), container,
                    SQLiteExtensionLoading.ENABLE_LOAD_EXTENSION));
        }
        return null;
    }

    /**
     * SSMS-like error header ({@code Msg 208, State 42S02, Line 3, Column 15}) followed by the error messages.
     * The position comes from the dialect's error assistant when it can locate the error, else it is the query start.
     */
    @NotNull
    private static ErrorReport describeError(@NotNull Execution run, @NotNull DBCSession session, @NotNull SQLQuery query, @NotNull Throwable error) {
        // A statement of an included file: its offsets are in that file's text
        SQLQueryExecuteJob engine = run.engine;
        SQLIncludedScript included = engine == null ? null : run.includedScripts.get(engine.getCurrentScriptContext());
        String text = included != null ? included.getText() : run.text;
        SQLErrorPosition position = SQLErrorPosition.find(session, text, query, error);
        int line = position.line();
        int column = position.column();
        // An included file's error is shown in the editor too (Go to Error opens the file)
        SqlSentText sent = included == null ? run.sent
            : new SqlSentText(text, new int[0], !SQLUtils.fixLineFeeds(text).equals(text));
        if (sent.single()) {
            // The editor also ends a line at a CR alone in a string; the servers and SQLErrorPosition do not
            int place = position.offset();
            if (place >= 0) {
                column = sent.getColumn(place);
            } else {
                place = query.getOffset();
                for (int i = SQLErrorPosition.getLine(text, place); i < line && text.indexOf('\n', place) >= 0; i++) {
                    place = text.indexOf('\n', place) + 1;
                }
            }
            line = sent.getLine(place);
        }

        StringBuilder header = new StringBuilder();
        SQLException sqlException = findSqlException(error);
        if (sqlException != null) {
            header.append(NLS.bind(EditorMessages.editor_sql_error_msg, sqlException.getErrorCode()));
            if (!CommonUtils.isEmpty(sqlException.getSQLState())) {
                header.append(NLS.bind(EditorMessages.editor_sql_error_state, sqlException.getSQLState()));
            }
            header.append(", ");
        } else {
            header.append(EditorMessages.editor_sql_error_generic);
        }
        if (included != null) {
            header.append(NLS.bind(QueryCommandMessages.query_include_error_file, included.getFile().getFileName())).append(", ");
        }
        header.append(NLS.bind(EditorMessages.editor_sql_error_line, line));
        if (column > 0) {
            header.append(NLS.bind(EditorMessages.editor_sql_error_column, column));
        }
        // The position the header names, in the window's text (Go to Error); an included file's is in that file, which
        // Go to Error opens there (SWT ran an included file in an editor of its own, where the error was)
        int sourceOffset = -1;
        QueryResultsView.FilePosition filePosition = null;
        if (included == null) {
            sourceOffset = run.sent.toEditor(position.offset() >= 0 ? position.offset()
                : Math.min(text.length(), offsetOfLine(text, line) + Math.max(column - 1, 0)));
        } else {
            filePosition = new QueryResultsView.FilePosition(included.getFile(), line, Math.max(column, 0));
        }
        // The header already shows the error code and state
        return new ErrorReport(header + "\n" + ErrorText.describeMessages(error), sourceOffset, filePosition,
            getErrorAction(session.getDataSource(), error));
    }

    /**
     * The offset where a one-based line starts.
     */
    private static int offsetOfLine(@NotNull String text, int line) {
        int current = 1;
        for (int offset = 0; offset < text.length(); offset++) {
            if (current == line) {
                return offset;
            }
            if (SqlSentText.isLineEnd(text, offset)) {
                current++;
            }
        }
        return text.length();
    }

    @Nullable
    private static SQLException findSqlException(@NotNull Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sqlException) {
                return sqlException;
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return null;
    }

    @NotNull
    private static String formatElapsed(long millis, boolean withMillis) {
        long seconds = millis / 1000;
        String text = String.format("%02d:%02d:%02d", seconds / 3600, (seconds / 60) % 60, seconds % 60); //$NON-NLS-1$
        return withMillis ? text + String.format(".%03d", millis % 1000) : text; //$NON-NLS-1$
    }

    /**
     * A read of result rows the window shows as running ({@link #resultReads}); EDT only.
     */
    private static final class ResultRead {
        final String text;
        final long startTime = System.currentTimeMillis();
        boolean cancelRequested;

        ResultRead(@NotNull String text) {
            this.text = text;
        }
    }

    /**
     * State of one F5 run. Fields written in job threads are only read in the EDT after the job is done
     * (the done event is posted after all their updates), except the cancel flag which is guarded by {@code jobLock}.
     */
    private static final class Execution {
        final DBPDataSourceContainer dataSourceContainer;
        // The window's text with its line breaks; every offset of the run is in it, until it is shown in the editor
        final SqlSentText sent;
        // What the parser splits (set in the preparation job)
        volatile String text;
        final int offset;
        final int length;
        final long maxRows;
        final boolean customMaxRows;
        final long startTime = System.currentTimeMillis();
        final AtomicLong rowsFetched = new AtomicLong();
        final List<Throwable> reportedErrors = new CopyOnWriteArrayList<>();
        volatile boolean hasErrors;
        // Options: failed statements are skipped and the run goes on (set in the preparation job)
        volatile boolean continueOnError;
        volatile boolean cancelRequested;
        // The last Stop could not be sent
        volatile boolean cancelFailed;
        @Nullable
        AbstractJob job;
        // Include Actual Execution Plan: set in the EDT before the run, the rest in the preparation job
        boolean includeActualPlan;
        volatile boolean planChecked;
        // Actual plans of this run in the window's session; null when the connection has none or they could not be turned on
        @Nullable
        volatile SQLActualPlanProvider.Run actualPlan;
        @Nullable
        volatile String actualPlanError;
        // The window's session the actual plans were turned on in
        @Nullable
        volatile DBCExecutionContext actualPlanContext;
        // The session settings were restored (the job's end and a cancel before it was scheduled can both ask)
        final AtomicBoolean actualPlanFinished = new AtomicBoolean();
        // Receivers of each query's result sets in fetch order (job thread only): plan result sets are not counted as rows
        final Map<SQLQuery, List<ActualPlanReceiver>> planReceivers = new IdentityHashMap<>();
        // The plans in the result of the EXPLAIN that runs now (job thread only), shown when it ends without an error
        final List<ExecutionPlanView.Entry> explainPlans = new ArrayList<>();
        // The plan tab holds plans of this run's EXPLAIN statements (EDT only)
        boolean explainPlansShown;
        // Set in the EDT before the jobs start
        SqlParameterBinding binding = SqlParameterBinding.NONE;
        boolean terminal;
        SqlQueryCommands.ExecuteMode mode = SqlQueryCommands.ExecuteMode.SCRIPT;
        // The window's file at the start (relative @include paths start in its folder), null for a query never saved
        @Nullable
        Path file;
        // The engine, set before it is scheduled
        @Nullable
        volatile SQLQueryExecuteJob engine;
        // The files the run's @include commands read, by their script context (job thread only)
        final Map<SQLScriptContext, SQLIncludedScript> includedScripts = new IdentityHashMap<>();
        // Saved before the statement that runs next, until its outcome is known
        @Nullable
        volatile UndoScripts.File undoScript;
        // The engine doesn't ask about the next statements: "execute all", the connection's name typed (job thread only)
        boolean allConfirmed;
        boolean connectionNameTyped;
        // SQL terminal (job thread only): the text tables of each query's result sets, written when the query ends
        final Map<SQLQuery, List<String>> terminalTables = new IdentityHashMap<>();
        // Grid result sets of each query so far (job thread only), counted again when the query starts again (GO 2)
        final Map<SQLQuery, Integer> gridResultSets = new IdentityHashMap<>();
        // The session's default database/schema was read after the last statement (job thread only)
        boolean sessionDefaultsRead;
        // The last statement failed: it may have moved the session unread (job thread only)
        boolean sessionDefaultsUnknown;
        // The stopped statement may be done and committed all the same
        volatile boolean mayHaveBeenDone;
        // The session's default database/schema when the statement started, for the query history (job thread only)
        @Nullable
        DBCCachedContextDefaults statementPlace;
        // The statements of the run (set in the preparation job), and the one that runs now (1-based, 0 before the first)
        volatile List<SQLScriptElement> elements = List.of();
        // Their offsets in ascending order
        volatile int[] elementOffsets = {};
        volatile int statementNumber;
        // State text while preparing (connecting) or canceling, null while executing (EDT only)
        @Nullable
        String stateText;
        // Edits of the window's text since the run started, oldest first, to find a statement's place now (EDT only):
        // {offset, length}, a negative length for a removal
        final List<int[]> edits = new ArrayList<>();

        Execution(
            @NotNull DBPDataSourceContainer dataSourceContainer,
            @NotNull SqlSentText sent,
            int offset,
            int length,
            long maxRows,
            boolean customMaxRows
        ) {
            this.dataSourceContainer = dataSourceContainer;
            this.sent = sent;
            this.text = sent.text();
            this.offset = offset;
            this.length = length;
            this.maxRows = maxRows;
            this.customMaxRows = customMaxRows;
        }
    }

    /**
     * Result receivers and user interaction of the execution engine (called in the job thread).
     */
    private final class QueryHandler implements SQLQueryExecuteHandler {
        private final Execution run;
        private final DBCExecutionContext context;
        private final SQLScriptContext scriptContext;

        QueryHandler(@NotNull Execution run, @NotNull DBCExecutionContext context, @NotNull SQLScriptContext scriptContext) {
            this.run = run;
            this.context = context;
            this.scriptContext = scriptContext;
        }

        @Nullable
        @Override
        public DBDDataReceiver getDataReceiver(@NotNull SQLQuery query, int resultSetNumber) {
            SQLActualPlanProvider.Run actualPlan = run.actualPlan;
            if (actualPlan != null) {
                // Plan result sets go to the Execution plan tab, the others to the grids
                ActualPlanReceiver receiver = new ActualPlanReceiver(actualPlan, query.getText(), () -> createGridReceiver(query),
                    entry -> post(run, () -> planView.addEntry(entry)));
                run.planReceivers.computeIfAbsent(query, q -> new ArrayList<>()).add(receiver);
                return receiver;
            }
            DBDDataReceiver gridReceiver = createGridReceiver(query);
            SQLPlanResultReader planReader = DBUtils.getAdapter(SQLPlanResultReader.class, context.getDataSource());
            return planReader == null ? gridReceiver
                : new ExplainResultReceiver(gridReceiver, planReader, query.getText(), run.explainPlans::add);
        }

        @NotNull
        private DBDDataReceiver createGridReceiver(@NotNull SQLQuery query) {
            // Natively bound values (Query Library) are bound again when the result is read again (Export Data, filters,
            // next pages): the binding makes the data container
            SQLQueryDataContainer dataContainer = run.binding.createDataContainer(() -> context, query, scriptContext, log);
            // A batch (GO, several selected statements) is one query: the result is read again with the statement that
            // produced it only. Grid receivers are made in the order of the result sets; plan result sets have none.
            int resultSetNumber = run.gridResultSets.merge(query, 1, Integer::sum) - 1;
            dataContainer.restrictToResultSet(resultSetNumber);
            dataContainer.setResultPlace(run.statementPlace);
            // The columns are bound by the statement of this result set, not by the batch's text (#408)
            return ResultSetGridReceiver.forQueryResult(dataContainer, query, fetched -> {
                run.rowsFetched.addAndGet(fetched.data().rows().size());
                if (run.terminal) {
                    // Formatted here, off the EDT; written with the query's messages when it ends (reportQueryResult)
                    run.terminalTables.computeIfAbsent(query, q -> new ArrayList<>()).add(SqlTerminalView.formatTable(fetched.data()));
                }
                post(run, () -> {
                    // The run's first result comes to the front; later ones leave the tab the user is looking at
                    boolean first = resultsView.getGridCount() == 0;
                    resultsView.addGrid(fetched.withExportQuery(dataContainer), query.getText());
                    runRows = run.rowsFetched.get();
                    updateRowCount();
                    if (first) {
                        showRunOutput(run, false);
                    }
                });
            });
        }

        @NotNull
        @Override
        public DBPPlatformUI.UserResponse handleExecutionError(@NotNull String task, @NotNull Throwable error, boolean queue) {
            // The error is shown in the Messages tab instead of a Stop/Retry/Ignore dialog; the script stops (decision: see class doc)
            if (!run.reportedErrors.contains(error)) {
                // Failed before the query was sent (parameters, pragmas, control commands)
                run.hasErrors = true;
                post(run, () -> {
                    resultsView.appendError(ErrorText.describe(error));
                    if (run.terminal) {
                        terminalView.appendError(ErrorText.describe(error));
                        terminalView.append("");
                    }
                });
            }
            return DBPPlatformUI.UserResponse.STOP;
        }

        @Override
        public boolean confirmIncludedScript(@NotNull SQLIncludedScript script) throws DBException {
            // Its statements report errors at lines of the file (describeError), and are checked like the run's own ones
            run.includedScripts.put(script.getScriptContext(), script);
            String readOnlyRefusal = SqlExecutionSafety.checkReadOnly(context.getDataSource(), script.getScriptElements());
            if (readOnlyRefusal != null) {
                throw new DBException(NLS.bind(QueryCommandMessages.query_include_location, script.getFile().getFileName(), readOnlyRefusal));
            }
            return SqlExecutionSafety.confirmDangerousStatements(SqlEditorPanel.this, context.getDataSource(), script.getText(),
                script.getScriptElements(), String.valueOf(script.getFile().getFileName()), null, null).choice() != SqlConfirmDialog.Choice.CANCEL;
        }

        @Override
        public boolean isConnectionNameRequired() {
            return ConnectionNameRow.isRequired(run.dataSourceContainer);
        }

        @NotNull
        @Override
        public QueryConfirmation confirmQueryExecution(
            @NotNull DBCSession session,
            @NotNull SQLQuery query,
            boolean scriptMode,
            boolean typeName
        ) {
            DBPDataSourceContainer typeNameOf = typeName ? run.dataSourceContainer : null;
            SqlConfirmDialog.Choice choice;
            if (SQLAffectedRowsQuery.isUpdateOrDelete(context.getDataSource(), query)) {
                SqlConfirmDialog.Answer answer = SqlExecutionSafety.confirmUpdateOrDelete(
                    SqlEditorPanel.this, session, query, scriptMode, typeNameOf);
                choice = answer.choice();
                settleUndoScript(run);
                run.undoScript = answer.undoScript();
            } else {
                choice = SqlExecutionSafety.confirmStatement(SqlEditorPanel.this, query, scriptMode, typeNameOf);
            }
            run.allConfirmed |= choice == SqlConfirmDialog.Choice.EXECUTE_ALL;
            run.connectionNameTyped |= typeName && choice != SqlConfirmDialog.Choice.CANCEL;
            return switch (choice) {
                case EXECUTE -> QueryConfirmation.YES;
                case EXECUTE_ALL -> QueryConfirmation.YES_TO_ALL;
                case CANCEL -> QueryConfirmation.CANCEL;
            };
        }

        @Override
        public boolean isSmartAutoCommit() {
            // A data-changing statement switches an auto-commit session to manual commit (SmartCommit)
            return SmartCommit.isEnabled(run.dataSourceContainer);
        }

        @Override
        public int getStatementTimeout() {
            // Options > Query Execution (the connection's own value first). A statement that times out fails like any
            // other: the error handling never ends the session's transaction (SqlExecutionOptionsPage.getEngineErrorHandling)
            return Math.max(0, run.dataSourceContainer.getPreferenceStore().getInt(SqlExecutionOptionsPage.PREF_STATEMENT_TIMEOUT));
        }

        @Override
        public boolean hasBoundParameters(@NotNull SQLQuery query) {
            return run.binding.isBound(query);
        }

        @Override
        public void afterStatementExecuted(@NotNull DBCSession session, @NotNull DBCStatement statement, @NotNull SQLQuery query) {
            // Altibase: the driver gives the statement's plan only while it is open; Oracle: the driver names its cursor
            SQLActualPlanProvider.Run actualPlan = run.actualPlan;
            if (actualPlan != null && !run.cancelRequested) {
                addActualPlan(run, query.getText(), () -> actualPlan.readOpenStatementPlan(session, statement, query.getText()));
            }
        }

        @Override
        public void bindParameters(@NotNull DBCStatement statement, @NotNull SQLQuery query) throws DBCException {
            run.binding.bind(statement, query);
        }
    }

    /**
     * The session of a run, as its script commands see it.
     */
    private final class RunContext implements SQLCommandStatementConfirmation {
        private final Execution run;
        private final DBCExecutionContext context;

        RunContext(@NotNull Execution run, @NotNull DBCExecutionContext context) {
            this.run = run;
            this.context = context;
        }

        @NotNull
        @Override
        public DBCExecutionContext getExecutionContext() {
            return context;
        }

        @Override
        public boolean confirmUpdateOrDelete(
            @NotNull DBRProgressMonitor monitor,
            @NotNull String title,
            @NotNull String message,
            @NotNull SQLQuery query
        ) {
            SqlConfirmDialog.Answer answer = SqlExecutionSafety.confirmCommandStatement(
                SqlEditorPanel.this, context, monitor, title, message, query,
                SqlExecutionSafety.isConfirmedAgain(run.dataSourceContainer, run.allConfirmed, run.connectionNameTyped));
            settleUndoScript(run);
            run.undoScript = answer.undoScript();
            return answer.choice() != SqlConfirmDialog.Choice.CANCEL;
        }
    }

    /**
     * Query events of the execution engine (called in the job thread).
     */
    private final class QueryListener implements SQLQueryListener {
        private final Execution run;
        private final DBCExecutionContext context;
        // The session's commit mode before the current statement, for smart commit
        private boolean wasAutoCommit;

        QueryListener(@NotNull Execution run, @NotNull DBCExecutionContext context) {
            this.run = run;
            this.context = context;
        }

        @Override
        public void onStartQuery(@NotNull DBCSession session, @NotNull SQLQuery query) {
            // First: whatever fails from here on, the statement may be sent
            UndoScripts.File undoScript = run.undoScript;
            if (undoScript != null) {
                undoScript.setStatementStarted();
            }
            if (run.sessionDefaultsUnknown) {
                run.sessionDefaultsUnknown = false;
                readSessionDefaults(session.getProgressMonitor(), context);
            }
            DBCExecutionContextDefaults<?, ?> defaults = context.getContextDefaults();
            run.statementPlace = defaults != null ? defaults.getCachedDefault() : null;
            run.gridResultSets.remove(query);
            wasAutoCommit = SmartCommit.isAutoCommit(session.getExecutionContext());
            syncServerOutput(session);
            QueryHistoryRecorder.startWindowStatement();
            // The statement's place in the window's text; a statement of an included file has none, and the include
            // command stays the running statement
            if (!isIncludedStatement(run)) {
                int start = query.getOffset();
                int end = start + query.getLength();
                int number = getStatementNumber(run, start);
                post(run, () -> {
                    run.statementNumber = number;
                    showRunningStatement(run, run.sent.toEditor(start), run.sent.toEditor(end));
                    showRunState();
                });
            }
        }

        @Override
        public void onEndQuery(@NotNull DBCSession session, @NotNull SQLQueryResult result, @NotNull DBCStatistics statistics) {
            QueryHistoryRecorder.WindowStatement recorded = QueryHistoryRecorder.endWindowStatement();
            // Judged first and told also when one of the reads below fails: they must not lose the script or change its outcome
            UndoScripts.File undoScript = run.undoScript;
            run.undoScript = null;
            UndoOutcome undoOutcome = undoScript == null ? null : finishUndoScript(session, result, undoScript);
            try {
                // Oracle: read first, before anything else runs on the session (server output, smart commit)
                SQLActualPlanProvider.Run actualPlan = run.actualPlan;
                if (actualPlan != null && result.getError() == null && !run.cancelRequested) {
                    String text = result.getStatement().getText();
                    addActualPlan(run, text, () -> actualPlan.readStatementPlan(session, text));
                }
                if (SmartCommit.isEnabled(run.dataSourceContainer)) {
                    SmartCommit.afterStatement(session, result.getStatement().getText(), wasAutoCommit);
                }
                // A statement that may change the session's database or schema (USE, SET search_path, ALTER SESSION, a batch, a
                // procedure call, COMMIT/ROLLBACK of a SET): read the session's real value now, so that the history entry and
                // the next statements' display have it. Plain queries and DML do not change it and cost no extra round trip.
                run.sessionDefaultsRead = result.getError() == null && !isPlainDataStatement(result.getStatement());
                if (run.sessionDefaultsRead) {
                    readSessionDefaults(session.getProgressMonitor(), context);
                }
                // A failed batch can have run its USE: read before the next statement of a run that goes on after errors
                run.sessionDefaultsUnknown = result.getError() != null;
                // With smart commit a statement that changes something ran in a transaction, which the cancel rolled back or left open
                String sql = result.getStatement().getText();
                run.mayHaveBeenDone = result.getCancelError() != null
                    && !(SmartCommit.isEnabled(run.dataSourceContainer) && context.getDataSource().getSQLDialect().isTransactionModifyingQuery(sql))
                    && SQLUncommittedChanges.mayHaveBeenDone(context, result.getStatement(), result.getCancelError());
                reportQueryResult(run, session, result);
            } finally {
                reportUndoScript(run, undoOutcome);
            }
            recordHistory(run, context, result, recorded);
            if (result.getError() == null) {
                metadataRefresh.collect(session, result.getStatement());
            } else if (!isIncludedStatement(run)) {
                int start = result.getStatement().getOffset();
                int end = start + result.getStatement().getLength();
                post(run, () -> markFailedStatement(run, run.sent.toEditor(start), run.sent.toEditor(end)));
            }
        }

        @Override
        public void onEndSqlJob(@NotNull DBCSession session, @NotNull SqlJobResult result) {
            // After the last statement, unless it was read just now: a failed batch can still have run its USE, and a
            // SELECT can call a function that changes the search path (PostgreSQL set_config)
            if (!run.sessionDefaultsRead) {
                readSessionDefaults(session.getProgressMonitor(), context);
            }
        }
    }

    /**
     * Whether the statement that runs now comes from a file of an {@code @include} command (job thread).
     */
    private static boolean isIncludedStatement(@NotNull Execution run) {
        SQLQueryExecuteJob engine = run.engine;
        return engine != null && run.includedScripts.containsKey(engine.getCurrentScriptContext());
    }

    /**
     * The 1-based number of the run's statement that starts at an offset of the run's text: a statement repeated by
     * {@code GO n} keeps its number.
     */
    private static int getStatementNumber(@NotNull Execution run, int offset) {
        // Asked before each statement: halves the range instead of walking over all statements of a long script
        int[] offsets = run.elementOffsets;
        int number = 0;
        int end = offsets.length;
        while (number < end) {
            int middle = (number + end) >>> 1;
            if (offsets[middle] <= offset) {
                number = middle + 1;
            } else {
                end = middle;
            }
        }
        return Math.max(number, 1);
    }

    /**
     * Whether a statement is a query or data change, which cannot change the session's default database or schema. The type
     * is that of the first statement of a SQL Server batch, which can hold a USE further on, and a PostgreSQL query can
     * call set_config: a text with one of these words is not plain (at worst the session is read once more).
     */
    private static boolean isPlainDataStatement(@NotNull SQLQuery query) {
        return switch (query.getType()) {
            case SELECT, INSERT, UPDATE, DELETE, MERGE -> !SESSION_MOVING_WORD.matcher(query.getText()).find();
            default -> false;
        };
    }

    /**
     * Reads the session's current database and schema from the server into its execution context (job thread, in the
     * session's own connection), as SWT did after each run when "Refresh active schema after SQL execution" was on. The
     * pickers, the status line, completion and the Agent read the context's cached values, so they show what the session
     * really uses after USE, SET search_path or ALTER SESSION SET CURRENT_SCHEMA; a USE inside a stored procedure ends with
     * the procedure and the read value stays. Failures are logged by {@link DBUtils#refreshContextDefaultsAndReflect}
     * and keep the values known before.
     * <p>
     * After Stop the run's monitor stays canceled, and the read at the end of the run ({@code onEndSqlJob}) still has to
     * happen: a canceled batch may have run its USE. The model's object caches do not load on a canceled monitor
     * ({@code JDBCObjectCache.loadObjects}), so a database or schema list that is not cached yet would not be read for
     * the name the USE chose. So it reads with a monitor of its own then. The Stop has already gone to the canceled
     * statement only ({@code AbstractJob} cancels that block once); nothing cancels this read.
     */
    private static void readSessionDefaults(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context) {
        DBCExecutionContextDefaults<?, ?> defaults = context.getContextDefaults();
        if (defaults != null && context.isConnected()) {
            DBUtils.refreshContextDefaultsAndReflect(monitor.isCanceled() ? new VoidProgressMonitor() : monitor, defaults, context);
        }
    }

    /**
     * Adds a finished statement to the query history (job thread).
     *
     * @param recorded its transaction, or null when only the statement is recorded
     */
    private static void recordHistory(
        @NotNull Execution run,
        @NotNull DBCExecutionContext context,
        @NotNull SQLQueryResult result,
        @Nullable QueryHistoryRecorder.WindowStatement recorded
    ) {
        try {
            long rows = -1;
            List<ActualPlanReceiver> planReceivers = run.planReceivers.getOrDefault(result.getStatement(), List.of());
            int resultSetIndex = 0;
            for (SQLQueryResult.ExecuteResult executeResult : result.getExecuteResults()) {
                if (executeResult.isResultSet() && resultSetIndex < planReceivers.size()
                    && planReceivers.get(resultSetIndex++).isPlanResultSet()) {
                    continue;
                }
                Long count = executeResult.isResultSet() ? executeResult.getRowCount() : executeResult.getUpdateCount();
                if (count != null) {
                    rows = Math.max(rows, 0) + count;
                }
            }
            QueryHistory.Status status = result.getError() != null ? QueryHistory.Status.ERROR
                : run.cancelRequested ? QueryHistory.Status.CANCELED : QueryHistory.Status.SUCCESS;
            DBPDataSourceContainer container = run.dataSourceContainer;
            DBCCachedContextDefaults place = run.statementPlace;
            QueryHistory.Entry entry = new QueryHistory.Entry(
                System.currentTimeMillis() - result.getQueryTime(),
                container.getId(),
                container.getName(),
                getDefaultObjectName(context),
                // Bound values (Query Library): the text with its ":name" markers and the values; the statement itself has "?" markers
                run.binding.getHistoryText(result.getStatement()),
                result.getQueryTime(),
                rows,
                status,
                result.getError() == null ? null : ErrorText.describe(result.getError()),
                run.binding.getHistoryParameters(result.getStatement()),
                place == null ? null : CommonUtils.nullIfEmpty(place.catalogName()),
                place == null ? null : CommonUtils.nullIfEmpty(place.schemaName()),
                recorded == null ? null : recorded.getId(),
                recorded == null ? null : QueryHistory.Source.QUERY_WINDOW,
                recorded == null ? null : QueryHistoryRecorder.getLogin(container),
                recorded == null ? null : QueryHistoryRecorder.getOsUser(),
                recorded == null ? null : QueryHistoryRecorder.getComputer(),
                null);
            if (recorded == null) {
                QueryHistory.add(entry);
            } else {
                recorded.store(entry);
            }
        } catch (Throwable e) {
            log.debug("Can't record the query history", e);
        }
    }

    /**
     * Name of the default catalog and schema of the context, e.g. {@code sales.dbo} (cached values, no server call).
     */
    @Nullable
    private static String getDefaultObjectName(@NotNull DBCExecutionContext context) {
        DBCExecutionContextDefaults<?, ?> defaults = context.getContextDefaults();
        if (defaults == null) {
            return null;
        }
        DBSCatalog catalog = defaults.getDefaultCatalog();
        DBSSchema schema = defaults.getDefaultSchema();
        if (catalog != null && schema != null) {
            return catalog.getName() + "." + schema.getName(); //$NON-NLS-1$
        }
        return catalog != null ? catalog.getName() : schema != null ? schema.getName() : null;
    }

    /**
     * Output of script commands ({@code @echo} etc.) goes to the Messages tab, and to the terminal when it is on.
     */
    private final class MessagesWriter extends Writer {
        private final Execution run;

        MessagesWriter(@NotNull Execution run) {
            this.run = run;
        }

        @Override
        public void write(char[] buffer, int offset, int length) {
            String text = new String(buffer, offset, length);
            if (!text.isBlank()) {
                post(run, () -> {
                    resultsView.appendMessage(text.stripTrailing());
                    if (run.terminal) {
                        terminalView.append(text.stripTrailing());
                    }
                });
            }
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }

    //////////////////////////////////////////////////////////
    // Connection and default schema (EDT)

    /**
     * Reads the default catalog/schema of the window's session and the ones it can change to, in a job. The window's
     * own session opens here when the window gets a connected connection (QueryWindowContext).
     */
    private void refreshSchemas() {
        int serial = ++schemaSerial;
        DBPDataSourceContainer container = dataSourceContainer;
        // Every connection change ends here (choosing a connection, connect, disconnect, the end of a run): the
        // highlighting follows the connection's SQL dialect, and the status line its commit mode
        textArea.setDataSourceContainer(container);
        refreshTransactionMode();
        DBPDataSource dataSource = container != null && container.isConnected() ? container.getDataSource() : null;
        if (dataSource == null) {
            showSchemas(serial, null);
            return;
        }
        new AbstractJob("Read default schema of " + container.getName()) {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                SchemaState state = null;
                DBCExecutionContext context = null;
                try {
                    context = openWindowContext(monitor, dataSource);
                } catch (DBException e) {
                    log.debug("Can't open the session of the query window on '" + container.getName() + "'", e);
                }
                if (context != null && context.getContextDefaults() != null) {
                    try {
                        state = new SchemaState(dataSource, context, readDefaultObjects(monitor, context));
                    } catch (InvocationTargetException e) {
                        log.debug("Can't read the default schema of '" + container.getName() + "'", e.getTargetException());
                    } catch (InterruptedException e) {
                        // Canceled
                    }
                }
                SchemaState finalState = state;
                SwingUtilities.invokeLater(() -> showSchemas(serial, finalState));
                return Status.OK_STATUS;
            }
        }.schedule();
    }

    @NotNull
    private ContextDefaultObjectsReader readDefaultObjects(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context)
        throws InvocationTargetException, InterruptedException {
        // One read at a time: the job that takes a pending session read does it before any later job reads
        // the cached values (the jobs of two quick calls may start in either order)
        synchronized (sessionReadLock) {
            if (sessionReadPending.getAndSet(false)) {
                readSessionDefaults(monitor, context);
            }
        }
        ContextDefaultObjectsReader reader = new ContextDefaultObjectsReader(context.getDataSource(), context);
        reader.run(monitor);
        return reader;
    }

    /**
     * Where a statement of the window finds names without a schema.
     *
     * @param names the default database/schema of the session, null when unknown
     */
    record SessionPlace(@NotNull DBCExecutionContext context, @Nullable DefaultObjectNames names) {
    }

    /**
     * Opens (or gets) the window's session and reads its default database/schema: {@link #getDefaultObjectNames} knows it only
     * after the window's own read. Job thread.
     */
    @NotNull
    SessionPlace readSessionPlace(@NotNull DBRProgressMonitor monitor, @NotNull DBPDataSource dataSource) throws DBException {
        DBCExecutionContext context = openWindowContext(monitor, dataSource);
        if (context.getContextDefaults() == null) {
            return new SessionPlace(context, null);
        }
        try {
            return new SessionPlace(context, getNames(readDefaultObjects(monitor, context).getDefaultObject()));
        } catch (InvocationTargetException e) {
            throw new DBException("Can't read the default schema of the query window", e.getTargetException());
        } catch (InterruptedException e) {
            throw new DBException("The read of the default schema was canceled", e);
        }
    }

    /**
     * Shows the commit mode (auto-commit or manual) of the execution context this window runs in (its own session, or
     * the connection's main context), as the SWT auto-commit tool bar item reads it
     * ({@code DataSourceAutoCommitHandler#updateElement}). The context caches the mode, but its first read after
     * connecting asks the driver, so it is read in a job; the job also opens the window's own session when the window
     * gets a connected connection. Hidden while not connected. Also called by the main window when this window becomes
     * active: a window that shares the main context shares its mode with the other windows of the connection.
     */
    void refreshTransactionMode() {
        int serial = ++transactionSerial;
        refreshOpenTransaction();
        DBPDataSourceContainer container = dataSourceContainer;
        DBPDataSource dataSource = container != null && container.isConnected() ? container.getDataSource() : null;
        // Every connect and disconnect comes here first (also through refreshSchemas), before a job opens the next session
        keepDefaultsOfEndedSession(dataSource);
        if (dataSource == null) {
            showAutoCommit(null);
            return;
        }
        new AbstractJob("Read commit mode of " + container.getName()) {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                Boolean autoCommit = null;
                DBCTransactionManager txnManager = null;
                try {
                    txnManager = DBUtils.getTransactionManager(openWindowContext(monitor, dataSource));
                } catch (DBException e) {
                    log.debug("Can't open the session of the query window on '" + container.getName() + "'", e);
                }
                if (txnManager != null) {
                    try {
                        autoCommit = txnManager.isAutoCommit();
                    } catch (DBCException e) {
                        log.debug("Can't read the auto-commit state of '" + container.getName() + "'", e);
                    }
                }
                Boolean finalAutoCommit = autoCommit;
                SwingUtilities.invokeLater(() -> {
                    if (serial == transactionSerial) {
                        showAutoCommit(finalAutoCommit);
                    }
                });
                return Status.OK_STATUS;
            }
        }.schedule();
    }

    /**
     * Shows the commit mode on the status line; the main window updates Query &gt; Auto-Commit and the tool bar button
     * when it changed.
     */
    private void showAutoCommit(@Nullable Boolean autoCommit) {
        statusLine.setAutoCommit(autoCommit);
        if (!Objects.equals(shownAutoCommit, autoCommit)) {
            shownAutoCommit = autoCommit;
            host.executionStateChanged(this);
        }
    }

    /**
     * The commit mode of the window's session as the status line shows it (auto-commit = true), or null while unknown.
     */
    @Nullable
    Boolean getAutoCommit() {
        return shownAutoCommit;
    }

    /**
     * Whether the window runs in the connection's main context, shared with the other windows of the connection,
     * instead of a session of its own.
     */
    boolean isSharedSession() {
        return getExecutionContext() != null && windowContext.getOwn(dataSourceContainer) == null;
    }

    /**
     * Whether Query &gt; Auto-Commit can switch the session's mode now: the mode is known and nothing of this window runs
     * in the session (a run, a read of result rows, a plan, a result save, a statement of the open transaction). Never
     * mid-execution.
     */
    boolean canSwitchCommitMode() {
        return shownAutoCommit != null && !switchingCommitMode && !isSessionBusy() && !explaining && !resultsView.isSaving()
            && (openTransaction == null || !openTransaction.isExecuting());
    }

    /**
     * Query &gt; Auto-Commit (menu, SQL Editor tool bar): switches the window's session to the other commit mode, asking
     * first as the transaction rule says ({@link CommitModeSwitch}). The connection's saved default does not change.
     */
    void switchCommitMode() {
        DBCExecutionContext context = getExecutionContext();
        Boolean autoCommit = shownAutoCommit;
        if (context == null || autoCommit == null || !canSwitchCommitMode()) {
            return;
        }
        switchingCommitMode = true;
        host.executionStateChanged(this);
        try {
            CommitModeSwitch.switchMode(this, context, !autoCommit, isSharedSession(), fileName);
        } finally {
            switchingCommitMode = false;
            // The actual mode, also after a cancel or an error; a shared session's other windows follow refreshOpenTransaction
            refreshTransactionMode();
            host.executionStateChanged(this);
        }
    }

    /**
     * The isolation levels Query &gt; Isolation Level offers: the levels the connected database reports as supported, as
     * SWT's transaction mode menu and the connection dialog list them ("None" is not a level to choose). Empty while the
     * window is not connected.
     */
    @NotNull
    List<DBPTransactionIsolation> getIsolationLevels() {
        DBCExecutionContext context = getExecutionContext();
        List<DBPTransactionIsolation> levels = new ArrayList<>();
        if (context != null) {
            for (DBPTransactionIsolation level : CommonUtils.safeCollection(context.getDataSource().getInfo().getSupportedTransactionsIsolation())) {
                if (level.isEnabled() && level.getCode() != JDBCTransactionIsolation.NONE.getCode()) {
                    levels.add(level);
                }
            }
        }
        return levels;
    }

    /**
     * The isolation level of the window's session as the session knows it, or null while unknown. Read only once the commit
     * mode is known ({@link #getAutoCommit}): the session then answers from what it holds without waiting for the driver.
     * A session that never set a level reports none in auto-commit mode (the driver's default applies).
     */
    @Nullable
    DBPTransactionIsolation getIsolationLevel() {
        DBCExecutionContext context = getExecutionContext();
        DBCTransactionManager txnManager = context == null || shownAutoCommit == null ? null : DBUtils.getTransactionManager(context);
        if (txnManager == null) {
            return null;
        }
        try {
            DBPTransactionIsolation level = txnManager.getTransactionIsolation();
            return level == null || level.getCode() == JDBCTransactionIsolation.NONE.getCode() ? null : level;
        } catch (DBCException e) {
            log.debug("Can't read the isolation level of '" + context.getDataSource().getContainer().getName() + "'", e);
            return null;
        }
    }

    /**
     * Query &gt; Isolation Level: sets the isolation level of the window's session, asking first as the transaction rule
     * says ({@link CommitModeSwitch#switchIsolation}). Available when the commit mode can be switched
     * ({@link #canSwitchCommitMode}): never mid-execution. The connection's saved default does not change.
     */
    void switchIsolation(@NotNull DBPTransactionIsolation level) {
        DBCExecutionContext context = getExecutionContext();
        if (context == null || !canSwitchCommitMode()) {
            return;
        }
        switchingCommitMode = true;
        host.executionStateChanged(this);
        try {
            CommitModeSwitch.switchIsolation(this, context, level, isSharedSession(), fileName);
        } finally {
            switchingCommitMode = false;
            // A commit or rollback before the change ended the transaction the status line shows
            refreshTransactionMode();
            host.executionStateChanged(this);
        }
    }

    /**
     * Shows the open transaction of the execution context this window runs in (its own session, or the connection's
     * main context shared by the windows that do not have one): shown while the database holds something for it or it
     * was begun explicitly, also in auto-commit mode, and as unverified when the database could not be asked
     * ({@link QMTransactionState#isOpen()}). Reads only the in-memory state (the database was asked when the execution
     * job ended), so it runs in the EDT. When the
     * transaction opens, ends, changes or starts or stops running a statement, the main window updates Query &gt;
     * Commit / Roll Back. Also the session line of the commit mode's tool tip (sessions open on the connection), and for a
     * while after Chromite ended a read-only transaction by itself (connection type setting), a note saying so.
     */
    private void refreshOpenTransaction() {
        DBCExecutionContext context = getExecutionContext();
        statusLine.setSessions(context == null ? null
            : NLS.bind(windowContext.getOwn(dataSourceContainer) != null ? EditorMessages.editor_status_session_own
                : EditorMessages.editor_status_session_shared, QueryWindowContext.countSessions(context.getDataSource())));
        showOpenTransaction();
        QMTransactionState shown = openTransaction;
        QMTransactionState previous = checkedTransaction;
        checkedTransaction = shown;
        if (shown == null && execution == null) {
            // DDL of the window's runs is visible to Object Explorer's metadata session once it is committed
            metadataRefresh.refreshPending();
            if (previous != null) {
                // Ended outside a run (status line, Query menu, idle transaction notice): a rolled back SET search_path is
                // undone (PostgreSQL). Runs read the session themselves (QueryListener)
                sessionReadPending.set(true);
                refreshSchemas();
            }
        }
    }

    /**
     * The transaction state of a session changed (any thread, {@link QMUtils#addTransactionStateListener}).
     */
    private void transactionStateChanged(@NotNull DBCExecutionContext context) {
        if (windowContext.get(context.getDataSource().getContainer()) == context) {
            transactionChangeTimer.start();
        }
    }

    /**
     * The part of {@link #refreshOpenTransaction} that only shows the known state: also run right after a change outside
     * this window's runs. What asks the server after a transaction's end waits for the clock, so that such changes add no
     * requests.
     */
    private void showOpenTransaction() {
        DBCExecutionContext context = getExecutionContext();
        QMTransactionState transaction = context == null ? null : QMUtils.getTransactionState(context);
        QMTransactionState shown = transaction != null && transaction.isOpen() ? transaction : null;
        QMTransactionState previous = openTransaction;
        openTransaction = shown;
        statusLine.setOpenTransaction(shown, shown == null && context != null ? QMUtils.getReadOnlyEndTime(context) : 0);
        if (previous == null ? shown != null
            : shown == null || previous.getTransactionStartTime() != shown.getTransactionStartTime() || previous.isExecuting() != shown.isExecuting()) {
            host.executionStateChanged(this);
        }
        // The commit mode changed outside this window's execution (smart commit going back to auto-commit after a commit
        // or rollback, the connection's Auto-commit applied to open sessions): read it again. Set first, so that the
        // read, which calls this method, does not start another one.
        Boolean mode = transaction == null ? null : transaction.isTransactionMode();
        Boolean previousMode = shownTransactionMode;
        shownTransactionMode = mode;
        if (mode != null && previousMode != null && !mode.equals(previousMode)) {
            refreshTransactionMode();
        }
    }

    /**
     * Updates the tab when the number of the window's session changed: the session opened, the window's connection
     * connected again, was invalidated and reconnected or disconnected, the window changed its connection, or the shared
     * main session moved to another database instance. Each session reads its number once when it opens (job thread);
     * this only compares the stored value (EDT, every second with the open transaction).
     */
    private void refreshSessionId() {
        String sessionId = getServerSessionId();
        if (!Objects.equals(sessionId, shownSessionId)) {
            shownSessionId = sessionId;
            host.titleChanged(this);
        }
    }

    /**
     * The open transaction of the window's execution context as the status line shows it, or null.
     */
    @Nullable
    QMTransactionState getOpenTransaction() {
        return openTransaction;
    }

    /**
     * Query &gt; Commit / Roll Back (menu, SQL Editor tool bar, shortcut): ends the open transaction shown now, through
     * the same path as the status line's menu.
     */
    void endOpenTransaction(boolean commit) {
        QMTransactionState transaction = openTransaction;
        if (transaction != null) {
            endOpenTransaction(transaction, commit);
        }
    }

    /**
     * Commit / Roll back of the status line's open transaction menu, for the transaction shown when the menu opened
     * (also of the Query menu, for the transaction shown now).
     */
    private void endOpenTransaction(@NotNull QMTransactionState transaction, boolean commit) {
        DBCExecutionContext context = getExecutionContext();
        if (context != null) {
            SwingIdleTransactionService.endTransaction(this, context, transaction.getTransactionStartTime(), commit, this::refreshOpenTransaction);
        }
    }

    /**
     * Query &gt; Transaction Log and the status line's open transaction menu: the statements of the window's
     * execution context's transaction. Says so when the window is not connected (the command stays enabled: the
     * Query menu is not updated when a window connects).
     */
    void showTransactionLog() {
        DBCExecutionContext context = getExecutionContext();
        if (context != null) {
            TransactionLogDialog.open(this, context);
        } else {
            JOptionPane.showMessageDialog(this, EditorMessages.editor_txn_log_not_connected,
                NLS.bind(EditorMessages.editor_txn_log_title, fileName), JOptionPane.INFORMATION_MESSAGE);
        }
    }

    private void showSchemas(int serial, @Nullable SchemaState state) {
        if (serial != schemaSerial) {
            return;
        }
        schemaState = state;
        DefaultComboBoxModel<Object> model = new DefaultComboBoxModel<>();
        Object selected = NOT_AVAILABLE;
        boolean supported = false;
        DBCExecutionContextDefaults<?, ?> contextDefaults = state == null ? null : state.context().getContextDefaults();
        Collection<? extends DBSObject> objects = state == null ? null : state.reader().getObjectList();
        if (contextDefaults != null && objects != null) {
            DBSObject defaultObject = state.reader().getDefaultObject();
            for (DBSObject object : objects) {
                if (object == null || DBUtils.getAdapter(DBSObjectContainer.class, object) == null) {
                    continue;
                }
                model.addElement(object);
                // A default schema selects its catalog when only catalogs are listed (as SelectActiveSchemaHandler)
                if (defaultObject != null && (object == defaultObject || object == defaultObject.getParentObject())) {
                    selected = object;
                }
            }
            supported = model.getSize() > 0 && (contextDefaults.supportsCatalogChange() || contextDefaults.supportsSchemaChange());
        }
        DefaultObjectNames restored;
        synchronized (restoredDefaultsLock) {
            restored = restoredDefaults;
        }
        if (state == null && restored != null) {
            // A restored window that has not connected yet: the default it gets when it does (the picker stays disabled)
            selected = restored.label();
            model.addElement(selected);
        } else if (model.getSize() == 0) {
            model.addElement(NOT_AVAILABLE);
        } else if (selected == NOT_AVAILABLE) {
            // The session's current database or schema that the list does not hold (hidden by an Object Explorer filter,
            // a connection that lists one database): its name as the server reported it. Choosing it changes nothing
            String unlisted = contextDefaults == null ? null : getUnlistedDefaultName(contextDefaults, model);
            selected = unlisted != null ? unlisted : NOT_AVAILABLE;
            model.insertElementAt(selected, 0);
        }
        updatingCombos = true;
        try {
            model.setSelectedItem(selected);
            schemaCombo.setModel(model);
        } finally {
            updatingCombos = false;
        }
        schemaChangeSupported = supported;
        schemaCombo.setEnabled(!isSessionBusy() && supported);
        statusLine.setDatabase(selected instanceof DBSObject object ? object.getName() : selected != NOT_AVAILABLE ? selected.toString() : null);
    }

    /**
     * The name of the session's current database (when the picker lists databases) or schema, as the context last read it
     * from the server ({@link DBCExecutionContextDefaults#getCachedDefault}), for a default the picker's list does not hold.
     */
    @Nullable
    private static String getUnlistedDefaultName(@NotNull DBCExecutionContextDefaults<?, ?> defaults, @NotNull DefaultComboBoxModel<Object> model) {
        DBCCachedContextDefaults cached = defaults.getCachedDefault();
        String name = model.getElementAt(0) instanceof DBSCatalog ? cached.catalogName() : cached.schemaName();
        return CommonUtils.isEmpty(name) ? null : name;
    }

    /**
     * Makes a catalog or schema the default of the window's context, with the same arguments as the SWT active schema
     * selector ({@code SelectActiveSchemaHandler}).
     */
    private void changeDefaultObject(@NotNull DBSObject object) {
        // Also when the session is there already: the user has chosen it
        recordedPlace = null;
        SchemaState state = schemaState;
        if (state == null || object == state.reader().getDefaultObject()) {
            return;
        }
        // A database that is an instance of its own (PostgreSQL), or a schema in one, needs another server session: the
        // window's own context reconnects to it (PostgreExecutionContext.setDefaultCatalog), which ends its transaction
        DBSInstance instance = object instanceof DBSInstance self ? self : DBUtils.getParentOfType(DBSInstance.class, object);
        if (instance != null && instance != state.context().getOwnerInstance()
            && state.context() == windowContext.getOwn(dataSourceContainer) && !confirmEndSession()) {
            showSchemas(schemaSerial, state);
            return;
        }
        String currentCatalogName = state.reader().getDefaultCatalogName();
        String newCatalogName = object instanceof DBSCatalog ? object.getName() : currentCatalogName;
        String newSchemaName = object instanceof DBSSchema ? object.getName() : null;
        defaultsRefusal = null;
        // Reads that are still running show the old default; drop them
        schemaSerial++;
        schemaCombo.setEnabled(false);
        new AbstractJob("Change default schema") {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                try {
                    DBExecUtils.setExecutionContextDefaults(monitor, state.dataSource(), state.context(),
                        newCatalogName, currentCatalogName, newSchemaName);
                } catch (DBException e) {
                    DBWorkbench.getPlatformUI().showError(EditorMessages.editor_sql_change_schema_title,
                        NLS.bind(EditorMessages.editor_sql_change_schema_error, object.getName()), e);
                }
                SwingUtilities.invokeLater(SqlEditorPanel.this::refreshSchemas);
                return Status.OK_STATUS;
            }
        }.schedule();
    }

    /**
     * Default catalog/schema read for the combo.
     */
    private record SchemaState(
        @NotNull DBPDataSource dataSource,
        @NotNull DBCExecutionContext context,
        @NotNull ContextDefaultObjectsReader reader
    ) {
    }

    /**
     * Catalog/schema items with the navigator icons; the "not available" text has none.
     */
    private static final class SchemaRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
            super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            if (value instanceof DBSObject object) {
                setText(object.getName());
                setIcon(NodeIcons.getIcon(object instanceof DBSSchema ? DBIcon.TREE_SCHEMA : DBIcon.TREE_DATABASE));
            } else {
                setIcon(null);
            }
            return this;
        }
    }

    /**
     * SQL text area with the Chromite colors of the current theme and the editor font (also used read-only by
     * {@link DdlViewerPanel} and by the Options preview).
     *
     * 설계: 열(사각형) 선택은 {@link SqlColumnSelection}이 맡고, 이 클래스는 마우스·IME·replaceSelection·복사/잘라내기·편집 명령을
     * 그쪽에 먼저 넘기기만 한다(docs/chromite/swing-sql-column-selection.md).
     *
     * 변경 이력:
     * - 2026-11-12 열 선택 연결: Alt+끌기, Shift+Alt+방향키, 사각형에 입력·붙여넣기·복사(앱 변경 #49)
     * - 2026-11-12 실행이 읽는 사각형의 글({@link #getColumnRunText})
     * - 2026-11-12 실행 중 문장 안의 캐럿 줄은 현재 줄 색 대신 실행 중 색({@link #setRunningLines}, 앱 변경 #99): 현재 줄이 줄 강조 위에 칠해져
     *   실행 중 표시의 첫 줄이 가려졌다
     * - 2026-11-13 개체 탐색기에서 끌어 온 이름을 놓은 자리에 붙여넣기처럼 한 실행 취소 단계로 넣고 초점을 받음({@link ExplorerDropHandler},
     *   앱 변경 #112). 다른 끌어 놓기는 RSyntaxTextArea의 처리 그대로다
     * - 2026-11-13 쿼리 창의 편집 영역은 자기 연결과 현재 DB(DB 선택이 보이는 것)로 이름을 고름: 그 DB의 개체는 DB를 뺀 이름(#112 검토)
     * - 2026-11-17 오른쪽 클릭 메뉴는 {@link ContextMenus#tidyTextArea}: 편집할 수 없는 보기에서는 편집 항목, 접기가 없는 언어에서는 Folding을
     *   숨김(앱 변경 #141, docs/chromite/context-menus.md)
     * - 2026-11-28 템플릿 내용 칸은 템플릿 키를 끔({@link #disableTemplates}, VOC V190): 내용에 템플릿 이름을 치고 Tab을 누르면 그 템플릿이
     *   펼쳐져 {@code ${변수}}가 이름 글자로 바뀐 채 저장됐다. Tab은 열린 템플릿 세션의 결과({@link SqlTemplates.TabResult})를 따르고,
     *   Ctrl+K Ctrl+X 목록은 선택(없으면 캐럿)에 넣는다: 캐럿 앞 낱말까지 지웠다
     * - 2026-11-28 창이 배율이 다른 화면으로 옮겨지면 토큰 너비를 다시 잼({@link TextAreaScale}): 옛 배율의 너비로 자리를 정해 글자가 겹쳤다
     *   (앱 변경 #187, docs/chromite/design-spec.md "편집기 글꼴과 SQL 색")
     * - 2026-12-02 두 키 조합의 둘째 키가 받은 누름의 글자도 버림({@code chordKeyTaken}, 앱 변경 #209, docs/chromite/shortcuts.md "주석 키"):
     *   Ctrl+K 다음 Ctrl 없이 누른 C가 주석 대신 글자 c로 들어갔다
     * - 2026-12-02 두 키 조합(Ctrl+K 앞 키, {@code chordPending}·{@code chordKeyTaken}·{@code getChordText})을 없애고 한 번 누르는 키로:
     *   Ctrl+/ 주석 토글({@link Command#TOGGLE_COMMENT}, RSyntaxTextArea의 줄 주석 토글 대신), Ctrl+Shift+X 템플릿 삽입({@link #INSERT_TEMPLATE_KEY}),
     *   서식은 Ctrl+Shift+F. Ctrl+K는 아무것도 하지 않음(RSyntaxTextArea의 다음 같은 낱말 선택을 막음: 예전 습관의 Ctrl+K, Ctrl+X나 Ctrl+K, Ctrl+D가
     *   그 다른 자리를 잘라내거나 지운다)(앱 변경 #220, docs/chromite/shortcuts.md "주석 키와 템플릿 키")
     * - 2026-12-15 메인 창과 따로 띄운 쿼리 창의 편집 영역에 놓은 파일은 글로 넣지 않고 메인 창의 파일 열기로 넘김, 대화상자 안의 편집 영역과
     *   모달 대화상자가 떠 있을 때는 받지 않음({@link FileDropHandler}, 앱 변경 375, docs/chromite/swing-frontend.md "데이터베이스 파일 열기")
     * - 2026-12-15 탭 너비·공백 탭·접기를 설정에서({@link SqlEditorSettings}, 고정 4·탭 문자·늘 켬 대신), 따옴표·괄호 닫기({@link SqlSymbolInserter}),
     *   접기가 꺼지면 접기 명령은 아무것도 하지 않음, 템플릿 변수의 테이블·열 이름 목록({@link SqlTemplateValues}) (작업 412, SWT 대조 B-S45·S31·S29,
     *   docs/chromite/swing-sql-editor-ergonomics.md "코드 편집 설정", docs/chromite/swing-sql-editor-plus.md "템플릿")
     * - 2026-12-16 템플릿 세션 안의 Shift+Tab은 앞 변수({@link #BACK_TAB_ACTION}, 밖에서는 그대로 내어쓰기), 캐럿이 변수나 끝 자리에 있을 때의 Esc는
     *   세션을 끝냄(이름·완성 목록이 떠 있으면 첫 Esc는 목록이 받음, 세션이 없거나 캐럿이 템플릿을 떠났으면 그대로)(작업 422, docs/chromite/swing-sql-editor-plus.md "템플릿")
     * - 2026-12-18 결과 표 머리글에서 끈 열 이름도 {@link ExplorerDropHandler}가 같은 길로 넣음(주석만, 앱 변경 330,
     *   docs/chromite/swing-grid-column-filters.md "열 이름을 편집기로 끌기")
     * - 2026-12-27 초점을 받은 적이 없는 편집 영역은 캐럿을 보이지 않음: 대화의 코드 블록 첫 글자 앞에서 캐럿이 깜박였다
     *   (작업 791, docs/chromite/ai-agent.md "초점 없는 편집 영역의 캐럿")
     * - 2026-12-29 접힌 줄을 기억하는 {@link FoldingTextArea}에서 만듦: 줄바꿈을 켠 긴 글에서 키 하나에 몇 초씩 걸렸다
     *   (작업 1276, docs/chromite/swing-sql-editor-ergonomics.md "긴 글의 접기")
     */
    static final class SqlTextArea extends FoldingTextArea {
        static {
            // Before the first text area: its fold manager looks up the parser of the syntax style when the style is set
            SqlFoldParser.install();
        }

        /**
         * Toggle Comment (Ctrl+/, Cmd+/ on macOS), also for Edit &gt; Advanced.
         */
        static final KeyStroke TOGGLE_COMMENT_KEY = UiKeys.command(KeyEvent.VK_SLASH);

        /**
         * Insert Template: the templates in a menu (Ctrl+Shift+X, ⇧⌘X on macOS). Free in the application's menus, the
         * editor's keys and RSyntaxTextArea's key map; the X of SSMS's Insert Snippet (Ctrl+K, Ctrl+X) without the chord
         * (app change #220, docs/chromite/shortcuts.md "주석 키와 템플릿 키").
         */
        static final KeyStroke INSERT_TEMPLATE_KEY = UiKeys.command(KeyEvent.VK_X, InputEvent.SHIFT_DOWN_MASK);

        /**
         * Key binding name of Shift+Tab: the previous template variable, else decrease indent (a line action of
         * {@link SqlColumnSelection}, as the text area's own decrease indent was).
         */
        static final String BACK_TAB_ACTION = "chromite.backTab"; //$NON-NLS-1$

        /**
         * One handler for all SQL text areas, as RSyntaxTextArea shares its own: a drag within the text tracks its source
         * in the handler.
         */
        private static final TransferHandler TRANSFER_HANDLER = new ExplorerDropHandler();

        // EDT only; read by the token maker while painting
        private SqlTokenClassifier.Words words = SqlTokenClassifier.Words.STANDARD;
        // EDT only: connection for the dialect of the editing commands
        @Nullable
        private DBPDataSourceContainer container;
        @Nullable
        private SqlTemplates.Session templateSession;
        // The query window's session for the names of template variables (any thread, opens none); null outside query windows
        @Nullable
        private Supplier<DBCExecutionContext> executionContext;
        // False in the Options page's template text, which holds the variables as written
        private boolean templatesEnabled = true;
        // Null only while the RSyntaxTextArea constructor runs
        private final SqlColumnSelection columnSelection;
        // The running statement's mark (EDT only): its first line's icon, its line count and color, null when nothing runs
        @Nullable
        private GutterIconInfo runningIcon;
        private int runningLineCount;
        @Nullable
        private Color runningColor;

        SqlTextArea() {
            // Keywords, functions and types of the connection's dialect, SSMS operator words (SqlTokenClassifier)
            ((RSyntaxDocument) getDocument()).setTokenMakerFactory(new SqlTokenClassifier.Factory(() -> words));
            setSyntaxEditingStyle(SyntaxConstants.SYNTAX_STYLE_SQL);
            // Other occurrences of the name at the caret (the theme's markOccurrencesHighlight color), in any letter case
            // (SqlTokenClassifier's occurrence marker)
            setMarkOccurrences(true);
            // Tab width, spaces for tabs and folding (Options > Editor > Code Editing); folding: statements, BEGIN/END and
            // CASE blocks, parentheses and block comments (SqlFoldParser, registered above)
            SqlEditorSettings.apply(this);
            // SSMS find keys (Edit menu, the same platform keys: Replace is Option+Cmd+F on macOS); bound here so they win over
            // the text area's own keys (Ctrl+H deletes backwards)
            bindKey(UiKeys.command(KeyEvent.VK_F), "chromite.find", //$NON-NLS-1$
                () -> FindReplaceDialog.open(this, false));
            bindKey(UiKeys.command(KeyEvent.VK_H), "chromite.replace", //$NON-NLS-1$
                () -> FindReplaceDialog.open(this, true));
            bindKey(KeyStroke.getKeyStroke(KeyEvent.VK_F3, 0), "chromite.findNext", //$NON-NLS-1$
                () -> FindReplaceDialog.findAgain(this, true));
            bindKey(KeyStroke.getKeyStroke(KeyEvent.VK_F3, InputEvent.SHIFT_DOWN_MASK), "chromite.findPrevious", //$NON-NLS-1$
                () -> FindReplaceDialog.findAgain(this, false));
            // Editing commands (Edit > Advanced shows the same keys). One key stroke each, no two-key chords (app change #220):
            // Ctrl+/ replaces the text area's own line comment toggle (column 0, blank lines, the tokenizer's "--")
            bindKey(TOGGLE_COMMENT_KEY, "chromite.toggleComment", //$NON-NLS-1$
                () -> runCommand(Command.TOGGLE_COMMENT));
            bindKey(INSERT_TEMPLATE_KEY, "chromite.insertTemplate", //$NON-NLS-1$
                () -> runCommand(Command.INSERT_TEMPLATE));
            // Ctrl+K does nothing: it was the first key of the chords, and the text area's own key (select the next occurrence)
            // would make an old Ctrl+K, Ctrl+X or Ctrl+K, Ctrl+D cut or delete at that other place
            getInputMap(JComponent.WHEN_FOCUSED).put(UiKeys.command(KeyEvent.VK_K), "none"); //$NON-NLS-1$
            bindKey(UiKeys.command(KeyEvent.VK_F, InputEvent.SHIFT_DOWN_MASK), "chromite.format", //$NON-NLS-1$
                () -> runCommand(Command.FORMAT));
            bindKey(UiKeys.command(KeyEvent.VK_U, InputEvent.SHIFT_DOWN_MASK), "chromite.upperCase", //$NON-NLS-1$
                () -> runCommand(Command.UPPER_CASE));
            bindKey(UiKeys.command(KeyEvent.VK_L, InputEvent.SHIFT_DOWN_MASK), "chromite.lowerCase", //$NON-NLS-1$
                () -> runCommand(Command.LOWER_CASE));
            // The keys of the SWT editor
            bindKey(UiKeys.command(KeyEvent.VK_SLASH, InputEvent.SHIFT_DOWN_MASK), "chromite.blockComment", //$NON-NLS-1$
                () -> runCommand(Command.TOGGLE_BLOCK_COMMENT));
            bindKey(UiKeys.command(KeyEvent.VK_W, InputEvent.ALT_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK),
                "chromite.wordWrap", () -> runCommand(Command.WORD_WRAP)); //$NON-NLS-1$
            // Tab: next template variable, a template name before the caret, else the text area's own Tab (indent)
            bindKey(KeyStroke.getKeyStroke(KeyEvent.VK_TAB, 0), "chromite.tab", this::tab); //$NON-NLS-1$
            // Shift+Tab: previous template variable, else the text area's own Shift+Tab (decrease indent)
            bindKey(KeyStroke.getKeyStroke(KeyEvent.VK_TAB, InputEvent.SHIFT_DOWN_MASK), BACK_TAB_ACTION, this::backTab);
            // Esc ends a template session (SWT linked mode) while the caret is on one of its places. A shown name or completion
            // list takes the first Esc (its key listener consumes it before the bindings); without a session, or with the caret
            // moved away from the template, the action is disabled, so the key goes on to the bindings of the parents
            getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "chromite.endTemplate"); //$NON-NLS-1$
            getActionMap().put("chromite.endTemplate", new AbstractAction() { //$NON-NLS-1$
                @Override
                public boolean isEnabled() {
                    return templateSession != null && templateSession.isAtPosition();
                }

                @Override
                public void actionPerformed(ActionEvent e) {
                    if (templateSession != null) {
                        templateSession.finish();
                        templateSession = null;
                    }
                }
            });
            // Ctrl+Enter (Cmd+Enter on macOS, like the text area's own key) is Query > Execute Current Statement (main window);
            // the text area's own word completion would take it
            getInputMap(JComponent.WHEN_FOCUSED).put(UiKeys.command(KeyEvent.VK_ENTER), "none"); //$NON-NLS-1$
            // Alt+drag, Shift+Alt+arrows (macOS: Option+drag, Shift+Option+Command+arrows)
            columnSelection = new SqlColumnSelection(this);
            // Closing quotes and brackets by the Code Editing settings (over the text area's own quote and bracket keys)
            SqlSymbolInserter.install(this, columnSelection::isActive);
            // After the RSyntaxTextArea constructor: its UI installs RSyntaxTextArea's own handler (again on updateUI)
            setTransferHandler(TRANSFER_HANDLER);
            // Token widths measured again when the window moves to a screen of another scale
            TextAreaScale.follow(this);
            // RTextArea's constructor turns its caret on. Only the loss of the focus turns it off again, so an area that never
            // had the focus would show a blinking caret, and the blink timer would keep the area in memory
            getCaret().setVisible(false);
        }

        /**
         * Whether a column selection with a width is shown (Edit &gt; Copy and Cut).
         */
        boolean hasColumnSelection() {
            return columnSelection.hasSelectedText();
        }

        /**
         * Tab is a plain Tab and Insert Template does nothing: the text is a template itself (Options &gt; Templates).
         */
        void disableTemplates() {
            templatesEnabled = false;
        }

        @Override
        protected Document createDefaultModel() {
            return new SqlDocument();
        }

        /**
         * The document's text with its line breaks as they are executed and saved ({@link SqlDocument#getSentText}).
         */
        @NotNull
        SqlSentText getSentText(@NotNull String text) {
            return ((SqlDocument) getDocument()).getSentText(text);
        }

        /**
         * Remembers the line breaks of the text just set ({@link SqlDocument#setLineEnds}).
         *
         * @param lineSeparator of new lines; null for a query never saved, which executes them as {@code \n}
         */
        private void setLineEnds(@NotNull String text, @Nullable String lineSeparator) {
            ((SqlDocument) getDocument()).setLineEnds(text, lineSeparator == null ? "\n" : lineSeparator); //$NON-NLS-1$
        }

        private void setLineSeparator(@NotNull String lineSeparator) {
            ((SqlDocument) getDocument()).setLineSeparator(lineSeparator);
        }

        /**
         * What Execute runs for the column selection, null when none with a width is shown.
         */
        @Nullable
        SqlColumnSelection.RunText getColumnRunText() {
            return columnSelection.getRunText();
        }

        /**
         * The running statement's mark (EDT), or none: the caret line inside it takes the mark's color.
         *
         * @param icon      the mark's icon on its first line
         * @param lineCount the mark's lines
         */
        void setRunningLines(@Nullable GutterIconInfo icon, int lineCount, @Nullable Color color) {
            runningIcon = icon;
            runningLineCount = lineCount;
            runningColor = color;
        }

        /**
         * The current-line color, or the running statement's color on a line of the running statement: RSyntaxTextArea
         * paints the current line over the line highlights, so the caret line (often the statement's first line, where F5
         * or Ctrl+Enter was pressed) hid the running mark (app change #99).
         */
        @Override
        public Color getCurrentLineHighlightColor() {
            GutterIconInfo icon = runningIcon;
            Color color = runningColor;
            if (icon != null && color != null) {
                try {
                    int first = getLineOfOffset(icon.getMarkedOffset());
                    int caretLine = getCaretLineNumber();
                    if (caretLine >= first && caretLine < first + runningLineCount) {
                        return color;
                    }
                } catch (BadLocationException e) {
                    // The mark's line is gone: the plain current-line color
                }
            }
            return super.getCurrentLineHighlightColor();
        }

        @Override
        protected void processMouseEvent(MouseEvent e) {
            if (columnSelection == null || !columnSelection.processMouseEvent(e)) {
                super.processMouseEvent(e);
            }
        }

        @Override
        protected void processMouseMotionEvent(MouseEvent e) {
            if (columnSelection == null || !columnSelection.processMouseEvent(e)) {
                super.processMouseMotionEvent(e);
            }
        }

        @Override
        protected void processInputMethodEvent(InputMethodEvent e) {
            if (columnSelection == null) {
                super.processInputMethodEvent(e);
            } else {
                columnSelection.processInputMethodEvent(() -> super.processInputMethodEvent(e));
            }
        }

        @Override
        public void replaceSelection(String content) {
            if (columnSelection == null || !columnSelection.replaceSelection(content)) {
                super.replaceSelection(content);
            }
        }

        @Override
        public void copy() {
            if (!columnSelection.copy(false)) {
                super.copy();
            }
        }

        @Override
        public void cut() {
            if (!columnSelection.copy(true)) {
                super.cut();
            }
        }

        @Override
        protected void configurePopupMenu(JPopupMenu popupMenu) {
            super.configurePopupMenu(popupMenu);
            if (columnSelection.hasSelectedText()) {
                // The text area enables Copy and Cut by its own (empty) selection
                copyAction.setEnabled(true);
                cutAction.setEnabled(isEditable());
            }
            ContextMenus.tidyTextArea(this, popupMenu);
        }

        /**
         * Commands of the query editor (Edit &gt; Advanced and the editor keys).
         */
        enum Command {
            FORMAT, UPPER_CASE, LOWER_CASE, COMMENT, UNCOMMENT, TOGGLE_COMMENT, TOGGLE_BLOCK_COMMENT, INDENT, OUTDENT, INSERT_TEMPLATE,
            TRIM, TRIM_LEADING, TRIM_TRAILING, MORPH_LIST,
            // Commands that do not change the text: also for read-only text areas
            WORD_WRAP(false), SEARCH_WEB(false),
            COLLAPSE_FOLD(false), EXPAND_FOLD(false), COLLAPSE_ALL_FOLDS(false), EXPAND_ALL_FOLDS(false), COLLAPSE_COMMENT_FOLDS(false);

            private final boolean edits;

            Command() {
                this(true);
            }

            Command(boolean edits) {
                this.edits = edits;
            }

            /**
             * Whether the command changes the text (not available in read-only text areas).
             */
            boolean isEdit() {
                return edits;
            }

            /**
             * Whether the command collapses or expands folds (does nothing while folding is off).
             */
            boolean isFolding() {
                return this == COLLAPSE_FOLD || this == EXPAND_FOLD || this == COLLAPSE_ALL_FOLDS || this == EXPAND_ALL_FOLDS
                    || this == COLLAPSE_COMMENT_FOLDS;
            }
        }

        /**
         * Runs a command on this text area; read-only text areas (DDL tabs) ignore the commands that change the text.
         */
        void runCommand(@NotNull Command command) {
            if (command.isEdit() && !isEditable()) {
                return;
            }
            if (command.isFolding() && !isCodeFoldingEnabled()) {
                // Folding is off (Options > Editor > Code Editing): the fold commands do nothing
                return;
            }
            if (columnSelection.runCommand(command)) {
                return;
            }
            switch (command) {
                case FORMAT -> SqlEditCommands.format(this, container);
                case UPPER_CASE -> SqlEditCommands.changeCase(this, true);
                case LOWER_CASE -> SqlEditCommands.changeCase(this, false);
                case COMMENT -> SqlEditCommands.comment(this, container);
                case UNCOMMENT -> SqlEditCommands.uncomment(this, container);
                case TOGGLE_COMMENT -> SqlEditCommands.toggleComment(this, container);
                case TOGGLE_BLOCK_COMMENT -> SqlTextTools.toggleBlockComment(this, container);
                case INDENT -> SqlEditCommands.indent(this);
                case OUTDENT -> SqlEditCommands.outdent(this);
                case INSERT_TEMPLATE -> showTemplateMenu();
                case TRIM -> SqlTextTools.trim(this, SqlTextTools.Trim.BOTH);
                case TRIM_LEADING -> SqlTextTools.trim(this, SqlTextTools.Trim.LEADING);
                case TRIM_TRAILING -> SqlTextTools.trim(this, SqlTextTools.Trim.TRAILING);
                case MORPH_LIST -> SqlTextTools.morphDelimitedList(this);
                case WORD_WRAP -> setLineWrap(!getLineWrap());
                case SEARCH_WEB -> SqlTextTools.searchWeb(this);
                case COLLAPSE_FOLD -> runTextAction(RSyntaxTextAreaEditorKit.rstaCollapseFoldAction);
                case EXPAND_FOLD -> runTextAction(RSyntaxTextAreaEditorKit.rstaExpandFoldAction);
                case COLLAPSE_ALL_FOLDS -> runTextAction(RSyntaxTextAreaEditorKit.rstaCollapseAllFoldsAction);
                case EXPAND_ALL_FOLDS -> runTextAction(RSyntaxTextAreaEditorKit.rstaExpandAllFoldsAction);
                case COLLAPSE_COMMENT_FOLDS -> runTextAction(RSyntaxTextAreaEditorKit.rstaCollapseAllCommentFoldsAction);
            }
        }

        /**
         * Edit &gt; Advanced &gt; Copy as Source Code: the selection (or the statement at the caret) for a programming language.
         */
        void copyAsSourceCode(@NotNull SqlTextTools.SourceFormat format) {
            SqlTextTools.copyAsSourceCode(this, format, container);
        }

        /**
         * Edit &gt; Advanced &gt; Copy as Source Code &gt; Options: the format and its options with a preview, then Copy.
         */
        void showCopyAsSourceDialog() {
            SqlTextTools.showCopyAsSourceDialog(this, container);
        }

        private void runTextAction(@NotNull String actionKey) {
            Action action = getActionMap().get(actionKey);
            if (action != null) {
                action.actionPerformed(new ActionEvent(this, ActionEvent.ACTION_PERFORMED, actionKey));
            }
        }

        private void tab() {
            Action defaultTab = getActionMap().get(DefaultEditorKit.insertTabAction);
            // A column selection takes the tab on every line (replaceSelection)
            if (isEditable() && !columnSelection.isActive()) {
                SqlTemplates.Session session = templateSession;
                SqlTemplates.TabResult result = session == null ? SqlTemplates.TabResult.OUTSIDE : session.tab();
                if (result == SqlTemplates.TabResult.MOVED) {
                    showTemplateValues();
                    return;
                }
                templateSession = null;
                // At the end of the inserted template the name before the caret is the template's own text: a plain Tab
                SqlTemplates.Template template = result == SqlTemplates.TabResult.OUTSIDE && templatesEnabled
                    ? SqlTemplates.findAtCaret(this) : null;
                if (template != null) {
                    templateSession = SqlTemplates.expand(this, template);
                    showTemplateValues();
                    return;
                }
            }
            if (defaultTab != null) {
                defaultTab.actionPerformed(new ActionEvent(this, ActionEvent.ACTION_PERFORMED, DefaultEditorKit.insertTabAction));
            }
        }

        private void backTab() {
            SqlTemplates.Session session = templateSession;
            if (session != null && isEditable() && !columnSelection.isActive()) {
                if (session.backTab() == SqlTemplates.TabResult.MOVED) {
                    // Into a table or column variable: its names as after Tab (scgb: the chosen table's columns)
                    showTemplateValues();
                    return;
                }
                templateSession = null;
            }
            Action outdent = getActionMap().get(RSyntaxTextAreaEditorKit.rstaDecreaseIndentAction);
            if (outdent != null) {
                outdent.actionPerformed(new ActionEvent(this, ActionEvent.ACTION_PERFORMED, RSyntaxTextAreaEditorKit.rstaDecreaseIndentAction));
            }
        }

        /**
         * Insert Template ({@link #INSERT_TEMPLATE_KEY}): the templates in a menu at the caret; the chosen one replaces the selection (inserted at the caret
         * when there is none).
         */
        private void showTemplateMenu() {
            if (!templatesEnabled) {
                UIManager.getLookAndFeel().provideErrorFeedback(this);
                return;
            }
            JPopupMenu menu = new JPopupMenu();
            for (SqlTemplates.Template template : SqlTemplates.getTemplates()) {
                if (!template.enabled()) {
                    continue;
                }
                JMenuItem item = new JMenuItem(template.name() + "  -  " + template.description()); //$NON-NLS-1$
                item.addActionListener(e -> {
                    if (templateSession != null) {
                        // Its variables would take the inserted template as their text
                        templateSession.finish();
                    }
                    templateSession = SqlTemplates.expand(this, template, getSelectionStart(), getSelectionEnd());
                    requestFocusInWindow();
                    showTemplateValues();
                });
                menu.add(item);
            }
            try {
                Rectangle caret = modelToView2D(getCaretPosition()).getBounds();
                menu.show(this, caret.x, caret.y + caret.height);
            } catch (BadLocationException e) {
                menu.show(this, 0, 0);
            }
        }

        /**
         * The names of the connection for the template variable Tab went to (a table or column variable), when the text
         * area is a query window's and its connection is connected.
         */
        private void showTemplateValues() {
            SqlTemplates.Session session = templateSession;
            Supplier<DBCExecutionContext> contextSupplier = executionContext;
            if (session != null && contextSupplier != null) {
                SqlTemplateValues.show(this, session, container, contextSupplier.get());
            }
        }

        /**
         * The query window's session for the values of template variables (see {@link SqlTemplateValues}).
         */
        void setExecutionContextSupplier(@NotNull Supplier<DBCExecutionContext> supplier) {
            executionContext = supplier;
        }

        private void bindKey(@NotNull KeyStroke keyStroke, @NotNull String actionKey, @NotNull Runnable task) {
            getInputMap(JComponent.WHEN_FOCUSED).put(keyStroke, actionKey);
            getActionMap().put(actionKey, new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    task.run();
                }
            });
        }

        /**
         * Highlights the words of the connection's SQL dialect (standard SQL without a connection) and repaints the text;
         * the editing commands (format, comment) use the same dialect.
         */
        void setDataSourceContainer(@Nullable DBPDataSourceContainer container) {
            this.container = container;
            SqlTokenClassifier.Words newWords = SqlTokenClassifier.Words.of(container);
            if (newWords != words) {
                words = newWords;
                // Creates a new token maker (same factory) and re-lexes the whole document
                ((RSyntaxDocument) getDocument()).setSyntaxStyle(getSyntaxEditingStyle());
            }
        }

        @Override
        public void updateUI() {
            super.updateUI();
            // The text area's UI has installed RSyntaxTextArea's own handler again
            setTransferHandler(TRANSFER_HANDLER);
            if (getParent() != null) {
                // Look and feel switch: the tree update resets UI defaults first, then the theme colors are applied again
                SwingUtilities.invokeLater(this::applyTheme);
            }
        }

        /**
         * RSyntaxTextArea's text transfer, unchanged for every other transfer. Names dragged from Object Explorer or out of
         * a result grid header ({@link ExplorerObjectCommands#DRAG_FLAVOR}) go in at the drop position like a paste: one undo step of their own,
         * and the text area takes the focus. A query window's own text area gets the names for its connection and current
         * database (a name loses its database when the window is in it); other SQL text areas (dialogs) get the full names.
         * A read-only text area takes no text drop (the handler's own check). Files dropped on a text area of the main window or
         * of a query window's own window open as on the main window ({@link FileDropHandler}): a script in its own window, a
         * database file as its connection. A text area in a dialog, or any text area while a modal dialog is showing, takes no
         * file drop at all (not as text either): what opens would be behind the dialog.
         */
        private static final class ExplorerDropHandler extends RTATextTransferHandler {
            @Override
            public boolean canImport(TransferSupport support) {
                if (FileDropHandler.isFileDrop(support)) {
                    return FileDropHandler.acceptsFiles(support);
                }
                return super.canImport(support);
            }

            @Override
            public boolean importData(TransferSupport support) {
                if (FileDropHandler.isFileDrop(support)) {
                    return FileDropHandler.importFiles(support);
                }
                DataFlavor flavor = ExplorerObjectCommands.DRAG_FLAVOR;
                if (!support.isDrop() || flavor == null || !support.isDataFlavorSupported(flavor)
                    || !(support.getComponent() instanceof SqlTextArea textArea) || !canImport(support)) {
                    return super.importData(support);
                }
                ExplorerObjectCommands.DragNames names;
                try {
                    names = (ExplorerObjectCommands.DragNames) support.getTransferable().getTransferData(flavor);
                } catch (UnsupportedFlavorException | IOException e) {
                    return super.importData(support);
                }
                // The window's connection and current database as its picker shows them (in memory, no database call)
                SqlEditorPanel editor = (SqlEditorPanel) SwingUtilities.getAncestorOfClass(SqlEditorPanel.class, textArea);
                boolean queryWindow = editor != null && editor.textArea == textArea;
                DefaultObjectNames defaults = queryWindow ? editor.getDefaultObjectNames() : null;
                String text = names.getText(queryWindow ? editor.getDataSourceContainer() : null, defaults == null ? null : defaults.catalog());
                InputContext inputContext = textArea.getInputContext();
                if (inputContext != null) {
                    inputContext.endComposition();
                }
                // The drop location has moved the caret to the drop position; the text goes in there
                textArea.beginAtomicEdit();
                try {
                    textArea.replaceSelection(text);
                } finally {
                    textArea.endAtomicEdit();
                }
                textArea.requestFocusInWindow();
                return true;
            }
        }

        /**
         * Applies the saved editor colors of the current theme and the saved editor font.
         */
        void applyTheme() {
            ChromiteTheme theme = ChromiteTheme.getCurrent();
            Font font = EditorFont.get();
            applyTheme(EditorColors.createTheme(theme, EditorColors.getSaved(theme), font), font);
        }

        /**
         * Applies colors and font that are not saved (Options preview).
         */
        void applyTheme(@NotNull Theme theme, @NotNull Font font) {
            // The theme files name no font: the theme's base font is the editor font (a composite font, so Hangul is not
            // shown as boxes), and its bold and italic styles are derived from it
            theme.apply(this);
            setFont(font);
            Gutter gutter = RSyntaxUtilities.getGutter(this);
            if (gutter != null) {
                gutter.setLineNumberFont(font);
            }
        }

        /**
         * Applies the saved colors and font to every SQL text area of every window (editors, DDL tabs).
         */
        static void applyThemeToAll() {
            for (Window window : Window.getWindows()) {
                applyThemeToAll(window);
            }
        }

        private static void applyThemeToAll(@NotNull Container container) {
            for (Component child : container.getComponents()) {
                if (child instanceof SqlTextArea textArea) {
                    textArea.applyTheme();
                } else if (child instanceof Container childContainer) {
                    applyThemeToAll(childContainer);
                }
            }
        }
    }
}
