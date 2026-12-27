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
package com.seizia.chromite.model.admin.objects;

import com.seizia.chromite.DBDatabaseException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.altibase.AltibaseConstants;
import com.seizia.chromite.ext.altibase.extension.AltibaseExecutionSettings;
import com.seizia.chromite.ext.altibase.extension.AltibaseTableTtl;
import com.seizia.chromite.ext.altibase.model.AltibaseDataFile4Disk;
import com.seizia.chromite.ext.altibase.model.AltibaseJob;
import com.seizia.chromite.ext.altibase.model.AltibaseJobDDL;
import com.seizia.chromite.ext.altibase.model.AltibaseMaterializedView;
import com.seizia.chromite.ext.altibase.model.AltibasePackage;
import com.seizia.chromite.ext.altibase.model.AltibaseProcedureStandAlone;
import com.seizia.chromite.ext.altibase.model.AltibaseQueue;
import com.seizia.chromite.ext.altibase.model.AltibaseReplication;
import com.seizia.chromite.ext.altibase.model.AltibaseTable;
import com.seizia.chromite.ext.altibase.model.AltibaseTablespace;
import com.seizia.chromite.ext.altibase.model.AltibaseTablespaceDDL;
import com.seizia.chromite.ext.altibase.model.AltibaseView;
import com.seizia.chromite.ext.altibase.tasks.AltibaseToolMViewRefresh;
import com.seizia.chromite.ext.altibase.tasks.AltibaseToolPackageCompile;
import com.seizia.chromite.ext.altibase.tasks.AltibaseToolProcedureCompile;
import com.seizia.chromite.ext.altibase.tasks.AltibaseToolReplicationStart;
import com.seizia.chromite.ext.altibase.tasks.AltibaseToolReplicationStop;
import com.seizia.chromite.ext.altibase.tasks.AltibaseToolTableTruncate;
import com.seizia.chromite.ext.altibase.tasks.AltibaseToolViewCompile;
import com.seizia.chromite.ext.mssql.model.SQLServerDatabaseFile;
import com.seizia.chromite.ext.mssql.model.SQLServerFilegroup;
import com.seizia.chromite.ext.mssql.model.SQLServerStorageDDL;
import com.seizia.chromite.ext.mssql.model.SQLServerTable;
import com.seizia.chromite.ext.mssql.model.SQLServerTableTrigger;
import com.seizia.chromite.ext.mssql.tasks.SQLServerToolTableTriggerDisable;
import com.seizia.chromite.ext.mssql.tasks.SQLServerToolTableTriggerEnable;
import com.seizia.chromite.ext.mysql.model.MySQLTable;
import com.seizia.chromite.ext.mysql.tasks.MySQLToolTableTruncate;
import com.seizia.chromite.ext.oracle.model.OracleDataFile;
import com.seizia.chromite.ext.oracle.model.OracleDataType;
import com.seizia.chromite.ext.oracle.model.OracleMaterializedView;
import com.seizia.chromite.ext.oracle.model.OracleObjectStatus;
import com.seizia.chromite.ext.oracle.model.OraclePackage;
import com.seizia.chromite.ext.oracle.model.OracleProcedureStandalone;
import com.seizia.chromite.ext.oracle.model.OracleSchema;
import com.seizia.chromite.ext.oracle.model.OracleTable;
import com.seizia.chromite.ext.oracle.model.OracleTableTrigger;
import com.seizia.chromite.ext.oracle.model.OracleTablespace;
import com.seizia.chromite.ext.oracle.model.OracleTablespaceDDL;
import com.seizia.chromite.ext.oracle.model.OracleTrigger;
import com.seizia.chromite.ext.oracle.model.OracleView;
import com.seizia.chromite.ext.oracle.model.source.OracleSourceObject;
import com.seizia.chromite.ext.oracle.tasks.OracleToolMViewRefresh;
import com.seizia.chromite.ext.oracle.tasks.OracleToolTableTriggerDisable;
import com.seizia.chromite.ext.oracle.tasks.OracleToolTableTriggerEnable;
import com.seizia.chromite.ext.oracle.tasks.OracleToolTableTruncate;
import com.seizia.chromite.ext.postgresql.model.PostgreMaterializedView;
import com.seizia.chromite.ext.postgresql.model.PostgreTable;
import com.seizia.chromite.ext.postgresql.model.PostgreTableForeign;
import com.seizia.chromite.ext.postgresql.model.PostgreTriggerBase;
import com.seizia.chromite.ext.postgresql.model.impls.PostgreServerExtensionBase;
import com.seizia.chromite.ext.postgresql.tasks.PostgreToolMViewRefresh;
import com.seizia.chromite.ext.postgresql.tasks.PostgreToolTableTriggerDisable;
import com.seizia.chromite.ext.postgresql.tasks.PostgreToolTableTriggerEnable;
import com.seizia.chromite.ext.postgresql.tasks.PostgreToolTableTruncate;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPEvent;
import com.seizia.chromite.model.DBPStatefulObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.admin.oracle.OracleCompileErrors;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.CanceledChangesException;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistActionComment;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.task.SQLToolExecuteHandler;
import com.seizia.chromite.model.sql.task.SQLToolExecuteSettings;
import com.seizia.chromite.model.struct.DBSInstance;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectState;
import com.seizia.chromite.model.struct.rdb.DBSTable;
import com.seizia.chromite.runtime.DBInterruptedException;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Object Explorer maintenance commands on single objects: TRUNCATE a table, enable or disable a trigger, refresh a
 * materialized view, compile stored code.
 *
 * 설계: SWT는 이 명령들을 작업(task) 확장점의 도구로 실행했다({@code pgToolTableTruncate}, {@code oracleToolTriggerEnable} 등, 도구 대화상자
 * {@code SQLToolTaskWizard}). 문 모양은 모델 번들의 도구 처리기({@link SQLToolExecuteHandler#generateObjectQueries})에 있으므로 그대로 불러
 * 스크립트를 만든다(같은 SQL, 새 SQL 문법을 만들지 않음). 실행은 도구 처리기의 {@code executeTask} 대신 여기서 한다: 처리기는 작업 실행기와
 * 진행 기록(작업 로그)을 전제로 하고, 연결의 기본 실행 문맥에서 실행해 사용자의 열린 트랜잭션과 섞일 수 있기 때문이다.
 * <ul>
 *     <li>지원: TRUNCATE — PostgreSQL({@link PostgreToolTableTruncate}, 외부 테이블 제외), MySQL/MariaDB({@link MySQLToolTableTruncate}),
 *     Oracle({@link OracleToolTableTruncate}), Altibase({@link AltibaseToolTableTruncate}), SQL Server(모델에 도구가 없어
 *     {@code TRUNCATE TABLE <이름>}, SWT도 SQL Server TRUNCATE 도구는 없었다).
 *     트리거 사용/사용 안 함 — PostgreSQL(테이블·이벤트 트리거), SQL Server, Oracle의 도구. 구체화된 뷰 새로 고침 — PostgreSQL, Oracle,
 *     Altibase의 도구.</li>
 *     <li>컴파일 — Oracle은 SWT Compile 명령({@code CompileHandler})과 같이 모델의 {@link OracleSourceObject#getCompileActions}
 *     ({@code ALTER … COMPILE}, 패키지는 선언과 본문), Altibase는 SWT 도구({@link AltibaseToolViewCompile},
 *     {@link AltibaseToolProcedureCompile}, {@link AltibaseToolPackageCompile})의 문장이다. Oracle은 컴파일 오류가 예외가 아니라 경고로
 *     오므로 실행 뒤 {@link #readCompileErrors}로 {@code ALL_ERRORS}를 읽는다. Altibase는 컴파일 오류가 예외로 온다(7.3에서 확인).
 *     실행 뒤 {@link #refreshObjectStates}가 객체의 유효 상태를 다시 읽고 바뀌었으면 알린다(SWT {@code CompileHandler.compileUnit}과 같음).</li>
 *     <li>Altibase 복제 시작·중지·동기화 — 시작·중지는 SWT 도구({@link AltibaseToolReplicationStart}, {@link AltibaseToolReplicationStop})의
 *     {@code ALTER REPLICATION r START|STOP}이다. 동기화는 모델에 도구가 없어 같은 모양으로 {@code ALTER REPLICATION r SYNC}를 쓴다
 *     (Altibase 문서: 복제 대상 테이블의 모든 행을 원격 서버로 보낸 뒤 복제를 시작한다). 시작 여부는 모델이 읽은
 *     {@link AltibaseReplication#getIsStarted()}다. 상태 다시 읽기는 노드 새로 고침({@code refreshObject})에 맡긴다(송신·수신 목록도
 *     다시 읽음). 복제의 카탈로그가 제어 문장을 허락하지 않으면({@link AltibaseReplication#supportsControlStatements()}, 확인하지 않은
 *     카탈로그) 세 명령 모두 그 복제에 적용되지 않는다.</li>
 *     <li>Altibase 계열 테이블스페이스 — 온라인·오프라인(메모리·디스크 데이터), 자동 확장(메모리·휘발성), 데이터·임시 파일의 크기와
 *     자동 확장. 문장은 {@link AltibaseTablespaceDDL}(시험 서버에서 확인한 문법)이고, 자동 확장과 파일 설정은 화면이 먼저 받은 값
 *     ({@link #needsSettings})으로 만든다. 온라인 여부는 모델이 읽은 {@code V$TABLESPACES.STATE}다({@link #isTablespaceOnline}).</li>
 *     <li>Oracle 테이블스페이스 — 온라인·오프라인(영구·언두), 읽기 전용·읽기 쓰기(영구), 데이터·임시 파일의 크기와 자동 확장. 문장은
 *     {@link OracleTablespaceDDL}(시험 서버에서 확인한 문법)이고, 데이터베이스가 기대는 테이블스페이스에는 명령이 없다
 *     ({@code OracleTablespace.isFixedStorage}). 상태는 모델이 읽은 {@code DBA_TABLESPACES.STATUS}다.</li>
 *     <li>SQL Server 파일 그룹 — 기본 파일 그룹으로, 읽기 전용·읽기 쓰기, 데이터·로그 파일의 크기·자동 증가·최대 크기. 문장은
 *     {@link SQLServerStorageDDL}(시험 서버에서 확인한 문법)이다. 상태는 모델이 읽은 {@code sys.filegroups} 행이고, 파일이 없는 파일 그룹은
 *     서버가 바꾸지 않는다({@link #changesFilegroupState}). 격리된 실행 문맥이 수동 커밋이어도 열린 트랜잭션이 없으면 서버가 {@code ALTER DATABASE}를
 *     받는다(시험 서버에서 확인).</li>
 *     <li>Altibase 계열 테이블의 TTL 설정·변경·해제 — 연결의 서버 확장이 중립 능력 {@link AltibaseTableTtl}을 어댑터로 줄 때만(그 서버의
 *     TTL 사전을 감지한 연결, 확장이 그 테이블에 해당한다고 할 때) 적용된다. 문장도 그 확장이 만들고(이 클래스는 서버를 모름), 값은 화면이
 *     먼저 받은 {@link AltibaseTableTtl.Change}다. 실행·트랜잭션·오류는 다른 유지 관리 명령과 같은 길이다.</li>
 *     <li>Altibase 계열 작업(Global metadata &gt; Jobs) — 켜기·끄기({@code ALTER JOB j SET ENABLE | DISABLE}), 설정 바꾸기(바뀐 절마다
 *     {@code ALTER JOB j SET …} 하나, 값은 화면이 먼저 받은 {@link AltibaseJobDDL.Change}). 켜짐 여부는 모델이 읽은
 *     {@code SYS_JOBS_.IS_ENABLE}이다({@link #isJobEnabled}). 큐 압축({@code ALTER QUEUE q COMPACT}). 문장은 {@link AltibaseJobDDL}(두 서버에서
 *     확인한 문법, 연결마다 고를 것 없음)이다.</li>
 *     <li>서버 확장이 트리에 보이는 백그라운드 실행 객체(예: 연속 테이블·연속 쿼리) — 사용·사용 안 함, 실행 설정(그룹, 순서,
 *     TTL). 객체가 중립 능력 {@link AltibaseExecutionSettings}를 구현할 때만 적용되고, 지금 상태·값과 문장은 모두 그 객체가 준다(이 클래스는
 *     서버를 모름). 값은 화면이 먼저 받은 {@link AltibaseExecutionSettings.Settings}다.</li>
 *     <li>도구 설정은 처리기의 기본값을 쓴다. 다만 PostgreSQL 구체화된 뷰 새로 고침의 기본값은 {@code WITH NO DATA}(뷰를 비움)라
 *     새로 고침의 뜻에 맞게 {@code WITH DATA}로 둔다. TRUNCATE·구체화된 뷰 새로 고침은 SWT 도구 대화상자가 보이던 설정을
 *     {@link Option}으로 고를 수 있다({@link #getOptions}, 고른 것은 {@link Options}로 {@link #generateScript}에). 새 SQL 문법을 만들지 않고
 *     도구 설정에 넣을 뿐이라 문장은 여전히 도구가 쓴다. 아무것도 고르지 않으면 위 기본값의 문장 그대로다. Oracle 새로 고침 방식은
 *     {@code DBMS_MVIEW.REFRESH}가 뷰마다 방식 글자 하나를 받으므로 하나만 고른다(SWT는 확인란 다섯 개라 여럿을 고르면 다음 뷰의 글자가
 *     되었다).</li>
 *     <li>실행은 보안 편집기({@code SecurityDialect#execute})처럼 대상 인스턴스의 격리된 실행 문맥에서 한다. 사용자 쿼리 창의 세션과 트랜잭션을
 *     건드리지 않는다. 연결이 수동 커밋이면 끝에서 커밋하고 실패하면 되돌린다(화면이 실행 전에 열린 트랜잭션을 물어 끝낸다).</li>
 *     <li>암시적 커밋 여부는 JDBC {@code DatabaseMetaData#dataDefinitionCausesTransactionCommit}로 판단한다(MySQL·MariaDB·Oracle은 참,
 *     PostgreSQL·SQL Server는 거짓). Object Explorer 삭제 미리 보기({@code ExplorerObjectCommands})와 같은 판단이다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성: TRUNCATE, 트리거 사용/사용 안 함, 구체화된 뷰 새로 고침 (docs/chromite/swing-explorer-object-actions.md)
 * - 2026-11-08 Altibase TRUNCATE·구체화된 뷰 새로 고침(A5), Oracle·Altibase 컴파일(O11, A6), 컴파일 오류 읽기, 상태 다시 읽기
 *   (docs/chromite/swing-routines.md)
 * - 2026-11-08 Altibase 복제 시작·중지·동기화(SWT 감사 D-A7) (docs/chromite/altibase.md "복제 시작·중지·동기화")
 * - 2026-11-15 Altibase 계열 테이블스페이스 온라인·오프라인, 자동 확장, 데이터 파일 설정(앱 변경 #126,
 *   docs/chromite/altibase.md "테이블스페이스 관리")
 * - 2026-11-15 Oracle 테이블스페이스 온라인·오프라인, 읽기 전용·읽기 쓰기, 데이터 파일 설정(앱 변경 #127,
 *   docs/chromite/oracle-storage.md)
 * - 2026-11-15 SQL Server 기본 파일 그룹, 파일 그룹 읽기 전용·읽기 쓰기, 파일 설정(앱 변경 #128, docs/chromite/mssql-storage.md)
 * - 2026-11-17 복제 시작·중지·동기화는 복제의 카탈로그가 제어 문장을 허락할 때만(앱 변경 #139 작업 4, docs/chromite/altibase.md "복제 카탈로그")
 * - 2026-11-17 테이블 TTL(서버 확장이 주는 {@link AltibaseTableTtl}, 앱 변경 #152, docs/chromite/altibase.md "테이블 TTL 자리")
 * - 2026-11-21 Altibase 계열 작업 켜기·끄기·설정, 큐 압축(앱 변경 #154, docs/chromite/altibase.md "작업 만들기·바꾸기·삭제", "큐")
 * - 2026-11-22 서버 확장의 백그라운드 실행 객체 사용·사용 안 함·실행 설정(중립 능력 {@link AltibaseExecutionSettings}, 앱 변경 #156,
 *   docs/chromite/altibase.md "확장 객체의 명령 자리")
 * - 2026-12-15 TRUNCATE·구체화된 뷰 새로 고침의 옵션({@link Option}: PostgreSQL ONLY·RESTART IDENTITY·CASCADE·WITH NO DATA, Oracle
 *   REUSE STORAGE·새로 고침 방식, MySQL/MariaDB 외래 키 검사 끄기)(앱 변경 383, 결정 D54,
 *   docs/chromite/swing-explorer-object-actions.md "유지 관리 명령")
 * - 2026-12-27 {@link #execute}: 문장 사이에서 취소하면 롤백하고 취소로 알림. 되돌릴 수 없는 문장은 몇 개가 적용됐는지 알림
 *   ({@link CanceledChangesException}). 전에는 취소 전의 문장을 커밋하고 다 실행한 것처럼 끝났다 (작업 836, docs/chromite/swing-security.md "실행 중 취소")
 * - 2026-12-27 {@link #execute}: 실행 중인 문장을 취소해 드라이버가 낸 오류도 취소로 알리고, 실패는 앞에 남은 문장의 수를 알림
 *   ({@link ExecutionException#getAppliedCount}) (작업 844, docs/chromite/swing-explorer-object-actions.md "실행 중 실패")
 * - 2026-12-27 {@link #execute}: 취소된 문장이 적용되었는지 모르면 그렇다고 알림. 전에는 비운 테이블도 적용하지 않은 것으로 알렸다
 *   (작업 894, docs/chromite/transactions.md "드라이버가 만든 취소")
 */
public final class ObjectMaintenanceActions {

    private static final Log log = Log.getLog(ObjectMaintenanceActions.class);

    /**
     * Commands of this class.
     */
    public enum Action {
        TRUNCATE,
        /**
         * Set, change or remove the TTL of an Altibase-family table where a server extension offers it; settings:
         * {@link AltibaseTableTtl.Change}.
         */
        TABLE_TTL,
        ENABLE_TRIGGER,
        DISABLE_TRIGGER,
        REFRESH_MATERIALIZED_VIEW,
        COMPILE,
        START_REPLICATION,
        STOP_REPLICATION,
        SYNC_REPLICATION,
        TABLESPACE_ONLINE,
        TABLESPACE_OFFLINE,
        /**
         * Autoextend of a memory or volatile tablespace; settings: {@link AltibaseTablespaceDDL.Autoextend}.
         */
        TABLESPACE_AUTOEXTEND,
        /**
         * Size and autoextend of a disk data or temp file; settings: {@link AltibaseTablespaceDDL.Space} or (Oracle)
         * {@link OracleTablespaceDDL.Space} (the change).
         */
        DATA_FILE_SETTINGS,
        // Altibase-family jobs and queues (app change #154)
        ENABLE_JOB,
        DISABLE_JOB,
        /**
         * The settings of a job (procedure, start, end, interval, comment); settings: {@link AltibaseJobDDL.Change}.
         */
        JOB_SETTINGS,
        COMPACT_QUEUE,
        // Objects a server extension runs in the background (app change #156)
        ENABLE_EXECUTION,
        DISABLE_EXECUTION,
        /**
         * Execution group, order and TTL of such an object; settings: {@link AltibaseExecutionSettings.Settings}.
         */
        EXECUTION_SETTINGS,
        // Oracle (app change #127)
        TABLESPACE_READ_ONLY,
        TABLESPACE_READ_WRITE,
        // SQL Server filegroups and database files
        FILEGROUP_DEFAULT,
        FILEGROUP_READ_ONLY,
        FILEGROUP_READ_WRITE,
        /**
         * Size, autogrowth and maximum size of a SQL Server data or log file; settings: {@link SQLServerStorageDDL.FileSpec} (the change).
         */
        DATABASE_FILE_SETTINGS
    }

    /**
     * True for the commands whose statement needs settings the user chooses first ({@link #generateScript(DBRProgressMonitor,
     * Action, List, Object)}).
     */
    public static boolean needsSettings(@NotNull Action action) {
        return action == Action.TABLESPACE_AUTOEXTEND || action == Action.DATA_FILE_SETTINGS || action == Action.DATABASE_FILE_SETTINGS
            || action == Action.TABLE_TTL || action == Action.JOB_SETTINGS || action == Action.EXECUTION_SETTINGS;
    }

    /**
     * One statement of a script and the object it works on.
     */
    public record Statement(@NotNull DBSObject object, @NotNull String sql) {
    }

    /**
     * A setting of the model's TRUNCATE or materialized view refresh tool the user may choose ({@link #getOptions}). Not
     * chosen, the tool writes the statement of its default.
     */
    public enum Option {
        /** PostgreSQL {@code TRUNCATE TABLE ONLY t}: not the tables that inherit from it. */
        ONLY,
        /** PostgreSQL {@code RESTART IDENTITY} (otherwise {@code CONTINUE IDENTITY}). */
        RESTART_IDENTITY,
        /** PostgreSQL {@code CASCADE} (otherwise {@code RESTRICT}): also empties the tables that reference it. */
        CASCADE,
        /** Oracle {@code REUSE STORAGE}. */
        REUSE_STORAGE,
        /**
         * MySQL/MariaDB {@code SET FOREIGN_KEY_CHECKS = 0} before and {@code = 1} after each TRUNCATE. The statements run in
         * the command's own connection, closed at the end ({@link ObjectMaintenanceActions#execute}), also when the TRUNCATE
         * fails: no other session's setting changes.
         */
        DISABLE_FOREIGN_KEY_CHECKS,
        /** PostgreSQL {@code WITH NO DATA} (otherwise {@code WITH DATA}). */
        WITH_NO_DATA,
        // Oracle refresh methods (the method letter of DBMS_MVIEW.REFRESH; none: the view's own method). At most one.
        REFRESH_FAST,
        REFRESH_FORCE,
        REFRESH_COMPLETE,
        REFRESH_ALWAYS,
        REFRESH_PCT;

        /**
         * True for the Oracle refresh methods, of which at most one is chosen.
         */
        public boolean isRefreshMethod() {
            return compareTo(REFRESH_FAST) >= 0;
        }
    }

    /**
     * The options chosen for TRUNCATE or Refresh Materialized View, the settings of {@link #generateScript(DBRProgressMonitor,
     * Action, List, Object)}. Empty: the statements of the tools' defaults.
     */
    public record Options(@NotNull Set<Option> chosen) {
    }

    /**
     * The options of the command that apply to every object, in the order of {@link Option}; empty when there are none
     * (no database access).
     */
    @NotNull
    public static List<Option> getOptions(@NotNull Action action, @NotNull List<? extends DBSObject> objects) {
        List<Option> options = null;
        for (DBSObject object : objects) {
            List<Option> own = getOptions(action, object);
            if (options == null) {
                options = new ArrayList<>(own);
            } else {
                options.retainAll(own);
            }
        }
        return options == null ? List.of() : options;
    }

    @NotNull
    private static List<Option> getOptions(@NotNull Action action, @NotNull DBSObject object) {
        if (action == Action.TRUNCATE) {
            if (object instanceof PostgreTable table) {
                // The clauses the server type takes, as the tool writes them (PostgreToolTableTruncate)
                int modes = table.getDataSource().getServerType().getTruncateToolModes();
                List<Option> options = new ArrayList<>();
                if (CommonUtils.isBitSet(modes, PostgreServerExtensionBase.TRUNCATE_TOOL_MODE_SUPPORT_ONLY_ONE_TABLE)) {
                    options.add(Option.ONLY);
                }
                if (CommonUtils.isBitSet(modes, PostgreServerExtensionBase.TRUNCATE_TOOL_MODE_SUPPORT_IDENTITIES)) {
                    options.add(Option.RESTART_IDENTITY);
                }
                if (CommonUtils.isBitSet(modes, PostgreServerExtensionBase.TRUNCATE_TOOL_MODE_SUPPORT_CASCADE)) {
                    options.add(Option.CASCADE);
                }
                return options;
            } else if (object instanceof MySQLTable) {
                return List.of(Option.DISABLE_FOREIGN_KEY_CHECKS);
            } else if (object instanceof OracleTable) {
                return List.of(Option.REUSE_STORAGE);
            }
        } else if (action == Action.REFRESH_MATERIALIZED_VIEW) {
            if (object instanceof PostgreMaterializedView) {
                return List.of(Option.WITH_NO_DATA);
            } else if (object instanceof OracleMaterializedView) {
                return List.of(Option.REFRESH_FAST, Option.REFRESH_FORCE, Option.REFRESH_COMPLETE, Option.REFRESH_ALWAYS, Option.REFRESH_PCT);
            }
        }
        return List.of();
    }

    private ObjectMaintenanceActions() {
    }

    /**
     * Whether the command applies to the object (its type only; no database access).
     */
    public static boolean supports(@NotNull Action action, @Nullable DBSObject object) {
        if (object == null || !object.isPersisted()) {
            return false;
        }
        // Oracle tablespaces and data files (app change #127)
        if (object instanceof OracleTablespace || object instanceof OracleDataFile) {
            return supportsOracleStorage(action, object);
        }
        return switch (action) {
            case TRUNCATE -> object instanceof PostgreTable && !(object instanceof PostgreTableForeign)
                || object instanceof MySQLTable
                || object instanceof OracleTable
                || object instanceof AltibaseTable
                || object instanceof SQLServerTable;
            // Only where the connection's server extension offers it for this table (detected catalog, in memory)
            case TABLE_TTL -> AltibaseTableTtl.forTable(object) != null;
            case ENABLE_TRIGGER, DISABLE_TRIGGER -> object instanceof PostgreTriggerBase
                || object instanceof SQLServerTableTrigger
                || object instanceof OracleTableTrigger;
            case REFRESH_MATERIALIZED_VIEW -> object instanceof PostgreMaterializedView || object instanceof OracleMaterializedView
                || object instanceof AltibaseMaterializedView;
            case COMPILE -> object instanceof OracleProcedureStandalone
                || object instanceof OraclePackage
                || object instanceof OracleView
                || object instanceof OracleMaterializedView
                || object instanceof OracleTrigger<?>
                // Predefined types (NUMBER, …) have no compile action
                || object instanceof OracleDataType type && !type.isPredefined()
                || object instanceof AltibaseView
                || object instanceof AltibaseProcedureStandAlone
                || object instanceof AltibasePackage;
            // Not on a replication whose catalog's control statements are not verified
            case START_REPLICATION, STOP_REPLICATION, SYNC_REPLICATION -> object instanceof AltibaseReplication replication
                && replication.supportsControlStatements();
            case TABLESPACE_ONLINE, TABLESPACE_OFFLINE -> object instanceof AltibaseTablespace tablespace && tablespace.supportsOnlineChange();
            case TABLESPACE_AUTOEXTEND -> object instanceof AltibaseTablespace tablespace && tablespace.supportsAutoextendChange();
            case DATA_FILE_SETTINGS -> object instanceof AltibaseDataFile4Disk file && file.getParentObject().hasDiskFiles();
            case ENABLE_JOB, DISABLE_JOB, JOB_SETTINGS -> object instanceof AltibaseJob;
            case COMPACT_QUEUE -> object instanceof AltibaseQueue;
            // The object of a server extension says it (no product name here)
            case ENABLE_EXECUTION, DISABLE_EXECUTION, EXECUTION_SETTINGS -> object instanceof AltibaseExecutionSettings;
            // Oracle only (above)
            case TABLESPACE_READ_ONLY, TABLESPACE_READ_WRITE -> false;
            // SQL Server filegroups and database files
            case FILEGROUP_DEFAULT -> object instanceof SQLServerFilegroup filegroup && filegroup.supportsChanges();
            case FILEGROUP_READ_ONLY, FILEGROUP_READ_WRITE -> object instanceof SQLServerFilegroup filegroup && filegroup.supportsSecondaryChanges();
            case DATABASE_FILE_SETTINGS -> object instanceof SQLServerDatabaseFile file && file.supportsChanges();
        };
    }

    /**
     * Whether an Altibase tablespace was online when the model read it (false: offline), or null if the object is not a
     * tablespace or is in another state.
     */
    @Nullable
    public static Boolean isTablespaceOnline(@NotNull DBSObject object) {
        // Oracle (app change #127): null for a read-only tablespace (online or offline)
        if (object instanceof OracleTablespace tablespace) {
            return tablespace.isOnline();
        }
        return object instanceof AltibaseTablespace tablespace ? tablespace.isOnline() : null;
    }

    /**
     * Whether a SQL Server filegroup command changes the filegroup as the model read it: not already the default (Set as
     * Default), read-only or read-write; never for a filegroup without files (the server refuses, 5050).
     */
    public static boolean changesFilegroupState(@NotNull Action action, @NotNull DBSObject object) {
        if (!(object instanceof SQLServerFilegroup filegroup) || filegroup.getFileCount() == 0) {
            return false;
        }
        return switch (action) {
            case FILEGROUP_DEFAULT -> !filegroup.isDefault();
            case FILEGROUP_READ_ONLY -> !filegroup.isReadOnly();
            case FILEGROUP_READ_WRITE -> filegroup.isReadOnly();
            default -> false;
        };
    }

    /**
     * Whether an Altibase-family job was enabled when the model read it, or null if the object is not a job.
     */
    @Nullable
    public static Boolean isJobEnabled(@NotNull DBSObject object) {
        return object instanceof AltibaseJob job ? job.getIsEnable() : null;
    }

    /**
     * Whether a server extension's background object was enabled when the model read it, or null for another object.
     */
    @Nullable
    public static Boolean isExecutionEnabled(@NotNull DBSObject object) {
        return object instanceof AltibaseExecutionSettings executed ? executed.isEnabled() : null;
    }

    /**
     * Whether an Altibase replication was started when the model read it, or null if the object is not a replication.
     */
    @Nullable
    public static Boolean isReplicationStarted(@NotNull DBSObject object) {
        return object instanceof AltibaseReplication replication ? replication.getIsStarted() : null;
    }

    /**
     * Reads the state (valid or invalid) of compiled objects again after {@link #execute}, and tells the navigator when it
     * changed so the tree shows it. Objects without a state are skipped; errors only go to the log.
     */
    public static void refreshObjectStates(@NotNull DBRProgressMonitor monitor, @NotNull List<? extends DBSObject> objects) {
        for (DBSObject object : objects) {
            if (!(object instanceof DBPStatefulObject stateful)) {
                continue;
            }
            try {
                DBSObjectState oldState = stateful.getObjectState();
                stateful.refreshObjectState(monitor);
                if (stateful.getObjectState() != oldState) {
                    object.getDataSource().getContainer().fireEvent(new DBPEvent(DBPEvent.Action.OBJECT_UPDATE, object));
                }
            } catch (DBException | RuntimeException e) {
                log.debug("Cannot read the state of " + object.getName(), e); //$NON-NLS-1$
            }
        }
    }

    /**
     * The Oracle compilation errors ({@code ALL_ERRORS}) of the objects after a compile; empty for other databases, which
     * report compile errors as statement errors.
     */
    @NotNull
    public static List<OracleCompileErrors.CompileError> readCompileErrors(
        @NotNull DBRProgressMonitor monitor,
        @NotNull List<? extends DBSObject> objects
    ) throws DBException {
        List<OracleCompileErrors.CompileError> errors = new ArrayList<>();
        for (DBSObject object : objects) {
            List<String> types = OracleCompileErrors.getErrorTypes(object);
            // The owner; a table trigger's parent is its table
            OracleSchema schema = DBUtils.getParentOfType(OracleSchema.class, object);
            if (types.isEmpty() || schema == null) {
                continue;
            }
            try (JDBCSession session = DBUtils.openMetaSession(monitor, object, "Read compilation errors")) { //$NON-NLS-1$
                errors.addAll(OracleCompileErrors.read(session, schema.getName(), object.getName(), types));
            } catch (SQLException e) {
                throw new DBDatabaseException(e, object.getDataSource());
            }
        }
        return errors;
    }

    /**
     * Whether a trigger is enabled as the model read it, or null if unknown (not a trigger, or no state read).
     */
    @Nullable
    public static Boolean isTriggerEnabled(@NotNull DBSObject object) {
        if (object instanceof PostgreTriggerBase trigger) {
            // pg_trigger.tgenabled / pg_event_trigger.evtenabled: D = disabled; O, R, A = enabled
            String state = trigger.getEnabledState();
            return CommonUtils.isEmpty(state) ? null : !"D".equals(state); //$NON-NLS-1$
        } else if (object instanceof SQLServerTableTrigger trigger) {
            return !trigger.isDisabled();
        } else if (object instanceof OracleTableTrigger trigger) {
            OracleObjectStatus status = trigger.getStatus();
            return status == OracleObjectStatus.ENABLED ? Boolean.TRUE : status == OracleObjectStatus.DISABLED ? Boolean.FALSE : null;
        }
        return null;
    }

    /**
     * The statements of the command for the objects, in order, as the model's tools write them.
     */
    @NotNull
    public static List<Statement> generateScript(
        @NotNull DBRProgressMonitor monitor,
        @NotNull Action action,
        @NotNull List<? extends DBSObject> objects
    ) throws DBException {
        return generateScript(monitor, action, objects, null);
    }

    /**
     * The statements of the command for the objects, with the settings the user chose for a command that
     * {@link #needsSettings needs them}, or the {@link Options} of TRUNCATE and Refresh Materialized View (null: none
     * chosen). Empty when the settings change nothing.
     */
    @NotNull
    public static List<Statement> generateScript(
        @NotNull DBRProgressMonitor monitor,
        @NotNull Action action,
        @NotNull List<? extends DBSObject> objects,
        @Nullable Object settings
    ) throws DBException {
        if (needsSettings(action) && settings == null) {
            throw new DBException("No settings for " + action); //$NON-NLS-1$
        }
        if (settings instanceof Options options && options.chosen().stream().filter(Option::isRefreshMethod).count() > 1) {
            throw new DBException("Choose one refresh method"); //$NON-NLS-1$
        }
        List<Statement> statements = new ArrayList<>();
        for (DBSObject object : objects) {
            if (!supports(action, object)) {
                throw new DBException("The command is not supported for " + DBUtils.getObjectFullName(object, DBPEvaluationContext.UI)); //$NON-NLS-1$
            }
            List<DBEPersistAction> actions = new ArrayList<>();
            // The tools' signature takes a session; only the PostgreSQL TRUNCATE tool uses it, and only while a task runs.
            // Oracle compile actions use its monitor (a package reads whether it has a body)
            try (DBCSession session = DBUtils.openMetaSession(monitor, object, "Generate maintenance script")) { //$NON-NLS-1$
                addActions(session, action, object, settings, actions);
            }
            for (DBEPersistAction persistAction : actions) {
                if (!(persistAction instanceof SQLDatabasePersistActionComment) && !CommonUtils.isEmpty(persistAction.getScript())) {
                    statements.add(new Statement(object, persistAction.getScript()));
                }
            }
        }
        return statements;
    }

    /**
     * True when the database commits a DDL statement (TRUNCATE included) at once: it cannot be rolled back.
     */
    public static boolean isDdlCommitting(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject object) {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, object, "Read DDL transaction behavior")) { //$NON-NLS-1$
            return isDdlCommitting(session);
        } catch (DBException | RuntimeException e) {
            log.debug("Cannot read the DDL transaction behavior", e); //$NON-NLS-1$
            return false;
        }
    }

    /**
     * {@link #isDdlCommitting(DBRProgressMonitor, DBSObject)} read with an open session.
     */
    public static boolean isDdlCommitting(@NotNull JDBCSession session) {
        try {
            return session.getMetaData().dataDefinitionCausesTransactionCommit();
        } catch (SQLException | RuntimeException e) {
            log.debug("Cannot read the DDL transaction behavior", e); //$NON-NLS-1$
            return false;
        }
    }

    /**
     * Runs the statements in an isolated connection of each object's instance (committed at the end when the connection
     * is not in auto-commit mode, rolled back when a statement fails or the user cancels).
     *
     * @throws ExecutionException       with the failed statement
     * @throws CanceledChangesException canceled, and the statements before stay: auto-commit, a database that commits DDL
     *                                  by itself, or an instance before. Also without one, when the canceled statement
     *                                  itself may be applied
     * @throws DBInterruptedException   canceled, and nothing was applied
     */
    public static void execute(@NotNull DBRProgressMonitor monitor, @NotNull List<Statement> statements) throws DBException {
        monitor.beginTask("Execute maintenance script", statements.size()); //$NON-NLS-1$
        try {
            int index = 0;
            while (index < statements.size()) {
                // Statements of one instance (PostgreSQL: one database) run in one connection
                DBSInstance instance = getInstance(statements.get(index).object());
                int end = index;
                while (end < statements.size() && getInstance(statements.get(end).object()) == instance) {
                    end++;
                }
                // After a cancel no connection to the next instance is opened: its failure would hide what was applied
                index += monitor.isCanceled() ? 0 : executeInInstance(monitor, instance, statements.subList(index, end), index);
                if (index < end) {
                    throw index == 0 ? new DBInterruptedException("Canceled by the user") : new CanceledChangesException(index); //$NON-NLS-1$
                }
            }
        } finally {
            monitor.done();
        }
    }

    /**
     * A failed statement of {@link #execute}; the message is the database error.
     */
    public static final class ExecutionException extends DBDatabaseException {
        @NotNull
        private final Statement statement;
        private final int appliedCount;

        ExecutionException(@NotNull Statement statement, int appliedCount, @NotNull Throwable cause, @NotNull DBPDataSource dataSource) {
            super(cause.getMessage(), cause, dataSource);
            this.statement = statement;
            this.appliedCount = appliedCount;
        }

        @NotNull
        public Statement getStatement() {
            return statement;
        }

        /**
         * How many of the statements before the failed one stay applied.
         */
        public int getAppliedCount() {
            return appliedCount;
        }
    }

    /**
     * @param appliedBefore how many statements of the instances before stay applied
     * @return how many statements stay applied: less than all of them when the user canceled
     * @throws CanceledChangesException canceled, and the canceled statement itself may be applied
     */
    private static int executeInInstance(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSInstance instance,
        @NotNull List<Statement> statements,
        int appliedBefore
    ) throws DBException {
        DBCExecutionContext executionContext = instance.openIsolatedContext(monitor, "Object maintenance", null); //$NON-NLS-1$
        try (JDBCSession session = (JDBCSession) executionContext.openSession(monitor, DBCExecutionPurpose.UTIL, "Execute maintenance script")) { //$NON-NLS-1$
            DBCTransactionManager txnManager = DBUtils.getTransactionManager(executionContext);
            boolean commit = txnManager != null && txnManager.isSupportsTransactions() && !txnManager.isAutoCommit();
            // Read before the statements: a connection lost during one of them no longer answers
            boolean undone = commit && !isDdlCommitting(session);
            Statement current = null;
            int executed = 0;
            try {
                for (Statement statement : statements) {
                    if (monitor.isCanceled()) {
                        break;
                    }
                    current = statement;
                    monitor.subTask(statement.sql());
                    JDBCUtils.executeStatement(session, statement.sql());
                    monitor.worked(1);
                    executed++;
                }
                // Read once: a cancel that comes during the commit no longer cancels it
                boolean canceled = monitor.isCanceled();
                if (commit) {
                    if (canceled) {
                        rollback(txnManager, session);
                    } else {
                        txnManager.commit(session);
                    }
                }
                return canceled && undone ? 0 : executed;
            } catch (SQLException e) {
                if (commit) {
                    rollback(txnManager, session);
                }
                int applied = undone ? 0 : executed;
                if (DBExecUtils.isCanceledByUser(monitor, instance.getDataSource(), e)) {
                    if (!undone && DBExecUtils.isStatementAnswerLost(instance.getDataSource(), e)) {
                        throw new CanceledChangesException(appliedBefore + applied, true);
                    }
                    // The cancel stopped this statement: only the ones before it stay
                    return applied;
                }
                throw current == null ? new DBDatabaseException(e, instance.getDataSource())
                    : new ExecutionException(current, appliedBefore + applied, e, instance.getDataSource());
            }
        } finally {
            executionContext.close();
        }
    }

    /**
     * A failed rollback is only logged: closing the isolated connection ends its transaction without a commit.
     */
    private static void rollback(@NotNull DBCTransactionManager txnManager, @NotNull JDBCSession session) {
        try {
            txnManager.rollback(session, null);
        } catch (DBCException e) {
            log.debug("Rollback of the maintenance statements failed", e); //$NON-NLS-1$
        }
    }

    @NotNull
    private static DBSInstance getInstance(@NotNull DBSObject object) throws DBException {
        DBSInstance instance = DBUtils.getObjectOwnerInstance(object);
        if (instance == null) {
            throw new DBException("Not connected to " + object.getDataSource().getContainer().getName()); //$NON-NLS-1$
        }
        return instance;
    }

    private static void addActions(
        @NotNull DBCSession session,
        @NotNull Action action,
        @NotNull DBSObject object,
        @Nullable Object commandSettings,
        @NotNull List<DBEPersistAction> actions
    ) throws DBException {
        // Oracle tablespaces and data files (app change #127)
        if (object instanceof OracleTablespace || object instanceof OracleDataFile) {
            addOracleStorageActions(action, object, commandSettings, actions);
            return;
        }
        // The options chosen for TRUNCATE and Refresh Materialized View (none: the tools' defaults)
        Set<Option> chosen = commandSettings instanceof Options options ? options.chosen() : Set.of();
        switch (action) {
            case TRUNCATE -> {
                if (object instanceof PostgreTable table) {
                    generate(new PostgreToolTableTruncate(), settings -> {
                        settings.setOnly(chosen.contains(Option.ONLY));
                        settings.setRestarting(chosen.contains(Option.RESTART_IDENTITY));
                        settings.setCascading(chosen.contains(Option.CASCADE));
                    }, session, table, actions);
                } else if (object instanceof MySQLTable table) {
                    generate(new MySQLToolTableTruncate(), settings -> settings.setForce(chosen.contains(Option.DISABLE_FOREIGN_KEY_CHECKS)),
                        session, table, actions);
                } else if (object instanceof OracleTable table) {
                    generate(new OracleToolTableTruncate(), settings -> settings.setReusable(chosen.contains(Option.REUSE_STORAGE)),
                        session, table, actions);
                } else if (object instanceof AltibaseTable table) {
                    generate(new AltibaseToolTableTruncate(), null, session, table, actions);
                } else if (object instanceof SQLServerTable table) {
                    actions.add(new SQLDatabasePersistAction(
                        "TRUNCATE TABLE " + DBUtils.getObjectFullName(table, DBPEvaluationContext.DDL))); //$NON-NLS-1$
                }
            }
            case TABLE_TTL -> {
                // The statement is the server extension's (supports() made sure it offers it)
                if (object instanceof DBSTable table && commandSettings instanceof AltibaseTableTtl.Change change) {
                    actions.add(new SQLDatabasePersistAction(Objects.requireNonNull(AltibaseTableTtl.forTable(table)).getStatement(table, change)));
                }
            }
            case ENABLE_TRIGGER -> {
                if (object instanceof PostgreTriggerBase trigger) {
                    generate(new PostgreToolTableTriggerEnable(), null, session, trigger, actions);
                } else if (object instanceof SQLServerTableTrigger trigger) {
                    generate(new SQLServerToolTableTriggerEnable(), null, session, trigger, actions);
                } else if (object instanceof OracleTableTrigger trigger) {
                    generate(new OracleToolTableTriggerEnable(), null, session, trigger, actions);
                }
            }
            case DISABLE_TRIGGER -> {
                if (object instanceof PostgreTriggerBase trigger) {
                    generate(new PostgreToolTableTriggerDisable(), null, session, trigger, actions);
                } else if (object instanceof SQLServerTableTrigger trigger) {
                    generate(new SQLServerToolTableTriggerDisable(), null, session, trigger, actions);
                } else if (object instanceof OracleTableTrigger trigger) {
                    generate(new OracleToolTableTriggerDisable(), null, session, trigger, actions);
                }
            }
            case REFRESH_MATERIALIZED_VIEW -> {
                if (object instanceof PostgreMaterializedView view) {
                    // The tool's default is WITH NO DATA, which empties the view: only when chosen
                    generate(new PostgreToolMViewRefresh(), settings -> settings.setWithData(!chosen.contains(Option.WITH_NO_DATA)),
                        session, view, actions);
                } else if (object instanceof OracleMaterializedView view) {
                    generate(new OracleToolMViewRefresh(), settings -> {
                        settings.setFast(chosen.contains(Option.REFRESH_FAST));
                        settings.setForce(chosen.contains(Option.REFRESH_FORCE));
                        settings.setComplete(chosen.contains(Option.REFRESH_COMPLETE));
                        settings.setAlways(chosen.contains(Option.REFRESH_ALWAYS));
                        settings.setRecomputed(chosen.contains(Option.REFRESH_PCT));
                    }, session, view, actions);
                } else if (object instanceof AltibaseMaterializedView view) {
                    generate(new AltibaseToolMViewRefresh(), null, session, view, actions);
                }
            }
            case COMPILE -> {
                if (object instanceof OracleSourceObject sourceObject) {
                    actions.addAll(List.of(sourceObject.getCompileActions(session.getProgressMonitor())));
                } else if (object instanceof AltibaseView view) {
                    generate(new AltibaseToolViewCompile(), null, session, view, actions);
                } else if (object instanceof AltibaseProcedureStandAlone procedure) {
                    generate(new AltibaseToolProcedureCompile(), null, session, procedure, actions);
                } else if (object instanceof AltibasePackage altibasePackage) {
                    generate(new AltibaseToolPackageCompile(), null, session, altibasePackage, actions);
                }
            }
            case START_REPLICATION -> {
                if (object instanceof AltibaseReplication replication) {
                    generate(new AltibaseToolReplicationStart(), null, session, replication, actions);
                }
            }
            case STOP_REPLICATION -> {
                if (object instanceof AltibaseReplication replication) {
                    generate(new AltibaseToolReplicationStop(), null, session, replication, actions);
                }
            }
            case SYNC_REPLICATION -> {
                if (object instanceof AltibaseReplication replication) {
                    // Written like the START and STOP tools (the name as the catalog holds it)
                    actions.add(new SQLDatabasePersistAction(AltibaseConstants.ALTER_REPL_PREFIX + " " + replication.getName() + " SYNC")); //$NON-NLS-1$ //$NON-NLS-2$
                }
            }
            case TABLESPACE_ONLINE, TABLESPACE_OFFLINE -> {
                if (object instanceof AltibaseTablespace tablespace) {
                    actions.add(new SQLDatabasePersistAction(AltibaseTablespaceDDL.setOnline(tablespace, action == Action.TABLESPACE_ONLINE)));
                }
            }
            case TABLESPACE_AUTOEXTEND -> {
                if (object instanceof AltibaseTablespace tablespace && commandSettings instanceof AltibaseTablespaceDDL.Autoextend autoextend) {
                    actions.add(new SQLDatabasePersistAction(AltibaseTablespaceDDL.alterAutoextend(tablespace, autoextend)));
                }
            }
            case DATA_FILE_SETTINGS -> {
                if (object instanceof AltibaseDataFile4Disk file && commandSettings instanceof AltibaseTablespaceDDL.Space change) {
                    for (String sql : AltibaseTablespaceDDL.alterFile(file, change)) {
                        actions.add(new SQLDatabasePersistAction(sql));
                    }
                }
            }
            // Altibase-family jobs and queues
            case ENABLE_JOB, DISABLE_JOB -> {
                if (object instanceof AltibaseJob job) {
                    actions.add(new SQLDatabasePersistAction(AltibaseJobDDL.setJobEnabled(job, action == Action.ENABLE_JOB)));
                }
            }
            case JOB_SETTINGS -> {
                if (object instanceof AltibaseJob job && commandSettings instanceof AltibaseJobDDL.Change change) {
                    for (String sql : AltibaseJobDDL.alterJob(job, change)) {
                        actions.add(new SQLDatabasePersistAction(sql));
                    }
                }
            }
            case COMPACT_QUEUE -> {
                if (object instanceof AltibaseQueue queue) {
                    actions.add(new SQLDatabasePersistAction(AltibaseJobDDL.compactQueue(DBUtils.getObjectFullName(queue, DBPEvaluationContext.DDL))));
                }
            }
            // The statements are the server extension's
            case ENABLE_EXECUTION, DISABLE_EXECUTION -> {
                if (object instanceof AltibaseExecutionSettings executed) {
                    actions.add(new SQLDatabasePersistAction(executed.getEnableStatement(action == Action.ENABLE_EXECUTION)));
                }
            }
            case EXECUTION_SETTINGS -> {
                if (object instanceof AltibaseExecutionSettings executed && commandSettings instanceof AltibaseExecutionSettings.Settings change) {
                    for (String sql : executed.getSettingsStatements(change)) {
                        actions.add(new SQLDatabasePersistAction(sql));
                    }
                }
            }
            // SQL Server filegroups and database files
            case FILEGROUP_DEFAULT -> {
                if (object instanceof SQLServerFilegroup filegroup) {
                    actions.add(new SQLDatabasePersistAction(SQLServerStorageDDL.setDefault(filegroup)));
                }
            }
            case FILEGROUP_READ_ONLY, FILEGROUP_READ_WRITE -> {
                if (object instanceof SQLServerFilegroup filegroup) {
                    actions.add(new SQLDatabasePersistAction(SQLServerStorageDDL.setReadOnly(filegroup, action == Action.FILEGROUP_READ_ONLY)));
                }
            }
            case DATABASE_FILE_SETTINGS -> {
                if (object instanceof SQLServerDatabaseFile file && commandSettings instanceof SQLServerStorageDDL.FileSpec change) {
                    for (String sql : SQLServerStorageDDL.modifyFile(file, change)) {
                        actions.add(new SQLDatabasePersistAction(sql));
                    }
                }
            }
        }
    }

    //////////////////////////////////////////////////////////
    // Oracle tablespaces and data files (app change #127)

    private static boolean supportsOracleStorage(@NotNull Action action, @NotNull DBSObject object) {
        return switch (action) {
            case TABLESPACE_ONLINE, TABLESPACE_OFFLINE -> object instanceof OracleTablespace tablespace && tablespace.supportsOnlineChange();
            case TABLESPACE_READ_ONLY, TABLESPACE_READ_WRITE -> object instanceof OracleTablespace tablespace && tablespace.supportsReadOnlyChange();
            case DATA_FILE_SETTINGS -> object instanceof OracleDataFile file && file.getTablespace().supportsFileChanges();
            default -> false;
        };
    }

    /**
     * Whether Make Read-Only (Make Read-Write) changes an Oracle tablespace as the model read it: only an online read-write
     * (a read-only) one. An offline tablespace takes neither (ORA-01539, ORA-01646).
     */
    public static boolean changesTablespaceReadOnly(@NotNull Action action, @NotNull DBSObject object) {
        return object instanceof OracleTablespace tablespace && tablespace.getStatus()
            == (action == Action.TABLESPACE_READ_ONLY ? OracleTablespace.Status.ONLINE : OracleTablespace.Status.READ_ONLY);
    }

    private static void addOracleStorageActions(
        @NotNull Action action,
        @NotNull DBSObject object,
        @Nullable Object commandSettings,
        @NotNull List<DBEPersistAction> actions
    ) {
        if (object instanceof OracleTablespace tablespace) {
            switch (action) {
                case TABLESPACE_ONLINE, TABLESPACE_OFFLINE ->
                    actions.add(new SQLDatabasePersistAction(OracleTablespaceDDL.setOnline(tablespace, action == Action.TABLESPACE_ONLINE)));
                case TABLESPACE_READ_ONLY, TABLESPACE_READ_WRITE ->
                    actions.add(new SQLDatabasePersistAction(OracleTablespaceDDL.setReadOnly(tablespace, action == Action.TABLESPACE_READ_ONLY)));
                default -> {
                    // Not supported (supportsOracleStorage)
                }
            }
        } else if (object instanceof OracleDataFile file && action == Action.DATA_FILE_SETTINGS
            && commandSettings instanceof OracleTablespaceDDL.Space change) {
            for (String sql : OracleTablespaceDDL.alterFile(file, change)) {
                actions.add(new SQLDatabasePersistAction(sql));
            }
        }
    }

    private static <T extends DBSObject, S extends SQLToolExecuteSettings<T>> void generate(
        @NotNull SQLToolExecuteHandler<T, S> tool,
        @Nullable Consumer<S> configure,
        @NotNull DBCSession session,
        @NotNull T object,
        @NotNull List<DBEPersistAction> actions
    ) throws DBCException {
        S settings = tool.createToolSettings();
        if (configure != null) {
            configure.accept(settings);
        }
        tool.generateObjectQueries(session, settings, actions, object);
    }
}
