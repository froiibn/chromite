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
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPDataSourcePermission;
import com.seizia.chromite.model.DBPTransactionIsolation;
import com.seizia.chromite.model.DatabaseURL;
import com.seizia.chromite.model.admin.ServerDatabaseNames;
import com.seizia.chromite.model.admin.nativetool.NativeBackupRestore;
import com.seizia.chromite.model.connection.DBPAuthInfo;
import com.seizia.chromite.model.connection.DBPAuthModelDescriptor;
import com.seizia.chromite.model.connection.DBPCompanyPolicy;
import com.seizia.chromite.model.connection.DBPConnectionBootstrap;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPConnectionType;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.connection.DBPDriverConfigurationType;
import com.seizia.chromite.model.connection.DBPNativeClientLocation;
import com.seizia.chromite.model.impl.PropertyDescriptor;
import com.seizia.chromite.model.impl.jdbc.JDBCTransactionIsolation;
import com.seizia.chromite.model.net.DBWNetworkProfile;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.preferences.DBPPropertyDescriptor;
import com.seizia.chromite.registry.DataSourceDescriptor;
import com.seizia.chromite.registry.DataSourceNavigatorSettings;
import com.seizia.chromite.registry.DataSourceProviderRegistry;
import com.seizia.chromite.runtime.properties.PropertySourceCustom;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Connect 대화상자의 설정 화면(MVP 2번 "범용 연결 화면 하나로 전체 드라이버 지원"). 드라이버 정의만 보고 입력 칸을 정한다.
 *
 * 설계: 배치는 SSMS "Connect to Server"를 따른다. 위의 주 양식에 연결에 꼭 필요한 칸만 두고, 나머지는 "Options >>"로 펼치는 탭에 둔다.
 * 칸을 정하는 규칙은 SWT의 범용 연결 화면({@code GenericConnectionPage})과 같은 규칙을 모델 코드로 따른다.
 * <ul>
 *     <li>주 양식: Database type(대화상자가 넘긴 콤보), 드라이버의 예시 URL({@code sampleURL})을 {@link DatabaseURL#getUrlPattern}으로 읽어
 *     들어 있는 자리 표시의 칸, Authentication, Login, Password, Remember password, Connection name.
 *     {@code {host}}와 {@code {port}}는 SSMS처럼 "Server name" 한 칸({@code 호스트[:포트]}, SSMS식 {@code 호스트,포트}도 받음)으로 받고,
 *     이 드라이버로 연결한 적이 있는 서버 이름({@link ConnectionHistory})을 콤보 목록으로 보여 준다. 포트를 적지 않으면 드라이버의 기본 포트다.
 *     {@code {server}} → Server instance(또는 Server name), {@code {database}} → Database, {@code {file}}/{@code {folder}} → File/Folder + Browse.
 *     예시 URL이 없거나 그중 아무것도 없으면 JDBC URL만 입력한다.</li>
 *     <li>Authentication: {@link ConnectionAuthModels}가 고른 인증 방식(둘 이상일 때만 콤보를 보임, SWT {@code AuthModelSelector}와 같음).
 *     인증 방식마다 Login·Password 칸을 보이거나 숨긴다. 드라이버가 익명 접속이면 인증 칸을 모두 숨긴다.</li>
 *     <li>인증 방식별 추가 칸({@link ConnectionAuthExtras}: SQL Server NTLM의 integrated security, Oracle Role, PgPass 호스트 이름,
 *     BigQuery OAuth, Snowflake Role·Authenticator, Spanner 키 파일)은
 *     인증 묶음 아래에 두고 고른 방식의 것만 보인다. 저장할 때 고르지 않은 방식의 칸이 쓴 값은 지운다.</li>
 *     <li>드라이버별 주 칸({@link ConnectionDriverFields}: SQL Server Encrypt·Trust server certificate, Oracle Basic/TNS·SID/Service,
 *     BigQuery·Snowflake·SAP HANA·Firebird Embedded·Mimer SQL의 칸)은
 *     범용 칸 사이의 정해진 자리에 넣는다. 그 칸이 맡는 공급자 속성은 Provider Properties 표에서 뺀다(한 값을 두 곳에서 고치지 않게).</li>
 *     <li>Options 탭: Connection Properties(설명, 연결 종류, 자동 커밋, 트랜잭션 격리 수준, 쿼리 창 세션(연결의 설정 저장소, {@link QueryWindowContext}), 기본 DB·스키마, 읽기 전용, 연결별 제한({@link ConnectionRestrictionsDialog}), 개체 탐색기 보기(모델의 미리 정한 보기와 사용자 지정 스위치), 연결 색, 연결 직후 SQL, keep-alive, 유휴 연결 닫기,
 *     유휴 트랜잭션 알림·자동 롤백, 네이티브 도구 드라이버면 로컬 클라이언트. SWT
 *     {@code ConnectionPageGeneral}·{@code ConnectionPageInitialization}과 같은 값), 네트워크 핸들러 탭(SSH, Proxy, SSL: {@link ConnectionNetworkPage},
 *     쓰는 핸들러의 탭에는 확인 표시), Shell Commands(연결 이벤트 명령, {@link ConnectionShellCommandsPage}), Settings(Tools &gt; Options 페이지의 연결별 값, {@link ConnectionSettingsOverrides}), Driver Properties,
 *     Provider Properties, Additional Connection Parameters(연결 방식: 칸 / JDBC URL 직접 입력, {@link DBPDriverConfigurationType}).</li>
 *     <li>Driver Properties 탭: 처음 열 때 모델의 {@code DBPDataSourceProvider#getConnectionProperties}(JDBC 드라이버의
 *     {@code getPropertyInfo})로 읽는다(SWT {@code ConnectionPropertiesControl}과 같은 호출, 드라이버 파일이 없으면 이때 내려받기를 묻는다).
 *     열지 않았으면 저장할 때 연결의 드라이버 속성을 건드리지 않는다.</li>
 *     <li>Provider Properties 탭: 드라이버 정의의 공급자 속성({@code getProviderPropertyDescriptors}, 예: Oracle SID/Service, 역할).
 *     SWT에서는 DB별 전용 화면이 이 값을 고친다. 여기서는 범용 표로 고친다.</li>
 *     <li>새 연결의 기본값: 이 드라이버의 마지막 서버 이름(없으면 드라이버의 기본 호스트, 그것도 없으면 localhost)·포트·서버·DB·사용자.
 *     새 PostgreSQL 연결의 Provider Properties는 Tools &gt; Options &gt; PostgreSQL 값으로 채운다({@link PostgreSQLOptionsPage#seedNewConnection},
 *     SWT 연결 화면과 같음). 저장하면 연결의 값이 되어 나중에 Options를 바꿔도 그대로다.</li>
 * </ul>
 * 저장은 {@link #saveSettings}가 주소 → 인증 → 드라이버·공급자 속성 표 → 드라이버별 칸·인증 방식별 칸 → URL → 연결 속성 → 네트워크 핸들러 순서로
 * {@link DBPConnectionConfiguration}에 쓴다. 드라이버별 칸은 표보다 뒤에 써서 같은 속성이면 주 양식이 이기고, URL은 그 뒤에 만들어
 * 공급자 속성으로 URL을 만드는 드라이버(Oracle TNS)도 맞는 URL이 된다.
 * 색은 테마 키({@code Chromite.*}, 없으면 FlatLaf 키)로 읽어 테마를 바꾸는 작업과 독립적으로 둔다.
 *
 * 변경 이력:
 * - 2026-11-06 D단계: 최초 작성 (docs/chromite/swing-frontend.md "구현 현황 — D단계")
 * - 2026-11-06 SSMS식 Connect 대화상자: Main/Driver/Provider 탭 → 주 양식 + Options 탭. Server name 한 칸과 서버 기록,
 *   인증 방식 선택, Connection Properties·Additional Connection Parameters 탭 추가, 라벨 끝 ':' 제거
 *   (docs/chromite/swing-frontend.md "Connect 대화상자 (SSMS식)")
 * - 2026-11-06 고급 연결 설정: 인증 방식별 칸, 드라이버별 주 칸(SQL Server, Oracle), 네트워크 핸들러 탭(SSH, Proxy, SSL), 연결 색,
 *   연결 직후 SQL. 저장 순서에서 URL을 속성 표 뒤로 옮김 (docs/chromite/swing-conn-advanced.md)
 * - 2026-11-06 화면 문구를 ConnectionMessages로 옮김(OS 언어를 따름). 빠진 값 안내는 조각을 잇지 않고 칸마다 문장 하나
 * - 2026-11-07 오류 문구를 {@link ErrorText}로 만듦(클래스 이름이 화면에 나오지 않게, docs/chromite/swing-frontend.md "오류 문구")
 * - 2026-11-07 {@link #focusAutoCommit()}: 쿼리 상태 줄의 커밋 방식 칸에서 이 설정으로 안내 (docs/chromite/swing-frontend.md "자동 커밋 상태")
 * - 2026-11-07 유휴 트랜잭션 알림(분, 기본값은 연결 종류)과 "묻지 않고 자동으로 롤백"(기본 꺼짐, 켜면 경고 문구). 연결 종류를 바꾸면
 *   알림 값만 그 종류의 기본값으로 바꾸고, 자동 롤백은 사용자가 이 연결에서 직접 켤 때만 켜진다 (docs/chromite/idle-transactions.md)
 * - 2026-11-07 유휴 연결 닫기 도구 설명: 유휴 시간을 무엇부터 재는지, 열린 트랜잭션이 있으면 닫지 않음
 *   (docs/chromite/idle-transactions.md "유휴 연결 닫기")
 * - 2026-11-07 Connection Properties에 트랜잭션 격리 수준(SWT {@code ConnectionPageInitialization}의 같은 값,
 *   {@link #loadIsolationLevels}). 연결 유형 편집(Options)이 쓰도록 {@link ColorSwatch}를 패키지 안에 공개 (docs/chromite/swing-options.md)
 * - 2026-11-08 드라이버별 Options 탭({@link ConnectionDriverFields#getOptionsPage}, Oracle 세션 설정)을 Connection Properties 다음에 둠
 *   (docs/chromite/swing-conn-advanced.md "Oracle 세션 설정")
 * - 2026-11-07 Connection Properties에 쿼리 창 세션(이 연결의 쿼리 창마다 별도 연결: Options 설정 / 창마다 / 함께 씀)
 *   (docs/chromite/transactions.md "쿼리 창마다 별도 연결")
 * - 2026-11-08 Options의 Shell Commands 탭({@link ConnectionShellCommandsPage}, 연결 이벤트 명령), Server name의 URL 호스트(https://…)를
 *   첫 ':'에서 나누지 않음(BigQuery 기본 호스트), Connection Properties의 Network profile(고르기와 Manage…, {@link NetworkProfilesDialog})
 *   (docs/chromite/swing-conn-advanced.md "셸 명령", "네트워크 프로필")
 * - 2026-11-08 Options의 Settings 탭: Tools &gt; Options 페이지의 연결별 값({@link ConnectionSettingsOverrides}). 다시 연결 없이 적용되는
 *   설정 키를 대화상자에 알림({@link #getPreferencesAppliedWithoutReconnect}) (docs/chromite/swing-options.md "연결별 설정")
 * - 2026-11-08 Connection Properties 맨 위에 연결 설명(SWT {@code ConnectionPageGeneral}의 Description, 탐색기 도구 설명에 보임)
 *   (docs/chromite/swing-conn-advanced.md "4. 일반 설정")
 * - 2026-11-08 공급자 속성이 모두 주 양식 칸에 있으면 Provider Properties 탭을 만들지 않음(HANA의 빈 표)
 * - 2026-11-08 Connection Properties에 로컬 클라이언트(네이티브 도구의 클라이언트 폴더, 연결의 {@code clientHomeId}). 전에는 백업·복원
 *   대화상자에서만 정할 수 있었다 (docs/chromite/swing-database-tasks.md "연결 편집기의 로컬 클라이언트")
 * - 2026-11-08 Connection Properties에 연결별 제한(SWT {@code ConnectionPageGeneral}의 Edit permissions, 비어 있으면 연결 유형의 제한)
 *   (docs/chromite/swing-conn-advanced.md "연결별 제한과 연결 잠금")
 * - 2026-11-12 경고 글자는 아이콘 색 대신 글자용 경고 색 {@code Chromite.status.warningForeground}(앱 변경 #55: 밝은 테마의 경고 색 #FFAF0F는
 *   흰 바탕에서 1.8:1) (docs/chromite/design-spec.md "적용 현황 — 글자 선명도와 대비")
 * - 2026-11-11 URL 방식으로 저장하면 주소(호스트·포트·서버·DB)를 URL에서 읽어 씀({@link #writeAddressFromUrl}). 전에는 꺼진 주소 칸의
 *   자리 값(드라이버 기본 호스트 localhost, 마지막 서버)을 저장해 등록된 서버·탐색기에 localhost로 보였다(앱 변경 #41,
 *   docs/chromite/swing-conn-advanced.md "URL 방식 연결의 주소")
 * - 2026-11-11 유휴 연결 닫기 칸은 실제로 닫을 때만 켜져 보이고, 닫지 않는 연결 종류에서 켜면 이 연결의 기간을 저장하고 끄면 종류를 따름(앱 변경 #48,
 *   유휴 연결 닫기 기본값 끔, docs/chromite/idle-transactions.md "유휴 연결 닫기")
 * - 2026-11-11 SQL Server·PostgreSQL·MySQL·MariaDB의 Database 칸을 서버 목록에서 고르는 편집 가능한 콤보로({@link ConnectionDatabaseList}).
 *   목록은 대화상자가 Test Connection처럼 만든 임시 연결로 읽는다 (docs/chromite/swing-conn-advanced.md "데이터베이스 목록에서 고르기")
 * - 2026-11-13 Additional Parameters 탭의 URL 안내를 HTML 라벨 대신 {@link WrappingNote}로: Swing 줄 바꿈이 한국어 낱말 가운데서 끊었고
 *   높이가 한 번 늦게 따라가 가장 작은 크기에서 마지막 줄이 잘렸다(앱 변경 #90, docs/chromite/swing-options.md "HTML 라벨 안내")
 * - 2026-11-14 URL 형식에 포트가 꼭 있는 드라이버(Altibase, ShardSphere)도 서버 이름에 포트가 없으면 드라이버 기본 포트로 연결({@link #validateAddress}).
 *   저장할 때는 빈 포트를 기본 포트로 바꾸면서(writeAddress) 검사는 포트를 요구해 Connect가 꺼져 있었다. 기본 포트가 없는 드라이버만 묻는다
 *   (앱 변경 #113, docs/chromite/swing-frontend.md "Connect 대화상자 (SSMS식)")
 * - 2026-11-16 드라이버 칸이 서버 이름·Database 줄을 대신하면(Oracle TNS) 숨은 줄의 자리 값을 저장하지 않음: 호스트·포트는 비우고 DB는
 *   드라이버 칸(네트워크 별칭)이 씀, 서버 기록에도 넣지 않음({@link #writeAddress}, {@link #getServerHistoryEntry}). 전에는 TNS 연결이
 *   localhost나 이 드라이버로 마지막에 쓴 서버로 저장되어 그렇게 보였다(앱 변경 #135, docs/chromite/swing-conn-advanced.md "URL 방식 연결의 주소")
 * - 2026-12-15 새 PostgreSQL 연결의 공급자 속성을 Options의 PostgreSQL 페이지 값으로 채움(앱 변경 365, docs/chromite/swing-options.md
 *   "PostgreSQL과 H2 (#365)")
 * - 2026-12-15 {@link #focusDriverProperty}: 쿼리 창의 SQLite 확장 오류 링크가 Driver Properties 탭의 {@code enable_load_extension} 줄로 안내
 *   (앱 변경 376, docs/chromite/connection-lifecycle.md "초기화 SQL과 SQLite 확장 승인")
 * - 2026-12-15 Connection Properties에 개체 탐색기 보기(SWT {@code ConnectionPageGeneral}의 Connection view와 Customize…). 트리가 읽는
 *   스위치만 보이고, 아무도 읽지 않는 hide schemas·hide virtual model은 두지 않음(앱 변경 399, docs/chromite/swing-conn-advanced.md
 *   "개체 탐색기 보기")
 * - 2026-12-15 {@link #getUnsavedCredentials}: Remember password를 끄고 입력한 로그인을 대화상자의 연결 한 번에 넘기기 위해 돌려줌
 *   (앱 변경 404, docs/chromite/swing-frontend.md "저장하지 않은 비밀번호로 연결")
 * - 2026-12-25 로컬 클라이언트 칸의 주석에서 내려받는 클라이언트를 뺌(작업 714, docs/chromite/swing-backup-restore.md "로컬 클라이언트")
 * - 2026-12-26 새 연결에 "새 연결을 읽기 전용으로"가 켜진 연결 유형을 고르면 읽기 전용 칸을 켬({@link #followTypeReadOnly}). 유형이 켠 것을
 *   사용자가 건드리지 않았을 때만 다른 유형이 끔 (작업 722, docs/chromite/production-protection.md "새 연결을 읽기 전용으로")
 * - 2026-12-26 회사 정책의 연결 규칙: 입력한 주소가 맞으면 강제된 유형·읽기 전용·수동 커밋을 보이고 잠근다({@link #updateCompanyPolicy}).
 *   사용자의 값은 따로 두었다가 저장한다 (작업 738, docs/chromite/company-policy.md)
 * - 2026-12-26 회사가 주는 연결은 로그인, 개체 탐색기 보기, 로컬 클라이언트만 바꾸고 그것만 저장한다. 나머지는 보이되 잠근다
 *   (작업 740, docs/chromite/company-policy.md "회사가 주는 연결")
 * - 2026-12-29 연결이 쓰는 네트워크 프로필이 없거나 읽지 못했으면 그 이름을 보이고 저장할 때 지우지 않음 (작업 1245, docs/chromite/swing-conn-advanced.md)
 * - 2026-12-29 네트워크 탭이 없는 드라이버도 연결에 프로필 이름이 있으면 프로필 줄을 보임 (작업 1266, docs/chromite/swing-conn-advanced.md)
 * - 2026-12-29 앱의 HTML 글을 {@link UiHtml#own}으로 표시: 표시하지 않은 글은 {@code <html>}로 시작해도 글자 그대로 보임 (작업 1157, docs/chromite/outside-text.md)
 */
final class ConnectionSettingsPanel extends JPanel {

    private static final Log log = Log.getLog(ConnectionSettingsPanel.class);

    private static final String URL_SCHEME_SEPARATOR = "://"; //$NON-NLS-1$
    private static final String[] AUTO_COMMIT_ITEMS = {
        ConnectionMessages.settings_auto_commit_default, ConnectionMessages.settings_auto_commit_auto, ConnectionMessages.settings_auto_commit_manual};
    // Query window sessions: no value of the connection (the Options setting), ALWAYS, NEVER
    private static final String[] SEPARATE_CONNECTION_ITEMS = {
        ConnectionMessages.settings_separate_connection_global, ConnectionMessages.settings_separate_connection_always,
        ConnectionMessages.settings_separate_connection_never};

    private final DataSourceDescriptor dataSource;
    private final DBPDriver driver;
    private final Runnable changeListener;

    @Nullable
    private final DatabaseURL.Pattern urlPattern;
    private final Set<String> urlProperties;
    private final boolean urlOnly;

    private final JTextField nameField = new JTextField();
    private final JRadioButton hostModeRadio = new JRadioButton(ConnectionMessages.settings_mode_fields);
    private final JRadioButton urlModeRadio = new JRadioButton(ConnectionMessages.settings_jdbc_url);
    private final JTextField urlField = new JTextField();
    private final JComboBox<String> serverCombo = new JComboBox<>();
    private final JTextField serverNameField;
    private final JTextField serverField = new JTextField();
    private final JTextField databaseField = new JTextField();
    private final JTextField pathField = new JTextField();
    private final List<JComponent> manualComponents = new ArrayList<>();

    private final List<DBPAuthModelDescriptor> authModels;
    private final JComboBox<DBPAuthModelDescriptor> authCombo = new JComboBox<>();
    private final JLabel userLabel = new JLabel(ConnectionMessages.settings_login);
    private final JTextField userField = new JTextField();
    private final JLabel passwordLabel = new JLabel(ConnectionMessages.settings_password);
    private final JPasswordField passwordField = new JPasswordField();
    private final JCheckBox savePasswordCheck = new JCheckBox(ConnectionMessages.settings_remember_password);
    private final List<ConnectionAuthExtras.Extra> authExtras;
    @Nullable
    private final ConnectionDriverFields driverFields;
    private final JLabel serverNameLabel = new JLabel(ConnectionMessages.settings_server_name);
    private final JLabel databaseLabel = new JLabel(ConnectionMessages.settings_database);
    @Nullable
    private JComponent databaseRow;
    /**
     * Makes the temporary connection of Test Connection from the form (owned by the dialog).
     */
    private final Supplier<DataSourceDescriptor> testConnectionFactory;

    private final JTextField descriptionField = new JTextField();
    private final JComboBox<DBPConnectionType> connectionTypeCombo = new JComboBox<>();
    // ConnectionMessages.profiles_none (no profile) or a DBWNetworkProfile
    private final JComboBox<Object> profileCombo = new JComboBox<>();
    private final JComboBox<String> autoCommitCombo = new JComboBox<>(AUTO_COMMIT_ITEMS);
    // The driver default (a String) or a DBPTransactionIsolation
    private final JComboBox<Object> isolationCombo = new JComboBox<>();
    private final JComboBox<String> separateConnectionCombo = new JComboBox<>(SEPARATE_CONNECTION_ITEMS);
    private final JTextField defaultCatalogField = new JTextField();
    private final JTextField defaultSchemaField = new JTextField();
    private final JCheckBox readOnlyCheck = new JCheckBox(ConnectionMessages.settings_read_only);
    // A new connection: the read-only box follows the type's option (followTypeReadOnly)
    private boolean readOnlyFollowsType;
    // The type turned the box on, and the user has not touched it since
    private boolean readOnlySetByType;
    // What the company policy forces on the entered address. While it does, the locked fields show the policy's values and
    // the user's own are kept here, to be saved and to come back with another address
    private DBPCompanyPolicy.Verdict policyVerdict = DBPCompanyPolicy.Verdict.NONE;
    // A connection of the company policy: only the login, the Object Explorer view and the local client are the user's
    private final boolean policyConnection;
    @Nullable
    private DBPConnectionType ownType;
    private boolean ownReadOnly;
    // The chosen item of the auto-commit list while it is locked, else -1
    private int ownAutoCommit = -1;
    private final JButton restrictionsButton = new JButton();
    // The connection's own restrictions; empty: the connection type's restrictions apply
    private List<DBPDataSourcePermission> restrictions = new ArrayList<>();
    // How Object Explorer shows the connection's objects: a preset, or "Custom" for other switches
    private final JComboBox<DataSourceNavigatorSettings.Preset> explorerViewCombo = new JComboBox<>();
    private final JButton explorerCustomizeButton = new JButton(ConnectionMessages.settings_explorer_customize);
    private DataSourceNavigatorSettings navigatorSettings = new DataSourceNavigatorSettings();
    private final JSpinner keepAliveSpinner = new JSpinner(new SpinnerNumberModel(0, 0, Integer.MAX_VALUE, 1));
    private final JCheckBox closeIdleCheck = new JCheckBox(ConnectionMessages.settings_close_idle);
    private final JSpinner closeIdleSpinner = new JSpinner(new SpinnerNumberModel(0, 0, Integer.MAX_VALUE, 1));
    private final JCheckBox idleTxnRemindCheck = new JCheckBox(ConnectionMessages.settings_idle_txn_remind);
    // Minutes
    private final JSpinner idleTxnPeriodSpinner = new JSpinner(new SpinnerNumberModel(1, 1, Integer.MAX_VALUE / 60, 1));
    private final JCheckBox idleTxnRollbackCheck = new JCheckBox(ConnectionMessages.settings_idle_txn_rollback);
    private final JLabel idleTxnRollbackWarning = new JLabel(ConnectionMessages.settings_idle_txn_rollback_warning);
    private final JCheckBox customColorCheck = new JCheckBox(ConnectionMessages.settings_custom_color);
    private final JButton colorButton = new JButton();
    @Nullable
    private Color customColor;
    private final JButton bootstrapButton = new JButton();
    private List<String> bootstrapQueries = new ArrayList<>();
    private boolean ignoreBootstrapErrors;
    // Local client (client home) of the native tools: "" = not set, else a client location name. Only for drivers with
    // native clients (NativeBackupRestore.hasNativeClients)
    private final JComboBox<String> localClientCombo = new JComboBox<>();
    private final Map<String, DBPNativeClientLocation> localClients = new HashMap<>();
    private final List<ConnectionNetworkPage> networkPages;
    private final ConnectionShellCommandsPage shellCommandsPage;
    private final ConnectionSettingsOverrides settingsOverrides;

    private final JTabbedPane optionsTabs = new JTabbedPane();
    private final ConnectionPropertiesTable driverPropertiesTable = new ConnectionPropertiesTable(true);
    @Nullable
    private final ConnectionPropertiesTable providerPropertiesTable;
    /**
     * Provider properties edited by the main form's fields (left out of the Provider Properties table).
     */
    private final Set<String> handledProviderProperties = new HashSet<>();
    private boolean driverPropertiesRequested;
    /**
     * The driver property {@link #focusDriverProperty} selects once the Driver Properties tab has read the properties.
     */
    @Nullable
    private String driverPropertyToShow;
    private boolean loading;

    /**
     * @param dataSource         the edited (or new, not yet registered) connection; it is only read here
     * @param isNew              new connection: fields start with the driver defaults
     * @param databaseTypeCombo  the "Database type" row (owned by the dialog, it survives a driver change)
     * @param changeListener     called when a value changes (validation)
     * @param testConnectionFactory makes the temporary connection of Test Connection from the form (the database list
     *                              connects with it)
     */
    ConnectionSettingsPanel(
        @NotNull DataSourceDescriptor dataSource,
        boolean isNew,
        @NotNull JComponent databaseTypeCombo,
        @NotNull Runnable changeListener,
        @NotNull Supplier<DataSourceDescriptor> testConnectionFactory
    ) {
        super(new BorderLayout(0, 12));
        this.dataSource = dataSource;
        this.driver = dataSource.getDriver();
        this.policyConnection = DBPCompanyPolicy.isPolicyConnection(dataSource);
        this.testConnectionFactory = testConnectionFactory;
        // Every change also updates the network tabs (used or not) and the address rows (Oracle TNS hides some)
        this.changeListener = () -> {
            updateNetworkTabs();
            updateAddressRows();
            updateCompanyPolicy();
            changeListener.run();
        };

        DatabaseURL.Pattern pattern = null;
        String sampleURL = driver.getSampleURL();
        if (!CommonUtils.isEmpty(sampleURL)) {
            try {
                pattern = DatabaseURL.getUrlPattern(sampleURL);
            } catch (DBException e) {
                log.debug("Can't parse the sample URL of " + driver.getName() + " (" + sampleURL + ")", e);
            }
        }
        Set<String> properties = pattern == null ? Collections.emptySet() : pattern.getAvailablePropertyNames();
        // Same rule as GenericConnectionPage.parseSampleURL: without any of these the template can't build a URL
        boolean usable = properties.contains(DBConstants.PROP_HOST) || properties.contains(DBConstants.PROP_DATABASE)
            || properties.contains(DBConstants.PROP_SERVER) || properties.contains(DBConstants.PROP_FOLDER)
            || properties.contains(DBConstants.PROP_FILE);
        this.urlPattern = usable ? pattern : null;
        this.urlProperties = usable ? properties : Collections.emptySet();
        this.urlOnly = !usable;

        serverCombo.setEditable(true);
        serverNameField = (JTextField) serverCombo.getEditor().getEditorComponent();
        for (String server : ConnectionHistory.getServers(driver)) {
            serverCombo.addItem(server);
        }

        DBPAuthModelDescriptor currentAuthModel = driver.isAnonymousAccess() ? null
            : ConnectionAuthModels.detect(driver, dataSource.getConnectionConfiguration());
        authModels = currentAuthModel == null ? List.of() : ConnectionAuthModels.getChoices(driver, currentAuthModel);
        authExtras = ConnectionAuthExtras.create(authModels);
        driverFields = urlOnly ? null : ConnectionDriverFields.create(driver, this.changeListener);
        networkPages = ConnectionNetworkPage.createPages(dataSource, this.changeListener);
        shellCommandsPage = new ConnectionShellCommandsPage(this.changeListener);
        settingsOverrides = new ConnectionSettingsOverrides(dataSource);

        // Properties with a field in the main form are edited there only; without other properties there is no table tab (HANA)
        if (driverFields != null) {
            handledProviderProperties.addAll(driverFields.getHandledProviderProperties());
        }
        for (ConnectionAuthExtras.Extra extra : authExtras) {
            handledProviderProperties.addAll(extra.getHandledProviderProperties());
        }
        DBPPropertyDescriptor[] providerDescriptors = driver.getProviderPropertyDescriptors();
        boolean tableProperties = providerDescriptors != null
            && Arrays.stream(providerDescriptors).anyMatch(descriptor -> !handledProviderProperties.contains(descriptor.getId()));
        providerPropertiesTable = tableProperties ? new ConnectionPropertiesTable(false) : null;

        driverPropertiesTable.addValueListener(this::updateCompanyPolicy);

        add(createMainForm(databaseTypeCombo), BorderLayout.NORTH);
        optionsTabs.addTab(ConnectionMessages.settings_tab_connection_properties, createConnectionPropertiesPage());
        ConnectionDriverFields.OptionsPage driverPage = driverFields == null ? null : driverFields.getOptionsPage();
        if (driverPage != null) {
            optionsTabs.addTab(driverPage.title(), driverPage.page());
        }
        for (ConnectionNetworkPage page : networkPages) {
            optionsTabs.addTab(page.getTitle(), page);
        }
        optionsTabs.addTab(ConnectionMessages.settings_tab_shell_commands, shellCommandsPage);
        optionsTabs.addTab(ConnectionMessages.settings_tab_settings, settingsOverrides);
        optionsTabs.addTab(ConnectionMessages.settings_tab_driver_properties, driverPropertiesTable);
        if (providerPropertiesTable != null) {
            optionsTabs.addTab(ConnectionMessages.settings_tab_provider_properties, providerPropertiesTable);
        }
        if (!urlOnly) {
            optionsTabs.addTab(ConnectionMessages.settings_tab_additional, createAdditionalParametersPage());
        }
        driverPropertiesTable.setSource(null, ConnectionMessages.settings_driver_properties_deferred);
        optionsTabs.addChangeListener(e -> loadDriverPropertiesIfShown());
        // One row of tabs that scrolls: wrapped rows move the selected tab around
        optionsTabs.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
        optionsTabs.setPreferredSize(new Dimension(600, 340));
        optionsTabs.setVisible(false);
        add(optionsTabs, BorderLayout.CENTER);

        loadSettings(isNew, currentAuthModel, providerDescriptors);
        if (policyConnection) {
            Set<Component> free = new HashSet<>(Arrays.asList(databaseTypeCombo, userField, passwordField, savePasswordCheck,
                explorerViewCombo.getParent(), localClientCombo.getParent()));
            for (ConnectionAuthExtras.Extra extra : authExtras) {
                if (extra.isLogin()) {
                    free.addAll(extra.components);
                }
            }
            CompanyPolicyUi.setAllLocked(this, free);
        }
    }

    @NotNull
    DBPDriver getDriver() {
        return driver;
    }

    @NotNull
    String getConnectionName() {
        return nameField.getText().trim();
    }

    /**
     * The typed server name for the server history; {@code null} when this driver has no server name field,
     * the connection is made with a JDBC URL or the driver's own fields replace the hidden server name (Oracle TNS:
     * the field holds only a placeholder, app change #135). Neither for a connection of the company policy: its address is
     * not kept in the user's files.
     */
    @Nullable
    String getServerHistoryEntry() {
        if (policyConnection || isUrlMode() || !urlProperties.contains(DBConstants.PROP_HOST) || (driverFields != null && !driverFields.isGenericAddressUsed())) {
            return null;
        }
        String server = serverNameField.getText().trim();
        return server.isEmpty() ? null : server;
    }

    boolean isOptionsVisible() {
        return optionsTabs.isVisible();
    }

    void setOptionsVisible(boolean visible) {
        optionsTabs.setVisible(visible);
        revalidate();
        loadDriverPropertiesIfShown();
    }

    /**
     * Shows the Connection properties tab with the Auto-commit field focused (the query status line's commit mode
     * segment opens the connection's settings here). The caller sizes the dialog for the shown tabs.
     */
    void focusAutoCommit() {
        setOptionsVisible(true);
        optionsTabs.setSelectedIndex(0);
        autoCommitCombo.requestFocusInWindow();
        autoCommitCombo.scrollRectToVisible(new Rectangle(autoCommitCombo.getSize()));
    }

    /**
     * Shows the Driver Properties tab with the row of one driver property selected (the query window's SQLite extension
     * error opens the connection's settings here). The tab reads the driver's properties when it is first shown, so the
     * row is selected after that read. The caller sizes the dialog for the shown tabs.
     */
    void focusDriverProperty(@NotNull String propertyId) {
        setOptionsVisible(true);
        if (driverPropertiesTable.getSource() != null) {
            optionsTabs.setSelectedComponent(driverPropertiesTable);
            driverPropertiesTable.showProperty(propertyId);
        } else {
            driverPropertyToShow = propertyId;
            optionsTabs.setSelectedComponent(driverPropertiesTable);
        }
    }

    void focusFirstField() {
        JComponent first = policyConnection ? userField
            : urlOnly ? urlField
            : urlProperties.contains(DBConstants.PROP_HOST) ? serverNameField
            : urlProperties.contains(DBConstants.PROP_FILE) || urlProperties.contains(DBConstants.PROP_FOLDER) ? pathField
            : urlProperties.contains(DBConstants.PROP_SERVER) ? serverField
            : databaseField;
        first.requestFocusInWindow();
    }

    /**
     * Returns the problem that prevents saving or testing, or {@code null} when the settings are complete
     * (the mandatory URL template parameters of GenericConnectionPage.isComplete).
     */
    @Nullable
    String validateSettings() {
        return validateSettings(true);
    }

    /**
     * @param databaseRequired a mandatory database must be typed (not for reading the database list)
     */
    @Nullable
    private String validateSettings(boolean databaseRequired) {
        if (policyConnection) {
            // Nothing the user could correct here; connecting tells what is wrong with the address
            return null;
        }
        String problem = validateAddress(databaseRequired);
        if (problem == null) {
            for (ConnectionNetworkPage page : networkPages) {
                problem = page.getErrorMessage();
                if (problem != null) {
                    break;
                }
            }
        }
        return problem;
    }

    /**
     * The address part of {@link #validateSettings}: the URL, the generic fields or the driver's own fields.
     */
    @Nullable
    private String validateAddress(boolean databaseRequired) {
        if (isUrlMode()) {
            return urlField.getText().isBlank() ? ConnectionMessages.settings_enter_url : null;
        }
        if (driverFields != null && !driverFields.isGenericAddressUsed()) {
            return driverFields.validate();
        }
        String[] hostAndPort = getHostAndPort();
        if (!hostAndPort[1].isEmpty() && !hostAndPort[1].chars().allMatch(Character::isDigit)) {
            return ConnectionMessages.settings_port_not_number;
        }
        for (String property : urlPattern.getMandatoryPropertyNames()) {
            String missing = switch (property) {
                case DBConstants.PROP_HOST -> hostAndPort[0].isBlank() ? ConnectionMessages.settings_enter_server_name : null;
                // An empty port is the driver's default port (writeAddress): missing only when the driver has none
                case DBConstants.PROP_PORT -> hostAndPort[1].isBlank() && CommonUtils.isEmpty(driver.getDefaultPort())
                    ? ConnectionMessages.settings_enter_port : null;
                case DBConstants.PROP_DATABASE -> databaseRequired && databaseField.getText().isBlank() ? ConnectionMessages.settings_enter_database : null;
                case DBConstants.PROP_SERVER -> serverField.getText().isBlank() ? ConnectionMessages.settings_enter_server : null;
                case DBConstants.PROP_FILE -> pathField.getText().isBlank() ? ConnectionMessages.settings_enter_file : null;
                case DBConstants.PROP_FOLDER -> pathField.getText().isBlank() ? ConnectionMessages.settings_enter_folder : null;
                default -> null;
            };
            if (missing != null) {
                return missing;
            }
        }
        return driverFields == null ? null : driverFields.validate();
    }

    /**
     * The login typed in the form while "Remember password" is off: {@link #saveSettings} does not write that password,
     * so the dialog hands it to its own connect only ({@code DataSourceDescriptor.setConnectCredentials}).
     *
     * @return null when the auth model has no password, the password is remembered, or none was typed (connecting asks)
     */
    @Nullable
    DBPAuthInfo getUnsavedCredentials() {
        DBPAuthModelDescriptor authModel = getSelectedAuthModel();
        if (authModel == null) {
            return null;
        }
        ConnectionAuthModels.Fields fields = ConnectionAuthModels.getFields(authModel);
        if (fields.passwordLabel() == null || savePasswordCheck.isSelected()) {
            return null;
        }
        // Trimmed as saveSettings trims a remembered one
        String password = GeneralUtils.trimAllWhitespaces(new String(passwordField.getPassword()));
        if (password.isEmpty()) {
            return null;
        }
        String userName = fields.userLabel() == null ? null : GeneralUtils.trimAllWhitespaces(userField.getText());
        return new DBPAuthInfo(userName, password, false);
    }

    /**
     * Writes the form into a connection.
     *
     * @param forTest a temporary copy for "Test Connection": the password is kept even if it is not saved,
     *                as SWT's native authentication does for temporary connections
     */
    void saveSettings(@NotNull DataSourceDescriptor target, boolean forTest) {
        if (policyConnection) {
            DBPAuthModelDescriptor loginModel = getSelectedAuthModel();
            if (loginModel != null) {
                saveLogin(target, loginModel, forTest);
                for (ConnectionAuthExtras.Extra extra : authExtras) {
                    if (extra.model == loginModel && extra.isLogin()) {
                        extra.saveSettings(target);
                    }
                }
            }
            saveLocalClient(target.getConnectionConfiguration());
            target.setNavigatorSettings(navigatorSettings);
            return;
        }
        driverPropertiesTable.stopEditing();
        if (providerPropertiesTable != null) {
            providerPropertiesTable.stopEditing();
        }
        DBPConnectionConfiguration configuration = target.getConnectionConfiguration();
        boolean urlMode = isUrlMode();
        configuration.setConfigurationType(urlMode ? DBPDriverConfigurationType.URL : DBPDriverConfigurationType.MANUAL);
        if (urlMode) {
            writeAddressFromUrl(configuration);
        } else {
            writeAddress(configuration);
        }

        DBPAuthModelDescriptor authModel = getSelectedAuthModel();
        if (authModel != null) {
            configuration.setAuthModelId(authModel.getId());
            saveLogin(target, authModel, forTest);
        }

        writeDriverProperties(configuration);
        PropertySourceCustom providerProperties = providerPropertiesTable == null ? null : providerPropertiesTable.getSource();
        if (providerProperties != null) {
            // Only the listed provider properties: other ones belong to other settings (e.g. authentication)
            Map<String, Object> values = providerProperties.getPropertyValues();
            for (DBPPropertyDescriptor property : providerProperties.getProperties()) {
                Object value = values.get(property.getId());
                if (value == null || CommonUtils.toString(value).isEmpty()) {
                    configuration.removeProviderProperty(property.getId());
                } else {
                    configuration.setProviderProperty(property.getId(), CommonUtils.toString(value));
                }
            }
        }
        // After the property tables: the main form's fields win over the same properties in the tables
        if (driverFields != null) {
            driverFields.saveSettings(configuration, urlMode);
        }
        for (ConnectionAuthExtras.Extra extra : authExtras) {
            if (extra.model == authModel) {
                extra.saveSettings(target);
            } else {
                extra.resetSettings(target);
            }
        }
        // The URL is built after the driver's fields: some providers build it from provider properties (Oracle)
        writeUrl(configuration, urlMode);
        saveConnectionProperties(target);
        saveNetworkProfile(configuration);
        for (ConnectionNetworkPage page : networkPages) {
            page.saveSettings(target);
        }
        shellCommandsPage.saveSettings(target);
        settingsOverrides.saveSettings(target);
    }

    private void saveLogin(@NotNull DataSourceDescriptor target, @NotNull DBPAuthModelDescriptor authModel, boolean forTest) {
        DBPConnectionConfiguration configuration = target.getConnectionConfiguration();
        ConnectionAuthModels.Fields fields = ConnectionAuthModels.getFields(authModel);
        // Same as DatabaseNativeAuthModelConfigurator.saveSettings: fields the model has no use for are not written
        if (fields.userLabel() != null) {
            configuration.setUserName(GeneralUtils.trimAllWhitespaces(userField.getText()));
        }
        if (fields.passwordLabel() != null) {
            boolean savePassword = forTest || savePasswordCheck.isSelected();
            configuration.setUserPassword(savePassword ? GeneralUtils.trimAllWhitespaces(new String(passwordField.getPassword())) : null);
            target.setSavePassword(savePassword);
            if (!savePassword) {
                // Also the password properties of the auth model, as EditConnectionWizard.saveSettings does
                target.resetPassword();
            }
        } else if (fields.managed()) {
            configuration.setUserPassword(null);
        }
    }

    private void saveLocalClient(@NotNull DBPConnectionConfiguration configuration) {
        if (NativeBackupRestore.hasNativeClients(driver)) {
            // The client home the native tool handlers read (SWT NativeClientConfigDialog stores the same value)
            configuration.setClientHomeId(CommonUtils.nullIfEmpty((String) localClientCombo.getSelectedItem()));
        }
    }

    private void writeDriverProperties(@NotNull DBPConnectionConfiguration configuration) {
        PropertySourceCustom driverProperties = driverPropertiesTable.getSource();
        if (driverProperties != null) {
            // Same as DriverPropertiesDialogPage.savePropertyValues
            Map<String, String> properties = configuration.getProperties();
            properties.clear();
            for (Map.Entry<String, Object> entry : driverProperties.getPropertyValues().entrySet()) {
                String name = CommonUtils.toString(entry.getKey());
                if (!name.isEmpty() && entry.getValue() != null) {
                    properties.put(name, CommonUtils.toString(entry.getValue()));
                }
            }
        }
    }

    private void writeUrl(@NotNull DBPConnectionConfiguration configuration, boolean urlMode) {
        if (urlMode) {
            configuration.setUrl(urlField.getText().trim());
        } else {
            try {
                configuration.setUrl(driver.getConnectionURL(configuration));
            } catch (DBException e) {
                // Regenerated from the template when connecting, as in ConnectionPageAbstract.saveConnectionURL
                configuration.setUrl(null);
            }
        }
    }

    /**
     * Keys of the connection's preference store that the model reads at each operation, so that a change of them
     * needs no reconnect: the query window session and the settings pages applied without reconnect.
     */
    @NotNull
    Set<String> getPreferencesAppliedWithoutReconnect() {
        Set<String> keys = new HashSet<>(settingsOverrides.getKeysAppliedWithoutReconnect());
        keys.add(QueryWindowContext.PREF_SEPARATE_CONNECTION);
        return keys;
    }

    /**
     * The network handlers the connection uses ("SSH, SSL"), or {@code null} when none.
     */
    @Nullable
    String getNetworkSummary() {
        List<String> used = new ArrayList<>();
        for (ConnectionNetworkPage page : networkPages) {
            String usage = page.describeUsage();
            if (usage != null) {
                used.add(usage);
            }
        }
        return used.isEmpty() ? null : String.join(", ", used); //$NON-NLS-1$
    }

    /**
     * Hides the server name and database rows when the driver's own fields replace them (Oracle TNS).
     */
    private void updateAddressRows() {
        boolean generic = driverFields == null || driverFields.isGenericAddressUsed();
        for (JComponent component : new JComponent[]{serverNameLabel, serverCombo, databaseLabel, databaseRow}) {
            if (component != null) {
                component.setVisible(generic);
            }
        }
    }

    /**
     * A check mark on the tabs of the handlers the connection uses, and on Shell Commands when an event runs a command.
     */
    private void updateNetworkTabs() {
        if (networkPages == null || shellCommandsPage == null) {
            // Called while the panel is being built
            return;
        }
        for (ConnectionNetworkPage page : networkPages) {
            int index = optionsTabs.indexOfComponent(page);
            if (index >= 0) {
                optionsTabs.setIconAt(index, page.isHandlerEnabled() ? UiIcons.get("check") : null); //$NON-NLS-1$
            }
        }
        int index = optionsTabs.indexOfComponent(shellCommandsPage);
        if (index >= 0) {
            optionsTabs.setIconAt(index, shellCommandsPage.isUsed() ? UiIcons.get("check") : null); //$NON-NLS-1$
        }
    }

    //////////////////////////////////////////////////////////
    // Network profile

    /**
     * A network profile that the connection names and that is not there, or whose file could not be read.
     */
    private record MissingProfile(@NotNull String name, boolean unread) {
    }

    /**
     * The network profile combo (none, the global and the project's profiles) and "Manage…" ({@link NetworkProfilesDialog}).
     * Choosing a profile reloads the handler tabs: the handlers the profile turns on come from the profile
     * (ConnectionPageSettings.selectProfile).
     */
    @NotNull
    private JComponent createNetworkProfileRow() {
        profileCombo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                Object text = value instanceof DBWNetworkProfile profile
                    ? profile.getProject() == null ? NLS.bind(ConnectionMessages.profiles_global_item, profile.getProfileName()) : profile.getProfileName()
                    : value instanceof MissingProfile missing
                    ? NLS.bind(missing.unread() ? ConnectionMessages.profiles_unread_item : ConnectionMessages.profiles_missing_item, missing.name())
                    : value;
                return super.getListCellRendererComponent(list, text, index, isSelected, cellHasFocus);
            }
        });
        profileCombo.setToolTipText(ConnectionMessages.profiles_connection_tip);
        profileCombo.addActionListener(e -> {
            if (!loading) {
                DBWNetworkProfile profile = getSelectedProfile();
                for (ConnectionNetworkPage page : networkPages) {
                    page.loadSettings(dataSource, profile);
                }
                changeListener.run();
            }
        });
        JButton manageButton = new JButton(ConnectionMessages.profiles_manage);
        manageButton.addActionListener(e -> {
            DBWNetworkProfile selected = getSelectedProfile();
            if (NetworkProfilesDialog.open(this, dataSource.getProject())) {
                // The managers now hold new profile objects: select the same profile by name
                Object again = profileCombo.getSelectedItem() instanceof MissingProfile ? getSavedProfile() : selected == null ? null
                    : dataSource.getRegistry().getNetworkProfiles().getProfile(selected.getProfileSource(), selected.getProfileName());
                fillNetworkProfiles(again);
                for (ConnectionNetworkPage page : networkPages) {
                    page.loadSettings(dataSource, getSelectedProfile());
                }
                changeListener.run();
            }
        });
        JPanel panel = new JPanel(new BorderLayout(6, 0));
        panel.add(profileCombo, BorderLayout.CENTER);
        panel.add(manageButton, BorderLayout.EAST);
        return panel;
    }

    /**
     * The network profile the connection has, or its name when the profile is not there; {@code null} for none.
     */
    @Nullable
    private Object getSavedProfile() {
        DBWNetworkProfile profile = ConnectionNetworkPage.getActiveProfile(dataSource);
        String name = dataSource.getConnectionConfiguration().getConfigProfileName();
        return profile != null || CommonUtils.isEmpty(name) ? profile
            : new MissingProfile(name, dataSource.getRegistry().getNetworkProfiles().getReadError() != null);
    }

    private void fillNetworkProfiles(@Nullable Object selected) {
        boolean wasLoading = loading;
        loading = true;
        try {
            profileCombo.removeAllItems();
            profileCombo.addItem(ConnectionMessages.profiles_none);
            for (DBWNetworkProfile profile : dataSource.getRegistry().getNetworkProfiles().getAllProfiles()) {
                profileCombo.addItem(profile);
            }
            if (selected != null && ((DefaultComboBoxModel<Object>) profileCombo.getModel()).getIndexOf(selected) < 0) {
                // A profile of another source (not listed) or one that is not there: kept as it is
                profileCombo.addItem(selected);
            }
            profileCombo.setSelectedItem(selected == null ? ConnectionMessages.profiles_none : selected);
        } finally {
            loading = wasLoading;
        }
    }

    @Nullable
    private DBWNetworkProfile getSelectedProfile() {
        return profileCombo.getSelectedItem() instanceof DBWNetworkProfile profile ? profile : null;
    }

    /**
     * The chosen network profile (ConnectionPageSettings.saveSettings); an unchanged choice is not written again, so that
     * an unchanged connection stays equal.
     */
    private void saveNetworkProfile(@NotNull DBPConnectionConfiguration configuration) {
        if (profileCombo.getSelectedItem() instanceof MissingProfile) {
            // Without the name of the missing profile the connection would open past its tunnel
            return;
        }
        DBWNetworkProfile selected = getSelectedProfile();
        boolean same = selected == null
            ? CommonUtils.isEmpty(configuration.getConfigProfileName())
            : CommonUtils.equalObjects(configuration.getConfigProfileName(), selected.getProfileId())
                && CommonUtils.equalObjects(configuration.getConfigProfileSource(), selected.getProfileSource());
        if (!same) {
            configuration.setConfigProfile(selected);
        }
    }

    //////////////////////////////////////////////////////////
    // Main form

    @NotNull
    private JComponent createMainForm(@NotNull JComponent databaseTypeCombo) {
        FormBuilder form = new FormBuilder();
        form.addRow(ConnectionMessages.settings_database_type, databaseTypeCombo);
        if (driverFields != null) {
            driverFields.addLeadingRows(form);
        }

        if (urlProperties.contains(DBConstants.PROP_HOST)) {
            serverNameField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT,
                urlProperties.contains(DBConstants.PROP_PORT) ? ConnectionMessages.settings_server_placeholder_port : ConnectionMessages.settings_server_placeholder);
            serverCombo.setToolTipText(urlProperties.contains(DBConstants.PROP_PORT)
                ? NLS.bind(ConnectionMessages.settings_server_tip_port, CommonUtils.notEmpty(driver.getDefaultPort()))
                : ConnectionMessages.settings_server_tip);
            form.addRow(serverNameLabel, serverCombo);
            manualComponents.add(serverCombo);
        }
        if (urlProperties.contains(DBConstants.PROP_SERVER)) {
            form.addRow(urlProperties.contains(DBConstants.PROP_HOST) ? ConnectionMessages.settings_server_instance : ConnectionMessages.settings_server_name, serverField);
            manualComponents.add(serverField);
        }
        if (urlProperties.contains(DBConstants.PROP_DATABASE)) {
            // An empty field means the login's default database only where the driver has no default database of its own
            // (SQL Server, MySQL; PostgreSQL fills in postgres)
            ConnectionDatabaseList databaseList = ServerDatabaseNames.isSupported(driver)
                ? new ConnectionDatabaseList(databaseField, createDatabaseListSource(), CommonUtils.isEmpty(driver.getDefaultDatabase())
                    ? ConnectionMessages.settings_database_list_tip_optional : ConnectionMessages.settings_database_list_tip)
                : null;
            if (databaseList != null) {
                databaseRow = databaseList.getCombo();
            } else {
                databaseRow = driverFields == null ? databaseField : driverFields.decorateDatabaseField(databaseField);
            }
            form.addRow(databaseLabel, databaseRow);
            if (databaseList != null) {
                form.addRow((JLabel) null, databaseList.getStatusLine());
            }
            manualComponents.add(databaseField);
        }
        if (urlProperties.contains(DBConstants.PROP_FILE) || urlProperties.contains(DBConstants.PROP_FOLDER)) {
            boolean folder = !urlProperties.contains(DBConstants.PROP_FILE);
            JButton browseButton = new JButton(ConnectionMessages.common_browse);
            browseButton.addActionListener(e -> browsePath(folder));
            JPanel pathPanel = new JPanel(new BorderLayout(6, 0));
            pathPanel.add(pathField, BorderLayout.CENTER);
            pathPanel.add(browseButton, BorderLayout.EAST);
            form.addRow(folder ? ConnectionMessages.settings_folder : ConnectionMessages.settings_file, pathPanel);
            manualComponents.add(pathField);
            manualComponents.add(browseButton);
        }
        if (urlOnly) {
            form.addRow(ConnectionMessages.settings_jdbc_url, urlField);
        }
        if (driverFields != null) {
            driverFields.addAddressRows(form);
        }

        if (!authModels.isEmpty()) {
            form.addGroupGap();
            if (authModels.size() > 1) {
                for (DBPAuthModelDescriptor model : authModels) {
                    authCombo.addItem(model);
                }
                authCombo.setRenderer(new DefaultListCellRenderer() {
                    @Override
                    public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                        super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                        if (value instanceof DBPAuthModelDescriptor model) {
                            setText(model.getName());
                            setToolTipText(model.getDescription());
                        }
                        return this;
                    }
                });
                authCombo.addActionListener(e -> authModelChanged());
                form.addRow(ConnectionMessages.settings_authentication, authCombo);
            }
            form.addRow(userLabel, userField);
            form.addRow(passwordLabel, passwordField);
            form.addRow((JLabel) null, savePasswordCheck);
            for (ConnectionAuthExtras.Extra extra : authExtras) {
                extra.addRows(form);
            }
        }
        if (driverFields != null) {
            driverFields.addSecurityRows(form);
        }

        form.addGroupGap();
        nameField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, ConnectionMessages.settings_connection_name_placeholder);
        form.addRow(ConnectionMessages.settings_connection_name, nameField);

        DocumentListener listener = new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                fieldChanged(e);
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                fieldChanged(e);
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                fieldChanged(e);
            }
        };
        for (JTextField field : List.of(urlField, serverNameField, serverField, databaseField, pathField, userField, defaultCatalogField)) {
            field.getDocument().addDocumentListener(listener);
        }
        return form.getPanel();
    }

    @Nullable
    private DBPAuthModelDescriptor getSelectedAuthModel() {
        if (authModels.isEmpty()) {
            return null;
        }
        return authModels.size() > 1 ? (DBPAuthModelDescriptor) authCombo.getSelectedItem() : authModels.getFirst();
    }

    /**
     * Shows the login and password fields the selected auth model uses.
     */
    private void authModelChanged() {
        DBPAuthModelDescriptor model = getSelectedAuthModel();
        if (model == null) {
            return;
        }
        authCombo.setToolTipText(model.getDescription());
        ConnectionAuthModels.Fields fields = ConnectionAuthModels.getFields(model);
        boolean user = fields.userLabel() != null;
        boolean password = fields.passwordLabel() != null;
        userLabel.setText(user ? fields.userLabel() : ConnectionMessages.settings_login);
        passwordLabel.setText(password ? fields.passwordLabel() : ConnectionMessages.settings_password);
        userLabel.setVisible(user);
        userField.setVisible(user);
        passwordLabel.setVisible(password);
        passwordField.setVisible(password);
        savePasswordCheck.setVisible(password);
        for (ConnectionAuthExtras.Extra extra : authExtras) {
            extra.setVisible(extra.model == model);
        }
        revalidate();
        repaint();
        if (!loading) {
            changeListener.run();
            if (SwingUtilities.getWindowAncestor(this) instanceof ConnectionDialog dialog) {
                // Rows were shown or hidden
                dialog.fitToContent();
            }
        }
    }

    //////////////////////////////////////////////////////////
    // Options pages

    @NotNull
    private JComponent createConnectionPropertiesPage() {
        for (DBPConnectionType type : DataSourceProviderRegistry.getInstance().getConnectionTypes()) {
            connectionTypeCombo.addItem(type);
        }
        connectionTypeCombo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value instanceof DBPConnectionType type) {
                    setText(type.getName());
                    setToolTipText(type.getDescription());
                    setIcon(new ColorSwatch(ConnectionColors.getTypeColor(type)));
                }
                return this;
            }
        });
        connectionTypeCombo.addActionListener(e -> {
            if (!loading && connectionTypeCombo.getSelectedItem() instanceof DBPConnectionType type) {
                // The connection type's defaults, as ConnectionPageInitialization does when the type changes
                closeIdleCheck.setSelected(type.isAutoCloseConnections());
                closeIdleSpinner.setValue(type.getCloseIdleConnectionPeriod());
                closeIdleSpinner.setEnabled(closeIdleCheck.isSelected());
                // The reminder follows the new type; the automatic rollback stays the user's own choice
                idleTxnRemindCheck.setSelected(type.isAutoCloseTransactions());
                idleTxnPeriodSpinner.setValue(toMinutes(type.getCloseIdleTransactionPeriod()));
                updateIdleTransactionFields();
                updateReadOnlyByType();
            }
            updateColorButton();
            updateRestrictionsButton();
            updateAutoCommitLock();
        });
        readOnlyCheck.addActionListener(e -> readOnlySetByType = false);
        closeIdleCheck.addActionListener(e -> closeIdleSpinner.setEnabled(closeIdleCheck.isSelected()));
        closeIdleCheck.setToolTipText(ConnectionMessages.settings_close_idle_tip);
        closeIdleSpinner.setToolTipText(ConnectionMessages.settings_close_idle_tip);
        idleTxnRemindCheck.addActionListener(e -> updateIdleTransactionFields());
        idleTxnRollbackCheck.addActionListener(e -> updateIdleTransactionFields());
        idleTxnRemindCheck.setToolTipText(ConnectionMessages.settings_idle_txn_remind_tip);
        idleTxnPeriodSpinner.setToolTipText(ConnectionMessages.settings_idle_txn_remind_tip);
        idleTxnRollbackWarning.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.status.warningForeground"); //$NON-NLS-1$
        for (JSpinner spinner : List.of(keepAliveSpinner, closeIdleSpinner, idleTxnPeriodSpinner)) {
            // Seconds without digit grouping
            JSpinner.NumberEditor editor = new JSpinner.NumberEditor(spinner, "#"); //$NON-NLS-1$
            editor.getTextField().setColumns(7);
            spinner.setEditor(editor);
        }
        defaultCatalogField.setToolTipText(ConnectionMessages.settings_default_database_tip);
        defaultSchemaField.setToolTipText(ConnectionMessages.settings_default_schema_tip);
        keepAliveSpinner.setToolTipText(ConnectionMessages.settings_keep_alive_tip);

        FormBuilder form = new FormBuilder();
        descriptionField.setToolTipText(ConnectionMessages.settings_description_tip);
        form.addRow(ConnectionMessages.settings_description, descriptionField);
        form.addRow(ConnectionMessages.settings_connection_type, connectionTypeCombo);
        if (!networkPages.isEmpty() || !CommonUtils.isEmpty(dataSource.getConnectionConfiguration().getConfigProfileName())) {
            // Also without network pages: an imported connection may name a profile, and does not open while it is not there
            form.addRow(ConnectionMessages.profiles_connection, createNetworkProfileRow());
        }
        form.addRow(ConnectionMessages.settings_auto_commit, autoCommitCombo);
        isolationCombo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value instanceof DBPTransactionIsolation level) {
                    setText(level.getTitle());
                }
                return this;
            }
        });
        isolationCombo.setToolTipText(ConnectionMessages.settings_isolation_tip);
        form.addRow(ConnectionMessages.settings_isolation, isolationCombo);
        separateConnectionCombo.setToolTipText(ConnectionMessages.settings_separate_connection_tip);
        form.addRow(ConnectionMessages.settings_separate_connection, separateConnectionCombo);
        form.addRow(ConnectionMessages.settings_default_database, defaultCatalogField);
        form.addRow(ConnectionMessages.settings_default_schema, defaultSchemaField);
        form.addRow((JLabel) null, readOnlyCheck);
        restrictionsButton.setToolTipText(ConnectionMessages.settings_restrictions_tip);
        restrictionsButton.addActionListener(e -> {
            if (connectionTypeCombo.getSelectedItem() instanceof DBPConnectionType type) {
                List<DBPDataSourcePermission> edited = ConnectionRestrictionsDialog.edit(this, restrictions, type);
                if (edited != null) {
                    restrictions = new ArrayList<>(edited);
                    updateRestrictionsButton();
                }
            }
        });
        form.addRow(ConnectionMessages.settings_restrictions, leftAligned(restrictionsButton));
        form.addRow(ConnectionMessages.settings_explorer_view, createExplorerViewRow());
        JPanel colorPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        colorPanel.add(customColorCheck);
        colorPanel.add(Box.createHorizontalStrut(6));
        colorPanel.add(colorButton);
        customColorCheck.setToolTipText(ConnectionMessages.settings_custom_color_tip);
        customColorCheck.addActionListener(e -> {
            if (customColorCheck.isSelected() && customColor == null) {
                chooseColor();
            }
            updateColorButton();
        });
        colorButton.addActionListener(e -> chooseColor());
        form.addRow(ConnectionMessages.settings_color, colorPanel);
        bootstrapButton.setToolTipText(ConnectionMessages.bootstrap_hint);
        bootstrapButton.addActionListener(e -> {
            BootstrapQueriesDialog dialog = BootstrapQueriesDialog.edit(this, bootstrapQueries, ignoreBootstrapErrors);
            if (dialog != null) {
                bootstrapQueries = dialog.getQueries();
                ignoreBootstrapErrors = dialog.isIgnoreErrors();
                updateBootstrapButton();
            }
        });
        form.addRow(ConnectionMessages.settings_bootstrap, leftAligned(bootstrapButton));
        if (NativeBackupRestore.hasNativeClients(driver)) {
            form.addRow(ConnectionMessages.settings_local_client, createLocalClientField());
        }
        form.addGroupGap();
        form.addRow(ConnectionMessages.settings_keep_alive, leftAligned(keepAliveSpinner));
        JPanel closeIdlePanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        closeIdlePanel.add(closeIdleCheck);
        closeIdlePanel.add(Box.createHorizontalStrut(6));
        closeIdlePanel.add(closeIdleSpinner);
        form.addRow((JLabel) null, closeIdlePanel);
        JPanel idleTxnPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        idleTxnPanel.add(idleTxnRemindCheck);
        idleTxnPanel.add(Box.createHorizontalStrut(6));
        idleTxnPanel.add(idleTxnPeriodSpinner);
        form.addRow((JLabel) null, idleTxnPanel);
        form.addRow((JLabel) null, idleTxnRollbackCheck);
        form.addRow((JLabel) null, idleTxnRollbackWarning);
        form.addFiller();
        JPanel page = form.getPanel();
        page.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        return new JScrollPane(page, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
    }

    @NotNull
    private JComponent createAdditionalParametersPage() {
        ButtonGroup modeGroup = new ButtonGroup();
        modeGroup.add(hostModeRadio);
        modeGroup.add(urlModeRadio);
        hostModeRadio.addActionListener(e -> modeChanged());
        urlModeRadio.addActionListener(e -> modeChanged());

        FormBuilder form = new FormBuilder();
        form.addRow(ConnectionMessages.settings_connect_with, hostModeRadio);
        form.addRow((JLabel) null, urlModeRadio);
        form.addRow(ConnectionMessages.settings_jdbc_url, urlField);
        // Wraps at spaces only (an HTML label broke Korean words and cut its last line). It asks for no more than the field
        // column at the dialog's minimum width (520), so it never sets the dialog's width.
        JTextArea note = new WrappingNote(ConnectionMessages.settings_url_note, 370);
        note.setForeground(ConnectionDialog.getThemeColor("Chromite.secondaryForeground", "Label.disabledForeground", Color.GRAY)); //$NON-NLS-1$ //$NON-NLS-2$
        form.addRow((JLabel) null, note);
        form.addFiller();
        JPanel page = form.getPanel();
        page.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        return page;
    }

    private void loadSettings(boolean isNew, @Nullable DBPAuthModelDescriptor currentAuthModel, @Nullable DBPPropertyDescriptor[] providerDescriptors) {
        loading = true;
        try {
            DBPConnectionConfiguration configuration = dataSource.getConnectionConfiguration();
            nameField.setText(isNew ? "" : dataSource.getName());
            // Defaults of GenericConnectionPage.loadSettings; a new connection starts with the last server used with the driver
            String host = configuration.getHostName();
            String port = configuration.getHostPort();
            if (isNew && CommonUtils.isEmpty(host)) {
                List<String> history = ConnectionHistory.getServers(driver);
                if (!history.isEmpty()) {
                    String[] hostAndPort = splitServerName(history.getFirst(), urlProperties.contains(DBConstants.PROP_PORT));
                    host = hostAndPort[0];
                    port = hostAndPort[1];
                }
            }
            if (CommonUtils.isEmpty(host)) {
                host = CommonUtils.toString(driver.getDefaultHost(), DBConstants.HOST_LOCALHOST);
            }
            if (isNew && CommonUtils.isEmpty(port)) {
                port = driver.getDefaultPort();
            }
            serverNameField.setText(formatServerName(host, port));
            serverField.setText(isNew && CommonUtils.isEmpty(configuration.getServerName())
                ? CommonUtils.notEmpty(driver.getDefaultServer()) : CommonUtils.notEmpty(configuration.getServerName()));
            databaseField.setText(isNew && CommonUtils.isEmpty(configuration.getDatabaseName())
                ? CommonUtils.notEmpty(driver.getDefaultDatabase()) : CommonUtils.notEmpty(configuration.getDatabaseName()));
            pathField.setText(CommonUtils.notEmpty(configuration.getDatabaseName()));
            // ConnectionPageWithAuth: a new connection starts with the driver's default user
            userField.setText(isNew && CommonUtils.isEmpty(configuration.getUserName())
                ? CommonUtils.notEmpty(driver.getDefaultUser()) : CommonUtils.notEmpty(configuration.getUserName()));
            passwordField.setText(CommonUtils.notEmpty(configuration.getUserPassword()));
            savePasswordCheck.setSelected(dataSource.isSavePassword());
            if (currentAuthModel != null && authModels.size() > 1) {
                authCombo.setSelectedItem(currentAuthModel);
            }

            boolean urlMode = urlOnly || configuration.getConfigurationType() == DBPDriverConfigurationType.URL;
            hostModeRadio.setSelected(!urlMode);
            urlModeRadio.setSelected(urlMode);
            if (urlMode) {
                String url = configuration.getUrl();
                if (CommonUtils.isEmpty(url) && urlOnly && isNew) {
                    url = driver.getSampleURL();
                }
                urlField.setText(CommonUtils.notEmpty(url));
            }

            if (providerPropertiesTable != null && providerDescriptors != null) {
                List<DBPPropertyDescriptor> descriptors = new ArrayList<>(List.of(providerDescriptors));
                descriptors.removeIf(descriptor -> handledProviderProperties.contains(descriptor.getId()));
                Map<String, Object> providerValues = new HashMap<>(configuration.getProviderProperties());
                if (isNew) {
                    PostgreSQLOptionsPage.seedNewConnection(driver, providerValues);
                }
                providerPropertiesTable.setSource(new PropertySourceCustom(descriptors, providerValues), null);
            }
            loadConnectionProperties(configuration);
            if (driverFields != null) {
                driverFields.loadSettings(dataSource, isNew);
            }
            for (ConnectionAuthExtras.Extra extra : authExtras) {
                extra.loadSettings(dataSource);
            }
            for (ConnectionNetworkPage page : networkPages) {
                page.loadSettings(dataSource);
            }
            shellCommandsPage.loadSettings(dataSource);
            fillNetworkProfiles(getSavedProfile());
        } finally {
            loading = false;
        }
        authModelChanged();
        modeChanged();
        updateNetworkTabs();
        updateAddressRows();
    }

    /**
     * For a connection that is not saved yet: from now on the read-only box follows the option of the chosen type
     * ({@link DBPConnectionType#isNewConnectionsReadOnly()}). A saved connection never does.
     *
     * @param rebuilt   the form was built again from what was entered: the box stays as it is
     * @param setByType {@link #isReadOnlySetByType()} of the form this one replaces, when rebuilt
     */
    void followTypeReadOnly(boolean rebuilt, boolean setByType) {
        readOnlyFollowsType = true;
        if (rebuilt) {
            readOnlySetByType = setByType;
        } else {
            updateReadOnlyByType();
        }
    }

    boolean isReadOnlySetByType() {
        return readOnlySetByType;
    }

    /**
     * Shows and locks what the company policy forces on the address entered so far.
     */
    private void updateCompanyPolicy() {
        if (loading || !DBPCompanyPolicy.getCurrent().isJudging()) {
            return;
        }
        DBPConnectionConfiguration entered = new DBPConnectionConfiguration(dataSource.getConnectionConfiguration());
        boolean urlMode = isUrlMode();
        if (urlMode) {
            writeAddressFromUrl(entered);
        } else {
            writeAddress(entered);
        }
        writeDriverProperties(entered);
        if (driverFields != null) {
            driverFields.saveSettings(entered, urlMode);
        }
        writeUrl(entered, urlMode);
        saveNetworkProfile(entered);
        for (ConnectionNetworkPage page : networkPages) {
            page.saveSettings(dataSource, entered);
        }
        entered.getBootstrap().setDefaultCatalogName(CommonUtils.nullIfEmpty(defaultCatalogField.getText().trim()));
        DBPCompanyPolicy.Verdict verdict = DBPCompanyPolicy.getCurrent().judge(dataSource, driver, entered);
        if (verdict.equals(policyVerdict)) {
            return;
        }
        // The type's defaults are for a type the user chooses
        loading = true;
        try {
            if (policyVerdict.typeId() != null) {
                connectionTypeCombo.setSelectedItem(ownType);
            }
            if (policyVerdict.readOnly()) {
                readOnlyCheck.setSelected(ownReadOnly);
            }
            policyVerdict = verdict;
            if (verdict.typeId() != null) {
                ownType = (DBPConnectionType) connectionTypeCombo.getSelectedItem();
                connectionTypeCombo.setSelectedItem(DataSourceProviderRegistry.getInstance().getConnectionType(verdict.typeId(), ownType));
            }
            ownReadOnly = readOnlyCheck.isSelected();
            updateReadOnlyByType();
            if (verdict.readOnly()) {
                readOnlyCheck.setSelected(true);
            }
        } finally {
            loading = false;
        }
        connectionTypeCombo.setEnabled(true);
        CompanyPolicyUi.setLocked(connectionTypeCombo, verdict.typeId() != null);
        readOnlyCheck.setEnabled(true);
        CompanyPolicyUi.setLocked(readOnlyCheck, verdict.readOnly());
    }

    /**
     * Shows manual commit, locked, while the company policy turns auto-commit off for the type.
     */
    private void updateAutoCommitLock() {
        boolean locked = connectionTypeCombo.getSelectedItem() instanceof DBPConnectionType type && type.isAutocommitOffByPolicy();
        if (locked == (ownAutoCommit >= 0)) {
            return;
        }
        int own = ownAutoCommit;
        ownAutoCommit = locked ? autoCommitCombo.getSelectedIndex() : -1;
        autoCommitCombo.setSelectedIndex(locked ? 2 : own);
        autoCommitCombo.setEnabled(true);
        CompanyPolicyUi.setLocked(autoCommitCombo, locked);
    }

    private void updateReadOnlyByType() {
        if (!readOnlyFollowsType || !(connectionTypeCombo.getSelectedItem() instanceof DBPConnectionType type)) {
            return;
        }
        boolean readOnly = policyVerdict.readOnly() ? ownReadOnly : readOnlyCheck.isSelected();
        if (type.isNewConnectionsReadOnly() != readOnly && (type.isNewConnectionsReadOnly() || readOnlySetByType)) {
            readOnlySetByType = type.isNewConnectionsReadOnly();
            ownReadOnly = readOnlySetByType;
            readOnlyCheck.setSelected(readOnlySetByType || policyVerdict.readOnly());
        }
    }

    /**
     * Connection type, transactions (auto-commit, isolation level) and keep-alive, as ConnectionPageGeneral and
     * ConnectionPageInitialization load them.
     */
    private void loadConnectionProperties(@NotNull DBPConnectionConfiguration configuration) {
        descriptionField.setText(CommonUtils.notEmpty(dataSource.getDescription()));
        DBPConnectionType type = configuration.getOwnConnectionType();
        if (((DefaultComboBoxModel<DBPConnectionType>) connectionTypeCombo.getModel()).getIndexOf(type) < 0) {
            connectionTypeCombo.addItem(type);
        }
        connectionTypeCombo.setSelectedItem(type);
        Boolean autoCommit = configuration.getBootstrap().getDefaultAutoCommit();
        // The chosen type may have locked the list before it had the connection's value
        ownAutoCommit = -1;
        autoCommitCombo.setSelectedIndex(autoCommit == null ? 0 : autoCommit ? 1 : 2);
        updateAutoCommitLock();
        loadIsolationLevels(configuration.getBootstrap().getDefaultTransactionIsolation());
        // The connection's own value only; without one the Options setting applies
        DBPPreferenceStore preferences = dataSource.getPreferenceStore();
        ModelPreferences.SeparateConnectionBehavior separate = preferences.contains(QueryWindowContext.PREF_SEPARATE_CONNECTION)
            ? ModelPreferences.SeparateConnectionBehavior.parse(preferences.getString(QueryWindowContext.PREF_SEPARATE_CONNECTION)) : null;
        separateConnectionCombo.setSelectedIndex(separate == ModelPreferences.SeparateConnectionBehavior.ALWAYS ? 1
            : separate == ModelPreferences.SeparateConnectionBehavior.NEVER ? 2 : 0);
        defaultCatalogField.setText(CommonUtils.notEmpty(configuration.getBootstrap().getDefaultCatalogName()));
        defaultSchemaField.setText(CommonUtils.notEmpty(configuration.getBootstrap().getDefaultSchemaName()));
        readOnlyCheck.setSelected(dataSource.isOwnConnectionReadOnly());
        restrictions = new ArrayList<>(dataSource.getModifyPermission());
        updateRestrictionsButton();
        // ConnectionPageGeneral: the connection's saved settings, not the ones a user profile may lay over them
        navigatorSettings = new DataSourceNavigatorSettings(dataSource.getOriginalNavigatorSettings());
        updateExplorerViewCombo();
        keepAliveSpinner.setValue(Math.max(0, configuration.getKeepAliveInterval()));
        // On only when it acts: the connection's own period, or its type's when the type closes idle connections
        // (DataSourceMonitorJob.getDisconnectTimeoutSeconds); the flag alone defaults to true for every connection
        closeIdleCheck.setSelected(configuration.isCloseIdleConnection()
            && (configuration.getCloseIdleInterval() > 0 || type.isAutoCloseConnections()));
        closeIdleSpinner.setValue(Math.max(0, configuration.getCloseIdleInterval() > 0
            ? configuration.getCloseIdleInterval() : type.getCloseIdleConnectionPeriod()));
        closeIdleSpinner.setEnabled(closeIdleCheck.isSelected());
        Boolean idleTxnReminder = configuration.getIdleTransactionReminder();
        idleTxnRemindCheck.setSelected(idleTxnReminder != null ? idleTxnReminder : type.isAutoCloseTransactions());
        idleTxnPeriodSpinner.setValue(toMinutes(configuration.getIdleTransactionPeriod() > 0
            ? configuration.getIdleTransactionPeriod() : type.getCloseIdleTransactionPeriod()));
        idleTxnRollbackCheck.setSelected(configuration.isIdleTransactionRollback());
        updateIdleTransactionFields();
        customColor = ConnectionColors.parse(configuration.getConnectionColor());
        customColorCheck.setSelected(customColor != null);
        updateColorButton();
        bootstrapQueries = new ArrayList<>(configuration.getBootstrap().getInitQueries());
        ignoreBootstrapErrors = configuration.getBootstrap().isIgnoreErrors();
        updateBootstrapButton();
        loadLocalClients(configuration.getClientHomeId());
    }

    /**
     * Local client: the client folders of the driver on this computer (as the Back Up / Restore dialog lists them)
     * and Browse… to add a folder. Native tools (backup, restore, Run Script with
     * Native Client, saved tasks) run the tools of this folder.
     */
    @NotNull
    private JComponent createLocalClientField() {
        localClientCombo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                String name = (String) value;
                DBPNativeClientLocation location = name == null ? null : localClients.get(name);
                if (CommonUtils.isEmpty(name)) {
                    setText(ConnectionMessages.settings_local_client_none);
                } else if (location == null) {
                    // A saved client home that is not on this computer (another PC, a removed folder)
                    setText(NLS.bind(ConnectionMessages.settings_local_client_missing, name));
                } else {
                    String path = location.getPath().getAbsolutePath();
                    String title = location.getDisplayName();
                    setText(CommonUtils.isEmpty(title) || title.equals(path) ? path : title + " (" + path + ")"); //$NON-NLS-1$ //$NON-NLS-2$
                }
                return this;
            }
        });
        localClientCombo.setToolTipText(ConnectionMessages.settings_local_client_tip);
        JButton browse = new JButton(ConnectionMessages.common_browse);
        browse.setToolTipText(ConnectionMessages.settings_local_client_tip);
        browse.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser();
            chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                String path = chooser.getSelectedFile().getAbsolutePath();
                NativeBackupRestore.addLocalClient(driver, path);
                loadLocalClients(path);
            }
        });
        JPanel panel = new JPanel(new BorderLayout(6, 0));
        panel.add(localClientCombo, BorderLayout.CENTER);
        panel.add(browse, BorderLayout.EAST);
        return panel;
    }

    private void loadLocalClients(@Nullable String selected) {
        localClients.clear();
        localClientCombo.removeAllItems();
        localClientCombo.addItem(""); //$NON-NLS-1$
        for (DBPNativeClientLocation location : NativeBackupRestore.findLocalClients(driver)) {
            localClients.put(location.getName(), location);
            localClientCombo.addItem(location.getName());
        }
        if (!CommonUtils.isEmpty(selected) && !localClients.containsKey(selected)) {
            localClientCombo.addItem(selected);
        }
        localClientCombo.setSelectedItem(CommonUtils.notEmpty(selected));
    }

    /**
     * Isolation levels to choose from, as ConnectionPageInitialization lists them: the levels the connected database
     * supports, read from the original connection (the edited copy has the same id). Without a connection the four JDBC
     * levels are offered; the model sets the level when a session opens and ignores a level the driver refuses
     * ({@code JDBCExecutionContext.connect}), so the choice is safe before the levels are known.
     */
    private void loadIsolationLevels(@Nullable Integer saved) {
        List<DBPTransactionIsolation> levels = new ArrayList<>();
        DBPDataSourceContainer original = dataSource.getRegistry().getDataSource(dataSource.getId());
        DBPDataSource connected = original != null && original.isConnected() ? original.getDataSource() : null;
        if (connected != null) {
            for (DBPTransactionIsolation level : CommonUtils.safeCollection(connected.getInfo().getSupportedTransactionsIsolation())) {
                // "None" means a database without transactions; it is not a level to choose
                if (level.isEnabled() && level.getCode() != JDBCTransactionIsolation.NONE.getCode()) {
                    levels.add(level);
                }
            }
        } else {
            levels.addAll(List.of(JDBCTransactionIsolation.READ_UNCOMMITTED, JDBCTransactionIsolation.READ_COMMITTED,
                JDBCTransactionIsolation.REPEATABLE_READ, JDBCTransactionIsolation.SERIALIZABLE));
        }
        if (saved != null && levels.stream().noneMatch(level -> level.getCode() == saved)) {
            JDBCTransactionIsolation level = JDBCTransactionIsolation.getByCode(saved);
            if (level != null) {
                levels.add(level);
            }
        }
        isolationCombo.removeAllItems();
        isolationCombo.addItem(ConnectionMessages.settings_isolation_default);
        for (DBPTransactionIsolation level : levels) {
            isolationCombo.addItem(level);
            if (saved != null && level.getCode() == saved) {
                isolationCombo.setSelectedItem(level);
            }
        }
    }

    /**
     * The period and the automatic rollback only apply with the reminder on; the warning shows while the automatic
     * rollback is on.
     */
    private void updateIdleTransactionFields() {
        boolean remind = idleTxnRemindCheck.isSelected();
        idleTxnPeriodSpinner.setEnabled(remind);
        idleTxnRollbackCheck.setEnabled(remind);
        idleTxnRollbackWarning.setVisible(remind && idleTxnRollbackCheck.isSelected());
    }

    /**
     * Minutes of an idle transaction period in seconds (the connection type keeps seconds), at least one.
     */
    private static int toMinutes(int seconds) {
        return Math.max(1, Math.round(seconds / 60f));
    }

    /**
     * The color button shows the custom color, or (disabled) the connection type's color.
     */
    private void updateColorButton() {
        boolean custom = customColorCheck.isSelected() && customColor != null;
        Color color = custom ? customColor
            : connectionTypeCombo.getSelectedItem() instanceof DBPConnectionType type ? ConnectionColors.getTypeColor(type) : null;
        colorButton.setIcon(new ColorSwatch(color));
        colorButton.setText(custom ? ConnectionMessages.settings_color_change
            : color == null ? ConnectionMessages.settings_color_none : ConnectionMessages.settings_color_type);
        colorButton.setEnabled(customColorCheck.isSelected());
    }

    private void chooseColor() {
        Color initial = customColor != null ? customColor
            : connectionTypeCombo.getSelectedItem() instanceof DBPConnectionType type ? ConnectionColors.getTypeColor(type) : null;
        Color chosen = JColorChooser.showDialog(this, ConnectionMessages.settings_color_dialog, initial);
        if (chosen != null) {
            customColor = chosen;
        } else if (customColor == null) {
            customColorCheck.setSelected(false);
        }
        updateColorButton();
    }

    /**
     * The button shows whose restrictions apply and how many; the tooltip lists them.
     */
    private void updateRestrictionsButton() {
        List<DBPDataSourcePermission> applied = connectionTypeCombo.getSelectedItem() instanceof DBPConnectionType type
            ? ConnectionRestrictionsDialog.getApplied(restrictions, type) : restrictions;
        restrictionsButton.setText(NLS.bind(restrictions.isEmpty() ? ConnectionMessages.settings_restrictions_type
            : ConnectionMessages.settings_restrictions_own, applied.size()));
        StringBuilder tip = new StringBuilder("<html>").append(ConnectionMessages.settings_restrictions_tip); //$NON-NLS-1$
        for (DBPDataSourcePermission permission : applied) {
            tip.append("<br>• ").append(permission.getLabel()); //$NON-NLS-1$
        }
        restrictionsButton.setToolTipText(UiHtml.own(tip.append("</html>").toString())); //$NON-NLS-1$
    }

    /**
     * Object Explorer view (SWT {@code ConnectionPageGeneral} "Connection view"): the model's presets and Customize…, which
     * edits the switches. Choosing "Custom" in the list opens Customize… as well.
     */
    @NotNull
    private JComponent createExplorerViewRow() {
        for (DataSourceNavigatorSettings.Preset preset : DataSourceNavigatorSettings.PRESETS.values()) {
            explorerViewCombo.addItem(preset);
        }
        explorerViewCombo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value instanceof DataSourceNavigatorSettings.Preset preset) {
                    setText(preset.getName());
                    setToolTipText(preset.getDescription());
                }
                return this;
            }
        });
        explorerViewCombo.setToolTipText(ConnectionMessages.settings_explorer_view_tip);
        explorerViewCombo.addActionListener(e -> {
            if (loading || !(explorerViewCombo.getSelectedItem() instanceof DataSourceNavigatorSettings.Preset preset)) {
                return;
            }
            if (preset == DataSourceNavigatorSettings.PRESET_CUSTOM) {
                customizeExplorerView();
            } else {
                navigatorSettings.copyFrom(preset.getSettings());
            }
        });
        explorerCustomizeButton.setToolTipText(ConnectionMessages.settings_explorer_customize_tip);
        explorerCustomizeButton.addActionListener(e -> customizeExplorerView());
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        row.add(explorerViewCombo);
        row.add(Box.createHorizontalStrut(6));
        row.add(explorerCustomizeButton);
        return row;
    }

    /**
     * Selects the preset whose switches are the connection's, else "Custom" (SWT {@code updateNavigatorSettingsPreset}).
     */
    private void updateExplorerViewCombo() {
        DataSourceNavigatorSettings.Preset selected = DataSourceNavigatorSettings.PRESET_CUSTOM;
        for (DataSourceNavigatorSettings.Preset preset : DataSourceNavigatorSettings.PRESETS.values()) {
            if (preset != DataSourceNavigatorSettings.PRESET_CUSTOM && preset.getSettings().equals(navigatorSettings)) {
                selected = preset;
                break;
            }
        }
        boolean wasLoading = loading;
        loading = true;
        try {
            explorerViewCombo.setSelectedItem(selected);
        } finally {
            loading = wasLoading;
        }
    }

    /**
     * The switches the tree applies (SWT {@code EditConnectionNavigatorSettingsDialog}). "Show all tables in a single list" is
     * offered only when the database's tree supports it, and it excludes "Hide folders" as in SWT. The model's
     * "hide schemas" and "hide virtual model" are not offered: nothing in the product reads them.
     */
    private void customizeExplorerView() {
        JCheckBox systemCheck = new JCheckBox(ConnectionMessages.settings_explorer_system, navigatorSettings.isShowSystemObjects());
        systemCheck.setToolTipText(ConnectionMessages.settings_explorer_system_tip);
        JCheckBox utilityCheck = new JCheckBox(ConnectionMessages.settings_explorer_utility, navigatorSettings.isShowUtilityObjects());
        utilityCheck.setToolTipText(ConnectionMessages.settings_explorer_utility_tip);
        JCheckBox entitiesCheck = new JCheckBox(ConnectionMessages.settings_explorer_only_entities, navigatorSettings.isShowOnlyEntities());
        entitiesCheck.setToolTipText(ConnectionMessages.settings_explorer_only_entities_tip);
        JCheckBox foldersCheck = new JCheckBox(ConnectionMessages.settings_explorer_hide_folders, navigatorSettings.isHideFolders());
        foldersCheck.setToolTipText(ConnectionMessages.settings_explorer_hide_folders_tip);
        boolean mergeSupported = driver.getProviderDescriptor().getTreeDescriptor() != null
            && driver.getProviderDescriptor().getTreeDescriptor().supportsEntityMerge();
        JCheckBox mergeCheck = new JCheckBox(ConnectionMessages.settings_explorer_merge, mergeSupported && navigatorSettings.isMergeEntities());
        mergeCheck.setToolTipText(ConnectionMessages.settings_explorer_merge_tip);
        Runnable exclusive = () -> {
            mergeCheck.setEnabled(!foldersCheck.isSelected());
            foldersCheck.setEnabled(!mergeCheck.isSelected());
        };
        mergeCheck.addActionListener(e -> exclusive.run());
        foldersCheck.addActionListener(e -> exclusive.run());
        exclusive.run();

        JPanel panel = new JPanel(new GridLayout(0, 1, 0, 4));
        panel.add(systemCheck);
        panel.add(utilityCheck);
        panel.add(entitiesCheck);
        panel.add(foldersCheck);
        if (mergeSupported) {
            panel.add(mergeCheck);
        }
        if (JOptionPane.showConfirmDialog(this, panel, ConnectionMessages.settings_explorer_view, JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            navigatorSettings.setShowSystemObjects(systemCheck.isSelected());
            navigatorSettings.setShowUtilityObjects(utilityCheck.isSelected());
            navigatorSettings.setShowOnlyEntities(entitiesCheck.isSelected());
            navigatorSettings.setHideFolders(foldersCheck.isSelected());
            if (mergeSupported) {
                navigatorSettings.setMergeEntities(mergeCheck.isSelected());
            }
        }
        updateExplorerViewCombo();
    }

    private void updateBootstrapButton() {
        bootstrapButton.setText(bootstrapQueries.isEmpty() ? ConnectionMessages.common_edit
            : NLS.bind(ConnectionMessages.settings_bootstrap_edit_count, bootstrapQueries.size()));
    }

    /**
     * Same values as ConnectionPageGeneral.saveSettings (description, type, read-only, restrictions, Object Explorer view) and ConnectionPageInitialization.saveSettings
     * (auto-commit, isolation level, default catalog and schema, keep-alive, idle connections), and Chromite's idle
     * transaction settings.
     * Empty names are saved as "not set".
     */
    private void saveConnectionProperties(@NotNull DataSourceDescriptor target) {
        // ConnectionPageGeneral.saveSettings: an empty description is "none"
        String description = descriptionField.getText().trim();
        target.setDescription(description.isEmpty() ? null : description);
        DBPConnectionConfiguration configuration = target.getConnectionConfiguration();
        if ((policyVerdict.typeId() != null ? ownType : connectionTypeCombo.getSelectedItem()) instanceof DBPConnectionType chosen
            && !Objects.equals(chosen, configuration.getOwnConnectionType())) {
            configuration.setConnectionType(chosen);
        }
        DBPConnectionBootstrap bootstrap = configuration.getBootstrap();
        int autoCommit = ownAutoCommit >= 0 ? ownAutoCommit : autoCommitCombo.getSelectedIndex();
        bootstrap.setDefaultAutoCommit(autoCommit == 1 ? Boolean.TRUE : autoCommit == 2 ? Boolean.FALSE : null);
        // Applied when a session opens: a connected connection asks to reconnect (ConnectionDialog), and the reconnect
        // asks about open transactions first
        bootstrap.setDefaultTransactionIsolation(isolationCombo.getSelectedItem() instanceof DBPTransactionIsolation level ? level.getCode() : null);
        // Read when a query window opens its session (QueryWindowContext): no reconnect needed
        int separate = separateConnectionCombo.getSelectedIndex();
        if (separate == 0) {
            target.getPreferenceStore().setToDefault(QueryWindowContext.PREF_SEPARATE_CONNECTION);
        } else {
            target.getPreferenceStore().setValue(QueryWindowContext.PREF_SEPARATE_CONNECTION, separate == 1
                ? ModelPreferences.SeparateConnectionBehavior.ALWAYS.name() : ModelPreferences.SeparateConnectionBehavior.NEVER.name());
        }
        bootstrap.setDefaultCatalogName(CommonUtils.nullIfEmpty(defaultCatalogField.getText().trim()));
        bootstrap.setDefaultSchemaName(CommonUtils.nullIfEmpty(defaultSchemaField.getText().trim()));
        // ConnectionPageInitialization.saveSettings
        bootstrap.setInitQueries(bootstrapQueries);
        bootstrap.setIgnoreErrors(ignoreBootstrapErrors);
        saveLocalClient(configuration);
        // ConnectionPageGeneral.saveSettings: the custom color, or none (the connection type's color)
        configuration.setConnectionColor(customColorCheck.isSelected() && customColor != null ? ConnectionColors.format(customColor) : null);
        target.setConnectionReadOnly(policyVerdict.readOnly() ? ownReadOnly : readOnlyCheck.isSelected());
        // ConnectionPageGeneral.saveSettings: empty restrictions are "the connection type's"
        target.setModifyPermissions(restrictions);
        target.setNavigatorSettings(navigatorSettings);
        configuration.setKeepAliveInterval((Integer) keepAliveSpinner.getValue());
        int closeIdlePeriod = (Integer) closeIdleSpinner.getValue();
        // The user's own type: the idle fields were filled with its defaults
        DBPConnectionType idleType = configuration.getOwnConnectionType();
        // Off under a type that doesn't close idle connections keeps "follow the type" (true without a period), so the
        // connection follows if the type is turned on later; off under a type that closes them opts this one out
        configuration.setCloseIdleConnection(closeIdleCheck.isSelected() || !idleType.isAutoCloseConnections());
        // The period is saved only when enabled and the type would not close after the same period (a type that
        // doesn't close idle connections needs the connection's own period)
        configuration.setCloseIdleInterval(closeIdleCheck.isSelected()
            && (!idleType.isAutoCloseConnections() || closeIdlePeriod != idleType.getCloseIdleConnectionPeriod()) ? closeIdlePeriod : 0);
        // Idle transactions: the reminder and its period are saved only when they differ from the connection type's
        // defaults (the connection keeps following its type); the automatic rollback is saved as chosen
        DBPConnectionType type = configuration.getOwnConnectionType();
        boolean remind = idleTxnRemindCheck.isSelected();
        configuration.setIdleTransactionReminder(remind == type.isAutoCloseTransactions() ? null : remind);
        int idleTxnPeriod = (Integer) idleTxnPeriodSpinner.getValue() * 60;
        configuration.setIdleTransactionPeriod(remind && idleTxnPeriod != type.getCloseIdleTransactionPeriod() ? idleTxnPeriod : 0);
        configuration.setIdleTransactionRollback(remind && idleTxnRollbackCheck.isSelected());
    }

    /**
     * A field that keeps its preferred width in a form row.
     */
    @NotNull
    static JComponent leftAligned(@NotNull JComponent field) {
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(field, BorderLayout.WEST);
        return panel;
    }

    //////////////////////////////////////////////////////////
    // Address

    private boolean isUrlMode() {
        return urlOnly || urlModeRadio.isSelected();
    }

    private void modeChanged() {
        boolean urlMode = isUrlMode();
        urlField.setEditable(urlMode);
        for (JComponent component : manualComponents) {
            component.setEnabled(!urlMode);
        }
        if (!urlMode) {
            updateGeneratedUrl();
        }
        changeListener.run();
    }

    private void fieldChanged(@NotNull DocumentEvent event) {
        if (loading) {
            return;
        }
        if (!isUrlMode() && event.getDocument() != urlField.getDocument()) {
            // Invoked later: the URL field can't be changed while one of its own document events is being delivered
            SwingUtilities.invokeLater(this::updateGeneratedUrl);
        }
        changeListener.run();
    }

    /**
     * Host mode: shows the URL the driver builds from the fields (read-only), or why it can't be built.
     */
    private void updateGeneratedUrl() {
        if (isUrlMode()) {
            return;
        }
        DBPConnectionConfiguration configuration = new DBPConnectionConfiguration();
        configuration.setConfigurationType(DBPDriverConfigurationType.MANUAL);
        writeAddress(configuration);
        if (driverFields != null) {
            driverFields.saveSettings(configuration, false);
        }
        if (!driver.isAnonymousAccess()) {
            configuration.setUserName(GeneralUtils.trimAllWhitespaces(userField.getText()));
        }
        String url;
        String problem = null;
        try {
            url = driver.getConnectionURL(configuration);
        } catch (DBException e) {
            url = null;
            problem = ErrorText.describe(e);
        }
        loading = true;
        try {
            urlField.setText(CommonUtils.notEmpty(url));
            urlField.setCaretPosition(0);
        } finally {
            loading = false;
        }
        urlField.setToolTipText(problem);
    }

    /**
     * Host, port, server, database and path, for the parameters the URL template has (GenericConnectionPage.saveSettings).
     * A server name without a port uses the driver's default port. When the driver's own fields replace the server name
     * and database rows (Oracle TNS: the network alias, {@link #updateAddressRows}), those hidden rows hold only
     * placeholders (the driver's default host "localhost", the last server used with the driver), so the host and port
     * are cleared and the database is left to the driver's fields: saving the placeholder made the trees, the status line
     * and the export show "localhost" or another server for a connection that the URL makes from the alias (app change
     * #135, the same cause as #41 in URL mode).
     */
    private void writeAddress(@NotNull DBPConnectionConfiguration configuration) {
        boolean generic = driverFields == null || driverFields.isGenericAddressUsed();
        String[] hostAndPort = getHostAndPort();
        if (urlProperties.contains(DBConstants.PROP_HOST)) {
            configuration.setHostName(generic ? hostAndPort[0] : null);
        }
        if (urlProperties.contains(DBConstants.PROP_PORT)) {
            configuration.setHostPort(!generic ? null
                : hostAndPort[1].isEmpty() ? CommonUtils.notEmpty(driver.getDefaultPort()) : hostAndPort[1]);
        }
        if (urlProperties.contains(DBConstants.PROP_SERVER)) {
            configuration.setServerName(serverField.getText().trim());
        }
        if (generic && urlProperties.contains(DBConstants.PROP_DATABASE)) {
            configuration.setDatabaseName(databaseField.getText().trim());
        }
        if (urlProperties.contains(DBConstants.PROP_FOLDER) || urlProperties.contains(DBConstants.PROP_FILE)) {
            configuration.setDatabaseName(pathField.getText().trim());
        }
    }

    /**
     * URL mode: the host, port, server and database of the URL as the driver's template reads them. The address fields
     * are disabled in this mode and may hold only placeholders (the driver's default host "localhost", the last server
     * used with the driver), so they are not written: saving them replaced the real address that the trees, the status
     * line and the export show with "localhost" (app change #41). A URL the template can't read clears the host and
     * port, so no stale address is shown; the URL itself is still what connects.
     */
    private void writeAddressFromUrl(@NotNull DBPConnectionConfiguration configuration) {
        if (urlPattern == null) {
            // A driver without a usable template has no address fields
            return;
        }
        Map<String, String> address = urlPattern.tryRecognize(urlField.getText().trim());
        if (address == null || address.isEmpty()) {
            configuration.setHostName(null);
            configuration.setHostPort(null);
            return;
        }
        if (urlProperties.contains(DBConstants.PROP_HOST)) {
            configuration.setHostName(CommonUtils.nullIfEmpty(address.get(DBConstants.PROP_HOST)));
        }
        if (urlProperties.contains(DBConstants.PROP_PORT)) {
            configuration.setHostPort(CommonUtils.nullIfEmpty(address.get(DBConstants.PROP_PORT)));
        }
        if (urlProperties.contains(DBConstants.PROP_SERVER)) {
            configuration.setServerName(CommonUtils.nullIfEmpty(address.get(DBConstants.PROP_SERVER)));
        }
        if (urlProperties.contains(DBConstants.PROP_DATABASE)) {
            configuration.setDatabaseName(CommonUtils.nullIfEmpty(address.get(DBConstants.PROP_DATABASE)));
        } else if (urlProperties.contains(DBConstants.PROP_FOLDER) || urlProperties.contains(DBConstants.PROP_FILE)) {
            String path = address.get(DBConstants.PROP_FOLDER);
            configuration.setDatabaseName(CommonUtils.nullIfEmpty(path != null ? path : address.get(DBConstants.PROP_FILE)));
        }
    }

    /**
     * The connection the Database list reads with: Test Connection's temporary connection, to the driver's default
     * database instead of the typed one (it may not exist or be misspelled; empty is the login's default database).
     */
    @NotNull
    private ConnectionDatabaseList.Source createDatabaseListSource() {
        return new ConnectionDatabaseList.Source() {
            @Nullable
            @Override
            public String validate() {
                return validateSettings(false);
            }

            @NotNull
            @Override
            public DataSourceDescriptor createConnection() {
                DataSourceDescriptor connection = testConnectionFactory.get();
                DBPConnectionConfiguration configuration = connection.getConnectionConfiguration();
                configuration.setDatabaseName(CommonUtils.notEmpty(driver.getDefaultDatabase()));
                try {
                    configuration.setUrl(driver.getConnectionURL(configuration));
                } catch (DBException e) {
                    // Regenerated from the template when connecting, as saveSettings does
                    configuration.setUrl(null);
                }
                if (savePasswordCheck.isVisible() && !savePasswordCheck.isSelected() && passwordField.getPassword().length == 0) {
                    // A password that is neither saved nor typed: connecting asks for it (DataSourceDescriptor.askForPassword)
                    connection.setSavePassword(false);
                }
                return connection;
            }
        };
    }

    /**
     * Host and port typed in the server name field ({@code [host, port]}, the port may be empty).
     */
    @NotNull
    private String[] getHostAndPort() {
        if (!urlProperties.contains(DBConstants.PROP_HOST)) {
            return new String[]{"", ""};
        }
        return splitServerName(serverNameField.getText(), urlProperties.contains(DBConstants.PROP_PORT));
    }

    /**
     * Splits an SSMS-style server name: {@code host}, {@code host:port}, {@code host,port} (SSMS) or {@code [IPv6]:port}.
     * A name with more than one ':' and no brackets is an IPv6 address without a port. A name with a URL scheme
     * ({@code https://…}, the BigQuery driver's default host) only has a port when it ends with {@code :digits}.
     *
     * @param withPort the URL template has a port: otherwise the whole text is the host
     */
    @NotNull
    static String[] splitServerName(@NotNull String text, boolean withPort) {
        String server = text.trim();
        if (!withPort) {
            return new String[]{server, ""};
        }
        int separator;
        int scheme = server.indexOf(URL_SCHEME_SEPARATOR);
        if (scheme > 0) {
            // A host that is a URL (BigQuery's https://www.googleapis.com/bigquery/v2): the ':' of the scheme is not a port
            // separator; only digits after the last ':' of the rest are a port (https://host/path:443)
            int last = server.lastIndexOf(':');
            boolean port = last > scheme + URL_SCHEME_SEPARATOR.length() && last + 1 < server.length()
                && server.substring(last + 1).chars().allMatch(Character::isDigit);
            return port ? new String[]{server.substring(0, last), server.substring(last + 1)} : new String[]{server, ""};
        }
        if (server.startsWith("[")) { //$NON-NLS-1$
            int end = server.indexOf(']');
            separator = end < 0 ? -1 : end + 1 < server.length() ? end + 1 : -1;
        } else if (server.indexOf(',') >= 0) {
            separator = server.lastIndexOf(',');
        } else {
            separator = server.indexOf(':') >= 0 && server.indexOf(':') == server.lastIndexOf(':') ? server.indexOf(':') : -1;
        }
        if (separator < 0 || (server.charAt(separator) != ':' && server.charAt(separator) != ',')) {
            return new String[]{server, ""};
        }
        return new String[]{server.substring(0, separator).trim(), server.substring(separator + 1).trim()};
    }

    /**
     * The server name shown for a host and port: the port is left out when it is the driver's default one.
     */
    @NotNull
    private String formatServerName(@Nullable String host, @Nullable String port) {
        String server = CommonUtils.notEmpty(host);
        if (!CommonUtils.isEmpty(port) && !port.equals(driver.getDefaultPort()) && urlProperties.contains(DBConstants.PROP_PORT)) {
            server += ":" + port; //$NON-NLS-1$
        }
        return server;
    }

    private void browsePath(boolean folder) {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(folder ? ConnectionMessages.settings_chooser_folder : ConnectionMessages.settings_chooser_file);
        chooser.setFileSelectionMode(folder ? JFileChooser.DIRECTORIES_ONLY : JFileChooser.FILES_ONLY);
        String current = pathField.getText().trim();
        if (!current.isEmpty()) {
            File file = new File(current);
            if (folder || file.isDirectory()) {
                chooser.setCurrentDirectory(file);
            } else {
                chooser.setSelectedFile(file);
            }
        }
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION && chooser.getSelectedFile() != null) {
            pathField.setText(chooser.getSelectedFile().getAbsolutePath());
        }
    }

    //////////////////////////////////////////////////////////
    // Driver properties

    private void loadDriverPropertiesIfShown() {
        if (optionsTabs.isVisible() && optionsTabs.getSelectedComponent() == driverPropertiesTable && !driverPropertiesRequested) {
            driverPropertiesRequested = true;
            // After the tab switch is painted
            SwingUtilities.invokeLater(this::loadDriverProperties);
        }
    }

    /**
     * Reads the driver's properties like DriverPropertiesDialogPage: on a temporary connection that has the current
     * form values, because some drivers report different properties for different URLs.
     */
    private void loadDriverProperties() {
        driverPropertiesTable.setSource(null, ConnectionMessages.settings_driver_properties_loading);
        DBPConnectionConfiguration temporaryConfiguration = new DBPConnectionConfiguration();
        DataSourceDescriptor temporaryDataSource = dataSource.getRegistry().createDataSource(
            dataSource.getId(), driver, temporaryConfiguration);
        String problem = null;
        PropertySourceCustom source = null;
        try {
            saveSettings(temporaryDataSource, true);
            temporaryConfiguration.getProperties().putAll(dataSource.getConnectionConfiguration().getProperties());
            Map<String, Object> values = new HashMap<>(driver.getConnectionProperties());
            values.putAll(temporaryConfiguration.getProperties());
            boolean substituted = dataSource.getDriverSubstitution() != null;
            String[] error = new String[1];
            List<DBPPropertyDescriptor> descriptors = ProgressDialog.runTask(ConnectionMessages.settings_driver_properties_task, monitor -> {
                List<DBPPropertyDescriptor> result = new ArrayList<>();
                if (!substituted) {
                    // Substitution drivers: not supported by SWT either (ConnectionPropertiesControl.makeProperties)
                    try {
                        DBPPropertyDescriptor[] driverProperties = driver.getDataSourceProvider().getConnectionProperties(
                            monitor, driver, temporaryDataSource, temporaryConfiguration);
                        if (driverProperties != null) {
                            Collections.addAll(result, driverProperties);
                        }
                    } catch (DBException e) {
                        log.warn("Can't load driver properties", e);
                        error[0] = ErrorText.describe(e);
                    }
                }
                return result;
            });
            // Values that are not driver properties become user properties (ConnectionPropertiesControl.loadCustomProperties)
            Set<String> known = new HashSet<>();
            for (DBPPropertyDescriptor descriptor : descriptors) {
                known.add(descriptor.getId());
            }
            for (String name : values.keySet()) {
                if (!known.contains(name)) {
                    descriptors.add(new PropertyDescriptor(ConnectionPropertiesTable.USER_PROPERTIES_CATEGORY,
                        name, name, null, String.class, false, null, null, true));
                }
            }
            source = new PropertySourceCustom(descriptors, values);
            problem = error[0] == null ? null : NLS.bind(ConnectionMessages.settings_driver_properties_error, error[0]);
        } catch (DBException e) {
            problem = NLS.bind(ConnectionMessages.settings_driver_properties_error, ErrorText.describe(e));
        } finally {
            temporaryDataSource.dispose();
        }
        if (source == null) {
            // Allow another try, e.g. after the driver files were downloaded
            driverPropertiesRequested = false;
        }
        driverPropertiesTable.setSource(source, problem);
        if (source != null && driverPropertyToShow != null) {
            driverPropertiesTable.showProperty(driverPropertyToShow);
            driverPropertyToShow = null;
        }
    }

    /**
     * A 12x12 color square with a thin border; an empty square for "no color".
     */
    static final class ColorSwatch implements Icon {
        @Nullable
        private final Color color;

        ColorSwatch(@Nullable Color color) {
            this.color = color;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            int size = getIconWidth();
            if (color != null) {
                g.setColor(color);
                g.fillRect(x, y, size, size);
            }
            g.setColor(ConnectionDialog.getThemeColor("Chromite.dividerColor", "Separator.foreground", Color.GRAY)); //$NON-NLS-1$ //$NON-NLS-2$
            g.drawRect(x, y, size - 1, size - 1);
        }

        @Override
        public int getIconWidth() {
            return 12;
        }

        @Override
        public int getIconHeight() {
            return 12;
        }
    }

    /**
     * Label/field rows on a GridBagLayout with the spacing of docs/chromite/design-spec.md "11. 대화상자"
     * (label to field 6, rows 6, groups 20). Hidden rows take no space.
     */
    static final class FormBuilder {
        private static final int LABEL_GAP = 6;
        private static final int ROW_GAP = 6;
        private static final int GROUP_GAP = 20;

        private final JPanel panel = new JPanel(new GridBagLayout());
        private final GridBagConstraints constraints = new GridBagConstraints();
        private int nextTopGap;

        FormBuilder() {
            constraints.gridy = 0;
            constraints.anchor = GridBagConstraints.WEST;
        }

        void addRow(@NotNull String label, @NotNull JComponent field) {
            addRow(new JLabel(label), field);
        }

        void addRow(@Nullable JLabel label, @NotNull JComponent field) {
            int top = constraints.gridy == 0 ? 0 : Math.max(ROW_GAP, nextTopGap);
            nextTopGap = 0;
            constraints.gridx = 0;
            constraints.gridwidth = 1;
            constraints.weightx = 0;
            constraints.fill = GridBagConstraints.NONE;
            constraints.insets = new Insets(top, 0, 0, LABEL_GAP);
            if (label != null) {
                label.setLabelFor(field);
                panel.add(label, constraints);
            }
            constraints.gridx = 1;
            constraints.weightx = 1;
            constraints.fill = GridBagConstraints.HORIZONTAL;
            constraints.insets = new Insets(top, 0, 0, 0);
            panel.add(field, constraints);
            constraints.gridy++;
        }

        /**
         * The next row starts a new group.
         */
        void addGroupGap() {
            nextTopGap = GROUP_GAP;
        }

        void addFiller() {
            constraints.gridx = 0;
            constraints.gridwidth = 2;
            constraints.weighty = 1;
            constraints.fill = GridBagConstraints.BOTH;
            constraints.insets = new Insets(0, 0, 0, 0);
            panel.add(Box.createGlue(), constraints);
            constraints.weighty = 0;
            constraints.gridwidth = 1;
            constraints.gridy++;
        }

        @NotNull
        JPanel getPanel() {
            return panel;
        }
    }
}
