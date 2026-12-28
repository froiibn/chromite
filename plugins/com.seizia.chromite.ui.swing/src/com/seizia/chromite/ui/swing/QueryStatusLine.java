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

import com.formdev.flatlaf.util.UIScale;
import com.seizia.chromite.model.exec.DBCServerTransaction;
import com.seizia.chromite.model.qm.QMTransactionState;
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPDataSourceInfo;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.border.AbstractBorder;
import javax.swing.border.Border;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 쿼리 창 상태 칸(SSMS 쿼리 창 맨 아래 줄의 내용): 상태 아이콘과 문구 │ 서버 │ 사용자 │ DB/스키마 │ 커밋 방식 │ 열린 트랜잭션 │ 경과 시간 │ 행 수 │
 * 커서 위치(Ln, Col). 메인 창 상태 표시줄에 놓인다.
 *
 * 설계:
 * <ul>
 *     <li>내용은 SSMS 상태 줄(상태, 서버(버전), 사용자, DB, 시간, 행)이고 모양은 DataGrip 상태 표시줄 값(design-spec "9. 쿼리 상태 줄과 주 상태 표시줄"):
 *     높이는 메인 창 상태 표시줄(size.statusBar, 밀도 B 26, {@link UiSizes}), 글자 text.primary, 칸 사이 1px 구분선. 바탕은 그리지 않는다(투명):
 *     상태 표시줄이 연결 색이나 캔버스를 칠한다. 상태 아이콘 16은 아이콘 팩의 메시지 아이콘이고,
 *     실행 전에는 연결 아이콘(연결되어 있으면 초록 상태 점)이라 연결 상태를 보인다.</li>
 *     <li>서버는 호스트[:포트], 호스트가 없는 파일 DB는 파일 이름이다. 전체 경로·URL과 DB 제품 버전은 도구 설명에 둔다(SSMS의 "서버 (버전)"을 줄이지 않고 보이면 칸이 길어진다).
 *     빈 칸(사용자가 없는 SQLite, 기본 DB/스키마를 모르는 연결)은 숨긴다.</li>
 *     <li>커밋 방식(2026-11-07 사용자 요청): 쿼리 창 실행 문맥의 자동 커밋/수동 커밋. 실행 문맥은 창마다(연결마다) 다르므로 연결의 서버·사용자·DB가 있는
 *     이 칸들에 둔다(활성 쿼리 창의 것이 메인 창 상태 표시줄에 보인다). 값은 쿼리 창이 작업 스레드에서 읽어 넣고({@code SqlEditorPanel#refreshTransactionMode}),
 *     연결되어 있지 않으면 칸을 숨긴다(빨간 점을 보이지 않는다). 글자 앞의 점은 자동 커밋이면 초록(status.success), 수동 커밋이면 빨강(status.error)이고
 *     글자도 함께 보여 색만으로 구별하지 않는다(사용자 요청). 보이는 값은 열린 세션의 실제 상태이고, 연결 설정에 저장한 값과 다르면(다음 연결부터 적용)
 *     도구 설명에 적는다. 수동 커밋의 도구 설명은 COMMIT이 필요하다고 알린다.
 *     칸을 누르면 설정 화면(연결 편집의 Auto-commit)으로 안내만 한다: 사용자 결정(2026-11-07)으로 상태 줄에서는 커밋 방식을 바꾸지 않는다.
 *     도구 설명의 세션 줄({@link #setSessions})은 창이 자기 세션을 쓰는지(쿼리 창마다 별도 연결)와 그 연결에 열린 세션 수다. 커밋 방식이 세션의 것이라 같은 칸에 둔다.</li>
 *     <li>열린 트랜잭션(2026-11-07 사용자 요청, 잠금 사고 방지): 커밋 방식 바로 뒤에 DB가 그 세션의 트랜잭션이 무언가를 쥐었다고 답했거나
 *     사용자가 명시적으로 시작한 동안만 보인다(2026-11-08 사용자 원칙 "실제로 쥐고 있을 때만", 자동 커밋 모드 포함). DB에 확인할 수 없으면
 *     "확인할 수 없음" 문구로 따로 보인다. 점은 커밋 방식 점과 같은 크기의 status.warning(주의, 오류 아님)이고 글자는 트랜잭션 시작부터의 경과 시간(1초마다 쿼리 창이 갱신)과
 *     문장 수다. 도구 설명은 DB가 알려 준 쥔 것(변경, 잠금, 스냅숏, 명시적 시작, 오류로 중단됨), 시작 시각, 문장 수와 그중 데이터를 바꾼 문장 수,
 *     마지막 문장 시각이다. 칸을 누르면 Commit / Roll back 메뉴를
 *     보이고, 고르면 메뉴를 연 때의 트랜잭션을 쿼리 창이 끝낸다({@link OpenTransactionActions}). 사용자가 직접 고르는 동작이라 허용된다.
 *     같은 메뉴의 Transaction Log는 그 트랜잭션의 문장 목록을 연다(SWT 트랜잭션 모니터를 누르면 로그가 열리던 것과 같은 자리).
 *     조회만 한 트랜잭션({@link QMTransactionState#isReadOnly()}, 2026-11-09 앱 변경 #31)이면 메뉴는 "트랜잭션 끝내기(잠금 해제)" 하나와
 *     Transaction Log다. 커밋과 롤백은 이때 같은 일이고, 버리는 변경이 없다는 것을 문구로 분명히 하려고 둘 대신 하나를 보인다.
 *     연결 유형 설정으로 Chromite가 문장 뒤에 스스로 끝냈으면 칸은 잠시({@link #READ_ONLY_ENDED_NOTE_MILLIS}) 그렇게 알린다.</li>
 *     <li>커서 위치는 SSMS 창 아래 상태 표시줄의 Ln/Col이다(한 줄로 합쳐 쿼리 창 상태 줄 끝에 둔다).</li>
 *     <li>폭이 모자라면 서버 칸이 먼저 줄어든다({@link LineLayout}): 서버 칸은 도구 설명에 전체 위치와 버전이 있지만 상태 문구(오류, 취소)는
 *     다른 곳에 없다. 서버 칸은 최소 폭(64)까지 줄임표로 줄고, 그래도 모자라면 빠진다(연결은 도구 막대와 탭 제목에 있다). 그 뒤에야 상태 문구가 잘린다.</li>
 *     <li>바탕은 연결 색({@link ConnectionColors}: 연결에 정한 색, 없으면 연결 종류의 색)이고 메인 창 상태 표시줄 전체를 그 색으로 칠한다(2026-11-08 사용자 결정).
 *     이 줄은 색을 정해 {@link #BAND_PROPERTY}로 알리기만 하고 칠하는 것은 상태 표시줄이다. 색이 없는 연결(기본 Development)은 캔버스 그대로다.
 *     연결 설정이 바뀌면 편집기가 {@link #setConnection}을 다시 불러 색도 바뀐다.
 *     테마 글자 색이 띠와 4.5:1이 안 되면(다크 테마의 밝은 연결 지정 색 등) 줄의 모든 글자를 대비 색({@link ConnectionColors#getTextColor})으로 그린다
 *     (상태 표시줄의 업데이트 진행 글자도 같은 색, {@link #getBandForeground}).
 *     라벨에 색을 설정하지 않고 그릴 때 읽는 색을 바꾼다({@link BandLabel#getForeground}). 테마를 바꿀 때 부모의 {@code updateUI}가 자식보다 먼저 불려
 *     설정한 색이 자식의 테마 색으로 덮이기 때문이다.</li>
 *     <li>모든 칸의 글자는 상태 문구와 같은 text.primary다(2026-11-12 앱 변경 #55). 전에는 칸을 text.secondary로 그렸는데, 다크 테마의 캔버스에서
 *     3.2:1이라 어두운 모니터·원격 화면에서 잘 보이지 않았고, 띠 대비 확인은 text.primary로 하면서 칸은 더 흐린 색으로 그려 연결 색 띠 위에서는
 *     확인을 통과한 칸도 읽기 어려울 수 있었다. 칸은 구분선으로 나뉘므로 색으로 위계를 두지 않는다.</li>
 *     <li>줄은 편집기마다 하나이고 메인 창이 활성 쿼리 창의 줄을 메인 창 상태 표시줄에 끼운다({@link MainFrame}, 2026-11-08 사용자 요청
 *     "결과 표 아래 상태표시줄에 나타나는 항목들을 화면전체 상태표시줄로 옮긴다"). 쿼리 창이 아니면(빈 문서 영역, DDL 탭, 도구 문서) 상태 표시줄은 작업 공간 연결 수다.
 *     우측 표시로 문서 영역이 나뉜 동안에는 왼쪽 아래 상태 표시줄에 끼운다(오른쪽 칸은 자기 줄이 그 아래에, 앱 변경 #203).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-06 P1: 최초 작성. C단계 편집기 상태 줄(상태, 시간, 행)에 서버·사용자·DB와 상태 아이콘을 더하고 결과 아래로 옮김
 *   (docs/chromite/swing-frontend.md "P1 디자인 적용")
 * - 2026-11-06 커서 위치(Ln, Col) 칸 (docs/chromite/swing-sql-editor-plus.md)
 * - 2026-11-06 고급 연결 설정: 바탕을 연결 색으로 칠함 (docs/chromite/swing-conn-advanced.md)
 * - 2026-11-06 띠 위 글자가 읽히지 않으면 대비 색 (docs/chromite/swing-registered-servers.md "연결 색 알약")
 * - 2026-11-06 화면 문구를 EditorMessages로 옮김(OS 언어를 따름)
 * - 2026-11-07 밀도 B: 치수를 테마의 Chromite.size.* 키({@link UiSizes})에서 읽음 (docs/chromite/design-spec.md "치수 토큰")
 * - 2026-11-07 커밋 방식 칸(자동 커밋/수동 커밋, 사용자 요청) (docs/chromite/swing-frontend.md "자동 커밋 상태")
 * - 2026-11-07 열린 트랜잭션 칸(경과 시간, 문장 수, 누르면 커밋/롤백, 사용자 요청) (docs/chromite/idle-transactions.md)
 * - 2026-11-07 열린 트랜잭션 메뉴에 Transaction Log (docs/chromite/transactions.md)
 * - 2026-11-07 커밋 방식 도구 설명에 세션 줄(창의 세션, 연결에 열린 세션 수) (docs/chromite/transactions.md "쿼리 창마다 별도 연결")
 * - 2026-11-08 폭이 모자라면 상태 문구 대신 서버 칸이 먼저 줄거나 빠짐(BorderLayout·FlowLayout 대신 {@link LineLayout}): 1280 창의 기본 배치에서
 *   상태 문구가 "…"로 잘렸다 (docs/chromite/swing-followup-fixes.md "작은 화면 수정")
 * - 2026-11-08 촘촘한 모드: 칸 테두리가 줄 높이와 글자 줄을 그때마다 읽음(실행 중 밀도 전환) (docs/chromite/design-spec.md "적용 현황 — 촘촘한 모드")
 * - 2026-11-08 열린 트랜잭션 칸: "확인할 수 없음" 문구와 도구 설명의 쥔 것 줄 (docs/chromite/idle-transactions.md "트랜잭션 상태")
 * - 2026-11-08 메인 창 상태 표시줄로 옮김(앱 변경 #2): 바탕과 위 1px 선을 그리지 않고 연결 색을 상태 표시줄에 알림({@link #BAND_PROPERTY}),
 *   높이는 size.statusBar(size.statusLine.query 삭제) (docs/chromite/swing-frontend.md "상태 표시줄의 쿼리 창 칸")
 * - 2026-11-09 조회만 한 트랜잭션: 메뉴의 트랜잭션 끝내기(잠금 해제), 자동으로 끝냈다는 짧은 알림, 칸이 두 종류를 구별함(사용자
 *   "활성 트랜잭션과 lock은 구분하는게 좋지 않나?": 조회 트랜잭션은 보조 색 점과 "조회 트랜잭션 … · 잠금 유지", 변경이 있으면
 *   "열린 트랜잭션 … (변경 있음)") (docs/chromite/idle-transactions.md "조회만 한 트랜잭션 끝내기")
 * - 2026-11-11 실행 중 상태 아이콘을 재생 아이콘에서 회전 도넛 스피너({@link SpinnerIcon})로(앱 변경 #44: 실행 중인지 분명하지 않았다).
 *   글자("실행 중 2/3 · 00:00:12")는 쿼리 창이 넣는다 (docs/chromite/swing-sql-editor-session-ui.md "실행 중 표시")
 * - 2026-11-12 칸 글자를 text.secondary에서 text.primary로(앱 변경 #55: 다크 테마에서 오른쪽 아래 칸이 잘 보이지 않음). {@code BandLabel}의
 *   보조 색 플래그 삭제 (docs/chromite/design-spec.md "적용 현황 — 글자 선명도와 대비")
 * - 2026-11-12 서버 설명의 제품은 이름과 버전 한 줄({@link #describeProduct}): 제품 버전 글에 SQL Server·PostgreSQL은 서버 배너 전체가,
 *   Oracle은 드라이버의 두 줄이 들어 있어 서버 표시·문서 탭·서버 칸의 도구 설명이 여러 줄이 되었다(앱 변경 #71 d)
 * - 2026-11-16 연결이 가리키는 서버 글({@link #describeAddress})을 한 곳에 두고 탐색기·등록된 서버·내보내기 목록·작업 대화상자도 씀.
 *   글은 모델 공급자의 {@code getConnectionAddress}(Properties·에이전트와 같은 출처): Oracle TNS 연결은 저장된 호스트 대신 네트워크 별칭
 *   (앱 변경 #135, docs/chromite/swing-conn-advanced.md "Oracle TNS 연결")
 * - 2026-12-01 주석만: 우측 표시 동안 줄이 왼쪽 아래 상태 표시줄에 있음(앱 변경 #203, docs/chromite/swing-frontend.md "쿼리 창을 오른쪽에 나란히")
 * - 2026-12-05 {@link #isShowingState}: 알림을 지우기 전에 그 사이 다른 글이 대신했는지 봄(Ctrl+클릭의 "찾지 못했습니다", 앱 변경 257,
 *   docs/chromite/swing-sql-editor-ergonomics.md)
 * - 2026-12-27 열린 트랜잭션 칸의 도구 설명이 열린 커서도 보임 (작업 769, docs/chromite/idle-transactions.md)
 * - 2026-12-29 앱의 HTML 글을 {@link UiHtml#own}으로 표시: 표시하지 않은 글은 {@code <html>}로 시작해도 글자 그대로 보임 (작업 1157, docs/chromite/outside-text.md)
 */
final class QueryStatusLine extends JPanel {

    /**
     * Query state of the window; it picks the icon.
     */
    enum State {
        READY, EXECUTING, SUCCESS, ERROR, CANCELED
    }

    /**
     * The menu of the open transaction segment: Commit / Roll back of the shown transaction (End transaction for one that
     * only read), Transaction Log.
     */
    interface OpenTransactionActions {
        /**
         * @param transaction the transaction shown when the menu opened
         */
        void end(@NotNull QMTransactionState transaction, boolean commit);

        /**
         * Ends the shown read-only transaction ({@link QMTransactionState#isReadOnly()}) after asking the database again.
         *
         * @param transaction the transaction shown when the menu opened
         */
        void endReadOnly(@NotNull QMTransactionState transaction);

        /**
         * Opens the transaction log of the window's execution context.
         */
        void showLog();
    }

    /**
     * Property fired when the connection color or the text color on it may have changed ({@link #getBandColor()},
     * {@link #getBandForeground()}).
     */
    static final String BAND_PROPERTY = "chromite.band"; //$NON-NLS-1$
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss"); //$NON-NLS-1$
    // A version number in the product version text (describeProduct)
    private static final Pattern VERSION_NUMBER = Pattern.compile("\\d+(\\.\\d+)+"); //$NON-NLS-1$
    /**
     * Narrowest elided server segment: its padding and a few characters with the ellipsis. Below it the segment is left
     * out.
     */
    private static final int SERVER_MIN_WIDTH = 64;
    /**
     * How long the open transaction segment says that a read-only transaction was ended automatically.
     */
    static final long READ_ONLY_ENDED_NOTE_MILLIS = 15_000;

    private final JLabel stateLabel = new BandLabel();
    private final JLabel serverLabel = createSegment();
    private final JLabel userLabel = createSegment();
    private final JLabel databaseLabel = createSegment();
    private final JLabel transactionLabel = createSegment();
    private final JLabel openTransactionLabel = createSegment();
    private final JLabel elapsedLabel = createSegment();
    private final JLabel rowsLabel = createSegment();
    private final JLabel caretLabel = createSegment();
    private State state = State.READY;
    // The state icon while a query runs (turns until the state changes)
    private final SpinnerIcon runningIcon = new SpinnerIcon();
    @Nullable
    private DBPDataSourceContainer container;
    @Nullable
    private Runnable transactionAction;
    // The commit mode shown (null: hidden) and the session line of its tool tip
    @Nullable
    private Boolean autoCommit;
    @Nullable
    private String sessions;
    @Nullable
    private QMTransactionState openTransaction;
    @Nullable
    private OpenTransactionActions openTransactionActions;
    /**
     * The connection's color, or {@code null} when it has none.
     */
    @Nullable
    private Color bandColor;
    /**
     * Text color of every label when the theme's text is unreadable on the connection color, else {@code null}.
     */
    @Nullable
    private Color bandForeground;

    QueryStatusLine() {
        setLayout(new LineLayout());
        // The status bar behind it paints the background (the connection color or the canvas)
        setOpaque(false);
        stateLabel.setIconTextGap(UIScale.scale(6));
        stateLabel.setBorder(BorderFactory.createEmptyBorder(0, UIScale.scale(12), 0, UIScale.scale(12)));
        add(stateLabel);
        add(serverLabel);
        add(userLabel);
        add(databaseLabel);
        transactionLabel.setIconTextGap(UIScale.scale(6));
        transactionLabel.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && transactionAction != null) {
                    transactionAction.run();
                }
            }
        });
        add(transactionLabel);
        openTransactionLabel.setIconTextGap(UIScale.scale(6));
        openTransactionLabel.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e)) {
                    showOpenTransactionMenu();
                }
            }
        });
        add(openTransactionLabel);
        add(elapsedLabel);
        add(rowsLabel);
        add(caretLabel);
        setState(State.READY, EditorMessages.editor_status_ready);
        setElapsed(null);
        setRows(null);
    }

    @Override
    public void updateUI() {
        super.updateUI();
        // The type colors differ between the light and the dark theme
        applyConnectionColor();
    }

    /**
     * The connection's color (custom or connection type), which the main window's status bar paints behind the line,
     * and the text color of the labels on it ({@link #bandForeground}). Tells the status bar ({@link #BAND_PROPERTY}).
     */
    private void applyConnectionColor() {
        Color color = container == null ? null : ConnectionColors.getColor(container.getConnectionConfiguration());
        bandColor = color;
        Color foreground = UIManager.getColor("Label.foreground"); //$NON-NLS-1$
        Color text = color == null || foreground == null ? null : ConnectionColors.getTextColor(color, foreground);
        bandForeground = text == null || text.equals(foreground) ? null : text;
        // Fired also when nothing changed: the status bar takes both colors again
        firePropertyChange(BAND_PROPERTY, null, color);
        repaint();
    }

    /**
     * The connection's color the status bar is painted with, or null for a connection without one (the canvas then).
     */
    @Nullable
    Color getBandColor() {
        return bandColor;
    }

    /**
     * Text color for everything on the band when the theme's text is unreadable on it, else null.
     */
    @Nullable
    Color getBandForeground() {
        return bandForeground;
    }

    void setState(@NotNull State state, @NotNull String text) {
        this.state = state;
        stateLabel.setText(text);
        updateStateIcon();
    }

    /**
     * Whether the state segment still shows this text: a message nothing has replaced since.
     */
    boolean isShowingState(@NotNull String text) {
        return text.equals(stateLabel.getText());
    }

    /**
     * Connection of the window (server, user and the "ready" icon), or null when none is chosen.
     */
    void setConnection(@Nullable DBPDataSourceContainer container) {
        this.container = container;
        if (container == null) {
            setSegment(serverLabel, EditorMessages.editor_common_not_connected, null);
            setSegment(userLabel, null, null);
        } else {
            DBPConnectionConfiguration configuration = container.getConnectionConfiguration();
            setSegment(serverLabel, describeServer(container), describeServerDetails(container));
            setSegment(userLabel, CommonUtils.nullIfEmpty(configuration.getUserName()), EditorMessages.editor_status_user);
        }
        applyConnectionColor();
        updateStateIcon();
    }

    /**
     * Default database/schema of the connection, or null when unknown.
     */
    void setDatabase(@Nullable String name) {
        setSegment(databaseLabel, name, EditorMessages.editor_status_database);
    }

    /**
     * Commit mode of the window's execution context, the actual state of the open session: auto-commit (green dot),
     * manual commit (red dot, changes wait for COMMIT), or null to hide the segment (not connected, or the connection
     * has no transactions). The tool tip also says when the connection's saved setting differs (it applies from the next
     * connect) and that a click opens the setting.
     */
    void setAutoCommit(@Nullable Boolean autoCommit) {
        this.autoCommit = autoCommit;
        updateTransactionSegment();
    }

    /**
     * The session line of the commit mode's tool tip: whether the window has a session of its own and how many sessions
     * are open on the connection; null for none. Called about once a second.
     */
    void setSessions(@Nullable String sessions) {
        if (!Objects.equals(this.sessions, sessions)) {
            this.sessions = sessions;
            updateTransactionSegment();
        }
    }

    private void updateTransactionSegment() {
        Boolean autoCommit = this.autoCommit;
        if (autoCommit == null) {
            setSegment(transactionLabel, null, null);
            transactionLabel.setIcon(null);
            return;
        }
        String text = autoCommit ? EditorMessages.editor_status_auto_commit : EditorMessages.editor_status_manual_commit;
        StringBuilder tip = new StringBuilder("<html>") //$NON-NLS-1$
            .append(CommonUtils.escapeHtml(autoCommit ? EditorMessages.editor_status_auto_commit_tip : EditorMessages.editor_status_manual_commit_tip));
        if (container != null && container.isDefaultAutoCommit() != autoCommit) {
            String setting = container.isDefaultAutoCommit() ? EditorMessages.editor_status_auto_commit : EditorMessages.editor_status_manual_commit;
            tip.append("<br>").append(CommonUtils.escapeHtml(NLS.bind(EditorMessages.editor_status_commit_default_differs, setting))); //$NON-NLS-1$
        }
        if (sessions != null) {
            tip.append("<br>").append(CommonUtils.escapeHtml(sessions)); //$NON-NLS-1$
        }
        if (transactionAction != null) {
            tip.append("<br>").append(CommonUtils.escapeHtml(EditorMessages.editor_status_commit_setting_tip)); //$NON-NLS-1$
        }
        setSegment(transactionLabel, text, UiHtml.own(tip.append("</html>").toString())); //$NON-NLS-1$
        transactionLabel.setIcon(UiIcons.statusDot(autoCommit ? UiIcons.Status.CONNECTED : UiIcons.Status.ERROR));
    }

    /**
     * What a click on the commit mode segment does: it only leads to the setting (user decision 2026-11-07: the status
     * line never changes the mode itself).
     */
    void setTransactionAction(@Nullable Runnable action) {
        transactionAction = action;
        transactionLabel.setCursor(action != null ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : null);
    }

    /**
     * The open transaction of the window's execution context ({@link QMTransactionState#isOpen()}: the database holds
     * something for it, it was begun explicitly, or that cannot be told), or null to hide the segment. Called about once
     * a second, so the elapsed time counts up.
     *
     * @param readOnlyEnded without an open transaction: when Chromite ended a read-only one automatically, to say so
     *                      for {@link #READ_ONLY_ENDED_NOTE_MILLIS}; 0 for none
     */
    void setOpenTransaction(@Nullable QMTransactionState transaction, long readOnlyEnded) {
        openTransaction = transaction;
        if (transaction == null) {
            if (readOnlyEnded > 0 && System.currentTimeMillis() - readOnlyEnded < READ_ONLY_ENDED_NOTE_MILLIS) {
                setSegment(openTransactionLabel, EditorMessages.editor_status_txn_read_only_ended,
                    NLS.bind(EditorMessages.editor_status_txn_read_only_ended_tip, formatTime(readOnlyEnded)));
            } else {
                setSegment(openTransactionLabel, null, null);
            }
            openTransactionLabel.setIcon(null);
            return;
        }
        String elapsed = formatClock(System.currentTimeMillis() - transaction.getTransactionStartTime());
        boolean unknown = transaction.isUnknown();
        String text;
        if (transaction.isReadOnly()) {
            // Only read locks or a snapshot: told apart from a transaction with changes (user request 2026-11-09)
            text = NLS.bind(transaction.getHolds().contains(DBCServerTransaction.Hold.LOCKS) ? EditorMessages.editor_status_txn_read_only_locks
                : EditorMessages.editor_status_txn_read_only_snapshot, elapsed);
        } else if (!unknown && transaction.getHolds().contains(DBCServerTransaction.Hold.CHANGES)) {
            text = NLS.bind(EditorMessages.editor_status_txn_open_changes, elapsed);
        } else {
            text = transaction.getExecuteCount() == 1
                ? NLS.bind(unknown ? EditorMessages.editor_status_txn_unknown_one : EditorMessages.editor_status_txn_open_one, elapsed)
                : NLS.bind(unknown ? EditorMessages.editor_status_txn_unknown_many : EditorMessages.editor_status_txn_open_many,
                    elapsed, transaction.getExecuteCount());
        }
        StringBuilder tip = new StringBuilder("<html>"); //$NON-NLS-1$
        if (unknown) {
            tip.append(CommonUtils.escapeHtml(EditorMessages.editor_status_txn_tip_unknown)).append("<br>"); //$NON-NLS-1$
        } else if (!transaction.getHolds().isEmpty()) {
            List<String> holds = new ArrayList<>();
            for (DBCServerTransaction.Hold hold : transaction.getHolds()) {
                holds.add(switch (hold) {
                    case CHANGES -> EditorMessages.editor_status_txn_hold_changes;
                    case LOCKS -> EditorMessages.editor_status_txn_hold_locks;
                    case SNAPSHOT -> EditorMessages.editor_status_txn_hold_snapshot;
                    case CURSOR -> EditorMessages.editor_status_txn_hold_cursor;
                    case EXPLICIT -> EditorMessages.editor_status_txn_hold_explicit;
                    case ABORTED -> EditorMessages.editor_status_txn_hold_aborted;
                });
            }
            tip.append(CommonUtils.escapeHtml(NLS.bind(transaction.isServerChecked() ? EditorMessages.editor_status_txn_tip_holds
                : EditorMessages.editor_status_txn_tip_holds_statements, String.join(", ", holds)))).append("<br>"); //$NON-NLS-1$ //$NON-NLS-2$
        }
        tip.append(CommonUtils.escapeHtml(NLS.bind(EditorMessages.editor_status_txn_tip_started, formatTime(transaction.getTransactionStartTime()))))
            .append("<br>").append(CommonUtils.escapeHtml(NLS.bind(EditorMessages.editor_status_txn_tip_statements, //$NON-NLS-1$
                transaction.getExecuteCount(), transaction.getUpdateCount())))
            .append("<br>").append(CommonUtils.escapeHtml(NLS.bind(EditorMessages.editor_status_txn_tip_last, //$NON-NLS-1$
                formatTime(transaction.getLastExecuteTime()))));
        if (openTransactionActions != null) {
            tip.append("<br>").append(CommonUtils.escapeHtml(transaction.isReadOnly() //$NON-NLS-1$
                ? EditorMessages.editor_status_txn_tip_click_read_only : EditorMessages.editor_status_txn_tip_click));
        }
        setSegment(openTransactionLabel, text, UiHtml.own(tip.append("</html>").toString())); //$NON-NLS-1$
        openTransactionLabel.setIcon(UiIcons.statusDot(transaction.isReadOnly() ? UiIcons.Status.QUIET : UiIcons.Status.WARNING));
    }

    /**
     * What Commit / Roll back and Transaction Log of the open transaction segment's menu do; null for no menu.
     */
    void setOpenTransactionActions(@Nullable OpenTransactionActions actions) {
        openTransactionActions = actions;
        openTransactionLabel.setCursor(actions != null ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : null);
    }

    /**
     * Commit / Roll back for the transaction shown now (End transaction when it only read) and Transaction Log, above
     * the segment (the line is at the bottom of the window).
     */
    private void showOpenTransactionMenu() {
        QMTransactionState transaction = openTransaction;
        OpenTransactionActions actions = openTransactionActions;
        if (transaction == null || actions == null) {
            return;
        }
        JPopupMenu menu = new JPopupMenu();
        if (transaction.isReadOnly()) {
            menu.add(new JMenuItem(EditorMessages.editor_status_txn_end_read_only)).addActionListener(e -> actions.endReadOnly(transaction));
        } else {
            menu.add(new JMenuItem(EditorMessages.editor_status_txn_commit)).addActionListener(e -> actions.end(transaction, true));
            menu.add(new JMenuItem(EditorMessages.editor_status_txn_rollback)).addActionListener(e -> actions.end(transaction, false));
        }
        menu.addSeparator();
        menu.add(new JMenuItem(EditorMessages.editor_status_txn_log)).addActionListener(e -> actions.showLog());
        menu.show(openTransactionLabel, 0, -menu.getPreferredSize().height);
    }

    @NotNull
    private static String formatClock(long millis) {
        long seconds = Math.max(0, millis / 1000);
        return String.format("%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60); //$NON-NLS-1$
    }

    @NotNull
    private static String formatTime(long time) {
        return TIME_FORMAT.format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()));
    }

    void setElapsed(@Nullable String elapsed) {
        setSegment(elapsedLabel, elapsed, EditorMessages.editor_status_elapsed);
    }

    void setRows(@Nullable String rows) {
        setSegment(rowsLabel, rows, EditorMessages.editor_status_rows);
    }

    /**
     * Caret line and column (one-based), or negative values to hide them.
     */
    void setCaret(int line, int column) {
        setSegment(caretLabel, line < 0 ? null : NLS.bind(EditorMessages.editor_status_caret, line, column), EditorMessages.editor_status_caret_tip);
    }

    /**
     * The server a connection points at, for every place in the Swing UI that shows a server (the status line, Object
     * Explorer, Registered Servers, the export list, the task dialog): the provider's {@code getConnectionAddress}, the
     * same text as the Properties window's Address and the Agent's connection description (host[:port], or the network
     * alias of an Oracle TNS connection). {@code null} when there is none (a file database, a URL the driver's template
     * can't read).
     */
    @Nullable
    static String describeAddress(@NotNull DBPDataSourceContainer container) {
        return container.getDriver().getDataSourceProvider().getConnectionAddress(container.getConnectionConfiguration());
    }

    /**
     * Server of a connection for the status line and the tab tool tip: {@link #describeAddress}, or the file name of a
     * file database.
     */
    @NotNull
    static String describeServer(@NotNull DBPDataSourceContainer container) {
        DBPConnectionConfiguration configuration = container.getConnectionConfiguration();
        String address = describeAddress(container);
        if (address != null) {
            return address;
        }
        String database = configuration.getDatabaseName();
        if (!CommonUtils.isEmpty(database)) {
            int separator = Math.max(database.lastIndexOf('/'), database.lastIndexOf('\\'));
            return database.substring(separator + 1);
        }
        return CommonUtils.notEmpty(configuration.getUrl());
    }

    /**
     * Full location (URL or file path) and, once connected, the database product and version on one line (SSMS "server
     * (version)").
     */
    @NotNull
    static String describeServerDetails(@NotNull DBPDataSourceContainer container) {
        DBPConnectionConfiguration configuration = container.getConnectionConfiguration();
        String location = !CommonUtils.isEmpty(configuration.getUrl()) ? configuration.getUrl()
            : describeAddress(container) != null ? describeServer(container)
            : CommonUtils.notEmpty(configuration.getDatabaseName());
        DBPDataSource dataSource = container.isConnected() ? container.getDataSource() : null;
        DBPDataSourceInfo info = dataSource != null ? dataSource.getInfo() : null;
        if (info == null) {
            return location + " (" + container.getDriver().getName() + ")"; //$NON-NLS-1$ //$NON-NLS-2$
        }
        return location + " (" + describeProduct(info) + ")"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Product name and version number ("Microsoft SQL Server 16.00.4315", "Oracle 23.26.3.0.0"): the first dotted number of
     * the product version's first line, or that whole line when it has none. The product version is not one line: the
     * SQL Server and PostgreSQL models append the server's banner on the next lines (a copyright line, tab characters),
     * and Oracle's driver gives "Oracle AI Database 26ai Free Release 23.26.3.0.0 - Develop, Learn, and Run for Free" and a
     * "Version" line.
     */
    @NotNull
    static String describeProduct(@NotNull DBPDataSourceInfo info) {
        String name = CommonUtils.notEmpty(info.getDatabaseProductName()).trim();
        String version = CommonUtils.notEmpty(info.getDatabaseProductVersion()).strip();
        int lineEnd = version.indexOf('\n');
        String firstLine = (lineEnd < 0 ? version : version.substring(0, lineEnd)).strip();
        Matcher number = VERSION_NUMBER.matcher(firstLine);
        String shown = number.find() ? number.group() : firstLine;
        return shown.isEmpty() ? name : name.isEmpty() ? shown : name + " " + shown; //$NON-NLS-1$
    }

    private void updateStateIcon() {
        if (state == State.EXECUTING) {
            runningIcon.start();
        } else {
            runningIcon.stop();
        }
        stateLabel.setIcon(switch (state) {
            case READY -> container != null && container.isConnected()
                ? UiIcons.withStatusDot(UiIcons.get("connection"), UiIcons.Status.CONNECTED) //$NON-NLS-1$
                : UiIcons.get("connection"); //$NON-NLS-1$
            case EXECUTING -> runningIcon;
            case SUCCESS -> UiIcons.get("check"); //$NON-NLS-1$
            case ERROR -> UiIcons.get("error"); //$NON-NLS-1$
            case CANCELED -> UiIcons.get("warning"); //$NON-NLS-1$
        });
    }

    private static void setSegment(@NotNull JLabel segment, @Nullable String text, @Nullable String toolTip) {
        segment.setText(CommonUtils.notEmpty(text));
        segment.setToolTipText(CommonUtils.isEmpty(text) ? null : toolTip);
        segment.setVisible(!CommonUtils.isEmpty(text));
    }

    @NotNull
    private JLabel createSegment() {
        JLabel label = new BandLabel();
        label.setBorder(createSegmentBorder());
        return label;
    }

    /**
     * A 1px border.subtle line on the left of a segment (its color read when painting, so it follows theme changes),
     * space.12 on both sides of the text. The segment is as high as the line ({@link LineLayout}). The line height and
     * the segment's text line are read whenever the border is painted or measured, so it follows density changes
     * (compact mode, {@link UiDensity}).
     */
    @NotNull
    private static Border createSegmentBorder() {
        return BorderFactory.createCompoundBorder(
            new AbstractBorder() {
                @Override
                public void paintBorder(Component c, Graphics g, int x, int y, int width, int borderHeight) {
                    // The separator is half the line high
                    int lineInset = UiSizes.get(UiSizes.STATUS_BAR_HEIGHT) / 4;
                    g.setColor(getLineColor());
                    g.fillRect(x, y + lineInset, 1, Math.max(0, borderHeight - 2 * lineInset));
                }

                @Override
                public Insets getBorderInsets(Component c) {
                    return new Insets(0, 1, 0, 0);
                }
            },
            new AbstractBorder() {
                @Override
                public Insets getBorderInsets(Component c, Insets insets) {
                    int height = UiSizes.get(UiSizes.STATUS_BAR_HEIGHT);
                    int textHeight = c.getFontMetrics(c.getFont()).getHeight();
                    int top = Math.max(0, (height - textHeight) / 2);
                    int bottom = Math.max(0, height - textHeight - top);
                    insets.set(top, UIScale.scale(12), bottom, UIScale.scale(12));
                    return insets;
                }
            });
    }

    /**
     * The state text on the left and the visible segments right-aligned at their preferred widths, all as high as the
     * line. When the line is too narrow for both, the server segment gives up width first: it is elided down to
     * {@link #SERVER_MIN_WIDTH} (its tool tip has the full location and version), and left out when even that is too
     * wide (the connection is still in the tool bar and in the tab title). The state text (an error, a cancel) has no
     * other place, so it is cut only after that. Before, the segments always kept their widths and
     * the state text alone was cut ("Query completed with errors." to "Query complet..." at 1280 px with the default
     * tool windows).
     */
    private final class LineLayout implements LayoutManager {
        @Override
        public void addLayoutComponent(String name, Component comp) {
        }

        @Override
        public void removeLayoutComponent(Component comp) {
        }

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            Insets insets = parent.getInsets();
            int width = insets.left + insets.right;
            for (Component component : parent.getComponents()) {
                if (component.isVisible()) {
                    width += component.getPreferredSize().width;
                }
            }
            return new Dimension(width, UiSizes.get(UiSizes.STATUS_BAR_HEIGHT) + insets.top + insets.bottom);
        }

        @Override
        public Dimension minimumLayoutSize(Container parent) {
            Insets insets = parent.getInsets();
            return new Dimension(insets.left + insets.right, UiSizes.get(UiSizes.STATUS_BAR_HEIGHT) + insets.top + insets.bottom);
        }

        @Override
        public void layoutContainer(Container parent) {
            Insets insets = parent.getInsets();
            int left = insets.left;
            int right = parent.getWidth() - insets.right;
            int top = insets.top;
            int height = parent.getHeight() - insets.top - insets.bottom;
            int segmentsWidth = 0;
            for (Component component : parent.getComponents()) {
                if (component != stateLabel && component.isVisible()) {
                    segmentsWidth += component.getPreferredSize().width;
                }
            }
            int shortage = stateLabel.getPreferredSize().width + segmentsWidth - (right - left);
            int serverWidth = serverLabel.getPreferredSize().width;
            if (shortage > 0) {
                serverWidth = serverWidth - shortage >= UIScale.scale(SERVER_MIN_WIDTH) ? serverWidth - shortage : 0;
            }
            int x = right;
            Component[] components = parent.getComponents();
            for (int i = components.length - 1; i >= 0; i--) {
                Component segment = components[i];
                if (segment == stateLabel || !segment.isVisible()) {
                    continue;
                }
                int width = segment == serverLabel ? serverWidth : segment.getPreferredSize().width;
                x -= width;
                segment.setBounds(x, top, width, height);
            }
            stateLabel.setBounds(left, top, Math.max(0, x - left), height);
        }
    }

    /**
     * Label whose text color is {@link #bandForeground} while that is set, else the theme's text color (read when
     * painting, see the class comment).
     */
    private final class BandLabel extends JLabel {
        @Override
        public Color getForeground() {
            Color color = bandForeground;
            return color != null ? color : super.getForeground();
        }
    }

    @NotNull
    private static Color getLineColor() {
        Color color = UIManager.getColor("Chromite.dividerColor"); //$NON-NLS-1$
        return color != null ? color : Color.GRAY;
    }
}
