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

import com.seizia.chromite.ui.swing.internal.SourceEditMessages;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.altibase.model.AltibaseDataSource;
import com.seizia.chromite.ext.altibase.model.AltibaseTypeset;
import com.seizia.chromite.ext.mssql.model.SQLServerDataSource;
import com.seizia.chromite.ext.mssql.model.SQLServerDatabaseTrigger;
import com.seizia.chromite.ext.mysql.model.MySQLDataSource;
import com.seizia.chromite.ext.oracle.model.OracleDataSource;
import com.seizia.chromite.ext.oracle.model.OracleQueue;
import com.seizia.chromite.ext.oracle.model.OracleSchemaTrigger;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.ext.postgresql.model.PostgreDatabase;
import com.seizia.chromite.ext.postgresql.model.PostgreEventTrigger;
import com.seizia.chromite.ext.postgresql.model.PostgreForeignDataWrapper;
import com.seizia.chromite.ext.postgresql.model.PostgreForeignServer;
import com.seizia.chromite.ext.postgresql.model.PostgreMaterializedView;
import com.seizia.chromite.ext.postgresql.model.PostgreTablePolicy;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBPScriptObjectExt;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommand;
import com.seizia.chromite.model.edit.DBEObjectEditor;
import com.seizia.chromite.model.edit.DBEObjectMaker;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.edit.prop.DBECommandProperty;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.AbstractCommandContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.navigator.DBNDatabaseFolder;
import com.seizia.chromite.model.navigator.DBNDatabaseNode;
import com.seizia.chromite.model.navigator.DBNEvent;
import com.seizia.chromite.model.navigator.meta.DBXTreeItem;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSInstance;
import com.seizia.chromite.model.struct.DBSInstanceLazy;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.model.struct.rdb.DBSPackage;
import com.seizia.chromite.model.struct.rdb.DBSProcedure;
import com.seizia.chromite.model.struct.rdb.DBSSchema;
import com.seizia.chromite.model.struct.rdb.DBSSequence;
import com.seizia.chromite.model.struct.rdb.DBSTable;
import com.seizia.chromite.model.struct.rdb.DBSTrigger;
import com.seizia.chromite.model.struct.rdb.DBSView;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.properties.ObjectAttributeDescriptor;
import com.seizia.chromite.runtime.properties.ObjectPropertyDescriptor;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Object Explorer의 "Modify", "Script as &gt; ALTER To", "New View… / New Procedure… / New Function…"이 쓰는 스크립트 만들기
 * (UI 없는 부분, 메뉴는 {@link SourceEditCommands}).
 *
 * 설계:
 * <ul>
 *     <li>ALTER 스크립트(Modify): SWT 소스 편집기의 저장 경로를 UI 없이 그대로 따른다. SWT는 소스 탭
 *     ({@code SQLSourceViewer}·{@code SQLServerSourceViewEditor}·{@code PostgreSourceViewEditor}·{@code MySQLSourceViewEditor}·
 *     {@code OracleSourceDeclarationEditor})이 고친 글을 속성 {@code objectDefinitionText}로 명령 묶음에 넣고, 저장할 때 객체 관리자
 *     ({@code SQLObjectEditor}의 {@code ObjectChangeCommand} → 드라이버의 {@code addObjectModifyActions})가 실행 동작을 만든다.
 *     여기서는 같은 속성의 변경 명령({@link DBECommandProperty})을 읽은 정의 그대로 넣어 같은 실행 동작을 얻고, 실행하지 않고 글로 바꿔
 *     쿼리 창에 넣는다. 그래서 방언별 문장은 드라이버가 정한다: SQL Server {@code ALTER PROCEDURE/FUNCTION/VIEW/TRIGGER}
 *     ({@code SQLServerUtils.changeCreateToAlterDDL}), PostgreSQL {@code CREATE OR REPLACE}(트리거는 DROP + CREATE),
 *     MySQL/MariaDB {@code DROP … IF EXISTS} + {@code CREATE}, Oracle {@code ALTER SESSION SET CURRENT_SCHEMA} + {@code CREATE OR REPLACE}.
 *     명령 묶음은 저장하지 않고 버리며, 객체의 값을 쓰지 않는다(속성 쓰기 없이 명령만 만든다).
 *     정의는 DDL 생성기처럼 새로 읽기({@link DBPScriptObject#OPTION_REFRESH})로 읽는다: 모델이 처음 읽어 둔 글은 그 뒤 위 개체(테이블, 스키마)의
 *     이름이 바뀌면 옛 이름을 담는다.</li>
 *     <li>스크립트 글: {@code SQLUtils.generateScript}처럼 동작을 차례로 잇되, 쿼리 창이 실행할 수 있게 구분자를 정한다.
 *     배치 구분자가 있는 방언(SQL Server의 {@code GO})은 동작마다 {@code GO} 줄을 둔다({@code CREATE/ALTER PROCEDURE}는 배치의 첫 문장이어야 한다).
 *     주석 동작(Schema Compare의 머리말·"직접 하세요" 주석)이 이어지다 문장이 오면 그 앞에도 {@code GO} 줄을 둬 주석만의 배치로 만든다.
 *     SQL Server는 모듈(뷰·프로시저·함수·트리거)의 글을 배치의 처음부터 저장하므로, 같은 배치의 주석이 객체 정의의 일부가 되었다.
 *     그 밖에는 {@code generateScript}와 같이 기본 구분자({@code ;})를 붙이고, 복합 동작(루틴 본문)은 구분자를 바꾸는 방언(MySQL)에서
 *     {@code DELIMITER $$} … {@code DELIMITER ;} 사이에 둔다. 처음에는 쿼리 창의 구문 분석기가 본문 안의 {@code ;}에서 나눴기 때문이다.
 *     2026-11-25부터 MySQL 방언이 저장 프로그램 본문을 한 문장으로 두지만({@code MySQLDialect#makeDialectSkipTokenPredicatesImpl}),
 *     클립보드로 mysql 클라이언트 등에 붙여도 실행되도록 그대로 둔다. 쿼리 창은 {@code DELIMITER} 줄을 처리한다.</li>
 *     <li>DB/스키마 맞추기: 어느 세션의 기본 DB/스키마도 바꾸지 않는다(사용자 결정 2026-11-28 "기존 세션은 건들지 않게 한다").
 *     스크립트를 받는 새 쿼리 창은 개체에서 연 다른 창과 같은 길로 개체의 DB/스키마에서 열린다(명령이 창에 개체를 넘김,
 *     {@code MainFrame.runWhereObjectIs}: 자기 세션은 그 DB/스키마로 열고, 주 세션을 함께 쓰는 PostgreSQL 창은 그 DB의 주 세션을 함께 씀).
 *     스크립트를 만드는 실행 문맥은 개체의 DB 인스턴스의 주 문맥을 그대로 쓴다({@link #getObjectContext}). 객체 관리자 일부는 그 문맥의
 *     기본 DB/스키마가 개체의 것과 다르면 개체의 곳으로 갔다가 돌아오는 문장을 더한다(SQL Server {@code USE} 쌍,
 *     Oracle 끝의 {@code ALTER SESSION SET CURRENT_SCHEMA}): 그 문맥에서 실행해도 문맥이 제자리로 돌아오게 만든 글이다.
 *     쿼리 창의 실행은 늘 개체의 곳에서 돌고 그곳에 남아야 하므로 돌아오는 문장을 빼고({@link DBPScriptObject#OPTION_SKIP_DEFAULTS_RESTORE}),
 *     클립보드 글은 둔다(붙여 실행한 세션이 제자리로 돌아옴). 주 세션을 함께 쓰는 창도 개체의 곳이 다르면 그곳으로 연 자기 세션에서 돈다
 *     ({@code MainFrame.runWhereScriptGoes}, {@code SqlEditorPanel.setScriptPlace}). 전에는 그 창의 글이 돌아오는 문장을 두어 공유 세션을 옮겼다가
 *     돌려놓았는데, 가운데 문장이 실패해 스크립트가 멈추면 공유 세션이 개체의 곳에 남았다.
 *     전에는 스크립트를 만들기 전에 주 문맥을 개체의 곳으로 옮겨(PostgreSQL은 연결의 기본 인스턴스까지) 주 세션을 함께 쓰는 창이 모두 따라갔다.
 *     SQL Server는 SSMS처럼 맨 앞에 {@code USE} 배치를 넣어,
 *     나중에 기본 DB를 바꿔도 객체의 DB에서 실행되게 한다(문장은 {@code SQLServerObjectManager.addDatabaseSwitchAction1}과 같음).
 *     이 맨 앞 배치가 개체의 DB로 가는 문장을 맡는다: 관리자가 같은 {@code USE}를 넣으면(만드는 문맥의 기본 DB가 개체의 DB와 다를 때)
 *     글로 옮길 때 뺀다({@link #renderScript}). 관리자의 {@code USE}는 탐색기의 삭제처럼 주 문맥에서 바로 실행하는 길에 필요하므로 관리자에 둔다.
 *     DDL 보기·CREATE 대상의 글도 같은 {@code USE} 배치로 시작한다({@link #inObjectDatabase}): 그 글은 복사해 다른 창에 붙이는 데도 쓴다.
 *     그 글을 여는 쿼리 창(CREATE 대상 ▸ 새 쿼리 창, SQL 생성 ▸ DDL의 객체 하나)은 Modify 창처럼 개체의 DB를 실행 기준으로 가진다
 *     ({@link #switchesToObjectDatabase}, {@code QueryWindows.openPlacedScript}): 주 세션을 함께 쓰는 창은 그 {@code USE}로 공유 세션을 옮기지 않고
 *     그곳으로 연 자기 세션에서 돈다. 글의 {@code USE}는 둔다: 창이 도는 세션은 이미 개체의 DB라 아무것도 바꾸지 않고, 글을 복사해도 맞는 DB에서 돈다.</li>
 *     <li>새 객체 템플릿(New View/Procedure/Function): 객체를 모델에 미리 만들지 않고(탐색기에 저장 안 된 노드가 생기지 않게) 바로 실행할 수 있는
 *     CREATE 문을 만든다. 모델에 같은 기본 본문이 있는 것은 그것을 따랐다({@code MySQLProcedure#getDeclaration}의 새 객체 본문,
 *     SWT 구성기 {@code PostgreProcedureConfigurator}·{@code OracleProcedureConfigurator}의 본문). 이름은 폴더에 없는 기본 이름이다.
 *     시퀀스·트리거·패키지·형식·이벤트 트리거·행 보안 정책·큐({@link #getTemplateKind})도 같은 방식이다. SWT는 이것들을 구성기 대화상자
 *     ({@code PostgreSequenceConfigurator}, {@code OraclePackageConfigurator} 등)로 이름만 받아 모델 기본값으로 만들었지만, 본문(트리거 함수,
 *     패키지 본문, 형식의 속성)은 어차피 사용자가 써야 하므로 실행할 수 있는 틀을 쿼리 창에 연다. 틀은 실행해도 해가 없게 만든다:
 *     같은 이름을 덮어쓰는 {@code OR REPLACE}를 쓰지 않고(이름 확인은 폴더 안만 본다), 트리거 본문은 아무것도 바꾸지 않으며,
 *     뷰의 트리거(INSTEAD OF, 빈 본문이면 행을 버림)는 만들지 않는다. 표를 고를 수 없는 스키마 수준 트리거 폴더는 자리 표시 이름의
 *     표를 쓰므로 고치지 않고 실행하면 실패한다.
 *     Altibase 계열({@link AltibaseDataSource})은 프로시저·함수·타입세트·시퀀스 틀만 있다({@link #ALTIBASE_KINDS}). 루틴 틀도 다른 방언처럼
 *     {@code OR REPLACE}를 쓰지 않는다(이 계열의 프로시저와 함수는 이름 공간 하나를 함께 쓴다). 틀은 모델의 객체 관리자가
 *     만들 수 있다고 할 때만 준다({@link #isOffered}): 모델이 만들지 못한다고 하는 종류에 틀을 열지 않는다.
 *     PostgreSQL 외부 데이터 래퍼 폴더의 틀은 SWT FDW 마법사({@code PostgreFDWConfigWizard})가 만들던 문장(확장, 서버, 현재 사용자의
 *     사용자 매핑)이다. 래퍼는 함수 처리기를 가진 확장으로 오므로 {@code CREATE FOREIGN DATA WRAPPER}가 아니라 {@code CREATE EXTENSION}이고,
 *     새 이름은 외부 서버의 이름이라 그 이름과도 겹치지 않게 고른다. 옵션 값은 자리 표시이고 비밀 값을 넣지 않는다.</li>
 *     <li>실행 뒤 새로 고침: Modify는 객체 노드를, New는 폴더 노드를 다시 읽는다({@code DBNNode#refreshNode}, Object Explorer가
 *     모델 이벤트로 트리에 반영). 폴더를 다시 읽으면 모델이 폴더의 부모(스키마)를 다시 읽는다(Object Explorer의 새로 고침과 같음).</li>
 * </ul>
 * 스크립트를 만드는 메서드는 DB를 읽으므로 작업 스레드에서 부른다. {@code can*}·{@link #getNewKinds}는 메모리만 보므로 EDT에서 부른다.
 *
 * 변경 이력:
 * - 2026-11-06 최초 작성 (docs/chromite/swing-source-editor.md)
 * - 2026-11-07 주석만: 쿼리 창마다 별도 연결이면 새 창이 주 문맥의 기본값을 복사함 (docs/chromite/transactions.md "쿼리 창마다 별도 연결")
 * - 2026-11-08 {@code bindDefaultContext}를 패키지 안에 열어 Execute Procedure 창도 루틴의 DB·스키마에서 실행되게 함 (docs/chromite/swing-routines.md)
 * - 2026-11-08 {@link #generateContainerScript}: 스키마 비교 스크립트도 같은 구분자·DB 맞추기로 만든다 (docs/chromite/schema-compare.md)
 * - 2026-11-08 시퀀스·트리거·DDL 트리거·이벤트 트리거·정책·패키지·형식·큐 틀({@link #getTemplateKind}): Object Explorer의 "New …"
 *   (docs/chromite/swing-create-objects.md)
 * - 2026-11-16 {@link #canModify}를 종류({@link #appliesModify}, 메뉴에 보임)와 지금 상태(저장됨, 편집기가 허락함)로 나눔
 *   (앱 변경 #137, docs/chromite/context-menus.md)
 * - 2026-11-22 {@link #generateAlter}: 취소되면 결과 없이 {@link DBInterruptedException} (읽다 만 정의로 만든 스크립트를 열지 않음,
 *   앱 변경 #159, docs/chromite/swing-source-editor.md)
 * - 2026-11-25 {@link #inObjectDatabase}: SQL Server의 DDL 보기·CREATE 대상 글도 Modify 스크립트처럼 {@code USE} 배치로 시작한다.
 *   다른 DB의 쿼리 창(새 창은 연결 기본 DB, 보통 master)에 붙여 실행하면 그 DB에 만들어졌다
 *   (docs/chromite/swing-query-commands.md "저장 루틴 DDL 글을 그대로 실행 (MySQL·MariaDB, SQL Server)")
 * - 2026-11-28 {@code confirmBindDefaultContext}: 주 세션을 다른 데이터베이스 인스턴스(PostgreSQL DB)로 옮기기 전 열린 트랜잭션 질문.
 *   전에는 Modify·Execute Procedure·새 개체 틀·Schema Compare 스크립트가 묻지 않고 옮겨, 트랜잭션이 이전 DB의 세션에 보이지 않게 남았다
 *   (docs/chromite/swing-sql-editor-session-ui.md "주 세션을 다른 DB로 옮기기 전 트랜잭션 질문")
 * - 2026-11-29 주 세션을 옮기지 않음: 바인드(bindDefaultContext)와 그 앞의 질문(confirmBindDefaultContext)을 지우고, ALTER 글은 개체의
 *   DB 인스턴스의 주 문맥을 그대로 써서 만든다({@link #getObjectContext}). 새 창은 명령이 넘긴 개체의 DB/스키마에서 열린다
 *   (docs/chromite/swing-sql-editor-session-ui.md "주 세션을 옮기던 명령: 개체의 DB/스키마에서 여는 창")
 * - 2026-11-29 {@link #generateAlter}: 자기 세션 쿼리 창의 글은 끝의 "기본 DB/스키마로 돌아가기" 문장을 빼게 함
 *   ({@link DBPScriptObject#OPTION_SKIP_DEFAULTS_RESTORE}, 사용자 결정 "둘 다 고친다", 같은 문서 같은 절)
 * - 2026-11-30 {@link #generateAlter}: 주 세션을 함께 쓰는 창의 글도 돌아가기 문장을 뺀다(창의 실행이 개체의 곳으로 연 자기 세션에서 돎).
 *   전에는 가운데 문장이 실패하면 공유 세션이 개체의 곳에 남았다(앱 변경 #197,
 *   docs/chromite/swing-sql-editor-session-ui.md "개체의 곳으로 옮겨 가는 글: 주 세션을 함께 쓰는 창")
 * - 2026-12-01 {@link #switchesToObjectDatabase}: {@link #inObjectDatabase}가 {@code USE}를 붙이는 개체인지 창을 여는 명령이 묻는다.
 *   그 글을 연 쿼리 창(CREATE 대상, SQL 생성 ▸ DDL)이 개체의 DB에서 돈다. 전에는 주 세션을 함께 쓰는 창에서 그 {@code USE}가 공유 세션을 옮겼다
 *   (앱 변경 #199, docs/chromite/swing-sql-editor-session-ui.md "개체의 곳으로 옮겨 가는 글: 주 세션을 함께 쓰는 창")
 * - 2026-12-05 {@link #renderScript}: 맨 앞 {@code USE} 배치와 같은 관리자의 {@code USE}를 뺀다. 2026-11-29부터 주 문맥을 옮기지 않아
 *   SQL Server Modify·ALTER 대상·Schema Compare 글이 {@code USE <db>} / {@code GO}를 두 번(Schema Compare는 개체마다) 가졌다
 *   (앱 변경 #229, docs/chromite/swing-source-editor.md "SQL Server `USE`")
 * - 2026-12-11 {@link #renderScript}: 배치 구분자가 있는 방언에서 주석 동작 뒤 문장 앞에 배치 구분자 줄. Schema Compare 스크립트의 머리말과
 *   "직접 하세요" 주석이 뒤의 {@code CREATE VIEW} 등과 한 배치로 실행되어 SQL Server가 그 주석을 뷰의 정의로 저장했다
 *   (앱 변경 #281, docs/chromite/schema-compare.md "SQL Server: 주석과 모듈의 배치")
 * - 2026-12-11 {@link #generateAlter}: 읽은 정의가 비었거나 주석뿐이면(서버가 정의를 주지 않음, SQL Server 암호화된 모듈) 스크립트를
 *   만들지 않고 오류로 알림. 전에는 수정 창에 {@code null} 문장이 열렸다 (앱 변경 322, docs/chromite/swing-source-editor.md "읽을 수 없는 정의")
 * - 2026-12-15 Altibase 계열 방언: New Procedure…·New Function…과 New Typeset…·New Sequence… 틀({@link #ALTIBASE_KINDS}, {@link #isOffered}).
 *   SWT 구성기({@code Altibase{Procedure,Typeset,Sequence}Configurator})를 옮김 (앱 변경 357, docs/chromite/swing-create-objects.md)
 * - 2026-12-15 PostgreSQL 외부 데이터 래퍼 틀(New Foreign data wrapper…, SWT FDW 마법사의 문장) (앱 변경 380,
 *   docs/chromite/swing-create-objects.md)
 * - 2026-12-19 {@link #generateAlter}: 정의를 새로 읽기 옵션({@link DBPScriptObject#OPTION_REFRESH})으로 읽어 서버의 지금 글로 만든다.
 *   모델이 처음 읽은 글을 두어, PostgreSQL에서 테이블·스키마 이름을 바꾼 뒤 연 Modify가 옛 이름을 써서 트리거를 지우고 옛 테이블에 만들다
 *   실패했다 (결함 476, docs/chromite/postgresql-ddl-after-rename.md)
 * - 2026-12-19 수정할 수 없음·정의 없음·스크립트 없음 오류의 이름에 오버로드된 루틴의 인자 목록을 붙임({@link ObjectExplorerPanel#getObjectFullName})
 *   (결함 494, docs/chromite/swing-explorer-object-actions.md "오버로드된 루틴의 이름")
 * - 2026-12-20 {@link #renderScript}: 문장 뒤의 구분자({@code ;}, MySQL {@code $$})를 {@code SQLUtils.getStatementEnd}로. 주석으로 끝나는
 *   정의(Schema Compare의 정의 글)는 구분자가 주석 안에 들어가 문장이 끝나지 않았다 (결함 517, docs/chromite/table-ddl-read-errors.md
 *   "끝의 구분자")
 * - 2026-12-30 {@link #generateAlter}와 {@link #inObjectDatabase}가 서버가 준 줄바꿈을 그대로 두고 편집기에 {@link SqlFileContent}로 넘김.
 *   CRLF로 저장된 루틴·트리거·뷰가 Modify로 열어 고치지 않고 실행해도 LF로 저장되었다 (작업 1325, docs/chromite/swing-sql-editor-plus.md
 *   "줄바꿈")
 * - 2026-12-30 스키마 비교의 스크립트({@link #generateContainerScript})도 문장마다 가진 줄바꿈을 그대로 둠: 정의와 기본값, CHECK, 설명의 CRLF가 LF로
 *   만들어졌다 (작업 1357, docs/chromite/schema-compare.md "줄바꿈")
 */
final class SourceScripts {

    private static final Log log = Log.getLog(SourceScripts.class);

    /**
     * Kinds of "New …" templates: the explorer's New View/Procedure/Function items ({@link #getNewKinds}) and the
     * template kinds of the generic "New …" item ({@link #getTemplateKind}).
     */
    enum NewObjectKind {
        VIEW,
        PROCEDURE,
        FUNCTION,
        SEQUENCE,
        /** A DML trigger of a table (or of a table to fill in, in a schema-level triggers folder). */
        TRIGGER,
        /** SQL Server DDL trigger ON DATABASE, Oracle schema trigger. */
        DATABASE_TRIGGER,
        /** PostgreSQL event trigger. */
        EVENT_TRIGGER,
        /** PostgreSQL row security policy. */
        POLICY,
        PACKAGE,
        TYPE,
        /** Oracle Advanced Queuing queue. */
        QUEUE,
        /** Altibase-family typeset (record and collection types of stored programs). */
        TYPESET,
        /** PostgreSQL foreign data wrapper with a server of it and the current user's mapping. */
        FOREIGN_DATA_WRAPPER
    }

    /**
     * Dialects that have templates. Drivers outside these get no "New …" items; "Modify" does not depend on it.
     */
    private enum Dialect {
        SQL_SERVER,
        POSTGRESQL,
        MYSQL,
        ORACLE,
        /** Altibase-family connections ({@link AltibaseDataSource}). */
        ALTIBASE
    }

    /**
     * The template kinds of the Altibase family: its views, packages and triggers folders have no template.
     */
    private static final Set<NewObjectKind> ALTIBASE_KINDS = EnumSet.of(
        NewObjectKind.PROCEDURE, NewObjectKind.FUNCTION, NewObjectKind.TYPESET, NewObjectKind.SEQUENCE);

    /**
     * The source property of each object class (null: none), read once per class from the {@code @Property} annotations.
     */
    private static final Map<Class<?>, Optional<ObjectPropertyDescriptor>> SOURCE_PROPERTIES = new ConcurrentHashMap<>();

    /**
     * Delimiter of complex statements between {@code DELIMITER} lines, as {@code SQLUtils.generateScript} uses.
     */
    private static final String BLOCK_DELIMITER = "$$"; //$NON-NLS-1$

    private SourceScripts() {
    }

    //////////////////////////////////////////////////////////
    // Modify / Script as ALTER

    /**
     * True if Modify applies to the kind of object: a procedure, function, view, trigger or package whose driver edits its
     * definition ({@code objectDefinitionText}, as the SWT source editors) with an object editor.
     */
    static boolean appliesModify(@Nullable DBSObject object) {
        if (!(object instanceof DBPScriptObject)
            || !(object instanceof DBSProcedure || object instanceof DBSView || object instanceof DBSTrigger || object instanceof DBSPackage)) {
            return false;
        }
        return getObjectEditor(object) != null && getSourceProperty(object.getClass()) != null;
    }

    /**
     * True if the object's source can be edited as an ALTER script now: {@link #appliesModify}, the object is saved and its
     * object editor allows editing it.
     */
    static boolean canModify(@Nullable DBSObject object) {
        DBEObjectEditor<DBSObject> editor = appliesModify(object) ? getObjectEditor(object) : null;
        return editor != null && object.isPersisted() && editor.canEditObject(object);
    }

    /**
     * Makes the ALTER script of the object (Modify, Script as ALTER) with the main context of the object's database
     * instance as it is ({@link #getObjectContext}): no session's default database/schema changes. When that context is
     * elsewhere, the object managers add a switch to the object's database/schema (on SQL Server the script's first
     * {@code USE} batch already does it, {@link #renderScript}) and a switch back to the context's at the end. Every run
     * of the query window happens in the object's place ({@code MainFrame.runWhereScriptGoes}: its own session opens there,
     * a window that shares a main context and is elsewhere takes a session of its own there) and is to stay there, so its
     * script leaves the switch back out ({@link DBPScriptObject#OPTION_SKIP_DEFAULTS_RESTORE}). The clipboard text keeps
     * it (it returns any session it runs in).
     *
     * @param forQueryWindow true for the script of a new query window (Modify, Go to Source, Go to Error), false for the clipboard
     */
    @NotNull
    static SqlFileContent generateAlter(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject object, boolean forQueryWindow) throws DBException {
        DBPDataSource dataSource = object.getDataSource();
        DBEObjectEditor<DBSObject> editor = getObjectEditor(object);
        ObjectPropertyDescriptor property = getSourceProperty(object.getClass());
        if (dataSource == null || editor == null || property == null) {
            throw new DBException(NLS.bind(SourceEditMessages.source_error_not_modifiable, ObjectExplorerPanel.getObjectFullName(object)));
        }
        DBCExecutionContext context = getObjectContext(monitor, object);
        // Reads the definition as the SWT source tab shows it (SQLSourceViewer#getSourceOptions); the object managers build
        // their statements from the definition read here. A refresh (as the DDL generator asks) reads the server's current
        // text: a model keeps the text of its first read, and a rename of the object's table or schema since then left the old
        // names in it (a PostgreSQL trigger's script dropped the trigger and failed to create it on the old table)
        String source = ((DBPScriptObject) object).getObjectDefinitionText(monitor,
            Map.of(DBPScriptObject.OPTION_DDL_SOURCE, true, DBPScriptObject.OPTION_REFRESH, true));
        // A definition the server does not give is a comment in its place (SQL Server encrypted modules): a script made from
        // it has no definition to apply (SQL Server: a comment where the ALTER goes; managers that drop first would drop only)
        if (!monitor.isCanceled() && (CommonUtils.isEmptyTrimmed(source)
            || CommonUtils.isEmptyTrimmed(SQLUtils.stripComments(dataSource.getSQLDialect(), source)))) {
            throw new DBException(NLS.bind(SourceEditMessages.source_error_no_definition, ObjectExplorerPanel.getObjectFullName(object)));
        }

        AbstractCommandContext commandContext = new AbstractCommandContext(context, false) {
        };
        commandContext.addCommand(new DBECommandProperty<>(object, editor.makePropertyHandler(object, property), source, source), null);
        List<DBEPersistAction> actions = new ArrayList<>();
        Map<String, Object> validateOptions = new HashMap<>();
        for (DBECommand<?> command : commandContext.getFinalCommands()) {
            command.validateCommand(monitor, validateOptions);
            Map<String, Object> options = new HashMap<>();
            options.put(DBPScriptObject.OPTION_OBJECT_SAVE, true);
            // Every run of the window happens in the object's place (MainFrame.runWhereScriptGoes)
            if (forQueryWindow) {
                options.put(DBPScriptObject.OPTION_SKIP_DEFAULTS_RESTORE, true);
            }
            DBEPersistAction[] commandActions = command.getPersistActions(monitor, context, options);
            if (commandActions != null) {
                actions.addAll(List.of(commandActions));
            }
        }
        if (monitor.isCanceled()) {
            // The definition reading stops at a canceled monitor and returns what it has
            throw new DBInterruptedException("Script generation canceled");
        }
        if (actions.isEmpty()) {
            throw new DBException(NLS.bind(SourceEditMessages.source_error_no_script, ObjectExplorerPanel.getObjectFullName(object)));
        }
        // The package body of Oracle is read apart from its spec
        String extended = object instanceof DBPScriptObjectExt extendedObject ? extendedObject.getExtendedDefinitionText(monitor) : null;
        String lineSeparator = getLineSeparator(source + CommonUtils.notEmpty(extended));
        return SqlFileContent.newFile(renderScript(dataSource, getDatabaseSwitch(object), actions, lineSeparator), lineSeparator);
    }

    /**
     * The line break of a definition: CRLF when it has one. LF lines next to it may be the server's own (the header that
     * PostgreSQL writes before a body), a CRLF comes from the author of the definition.
     */
    @NotNull
    private static String getLineSeparator(@NotNull String definition) {
        return definition.contains("\r\n") ? "\r\n" : "\n"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /**
     * Joins actions made for objects of a container (Schema Compare's script) into a query window script, as the
     * Modify script: SQL Server scripts start with {@code USE <database>}. No session's default database/schema changes.
     */
    @NotNull
    static String generateContainerScript(@NotNull DBSObject container, @NotNull List<DBEPersistAction> actions) throws DBException {
        DBPDataSource dataSource = container.getDataSource();
        if (dataSource == null) {
            throw new DBException(NLS.bind(SourceEditMessages.source_error_not_connected, container.getName()));
        }
        return renderScript(dataSource, getDatabaseSwitch(container), actions, null);
    }

    @Nullable
    @SuppressWarnings("unchecked")
    private static DBEObjectEditor<DBSObject> getObjectEditor(@NotNull DBSObject object) {
        return DBWorkbench.getPlatform().getEditorsRegistry().getObjectManager(object.getClass(), DBEObjectEditor.class);
    }

    @Nullable
    private static ObjectPropertyDescriptor getSourceProperty(@NotNull Class<?> objectClass) {
        return SOURCE_PROPERTIES.computeIfAbsent(objectClass, c -> {
            for (ObjectPropertyDescriptor property : ObjectAttributeDescriptor.extractAnnotations(null, c, null, null)) {
                if (DBConstants.PARAM_OBJECT_DEFINITION_TEXT.equals(property.getId()) && property.isEditPossible()) {
                    return Optional.of(property);
                }
            }
            return Optional.empty();
        }).orElse(null);
    }

    /**
     * Joins the actions into a script the query window runs, as {@code SQLUtils.generateScript}: the statement delimiter after
     * each action, and a complex action (a routine body) between {@code DELIMITER $$} and {@code DELIMITER ;} lines for
     * dialects that redefine the delimiter (MySQL: the mysql client splits a body without them at {@code ;}, as the query
     * window did before its dialect kept stored program bodies whole). Dialects with a batch delimiter (SQL Server {@code GO}) get a batch delimiter line after each
     * action instead, since {@code CREATE/ALTER PROCEDURE} must start its batch, and comment actions before a statement end
     * with one too (SQL Server stores a module's text from the start of its batch). Unlike {@code generateScript}, no empty
     * {@code $$} statement follows the {@code DELIMITER} line.
     * The actions keep the line breaks they have: the server stores a definition as it is sent. With the line break of a
     * definition a batch keeps those at its end too, as SQL Server stores what is before the {@code GO} line.
     * A statement that ends with comments gets its delimiter after them on a line of its own, or none when the delimiter is
     * before them ({@link SQLUtils#getStatementEnd}): written right after a line comment it would be part of the comment.
     * The prefix owns the switch to the object's database: an action that is the same switch (the SQL Server object
     * managers add it when the generating context's default database is another one) is left out while no other
     * {@code USE} has moved the script away, so the script does not switch twice.
     *
     * @param prefix        a first statement (SQL Server {@code USE}), or null
     * @param lineSeparator the line break of the definition in the actions, for the lines around it; null for actions of
     *                      several objects: the lines around each one get its own
     */
    @NotNull
    private static String renderScript(
        @NotNull DBPDataSource dataSource,
        @Nullable String prefix,
        @NotNull List<DBEPersistAction> actions,
        @Nullable String lineSeparator
    ) {
        SQLDialect dialect = dataSource.getSQLDialect();
        String[] batchDelimiters = dialect.getBatchDelimiters();
        String batchDelimiter = batchDelimiters.length > 0 ? batchDelimiters[0] : null;
        String delimiter = SQLUtils.getScriptLineDelimiter(dialect);
        String redefiner = dialect.getScriptDelimiterRedefiner();
        StringBuilder script = new StringBuilder();
        if (prefix != null) {
            appendStatement(script, dialect, prefix, batchDelimiter, delimiter, lineSeparator == null ? "\n" : lineSeparator); //$NON-NLS-1$
        }
        boolean inPrefixDatabase = prefix != null;
        boolean commentsBefore = false;
        for (DBEPersistAction action : actions) {
            String text = action.getScript();
            if (CommonUtils.isEmptyTrimmed(text)) {
                continue;
            }
            text = lineSeparator == null || batchDelimiter == null ? text.strip() : text.stripLeading();
            String lineEnd = lineSeparator == null ? getLineSeparator(text) : lineSeparator;
            if (inPrefixDatabase && text.strip().equals(prefix)) {
                continue;
            }
            if (text.regionMatches(true, 0, "USE ", 0, 4)) { //$NON-NLS-1$
                // A switch elsewhere (the managers' switch back to the context's default, last in a clipboard script)
                inPrefixDatabase = false;
            }
            if (action.getType() == DBEPersistAction.ActionType.COMMENT) {
                script.append(text.strip()).append(lineEnd);
                commentsBefore = true;
                continue;
            }
            if (commentsBefore && batchDelimiter != null) {
                // Comment lines are a batch of their own: SQL Server stores a module's text from the start of its batch,
                // so a comment in the batch of CREATE VIEW/PROCEDURE/FUNCTION/TRIGGER would become part of the object
                script.append(batchDelimiter).append(lineEnd).append(lineEnd);
            }
            commentsBefore = false;
            if (batchDelimiter == null && action.isComplex() && redefiner != null && !redefiner.equals(delimiter.strip())) {
                script.append(redefiner).append(' ').append(BLOCK_DELIMITER).append(lineEnd);
                script.append(text).append(SQLUtils.getStatementEnd(dialect, text, BLOCK_DELIMITER, lineEnd));
                script.append(lineEnd).append(redefiner).append(' ').append(delimiter.strip()).append(lineEnd).append(lineEnd);
            } else {
                appendStatement(script, dialect, text, batchDelimiter, delimiter, lineEnd);
            }
        }
        return script.toString();
    }

    /**
     * Appends a statement and its delimiter (or a batch delimiter line), then an empty line.
     */
    private static void appendStatement(
        @NotNull StringBuilder script,
        @NotNull SQLDialect dialect,
        @NotNull String statement,
        @Nullable String batchDelimiter,
        @NotNull String delimiter,
        @NotNull String lineEnd
    ) {
        script.append(statement);
        if (batchDelimiter != null) {
            if (!statement.endsWith("\n")) { //$NON-NLS-1$
                script.append(lineEnd);
            }
            script.append(batchDelimiter);
        } else {
            script.append(SQLUtils.getStatementEnd(dialect, statement, delimiter, lineEnd));
        }
        script.append(lineEnd).append(lineEnd);
    }

    /**
     * The DDL text of an object (View DDL, Script as CREATE, Copy Special DDL) as a script that runs in the object's database
     * wherever it is pasted: on SQL Server the {@code USE <database>} batch of the Modify script first and the text as a batch
     * of its own after it, as SSMS writes "Script as CREATE" (a routine's text from {@code sys.sql_modules} names no database,
     * and {@code CREATE PROCEDURE} must start its batch). Other data sources and a database itself: the text unchanged.
     */
    @NotNull
    static String inObjectDatabase(@NotNull DBSObject object, @NotNull String ddl) {
        if (!switchesToObjectDatabase(object) || object.getDataSource() == null || CommonUtils.isEmptyTrimmed(ddl)) {
            return ddl;
        }
        return renderScript(object.getDataSource(), getDatabaseSwitch(object), List.of(new SQLDatabasePersistAction(ddl)),
            getLineSeparator(ddl));
    }

    /**
     * Whether {@link #inObjectDatabase} starts the object's DDL text with a switch to the object's database (SQL Server: an
     * object inside a database). A query window opened with that text runs in the object's database
     * ({@code QueryWindows.openPlacedScript}), so that the switch does not move a session the window shares with others.
     */
    static boolean switchesToObjectDatabase(@NotNull DBSObject object) {
        return !(object instanceof DBSCatalog) && getDatabaseSwitch(object) != null;
    }

    /**
     * SQL Server: {@code USE <database>} of the object (SSMS "Modify" and its templates start with it), else null.
     */
    @Nullable
    private static String getDatabaseSwitch(@NotNull DBSObject object) {
        if (!(object.getDataSource() instanceof SQLServerDataSource)) {
            return null;
        }
        DBSCatalog database = getSelfOrParent(DBSCatalog.class, object);
        return database == null ? null : "USE " + DBUtils.getQuotedIdentifier(database); //$NON-NLS-1$
    }

    /**
     * The main context of the object's own database instance, as it is: the object managers build the ALTER statements
     * with it, and no session's default database/schema changes for it (the new query window opens in the object's
     * database/schema by itself, {@code MainFrame.runWhereObjectIs}). An instance without sessions yet (a PostgreSQL
     * database not opened yet) opens them first, as Object Explorer does when it opens that database.
     */
    @NotNull
    private static DBCExecutionContext getObjectContext(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject object) throws DBException {
        DBSInstance instance = DBUtils.getObjectOwnerInstance(object);
        if (instance instanceof DBSInstanceLazy lazy) {
            lazy.checkInstanceConnection(monitor);
        }
        DBCExecutionContext context = instance == null ? null : DBUtils.getDefaultContext(instance, false);
        if (context == null) {
            throw new DBException(NLS.bind(SourceEditMessages.source_error_not_connected, object.getName()));
        }
        return context;
    }

    @Nullable
    private static <T> T getSelfOrParent(@NotNull Class<T> type, @NotNull DBSObject object) {
        return type.isInstance(object) ? type.cast(object) : DBUtils.getParentOfType(type, object);
    }

    //////////////////////////////////////////////////////////
    // New View / Procedure / Function

    /**
     * The "New …" templates for a folder node: views of a views folder, procedures and/or functions of a routines folder
     * of a schema or database. The folder's item property tells routine folders apart (Oracle {@code proceduresOnly} /
     * {@code functionsOnly}); folders listing both offer both, as their drivers keep them in one list. An Altibase-family
     * typeset is a routine of the model, but its folder gets the typeset template ({@link #getTemplateKind}).
     */
    @NotNull
    static Set<NewObjectKind> getNewKinds(@Nullable Object node) {
        Set<NewObjectKind> kinds = EnumSet.noneOf(NewObjectKind.class);
        if (!(node instanceof DBNDatabaseFolder folder) || !(folder.getValueObject() instanceof DBSObject container)
            || !(container instanceof DBSSchema || container instanceof DBSCatalog)) {
            return kinds;
        }
        Dialect dialect = getDialect(container.getDataSource());
        Class<? extends DBSObject> childClass = folder.getChildrenClass();
        if (dialect == null || childClass == null) {
            return kinds;
        }
        if (DBSView.class.isAssignableFrom(childClass) && !PostgreMaterializedView.class.isAssignableFrom(childClass)) {
            kinds.add(NewObjectKind.VIEW);
        } else if (DBSProcedure.class.isAssignableFrom(childClass) && !AltibaseTypeset.class.isAssignableFrom(childClass)) {
            DBXTreeItem items = folder.getItemsMeta();
            String property = items == null || items.getPropertyName() == null ? "" : items.getPropertyName().toLowerCase(Locale.ENGLISH);
            boolean functionsOnly = property.contains("function") && !property.contains("procedure"); //$NON-NLS-1$ //$NON-NLS-2$
            boolean proceduresOnly = property.contains("procedure") && property.contains("only"); //$NON-NLS-1$ //$NON-NLS-2$
            if (!functionsOnly) {
                kinds.add(NewObjectKind.PROCEDURE);
            }
            if (!proceduresOnly) {
                kinds.add(NewObjectKind.FUNCTION);
            }
        }
        kinds.removeIf(kind -> !isOffered(dialect, kind, container, childClass));
        return kinds;
    }

    /**
     * The CREATE template kind the generic "New …" command offers for a folder: sequences, triggers, packages, types,
     * PostgreSQL event triggers, row security policies and foreign data wrappers, Oracle queues, Altibase-family typesets; null for other
     * folders and drivers. A triggers folder of a table gets a trigger of that table, one of a schema (all triggers of
     * the schema) a trigger of a table to fill in; views get none (see the class comment).
     */
    @Nullable
    static NewObjectKind getTemplateKind(@Nullable Object node) {
        if (!(node instanceof DBNDatabaseFolder folder) || !(folder.getValueObject() instanceof DBSObject container)) {
            return null;
        }
        Dialect dialect = getDialect(container.getDataSource());
        Class<? extends DBSObject> childClass = folder.getChildrenClass();
        if (dialect == null || childClass == null) {
            return null;
        }
        NewObjectKind kind = getFolderTemplateKind(container, childClass);
        return kind != null && isOffered(dialect, kind, container, childClass) ? kind : null;
    }

    @Nullable
    private static NewObjectKind getFolderTemplateKind(@NotNull DBSObject container, @NotNull Class<? extends DBSObject> childClass) {
        boolean schemaLevel = container instanceof DBSSchema || container instanceof DBSCatalog;
        boolean table = container instanceof DBSTable dbTable && !dbTable.isView() && !(container instanceof DBSView);
        if (DBSSequence.class.isAssignableFrom(childClass)) {
            return schemaLevel ? NewObjectKind.SEQUENCE : null;
        } else if (PostgreEventTrigger.class.isAssignableFrom(childClass)) {
            return container instanceof PostgreDatabase ? NewObjectKind.EVENT_TRIGGER : null;
        } else if (SQLServerDatabaseTrigger.class.isAssignableFrom(childClass) || OracleSchemaTrigger.class.isAssignableFrom(childClass)) {
            return schemaLevel ? NewObjectKind.DATABASE_TRIGGER : null;
        } else if (DBSTrigger.class.isAssignableFrom(childClass)) {
            return schemaLevel || table ? NewObjectKind.TRIGGER : null;
        } else if (PostgreTablePolicy.class.isAssignableFrom(childClass)) {
            return table ? NewObjectKind.POLICY : null;
        } else if (DBSPackage.class.isAssignableFrom(childClass)) {
            return schemaLevel ? NewObjectKind.PACKAGE : null;
        } else if (DBSDataType.class.isAssignableFrom(childClass)) {
            return container instanceof DBSSchema ? NewObjectKind.TYPE : null;
        } else if (OracleQueue.class.isAssignableFrom(childClass)) {
            return container instanceof DBSSchema ? NewObjectKind.QUEUE : null;
        } else if (AltibaseTypeset.class.isAssignableFrom(childClass)) {
            return container instanceof DBSSchema ? NewObjectKind.TYPESET : null;
        } else if (PostgreForeignDataWrapper.class.isAssignableFrom(childClass)) {
            return container instanceof PostgreDatabase ? NewObjectKind.FOREIGN_DATA_WRAPPER : null;
        }
        return null;
    }

    /**
     * Whether the dialect has the kind's template for the folder. The Altibase family has templates for a few kinds only
     * ({@link #ALTIBASE_KINDS}), each where the model's object manager allows creating the folder's objects.
     */
    private static boolean isOffered(
        @NotNull Dialect dialect,
        @NotNull NewObjectKind kind,
        @NotNull DBSObject container,
        @NotNull Class<? extends DBSObject> childClass
    ) {
        if (dialect != Dialect.ALTIBASE) {
            return true;
        }
        DBEObjectMaker<?, ?> maker = DBWorkbench.getPlatform().getEditorsRegistry().getObjectManager(childClass, DBEObjectMaker.class);
        return ALTIBASE_KINDS.contains(kind) && maker != null && maker.canCreateObject(container);
    }

    /**
     * Makes the CREATE template of a new object in the folder. No session's default database/schema changes: the
     * template names the schema (SQL Server: after its {@code USE} batch), and the new query window opens in the
     * folder's database/schema.
     */
    @NotNull
    static String generateNew(@NotNull DBRProgressMonitor monitor, @NotNull DBNDatabaseFolder folder, @NotNull NewObjectKind kind) throws DBException {
        if (!(folder.getValueObject() instanceof DBSObject container) || container.getDataSource() == null) {
            throw new DBException(NLS.bind(SourceEditMessages.source_error_not_connected, folder.getNodeDisplayName()));
        }
        DBPDataSource dataSource = container.getDataSource();
        Dialect dialect = getDialect(dataSource);
        if (dialect == null) {
            throw new DBException(NLS.bind(SourceEditMessages.source_error_no_template, dataSource.getContainer().getDriver().getName()));
        }

        Set<String> existingNames = new HashSet<>();
        for (DBSObject child : CommonUtils.safeCollection(folder.getChildrenObjects(monitor))) {
            existingNames.add(child.getName().toLowerCase(Locale.ENGLISH));
        }
        if (kind == NewObjectKind.FOREIGN_DATA_WRAPPER && container instanceof PostgreDatabase database) {
            // The template's new object is a foreign server; the folder lists the wrappers
            for (PostgreForeignServer server : CommonUtils.safeCollection(database.getForeignServers(monitor))) {
                existingNames.add(server.getName().toLowerCase(Locale.ENGLISH));
            }
        }
        String baseName = getBaseName(dialect, kind);
        String name = baseName;
        for (int i = 1; existingNames.contains(name.toLowerCase(Locale.ENGLISH)); i++) {
            name = baseName + i;
        }
        if (kind != NewObjectKind.VIEW && kind != NewObjectKind.PROCEDURE && kind != NewObjectKind.FUNCTION) {
            return renderScript(dataSource, getDatabaseSwitch(container), getObjectTemplate(dialect, kind, container, name), null);
        }
        String quotedName = DBUtils.getQuotedIdentifier(dataSource, name);
        String qualifiedName = DBUtils.getQuotedIdentifier(container) + dataSource.getSQLDialect().getStructSeparator() + quotedName;

        String body = switch (dialect) {
            case SQL_SERVER -> switch (kind) {
                case VIEW -> "CREATE VIEW " + qualifiedName + "\nAS\nSELECT 1 AS Column1\n";
                case PROCEDURE -> "CREATE PROCEDURE " + qualifiedName + "\n    @Param1 int = 0\nAS\nBEGIN\n    SET NOCOUNT ON;\n\n"
                    + "    SELECT @Param1 AS Param1;\nEND\n";
                case FUNCTION -> "CREATE FUNCTION " + qualifiedName + "\n(\n    @Param1 int\n)\nRETURNS int\nAS\nBEGIN\n    RETURN @Param1;\nEND\n";
                default -> throw new IllegalArgumentException(kind.name());
            };
            case POSTGRESQL -> switch (kind) {
                case VIEW -> "CREATE OR REPLACE VIEW " + qualifiedName + " AS\nSELECT 1 AS column1;\n";
                case PROCEDURE -> "CREATE OR REPLACE PROCEDURE " + qualifiedName + "(param1 integer)\n    LANGUAGE plpgsql\nAS $procedure$\n"
                    + "BEGIN\n    RAISE NOTICE 'param1: %', param1;\nEND;\n$procedure$;\n";
                case FUNCTION -> "CREATE OR REPLACE FUNCTION " + qualifiedName + "(param1 integer)\n    RETURNS integer\n    LANGUAGE plpgsql\n"
                    + "AS $function$\nBEGIN\n    RETURN param1;\nEND;\n$function$;\n";
                default -> throw new IllegalArgumentException(kind.name());
            };
            case MYSQL -> switch (kind) {
                case VIEW -> "CREATE VIEW " + qualifiedName + " AS\nSELECT 1 AS column1;\n";
                case PROCEDURE -> "CREATE PROCEDURE " + qualifiedName + "(IN param1 INT)\nBEGIN\n    SELECT param1;\nEND\n";
                case FUNCTION -> "CREATE FUNCTION " + qualifiedName + "(param1 INT)\nRETURNS INT\nDETERMINISTIC\nBEGIN\n    RETURN param1;\nEND\n";
                default -> throw new IllegalArgumentException(kind.name());
            };
            case ORACLE -> switch (kind) {
                case VIEW -> "CREATE OR REPLACE VIEW " + qualifiedName + " AS\nSELECT 1 AS COLUMN1 FROM DUAL;\n";
                case PROCEDURE -> "CREATE OR REPLACE PROCEDURE " + qualifiedName + "(P_PARAM1 IN NUMBER) IS\nBEGIN\n    NULL;\nEND " + quotedName + ";\n";
                case FUNCTION -> "CREATE OR REPLACE FUNCTION " + qualifiedName + "(P_PARAM1 IN NUMBER) RETURN NUMBER IS\nBEGIN\n"
                    + "    RETURN P_PARAM1;\nEND " + quotedName + ";\n";
                default -> throw new IllegalArgumentException(kind.name());
            };
            // No OR REPLACE, as in the other dialects: the name check sees the folder only (procedures and functions share one namespace)
            case ALTIBASE -> switch (kind) {
                case PROCEDURE -> "CREATE PROCEDURE " + qualifiedName + "(P_PARAM1 IN INTEGER)\nAS\nBEGIN\n    NULL;\nEND;\n";
                case FUNCTION -> "CREATE FUNCTION " + qualifiedName + "(P_PARAM1 IN INTEGER)\nRETURN INTEGER\nAS\nBEGIN\n"
                    + "    RETURN P_PARAM1;\nEND;\n";
                default -> throw new IllegalArgumentException(kind.name());
            };
        };
        // A routine body is a complex statement (as the drivers' managers mark theirs): MySQL needs it between DELIMITER lines
        DBEPersistAction action = new SQLDatabasePersistAction(kind.name(), body, kind != NewObjectKind.VIEW);
        return renderScript(dataSource, getDatabaseSwitch(container), List.of(action), null);
    }

    @Nullable
    private static Dialect getDialect(@Nullable DBPDataSource dataSource) {
        if (dataSource instanceof SQLServerDataSource) {
            return Dialect.SQL_SERVER;
        } else if (dataSource instanceof PostgreDataSource) {
            return Dialect.POSTGRESQL;
        } else if (dataSource instanceof MySQLDataSource) {
            return Dialect.MYSQL;
        } else if (dataSource instanceof OracleDataSource) {
            return Dialect.ORACLE;
        } else if (dataSource instanceof AltibaseDataSource) {
            return Dialect.ALTIBASE;
        }
        return null;
    }

    /**
     * Default name of a new object in the naming style of the dialect (SSMS-like for SQL Server, the folded case for Oracle
     * and the Altibase family).
     */
    @NotNull
    private static String getBaseName(@NotNull Dialect dialect, @NotNull NewObjectKind kind) {
        String name = switch (dialect) {
            case SQL_SERVER -> switch (kind) {
                case VIEW -> "NewView"; //$NON-NLS-1$
                case PROCEDURE -> "NewProcedure"; //$NON-NLS-1$
                case FUNCTION -> "NewFunction"; //$NON-NLS-1$
                case SEQUENCE -> "NewSequence"; //$NON-NLS-1$
                case TRIGGER -> "NewTrigger"; //$NON-NLS-1$
                case DATABASE_TRIGGER -> "NewDatabaseTrigger"; //$NON-NLS-1$
                case TYPE -> "NewType"; //$NON-NLS-1$
                default -> "NewObject"; //$NON-NLS-1$
            };
            default -> switch (kind) {
                case VIEW -> "new_view"; //$NON-NLS-1$
                case PROCEDURE -> "new_procedure"; //$NON-NLS-1$
                case FUNCTION -> "new_function"; //$NON-NLS-1$
                case SEQUENCE -> "new_sequence"; //$NON-NLS-1$
                case TRIGGER -> "new_trigger"; //$NON-NLS-1$
                case DATABASE_TRIGGER -> "new_ddl_trigger"; //$NON-NLS-1$
                case EVENT_TRIGGER -> "new_event_trigger"; //$NON-NLS-1$
                case POLICY -> "new_policy"; //$NON-NLS-1$
                case PACKAGE -> "new_package"; //$NON-NLS-1$
                case TYPE -> "new_type"; //$NON-NLS-1$
                case QUEUE -> "new_queue"; //$NON-NLS-1$
                case TYPESET -> "new_typeset"; //$NON-NLS-1$
                case FOREIGN_DATA_WRAPPER -> "new_server"; //$NON-NLS-1$
            };
        };
        return dialect == Dialect.ORACLE || dialect == Dialect.ALTIBASE ? name.toUpperCase(Locale.ENGLISH) : name;
    }

    /**
     * The statements of a {@link #getTemplateKind} template. Bodies that the drivers' managers mark complex (routine,
     * trigger, package and Oracle type bodies) are complex actions, so MySQL gets them between {@code DELIMITER} lines.
     *
     * @param container the folder's object: the schema (catalog), the table of a table's triggers or policies, the
     *                  PostgreSQL database of event triggers, the SQL Server database of DDL triggers
     * @param name      the new object's name, not in the folder yet
     */
    @NotNull
    private static List<DBEPersistAction> getObjectTemplate(
        @NotNull Dialect dialect,
        @NotNull NewObjectKind kind,
        @NotNull DBSObject container,
        @NotNull String name
    ) {
        DBPDataSource dataSource = container.getDataSource();
        String separator = String.valueOf(dataSource.getSQLDialect().getStructSeparator());
        // Triggers and policies of a table belong to the table's schema (MySQL: database)
        DBSObject owner = container instanceof DBSTable ? container.getParentObject() : container;
        String quotedName = DBUtils.getQuotedIdentifier(dataSource, name);
        String qualifiedName = owner == null ? quotedName : DBUtils.getQuotedIdentifier(owner) + separator + quotedName;
        String tableName = container instanceof DBSTable ? DBUtils.getQuotedIdentifier(container) : DBUtils.getQuotedIdentifier(dataSource,
            switch (dialect) {
                case SQL_SERVER -> "TableName"; //$NON-NLS-1$
                case ORACLE -> "TABLE_NAME"; //$NON-NLS-1$
                default -> "table_name"; //$NON-NLS-1$
            });
        String table = owner == null ? tableName : DBUtils.getQuotedIdentifier(owner) + separator + tableName;
        boolean executeFunction = !(dataSource instanceof PostgreDataSource postgre) || postgre.isServerVersionAtLeast(11, 0);
        String executeKeyword = executeFunction ? "EXECUTE FUNCTION " : "EXECUTE PROCEDURE "; //$NON-NLS-1$ //$NON-NLS-2$
        List<DBEPersistAction> actions = new ArrayList<>();
        switch (kind) {
            case SEQUENCE -> actions.add(new SQLDatabasePersistAction(kind.name(), switch (dialect) {
                case SQL_SERVER -> "CREATE SEQUENCE " + qualifiedName + "\n    AS bigint\n    START WITH 1\n    INCREMENT BY 1\n    NO CYCLE\n";
                case POSTGRESQL -> "CREATE SEQUENCE " + qualifiedName + "\n    INCREMENT BY 1\n    MINVALUE 1\n    START WITH 1\n    NO CYCLE;\n";
                case MYSQL -> "CREATE SEQUENCE " + qualifiedName + "\n    START WITH 1\n    INCREMENT BY 1\n    MINVALUE 1\n    NOCYCLE;\n";
                case ORACLE, ALTIBASE -> "CREATE SEQUENCE " + qualifiedName + "\n    START WITH 1\n    INCREMENT BY 1\n    NOCACHE\n    NOCYCLE;\n";
            }));
            case TRIGGER -> {
                switch (dialect) {
                    case SQL_SERVER -> actions.add(new SQLDatabasePersistAction(kind.name(), "CREATE TRIGGER " + qualifiedName + "\nON " + table
                        + "\nAFTER INSERT, UPDATE\nAS\nBEGIN\n    SET NOCOUNT ON;\nEND\n", true));
                    case POSTGRESQL -> {
                        // A PostgreSQL trigger runs a trigger function; BEFORE ... RETURN NEW changes nothing
                        String function = owner == null ? DBUtils.getQuotedIdentifier(dataSource, name + "_fn") //$NON-NLS-1$
                            : DBUtils.getQuotedIdentifier(owner) + separator + DBUtils.getQuotedIdentifier(dataSource, name + "_fn"); //$NON-NLS-1$
                        actions.add(new SQLDatabasePersistAction(kind.name(), "CREATE FUNCTION " + function + "()\n    RETURNS trigger\n"
                            + "    LANGUAGE plpgsql\nAS $function$\nBEGIN\n    RETURN NEW;\nEND;\n$function$;\n", true));
                        actions.add(new SQLDatabasePersistAction(kind.name(), "CREATE TRIGGER " + quotedName + "\n    BEFORE INSERT OR UPDATE ON "
                            + table + "\n    FOR EACH ROW\n    " + executeKeyword + function + "();\n"));
                    }
                    case MYSQL -> actions.add(new SQLDatabasePersistAction(kind.name(), "CREATE TRIGGER " + qualifiedName + "\nBEFORE INSERT ON "
                        + table + "\nFOR EACH ROW\nBEGIN\nEND\n", true));
                    case ORACLE -> actions.add(new SQLDatabasePersistAction(kind.name(), "CREATE TRIGGER " + qualifiedName
                        + "\nBEFORE INSERT OR UPDATE ON " + table + "\nFOR EACH ROW\nBEGIN\n    NULL;\nEND;\n", true));
                }
            }
            case DATABASE_TRIGGER -> actions.add(new SQLDatabasePersistAction(kind.name(), switch (dialect) {
                case SQL_SERVER -> "CREATE TRIGGER " + quotedName + "\nON DATABASE\nFOR CREATE_TABLE, ALTER_TABLE, DROP_TABLE\nAS\nBEGIN\n"
                    + "    SET NOCOUNT ON;\nEND\n";
                case ORACLE -> "CREATE TRIGGER " + qualifiedName + "\nAFTER DDL ON " + DBUtils.getQuotedIdentifier(container)
                    + ".SCHEMA\nBEGIN\n    NULL;\nEND;\n";
                default -> throw new IllegalArgumentException(kind.name());
            }, true));
            case EVENT_TRIGGER -> {
                String function = DBUtils.getQuotedIdentifier(dataSource, "public") + separator //$NON-NLS-1$
                    + DBUtils.getQuotedIdentifier(dataSource, name + "_fn"); //$NON-NLS-1$
                actions.add(new SQLDatabasePersistAction(kind.name(), "CREATE FUNCTION " + function + "()\n    RETURNS event_trigger\n"
                    + "    LANGUAGE plpgsql\nAS $function$\nBEGIN\n    NULL;\nEND;\n$function$;\n", true));
                actions.add(new SQLDatabasePersistAction(kind.name(), "CREATE EVENT TRIGGER " + quotedName + "\n    ON ddl_command_end\n    "
                    + executeKeyword + function + "();\n"));
            }
            case POLICY -> actions.add(new SQLDatabasePersistAction(kind.name(), "CREATE POLICY " + quotedName + " ON " + table
                + "\n    AS PERMISSIVE\n    FOR SELECT\n    TO PUBLIC\n    USING (true);\n"));
            case PACKAGE -> {
                if (dialect == Dialect.ORACLE) {
                    actions.add(new SQLDatabasePersistAction(kind.name(), "CREATE PACKAGE " + qualifiedName
                        + " AS\n    PROCEDURE DO_WORK(P_PARAM1 IN NUMBER);\nEND " + quotedName + ";\n", true));
                    actions.add(new SQLDatabasePersistAction(kind.name(), "CREATE PACKAGE BODY " + qualifiedName
                        + " AS\n    PROCEDURE DO_WORK(P_PARAM1 IN NUMBER) IS\n    BEGIN\n        NULL;\n    END DO_WORK;\nEND " + quotedName + ";\n", true));
                } else {
                    // MariaDB packages (the MySQL driver shows the folder for MariaDB only)
                    actions.add(new SQLDatabasePersistAction(kind.name(), "CREATE PACKAGE " + qualifiedName
                        + "\n    PROCEDURE do_work(param1 INT);\nEND\n", true));
                    actions.add(new SQLDatabasePersistAction(kind.name(), "CREATE PACKAGE BODY " + qualifiedName
                        + "\n    PROCEDURE do_work(param1 INT)\n    BEGIN\n        SELECT param1;\n    END;\nEND\n", true));
                }
            }
            case TYPE -> actions.add(switch (dialect) {
                case SQL_SERVER -> new SQLDatabasePersistAction(kind.name(), "CREATE TYPE " + qualifiedName + "\n    FROM nvarchar(100) NULL\n");
                case POSTGRESQL -> new SQLDatabasePersistAction(kind.name(), "CREATE TYPE " + qualifiedName
                    + " AS (\n    id integer,\n    name text\n);\n");
                case ORACLE -> new SQLDatabasePersistAction(kind.name(), "CREATE TYPE " + qualifiedName
                    + " AS OBJECT (\n    ID NUMBER,\n    NAME VARCHAR2(100)\n);\n", true);
                default -> throw new IllegalArgumentException(kind.name());
            });
            case QUEUE -> {
                // DBMS_AQADM takes the names as strings; the queue table is named after the queue
                String queue = container.getName() + "." + name; //$NON-NLS-1$
                actions.add(new SQLDatabasePersistAction(kind.name(), "BEGIN\n    DBMS_AQADM.CREATE_QUEUE_TABLE(\n        queue_table        => '"
                    + queue + "_QT',\n        queue_payload_type => 'RAW');\n    DBMS_AQADM.CREATE_QUEUE(\n        queue_name  => '" + queue
                    + "',\n        queue_table => '" + queue + "_QT');\n    DBMS_AQADM.START_QUEUE(queue_name => '" + queue + "');\nEND;\n", true));
            }
            case TYPESET -> actions.add(new SQLDatabasePersistAction(kind.name(), "CREATE TYPESET " + qualifiedName
                + "\nAS\n    TYPE T_RECORD IS RECORD (ID INTEGER, NAME VARCHAR(100));\n    TYPE T_TABLE IS TABLE OF T_RECORD INDEX BY INTEGER;\nEND;\n"));
            case FOREIGN_DATA_WRAPPER -> {
                // The statements of SWT's FDW wizard: the wrapper comes with its extension, then a server of it and the current
                // user's mapping. The option values are placeholders (no secret in a template)
                actions.add(new SQLDatabasePersistAction(kind.name(), "CREATE EXTENSION IF NOT EXISTS postgres_fdw;\n"));
                actions.add(new SQLDatabasePersistAction(kind.name(), "CREATE SERVER " + quotedName + "\n    FOREIGN DATA WRAPPER postgres_fdw\n"
                    + "    OPTIONS (host 'host_name', port '5432', dbname 'database_name');\n"));
                actions.add(new SQLDatabasePersistAction(kind.name(), "CREATE USER MAPPING FOR CURRENT_USER\n    SERVER " + quotedName
                    + "\n    OPTIONS (user 'user_name', password 'password');\n"));
            }
            default -> throw new IllegalArgumentException(kind.name());
        }
        return actions;
    }

    //////////////////////////////////////////////////////////
    // Refresh

    /**
     * Reads the node again from the database after a script of its window ran (Object Explorer shows the change through
     * the navigator events). Nothing happens for a node that is gone or a connection that was closed.
     */
    static void refreshAfterRun(@NotNull DBNDatabaseNode node) {
        DBPDataSource dataSource = node.getDataSource();
        if (node.isDisposed() || dataSource == null || !dataSource.getContainer().isConnected()) {
            return;
        }
        new AbstractJob("Refresh " + node.getNodeDisplayName()) { //$NON-NLS-1$
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                try {
                    if (!node.isDisposed()) {
                        node.refreshNode(monitor, DBNEvent.FORCE_REFRESH);
                    }
                } catch (DBException e) {
                    log.debug("Can't refresh '" + node.getNodeDisplayName() + "'", e);
                }
                return Status.OK_STATUS;
            }
        }.schedule();
    }
}
