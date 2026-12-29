/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.model.exec;

import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.connection.DBPCompanyPolicy;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPConnectionType;
import com.seizia.chromite.model.data.*;
import com.seizia.chromite.model.edit.DBECommand;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.impl.AbstractExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistActionComment;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.net.DBWForwarder;
import com.seizia.chromite.model.net.DBWHandlerConfiguration;
import com.seizia.chromite.model.net.DBWHandlerType;
import com.seizia.chromite.model.net.DBWNetworkHandler;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.qm.QMTransactionState;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.*;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLState;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.model.struct.rdb.DBSSchema;
import com.seizia.chromite.model.struct.rdb.DBSTable;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import com.seizia.chromite.model.virtual.DBVEntity;
import com.seizia.chromite.model.virtual.DBVEntityConstraint;
import com.seizia.chromite.model.virtual.DBVUtils;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.jobs.DefaultInvalidationFeedbackHandler;
import com.seizia.chromite.runtime.jobs.InvalidateJob;
import com.seizia.chromite.runtime.jobs.TransactionRecoveryGuard;
import com.seizia.chromite.runtime.net.GlobalProxyAuthenticator;
import org.jkiss.utils.CommonUtils;

import java.lang.reflect.InvocationTargetException;
import java.net.Authenticator;
import java.nio.channels.ClosedByInterruptException;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.util.*;
import java.util.function.UnaryOperator;

/**
 * Execution utils
 *
 * 변경 이력:
 * - 2026-11-07 {@code isExecutionInProgress}를 지움: 유일한 사용처(업스트림 유휴 트랜잭션 롤백)가 문맥별 확인
 *   ({@code IdleTransactionMonitor})으로 바뀜 (docs/chromite/idle-transactions.md)
 * - 2026-11-07 {@link #tryExecuteRecover}: 복구가 열린 트랜잭션을 끝내게 되면(중단된 트랜잭션 롤백, 끊긴 연결 다시 연결)
 *   복구하지 않고 원래 오류로 멈추며 사용자에게 알림({@code TransactionRecoveryGuard}, docs/chromite/transactions.md
 *   "오류 복구와 열린 트랜잭션")
 * - 2026-11-08 {@link #tryExecuteRecover}: 끊긴 문맥이 격리 문맥(쿼리 창의 자기 세션)이면 데이터 소스 전체 대신 그 문맥만 다시 엶
 *   ({@code TransactionRecoveryGuard.reopenLostSession}, docs/chromite/transactions.md "끊긴 세션의 쿼리 창")
 * - 2026-11-12 {@link #allowRecoveryAgain}, {@link #preventRecovery}: 복구 실패 표시({@code recoveryFailed})를 호출자가 정함.
 *   같은 읽기 안에서 복구가 한 번 실패하면 사용자가 고른 다시 시도도 다시 연결하지 않았고, 데이터 전송 원본 읽기의 복구는 넣기에 이미
 *   넘긴 행을 처음부터 다시 읽어 두 번 넣었다 (docs/chromite/swing-data-transfer.md "연결이 끊긴 넣기")
 * - 2026-11-12 {@link #tryExecuteReconnectOnly}: 쓰는 작업(결과 표 저장, 개체 변경 저장)은 연결이 끊기면 다시 연결만 하고 다시 보내지
 *   않는다. 전에는 복구가 저장을 통째로 다시 실행해, 자동 커밋이면 끊기기 전에 반영된 문장이 두 번 실행되었다 (앱 변경 #86,
 *   docs/chromite/transactions.md "연결이 끊긴 쿼리")
 * - 2026-11-15 {@link #bindAttributes}: 쿼리 글이 단일 원본 테이블을 스키마·카탈로그로 한정했는데 모델에서 풀리지 않으면, 컨테이너
 *   없는 열의 테이블 이름(SQLite 드라이버)을 기본 컨테이너의 이름으로 다시 읽지 않는다. SQLite에서 ATTACH한 데이터베이스·{@code temp}의
 *   테이블이 주 데이터베이스의 같은 이름 테이블에 묶여 편집이 그 테이블에 쓰던 결함(앱 변경 #125,
 *   docs/chromite/swing-frontend.md "결과 그리드의 테이블 묶기")
 * - 2026-11-22 {@link #isInterruption}: 드라이버의 취소 보고 없이 이 프로세스 안의 중단(스레드 인터럽트, 취소된 모니터)만 묻는다.
 *   {@link #isExecutionCanceled}는 누구의 취소인지 모른다: 여러 드라이버가 문장 시간 초과·다른 세션의 취소를 사용자의 취소와 같은
 *   오류로 알린다. 사용자의 취소인지는 취소를 요청했는지 아는 쪽(모니터, 진행 창)이 정한다 (앱 변경 #169,
 *   docs/chromite/swing-frontend.md "DB별 취소 오류의 분류")
 * - 2026-12-13 {@link #getResultSetReadOnlyStatus}: 이유 문구를 {@code ModelMessages}에서 가져온다. 결과 뷰어의 읽기 전용 줄에
 *   그대로 보이는 화면 문구라 한국어 화면에 영어 이유가 섞였다 (앱 변경 336, docs/chromite/swing-frontend.md "편집 가능 판단")
 * - 2026-12-15 {@link #bindAttributes}: 결과 집합을 설명하는 쿼리를 호출자가 정할 수 있다({@code resultQuery}). 여러 문장 배치의
 *   쿼리 글은 첫 문장으로만 해석되어, SQL Server 배치의 둘째 이후 결과의 같은 이름 열이 첫 문장의 테이블과 그 키에 묶여 편집이
 *   그 테이블에 쓰였다. 문장 하나인 쿼리는 호출자가 그대로 넘긴다 (앱 변경 408, docs/chromite/swing-frontend.md "결과 그리드의 테이블 묶기")
 * - 2026-12-19 {@link #isAttributeReadOnly}, {@link #getAttributeReadOnlyStatus}: 데이터베이스가 늘 값을 만드는 열({@link #isGeneratedAlways}:
 *   생성 열, GENERATED ALWAYS identity)은 읽기 전용. 전에는 JDBC 메타데이터의 읽기 전용 표시(늘 거짓)만 보아 그리드가 값을 받고
 *   저장이 서버 오류로 실패했다 (결함 460, docs/chromite/swing-grid-editing.md "데이터베이스가 만드는 열")
 * - 2026-12-19 {@link #isGeneratedAlways(DBSAttributeBase)}: 결과 열과 테이블 열 모두에 쓰는 같은 판단. SQL 생성·SQL 내보내기가
 *   그런 열을 INSERT 열 목록과 UPDATE SET에 써서 그 글을 실행하면 서버가 거절했다 (결함 463, docs/chromite/swing-result-generate-sql.md
 *   "데이터베이스가 만드는 열")
 * - 2026-12-26 {@link #changeDefaultObject}: 찾지 못한 DB·스키마와 서버가 받지 않은 전환을 오류로 알린다. 전에는 조용히 아무것도 하지 않아
 *   호출자(쿼리 창, 예약 실행, 내보내기, 작업)가 세션이 있던 다른 DB에서 문장을 실행했다. 이름은 {@link #findDefaultObject}로 찾는다
 *   (앱 변경 727, docs/chromite/swing-query-library.md "머리말 DB를 쓸 수 없을 때")
 * - 2026-12-26 {@link #returnToAutoCommit}: 스마트 커밋이 수동 커밋으로 바꾼 뒤 실패하거나 취소된 글이 남긴 변경이 있으면 자동 커밋으로
 *   되돌리지 않는다. 되돌리면 JDBC가 그 변경을 커밋한다 (작업 730, docs/chromite/connection-lifecycle.md "스마트 커밋")
 * - 2026-12-26 {@link #checkSmartAutoCommit}: 사용자가 연 트랜잭션 때문에 수동 커밋으로 바꿀 수 없으면(SQLite) 경고로 남기지 않는다
 *   (작업 748, docs/chromite/connection-lifecycle.md "SQLite의 BEGIN")
 * - 2026-12-27 {@link #isConnectionLost}, {@link #isAnswerLost}: 커밋의 답이 오지 않았는지의 판단을 화면 번들에서 옮김.
 *   {@link #tryExecuteRecover}는 답이 오지 않은 커밋이 든 작업을 다시 실행하지 않음 (작업 803, docs/chromite/transactions.md "답이 오지 않은 커밋")
 * - 2026-12-27 {@link #executeWithoutRecovery}: 알림 세션의 확인은 복구 없이 실행한다. 사용자가 시키지 않은 확인이 연결이 끊긴 것을 알았다고
 *   사용자의 세션을 다시 연결하면 안 된다 (작업 816, docs/chromite/server-alerts.md "알림 세션")
 * - 2026-12-27 {@link #executePersistActions}가 실행한 수를 돌려줌. 전에는 취소되어도 다 실행한 것처럼 돌아갔다
 *   (작업 837, docs/chromite/swing-table-designer.md "저장을 취소할 때")
 * - 2026-12-27 {@link #isCanceledByUser}: 여러 문장을 실행하는 곳이 드라이버의 취소 오류를 실패로 알리지 않게 (작업 844,
 *   docs/chromite/swing-table-designer.md "저장을 취소할 때")
 * - 2026-12-27 {@link #isStatementAnswerLost}: 서버가 스스로 멈춘 문장(시간 한도, KILL QUERY)을 끊긴 연결로 읽지 않음
 *   (작업 879, docs/chromite/transactions.md "답이 오지 않은 커밋")
 * - 2026-12-27 {@link #isStatementAnswerLost}, {@link #isAnswerLost}: 드라이버가 스스로 만든 취소 오류(SQL Server)도 답이 오지 않은 것.
 *   적용된 문장을 "적용하지 않음"이라고 했다 (작업 894, docs/chromite/transactions.md "드라이버가 만든 취소")
 * - 2026-12-28 {@link #bindAttributes}: 쿼리의 결과 열은 {@link ResultColumnTables}가 증명한 테이블 열에만 잇는다. 드라이버의 테이블
 *   이름과 결과 열의 이름만 맞으면 이어서, 하위 쿼리·CTE·자기 조인에서 별칭이 가린 다른 열이나 다른 행을 고치고 지웠다
 *   (작업 1021, docs/chromite/swing-grid-editing.md "결과 열이 어느 테이블의 열인지")
 * - 2026-12-28 {@link #returnToAutoCommit}: 실패한 글이 스스로 수동 커밋을 정했으면 되돌리지 않음
 *   (작업 1043, docs/chromite/connection-lifecycle.md "입력한 커밋 방식")
 * - 2026-12-29 {@link #bindAttributes(DBCSession, DBSEntity, DBCResultSet, DBDAttributeBinding[], boolean, boolean)}: 데이터 전송이 드라이버가
 *   테이블을 알리지 않는 열도 이을지 정함. SQL 내보내기만 잇는다 (작업 1169, docs/chromite/swing-data-transfer.md "SQL 내보내기가 빼는 열")
 * - 2026-12-29 같은 메서드: 새 테이블의 열을 정하는 쪽은 첫 행의 값이 다른 형식이어도 테이블 열에 이음. SQLite의 형식 없는 열이 첫 행의
 *   형식으로 만들어졌다 (작업 1004, docs/chromite/sqlite-untyped-columns.md "쿼리 결과의 새 열")
 * - 2026-12-29 {@link #isLoginRefused}: 여러 연결의 테스트가 쓰던 판단을 화면 번들에서 옮김. 연결도 쓴다 (작업 1252)
 * - 2026-12-29 SQL이 다른 열로 읽을 이름의 열은 읽기 전용이고 행을 찾는 키가 되지 않음({@link #getWriteRefusal}). 셀 "v"를 고치면 열 v가
 *   바뀌었다 (작업 979, docs/chromite/generic-keys.md "이름이 따옴표째인 열")
 * - 2026-12-29 {@link #withoutStatement(DBException)}: 비밀번호가 든 문장의 오류를 로그에 남겨도 문장이 남지 않게 함 (작업 1316,
 *   docs/chromite/password-handling.md "거절된 문장의 오류")
 */
