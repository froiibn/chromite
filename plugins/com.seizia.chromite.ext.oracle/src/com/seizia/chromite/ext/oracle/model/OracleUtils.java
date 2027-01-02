/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.ext.oracle.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.oracle.edit.OracleTableColumnManager;
import com.seizia.chromite.ext.oracle.model.source.OracleSourceObject;
import com.seizia.chromite.ext.oracle.model.source.OracleStatefulObject;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.DBObjectNameCaseTransformer;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistActionComment;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectLazy;
import com.seizia.chromite.model.struct.DBStructUtils;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import com.seizia.chromite.runtime.DBInterruptedException;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.IOUtils;

import java.io.IOException;
import java.io.Reader;
import java.io.StringWriter;
import java.sql.Clob;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringTokenizer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Oracle utils
 *
 * 설계: 암호는 {@link #quotePassword}로만 문장에 넣는다. {@code DBUtils.getQuotedIdentifier}는 식별자용이라 이미 큰따옴표로
 * 싸인 글을 그대로 두고(사용자가 친 {@code "abc"}가 암호 {@code abc}가 됨), 이름 규칙에 맞는 글은 따옴표 없이 둔다.
 *
 * {@link #getDDL}은 사용자의 취소(취소된 모니터, 프로세스 안의 중단)를 "DBMS_METADATA를 쓸 수 없음"으로 보지 않는다. 그렇게 보면 취소
 * 뒤에 다른 방법으로 DDL을 만들러 가서(빈 문자열을 받은 {@code DBStructUtils.getTableDDL}도 같음) 취소가 듣지 않고 빈 DDL이 나온다.
 * {@code ORA-01013}만으로는 사용자의 취소로 보지 않는다: 문장 시간 초과와 다른 세션의 {@code ALTER SYSTEM CANCEL SQL}도 같은 오류다.
 * 권한이 없어 DBMS_METADATA가 거절한 테이블(ORA-31603)은 업스트림처럼 사전 뷰로 만든 DDL로 대신하되, 서버의 거절과
 * 빠질 수 있다는 것을 머리 주석으로 밝힌다. 지워진 개체도 같은 ORA-31603이므로 먼저 카탈로그로 가른다({@link #checkObjectExists}): 없는 개체는
 * "… not found" 오류이고, 서버 오류를 원인으로 두지 않는다(그 코드는 "권한 없음"으로 분류된다). 대신 만들 때 열이 하나도 없으면 서버의 오류를
 * 올린다: 없던 표의 {@code CREATE TABLE … ( )}를 정의로 보이지 않게.
 *
 * 원본 글(ALL_SOURCE, CREATE 문)의 개체 이름은 {@link #SOURCE_IDENTIFIER}로 알아본다: Oracle이 쓰는 그대로(따옴표 이름은 {@code "}만 빼고
 * 아무 글자, 따옴표 없는 이름은 DB 문자 집합의 글자·숫자·{@code _ $ #}). Java의 {@code \w}는 ASCII만이라 한글 이름을 놓쳤다.
 *
 * {@link #getSource}가 원본 보기에서 줄을 하나도 얻지 못하면 카탈로그({@code ALL_OBJECTS})로 가른다. 개체(패키지·형식은 명세)가 없으면 목록을
 * 읽은 뒤 지워진 것이라 "… not found" 오류다. 있으면 전처럼 null(본문 없는 패키지·형식, 이 계정이 읽지 못하는 원본)이다. 이 답을 정의로
 * 돌려주는 독립 루틴·트리거·형식·패키지의 DDL 탭이 지운 개체에서 오류 없이 비었다.
 *
 * 테이블 DDL의 의존 부분(인덱스·제약·외래 키·트리거·권한·열 설명)과 사용자 DDL의 권한은 읽지 못하면 그 자리에 한 줄 주석
 * ({@link #makeReadErrorComment})을 쓰고 나머지를 이어 쓴다(공통 테이블 DDL의 규칙). {@code ORA-31608}은 {@code DBMS_METADATA}가 그 종류의
 * 의존 개체·권한이 없다고 하는 답이라 빈 글이다. 트리거는 표 주인 스키마의 것({@code GET_DEPENDENT_DDL}) 다음에 다른 스키마가 그 표에 만든
 * 것을 트리거마다 {@code GET_DDL}로 쓴다: {@code GET_DEPENDENT_DDL}은 표 주인 스키마의 트리거만 준다.
 *
 * 테이블 DDL의 외래 키는 {@link DBPScriptObject#OPTION_DDL_SEPARATE_FOREIGN_KEYS_STATEMENTS}가 없으면 따로 쓴다(SQL 생성기와
 * {@code DBStructUtils.generateTableListDDL}의 기본값과 같음). {@code CREATE TABLE} 안에 넣을지({@code REF_CONSTRAINTS})와 뒤에 따로 쓸지는
 * 같은 기본값으로 읽어야 한다: 다르면 옵션이 없는 호출(스키마 비교, Agent의 스키마 DDL)의 DDL에 외래 키가 어디에도 없다.
 *
 * 변경 이력:
 * - 2026-11-08 {@link #quotePassword} 추가: 암호 바꾸기·새 스키마의 암호 따옴표 처리 (docs/chromite/password-handling.md)
 * - 2026-11-22 {@link #getDDL}: 취소면 {@link DBInterruptedException}(대신 만들지 않음), 대신 만든 테이블 DDL에 서버 오류와
 *   "빠질 수 있음" 주석 (앱 변경 #159, docs/chromite/swing-routines.md "DDL 권한과 취소")
 * - 2026-11-22 {@link #getDDL}: 취소는 모니터와 프로세스 안의 중단으로만 판단. ORA-01013을 취소로 분류한 뒤에도 시간 초과·다른 세션의
 *   취소가 오류(테이블은 대신 만든 DDL)로 남게 (앱 변경 #169, docs/chromite/swing-frontend.md "DB별 취소 오류의 분류")
 * - 2026-11-29 {@link #addSchemaChangeActions(DBCExecutionContext, List, OracleSourceObject, Map)}: 명령 옵션
 *   {@link DBPScriptObject#OPTION_SKIP_DEFAULTS_RESTORE}이면 끝의 {@code ALTER SESSION SET CURRENT_SCHEMA=<기본>}을 넣지 않음. Modify 스크립트를
 *   받는 자기 세션 창은 개체의 스키마에서 열리는데, 그 문장이 실행 뒤 창의 세션을 기본 스키마로 옮겼다
 *   (docs/chromite/swing-sql-editor-session-ui.md "주 세션을 옮기던 명령: 개체의 DB/스키마에서 여는 창")
 * - 2026-12-06 {@link #insertCreateReplace}·{@link #normalizeSourceName}: 이름을 {@link #SOURCE_IDENTIFIER}로 알아봄. 한글로 시작하는 이름
 *   (따옴표 이름은 공백·{@code $}·{@code #}로 시작하는 것도)의 수정 글에 {@code CREATE OR REPLACE}가 없어 실행이 실패했다.
 *   {@link #normalizeSourceName}은 머리의 이름만 읽고 따옴표 이름을 따옴표 없이 견줌: 본문의 중첩 루틴·주석({@code procedure x (})이나
 *   따옴표 이름의 일부를 이름으로 보고 메모리의 개체 이름을 바꿨다 (앱 변경 #283, docs/chromite/model-fixes.md "Oracle 원본 글의 이름 (앱 변경 283)")
 * - 2026-12-20 {@link #addDDLLine}: 끝의 {@code ;}를 {@link SQLUtils#getStatementEnd}로(방언을 받음). 스키마·사용자 DDL에서 주석으로 끝나는
 *   루틴(서버는 END 뒤의 주석을 원본 글에 둠)은 {@code ;}가 주석 안에 들어가, END 뒤에 {@code ;}가 없는 루틴은 다음 개체와 한 문장이 되었다
 *   (결함 519, docs/chromite/table-ddl-read-errors.md "끝의 구분자")
 * - 2026-12-20 {@link #getDDL}: {@code DBMS_METADATA}가 글을 주지 않으면 {@code -- EMPTY DDL} 대신 "definition not found" 오류. 그 글을 받은
 *   뷰·구체화된 뷰는 정의로 두어 새로 고치기 전까지 DDL로 남았다. {@link #getSource}: 원본 글이 없는 종류(뷰·구체화된 뷰)는 자리 글 대신 오류
 *   (결함 537, docs/chromite/table-ddl-read-errors.md "Oracle 개체의 정의")
 * - 2026-12-20 {@link #getSource}: 줄이 없고 카탈로그에 개체가 없으면 null 대신 "… not found" 오류. 의존 DDL 읽기
 *   ({@code invokeDBMSMetadataGetDependentDDL}, 인덱스, 열 설명)가 오류를 디버그 로그에만 남기고 빈 글을 돌려주던 것을 한 줄 주석으로,
 *   {@link #invokeDBMSMetadataGetGrantedDDL}은 오류를 올림({@code ORA-31608}은 전처럼 빈 글) (결함 544,
 *   docs/chromite/table-ddl-read-errors.md "Oracle 원본과 의존 DDL")
 * - 2026-12-20 {@link #getDDL}: 다른 스키마가 표에 만든 트리거를 표 주인의 트리거 다음에 씀(읽지 못하면 {@code -- Triggers:} 주석). 그
 *   트리거는 표의 DDL에 없었다 (결함 549, docs/chromite/table-ddl-read-errors.md "Oracle 원본과 의존 DDL")
 * - 2026-12-20 {@link #getDDL}: {@link DBPScriptObject#OPTION_DDL_SEPARATE_FOREIGN_KEYS_STATEMENTS}가 없으면 외래 키를 따로 씀. 그 옵션을
 *   {@code REF_CONSTRAINTS}는 기본 true로, 따로 쓰는 곳은 기본 false로 읽어 옵션 없는 호출의 테이블 DDL에 외래 키가 없었다
 *   (결함 555, docs/chromite/model-fixes.md "Oracle 테이블 DDL의 외래 키 옵션 기본값")
 * - 2026-12-25 {@link #getDDL}: 목록을 읽은 뒤 지워진 개체는 "… not found" 오류, 대신 만들 열이 없으면 서버의 오류. 지워진 테이블의 DDL이
 *   앞서 읽은 열이나 빈 괄호로 만든 {@code CREATE TABLE}이었고, 지워진 뷰·구체화된 뷰·인덱스는 "권한이 없음"이라고 했다
 *   (결함 708, docs/chromite/swing-routines.md "DDL 권한과 취소")
 * - 2026-12-30 Chromite: {@link #addSchemaChangeActions(DBCExecutionContext, List, OracleSourceObject, Map)}: 스키마의 이름을 필요하면 따옴표로 쌈 (작업 1334,
 *   docs/chromite/quoted-names.md)
 * - 2026-12-30 Chromite: {@code DBMS_METADATA}가 LF로 쓴 줄바꿈을 사전의 글로 되돌림: 뷰와 구체화된 뷰의 질의({@link #restoreLineBreaks}, {@code OracleView}에서
 *   옮김), DDL에 딸린 트리거({@link #restoreTriggerLineBreaks}). 고치지 않은 Modify가 INSTEAD OF 트리거를 LF로 만들었다 (작업 1357,
 *   docs/chromite/swing-sql-editor-plus.md "줄바꿈")
 * - 2027-01-02 Chromite: 열의 기본값과 가상 열의 식, CHECK, 식 인덱스의 줄바꿈도 되돌림({@link #restoreTableLineBreaks},
 *   {@link #restoreIndexLineBreaks}). DDL로 다시 만든 테이블의 기본값과 CHECK가 다른 글자를 가졌다 (작업 1365, 같은 문서)
 */
public class OracleUtils {

    private static final Log log = Log.getLog(OracleUtils.class);

    /**
     * One name part as Oracle writes it in a source text (ALL_SOURCE, a CREATE statement): a quoted identifier holds any
     * character but a double quote (Oracle refuses one, ORA-25716); an unquoted one holds letters of the database character
     * set, digits, {@code _}, {@code $} and {@code #}. Java's {@code \w} is ASCII only, so it missed names with a Korean
     * letter (or a space, {@code $}, {@code #} at the start of a quoted name). YashanDB (Oracle syntax) uses it too.
     */
    public static final String SOURCE_IDENTIFIER = "(?:\"[^\"]+\"|[\\p{L}\\p{M}\\p{N}_$#]+)";

    // What DBMS_METADATA writes between the name of a column and its default or virtual expression: its type, on the same line
    private static final String DEFAULT_PREFIX =
        " [^\\n]*?(?:DEFAULT (?:ON NULL (?:FOR INSERT (?:ONLY|AND UPDATE) )?)?|AS \\()";

    private static final Pattern TRIGGER_NAME = Pattern.compile(
        "^\\s*TRIGGER\\s+" + SOURCE_IDENTIFIER + "(?:\\s*\\.\\s*" + SOURCE_IDENTIFIER + ")?", Pattern.CASE_INSENSITIVE);

    /**
     * A password as {@code IDENTIFIED BY} and {@code REPLACE} take it: always in double quotes, so every character is
     * kept as typed (a single quote included). Oracle has no escape for a double quote in a password and refuses one
     * (ORA-25716), so it is refused here with a clear message before anything is sent. YashanDB (Oracle syntax) uses it
     * too.
     *
     * @throws DBException if the password contains a double quote
     */
    @NotNull
    public static String quotePassword(@NotNull String password) throws DBException {
        if (password.indexOf('"') >= 0) {
            throw new DBException("The password cannot contain a double quote");
        }
        return "\"" + password + "\"";
    }

    public static String getDDL(
        DBRProgressMonitor monitor,
        String objectType,
        OracleTableBase object,
        OracleDDLFormat ddlFormat,
        Map<String, Object> options) throws DBException
    {
        if (monitor.isCanceled()) {
            throw new DBInterruptedException("DDL reading canceled");
        }
        String objectFullName = DBUtils.getObjectFullName(object, DBPEvaluationContext.DDL);

        OracleSchema schema = object.getContainer();

        final OracleDataSource dataSource = object.getDataSource();
        final boolean separateConstraintIndexes = isSeparateConstraintIndexesDDL(object, options);

        monitor.subTask("Load sources for " + objectType + " '" + objectFullName + "'...");
        try (final JDBCSession session = DBUtils.openMetaSession(monitor, object, "Load source code for " + objectType + " '" + objectFullName + "'")) {
            
            if (CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_ONLY_FOREIGN_KEYS)) {
                if (!CommonUtils.isEmpty(object.getConstraints(monitor))) {
                    return invokeDBMSMetadataGetDependentDDL(session, schema, object, DBMSMetaDependentObjectType.REF_CONSTRAINT);
                } else {
                    return "";
                }
            }

            if (dataSource.isAtLeastV9()) {
                try {
                    // Do not add semicolon in the end
                    JDBCUtils.executeProcedure(
                        session,
                        "begin\n" +
                                "DBMS_METADATA.SET_TRANSFORM_PARAM(DBMS_METADATA.SESSION_TRANSFORM,'SQLTERMINATOR',true);\n" +
                                "DBMS_METADATA.SET_TRANSFORM_PARAM(DBMS_METADATA.SESSION_TRANSFORM,'STORAGE'," + ddlFormat.isShowStorage() + ");\n" +
                                "DBMS_METADATA.SET_TRANSFORM_PARAM(DBMS_METADATA.SESSION_TRANSFORM,'TABLESPACE'," + ddlFormat.isShowTablespace() + ");\n" +
                                "DBMS_METADATA.SET_TRANSFORM_PARAM(DBMS_METADATA.SESSION_TRANSFORM,'SEGMENT_ATTRIBUTES'," + ddlFormat.isShowSegments() + ");\n" +
                                "DBMS_METADATA.SET_TRANSFORM_PARAM(DBMS_METADATA.SESSION_TRANSFORM,'EMIT_SCHEMA'," + CommonUtils.getOption(options, DBPScriptObject.OPTION_FULLY_QUALIFIED_NAMES, true) + ");\n" +
                                "DBMS_METADATA.SET_TRANSFORM_PARAM(DBMS_METADATA.SESSION_TRANSFORM,'CONSTRAINTS'," + !separateConstraintIndexes + ");\n" +
                                "DBMS_METADATA.SET_TRANSFORM_PARAM(DBMS_METADATA.SESSION_TRANSFORM,'REF_CONSTRAINTS'," + !CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_SEPARATE_FOREIGN_KEYS_STATEMENTS, true) + ");\n" +
                            "end;");
                } catch (SQLException e) {
                    log.error("Can't apply DDL transform parameters", e);
                }
            }

            if (monitor.isCanceled()) {
                throw new DBInterruptedException("DDL reading canceled");
            }

            String ddl = fetchDDL(session, objectType, object.getName(), schema);
            if (ddl == null) {
                throw new DBException(objectType + " " + objectFullName + " definition not found");
            }

            if (monitor.isCanceled()) return ddl;

            if (separateConstraintIndexes) {
                // Constraints are excluded from the table DDL. Indexes are created before the constraints
                // which use them - this preserves indexes created independently of their constraints
                if (!CommonUtils.isEmpty(object.getIndexes(monitor))) {
                    ddl += invokeDBMSMetadataGetDependentIndexDDL(session, schema, object, false);
                }

                if (monitor.isCanceled()) return ddl;

                if (!CommonUtils.isEmpty(object.getConstraints(monitor))) {
                    ddl += invokeDBMSMetadataGetDependentDDL(session, schema, object, DBMSMetaDependentObjectType.CONSTRAINT);
                }
            }

            if (monitor.isCanceled()) return ddl;

            // Same default as REF_CONSTRAINTS above: without the option the foreign keys are separate statements here
            if (!CommonUtils.isEmpty(object.getConstraints(monitor)) &&
                !CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_SKIP_FOREIGN_KEYS) &&
                CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_SEPARATE_FOREIGN_KEYS_STATEMENTS, true)) {
                ddl += invokeDBMSMetadataGetDependentDDL(session, schema, object, DBMSMetaDependentObjectType.REF_CONSTRAINT);
            }

            if (monitor.isCanceled()) return ddl;

            if (!CommonUtils.isEmpty(object.getTriggers(monitor))) {
                ddl += restoreTriggerLineBreaks(session, object,
                    invokeDBMSMetadataGetDependentDDL(session, schema, object, DBMSMetaDependentObjectType.TRIGGER)
                        + invokeDBMSMetadataGetOtherSchemaTriggerDDL(session, schema, object));
            }

            if (monitor.isCanceled()) return ddl;

            if (!separateConstraintIndexes && !CommonUtils.isEmpty(object.getIndexes(monitor))) {
                // Add index info to main DDL. For some reasons, GET_DDL returns columns, constraints, but not indexes
                ddl += invokeDBMSMetadataGetDependentIndexDDL(session, schema, object, true);
            }

            if (monitor.isCanceled()) return ddl;

            if (!(object instanceof OracleView)) {
                ddl = restoreTableLineBreaks(monitor, object, ddl);
            }

            if (ddlFormat == OracleDDLFormat.FULL) {
                // Add grants info to main DDL
                ddl += invokeDBMSMetadataGetDependentDDL(session, schema, object, DBMSMetaDependentObjectType.OBJECT_GRANT);
            }

            if (monitor.isCanceled()) return ddl;

            if (ddlFormat != OracleDDLFormat.COMPACT) {
                // Add object and objects columns info to main DDL
                ddl = addCommentsToDDL(monitor, object, ddl);
            }
            return ddl;
        } catch (SQLException e) {
            if (monitor.isCanceled() || DBExecUtils.isInterruption(e)) {
                // A GET_DDL the user canceled is not a reason to generate the DDL another way. ORA-01013 alone is not
                // the user's cancel: a statement timeout and another session's cancel raise it too
                throw new DBInterruptedException("DDL reading canceled", e);
            }
            checkObjectExists(monitor, object, schema.getName(), objectType, objectFullName, e);
            if (object instanceof OracleTablePhysical && !CommonUtils.isEmpty(object.getAttributes(monitor))) {
                log.error("Error generating Oracle DDL. Generate default.", e);
                // Marked with the server's refusal: the generated DDL has only what this account can read in the
                // dictionary views (no storage, grants or trigger bodies of another schema's table)
                return SQLUtils.generateCommentLine(dataSource, "DBMS_METADATA: " + CommonUtils.notEmpty(e.getMessage()).lines().findFirst().orElse("").trim()) +
                    SQLUtils.generateCommentLine(dataSource, "DDL generated from the dictionary views this account can read. It may be incomplete.") +
                    DBStructUtils.generateTableDDL(monitor, object, options, true);
            } else {
                throw new DBDatabaseException(e, dataSource);
            }
        }
    }

    /**
     * Tells the two meanings of ORA-31603 apart after {@code DBMS_METADATA} refused a DDL: the object is gone since the
     * object list was read, or this account may not read it.
     *
     * @param metadataType object type as {@code DBMS_METADATA} names it ({@code MATERIALIZED_VIEW})
     * @throws DBException when the catalog has no such object; without the server's error as its cause, which stands for a
     *     missing privilege ({@link OracleDataSource#discoverErrorType})
     */
    static void checkObjectExists(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSObject object,
        @NotNull String owner,
        @NotNull String metadataType,
        @NotNull String fullName,
        @NotNull SQLException error
    ) throws DBException {
        if (error.getErrorCode() != OracleConstants.EC_METADATA_OBJECT_NOT_FOUND) {
            return;
        }
        String objectType = metadataType.replace('_', ' ');
        boolean exists;
        try (JDBCSession session = DBUtils.openMetaSession(monitor, object, "Check object in catalog")) {
            exists = isObjectInCatalog(session, (OracleDataSource) object.getDataSource(), owner, object.getName(), objectType);
        } catch (SQLException e) {
            log.warn("Can't check " + fullName + " in the catalog", e);
            return;
        }
        if (!exists) {
            log.debug("Object not found", error);
            throw new DBException(formatWord(objectType) + " " + fullName + " not found");
        }
    }

    private static boolean isObjectInCatalog(
        @NotNull JDBCSession session,
        @NotNull OracleDataSource dataSource,
        @NotNull String owner,
        @NotNull String name,
        @NotNull String objectType
    ) throws SQLException {
        try (JDBCPreparedStatement dbStat = session.prepareStatement(
            "SELECT COUNT(*) FROM " + getAdminAllViewPrefix(session.getProgressMonitor(), dataSource, "OBJECTS") +
                " WHERE OWNER=? AND OBJECT_NAME=? AND OBJECT_TYPE=?")) {
            dbStat.setString(1, owner);
            dbStat.setString(2, name);
            dbStat.setString(3, objectType);
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                return !dbResult.next() || dbResult.getInt(1) != 0;
            }
        }
    }

    @Nullable
    public static String fetchDDL(
        JDBCSession session,
        String objectType,
        String objectName
    ) throws SQLException {
        return fetchDDL(session, objectType, objectName, null);
    }

    @Nullable
    public static String fetchDDL(
        JDBCSession session,
        String objectType,
        String objectName,
        @Nullable OracleSchema schema
    ) throws SQLException {
        String ddl;
        // Read main object DDL
        try (JDBCPreparedStatement dbStat = session.prepareStatement(
            "SELECT DBMS_METADATA.GET_DDL(?,?" + (schema == null ? "" : ",?") + ") TXT FROM DUAL")) {
            dbStat.setString(1, objectType);
            dbStat.setString(2, objectName);
            if (schema != null) {
                dbStat.setString(3, schema.getName());
            }
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                if (dbResult.next()) {
                    Object ddlValue = dbResult.getObject(1);
                    if (ddlValue instanceof Clob) {
                        StringWriter buf = new StringWriter();
                        try (Reader clobReader = ((Clob) ddlValue).getCharacterStream()) {
                            IOUtils.copyText(clobReader, buf);
                        } catch (IOException e) {
                            log.warn("Can't write ddl query response to string", e);
                        }
                        ddl = buf.toString();

                    } else {
                        ddl = CommonUtils.toString(ddlValue);
                    }
                } else {
                    log.warn("No DDL for " + objectType + " '" + objectName + "'");
                    return null;
                }
            }
        }
        ddl = ddl.trim();
        return ddl;
    }

    private enum DBMSMetaDependentObjectType {
        INDEX("Indexes"),
        CONSTRAINT("Constraints"),
        REF_CONSTRAINT("Foreign keys"),
        TRIGGER("Triggers"),
        OBJECT_GRANT("Permissions");

        // The part's name in the comment written when it can't be read
        private final String part;

        DBMSMetaDependentObjectType(String part) {
            this.part = part;
        }
    }

    /**
     * DBMS_METADATA's error for "no object of this type": its {@code GET_DEPENDENT_DDL} and {@code GET_GRANTED_DDL} answer so
     * when there is no dependent object or grant of the type (a table without grants, a user without roles).
     */
    private static final int ERROR_NO_OBJECT_OF_TYPE = 31608;

    private static String invokeDBMSMetadataGetDependentDDL(JDBCSession session, OracleSchema schema, OracleTableBase object, DBMSMetaDependentObjectType dependentObjectType) {
        String ddl = "";
        try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT DBMS_METADATA.GET_DEPENDENT_DDL('" + dependentObjectType.name() + "',?" + (schema == null ? "" : ",?") + ") TXT FROM DUAL")) {
            dbStat.setString(1, object.getName());
            if (schema != null) {
                dbStat.setString(2, schema.getName());
            }
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                if (dbResult.next()) {
                    ddl = "\n\n" + dbResult.getString(1).trim();
                }
            }
        } catch (SQLException e) {
            if (e.getErrorCode() == ERROR_NO_OBJECT_OF_TYPE) {
                return "";
            }
            return "\n\n" + makeDependentReadError(object, dependentObjectType.part, e);
        }
        return ddl;
    }

    /**
     * The triggers other schemas created on the table ({@code CREATE TRIGGER other.trg ON owner.table}), after the table
     * owner's ones. {@code GET_DEPENDENT_DDL('TRIGGER')} writes only the triggers of the table owner's schema (ORA-31608 when
     * there are none of those, for a DBA too), so these were missing from the table's DDL. Each one's {@code GET_DDL} names
     * its own schema (as the rest of the DDL: {@code EMIT_SCHEMA} follows the fully qualified names option). One trigger
     * this account may not read (ORA-31603) ends the query, as for the indexes: the part becomes the one-line comment.
     */
    private static String invokeDBMSMetadataGetOtherSchemaTriggerDDL(JDBCSession session, OracleSchema schema, OracleTableBase object) {
        try (JDBCPreparedStatement dbStat = session.prepareStatement(
            "SELECT DBMS_METADATA.GET_DDL('TRIGGER', t.TRIGGER_NAME, t.OWNER) TXT\n" +
            "FROM " + getAdminAllViewPrefix(session.getProgressMonitor(), object.getDataSource(), "TRIGGERS") + " t\n" +
            "WHERE t.TABLE_OWNER = ? AND t.TABLE_NAME = ? AND t.OWNER <> t.TABLE_OWNER\n" +
            "ORDER BY t.OWNER, t.TRIGGER_NAME")) {
            dbStat.setString(1, schema.getName());
            dbStat.setString(2, object.getName());
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                StringBuilder ddl = new StringBuilder();
                while (dbResult.next()) {
                    String triggerDDL = dbResult.getString(1);
                    if (triggerDDL != null) {
                        ddl.append("\n\n").append(triggerDDL.trim());
                    }
                }
                return ddl.toString();
            }
        } catch (SQLException e) {
            return "\n\n" + makeDependentReadError(object, DBMSMetaDependentObjectType.TRIGGER.part, e);
        }
    }

    /**
     * The DDL of a view with its query as the dictionary has it. {@code DBMS_METADATA} writes every line break as LF, also in a
     * string literal: a script made from its text changes the view's values.
     */
    @NotNull
    static String restoreLineBreaks(
        @NotNull DBRProgressMonitor monitor,
        @NotNull OracleTableBase object,
        @NotNull String ddl,
        @NotNull String dictionaryView,
        @NotNull String nameColumn,
        @NotNull String textColumn
    ) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, object, "Read view text");
             JDBCPreparedStatement dbStat = session.prepareStatement(
                 "SELECT " + textColumn + " FROM " + getAdminAllViewPrefix(monitor, object.getDataSource(), dictionaryView)
                     + " WHERE OWNER=? AND " + nameColumn + "=?")
        ) {
            dbStat.setString(1, object.getContainer().getName());
            dbStat.setString(2, object.getName());
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                return dbResult.next() ? restoreLineBreaks(ddl, 0, CommonUtils.notEmpty(dbResult.getString(1))) : ddl;
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, object.getDataSource());
        }
    }

    /**
     * The DDL of an object's triggers with their source as the dictionary has it, from the name on: the server writes the name
     * in its own way.
     */
    @NotNull
    private static String restoreTriggerLineBreaks(@NotNull JDBCSession session, @NotNull OracleTableBase object, @NotNull String ddl) {
        Map<String, StringBuilder> sources = new LinkedHashMap<>();
        try (JDBCPreparedStatement dbStat = session.prepareStatement(
            "SELECT s.OWNER, s.NAME, s.TEXT\n" +
            "FROM " + getAdminAllViewPrefix(session.getProgressMonitor(), object.getDataSource(), "TRIGGERS") + " t, "
                + getAdminAllViewPrefix(session.getProgressMonitor(), object.getDataSource(), "SOURCE") + " s\n" +
            "WHERE t.TABLE_OWNER = ? AND t.TABLE_NAME = ? AND s.OWNER = t.OWNER AND s.NAME = t.TRIGGER_NAME AND s.TYPE = 'TRIGGER'\n" +
            "ORDER BY s.OWNER, s.NAME, s.LINE")) {
            dbStat.setString(1, object.getContainer().getName());
            dbStat.setString(2, object.getName());
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                while (dbResult.next()) {
                    String name = '"' + dbResult.getString(1) + "\".\"" + dbResult.getString(2) + '"';
                    sources.computeIfAbsent(name, n -> new StringBuilder()).append(CommonUtils.notEmpty(dbResult.getString(3)));
                }
            }
        } catch (SQLException e) {
            return ddl + "\n\n" + makeDependentReadError(object, DBMSMetaDependentObjectType.TRIGGER.part, e);
        }
        String result = ddl;
        for (Map.Entry<String, StringBuilder> source : sources.entrySet()) {
            Matcher header = TRIGGER_NAME.matcher(source.getValue());
            if (header.find()) {
                // Two triggers may differ in their line breaks only
                result = restoreLineBreaks(result, Math.max(0, result.indexOf(source.getKey())), source.getValue().substring(header.end()));
            }
        }
        return result;
    }

    /**
     * The DDL of a table with the defaults and virtual expressions of its columns, its CHECK conditions and its index
     * expressions as the dictionary has them. Each is looked for only where the DDL writes that part: two parts may differ in
     * their line breaks only.
     */
    @NotNull
    private static String restoreTableLineBreaks(@NotNull DBRProgressMonitor monitor, @NotNull OracleTableBase table, @NotNull String ddl) {
        String result = ddl;
        try {
            for (OracleTableColumn column : CommonUtils.safeCollection(table.getAttributes(monitor))) {
                // A line of the DDL begins with the column's name
                result = restoreLineBreaks(result, "\t" + Pattern.quote('"' + column.getName() + '"') + DEFAULT_PREFIX, column.getDefaultValue());
            }
            for (OracleTableConstraint constraint : CommonUtils.safeCollection(table.getConstraints(monitor))) {
                String condition = constraint.getSearchCondition();
                String restored = restoreLineBreaks(
                    result, "CONSTRAINT " + Pattern.quote('"' + constraint.getName() + '"') + " CHECK \\(", condition);
                // The DDL leaves out a name the server made
                result = restored.equals(result) ? restoreLineBreaks(result, "(?<!\" )CHECK \\(", condition) : restored;
            }
            for (DBSTableIndex index : CommonUtils.safeCollection(table.getIndexes(monitor))) {
                if (index instanceof OracleTableIndex oracleIndex) {
                    result = restoreIndexLineBreaks(monitor, oracleIndex, result);
                }
            }
        } catch (DBException e) {
            log.debug("Can't restore the line breaks in the DDL of " + table.getName(), e);
        }
        return result;
    }

    /**
     * The DDL with the expressions of the index as the dictionary has them.
     */
    @NotNull
    static String restoreIndexLineBreaks(@NotNull DBRProgressMonitor monitor, @NotNull OracleTableIndex index, @NotNull String ddl)
        throws DBException {
        String result = ddl;
        Matcher header = Pattern.compile("INDEX (?:\"[^\"]*\"\\.)?" + Pattern.quote('"' + index.getName() + '"') + " ON ").matcher(ddl);
        int position = header.find() ? header.end() : -1;
        for (OracleTableIndexColumn column : CommonUtils.safeCollection(index.getAttributeReferences(monitor))) {
            String expression = column.getColumnExpression();
            if (position < 0 || CommonUtils.isEmpty(expression)) {
                continue;
            }
            // In their order, those without a line break too: one expression can be a part of another
            String written = toWrittenLineBreaks(expression);
            position = result.indexOf(written, position);
            if (position >= 0) {
                result = result.substring(0, position) + expression + result.substring(position + written.length());
                position += expression.length();
            }
        }
        return result;
    }

    /**
     * @param prefix the regular expression of what the DDL writes before the text
     * @param text   a part of the DDL as the dictionary has it
     */
    @NotNull
    private static String restoreLineBreaks(@NotNull String ddl, @NotNull String prefix, @Nullable String text) {
        if (text == null || text.indexOf('\r') < 0) {
            return ddl;
        }
        String stored = text.strip();
        String written = toWrittenLineBreaks(stored);
        Matcher matcher = Pattern.compile(prefix + "\\s*" + Pattern.quote(written)).matcher(ddl);
        return matcher.find()
            ? ddl.substring(0, matcher.end() - written.length()) + stored + ddl.substring(matcher.end()) : ddl;
    }

    /**
     * The text as {@code DBMS_METADATA} writes it.
     */
    @NotNull
    private static String toWrittenLineBreaks(@NotNull String stored) {
        return stored.replace("\r\n", "\n").replace('\r', '\n');
    }

    /**
     * @param start where the text can begin in the DDL
     * @param text  a part of the DDL as the dictionary has it
     */
    @NotNull
    private static String restoreLineBreaks(@NotNull String ddl, int start, @NotNull String text) {
        String stored = text.strip();
        if (stored.indexOf('\r') < 0) {
            return ddl;
        }
        String written = toWrittenLineBreaks(stored);
        int position = ddl.indexOf(written, start);
        return position < 0 ? ddl : ddl.substring(0, position) + stored + ddl.substring(position + written.length());
    }

    /**
     * The one-line comment written in place of a part of an object's DDL that could not be read (the rule of the generic
     * table DDL): the DDL shows what is missing and why, the parts after it are still written. The part was only logged
     * before, and the DDL looked complete without it.
     */
    @NotNull
    private static String makeDependentReadError(@NotNull DBSObject object, @NotNull String part, @NotNull SQLException error) {
        log.debug("Can't read " + part + " of the DDL of " + DBUtils.getObjectFullName(object, DBPEvaluationContext.DDL), error);
        return makeReadErrorComment(object.getDataSource(), part, new DBDatabaseException(error, object.getDataSource()));
    }

    /**
     * The one-line comment of a part of a DDL that could not be read: {@code -- part: SQL Error [number] [state]: ORA-…}. Only
     * the message's first line: Oracle goes on with the PL/SQL call stack ({@code ORA-06512} lines) and a help link.
     */
    @NotNull
    public static String makeReadErrorComment(@NotNull DBPDataSource dataSource, @NotNull String part, @NotNull DBException error) {
        String reason = CommonUtils.notEmpty(error.getMessage()).lines().findFirst().orElse("").trim();
        return SQLDatabasePersistActionComment.makeReadErrorComment(dataSource, part, new DBException(reason)).getScript();
    }

    private static boolean isSeparateConstraintIndexesDDL(@NotNull OracleTableBase object, Map<String, Object> options) {
        return object instanceof OracleTablePhysical &&
            CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_SEPARATE_CONSTRAINT_INDEXES);
    }

    private static String invokeDBMSMetadataGetDependentIndexDDL(
        JDBCSession session,
        OracleSchema schema,
        OracleTableBase object,
        boolean skipConstraintIndexes
    ) {
        String ddl = "";
        String query = """
            SELECT DBMS_METADATA.GET_DDL('INDEX', i.index_name, i.owner) AS ddl
            FROM ALL_INDEXES i
            WHERE i.table_owner = NVL(?, SYS_CONTEXT('USERENV','CURRENT_SCHEMA'))
              AND i.table_name = ?
              AND i.generated = 'N'
            """;
        if (skipConstraintIndexes) {
            query += """
                  AND i.index_name NOT IN (
                      SELECT c.index_name
                      FROM ALL_CONSTRAINTS c
                      WHERE c.owner = NVL(?, SYS_CONTEXT('USERENV','CURRENT_SCHEMA'))
                        AND c.table_name = ?
                        AND c.constraint_type IN ('P', 'U')
                        AND c.index_name IS NOT NULL
                  )
                """;
        }
        try (JDBCPreparedStatement dbStat = session.prepareStatement(query)) {
            String schemaName = schema == null ? null : schema.getName();
            dbStat.setString(1, schemaName);
            dbStat.setString(2, object.getName());
            if (skipConstraintIndexes) {
                dbStat.setString(3, schemaName);
                dbStat.setString(4, object.getName());
            }
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                StringBuilder ddlBuilder = new StringBuilder();
                while (dbResult.next()) {
                    String indexDDL = dbResult.getString(1);
                    if (indexDDL != null) {
                        ddlBuilder.append("\n\n").append(indexDDL.trim());
                    }
                }
                ddl = ddlBuilder.toString();
            }
        } catch (SQLException e) {
            // One index's GET_DDL error (an index of another schema this account may not read, ORA-31603) ends the query
            return "\n\n" + makeDependentReadError(object, DBMSMetaDependentObjectType.INDEX.part, e);
        }
        return ddl;
    }

    /**
     * Enumeration of granted object types supported by Oracle's DBMS_METADATA.GET_GRANTED_DDL function.
     * These represent different categories of privileges that can be extracted as DDL statements.
     *
     * <ul>
     *     <li><b>SYSTEM_GRANT</b> - System-level privileges granted to a user or role (e.g., CREATE SESSION).</li>
     *     <li><b>ROLE_GRANT</b> - Roles granted to a user or another role.</li>
     *     <li><b>OBJECT_GRANT</b> - Object-level privileges (e.g., SELECT, INSERT on specific tables or views).</li>
     *     <li><b>TABLESPACE_QUOTA</b> - Tablespace quotas granted to a user or role (e.g., QUOTA 100M / UNLIMITED ON a tablespace).</li>
     * </ul>
     */
    public enum DBMSMetaGrantedObjectType {
        SYSTEM_GRANT("System privileges"),
        ROLE_GRANT("Role grants"),
        OBJECT_GRANT("Object privileges"),
        TABLESPACE_QUOTA("Tablespace quotas");

        private final String part;

        DBMSMetaGrantedObjectType(String part) {
            this.part = part;
        }

        /**
         * The part's name in the comment written when it can't be read ({@link OracleUtils#makeReadErrorComment})
         */
        @NotNull
        public String getPart() {
            return part;
        }
    }

    /**
     * Retrieves the granted DDL for a specific grantee and object type
     * using Oracle's DBMS_METADATA.GET_GRANTED_DDL function.
     *
     * @param session              the active JDBC session connected to the Oracle database
     * @param grantee              the grantee (user or role) whose granted privileges are to be fetched
     * @param dependentObjectType  the type of granted object (e.g., SYSTEM_GRANT, ROLE_GRANT, OBJECT_GRANT)
     * @return the DDL string representing the granted privileges, or an empty string if the grantee has none of the type
     * @throws DBException if the grants can't be read
     */
    @NotNull
    public static String invokeDBMSMetadataGetGrantedDDL(
        @NotNull JDBCSession session,
        @NotNull OracleGrantee grantee,
        @NotNull DBMSMetaGrantedObjectType dependentObjectType
    ) throws DBException {
        String ddl = "";
        try (JDBCPreparedStatement dbStat = session.prepareStatement(
            "SELECT DBMS_METADATA.GET_GRANTED_DDL(?,?) TXT FROM DUAL")) {
            dbStat.setString(1, dependentObjectType.name());
            dbStat.setString(2, grantee.getName());
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                if (dbResult.next()) {
                    ddl = dbResult.getString(1).trim();
                }
            }
        } catch (SQLException e) {
            if (e.getErrorCode() == ERROR_NO_OBJECT_OF_TYPE) {
                return "";
            }
            throw new DBDatabaseException(e, grantee.getDataSource());
        }
        return ddl;
    }

    /**
     * Appends the provided DDL statement to the given SQL buffer with proper formatting, and the semicolon after it as
     * {@link SQLUtils#getStatementEnd} decides: none when the code before its trailing comments ends with one, on a line of its
     * own when the DDL ends inside a line comment (a routine the server keeps with the comment after its END).
     *
     * @param sql the StringBuilder to append the DDL to
     * @param ddl the DDL string to append; if null or empty, nothing is added
     * @param dialect the DDL's dialect, for its comments and quotes
     */
    public static void addDDLLine(@NotNull StringBuilder sql, @Nullable String ddl, @NotNull SQLDialect dialect) {
        if (CommonUtils.isNotEmpty(ddl)) {
            sql.append("\n").append(ddl);
            sql.append(SQLUtils.getStatementEnd(dialect, ddl, SQLConstants.DEFAULT_STATEMENT_DELIMITER, "\n"));
            sql.append("\n");
        }
    }

    private static String addCommentsToDDL(DBRProgressMonitor monitor, OracleTableBase object, String ddl) {
        StringBuilder ddlBuilder = new StringBuilder(ddl);
        String objectFullName = object.getFullyQualifiedName(DBPEvaluationContext.DDL);

        String objectComment = null;
        try {
            objectComment = object.getComment(monitor);
        } catch (DBException e) {
            log.debug("Error reading object comment", e);
            ddlBuilder.append("\n\n").append(makeReadErrorComment(object.getDataSource(), "Comment", e));
        }
        if (!CommonUtils.isEmpty(objectComment)) {
            String objectTypeName = "TABLE";
            if (object instanceof OracleMaterializedView) {
                objectTypeName = "MATERIALIZED VIEW";
            }
            ddlBuilder.append("\n\n").append("COMMENT ON ").append(objectTypeName).append(" ").append(objectFullName).append(" IS ").
                    append(SQLUtils.quoteString(object.getDataSource(), objectComment)).append(SQLConstants.DEFAULT_STATEMENT_DELIMITER);
        }

        try {
            List<OracleTableColumn> attributes = object.getAttributes(monitor);
            if (!CommonUtils.isEmpty(attributes)) {
                List<DBEPersistAction> actions = new ArrayList<>();
                if (CommonUtils.isEmpty(objectComment)) {
                    ddlBuilder.append("\n");
                }
                for (OracleTableColumn column : CommonUtils.safeCollection(attributes)) {
                    String columnComment = column.getComment(monitor);
                    if (!CommonUtils.isEmpty(columnComment)) {
                        OracleTableColumnManager.addColumnCommentAction(actions, column, column.getTable());
                    }
                }
                if (!CommonUtils.isEmpty(actions)) {
                    for (DBEPersistAction action : actions) {
                        ddlBuilder.append("\n").append(action.getScript()).append(SQLConstants.DEFAULT_STATEMENT_DELIMITER);
                    }
                }
            }
        } catch (DBException e) {
            log.debug("Error reading object columns", e);
            ddlBuilder.append("\n\n").append(makeReadErrorComment(object.getDataSource(), "Column comments", e));
        }

        return ddlBuilder.toString();
    }

    public static void setCurrentSchema(JDBCSession session, String schema) throws SQLException {
        JDBCUtils.executeSQL(session,
            "ALTER SESSION SET CURRENT_SCHEMA=" + DBUtils.getQuotedIdentifier(session.getDataSource(), schema));
    }

    public static String getCurrentSchema(JDBCSession session) throws SQLException {
        return JDBCUtils.queryString(
            session,
            "SELECT SYS_CONTEXT( 'USERENV', 'CURRENT_SCHEMA' ) FROM DUAL");
    }

    public static String normalizeSourceName(@NotNull DBRProgressMonitor monitor, @NotNull OracleSourceObject object, boolean body) {
        try {
            String source = body ?
                ((DBPScriptObjectExt)object).getExtendedDefinitionText(monitor) :
                object.getObjectDefinitionText(monitor, DBPScriptObject.EMPTY_OPTIONS);
            if (source == null) {
                return null;
            }
            // The name is read only after the first type keyword (the header). Searching on through the text took a
            // nested routine or a comment of the body ("procedure x (") for the name when the header's name was not
            // recognized, and renamed the object in memory
            Matcher keyword = Pattern.compile(
                "\\b" + object.getSourceType() + "\\b" + (body ? "\\s+BODY" : ""), Pattern.CASE_INSENSITIVE).matcher(source);
            if (keyword.find()) {
                Matcher matcher = Pattern.compile("\\s+(" + SOURCE_IDENTIFIER + ")(\\." + SOURCE_IDENTIFIER + ")?").matcher(source);
                matcher.region(keyword.end(), source.length());
                if (matcher.lookingAt() && matcher.group(2) == null) {
                    String objectName = matcher.group(1);
                    // A quoted name is the object's name as it is, without the quotes
                    boolean quoted = objectName.startsWith("\"");
                    String name = quoted ? objectName.substring(1, objectName.length() - 1) : objectName;
                    if (quoted ? !name.equals(object.getName()) : !name.equalsIgnoreCase(object.getName())) {
                        object.setName(quoted ? name : DBObjectNameCaseTransformer.transformObjectName(object, name));
                        object.getDataSource().getContainer().fireEvent(new DBPEvent(DBPEvent.Action.OBJECT_UPDATE, object));
                    }
                    return source;
                }
            }
            return source.trim();
        } catch (DBException e) {
            log.error(e);
            return null;
        }
    }

    public static void addSchemaChangeActions(DBCExecutionContext executionContext, List<DBEPersistAction> actions, OracleSourceObject object)
    {
        addSchemaChangeActions(executionContext, actions, object, DBPScriptObject.EMPTY_OPTIONS);
    }

    /**
     * Puts {@code ALTER SESSION SET CURRENT_SCHEMA=<object's schema>} first and, when the context's current schema is another one,
     * the switch back to it last, unless the command's options keep the session in the object's schema
     * ({@link DBPScriptObject#OPTION_SKIP_DEFAULTS_RESTORE}).
     */
    public static void addSchemaChangeActions(
        DBCExecutionContext executionContext,
        List<DBEPersistAction> actions,
        OracleSourceObject object,
        Map<String, Object> options
    ) {
        OracleSchema schema = object.getSchema();
        if (schema == null) {
            return;
        }
        actions.add(0, new SQLDatabasePersistAction(
            "Set target schema",
            "ALTER SESSION SET CURRENT_SCHEMA=" + DBUtils.getQuotedIdentifier(schema),
            DBEPersistAction.ActionType.INITIALIZER));
        OracleSchema defaultSchema = ((OracleExecutionContext)executionContext).getDefaultSchema();
        if (schema != defaultSchema && defaultSchema != null && !CommonUtils.getOption(options, DBPScriptObject.OPTION_SKIP_DEFAULTS_RESTORE)) {
            actions.add(new SQLDatabasePersistAction(
                "Set current schema",
                "ALTER SESSION SET CURRENT_SCHEMA=" + DBUtils.getQuotedIdentifier(defaultSchema),
                DBEPersistAction.ActionType.FINALIZER));
        }
    }

    public static String getSysSchemaPrefix(OracleDataSource dataSource) {
        boolean useSysView = CommonUtils.toBoolean(dataSource.getContainer().getConnectionConfiguration().getProviderProperty(OracleConstants.PROP_METADATA_USE_SYS_SCHEMA));
        if (useSysView) {
            return OracleConstants.SCHEMA_SYS + ".";
        } else {
            return "";
        }
    }

    public static String getSource(DBRProgressMonitor monitor, OracleSourceObject sourceObject, boolean body, boolean insertCreateReplace) throws DBCException
    {
        if (sourceObject.getSourceType().isCustom()) {
            // Views and materialized views: their DDL comes from DBMS_METADATA (getDDL), ALL_SOURCE has no lines of them
            throw new DBCException("Can't read the source of " + sourceObject.getSourceType() + " '" + sourceObject.getName() + "' from the source views");
        }
        final String sourceType = sourceObject.getSourceType().name().replace("_", " ");
        final OracleSchema sourceOwner = sourceObject.getSchema();
        if (sourceOwner == null) {
            log.warn("No source owner for object '" + sourceObject.getName() + "'");
            return null;
        }
        monitor.beginTask("Load sources for '" + sourceObject.getName() + "'...", 1);
        String sysViewName = OracleConstants.VIEW_DBA_SOURCE;
        if (!sourceObject.getDataSource().isViewAvailable(monitor, OracleConstants.SCHEMA_SYS, sysViewName)) {
            sysViewName = OracleConstants.VIEW_ALL_SOURCE;
        }
        try (final JDBCSession session = DBUtils.openMetaSession(monitor, sourceOwner, "Load source code for " + sourceType + " '" + sourceObject.getName() + "'")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT TEXT FROM " + getSysSchemaPrefix(sourceObject.getDataSource()) + sysViewName + " " +
                    "WHERE TYPE=? AND OWNER=? AND NAME=? " +
                    "ORDER BY LINE")) {
                String sourceName;
                if (sourceObject instanceof OracleJavaClass) {
                    sourceName = ((OracleJavaClass) sourceObject).getSourceName();
                } else {
                    sourceName = sourceObject.getName();
                }
                dbStat.setString(1, body ? sourceType + " BODY" : sourceType);
                dbStat.setString(2, sourceOwner.getName());
                dbStat.setString(3, sourceName);
                dbStat.setFetchSize(DBConstants.METADATA_FETCH_SIZE);
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    StringBuilder source = null;
                    int lineCount = 0;
                    while (dbResult.next()) {
                        if (monitor.isCanceled()) {
                            break;
                        }
                        String line = dbResult.getString(1);
                        if (source == null) {
                            source = new StringBuilder(200);
                        }
                        if (line == null) {
                            line = "";
                        }
                        source.append(line);
                        if (sourceObject instanceof OracleJavaClass && !line.endsWith("\n")) {
                            // Java source
                            source.append("\n");
                        }
                        lineCount++;
                        monitor.subTask("Line " + lineCount);
                    }
                    if (source == null) {
                        // A Java class's source has its own catalog check (OracleJavaClass)
                        if (!monitor.isCanceled() && sourceObject.isPersisted() && !(sourceObject instanceof OracleJavaClass)) {
                            checkSourceObjectExists(session, sourceObject, sourceType);
                        }
                        return null;
                    }
                    if (insertCreateReplace) {
                        return insertCreateReplace(sourceObject, body, source.toString());
                    } else {
                        return source.toString();
                    }
                }
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
        } finally {
            monitor.done();
        }
    }

    /**
     * Decides from the catalog what a source with no lines means: when the object itself (the specification of a package or
     * type) is gone, it was dropped since the object list was read, and that is an error. When it is there, the answer stays
     * "no text": a package or type without a body, or a source this account can't read.
     *
     * @throws DBCException when the catalog has no object of the source's type and name
     */
    private static void checkSourceObjectExists(
        @NotNull JDBCSession session,
        @NotNull OracleSourceObject sourceObject,
        @NotNull String sourceType
    ) throws SQLException, DBCException {
        if (!isObjectInCatalog(session, sourceObject.getDataSource(), sourceObject.getSchema().getName(), sourceObject.getName(), sourceType)) {
            throw new DBCException(formatWord(sourceType) + " " +
                DBUtils.getObjectFullName(sourceObject, DBPEvaluationContext.DDL) + " not found");
        }
    }

    public static String getSysUserViewName(DBRProgressMonitor monitor, OracleDataSource dataSource, String viewName)
    {
        String dbaView = "DBA_" + viewName;
        if (dataSource.isViewAvailable(monitor, OracleConstants.SCHEMA_SYS, dbaView)) {
            return OracleUtils.getSysSchemaPrefix(dataSource) + dbaView;
        } else {
            return OracleUtils.getSysSchemaPrefix(dataSource) + "USER_" + viewName;
        }
    }

    public static String getAdminAllViewPrefix(DBRProgressMonitor monitor, OracleDataSource dataSource, String viewName)
    {
        boolean useDBAView = CommonUtils.toBoolean(dataSource.getContainer().getConnectionConfiguration().getProviderProperty(OracleConstants.PROP_ALWAYS_USE_DBA_VIEWS));
        if (useDBAView) {
            String dbaView = "DBA_" + viewName;
            if (dataSource.isViewAvailable(monitor, OracleConstants.SCHEMA_SYS, dbaView)) {
                return OracleUtils.getSysSchemaPrefix(dataSource) + dbaView;
            }
        }
        return OracleUtils.getSysSchemaPrefix(dataSource) + "ALL_" + viewName;
    }

    public static String getSysCatalogHint(OracleDataSource dataSource)
    {
        return dataSource.isUseRuleHint() ? "/*+RULE*/" : "";
    }

    static <PARENT extends DBSObject> Object resolveLazyReference(
        DBRProgressMonitor monitor,
        PARENT parent,
        DBSObjectCache<PARENT,?> cache,
        DBSObjectLazy<?> referrer,
        Object propertyId)
        throws DBException
    {
        final Object reference = referrer.getLazyReference(propertyId);
        if (reference instanceof String) {
            Object object;
            if (monitor != null) {
                object = cache.getObject(
                    monitor,
                    parent,
                    (String) reference);
            } else {
                object = cache.getCachedObject((String) reference);
            }
            if (object != null) {
                return object;
            } else {
                log.warn("Object '" + reference + "' not found");
                return reference;
            }
        } else {
            return reference;
        }
    }

    public static boolean getObjectStatus(
        DBRProgressMonitor monitor,
        OracleStatefulObject object,
        OracleObjectType objectType)
        throws DBCException
    {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, object, "Refresh state of " + objectType.getTypeName() + " '" + object.getName() + "'")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT STATUS FROM " + OracleUtils.getAdminAllViewPrefix(monitor, object.getDataSource(), "OBJECTS") + " WHERE OBJECT_TYPE=? AND OWNER=? AND OBJECT_NAME=?")) {
                dbStat.setString(1, objectType.getTypeName());
                dbStat.setString(2, object.getSchema().getName());
                dbStat.setString(3, DBObjectNameCaseTransformer.transformObjectName(object, object.getName()));
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        return OracleConstants.RESULT_STATUS_VALID.equals(dbResult.getString(OracleConstants.COLUMN_STATUS));
                    } else {
                        log.warn(objectType.getTypeName() + " '" + object.getName() + "' not found in system dictionary");
                        return false;
                    }
                }
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
        }
    }

    public static String insertCreateReplace(OracleSourceObject object, boolean body, String source) {
        String sourceType = object.getSourceType().name();
        if (body) {
            sourceType += " BODY";
        }
        Pattern srcPattern = Pattern.compile("^(" + sourceType + ")\\s+(" + SOURCE_IDENTIFIER + ")(?:\\.(" + SOURCE_IDENTIFIER + "))?", Pattern.CASE_INSENSITIVE);
        Matcher matcher = srcPattern.matcher(source);
        if (matcher.find()) {
            if (matcher.group(3) == null) {
                return "CREATE OR REPLACE " + matcher.group(1) + " " +
                    DBUtils.getQuotedIdentifier(object.getSchema()) + "." + matcher.group(2) +
                    source.substring(matcher.end());
            } else {
                return "CREATE OR REPLACE " + source;
            }
        }
        return source;
    }

    public static String formatWord(String word)
	{
		if (word == null) {
			return "";
		}
		StringBuilder sb = new StringBuilder(word.length());
		sb.append(Character.toUpperCase(word.charAt(0)));
		for (int i = 1; i < word.length(); i++) {
			char c = word.charAt(i);
			if ((c == 'i' || c == 'I') && sb.charAt(i - 1) == 'I') {
				sb.append('I');
			} else {
				sb.append(Character.toLowerCase(c));
			}
		}
		return sb.toString();
	}

    public static String formatSentence(String sent)
	{
		if (sent == null) {
			return "";
		}
		StringBuilder result = new StringBuilder();
		StringTokenizer st = new StringTokenizer(sent, " \t\n\r-,.\\/", true);
		while (st.hasMoreTokens()) {
			String word = st.nextToken();
			if (word.length() > 0) {
				result.append(formatWord(word));
			}
		}

		return result.toString();
	}
}