public class DBExecUtils {

    public static final int DEFAULT_READ_FETCH_SIZE = 10000;

    private static final Log log = Log.getLog(DBExecUtils.class);

    private static final String SQL_STATE_CONNECTION = "08";
    private static final String SQL_STATE_AUTHORIZATION = "28";

    /**
     * Current execution context. Used by global authenticators and network handlers
     */
    private static final ThreadLocal<DBPDataSourceContainer> ACTIVE_CONTEXT = new ThreadLocal<>();
    private static final List<DBPDataSourceContainer> ACTIVE_CONTEXTS = new ArrayList<>();
    public static final boolean BROWSE_LAZY_ASSOCIATIONS = false;
    private static final ThreadLocal<RecoveryState> recoveryStack = new ThreadLocal<>();

    private static class RecoveryState {
        int recoveryDepth;
        boolean recoveryFailed;
    }

    @Nullable
    public static DBPDataSourceContainer getCurrentThreadContext() {
        return ACTIVE_CONTEXT.get();
    }

    @NotNull
    public static List<DBPDataSourceContainer> getActiveContexts() {
        synchronized (ACTIVE_CONTEXTS) {
            return new ArrayList<>(ACTIVE_CONTEXTS);
        }
    }

    public static void startContextInitiation(@NotNull DBPDataSourceContainer context) {
        ACTIVE_CONTEXT.set(context);
        synchronized (ACTIVE_CONTEXTS) {
            ACTIVE_CONTEXTS.add(context);
        }
        // Set proxy auth (if required)
        // Note: authenticator may be changed by Eclipse framework on startup or later.
        // That's why we set new default authenticator on connection initiation
        boolean hasProxy = false;
        DBPConnectionConfiguration configuration = DBWorkbench.isDistributed()
            ? context.getActualConnectionConfiguration()
            : context.getConnectionConfiguration();
        for (DBWHandlerConfiguration handler : configuration.getHandlers()) {
            if (handler.isEnabled() && handler.getType() == DBWHandlerType.PROXY) {
                hasProxy = true;
                break;
            }
        }
        if (hasProxy) {
            Authenticator.setDefault(new GlobalProxyAuthenticator());
        }
    }

    public static void finishContextInitiation(@NotNull DBPDataSourceContainer context) {
        ACTIVE_CONTEXT.remove();
        synchronized (ACTIVE_CONTEXTS) {
            ACTIVE_CONTEXTS.remove(context);
        }
    }

    @Nullable
    public static DBPDataSourceContainer findConnectionContext(@NotNull String host, int port, @Nullable String path) {
        DBPDataSourceContainer curContext = getCurrentThreadContext();
        if (curContext != null) {
            return contextMatches(host, port, curContext) ? curContext : null;
        }
        synchronized (ACTIVE_CONTEXTS) {
            for (DBPDataSourceContainer ctx : ACTIVE_CONTEXTS) {
                if (contextMatches(host, port, ctx)) {
                    return ctx;
                }
            }
        }
        return null;
    }

    private static boolean contextMatches(@NotNull String host, int port, @NotNull DBPDataSourceContainer ctx) {
        DBPConnectionConfiguration cfg = ctx.getConnectionConfiguration();
        if (CommonUtils.equalObjects(cfg.getHostName(), host) && String.valueOf(port).equals(cfg.getHostPort())) {
            return true;
        }
        for (DBWNetworkHandler networkHandler : ctx.getActiveNetworkHandlers()) {
            if (networkHandler instanceof DBWForwarder && ((DBWForwarder) networkHandler).matchesParameters(host, port)) {
                return true;
            }
        }
        return false;
    }

    @NotNull
    public static DBPErrorAssistant.ErrorType discoverErrorType(@Nullable DBPDataSource dataSource, @NotNull Throwable error) {
        if (dataSource == null) {
            for (Throwable cause = error; cause != null; cause = cause.getCause()) {
                if (cause instanceof DBDatabaseException databaseException) {
                    dataSource = databaseException.getDataSource();
                    if (dataSource != null) {
                        break;
                    }
                }
            }
        }
        if (dataSource == null) {
            return DBPErrorAssistant.ErrorType.NORMAL;
        }
        DBPErrorAssistant errorAssistant = DBUtils.getAdapter(DBPErrorAssistant.class, dataSource);
        if (errorAssistant != null) {
            return errorAssistant.discoverErrorType(error);
        }

        return DBPErrorAssistant.ErrorType.NORMAL;
    }

    /**
     * The error of a statement that contains a password, without the statement. Oracle's driver puts it in the cause of its
     * exception, and the log prints the causes. The driver's message, SQLState and error number stay.
     */
    @NotNull
    public static SQLException withoutStatement(@NotNull SQLException error) {
        // The type tells that the answer never came (isAnswerLost)
        SQLException copy = error instanceof SQLTimeoutException
            ? new SQLTimeoutException(error.getMessage(), error.getSQLState(), error.getErrorCode())
            : new SQLException(error.getMessage(), error.getSQLState(), error.getErrorCode());
        copy.setStackTrace(error.getStackTrace());
        return copy;
    }

    /**
     * {@link #withoutStatement(SQLException)} for an error that wraps the driver's.
     */
    @NotNull
    public static DBException withoutStatement(@NotNull DBException error) {
        for (Throwable cause = error.getCause(); cause != null && cause.getCause() != cause; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                SQLException copy = withoutStatement(sql);
                DBCExecutionContext context = error instanceof DBCException dbc ? dbc.getExecutionContext() : null;
                return context == null ? new DBCException(error.getMessage(), copy) : new DBCException(error.getMessage(), copy, context);
            }
        }
        return error;
    }

    /**
     * The server refused the login: the driver's error assistant or an SQLState of class 28 (invalid authorization
     * specification). A network error or a timeout is not one.
     */
    public static boolean isLoginRefused(@NotNull Throwable error) {
        if (discoverErrorType(null, error) == DBPErrorAssistant.ErrorType.AUTHENTICATION_FAILED) {
            return true;
        }
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getSQLState() != null && sql.getSQLState().startsWith(SQL_STATE_AUTHORIZATION)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The error says that the connection was lost: the driver's error assistant or an SQLState of class 08 (connection
     * exception). Suppressed errors count too: {@link #tryExecuteReconnectOnly} reports a loss after which it reconnected
     * that way.
     */
    public static boolean isConnectionLost(@Nullable DBPDataSource dataSource, @NotNull Throwable error) {
        for (Throwable cause = error; cause != null && cause.getCause() != cause; cause = cause.getCause()) {
            if (discoverErrorType(dataSource, cause) == DBPErrorAssistant.ErrorType.CONNECTION_LOST
                || cause instanceof SQLException sql && sql.getSQLState() != null && sql.getSQLState().startsWith(SQL_STATE_CONNECTION)
            ) {
                return true;
            }
            for (Throwable suppressed : cause.getSuppressed()) {
                if (isConnectionLost(dataSource, suppressed)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether the error of a commit means that the server's answer never came (the connection was lost, a timeout, a cancel
     * the driver reported itself), so that the commit may or may not have been done. For any other statement: {@link #isStatementAnswerLost}.
     */
    public static boolean isAnswerLost(@Nullable DBPDataSource dataSource, @NotNull Throwable error) {
        for (Throwable cause = error; cause != null && cause.getCause() != cause; cause = cause.getCause()) {
            if (cause instanceof SQLTimeoutException || isCancelOfDriver(cause)) {
                return true;
            }
        }
        return isConnectionLost(dataSource, error);
    }

    /**
     * Whether the error of a statement leaves open if it was done: the connection was lost, or a timeout or cancel that the
     * server did not report itself. MariaDB's and Oracle's drivers also throw {@link SQLTimeoutException} for a statement that the server
     * stopped (a time limit, KILL QUERY). Not for a commit ({@link #isAnswerLost}): one that was stopped may have been done.
     * The unanswered commit of a change that is saved with its own commit counts.
     */
    public static boolean isStatementAnswerLost(@Nullable DBPDataSource dataSource, @NotNull Throwable error) {
        for (Throwable cause = error; cause != null && cause.getCause() != cause; cause = cause.getCause()) {
            if (cause instanceof DBCUnansweredCommitException
                || isCancelOfDriver(cause)
                || cause instanceof SQLTimeoutException timeout && !isStoppedByServer(dataSource, timeout)
            ) {
                return true;
            }
        }
        return isConnectionLost(dataSource, error);
    }

    /**
     * SQL Server's driver raises the error of a cancel itself, also when the statement was done and just the answer came late.
     * The class HY of its SQLState is for errors of the driver's own interface. No number alone tells nothing: PostgreSQL's
     * server has none, and reports the cancel itself with a state of its own.
     */
    private static boolean isCancelOfDriver(@NotNull Throwable error) {
        return error instanceof SQLException sql && sql.getErrorCode() == 0 && SQLState.SQL_HY008.getCode().equals(sql.getSQLState());
    }

    /**
     * Only with an error number of the server. SQL Server's driver raises its timeout itself, without one, and also when the
     * statement was done and just the answer came late.
     */
    private static boolean isStoppedByServer(@Nullable DBPDataSource dataSource, @NotNull SQLTimeoutException error) {
        return error.getErrorCode() > 0
            && (SQLState.SQL_70100.getCode().equals(error.getSQLState())
            || discoverErrorType(dataSource, error) == DBPErrorAssistant.ErrorType.EXECUTION_CANCELED);
    }

    /**
     * Whether a statement's error is the driver's report of the user's own cancel ({@link #isExecutionCanceled}, and the
     * task's monitor is canceled). A lost connection is not, nor is a commit whose answer never came: the changes may be
     * saved.
     */
    public static boolean isCanceledByUser(@NotNull DBRProgressMonitor monitor, @Nullable DBPDataSource dataSource, @NotNull Throwable error) {
        return monitor.isCanceled() && !DBCUnansweredCommitException.isCauseOf(error) && isExecutionCanceled(dataSource, error);
    }

    /**
     * Whether the error reports a canceled execution: an interruption ({@link #isInterruption}) or a database error that the
     * connection's error assistant calls {@link DBPErrorAssistant.ErrorType#EXECUTION_CANCELED}.
     * <p>
     * It does not tell whose cancel it was. Several drivers report a statement timeout and a cancel sent from another session
     * with the same error as the user's own cancel. Code that treats the cancel as the user's must also know that the user
     * asked for it (a canceled progress monitor, a pressed Cancel).
     */
    public static boolean isExecutionCanceled(@Nullable DBPDataSource dataSource, @NotNull Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (isInterruptionOnly(t)) {
                return true;
            }
            if (discoverErrorType(dataSource, t) == DBPErrorAssistant.ErrorType.EXECUTION_CANCELED) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }

    /**
     * Whether the error, or one of its causes, is an interruption of the work in this process (the thread was interrupted,
     * or the work stopped at a canceled progress monitor), not an error the database reported.
     */
    public static boolean isInterruption(@NotNull Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (isInterruptionOnly(t)) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }

    private static boolean isInterruptionOnly(@NotNull Throwable error) {
        return error instanceof InterruptedException ||
            error instanceof DBInterruptedException ||
            error instanceof ClosedByInterruptException;
    }

    /**
     * Runs the runnable and, when it fails because the transaction was aborted or the connection was lost, recovers
     * (rolls back the aborted transaction or reconnects) and runs it again. When only the failed isolated context's
     * session was lost, it reopens that context alone. It does not recover when that would end a transaction with the
     * user's statements: it then fails with the error and the user is told ({@link TransactionRecoveryGuard}). After a
     * commit that was not answered ({@link DBCUnansweredCommitException}) it reconnects but does not run the runnable again:
     * its work may be saved.
     *
     * @param param DBRProgressProgress monitor or DBCSession
     *
     */
    public static <T> boolean tryExecuteRecover(
        @NotNull T param,
        @NotNull DBPDataSource dataSource,
        @NotNull DBRRunnableParametrized<T> runnable
    ) throws DBException {
        RecoveryState recoveryState = DBExecUtils.recoveryStack.get();
        if (recoveryState == null) {
            recoveryState = new RecoveryState();
            DBExecUtils.recoveryStack.set(recoveryState);
        }

        try {
            recoveryState.recoveryDepth++;

            int tryCount = 1;
            boolean recoverEnabled = !recoveryState.recoveryFailed &&
                dataSource.getContainer().getPreferenceStore().getBoolean(ModelPreferences.EXECUTE_RECOVER_ENABLED);
            if (recoverEnabled) {
                tryCount += dataSource.getContainer().getPreferenceStore().getInt(ModelPreferences.EXECUTE_RECOVER_RETRY_COUNT);
            }
            // The session's transaction before the first try: what a recovery would end besides this operation
            TransactionRecoveryGuard.Attempt attempt = recoverEnabled && param instanceof DBCSession session
                ? TransactionRecoveryGuard.Attempt.start(session.getExecutionContext()) : null;
            Throwable lastError = null;
            for (int i = 0; i < tryCount; i++) {
                if (lastError != null && DBCUnansweredCommitException.isCauseOf(lastError)) {
                    break;
                }
                try {
                    runnable.run(param);
                    lastError = null;
                    break;
                } catch (InvocationTargetException e) {
                    lastError = e.getTargetException();
                } catch (InterruptedException e) {
                    log.error("Operation interrupted");
                    return false;
                } catch (Exception e) {
                    lastError = e;
                }
                if (!recoverEnabled || recoveryState.recoveryFailed) {
                    // Can't recover
                    break;
                }
                DBPErrorAssistant.ErrorType errorType = discoverErrorType(dataSource, lastError);
                if (errorType != DBPErrorAssistant.ErrorType.TRANSACTION_ABORTED && errorType != DBPErrorAssistant.ErrorType.CONNECTION_LOST) {
                    // Some other error
                    break;
                }
                DBRProgressMonitor monitor;
                if (param instanceof DBRProgressMonitor) {
                    monitor = (DBRProgressMonitor) param;
                } else if (param instanceof DBCSession) {
                    monitor = ((DBCSession) param).getProgressMonitor();
                } else {
                    monitor = new VoidProgressMonitor();
                }
                if (!monitor.isCanceled()) {

                    if (errorType == DBPErrorAssistant.ErrorType.TRANSACTION_ABORTED) {
                        // Transaction aborted
                        DBCExecutionContext executionContext = null;
                        if (lastError instanceof DBCException) {
                            executionContext = ((DBCException) lastError).getExecutionContext();
                        }
                        if (TransactionRecoveryGuard.holdAbortedTransactionRollback(dataSource, executionContext, attempt)) {
                            // The rollback would discard the user's statements without asking: stop with the error
                            break;
                        }
                        if (executionContext != null) {
                            log.debug("Invalidate context [" + executionContext.getDataSource().getContainer().getName() + "/" + executionContext.getContextName() + "] transactions");
                        } else {
                            log.debug("Invalidate datasource [" + dataSource.getContainer().getName() + "] transactions");
                        }
                        InvalidateJob.invalidateTransaction(monitor, dataSource, executionContext);
                    } else {
                        DBCExecutionContext failedContext = attempt != null ? attempt.context()
                            : lastError instanceof DBCException dbce ? dbce.getExecutionContext() : null;
                        if (failedContext != null && TransactionRecoveryGuard.reopenLostSession(monitor, failedContext, lastError, attempt)) {
                            // Only the failed isolated session was lost and it was reopened alone: try again in it
                            continue;
                        }
                        if (TransactionRecoveryGuard.holdReconnect(dataSource, lastError, attempt, false)) {
                            // Reconnecting would end open transactions without asking: stop with the error
                            break;
                        }
                        // Do not recover if connection was canceled
                        log.debug("Invalidate datasource '" + dataSource.getContainer().getName() + "' connections...");
                        InvalidateJob.invalidateDataSource(
                            monitor,
                            dataSource,
                            false,
                            true,
                            new DefaultInvalidationFeedbackHandler()
                        );
                        if (i < tryCount - 1) {
                            log.error("Operation failed. Retry count remains = " + (tryCount - i - 1), lastError);
                        }
                    }
                }

            }
            if (lastError != null) {
                recoveryState.recoveryFailed = true;
                if (lastError instanceof DBException dbe) {
                    throw dbe;
                } else {
                    throw new DBDatabaseException(lastError, dataSource);
                }
            }
            return true;
        } finally {
            recoveryState.recoveryDepth--;
            if (recoveryState.recoveryDepth == 0) {
                recoveryStack.set(null);
            }
        }
    }

    /**
     * Runs an operation that writes (saving edited rows, the statements of an object change). When it fails because the
     * connection was lost, the recovery of {@link #tryExecuteRecover} reconnects, so that the next save can work, but the
     * operation is not run again: what it sent before the loss may be saved and the statement in flight may or may not
     * have been done. It fails with {@code ModelMessages.error_save_connection_lost}, which keeps the original error as
     * suppressed (not as the cause, so that nothing reads it as a lost connection again).
     */
    public static <T> void tryExecuteReconnectOnly(
        @NotNull T param,
        @NotNull DBPDataSource dataSource,
        @NotNull DBRRunnableParametrized<T> runnable
    ) throws DBException {
        Throwable[] firstError = {null};
        int[] tries = {0};
        tryExecuteRecover(param, dataSource, p -> {
            if (tries[0]++ > 0) {
                DBException stop = new DBException(NLS.bind(ModelMessages.error_save_connection_lost,
                    firstError[0] == null ? "" : firstError[0].getMessage())); //$NON-NLS-1$
                if (firstError[0] != null) {
                    stop.addSuppressed(firstError[0]);
                }
                throw stop;
            }
            try {
                runnable.run(p);
            } catch (InvocationTargetException e) {
                firstError[0] = e.getTargetException();
                throw e;
            } catch (DBException e) {
                firstError[0] = e;
                throw e;
            }
        });
    }

    /**
     * The user chose to try again after a failed recovery: the next {@link #tryExecuteRecover} on this thread may
     * recover (reconnect) again. A failed recovery switches recovery off until the outermost recovered operation ends,
     * so that the operations around it do not reconnect and repeat themselves; a Retry the user asked for is a new
     * attempt of the failed operation. Call it only where repeating the operation is safe.
     */
    public static void allowRecoveryAgain() {
        RecoveryState recoveryState = recoveryStack.get();
        if (recoveryState != null) {
            recoveryState.recoveryFailed = false;
        }
    }

    /**
     * The operation running in {@link #tryExecuteRecover} cannot be repeated (it already handed results on that a repeat
     * would hand on twice): the recoveries around it on this thread do not run it again after its error.
     */
    public static void preventRecovery() {
        RecoveryState recoveryState = recoveryStack.get();
        if (recoveryState != null) {
            recoveryState.recoveryFailed = true;
        }
    }

    /**
     * Runs work whose failure must not recover anything: every {@link #tryExecuteRecover} inside it, on this thread, runs
     * its operation once and gives its error, without rolling back or reconnecting any session. Only for work the user did
     * not ask for (the session of the server alerts). Unlike {@link #preventRecovery} it holds from the start, also when no
     * recovery is running around it.
     */
    public static void executeWithoutRecovery(@NotNull DBRRunnable runnable) throws DBException {
        RecoveryState recoveryState = recoveryStack.get();
        if (recoveryState == null) {
            recoveryState = new RecoveryState();
            recoveryStack.set(recoveryState);
        }
        boolean failedBefore = recoveryState.recoveryFailed;
        // Counts as an outer operation, so that the end of one inside does not forget the state
        recoveryState.recoveryDepth++;
        recoveryState.recoveryFailed = true;
        try {
            runnable.run();
        } finally {
            recoveryState.recoveryFailed = failedBefore;
            recoveryState.recoveryDepth--;
            if (recoveryState.recoveryDepth == 0) {
                recoveryStack.set(null);
            }
        }
    }

    public static void setStatementFetchSize(@NotNull DBCStatement dbStat, long firstRow, long maxRows, int fetchSize) {
        boolean useFetchSize = fetchSize > 0 || dbStat.getSession().getDataSource().getContainer().getPreferenceStore().getBoolean(ModelPreferences.RESULT_SET_USE_FETCH_SIZE);
        if (useFetchSize) {
            if (fetchSize <= 0) {
                fetchSize = DEFAULT_READ_FETCH_SIZE;
            }
            try {
                dbStat.setResultsFetchSize(
                    firstRow < 0 || maxRows <= 0 ? fetchSize : (int) (firstRow + maxRows));
            } catch (Exception e) {
                log.warn(e);
            }
        }
    }

    public static void executeScript(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull String jobName,
        @NotNull List<DBEPersistAction> persistActions
    ) throws DBException {
        try (DBCSession session = executionContext.openSession(monitor, DBCExecutionPurpose.UTIL, jobName)) {
            executeScript(session, persistActions.toArray(new DBEPersistAction[0]));
        }
    }

    public static void executeScript(@NotNull DBCSession session, @NotNull DBEPersistAction[] persistActions) {
        DBRProgressMonitor monitor = session.getProgressMonitor();
        boolean ignoreErrors = false;
        monitor.beginTask(session.getTaskTitle(), persistActions.length);
        try {
            for (DBEPersistAction action : persistActions) {
                if (monitor.isCanceled()) {
                    break;
                }
                if (!CommonUtils.isEmpty(action.getTitle())) {
                    monitor.subTask(action.getTitle());
                }
                try {
                    executePersistAction(session, action);
                } catch (Exception e) {
                    log.debug("Error executing query", e);
                    if (ignoreErrors) {
                        continue;
                    }
                    boolean keepRunning = true;
                    switch (DBWorkbench.getPlatformUI().showErrorStopRetryIgnore(session.getTaskTitle(), e, true)) {
                        case STOP:
                            keepRunning = false;
                            break;
                        case RETRY:
                            // just make it again
                            continue;
                        case IGNORE:
                            // Just do nothing
                            break;
                        case IGNORE_ALL:
                            ignoreErrors = true;
                            break;
                    }
                    if (!keepRunning) {
                        break;
                    }
                } finally {
                    monitor.worked(1);
                }
            }
        } finally {
            monitor.done();
        }
    }

    /**
     * Runs the actions in order.
     *
     * @return how many ran, fewer than given after a cancel; they stay as the session's commit mode has them
     */
    public static int executePersistActions(
        @NotNull DBCSession session,
        @NotNull DBEPersistAction[] persistActions
    ) throws DBException {
        DBRProgressMonitor monitor = session.getProgressMonitor();
        monitor.beginTask(session.getTaskTitle(), persistActions.length);
        int executed = 0;
        try {
            for (DBEPersistAction action : persistActions) {
                if (monitor.isCanceled()) {
                    break;
                }
                if (!CommonUtils.isEmpty(action.getTitle())) {
                    monitor.subTask(action.getTitle());
                }
                executePersistAction(session, action);
                executed++;
            }
        } finally {
            monitor.done();
        }
        return executed;
    }

    public static void executePersistAction(@NotNull DBCSession session, @NotNull DBEPersistAction action) throws DBException {
        if (action instanceof SQLDatabasePersistActionComment) {
            return;
        }
        String script = action.getScript();
        if (CommonUtils.isEmpty(script)) {
            action.afterExecute(session, null);
            return;
        }
        boolean statementProcessed = false;
        try (DBCStatement dbStat = DBUtils.createStatement(session, script, false)) {
            action.beforeExecute(session);
            dbStat.executeStatement();
            statementProcessed = true;
            if (action instanceof SQLDatabasePersistAction persistAction) {
                persistAction.afterExecute(session, dbStat, null);
            } else {
                action.afterExecute(session, null);
            }
        } catch (Throwable e) {
            if (!statementProcessed) {
                try {
                    action.afterExecute(session, e);
                } catch (Throwable ex) {
                    log.debug("Error during error handle", ex);
                }
            }
            throw e;
        }
    }

    public static boolean checkSmartAutoCommit(@NotNull DBCSession session, @NotNull String queryText) {
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(session.getExecutionContext());
        if (txnManager != null) {
            try {
                if (!txnManager.isAutoCommit()) {
                    return false;
                }

                SQLDialect sqlDialect = SQLUtils.getDialectFromDataSource(session.getDataSource());
                if (!sqlDialect.isTransactionModifyingQuery(queryText)) {
                    return false;
                }

                if (txnManager.isAutoCommit()) {
                    txnManager.setAutoCommit(session.getProgressMonitor(), false);
                    return true;
                }
            } catch (DBCException e) {
                if (QMUtils.getTransactionState(session.getExecutionContext()).isOpen()) {
                    // The user began a transaction that the driver can't take over (SQLite): the text runs in it, and the
                    // user ends it
                    log.debug("Smart commit stays in auto-commit: " + e.getMessage());
                } else {
                    log.warn(e);
                }
            }
        }
        return false;
    }

    /**
     * Returns the session to auto-commit after the text that {@link #checkSmartAutoCommit} switched it for failed or was
     * canceled. Not when the transaction may hold something, since switching the mode would commit it: the session then
     * stays in manual commit, and the user ends the transaction. An aborted transaction has nothing left to commit.
     * <p>
     * The text does not tell whether anything is left, not even a single INSERT. An earlier statement of a batch or a
     * procedure keeps its changes, SQL Server keeps the rows when only a trigger's RAISERROR failed, and SQLite the rows
     * before a conflict resolved by FAIL. So the database is asked, with a server round trip. One that can't be asked is
     * judged by the query manager's record.
     * <p>
     * Not either when the text set manual commit itself: that is the user's choice.
     */
    public static void returnToAutoCommit(@NotNull DBCSession session) throws DBCException {
        DBCExecutionContext context = session.getExecutionContext();
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(context);
        if (txnManager == null || txnManager.isManualCommitTyped()) {
            return;
        }
        QMTransactionState state = QMUtils.refreshTransactionState(context);
        if (state.isOpen() && !state.getHolds().contains(DBCServerTransaction.Hold.ABORTED)) {
            return;
        }
        txnManager.setAutoCommit(session.getProgressMonitor(), true);
    }

    /**
     * Makes a database and/or a schema the default of the context ({@link #changeDefaultObject}). Does nothing on a
     * connection whose sessions have no default database or schema to change.
     *
     * @throws DBException also when the database or schema is not found, or the session stays in another database
     */
    public static void setExecutionContextDefaults(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSource dataSource,
        @Nullable DBCExecutionContext executionContext,
        @Nullable String newInstanceName,
        @Nullable String curInstanceName,
        @Nullable String newObjectName
    ) throws DBException {
        DBSObjectContainer rootContainer = DBUtils.getAdapter(DBSObjectContainer.class, dataSource);
        if (rootContainer == null) {
            return;
        }

        DBCExecutionContextDefaults<?,?> contextDefaults = null;
        if (executionContext != null) {
            contextDefaults = executionContext.getContextDefaults();
        }
        if (contextDefaults != null && (contextDefaults.supportsSchemaChange() || contextDefaults.supportsCatalogChange())) {
            changeDefaultObject(monitor, rootContainer, contextDefaults, newInstanceName, curInstanceName, newObjectName);
        }
    }

    /**
     * Finds both names before anything changes, so that a name that is not found leaves the session where it is. Names of
     * a level the context does not change (a schema on SQL Server, a database on Oracle) are ignored: the caller compares
     * {@link DBCExecutionContextDefaults#getCachedDefault} when such a name matters.
     *
     * @param curCatalogName the context's database now, if the caller knows it: not looked up again (a list may hide it)
     * @throws DBException when the database or schema is not found, or the server did not take the database
     */
    @SuppressWarnings("unchecked")
    public static void changeDefaultObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSObjectContainer rootContainer,
        @NotNull DBCExecutionContextDefaults contextDefaults,
        @Nullable String newCatalogName,
        @Nullable String curCatalogName,
        @Nullable String newObjectName) throws DBException
    {
        DefaultObjects found = findDefaultObjects(monitor, rootContainer, contextDefaults, newCatalogName, curCatalogName, newObjectName);
        DBSCatalog newCatalog = found.catalog();
        DBSSchema newSchema = found.schema();

        boolean changeCatalog = newCatalog != null && !newCatalog.getName().equals(curCatalogName);

        if (newCatalog != null && newSchema != null && changeCatalog) {
            contextDefaults.setDefaultCatalog(monitor, newCatalog, contextDefaults.supportsSchemaChange() ? newSchema : null);
        } else if (newSchema != null && contextDefaults.supportsSchemaChange()) {
            contextDefaults.setDefaultSchema(monitor, newSchema);
        } else if (newCatalog != null && changeCatalog) {
            contextDefaults.setDefaultCatalog(monitor, newCatalog, null);
        }
        if (changeCatalog && !(newCatalog instanceof DBSInstance)) {
            // Some contexts only log the server's refusal (SQL Server: database offline, no access). A database that is an
            // instance of its own (PostgreSQL) reconnects, or moves the data source's default instance and not this context
            String catalogName = contextDefaults.getCachedDefault().catalogName();
            if (catalogName != null && !catalogName.equals(newCatalog.getName())) {
                throw new DBException(NLS.bind(ModelMessages.error_default_database_not_changed, newCatalog.getName(), catalogName));
            }
        }
    }

    /**
     * Refuses the names {@link #setExecutionContextDefaults} would refuse as not found, without changing the context: for
     * a caller that opens or leaves a session for them first.
     *
     * @throws DBException when the database or schema is not found
     */
    public static void checkExecutionContextDefaults(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSource dataSource,
        @NotNull DBCExecutionContext executionContext,
        @Nullable String newInstanceName,
        @Nullable String curInstanceName,
        @Nullable String newObjectName
    ) throws DBException {
        DBSObjectContainer rootContainer = DBUtils.getAdapter(DBSObjectContainer.class, dataSource);
        DBCExecutionContextDefaults<?, ?> contextDefaults = executionContext.getContextDefaults();
        if (rootContainer != null && contextDefaults != null) {
            findDefaultObjects(monitor, rootContainer, contextDefaults, newInstanceName, curInstanceName, newObjectName);
        }
    }

    private record DefaultObjects(@Nullable DBSCatalog catalog, @Nullable DBSSchema schema) {
    }

    @NotNull
    private static DefaultObjects findDefaultObjects(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSObjectContainer rootContainer,
        @NotNull DBCExecutionContextDefaults<?, ?> contextDefaults,
        @Nullable String newCatalogName,
        @Nullable String curCatalogName,
        @Nullable String newObjectName
    ) throws DBException {
        DBSCatalog newCatalog = null;
        DBSSchema newSchema = null;

        DBCCachedContextDefaults current = contextDefaults.getCachedDefault();
        if (newCatalogName != null) {
            DBSObject newInstance = findDefaultObject(monitor, rootContainer, newCatalogName);
            if (newInstance instanceof DBSCatalog catalog) {
                newCatalog = catalog;
            } else if (contextDefaults.supportsCatalogChange()
                && !newCatalogName.equals(curCatalogName != null ? curCatalogName : current.catalogName())) {
                throw new DBException(NLS.bind(ModelMessages.error_default_database_not_found,
                    newCatalogName, rootContainer.getDataSource().getContainer().getName()));
            }
        }
        // With a database, the name can only be a schema: not looked up where the session has no schema to change
        if (newObjectName != null && (newCatalog == null || contextDefaults.supportsSchemaChange())) {
            DBSObject newObject = findDefaultObject(monitor, newCatalog == null ? rootContainer : newCatalog, newObjectName);
            if (newObject instanceof DBSSchema schema) {
                newSchema = schema;
            } else if (newObject instanceof DBSCatalog catalog && newCatalogName == null) {
                newCatalog = catalog;
            } else if (contextDefaults.supportsSchemaChange() && !newObjectName.equals(current.schemaName())) {
                throw new DBException(NLS.bind(ModelMessages.error_default_schema_not_found,
                    newObjectName, newCatalog == null ? rootContainer.getDataSource().getContainer().getName() : newCatalog.getName()));
            }
        }
        return new DefaultObjects(newCatalog, newSchema);
    }

    /**
     * The database or schema of a name: the one spelled exactly so, else the one the model finds ignoring case where the
     * server does. A list that ignores case keeps one object per name; where several differ only in case (SQL Server with
     * a case-sensitive collation) a third spelling names none of them.
     */
    @Nullable
    public static DBSObject findDefaultObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSObjectContainer container,
        @NotNull String name
    ) throws DBException {
        DBSObject found = container.getChild(monitor, name);
        if (found == null || name.equals(found.getName())) {
            return found;
        }
        boolean ambiguous = false;
        for (DBSObject child : CommonUtils.safeCollection(container.getChildren(monitor))) {
            if (name.equals(child.getName())) {
                return child;
            }
            ambiguous |= child != found && name.equalsIgnoreCase(child.getName());
        }
        return ambiguous ? null : found;
    }

    public static void recoverSmartCommit(@NotNull DBCExecutionContext executionContext) {
        DBPDataSourceContainer container = executionContext.getDataSource().getContainer();
        DBPPreferenceStore preferenceStore = container.getPreferenceStore();
        DBPConnectionType connectionType = container.getConnectionConfiguration().getConnectionType();
        // First check specific datasource settings
        // Or use settings from the connection type
        boolean isSmartCommitEnable = preferenceStore.contains(ModelPreferences.TRANSACTIONS_SMART_COMMIT) ?
            preferenceStore.getBoolean(ModelPreferences.TRANSACTIONS_SMART_COMMIT) : connectionType.isSmartCommit();
        if (!isSmartCommitEnable) {
            return;
        }
        boolean isRecoverSmartCommitEnable = preferenceStore.contains(ModelPreferences.TRANSACTIONS_SMART_COMMIT_RECOVER) ?
            preferenceStore.getBoolean(ModelPreferences.TRANSACTIONS_SMART_COMMIT_RECOVER)
            : connectionType.isSmartCommitRecover();
        if (isRecoverSmartCommitEnable) {
            DBCTransactionManager transactionManager = DBUtils.getTransactionManager(executionContext);
            if (transactionManager != null) {
                new AbstractJob("Recover smart commit mode") {
                    @NotNull
                    @Override
                    protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                        if (!executionContext.isConnected()) {
                            return Status.OK_STATUS;
                        }
                        try {
                            monitor.beginTask("Switch to auto-commit mode", 1);
                            if (!transactionManager.isAutoCommit()) {
                                transactionManager.setAutoCommit(monitor,true);
                            }
                        } catch (DBCException e) {
                            log.debug("Error recovering smart commit mode: " + e.getMessage());
                        }
                        finally {
                            monitor.done();
                        }
                        return Status.OK_STATUS;
                    }
                }.schedule();
            }
        }
    }

    /**
     * Commit a transaction within the active context. If the context is in auto-commit mode, this method does nothing.
     *
     * @param monitor progress monitor
     * @param context execution context to commit the transaction for
     * @throws DBCException on any DB error during commit
     */
    public static void commitContextTransaction(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context
    ) throws DBCException {
        var manager = DBUtils.getTransactionManager(context);
        if (manager == null || manager.isAutoCommit()) {
            return;
        }
        try (DBCSession session = context.openSession(monitor, DBCExecutionPurpose.UTIL, "Commit transaction")) {
            manager.commit(session);
        }
    }

    @Nullable
    public static DBSEntityConstraint getBestIdentifier(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntity table,
        @NotNull DBDAttributeBinding[] bindings
    ) throws DBException {
        if (table instanceof DBSDocumentContainer documentContainer) {
            return new DBSDocumentConstraint(documentContainer);
        }
        List<DBSEntityConstraint> identifiers = new ArrayList<>(2);
        //List<DBSEntityConstraint> nonIdentifyingConstraints = null;

        {
            if (table instanceof DBSTable dbsTable && dbsTable.isView()) {
                // Skip physical identifiers for views. There are nothing anyway

            } else {
                // Check indexes first.
                if (table instanceof DBSTable dbsTable) {
                    try {
                        Collection<? extends DBSTableIndex> indexes = dbsTable.getIndexes(monitor);
                        if (!CommonUtils.isEmpty(indexes)) {
                            // First search for primary index
                            for (DBSTableIndex index : indexes) {
                                if (index.isPrimary() && DBUtils.isIdentifierIndex(monitor, index)) {
                                    identifiers.add(index);
                                    break;
                                }
                            }
                            // Then search for unique index
                            for (DBSTableIndex index : indexes) {
                                if (DBUtils.isIdentifierIndex(monitor, index) && !identifiers.contains(index)) {
                                    identifiers.add(index);
                                    break;
                                }
                            }
                        }
                    } catch (Exception e) {
                        // Indexes are not supported or not available
                        // Just skip them
                        log.debug("Error reading table indexes: " + e.getMessage());
                    }
                }
                try {
                    // Check constraints
                    Collection<? extends DBSEntityConstraint> constraints = table.getConstraints(monitor);
                    if (constraints != null) {
                        for (DBSEntityConstraint constraint : constraints) {
                            if (DBUtils.isIdentifierConstraint(monitor, constraint)) {
                                identifiers.add(constraint);
                            }/* else {
                                if (nonIdentifyingConstraints == null) nonIdentifyingConstraints = new ArrayList<>();
                                nonIdentifyingConstraints.add(constraint);
                            }*/
                        }
                    }
                } catch (Exception e) {
                    log.debug("Error reading table constraints: " + e.getMessage());
                }

            }
        }

        if (!CommonUtils.isEmpty(identifiers)) {
            // Find PK or unique key
            DBSEntityConstraint uniqueId = null;
            for (DBSEntityConstraint constraint : identifiers) {
                if (constraint instanceof DBSEntityReferrer referrer) {
                    if (isGoodReferrer(monitor, bindings, referrer)) {
                        if (referrer.getConstraintType() == DBSEntityConstraintType.PRIMARY_KEY) {
                            return referrer;
                        } else if (uniqueId == null &&
                            (referrer.getConstraintType().isUnique() ||
                                (referrer instanceof DBSTableIndex && ((DBSTableIndex) referrer).isUnique()))) {
                            uniqueId = referrer;
                        }
                    }
                } else {
                    uniqueId = constraint;
                }
            }
            if (uniqueId != null) {
                return uniqueId;
            }
        }

        {
            // Check for pseudo attrs (ROWID)
            // Do this after natural identifiers search (see #3829)
            for (DBDAttributeBinding column : bindings) {
                DBDPseudoAttribute pseudoAttribute = column instanceof DBDAttributeBindingMeta ? ((DBDAttributeBindingMeta) column).getPseudoAttribute() : null;
                if (pseudoAttribute != null && pseudoAttribute.getType() == DBDPseudoAttributeType.ROWID) {
                    return new DBDPseudoReferrer(table, column);
                }
            }
        }

        // No physical identifiers or row ids
        // Make new or use existing virtual identifier
        DBVEntity virtualEntity = DBVUtils.getVirtualEntity(table, true);
        return virtualEntity == null ? null : virtualEntity.getBestIdentifier();
    }

    private static boolean isGoodReferrer(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBDAttributeBinding[] bindings,
        @NotNull DBSEntityReferrer referrer
    ) throws DBException {
        if (referrer instanceof DBDPseudoReferrer) {
            return true;
        }
        Collection<? extends DBSEntityAttributeRef> references = referrer.getAttributeReferences(monitor);
        if (references == null || references.isEmpty()) {
            return referrer instanceof DBVEntityConstraint;
        }
        for (DBSEntityAttributeRef ref : references) {
            boolean refMatches = false;
            for (DBDAttributeBinding binding : bindings) {
                if (binding.matches(ref.getAttribute(), false) && getWriteRefusal(binding) == null) {
                    refMatches = true;
                    break;
                }
            }
            if (!refMatches) {
                return false;
            }
        }
        return true;
    }

    @NotNull
    public static DBSEntityAssociation getAssociationByAttribute(@NotNull DBDAttributeBinding attr) throws DBException {
        List<DBSEntityReferrer> referrers = attr.getReferrers();
        if (referrers != null) {
            for (final DBSEntityReferrer referrer : referrers) {
                if (referrer instanceof DBSEntityAssociation association) {
                    return association;
                }
            }
        }
        throw new DBException("Association not found in attribute [" + attr.getName() + "]");
    }

    public static boolean equalAttributes(@Nullable DBCAttributeMetaData attr1, @Nullable DBCAttributeMetaData attr2) {
        return
            attr1 != null && attr2 != null &&
            SQLUtils.compareAliases(attr1.getLabel(), attr2.getLabel()) &&
            SQLUtils.compareAliases(attr1.getName(), attr2.getName()) &&
            CommonUtils.equalObjects(attr1.getEntityMetaData(), attr2.getEntityMetaData()) &&
            attr1.getOrdinalPosition() == attr2.getOrdinalPosition() &&
            attr1.isRequired() == attr2.isRequired() &&
            attr1.getMaxLength() == attr2.getMaxLength() &&
            CommonUtils.equalObjects(attr1.getPrecision(), attr2.getPrecision()) &&
            CommonUtils.equalObjects(attr1.getScale(), attr2.getScale()) &&
            attr1.getTypeID() == attr2.getTypeID() &&
            CommonUtils.equalObjects(attr1.getTypeName(), attr2.getTypeName());
    }

    public static double makeNumericValue(@Nullable Object value) {
        if (value == null) {
            return 0;
        } else if (value instanceof Number number) {
            return number.doubleValue();
        } else if (value instanceof Date date) {
            return date.getTime();
        } else if (value instanceof String string) {
            try {
                return Double.parseDouble(string);
            } catch (NumberFormatException e) {
                return 0.0;
            }
        } else {
            return 0;
        }
    }

    public static void bindAttributes(
        @NotNull DBCSession session,
        @Nullable DBSEntity sourceEntity,
        @Nullable DBCResultSet resultSet,
        @NotNull DBDAttributeBinding[] bindings,
        @Nullable List<Object[]> rows
    ) throws DBException {
        bindAttributes(session, sourceEntity, resultSet, bindings, rows, UnaryOperator.identity(), false, false);
    }

    /**
     * Binds the columns that a data transfer reads, as {@link #bindAttributes(DBCSession, DBSEntity, DBCResultSet,
     * DBDAttributeBinding[], List)}.
     *
     * @param unreportedColumns whether to bind the columns of a query for which the driver names no table (SQL Server,
     *                          Oracle), too. Not for a table copy: its new table takes over what a table column has beyond
     *                          its type, such as identity.
     * @param valueTypedColumns whether to bind a column of a table although the driver names another type for it, after the
     *                          value in the first row ({@link DBPDataSource#FEATURE_RESULT_TYPES_BY_VALUE}). For the type of
     *                          a new column. What shows or writes the values goes by the type that the driver names.
     */
    public static void bindAttributes(
        @NotNull DBCSession session,
        @Nullable DBSEntity sourceEntity,
        @NotNull DBCResultSet resultSet,
        @NotNull DBDAttributeBinding[] bindings,
        boolean unreportedColumns,
        boolean valueTypedColumns
    ) throws DBException {
        bindAttributes(session, sourceEntity, resultSet, bindings, null, UnaryOperator.identity(), unreportedColumns, valueTypedColumns);
    }

    /**
     * Binds the columns of a result set to table columns and row identifiers, as {@link #bindAttributes(DBCSession,
     * DBSEntity, DBCResultSet, DBDAttributeBinding[], List)}, with the query text that describes this result set given
     * by the caller.
     *
     * @param resultQuery maps the query that the result set's statement ran to the query whose text describes this
     *                    result set, or to null when that is not known. A query of several statements (a SQL Server
     *                    batch) returns a result set per statement, but its text is parsed as its first statement only:
     *                    the caller that knows which result set this is gives that result set's own statement, or null
     *                    when it is not known. A query of one statement describes all its result sets (the later
     *                    result sets of CALL or EXEC) and is given as it is. Without a query no column is bound: the
     *                    table names the driver reports are no proof ({@link ResultColumnTables}).
     */
    public static void bindAttributes(
        @NotNull DBCSession session,
        @Nullable DBSEntity sourceEntity,
        @Nullable DBCResultSet resultSet,
        @NotNull DBDAttributeBinding[] bindings,
        @Nullable List<Object[]> rows,
        @NotNull UnaryOperator<SQLQuery> resultQuery
    ) throws DBException {
        bindAttributes(session, sourceEntity, resultSet, bindings, rows, resultQuery, false, false);
    }

    private static void bindAttributes(
        @NotNull DBCSession session,
        @Nullable DBSEntity sourceEntity,
        @Nullable DBCResultSet resultSet,
        @NotNull DBDAttributeBinding[] bindings,
        @Nullable List<Object[]> rows,
        @NotNull UnaryOperator<SQLQuery> resultQuery,
        boolean unreportedColumns,
        boolean valueTypedColumns
    ) throws DBException {
        DBRProgressMonitor monitor = session.getProgressMonitor();
        DBPDataSource dataSource = session.getDataSource();
        DBPDataSourceContainer container = dataSource.getContainer();
        DBRProgressMonitor mdMonitor = container.isExtraMetadataReadEnabled() ?
            monitor : new LocalCacheProgressMonitor(monitor);

        monitor.beginTask("Discover resultset metadata", 3);
        try {
            SQLQuery sqlQuery = null;
            DBSEntity entity = null;
            // The table columns that the result columns of a query are, as far as that is proven
            ResultColumnTables.TableColumn[] tableColumns = null;
            if (sourceEntity != null) {
                entity = sourceEntity;
            } else if (resultSet != null) {
                DBCStatement sourceStatement = resultSet.getSourceStatement();
                if (sourceStatement != null && sourceStatement.getStatementSource() != null) {
                    DBCExecutionSource executionSource = sourceStatement.getStatementSource();

                    monitor.subTask("Discover owner entity");
                    DBSDataContainer dataContainer = executionSource.getDataContainer();
                    if (dataContainer instanceof DBSEntity entity1) {
                        entity = entity1;
                    } else if (executionSource.getSourceDescriptor() instanceof SQLQuery query) {
                        // The text of a batch describes its first result set only (#408)
                        sqlQuery = resultQuery.apply(query);
                        if (sqlQuery != null) {
                            tableColumns = ResultColumnTables.find(
                                mdMonitor, session.getExecutionContext(), sqlQuery, resultSet.getMeta().getAttributes());
                        }
                    } else if (!CommonUtils.isEmpty(sourceStatement.getQueryString())) {
                        // A data transfer reads a query without telling it
                        List<? extends DBCAttributeMetaData> columns = resultSet.getMeta().getAttributes();
                        if (unreportedColumns || columns.stream().anyMatch(column -> column.getEntityMetaData() != null)) {
                            tableColumns = ResultColumnTables.find(
                                mdMonitor, session.getExecutionContext(), new SQLQuery(dataSource, sourceStatement.getQueryString()), columns);
                            for (int i = 0; i < tableColumns.length; i++) {
                                if (!unreportedColumns && columns.get(i).getEntityMetaData() == null) {
                                    tableColumns[i] = null;
                                }
                            }
                        }
                    }
                }
            }

            boolean ignoresValueTypes = valueTypedColumns
                && CommonUtils.toBoolean(dataSource.getDataSourceFeature(DBPDataSource.FEATURE_RESULT_TYPES_BY_VALUE));
            boolean needsTableMetaForColumnResolution = dataSource.getInfo().needsTableMetaForColumnResolution();

            monitor.subTask("Discover attributes");
            for (DBDAttributeBinding binding : bindings) {
                monitor.subTask("Discover attribute '" + binding.getName() + "'");
                DBCAttributeMetaData attrMeta = binding.getMetaAttribute();
                if (attrMeta == null) {
                    continue;
                }

                // The columns of an explicit entity (e.g. table data editor) have its column names
                ResultColumnTables.TableColumn sourceColumn = entity != null ? new ResultColumnTables.TableColumn(entity, attrMeta.getName())
                    : tableColumns != null ? tableColumns[attrMeta.getOrdinalPosition()] : null;
                if (sourceColumn != null && binding instanceof DBDAttributeBindingMeta bindingMeta) {
                    DBSEntity attrEntity = sourceColumn.table();
                    String columnName = sourceColumn.columnName();
                    // If datasource supports table names in result metadata then table name must present in results metadata
                    // for the table column to replace the type and the value handler of the result column
                    boolean updateColumnMeta = sourceEntity != null ||
                        bindingMeta.getMetaAttribute().getEntityMetaData() != null ||
                        !needsTableMetaForColumnResolution;

                    // Test pseudo attributes
                    DBDPseudoAttribute pseudoAttribute = DBUtils.getPseudoAttribute(attrEntity, columnName);
                    if (pseudoAttribute != null) {
                        bindingMeta.setPseudoAttribute(pseudoAttribute);
                    }

                    DBSEntityAttribute tableColumn = null;
                    if (bindingMeta.getPseudoAttribute() != null) {
                        tableColumn = bindingMeta.getPseudoAttribute().createFakeAttribute(attrEntity, attrMeta);
                    } else {
                        // Ensure all attributes are cached.
                        // Some implementations of DBSEntity use struct caches that provide granular
                        // caching for children (attributes), which is good in some cases, but awful
                        // here, since we might end up querying one attribute at a time
                        attrEntity.getAttributes(monitor);

                        tableColumn = attrEntity.getAttribute(mdMonitor, columnName);
                    }

                    if (tableColumn != null) {
                        boolean updateColumnHandler = updateColumnMeta && rows != null &&
                            (sqlQuery == null || !DBDAttributeBindingMeta.haveEqualsTypes(tableColumn, attrMeta));

                        DBCAttributeMetaData metaAttr = resultSet != null ? resultSet.getMeta().getAttributes().get(attrMeta.getOrdinalPosition()) : null;

                        // SQLite calls a view's column without a type BLOB too. Its texts would become bytes in a new BLOB column
                        boolean unknownViewType = ignoresValueTypes && tableColumn.getDataKind() == DBPDataKind.BINARY
                            && DBUtils.isView(attrEntity);

                        if (unknownViewType ||
                            (!updateColumnHandler && !ignoresValueTypes && bindingMeta.getDataKind() != tableColumn.getDataKind()) ||
                            (resultSet != null && CommonUtils.isEmpty(metaAttr.getEntityName()) && !isSameDataTypes(tableColumn, metaAttr))
                        ) {
                            // Different data kind and meta attribute doesn't have table reference.
                            // Probably it is an alias which conflicts with column name
                            // Do not update entity attribute.
                            // It is a silly workaround for PG-like databases
                            log.debug("Cannot bind attribute '" + bindingMeta.getName() + "'");
                        } else if (bindingMeta.setEntityAttribute(tableColumn, updateColumnHandler) && rows != null) {
                            // We have new type and new value handler.
                            // We have to fix already fetched values.
                            // E.g. we fetched strings and found out that we should handle them as LOBs or enums.
                            try {
                                int pos = attrMeta.getOrdinalPosition();
                                for (Object[] row : rows) {
                                    row[pos] = binding.getValueHandler().getValueFromObject(session, tableColumn, row[pos], false, false);
                                }
                            } catch (DBCException e) {
                                log.warn("Error resolving attribute '" + binding.getName() + "' values", e);
                            }
                        }
                    }
                }
            }
            monitor.worked(1);

            // Init row identifiers
            monitor.subTask("Detect unique identifiers");
            final Map<DBSEntity, DBDRowIdentifier> locatorMap = bindUniqueIdentifiers(bindings, mdMonitor);
            if (sqlQuery != null && sqlQuery.getParseError() != null) {
                for (DBDAttributeBinding binding : bindings) {
                    if (binding instanceof DBDAttributeBindingMeta bindingMeta && binding.getEntityAttribute() == null) {
                        bindingMeta.setRowIdentifierStatus(ModelMessages.result_query_not_analyzed);
                    }
                }
            }
            monitor.worked(1);

            if (rows != null && !mdMonitor.isForceCacheUsage()) {
                monitor.subTask("Read results metadata");
                // Read nested bindings
                for (DBDAttributeBinding binding : bindings) {
                    binding.lateBinding(session, rows);
                }
            }

/*
            monitor.subTask("Load transformers");
            // Load transformers
            for (DBDAttributeBinding binding : bindings) {
                binding.loadTransformers(session, rows);
            }
*/

            {
                monitor.subTask("Complete metadata load");
                // Reload attributes in row identifiers
                for (DBDRowIdentifier rowIdentifier : locatorMap.values()) {
                    rowIdentifier.reloadAttributes(mdMonitor, bindings);
                }
            }
        }
        finally {
            monitor.done();
        }
    }

    @NotNull
    public static Map<DBSEntity, DBDRowIdentifier> bindUniqueIdentifiers(
        @NotNull DBDAttributeBinding[] bindings,
        @NotNull DBRProgressMonitor mdMonitor
    ) throws DBException {
        Map<DBSEntity, DBDRowIdentifier> locatorMap = new IdentityHashMap<>();

        for (DBDAttributeBinding binding : bindings) {
            // All of them before the first key is chosen
            if (binding instanceof DBDAttributeBindingMeta bindingMeta) {
                DBSEntityAttribute attr = binding.getEntityAttribute();
                bindingMeta.setWriteRefusal(attr == null ? null : DBStructUtils.getWriteRefusal(mdMonitor, attr));
            }
        }
        for (DBDAttributeBinding binding : bindings) {
            if (!(binding instanceof DBDAttributeBindingMeta bindingMeta)) {
                continue;
            }
            //monitor.subTask("Find attribute '" + binding.getName() + "' identifier");
            DBSEntityAttribute attr = binding.getEntityAttribute();
            if (attr == null) {
                bindingMeta.setRowIdentifierStatus(ModelMessages.no_corresponding_table_column_text);
                continue;
            }
            DBSEntity attrEntity = attr.getParentObject();
            DBDRowIdentifier rowIdentifier = locatorMap.get(attrEntity);
            if (rowIdentifier == null) {
                DBSEntityConstraint entityIdentifier = getBestIdentifier(mdMonitor, attrEntity, bindings);
                if (entityIdentifier != null) {
                    rowIdentifier = new DBDRowIdentifier(attrEntity, entityIdentifier);
                    locatorMap.put(attrEntity, rowIdentifier);
                }
            }
            bindingMeta.setRowIdentifier(rowIdentifier);
        }

        return locatorMap;
    }


    private static boolean isSameDataTypes(@NotNull DBSEntityAttribute tableColumn, @NotNull DBCAttributeMetaData resultSetAttributeMeta) {
        if (tableColumn instanceof DBSTypedObjectEx) {
            DBSDataType columnDataType = ((DBSTypedObjectEx) tableColumn).getDataType();
            if (columnDataType != null) {
                return columnDataType.isStructurallyConsistentTypeWith(resultSetAttributeMeta);
            }
        }
        return tableColumn.getDataKind().isComplex() == resultSetAttributeMeta.getDataKind().isComplex();
    }

    /**
     * Returns read-only status for an attribute.
     */
    public static boolean isAttributeReadOnly(@Nullable DBDAttributeBinding attribute) {
        return isAttributeReadOnly(attribute, false);
    }

    /**
     * Returns read-only status for an attribute (also can check that row identifier is incomplete by checking a valid key).
     */
    public static boolean isAttributeReadOnly(@Nullable DBDAttributeBinding attribute, boolean checkValidKey) {
        if (attribute == null || attribute.getMetaAttribute() == null || attribute.getMetaAttribute().isReadOnly()
            || isGeneratedAlways(attribute) || getWriteRefusal(attribute) != null) {
            return true;
        }
        DBDRowIdentifier rowIdentifier = attribute.getRowIdentifier();
        if (rowIdentifier == null || !(rowIdentifier.getEntity() instanceof DBSDataManipulator dataContainer)) {
            return true;
        }
        if (checkValidKey && rowIdentifier.isIncomplete()) {
            return true;
        }
        return !dataContainer.isFeatureSupported(DBSDataManipulator.FEATURE_DATA_UPDATE);
    }

    @Nullable
    public static String getAttributeReadOnlyStatus(@NotNull DBDAttributeBinding attribute) {
        return getAttributeReadOnlyStatus(attribute, true);
    }

    @Nullable
    public static String getAttributeReadOnlyStatus(@NotNull DBDAttributeBinding attribute, boolean checkValidKey) {
        if (attribute.getMetaAttribute() == null) {
            return "Null meta attribute";
        }
        if (attribute.getMetaAttribute().isReadOnly()) {
            return "Attribute is read-only";
        }
        if (isGeneratedAlways(attribute)) {
            return "Attribute value is generated by the database";
        }
        String writeRefusal = getWriteRefusal(attribute);
        if (writeRefusal != null) {
            return writeRefusal;
        }
        DBDRowIdentifier rowIdentifier = attribute.getRowIdentifier();
        if (rowIdentifier == null) {
            String status = attribute.getRowIdentifierStatus();
            return status != null ? status : "No row identifier found";
        }
        if (checkValidKey) {
            if (rowIdentifier.isIncomplete()) {
                return "No unique key. Row modification is not available.";
            }
        }
        DBSEntity dataContainer = rowIdentifier.getEntity();
        if (!(dataContainer instanceof DBSDataManipulator)) {
            return "Underlying entity doesn't support data modification";
        }
        if (!((DBSDataManipulator) dataContainer).isFeatureSupported(DBSDataManipulator.FEATURE_DATA_UPDATE)) {
            return "Underlying entity doesn't support data update";
        }
        return null;
    }

    /**
     * Why no statement that changes data may name the attribute's table column, or null. It was found when the result was bound
     * ({@link #bindUniqueIdentifiers}).
     */
    @Nullable
    public static String getWriteRefusal(@NotNull DBDAttributeBinding attribute) {
        return attribute.getTopParent() instanceof DBDAttributeBindingMeta meta ? meta.getWriteRefusal() : null;
    }

    /**
     * Whether the database always makes the value of the attribute's table column ({@link DBSAttributeGenerated}): a
     * generated or computed column, an identity GENERATED ALWAYS. No INSERT or UPDATE of the result set editor may set
     * it. The JDBC result set metadata doesn't say so ({@code JDBCColumnMetaData.isReadOnly} is always false), the
     * driver's table metadata does.
     */
    public static boolean isGeneratedAlways(@NotNull DBDAttributeBinding attribute) {
        return attribute.getEntityAttribute() instanceof DBSAttributeGenerated generated && generated.isGeneratedAlways();
    }

    /**
     * {@link #isGeneratedAlways(DBDAttributeBinding)} for the attributes the SQL text generators write: a result column
     * (its table column decides) or a table column of the explorer. Such a column is never written in an INSERT column
     * list or an UPDATE SET, whatever the generator's own options say about auto-generated columns.
     */
    public static boolean isGeneratedAlways(@NotNull DBSAttributeBase attribute) {
        if (attribute instanceof DBDAttributeBinding binding) {
            return isGeneratedAlways(binding);
        }
        return attribute instanceof DBSAttributeGenerated generated && generated.isGeneratedAlways();
    }

    /**
     * Checks if a result set is read-only.
     */
    public static boolean isResultSetReadOnly(@Nullable DBCExecutionContext executionContext) {
        return executionContext == null ||
            !executionContext.isConnected() ||
            !executionContext.getDataSource().getContainer().hasModifyPermission(DBPDataSourcePermission.PERMISSION_EDIT_DATA) ||
            executionContext.getDataSource().getInfo().isReadOnlyData();
    }

    /**
     * Gets read-only status for a result set.
     *
     * @return null if the connection allows editing its results, otherwise the reason in the UI language: result viewers
     * show it on their read-only line ("read-only: …")
     */
    @Nullable
    public static String getResultSetReadOnlyStatus(@Nullable DBPDataSourceContainer container) {
        DBPDataSource dataSource = container == null ? null : container.getDataSource();
        if (dataSource == null || !container.isConnected()) {
            return ModelMessages.result_set_read_only_no_connection;
        }
        if (container.isConnectionReadOnly()) {
            String policyRefusal = DBPCompanyPolicy.getReadOnlyRefusal(container);
            return policyRefusal != null ? policyRefusal : ModelMessages.result_set_read_only_connection;
        }
        if (dataSource.getInfo().isReadOnlyData()) {
            return ModelMessages.result_set_read_only_data;
        }
        if (!container.hasModifyPermission(DBPDataSourcePermission.PERMISSION_EDIT_DATA)) {
            return ModelMessages.result_set_read_only_edit_restricted;
        }
        return null;
    }

    @NotNull
    public static List<DBEPersistAction> getActionsListFromCommandContext(@NotNull DBRProgressMonitor monitor, DBECommandContext commandContext, DBCExecutionContext executionContext, Map<String, Object> options, @Nullable List<DBEPersistAction> actions) throws DBException {
        if (actions == null) {
            actions = new ArrayList<>();
        }
        for (DBECommand<?> cmd : commandContext.getFinalCommands()) {
            DBEPersistAction[] persistActions = cmd.getPersistActions(monitor, executionContext, options);
            if (persistActions != null) {
                Collections.addAll(actions, persistActions);
            }
        }
        return actions;
    }

    @Nullable
    public static DBSEntity detectSingleSourceTable(DBDAttributeBinding ... attributes) {
        // Check single source flag
        DBSEntity sourceTable = null;
        for (DBDAttributeBinding attribute : attributes) {
            if (attribute.isPseudoAttribute()) {
                continue;
            }
            DBDRowIdentifier rowIdentifier = attribute.getRowIdentifier();
            if (rowIdentifier != null) {
                if (sourceTable == null) {
                    sourceTable = rowIdentifier.getEntity();
                } else if (sourceTable != rowIdentifier.getEntity()) {
                    return null;
                }
            }
        }
        return sourceTable;
    }

    @NotNull
    public static <CONTEXT extends AbstractExecutionContext<?,?>> CONTEXT tryOpenContext(
        @NotNull CONTEXT executionContext,
        @NotNull DBRRunnableWithParam<CONTEXT> runnable
    ) throws DBException {
        try {
            runnable.run(executionContext);
        } catch (Exception e) {
            try {
                executionContext.close();
            } catch (Exception ex) {
                log.debug("Error while closing just opened context");
            }
            throw e;
        }
        return executionContext;
    }

}
